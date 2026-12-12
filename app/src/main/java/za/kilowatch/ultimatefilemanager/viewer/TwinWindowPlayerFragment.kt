package za.kilowatch.ultimatefilemanager.viewer

import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.SeekBar
import android.widget.TextView
import androidx.activity.enableEdgeToEdge
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.datasource.DataSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import za.kilowatch.ultimatefilemanager.viewer.subtitles.SubtitleStyleApplier
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.network.NetworkShareRepository
import za.kilowatch.ultimatefilemanager.settings.ControlsTimeoutManager
import za.kilowatch.ultimatefilemanager.settings.PlayerPreferencesManager
import za.kilowatch.ultimatefilemanager.settings.SideBySideVideoPreferenceManager
import za.kilowatch.ultimatefilemanager.util.DeviceUtils
import java.io.File

class TwinWindowPlayerFragment : Fragment() {

    private var player: ExoPlayer? = null
    private lateinit var playerView: PlayerView
    private lateinit var btnBack: View
    private lateinit var txtTitle: TextView
    private lateinit var btnPlayPause: ImageButton
    private lateinit var seekBar: SeekBar
    private lateinit var txtElapsed: TextView
    private lateinit var txtRemaining: TextView
    private lateinit var btnRewind: ImageButton
    private lateinit var btnForward: ImageButton
    private lateinit var btnMute: ImageButton
    private lateinit var volumeSeekBar: SeekBar
    private lateinit var btnFullscreen: ImageView
    private lateinit var btnRepeat: ImageView
    private lateinit var bufferingLayout: View
    private lateinit var loadingSpinner: ProgressBar
    private lateinit var controlsLayout: View
    private lateinit var topBar: View
    private lateinit var audioPoster: ImageView
    private lateinit var audioPlaceholder: ImageView
    private lateinit var audioPosterScrim: View
    private lateinit var rootView: View
    private var gestureOverlay: PlayerGestureOverlayView? = null
    private var gestureController: PlayerGestureController? = null
    private var holdSpeedPrevious: Float = 1.0f

    private var filePath: String = ""
    private var fileName: String = ""
    private var isVideo: Boolean = true
    private var paneIndex: Int = 1
    private var startMuted: Boolean = false
    private var shareId: String? = null
    private var remotePath: String? = null

    private var isMuted: Boolean = false
    private var isLocalPlayer: Boolean = true
    private var isRepeat: Boolean = false
    private var isRepeatingPlayback: Boolean = false
    private var isTracking: Boolean = false
    private var isTvSeeking: Boolean = false
    private val handler = Handler(Looper.getMainLooper())
    private var isTv: Boolean = false

    var onClosePlayer: (() -> Unit)? = null
    var onToggleFullscreen: ((paneIndex: Int, fullscreen: Boolean) -> Unit)? = null

    private var isFullscreen: Boolean = false
        set(value) {
            field = value
            btnFullscreen.setImageResource(if (value) R.drawable.ic_fullscreen_exit else R.drawable.ic_fullscreen)
        }

    val isPlaying: Boolean
        get() = player?.isPlaying == true

    val hasPlayer: Boolean
        get() = player != null

    fun showControls(): Boolean {
        val safeContext = context ?: return false
        if (controlsLayout.visibility != View.VISIBLE) {
            controlsLayout.visibility = View.VISIBLE
            controlsLayout.alpha = 1f
            topBar.visibility = View.VISIBLE
            topBar.alpha = 1f
            handler.removeCallbacks(hideControlsRunnable)
            if (player?.isPlaying == true) {
                handler.postDelayed(hideControlsRunnable, ControlsTimeoutManager.loadDurationMs(safeContext))
            }
            return true
        }
        return false
    }

    fun showControlsAndFocus() {
        showControls()
        btnPlayPause.requestFocus()
    }

