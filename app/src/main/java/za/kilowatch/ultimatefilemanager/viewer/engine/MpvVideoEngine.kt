package za.kilowatch.ultimatefilemanager.viewer.engine

import android.content.BroadcastReceiver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.view.SurfaceHolder
import android.view.SurfaceView
import za.kilowatch.ultimatefilemanager.network.NetworkHttpProxyServer
import za.kilowatch.ultimatefilemanager.network.SmbPathResolver
import za.kilowatch.ultimatefilemanager.settings.PlayerPreferencesManager
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.ln

/**
 * MPV Pro Engine powered by libmpv 0.41.0 + libass 0.17.5 via [MpvNativeBridge].
 *
 * Streams local files directly, SAF URIs via `fd://`, and all UFM network/cloud
 * shares via [NetworkHttpProxyServer] (seekable 127.0.0.1 HTTP Range proxy).
 */
class MpvVideoEngine(context: Context) : VideoPlaybackEngine {

    private val appContext: Context = context.applicationContext
    private val ioExecutor = Executors.newSingleThreadExecutor()
    private val loadGeneration = AtomicLong(0L)
    private val tempSubFiles = mutableListOf<File>()

    override val engineType: VideoEngineType = VideoEngineType.MPV_PRO
    override val supportsDualSubtitles: Boolean = true
    override val supportsHdrToneMapping: Boolean = true
    override val supportsDebanding: Boolean = true
    override val supportsShaders: Boolean = true
    override val supportsPictureAdjustments: Boolean = true
    override val supportsAudioDelay: Boolean = true

    private val mainHandler = Handler(Looper.getMainLooper())
    private var callback: VideoPlaybackEngine.Callback? = null
    private var surfaceView: SurfaceView? = null
    private var surfaceHolderCallback: SurfaceHolder.Callback? = null

    private var initialized = false
    private var isSurfaceAttached = false
    private var pendingRequest: MediaSourceRequest? = null
    private var pendingStartPositionMs: Long = 0L
    private var currentPfd: ParcelFileDescriptor? = null
    private var currentProxyUuid: String? = null
    @Volatile
    private var latestRequestedProxyUuid: String? = null
    private var hasLoadedCurrentFile = false
    private var fallbackTriggeredForCurrentLoad = false
    private var startupWatchdogRunnable: Runnable? = null
    private var noVideoWatchdogRunnable: Runnable? = null
    private var noVideoRecoveryStage: Int = 0
    @Volatile
    private var voConfigured: Boolean = false
    private var lastVideoWidth: Int = 0
    private var lastVideoHeight: Int = 0
    private var currentDecoderMode: DecoderMode = DecoderMode.AUTO
    private var hasActiveShaders: Boolean = false
    private var configuredRendererMode: MpvRendererMode = MpvRendererMode.AUTO
    private var deviceHasVulkan: Boolean = false
    private var activeVo: String = "gpu"
    private var activeGpuApi: String = "opengl"
    @Volatile
    private var rendererDowngradedForSession: Boolean = false
    @Volatile
    private var rendererDowngradePending: Boolean = false
    private var swRetryAttemptedForCurrentLoad: Boolean = false
    private var watchdogExtendedForBuffering: Boolean = false
    private var pendingReplaceEndFile: Boolean = false
    @Volatile
    var lastFallbackIndicatesDeviceUnsupported: Boolean = false
        private set
    private var lastLoadedRequest: MediaSourceRequest? = null
    @Volatile
    private var mutedForPreload = false
    @Volatile
    private var userMuted = false

    private var cachedPositionMs: Long = 0L
    private var cachedDurationMs: Long = 0L
    private var cachedPlaying: Boolean = false
    private var cachedSpeed: Float = 1.0f
    private var cachedAudioDelayMs: Long = 0L
    private var cachedSubDelayMs: Long = 0L
    private var cachedVolumePercent: Int = 100
    private var cachedChapters: List<ChapterInfo> = emptyList()

    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private var audioFocusRequest: AudioFocusRequest? = null
    private var pausedByAudioFocus = false
    private var noisyReceiverRegistered = false

