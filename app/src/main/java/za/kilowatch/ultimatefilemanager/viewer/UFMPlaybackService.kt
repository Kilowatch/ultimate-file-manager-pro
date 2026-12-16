package za.kilowatch.ultimatefilemanager.viewer

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Binder
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
// MediaStyle requires a system MediaSession token to render progress — using standard NotificationCompat instead
import androidx.core.app.NotificationCompat.BigTextStyle
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.MediaSession
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.network.*
import za.kilowatch.ultimatefilemanager.settings.AutoplayPreferenceManager
import za.kilowatch.ultimatefilemanager.settings.PlayerPreferencesManager
import za.kilowatch.ultimatefilemanager.settings.RepeatMode
import za.kilowatch.ultimatefilemanager.util.GoRoLog
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Foreground service that owns the ExoPlayer, MediaSession, and notification.
 * Lifecycle:
 *  - Started when the user plays a file (via UFMPlayerActivity).
 *  - Continues playing when the Activity unbinds (minimized).
 *  - Stops when the queue is empty & autoplay is off, or user taps Stop.
 */
class UFMPlaybackService : Service() {

    // ── Player & Session ────────────────────────────────────────────
    private var player: ExoPlayer? = null
    private var mediaSession: MediaSession? = null
    val queueManager = QueueManager()

    // ── State ───────────────────────────────────────────────────────
    var isShuffle = false
        private set
    var repeatMode: RepeatMode = RepeatMode.OFF
        private set
    val isRepeat: Boolean get() = repeatMode != RepeatMode.OFF
    var skipAutoplayOnce = false
        private set

    private var networkShare: NetworkShare? = null
    private var initialFileSize: Long = 0L
    private var isAudioOnlyBackground = false  // true when video switched to audio-only
    private var metadataThread: Thread? = null

    // ── Wake Lock ───────────────────────────────────────────────────
    private var wakeLock: PowerManager.WakeLock? = null

    // ── Audio Focus ─────────────────────────────────────────────────
    private val audioManager: AudioManager? by lazy { getSystemService(AUDIO_SERVICE) as? AudioManager }
    private var audioFocusLossCount = 0
    private var audioFocusLossWindowStart = 0L
    private var sessionAutoResumeDisabled = false

    private val audioFocusListener = AudioManager.OnAudioFocusChangeListener { focusChange ->
        handleAudioFocusChange(focusChange)
    }

    // ── Notification ────────────────────────────────────────────────
    private val notificationManager by lazy { NotificationManagerCompat.from(this) }
    private var currentNotificationMetadata: MediaMetadata? = null
    @Volatile
    private var isForegroundService: Boolean = false
    private val pendingNotification = java.util.concurrent.atomic.AtomicReference<Notification?>(null)
    private val notifyScheduled = java.util.concurrent.atomic.AtomicBoolean(false)

    private fun postNotificationAsync(notification: Notification) {
        if (!alive.get()) return
        pendingNotification.set(notification)
        if (!notifyScheduled.compareAndSet(false, true)) return
        notificationExecutor.execute {
            try {
                while (true) {
                    val next = pendingNotification.getAndSet(null)
                    if (next != null && alive.get()) {
                        try {
                            notificationManager.notify(NOTIFICATION_ID, next)
                        } catch (e: Exception) {
                            GoRoLog.e("UFMPlaybackService", "Failed to update notification via notify", e)
                        }
                    }
                    notifyScheduled.set(false)
                    if (pendingNotification.get() == null || !alive.get() || !notifyScheduled.compareAndSet(false, true)) {
                        break
                    }
                }
            } catch (_: Throwable) {
                notifyScheduled.set(false)
            }
        }
    }

    private fun safeStartForeground(notification: Notification) {
        if (isForegroundService) {
            postNotificationAsync(notification)
            return
        }

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                ServiceCompat.startForeground(
                    this,
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            isForegroundService = true
        } catch (e: Exception) {
            // Catches ForegroundServiceStartNotAllowedException on Android 12+ (SDK 31+) if resumed/started from background
            GoRoLog.e("UFMPlaybackService", "startForeground failed (likely background start restriction): ${e.message}", e)
            isForegroundService = false
            postNotificationAsync(notification)
            // Only stop if the service is not actively serving a bound client or playing audio
            if (playbackCallback == null && player?.isPlaying != true) {
                safeStopForeground(true)
                stopSelf()
            }
        }
    }