    companion object {
        private const val ARG_FILE_PATH = "file_path"
        private const val ARG_FILE_NAME = "file_name"
        private const val ARG_IS_VIDEO = "is_video"
        private const val ARG_PANE_INDEX = "pane_index"
        private const val ARG_START_MUTED = "start_muted"
        private const val ARG_SHARE_ID = "share_id"
        private const val ARG_REMOTE_PATH = "remote_path"

        fun newInstance(
            filePath: String,
            fileName: String,
            isVideo: Boolean,
            paneIndex: Int,
            startMuted: Boolean = false,
            shareId: String? = null,
            remotePath: String? = null
        ): TwinWindowPlayerFragment {
            val fragment = TwinWindowPlayerFragment()
            fragment.arguments = Bundle().apply {
                putString(ARG_FILE_PATH, filePath)
                putString(ARG_FILE_NAME, fileName)
                putBoolean(ARG_IS_VIDEO, isVideo)
                putInt(ARG_PANE_INDEX, paneIndex)
                putBoolean(ARG_START_MUTED, startMuted)
                putString(ARG_SHARE_ID, shareId)
                putString(ARG_REMOTE_PATH, remotePath)
            }
            return fragment
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        arguments?.let {
            filePath = it.getString(ARG_FILE_PATH) ?: ""
            fileName = it.getString(ARG_FILE_NAME) ?: ""
            isVideo = it.getBoolean(ARG_IS_VIDEO, true)
            paneIndex = it.getInt(ARG_PANE_INDEX, 1)
            startMuted = it.getBoolean(ARG_START_MUTED, false)
            shareId = it.getString(ARG_SHARE_ID)
            remotePath = it.getString(ARG_REMOTE_PATH)
        }
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View? {
        isTv = DeviceUtils.isTvDevice(requireContext())
        rootView = inflater.inflate(
            if (isTv) R.layout.fragment_twin_player_tv else R.layout.fragment_twin_player,
            container, false
        )
        return rootView
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        requireActivity().enableEdgeToEdge()
        ViewCompat.setOnApplyWindowInsetsListener(view) { v, insets ->
            val sb = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(sb.left, sb.top, sb.right, sb.bottom)
            insets
        }

        view.isFocusable = true
        view.setOnKeyListener { _, keyCode, event ->
            if (event.action == KeyEvent.ACTION_DOWN) {
                if (controlsLayout.visibility != View.VISIBLE) {
                    resetHideTimer()
                    btnPlayPause.requestFocus()
                    return@setOnKeyListener true
                }
                resetHideTimer()
                when (keyCode) {
                    KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
                    KeyEvent.KEYCODE_MEDIA_PLAY,
                    KeyEvent.KEYCODE_MEDIA_PAUSE -> { togglePlayPause(); true }
                    KeyEvent.KEYCODE_MEDIA_REWIND,
                    KeyEvent.KEYCODE_MEDIA_STEP_BACKWARD -> { btnRewind.performClick(); true }
                    KeyEvent.KEYCODE_MEDIA_FAST_FORWARD,
                    KeyEvent.KEYCODE_MEDIA_STEP_FORWARD -> { btnForward.performClick(); true }
                    else -> false
                }
            } else false
        }
        bindViews(view)
        setupControls()
        initPlayer()

        if (!isTv) {
            gestureOverlay = view.findViewById(R.id.gestureOverlay)
            val overlay = gestureOverlay
            val appCompatActivity = activity as? androidx.appcompat.app.AppCompatActivity
            if (overlay != null && appCompatActivity != null) {
                overlay.setCompactMode(true)
                gestureController = PlayerGestureController(
                    activity = appCompatActivity,
                    overlayView = overlay,
                    topBar = topBar,
                    controlsLayout = controlsLayout,
                    isGesturesEnabled = {
                        context?.let { PlayerPreferencesManager.isGesturesEnabled(it) } ?: false
                    },
                    isVideoPlaying = { isVideo },
                    getCurrentPosition = { player?.currentPosition ?: 0L },
                    getDuration = { player?.duration?.coerceAtLeast(0L) ?: 0L },
                    onSeekTo = { target -> player?.seekTo(target) },
                    onSingleTap = {
                        if (controlsLayout.visibility == View.VISIBLE) {
                            handler.removeCallbacks(hideControlsRunnable)
                            hideControlsRunnable.run()
                        } else {
                            resetHideTimer()
                        }
                    },
                    onLongPress = { showSpeedSheet() },
                    hideControls = {
                        handler.removeCallbacks(hideControlsRunnable)
                        controlsLayout.visibility = View.GONE
                        topBar.visibility = View.GONE
                    },
                    resetHideTimer = { resetHideTimer() },
                    onHoldSpeedStart = {
                        val ctx = context ?: return@PlayerGestureController
                        val p = player ?: return@PlayerGestureController
                        val boost = PlayerPreferencesManager.getHoldSpeedMultiplier(ctx)
                        holdSpeedPrevious = p.playbackParameters.speed
                        p.setPlaybackSpeed(boost)
                        overlay.showHoldSpeed(boost, boost)
                    },
                    onHoldSpeedEnd = {
                        player?.setPlaybackSpeed(holdSpeedPrevious)
                        overlay.hideHoldSpeed()
                    },
                    isActuallyPlaying = { player?.isPlaying == true },
                    getHoldSpeedBase = {
                        context?.let { PlayerPreferencesManager.getHoldSpeedMultiplier(it) } ?: 2.0f
                    },
                    onHoldSpeedChanged = { speed ->
                        player?.setPlaybackSpeed(speed)
                        overlay.updateHoldSpeed(speed)
                    }
                )
                view.setOnTouchListener { _, event ->
                    gestureController?.handleTouchEvent(event) ?: false
                }
            }
        }

        if (isTv) {
            controlsLayout.visibility = View.VISIBLE
            topBar.visibility = View.VISIBLE
        }
    }

    private fun bindViews(view: View) {
        playerView = view.findViewById(R.id.playerView)
        btnBack = view.findViewById(R.id.btnBack)
        txtTitle = view.findViewById(R.id.txtTitle)
        btnPlayPause = view.findViewById(R.id.btnPlayPause)
        seekBar = view.findViewById(R.id.seekBar)
        txtElapsed = view.findViewById(R.id.txtElapsed)
        txtRemaining = view.findViewById(R.id.txtRemaining)
        btnRewind = view.findViewById(R.id.btnRewind)
        btnForward = view.findViewById(R.id.btnForward)
        btnMute = view.findViewById(R.id.btnMute)
        volumeSeekBar = view.findViewById(R.id.volumeSeekBar)
        bufferingLayout = view.findViewById(R.id.bufferingLayout)
        loadingSpinner = view.findViewById(R.id.loadingSpinner)
        controlsLayout = view.findViewById(R.id.controlsLayout)
        topBar = view.findViewById(R.id.topBar)
        audioPoster = view.findViewById(R.id.audioPoster)
        audioPlaceholder = view.findViewById(R.id.audioPlaceholder)
        audioPosterScrim = view.findViewById(R.id.audioPosterScrim)
        btnFullscreen = view.findViewById(R.id.btnFullscreen)
        btnRepeat = view.findViewById(R.id.btnRepeat)
    }

    private fun setupControls() {
        txtTitle.text = fileName

        btnBack.setOnClickListener { onClosePlayer?.invoke() }

        btnFullscreen.setOnClickListener {
            isFullscreen = !isFullscreen
            onToggleFullscreen?.invoke(paneIndex, isFullscreen)
            PlayerToastHelper.show(requireContext(), getString(if (isFullscreen) R.string.player_toast_fullscreen_enter else R.string.player_toast_fullscreen_exit))
        }

        btnRepeat.setOnClickListener {
            isRepeat = !isRepeat
            updateRepeatIcon()
            resetHideTimer()
            PlayerToastHelper.show(requireContext(), getString(if (isRepeat) R.string.player_toast_repeat_on else R.string.player_toast_repeat_off))
        }

        btnPlayPause.setOnClickListener {
            togglePlayPause()
            val playing = player?.isPlaying == true
            PlayerToastHelper.show(requireContext(), getString(if (playing) R.string.player_toast_play else R.string.player_toast_pause))
        }

        btnRewind.setOnClickListener {
            player?.let { p ->
                val ms = PlayerPreferencesManager.getSkipLengthMs(requireContext())
                val pos = (p.currentPosition - ms).coerceAtLeast(0L)
                p.seekTo(pos)
                updateSeek()
                resetHideTimer()
                PlayerToastHelper.show(requireContext(), getString(R.string.player_skip_backward_toast, PlayerPreferencesManager.formatSkipLabel(requireContext())))
            }
        }

        btnForward.setOnClickListener {
            player?.let { p ->
                val ms = PlayerPreferencesManager.getSkipLengthMs(requireContext())
                val pos = (p.currentPosition + ms).coerceAtMost(p.duration.coerceAtLeast(0L))
                p.seekTo(pos)
                updateSeek()
                resetHideTimer()
                PlayerToastHelper.show(requireContext(), getString(R.string.player_skip_forward_toast, PlayerPreferencesManager.formatSkipLabel(requireContext())))
            }
        }

        btnMute.setOnClickListener {
            isMuted = !isMuted
            player?.volume = if (isMuted) 0f else (volumeSeekBar.progress / 100f)
            updateMuteIcon()
            resetHideTimer()
            PlayerToastHelper.show(requireContext(), getString(if (isMuted) R.string.player_toast_mute else R.string.player_toast_unmute))
        }

        val skipEnabled = PlayerPreferencesManager.isSkipEnabled(requireContext())
        btnRewind.visibility = if (skipEnabled) View.VISIBLE else View.GONE
        btnForward.visibility = if (skipEnabled) View.VISIBLE else View.GONE

        volumeSeekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) {
                    player?.volume = progress / 100f
                    isMuted = progress == 0
                    updateMuteIcon()
                }
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) { resetHideTimer() }
        })

        if (startMuted) {
            isMuted = true
            volumeSeekBar.progress = 0
            updateMuteIcon()
        }

        seekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) {
                    if (isTv) {
                        isTvSeeking = true
                    }
                    val duration = player?.duration ?: 0L
                    updateTimeLabels(progress, if (duration > 0) duration.toInt() else 0)
                    if (!isTv) {
                        player?.seekTo(progress.toLong())
                    }
                    resetHideTimer()
                }
            }
            override fun onStartTrackingTouch(sb: SeekBar?) { isTracking = true }
            override fun onStopTrackingTouch(sb: SeekBar?) {
                isTracking = false
                player?.seekTo(sb?.progress?.toLong() ?: 0L)
                resetHideTimer()
            }
        })

        seekBar.setOnKeyListener { _, keyCode, event ->
            if (isTv && event.action == android.view.KeyEvent.ACTION_DOWN) {
                when (keyCode) {
                    android.view.KeyEvent.KEYCODE_DPAD_CENTER,
                    android.view.KeyEvent.KEYCODE_ENTER,
                    android.view.KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                        player?.seekTo(seekBar.progress.toLong())
                        isTvSeeking = false
                        resetHideTimer()
                        true
                    }
                    android.view.KeyEvent.KEYCODE_DPAD_LEFT,
                    android.view.KeyEvent.KEYCODE_DPAD_RIGHT -> {
                        isTvSeeking = true
                        resetHideTimer()
                        false
                    }
                    android.view.KeyEvent.KEYCODE_DPAD_UP,
                    android.view.KeyEvent.KEYCODE_DPAD_DOWN -> {
                        if (isTvSeeking) {
                            cancelTvSeek()
                        }
                        false
                    }
                    else -> false
                }
            } else false
        }

        ViewCompat.setOnApplyWindowInsetsListener(controlsLayout) { v, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            val bottomPadding = if (isTv) dp(24) else (systemBars.bottom + dp(12))
            val sidePadding = if (isTv) dp(24) else (systemBars.left + dp(12))
            v.setPadding(sidePadding, v.paddingTop, sidePadding, bottomPadding)
            insets
        }

        ViewCompat.setOnApplyWindowInsetsListener(topBar) { v, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            val lp = v.layoutParams as ViewGroup.MarginLayoutParams
            lp.topMargin = if (isTv) dp(12) else systemBars.top
            lp.leftMargin = if (isTv) dp(12) else systemBars.left
            v.layoutParams = lp
            insets
        }

        listOf(btnBack, btnPlayPause, btnRewind, btnForward, btnMute, btnFullscreen, btnRepeat, seekBar, volumeSeekBar).forEach { v ->
            v.onFocusChangeListener = View.OnFocusChangeListener { view, hasFocus ->
                if (hasFocus) {
                    resetHideTimer()
                } else if (view == seekBar && isTv && isTvSeeking) {
                    cancelTvSeek()
                }
            }
        }
        updateRepeatIcon()
    }

    private fun initPlayer() {
        if (filePath.isEmpty()) return

        loadingSpinner.visibility = View.VISIBLE

        if (!isVideo) {
            audioPoster.visibility = View.VISIBLE
            audioPosterScrim.visibility = View.VISIBLE
            audioPlaceholder.visibility = View.VISIBLE
            playerView.visibility = View.GONE
            extractAudioPoster()
        } else {
            audioPoster.visibility = View.GONE
            audioPosterScrim.visibility = View.GONE
            audioPlaceholder.visibility = View.GONE
            playerView.visibility = View.VISIBLE
        }

        player?.release()
        val newPlayer = ExoPlayer.Builder(requireContext()).build()
        isLocalPlayer = shareId == null

        if (shareId != null) {
            // Network file — use UfmMedia3DataSource
            val repo = NetworkShareRepository.getInstance(requireContext())
            var share = repo.getById(shareId!!)
                ?: za.kilowatch.ultimatefilemanager.network.OnlineStorageRepository.getInstance(requireContext()).getById(shareId!!)?.toNetworkShare()
            if (share?.isServerMode == true && !remotePath.isNullOrEmpty()) {
                share = share.copy(remotePath = remotePath!!)
            }
            if (share != null) {
                val dataSourceFactory = DataSource.Factory {
                    UfmMedia3DataSource(share, filePath)
                }
                val extractorsFactory = za.kilowatch.ultimatefilemanager.media.UfmExtractorsFactory()
                val mediaSource = DefaultMediaSourceFactory(dataSourceFactory, extractorsFactory)
                    .createMediaSource(MediaItem.fromUri(
                        android.net.Uri.parse("ufm://${filePath.replace(" ", "%20")}")
                    ))
                newPlayer.setMediaSource(mediaSource)
                newPlayer.prepare()
            } else {
                // Share not found — close player and return
                loadingSpinner.visibility = View.GONE
                onClosePlayer?.invoke()
                return
            }
        } else {
            // Local file
            val extractorsFactory = za.kilowatch.ultimatefilemanager.media.UfmExtractorsFactory()
            val dataSourceFactory = androidx.media3.datasource.DefaultDataSource.Factory(requireContext())
            val mediaSource = DefaultMediaSourceFactory(dataSourceFactory, extractorsFactory)
                .createMediaSource(MediaItem.fromUri(Uri.fromFile(File(filePath))))
            newPlayer.setMediaSource(mediaSource)
            newPlayer.prepare()
        }

        val ext = filePath.substringAfterLast('.', "").lowercase()
        if (isLocalPlayer && za.kilowatch.ultimatefilemanager.media.FFmpegMediaHelper.isCinemaAudioExtension(ext)) {
            if (!za.kilowatch.ultimatefilemanager.media.FFmpegMediaHelper.hasDecoderForAudioExtension(ext)) {
                promptCinemaAudioFallback("Device lacks decoder for $ext")
                return
            }
        }

        player = newPlayer
        playerView.player = newPlayer
        SubtitleStyleApplier.apply(playerView, requireContext())

        newPlayer.addListener(object : Player.Listener {
            override fun onTracksChanged(tracks: androidx.media3.common.Tracks) {
                val audioGroups = tracks.groups.filter { it.type == androidx.media3.common.C.TRACK_TYPE_AUDIO }
                if (audioGroups.isNotEmpty() && audioGroups.none { it.isTrackSupported(0) }) {
                    val mime = audioGroups.firstOrNull()?.getTrackFormat(0)?.sampleMimeType ?: ""
                    promptCinemaAudioFallback("Device lacks decoder for $mime")
                }
            }

            override fun onPlaybackStateChanged(state: Int) {
                when (state) {
                    Player.STATE_BUFFERING -> if (!isLocalPlayer) bufferingLayout.visibility = View.VISIBLE
                    else -> bufferingLayout.visibility = View.GONE
                }
                if (state == Player.STATE_ENDED) {
                    handler.post {
                        if (isRepeat) {
                            isRepeatingPlayback = true
                            newPlayer.setPlaybackSpeed(1.0f)
                            newPlayer.seekTo(0)
                            newPlayer.play()
                        } else {
                            newPlayer.seekTo(0)
                            newPlayer.pause()
                            updatePlayPauseIcon()
                        }
                    }
                }
                updatePlayPauseIcon()
            }

            override fun onIsPlayingChanged(playing: Boolean) {
                updatePlayPauseIcon()
                if (playing) {
                    activity?.window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    playerView.keepScreenOn = true
                    val showOnRepeat = SideBySideVideoPreferenceManager.isShowControlsOnRepeat(requireContext())
                    if (isRepeatingPlayback && !showOnRepeat) {
                        isRepeatingPlayback = false
                        controlsLayout.visibility = View.GONE
                        topBar.visibility = View.GONE
                        handler.removeCallbacks(hideControlsRunnable)
                    } else {
                        isRepeatingPlayback = false
                        resetHideTimer()
                    }
                } else {
                    activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    playerView.keepScreenOn = false
                    handler.removeCallbacks(hideControlsRunnable)
                }
            }

            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                bufferingLayout.visibility = View.GONE
                promptCinemaAudioFallback(error.message ?: "")
            }
        })

        if (startMuted) {
            newPlayer.volume = 0f
        }

        newPlayer.playWhenReady = true
        newPlayer.play()
        handler.post(progressUpdater)
        resetHideTimer()
        if (isTv) {
            btnPlayPause.requestFocus()
        }
    }

    private fun extractAudioPoster() {
        val path = filePath
        val ctx = context ?: return
        viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
            val bmp = za.kilowatch.ultimatefilemanager.audio.AudioCoverHelper.extractCover(ctx, path, 1024)
            withContext(Dispatchers.Main) {
                if (!isRemoving && isAdded) {
                    if (bmp != null) {
                        audioPoster.setImageBitmap(bmp)
                        audioPoster.scaleType = ImageView.ScaleType.FIT_CENTER
                        audioPoster.visibility = View.VISIBLE
                        audioPosterScrim.visibility = View.GONE
                        audioPlaceholder.visibility = View.GONE
                    } else {
                        audioPoster.setImageDrawable(null)
                        audioPoster.visibility = View.GONE
                        audioPosterScrim.visibility = View.GONE
                        audioPlaceholder.visibility = View.VISIBLE
                    }
                }
            }
        }
    }

    private fun togglePlayPause() {
        player?.let { p ->
            if (p.isPlaying) {
                p.pause()
                handler.removeCallbacks(progressUpdater)
            } else {
                p.play()
                handler.post(progressUpdater)
                resetHideTimer()
            }
            updatePlayPauseIcon()
        }
    }

    private fun showSpeedSheet() {
        if (isTv) return
        val p = player ?: return
        if (!p.isPlaying) return
        PlaybackSpeedBottomSheet.newInstance(p.playbackParameters.speed) { speed ->
            p.setPlaybackSpeed(speed)
            context?.let { ctx ->
                PlayerToastHelper.show(ctx, ctx.getString(R.string.player_speed_toast, "${speed}x"))
            }
        }.show(parentFragmentManager, PlaybackSpeedBottomSheet.TAG)
    }

    private fun updatePlayPauseIcon() {
        val playing = player?.isPlaying == true
        btnPlayPause.setImageResource(if (playing) R.drawable.ic_pause else R.drawable.ic_play)
    }

    private fun updateMuteIcon() {
        btnMute.setImageResource(if (isMuted) R.drawable.ic_volume_off else R.drawable.ic_volume_down)
    }

    private fun updateRepeatIcon() {
        val color = if (isRepeat) {
            androidx.core.content.ContextCompat.getColor(requireContext(), R.color.ufm_active_blue)
        } else {
            androidx.core.content.ContextCompat.getColor(requireContext(), R.color.ufm_text_hint)
        }
        btnRepeat.imageTintList = android.content.res.ColorStateList.valueOf(color)
    }

    private var cinemaFallbackPromptedPath: String? = null

    private fun promptCinemaAudioFallback(error: String) {
        val ctx = context ?: return
        if (!isAdded || !isLocalPlayer) return
        if (cinemaFallbackPromptedPath == filePath) return

        val ext = filePath.substringAfterLast('.', "").lowercase()
        val isCinemaExt = za.kilowatch.ultimatefilemanager.media.FFmpegMediaHelper.isCinemaAudioExtension(ext)
        val isDecoderIssue = error.contains("Decoder init failed", ignoreCase = true)
            || error.contains("eac3", ignoreCase = true)
            || error.contains("ac3", ignoreCase = true)
            || error.contains("dts", ignoreCase = true)
            || error.contains("audio/eac3", ignoreCase = true)
            || error.contains("None of the available extractors", ignoreCase = true)
            || error.contains("Device lacks decoder", ignoreCase = true)
            || error.contains("Unsupported audio codec", ignoreCase = true)

        if (!isCinemaExt && !isDecoderIssue) return

        val file = java.io.File(filePath)
        if (!file.exists() || !file.canRead()) return

        cinemaFallbackPromptedPath = filePath

        val displayCodec = when (ext) {
            "eac3", "ec3" -> "Dolby Digital Plus (E-AC-3)"
            "ac3" -> "Dolby Digital (AC-3)"
            "dts", "dtshd" -> "DTS Audio"
            "truehd", "thd" -> "Dolby TrueHD"
            else -> ext.uppercase()
        }
        za.kilowatch.ultimatefilemanager.ui.UfmDialogHelper.showConfirmation(
            context = ctx,
            title = getString(R.string.codec_unsupported_title),
            message = getString(R.string.codec_unsupported_message, displayCodec),
            iconRes = R.drawable.ic_warning,
            positiveText = getString(R.string.convert_and_play),
            negativeText = getString(android.R.string.cancel),
            onPositive = {
                val progress = za.kilowatch.ultimatefilemanager.media.MediaOperationProgressDialog(
                    ctx,
                    getString(R.string.converting_audio),
                    file.name,
                    R.drawable.ic_audio
                )
                progress.show()
                viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
                    val converted = za.kilowatch.ultimatefilemanager.media.FFmpegMediaHelper.transcodeToM4a(file)
                    withContext(Dispatchers.Main) {
                        progress.dismiss()
                        if (!isAdded) return@withContext
                        if (converted != null && converted.exists()) {
                            filePath = converted.absolutePath
                            txtTitle.text = converted.name
                            cinemaFallbackPromptedPath = null
                            initPlayer()
                        } else {
                            android.widget.Toast.makeText(ctx, R.string.error_generic, android.widget.Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            }
        )
    }

    private val progressUpdater = object : Runnable {
        override fun run() {
            player?.let { p ->
                if (!isTracking && !(isTv && isTvSeeking) && p.isPlaying) {
                    val pos = p.currentPosition.toInt()
                    var dur = p.duration
                    if (dur <= 0L && isLocalPlayer) {
                        try {
                            val f = java.io.File(filePath)
                            if (f.exists() && f.canRead()) {
                                val mi = za.kilowatch.ultimatefilemanager.media.FFmpegMediaHelper.getMediaInfo(f)
                                if (mi != null && mi.durationSec > 0L) {
                                    dur = mi.durationSec * 1000L
                                }
                            }
                        } catch (_: Exception) {}
                    }
                    if (dur > 0L) {
                        seekBar.max = dur.toInt()
                        if (isTv) {
                            val skipMs = PlayerPreferencesManager.getSkipLengthMs(requireContext()).toInt()
                            val step = if (skipMs > 0) skipMs else (dur / 100).toInt().coerceIn(5_000, 60_000)
                            seekBar.keyProgressIncrement = step
                        }
                        seekBar.progress = pos
                        updateTimeLabels(pos, dur.toInt())
                    }
                }
            }
            if (isAdded && !isRemoving) handler.postDelayed(this, 1000)
        }
    }

    private fun cancelTvSeek() {
        if (!isTvSeeking) return
        isTvSeeking = false
        updateSeek()
        resetHideTimer()
    }

    private fun updateSeek() {
        player?.let { p ->
            val pos = p.currentPosition.toInt()
            var dur = p.duration
            if (dur <= 0L && isLocalPlayer) {
                try {
                    val f = java.io.File(filePath)
                    if (f.exists() && f.canRead()) {
                        val mi = za.kilowatch.ultimatefilemanager.media.FFmpegMediaHelper.getMediaInfo(f)
                        if (mi != null && mi.durationSec > 0L) {
                            dur = mi.durationSec * 1000L
                        }
                    }
                } catch (_: Exception) {}
            }
            if (dur > 0L) {
                seekBar.max = dur.toInt()
                if (isTv) {
                    val skipMs = PlayerPreferencesManager.getSkipLengthMs(requireContext()).toInt()
                    val step = if (skipMs > 0) skipMs else (dur / 100).toInt().coerceIn(5_000, 60_000)
                    seekBar.keyProgressIncrement = step
                }
                seekBar.progress = pos
                updateTimeLabels(pos, dur.toInt())
            }
        }
    }

    private fun updateTimeLabels(posMs: Int, durMs: Int) {
        val remMs = durMs - posMs
        txtElapsed.text = formatTime(posMs)
        txtRemaining.text = "-" + formatTime(remMs.coerceAtLeast(0))
    }

    private fun formatTime(ms: Int): String {
        var s = ms / 1000
        val m = s / 60
        s %= 60
        return String.format("%02d:%02d", m, s)
    }

    private val hideControlsRunnable = Runnable {
        controlsLayout.animate().alpha(0f).setDuration(300).withEndAction {
            if (isAdded) {
                controlsLayout.visibility = View.GONE
            }
        }
        topBar.animate().alpha(0f).setDuration(300).withEndAction {
            if (isAdded) {
                topBar.visibility = View.GONE
            }
        }
    }

    private fun resetHideTimer() {
        val safeContext = context ?: return
        isRepeatingPlayback = false
        handler.removeCallbacks(hideControlsRunnable)
        controlsLayout.visibility = View.VISIBLE
        controlsLayout.alpha = 1f
        topBar.visibility = View.VISIBLE
        topBar.alpha = 1f
        if (player?.isPlaying == true) {
            handler.postDelayed(hideControlsRunnable, ControlsTimeoutManager.loadDurationMs(safeContext))
        }
    }

    override fun onPause() {
        super.onPause()
        gestureController?.cancelHoldSpeed()
        player?.let {
            if (it.isPlaying) it.pause()
        }
        handler.removeCallbacks(progressUpdater)
        handler.removeCallbacks(hideControlsRunnable)
    }

    override fun onResume() {
        super.onResume()
        if (::playerView.isInitialized) {
            SubtitleStyleApplier.apply(playerView, requireContext())
        }
        player?.let {
            if (!it.isPlaying) {
                it.play()
                handler.post(progressUpdater)
            }
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        gestureController?.cancelHoldSpeed()
        gestureController = null
        gestureOverlay = null
        handler.removeCallbacksAndMessages(null)
        player?.let {
            it.stop()
            it.release()
        }
        player = null
        playerView.player = null
    }

    private fun dp(px: Int): Int = (px * resources.displayMetrics.density).toInt()
}