    private val noisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) {
                pause()
            }
        }
    }

    private val audioFocusListener = AudioManager.OnAudioFocusChangeListener { change ->
        when (change) {
            AudioManager.AUDIOFOCUS_LOSS -> {
                pausedByAudioFocus = false
                pause()
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                if (cachedPlaying) {
                    pausedByAudioFocus = true
                    pause()
                }
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                if (initialized) {
                    MpvNativeBridge.setPropertyString("volume", (cachedVolumePercent * 0.3f).toInt().toString())
                }
            }
            AudioManager.AUDIOFOCUS_GAIN -> {
                if (initialized) {
                    MpvNativeBridge.setPropertyString("volume", cachedVolumePercent.toString())
                }
                if (pausedByAudioFocus) {
                    pausedByAudioFocus = false
                    play()
                }
            }
        }
    }

    private val mpvListener = object : MpvNativeBridge.EventListener {
        override fun onEvent(eventId: Int) {
            mainHandler.post {
                if (!initialized) return@post
                when (eventId) {
                    MpvNativeBridge.MPV_EVENT_FILE_LOADED -> {
                        pendingReplaceEndFile = false
                        hasLoadedCurrentFile = true
                        val durSec = MpvNativeBridge.getPropertyString("duration")?.toDoubleOrNull()
                        if (durSec != null && durSec > 0.0) {
                            cachedDurationMs = (durSec * 1000.0).toLong()
                            cancelStartupWatchdog()
                            callback?.onPositionChanged(cachedPositionMs, cachedDurationMs)
                        }
                        refreshTracksAndChapters()
                        val trackListJson = MpvNativeBridge.getPropertyString("track-list")
                        val hasRealVideo = MpvNativeBridge.hasRealVideoTrack(trackListJson)
                        val videoCodec = MpvNativeBridge.getPropertyString("video-codec")
                        val vid = MpvNativeBridge.getPropertyString("vid")
                        val videoTrackEnabled = !vid.equals("no", ignoreCase = true)
                        if (MpvCodecFailureDetector.isLoadedVideoTrackMissingDecoder(
                                hasRealVideo,
                                videoCodec,
                                videoTrackEnabled
                            ) && !fallbackTriggeredForCurrentLoad
                        ) {
                            triggerFallbackOnce("MPV could not initialize a video decoder")
                            return@post
                        }
                        val startMs = pendingStartPositionMs
                        if (startMs > 0L) {
                            pendingStartPositionMs = 0L
                            seekTo(startMs)
                        }
                        callback?.onReady(cachedDurationMs)
                        if (!(voConfigured && lastVideoWidth > 0 && lastVideoHeight > 0)) {
                            scheduleNoVideoWatchdog(loadGeneration.get())
                        }
                    }
                    MpvNativeBridge.MPV_EVENT_PLAYBACK_RESTART -> {
                        if (!(voConfigured && lastVideoWidth > 0 && lastVideoHeight > 0)) {
                            scheduleNoVideoWatchdog(loadGeneration.get())
                        }
                    }
                    MpvNativeBridge.MPV_EVENT_VIDEO_RECONFIG -> {
                        val w = MpvNativeBridge.getPropertyString("video-params/w")?.toIntOrNull() ?: 0
                        val h = MpvNativeBridge.getPropertyString("video-params/h")?.toIntOrNull() ?: 0
                        val configured = MpvNativeBridge.getPropertyString("vo-configured")
                        voConfigured = configured == "true" || configured == "yes"
                        lastVideoWidth = w
                        lastVideoHeight = h
                        if (w > 0 && h > 0) {
                            callback?.onVideoSizeChanged(w, h)
                            if (voConfigured) {
                                cancelNoVideoWatchdog()
                            }
                        }
                    }
                    MpvNativeBridge.MPV_EVENT_END_FILE -> {
                        handleEndFile(MpvNativeBridge.MPV_END_FILE_REASON_EOF, 0)
                    }
                }
            }
        }

        override fun onEndFile(reason: Int, error: Int) {
            mainHandler.post {
                if (!initialized) return@post
                handleEndFile(reason, error)
            }
        }

        override fun onPropertyString(name: String, value: String?) {
            mainHandler.post {
                if (!initialized) return@post
                when (name) {
                    "time-pos" -> {
                        val sec = value?.toDoubleOrNull() ?: return@post
                        cachedPositionMs = (sec * 1000.0).toLong().coerceAtLeast(0L)
                        if (cachedPositionMs > 0L && cachedDurationMs > 0L) {
                            cancelStartupWatchdog()
                        }
                        callback?.onPositionChanged(cachedPositionMs, cachedDurationMs)
                    }
                    "duration" -> {
                        val sec = value?.toDoubleOrNull() ?: return@post
                        cachedDurationMs = (sec * 1000.0).toLong().coerceAtLeast(0L)
                        if (cachedDurationMs > 0L) {
                            cancelStartupWatchdog()
                        }
                        callback?.onPositionChanged(cachedPositionMs, cachedDurationMs)
                    }
                    "pause" -> {
                        val paused = value == "true" || value == "yes"
                        cachedPlaying = !paused
                        if (!paused && hasLoadedCurrentFile && !(voConfigured && lastVideoWidth > 0 && lastVideoHeight > 0)) {
                            scheduleNoVideoWatchdog(loadGeneration.get())
                        }
                        callback?.onPlayingChanged(cachedPlaying)
                    }
                    "paused-for-cache" -> {
                        val buffering = value == "true" || value == "yes"
                        if (!buffering && hasLoadedCurrentFile && !(voConfigured && lastVideoWidth > 0 && lastVideoHeight > 0)) {
                            scheduleNoVideoWatchdog(loadGeneration.get())
                        }
                        callback?.onBufferingChanged(buffering)
                    }
                    "track-list/count", "chapter-list/count" -> {
                        refreshTracksAndChapters()
                    }
                    "vo-configured" -> {
                        voConfigured = value == "true" || value == "yes"
                        if (voConfigured && lastVideoWidth > 0 && lastVideoHeight > 0) {
                            cancelNoVideoWatchdog()
                        }
                    }
                    "video-params/w", "video-params/h" -> {
                        val w = MpvNativeBridge.getPropertyString("video-params/w")?.toIntOrNull() ?: 0
                        val h = MpvNativeBridge.getPropertyString("video-params/h")?.toIntOrNull() ?: 0
                        lastVideoWidth = w
                        lastVideoHeight = h
                        if (w > 0 && h > 0) {
                            if (voConfigured) {
                                cancelNoVideoWatchdog()
                            }
                            callback?.onVideoSizeChanged(w, h)
                        }
                    }
                }
            }
        }

        override fun onLog(prefix: String, level: String, text: String) {
            val trimmed = text.trim()
            if (trimmed.isEmpty()) return
            when (level) {
                "fatal", "error" -> android.util.Log.e("MpvEngine", "[$prefix/$level] $trimmed")
                "warn" -> android.util.Log.w("MpvEngine", "[$prefix/$level] $trimmed")
            }
            if (level == "error" || level == "fatal") {
                val lower = "$prefix $trimmed".lowercase(Locale.ROOT)
                if (lower.contains("shader") || lower.contains("glsl") || lower.contains("hook")) {
                    mainHandler.post {
                        callback?.onShaderError(trimmed)
                    }
                } else if (
                    prefix.startsWith("vo") ||
                    prefix.startsWith("libplacebo") ||
                    prefix.startsWith("vk") ||
                    lower.contains("video_out") ||
                    lower.contains("no video output") ||
                    lower.contains("could not initialize video") ||
                    lower.contains("error opening/initializing the selected video_out") ||
                    lower.contains("egl failed") ||
                    lower.contains("anativewindow") ||
                    (lower.contains("vulkan") && (level == "fatal" || lower.contains("failed") || lower.contains("error")))
                ) {
                    if (!rendererDowngradedForSession && (activeVo != "gpu" || activeGpuApi != "opengl")) {
                        rendererDowngradedForSession = true
                        rendererDowngradePending = true
                        if (configuredRendererMode == MpvRendererMode.AUTO) {
                            PlayerPreferencesManager.setMpvOpenGlFallbackRequired(appContext, true)
                        }
                        android.util.Log.w("MpvEngine", "Downgrading MPV renderer to vo=gpu + opengl after error: [$prefix] $trimmed")
                        mainHandler.post {
                            if (!initialized) {
                                rendererDowngradePending = false
                                return@post
                            }
                            activeVo = "gpu"
                            activeGpuApi = "opengl"
                            MpvNativeBridge.setPropertyString("vo", "null")
                            MpvNativeBridge.setPropertyString("gpu-api", "opengl")
                            MpvNativeBridge.setPropertyString("opengl-es", "yes")
                            val rect = surfaceView?.holder?.surfaceFrame
                            if (rect != null && rect.width() > 0 && rect.height() > 0) {
                                MpvNativeBridge.setPropertyString("android-surface-size", "${rect.width()}x${rect.height()}")
                            }
                            if (isSurfaceAttached) {
                                MpvNativeBridge.setPropertyString("vo", "gpu")
                            }
                            rendererDowngradePending = false
                            val req = lastLoadedRequest
                            if (!hasLoadedCurrentFile && !fallbackTriggeredForCurrentLoad && req != null) {
                                loadResolvedMedia(req)
                            }
                        }
                    } else if (level == "fatal") {
                        // Ignore trailing fatal logs from the just-abandoned gpu-next/libplacebo/vulkan attempt
                        // while transitioning to vo=gpu + opengl.
                        val isStaleGpuNextLog = rendererDowngradePending ||
                            (activeVo == "gpu" && (prefix.contains("gpu-next") || prefix.contains("libplacebo") || prefix.contains("vk") || lower.contains("vulkan")))
                        if (!isStaleGpuNextLog) {
                            mainHandler.post {
                                triggerFallbackOnce("MPV GPU fatal error: $trimmed")
                            }
                        }
                    }
                } else if (MpvCodecFailureDetector.isUnrecoverableVideoDecoderError(prefix, level, trimmed)) {
                    val gen = loadGeneration.get()
                    mainHandler.post {
                        if (!initialized || fallbackTriggeredForCurrentLoad || gen != loadGeneration.get()) return@post
                        val trackListJson = MpvNativeBridge.getPropertyString("track-list")
                        if (trackListJson.isNullOrBlank() || MpvNativeBridge.hasRealVideoTrack(trackListJson)) {
                            triggerFallbackOnce("MPV has no decoder for video codec: $trimmed")
                        }
                    }
                }
            }
        }
    }

    override fun initialize(callback: VideoPlaybackEngine.Callback): Boolean {
        this.callback = callback
        if (!MpvNativeBridge.isAvailable()) {
            lastFallbackIndicatesDeviceUnsupported = MpvNativeBridge.lastLoadFailureWasLinkError
            callback.onEngineFallbackRequired("MPV native libraries are not available on this ABI")
            return false
        }
        if (!MpvNativeBridge.create()) {
            callback.onEngineFallbackRequired("Failed to create MPV context")
            return false
        }

        // Prepare libass font directory + fallback subfont.ttf (Android has no Fontconfig)
        val configDir = ensureMpvFontConfigDir()
        applyBaselineMpvOptions(configDir, useConfigFile = true)

        var rc = MpvNativeBridge.init()
        if (rc < 0 && configDir != null) {
            val confFile = File(configDir, "mpv.conf")
            if (confFile.isFile && confFile.length() > 0L) {
                android.util.Log.w("MpvEngine", "mpv_initialize failed ($rc) with custom mpv.conf — backing up and retrying with defaults")
                runCatching { confFile.renameTo(File(configDir, "mpv.conf.bak")) }
                MpvNativeBridge.destroy()
                if (MpvNativeBridge.create()) {
                    applyBaselineMpvOptions(configDir, useConfigFile = false)
                    rc = MpvNativeBridge.init()
                    if (rc >= 0) {
                        mainHandler.post {
                            android.widget.Toast.makeText(
                                appContext,
                                za.kilowatch.ultimatefilemanager.R.string.player_mpv_conf_reset_toast,
                                android.widget.Toast.LENGTH_LONG
                            ).show()
                        }
                    }
                }
            }
        }
        if (rc < 0) {
            MpvNativeBridge.destroy()
            callback.onEngineFallbackRequired("MPV initialization returned error $rc")
            return false
        }

        initialized = true
        MpvNativeBridge.addListener(mpvListener)
        MpvNativeBridge.observeProperty("time-pos", MpvNativeBridge.MPV_FORMAT_DOUBLE)
        MpvNativeBridge.observeProperty("duration", MpvNativeBridge.MPV_FORMAT_DOUBLE)
        MpvNativeBridge.observeProperty("pause", MpvNativeBridge.MPV_FORMAT_FLAG)
        MpvNativeBridge.observeProperty("paused-for-cache", MpvNativeBridge.MPV_FORMAT_FLAG)
        MpvNativeBridge.observeProperty("video-params/w", MpvNativeBridge.MPV_FORMAT_INT64)
        MpvNativeBridge.observeProperty("video-params/h", MpvNativeBridge.MPV_FORMAT_INT64)
        MpvNativeBridge.observeProperty("vo-configured", MpvNativeBridge.MPV_FORMAT_FLAG)
        MpvNativeBridge.observeProperty("track-list/count", MpvNativeBridge.MPV_FORMAT_INT64)
        MpvNativeBridge.observeProperty("chapter-list/count", MpvNativeBridge.MPV_FORMAT_INT64)

        registerNoisyReceiver()
        return true
    }

    private fun applyBaselineMpvOptions(configDir: File?, useConfigFile: Boolean) {
        if (configDir != null && useConfigFile) {
            MpvNativeBridge.setOptionString("config", "yes")
            MpvNativeBridge.setOptionString("config-dir", configDir.absolutePath)
        } else {
            MpvNativeBridge.setOptionString("config", "no")
            if (configDir != null) {
                val subfont = File(configDir, "subfont.ttf")
                if (subfont.isFile) {
                    MpvNativeBridge.setOptionString("sub-font", subfont.absolutePath)
                }
            }
        }
        MpvNativeBridge.setOptionString("sub-fonts-dir", "/system/fonts")
        MpvNativeBridge.setOptionString("osd-fonts-dir", "/system/fonts")
        MpvNativeBridge.setOptionString("sub-font-provider", "none")

        // Baseline Android MPV options (LGPL-safe, configurable gpu-next/gpu + Vulkan/OpenGL ES, MediaCodec HW-first, libass enabled)
        MpvNativeBridge.setOptionString("vo", "null") // Switched to activeVo when surface attaches
        MpvNativeBridge.setOptionString("gpu-context", "android")
        MpvNativeBridge.setOptionString("ao", "audiotrack,aaudio,opensles")
        MpvNativeBridge.setOptionString("hwdec", "mediacodec,mediacodec-copy")
        MpvNativeBridge.setOptionString("hwdec-codecs", "h264,hevc,mpeg4,mpeg2video,vp8,vp9,av1")
        MpvNativeBridge.setOptionString("network-timeout", "15")
        MpvNativeBridge.setOptionString("sub-auto", "fuzzy")
        MpvNativeBridge.setOptionString("sub-ass", "yes")
        MpvNativeBridge.setOptionString("sub-visibility", "yes")
        MpvNativeBridge.setOptionString("volume-max", "200")
        MpvNativeBridge.setOptionString("keep-open", "no")
        MpvNativeBridge.setOptionString("demuxer-max-bytes", "64MiB")
        MpvNativeBridge.setOptionString("demuxer-max-back-bytes", "32MiB")
    }

    override fun attachSurface(surfaceView: SurfaceView) {
        this.surfaceView = surfaceView
        val holder = surfaceView.holder
        surfaceHolderCallback?.let { holder.removeCallback(it) }

        val cb = object : SurfaceHolder.Callback {
            override fun surfaceCreated(h: SurfaceHolder) {
                if (!initialized) return
                MpvNativeBridge.attachSurface(h.surface)
                val rect = h.surfaceFrame
                if (rect.width() > 0 && rect.height() > 0) {
                    MpvNativeBridge.setPropertyString("android-surface-size", "${rect.width()}x${rect.height()}")
                }
                MpvNativeBridge.setPropertyString("gpu-api", activeGpuApi)
                MpvNativeBridge.setPropertyString("opengl-es", if (activeGpuApi == "opengl") "yes" else "no")
                MpvNativeBridge.setPropertyString("vo", activeVo)
                isSurfaceAttached = true
                pendingRequest?.let { req ->
                    pendingRequest = null
                    loadResolvedMedia(req)
                } ?: run {
                    if (hasLoadedCurrentFile && !(voConfigured && lastVideoWidth > 0 && lastVideoHeight > 0)) {
                        scheduleNoVideoWatchdog(loadGeneration.get())
                    }
                }
            }

            override fun surfaceChanged(h: SurfaceHolder, format: Int, width: Int, height: Int) {
                if (!initialized) return
                MpvNativeBridge.setPropertyString("android-surface-size", "${width}x${height}")
            }

            override fun surfaceDestroyed(h: SurfaceHolder) {
                if (this@MpvVideoEngine.surfaceView?.holder !== h) return
                isSurfaceAttached = false
                if (!initialized) return
                MpvNativeBridge.setPropertyString("vo", "null")
                MpvNativeBridge.detachSurface()
            }
        }
        surfaceHolderCallback = cb
        holder.addCallback(cb)

        // If surface is already valid, attach immediately
        if (holder.surface != null && holder.surface.isValid && initialized) {
            MpvNativeBridge.attachSurface(holder.surface)
            MpvNativeBridge.setPropertyString("gpu-api", activeGpuApi)
            MpvNativeBridge.setPropertyString("opengl-es", if (activeGpuApi == "opengl") "yes" else "no")
            MpvNativeBridge.setPropertyString("vo", activeVo)
            val rect = holder.surfaceFrame
            if (rect.width() > 0 && rect.height() > 0) {
                MpvNativeBridge.setPropertyString("android-surface-size", "${rect.width()}x${rect.height()}")
            }
            isSurfaceAttached = true
            pendingRequest?.let { req ->
                pendingRequest = null
                loadResolvedMedia(req)
            }
        }
    }

    override fun detachSurface() {
        surfaceView?.holder?.let { h ->
            surfaceHolderCallback?.let { h.removeCallback(it) }
        }
        surfaceHolderCallback = null
        surfaceView = null
        isSurfaceAttached = false
        if (initialized) {
            MpvNativeBridge.setPropertyString("vo", "null")
            MpvNativeBridge.detachSurface()
        }
    }

    override fun loadMedia(request: MediaSourceRequest) {
        cachedAudioDelayMs = 0L
        cachedSubDelayMs = 0L
        cachedPositionMs = 0L
        cachedDurationMs = 0L
        cachedChapters = emptyList()
        pendingReplaceEndFile = hasLoadedCurrentFile
        hasLoadedCurrentFile = false
        fallbackTriggeredForCurrentLoad = false
        swRetryAttemptedForCurrentLoad = false
        watchdogExtendedForBuffering = false
        lastFallbackIndicatesDeviceUnsupported = false
        voConfigured = false
        lastVideoWidth = 0
        lastVideoHeight = 0
        noVideoRecoveryStage = 0
        cancelNoVideoWatchdog()
        lastLoadedRequest = request
        pendingStartPositionMs = request.startPositionMs
        if (initialized && isSurfaceAttached) {
            pendingRequest = null
            loadResolvedMedia(request)
        } else {
            pendingRequest = request
        }
    }

    private fun scheduleStartupWatchdog(expectedGen: Long) {
        cancelStartupWatchdog()
        val runnable = object : Runnable {
            override fun run() {
                if (!initialized || fallbackTriggeredForCurrentLoad) return
                if (loadGeneration.get() != expectedGen) return
                val liveDurMs = ((MpvNativeBridge.getPropertyString("duration")?.toDoubleOrNull() ?: 0.0) * 1000.0).toLong()
                if (liveDurMs > 0L && (hasLoadedCurrentFile || cachedPositionMs > 0L)) {
                    cachedDurationMs = liveDurMs
                    callback?.onPositionChanged(cachedPositionMs, cachedDurationMs)
                    return
                }
                if (cachedDurationMs <= 0L && cachedPositionMs <= 0L) {
                    val pausedForCache = MpvNativeBridge.getPropertyString("paused-for-cache") == "yes"
                    val demuxCacheSec = MpvNativeBridge.getPropertyString("demuxer-cache-duration")?.toDoubleOrNull() ?: 0.0
                    val isNetworkSource = lastLoadedRequest?.networkShare != null
                    if ((pausedForCache || demuxCacheSec > 0.0 || isNetworkSource) && !watchdogExtendedForBuffering) {
                        watchdogExtendedForBuffering = true
                        mainHandler.postDelayed(this, 14_000L)
                        return
                    }
                    trySoftwareDecodeFallbackOrTrigger("MPV playback stalled at 0:00 (no duration/frames)")
                }
            }
        }
        startupWatchdogRunnable = runnable
        mainHandler.postDelayed(runnable, 6_000L)
    }

    private fun cancelStartupWatchdog() {
        startupWatchdogRunnable?.let { mainHandler.removeCallbacks(it) }
        startupWatchdogRunnable = null
    }

    private fun scheduleNoVideoWatchdog(expectedGen: Long) {
        cancelNoVideoWatchdog()
        val runnable = Runnable {
            noVideoWatchdogRunnable = null
            if (!initialized || fallbackTriggeredForCurrentLoad || !isSurfaceAttached) return@Runnable
            if (loadGeneration.get() != expectedGen) return@Runnable
            val isPaused = MpvNativeBridge.getPropertyString("pause").let { it == "true" || it == "yes" }
            val isBuffering = MpvNativeBridge.getPropertyString("paused-for-cache").let { it == "true" || it == "yes" }
            if (isPaused || isBuffering) {
                return@Runnable
            }
            val liveVoConfigured = MpvNativeBridge.getPropertyString("vo-configured").let { it == "true" || it == "yes" }
            val liveW = MpvNativeBridge.getPropertyString("video-params/w")?.toIntOrNull() ?: 0
            val liveH = MpvNativeBridge.getPropertyString("video-params/h")?.toIntOrNull() ?: 0
            voConfigured = liveVoConfigured
            if (liveW > 0) lastVideoWidth = liveW
            if (liveH > 0) lastVideoHeight = liveH
            if (liveVoConfigured && liveW > 0 && liveH > 0) {
                return@Runnable
            }
            val trackListJson = MpvNativeBridge.getPropertyString("track-list")
            if (!MpvNativeBridge.hasRealVideoTrack(trackListJson)) {
                return@Runnable
            }
            val currentHwdec = MpvNativeBridge.getPropertyString("hwdec") ?: ""
            when {
                noVideoRecoveryStage == 0 &&
                    (currentDecoderMode == DecoderMode.AUTO || currentDecoderMode == DecoderMode.HW) &&
                    !hasActiveShaders &&
                    currentHwdec != "mediacodec-copy" &&
                    !swRetryAttemptedForCurrentLoad -> {
                    noVideoRecoveryStage = 1
                    android.util.Log.w("MpvEngine", "No video output after 3s — silently switching hwdec to mediacodec-copy")
                    MpvNativeBridge.setPropertyString("hwdec", "mediacodec-copy")
                    MpvNativeBridge.command("seek", "0", "relative+exact")
                    scheduleNoVideoWatchdog(expectedGen)
                }
                noVideoRecoveryStage <= 1 && (activeVo != "gpu" || activeGpuApi != "opengl") -> {
                    noVideoRecoveryStage = 2
                    rendererDowngradedForSession = true
                    if (configuredRendererMode == MpvRendererMode.AUTO) {
                        PlayerPreferencesManager.setMpvOpenGlFallbackRequired(appContext, true)
                    }
                    android.util.Log.w("MpvEngine", "No video output after 3s — silently downgrading renderer to vo=gpu + opengl")
                    activeVo = "gpu"
                    activeGpuApi = "opengl"
                    MpvNativeBridge.setPropertyString("vo", "null")
                    MpvNativeBridge.setPropertyString("gpu-api", "opengl")
                    MpvNativeBridge.setPropertyString("opengl-es", "yes")
                    val rect = surfaceView?.holder?.surfaceFrame
                    if (rect != null && rect.width() > 0 && rect.height() > 0) {
                        MpvNativeBridge.setPropertyString("android-surface-size", "${rect.width()}x${rect.height()}")
                    }
                    if (isSurfaceAttached) {
                        MpvNativeBridge.setPropertyString("vo", "gpu")
                    }
                    scheduleNoVideoWatchdog(expectedGen)
                }
                noVideoRecoveryStage <= 2 -> {
                    noVideoRecoveryStage = 3
                    trySoftwareDecodeFallbackOrTrigger("MPV no video output detected")
                }
                else -> {
                    triggerFallbackOnce("MPV no video output after recovery ladder")
                }
            }
        }
        noVideoWatchdogRunnable = runnable
        mainHandler.postDelayed(runnable, 3_000L)
    }

    private fun cancelNoVideoWatchdog() {
        noVideoWatchdogRunnable?.let { mainHandler.removeCallbacks(it) }
        noVideoWatchdogRunnable = null
    }

    private fun trySoftwareDecodeFallbackOrTrigger(reason: String) {
        val req = lastLoadedRequest
        if (initialized &&
            isSurfaceAttached &&
            req != null &&
            currentDecoderMode != DecoderMode.SW &&
            !swRetryAttemptedForCurrentLoad
        ) {
            swRetryAttemptedForCurrentLoad = true
            watchdogExtendedForBuffering = false
            pendingReplaceEndFile = hasLoadedCurrentFile
            hasLoadedCurrentFile = false
            voConfigured = false
            lastVideoWidth = 0
            lastVideoHeight = 0
            cancelNoVideoWatchdog()
            android.util.Log.w("MpvEngine", "MPV hardware/auto decode failed ($reason) — retrying with hwdec=no")
            MpvNativeBridge.setPropertyString("hwdec", "no")
            callback?.onSoftwareDecodeFallback(reason)
            if (cachedPositionMs > 0L) {
                pendingStartPositionMs = cachedPositionMs
            }
            loadResolvedMedia(req)
            return
        }
        triggerFallbackOnce(reason)
    }

    private fun triggerFallbackOnce(reason: String) {
        if (fallbackTriggeredForCurrentLoad) return
        fallbackTriggeredForCurrentLoad = true
        cancelStartupWatchdog()
        cancelNoVideoWatchdog()
        android.util.Log.w("MpvEngine", "Triggering Standard Engine fallback: $reason")
        callback?.onEngineFallbackRequired(reason)
    }

    private fun loadResolvedMedia(request: MediaSourceRequest) {
        if (!initialized) return
        val gen = loadGeneration.incrementAndGet()
        scheduleStartupWatchdog(gen)
        try {
            ioExecutor.execute {
            val (url, openedPfd, proxyUuid) = resolvePlayableUrlOffMain(request)
            if (loadGeneration.get() == gen) {
                latestRequestedProxyUuid = proxyUuid
            }
            mainHandler.post {
                if (!initialized || loadGeneration.get() != gen) {
                    try { openedPfd?.close() } catch (_: Exception) {}
                    if (proxyUuid != null && (!initialized || proxyUuid != latestRequestedProxyUuid)) {
                        try { NetworkHttpProxyServer.unregister(proxyUuid) } catch (_: Exception) {}
                    }
                    return@post
                }
                closeCurrentPfd()
                val prevUuid = currentProxyUuid
                if (prevUuid != null && prevUuid != proxyUuid) {
                    try { NetworkHttpProxyServer.unregister(prevUuid) } catch (_: Exception) {}
                }
                currentPfd = openedPfd
                currentProxyUuid = proxyUuid
                if (url == null) {
                    triggerFallbackOnce("Unable to open media source for MPV playback")
                    return@post
                }
                if (!mutedForPreload) {
                    requestAudioFocus()
                }
                MpvNativeBridge.setPropertyString("mute", if (mutedForPreload || userMuted) "yes" else "no")
                MpvNativeBridge.setPropertyString("volume", cachedVolumePercent.toString())
                MpvNativeBridge.setPropertyString("audio-delay", "0")
                MpvNativeBridge.setPropertyString("sub-delay", "0")
                MpvNativeBridge.setPropertyString("ab-loop-a", "no")
                MpvNativeBridge.setPropertyString("ab-loop-b", "no")
                MpvNativeBridge.command("loadfile", url, "replace")
                MpvNativeBridge.setPropertyString("pause", "no")
            }
        }
        } catch (_: java.util.concurrent.RejectedExecutionException) {
            // Engine was released while scheduling load
        }
    }

    private fun unregisterCurrentProxySession() {
        currentProxyUuid?.let { uuid ->
            try { NetworkHttpProxyServer.unregister(uuid) } catch (_: Exception) {}
        }
        currentProxyUuid = null
    }

    private fun resolvePlayableUrlOffMain(request: MediaSourceRequest): Triple<String?, ParcelFileDescriptor?, String?> {
        if (request.networkShare != null) {
            val rawRemote = request.remotePath ?: request.localPathOrUri
            val resolved = SmbPathResolver.resolve(
                share = request.networkShare,
                shareRootOverride = null,
                filePath = rawRemote
            )
            if (resolved.filePath.isBlank()) {
                android.util.Log.e("MpvEngine", "Refusing to register blank remote path for ${request.networkShare.host}")
                return Triple(null, null, null)
            }
            val url = NetworkHttpProxyServer.register(
                share = resolved.share,
                path = resolved.filePath,
                mimeType = "video/*",
                fileSize = request.fileSize
            )
            val uuid = Uri.parse(url).pathSegments.firstOrNull()
            return Triple(url, null, uuid)
        }
        val path = request.localPathOrUri.trim()
        if (path.startsWith("content://")) {
            val uri = Uri.parse(path)
            val authority = uri.authority ?: ""
            val pkg = appContext.packageName
            if (authority == "$pkg.fileprovider" || authority == "$pkg.documents") {
                return Triple(null, null, null)
            }
            return try {
                val pfd = appContext.contentResolver.openFileDescriptor(uri, "r")
                    ?: return Triple(null, null, null)
                Triple("fd://${pfd.fd}", pfd, null)
            } catch (_: Exception) {
                Triple(null, null, null)
            }
        }
        val normalizedPath = if (path.startsWith("file://")) {
            Uri.parse(path).path ?: ""
        } else {
            path
        }
        // Strict allowlist: reject pseudo-protocols (edl://, lavfi://, fd://, http://, memory://, etc.)
        if (normalizedPath.contains("://") || !normalizedPath.startsWith("/")) {
            return Triple(null, null, null)
        }
        val file = File(normalizedPath)
        if (!file.isFile) {
            return Triple(null, null, null)
        }
        return Triple(file.canonicalPath, null, null)
    }

    private fun closeCurrentPfd() {
        try {
            currentPfd?.close()
        } catch (_: Exception) {
        }
        currentPfd = null
    }

    fun setMutedForPreload(muted: Boolean) {
        mutedForPreload = muted
        if (!initialized) return
        MpvNativeBridge.setPropertyString("mute", if (muted) "yes" else "no")
        if (!muted && cachedPlaying) {
            requestAudioFocus()
        }
    }

    private fun handleEndFile(reason: Int, error: Int) {
        when (reason) {
            MpvNativeBridge.MPV_END_FILE_REASON_STOP,
            MpvNativeBridge.MPV_END_FILE_REASON_QUIT,
            MpvNativeBridge.MPV_END_FILE_REASON_REDIRECT -> {
                pendingReplaceEndFile = false
                return
            }
            MpvNativeBridge.MPV_END_FILE_REASON_ERROR -> {
                pendingReplaceEndFile = false
                cachedPlaying = false
                callback?.onPlayingChanged(false)
                if (!fallbackTriggeredForCurrentLoad) {
                    trySoftwareDecodeFallbackOrTrigger("MPV stream/decode error (code=$error)")
                }
                return
            }
            MpvNativeBridge.MPV_END_FILE_REASON_EOF -> {
                if (pendingReplaceEndFile) {
                    pendingReplaceEndFile = false
                    return
                }
                cachedPlaying = false
                callback?.onPlayingChanged(false)
                if (!hasLoadedCurrentFile) {
                    if (!fallbackTriggeredForCurrentLoad) {
                        trySoftwareDecodeFallbackOrTrigger("MPV could not open or decode this video stream")
                    }
                    return
                }
                if (cachedDurationMs > 5_000L &&
                    cachedPositionMs in 0L..(cachedDurationMs - 3_000L)
                ) {
                    android.util.Log.w(
                        "MpvEngine",
                        "Premature EOF at ${cachedPositionMs}ms / ${cachedDurationMs}ms — treating as stream drop"
                    )
                    if (!fallbackTriggeredForCurrentLoad) {
                        triggerFallbackOnce("Stream ended prematurely before end of video")
                    }
                    return
                }
                cancelStartupWatchdog()
                cancelNoVideoWatchdog()
                callback?.onPlaybackEnded()
            }
            else -> {
                android.util.Log.w("MpvEngine", "Ignoring unknown MPV_EVENT_END_FILE reason=$reason error=$error")
            }
        }
    }

    fun setVolumePercent(percent: Int) {
        cachedVolumePercent = percent.coerceIn(0, 200)
        if (!initialized) return
        MpvNativeBridge.setPropertyString("volume", cachedVolumePercent.toString())
    }

    fun setMuted(muted: Boolean) {
        userMuted = muted
        if (!initialized) return
        MpvNativeBridge.setPropertyString("mute", if (mutedForPreload || userMuted) "yes" else "no")
    }

    fun stopPlayback() {
        val wasPlaying = cachedPlaying
        loadGeneration.incrementAndGet()
        latestRequestedProxyUuid = null
        cancelStartupWatchdog()
        cancelNoVideoWatchdog()
        pendingRequest = null
        pendingReplaceEndFile = hasLoadedCurrentFile
        hasLoadedCurrentFile = false
        cachedPlaying = false
        cachedPositionMs = 0L
        cachedDurationMs = 0L
        pausedByAudioFocus = false
        mutedForPreload = false
        abandonAudioFocus()
        if (initialized) {
            MpvNativeBridge.setPropertyString("pause", "yes")
            MpvNativeBridge.command("stop")
        }
        closeCurrentPfd()
        unregisterCurrentProxySession()
        if (wasPlaying) {
            callback?.onPlayingChanged(false)
        }
    }

    fun cancelPreload() {
        stopPlayback()
        mutedForPreload = true
        if (initialized) {
            MpvNativeBridge.setPropertyString("mute", "yes")
        }
    }

    fun replayFromStart() {
        val req = lastLoadedRequest ?: return
        mutedForPreload = false
        loadMedia(req.copy(startPositionMs = 0L))
    }

    override fun play() {
        if (!initialized) return
        requestAudioFocus()
        MpvNativeBridge.setPropertyString("pause", "no")
    }

    override fun pause() {
        if (!initialized) return
        MpvNativeBridge.setPropertyString("pause", "yes")
    }

    override fun togglePlayPause() {
        if (cachedPlaying) pause() else play()
    }

    override fun isPlaying(): Boolean = cachedPlaying

    override fun seekTo(positionMs: Long) {
        if (!initialized) return
        val sec = (positionMs.coerceAtLeast(0L) / 1000.0)
        MpvNativeBridge.command("seek", String.format(Locale.US, "%.3f", sec), "absolute")
        cachedPositionMs = positionMs.coerceAtLeast(0L)
    }

    override fun getCurrentPositionMs(): Long = cachedPositionMs
    override fun getDurationMs(): Long = cachedDurationMs

    override fun setPlaybackSpeed(speed: Float) {
        cachedSpeed = PlaybackControlMath.clampSpeed(speed)
        if (!initialized) return
        MpvNativeBridge.setPropertyString("speed", String.format(Locale.US, "%.2f", cachedSpeed))
    }

    override fun getPlaybackSpeed(): Float = cachedSpeed

    override fun setDecoderMode(mode: DecoderMode) {
        currentDecoderMode = mode
        if (!initialized) return
        MpvNativeBridge.setPropertyString("hwdec", resolveEffectiveHwdec(mode, hasActiveShaders))
    }

    private fun resolveEffectiveHwdec(mode: DecoderMode, shadersActive: Boolean): String = when (mode) {
        DecoderMode.AUTO -> if (shadersActive) "mediacodec-copy" else "mediacodec,mediacodec-copy"
        DecoderMode.HW -> if (shadersActive) "mediacodec-copy" else "mediacodec"
        DecoderMode.HW_PLUS -> "mediacodec-copy"
        DecoderMode.SW -> "no"
    }

    fun setRendererMode(mode: MpvRendererMode, hasVulkanHardware: Boolean) {
        configuredRendererMode = mode
        deviceHasVulkan = hasVulkanHardware
        if (mode != MpvRendererMode.AUTO) {
            rendererDowngradedForSession = false
        }
        val (vo, gpuApi) = when (mode) {
            MpvRendererMode.GPU_NEXT_VULKAN -> "gpu-next" to "vulkan"
            MpvRendererMode.GPU_NEXT_OPENGL -> "gpu-next" to "opengl"
            MpvRendererMode.AUTO, MpvRendererMode.GPU_OPENGL -> "gpu" to "opengl"
        }
        if (initialized && activeVo == vo && activeGpuApi == gpuApi) {
            return
        }
        activeVo = vo
        activeGpuApi = gpuApi
        if (!initialized) return
        if (isSurfaceAttached) {
            MpvNativeBridge.setPropertyString("vo", "null")
        }
        MpvNativeBridge.setPropertyString("gpu-api", gpuApi)
        MpvNativeBridge.setPropertyString("opengl-es", if (gpuApi == "opengl") "yes" else "no")
        if (isSurfaceAttached) {
            MpvNativeBridge.setPropertyString("vo", vo)
        }
    }

    override fun selectAudioTrack(trackId: Int) {
        if (!initialized) return
        MpvNativeBridge.setPropertyString("aid", trackId.toString())
        refreshTracksAndChapters()
    }

    override fun selectSubtitleTrack(trackId: Int?) {
        if (!initialized) return
        MpvNativeBridge.setPropertyString("sid", trackId?.toString() ?: "no")
        refreshTracksAndChapters()
    }

    override fun selectSecondarySubtitleTrack(trackId: Int?) {
        if (!initialized) return
        MpvNativeBridge.setPropertyString("secondary-sid", trackId?.toString() ?: "no")
        refreshTracksAndChapters()
    }

    override fun addExternalSubtitle(pathOrUri: String, isUri: Boolean) {
        addExternalTrack(
            mpvCommand = "sub-add",
            pathOrUri = pathOrUri,
            isUri = isUri,
            tempPrefix = "mpv_ext_sub_",
            allowedExtensions = setOf("srt", "ass", "ssa", "vtt", "sub", "sup", "idx", "smi"),
            defaultExt = "srt",
            maxBytes = 16L * 1024L * 1024L,
            successResId = za.kilowatch.ultimatefilemanager.R.string.player_ext_sub_loaded,
            failureResId = null
        )
    }

    override fun addExternalAudio(pathOrUri: String, isUri: Boolean) {
        addExternalTrack(
            mpvCommand = "audio-add",
            pathOrUri = pathOrUri,
            isUri = isUri,
            tempPrefix = "mpv_ext_audio_",
            allowedExtensions = setOf("mp3", "aac", "m4a", "flac", "ogg", "opus", "ac3", "dts", "wav", "wma", "mka"),
            defaultExt = "mka",
            maxBytes = 512L * 1024L * 1024L,
            successResId = null,
            failureResId = za.kilowatch.ultimatefilemanager.R.string.player_ext_audio_load_failed
        )
    }

    private fun addExternalTrack(
        mpvCommand: String,
        pathOrUri: String,
        isUri: Boolean,
        tempPrefix: String,
        allowedExtensions: Set<String>,
        defaultExt: String,
        maxBytes: Long,
        successResId: Int?,
        failureResId: Int?
    ) {
        if (!initialized) return
        val trimmed = pathOrUri.trim()
        if ((isUri || trimmed.startsWith("content://")) && trimmed.startsWith("content://")) {
            try {
                ioExecutor.execute {
                    val tempPath = copyContentUriToTempFile(
                        Uri.parse(trimmed), tempPrefix, allowedExtensions, defaultExt, maxBytes
                    )
                    mainHandler.post {
                        if (!initialized) {
                            if (tempPath != null) File(tempPath).delete()
                            return@post
                        }
                        if (tempPath == null) {
                            failureResId?.let {
                                android.widget.Toast.makeText(appContext, it, android.widget.Toast.LENGTH_SHORT).show()
                            }
                            return@post
                        }
                        val rc = MpvNativeBridge.command(mpvCommand, tempPath, "select")
                        if (rc < 0) {
                            failureResId?.let {
                                android.widget.Toast.makeText(appContext, it, android.widget.Toast.LENGTH_SHORT).show()
                            }
                        } else {
                            successResId?.let {
                                android.widget.Toast.makeText(appContext, it, android.widget.Toast.LENGTH_SHORT).show()
                            }
                        }
                        mainHandler.postDelayed({ refreshTracksAndChapters() }, 250L)
                    }
                }
            } catch (_: java.util.concurrent.RejectedExecutionException) {
                // Engine released concurrently
            }
        } else if (trimmed.startsWith("http://127.0.0.1:")) {
            val rc = MpvNativeBridge.command(mpvCommand, trimmed, "select")
            if (rc < 0) {
                failureResId?.let {
                    android.widget.Toast.makeText(appContext, it, android.widget.Toast.LENGTH_SHORT).show()
                }
            } else {
                successResId?.let {
                    android.widget.Toast.makeText(appContext, it, android.widget.Toast.LENGTH_SHORT).show()
                }
            }
            mainHandler.postDelayed({ refreshTracksAndChapters() }, 250L)
        } else if (!trimmed.contains("://") && trimmed.startsWith("/") && File(trimmed).isFile) {
            val rc = MpvNativeBridge.command(mpvCommand, File(trimmed).canonicalPath, "select")
            if (rc < 0) {
                failureResId?.let {
                    android.widget.Toast.makeText(appContext, it, android.widget.Toast.LENGTH_SHORT).show()
                }
            } else {
                successResId?.let {
                    android.widget.Toast.makeText(appContext, it, android.widget.Toast.LENGTH_SHORT).show()
                }
            }
            mainHandler.postDelayed({ refreshTracksAndChapters() }, 250L)
        } else {
            failureResId?.let {
                android.widget.Toast.makeText(appContext, it, android.widget.Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun copyContentUriToTempFile(
        uri: Uri,
        tempPrefix: String,
        allowedExtensions: Set<String>,
        defaultExt: String,
        maxBytes: Long
    ): String? {
        var out: File? = null
        return try {
            val ext = resolveExtensionForUri(uri, allowedExtensions, defaultExt)
            out = File.createTempFile(tempPrefix, ".$ext", appContext.cacheDir)
            appContext.contentResolver.openInputStream(uri)?.use { input ->
                out.outputStream().use { output ->
                    val buf = ByteArray(8192)
                    var total = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        total += n
                        if (total > maxBytes) {
                            throw java.io.IOException("External track exceeds size limit")
                        }
                        output.write(buf, 0, n)
                    }
                }
            } ?: run {
                out.delete()
                return null
            }
            synchronized(tempSubFiles) { tempSubFiles.add(out) }
            out.absolutePath
        } catch (_: Exception) {
            out?.delete()
            null
        }
    }

    private fun resolveExtensionForUri(
        uri: Uri,
        allowedExtensions: Set<String>,
        defaultExt: String
    ): String {
        try {
            appContext.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val name = c.getString(0) ?: ""
                    val ext = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
                    if (ext in allowedExtensions) return ext
                }
            }
        } catch (_: Exception) {}
        val segExt = uri.lastPathSegment?.substringAfterLast('.', "")?.lowercase(Locale.ROOT) ?: ""
        return if (segExt in allowedExtensions) segExt else defaultExt
    }

    override fun setAudioDelayMs(delayMs: Long) {
        cachedAudioDelayMs = PlaybackControlMath.clampDelayMs(delayMs)
        if (!initialized) return
        MpvNativeBridge.setPropertyString("audio-delay", String.format(Locale.US, "%.3f", cachedAudioDelayMs / 1000.0))
    }

    override fun setSubtitleDelayMs(delayMs: Long) {
        cachedSubDelayMs = PlaybackControlMath.clampDelayMs(delayMs)
        if (!initialized) return
        MpvNativeBridge.setPropertyString("sub-delay", String.format(Locale.US, "%.3f", cachedSubDelayMs / 1000.0))
    }

    /**
     * Synchronizes UFM's Subtitle Style preferences (Settings -> Subtitle Style /
     * Track Sheet -> Subtitle Style) to libmpv's `sub-*` and `sub-ass-override` properties.
     */
    fun applySubtitleStyle(context: Context, isTv: Boolean = false) {
        if (!initialized) return
        val mode = za.kilowatch.ultimatefilemanager.settings.PlayerPreferencesManager.getSubtitleStyleMode(context)
        val applyEmbedded = za.kilowatch.ultimatefilemanager.settings.PlayerPreferencesManager.isSubtitleApplyEmbeddedStyles(context)
        val bottomPaddingDp = za.kilowatch.ultimatefilemanager.settings.PlayerPreferencesManager.getSubtitleBottomPaddingDp(context, isTv)

        var textColor = 0xFFFFFFFF.toInt()
        var bgColor = 0x00000000
        var edgeType = 1 // outline
        var edgeColor = 0xFF000000.toInt()
        var sizeScale = 1.0f

        if (mode == za.kilowatch.ultimatefilemanager.settings.PlayerPreferencesManager.SUBTITLE_MODE_CUSTOM) {
            textColor = za.kilowatch.ultimatefilemanager.settings.PlayerPreferencesManager.getSubtitleCustomTextColor(context)
            bgColor = za.kilowatch.ultimatefilemanager.settings.PlayerPreferencesManager.getSubtitleCustomBgColor(context)
            edgeType = za.kilowatch.ultimatefilemanager.settings.PlayerPreferencesManager.getSubtitleCustomEdgeType(context)
            edgeColor = za.kilowatch.ultimatefilemanager.settings.PlayerPreferencesManager.getSubtitleCustomEdgeColor(context)
            sizeScale = za.kilowatch.ultimatefilemanager.settings.PlayerPreferencesManager.getSubtitleCustomTextSize(context)
        } else {
            // Read Android system caption style regardless of global OS CC toggle (matches SubtitleStyleApplier)
            val (systemStyle, fontScale) = za.kilowatch.ultimatefilemanager.viewer.subtitles.SubtitleStyleApplier.resolveSystemStyle(context)
            textColor = systemStyle.foregroundColor
            bgColor = systemStyle.backgroundColor
            edgeType = systemStyle.edgeType
            edgeColor = systemStyle.edgeColor
            sizeScale = fontScale.coerceIn(0.5f, 2.0f)
        }

        // Match Media3 SubtitleView's 100% baseline (DEFAULT_TEXT_SIZE_FRACTION = 0.0533f):
        // At mpv's 720p virtual canvas, 38 = 720 * 0.0533.
        // Keep sub-scale-by-window=yes (normal DPI scaling) and set sub-scale-with-window=no
        // so portrait letterbox bars don't multiply subtitle size by 3-4x.
        val mpvFontSize = (38f * sizeScale).toInt().coerceIn(18, 96)
        val mpvMarginY = (bottomPaddingDp * 1.2f).toInt().coerceIn(10, 120)
        val borderSize = when (edgeType) {
            0 -> "0.0" // EDGE_TYPE_NONE
            2 -> "1.2" // EDGE_TYPE_DROP_SHADOW
            else -> "2.2" // EDGE_TYPE_OUTLINE / RAISED / DEPRESSED
        }
        val shadowOffset = when (edgeType) {
            2 -> "2.0" // EDGE_TYPE_DROP_SHADOW
            3, 4 -> "1.2" // RAISED / DEPRESSED
            else -> "0.0"
        }

        MpvNativeBridge.setPropertyString("sub-scale-by-window", "yes")
        MpvNativeBridge.setPropertyString("sub-scale-with-window", "no")
        MpvNativeBridge.setPropertyString("sub-ass-scale-with-window", "no")
        MpvNativeBridge.setPropertyString("sub-use-margins", "no")
        MpvNativeBridge.setPropertyString("sub-ass-use-margins", "no")
        MpvNativeBridge.setPropertyString("sub-scale", "1.0")
        MpvNativeBridge.setPropertyString("sub-font-size", mpvFontSize.toString())
        MpvNativeBridge.setPropertyString("sub-color", argbToMpvColor(textColor))
        MpvNativeBridge.setPropertyString("sub-back-color", argbToMpvColor(bgColor))
        MpvNativeBridge.setPropertyString("sub-border-color", argbToMpvColor(edgeColor))
        MpvNativeBridge.setPropertyString("sub-border-size", borderSize)
        MpvNativeBridge.setPropertyString("sub-shadow-offset", shadowOffset)
        MpvNativeBridge.setPropertyString("sub-margin-y", mpvMarginY.toString())
        MpvNativeBridge.setPropertyString("sub-visibility", "yes")
        // Preserve embedded ASS/SSA styles when user opted in; otherwise apply the selected style
        val assOverride = if (applyEmbedded) "no" else "force"
        MpvNativeBridge.setPropertyString("sub-ass-override", assOverride)
        android.util.Log.d(
            "MpvEngine",
            "Applied subtitle style: mode=$mode sizeScale=$sizeScale mpvFontSize=$mpvFontSize color=${argbToMpvColor(textColor)} assOverride=$assOverride"
        )
    }

    private fun argbToMpvColor(argb: Int): String = String.format(Locale.US, "#%08X", argb)

    private fun ensureMpvFontConfigDir(): File? {
        return try {
            val dir = File(appContext.filesDir, "mpv_config")
            if (!dir.exists()) dir.mkdirs()
            val targetFont = File(dir, "subfont.ttf")
            if (!targetFont.isFile || targetFont.length() == 0L) {
                val candidates = listOf(
                    "/system/fonts/Roboto-Regular.ttf",
                    "/system/fonts/RobotoStatic-Regular.ttf",
                    "/system/fonts/DroidSans.ttf",
                    "/system/fonts/NotoSans-Regular.ttf"
                )
                var src: File? = candidates.map(::File).firstOrNull { it.isFile && it.canRead() }
                if (src == null) {
                    val sysFonts = File("/system/fonts").listFiles()
                    src = sysFonts?.firstOrNull {
                        it.isFile && it.canRead() && it.name.endsWith(".ttf", ignoreCase = true)
                    }
                }
                if (src != null) {
                    src.inputStream().use { input ->
                        targetFont.outputStream().use { output -> input.copyTo(output) }
                    }
                }
            }
            dir
        } catch (e: Exception) {
            android.util.Log.w("MpvEngine", "Failed to prepare subfont.ttf: ${e.message}")
            null
        }
    }

    override fun getAudioDelayMs(): Long = cachedAudioDelayMs
    override fun getSubtitleDelayMs(): Long = cachedSubDelayMs

    override fun getChapters(): List<ChapterInfo> = cachedChapters

    override fun jumpToChapter(index: Int) {
        if (!initialized) return
        MpvNativeBridge.setPropertyString("chapter", index.toString())
    }

    override fun setAspectMode(mode: AspectMode) {
        if (!initialized) return
        when (mode) {
            AspectMode.FIT -> {
                MpvNativeBridge.setPropertyString("video-aspect-override", "no")
                MpvNativeBridge.setPropertyString("panscan", "0.0")
                MpvNativeBridge.setPropertyString("keepaspect", "yes")
            }
            AspectMode.FILL -> {
                MpvNativeBridge.setPropertyString("video-aspect-override", "no")
                MpvNativeBridge.setPropertyString("panscan", "1.0")
                MpvNativeBridge.setPropertyString("keepaspect", "yes")
            }
            AspectMode.STRETCH -> {
                MpvNativeBridge.setPropertyString("video-aspect-override", "no")
                MpvNativeBridge.setPropertyString("panscan", "0.0")
                MpvNativeBridge.setPropertyString("keepaspect", "no")
            }
            AspectMode.ORIGINAL -> {
                MpvNativeBridge.setPropertyString("video-aspect-override", "no")
                MpvNativeBridge.setPropertyString("panscan", "0.0")
                MpvNativeBridge.setPropertyString("keepaspect", "yes")
                MpvNativeBridge.setPropertyString("video-unscaled", "yes")
                return
            }
            AspectMode.RATIO_16_9 -> {
                MpvNativeBridge.setPropertyString("panscan", "0.0")
                MpvNativeBridge.setPropertyString("keepaspect", "yes")
                MpvNativeBridge.setPropertyString("video-aspect-override", "16:9")
            }
            AspectMode.RATIO_4_3 -> {
                MpvNativeBridge.setPropertyString("panscan", "0.0")
                MpvNativeBridge.setPropertyString("keepaspect", "yes")
                MpvNativeBridge.setPropertyString("video-aspect-override", "4:3")
            }
            AspectMode.RATIO_21_9 -> {
                MpvNativeBridge.setPropertyString("panscan", "0.0")
                MpvNativeBridge.setPropertyString("keepaspect", "yes")
                MpvNativeBridge.setPropertyString("video-aspect-override", "21:9")
            }
        }
        MpvNativeBridge.setPropertyString("video-unscaled", "no")
    }

    override fun setZoomAndPan(zoom: Float, panX: Float, panY: Float) {
        if (!initialized) return
        val clamped = PlaybackControlMath.clampZoom(zoom)
        // mpv video-zoom is power-of-2 (0.0 = 100%, 1.0 = 200%, 2.0 = 400%)
        val mpvZoom = ln(clamped.toDouble()) / ln(2.0)
        MpvNativeBridge.setPropertyString("video-zoom", String.format(Locale.US, "%.4f", mpvZoom))
        MpvNativeBridge.setPropertyString("video-pan-x", String.format(Locale.US, "%.4f", panX.coerceIn(-1.0f, 1.0f)))
        MpvNativeBridge.setPropertyString("video-pan-y", String.format(Locale.US, "%.4f", panY.coerceIn(-1.0f, 1.0f)))
    }

    override fun stepFrameForward() {
        if (!initialized) return
        MpvNativeBridge.command("frame-step")
    }

    override fun stepFrameBackward() {
        if (!initialized) return
        MpvNativeBridge.command("frame-back-step")
    }

    override fun setAbLoop(pointAMs: Long?, pointBMs: Long?) {
        if (!initialized) return
        if (pointAMs == null || pointBMs == null) {
            MpvNativeBridge.setPropertyString("ab-loop-a", "no")
            MpvNativeBridge.setPropertyString("ab-loop-b", "no")
            return
        }
        val normalized = PlaybackControlMath.normalizeAbLoop(pointAMs, pointBMs) ?: return
        MpvNativeBridge.setPropertyString("ab-loop-a", String.format(Locale.US, "%.3f", normalized.first / 1000.0))
        MpvNativeBridge.setPropertyString("ab-loop-b", String.format(Locale.US, "%.3f", normalized.second / 1000.0))
    }

    override fun captureScreenshot(includeSubtitles: Boolean, onResult: (Uri?) -> Unit) {
        if (!initialized) {
            onResult(null)
            return
        }
        val mode = if (includeSubtitles) "subtitles" else "video"
        try {
            ioExecutor.execute {
            val tempFile = File(appContext.cacheDir, "ufm_mpv_shot_${System.currentTimeMillis()}.png")
            var savedUri: Uri? = null
            try {
                MpvNativeBridge.setPropertyString("screenshot-format", "png")
                val rc = MpvNativeBridge.command("screenshot-to-file", tempFile.absolutePath, mode)
                if (rc >= 0 && tempFile.exists() && tempFile.length() > 0L) {
                    savedUri = savePngStreamToMediaStore(appContext) { os ->
                        tempFile.inputStream().use { it.copyTo(os) }
                    }
                }
            } catch (_: Throwable) {
                savedUri = null
            } finally {
                tempFile.delete()
            }
            mainHandler.post { onResult(savedUri) }
        }
        } catch (_: java.util.concurrent.RejectedExecutionException) {
            onResult(null)
        }
    }

    override fun applyPictureSettings(settings: PictureSettings) {
        if (!initialized) return
        MpvNativeBridge.setPropertyString("brightness", settings.brightness.toString())
        MpvNativeBridge.setPropertyString("contrast", settings.contrast.toString())
        MpvNativeBridge.setPropertyString("saturation", settings.saturation.toString())
        MpvNativeBridge.setPropertyString("gamma", settings.gamma.toString())
        MpvNativeBridge.setPropertyString("hue", settings.hue.toString())
    }

    override fun setHdrToneMapping(mode: HdrToneMappingMode) {
        if (!initialized) return
        MpvNativeBridge.setPropertyString("tone-mapping", mode.mpvValue)
    }

    override fun setDebandEnabled(enabled: Boolean) {
        if (!initialized) return
        MpvNativeBridge.setPropertyString("deband", if (enabled) "yes" else "no")
    }

    override fun setInterpolationEnabled(enabled: Boolean) {
        if (!initialized) return
        MpvNativeBridge.setPropertyString("video-sync", if (enabled) "display-resample" else "audio")
        MpvNativeBridge.setPropertyString("interpolation", if (enabled) "yes" else "no")
        if (enabled) {
            MpvNativeBridge.setPropertyString("tscale", "oversample")
        }
    }

    override fun setQualityProfile(profile: MpvQualityProfile) {
        if (!initialized) return
        when (profile) {
            MpvQualityProfile.FAST -> {
                MpvNativeBridge.setPropertyString("scale", "bilinear")
                MpvNativeBridge.setPropertyString("dscale", "bilinear")
                MpvNativeBridge.setPropertyString("cscale", "bilinear")
                MpvNativeBridge.setPropertyString("hdr-compute-peak", "no")
            }
            MpvQualityProfile.BALANCED -> {
                MpvNativeBridge.setPropertyString("scale", "spline36")
                MpvNativeBridge.setPropertyString("dscale", "mitchell")
                MpvNativeBridge.setPropertyString("cscale", "bilinear")
                MpvNativeBridge.setPropertyString("hdr-compute-peak", "no")
            }
            MpvQualityProfile.HIGH -> {
                MpvNativeBridge.setPropertyString("scale", "ewa_lanczossharp")
                MpvNativeBridge.setPropertyString("dscale", "mitchell")
                MpvNativeBridge.setPropertyString("cscale", "spline36")
                MpvNativeBridge.setPropertyString("hdr-compute-peak", "yes")
            }
        }
    }

    override fun setAudioPitchCorrectionEnabled(enabled: Boolean) {
        if (!initialized) return
        MpvNativeBridge.setPropertyString("audio-pitch-correction", if (enabled) "yes" else "no")
    }

    override fun applyShaders(shaderPaths: List<String>) {
        if (!initialized) return
        val validPaths = shaderPaths.filter { it.isNotBlank() && !it.contains("://") && File(it).isFile }
        val shadersNowActive = validPaths.isNotEmpty()
        if (shadersNowActive != hasActiveShaders) {
            hasActiveShaders = shadersNowActive
            if (!swRetryAttemptedForCurrentLoad) {
                MpvNativeBridge.setPropertyString("hwdec", resolveEffectiveHwdec(currentDecoderMode, hasActiveShaders))
            }
        }
        // Use argv-based change-list commands to prevent ':' delimiter injection
        MpvNativeBridge.command("change-list", "glsl-shaders", "clr", "")
        for (path in validPaths) {
            MpvNativeBridge.command("change-list", "glsl-shaders", "append", path)
        }
    }

    override fun setVolumeBoostPercent(percent: Int) {
        cachedVolumePercent = PlaybackControlMath.clampVolumeBoostPercent(percent)
        if (!initialized) return
        MpvNativeBridge.setPropertyString("volume", cachedVolumePercent.toString())
    }

    override fun applyEqualizer(enabled: Boolean, bandsDb: IntArray) {
        if (!initialized) return
        if (!enabled || bandsDb.all { it == 0 }) {
            MpvNativeBridge.setPropertyString("af", "")
            return
        }
        val freqs = intArrayOf(60, 230, 910, 3600, 14000)
        val filters = freqs.indices.mapNotNull { i ->
            val gain = (bandsDb.getOrNull(i) ?: 0).coerceIn(-12, 12)
            if (gain == 0) null else "equalizer=f=${freqs[i]}:t=q:w=1.0:g=$gain"
        }
        val graph = if (filters.isEmpty()) "" else "lavfi=[${filters.joinToString(",")}]"
        MpvNativeBridge.setPropertyString("af", graph)
    }

    override fun release() {
        loadGeneration.incrementAndGet()
        if (initialized) {
            MpvNativeBridge.removeListener(mpvListener)
            MpvNativeBridge.destroy()
            initialized = false
        }
        mainHandler.removeCallbacksAndMessages(null)
        unregisterNoisyReceiver()
        abandonAudioFocus()
        detachSurface()
        cancelStartupWatchdog()
        cancelNoVideoWatchdog()
        closeCurrentPfd()
        unregisterCurrentProxySession()
        synchronized(tempSubFiles) {
            tempSubFiles.forEach { it.delete() }
            tempSubFiles.clear()
        }
        ioExecutor.shutdownNow()
        callback = null
    }

    private fun refreshTracksAndChapters() {
        if (!initialized) return
        val tracksJson = MpvNativeBridge.getPropertyString("track-list")
        val (audio, sub) = MpvNativeBridge.parseTrackListJson(tracksJson)
        callback?.onTracksUpdated(audio, sub)

        val chaptersJson = MpvNativeBridge.getPropertyString("chapter-list")
        cachedChapters = MpvNativeBridge.parseChapterListJson(chaptersJson)
        callback?.onChaptersUpdated(cachedChapters)
    }

    private fun requestAudioFocus() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val req = audioFocusRequest ?: AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                        .build()
                )
                .setOnAudioFocusChangeListener(audioFocusListener)
                .build().also { audioFocusRequest = it }
            audioManager.requestAudioFocus(req)
        } else {
            @Suppress("DEPRECATION")
            audioManager.requestAudioFocus(
                audioFocusListener,
                AudioManager.STREAM_MUSIC,
                AudioManager.AUDIOFOCUS_GAIN
            )
        }
    }

    private fun abandonAudioFocus() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            audioFocusRequest?.let { audioManager.abandonAudioFocusRequest(it) }
        } else {
            @Suppress("DEPRECATION")
            audioManager.abandonAudioFocus(audioFocusListener)
        }
    }

    private fun registerNoisyReceiver() {
        if (noisyReceiverRegistered) return
        try {
            val filter = IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                appContext.registerReceiver(noisyReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                appContext.registerReceiver(noisyReceiver, filter)
            }
            noisyReceiverRegistered = true
        } catch (_: Exception) {
        }
    }

    private fun unregisterNoisyReceiver() {
        if (!noisyReceiverRegistered) return
        try {
            appContext.unregisterReceiver(noisyReceiver)
        } catch (_: Exception) {
        }
        noisyReceiverRegistered = false
    }

    companion object {
        fun savePngStreamToMediaStore(
            context: Context,
            writer: (java.io.OutputStream) -> Unit
        ): Uri? {
            val resolver = context.applicationContext.contentResolver
            var insertedUri: Uri? = null
            return try {
                val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
                val fileName = "UFM_Video_$stamp.png"
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                    put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        put(
                            MediaStore.Images.Media.RELATIVE_PATH,
                            "${Environment.DIRECTORY_PICTURES}/UFM Screenshots"
                        )
                        put(MediaStore.Images.Media.IS_PENDING, 1)
                    }
                }
                val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                    ?: return null
                insertedUri = uri
                val os = resolver.openOutputStream(uri)
                    ?: throw java.io.IOException("Failed to open output stream for screenshot")
                os.use { writer(it) }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    values.clear()
                    values.put(MediaStore.Images.Media.IS_PENDING, 0)
                    resolver.update(uri, values, null, null)
                }
                uri
            } catch (_: Throwable) {
                insertedUri?.let {
                    try { resolver.delete(it, null, null) } catch (_: Exception) {}
                }
                null
            }
        }
    }
}