    private fun safeStopForeground(removeNotification: Boolean) {
        pendingNotification.set(null)
        try {
            if (isForegroundService) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                    stopForeground(if (removeNotification) STOP_FOREGROUND_REMOVE else STOP_FOREGROUND_DETACH)
                } else {
                    @Suppress("DEPRECATION")
                    stopForeground(removeNotification)
                }
                isForegroundService = false
            } else if (removeNotification) {
                notificationExecutor.execute {
                    if (!isForegroundService) {
                        try {
                            notificationManager.cancel(NOTIFICATION_ID)
                        } catch (_: Exception) {}
                    }
                }
            }
        } catch (e: Exception) {
            GoRoLog.e("UFMPlaybackService", "safeStopForeground failed", e)
        }
    }

    companion object {
        const val NOTIFICATION_ID = 7003
        const val CHANNEL_ID = "ufm_media_playback"

        private val notificationExecutor = java.util.concurrent.Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "ufm-playback-notif").apply { isDaemon = true }
        }

        private val alive = AtomicBoolean(false)
        fun isServiceAlive(): Boolean = alive.get()

        // ── Actions ─────────────────────────────────────────────────
        const val ACTION_PLAY = "za.kilowatch.ultimatefilemanager.action.PLAY"
        const val ACTION_PAUSE = "za.kilowatch.ultimatefilemanager.action.PAUSE"
        const val ACTION_TOGGLE = "za.kilowatch.ultimatefilemanager.action.TOGGLE"
        const val ACTION_STOP = "za.kilowatch.ultimatefilemanager.action.STOP"
        const val ACTION_SKIP_NEXT = "za.kilowatch.ultimatefilemanager.action.SKIP_NEXT"
        const val ACTION_SKIP_PREV = "za.kilowatch.ultimatefilemanager.action.SKIP_PREV"
        const val ACTION_SEEK_TO = "za.kilowatch.ultimatefilemanager.action.SEEK_TO"
        const val EXTRA_SEEK_POSITION = "seek_position"

        /** Convenience: start the service with a playback intent. */
        fun start(context: Context, intent: Intent) {
            val serviceIntent = Intent(context, UFMPlaybackService::class.java).apply {
                putExtras(intent.extras ?: Bundle())
                intent.data?.let { data = it }
                action = ACTION_PLAY
            }
            try {
                // Standard startService avoids the strict 5-second startForeground() watchdog timeout.
                context.startService(serviceIntent)
            } catch (e: Exception) {
                // Do NOT escalate to startForegroundService() if startService fails (e.g. background restriction during startup).
                // UFMPlayerActivity binds via bindService(..., BIND_AUTO_CREATE) which safely starts and binds without a watchdog.
                GoRoLog.w("UFMPlaybackService", "startService failed (${e.message}), relying on bindService / foreground promotion")
            }
        }

        /** Convenience: stop the service. */
        fun stop(context: Context) {
            context.stopService(Intent(context, UFMPlaybackService::class.java))
        }

        /** Check if the service is currently running. */
        fun isRunning(context: Context): Boolean {
            val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as? android.app.ActivityManager ?: return false
            val runningServices = manager.getRunningServices(50)
            return runningServices.any { it.service.className == UFMPlaybackService::class.java.name }
        }
    }

    // ── Binder ──────────────────────────────────────────────────────

    inner class LocalBinder : Binder() {
        fun getService(): UFMPlaybackService = this@UFMPlaybackService
    }

    private val binder = LocalBinder()

    /** Callback interface for bound Activities to receive playback updates. */
    interface PlaybackCallback {
        fun onProgressUpdate(position: Long, duration: Long)
        fun onTrackChanged(trackInfo: QueueItem?)
        fun onPlaybackStateChanged(isPlaying: Boolean, state: Int, isLocal: Boolean)
        fun onMetadataChanged(metadata: MediaMetadata)
        fun onQueueChanged(queue: List<QueueItem>)
        fun onTracksChanged(tracks: androidx.media3.common.Tracks) {}
        fun onError(error: String)
        fun onPlaybackError(errorMessage: String, errorCode: Int) {
            onError(errorMessage)
        }
    }

    private var playbackCallback: PlaybackCallback? = null
    private val failureTracker = za.kilowatch.ultimatefilemanager.viewer.engine.ConsecutiveFailureTracker()
    @Volatile var externalVideoEngineActive: Boolean = false
    @Volatile private var lastMetadataPath: String? = null

    fun registerCallback(callback: PlaybackCallback) {
        playbackCallback = callback
        // Push current track and state immediately
        queueManager.currentItem?.let { item ->
            if (item.path.isNotEmpty()) {
                callback.onTrackChanged(item)
            }
        }
        player?.let { p ->
            callback.onPlaybackStateChanged(p.isPlaying, p.playbackState, isCurrentLocal)
            callback.onProgressUpdate(p.currentPosition, duration)
            p.currentTracks?.let { tracks ->
                if (!tracks.isEmpty) {
                    callback.onTracksChanged(tracks)
                }
            }
        }
        callback.onQueueChanged(queueManager.queue)
    }

    fun unregisterCallback() {
        playbackCallback = null
    }

    // ── Lifecycle ───────────────────────────────────────────────────

    override fun onCreate() {
        super.onCreate()
        alive.set(true)
        repeatMode = PlayerPreferencesManager.getRepeatMode(this)
        createNotificationChannel()
        safeStartForeground(buildNotification())
        registerHeadsetPlugReceiver()
    }

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Guarantee foreground state is satisfied immediately
        if (!isForegroundService) {
            safeStartForeground(buildNotification())
        }

        if (intent == null && queueManager.isEmpty) {
            safeStopForeground(true)
            stopSelf()
            return START_NOT_STICKY
        }

        when (intent?.action) {
            ACTION_PLAY -> handlePlayAction(intent)
            ACTION_PAUSE -> pause()
            ACTION_TOGGLE -> toggle()
            ACTION_STOP -> handleStopAction()
            ACTION_SKIP_NEXT -> skipToNext()
            ACTION_SKIP_PREV -> skipToPrev()
            ACTION_SEEK_TO -> {
                val pos = intent.getLongExtra(EXTRA_SEEK_POSITION, 0L)
                seekTo(pos)
            }
            else -> {
                // Direct launch from intent with extras (from UFMPlayerActivity)
                if (intent?.hasExtra("initialPath") == true && !serviceAlreadyStarted()) {
                    handlePlayAction(intent)
                }
            }
        }

        // If media is playing, show sticky notification
        if (player?.isPlaying == true) {
            safeStartForeground(buildNotification())
        }

        return START_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        unregisterHeadsetPlugReceiver()
        // If paused, stop entirely. If playing, keep alive.
        if (player?.isPlaying != true) {
            stopSelf()
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        alive.set(false)
        pendingNotification.set(null)
        stopNotificationUpdates()
        safeStopForeground(true)
        metadataThread?.interrupt()
        unregisterHeadsetPlugReceiver()
        releaseWakeLock()
        abandonAudioFocus()
        playbackCallback = null
        mediaSession?.release()
        mediaSession = null
        player?.removeListener(playerListener)
        player?.stop()
        player?.release()
        player = null
    }

    // ── Playback Control (called from Binder / Activity) ────────────

    /**
     * Start playback with the given queue and credentials.
     * Called either from Activity intent extras or from the initial launch.
     */
    fun startPlayback(
        paths: ArrayList<String>,
        startIndex: Int,
        shareId: String?,
        shareHost: String?,
        shareUsername: String?,
        shareName: String?,
        provider: String?,
        remotePath: String?,
        fileSize: Long,
        isServerMode: Boolean = false,
        allowInsecureTls: Boolean = false,
        sizesMap: Map<String, Long> = emptyMap()
    ) {
        // Build QueueItems from the path list
        val items = paths.mapIndexed { index, path ->
            val ext = path.substringAfterLast('.', "").lowercase()
            val mappedSize = sizesMap[path]?.takeIf { it > 0L }
            val computedSize = mappedSize ?: if (fileSize > 0L && index == startIndex) {
                fileSize
            } else if (index == startIndex && shareId.isNullOrEmpty() && (provider == null || provider == "local")) {
                if (za.kilowatch.ultimatefilemanager.storage.SafTreeManager.isSafPath(path) ||
                    za.kilowatch.ultimatefilemanager.storage.SafTreeManager.hasTreePermissionForPath(this, path)) {
                    za.kilowatch.ultimatefilemanager.storage.SafTreeManager.getFileSize(this, path).coerceAtLeast(0L)
                } else {
                    try { File(path).length() } catch (_: Exception) { 0L }
                }
            } else {
                0L
            }
            QueueItem(
                path = path,
                isVideo = !FileViewerRouter.isAudio(ext),
                fileSize = computedSize,
                shareId = shareId,
                shareHost = shareHost,
                shareUsername = shareUsername,
                shareName = shareName,
                provider = provider,
                remotePath = remotePath
            )
        }

        failureTracker.reset()
        lastMetadataPath = null
        queueManager.setQueue(items, startIndex)
        initialFileSize = fileSize
        networkShare = provider?.let { buildNetworkShare(shareId, shareHost, shareUsername, shareName, it, remotePath, isServerMode, allowInsecureTls) }

        playCurrent()
        playbackCallback?.onQueueChanged(queueManager.queue)
    }

    /**
     * Update the queue (e.g. after reorder/remove/add from UI).
     */
    fun updateQueue(items: List<QueueItem>, newIndex: Int? = null) {
        val wasPlaying = player?.isPlaying == true
        val currentPos = player?.currentPosition ?: 0L

        val validItems = items.filterNotNull()
        queueManager.setQueue(validItems, newIndex ?: queueManager.currentIndex)

        // If the current track changed, restart playback
        if (newIndex != null && newIndex != queueManager.currentIndex) {
            playCurrent()
        }

        playbackCallback?.onQueueChanged(queueManager.queue)
    }

    /**
     * Replaces the currently active track with a new path (e.g. after transcoding unsupported audio)
     * and restarts playback seamlessly.
     */
    fun replaceCurrentTrackAndPlay(newPath: String) {
        val currentIdx = queueManager.currentIndex
        val oldItem = queueManager.currentItem ?: return
        val ext = newPath.substringAfterLast('.', "").lowercase()
        val newItem = oldItem.copy(
            path = newPath,
            isVideo = !FileViewerRouter.isAudio(ext),
            fileSize = try { java.io.File(newPath).length() } catch (_: Exception) { 0L }
        )
        queueManager.replaceItem(currentIdx, newItem)
        playCurrent()
        playbackCallback?.onQueueChanged(queueManager.queue)
        playbackCallback?.onTrackChanged(newItem)
    }

    fun play() {
        player?.play()
        requestAudioFocus()
        safeStartForeground(buildNotification())
        acquireWakeLock()
        updateNotification()
        startNotificationUpdates()
    }

    fun pause() {
        player?.pause()
        releaseWakeLock()
        updateNotification()
        stopNotificationUpdates()
    }

    fun toggle() {
        if (player?.isPlaying == true) pause() else play()
    }

    fun seekTo(position: Long) {
        player?.seekTo(position)
    }

    /** Seek by a relative delta (ms), clamped to [0, duration]. */
    fun seekBy(deltaMs: Long) {
        val p = player ?: return
        val target = (p.currentPosition + deltaMs).coerceIn(0L, duration.coerceAtLeast(0L))
        p.seekTo(target)
    }

    fun seekRelative(deltaMs: Long) = seekBy(deltaMs)

    /** Skip forward by the configured skip length (no-op when disabled). */
    fun skipForward() {
        val ms = PlayerPreferencesManager.getSkipLengthMs(this)
        if (ms > 0) seekBy(ms)
    }

    /** Skip backward by the configured skip length (no-op when disabled). */
    fun skipBackward() {
        val ms = PlayerPreferencesManager.getSkipLengthMs(this)
        if (ms > 0) seekBy(-ms)
    }

    /** Set playback speed for the current track. */
    fun setPlaybackSpeed(speed: Float) {
        player?.setPlaybackSpeed(speed)
    }

    /** Current playback speed (defaults to 1.0x). */
    fun getPlaybackSpeed(): Float = player?.playbackParameters?.speed ?: 1.0f

    private var lastPrevClickTime: Long = 0L

    fun skipToNext() {
        val nextIdx = queueManager.nextIndex(isShuffle) ?: return
        if (nextIdx == queueManager.currentIndex && queueManager.size <= 1) {
            return
        }
        queueManager.currentIndex = nextIdx
        playCurrent()
    }

    fun skipToPrev() {
        val now = System.currentTimeMillis()
        val pos = player?.currentPosition ?: 0L
        val isDoublePress = (now - lastPrevClickTime) <= 3000L
        lastPrevClickTime = now

        // Option A: Seek to 0:00 if >3s in; second press within 3s (or within first 3s) jumps to previous video file
        if (pos > 3000L && !isDoublePress) {
            player?.seekTo(0)
            return
        }
        val prevIdx = queueManager.prevIndex(isShuffle) ?: return
        if (prevIdx == queueManager.currentIndex && queueManager.size <= 1) {
            player?.seekTo(0)
            return
        }
        queueManager.currentIndex = prevIdx
        playCurrent()
    }

    /** Jump directly to a specific track in the queue. */
    fun skipToIndex(index: Int) {
        if (queueManager.setCurrentIndex(index)) {
            playCurrent()
        }
    }

    fun toggleShuffle() {
        isShuffle = !isShuffle
    }

    fun toggleRepeat() {
        cycleRepeatMode()
    }

    fun cycleRepeatMode(): RepeatMode {
        val next = PlayerPreferencesManager.cycleRepeatMode(this)
        repeatMode = next
        return next
    }

    enum class EndOfPlaybackAction {
        REPLAY_CURRENT,
        ADVANCE_NEXT,
        STOP
    }

    fun setSkipAutoplayOnce(value: Boolean) {
        skipAutoplayOnce = value
    }

    private fun resolveEndOfPlaybackAction(): EndOfPlaybackAction {
        val autoplayEnabled = AutoplayPreferenceManager.isEnabled(this)
        return when (repeatMode) {
            RepeatMode.ONE -> EndOfPlaybackAction.REPLAY_CURRENT
            RepeatMode.ALL -> {
                if (skipAutoplayOnce) {
                    skipAutoplayOnce = false
                    EndOfPlaybackAction.STOP
                } else if (queueManager.size > 1) {
                    EndOfPlaybackAction.ADVANCE_NEXT
                } else {
                    EndOfPlaybackAction.REPLAY_CURRENT
                }
            }
            RepeatMode.OFF -> {
                if (!autoplayEnabled || skipAutoplayOnce) {
                    skipAutoplayOnce = false
                    EndOfPlaybackAction.STOP
                } else if (queueManager.size > 1 && queueManager.currentIndex < queueManager.size - 1) {
                    EndOfPlaybackAction.ADVANCE_NEXT
                } else {
                    EndOfPlaybackAction.STOP
                }
            }
        }
    }

    private fun stopPlaybackCleanly(positionMs: Long) {
        pause()
        abandonAudioFocus()
        safeStopForeground(true)
        PlayerStateManager.saveState(
            this,
            queueManager.queue,
            queueManager.currentIndex,
            positionMs,
            false, isShuffle, isRepeat
        )
    }

    /**
     * Evaluates end-of-playback rules for an external video engine (e.g. MPV Pro)
     * using the same repeat, auto-play, and skip-once state as ExoPlayer.
     */
    fun handleExternalEnginePlaybackEnded(positionMs: Long = 0L): EndOfPlaybackAction {
        val action = resolveEndOfPlaybackAction()
        when (action) {
            EndOfPlaybackAction.ADVANCE_NEXT -> skipToNext()
            EndOfPlaybackAction.STOP -> stopPlaybackCleanly(positionMs)
            EndOfPlaybackAction.REPLAY_CURRENT -> Unit // External engine replays in place
        }
        return action
    }

    fun getPlayer(): ExoPlayer? = player

    private var cachedMediaDurationMs: Long = 0L

    /** For mini-player/Activity to read current position. */
    val currentPosition: Long get() = player?.currentPosition ?: 0L
    val duration: Long
        get() {
            val p = player
            val pDur = p?.duration ?: 0L
            if (pDur > 0L && pDur != androidx.media3.common.C.TIME_UNSET) {
                return pDur
            }
            if (cachedMediaDurationMs > 0L) {
                return cachedMediaDurationMs
            }
            val qDur = queueManager.currentItem?.duration ?: 0L
            if (qDur > 0L) {
                return qDur
            }
            return 0L
        }
    val isPlaying: Boolean get() = player?.isPlaying == true
    val currentQueueItem: QueueItem? get() = queueManager.currentItem

    /** Whether the currently playing source is local (vs network). */
    var isCurrentLocal: Boolean = false
        private set

    // ── Internal Playback ───────────────────────────────────────────

    /**
     * When a media item was opened through UFM's own SAF provider on a network share or online
     * storage root (document id `net:<shareId>/<remote>` or `os:<storageId>/<remote>`), returns the
     * [NetworkShare] and remote path so playback can use the fast random-access
     * streaming path (as the Online browser does) instead of the SAF FUSE pipe,
     * which stutters on ranged reads (T-027).
     */
    private fun resolveOnlineStorageForSafPlayback(context: android.content.Context, path: String): Pair<NetworkShare, String>? {
        return za.kilowatch.ultimatefilemanager.network.OnlineSafDoc.resolveSafShare(context, path)
    }

    /**
     * Prepares and starts the current queue item directly on ExoPlayer (used when switching
     * or falling back from MPV Pro to Standard Engine without losing current position).
     * Passes `notifyTrackChanged = false` to avoid re-entrant `onTrackChanged` → `initDualEngineForVideoTrack` loops.
     */
    fun prepareAndPlayCurrentOnExoPlayer(startPositionMs: Long = 0L) {
        val run = {
            externalVideoEngineActive = false
            playCurrent(overrideStartMs = startPositionMs.coerceAtLeast(0L), notifyTrackChanged = false)
        }
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) run() else handler.post(run)
    }

    /**
     * Stops ExoPlayer cleanly when handing off a video track to an external engine (MPV Pro)
     * so no duplicate network stream stays open.
     */
    fun stopForExternalVideoEngine() {
        externalVideoEngineActive = true
        val run = {
            player?.let { p ->
                p.pause()
                p.stop()
                p.clearMediaItems()
            }
            releaseWakeLock()
        }
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) run() else handler.post(run)
    }

    private fun playCurrent(overrideStartMs: Long = 0L, notifyTrackChanged: Boolean = true) {
        val item = queueManager.currentItem ?: return
        val fileName = item.path.substringAfterLast('/')

        // Reset skip-autoplay-once on new track
        skipAutoplayOnce = false

        // Build ExoPlayer if needed
        if (player == null) {
            val loadControl = DefaultLoadControl.Builder()
                .setBufferDurationsMs(
                    15_000, // minBufferMs (15s)
                    30_000, // maxBufferMs (30s)
                    1_500,  // bufferForPlaybackMs (1.5s startup)
                    2_000   // bufferForPlaybackAfterRebufferMs (2.0s rebuffer)
                )
                .setPrioritizeTimeOverSizeThresholds(true)
                .build()

            val renderersFactory = androidx.media3.exoplayer.DefaultRenderersFactory(this)
                .setEnableDecoderFallback(true)
            val newPlayer = ExoPlayer.Builder(this)
                .setRenderersFactory(renderersFactory)
                .setLoadControl(loadControl)
                .build()
            player = newPlayer
            mediaSession = MediaSession.Builder(this, newPlayer)
                .setCallback(MediaSessionCallback(this@UFMPlaybackService))
                .build()
            newPlayer.addListener(playerListener)
        } else {
            // Remove stale listener before re-adding
            player?.removeListener(playerListener)
            player?.addListener(playerListener)
        }

        val p = player ?: return

        // Build media source
        val isNetwork = networkShare != null
        isCurrentLocal = !isNetwork

        val ext = item.path.substringAfterLast('.', "").lowercase()
        if (ext == "svg" || ext == "svgz") {
            p.stop()
            p.clearMediaItems()
            playbackCallback?.onTrackChanged(item)
            playbackCallback?.onPlaybackStateChanged(true, Player.STATE_READY, isCurrentLocal)
            return
        }

        // Determine if audio or video
        val isAudio = FileViewerRouter.isAudio(ext)
        isAudioOnlyBackground = isAudio  // Audio is always audio-only in background

        // When MPV Pro is the active video engine, do NOT open a competing ExoPlayer stream
        // for video tracks — keep queue/notification/MediaSession in sync and let the Activity
        // stream directly on MPV Pro with a single network connection.
        if (!isAudio && externalVideoEngineActive) {
            p.pause()
            p.stop()
            p.clearMediaItems()
            releaseWakeLock()
            cachedMediaDurationMs = if (item.duration > 0L) item.duration else 0L
            safeStartForeground(buildNotification())
            if (notifyTrackChanged) {
                playbackCallback?.onTrackChanged(item)
            }
            return
        }
        // RClone content added via "Add storage location" is an os: document behind our
        // own SAF provider; stream it through the fast random-access path (the same one
        // the Online browser uses) instead of the SAF FUSE pipe, which stutters (T-027).
        val safOnline = if (!isNetwork) resolveOnlineStorageForSafPlayback(this, item.path) else null
        val mediaSource = if (isNetwork) {
            // Network file
            var share = networkShare ?: run {
                GoRoLog.e("UFMPlaybackService", "playCurrent: networkShare is null but isNetwork=true")
                return
            }

            // Resolve server-mode share & relative path via unified SmbPathResolver
            val extractorsFactory = za.kilowatch.ultimatefilemanager.media.UfmExtractorsFactory()
            val resolved = SmbPathResolver.resolve(share, item.remotePath, item.path)
            val dataSourceFactory = DataSource.Factory {
                UfmMedia3DataSource(resolved.share, resolved.filePath, item.fileSize)
            }
            androidx.media3.exoplayer.source.DefaultMediaSourceFactory(dataSourceFactory, extractorsFactory)
                .createMediaSource(MediaItem.fromUri(Uri.parse("ufm://${resolved.filePath.replace(" ", "%20")}")))
        } else if (safOnline != null) {
            // Added-location RClone content — stream via the same network random-access path.
            val (share, remotePath) = safOnline
            val extractorsFactory = za.kilowatch.ultimatefilemanager.media.UfmExtractorsFactory()
            val dataSourceFactory = DataSource.Factory {
                UfmMedia3DataSource(share, remotePath, item.fileSize)
            }
            androidx.media3.exoplayer.source.DefaultMediaSourceFactory(dataSourceFactory, extractorsFactory)
                .createMediaSource(MediaItem.fromUri(Uri.parse("ufm://${remotePath.replace(" ", "%20")}")))
        } else {
            // Local / SAF file
            val isSaf = za.kilowatch.ultimatefilemanager.storage.SafTreeManager.isSafPath(item.path) ||
                        za.kilowatch.ultimatefilemanager.storage.SafTreeManager.hasTreePermissionForPath(this, item.path)
            val localUri = if (isSaf) {
                za.kilowatch.ultimatefilemanager.storage.SafTreeManager.getDocumentUriForPath(this, item.path) ?: Uri.parse(item.path)
            } else if (item.path.startsWith("/")) {
                Uri.fromFile(File(item.path))
            } else {
                Uri.parse(item.path)
            }
            GoRoLog.i("UFMPlaybackService", "playCurrent: local file uri=$localUri, isSaf=$isSaf")
            val extractorsFactory = za.kilowatch.ultimatefilemanager.media.UfmExtractorsFactory()
            val dataSourceFactory = DefaultDataSource.Factory(this)
            androidx.media3.exoplayer.source.DefaultMediaSourceFactory(dataSourceFactory, extractorsFactory)
                .createMediaSource(MediaItem.fromUri(localUri))
        }

        p.stop()
        p.clearMediaItems()
        p.setMediaSource(mediaSource)
        if (overrideStartMs > 0L) {
            p.seekTo(overrideStartMs)
        }
        p.prepare()
        p.playWhenReady = true
        p.setPlaybackSpeed(1.0f)  // reset speed per track
        p.play()

        // Request audio focus
        requestAudioFocus()

        cachedMediaDurationMs = if (item.duration > 0L) item.duration else 0L

        // Extract metadata in background
        extractMetadata(item)

        // Build & show notification
        safeStartForeground(buildNotification())
        acquireWakeLock()
        startNotificationUpdates()

        // Notify callback
        if (notifyTrackChanged) {
            playbackCallback?.onTrackChanged(item)
        }
        playbackCallback?.onPlaybackStateChanged(true, Player.STATE_READY, isCurrentLocal)
    }

    // ── Player Listener ─────────────────────────────────────────────

    private val playerListener = object : Player.Listener {
        override fun onPlaybackStateChanged(state: Int) {
            val p = player ?: return

            if (state == Player.STATE_ENDED) {
                handler.post {
                    when (resolveEndOfPlaybackAction()) {
                        EndOfPlaybackAction.REPLAY_CURRENT -> {
                            if (isCurrentLocal) {
                                p.seekTo(0)
                                p.play()
                            } else {
                                playCurrent()
                            }
                        }
                        EndOfPlaybackAction.ADVANCE_NEXT -> skipToNext()
                        EndOfPlaybackAction.STOP -> stopPlaybackCleanly(p.currentPosition)
                    }
                }
            }

            if (state == Player.STATE_BUFFERING) {
                playbackCallback?.onPlaybackStateChanged(p.isPlaying, state, isCurrentLocal)
            }

            if (state != Player.STATE_BUFFERING) {
                updateNotification()
            }
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (isPlaying) {
                failureTracker.recordSuccess()
            }
            playbackCallback?.onPlaybackStateChanged(isPlaying, player?.playbackState ?: Player.STATE_IDLE, isCurrentLocal)
            if (isPlaying) {
                acquireWakeLock()
                safeStartForeground(buildNotification())
            } else {
                releaseWakeLock()
            }
            updateNotification()
        }

        override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
            GoRoLog.e("UFMPlaybackService", "Player error (code=${error.errorCode}): ${error.message}", error)
            val causeDetail = error.cause?.let { cause ->
                cause.localizedMessage?.takeIf { it.isNotBlank() && it != error.localizedMessage }
                    ?: cause.javaClass.simpleName
            }
            val detail = causeDetail
                ?.let { "${error.localizedMessage ?: error.errorCodeName}: $it" }
                ?: (error.localizedMessage ?: error.message ?: "Playback error")

            val cb = playbackCallback
            if (cb != null) {
                // Delegate fallback, error dialog, or user-configured auto-skip to the bound Activity.
                cb.onPlaybackError(detail, error.errorCode)
                return
            }

            if (za.kilowatch.ultimatefilemanager.settings.PlayerPreferencesManager.isAutoSkipOnErrorEnabled(this@UFMPlaybackService) &&
                queueManager.size > 1 &&
                failureTracker.recordFailure()
            ) {
                skipToNext()
            } else {
                failureTracker.reset()
                stopSelf()
            }
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            val item = queueManager.currentItem
            playbackCallback?.onTrackChanged(item)
            if (item != null && item.path != lastMetadataPath) {
                extractMetadata(item)
            }
        }

        override fun onTracksChanged(tracks: androidx.media3.common.Tracks) {
            playbackCallback?.onTracksChanged(tracks)
            val audioGroups = tracks.groups.filter { it.type == androidx.media3.common.C.TRACK_TYPE_AUDIO }
            if (audioGroups.isNotEmpty() && audioGroups.none { group -> (0 until group.length).any { idx -> group.isTrackSupported(idx) } }) {
                val format = audioGroups.first().getTrackFormat(0)
                val mime = format.sampleMimeType ?: ""
                playbackCallback?.onPlaybackError(
                    "Unsupported audio codec: $mime",
                    androidx.media3.common.PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED
                )
            }
        }
    }

    // ── Audio Focus ─────────────────────────────────────────────────

    private fun requestAudioFocus() {
        audioManager?.requestAudioFocus(
            audioFocusListener,
            AudioManager.STREAM_MUSIC,
            AudioManager.AUDIOFOCUS_GAIN
        )
    }

    private fun abandonAudioFocus() {
        audioManager?.abandonAudioFocus(audioFocusListener)
    }

    private fun handleAudioFocusChange(focusChange: Int) {
        when (focusChange) {
            AudioManager.AUDIOFOCUS_GAIN -> {
                // Resume playback if we paused for a transient loss
                if (player?.isPlaying == false && !sessionAutoResumeDisabled) {
                    player?.play()
                }
                player?.volume = 1.0f
                audioFocusLossCount = 0
            }
            AudioManager.AUDIOFOCUS_LOSS -> {
                // Permanent loss — pause
                pause()
                abortAudioFocus()
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                // Temporary loss — pause
                pause()
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                // Duck volume
                player?.volume = 0.3f
            }
        }

        // Track focus loss events to prevent rapid cycling
        if (focusChange == AudioManager.AUDIOFOCUS_LOSS ||
            focusChange == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
            val now = System.currentTimeMillis()
            if (now - audioFocusLossWindowStart > 60_000) {
                audioFocusLossCount = 1
                audioFocusLossWindowStart = now
            } else {
                audioFocusLossCount++
                if (audioFocusLossCount >= 3) {
                    sessionAutoResumeDisabled = true
                }
            }
        }
    }

    private fun abortAudioFocus() {
        audioManager?.abandonAudioFocus(audioFocusListener)
    }

    // ── Wake Lock ───────────────────────────────────────────────────

    private fun acquireWakeLock() {
        try {
            if (wakeLock == null) {
                val powerManager = getSystemService(POWER_SERVICE) as? PowerManager
                wakeLock = powerManager?.newWakeLock(
                    PowerManager.PARTIAL_WAKE_LOCK,
                    "UFM:MediaPlayback"
                )?.apply { setReferenceCounted(false) }
            }
            wakeLock?.acquire(30 * 60 * 1000L) // max 30 min
        } catch (e: SecurityException) {
            wakeLock = null
            GoRoLog.w("UFMPlaybackService", "acquireWakeLock: WAKE_LOCK permission denied or restricted: ${e.message}")
        } catch (e: Throwable) {
            wakeLock = null
            GoRoLog.w("UFMPlaybackService", "acquireWakeLock failed: ${e.message}")
        }
    }

    private fun releaseWakeLock() {
        try {
            if (wakeLock?.isHeld == true) {
                wakeLock?.release()
            }
        } catch (e: Throwable) {
            GoRoLog.w("UFMPlaybackService", "releaseWakeLock failed: ${e.message}")
        } finally {
            wakeLock = null
        }
    }

    // ── Notification ───────────────────────────────────────────────

    private fun createNotificationChannel() {
        val channel = NotificationChannelCompat.Builder(CHANNEL_ID, NotificationManagerCompat.IMPORTANCE_LOW)
            .setName(getString(R.string.notification_channel_name))
            .setDescription(getString(R.string.notification_channel_description))
            .setShowBadge(false)
            .build()
        notificationManager.createNotificationChannel(channel)
    }

    private fun buildNotification(): Notification {
        val item = queueManager.currentItem
        val title = item?.title ?: item?.path?.substringAfterLast('/') ?: getString(R.string.app_name)
        val artist = item?.artist ?: getString(R.string.audio_no_metadata)
        val isPlaying = player?.isPlaying == true

        // Open player Activity
        val contentIntent = PendingIntent.getActivity(
            this, 0,
            Intent(this, UFMPlayerActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val dur = duration
        val pos = player?.currentPosition ?: 0L
        val timeDisplay = if (dur > 0 && dur < Long.MAX_VALUE) {
            formatTime(pos.toInt()) + " / " + formatTime(dur.toInt())
        } else ""

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(if (isPlaying) R.drawable.ic_pause else R.drawable.ic_play)
            .setContentTitle(title)
            .setContentText(artist)
            .setContentIntent(contentIntent)
            .setOngoing(isPlaying)
            .setShowWhen(false)
            // No MediaStyle — standard notification always renders progress + subText in expanded view
            // Actions: 0=play/pause, 1=next, 2=prev
            .addAction(
                if (isPlaying) R.drawable.ic_pause else R.drawable.ic_play,
                if (isPlaying) getString(R.string.mini_player_pause_content_desc) else getString(R.string.mini_player_play_content_desc),
                togglePendingIntent()
            )
            .addAction(R.drawable.ic_skip_next, "Skip", skipNextPendingIntent())
            .addAction(R.drawable.ic_skip_previous, "Previous", skipPrevPendingIntent())
            .setDeleteIntent(stopPendingIntent())
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)

        val currentArtwork = item?.path?.let { za.kilowatch.ultimatefilemanager.audio.AudioCoverHelper.getCachedArt(it) }
        if (currentArtwork != null) {
            builder.setLargeIcon(currentArtwork)
        }

        // Add seekbar + time for expanded notification
        if (dur > 0 && dur < Long.MAX_VALUE) {
            builder.setProgress(dur.toInt(), pos.toInt(), false)
        }
        // Show time display as subText (visible in expanded standard notifications)
        if (timeDisplay.isNotEmpty()) {
            builder.setSubText(timeDisplay)
        }

        return builder.build()
    }

    private fun updateNotification() {
        if (player != null) {
            val notification = buildNotification()
            if (isForegroundService) {
                postNotificationAsync(notification)
            } else {
                safeStartForeground(notification)
            }
        }
    }

    private fun showErrorNotification(message: String) {
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_network)
            .setContentTitle(getString(R.string.notification_error_network))
            .setContentText(message)
            .setAutoCancel(true)
            .setTimeoutAfter(5000)
            .build()
        notificationExecutor.execute {
            try {
                notificationManager.notify(NOTIFICATION_ID + 1, notification)
            } catch (_: Exception) {}
        }
    }

    // ── Pending Intents for Notification Actions ────────────────────

    private fun togglePendingIntent(): PendingIntent {
        return PendingIntent.getService(
            this, 1,
            Intent(this, UFMPlaybackService::class.java).setAction(ACTION_TOGGLE),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun skipNextPendingIntent(): PendingIntent {
        return PendingIntent.getService(
            this, 2,
            Intent(this, UFMPlaybackService::class.java).setAction(ACTION_SKIP_NEXT),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun skipPrevPendingIntent(): PendingIntent {
        return PendingIntent.getService(
            this, 3,
            Intent(this, UFMPlaybackService::class.java).setAction(ACTION_SKIP_PREV),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun stopPendingIntent(): PendingIntent {
        return PendingIntent.getService(
            this, 4,
            Intent(this, UFMPlaybackService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    // ── Intent Handling ─────────────────────────────────────────────

    private fun handlePlayAction(intent: Intent) {
        val initialPath = intent.getStringExtra("initialPath")
            ?: intent.getStringExtra("extra_file_path")
            ?: intent.data?.path
            ?: intent.dataString
            ?: run {
                GoRoLog.e("UFMPlaybackService", "handlePlayAction: no initialPath, extra_file_path, or data in intent")
                if (queueManager.isEmpty) {
                    safeStopForeground(true)
                    stopSelf()
                }
                return
            }
        // Prefer cache written by FileViewerRouter / UFMPlayerActivity (avoids TransactionTooLargeException)
        val cacheKey = intent.getStringExtra("playlistCacheKey")
            ?.takeIf { it.isNotBlank() }
            ?: intent.getStringExtra("serviceCacheKey")
            ?: ""
        val cachedList = PlaylistCache.get(cacheKey)
        val legacyList = intent.getStringArrayListExtra("playlist")
        val playlistFinal: ArrayList<String> = when {
            cachedList != null -> ArrayList(cachedList)
            legacyList != null -> legacyList
            else -> arrayListOf(initialPath)
        }
        val startIndex = playlistFinal.indexOf(initialPath).coerceAtLeast(0)
        val cachedSizes = PlaylistCache.getSizes(cacheKey) ?: emptyMap()
        externalVideoEngineActive = PlayerPreferencesManager.getEffectiveVideoEngineType(this) ==
            za.kilowatch.ultimatefilemanager.viewer.engine.VideoEngineType.MPV_PRO

        startPlayback(
            paths = playlistFinal,
            startIndex = startIndex,
            shareId = intent.getStringExtra("shareId"),
            shareHost = intent.getStringExtra("shareHost"),
            shareUsername = intent.getStringExtra("shareUsername"),
            shareName = intent.getStringExtra("shareName"),
            provider = intent.getStringExtra("provider"),
            remotePath = intent.getStringExtra(NetworkBrowserActivity.EXTRA_REMOTE_PATH),
            fileSize = intent.getLongExtra("initialSize", 0L),
            isServerMode = intent.getBooleanExtra("isServerMode", false),
            allowInsecureTls = intent.getBooleanExtra("allowInsecureTls", false),
            sizesMap = cachedSizes
        )
    }

    private fun handleStopAction() {
        failureTracker.reset()
        lastMetadataPath = null
        PlayerStateManager.clearState(this)
        queueManager.clear()
        stopSelf()
    }

    private fun serviceAlreadyStarted(): Boolean {
        return player != null
    }

    // ── Metadata Extraction ─────────────────────────────────────────

    private fun extractMetadata(item: QueueItem) {
        lastMetadataPath = item.path
        val isAudio = FileViewerRouter.isAudio(item.path.substringAfterLast('.', ""))
        val capturedShare = networkShare
        // For network video tracks, ExoPlayer/MPV already parses duration and tracks from the
        // single active stream — skip opening a second SMB/FTP connection via MediaMetadataRetriever.
        if (item.shareId != null && capturedShare != null && !isAudio) {
            return
        }
        metadataThread?.interrupt()
        metadataThread = Thread {
            // Check if cancelled before starting
            if (Thread.currentThread().isInterrupted) return@Thread
            var retriever: MediaMetadataRetriever? = null
            try {
                if (Thread.currentThread().isInterrupted) return@Thread
                retriever = MediaMetadataRetriever()

                if (item.shareId != null && capturedShare != null) {
                    // Network file
                    if (capturedShare.type == ShareType.GOOGLE_DRIVE || capturedShare.type == ShareType.ONEDRIVE) {
                        val (url, token) = if (capturedShare.type == ShareType.GOOGLE_DRIVE) {
                            GoogleDriveShareClient.getStreamingUrlAndTokenSync(capturedShare, item.path)
                        } else {
                            OnedriveShareClient.getStreamingUrlAndTokenSync(capturedShare, item.path)
                        }
                        retriever.setDataSource(url, mapOf("Authorization" to "Bearer $token"))
                    } else {
                        val randomAccessFile = buildRandomAccessFile(capturedShare, item.path, item.remotePath) ?: return@Thread
                        retriever.setDataSource(CommonMediaDataSource(randomAccessFile))
                    }
                } else {
                    val isSaf = za.kilowatch.ultimatefilemanager.storage.SafTreeManager.isSafPath(item.path) ||
                                za.kilowatch.ultimatefilemanager.storage.SafTreeManager.hasTreePermissionForPath(this, item.path) ||
                                item.path.startsWith("content://")
                    if (isSaf) {
                        val uri = if (item.path.startsWith("content://")) Uri.parse(item.path)
                        else za.kilowatch.ultimatefilemanager.storage.SafTreeManager.getDocumentUriForPath(this, item.path)
                        if (uri != null) {
                            retriever.setDataSource(this, uri)
                        } else {
                            retriever.setDataSource(item.path)
                        }
                    } else {
                        retriever.setDataSource(item.path)
                    }
                }

                val title = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
                val artist = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
                val album = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM)
                val durStr = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                var extractedDuration = durStr?.toLongOrNull() ?: 0L

                if (extractedDuration <= 0L && isCurrentLocal) {
                    try {
                        val f = File(item.path)
                        if (f.exists() && f.canRead()) {
                            val mi = za.kilowatch.ultimatefilemanager.media.FFmpegMediaHelper.getMediaInfo(f)
                            if (mi != null && mi.durationSec > 0L) {
                                extractedDuration = mi.durationSec * 1000L
                            }
                        }
                    } catch (_: Exception) {}
                }

                if (extractedDuration > 0L) {
                    cachedMediaDurationMs = extractedDuration
                }

                var artBytes = retriever.embeddedPicture
                if (artBytes == null && isAudio) {
                    if (networkShare != null) {
                        try {
                            val (effShare, effPath) = if (networkShare!!.type == za.kilowatch.ultimatefilemanager.network.ShareType.SMB && networkShare!!.isServerMode) {
                                val basePath = if (networkShare!!.remotePath.isNotEmpty()) networkShare!!.remotePath
                                else {
                                    val trimmed = item.path.trimStart('/')
                                    if (trimmed.contains('/')) "/" + trimmed.substringBefore('/') else "/$trimmed"
                                }
                                val eff = networkShare!!.copy(remotePath = basePath)
                                val prefix = basePath.trimStart('/')
                                val clean = item.path.trimStart('/')
                                val sub = when {
                                    clean.startsWith("$prefix/") -> clean.removePrefix("$prefix/")
                                    clean == prefix -> ""
                                    else -> clean
                                }
                                Pair(eff, sub)
                            } else {
                                Pair(networkShare!!, item.path)
                            }
                            if (item.path.endsWith(".flac", ignoreCase = true)) {
                                kotlinx.coroutines.runBlocking {
                                    val stream = when (effShare.type) {
                                        za.kilowatch.ultimatefilemanager.network.ShareType.SMB -> za.kilowatch.ultimatefilemanager.network.SmbShareClient.openInputStream(effShare, effPath, dedicated = false)
                                        za.kilowatch.ultimatefilemanager.network.ShareType.FTP -> za.kilowatch.ultimatefilemanager.network.FtpShareClient.openInputStream(effShare, effPath)
                                        za.kilowatch.ultimatefilemanager.network.ShareType.TV -> za.kilowatch.ultimatefilemanager.network.TvShareClient.openInputStream(effShare, effPath)
                                        za.kilowatch.ultimatefilemanager.network.ShareType.SFTP,
                                        za.kilowatch.ultimatefilemanager.network.ShareType.SCP -> za.kilowatch.ultimatefilemanager.network.SshShareClient.openInputStream(effShare, effPath)
                                        za.kilowatch.ultimatefilemanager.network.ShareType.ONEDRIVE -> za.kilowatch.ultimatefilemanager.network.OnedriveShareClient.openInputStream(effShare, effPath).first
                                        za.kilowatch.ultimatefilemanager.network.ShareType.GOOGLE_DRIVE -> za.kilowatch.ultimatefilemanager.network.GoogleDriveShareClient.openInputStream(effShare, effPath).first
                                        za.kilowatch.ultimatefilemanager.network.ShareType.DROPBOX -> za.kilowatch.ultimatefilemanager.network.DropboxShareClient.openInputStream(effShare, effPath).first
                                        za.kilowatch.ultimatefilemanager.network.ShareType.AWS_S3,
                                        za.kilowatch.ultimatefilemanager.network.ShareType.IDRIVE_E2 -> za.kilowatch.ultimatefilemanager.network.S3ShareClient.openInputStream(effShare, effPath).first
                                        za.kilowatch.ultimatefilemanager.network.ShareType.WEBDAV -> za.kilowatch.ultimatefilemanager.network.WebDavShareClient.openInputStream(effShare, effPath).first
                                        za.kilowatch.ultimatefilemanager.network.ShareType.NFS -> za.kilowatch.ultimatefilemanager.network.NfsShareClient.openInputStream(effShare, effPath)
                                        za.kilowatch.ultimatefilemanager.network.ShareType.DLNA -> za.kilowatch.ultimatefilemanager.network.DlnaShareClient.openInputStream(effShare, effPath)
                                    }
                                    stream.use { s ->
                                        artBytes = za.kilowatch.ultimatefilemanager.audio.AudioCoverHelper.extractFlacArtwork(s)
                                    }
                                }
                            }
                        } catch (e: Exception) {
                            GoRoLog.d("UFMPlaybackService", "Network audio art fallback failed: ${e.message}")
                        }
                    } else {
                        artBytes = za.kilowatch.ultimatefilemanager.audio.AudioCoverHelper.extractArtworkBytes(this, item.path)
                    }
                }

                val builder = MediaMetadata.Builder()
                title?.let { builder.setTitle(it) }
                artist?.let { builder.setArtist(it) }
                album?.let { builder.setAlbumTitle(it) }
                artBytes?.let {
                    builder.setArtworkData(it, MediaMetadata.PICTURE_TYPE_FRONT_COVER)
                    val bmp = za.kilowatch.ultimatefilemanager.audio.AudioCoverHelper.decodeSampledBitmap(it, 512)
                    if (bmp != null) {
                        za.kilowatch.ultimatefilemanager.audio.AudioCoverHelper.putCachedArt(item.path, bmp)
                    }
                }

                val metadata = builder.build()

                // Update queue item metadata in-place
                val current = queueManager.currentItem
                if (current != null && current.path == item.path) {
                    val updated = current.copy(
                        title = title ?: current.title,
                        artist = artist ?: current.artist,
                        album = album ?: current.album,
                        duration = if (extractedDuration > 0L) extractedDuration else current.duration
                    )
                    queueManager.replaceItem(queueManager.currentIndex, updated)
                } else {
                    val queue = queueManager.queue
                    val foundIdx = queue.indexOfFirst { it.path == item.path }
                    if (foundIdx >= 0) {
                        val target = queue[foundIdx]
                        val updated = target.copy(
                            title = title ?: target.title,
                            artist = artist ?: target.artist,
                            album = album ?: target.album,
                            duration = if (extractedDuration > 0L) extractedDuration else target.duration
                        )
                        queueManager.replaceItem(foundIdx, updated)
                    }
                }

                // Must access ExoPlayer, deliver callbacks, and update notification on main thread
                handler.post {
                    if (!alive.get() || queueManager.currentItem?.path != item.path) return@post
                    if (extractedDuration > 0L) {
                        cachedMediaDurationMs = extractedDuration
                        playbackCallback?.onProgressUpdate(player?.currentPosition ?: 0L, extractedDuration)
                    }
                    playbackCallback?.onMetadataChanged(metadata)
                    updateNotification()
                }

            } catch (e: Exception) {
                GoRoLog.d("UFMPlaybackService", "Metadata extraction skipped (non-fatal): ${e.message?.take(80)}")
            } finally {
                try { retriever?.release() } catch (_: Exception) {}
            }
        }.also { t -> t.name = "metadata-extract"; t.start() }
    }

    // ── Network Share Helpers ───────────────────────────────────────

    private fun buildNetworkShare(
        shareId: String?,
        shareHost: String?,
        shareUsername: String?,
        shareName: String?,
        provider: String,
        remotePathFromIntent: String? = null,
        isServerMode: Boolean = false,
        allowInsecureTls: Boolean = false
    ): NetworkShare? {
        // First try to look up the full share from the repository (includes password, port, domain, etc.)
        if (!shareId.isNullOrEmpty()) {
            val repo = NetworkShareRepository.getInstance(this)
            val allShares = repo.getAll()
            val repoShare = allShares.firstOrNull { it.id == shareId }
            if (repoShare != null) {
                // Server-mode shares: the browser's in-memory remotePath reflects the user's current
                // navigation (e.g. "PrivateDL"), but the stored value may be empty. Override it.
                val resolved = if (repoShare.isServerMode && !remotePathFromIntent.isNullOrEmpty()) {
                    repoShare.copy(remotePath = remotePathFromIntent)
                } else repoShare
                return resolved
            }

            // Also check OnlineStorageRepository
            val onlineRepo = za.kilowatch.ultimatefilemanager.network.OnlineStorageRepository.getInstance(this)
            val online = onlineRepo.getById(shareId)
            if (online != null) {
                return online.toNetworkShare()
            }
        }

        // Fallback: create from extras
        val type = try { ShareType.valueOf(provider) } catch (_: Exception) {
            return null
        }

        return NetworkShare(
            id = shareId ?: "",
            name = shareName ?: "",
            host = shareHost ?: "",
            username = shareUsername ?: "",
            type = type,
            remotePath = remotePathFromIntent ?: "",
            port = 0,
            isServerMode = isServerMode,
            allowInsecureTls = allowInsecureTls
        )
    }

    /**
     * Strips the share-name prefix from [path] for server-mode SMB shares.
     * In server-mode, [share.remotePath] already encodes the share name (e.g. "/MM"),
     * and the file path includes it as a leading segment too. This matches the
     * [stripSharePrefix] logic in NetworkBrowserActivity to avoid duplicate path segments.
     */
    private fun stripSharePrefix(share: NetworkShare, path: String): String {
        // Server-mode SMB shares encode the share name in remotePath (e.g. "/MM").
        // File paths include this as a leading segment — strip it to avoid
        // duplication when splitSharePath extracts the shareName.
        if (!share.isServerMode || share.remotePath.isEmpty()) return path
        val prefix = share.remotePath.trimStart('/')
        val clean = path.trimStart('/')
        return when {
            clean.startsWith("$prefix/") -> clean.removePrefix("$prefix/")
            clean == prefix              -> ""
            else                         -> clean
        }
    }

    private fun buildRandomAccessFile(
        share: NetworkShare,
        path: String,
        shareRootOverride: String? = null
    ): IRandomAccessFile? {
        return try {
            val resolved = SmbPathResolver.resolve(share, shareRootOverride, path)
            when (resolved.share.type) {
                ShareType.SMB -> SmbShareClient.openRandomAccessFile(resolved.share, resolved.filePath)
                ShareType.FTP -> FtpShareClient.openRandomAccessFile(resolved.share, resolved.filePath)
                ShareType.SFTP, ShareType.SCP -> SshShareClient.openRandomAccessFile(resolved.share, resolved.filePath)
                ShareType.NFS -> NfsShareClient.openRandomAccessFile(resolved.share, resolved.filePath)
                ShareType.DLNA -> DlnaShareClient.openRandomAccessFile(resolved.share, resolved.filePath)
                ShareType.WEBDAV -> WebDavShareClient.openRandomAccessFile(resolved.share, resolved.filePath, initialFileSize)
                ShareType.GOOGLE_DRIVE -> GoogleDriveShareClient.openRandomAccessFile(resolved.share, resolved.filePath)
                ShareType.ONEDRIVE -> OnedriveShareClient.openRandomAccessFile(resolved.share, resolved.filePath)
                ShareType.DROPBOX -> DropboxShareClient.openRandomAccessFile(resolved.share, resolved.filePath)
                ShareType.AWS_S3, ShareType.IDRIVE_E2 -> S3ShareClient.openRandomAccessFile(resolved.share, resolved.filePath)
                else -> null
            }
        } catch (e: Exception) {
            GoRoLog.e("UFMPlaybackService", "Failed to open remote file: $path", e)
            null
        }
    }

    // ── Headset Plug Detection ──────────────────────────────────────

    private val headsetReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) {
                pause()
            }
        }
    }

    private fun registerHeadsetPlugReceiver() {
        val filter = IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(headsetReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(headsetReceiver, filter)
        }
    }

    private fun unregisterHeadsetPlugReceiver() {
        try { unregisterReceiver(headsetReceiver) } catch (_: Exception) {}
    }

    // ── Helpers ─────────────────────────────────────────────────────

    private fun formatTime(ms: Int): String {
        if (ms < 0) return "0:00"
        var s = ms / 1000
        val m = s / 60
        s %= 60
        return String.format("%d:%02d", m, s)
    }

    // ── Periodic notification progress updater ─────────────────────

    private val notificationUpdater = object : Runnable {
        override fun run() {
            if (player?.isPlaying == true) {
                try {
                    postNotificationAsync(buildNotification())
                } catch (e: Exception) {
                    GoRoLog.e("UFMPlaybackService", "notificationUpdater error", e)
                }
                handler.postDelayed(this, 1000) // Update every 1 second
            }
        }
    }

    /** Start the periodic notification progress updates. */
    private fun startNotificationUpdates() {
        handler.removeCallbacks(notificationUpdater)
        handler.postDelayed(notificationUpdater, 5000)
    }

    /** Stop the periodic notification progress updates. */
    private fun stopNotificationUpdates() {
        handler.removeCallbacks(notificationUpdater)
    }

    private val handler = android.os.Handler(android.os.Looper.getMainLooper())
}
