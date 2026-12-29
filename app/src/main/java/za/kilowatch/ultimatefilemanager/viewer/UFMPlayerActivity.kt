package za.kilowatch.ultimatefilemanager.viewer

import java.io.File
import androidx.appcompat.app.AppCompatActivity
import androidx.activity.OnBackPressedCallback
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.media.MediaDataSource
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.GestureDetector
import android.view.SurfaceView
import android.view.View
import android.view.WindowManager
import android.content.pm.ActivityInfo
import androidx.activity.result.contract.ActivityResultContracts
import za.kilowatch.ultimatefilemanager.ui.setAccessibleTooltip
import za.kilowatch.ultimatefilemanager.viewer.dialogs.AudioTuningDialog
import za.kilowatch.ultimatefilemanager.viewer.dialogs.ChapterPickerDialog
import za.kilowatch.ultimatefilemanager.viewer.dialogs.DelaySyncDialog
import za.kilowatch.ultimatefilemanager.viewer.dialogs.PlaybackHistoryDialog
import za.kilowatch.ultimatefilemanager.viewer.dialogs.PlayerLayoutCustomizerDialog
import za.kilowatch.ultimatefilemanager.viewer.dialogs.PlayerQuickMenuDialog
import za.kilowatch.ultimatefilemanager.viewer.dialogs.ShaderManagerDialog
import za.kilowatch.ultimatefilemanager.viewer.dialogs.SleepTimerDialog
import za.kilowatch.ultimatefilemanager.viewer.dialogs.VideoTuningDialog
import za.kilowatch.ultimatefilemanager.viewer.engine.AspectMode
import za.kilowatch.ultimatefilemanager.viewer.engine.ChapterInfo
import za.kilowatch.ultimatefilemanager.viewer.engine.DecoderMode
import za.kilowatch.ultimatefilemanager.viewer.engine.ErrorCategory
import za.kilowatch.ultimatefilemanager.viewer.engine.MediaSourceRequest
import za.kilowatch.ultimatefilemanager.viewer.engine.MpvNativeBridge
import za.kilowatch.ultimatefilemanager.viewer.engine.MpvRendererMode
import za.kilowatch.ultimatefilemanager.viewer.engine.MpvVideoEngine
import za.kilowatch.ultimatefilemanager.viewer.engine.PlaybackControlMath
import za.kilowatch.ultimatefilemanager.viewer.engine.PlaybackErrorClassifier
import za.kilowatch.ultimatefilemanager.viewer.engine.PlaybackErrorInfo
import za.kilowatch.ultimatefilemanager.viewer.dialogs.TvPlaybackSpeedDialog
import za.kilowatch.ultimatefilemanager.viewer.engine.PlayerTrackInfo
import za.kilowatch.ultimatefilemanager.viewer.engine.ResumeBehavior
import za.kilowatch.ultimatefilemanager.viewer.engine.StandardVideoEngine
import za.kilowatch.ultimatefilemanager.viewer.engine.TrackFallbackState
import za.kilowatch.ultimatefilemanager.viewer.engine.VideoEngineType
import za.kilowatch.ultimatefilemanager.viewer.engine.VideoPlaybackEngine
import za.kilowatch.ultimatefilemanager.storage.SafTreeManager
import za.kilowatch.ultimatefilemanager.viewer.history.PlaybackHistoryRepository
import za.kilowatch.ultimatefilemanager.viewer.history.PlaybackResumePolicy
import android.content.res.ColorStateList
import androidx.core.widget.ImageViewCompat
import za.kilowatch.ultimatefilemanager.viewer.tools.PlayerActionCatalog
import za.kilowatch.ultimatefilemanager.viewer.tools.PlayerButtonConfig
import za.kilowatch.ultimatefilemanager.viewer.tools.ShaderManager
import za.kilowatch.ultimatefilemanager.viewer.tools.SleepTimerEngine
import za.kilowatch.ultimatefilemanager.viewer.tools.SleepTimerManager
import za.kilowatch.ultimatefilemanager.viewer.tools.SleepTimerMode
import android.view.View.GONE
import android.view.View.VISIBLE
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.TrackGroup
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.common.util.Util
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import androidx.media3.ui.SubtitleView
import za.kilowatch.ultimatefilemanager.viewer.subtitles.SubtitleStyleApplier
import za.kilowatch.ultimatefilemanager.viewer.subtitles.CaptioningObserver
import za.kilowatch.ultimatefilemanager.viewer.subtitles.SubtitleStyleDialog
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.floatingactionbutton.FloatingActionButton
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.network.DlnaShareClient
import za.kilowatch.ultimatefilemanager.network.DropboxShareClient
import za.kilowatch.ultimatefilemanager.network.FtpShareClient
import za.kilowatch.ultimatefilemanager.network.GoogleDriveShareClient
import za.kilowatch.ultimatefilemanager.network.IRandomAccessFile
import za.kilowatch.ultimatefilemanager.network.NetworkHttpProxyServer
import za.kilowatch.ultimatefilemanager.network.NetworkShare
import za.kilowatch.ultimatefilemanager.network.NetworkShareRepository
import za.kilowatch.ultimatefilemanager.network.NfsShareClient
import za.kilowatch.ultimatefilemanager.network.OnedriveShareClient
import za.kilowatch.ultimatefilemanager.network.S3ShareClient
import za.kilowatch.ultimatefilemanager.network.ShareType
import za.kilowatch.ultimatefilemanager.network.SmbShareClient
import za.kilowatch.ultimatefilemanager.network.SshShareClient
import za.kilowatch.ultimatefilemanager.network.WebDavShareClient
import za.kilowatch.ultimatefilemanager.settings.ControlsTimeoutManager
import za.kilowatch.ultimatefilemanager.storage.SortFilterPreferenceManager
import za.kilowatch.ultimatefilemanager.settings.LocaleHelper
import za.kilowatch.ultimatefilemanager.settings.PlayerPreferencesManager
import za.kilowatch.ultimatefilemanager.settings.BackgroundVideoMode
import za.kilowatch.ultimatefilemanager.settings.AutoplayPreferenceManager
import za.kilowatch.ultimatefilemanager.settings.RepeatMode
import za.kilowatch.ultimatefilemanager.util.DeviceUtils
import za.kilowatch.ultimatefilemanager.util.NaturalSort
import za.kilowatch.ultimatefilemanager.util.GoRoLog
import java.util.ArrayList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import za.kilowatch.ultimatefilemanager.viewer.lyrics.LyricSourceType
import za.kilowatch.ultimatefilemanager.viewer.lyrics.LyricTrack
import za.kilowatch.ultimatefilemanager.viewer.lyrics.LyricsOverlayView
import za.kilowatch.ultimatefilemanager.viewer.lyrics.LyricsRepository
import androidx.lifecycle.lifecycleScope
import za.kilowatch.ultimatefilemanager.network.NetworkFile

import za.kilowatch.ultimatefilemanager.network.SubtitleIntentHelper

/**
 * UFM Media Player — Full-featured audio/video player.
 *
 * Rewritten to bind to [UFMPlaybackService] instead of owning the ExoPlayer directly.
 * The service handles background playback, notification, and audio focus.
 * This Activity handles the full-screen player UI, controls, PiP, and now-playing views.
 */
class UFMPlayerActivity : AppCompatActivity() {

    // ── Views ───────────────────────────────────────────────────────
    private lateinit var playerView: PlayerView
    private var player: ExoPlayer? = null   // Set from service when bound (for track selection etc.)

    private lateinit var btnPlayPause: View
    private lateinit var btnNext: ImageButton
    private lateinit var btnPrev: ImageButton
    private lateinit var btnShuffle: ImageButton
    private lateinit var btnRepeat: ImageButton
    private lateinit var seekBar: SeekBar
    private lateinit var txtElapsed: TextView
    private lateinit var txtRemaining: TextView
    private lateinit var txtTitle: TextView
    private lateinit var audioPoster: ImageView
    private lateinit var audioPlaceholder: ImageView
    private lateinit var audioPosterScrim: View
    private lateinit var loadingSpinner: ProgressBar
    private lateinit var bufferingLayout: View
    private lateinit var controlsLayout: View
    private lateinit var topBar: View
    private lateinit var btnAudioTrack: ImageButton
    private lateinit var btnSubtitles: ImageButton
    private var btnLyrics: ImageButton? = null
    private var lyricsOverlay: LyricsOverlayView? = null
    private lateinit var btnSettings: ImageButton
    private var isOpeningPlayerSettings = false
    private var engineBeforeSettings: VideoEngineType? = null
    private var decoderBeforeSettings: DecoderMode? = null
    private lateinit var btnSkipBack: ImageButton
    private lateinit var btnSkipForward: ImageButton
    private val subtitleView: SubtitleView? get() = if (::playerView.isInitialized) playerView.subtitleView else null
    private var btnTrackSheetSubtitleStyle: ImageButton? = null
    private var captioningObserver: CaptioningObserver? = null
    private lateinit var trackSheetLayout: View
    private lateinit var trackSheetList: LinearLayout
    private lateinit var trackSheetTitle: TextView
    private lateinit var svgPlayerView: SvgAnimationPlayerView

    // ── Dedicated SVG Animation Controls ───────────────────────────
    private var isSvgInteractiveMode: Boolean = false
    private var btnSvgModeToggle: ImageButton? = null
    private var btnSvgSpeed: ImageButton? = null
    private var btnSvgRestart: ImageButton? = null
    private var btnSvgPrevPanel: ImageButton? = null
    private var btnSvgNextPanel: ImageButton? = null
    private var svgInteractivePill: View? = null
    private var btnPillControls: ImageButton? = null
    private var btnPillClose: ImageButton? = null
    private var txtTvInteractiveHint: TextView? = null
    private var currentSvgBytes: ByteArray? = null

    // ── TV Playlist Drawer Views ───────────────────────────────────
    private var sideControlsLayout: View? = null
    private var playlistDrawerLayout: View? = null
    private var rvTvPlaylist: RecyclerView? = null
    private var btnPlaylist: ImageButton? = null
    private var txtPlaylistCount: TextView? = null
    private var txtTvPlaylistEmpty: TextView? = null
    private var btnPlaylistClose: ImageView? = null
    private var tvPlaylistAdapter: TvPlayerPlaylistAdapter? = null
    private var isTvPlaylistDrawerOpen: Boolean = false

    // ── Gesture Controls ────────────────────────────────────────────
    private var gestureOverlay: PlayerGestureOverlayView? = null
    private var gestureController: PlayerGestureController? = null
    private var currentTrackInfo: QueueItem? = null

    // ── Dual-Engine & mpvRx Pro Controls ────────────────────────────
    private var mpvSurfaceView: SurfaceView? = null
    private var txtEngineBadge: TextView? = null
    private var txtSleepTimerBadge: TextView? = null
    private var txtAbLoopBadge: TextView? = null
    private var btnQuickMenu: ImageButton? = null
    private var btnScreenLock: ImageButton? = null
    private var btnRotateScreen: ImageButton? = null
    private var btnAspectMode: ImageButton? = null
    private var btnScreenshot: ImageButton? = null
    private var customizableControlsStrip: LinearLayout? = null
    private val extraActionButtons = mutableMapOf<String, ImageButton>()
    private var tvFocusHintHelper: za.kilowatch.ultimatefilemanager.ui.TvHeaderFocusHintHelper? = null

    private var activeEngineType: VideoEngineType = VideoEngineType.STANDARD
    private var activeVideoEngine: VideoPlaybackEngine? = null
    private var mpvEngine: MpvVideoEngine? = null
    private var standardEngine: StandardVideoEngine? = null
    private var activeAspectMode: AspectMode = AspectMode.FIT
    private var aspectModeInitialized: Boolean = false
    private var isScreenLocked: Boolean = false
    private var abLoopPointA: Long? = null
    private var abLoopPointB: Long? = null
    private var holdSpeedPrevious: Float = 1.0f
    private var mpvAudioTracks: List<PlayerTrackInfo> = emptyList()
    private var mpvSubTracks: List<PlayerTrackInfo> = emptyList()
    private var mpvSecondarySubId: Int? = null
    private var mpvChapters: List<ChapterInfo> = emptyList()
    private var txtChapterSeek: TextView? = null
    private val trackFallbackState = TrackFallbackState()
    private val failureTracker = za.kilowatch.ultimatefilemanager.viewer.engine.ConsecutiveFailureTracker()
    private val subtitleDirCache = java.util.concurrent.ConcurrentHashMap<String, List<NetworkFile>>()
    private var activeErrorDialog: androidx.appcompat.app.AlertDialog? = null
    private var mpvProbeJob: kotlinx.coroutines.Job? = null
    private var engineLoadJob: kotlinx.coroutines.Job? = null
    private var lastInitializedVideoTrackPath: String? = null
    private var sleepTimerManager: SleepTimerManager? = null
    private val historyRepository by lazy { PlaybackHistoryRepository(this) }

    private val shaderImportLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        val name = uri.lastPathSegment?.substringAfterLast('/') ?: "custom.glsl"
        lifecycleScope.launch(Dispatchers.IO) {
            val mgr = ShaderManager(this@UFMPlayerActivity)
            val res = mgr.importShader(uri, name)
            val enabledPaths = if (res.isSuccess) mgr.getEnabledShaderPaths() else emptyList()
            withContext(Dispatchers.Main) {
                if (isFinishing || isDestroyed) return@withContext
                if (res.isSuccess) {
                    Toast.makeText(
                        this@UFMPlayerActivity,
                        getString(R.string.player_shaders_imported, res.getOrNull()?.name ?: name),
                        Toast.LENGTH_SHORT
                    ).show()
                    (supportFragmentManager.findFragmentByTag("ShaderManager") as? ShaderManagerDialog)?.refreshList()
                    if (activeEngineType == VideoEngineType.MPV_PRO) {
                        activeVideoEngine?.applyShaders(enabledPaths)
                    }
                } else {
                    Toast.makeText(
                        this@UFMPlayerActivity,
                        res.exceptionOrNull()?.message ?: getString(R.string.player_shaders_import_error),
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }
    }

    private var pendingExternalTrackIsAudio: Boolean = false
    private var pendingExternalTrackIsLyrics: Boolean = false
    private var availableLyricTracks: MutableList<LyricTrack> = mutableListOf()
    private var activeLyricTrack: LyricTrack? = null
    private var lyricsLoadJob: Job? = null

    private val externalLyricsPickerLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        loadExternalLyricsFromPicker(uri.toString(), null)
    }

    private val externalSubPickerLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        if (activeEngineType == VideoEngineType.MPV_PRO) {
            activeVideoEngine?.addExternalSubtitle(uri.toString(), isUri = true)
        } else {
            Toast.makeText(this, getString(R.string.player_ext_sub_mpv_hint), Toast.LENGTH_SHORT).show()
        }
    }

    private val externalAudioPickerLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        if (activeEngineType == VideoEngineType.MPV_PRO) {
            activeVideoEngine?.addExternalAudio(uri.toString(), isUri = true)
        } else {
            Toast.makeText(this, getString(R.string.player_ext_audio_mpv_hint), Toast.LENGTH_SHORT).show()
        }
    }

    private val unifiedMediaPickerLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode != RESULT_OK) return@registerForActivityResult
        val selectedPath = result.data?.getStringExtra(
            za.kilowatch.ultimatefilemanager.storage.FileBrowserActivity.RESULT_SELECTED_PATH
        ) ?: return@registerForActivityResult
        if (pendingExternalTrackIsLyrics) {
            loadExternalLyricsFromPicker(selectedPath, null)
            return@registerForActivityResult
        }
        if (activeEngineType != VideoEngineType.MPV_PRO) {
            Toast.makeText(
                this,
                getString(if (pendingExternalTrackIsAudio) R.string.player_ext_audio_mpv_hint else R.string.player_ext_sub_mpv_hint),
                Toast.LENGTH_SHORT
            ).show()
            return@registerForActivityResult
        }
        val isUri = selectedPath.startsWith("content://")
        if (pendingExternalTrackIsAudio) {
            activeVideoEngine?.addExternalAudio(selectedPath, isUri = isUri)
        } else {
            activeVideoEngine?.addExternalSubtitle(selectedPath, isUri = isUri)
        }
    }

    private fun launchExternalTrackPicker(isAudio: Boolean, isLyrics: Boolean = false) {
        if (!isLyrics && activeEngineType != VideoEngineType.MPV_PRO) {
            Toast.makeText(
                this,
                getString(if (isAudio) R.string.player_ext_audio_mpv_hint else R.string.player_ext_sub_mpv_hint),
                Toast.LENGTH_SHORT
            ).show()
            return
        }
        pendingExternalTrackIsAudio = isAudio
        pendingExternalTrackIsLyrics = isLyrics
        val extensions = when {
            isLyrics -> "lrc,cdg"
            isAudio -> "mp3,aac,m4a,flac,ogg,opus,ac3,dts,wav,wma,mka"
            else -> "srt,ass,ssa,vtt,sub,idx,sup,smi"
        }
        val titleRes = when {
            isLyrics -> R.string.player_lyrics_load_external_cdg
            isAudio -> R.string.player_add_external_audio
            else -> R.string.player_action_load_ext_sub
        }
        za.kilowatch.ultimatefilemanager.ui.UfmDialogHelper.showConfirmation(
            context = this,
            title = getString(R.string.player_picker_title),
            message = getString(titleRes),
            iconRes = when {
                isLyrics -> R.drawable.ic_lyrics
                isAudio -> R.drawable.ic_audio
                else -> R.drawable.ic_subtitles
            },
            positiveText = getString(R.string.player_picker_ufm),
            negativeText = getString(R.string.player_picker_system),
            onPositive = {
                val intent = Intent(this, za.kilowatch.ultimatefilemanager.storage.StorageBrowserActivity::class.java).apply {
                    putExtra(za.kilowatch.ultimatefilemanager.storage.FileBrowserActivity.EXTRA_PICKER_MODE, true)
                    putExtra(za.kilowatch.ultimatefilemanager.storage.FileBrowserActivity.EXTRA_PICKER_EXTENSIONS, extensions)
                }
                unifiedMediaPickerLauncher.launch(intent)
            },
            onNegative = {
                try {
                    when {
                        isLyrics -> externalLyricsPickerLauncher.launch(arrayOf("*/*"))
                        isAudio -> externalAudioPickerLauncher.launch(arrayOf("audio/*", "*/*"))
                        else -> externalSubPickerLauncher.launch(arrayOf("*/*"))
                    }
                } catch (_: android.content.ActivityNotFoundException) {
                    Toast.makeText(this, R.string.player_picker_ufm, Toast.LENGTH_SHORT).show()
                }
            }
        )
    }

    // ── Next-Track Overlay ──────────────────────────────────────────
    private var nextTrackOverlay: NextTrackOverlayView? = null
    private var hasPendingNextTrack = false
    private var pendingAutoPlayOnTrackStart = false

    private fun getOrCreateNextTrackOverlay(): NextTrackOverlayView {
        nextTrackOverlay?.let { return it }
        return NextTrackOverlayView(this).apply {
            id = R.id.nextTrackOverlay
            val root = findViewById<android.widget.FrameLayout>(R.id.main)
            if (root != null) {
                val lp = android.widget.FrameLayout.LayoutParams(
                    android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                    android.widget.FrameLayout.LayoutParams.WRAP_CONTENT
                )
                lp.gravity = android.view.Gravity.BOTTOM
                root.addView(this, lp)
            }
            nextTrackOverlay = this
        }
    }

    // ── PiP Helpers & Parameter Updates ────────────────────────────

    private fun gcd(a: Int, b: Int): Int = if (b == 0) a else gcd(b, a % b)

    private fun calculateValidAspectRatio(): android.util.Rational {
        val vSize = player?.videoSize
        var width = vSize?.width ?: 0
        var height = vSize?.height ?: 0
        val rotation = vSize?.unappliedRotationDegrees ?: 0

        if (rotation == 90 || rotation == 270) {
            val temp = width
            width = height
            height = temp
        }

        if (width > 0 && height > 0) {
            val ratio = width.toFloat() / height.toFloat()
            return when {
                ratio < (1f / 2.39f) -> android.util.Rational(100, 239)
                ratio > 2.39f -> android.util.Rational(239, 100)
                else -> {
                    val d = gcd(width, height)
                    if (d > 0) android.util.Rational(width / d, height / d) else android.util.Rational(width, height)
                }
            }
        }
        return android.util.Rational(16, 9)
    }

    @android.annotation.TargetApi(android.os.Build.VERSION_CODES.O)
    private fun buildPiPParams(isPlaying: Boolean): android.app.PictureInPictureParams.Builder {
        val pipBuilder = android.app.PictureInPictureParams.Builder()

        val prevIntent = Intent(this, UFMPlaybackService::class.java)
            .setAction(UFMPlaybackService.ACTION_SKIP_PREV)
        val prevPendingIntent = PendingIntent.getService(
            this, 12, prevIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val prevAction = android.app.RemoteAction(
            android.graphics.drawable.Icon.createWithResource(this, R.drawable.ic_skip_previous),
            "Previous", "Previous",
            prevPendingIntent
        )

        val toggleIntent = Intent(this, UFMPlaybackService::class.java)
            .setAction(UFMPlaybackService.ACTION_TOGGLE)
        val togglePendingIntent = PendingIntent.getService(
            this, 10, toggleIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val toggleAction = android.app.RemoteAction(
            android.graphics.drawable.Icon.createWithResource(this,
                if (isPlaying) R.drawable.ic_pause else R.drawable.ic_play),
            getString(if (isPlaying) R.string.mini_player_pause_content_desc else R.string.mini_player_play_content_desc),
            getString(if (isPlaying) R.string.mini_player_pause_content_desc else R.string.mini_player_play_content_desc),
            togglePendingIntent
        )

        val nextIntent = Intent(this, UFMPlaybackService::class.java)
            .setAction(UFMPlaybackService.ACTION_SKIP_NEXT)
        val nextPendingIntent = PendingIntent.getService(
            this, 13, nextIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val nextAction = android.app.RemoteAction(
            android.graphics.drawable.Icon.createWithResource(this, R.drawable.ic_skip_next),
            "Next", "Next",
            nextPendingIntent
        )

        pipBuilder.setActions(listOf(prevAction, toggleAction, nextAction))

        val rational = calculateValidAspectRatio()
        pipBuilder.setAspectRatio(rational)

        if (::playerView.isInitialized && playerView.visibility == View.VISIBLE) {
            val sourceRect = android.graphics.Rect()
            if (playerView.getGlobalVisibleRect(sourceRect) && sourceRect.width() > 0 && sourceRect.height() > 0) {
                pipBuilder.setSourceRectHint(sourceRect)
            }
        }

        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
            val isVideo = currentTrackInfo?.isVideo == true || playbackService?.currentQueueItem?.isVideo == true
            val pipPrefEnabled = PlayerPreferencesManager.getBackgroundVideoMode(this) == BackgroundVideoMode.PIP
            val canAutoEnter = isPlaying && isVideo && pipPrefEnabled && !isTv
            pipBuilder.setAutoEnterEnabled(canAutoEnter)
        }

        return pipBuilder
    }

    @android.annotation.TargetApi(android.os.Build.VERSION_CODES.O)
    private fun updatePiPParams() {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.O || isTv) return
        val svc = playbackService
        val isPlaying = svc?.isPlaying == true
        try {
            val pipBuilder = buildPiPParams(isPlaying)
            setPictureInPictureParams(pipBuilder.build())
        } catch (_: Exception) {}
    }

    @android.annotation.TargetApi(android.os.Build.VERSION_CODES.O)
    private fun updatePiPActions(isPlaying: Boolean) {
        updatePiPParams()
    }

    // ── Queue Drawer ───────────────────────────────────────────────
    private var queueDrawerLayout: View? = null
    private var queueRecyclerView: RecyclerView? = null
    private var queueAdapter: QueueAdapter? = null
    private var isQueueDrawerOpen = false

    // ── Intent Extras (passed to service) ────────────────────────────
    private var playlist: ArrayList<String> = ArrayList()
    private var currentIndex = 0
    private var shareId: String = ""
    private var shareHost: String = ""
    private var shareUsername: String = ""
    private var shareName: String = ""
    private var provider: String = ""
    private var remotePathExtra: String = ""
    private var initialFileSize: Long = 0L
    private var sizesMap: Map<String, Long> = emptyMap()
    private var initialPath: String = ""
    private var codecFallbackSourcePath: Pair<String, String>? = null

    // ── State ───────────────────────────────────────────────────────
    private var isShowingSheet = false
    private var currentSheetMode = -1
    private var currentAudioTracks: List<AudioTrackInfo> = emptyList()
    private var currentSubtitleTracks: List<SubtitleTrackInfo> = emptyList()
    private var externalSubtitleInfos: List<SubtitleTrackInfo> = emptyList()
    private var isPiP = false
    private var isTv = false
    private var isTvSeeking = false

    private val handler = Handler(Looper.getMainLooper())
    private var isTracking = false
    private var mjpegPlayer: za.kilowatch.ultimatefilemanager.media.MjpegPlayerHelper? = null

    private val speedGestureDetector by lazy {
        GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onLongPress(e: android.view.MotionEvent) {
                showSpeedSheet()
            }
        })
    }

    // ── Service Binding ──────────────────────────────────────────────

    private var playbackService: UFMPlaybackService? = null
    private var bound = false

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            val binder = service as? UFMPlaybackService.LocalBinder ?: return
            playbackService = binder.getService().also { svc ->
                if (svc.queueManager.isEmpty && initialPath.isNotEmpty()) {
                    intent.putExtra("initialPath", initialPath)
                    UFMPlaybackService.start(this@UFMPlayerActivity, intent)
                }
                if (currentTrackInfo == null) {
                    currentTrackInfo = svc.queueManager.currentItem
                }
                // If service queue has only 1 item and activity has full playlist, sync it
                if (svc.queueManager.size <= 1 && playlist.size > 1) {
                    val items = playlist.map { path ->
                        val ext = path.substringAfterLast('.', "").lowercase()
                        val size = sizesMap[path] ?: if (shareId.isEmpty()) {
                            try { File(path).length() } catch (_: Exception) { 0L }
                        } else (if (path == playlist.getOrNull(currentIndex)) initialFileSize else 0L)
                        QueueItem(
                            path = path,
                            isVideo = !FileViewerRouter.isAudio(ext),
                            fileSize = size,
                            shareId = shareId.ifEmpty { null },
                            shareHost = shareHost.ifEmpty { null },
                            shareUsername = shareUsername.ifEmpty { null },
                            shareName = shareName.ifEmpty { null },
                            provider = provider.ifEmpty { null },
                            remotePath = remotePathExtra.ifEmpty { null }
                        )
                    }
                    svc.updateQueue(items, currentIndex)
                }

                // Set player reference for track operations
                val p = svc.getPlayer()
                player = p
                playerView.player = p
                applySubtitleStyle()
                p?.removeListener(activityPlayerListener)
                p?.addListener(activityPlayerListener)
                p?.currentTracks?.let { tracks ->
                    if (!tracks.isEmpty) detectAndUpdateTracks(tracks)
                }
                // Proactively check cinema audio decoder availability
                val startPath = currentTrackInfo?.path ?: initialPath
                val startExt = startPath.substringAfterLast('.', "").lowercase()
                if (za.kilowatch.ultimatefilemanager.media.FFmpegMediaHelper.isCinemaAudioExtension(startExt)) {
                    if (!za.kilowatch.ultimatefilemanager.media.FFmpegMediaHelper.hasDecoderForAudioExtension(startExt)) {
                        checkAndPromptCinemaAudioFallback("Device lacks decoder for $startExt")
                    }
                }
                // Register to receive callbacks
                svc.registerCallback(playbackCallback)
                // Push current state
                updatePlayPauseIcon()
                p?.let { pl ->
                    if (pl.isPlaying) handler.post(progressUpdater)
                }
                // Sync shuffle and repeat button state
                updateAlpha(btnShuffle, svc.isShuffle)
                updateRepeatButton(svc.repeatMode)
                // Update queue display
                playbackCallback.onQueueChanged(svc.queueManager.queue)
                val activeAudioPath = currentTrackInfo?.takeIf { !it.isVideo }?.path
                if (!activeAudioPath.isNullOrEmpty() && availableLyricTracks.isEmpty() && lyricsLoadJob == null) {
                    loadLyricsForCurrentTrack(activeAudioPath)
                }
            }
            bound = true
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            player?.removeListener(activityPlayerListener)
            player = null
            playerView.player = null
            playbackService = null
            bound = false
        }
    }

    // ── Track & Playback Listeners ─────────────────────────────────

    private val activityPlayerListener = object : Player.Listener {
        override fun onTracksChanged(tracks: Tracks) {
            runOnUiThread {
                if (activeEngineType == VideoEngineType.MPV_PRO) return@runOnUiThread
                detectAndUpdateTracks(tracks)
            }
        }

        override fun onVideoSizeChanged(videoSize: androidx.media3.common.VideoSize) {
            runOnUiThread {
                updatePiPParams()
            }
        }
    }

    private val playbackCallback = object : UFMPlaybackService.PlaybackCallback {
        override fun onProgressUpdate(position: Long, duration: Long) {
            if (activeEngineType == VideoEngineType.MPV_PRO) return
            if (!isTracking && !(isTv && isTvSeeking) && !isPiP) {
                val effDur = if (duration > 0) duration else (playbackService?.duration ?: 0L)
                if (effDur > 0) {
                    seekBar.max = effDur.toInt()
                    if (isTv) {
                        val skipMs = PlayerPreferencesManager.getSkipLengthMs(this@UFMPlayerActivity).toInt()
                        val step = if (skipMs > 0) skipMs else (effDur / 100).toInt().coerceIn(5_000, 60_000)
                        seekBar.keyProgressIncrement = step
                    }
                    seekBar.progress = position.toInt()
                    updateTimeLabels(position.toInt(), effDur.toInt())
                }
            }
        }

        override fun onTrackChanged(trackInfo: QueueItem?) {
            runOnUiThread {
                cancelPendingMpvProbe()
        subtitleDirCache.clear()
                cinemaFallbackPromptedPath = null
                currentTrackInfo = trackInfo
                hasPendingNextTrack = false
                nextTrackOverlay?.hideImmediately()
                if (trackInfo != null && trackInfo.path.isNotEmpty()) {
                    val trackPath = trackInfo.path
                    val ext = trackPath.substringAfterLast('.', "").lowercase()
                    if (za.kilowatch.ultimatefilemanager.media.FFmpegMediaHelper.isCinemaAudioExtension(ext)) {
                        if (!za.kilowatch.ultimatefilemanager.media.FFmpegMediaHelper.hasDecoderForAudioExtension(ext)) {
                            checkAndPromptCinemaAudioFallback("Device lacks decoder for $ext")
                        }
                    }
                    val displayPath = resolveSourcePath(trackPath)
                    val displayIsVideo = if (displayPath != trackPath) {
                        isPathVideo(displayPath)
                    } else {
                        trackInfo.isVideo
                    }
                    updateToolbarTitle(
                        path = displayPath,
                        isVideo = displayIsVideo,
                        metadataTitle = if (displayIsVideo) null else trackInfo.title,
                        explicitDisplayName = explicitDisplayNameFor(displayPath)
                    )

                    val newIdx = playlist.indexOf(trackPath).takeIf { it >= 0 }
                        ?: (playbackService?.queueManager?.currentIndex ?: currentIndex)
                            .coerceIn(0, (playlist.size - 1).coerceAtLeast(0))
                    currentIndex = newIdx
                    if (isTv) {
                        tvPlaylistAdapter?.setCurrentIndex(newIdx)
                    }

                    if (ext == "svg" || ext == "svgz") {
                        pendingAutoPlayOnTrackStart = false
                        loadSvgFile(trackPath)
                        return@runOnUiThread
                    } else if (::svgPlayerView.isInitialized && svgPlayerView.visibility == View.VISIBLE) {
                        svgPlayerView.pause()
                        svgPlayerView.visibility = View.GONE
                        updateSvgControlsVisibility(false)
                    }

                    // Switch audio/video mode
                    val isAudio = trackInfo.isVideo.not()
                    if (isAudio) {
                        pendingAutoPlayOnTrackStart = false
                        if (isPiP) {
                            // If advancing to an audio track while in PiP, dismiss PiP window;
                            // playback service continues seamlessly in the background.
                            finish()
                            return@runOnUiThread
                        }
                        playerView.visibility = View.GONE
                        applyConfiguredButtonVisibility()

                        val cached = za.kilowatch.ultimatefilemanager.audio.AudioCoverHelper.getCachedArt(trackInfo.path)
                        if (cached != null) {
                            audioPoster.setImageBitmap(cached)
                            audioPoster.scaleType = ImageView.ScaleType.FIT_CENTER
                            audioPoster.visibility = View.VISIBLE
                            audioPosterScrim.visibility = View.GONE
                            audioPlaceholder.visibility = View.GONE
                        } else if (za.kilowatch.ultimatefilemanager.audio.AudioCoverHelper.isKnownNoArt(trackInfo.path)) {
                            audioPoster.setImageDrawable(null)
                            audioPoster.visibility = View.GONE
                            audioPosterScrim.visibility = View.GONE
                            audioPlaceholder.visibility = View.VISIBLE
                        } else {
                            audioPoster.setImageDrawable(null)
                            audioPoster.visibility = View.GONE
                            audioPosterScrim.visibility = View.GONE
                            audioPlaceholder.visibility = View.VISIBLE

                            val trackPath = trackInfo.path
                            lifecycleScope.launch(Dispatchers.IO) {
                                val bmp = za.kilowatch.ultimatefilemanager.audio.AudioCoverHelper.extractCover(this@UFMPlayerActivity, trackPath, 1024)
                                withContext(Dispatchers.Main) {
                                    if (currentTrackInfo?.path == trackPath) {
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
                        loadLyricsForCurrentTrack(trackInfo.path)
                    } else {
                        clearLyricsState()
                        audioPoster.setImageDrawable(null)
                        audioPoster.visibility = View.GONE
                        audioPosterScrim.visibility = View.GONE
                        audioPlaceholder.visibility = View.GONE
                        applyConfiguredButtonVisibility()
                        if (lastInitializedVideoTrackPath != trackInfo.path) {
                            lastInitializedVideoTrackPath = trackInfo.path
                            initDualEngineForVideoTrack(trackInfo)
                        }
                    }

                    // Reset external subtitles for the new track, then scan in parallel
                    externalSubtitleInfos = emptyList()
                    val isNetwork = shareId.isNotEmpty() || shareHost.isNotEmpty()
                    if (trackInfo.isVideo && isNetwork) {
                        this@UFMPlayerActivity.lifecycleScope.launch {
                            val scanned = withContext(Dispatchers.IO) {
                                scanNetworkSubtitles(trackInfo.path)
                            }
                            // Update on main thread and refresh the track sheet
                            externalSubtitleInfos = scanned
                            player?.currentTracks?.let { detectAndUpdateTracks(it) }
                        }
                    } else if (trackInfo.isVideo) {
                        // Local file — run synchronously off main thread
                        this@UFMPlayerActivity.lifecycleScope.launch(Dispatchers.IO) {
                            val scanned = scanExternalSubtitles(trackInfo.path)
                            withContext(Dispatchers.Main) {
                                externalSubtitleInfos = scanned
                                player?.currentTracks?.let { detectAndUpdateTracks(it) }
                            }
                        }
                    }
                    updatePiPParams()
                }
            }
        }

        override fun onPlaybackStateChanged(isPlaying: Boolean, state: Int, isLocal: Boolean) {
            runOnUiThread {
                if (activeEngineType == VideoEngineType.MPV_PRO) return@runOnUiThread
                if (state == Player.STATE_BUFFERING && !isLocal) {
                    bufferingLayout.visibility = View.VISIBLE
                } else {
                    bufferingLayout.visibility = View.GONE
                }
                updatePlayPauseIcon()
                if (isPlaying) {
                    failureTracker.recordSuccess()
                    window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    playerView.keepScreenOn = true
                } else {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    playerView.keepScreenOn = false
                }
                // Update PiP actions and autoEnterEnabled state
                updatePiPParams()
                if (isPlaying) {
                    resetHideTimer()
                    handler.post(progressUpdater)
                } else {
                    handler.removeCallbacks(progressUpdater)
                    handler.removeCallbacks(hideControlsRunnable)
                }
            }
        }

        override fun onMetadataChanged(metadata: MediaMetadata) {
            runOnUiThread {
                val rawActivePath = currentTrackInfo?.path?.takeIf { it.isNotEmpty() } ?: initialPath
                val activePath = resolveSourcePath(rawActivePath)
                val activeDisplayName = explicitDisplayNameFor(activePath)
                val isVideo = if (activePath != rawActivePath) {
                    isPathVideo(activePath, activeDisplayName)
                } else {
                    currentTrackInfo?.isVideo ?: isPathVideo(activePath, activeDisplayName)
                }
                if (!isVideo) {
                    metadata.title?.toString()?.let { metaTitle ->
                        updateToolbarTitle(
                            path = activePath,
                            isVideo = false,
                            metadataTitle = metaTitle,
                            explicitDisplayName = activeDisplayName
                        )
                    }
                }
                metadata.artworkData?.let { bytes ->
                    val bmp = za.kilowatch.ultimatefilemanager.audio.AudioCoverHelper.decodeSampledBitmap(bytes, 1024)
                    if (bmp != null) {
                        audioPoster.setImageBitmap(bmp)
                        audioPoster.scaleType = ImageView.ScaleType.FIT_CENTER
                        audioPoster.visibility = View.VISIBLE
                        audioPosterScrim.visibility = View.GONE
                        audioPlaceholder.visibility = View.GONE
                    }
                }
            }
        }

        override fun onQueueChanged(queue: List<QueueItem>) {
            runOnUiThread {
                val currentIdx = playbackService?.queueManager?.currentIndex ?: currentIndex
                val validQueue = queue.filterNotNull()
                playlist.clear()
                playlist.addAll(validQueue.mapNotNull { it.path.takeIf { p -> p.isNotEmpty() } })
                queueAdapter?.updateData(validQueue.toMutableList(), currentIdx)
                if (isTv) {
                    tvPlaylistAdapter?.updateItems(validQueue, currentIdx)
                    updatePlaylistCountText()
                }
            }
        }

        override fun onTracksChanged(tracks: Tracks) {
            runOnUiThread {
                if (activeEngineType == VideoEngineType.MPV_PRO) return@runOnUiThread
                detectAndUpdateTracks(tracks)
            }
        }

        override fun onError(error: String) {
            onPlaybackError(error, 0)
        }

        override fun onPlaybackError(errorMessage: String, errorCode: Int) {
            runOnUiThread {
                handleStandardPlaybackError(errorMessage, errorCode)
            }
        }
    }

    private fun handleStandardPlaybackError(error: String, errorCode: Int) {
        if (activeEngineType == VideoEngineType.MPV_PRO) return
        val track = currentTrackInfo
        if (
            track != null &&
            track.isVideo &&
            !trackFallbackState.mpvAttempted &&
            PlayerPreferencesManager.isMpvVerifiedSupported(this)
        ) {
            android.util.Log.w("UFMPlayerActivity", "Standard Engine error ($error, code=$errorCode) — auto-switching to MPV Pro Engine")
            cancelPendingMpvProbe()
        subtitleDirCache.clear()
            trackFallbackState.mpvAttempted = true
            pendingAutoPlayOnTrackStart = true
            activateMpvEngineForTrack(
                trackInfo = track,
                overrideStartMs = playbackService?.currentPosition?.coerceAtLeast(0L),
                initialSpeed = currentEffectiveSpeed()
            )
            return
        }
        bufferingLayout.visibility = View.GONE
        if (checkAndPromptCinemaAudioFallback(error)) return

        val canTrySw = track != null &&
            track.isVideo &&
            PlayerPreferencesManager.isMpvVerifiedSupported(this) &&
            !trackFallbackState.mpvSwAttempted
        val errorInfo = PlaybackErrorClassifier.classify(
            errorCode = errorCode,
            message = error,
            canRetrySoftware = canTrySw
        )
        handleUnrecoverablePlaybackError(errorInfo)
    }

    private fun handleUnrecoverablePlaybackError(errorInfo: PlaybackErrorInfo) {
        if (isFinishing || isDestroyed) return
        bufferingLayout.visibility = View.GONE
        playbackService?.pause()
        activeVideoEngine?.pause()

        val queueSize = playbackService?.queueManager?.size ?: 1
        val track = currentTrackInfo
        val fileName = track?.title
            ?: track?.path?.substringAfterLast('/')
            ?: initialPath.substringAfterLast('/')

        if (queueSize > 1 && PlayerPreferencesManager.isAutoSkipOnErrorEnabled(this)) {
            if (failureTracker.recordFailure()) {
                val categoryLabel = getString(errorCategoryStringRes(errorInfo.category))
                Toast.makeText(
                    this,
                    getString(R.string.playback_error_auto_skipped, fileName, categoryLabel),
                    Toast.LENGTH_LONG
                ).show()
                pendingAutoPlayOnTrackStart = true
                playbackService?.skipToNext()
                return
            }
            // Circuit breaker tripped after 3 consecutive failures — stop skipping and show error dialog
            failureTracker.reset()
        }

        showPlaybackErrorDialog(errorInfo, fileName, queueSize)
    }

    private fun errorCategoryStringRes(category: ErrorCategory): Int {
        return when (category) {
            ErrorCategory.SOURCE_NETWORK -> R.string.playback_error_category_source
            ErrorCategory.UNSUPPORTED_CODEC -> R.string.playback_error_category_codec
            ErrorCategory.CONTAINER_FORMAT -> R.string.playback_error_category_container
            ErrorCategory.UNKNOWN -> R.string.playback_error_category_unknown
        }
    }

    private fun showPlaybackErrorDialog(
        errorInfo: PlaybackErrorInfo,
        fileName: String,
        queueSize: Int
    ) {
        if (isFinishing || isDestroyed) return
        activeErrorDialog?.dismiss()

        val layoutRes = if (isTv) R.layout.dialog_playback_error_tv else R.layout.dialog_playback_error
        val dialogView = layoutInflater.inflate(layoutRes, null)

        dialogView.findViewById<TextView>(R.id.txtErrorCategory).setText(errorCategoryStringRes(errorInfo.category))
        dialogView.findViewById<TextView>(R.id.txtFileName).apply {
            text = fileName
            visibility = if (fileName.isNotBlank()) View.VISIBLE else View.GONE
        }
        dialogView.findViewById<TextView>(R.id.txtTechnicalDetail).apply {
            text = errorInfo.technicalDetail
            visibility = if (errorInfo.technicalDetail.isNotBlank()) View.VISIBLE else View.GONE
        }

        val btnRetry = dialogView.findViewById<com.google.android.material.button.MaterialButton>(R.id.btnRetry)
        val btnRetrySoftware = dialogView.findViewById<com.google.android.material.button.MaterialButton>(R.id.btnRetrySoftware)
        val btnOpenWith = dialogView.findViewById<com.google.android.material.button.MaterialButton>(R.id.btnOpenWith)
        val btnSkipNext = dialogView.findViewById<com.google.android.material.button.MaterialButton>(R.id.btnSkipNext)
        val btnClose = dialogView.findViewById<com.google.android.material.button.MaterialButton>(R.id.btnClose)

        btnRetrySoftware.visibility = if (errorInfo.canRetrySoftware) View.VISIBLE else View.GONE
        btnSkipNext.visibility = if (queueSize > 1) View.VISIBLE else View.GONE

        if (isTv) {
            val hasSw = errorInfo.canRetrySoftware
            val hasSkip = queueSize > 1
            btnRetry.nextFocusRightId = if (hasSw) R.id.btnRetrySoftware else R.id.btnOpenWith
            btnOpenWith.nextFocusLeftId = if (hasSw) R.id.btnRetrySoftware else R.id.btnRetry
            btnRetry.nextFocusDownId = if (hasSkip) R.id.btnSkipNext else R.id.btnClose
            btnRetrySoftware.nextFocusDownId = if (hasSkip) R.id.btnSkipNext else R.id.btnClose
            btnOpenWith.nextFocusDownId = R.id.btnClose
            btnClose.nextFocusLeftId = if (hasSkip) R.id.btnSkipNext else View.NO_ID
            btnClose.nextFocusUpId = if (hasSkip) R.id.btnOpenWith else R.id.btnRetry
        }

        val dialog = com.google.android.material.dialog.MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(dialogView)
            .setCancelable(true)
            .create()

        btnRetry.setOnClickListener {
            dialog.dismiss()
            failureTracker.reset()
            trackFallbackState.reset()
            subtitleDirCache.clear()
            lastInitializedVideoTrackPath = null
            pendingAutoPlayOnTrackStart = true
            currentTrackInfo?.let { track ->
                if (track.isVideo) {
                    lastInitializedVideoTrackPath = track.path
                    initDualEngineForVideoTrack(track)
                } else {
                    playbackService?.play()
                }
            } ?: playbackService?.play()
        }

        btnRetrySoftware.setOnClickListener {
            dialog.dismiss()
            val track = currentTrackInfo ?: return@setOnClickListener
            if (!track.isVideo) return@setOnClickListener
            failureTracker.reset()
            trackFallbackState.mpvAttempted = true
            trackFallbackState.mpvSwAttempted = true
            pendingAutoPlayOnTrackStart = true
            Toast.makeText(this, R.string.playback_error_trying_software, Toast.LENGTH_SHORT).show()
            activateMpvEngineForTrack(
                trackInfo = track,
                overrideStartMs = playbackService?.currentPosition?.coerceAtLeast(0L),
                initialSpeed = currentEffectiveSpeed(),
                overrideDecoderMode = DecoderMode.SW
            )
        }

        btnOpenWith.setOnClickListener {
            dialog.dismiss()
            openCurrentTrackWithExternalPlayer()
        }

        btnSkipNext.setOnClickListener {
            dialog.dismiss()
            pendingAutoPlayOnTrackStart = true
            playbackService?.skipToNext()
        }

        btnClose.setOnClickListener {
            dialog.dismiss()
            finish()
        }

        dialog.setOnDismissListener {
            if (activeErrorDialog === dialog) {
                activeErrorDialog = null
            }
        }

        activeErrorDialog = dialog
        dialog.show()
        dialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))
        if (isTv) {
            btnRetry.post { btnRetry.requestFocus() }
        }
    }

    private fun openCurrentTrackWithExternalPlayer() {
        val track = currentTrackInfo
        val path = track?.path ?: initialPath
        if (path.isBlank()) {
            Toast.makeText(this, R.string.playback_error_no_external_player, Toast.LENGTH_LONG).show()
            return
        }
        val mimeType = if (track?.isVideo != false) "video/*" else "audio/*"

        lifecycleScope.launch(Dispatchers.IO) {
            val resolvedUri: Uri? = try {
                val share = resolveNetworkShareForTrack(track)
                when {
                    share != null -> {
                        val resolved = za.kilowatch.ultimatefilemanager.network.SmbPathResolver.resolve(
                            share = share,
                            shareRootOverride = track?.remotePath ?: remotePathExtra.ifEmpty { null },
                            filePath = path
                        )
                        val proxyUrl = NetworkHttpProxyServer.register(
                            share = resolved.share,
                            path = resolved.filePath,
                            mimeType = mimeType,
                            fileSize = track?.fileSize?.takeIf { it > 0L } ?: sizesMap[path] ?: 0L
                        )
                        Uri.parse(proxyUrl)
                    }
                    path.startsWith("content://") -> Uri.parse(path)
                    SafTreeManager.isSafPath(path) || SafTreeManager.hasTreePermissionForPath(this@UFMPlayerActivity, path) ->
                        SafTreeManager.getDocumentUriForPath(this@UFMPlayerActivity, path)
                    else -> {
                        val file = File(path)
                        if (file.exists()) {
                            androidx.core.content.FileProvider.getUriForFile(
                                this@UFMPlayerActivity,
                                "${packageName}.fileprovider",
                                file
                            )
                        } else null
                    }
                }
            } catch (e: Exception) {
                za.kilowatch.ultimatefilemanager.util.GoRoLog.w("UFMPlayerActivity", "Failed to resolve external player URI: ${e.message}")
                null
            }

            withContext(Dispatchers.Main) {
                if (isFinishing || isDestroyed) return@withContext
                if (resolvedUri == null) {
                    Toast.makeText(this@UFMPlayerActivity, R.string.playback_error_no_external_player, Toast.LENGTH_LONG).show()
                    return@withContext
                }
                val viewIntent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(resolvedUri, mimeType)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                val chooser = Intent.createChooser(viewIntent, getString(R.string.open_with))
                try {
                    startActivity(chooser)
                } catch (_: android.content.ActivityNotFoundException) {
                    Toast.makeText(this@UFMPlayerActivity, R.string.playback_error_no_external_player, Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private var cinemaFallbackPromptedPath: String? = null

    private fun checkAndPromptCinemaAudioFallback(error: String): Boolean {
        if (isFinishing || isDestroyed) return false
        val currentItem = playbackService?.queueManager?.currentItem ?: currentTrackInfo
        val path = currentItem?.path ?: initialPath
        if (path.isEmpty()) return false

        if (cinemaFallbackPromptedPath == path) return true

        val ext = path.substringAfterLast('.', "").lowercase()
        val isCinemaExt = za.kilowatch.ultimatefilemanager.media.FFmpegMediaHelper.isCinemaAudioExtension(ext)
        val isDecoderIssue = error.contains("Decoder init failed", ignoreCase = true)
            || error.contains("eac3", ignoreCase = true)
            || error.contains("ac3", ignoreCase = true)
            || error.contains("dts", ignoreCase = true)
            || error.contains("audio/eac3", ignoreCase = true)
            || error.contains("None of the available extractors", ignoreCase = true)
            || error.contains("Device lacks decoder", ignoreCase = true)
            || error.contains("Unsupported audio codec", ignoreCase = true)

        if (!isCinemaExt && !isDecoderIssue) return false

        val file = File(path)
        if (!file.exists() || !file.canRead()) return false

        cinemaFallbackPromptedPath = path

        val displayCodec = when (ext) {
            "eac3", "ec3" -> "Dolby Digital Plus (E-AC-3)"
            "ac3" -> "Dolby Digital (AC-3)"
            "dts", "dtshd" -> "DTS Audio"
            "truehd", "thd" -> "Dolby TrueHD"
            else -> ext.uppercase()
        }

        za.kilowatch.ultimatefilemanager.ui.UfmDialogHelper.showConfirmation(
            context = this,
            title = getString(R.string.codec_unsupported_title),
            message = getString(R.string.codec_unsupported_message, displayCodec),
            iconRes = R.drawable.ic_warning,
            positiveText = getString(R.string.convert_and_play),
            negativeText = getString(android.R.string.cancel),
            onPositive = {
                val progress = za.kilowatch.ultimatefilemanager.media.MediaOperationProgressDialog(
                    this@UFMPlayerActivity,
                    getString(R.string.converting_audio),
                    file.name,
                    R.drawable.ic_audio
                )
                progress.show()
                lifecycleScope.launch(Dispatchers.IO) {
                    val converted = za.kilowatch.ultimatefilemanager.media.FFmpegMediaHelper.transcodeToM4a(file)
                    withContext(Dispatchers.Main) {
                        progress.dismiss()
                        if (converted != null && converted.exists()) {
                            val newPath = converted.absolutePath
                            codecFallbackSourcePath = newPath to file.absolutePath
                            updateToolbarTitle(
                                path = file.absolutePath,
                                isVideo = isPathVideo(file.absolutePath),
                                explicitDisplayName = explicitDisplayNameFor(file.absolutePath)
                            )
                            playbackService?.replaceCurrentTrackAndPlay(newPath)
                        } else {
                            Toast.makeText(this@UFMPlayerActivity, R.string.error_generic, Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            },
            onNegative = {
                Toast.makeText(this@UFMPlayerActivity, error, Toast.LENGTH_LONG).show()
            }
        )

        return true
    }

    // ── Auto-hide Controls ──────────────────────────────────────────

    private val hideControlsRunnable = Runnable {
        runOnUiThread {
            if (!isDestroyed && !isFinishing && !isShowingSheet && !isTvPlaylistDrawerOpen && !(isTv && isTvSeeking)) {
                updateChapterSeekIndicator(0L, show = false)
                controlsLayout.animate().alpha(0f).setDuration(300).withEndAction {
                    controlsLayout.visibility = View.GONE
                    SubtitleStyleApplier.updateBottomPadding(subtitleView, this@UFMPlayerActivity, extraOffsetPx = 0)
                }
                topBar.animate().alpha(0f).setDuration(300).withEndAction {
                    topBar.visibility = View.GONE
                }
                sideControlsLayout?.animate()?.alpha(0f)?.setDuration(300)?.withEndAction {
                    sideControlsLayout?.visibility = View.GONE
                }
                if (!isTv) hideSystemBarsForVideo()
            }
        }
    }

    /**
     * Hides the status bar and navigation bar for an immersive video experience.
     * Uses transient-show behaviour so a swipe can temporarily reveal the bars.
     * No-op when called from TV or audio-only contexts.
     */
    private fun hideSystemBarsForVideo() {
        val controller = androidx.core.view.WindowCompat.getInsetsController(window, window.decorView)
        controller.hide(androidx.core.view.WindowInsetsCompat.Type.systemBars())
        controller.systemBarsBehavior =
            androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
    }

    /**
     * Restores status bar and navigation bar visibility when controls are shown.
     */
    private fun showSystemBarsForVideo() {
        androidx.core.view.WindowCompat.getInsetsController(window, window.decorView)
            .show(androidx.core.view.WindowInsetsCompat.Type.systemBars())
    }

    private val progressUpdater = object : Runnable {
        override fun run() {
            if (activeEngineType == VideoEngineType.MPV_PRO) {
                val eng = activeVideoEngine
                if (eng != null && !isTracking && !(isTv && isTvSeeking) && !isPiP) {
                    val pos = eng.getCurrentPositionMs()
                    val dur = eng.getDurationMs()
                    if (dur > 0L) {
                        seekBar.max = dur.toInt()
                        if (isTv) {
                            val skipMs = PlayerPreferencesManager.getSkipLengthMs(this@UFMPlayerActivity).toInt()
                            val step = if (skipMs > 0) skipMs else (dur / 100).toInt().coerceIn(5_000, 60_000)
                            seekBar.keyProgressIncrement = step
                        }
                        seekBar.progress = pos.toInt()
                        updateTimeLabels(pos.toInt(), dur.toInt())
                    }
                }
                handler.postDelayed(this, 500)
                return
            }
            val svc = playbackService
            if (svc != null && !isTracking && !(isTv && isTvSeeking) && !isPiP) {
                val pos = svc.currentPosition
                var dur = svc.duration
                if (dur <= 0) {
                    val qDur = currentTrackInfo?.duration ?: 0L
                    dur = if (qDur > 0) qDur else {
                        try {
                            val p = svc.queueManager.currentItem?.path ?: initialPath
                            if (p.isNotEmpty()) {
                                val f = File(p)
                                if (f.exists() && f.canRead()) {
                                    (za.kilowatch.ultimatefilemanager.media.FFmpegMediaHelper.getMediaInfo(f)?.durationSec ?: 0L) * 1000L
                                } else 0L
                            } else 0L
                        } catch (_: Exception) { 0L }
                    }
                }
                if (dur > 0) {
                    seekBar.max = dur.toInt()
                    if (isTv) {
                        val skipMs = PlayerPreferencesManager.getSkipLengthMs(this@UFMPlayerActivity).toInt()
                        val step = if (skipMs > 0) skipMs else (dur / 100).toInt().coerceIn(5_000, 60_000)
                        seekBar.keyProgressIncrement = step
                    }
                    seekBar.progress = pos.toInt()
                    updateTimeLabels(pos.toInt(), dur.toInt())

                    // ── Next-track overlay check ──
                    val remaining = dur - pos
                    val queue = svc.queueManager
                    val autoplayEnabled = AutoplayPreferenceManager.isEnabled(this@UFMPlayerActivity)
                    val repeatMode = svc.repeatMode
                    val canAutoAdvance = autoplayEnabled && repeatMode != RepeatMode.ONE &&
                        (repeatMode == RepeatMode.ALL || queue.currentIndex < queue.size - 1)

                    if (canAutoAdvance && remaining <= 5000 && remaining > 0 && queue.size > 1 && !hasPendingNextTrack) {
                        val nextIdx = queue.nextIndex(svc.isShuffle) ?: (queue.currentIndex + 1)
                        val nextItem = queue.get(nextIdx)
                        if (nextItem != null) {
                            hasPendingNextTrack = true
                            val nextDur = if (nextItem.duration > 0) formatTime(nextItem.duration.toInt()) else ""
                            val fileName = nextItem.title ?: nextItem.path.substringAfterLast("/")
                            getOrCreateNextTrackOverlay().showNextTrack(
                                fileName = fileName,
                                durationText = nextDur,
                                onCancel = {
                                    svc.setSkipAutoplayOnce(true)
                                    nextTrackOverlay?.hideOverlay()
                                },
                                onSkip = {
                                    pendingAutoPlayOnTrackStart = true
                                    svc.skipToNext()
                                    nextTrackOverlay?.hideImmediately()
                                    hasPendingNextTrack = false
                                }
                            )
                        }
                    } else if ((remaining > 5000 || !canAutoAdvance) && hasPendingNextTrack) {
                        // Reset if user seeks backwards or conditions no longer allow auto advance
                        hasPendingNextTrack = false
                        nextTrackOverlay?.hideImmediately()
                    }
                }
            }
            if (playbackService?.isPlaying == true && !isFinishing && !isDestroyed) {
                handler.postDelayed(this, 1000)
            }
        }
    }

    private val lyricsTickRunnable = object : Runnable {
        override fun run() {
            val track = activeLyricTrack
            if (track != null && track.isSynced && lyricsOverlay?.visibility == View.VISIBLE && !isFinishing && !isDestroyed) {
                val pos = playbackService?.currentPosition ?: 0L
                val userOffset = PlayerPreferencesManager.getLyricsOffsetMs(this@UFMPlayerActivity)
                lyricsOverlay?.updatePosition(pos, userOffset)
                if (playbackService?.isPlaying == true) {
                    handler.postDelayed(this, if (track.isCdg) 100L else 250L)
                }
            }
        }
    }

    private fun startLyricsTick() {
        handler.removeCallbacks(lyricsTickRunnable)
        val track = activeLyricTrack
        if (track != null && track.isSynced && lyricsOverlay?.visibility == View.VISIBLE) {
            handler.post(lyricsTickRunnable)
        }
    }

    private fun stopLyricsTick() {
        handler.removeCallbacks(lyricsTickRunnable)
    }

    // ── Lifecycle ───────────────────────────────────────────────────

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(LocaleHelper.wrap(base))
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean("pendingExternalTrackIsAudio", pendingExternalTrackIsAudio)
        outState.putBoolean("pendingExternalTrackIsLyrics", pendingExternalTrackIsLyrics)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        za.kilowatch.ultimatefilemanager.settings.ThemeHelper.applyTheme(this)
        super.onCreate(savedInstanceState)
        pendingExternalTrackIsAudio = savedInstanceState?.getBoolean("pendingExternalTrackIsAudio", false) ?: false
        pendingExternalTrackIsLyrics = savedInstanceState?.getBoolean("pendingExternalTrackIsLyrics", false) ?: false

        // Edge-to-edge with dark/black system bars
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = android.graphics.Color.BLACK
        window.navigationBarColor = android.graphics.Color.BLACK
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            window.isNavigationBarContrastEnforced = false
            window.isStatusBarContrastEnforced = false
        }
        val insetsController = WindowCompat.getInsetsController(window, window.decorView)
        insetsController.isAppearanceLightStatusBars = false
        insetsController.isAppearanceLightNavigationBars = false

        isTv = DeviceUtils.isTvDevice(this)
        setContentView(if (isTv) R.layout.activity_ufm_player_tv else R.layout.activity_ufm_player)

        // Read extras
        shareId = intent.getStringExtra("shareId") ?: ""
        shareHost = intent.getStringExtra("shareHost") ?: ""
        shareUsername = intent.getStringExtra("shareUsername") ?: ""
        shareName = intent.getStringExtra("shareName") ?: ""
        provider = intent.getStringExtra("provider") ?: ""
        initialPath = intent.getStringExtra("initialPath")
            ?: intent.getStringExtra(FileViewerRouter.EXTRA_FILE_PATH)
            ?: intent.data?.path
            ?: intent.dataString
            ?: ""
        if (initialPath.isNotEmpty()) {
            intent.putExtra("initialPath", initialPath)
        }
        remotePathExtra = intent.getStringExtra(
            za.kilowatch.ultimatefilemanager.network.NetworkBrowserActivity.EXTRA_REMOTE_PATH
        ) ?: ""
        initialFileSize = intent.getLongExtra("initialSize", 0L)
        if (initialFileSize <= 0L && initialPath.isNotEmpty()) {
            try {
                val f = File(initialPath)
                if (f.exists() && f.isFile) initialFileSize = f.length()
            } catch (_: Exception) {}
        }
        val cacheKey = intent.getStringExtra("playlistCacheKey") ?: ""
        val cachedSizes = PlaylistCache.getSizes(cacheKey)
        sizesMap = when {
            cachedSizes != null -> cachedSizes
            intent.hasExtra("sizesMap") -> {
                try {
                    @Suppress("UNCHECKED_CAST", "DEPRECATION")
                    (intent.getSerializableExtra("sizesMap") as? java.util.HashMap<String, Long>) ?: emptyMap()
                } catch (_: Exception) {
                    emptyMap()
                }
            }
            else -> emptyMap()
        }
        // Prefer cache to avoid TransactionTooLargeException for large folders
        val cachedPlaylist = PlaylistCache.get(cacheKey)

        playlist = when {
            cachedPlaylist != null -> ArrayList(cachedPlaylist)
            // Legacy path: small playlists still passed directly (e.g. from TwinWindow / network browser)
            intent.hasExtra("playlist") -> intent.getStringArrayListExtra("playlist") ?: ArrayList()
            else -> ArrayList()
        }

        if (playlist.isEmpty() && initialPath.isNotEmpty()) {
            playlist.add(initialPath)
        }
        currentIndex = playlist.indexOf(initialPath)
        if (currentIndex == -1) currentIndex = 0

        // Ensure cacheKey is available for the service
        if (cacheKey.isNotEmpty()) {
            intent.putExtra("playlistCacheKey", cacheKey)
            intent.putExtra("serviceCacheKey", cacheKey)
        } else if (playlist.isNotEmpty()) {
            val newKey = PlaylistCache.put(playlist, sizesMap)
            intent.putExtra("playlistCacheKey", newKey)
            intent.putExtra("serviceCacheKey", newKey)
        }

        if (playlist.size <= 1 && initialPath.isNotEmpty()) {
            discoverSiblingVideos(initialPath)
        }

        initViews()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (isShowingSheet) {
                    dismissTrackSheet()
                } else if (isTvPlaylistDrawerOpen) {
                    closeTvPlaylistDrawer()
                } else if (isTv && isTvSeeking) {
                    cancelTvSeek()
                } else {
                    stopPlaybackAndFinish()
                }
            }
        })

        val initialDisplayName = explicitDisplayNameFor(initialPath)
        updateToolbarTitle(
            path = initialPath,
            isVideo = isPathVideo(initialPath, initialDisplayName),
            explicitDisplayName = initialDisplayName
        )

        val ext = initialPath.substringAfterLast('.', "").lowercase()
        val isMjpeg = ext in setOf("mjpeg", "mjpg", "mjp")
        val isSvg = ext == "svg" || ext == "svgz" || intent.type == "image/svg+xml"
        if (isMjpeg) {
            audioPoster.visibility = View.VISIBLE
            audioPoster.scaleType = ImageView.ScaleType.FIT_CENTER
            playerView.visibility = View.GONE
            audioPlaceholder.visibility = View.GONE
            audioPosterScrim.visibility = View.GONE
            loadingSpinner.visibility = View.VISIBLE

            lifecycleScope.launch(Dispatchers.IO) {
                val isLocal = shareId.isEmpty() && shareHost.isEmpty() && provider.isEmpty()
                val isSaf = za.kilowatch.ultimatefilemanager.storage.SafTreeManager.isSafPath(initialPath) ||
                            za.kilowatch.ultimatefilemanager.storage.SafTreeManager.hasTreePermissionForPath(this@UFMPlayerActivity, initialPath) ||
                            intent.data != null || intent.hasExtra(FileViewerRouter.EXTRA_CONTENT_URI)
                val ds: za.kilowatch.ultimatefilemanager.media.MjpegDataSource? = if (isLocal) {
                    if (isSaf) {
                        val contentUriStr = intent.getStringExtra(FileViewerRouter.EXTRA_CONTENT_URI)
                        val uri = if (contentUriStr != null) android.net.Uri.parse(contentUriStr) else intent.data
                        za.kilowatch.ultimatefilemanager.media.SafMjpegDataSource(this@UFMPlayerActivity, initialPath, uri)
                    } else {
                        val f = File(initialPath)
                        if (f.exists()) za.kilowatch.ultimatefilemanager.media.FileMjpegDataSource(f) else null
                    }
                } else {
                    val isServerMode = intent.getBooleanExtra("isServerMode", false)
                    val rawShare = buildPlaybackNetworkShare(shareId, shareHost, shareUsername, shareName, provider, remotePathExtra, isServerMode)
                    if (rawShare != null) {
                        val (share, subPath) = resolveEffectiveShareAndPath(rawShare, remotePathExtra, initialPath)
                        val ra = when (share.type) {
                            ShareType.SMB -> SmbShareClient.openRandomAccessFile(share, subPath)
                            ShareType.FTP -> FtpShareClient.openRandomAccessFile(share, subPath)
                            ShareType.SFTP, ShareType.SCP -> SshShareClient.openRandomAccessFile(share, subPath)
                            ShareType.NFS -> NfsShareClient.openRandomAccessFile(share, subPath)
                            ShareType.DLNA -> DlnaShareClient.openRandomAccessFile(share, subPath)
                            ShareType.WEBDAV -> WebDavShareClient.openRandomAccessFile(share, subPath, initialFileSize)
                            ShareType.GOOGLE_DRIVE -> GoogleDriveShareClient.openRandomAccessFile(share, subPath)
                            ShareType.ONEDRIVE -> OnedriveShareClient.openRandomAccessFile(share, subPath)
                            ShareType.DROPBOX -> DropboxShareClient.openRandomAccessFile(share, subPath)
                            ShareType.AWS_S3, ShareType.IDRIVE_E2 -> S3ShareClient.openRandomAccessFile(share, subPath)
                            else -> null
                        }
                        if (ra != null) za.kilowatch.ultimatefilemanager.media.RemoteMjpegDataSource(ra) else null
                    } else null
                }

                if (ds == null) {
                    withContext(Dispatchers.Main) {
                        loadingSpinner.visibility = View.GONE
                        PlayerToastHelper.show(this@UFMPlayerActivity, "Playback error")
                    }
                    return@launch
                }

                val player = za.kilowatch.ultimatefilemanager.media.MjpegPlayerHelper(
                    dataSource = ds,
                    onFrameRendered = { currentMs, totalMs ->
                        if (!isTracking && !(isTv && isTvSeeking)) {
                            seekBar.max = totalMs.toInt()
                            if (isTv) {
                                val skipMs = PlayerPreferencesManager.getSkipLengthMs(this@UFMPlayerActivity).toInt()
                                val step = if (skipMs > 0) skipMs else (totalMs / 100).toInt().coerceIn(5_000, 60_000)
                                seekBar.keyProgressIncrement = step
                            }
                            seekBar.progress = currentMs.toInt()
                            updateTimeLabels(currentMs.toInt(), totalMs.toInt())
                        }
                    },
                    onPlaybackStateChanged = { _ ->
                        updatePlayPauseIcon()
                    }
                )
                mjpegPlayer = player

                withContext(Dispatchers.Main) {
                    loadingSpinner.visibility = View.GONE
                    player.start(audioPoster, lifecycleScope)
                    updatePlayPauseIcon()
                }
            }
        } else if (isSvg) {
            audioPoster.visibility = View.GONE
            audioPlaceholder.visibility = View.GONE
            audioPosterScrim.visibility = View.GONE
            playerView.visibility = View.GONE
            subtitleView?.visibility = View.GONE
            btnSubtitles.visibility = View.GONE
            updateAlpha(btnAudioTrack, false)
            btnAudioTrack.isEnabled = false

            loadSvgFile(initialPath)
        } else {
            // Start & bind to the playback service
            if (initialPath.isNotEmpty()) {
                intent.putExtra("initialPath", initialPath)
                UFMPlaybackService.start(this, intent)
            } else if (!UFMPlaybackService.isServiceAlive()) {
                za.kilowatch.ultimatefilemanager.util.GoRoLog.w("UFMPlayerActivity", "Launched with empty initialPath and playback service is not alive")
                finish()
                return
            }
            bindService(Intent(this, UFMPlaybackService::class.java), serviceConnection, Context.BIND_AUTO_CREATE)
        }

        if (isTv) {
            btnPlayPause.requestFocus()
        }
    }

    override fun onResume() {
        super.onResume()
        val insetsController = WindowCompat.getInsetsController(window, window.decorView)
        insetsController.isAppearanceLightStatusBars = false
        insetsController.isAppearanceLightNavigationBars = false
        updateSkipButtonVisibility()
        if (::btnSettings.isInitialized) {
            applyConfiguredButtonVisibility()
        }
        if (isTv) {
            if (!PlayerPreferencesManager.isTvFocusHintsEnabled(this)) {
                tvFocusHintHelper?.dismiss()
            } else if (controlsLayout.visibility == View.VISIBLE) {
                tvFocusHintHelper?.refreshForView(window.currentFocus)
            }
        }
        isPiP = false
        if (isOpeningPlayerSettings) {
            isOpeningPlayerSettings = false
            val newEngine = PlayerPreferencesManager.getVideoEngineType(this)
            val newDecoder = PlayerPreferencesManager.getDecoderMode(this)
            val prevEngine = engineBeforeSettings
            val prevDecoder = decoderBeforeSettings
            engineBeforeSettings = null
            decoderBeforeSettings = null
            if (prevEngine != null && newEngine != prevEngine && currentTrackInfo?.isVideo == true &&
                newEngine != activeEngineType
            ) {
                switchVideoEngineMidPlayback(newEngine)
            } else {
                if (prevDecoder != null && newDecoder != prevDecoder) {
                    activeVideoEngine?.setDecoderMode(newDecoder)
                }
                if (activeEngineType == VideoEngineType.MPV_PRO) {
                    activeVideoEngine?.setQualityProfile(PlayerPreferencesManager.getMpvQualityProfile(this))
                    activeVideoEngine?.setInterpolationEnabled(PlayerPreferencesManager.isMpvInterpolationEnabled(this))
                }
            }
        }
        val ext = (intent.getStringExtra("initialPath") ?: intent.getStringExtra(FileViewerRouter.EXTRA_FILE_PATH) ?: "").substringAfterLast('.', "").lowercase()
        if (::svgPlayerView.isInitialized && svgPlayerView.visibility == View.VISIBLE) {
            svgPlayerView.onResume()
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            return
        }
        if (ext in setOf("mjpeg", "mjpg", "mjp") || mjpegPlayer != null) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            return
        }
        if (playbackService?.isPlaying == true) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            playerView.keepScreenOn = true
        }
        // Re-attach player surface when returning from PiP
        if (!bound) {
            bindService(Intent(this, UFMPlaybackService::class.java), serviceConnection, Context.BIND_AUTO_CREATE)
        } else {
            playbackService?.getPlayer()?.let { p ->
                player = p
                playerView.player = p
                applySubtitleStyle()
            }
        }
        // Re-apply system bar state to match the current controls visibility.
        if (!isTv && ::controlsLayout.isInitialized && controlsLayout.visibility == View.GONE) {
            hideSystemBarsForVideo()
        }
        captioningObserver?.register()
        applySubtitleStyle()
        updatePiPParams()
    }

    override fun onPause() {
        super.onPause()
        tvFocusHintHelper?.dismiss()
        gestureController?.cancelHoldSpeed()
        saveCurrentPlaybackProgress()
        if (isFinishing) {
            cancelPendingMpvProbe()
            mpvEngine?.stopPlayback()
        } else if (activeEngineType == VideoEngineType.MPV_PRO && !isPiP) {
            activeVideoEngine?.pause()
        }
        if (::svgPlayerView.isInitialized && svgPlayerView.visibility == View.VISIBLE) {
            svgPlayerView.onPause()
        }
        mjpegPlayer?.pause()
        updatePlayPauseIcon()
        // Never detach player here — PiP lifecycle handles surface transitions
        // Player stays attached so the PiP window and Activity surface stay linked
    }

    override fun onStop() {
        super.onStop()
        tvFocusHintHelper?.dismiss()
        captioningObserver?.unregister()
    }

    override fun onDestroy() {
        tvFocusHintHelper?.release()
        tvFocusHintHelper = null
        activeErrorDialog?.dismiss()
        activeErrorDialog = null
        stopLyricsTick()
        lyricsLoadJob?.cancel()
        cancelPendingMpvProbe()
        subtitleDirCache.clear()
        saveCurrentPlaybackProgress()
        sleepTimerManager?.cancel()
        sleepTimerManager = null
        mpvEngine?.release()
        mpvEngine = null
        standardEngine?.release()
        standardEngine = null
        activeVideoEngine = null
        captioningObserver?.unregister()
        captioningObserver = null
        if (::svgPlayerView.isInitialized) {
            svgPlayerView.destroy()
        }
        if (bound) {
            playbackService?.unregisterCallback()
            unbindService(serviceConnection)
            bound = false
        }
        player?.removeListener(activityPlayerListener)
        mjpegPlayer?.release()
        mjpegPlayer = null
        playbackService = null
        player = null
        playerView.player = null
        handler.removeCallbacks(progressUpdater)
        handler.removeCallbacks(hideControlsRunnable)
        tvPlaylistAdapter?.release()
        tvPlaylistAdapter = null
        super.onDestroy()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // Re-launched from notification — update intent extras if needed
        setIntent(intent)
        // If new playlist data arrived, update the service
        val newPlaylist = intent.getStringArrayListExtra("playlist")
        if (newPlaylist != null && newPlaylist.isNotEmpty()) {
            val newIndex = intent.getStringExtra("initialPath")?.let { path ->
                newPlaylist.indexOf(path).coerceAtLeast(0)
            } ?: 0
            // Service already has the queue — just notify to update UI
            playbackService?.registerCallback(playbackCallback)
        }
    }

    // ── PiP ─────────────────────────────────────────────────────────

    @android.annotation.TargetApi(android.os.Build.VERSION_CODES.O)
    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (isOpeningPlayerSettings) return
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O && !isTv) {
            val svc = playbackService
            val isMpvPlaying = activeEngineType == VideoEngineType.MPV_PRO && activeVideoEngine?.isPlaying() == true
            val isAnyPlaying = isMpvPlaying || svc?.isPlaying == true
            if (isAnyPlaying) {
                val isVideoItem = currentTrackInfo?.isVideo ?: (svc?.currentQueueItem?.isVideo == true)
                if (isVideoItem &&
                    PlayerPreferencesManager.getBackgroundVideoMode(this) == BackgroundVideoMode.PIP
                ) {
                    if (!isInPictureInPictureMode) {
                        try {
                            val pipBuilder = buildPiPParams(isPlaying = true)
                            enterPictureInPictureMode(pipBuilder.build())
                        } catch (_: Exception) {}
                    }
                } else if (!isMpvPlaying) {
                    // Audio-only or PiP disabled — finish activity, playback service continues
                    finish()
                }
            }
        }
    }

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: android.content.res.Configuration
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        isPiP = isInPictureInPictureMode

        if (isInPictureInPictureMode) {
            // PiP entered — keep player attached to surface (PiP needs the surface to render video)
            // Just hide the UI controls that are irrelevant in PiP mode
            controlsLayout.visibility = GONE
            topBar.visibility = GONE
            sideControlsLayout?.visibility = GONE
            gestureOverlay?.let {
                it.hideAll(true)
                it.visibility = GONE
            }
        } else {
            // Returned from PiP — player is already attached, just restore UI
            controlsLayout.visibility = VISIBLE
            topBar.visibility = VISIBLE
            sideControlsLayout?.visibility = VISIBLE
            gestureOverlay?.visibility = VISIBLE
        }
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        if (isTv || isPiP) return

        val wasSheetShowing = isShowingSheet
        val sheetMode = currentSheetMode
        if (isShowingSheet) {
            dismissTrackSheet()
        }

        val wasSvgActive = ::svgPlayerView.isInitialized && svgPlayerView.visibility == View.VISIBLE
        val prevSvgMode = isSvgInteractiveMode
        val prevSvgPlaying = if (wasSvgActive) svgPlayerView.isPlaying else false
        val currentSvgPos = if (wasSvgActive) svgPlayerView.currentPositionMs else 0L

        // Re-inflate layout matching current orientation (portrait layout vs layout-land)
        setContentView(R.layout.activity_ufm_player)
        initViews()

        val svgBytes = currentSvgBytes
        if (wasSvgActive && svgBytes != null) {
            svgPlayerView.visibility = View.VISIBLE
            playerView.visibility = View.GONE
            svgPlayerView.loadSvg(svgBytes, autoPlay = prevSvgPlaying)
            if (currentSvgPos > 0L) {
                svgPlayerView.seekTo(currentSvgPos)
            }
            updatePlayPauseIcon()
            updateSvgControlsVisibility(true)
            setSvgInteractiveMode(prevSvgMode)
        } else if (activeEngineType == VideoEngineType.MPV_PRO && currentTrackInfo?.isVideo == true) {
            playerView.visibility = View.GONE
            mpvSurfaceView?.visibility = View.VISIBLE
            mpvSurfaceView?.let { mpvEngine?.attachSurface(it) }
            updateAlpha(btnAudioTrack, mpvAudioTracks.isNotEmpty())
            updateAlpha(btnSubtitles, mpvSubTracks.isNotEmpty())
            updateEngineBadge()
            sleepTimerManager?.getState()?.let { updateSleepTimerBadge(it) }
            val currentPos = activeVideoEngine?.getCurrentPositionMs() ?: 0L
            val dur = activeVideoEngine?.getDurationMs() ?: 0L
            if (dur > 0) {
                seekBar.max = dur.toInt()
                seekBar.progress = currentPos.toInt()
                updateTimeLabels(currentPos.toInt(), dur.toInt())
                (seekBar as? EnhancedPlayerSeekBar)?.let { esb ->
                    esb.setDurationMs(dur)
                    esb.setChapterMarkers(mpvChapters.map { it.startTimeMs }, dur)
                    esb.setAbLoopMarkers(abLoopPointA, abLoopPointB, dur)
                }
            }
            updatePlayPauseIcon()
        } else {
            // Re-attach player to newly inflated PlayerView
            playbackService?.getPlayer()?.let { p ->
                player = p
                playerView.player = p
                applySubtitleStyle()
                p.removeListener(activityPlayerListener)
                p.addListener(activityPlayerListener)
                p.currentTracks?.let { detectAndUpdateTracks(it) }
            }

            // Restore playback state / UI text
            val currentPos = mjpegPlayer?.currentPositionMs ?: (playbackService?.currentPosition ?: 0L)
            val dur = mjpegPlayer?.totalDurationMs ?: (playbackService?.duration ?: 0L)
            if (dur > 0) {
                seekBar.max = dur.toInt()
                seekBar.progress = currentPos.toInt()
                updateTimeLabels(currentPos.toInt(), dur.toInt())
            }
            updatePlayPauseIcon()
        }
        val rawActivePath = currentTrackInfo?.path?.takeIf { it.isNotEmpty() }
            ?: intent.getStringExtra("initialPath")
            ?: intent.getStringExtra(FileViewerRouter.EXTRA_FILE_PATH)
            ?: intent.data?.path
            ?: intent.dataString
            ?: ""
        val activePath = resolveSourcePath(rawActivePath)
        val activeDisplayName = explicitDisplayNameFor(activePath)
        val activeIsVideo = if (activePath != rawActivePath) {
            isPathVideo(activePath, activeDisplayName)
        } else {
            currentTrackInfo?.isVideo ?: isPathVideo(activePath, activeDisplayName)
        }
        updateToolbarTitle(
            path = activePath,
            isVideo = activeIsVideo,
            metadataTitle = if (activeIsVideo) null else currentTrackInfo?.title,
            explicitDisplayName = activeDisplayName
        )
        txtTitle.isSelected = true

        if (!activeIsVideo && !wasSvgActive) {
            btnLyrics?.let { updateAlpha(it, availableLyricTracks.isNotEmpty()) }
            if (PlayerPreferencesManager.isLyricsEnabled(this) && activeLyricTrack != null) {
                applyLyricTrack(activeLyricTrack, persistOff = false)
            }
        }

        if (wasSheetShowing && sheetMode != -1) {
            showTrackSheet(sheetMode)
        }

        val insetsController = WindowCompat.getInsetsController(window, window.decorView)
        insetsController.isAppearanceLightStatusBars = false
        insetsController.isAppearanceLightNavigationBars = false

        resetHideTimer()
        // After re-inflating, re-apply immersive state if controls are already hidden.
        if (!isTv && ::controlsLayout.isInitialized && controlsLayout.visibility == View.GONE) {
            hideSystemBarsForVideo()
        }
    }

    // ── Init Views ──────────────────────────────────────────────────

    private fun initViews() {
        playerView = findViewById(R.id.playerView)
        playerView.addOnLayoutChangeListener { _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
            if (left != oldLeft || top != oldTop || right != oldRight || bottom != oldBottom) {
                updatePiPParams()
            }
        }

        btnPlayPause = findViewById(R.id.btnPlayPause)
        btnNext = findViewById(R.id.btnNext)
        btnPrev = findViewById(R.id.btnPrev)
        btnShuffle = findViewById(R.id.btnShuffle)
        btnRepeat = findViewById(R.id.btnRepeat)
        seekBar = findViewById(R.id.seekBar)
        txtElapsed = findViewById(R.id.txtElapsed)
        txtRemaining = findViewById(R.id.txtRemaining)
        txtChapterSeek = findViewById(R.id.txtChapterSeek)
        txtTitle = findViewById(R.id.txtTitle)
        txtTitle.isSelected = true
        audioPoster = findViewById(R.id.audioPoster)
        audioPlaceholder = findViewById(R.id.audioPlaceholder)
        audioPosterScrim = findViewById(R.id.audioPosterScrim)
        loadingSpinner = findViewById(R.id.loadingSpinner)
        bufferingLayout = findViewById(R.id.bufferingLayout)
        controlsLayout = findViewById(R.id.controlsLayout)
        sideControlsLayout = findViewById(R.id.sideControlsLayout)
        topBar = findViewById(R.id.topBar)
        btnAudioTrack = findViewById(R.id.btnAudioTrack)
        btnSubtitles = findViewById(R.id.btnSubtitles)
        btnLyrics = findViewById(R.id.btnLyrics)
        lyricsOverlay = findViewById(R.id.lyricsOverlay)
        lyricsOverlay?.onLineSeekRequested = { timestampMs ->
            val trackOffset = activeLyricTrack?.lrcOffsetMs ?: 0L
            val userOffset = PlayerPreferencesManager.getLyricsOffsetMs(this)
            val targetMs = (timestampMs - trackOffset - userOffset).coerceAtLeast(0L)
            playbackService?.seekTo(targetMs)
            lyricsOverlay?.updatePosition(targetMs, userOffset)
        }
        btnSettings = findViewById(R.id.btnSettings)
        btnSkipBack = findViewById(R.id.btnSkipBack)
        btnSkipForward = findViewById(R.id.btnSkipForward)
        btnTrackSheetSubtitleStyle = findViewById(R.id.btnTrackSheetSubtitleStyle)
        btnTrackSheetSubtitleStyle?.setOnClickListener {
            dismissTrackSheet()
            SubtitleStyleDialog.show(supportFragmentManager, this) {
                applySubtitleStyle()
            }
        }
        captioningObserver = CaptioningObserver(this) {
            runOnUiThread { applySubtitleStyle() }
        }
        trackSheetLayout = findViewById(R.id.trackSheetLayout)
        trackSheetList = findViewById(R.id.trackSheetList)
        trackSheetTitle = findViewById(R.id.trackSheetTitle)
        svgPlayerView = findViewById(R.id.svgPlayerView)

        svgPlayerView.onPlaybackStateChanged = { isPlaying ->
            runOnUiThread {
                updatePlayPauseIcon()
                if (isPlaying) {
                    window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    resetHideTimer()
                } else {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
            }
        }
        svgPlayerView.onProgressUpdate = { posMs, durMs, _ ->
            runOnUiThread {
                if (!isTracking && !(isTv && isTvSeeking) && !isPiP) {
                    if (durMs > 0) {
                        seekBar.max = durMs.toInt()
                        if (isTv) {
                            val skipMs = PlayerPreferencesManager.getSkipLengthMs(this@UFMPlayerActivity).toInt()
                            val step = if (skipMs > 0) skipMs else (durMs / 100).toInt().coerceIn(5_000, 60_000)
                            seekBar.keyProgressIncrement = step
                        }
                        seekBar.progress = posMs.toInt()
                        updateTimeLabels(posMs.toInt(), durMs.toInt())
                    }
                }
            }
        }
        svgPlayerView.onError = { error ->
            runOnUiThread {
                loadingSpinner.visibility = View.GONE
                Toast.makeText(this@UFMPlayerActivity, error.localizedMessage ?: "Error", Toast.LENGTH_SHORT).show()
            }
        }

        if (!isTv) {
            val overlay = findViewById<PlayerGestureOverlayView?>(R.id.gestureOverlay)
            if (overlay != null) {
                gestureOverlay = overlay
                gestureController = PlayerGestureController(
                    activity = this,
                    overlayView = overlay,
                    topBar = topBar,
                    controlsLayout = controlsLayout,
                    isGesturesEnabled = {
                        PlayerPreferencesManager.isGesturesEnabled(this) && !isPiP
                    },
                    isVideoPlaying = {
                        val isVid = (::svgPlayerView.isInitialized && svgPlayerView.visibility == View.VISIBLE) ||
                            (currentTrackInfo?.isVideo ?: (playerView.visibility == View.VISIBLE))
                        isVid
                    },
                    getCurrentPosition = {
                        if (::svgPlayerView.isInitialized && svgPlayerView.visibility == View.VISIBLE) {
                            svgPlayerView.currentPositionMs
                        } else if (activeEngineType == VideoEngineType.MPV_PRO) {
                            activeVideoEngine?.getCurrentPositionMs() ?: 0L
                        } else {
                            mjpegPlayer?.currentPositionMs ?: (playbackService?.currentPosition ?: 0L)
                        }
                    },
                    getDuration = {
                        if (::svgPlayerView.isInitialized && svgPlayerView.visibility == View.VISIBLE) {
                            svgPlayerView.durationMs
                        } else if (activeEngineType == VideoEngineType.MPV_PRO) {
                            activeVideoEngine?.getDurationMs() ?: 0L
                        } else {
                            mjpegPlayer?.totalDurationMs ?: (playbackService?.duration ?: 0L)
                        }
                    },
                    onSeekTo = { pos ->
                        if (::svgPlayerView.isInitialized && svgPlayerView.visibility == View.VISIBLE) {
                            svgPlayerView.seekTo(pos)
                        } else if (activeEngineType == VideoEngineType.MPV_PRO) {
                            activeVideoEngine?.seekTo(pos)
                        } else if (mjpegPlayer != null) {
                            mjpegPlayer?.seekTo(pos, audioPoster)
                        } else {
                            playbackService?.seekTo(pos)
                        }
                    },
                    onSingleTap = {
                        toggleControls()
                    },
                    onLongPress = {
                        showSpeedSheet()
                    },
                    hideControls = {
                        hideControls()
                    },
                    resetHideTimer = {
                        resetHideTimer()
                    },
                    getSideControlsLayout = {
                        sideControlsLayout
                    },
                    isScreenLocked = { isScreenLocked },
                    onLockedTap = { overlay.showScreenLockPrompt() },
                    onHoldSpeedStart = {
                        val boost = PlayerPreferencesManager.getHoldSpeedMultiplier(this)
                        holdSpeedPrevious = currentEffectiveSpeed()
                        applyEffectiveSpeed(boost)
                        overlay.showHoldSpeed(boost, boost)
                    },
                    onHoldSpeedEnd = {
                        applyEffectiveSpeed(holdSpeedPrevious)
                        overlay.hideHoldSpeed()
                    },
                    onZoomAndPanChanged = { zoom, panX, panY ->
                        activeVideoEngine?.setZoomAndPan(zoom, panX, panY)
                    },
                    isActuallyPlaying = { isActivelyPlaying() },
                    getHoldSpeedBase = { PlayerPreferencesManager.getHoldSpeedMultiplier(this) },
                    onHoldSpeedChanged = { speed ->
                        applyEffectiveSpeed(speed)
                        overlay.updateHoldSpeed(speed)
                    },
                    getChapterTitle = { posMs ->
                        resolveChapterForPosition(posMs)?.title
                    }
                )
                overlay.setOnUnlockClickListener {
                    isScreenLocked = false
                    toggleControls()
                    overlay.showStatusPill(getString(R.string.player_screen_unlocked))
                }
                overlay.setOnResetZoomClickListener {
                    gestureController?.resetZoom()
                    overlay.showStatusPill("100%")
                }

                overlay.setOnTouchListener { _, event ->
                    if (isShowingSheet) {
                        if (event.action == android.view.MotionEvent.ACTION_DOWN) {
                            val sheetRect = android.graphics.Rect()
                            trackSheetLayout.getGlobalVisibleRect(sheetRect)
                            val touchX = event.rawX.toInt()
                            val touchY = event.rawY.toInt()
                            if (!sheetRect.contains(touchX, touchY)) {
                                dismissTrackSheet()
                                return@setOnTouchListener true
                            }
                        }
                    }
                    gestureController?.handleTouchEvent(event) ?: false
                }
            }
        }

        subtitleView?.visibility = View.GONE
        setupDualEngineViews()

        updateAlpha(btnAudioTrack, false)
        updateAlpha(btnSubtitles, false)

        val mainView = findViewById<View>(R.id.main)
        if (mainView != null) {
            ViewCompat.setOnApplyWindowInsetsListener(mainView) { v, insets ->
                val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
                val cutout = insets.getInsets(WindowInsetsCompat.Type.displayCutout())
                val leftInset = systemBars.left.coerceAtLeast(cutout.left)
                val rightInset = systemBars.right.coerceAtLeast(cutout.right)
                val topInset = systemBars.top.coerceAtLeast(cutout.top)
                val isTv = this.isTv

                val pv = findViewById<View>(R.id.playerView)
                if (pv != null) {
                    pv.setPadding(0, 0, 0, if (isTv) 0 else systemBars.bottom)
                }

                val topBar = findViewById<View>(R.id.topBar)
                if (topBar != null) {
                    val topPadding = if (isTv) dp(12) else (topInset + dp(8))
                    val leftPadding = if (isTv) dp(24) else (leftInset + dp(16))
                    val rightPadding = if (isTv) dp(24) else (rightInset + dp(16))
                    topBar.setPadding(leftPadding, topPadding, rightPadding, dp(8))
                }

                val sc = findViewById<View>(R.id.sideControlsLayout)
                if (sc != null && !isTv) {
                    val isRtl = resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL
                    val sideInset = if (isRtl) rightInset else leftInset
                    val startMargin = (sideInset + dp(16)).coerceAtLeast(dp(16))
                    (sc.layoutParams as? android.widget.FrameLayout.LayoutParams)?.let { lp ->
                        lp.marginStart = startMargin
                        sc.layoutParams = lp
                    }
                }

                val cl = findViewById<View>(R.id.controlsLayout)
                if (cl != null) {
                    val bottomInset = systemBars.bottom.coerceAtLeast(cutout.bottom)
                    val bottomPadding = if (isTv) dp(48) else (bottomInset + dp(16))
                    val leftPadding = if (isTv) dp(48) else (leftInset + dp(20))
                    val rightPadding = if (isTv) dp(48) else (rightInset + dp(20))
                    cl.setPadding(leftPadding, cl.paddingTop, rightPadding, bottomPadding)
                }
                WindowInsetsCompat.CONSUMED
            }
            ViewCompat.requestApplyInsets(mainView)
        }

        findViewById<View>(R.id.btnBack)?.setOnClickListener {
            // Top-left back button: stop playback entirely
            stopPlaybackAndFinish()
        }

        // Shuffle/repeat initial state from service
        updateAlpha(btnShuffle, playbackService?.isShuffle ?: false)
        val initialRepeatMode = playbackService?.repeatMode ?: PlayerPreferencesManager.getRepeatMode(this)
        updateRepeatButton(initialRepeatMode)

        seekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) {
                    if (isTv) {
                        isTvSeeking = true
                    }
                    val dur = getActiveDurationMs()
                    updateTimeLabels(progress, if (dur > 0) dur.toInt() else 0)
                    updateChapterSeekIndicator(progress.toLong(), show = isTracking || (isTv && isTvSeeking))
                    resetHideTimer()
                }
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {
                isTracking = true
                updateChapterSeekIndicator(sb?.progress?.toLong() ?: 0L, show = true)
            }
            override fun onStopTrackingTouch(sb: SeekBar?) {
                isTracking = false
                updateChapterSeekIndicator(0L, show = false)
                val target = sb?.progress?.toLong() ?: 0L
                if (::svgPlayerView.isInitialized && svgPlayerView.visibility == View.VISIBLE) {
                    svgPlayerView.seekTo(target)
                } else if (activeEngineType == VideoEngineType.MPV_PRO) {
                    activeVideoEngine?.seekTo(target)
                } else if (mjpegPlayer != null) {
                    mjpegPlayer?.seekTo(target, audioPoster)
                } else {
                    playbackService?.seekTo(target)
                }
                resetHideTimer()
            }
        })

        seekBar.setOnKeyListener { _, keyCode, event ->
            if (isTv && event.action == android.view.KeyEvent.ACTION_DOWN) {
                when (keyCode) {
                    android.view.KeyEvent.KEYCODE_DPAD_CENTER,
                    android.view.KeyEvent.KEYCODE_ENTER,
                    android.view.KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                        val target = seekBar.progress.toLong()
                        if (::svgPlayerView.isInitialized && svgPlayerView.visibility == View.VISIBLE) {
                            svgPlayerView.seekTo(target)
                        } else if (activeEngineType == VideoEngineType.MPV_PRO) {
                            activeVideoEngine?.seekTo(target)
                        } else if (mjpegPlayer != null) {
                            mjpegPlayer?.seekTo(target, audioPoster)
                        } else {
                            playbackService?.seekTo(target)
                        }
                        isTvSeeking = false
                        updateChapterSeekIndicator(0L, show = false)
                        resetHideTimer()
                        true
                    }
                    android.view.KeyEvent.KEYCODE_DPAD_LEFT,
                    android.view.KeyEvent.KEYCODE_DPAD_RIGHT -> {
                        isTvSeeking = true
                        updateChapterSeekIndicator(seekBar.progress.toLong(), show = true)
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

        seekBar.setOnFocusChangeListener { _, hasFocus ->
            if (hasFocus) {
                resetHideTimer()
            } else {
                if (isTv && isTvSeeking) {
                    cancelTvSeek()
                }
            }
        }

        // Button click handlers — all go through service
        listOf<View>(btnPlayPause, btnNext, btnPrev, btnShuffle, btnRepeat, btnAudioTrack, btnSubtitles, btnSettings).forEach {
            it.setOnClickListener { _ -> resetHideTimer() }
        }

        btnPlayPause.setOnClickListener {
            resetHideTimer()
            if (activeEngineType == VideoEngineType.MPV_PRO && currentTrackInfo?.isVideo == true) {
                activeVideoEngine?.togglePlayPause()
                updatePlayPauseIcon()
                return@setOnClickListener
            }
            if (::svgPlayerView.isInitialized && svgPlayerView.visibility == View.VISIBLE) {
                svgPlayerView.toggle()
                updatePlayPauseIcon()
                val playing = svgPlayerView.isPlaying
                PlayerToastHelper.show(this, getString(if (playing) R.string.player_toast_play else R.string.player_toast_pause))
                return@setOnClickListener
            }
            if (mjpegPlayer != null) {
                mjpegPlayer?.toggle(audioPoster, lifecycleScope)
                updatePlayPauseIcon()
                val playing = mjpegPlayer?.isPlaying == true
                PlayerToastHelper.show(this, getString(if (playing) R.string.player_toast_play else R.string.player_toast_pause))
                return@setOnClickListener
            }
            playbackService?.toggle()
            updatePlayPauseIcon()
            val playing = playbackService?.isPlaying == true
            PlayerToastHelper.show(this, getString(if (playing) R.string.player_toast_play else R.string.player_toast_pause))
        }

        btnNext.setOnClickListener {
            resetHideTimer()
            if (::svgPlayerView.isInitialized && svgPlayerView.visibility == View.VISIBLE && playbackService == null) {
                if (currentIndex < playlist.size - 1) {
                    playSvgTrackAtIndex(currentIndex + 1)
                    PlayerToastHelper.show(this, getString(R.string.player_toast_next))
                }
                return@setOnClickListener
            }
            pendingAutoPlayOnTrackStart = true
            playbackService?.skipToNext()
            PlayerToastHelper.show(this, getString(R.string.player_toast_next))
        }

        btnPrev.setOnClickListener {
            resetHideTimer()
            if (::svgPlayerView.isInitialized && svgPlayerView.visibility == View.VISIBLE && playbackService == null) {
                if (currentIndex > 0) {
                    playSvgTrackAtIndex(currentIndex - 1)
                    PlayerToastHelper.show(this, getString(R.string.player_toast_previous))
                }
                return@setOnClickListener
            }
            pendingAutoPlayOnTrackStart = true
            playbackService?.skipToPrev()
            PlayerToastHelper.show(this, getString(R.string.player_toast_previous))
        }

        btnSkipBack.setOnClickListener {
            resetHideTimer()
            val skipMs = PlayerPreferencesManager.getSkipLengthMs(this)
            if (activeEngineType == VideoEngineType.MPV_PRO && currentTrackInfo?.isVideo == true) {
                val target = ((activeVideoEngine?.getCurrentPositionMs() ?: 0L) - skipMs).coerceAtLeast(0L)
                activeVideoEngine?.seekTo(target)
                PlayerToastHelper.show(this, getString(R.string.player_skip_backward_toast, PlayerPreferencesManager.formatSkipLabel(this)))
                return@setOnClickListener
            }
            if (::svgPlayerView.isInitialized && svgPlayerView.visibility == View.VISIBLE) {
                val target = (svgPlayerView.currentPositionMs - skipMs).coerceAtLeast(0L)
                svgPlayerView.seekTo(target)
                PlayerToastHelper.show(this, getString(R.string.player_skip_backward_toast, PlayerPreferencesManager.formatSkipLabel(this)))
                return@setOnClickListener
            }
            if (mjpegPlayer != null) {
                val target = (mjpegPlayer?.currentPositionMs ?: 0L) - skipMs
                mjpegPlayer?.seekTo(target.coerceAtLeast(0L), audioPoster)
                PlayerToastHelper.show(this, getString(R.string.player_skip_backward_toast, PlayerPreferencesManager.formatSkipLabel(this)))
                return@setOnClickListener
            }
            playbackService?.skipBackward()
            PlayerToastHelper.show(this, getString(R.string.player_skip_backward_toast, PlayerPreferencesManager.formatSkipLabel(this)))
        }

        btnSkipForward.setOnClickListener {
            resetHideTimer()
            val skipMs = PlayerPreferencesManager.getSkipLengthMs(this)
            if (activeEngineType == VideoEngineType.MPV_PRO && currentTrackInfo?.isVideo == true) {
                val dur = activeVideoEngine?.getDurationMs() ?: 0L
                val raw = (activeVideoEngine?.getCurrentPositionMs() ?: 0L) + skipMs
                val target = if (dur > 0L) raw.coerceAtMost(dur) else raw
                activeVideoEngine?.seekTo(target)
                PlayerToastHelper.show(this, getString(R.string.player_skip_forward_toast, PlayerPreferencesManager.formatSkipLabel(this)))
                return@setOnClickListener
            }
            if (::svgPlayerView.isInitialized && svgPlayerView.visibility == View.VISIBLE) {
                val target = (svgPlayerView.currentPositionMs + skipMs).coerceAtMost(svgPlayerView.durationMs)
                svgPlayerView.seekTo(target)
                PlayerToastHelper.show(this, getString(R.string.player_skip_forward_toast, PlayerPreferencesManager.formatSkipLabel(this)))
                return@setOnClickListener
            }
            if (mjpegPlayer != null) {
                val target = (mjpegPlayer?.currentPositionMs ?: 0L) + skipMs
                mjpegPlayer?.seekTo(target.coerceAtMost(mjpegPlayer?.totalDurationMs ?: 0L), audioPoster)
                PlayerToastHelper.show(this, getString(R.string.player_skip_forward_toast, PlayerPreferencesManager.formatSkipLabel(this)))
                return@setOnClickListener
            }
            playbackService?.skipForward()
            PlayerToastHelper.show(this, getString(R.string.player_skip_forward_toast, PlayerPreferencesManager.formatSkipLabel(this)))
        }

        btnShuffle.setOnClickListener {
            resetHideTimer()
            playbackService?.toggleShuffle()
            val on = playbackService?.isShuffle ?: false
            updateAlpha(btnShuffle, on)
            PlayerToastHelper.show(this, getString(if (on) R.string.player_toast_shuffle_on else R.string.player_toast_shuffle_off))
        }

        btnRepeat.setOnClickListener {
            resetHideTimer()
            val newMode = playbackService?.cycleRepeatMode() ?: PlayerPreferencesManager.cycleRepeatMode(this)
            updateRepeatButton(newMode)
            val toastRes = when (newMode) {
                RepeatMode.OFF -> R.string.player_toast_repeat_off
                RepeatMode.ALL -> R.string.player_toast_repeat_all
                RepeatMode.ONE -> R.string.player_toast_repeat_one
            }
            PlayerToastHelper.show(this, getString(toastRes))
        }

        btnAudioTrack.setOnClickListener {
            resetHideTimer()
            toggleTrackSheet(MODE_AUDIO)
            PlayerToastHelper.show(this, getString(R.string.player_toast_audio_track))
        }

        btnSubtitles.setOnClickListener {
            resetHideTimer()
            toggleTrackSheet(MODE_SUBTITLE)
            PlayerToastHelper.show(this, getString(R.string.player_toast_subtitles))
        }

        btnLyrics?.setOnClickListener {
            resetHideTimer()
            toggleTrackSheet(MODE_LYRICS)
            PlayerToastHelper.show(this, getString(R.string.player_toast_lyrics))
        }

        btnSettings.setOnClickListener {
            resetHideTimer()
            PlayerToastHelper.show(this, getString(R.string.player_toast_settings))
            isOpeningPlayerSettings = true
            engineBeforeSettings = PlayerPreferencesManager.getVideoEngineType(this)
            decoderBeforeSettings = PlayerPreferencesManager.getDecoderMode(this)
            startActivity(Intent(this, za.kilowatch.ultimatefilemanager.settings.MediaPlayerSettingsActivity::class.java))
        }

        updateSkipButtonVisibility()

        // ── Dedicated SVG Animation Controls Init ──────────────────
        btnSvgModeToggle = findViewById(R.id.btnSvgModeToggle)
        btnSvgSpeed = findViewById(R.id.btnSvgSpeed)
        btnSvgRestart = findViewById(R.id.btnSvgRestart)
        btnSvgPrevPanel = findViewById(R.id.btnSvgPrevPanel)
        btnSvgNextPanel = findViewById(R.id.btnSvgNextPanel)
        svgInteractivePill = findViewById(R.id.svgInteractivePill)
        btnPillControls = findViewById(R.id.btnPillControls)
        btnPillClose = findViewById(R.id.btnPillClose)
        txtTvInteractiveHint = findViewById(R.id.txtTvInteractiveHint)

        btnSvgModeToggle?.setOnClickListener {
            resetHideTimer()
            setSvgInteractiveMode(!isSvgInteractiveMode)
        }

        btnSvgSpeed?.setOnClickListener {
            resetHideTimer()
            showSvgSpeedDialog()
        }

        btnSvgRestart?.setOnClickListener {
            resetHideTimer()
            if (::svgPlayerView.isInitialized) {
                svgPlayerView.restart()
                PlayerToastHelper.show(this, getString(R.string.svg_restart))
            }
        }

        btnSvgPrevPanel?.setOnClickListener {
            resetHideTimer()
            if (::svgPlayerView.isInitialized) {
                svgPlayerView.prevPanel()
                val panelName = svgPlayerView.detectedViews.getOrNull(svgPlayerView.currentViewIndex) ?: ""
                PlayerToastHelper.show(this, "${getString(R.string.svg_prev_panel)} ($panelName)")
            }
        }

        btnSvgNextPanel?.setOnClickListener {
            resetHideTimer()
            if (::svgPlayerView.isInitialized) {
                svgPlayerView.nextPanel()
                val panelName = svgPlayerView.detectedViews.getOrNull(svgPlayerView.currentViewIndex) ?: ""
                PlayerToastHelper.show(this, "${getString(R.string.svg_next_panel)} ($panelName)")
            }
        }

        btnPillControls?.setOnClickListener {
            setSvgInteractiveMode(false)
        }

        btnPillClose?.setOnClickListener {
            stopPlaybackAndFinish()
        }

        if (isTv) {
            setupTvFocusHints()
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                val isSvgActive = ::svgPlayerView.isInitialized && svgPlayerView.visibility == View.VISIBLE
                if (isSvgActive && isSvgInteractiveMode) {
                    setSvgInteractiveMode(false)
                    return
                }
                if (isShowingSheet) {
                    dismissTrackSheet()
                    return
                }
                if (isTv && isTvPlaylistDrawerOpen) {
                    closeTvPlaylistDrawer()
                    return
                }
                stopPlaybackAndFinish()
            }
        })

        if (isTv) {
            // ── TV Playlist Drawer Init ─────────────────────────────────
            initTvPlaylistDrawer()
        }

        // NextTrackOverlayView is lazily inflated on first showNextTrack() to avoid
        // inflating MaterialButton/RippleDrawable on the main thread during onCreate().
    }

    // ── UI Helpers ──────────────────────────────────────────────────

    private fun toggleControls() {
        if (isTvPlaylistDrawerOpen) {
            closeTvPlaylistDrawer()
            return
        }
        if (controlsLayout.visibility == View.VISIBLE) {
            hideControls()
        } else {
            resetHideTimer()
        }
    }

    private fun isActivelyPlaying(): Boolean = when {
        ::svgPlayerView.isInitialized && svgPlayerView.visibility == View.VISIBLE -> svgPlayerView.isPlaying
        activeEngineType == VideoEngineType.MPV_PRO && currentTrackInfo?.isVideo == true ->
            activeVideoEngine?.isPlaying() == true
        else -> mjpegPlayer?.isPlaying ?: (playbackService?.isPlaying ?: false)
    }

    private fun getActiveDurationMs(): Long = when {
        ::svgPlayerView.isInitialized && svgPlayerView.visibility == View.VISIBLE -> svgPlayerView.durationMs
        activeEngineType == VideoEngineType.MPV_PRO && currentTrackInfo?.isVideo == true ->
            activeVideoEngine?.getDurationMs() ?: 0L
        else -> mjpegPlayer?.totalDurationMs ?: (playbackService?.duration ?: 0L)
    }

    private fun getActivePositionMs(): Long = when {
        ::svgPlayerView.isInitialized && svgPlayerView.visibility == View.VISIBLE -> svgPlayerView.currentPositionMs
        activeEngineType == VideoEngineType.MPV_PRO && currentTrackInfo?.isVideo == true ->
            activeVideoEngine?.getCurrentPositionMs() ?: 0L
        else -> mjpegPlayer?.currentPositionMs ?: (playbackService?.currentPosition ?: 0L)
    }

    private fun resolveChapterForPosition(posMs: Long): ChapterInfo? {
        if (mpvChapters.isEmpty()) return null
        return mpvChapters.lastOrNull { it.startTimeMs <= posMs } ?: mpvChapters.firstOrNull()
    }

    private fun updateChapterSeekIndicator(posMs: Long, show: Boolean) {
        val label = txtChapterSeek ?: return
        if (!show || mpvChapters.isEmpty()) {
            label.visibility = View.GONE
            return
        }
        val chapter = resolveChapterForPosition(posMs)
        if (chapter != null) {
            label.text = chapter.title
            label.visibility = View.VISIBLE
        } else {
            label.visibility = View.GONE
        }
    }

    private fun hideControls() {
        handler.removeCallbacks(hideControlsRunnable)
        tvFocusHintHelper?.dismiss()
        updateChapterSeekIndicator(0L, show = false)
        if (!isDestroyed && !isFinishing && !isShowingSheet && !isTvPlaylistDrawerOpen) {
            controlsLayout.animate().alpha(0f).setDuration(250).withEndAction {
                controlsLayout.visibility = View.GONE
                SubtitleStyleApplier.updateBottomPadding(subtitleView, this, extraOffsetPx = 0)
            }
            topBar.animate().alpha(0f).setDuration(250).withEndAction {
                topBar.visibility = View.GONE
            }
            sideControlsLayout?.animate()?.alpha(0f)?.setDuration(250)?.withEndAction {
                sideControlsLayout?.visibility = View.GONE
            }
            if (!isTv) hideSystemBarsForVideo()
        }
    }

    private fun resetHideTimer() {
        handler.removeCallbacks(hideControlsRunnable)
        controlsLayout.visibility = View.VISIBLE
        controlsLayout.alpha = 1f
        topBar.visibility = View.VISIBLE
        topBar.alpha = 1f
        sideControlsLayout?.visibility = View.VISIBLE
        sideControlsLayout?.alpha = 1f
        SubtitleStyleApplier.updateBottomPadding(subtitleView, this, extraOffsetPx = dp(84))
        if (!isTv) showSystemBarsForVideo()

        val isPlayingNow = isActivelyPlaying()
        if (isPlayingNow && !isShowingSheet && !isTvPlaylistDrawerOpen && !(isTv && isTvSeeking)) {
            handler.postDelayed(hideControlsRunnable, ControlsTimeoutManager.loadDurationMs(this))
        }
    }

    private fun cancelTvSeek() {
        if (!isTvSeeking) return
        isTvSeeking = false
        updateChapterSeekIndicator(0L, show = false)
        val pos = getActivePositionMs()
        val dur = getActiveDurationMs()
        if (dur > 0) {
            seekBar.progress = pos.toInt()
            updateTimeLabels(pos.toInt(), dur.toInt())
        }
        resetHideTimer()
    }

    private fun updateAlpha(view: View, isActive: Boolean) {
        if (isTv) {
            view.alpha = if (isActive) 1.0f else 0.5f
        } else {
            view.alpha = if (isActive) 1.0f else 0.4f
        }
    }

    private fun updateRepeatButton(mode: RepeatMode) {
        if (!::btnRepeat.isInitialized) return
        when (mode) {
            RepeatMode.OFF -> {
                btnRepeat.setImageResource(R.drawable.ic_repeat)
                updateAlpha(btnRepeat, false)
            }
            RepeatMode.ALL -> {
                btnRepeat.setImageResource(R.drawable.ic_repeat)
                updateAlpha(btnRepeat, true)
            }
            RepeatMode.ONE -> {
                btnRepeat.setImageResource(R.drawable.ic_repeat_one)
                updateAlpha(btnRepeat, true)
            }
        }
    }

    private fun updateSkipButtonVisibility() {
        if (!::btnSkipBack.isInitialized) return
        val enabled = PlayerPreferencesManager.isSkipEnabled(this)
        btnSkipBack.visibility = if (enabled) View.VISIBLE else View.GONE
        btnSkipForward.visibility = if (enabled) View.VISIBLE else View.GONE
    }

    private fun showSpeedSheet() {
        val current = currentEffectiveSpeed()
        if (isTv) {
            TvPlaybackSpeedDialog().apply {
                currentSpeed = current
                onSpeedSelected = { chosen ->
                    applyEffectiveSpeed(chosen)
                    PlayerToastHelper.show(
                        this@UFMPlayerActivity,
                        getString(R.string.player_speed_toast, "${chosen}x")
                    )
                }
            }.show(supportFragmentManager, TvPlaybackSpeedDialog.TAG)
            return
        }
        PlaybackSpeedBottomSheet.newInstance(current) { speed ->
            applyEffectiveSpeed(speed)
            PlayerToastHelper.show(this, getString(R.string.player_speed_toast, "${speed}x"))
        }.show(supportFragmentManager, PlaybackSpeedBottomSheet.TAG)
    }

    private fun showVideoInfoDialog() {
        handler.removeCallbacks(hideControlsRunnable)
        val currentTracks = player?.currentTracks
        val currentSvcItem = playbackService?.queueManager?.currentItem
        val effectiveTrackInfo = currentTrackInfo ?: currentSvcItem
        if (currentTrackInfo == null && effectiveTrackInfo != null) {
            currentTrackInfo = effectiveTrackInfo
        }
        val activePath = effectiveTrackInfo?.path?.takeIf { it.isNotEmpty() }
            ?: playlist.getOrNull(currentIndex)?.takeIf { it.isNotEmpty() }
            ?: initialPath.takeIf { it.isNotEmpty() }
            ?: player?.currentMediaItem?.localConfiguration?.uri?.let { uri ->
                if (uri.scheme == "ufm") uri.toString().removePrefix("ufm://").replace("%20", " ")
                else uri.path ?: uri.toString()
            } ?: ""
        val activeSize = effectiveTrackInfo?.fileSize?.takeIf { it > 0L }
            ?: sizesMap[activePath]?.takeIf { it > 0L }
            ?: (if (activePath == initialPath || playlist.size <= 1) initialFileSize.takeIf { it > 0L } else null)
            ?: 0L

        val details = VideoInfoExtractor.extract(
            context = this,
            player = player,
            currentTrackInfo = effectiveTrackInfo,
            tracks = currentTracks,
            externalSubtitles = externalSubtitleInfos,
            fallbackPath = activePath,
            fallbackFileSize = activeSize
        )
        isShowingSheet = true
        val dialog = VideoInfoDialogFragment.newInstance(details).apply {
            onDismissCallback = {
                isShowingSheet = false
                resetHideTimer()
            }
        }
        dialog.show(supportFragmentManager, VideoInfoDialogFragment.TAG)
    }

    private fun updatePlayPauseIcon() {
        val isPlaying = isActivelyPlaying()
        val icon = if (isPlaying) R.drawable.ic_pause else R.drawable.ic_play
        if (btnPlayPause is FloatingActionButton) {
            (btnPlayPause as FloatingActionButton).setImageResource(icon)
        } else if (btnPlayPause is ImageButton) {
            (btnPlayPause as ImageButton).setImageResource(icon)
        }
        if (isPlaying) startLyricsTick() else stopLyricsTick()
        if (isTv) {
            tvFocusHintHelper?.refreshCurrent()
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

    private fun dp(px: Int): Int {
        return (px * resources.displayMetrics.density).toInt()
    }

    private fun stopPlaybackAndFinish() {
        cancelPendingMpvProbe()
        subtitleDirCache.clear()
        gestureOverlay?.hideAll(true)
        if (::svgPlayerView.isInitialized) {
            svgPlayerView.destroy()
        }
        mjpegPlayer?.release()
        mjpegPlayer = null
        if (bound) {
            playbackService?.unregisterCallback()
            try {
                unbindService(serviceConnection)
            } catch (_: Exception) {}
            bound = false
        }
        stopService(Intent(this, UFMPlaybackService::class.java))
        finish()
    }

    private fun buildPlaybackNetworkShare(
        shareId: String?,
        shareHost: String?,
        shareUsername: String?,
        shareName: String?,
        provider: String,
        remotePathFromIntent: String? = null,
        isServerMode: Boolean = false
    ): NetworkShare? {
        if (!shareId.isNullOrEmpty()) {
            val repo = NetworkShareRepository.getInstance(this)
            val repoShare = repo.getAll().firstOrNull { it.id == shareId }
            if (repoShare != null) {
                return if (repoShare.isServerMode && !remotePathFromIntent.isNullOrEmpty()) {
                    repoShare.copy(remotePath = remotePathFromIntent)
                } else repoShare
            }

            val onlineRepo = za.kilowatch.ultimatefilemanager.network.OnlineStorageRepository.getInstance(this)
            val online = onlineRepo.getById(shareId)
            if (online != null) {
                return online.toNetworkShare()
            }
        }

        val allowInsecure = intent.getBooleanExtra("allowInsecureTls", false)
        val type = try { ShareType.valueOf(provider) } catch (_: Exception) { return null }
        return NetworkShare(
            id = shareId ?: "",
            name = shareName ?: "",
            host = shareHost ?: "",
            username = shareUsername ?: "",
            type = type,
            remotePath = remotePathFromIntent ?: "",
            port = 0,
            isServerMode = isServerMode,
            allowInsecureTls = allowInsecure
        )
    }

    private fun resolveEffectiveShareAndPath(
        share: NetworkShare,
        remotePathOverride: String?,
        path: String
    ): Pair<NetworkShare, String> {
        if (share.type == ShareType.SMB && share.isServerMode) {
            val basePath = when {
                !remotePathOverride.isNullOrEmpty() -> remotePathOverride
                share.remotePath.isNotEmpty() -> share.remotePath
                else -> {
                    val trimmed = path.trimStart('/')
                    if (trimmed.contains('/')) "/" + trimmed.substringBefore('/') else "/$trimmed"
                }
            }
            val effectiveShare = share.copy(remotePath = basePath)
            val prefix = basePath.trimStart('/')
            val clean = path.trimStart('/')
            val subPath = when {
                clean.startsWith("$prefix/") -> clean.removePrefix("$prefix/")
                clean == prefix              -> ""
                else                         -> clean
            }
            return Pair(effectiveShare, subPath)
        }
        return Pair(share, path)
    }

    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
        val isSvgActive = ::svgPlayerView.isInitialized && svgPlayerView.visibility == View.VISIBLE
        if (isTv && isSvgActive && isSvgInteractiveMode) {
            if (event.action == android.view.KeyEvent.ACTION_DOWN) {
                if (event.keyCode == android.view.KeyEvent.KEYCODE_BACK) {
                    setSvgInteractiveMode(false)
                    return true
                }
                if (event.keyCode == android.view.KeyEvent.KEYCODE_MENU) {
                    setSvgInteractiveMode(false)
                    return true
                }
            }
            return svgPlayerView.forwardKeyEvent(event)
        }
        if (isTv && event.action == android.view.KeyEvent.ACTION_DOWN) {
            // If controls are hidden and drawer/sheet are closed, first D-pad interaction wakes up controls
            if (controlsLayout.visibility != View.VISIBLE && !isShowingSheet && !isTvPlaylistDrawerOpen) {
                when (event.keyCode) {
                    android.view.KeyEvent.KEYCODE_DPAD_CENTER,
                    android.view.KeyEvent.KEYCODE_ENTER,
                    android.view.KeyEvent.KEYCODE_DPAD_UP,
                    android.view.KeyEvent.KEYCODE_DPAD_DOWN,
                    android.view.KeyEvent.KEYCODE_DPAD_LEFT,
                    android.view.KeyEvent.KEYCODE_DPAD_RIGHT -> {
                        resetHideTimer()
                        btnPlayPause.requestFocus()
                        return true
                    }
                }
            }
        }
        resetHideTimer()
        return super.dispatchKeyEvent(event)
    }

    override fun dispatchTouchEvent(ev: android.view.MotionEvent?): Boolean {
        if (ev?.action == android.view.MotionEvent.ACTION_DOWN && isShowingSheet) {
            val sheetRect = android.graphics.Rect()
            trackSheetLayout.getGlobalVisibleRect(sheetRect)
            if (!sheetRect.contains(ev.rawX.toInt(), ev.rawY.toInt())) {
                dismissTrackSheet()
                return true
            }
        }
        return super.dispatchTouchEvent(ev)
    }

    override fun onTouchEvent(event: android.view.MotionEvent?): Boolean {
        if (event?.action == android.view.MotionEvent.ACTION_DOWN) {
            if (isShowingSheet) {
                val sheetRect = android.graphics.Rect()
                trackSheetLayout.getGlobalVisibleRect(sheetRect)
                val touchX = event.rawX.toInt()
                val touchY = event.rawY.toInt()
                if (!sheetRect.contains(touchX, touchY)) {
                    dismissTrackSheet()
                    return true
                }
            }
            resetHideTimer()
        }
        if (event != null && gestureController?.handleTouchEvent(event) == true) {
            return true
        }
        event?.let { speedGestureDetector.onTouchEvent(it) }
        return super.onTouchEvent(event)
    }

    // ── Track Selection Sheet ───────────────────────────────────────

    private fun detectAndUpdateTracks(tracks: Tracks) {
        val audioTracks = mutableListOf<AudioTrackInfo>()
        val embeddedSubtitles = mutableListOf<SubtitleTrackInfo>()

        for (group in tracks.groups) {
            val trackType = group.type
            val format = if (group.length > 0) group.getTrackFormat(0) else continue
            val isSelected = group.isTrackSelected(0)

            when (trackType) {
                C.TRACK_TYPE_AUDIO -> {
                    val langCode = format.language ?: "und"
                    val langDisplay = languageCodeToDisplay(langCode)
                    val label = (format.label?.ifEmpty { null } ?: langDisplay)
                    audioTracks.add(
                        AudioTrackInfo(
                            trackGroup = group.getMediaTrackGroup(),
                            trackIndex = 0,
                            language = langDisplay,
                            languageCode = langCode,
                            label = label,
                            isSelected = isSelected
                        )
                    )
                }
                C.TRACK_TYPE_TEXT -> {
                    val langCode = format.language ?: "und"
                    val langDisplay = languageCodeToDisplay(langCode)
                    val label = (format.label?.ifEmpty { null } ?: langDisplay)
                    embeddedSubtitles.add(
                        SubtitleTrackInfo(
                            trackGroup = group.getMediaTrackGroup(),
                            trackIndex = 0,
                            language = langDisplay,
                            languageCode = langCode,
                            label = label,
                            sourceType = "Embedded",
                            isExternal = false,
                            isSelected = isSelected
                        )
                    )
                }
            }
        }

        currentAudioTracks = audioTracks
        val allSubtitles = embeddedSubtitles + externalSubtitleInfos
        currentSubtitleTracks = allSubtitles

        val audioGroups = tracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO }
        if (audioGroups.isNotEmpty() && audioGroups.none { it.isTrackSupported(0) }) {
            val mime = audioGroups.firstOrNull()?.getTrackFormat(0)?.sampleMimeType ?: ""
            checkAndPromptCinemaAudioFallback("Device lacks decoder for $mime")
        }

        val anySubSelected = currentSubtitleTracks.any { it.isSelected }
        val hasMultipleAudio = audioTracks.size > 1
        val hasSubtitles = currentSubtitleTracks.isNotEmpty()
        updateAlpha(btnAudioTrack, hasMultipleAudio)
        updateAlpha(btnSubtitles, hasSubtitles)

        if (anySubSelected) {
            if (subtitleView?.visibility != View.VISIBLE) {
                subtitleView?.visibility = View.VISIBLE
            }
        } else {
            subtitleView?.visibility = View.GONE
        }
    }

    private fun scanExternalSubtitles(videoPath: String): List<SubtitleTrackInfo> {
        val isLocal = shareId.isEmpty() && shareHost.isEmpty()
        if (!isLocal) return emptyList()  // Network path: use scanNetworkSubtitles() instead

        val videoFile = java.io.File(videoPath)
        val parentDir = videoFile.parentFile ?: return emptyList()
        val videoBaseName = videoFile.nameWithoutExtension

        val subtitleFiles = parentDir.listFiles { f ->
            f.isFile && f.extension.lowercase() in SUBTITLE_EXTENSIONS
        } ?: return emptyList()

        val matched = subtitleFiles.filter { f ->
            val fName = f.nameWithoutExtension.lowercase()
            fName == videoBaseName.lowercase() || fName.startsWith(videoBaseName.lowercase() + ".")
        }

        if (matched.isEmpty()) return emptyList()

        return matched.sortedWith(NaturalSort.byName { it.name }).mapIndexed { index, file ->
            val ext = file.extension.lowercase()
            val langCode = inferSubtitleLanguage(file.nameWithoutExtension, videoBaseName)
            val langDisplay = languageCodeToDisplay(langCode)
            val typeLabel = when (ext) {
                "srt" -> "SRT"
                "vtt" -> "VTT"
                "ass", "ssa" -> "ASS"
                "sub" -> "SUB"
                else -> ext.uppercase()
            }
            SubtitleTrackInfo(
                trackGroup = null,
                trackIndex = index,
                language = langDisplay,
                languageCode = langCode,
                label = "${langDisplay} ($typeLabel)",
                sourceType = typeLabel,
                isExternal = true,
                isSelected = false,
                subtitleUri = Uri.fromFile(file),
                subtitleMime = getMimeForSubtitleExtension(ext)
            )
        }
    }

    /**
     * Scan the network directory containing [videoPath] for companion subtitle files.
     *
     * This function performs a blocking directory listing, so it must be called from
     * a background thread / IO dispatcher.
     *
     * For each matched subtitle, it registers the file with [NetworkHttpProxyServer] so
     * ExoPlayer can load it as a local HTTP stream.
     */
    private suspend fun scanNetworkSubtitles(videoPath: String): List<SubtitleTrackInfo> {
        val rawShare = resolveCurrentShare() ?: return emptyList()
        val videoBase = videoPath.substringAfterLast('/').substringBeforeLast('.')
        val resolvedDir = za.kilowatch.ultimatefilemanager.network.SmbPathResolver.resolveParentDirectory(
            share = rawShare,
            shareRootOverride = currentTrackInfo?.remotePath ?: remotePathExtra.ifEmpty { null },
            filePath = videoPath
        )
        val share = resolvedDir.share
        val parentDir = resolvedDir.filePath
        val cacheKey = "${share.id}:${share.remotePath}:$parentDir"

        val siblings: List<NetworkFile> = subtitleDirCache[cacheKey] ?: try {
            val listed = when (share.type) {
                ShareType.SMB     -> SmbShareClient.listFiles(share, parentDir)
                ShareType.SFTP,
                ShareType.SCP     -> SshShareClient.listFiles(share, parentDir)
                ShareType.NFS     -> NfsShareClient.listFiles(share, parentDir)
                ShareType.FTP     -> FtpShareClient.listFiles(share, parentDir)
                ShareType.WEBDAV  -> WebDavShareClient.listFiles(share, parentDir)
                else              -> emptyList()
            }
            if (listed.isNotEmpty()) {
                if (subtitleDirCache.size >= 32) {
                    subtitleDirCache.clear()
                }
                subtitleDirCache[cacheKey] = listed
            }
            listed
        } catch (e: Exception) {
            GoRoLog.e("UFMPlayerActivity", "scanNetworkSubtitles: failed to list $parentDir", e)
            return emptyList()
        }

        val matched = SubtitleIntentHelper.findNetworkSubtitles(
            videoPath.substringAfterLast('/'), siblings
        )

        return matched.mapIndexed { index, netFile ->
            val ext       = netFile.name.substringAfterLast('.', "").lowercase()
            val mime      = getMimeForSubtitleExtension(ext)
            val typeLabel = ext.uppercase()
            val langCode  = inferSubtitleLanguage(netFile.name.substringBeforeLast('.'), videoBase)
            val langDisplay = languageCodeToDisplay(langCode)

            // Register with HTTP proxy so ExoPlayer can stream it over HTTP locally
            val resolvedSub = za.kilowatch.ultimatefilemanager.network.SmbPathResolver.resolve(
                share = share,
                shareRootOverride = currentTrackInfo?.remotePath ?: remotePathExtra.ifEmpty { null },
                filePath = netFile.path
            )
            val proxyUrl = NetworkHttpProxyServer.register(resolvedSub.share, resolvedSub.filePath, mime, netFile.size)

            SubtitleTrackInfo(
                trackGroup   = null,
                trackIndex   = index,
                language     = langDisplay,
                languageCode = langCode,
                label        = "${langDisplay} ($typeLabel)",
                sourceType   = typeLabel,
                isExternal   = true,
                isSelected   = false,
                subtitleUri  = Uri.parse(proxyUrl),
                subtitleMime = mime
            )
        }
    }

    /**
     * Look up the [NetworkShare] for the currently playing track from the share repository.
     * Returns null if the track is local or the share cannot be found.
     */
    private fun resolveCurrentShare(): za.kilowatch.ultimatefilemanager.network.NetworkShare? {
        if (shareId.isEmpty()) return null
        return try {
            NetworkShareRepository.getInstance(this).getAll()
                .firstOrNull { it.id == shareId }
                ?: za.kilowatch.ultimatefilemanager.network.OnlineStorageRepository.getInstance(this).getById(shareId)?.toNetworkShare()
        } catch (e: Exception) {
            GoRoLog.e("UFMPlayerActivity", "resolveCurrentShare failed", e)
            null
        }
    }


    private fun applyAudioTrack(trackInfo: AudioTrackInfo) {
        player?.let { p ->
            val override = TrackSelectionOverride(trackInfo.trackGroup, listOf(trackInfo.trackIndex))
            p.trackSelectionParameters = p.trackSelectionParameters
                .buildUpon()
                .clearOverridesOfType(C.TRACK_TYPE_AUDIO)
                .setOverrideForType(override)
                .build()
            p.currentTracks?.let { detectAndUpdateTracks(it) }
        }
    }

    private fun applySubtitleTrack(trackInfo: SubtitleTrackInfo?) {
        player?.let { p ->
            val builder = p.trackSelectionParameters.buildUpon()
            if (trackInfo == null) {
                builder.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
            } else {
                builder.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                builder.clearOverridesOfType(C.TRACK_TYPE_TEXT)
                if (trackInfo.trackGroup != null) {
                    val override = TrackSelectionOverride(trackInfo.trackGroup, listOf(trackInfo.trackIndex))
                    builder.setOverrideForType(override)
                }
            }
            p.trackSelectionParameters = builder.build()
            p.currentTracks?.let { detectAndUpdateTracks(it) }
            applySubtitleStyle()
        }
    }

    private fun applySubtitleStyle() {
        if (::playerView.isInitialized) {
            SubtitleStyleApplier.apply(playerView, this)
        }
        mpvEngine?.applySubtitleStyle(this, isTv)
    }

    private fun toggleTrackSheet(mode: Int) {
        if (isShowingSheet) {
            if (currentSheetMode == mode) {
                dismissTrackSheet()
                return
            } else {
                dismissTrackSheet()
            }
        }
        showTrackSheet(mode)
    }

    private fun showTrackSheet(mode: Int) {
        tvFocusHintHelper?.dismiss()
        isShowingSheet = true
        currentSheetMode = mode

        val isTv = DeviceUtils.isTvDevice(this)
        val tracks = if (mode == MODE_AUDIO) currentAudioTracks else currentSubtitleTracks
        val isAudio = mode == MODE_AUDIO
        val isLyrics = mode == MODE_LYRICS

        trackSheetTitle.text = getString(
            when (mode) {
                MODE_AUDIO -> R.string.audio_track
                MODE_LYRICS -> R.string.player_lyrics_title
                else -> R.string.subtitles
            }
        )
        btnTrackSheetSubtitleStyle?.visibility = if (isAudio || isLyrics) View.GONE else View.VISIBLE

        trackSheetList.removeAllViews()

        val isMpvMode = activeEngineType == VideoEngineType.MPV_PRO && currentTrackInfo?.isVideo == true
        if (isLyrics) {
            populateLyricsSheet(isTv)
        } else {
        if (isMpvMode) {
            if (isAudio) {
                if (mpvAudioTracks.isEmpty()) {
                    trackSheetList.addView(createTrackItemView(
                        label = getString(R.string.no_alternate_audio), type = null,
                        isSelected = false, isTv = isTv, onClick = { dismissTrackSheet() }, enabled = false
                    ))
                } else {
                    for (t in mpvAudioTracks) {
                        trackSheetList.addView(createTrackItemView(
                            label = t.label, type = null, isSelected = t.isSelected, isTv = isTv,
                            onClick = { activeVideoEngine?.selectAudioTrack(t.id); dismissTrackSheet() }
                        ))
                    }
                }
                trackSheetList.addView(createTrackItemView(
                    label = getString(R.string.player_add_external_audio),
                    type = null,
                    isSelected = false,
                    isTv = isTv,
                    onClick = {
                        dismissTrackSheet()
                        launchExternalTrackPicker(isAudio = true)
                    }
                ))
            } else {
                trackSheetList.addView(createTrackItemView(
                    label = getString(R.string.subtitles_off), type = null,
                    isSelected = mpvSubTracks.none { it.isSelected }, isTv = isTv,
                    onClick = {
                        activeVideoEngine?.selectSubtitleTrack(null)
                        activeVideoEngine?.selectSecondarySubtitleTrack(null)
                        mpvSecondarySubId = null
                        dismissTrackSheet()
                    }
                ))
                if (mpvSubTracks.isEmpty()) {
                    trackSheetList.addView(createTrackItemView(
                        label = getString(R.string.no_subtitles_available), type = null,
                        isSelected = false, isTv = isTv, onClick = { dismissTrackSheet() }, enabled = false
                    ))
                } else {
                    for (t in mpvSubTracks) {
                        trackSheetList.addView(createTrackItemView(
                            label = t.label, type = if (t.isExternal) "EXT" else "ASS/INT",
                            isSelected = t.isSelected, isTv = isTv,
                            onClick = { activeVideoEngine?.selectSubtitleTrack(t.id); dismissTrackSheet() }
                        ))
                    }
                    // Dual subtitle selection when 2+ subtitle tracks exist
                    if (mpvSubTracks.size >= 2) {
                        trackSheetList.addView(createTrackItemView(
                            label = "${getString(R.string.subtitles)} #2: ${getString(R.string.subtitles_off)}",
                            type = "DUAL", isSelected = mpvSecondarySubId == null, isTv = isTv,
                            onClick = {
                                mpvSecondarySubId = null
                                activeVideoEngine?.selectSecondarySubtitleTrack(null)
                                dismissTrackSheet()
                            }
                        ))
                        for (t in mpvSubTracks) {
                            trackSheetList.addView(createTrackItemView(
                                label = "${getString(R.string.subtitles)} #2: ${t.label}",
                                type = "DUAL", isSelected = mpvSecondarySubId == t.id, isTv = isTv,
                                onClick = {
                                    mpvSecondarySubId = t.id
                                    activeVideoEngine?.selectSecondarySubtitleTrack(t.id)
                                    dismissTrackSheet()
                                }
                            ))
                        }
                    }
                }
                trackSheetList.addView(createTrackItemView(
                    label = getString(R.string.player_action_load_ext_sub),
                    type = null,
                    isSelected = false,
                    isTv = isTv,
                    onClick = {
                        dismissTrackSheet()
                        launchExternalTrackPicker(isAudio = false)
                    }
                ))
                trackSheetList.addView(createTrackItemView(
                    label = getString(R.string.player_track_sheet_subtitle_style),
                    type = null,
                    isSelected = false,
                    isTv = isTv,
                    onClick = {
                        dismissTrackSheet()
                        SubtitleStyleDialog.show(supportFragmentManager, this@UFMPlayerActivity) {
                            applySubtitleStyle()
                        }
                    }
                ))
            }
        } else {
            if (!isAudio) {
                trackSheetList.addView(createTrackItemView(
                    label = getString(R.string.subtitles_off),
                    type = null,
                    isSelected = currentSubtitleTracks.none { it.isSelected },
                    isTv = isTv,
                    onClick = {
                        applySubtitleTrack(null)
                        dismissTrackSheet()
                    }
                ))
            }

            if (tracks.isEmpty()) {
                val msg = if (isAudio) getString(R.string.no_alternate_audio)
                else getString(R.string.no_subtitles_available)
                trackSheetList.addView(createTrackItemView(
                    label = msg, type = null, isSelected = false, isTv = isTv,
                    onClick = { dismissTrackSheet() }, enabled = false
                ))
            } else if (isAudio) {
                for (track in currentAudioTracks) {
                    trackSheetList.addView(createTrackItemView(
                        label = track.label, type = null,
                        isSelected = track.isSelected, isTv = isTv,
                        onClick = { applyAudioTrack(track); dismissTrackSheet() }
                    ))
                }
            } else {
                for (track in currentSubtitleTracks) {
                    trackSheetList.addView(createTrackItemView(
                        label = track.label, type = track.sourceType,
                        isSelected = track.isSelected, isTv = isTv,
                        onClick = { applySubtitleTrack(track); dismissTrackSheet() }
                    ))
                }
                trackSheetList.addView(createTrackItemView(
                    label = getString(R.string.player_track_sheet_subtitle_style),
                    type = null,
                    isSelected = false,
                    isTv = isTv,
                    onClick = {
                        dismissTrackSheet()
                        SubtitleStyleDialog.show(supportFragmentManager, this@UFMPlayerActivity) {
                            applySubtitleStyle()
                        }
                    }
                ))
            }
        }
        }

        val scrollView = findViewById<MaxHeightScrollView?>(R.id.trackSheetScrollView)
        if (scrollView != null) {
            val screenHeight = resources.displayMetrics.heightPixels
            val dp = resources.displayMetrics.density
            val defaultMaxDp = if (isTv) 320f else 220f
            val defaultMaxPx = (defaultMaxDp * dp).toInt()
            val maxAllowedPx = if (!isTv && resources.configuration.orientation != android.content.res.Configuration.ORIENTATION_LANDSCAPE) {
                // Ensure on mobile vertical that the track list never expands upwards towards topBar:
                // Cap at 32% of screen height or 220dp, whichever is smaller, with a 130dp floor
                minOf(defaultMaxPx, (screenHeight * 0.32f).toInt()).coerceAtLeast((130 * dp).toInt())
            } else {
                defaultMaxPx
            }
            scrollView.maxHeightPx = maxAllowedPx
            scrollView.scrollTo(0, 0)

            val selectedIdx = if (isMpvMode) {
                if (mode == MODE_AUDIO) mpvAudioTracks.indexOfFirst { it.isSelected }
                else mpvSubTracks.indexOfFirst { it.isSelected }.let { if (it >= 0) it + 1 else 0 }
            } else if (mode == MODE_AUDIO) {
                currentAudioTracks.indexOfFirst { it.isSelected }
            } else {
                currentSubtitleTracks.indexOfFirst { it.isSelected }
            }
            if (selectedIdx > 0 && selectedIdx < trackSheetList.childCount) {
                scrollView.post {
                    trackSheetList.getChildAt(selectedIdx)?.let { child ->
                        scrollView.smoothScrollTo(0, child.top)
                    }
                }
            }
        }

        if (isTv) {
            val childCount = trackSheetList.childCount
            for (i in 0 until childCount) {
                val child = trackSheetList.getChildAt(i)
                if (i > 0) child.nextFocusUpId = trackSheetList.getChildAt(i - 1).id
                if (i < childCount - 1) child.nextFocusDownId = trackSheetList.getChildAt(i + 1).id
            }
        }

        trackSheetLayout.alpha = 0f
        trackSheetLayout.visibility = View.VISIBLE
        trackSheetLayout.animate().alpha(1f).setDuration(200).withEndAction {
            if (isTv) trackSheetList.getChildAt(0)?.requestFocus()
        }.start()
    }

    private fun clearLyricsState() {
        lyricsLoadJob?.cancel()
        lyricsLoadJob = null
        availableLyricTracks.clear()
        activeLyricTrack = null
        stopLyricsTick()
        lyricsOverlay?.setTrack(null)
        lyricsOverlay?.visibility = View.GONE
        btnLyrics?.let { updateAlpha(it, false) }
    }

    private fun loadLyricsForCurrentTrack(trackPath: String) {
        clearLyricsState()
        if (trackPath.isBlank()) return
        lyricsLoadJob = lifecycleScope.launch {
            val tracks = LyricsRepository.loadLyricsForTrack(this@UFMPlayerActivity, trackPath)
            if (currentTrackInfo?.path != trackPath) return@launch
            availableLyricTracks.clear()
            availableLyricTracks.addAll(tracks)
            btnLyrics?.let { updateAlpha(it, availableLyricTracks.isNotEmpty()) }

            if (PlayerPreferencesManager.isLyricsEnabled(this@UFMPlayerActivity)) {
                val best = LyricsRepository.selectBestDefaultTrack(availableLyricTracks)
                applyLyricTrack(best, persistOff = false)
            } else {
                applyLyricTrack(null, persistOff = false)
            }
        }
    }

    private fun loadExternalLyricsFromPicker(pathOrUri: String, displayName: String?) {
        lifecycleScope.launch {
            val loaded = LyricsRepository.loadExternalLrc(this@UFMPlayerActivity, pathOrUri, displayName)
            if (loaded == null) {
                Toast.makeText(this@UFMPlayerActivity, R.string.player_lyrics_load_failed_toast, Toast.LENGTH_SHORT).show()
                return@launch
            }
            availableLyricTracks.removeAll { it.id == loaded.id }
            availableLyricTracks.add(loaded)
            btnLyrics?.let { updateAlpha(it, true) }
            PlayerPreferencesManager.setLyricsEnabled(this@UFMPlayerActivity, true)
            applyLyricTrack(loaded, persistOff = false)
            Toast.makeText(
                this@UFMPlayerActivity,
                getString(R.string.player_lyrics_loaded_toast, loaded.label),
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    private fun applyLyricTrack(track: LyricTrack?, persistOff: Boolean) {
        if (persistOff) {
            PlayerPreferencesManager.setLyricsEnabled(this, track != null)
        }
        activeLyricTrack = track
        val overlay = lyricsOverlay
        if (track == null || overlay == null) {
            stopLyricsTick()
            overlay?.setTrack(null)
            overlay?.visibility = View.GONE
            if (currentTrackInfo?.isVideo == false && audioPoster.visibility == View.VISIBLE) {
                audioPosterScrim.setBackgroundColor(0x88000000.toInt())
                audioPosterScrim.visibility = View.GONE
            }
            audioPlaceholder.alpha = 1.0f
            return
        }

        overlay.applyTextSize(PlayerPreferencesManager.getLyricsTextSize(this))
        overlay.setTrack(track)
        overlay.visibility = View.VISIBLE
        // Dim album art / placeholder so lyrics remain crisp and legible
        audioPosterScrim.setBackgroundColor(0xB8000000.toInt())
        audioPosterScrim.visibility = View.VISIBLE
        audioPlaceholder.alpha = 0.18f

        if (track.isSynced) {
            val pos = playbackService?.currentPosition ?: 0L
            val offset = PlayerPreferencesManager.getLyricsOffsetMs(this)
            overlay.updatePosition(pos, offset)
            if (playbackService?.isPlaying == true) {
                startLyricsTick()
            }
        } else {
            stopLyricsTick()
        }
    }

    private fun populateLyricsSheet(isTv: Boolean) {
        val lyricsEnabled = PlayerPreferencesManager.isLyricsEnabled(this)
        trackSheetList.addView(createTrackItemView(
            label = getString(R.string.player_lyrics_off),
            type = null,
            isSelected = !lyricsEnabled || activeLyricTrack == null,
            isTv = isTv,
            onClick = {
                applyLyricTrack(null, persistOff = true)
                dismissTrackSheet()
            }
        ))

        if (availableLyricTracks.isEmpty()) {
            trackSheetList.addView(createTrackItemView(
                label = getString(R.string.player_lyrics_none),
                type = null,
                isSelected = false,
                isTv = isTv,
                onClick = { dismissTrackSheet() },
                enabled = false
            ))
        } else {
            for (track in availableLyricTracks) {
                val sourceBadge = when (track.sourceType) {
                    LyricSourceType.SIDECAR_LRC -> getString(R.string.player_lyrics_badge_sidecar)
                    LyricSourceType.SIDECAR_CDG,
                    LyricSourceType.EXTERNAL_CDG -> getString(R.string.player_lyrics_badge_cdg)
                    LyricSourceType.EMBEDDED -> getString(R.string.player_lyrics_badge_embedded)
                    LyricSourceType.EXTERNAL_LRC -> getString(R.string.player_lyrics_badge_external)
                }
                val syncBadge = getString(
                    if (track.isSynced) R.string.player_lyrics_badge_synced
                    else R.string.player_lyrics_badge_plain
                )
                trackSheetList.addView(createTrackItemView(
                    label = track.label,
                    type = "$sourceBadge • $syncBadge",
                    isSelected = lyricsEnabled && activeLyricTrack?.id == track.id,
                    isTv = isTv,
                    onClick = {
                        PlayerPreferencesManager.setLyricsEnabled(this@UFMPlayerActivity, true)
                        applyLyricTrack(track, persistOff = false)
                        dismissTrackSheet()
                    }
                ))
            }
        }

        // Load external .lrc / .cdg file
        trackSheetList.addView(createTrackItemView(
            label = getString(R.string.player_lyrics_load_external_cdg),
            type = null,
            isSelected = false,
            isTv = isTv,
            onClick = {
                dismissTrackSheet()
                launchExternalTrackPicker(isAudio = false, isLyrics = true)
            }
        ))

        // Text size selector (cycles Small -> Medium -> Large)
        val currentSize = PlayerPreferencesManager.getLyricsTextSize(this)
        val sizeLabel = when (currentSize) {
            PlayerPreferencesManager.LYRICS_SIZE_SMALL -> getString(R.string.player_lyrics_size_small)
            PlayerPreferencesManager.LYRICS_SIZE_LARGE -> getString(R.string.player_lyrics_size_large)
            else -> getString(R.string.player_lyrics_size_medium)
        }
        trackSheetList.addView(createTrackItemView(
            label = getString(R.string.player_lyrics_text_size),
            type = sizeLabel,
            isSelected = false,
            isTv = isTv,
            onClick = {
                val nextSize = (currentSize + 1) % 3
                PlayerPreferencesManager.setLyricsTextSize(this@UFMPlayerActivity, nextSize)
                lyricsOverlay?.applyTextSize(nextSize)
                showTrackSheet(MODE_LYRICS)
            }
        ))

        // Sync offset control row (-500ms / -50ms / Reset / +50ms / +500ms)
        val dp = resources.displayMetrics.density
        val offsetMs = PlayerPreferencesManager.getLyricsOffsetMs(this)
        val offsetFormatted = if (offsetMs >= 0) "+${offsetMs}ms" else "${offsetMs}ms"
        val offsetRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            setPadding((16 * dp).toInt(), (8 * dp).toInt(), (16 * dp).toInt(), (8 * dp).toInt())
        }
        val offsetTitle = TextView(this).apply {
            text = "${getString(R.string.player_lyrics_offset)}: $offsetFormatted"
            setTextColor(android.graphics.Color.WHITE)
            textSize = if (isTv) 15f else 13f
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        offsetRow.addView(offsetTitle)

        fun adjustOffset(newOffset: Long) {
            val clamped = newOffset.coerceIn(-10_000L, 10_000L)
            PlayerPreferencesManager.setLyricsOffsetMs(this@UFMPlayerActivity, clamped)
            val pos = playbackService?.currentPosition ?: 0L
            lyricsOverlay?.updatePosition(pos, clamped)
            showTrackSheet(MODE_LYRICS)
        }

        val steps = listOf(
            "-500" to { adjustOffset(offsetMs - 500L) },
            "-50" to { adjustOffset(offsetMs - 50L) },
            getString(R.string.player_lyrics_offset_reset) to { adjustOffset(0L) },
            "+50" to { adjustOffset(offsetMs + 50L) },
            "+500" to { adjustOffset(offsetMs + 500L) }
        )
        for ((btnLabel, action) in steps) {
            val chip = TextView(this).apply {
                text = btnLabel
                setTextColor(android.graphics.Color.WHITE)
                textSize = if (isTv) 13f else 12f
                setPadding((8 * dp).toInt(), (6 * dp).toInt(), (8 * dp).toInt(), (6 * dp).toInt())
                setBackgroundResource(
                    if (isTv) R.drawable.tv_button_selector
                    else android.R.drawable.list_selector_background
                )
                isFocusable = true
                setOnClickListener { action() }
            }
            offsetRow.addView(chip)
        }
        trackSheetList.addView(offsetRow)
    }

    private fun dismissTrackSheet() {
        if (!isShowingSheet) return
        tvFocusHintHelper?.dismiss()
        trackSheetLayout.animate().alpha(0f).setDuration(200).withEndAction {
            trackSheetLayout.visibility = View.GONE
            isShowingSheet = false
            currentSheetMode = -1
            val playingNow = if (activeEngineType == VideoEngineType.MPV_PRO) {
                activeVideoEngine?.isPlaying() == true
            } else {
                playbackService?.isPlaying == true
            }
            if (playingNow) resetHideTimer()
        }.start()
    }

    private fun createTrackItemView(
        label: String, type: String?, isSelected: Boolean, isTv: Boolean,
        onClick: () -> Unit, enabled: Boolean = true
    ): View {
        val dp = resources.displayMetrics.density
        val itemHeight = if (isTv) (64 * dp).toInt() else (48 * dp).toInt()
        val paddingH = if (isTv) (24 * dp).toInt() else (16 * dp).toInt()
        val labelTextSize = if (isTv) 18f else 14f

        val row = LinearLayout(this).apply {
            id = android.view.View.generateViewId()
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, itemHeight
            )
            setPadding(paddingH, 0, paddingH, 0)
            isClickable = true
            isFocusable = isTv
            isEnabled = enabled
            alpha = if (enabled) 1.0f else 0.5f
            if (isTv) {
                background = resources.getDrawable(R.drawable.selector_tv_list_item, theme)
            } else {
                val outValue = android.util.TypedValue()
                theme.resolveAttribute(android.R.attr.selectableItemBackground, outValue, true)
                setBackgroundResource(outValue.resourceId)
            }
        }

        val checkSize = if (isTv) (28 * dp).toInt() else (20 * dp).toInt()
        val checkmark = ImageView(this).apply {
            layoutParams = LinearLayout.LayoutParams(checkSize, checkSize)
            setImageResource(R.drawable.ic_check)
            visibility = if (isSelected) View.VISIBLE else View.INVISIBLE
            if (isSelected) setColorFilter(
                if (isTv) android.graphics.Color.parseColor("#FBBF24")
                else androidx.core.content.ContextCompat.getColor(this@UFMPlayerActivity, R.color.ufm_primary)
            )
        }

        val labelView = TextView(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                .apply { marginStart = (12 * dp).toInt() }
            text = label
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, labelTextSize)
            setTextColor(
                if (isTv) resources.getColor(R.color.tv_text_primary, theme)
                else android.graphics.Color.WHITE
            )
            ellipsize = android.text.TextUtils.TruncateAt.END
            maxLines = 1
        }

        row.addView(checkmark)
        row.addView(labelView)

        if (type != null) {
            val badge = TextView(this).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginStart = (8 * dp).toInt() }
                text = type
                setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, if (isTv) 14f else 11f)
                setTextColor(resources.getColor(R.color.ufm_primary, theme))
                setPadding((8 * dp).toInt(), (2 * dp).toInt(), (8 * dp).toInt(), (2 * dp).toInt())
                setBackgroundResource(R.drawable.bg_chip)
            }
            row.addView(badge)
        }

        row.setOnClickListener { if (enabled) onClick() }
        return row
    }

    // ── Track Data Helpers (called from player listener on service's player) ──

    fun onServiceTracksChanged(tracks: Tracks) {
        runOnUiThread { detectAndUpdateTracks(tracks) }
    }

    // ── Queue Drawer ───────────────────────────────────────────────

    private fun initQueueDrawer() {
        // Create drawer view as a slide-up panel above controls
        val root = findViewById<android.widget.FrameLayout>(R.id.main)
        if (root == null) return

        val overlay = View(this).apply {
            id = android.view.View.generateViewId()
            layoutParams = android.widget.FrameLayout.LayoutParams(
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT
            )
            setBackgroundColor(0x99000000.toInt())
            visibility = GONE
            setOnClickListener { toggleQueueDrawer() }
        }

        val recycler = RecyclerView(this).apply {
            id = android.view.View.generateViewId()
            layoutParams = android.widget.FrameLayout.LayoutParams(
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                dp(400)
            ).apply { gravity = android.view.Gravity.BOTTOM }
            layoutManager = LinearLayoutManager(context)
            setBackgroundColor(android.graphics.Color.parseColor("#1E1E2E"))
            visibility = GONE
        }

        val header = TextView(this).apply {
            id = android.view.View.generateViewId()
            text = getString(R.string.queue_title)
            textSize = 16f
            setTextColor(android.graphics.Color.WHITE)
            setPadding(dp(16), dp(16), dp(16), dp(8))
            setBackgroundColor(android.graphics.Color.parseColor("#1E1E2E"))
            visibility = GONE
        }

        val emptyView = TextView(this).apply {
            id = android.view.View.generateViewId()
            text = getString(R.string.queue_empty)
            textSize = 14f
            gravity = android.view.Gravity.CENTER
            setTextColor(0xFF666666.toInt())
            visibility = GONE
        }

        // Add to root in order: overlay (bottom), then recycler+header (on top)
        root.addView(overlay)
        root.addView(recycler)
        root.addView(header)
        root.addView(emptyView)

        queueDrawerLayout = overlay
        queueRecyclerView = recycler
        queueDrawerLayout?.tag = "queueOverlay"
        recycler.tag = "queueRecycler"
        header.tag = "queueHeader"
        emptyView.tag = "queueEmpty"

        // Create adapter with empty initial data
        queueAdapter = QueueAdapter(
            items = mutableListOf(),
            currentIndex = 0,
            onItemClick = { position ->
                if (playbackService != null) {
                    pendingAutoPlayOnTrackStart = true
                    playbackService?.skipToIndex(position)
                } else {
                    playSvgTrackAtIndex(position)
                }
                toggleQueueDrawer()
            },
            onItemMove = { from, to ->
                playbackService?.queueManager?.moveItem(from, to)
                queueAdapter?.updateData(
                    (playbackService?.queueManager?.queue ?: emptyList()).toMutableList(),
                    playbackService?.queueManager?.currentIndex ?: 0
                )
            },
            onItemDismiss = { position ->
                playbackService?.queueManager?.removeAt(position)
                queueAdapter?.updateData(
                    (playbackService?.queueManager?.queue ?: emptyList()).toMutableList(),
                    playbackService?.queueManager?.currentIndex ?: 0
                )
            }
        )

        recycler.adapter = queueAdapter

        val touchHelper = ItemTouchHelper(object : ItemTouchHelper.SimpleCallback(
            ItemTouchHelper.UP or ItemTouchHelper.DOWN, ItemTouchHelper.START or ItemTouchHelper.END
        ) {
            override fun onMove(
                recyclerView: RecyclerView,
                viewHolder: RecyclerView.ViewHolder,
                target: RecyclerView.ViewHolder
            ): Boolean {
                return queueAdapter?.onItemMove(viewHolder.adapterPosition, target.adapterPosition) ?: false
            }

            override fun onSwiped(viewHolder: RecyclerView.ViewHolder, direction: Int) {
                queueAdapter?.onItemDismiss(viewHolder.adapterPosition)
            }
        })
        touchHelper.attachToRecyclerView(recycler)
        queueAdapter?.setItemTouchHelper(touchHelper)
    }

    private fun toggleQueueDrawer() {
        val recycler = queueRecyclerView ?: return
        val overlay = queueDrawerLayout ?: return
        val header = recycler.rootView.findViewWithTag<TextView>("queueHeader") ?: return
        val emptyView = recycler.rootView.findViewWithTag<TextView>("queueEmpty") ?: return

        isQueueDrawerOpen = !isQueueDrawerOpen

        if (isQueueDrawerOpen) {
            // Update data
            val svc = playbackService
            val queue = if (svc != null) {
                svc.queueManager.queue.toMutableList()
            } else {
                playlist.map { p ->
                    val e = p.substringAfterLast('.', "").lowercase()
                    QueueItem(
                        path = p,
                        isVideo = !FileViewerRouter.isAudio(e),
                        fileSize = if (shareId.isEmpty()) File(p).length() else 0L
                    )
                }.toMutableList()
            }
            val currentIdx = svc?.queueManager?.currentIndex ?: currentIndex
            queueAdapter?.updateData(queue, currentIdx)

            val hasItems = queue.isNotEmpty()
            recycler.visibility = if (hasItems) View.VISIBLE else View.GONE
            header.visibility = View.VISIBLE
            emptyView.visibility = if (hasItems) View.GONE else View.VISIBLE
            overlay.visibility = View.VISIBLE

            // Animate slide-up
            recycler.translationY = dp(400).toFloat()
            recycler.animate().translationY(0f).setDuration(250).start()
        } else {
            recycler.animate().translationY(dp(400).toFloat()).setDuration(200).withEndAction {
                recycler.visibility = View.GONE
                header.visibility = View.GONE
                emptyView.visibility = View.GONE
            }.start()
            overlay.animate().alpha(0f).setDuration(200).withEndAction {
                overlay.visibility = View.GONE
                overlay.alpha = 1f
            }.start()
        }
    }

    // ── TV Playlist Drawer ─────────────────────────────────────────

    private fun initTvPlaylistDrawer() {
        if (!isTv) return
        playlistDrawerLayout = findViewById(R.id.playlistDrawerLayout)
        sideControlsLayout = findViewById(R.id.sideControlsLayout)
        rvTvPlaylist = findViewById(R.id.rvTvPlaylist)
        txtPlaylistCount = findViewById(R.id.txtPlaylistCount)
        txtTvPlaylistEmpty = findViewById(R.id.txtTvPlaylistEmpty)
        btnPlaylistClose = findViewById(R.id.btnPlaylistClose)
        btnPlaylist = findViewById(R.id.btnPlaylist)

        btnPlaylist?.setOnClickListener {
            resetHideTimer()
            toggleTvPlaylistDrawer()
        }

        btnPlaylistClose?.setOnClickListener {
            closeTvPlaylistDrawer()
        }

        val recycler = rvTvPlaylist ?: return
        recycler.layoutManager = LinearLayoutManager(this)

        val initialPlaylistSnapshot = ArrayList(playlist)
        val missingLocalSizes = shareId.isEmpty() && initialPlaylistSnapshot.any { sizesMap[it] == null }
        val queueItems = initialPlaylistSnapshot.mapIndexed { idx, path ->
            val ext = path.substringAfterLast('.', "").lowercase()
            val size = sizesMap[path] ?: (if (idx == currentIndex) initialFileSize else 0L)
            QueueItem(
                path = path,
                isVideo = !FileViewerRouter.isAudio(ext),
                fileSize = size,
                shareId = shareId.ifEmpty { null },
                shareHost = shareHost.ifEmpty { null },
                shareUsername = shareUsername.ifEmpty { null },
                shareName = shareName.ifEmpty { null },
                provider = provider.ifEmpty { null },
                remotePath = remotePathExtra.ifEmpty { null }
            )
        }

        tvPlaylistAdapter = TvPlayerPlaylistAdapter(queueItems, currentIndex) { position ->
            resetHideTimer()
            currentIndex = position
            tvPlaylistAdapter?.setCurrentIndex(position)
            val path = playlist.getOrNull(position) ?: ""
            updateToolbarTitle(
                path = path,
                isVideo = isPathVideo(path)
            )
            if (playbackService != null) {
                pendingAutoPlayOnTrackStart = true
                playbackService?.skipToIndex(position)
            } else {
                playSvgTrackAtIndex(position)
            }
        }
        recycler.adapter = tvPlaylistAdapter
        updatePlaylistCountText()

        if (missingLocalSizes) {
            lifecycleScope.launch(Dispatchers.IO) {
                val resolvedItems = initialPlaylistSnapshot.map { path ->
                    val ext = path.substringAfterLast('.', "").lowercase()
                    val size = sizesMap[path] ?: try { File(path).length() } catch (_: Exception) { 0L }
                    QueueItem(
                        path = path,
                        isVideo = !FileViewerRouter.isAudio(ext),
                        fileSize = size,
                        shareId = null,
                        shareHost = shareHost.ifEmpty { null },
                        shareUsername = shareUsername.ifEmpty { null },
                        shareName = shareName.ifEmpty { null },
                        provider = provider.ifEmpty { null },
                        remotePath = remotePathExtra.ifEmpty { null }
                    )
                }
                withContext(Dispatchers.Main) {
                    if (!isDestroyed && !isFinishing && playlist == initialPlaylistSnapshot) {
                        tvPlaylistAdapter?.updateItems(resolvedItems, currentIndex)
                    }
                }
            }
        }
    }

    private fun toggleTvPlaylistDrawer() {
        if (isTvPlaylistDrawerOpen) {
            closeTvPlaylistDrawer()
        } else {
            openTvPlaylistDrawer()
        }
    }

    private fun openTvPlaylistDrawer() {
        val drawer = playlistDrawerLayout ?: return
        tvFocusHintHelper?.dismiss()
        isTvPlaylistDrawerOpen = true
        resetHideTimer()

        // Sync with service queue if available
        playbackService?.let { svc ->
            val queue = svc.queueManager.queue
            if (queue.isNotEmpty()) {
                tvPlaylistAdapter?.updateItems(queue, svc.queueManager.currentIndex)
            }
        }
        updatePlaylistCountText()

        drawer.visibility = View.VISIBLE
        drawer.translationX = dp(380).toFloat()
        drawer.animate()
            .translationX(0f)
            .setDuration(250)
            .withEndAction {
                val pos = tvPlaylistAdapter?.getCurrentIndex() ?: currentIndex
                rvTvPlaylist?.scrollToPosition(pos)
                rvTvPlaylist?.post {
                    rvTvPlaylist?.findViewHolderForAdapterPosition(pos)?.itemView?.requestFocus()
                        ?: rvTvPlaylist?.requestFocus()
                }
            }
            .start()
    }

    private fun closeTvPlaylistDrawer() {
        val drawer = playlistDrawerLayout ?: return
        if (!isTvPlaylistDrawerOpen) return
        tvFocusHintHelper?.dismiss()
        isTvPlaylistDrawerOpen = false
        drawer.animate()
            .translationX(dp(380).toFloat())
            .setDuration(200)
            .withEndAction {
                drawer.visibility = View.GONE
                btnPlaylist?.requestFocus()
            }
            .start()
    }

    private fun updatePlaylistCountText() {
        val count = tvPlaylistAdapter?.itemCount ?: playlist.size
        txtPlaylistCount?.text = getString(R.string.tv_player_playlist_count, count)
        txtTvPlaylistEmpty?.visibility = if (count <= 1) View.VISIBLE else View.GONE
    }

    // ── Sibling Video Discovery ─────────────────────────────────────

    private fun discoverSiblingVideos(initialPath: String) {
        val ext = initialPath.substringAfterLast('.', "").lowercase()
        val isSvg = ext == "svg" || ext == "svgz"
        val isVideo = ext in FileViewerRouter.VIDEO_EXTENSIONS || isSvg
        val isAudio = FileViewerRouter.isAudio(ext)
        if (!isVideo && !isAudio) return

        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val isSaf = za.kilowatch.ultimatefilemanager.storage.SafTreeManager.isSaf(this@UFMPlayerActivity, File(initialPath))
                val isLocal = shareId.isEmpty() && shareHost.isEmpty() && provider.isEmpty()
                val discoveredPaths = if (isSaf) {
                    val currentFile = File(initialPath)
                    val parentPath = currentFile.parent ?: ""
                    if (parentPath.isNotEmpty()) {
                        val sortState = SortFilterPreferenceManager.loadForLocalPath(this@UFMPlayerActivity, parentPath)
                            ?: SortFilterPreferenceManager.loadGlobal(this@UFMPlayerActivity)
                        val comparator = SortFilterPreferenceManager.getFileComparator(sortState, this@UFMPlayerActivity)
                        val files = za.kilowatch.ultimatefilemanager.storage.SafTreeManager.listFiles(this@UFMPlayerActivity, parentPath).filter { f ->
                            val e = f.extension.lowercase()
                            if (isSvg) e == "svg" || e == "svgz" || FileViewerRouter.isVideo(e)
                            else if (isVideo) FileViewerRouter.isVideo(e) || e == "svg" || e == "svgz"
                            else FileViewerRouter.isAudio(e) || FileViewerRouter.isVideo(e) || e == "svg" || e == "svgz"
                        }.sortedWith(comparator)
                        files.map { it.absolutePath }
                    } else null
                } else if (isLocal) {
                    val currentFile = File(initialPath)
                    val parentDir = currentFile.parentFile
                    if (parentDir != null && parentDir.isDirectory) {
                        val sortState = SortFilterPreferenceManager.loadForLocalPath(this@UFMPlayerActivity, parentDir.absolutePath)
                            ?: SortFilterPreferenceManager.loadGlobal(this@UFMPlayerActivity)
                        val comparator = SortFilterPreferenceManager.getFileComparator(sortState, this@UFMPlayerActivity)
                        val files = parentDir.listFiles { f ->
                            val e = f.extension.lowercase()
                            if (isSvg) e == "svg" || e == "svgz" || FileViewerRouter.isVideo(e)
                            else if (isVideo) FileViewerRouter.isVideo(e) || e == "svg" || e == "svgz"
                            else FileViewerRouter.isAudio(e) || FileViewerRouter.isVideo(e) || e == "svg" || e == "svgz"
                        }?.sortedWith(comparator)
                        files?.map { it.absolutePath }
                    } else null
                } else null

                if (!discoveredPaths.isNullOrEmpty() && discoveredPaths.size > 1) {
                    val discoveredItems = discoveredPaths.map { path ->
                        val e = path.substringAfterLast('.', "").lowercase()
                        QueueItem(
                            path = path,
                            isVideo = !FileViewerRouter.isAudio(e),
                            fileSize = if (shareId.isEmpty()) try { File(path).length() } catch (_: Exception) { 0L } else 0L,
                            shareId = shareId.ifEmpty { null },
                            shareHost = shareHost.ifEmpty { null },
                            shareUsername = shareUsername.ifEmpty { null },
                            shareName = shareName.ifEmpty { null },
                            provider = provider.ifEmpty { null },
                            remotePath = remotePathExtra.ifEmpty { null }
                        )
                    }
                    withContext(Dispatchers.Main) {
                        if (isDestroyed || isFinishing) return@withContext
                        playlist.clear()
                        playlist.addAll(discoveredPaths)
                        currentIndex = playlist.indexOf(initialPath).coerceAtLeast(0)

                        // Update service queue
                        playbackService?.updateQueue(discoveredItems, currentIndex)

                        if (isTv) {
                            tvPlaylistAdapter?.updateItems(discoveredItems, currentIndex)
                            updatePlaylistCountText()
                        }
                    }
                }
            } catch (e: Exception) {
                za.kilowatch.ultimatefilemanager.util.GoRoLog.w("UFMPlayerActivity", "Sibling video discovery error: ${e.message}")
            }
        }
    }

    private fun explicitDisplayNameFor(path: String): String? =
        if (path == initialPath) intent.getStringExtra(FileViewerRouter.EXTRA_FILE_NAME) else null

    private fun resolveSourcePath(path: String): String =
        codecFallbackSourcePath?.let { (convertedPath, originalPath) ->
            if (convertedPath == path) originalPath else path
        } ?: path

    private fun isPathVideo(path: String, displayName: String? = null): Boolean {
        val candidate = displayName?.takeIf { it.isNotBlank() } ?: path
        val clean = candidate.substringBefore('#').substringBefore('?')
        val ext = clean.substringAfterLast('.', "").lowercase()
        return !FileViewerRouter.isAudio(ext)
    }

    private fun updateToolbarTitle(
        path: String,
        isVideo: Boolean,
        metadataTitle: String? = null,
        explicitDisplayName: String? = null
    ) {
        if (!::txtTitle.isInitialized) return
        val resolved = PlayerTitleResolver.resolveTitle(
            path = path,
            displayName = explicitDisplayName,
            isVideo = isVideo,
            metadataTitle = metadataTitle
        )
        if (txtTitle.text.toString() != resolved) {
            txtTitle.text = resolved
        }
    }

    // ── SVG Animation Playback Helpers ──────────────────────────────

    private fun loadSvgFile(path: String) {
        updateToolbarTitle(
            path = path,
            isVideo = true,
            explicitDisplayName = explicitDisplayNameFor(path)
        )
        loadingSpinner.visibility = View.VISIBLE
        svgPlayerView.visibility = View.VISIBLE
        playerView.visibility = View.GONE
        audioPoster.visibility = View.GONE
        audioPlaceholder.visibility = View.GONE
        audioPosterScrim.visibility = View.GONE
        subtitleView?.visibility = View.GONE
        btnSubtitles.visibility = View.GONE
        updateAlpha(btnAudioTrack, false)
        btnAudioTrack.isEnabled = false

        lifecycleScope.launch(Dispatchers.IO) {
            val bytes = try {
                val isSaf = za.kilowatch.ultimatefilemanager.storage.SafTreeManager.isSafPath(path) ||
                            za.kilowatch.ultimatefilemanager.storage.SafTreeManager.hasTreePermissionForPath(this@UFMPlayerActivity, path) ||
                            path.startsWith("content://")
                if (isSaf) {
                    val contentUriStr = intent.getStringExtra(FileViewerRouter.EXTRA_CONTENT_URI)
                    val uri = if (contentUriStr != null) Uri.parse(contentUriStr)
                              else if (path.startsWith("content://")) Uri.parse(path)
                              else (za.kilowatch.ultimatefilemanager.storage.SafTreeManager.getDocumentUriForPath(this@UFMPlayerActivity, path) ?: Uri.parse(path))
                    contentResolver.openInputStream(uri)?.use { it.readBytes() }
                } else {
                    val f = File(path)
                    if (f.exists() && f.canRead()) {
                        f.readBytes()
                    } else null
                }
            } catch (e: Exception) {
                GoRoLog.e("UFMPlayerActivity", "Failed to read SVG file bytes: $path", e)
                null
            }

            withContext(Dispatchers.Main) {
                loadingSpinner.visibility = View.GONE
                if (isFinishing || isDestroyed) return@withContext
                if (bytes != null && bytes.isNotEmpty()) {
                    currentSvgBytes = bytes
                    svgPlayerView.loadSvg(bytes, autoPlay = true)
                    updatePlayPauseIcon()
                    updateSvgControlsVisibility(true)
                    if (svgPlayerView.isInteractiveSvg) {
                        setSvgInteractiveMode(true)
                    } else {
                        setSvgInteractiveMode(false)
                    }
                } else {
                    Toast.makeText(this@UFMPlayerActivity, R.string.error_generic, Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun playSvgTrackAtIndex(index: Int) {
        if (index !in playlist.indices) return
        currentIndex = index
        val path = playlist[index]
        val ext = path.substringAfterLast('.', "").lowercase()
        if (ext == "svg" || ext == "svgz") {
            loadSvgFile(path)
            if (isTv) {
                tvPlaylistAdapter?.setCurrentIndex(index)
            }
        } else {
            // Switching from standalone SVG to a video/audio track
            currentSvgBytes = null
            if (::svgPlayerView.isInitialized) {
                svgPlayerView.pause()
                svgPlayerView.visibility = View.GONE
                updateSvgControlsVisibility(false)
            }
            intent.putExtra("initialPath", path)
            val serviceKey = intent.getStringExtra("playlistCacheKey") ?: PlaylistCache.put(playlist, sizesMap)
            intent.putExtra("playlistCacheKey", serviceKey)
            intent.putExtra("serviceCacheKey", serviceKey)
            if (playlist.size <= 50) {
                intent.putStringArrayListExtra("playlist", playlist)
            } else {
                intent.removeExtra("playlist")
            }
            UFMPlaybackService.start(this, intent)
            bindService(Intent(this, UFMPlaybackService::class.java), serviceConnection, Context.BIND_AUTO_CREATE)
        }
    }

    private fun setSvgInteractiveMode(enabled: Boolean) {
        isSvgInteractiveMode = enabled
        if (!isTv) {
            if (enabled) {
                gestureOverlay?.visibility = View.GONE
                controlsLayout.visibility = View.GONE
                topBar.visibility = View.GONE
                svgInteractivePill?.visibility = View.VISIBLE
                svgInteractivePill?.alpha = 1.0f
                handler.removeCallbacksAndMessages("svg_pill")
                handler.postDelayed({
                    if (isSvgInteractiveMode && !isFinishing && !isDestroyed) {
                        svgInteractivePill?.animate()?.alpha(0.35f)?.setDuration(400)?.start()
                    }
                }, 3000L)
            } else {
                svgInteractivePill?.visibility = View.GONE
                gestureOverlay?.visibility = View.VISIBLE
                resetHideTimer()
            }
        } else {
            // Android TV
            if (enabled) {
                controlsLayout.visibility = View.GONE
                topBar.visibility = View.GONE
                sideControlsLayout?.visibility = View.GONE
                txtTvInteractiveHint?.visibility = View.VISIBLE
                txtTvInteractiveHint?.alpha = 1.0f
                handler.removeCallbacksAndMessages("tv_hint")
                handler.postDelayed({
                    if (isSvgInteractiveMode && !isFinishing && !isDestroyed) {
                        txtTvInteractiveHint?.animate()?.alpha(0f)?.setDuration(500)?.withEndAction {
                            txtTvInteractiveHint?.visibility = View.GONE
                        }?.start()
                    }
                }, 3500L)
                svgPlayerView.requestFocus()
            } else {
                txtTvInteractiveHint?.visibility = View.GONE
                resetHideTimer()
                btnPlayPause.requestFocus()
            }
        }
        btnSvgModeToggle?.let { btn ->
            if (enabled) {
                btn.setImageResource(R.drawable.ic_tune)
                btn.contentDescription = getString(R.string.svg_transport_mode)
            } else {
                btn.setImageResource(R.drawable.ic_touch_app)
                btn.contentDescription = getString(R.string.svg_interactive_mode)
            }
        }
    }

    private fun updateSvgControlsVisibility(isSvg: Boolean) {
        if (isSvg) {
            btnAudioTrack.visibility = View.GONE
            btnSubtitles.visibility = View.GONE
            btnSettings.visibility = View.GONE
            btnShuffle.visibility = View.GONE
            btnRepeat.visibility = View.GONE

            btnSvgModeToggle?.visibility = View.VISIBLE
            btnSvgSpeed?.visibility = View.VISIBLE
            btnSvgRestart?.visibility = View.VISIBLE
            val hasMultiplePanels = ::svgPlayerView.isInitialized && svgPlayerView.detectedViews.size > 1
            btnSvgPrevPanel?.visibility = if (hasMultiplePanels) View.VISIBLE else View.GONE
            btnSvgNextPanel?.visibility = if (hasMultiplePanels) View.VISIBLE else View.GONE
            findViewById<View>(R.id.sideControlsLayout)?.visibility = View.VISIBLE
            applyConfiguredButtonVisibility()
        } else {
            btnAudioTrack.isEnabled = true
            if (::btnSettings.isInitialized) {
                applyConfiguredButtonVisibility()
            }

            btnSvgModeToggle?.visibility = View.GONE
            btnSvgSpeed?.visibility = View.GONE
            btnSvgRestart?.visibility = View.GONE
            btnSvgPrevPanel?.visibility = View.GONE
            btnSvgNextPanel?.visibility = View.GONE
            svgInteractivePill?.visibility = View.GONE
            txtTvInteractiveHint?.visibility = View.GONE
            isSvgInteractiveMode = false
            if (!isTv) {
                gestureOverlay?.visibility = View.VISIBLE
            }
        }
    }

    private fun showSvgSpeedDialog() {
        val currentSpeed = if (::svgPlayerView.isInitialized) svgPlayerView.playbackRate else 1.0f
        za.kilowatch.ultimatefilemanager.ui.UfmDialogHelper.showPlaybackSpeed(this, currentSpeed) { selected ->
            if (::svgPlayerView.isInitialized) {
                svgPlayerView.setPlaybackRate(selected)
            }
            PlayerToastHelper.show(this@UFMPlayerActivity, "${getString(R.string.svg_playback_speed)}: ${selected}x")
        }
    }

    // ═══════════════════════════════════════════════════════════════════════
    // Dual-Engine (MPV Pro + Standard) & mpvRx Power Controls
    // ═══════════════════════════════════════════════════════════════════════

    private fun setupDualEngineViews() {
        mpvSurfaceView = findViewById(R.id.mpvSurfaceView)
        txtEngineBadge = findViewById(R.id.txtEngineBadge)
        txtSleepTimerBadge = findViewById(R.id.txtSleepTimerBadge)
        txtAbLoopBadge = findViewById(R.id.txtAbLoopBadge)
        btnQuickMenu = findViewById(R.id.btnQuickMenu)
        btnScreenLock = findViewById(R.id.btnScreenLock)
        btnRotateScreen = findViewById(R.id.btnRotateScreen)
        btnAspectMode = findViewById(R.id.btnAspectMode)
        btnScreenshot = findViewById(R.id.btnScreenshot)
        customizableControlsStrip = findViewById(R.id.customizableControlsStrip)
        extraActionButtons.clear()

        if (!aspectModeInitialized) {
            activeAspectMode = PlayerPreferencesManager.getDefaultAspectMode(this)
            aspectModeInitialized = true
        }

        btnQuickMenu?.setOnClickListener {
            resetHideTimer()
            openQuickMenu()
        }
        btnScreenLock?.setOnClickListener {
            isScreenLocked = true
            hideControls()
            gestureOverlay?.showScreenLockPrompt()
        }
        btnRotateScreen?.setOnClickListener {
            resetHideTimer()
            cycleOrientationLock()
        }
        btnAspectMode?.setOnClickListener {
            resetHideTimer()
            val next = activeAspectMode.next()
            applyAspectMode(next)
        }
        btnScreenshot?.setOnClickListener {
            resetHideTimer()
            captureVideoScreenshot()
        }

        if (sleepTimerManager == null) {
            sleepTimerManager = SleepTimerManager(
                onTick = { state -> updateSleepTimerBadge(state) },
                onExpired = {
                    if (activeEngineType == VideoEngineType.MPV_PRO) {
                        activeVideoEngine?.pause()
                    } else {
                        playbackService?.pause()
                    }
                    window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    Toast.makeText(this, getString(R.string.player_sleep_timer_expired), Toast.LENGTH_LONG).show()
                }
            )
        }

        applyConfiguredButtonVisibility()
    }

    private fun isCurrentTrackVaultOrPrivate(): Boolean {
        val track = currentTrackInfo ?: return false
        if (!track.shareId.isNullOrBlank()) return false
        val canonical = try {
            if (track.path.startsWith("/")) File(track.path).canonicalPath else track.path
        } catch (_: Exception) {
            track.path
        }
        return PlaybackResumePolicy.isPrivateOrVaultPath(
            canonical,
            filesDir.canonicalPath,
            cacheDir.canonicalPath
        )
    }

    private fun applyVaultSecurityFlags() {
        if (isCurrentTrackVaultOrPrivate()) {
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            btnScreenshot?.visibility = GONE
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
    }

    private fun initDualEngineForVideoTrack(trackInfo: QueueItem) {
        cancelPendingMpvProbe()
        subtitleDirCache.clear()
        activeErrorDialog?.dismiss()
        activeErrorDialog = null
        applyVaultSecurityFlags()
        trackFallbackState.reset()

        // Ensure StandardVideoEngine adapter exists for Standard features (EQ/Boost/Screenshots/Zoom/AB)
        if (standardEngine == null) {
            standardEngine = StandardVideoEngine(
                context = this,
                playerProvider = { player },
                playerViewProvider = { playerView }
            ).also { it.initialize(createEngineCallback()) }
        }

        val effectiveEngine = PlayerPreferencesManager.getEffectiveVideoEngineType(this)
        if (effectiveEngine == VideoEngineType.MPV_PRO) {
            playbackService?.stopForExternalVideoEngine()
            if (PlayerPreferencesManager.isMpvVerifiedSupported(this)) {
                activateMpvEngineForTrack(trackInfo, overrideStartMs = null)
            } else {
                mpvProbeJob = lifecycleScope.launch(Dispatchers.IO) {
                    val probe = MpvNativeBridge.probeDeviceSupportDetailed()
                    withContext(Dispatchers.Main) {
                        if (isFinishing || isDestroyed || currentTrackInfo?.path != trackInfo.path) return@withContext
                        when (probe.status) {
                            MpvNativeBridge.ProbeStatus.SUPPORTED -> {
                                PlayerPreferencesManager.setMpvDeviceSupport(
                                    this@UFMPlayerActivity,
                                    PlayerPreferencesManager.MPV_SUPPORT_SUPPORTED
                                )
                                activateMpvEngineForTrack(trackInfo, overrideStartMs = null)
                            }
                            MpvNativeBridge.ProbeStatus.UNSUPPORTED_LINK_ERROR -> {
                                PlayerPreferencesManager.setMpvDeviceSupport(
                                    this@UFMPlayerActivity,
                                    PlayerPreferencesManager.MPV_SUPPORT_UNSUPPORTED
                                )
                                playbackService?.externalVideoEngineActive = false
                                activateStandardEngineForTrack(trackInfo)
                            }
                            MpvNativeBridge.ProbeStatus.TRANSIENT_FAILURE -> {
                                android.util.Log.w(
                                    "UFMPlayerActivity",
                                    "MPV probe transient failure (${probe.reason}) — using Standard Engine for this session"
                                )
                                PlayerPreferencesManager.setMpvSessionFallback(true, probe.reason)
                                playbackService?.externalVideoEngineActive = false
                                activateStandardEngineForTrack(trackInfo)
                            }
                        }
                    }
                }
            }
        } else {
            playbackService?.externalVideoEngineActive = false
            activateStandardEngineForTrack(trackInfo)
        }
    }

    private fun deviceHasVulkanHardware(): Boolean {
        return packageManager.hasSystemFeature(PackageManager.FEATURE_VULKAN_HARDWARE_VERSION)
    }

    private fun cancelPendingMpvProbe() {
        mpvProbeJob?.cancel()
        mpvProbeJob = null
        engineLoadJob?.cancel()
        engineLoadJob = null
    }

    private fun activateMpvEngineForTrack(
        trackInfo: QueueItem,
        overrideStartMs: Long?,
        initialSpeed: Float? = null,
        overrideDecoderMode: DecoderMode? = null
    ) {
        engineLoadJob?.cancel()
        engineLoadJob = null
        // Stop ExoPlayer service so it does not keep an extra network stream open in background
        playbackService?.stopForExternalVideoEngine()

        val engine = mpvEngine ?: MpvVideoEngine(this).also { created ->
            if (!created.initialize(createEngineCallback())) {
                activateStandardEngineForTrack(trackInfo, overrideStartMs = overrideStartMs)
                return
            }
            mpvEngine = created
        }

        // Apply renderer & saved preferences before attaching surface so vo initializes once cleanly
        engine.setRendererMode(PlayerPreferencesManager.getMpvRendererMode(this), deviceHasVulkanHardware())
        engine.setDecoderMode(overrideDecoderMode ?: PlayerPreferencesManager.getDecoderMode(this))
        engine.setAspectMode(activeAspectMode)
        applyAllSavedTuning(engine)

        activeEngineType = VideoEngineType.MPV_PRO
        activeVideoEngine = engine
        playerView.visibility = View.GONE
        mpvSurfaceView?.visibility = View.VISIBLE
        mpvSurfaceView?.let { engine.attachSurface(it) }
        updateEngineBadge()

        engineLoadJob = lifecycleScope.launch(Dispatchers.IO) {
            val resumeMs = overrideStartMs ?: resolveResumePositionMs(trackInfo)
            val rawShare = resolveNetworkShareForTrack(trackInfo)
            val resolved = if (rawShare != null) {
                za.kilowatch.ultimatefilemanager.network.SmbPathResolver.resolve(
                    share = rawShare,
                    shareRootOverride = trackInfo.remotePath ?: remotePathExtra.ifEmpty { null },
                    filePath = trackInfo.path
                )
            } else {
                null
            }
            val resolvedSize = trackInfo.fileSize.takeIf { it > 0L }
                ?: sizesMap[trackInfo.path]?.takeIf { it > 0L }
                ?: if (trackInfo.path == initialPath) initialFileSize.takeIf { it > 0L } ?: 0L else 0L
            withContext(Dispatchers.Main) {
                if (isFinishing || isDestroyed ||
                    currentTrackInfo?.path != trackInfo.path ||
                    activeEngineType != VideoEngineType.MPV_PRO
                ) return@withContext
                engine.loadMedia(
                    MediaSourceRequest(
                        title = trackInfo.title ?: trackInfo.path.substringAfterLast('/'),
                        localPathOrUri = trackInfo.path,
                        networkShare = resolved?.share,
                        remotePath = resolved?.filePath ?: trackInfo.path,
                        fileSize = resolvedSize,
                        startPositionMs = resumeMs
                    )
                )
                if (initialSpeed != null) {
                    engine.setPlaybackSpeed(initialSpeed)
                }
                if (pendingAutoPlayOnTrackStart) {
                    pendingAutoPlayOnTrackStart = false
                    engine.play()
                }
            }
        }
    }

    private fun activateStandardEngineForTrack(trackInfo: QueueItem, overrideStartMs: Long? = null) {
        engineLoadJob?.cancel()
        engineLoadJob = null
        mpvEngine?.stopPlayback()
        mpvEngine?.detachSurface()
        mpvSurfaceView?.visibility = View.GONE
        playerView.visibility = View.VISIBLE
        activeEngineType = VideoEngineType.STANDARD
        activeVideoEngine = standardEngine
        mpvChapters = emptyList()
        updateChapterSeekIndicator(0L, show = false)
        (seekBar as? EnhancedPlayerSeekBar)?.setChapterMarkers(emptyList(), 0L)
        playbackService?.externalVideoEngineActive = false
        updateEngineBadge()
        standardEngine?.let { eng ->
            eng.setAspectMode(activeAspectMode)
            applyAllSavedTuning(eng)
        }
        val shouldForcePlay = pendingAutoPlayOnTrackStart
        pendingAutoPlayOnTrackStart = false
        val exoState = playbackService?.getPlayer()?.playbackState
        if (exoState == null || exoState == Player.STATE_IDLE || exoState == Player.STATE_ENDED) {
            playbackService?.prepareAndPlayCurrentOnExoPlayer(overrideStartMs ?: 0L)
            if (overrideStartMs != null) return
        } else if (overrideStartMs != null) {
            playbackService?.seekTo(overrideStartMs)
            if (shouldForcePlay) {
                playbackService?.play()
            }
            return
        } else if (shouldForcePlay) {
            playbackService?.play()
        }
        engineLoadJob = lifecycleScope.launch(Dispatchers.IO) {
            val resumeMs = resolveResumePositionMs(trackInfo)
            if (resumeMs > 0L) {
                withContext(Dispatchers.Main) {
                    if (isFinishing || isDestroyed ||
                        currentTrackInfo?.path != trackInfo.path ||
                        activeEngineType != VideoEngineType.STANDARD
                    ) return@withContext
                    playbackService?.seekTo(resumeMs)
                    if (shouldForcePlay) {
                        playbackService?.play()
                    }
                }
            }
        }
    }

    private fun switchVideoEngineMidPlayback(target: VideoEngineType) {
        cancelPendingMpvProbe()
        subtitleDirCache.clear()
        val track = currentTrackInfo ?: return
        if (!track.isVideo) return
        if (target == VideoEngineType.MPV_PRO) {
            if (PlayerPreferencesManager.isMpvPermanentlyUnsupported(this)) {
                Toast.makeText(this, getString(R.string.player_mpv_unavailable_fallback), Toast.LENGTH_LONG).show()
                return
            }
            if (!PlayerPreferencesManager.isMpvVerifiedSupported(this) ||
                PlayerPreferencesManager.isMpvSessionFallbackActive()
            ) {
                // User explicitly selected MPV Pro — probe device support on demand (zero extra streams).
                // Current video keeps playing uninterrupted on Standard while probing.
                mpvProbeJob = lifecycleScope.launch(Dispatchers.IO) {
                    val probe = MpvNativeBridge.probeDeviceSupportDetailed()
                    withContext(Dispatchers.Main) {
                        if (isFinishing || isDestroyed || currentTrackInfo?.path != track.path) return@withContext
                        if (!lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) return@withContext
                        when (probe.status) {
                            MpvNativeBridge.ProbeStatus.SUPPORTED -> {
                                PlayerPreferencesManager.setMpvDeviceSupport(
                                    this@UFMPlayerActivity,
                                    PlayerPreferencesManager.MPV_SUPPORT_SUPPORTED
                                )
                                performEngineSwitch(track, VideoEngineType.MPV_PRO)
                            }
                            MpvNativeBridge.ProbeStatus.UNSUPPORTED_LINK_ERROR -> {
                                PlayerPreferencesManager.setMpvDeviceSupport(
                                    this@UFMPlayerActivity,
                                    PlayerPreferencesManager.MPV_SUPPORT_UNSUPPORTED
                                )
                                Toast.makeText(
                                    this@UFMPlayerActivity,
                                    getString(R.string.player_mpv_unavailable_fallback),
                                    Toast.LENGTH_LONG
                                ).show()
                            }
                            MpvNativeBridge.ProbeStatus.TRANSIENT_FAILURE -> {
                                android.util.Log.w(
                                    "UFMPlayerActivity",
                                    "MPV mid-playback probe transient failure (${probe.reason})"
                                )
                                PlayerPreferencesManager.setMpvSessionFallback(true, probe.reason)
                                Toast.makeText(
                                    this@UFMPlayerActivity,
                                    getString(
                                        R.string.player_mpv_transient_fallback,
                                        MpvNativeBridge.sanitizeReasonForUi(probe.reason)
                                    ),
                                    Toast.LENGTH_LONG
                                ).show()
                            }
                        }
                    }
                }
                return
            }
        }
        performEngineSwitch(track, target)
    }

    private fun performEngineSwitch(track: QueueItem, target: VideoEngineType) {
        trackFallbackState.reset()
        val wasPlaying = if (activeEngineType == VideoEngineType.MPV_PRO) {
            activeVideoEngine?.isPlaying() == true
        } else {
            playbackService?.getPlayer()?.playWhenReady ?: (playbackService?.isPlaying == true)
        }
        val currentPos = if (activeEngineType == VideoEngineType.MPV_PRO) {
            activeVideoEngine?.getCurrentPositionMs()?.coerceAtLeast(0L) ?: 0L
        } else {
            playbackService?.currentPosition?.coerceAtLeast(0L) ?: 0L
        }
        val currentSpeed = currentEffectiveSpeed()
        PlayerPreferencesManager.setVideoEngineType(this, target)
        pendingAutoPlayOnTrackStart = wasPlaying

        if (target == VideoEngineType.MPV_PRO) {
            activateMpvEngineForTrack(track, overrideStartMs = currentPos, initialSpeed = currentSpeed)
        } else {
            activateStandardEngineForTrack(track, overrideStartMs = currentPos)
            playbackService?.setPlaybackSpeed(currentSpeed)
            if (!wasPlaying) {
                playbackService?.pause()
            }
        }
        gestureOverlay?.showStatusPill(
            if (target == VideoEngineType.MPV_PRO) getString(R.string.player_engine_mpv_pro)
            else getString(R.string.player_engine_standard)
        )
    }

    private fun createEngineCallback(): VideoPlaybackEngine.Callback = object : VideoPlaybackEngine.Callback {
        override fun onReady(durationMs: Long) {
            // Direct engine startup — no background handoff required
        }

        override fun onPositionChanged(positionMs: Long, durationMs: Long) {
            if (activeEngineType != VideoEngineType.MPV_PRO || isTracking || (isTv && isTvSeeking) || isPiP) return
            if (positionMs >= 3_000L && durationMs > 0L &&
                PlayerPreferencesManager.getMpvDeviceSupport(this@UFMPlayerActivity) == PlayerPreferencesManager.MPV_SUPPORT_UNKNOWN
            ) {
                PlayerPreferencesManager.setMpvDeviceSupport(
                    this@UFMPlayerActivity,
                    PlayerPreferencesManager.MPV_SUPPORT_SUPPORTED
                )
            }
            if (durationMs > 0L) {
                seekBar.max = durationMs.toInt()
                if (isTv) {
                    val skipMs = PlayerPreferencesManager.getSkipLengthMs(this@UFMPlayerActivity).toInt()
                    val step = if (skipMs > 0) skipMs else (durationMs / 100).toInt().coerceIn(5_000, 60_000)
                    seekBar.keyProgressIncrement = step
                }
                seekBar.progress = positionMs.toInt()
                (seekBar as? EnhancedPlayerSeekBar)?.setDurationMs(durationMs)
                updateTimeLabels(positionMs.toInt(), durationMs.toInt())
            }
        }

        override fun onPlayingChanged(isPlaying: Boolean) {
            if (activeEngineType == VideoEngineType.MPV_PRO) {
                if (isPlaying) {
                    failureTracker.recordSuccess()
                }
                updatePlayPauseIcon()
                if (isPlaying) {
                    window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    resetHideTimer()
                } else {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    handler.removeCallbacks(hideControlsRunnable)
                }
                updatePiPParams()
            }
        }

        override fun onBufferingChanged(isBuffering: Boolean) {
            if (activeEngineType == VideoEngineType.MPV_PRO) {
                bufferingLayout.visibility = if (isBuffering) VISIBLE else GONE
            }
        }

        override fun onTracksUpdated(audioTracks: List<PlayerTrackInfo>, subTracks: List<PlayerTrackInfo>) {
            mpvAudioTracks = audioTracks
            mpvSubTracks = subTracks
            updateAlpha(btnAudioTrack, audioTracks.isNotEmpty())
            updateAlpha(btnSubtitles, subTracks.isNotEmpty())
        }

        override fun onChaptersUpdated(chapters: List<ChapterInfo>) {
            mpvChapters = chapters
            if (chapters.isEmpty()) {
                updateChapterSeekIndicator(0L, show = false)
            }
            val dur = activeVideoEngine?.getDurationMs() ?: 0L
            (seekBar as? EnhancedPlayerSeekBar)?.setChapterMarkers(chapters.map { it.startTimeMs }, dur)
        }

        override fun onPlaybackEnded() {
            if (isFinishing || isDestroyed) return
            if (activeEngineType != VideoEngineType.MPV_PRO) return
            if (sleepTimerManager?.onMediaEnded() == true) return
            saveCurrentPlaybackProgress()
            val posMs = activeVideoEngine?.getCurrentPositionMs() ?: 0L
            // Set before handleExternalEnginePlaybackEnded() because ADVANCE_NEXT synchronously triggers onTrackChanged()
            pendingAutoPlayOnTrackStart = true
            when (playbackService?.handleExternalEnginePlaybackEnded(posMs)) {
                UFMPlaybackService.EndOfPlaybackAction.REPLAY_CURRENT -> {
                    pendingAutoPlayOnTrackStart = false
                    val mpv = activeVideoEngine as? MpvVideoEngine
                    if (mpv != null) {
                        mpv.replayFromStart()
                    } else {
                        activeVideoEngine?.seekTo(0L)
                        activeVideoEngine?.play()
                    }
                }
                UFMPlaybackService.EndOfPlaybackAction.ADVANCE_NEXT -> Unit
                UFMPlaybackService.EndOfPlaybackAction.STOP, null -> {
                    pendingAutoPlayOnTrackStart = false
                    updatePlayPauseIcon()
                    window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    handler.removeCallbacks(hideControlsRunnable)
                }
            }
        }

        override fun onShaderError(shaderMessage: String) {
            ShaderManager(this@UFMPlayerActivity).disableAll()
            activeVideoEngine?.applyShaders(emptyList())
            Toast.makeText(
                this@UFMPlayerActivity,
                getString(R.string.player_shaders_error_disabled),
                Toast.LENGTH_LONG
            ).show()
        }

        override fun onSoftwareDecodeFallback(reason: String) {
            if (isFinishing || isDestroyed) return
            if (activeEngineType != VideoEngineType.MPV_PRO) return
            gestureOverlay?.showStatusPill(getString(R.string.player_sw_decode_fallback_toast))
                ?: Toast.makeText(this@UFMPlayerActivity, getString(R.string.player_sw_decode_fallback_toast), Toast.LENGTH_SHORT).show()
        }

        override fun onEngineFallbackRequired(reason: String) {
            if (isFinishing || isDestroyed) return
            if (activeEngineType != VideoEngineType.MPV_PRO) return
            android.util.Log.e("UFMPlayerActivity", "MPV Pro Engine fallback triggered: $reason")
            val isDeviceUnsupported = MpvNativeBridge.lastLoadFailureWasLinkError
            if (isDeviceUnsupported) {
                PlayerPreferencesManager.setMpvDeviceSupport(
                    this@UFMPlayerActivity,
                    PlayerPreferencesManager.MPV_SUPPORT_UNSUPPORTED
                )
            }
            val track = currentTrackInfo
            val currentPos = (activeVideoEngine?.getCurrentPositionMs() ?: 0L).coerceAtLeast(0L)
            val currentSpeed = currentEffectiveSpeed()
            if (isDeviceUnsupported) {
                mpvEngine?.stopPlayback()
                mpvEngine?.release()
                mpvEngine = null
            }
            if (track != null && !trackFallbackState.standardFallbackAttempted) {
                trackFallbackState.standardFallbackAttempted = true
                val fallbackMsg = if (isDeviceUnsupported) {
                    getString(R.string.player_mpv_unavailable_fallback)
                } else {
                    getString(R.string.player_stream_standard_fallback_toast)
                }
                Toast.makeText(
                    this@UFMPlayerActivity,
                    fallbackMsg,
                    Toast.LENGTH_LONG
                ).show()
                pendingAutoPlayOnTrackStart = true
                activateStandardEngineForTrack(track, overrideStartMs = currentPos)
                playbackService?.setPlaybackSpeed(currentSpeed)
                playbackService?.play()
                return
            }
            val errorInfo = PlaybackErrorClassifier.classify(
                errorCode = 0,
                message = reason,
                canRetrySoftware = false
            )
            handleUnrecoverablePlaybackError(errorInfo)
        }
    }

    private fun applyAllSavedTuning(engine: VideoPlaybackEngine) {
        if (engine is MpvVideoEngine) {
            engine.applySubtitleStyle(this, isTv)
            engine.setQualityProfile(PlayerPreferencesManager.getMpvQualityProfile(this))
            engine.setInterpolationEnabled(PlayerPreferencesManager.isMpvInterpolationEnabled(this))
            engine.setAudioPitchCorrectionEnabled(PlayerPreferencesManager.isAudioPitchCorrectionEnabled(this))
        }
        if (engine.supportsPictureAdjustments) {
            engine.applyPictureSettings(PlayerPreferencesManager.getPictureSettings(this))
        }
        if (engine.supportsHdrToneMapping) {
            engine.setHdrToneMapping(PlayerPreferencesManager.getHdrToneMappingMode(this))
        }
        if (engine.supportsDebanding) {
            engine.setDebandEnabled(PlayerPreferencesManager.isDebandEnabled(this))
        }
        if (engine.supportsShaders) {
            engine.applyShaders(ShaderManager(this).getEnabledShaderPaths())
        }
        val boost = if (PlayerPreferencesManager.isVolumeBoostEnabled(this)) {
            PlayerPreferencesManager.getVolumeBoostPercent(this)
        } else 100
        engine.setVolumeBoostPercent(boost)
        engine.applyEqualizer(
            PlayerPreferencesManager.isEqEnabled(this),
            PlayerPreferencesManager.getEqBandLevels(this)
        )
    }

    private suspend fun resolveResumePositionMs(track: QueueItem): Long {
        if (track.shareId.isNullOrBlank() && PlaybackResumePolicy.isPrivateOrVaultPath(
                track.path,
                filesDir.canonicalPath,
                cacheDir.canonicalPath
            )
        ) return 0L
        val behavior = PlayerPreferencesManager.getResumeBehavior(this)
        if (behavior == ResumeBehavior.NEVER) return 0L
        val entry = historyRepository.getEntry(track.path, track.shareId, track.remotePath) ?: return 0L
        return PlaybackResumePolicy.computeResumePositionMs(
            savedPositionMs = entry.lastPositionMs,
            durationMs = entry.durationMs,
            completed = entry.completed,
            behavior = behavior
        )
    }

    private fun saveCurrentPlaybackProgress() {
        val track = currentTrackInfo ?: return
        if (!track.isVideo) return
        if (isCurrentTrackVaultOrPrivate()) return
        val pos = if (activeEngineType == VideoEngineType.MPV_PRO) {
            activeVideoEngine?.getCurrentPositionMs() ?: 0L
        } else {
            playbackService?.currentPosition ?: 0L
        }
        val dur = if (activeEngineType == VideoEngineType.MPV_PRO) {
            activeVideoEngine?.getDurationMs() ?: 0L
        } else {
            playbackService?.duration ?: 0L
        }
        lifecycleScope.launch(Dispatchers.IO) {
            historyRepository.recordProgress(
                title = track.title ?: track.path.substringAfterLast('/'),
                path = track.path,
                shareId = track.shareId,
                remotePath = track.remotePath,
                positionMs = pos,
                durationMs = dur
            )
        }
    }

    private fun resolveNetworkShareForTrack(track: QueueItem?): NetworkShare? {
        val id = track?.shareId?.takeIf { it.isNotBlank() } ?: shareId.takeIf { it.isNotBlank() } ?: return null
        return try {
            NetworkShareRepository.getInstance(this).getAll().firstOrNull { it.id == id }
                ?: za.kilowatch.ultimatefilemanager.network.OnlineStorageRepository.getInstance(this).getById(id)?.toNetworkShare()
        } catch (_: Exception) {
            null
        }
    }

    private fun currentEffectiveSpeed(): Float =
        if (activeEngineType == VideoEngineType.MPV_PRO) activeVideoEngine?.getPlaybackSpeed() ?: 1.0f
        else playbackService?.getPlaybackSpeed() ?: 1.0f

    private fun applyEffectiveSpeed(speed: Float) {
        if (activeEngineType == VideoEngineType.MPV_PRO) {
            activeVideoEngine?.setPlaybackSpeed(speed)
        } else {
            playbackService?.setPlaybackSpeed(speed)
        }
    }

    private fun applyAspectMode(mode: AspectMode) {
        activeAspectMode = mode
        PlayerPreferencesManager.setDefaultAspectMode(this, mode)
        activeVideoEngine?.setAspectMode(mode)
        val label = when (mode) {
            AspectMode.FIT -> getString(R.string.player_aspect_fit)
            AspectMode.FILL -> getString(R.string.player_aspect_fill)
            AspectMode.STRETCH -> getString(R.string.player_aspect_stretch)
            AspectMode.ORIGINAL -> getString(R.string.player_aspect_original)
            AspectMode.RATIO_16_9 -> "16:9"
            AspectMode.RATIO_4_3 -> "4:3"
            AspectMode.RATIO_21_9 -> "21:9"
        }
        gestureOverlay?.showStatusPill(label)
    }

    private fun cycleOrientationLock() {
        if (isTv) return
        requestedOrientation = when (requestedOrientation) {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            else -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }
        val label = when (requestedOrientation) {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE -> getString(R.string.player_layout_landscape)
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT -> getString(R.string.player_layout_portrait)
            else -> getString(R.string.player_decoder_auto)
        }
        gestureOverlay?.showStatusPill(label)
    }

    private fun toggleAbLoop() {
        val now = if (activeEngineType == VideoEngineType.MPV_PRO) {
            activeVideoEngine?.getCurrentPositionMs() ?: 0L
        } else {
            playbackService?.currentPosition ?: 0L
        }
        val dur = if (activeEngineType == VideoEngineType.MPV_PRO) {
            activeVideoEngine?.getDurationMs() ?: 0L
        } else {
            playbackService?.duration ?: 0L
        }
        when {
            abLoopPointA == null -> {
                abLoopPointA = now
                abLoopPointB = null
                txtAbLoopBadge?.text = "A: ${formatTime(now.toInt())}"
                txtAbLoopBadge?.visibility = VISIBLE
                (seekBar as? EnhancedPlayerSeekBar)?.setAbLoopMarkers(now, null, dur)
                gestureOverlay?.showStatusPill(getString(R.string.player_ab_loop_set_a))
            }
            abLoopPointB == null -> {
                val pointA = abLoopPointA ?: return
                val normalized = PlaybackControlMath.normalizeAbLoop(pointA, now)
                if (normalized != null) {
                    abLoopPointA = normalized.first
                    abLoopPointB = normalized.second
                    activeVideoEngine?.setAbLoop(normalized.first, normalized.second)
                    txtAbLoopBadge?.text = "A-B"
                    txtAbLoopBadge?.visibility = VISIBLE
                    (seekBar as? EnhancedPlayerSeekBar)?.setAbLoopMarkers(normalized.first, normalized.second, dur)
                    gestureOverlay?.showStatusPill(getString(R.string.player_ab_loop_active))
                }
            }
            else -> {
                abLoopPointA = null
                abLoopPointB = null
                activeVideoEngine?.setAbLoop(null, null)
                txtAbLoopBadge?.visibility = GONE
                (seekBar as? EnhancedPlayerSeekBar)?.setAbLoopMarkers(null, null, dur)
                gestureOverlay?.showStatusPill(getString(R.string.player_ab_loop_cleared))
            }
        }
    }

    private fun captureVideoScreenshot() {
        if (isCurrentTrackVaultOrPrivate()) {
            Toast.makeText(this, getString(R.string.player_screenshot_failed), Toast.LENGTH_SHORT).show()
            return
        }
        val includeSubs = PlayerPreferencesManager.isScreenshotIncludeSubtitles(this)
        activeVideoEngine?.captureScreenshot(includeSubs) { uri ->
            runOnUiThread {
                val msg = if (uri != null) {
                    getString(R.string.player_screenshot_saved)
                } else {
                    getString(R.string.player_screenshot_failed)
                }
                Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun updateEngineBadge() {
        val badge = txtEngineBadge ?: return
        if (currentTrackInfo?.isVideo == true) {
            badge.text = if (activeEngineType == VideoEngineType.MPV_PRO) "MPV" else "STD"
            badge.visibility = VISIBLE
        } else {
            badge.visibility = GONE
        }
    }

    private fun updateSleepTimerBadge(state: za.kilowatch.ultimatefilemanager.viewer.tools.SleepTimerState) {
        val badge = txtSleepTimerBadge ?: return
        when (state.mode) {
            SleepTimerMode.OFF -> badge.visibility = GONE
            SleepTimerMode.END_OF_MEDIA -> {
                badge.text = getString(R.string.player_sleep_badge_end)
                badge.visibility = VISIBLE
            }
            SleepTimerMode.COUNTDOWN -> {
                badge.text = SleepTimerEngine.formatRemaining(state.remainingMs)
                badge.visibility = VISIBLE
            }
        }
    }

    private fun applyConfiguredButtonVisibility() {
        val profile = when {
            isTv -> PlayerButtonConfig.PROFILE_TV
            resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE ->
                PlayerButtonConfig.PROFILE_LANDSCAPE
            else -> PlayerButtonConfig.PROFILE_PORTRAIT
        }
        val slots = PlayerButtonConfig.load(this, profile)
        val strip = customizableControlsStrip
        if (strip == null) {
            val visibleSet = slots.filter { it.visible }.map { it.actionId }.toSet()
            btnQuickMenu?.visibility = if (PlayerButtonConfig.ACTION_QUICK_MENU in visibleSet) VISIBLE else GONE
            btnScreenLock?.visibility = if (PlayerButtonConfig.ACTION_SCREEN_LOCK in visibleSet) VISIBLE else GONE
            btnRotateScreen?.visibility = if (PlayerButtonConfig.ACTION_ROTATE in visibleSet) VISIBLE else GONE
            btnAspectMode?.visibility = if (PlayerButtonConfig.ACTION_ASPECT in visibleSet) VISIBLE else GONE
            btnScreenshot?.visibility = if (PlayerButtonConfig.ACTION_SCREENSHOT in visibleSet) VISIBLE else GONE
            if (::btnSettings.isInitialized) btnSettings.visibility = if (PlayerButtonConfig.ACTION_SETTINGS in visibleSet) VISIBLE else GONE
            if (::btnShuffle.isInitialized) btnShuffle.visibility = if (PlayerButtonConfig.ACTION_SHUFFLE in visibleSet) VISIBLE else GONE
            if (::btnRepeat.isInitialized) btnRepeat.visibility = if (PlayerButtonConfig.ACTION_REPEAT in visibleSet) VISIBLE else GONE
            if (::btnAudioTrack.isInitialized) btnAudioTrack.visibility = if (PlayerButtonConfig.ACTION_AUDIO_TRACK in visibleSet) VISIBLE else GONE
            if (::btnSubtitles.isInitialized) btnSubtitles.visibility = if (PlayerButtonConfig.ACTION_SUBTITLES in visibleSet) VISIBLE else GONE
            val isVideoNow = currentTrackInfo?.isVideo == true
            val isSvgNow = ::svgPlayerView.isInitialized && svgPlayerView.visibility == View.VISIBLE
            btnLyrics?.visibility = if (PlayerButtonConfig.ACTION_LYRICS in visibleSet && !isVideoNow && !isSvgNow) VISIBLE else GONE
            return
        }

        val isSvg = ::svgPlayerView.isInitialized && svgPlayerView.visibility == View.VISIBLE
        val isVideo = currentTrackInfo?.isVideo == true
        val isVaultOrPrivate = isCurrentTrackVaultOrPrivate()
        val density = resources.displayMetrics.density
        val btnSizePx = ((if (isTv) 44 else 42) * density).toInt()
        val padPx = ((if (isTv) 10 else 8) * density).toInt()
        val gapPx = ((if (isTv) 8 else 4) * density).toInt()
        val borderlessBgRes = if (!isTv) {
            val typedVal = android.util.TypedValue()
            theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, typedVal, true)
            typedVal.resourceId
        } else {
            0
        }

        strip.removeAllViews()
        val visibleButtons = mutableListOf<ImageButton>()

        // Keep Lock Screen, Rotate Screen, and Player Tools fixed in the top-right bar on Mobile
        val topBarFixedActions = if (!isTv) {
            setOf(
                PlayerButtonConfig.ACTION_QUICK_MENU,
                PlayerButtonConfig.ACTION_SCREEN_LOCK,
                PlayerButtonConfig.ACTION_ROTATE
            )
        } else {
            emptySet()
        }
        if (!isTv) {
            val visibleMap = slots.associate { it.actionId to it.visible }
            btnQuickMenu?.visibility = View.VISIBLE
            btnScreenLock?.visibility = if (visibleMap[PlayerButtonConfig.ACTION_SCREEN_LOCK] == true) View.VISIBLE else View.GONE
            btnRotateScreen?.visibility = if (visibleMap[PlayerButtonConfig.ACTION_ROTATE] == true) View.VISIBLE else View.GONE
        }

        for (slot in slots) {
            if (slot.actionId in topBarFixedActions) continue
            val btn = resolveButtonForAction(slot.actionId) ?: continue
            (btn.parent as? android.view.ViewGroup)?.removeView(btn)

            val contextuallyAllowed = when (slot.actionId) {
                PlayerButtonConfig.ACTION_SUBTITLES,
                PlayerButtonConfig.ACTION_ASPECT,
                PlayerButtonConfig.ACTION_CHAPTERS,
                PlayerButtonConfig.ACTION_VIDEO_TUNING,
                PlayerButtonConfig.ACTION_SHADERS,
                PlayerButtonConfig.ACTION_FRAME_STEP -> isVideo && !isSvg
                PlayerButtonConfig.ACTION_SCREENSHOT -> isVideo && !isSvg && !isVaultOrPrivate
                PlayerButtonConfig.ACTION_LYRICS -> !isVideo && !isSvg
                PlayerButtonConfig.ACTION_AUDIO_TRACK -> !isSvg
                PlayerButtonConfig.ACTION_SETTINGS,
                PlayerButtonConfig.ACTION_SHUFFLE,
                PlayerButtonConfig.ACTION_REPEAT -> !isSvg
                else -> true
            }

            if (slot.visible && contextuallyAllowed) {
                btn.visibility = View.VISIBLE
                btn.scaleType = ImageView.ScaleType.FIT_CENTER
                btn.setPadding(padPx, padPx, padPx, padPx)
                if (isTv) {
                    btn.setBackgroundResource(R.drawable.tv_button_selector)
                    ImageViewCompat.setImageTintList(
                        btn,
                        androidx.core.content.ContextCompat.getColorStateList(this, R.color.selector_tv_icon_tint_yellow)
                    )
                    btn.isFocusable = true
                    btn.nextFocusUpId = R.id.btnPlayPause
                    btn.nextFocusDownId = View.NO_ID
                    attachTvFocusHintFor(btn)
                } else {
                    btn.setBackgroundResource(borderlessBgRes)
                    ImageViewCompat.setImageTintList(btn, ColorStateList.valueOf(android.graphics.Color.WHITE))
                }
                btn.layoutParams = LinearLayout.LayoutParams(btnSizePx, btnSizePx).apply {
                    if (visibleButtons.isNotEmpty()) marginStart = gapPx
                }
                strip.addView(btn)
                visibleButtons.add(btn)
            } else {
                btn.visibility = View.GONE
            }
        }

        if (isTv) {
            visibleButtons.forEachIndexed { idx, btn ->
                btn.nextFocusLeftId = if (idx > 0) visibleButtons[idx - 1].id else View.NO_ID
                btn.nextFocusRightId = if (idx < visibleButtons.lastIndex) visibleButtons[idx + 1].id else View.NO_ID
            }
            val firstStripId = visibleButtons.firstOrNull()?.id ?: View.NO_ID
            val centerStripId = visibleButtons.getOrNull(visibleButtons.size / 2)?.id ?: firstStripId
            listOf(R.id.btnPrev, R.id.btnSkipBack, R.id.btnSkipForward, R.id.btnNext, R.id.btnPlaylist).forEach { id ->
                findViewById<View>(id)?.nextFocusDownId = firstStripId
            }
            findViewById<View>(R.id.btnPlayPause)?.nextFocusDownId = centerStripId
        }

        // Hide side dock in Landscape/TV if no SVG controls remain visible inside it
        findViewById<android.view.ViewGroup>(R.id.sideControlsLayout)?.let { sideDock ->
            var anyChildVisible = false
            for (i in 0 until sideDock.childCount) {
                if (sideDock.getChildAt(i).visibility == View.VISIBLE) {
                    anyChildVisible = true
                    break
                }
            }
            sideDock.visibility = if (anyChildVisible) View.VISIBLE else View.GONE
        }
    }

    private fun ensureTvFocusHintHelper(): za.kilowatch.ultimatefilemanager.ui.TvHeaderFocusHintHelper? {
        if (!isTv) return null
        return tvFocusHintHelper ?: za.kilowatch.ultimatefilemanager.ui.TvHeaderFocusHintHelper(
            context = this,
            isEnabledProvider = { PlayerPreferencesManager.isTvFocusHintsEnabled(this) }
        ).also { tvFocusHintHelper = it }
    }

    private fun tvHintPlacementFor(view: View): za.kilowatch.ultimatefilemanager.ui.TvHeaderFocusHintHelper.HintPlacement {
        return when {
            view.id == R.id.btnBack ||
                view.id == R.id.btnPlaylistClose ||
                view.id == R.id.btnTrackSheetSubtitleStyle ->
                za.kilowatch.ultimatefilemanager.ui.TvHeaderFocusHintHelper.HintPlacement.BELOW
            sideControlsLayout != null && view.parent === sideControlsLayout ->
                za.kilowatch.ultimatefilemanager.ui.TvHeaderFocusHintHelper.HintPlacement.RIGHT
            else ->
                za.kilowatch.ultimatefilemanager.ui.TvHeaderFocusHintHelper.HintPlacement.ABOVE
        }
    }

    private fun attachTvFocusHintFor(view: View?) {
        val v = view ?: return
        val helper = ensureTvFocusHintHelper() ?: return
        val labelProvider: () -> CharSequence? = when (v.id) {
            R.id.btnPlayPause -> {
                { if (isActivelyPlaying()) getString(R.string.player_toast_pause) else getString(R.string.player_toast_play) }
            }
            R.id.btnSkipBack -> {
                {
                    if (PlayerPreferencesManager.isSkipEnabled(this)) {
                        getString(R.string.player_skip_back_duration_label, PlayerPreferencesManager.formatSkipLabel(this))
                    } else {
                        getString(R.string.player_skip_back_content_desc)
                    }
                }
            }
            R.id.btnSkipForward -> {
                {
                    if (PlayerPreferencesManager.isSkipEnabled(this)) {
                        getString(R.string.player_skip_forward_duration_label, PlayerPreferencesManager.formatSkipLabel(this))
                    } else {
                        getString(R.string.player_skip_forward_content_desc)
                    }
                }
            }
            R.id.btnPrev -> { { getString(R.string.player_toast_previous) } }
            R.id.btnNext -> { { getString(R.string.player_toast_next) } }
            R.id.btnPlaylist -> { { getString(R.string.tv_player_button_playlist) } }
            R.id.btnBack -> { { getString(R.string.back) } }
            R.id.btnPlaylistClose -> { { getString(R.string.cancel) } }
            R.id.btnTrackSheetSubtitleStyle -> { { getString(R.string.subtitle_style_dialog_title) } }
            R.id.btnRepeat -> { { getString(R.string.repeat) } }
            R.id.btnShuffle -> { { getString(R.string.icon_media_shuffle) } }
            else -> { { v.contentDescription } }
        }
        helper.attach(v, placementProvider = { tvHintPlacementFor(it) }, labelProvider = labelProvider)
    }

    private fun setupTvFocusHints() {
        if (!isTv) return
        listOf<View?>(
            findViewById(R.id.btnBack),
            btnPlaylistClose,
            btnTrackSheetSubtitleStyle,
            btnPrev,
            btnSkipBack,
            btnPlayPause,
            btnSkipForward,
            btnNext,
            btnPlaylist,
            btnQuickMenu,
            btnSubtitles,
            btnLyrics,
            btnAudioTrack,
            btnRepeat,
            btnShuffle,
            btnSettings,
            btnAspectMode,
            btnScreenshot,
            btnSvgModeToggle,
            btnSvgSpeed,
            btnSvgRestart,
            btnSvgPrevPanel,
            btnSvgNextPanel
        ).forEach { attachTvFocusHintFor(it) }
    }

    private fun resolveButtonForAction(actionId: String): ImageButton? = when (actionId) {
        PlayerButtonConfig.ACTION_QUICK_MENU -> btnQuickMenu
        PlayerButtonConfig.ACTION_SCREEN_LOCK -> btnScreenLock
        PlayerButtonConfig.ACTION_ROTATE -> btnRotateScreen
        PlayerButtonConfig.ACTION_ASPECT -> btnAspectMode
        PlayerButtonConfig.ACTION_SCREENSHOT -> btnScreenshot ?: getOrCreateExtraActionButton(actionId)
        PlayerButtonConfig.ACTION_SETTINGS -> if (::btnSettings.isInitialized) btnSettings else null
        PlayerButtonConfig.ACTION_SHUFFLE -> if (::btnShuffle.isInitialized) btnShuffle else null
        PlayerButtonConfig.ACTION_REPEAT -> if (::btnRepeat.isInitialized) btnRepeat else null
        PlayerButtonConfig.ACTION_AUDIO_TRACK -> if (::btnAudioTrack.isInitialized) btnAudioTrack else null
        PlayerButtonConfig.ACTION_SUBTITLES -> if (::btnSubtitles.isInitialized) btnSubtitles else null
        PlayerButtonConfig.ACTION_LYRICS -> btnLyrics ?: getOrCreateExtraActionButton(actionId)
        else -> getOrCreateExtraActionButton(actionId)
    }

    private fun getOrCreateExtraActionButton(actionId: String): ImageButton {
        extraActionButtons[actionId]?.let { return it }
        val btn = ImageButton(this).apply {
            id = View.generateViewId()
            setImageResource(PlayerActionCatalog.iconFor(actionId))
            setAccessibleTooltip(PlayerActionCatalog.titleFor(this@UFMPlayerActivity, actionId))
            setOnClickListener {
                resetHideTimer()
                dispatchExtraPlayerAction(actionId)
            }
        }
        extraActionButtons[actionId] = btn
        return btn
    }

    private fun dispatchExtraPlayerAction(actionId: String) {
        when (actionId) {
            PlayerButtonConfig.ACTION_SPEED -> showSpeedSheet()
            PlayerButtonConfig.ACTION_LYRICS -> toggleTrackSheet(MODE_LYRICS)
            PlayerButtonConfig.ACTION_CHAPTERS -> openChapterPickerDialog()
            PlayerButtonConfig.ACTION_DELAY_SYNC -> openDelaySyncDialog()
            PlayerButtonConfig.ACTION_AB_LOOP -> toggleAbLoop()
            PlayerButtonConfig.ACTION_FRAME_STEP -> {
                activeVideoEngine?.stepFrameForward()
                gestureOverlay?.showStatusPill("+1f")
            }
            PlayerButtonConfig.ACTION_SCREENSHOT -> captureVideoScreenshot()
            PlayerButtonConfig.ACTION_VIDEO_TUNING -> openVideoTuningDialog()
            PlayerButtonConfig.ACTION_AUDIO_TUNING -> openAudioTuningDialog()
            PlayerButtonConfig.ACTION_SHADERS -> openShaderManagerDialog()
            PlayerButtonConfig.ACTION_SLEEP_TIMER -> openSleepTimerDialog()
            PlayerButtonConfig.ACTION_HISTORY -> openPlaybackHistoryDialog()
        }
    }

    private fun openQuickMenu() {
        val abSummary = when {
            abLoopPointA != null && abLoopPointB != null -> getString(R.string.player_ab_loop_active)
            abLoopPointA != null -> getString(R.string.player_ab_loop_set_a)
            else -> null
        }
        val sleepSummary = sleepTimerManager?.getState()?.let { st ->
            when (st.mode) {
                SleepTimerMode.COUNTDOWN -> SleepTimerEngine.formatRemaining(st.remainingMs)
                SleepTimerMode.END_OF_MEDIA -> getString(R.string.player_sleep_timer_end_of_video)
                SleepTimerMode.OFF -> null
            }
        }
        val dialog = PlayerQuickMenuDialog().apply {
            activeEngine = activeEngineType
            isMpvAvailable = !PlayerPreferencesManager.isMpvPermanentlyUnsupported(this@UFMPlayerActivity)
            activeDecoder = PlayerPreferencesManager.getDecoderMode(this@UFMPlayerActivity)
            activeRenderer = PlayerPreferencesManager.getMpvRendererMode(this@UFMPlayerActivity)
            activeAspect = activeAspectMode
            currentSpeed = currentEffectiveSpeed()
            abLoopSummary = abSummary
            chapterCount = mpvChapters.size
            sleepTimerSummary = sleepSummary
            isAudioMode = currentTrackInfo?.isVideo == false
            lyricsSummary = when {
                currentTrackInfo?.isVideo != false -> null
                !PlayerPreferencesManager.isLyricsEnabled(this@UFMPlayerActivity) -> this@UFMPlayerActivity.getString(R.string.player_lyrics_off)
                activeLyricTrack != null -> activeLyricTrack?.label
                availableLyricTracks.isEmpty() -> this@UFMPlayerActivity.getString(R.string.player_lyrics_none)
                else -> this@UFMPlayerActivity.getString(R.string.player_lyrics_off)
            }
            listener = object : PlayerQuickMenuDialog.Listener {
                override fun onSwitchEngine(target: VideoEngineType) = switchVideoEngineMidPlayback(target)
                override fun onSelectDecoderMode(mode: DecoderMode) {
                    PlayerPreferencesManager.setDecoderMode(this@UFMPlayerActivity, mode)
                    activeVideoEngine?.setDecoderMode(mode)
                    gestureOverlay?.showStatusPill(mode.name)
                }
                override fun onSelectRendererMode(mode: MpvRendererMode) {
                    PlayerPreferencesManager.setMpvRendererMode(this@UFMPlayerActivity, mode)
                    gestureOverlay?.showStatusPill(getString(PlayerPreferencesManager.getRendererLabelRes(mode)))
                    val track = currentTrackInfo
                    if (activeEngineType == VideoEngineType.MPV_PRO && track != null) {
                        val wasPlaying = activeVideoEngine?.isPlaying() == true
                        val currentPos = (activeVideoEngine?.getCurrentPositionMs() ?: 0L).coerceAtLeast(0L)
                        val currentSpeed = currentEffectiveSpeed()
                        pendingAutoPlayOnTrackStart = wasPlaying
                        activateMpvEngineForTrack(track, overrideStartMs = currentPos, initialSpeed = currentSpeed)
                    }
                }
                override fun onSelectAspectMode(mode: AspectMode) = applyAspectMode(mode)
                override fun onOpenSpeedPicker() = showSpeedSheet()
                override fun onToggleAbLoop() = toggleAbLoop()
                override fun onStepFrameForward() {
                    activeVideoEngine?.stepFrameForward()
                    gestureOverlay?.showStatusPill("+1f")
                }
                override fun onStepFrameBackward() {
                    activeVideoEngine?.stepFrameBackward()
                    gestureOverlay?.showStatusPill("-1f")
                }
                override fun onCaptureScreenshot() = captureVideoScreenshot()
                override fun onOpenDelaySync() = openDelaySyncDialog()
                override fun onOpenChapters() = openChapterPickerDialog()
                override fun onOpenVideoTuning() = openVideoTuningDialog()
                override fun onOpenAudioTuning() = openAudioTuningDialog()
                override fun onOpenShaders() = openShaderManagerDialog()
                override fun onOpenSleepTimer() = openSleepTimerDialog()
                override fun onOpenPlaybackHistory() = openPlaybackHistoryDialog()
                override fun onOpenLayoutCustomizer() = openLayoutCustomizerDialog()
                override fun onOpenMediaInfo() = showVideoInfoDialog()
                override fun onAddExternalSubtitle() {
                    launchExternalTrackPicker(isAudio = false)
                }
                override fun onAddExternalAudio() {
                    launchExternalTrackPicker(isAudio = true)
                }
                override fun onOpenLyrics() {
                    toggleTrackSheet(MODE_LYRICS)
                }
            }
        }
        dialog.show(supportFragmentManager, "PlayerQuickMenu")
    }

    private fun openDelaySyncDialog() {
        DelaySyncDialog().apply {
            initialAudioDelayMs = activeVideoEngine?.getAudioDelayMs() ?: 0L
            initialSubDelayMs = activeVideoEngine?.getSubtitleDelayMs() ?: 0L
            supportsAudioDelay = activeVideoEngine?.supportsAudioDelay == true
            onAudioDelayChanged = { activeVideoEngine?.setAudioDelayMs(it) }
            onSubDelayChanged = { activeVideoEngine?.setSubtitleDelayMs(it) }
        }.show(supportFragmentManager, "DelaySync")
    }

    private fun openChapterPickerDialog() {
        ChapterPickerDialog().apply {
            chapters = mpvChapters
            currentPositionMs = activeVideoEngine?.getCurrentPositionMs() ?: 0L
            onChapterSelected = { ch -> activeVideoEngine?.jumpToChapter(ch.index) }
        }.show(supportFragmentManager, "ChapterPicker")
    }

    private fun openVideoTuningDialog() {
        VideoTuningDialog().apply {
            onPictureChanged = { activeVideoEngine?.applyPictureSettings(it) }
            onHdrModeChanged = { activeVideoEngine?.setHdrToneMapping(it) }
            onDebandChanged = { activeVideoEngine?.setDebandEnabled(it) }
            onQualityProfileChanged = { activeVideoEngine?.setQualityProfile(it) }
            onInterpolationChanged = { activeVideoEngine?.setInterpolationEnabled(it) }
        }.show(supportFragmentManager, "VideoTuning")
    }

    private fun openAudioTuningDialog() {
        AudioTuningDialog().apply {
            onVolumeBoostChanged = { activeVideoEngine?.setVolumeBoostPercent(it) }
            onEqualizerChanged = { enabled, bands -> activeVideoEngine?.applyEqualizer(enabled, bands) }
            onPitchCorrectionChanged = { activeVideoEngine?.setAudioPitchCorrectionEnabled(it) }
        }.show(supportFragmentManager, "AudioTuning")
    }

    private fun openShaderManagerDialog() {
        ShaderManagerDialog().apply {
            onImportShaderRequested = { shaderImportLauncher.launch(arrayOf("*/*")) }
            onShadersUpdated = { paths -> activeVideoEngine?.applyShaders(paths) }
        }.show(supportFragmentManager, "ShaderManager")
    }

    private fun openSleepTimerDialog() {
        SleepTimerDialog().apply {
            currentState = sleepTimerManager?.getState() ?: za.kilowatch.ultimatefilemanager.viewer.tools.SleepTimerState()
            onStartMinutes = { sleepTimerManager?.startMinutes(it) }
            onStartEndOfMedia = { sleepTimerManager?.startEndOfMedia() }
            onExtendMinutes = { sleepTimerManager?.extendMinutes(it) }
            onCancelTimer = { sleepTimerManager?.cancel() }
        }.show(supportFragmentManager, "SleepTimer")
    }

    private fun openPlaybackHistoryDialog() {
        PlaybackHistoryDialog().apply {
            onResumeEntry = { entry ->
                val intent = Intent(this@UFMPlayerActivity, UFMPlayerActivity::class.java).apply {
                    putExtra("initialPath", entry.path)
                    if (entry.shareId != null) {
                        putExtra("shareId", entry.shareId)
                        putExtra(
                            za.kilowatch.ultimatefilemanager.network.NetworkBrowserActivity.EXTRA_REMOTE_PATH,
                            entry.remotePath ?: entry.path
                        )
                    }
                }
                this@UFMPlayerActivity.startActivity(intent)
                this@UFMPlayerActivity.finish()
            }
        }.show(supportFragmentManager, "PlaybackHistory")
    }

    private fun openLayoutCustomizerDialog() {
        val profile = when {
            isTv -> PlayerButtonConfig.PROFILE_TV
            resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE ->
                PlayerButtonConfig.PROFILE_LANDSCAPE
            else -> PlayerButtonConfig.PROFILE_PORTRAIT
        }
        PlayerLayoutCustomizerDialog().apply {
            initialProfile = profile
            onLayoutChanged = { applyConfiguredButtonVisibility() }
        }.show(supportFragmentManager, "PlayerLayoutCustomizer")
    }

    companion object {
        const val MODE_AUDIO = 0
        const val MODE_SUBTITLE = 1
        const val MODE_LYRICS = 2
        val SUBTITLE_EXTENSIONS = setOf("srt", "vtt", "ass", "ssa", "sub")
    }
}

// ═══════════════════════════════════════════════════════════════════════
// Data Classes & Helpers (unchanged from original)
// ═══════════════════════════════════════════════════════════════════════

data class AudioTrackInfo(
    val trackGroup: TrackGroup,
    val trackIndex: Int,
    val language: String,
    val languageCode: String,
    val label: String,
    val isSelected: Boolean
)

data class SubtitleTrackInfo(
    val trackGroup: TrackGroup?,
    val trackIndex: Int,
    val language: String,
    val languageCode: String,
    val label: String,
    val sourceType: String,
    val isExternal: Boolean,
    val isSelected: Boolean,
    val subtitleUri: Uri? = null,
    val subtitleMime: String? = null
)

fun languageCodeToDisplay(code: String): String {
    return when (code) {
        "afr" -> "Afrikaans"
        "ara" -> "Arabic"
        "ben" -> "Bengali"
        "bul" -> "Bulgarian"
        "cat" -> "Catalan"
        "ces" -> "Czech"
        "chi" -> "Chinese"
        "cmn" -> "Chinese (Mandarin)"
        "dan" -> "Danish"
        "deu", "ger" -> "German"
        "ell" -> "Greek"
        "eng" -> "English"
        "epo" -> "Esperanto"
        "est" -> "Estonian"
        "fin" -> "Finnish"
        "fra", "fre" -> "French"
        "gle" -> "Irish"
        "glg" -> "Galician"
        "heb" -> "Hebrew"
        "hin" -> "Hindi"
        "hrv" -> "Croatian"
        "hun" -> "Hungarian"
        "hye" -> "Armenian"
        "ind" -> "Indonesian"
        "isl" -> "Icelandic"
        "ita" -> "Italian"
        "jpn" -> "Japanese"
        "kat" -> "Georgian"
        "kor" -> "Korean"
        "lav" -> "Latvian"
        "lit" -> "Lithuanian"
        "mar" -> "Marathi"
        "mkd" -> "Macedonian"
        "mlt" -> "Maltese"
        "msa" -> "Malay"
        "nld", "dut" -> "Dutch"
        "nno" -> "Norwegian (Nynorsk)"
        "nob" -> "Norwegian (Bokmål)"
        "pol" -> "Polish"
        "por" -> "Portuguese"
        "ron" -> "Romanian"
        "rus" -> "Russian"
        "slk" -> "Slovak"
        "slv" -> "Slovenian"
        "spa" -> "Spanish"
        "srp" -> "Serbian"
        "swe" -> "Swedish"
        "tam" -> "Tamil"
        "tel" -> "Telugu"
        "tha" -> "Thai"
        "tur" -> "Turkish"
        "ukr" -> "Ukrainian"
        "urd" -> "Urdu"
        "vie" -> "Vietnamese"
        "yue" -> "Chinese (Cantonese)"
        "und" -> "Unknown"
        else -> code
    }
}

private fun inferSubtitleLanguage(nameWithoutExt: String, videoBaseName: String): String {
    // Extract a potential ISO 639 language code from the subtitle file name
    // after the video base name. e.g., "movie.ru.srt" -> "rus"
    val suffix = nameWithoutExt.removePrefix(videoBaseName).trimStart('.')
    val langCode = suffix.lowercase().take(3)
    if (langCode.length == 3) return langCode
    val shortCode = suffix.lowercase().take(2)
    // Map 2-letter ISO to 3-letter
    return when (shortCode) {
        "af" -> "afr"; "ar" -> "ara"; "bn" -> "ben"; "bg" -> "bul"
        "ca" -> "cat"; "cs" -> "ces"; "da" -> "dan"; "de" -> "deu"
        "el" -> "ell"; "en" -> "eng"; "eo" -> "epo"; "et" -> "est"
        "fi" -> "fin"; "fr" -> "fra"; "ga" -> "gle"; "gl" -> "glg"
        "he" -> "heb"; "hi" -> "hin"; "hr" -> "hrv"; "hu" -> "hun"
        "hy" -> "hye"; "id" -> "ind"; "is" -> "isl"; "it" -> "ita"
        "ja" -> "jpn"; "ka" -> "kat"; "ko" -> "kor"; "lv" -> "lav"
        "lt" -> "lit"; "mk" -> "mkd"; "ml" -> "mlt"; "mr" -> "mar"
        "ms" -> "msa"; "nl" -> "nld"; "nb" -> "nob"; "nn" -> "nno"
        "pl" -> "pol"; "pt" -> "por"; "ro" -> "ron"; "ru" -> "rus"
        "sk" -> "slk"; "sl" -> "slv"; "sq" -> "sqi"; "sr" -> "srp"
        "sv" -> "swe"; "ta" -> "tam"; "te" -> "tel"; "th" -> "tha"
        "tr" -> "tur"; "uk" -> "ukr"; "ur" -> "urd"; "vi" -> "vie"
        "zh" -> "chi"
        else -> "und"
    }
}

private fun getMimeForSubtitleExtension(ext: String): String {
    return when (ext) {
        "srt" -> "application/x-subrip"
        "vtt" -> "text/vtt"
        "ass", "ssa" -> "text/x-ass"
        "sub" -> "text/x-microdvd"
        else -> "application/x-subrip"
    }
}

// ═══════════════════════════════════════════════════════════════════════
// Custom Media3 DataSource for network file playback (unchanged)
// ═══════════════════════════════════════════════════════════════════════

class UfmMedia3DataSource(
    private val share: NetworkShare,
    private val path: String,
    private val knownSize: Long = -1L
) : DataSource {

    private var randomAccess: IRandomAccessFile? = null
    private var fileLength: Long = 0
    private var bytesRemaining: Long = 0
    private var streamPosition: Long = 0
    private var opened = false
    private var currentUri: Uri? = null

    private val CACHE_SIZE = 8 * 1024 * 1024
    private val cacheBuffer = ByteArray(CACHE_SIZE)
    private var cacheStartPos: Long = -1L
    private var cacheEndPos: Long = -1L

    override fun addTransferListener(transferListener: TransferListener) {}

    /**
     * Open a fresh random-access handle for the given share/path.
     * Used by [open] and by the read-failure retry in [read].
     */
    private fun openHandle(share: NetworkShare, path: String, fallbackSize: Long): IRandomAccessFile? {
        return try {
            val ra = when (share.type) {
                ShareType.SMB -> SmbShareClient.openRandomAccessFile(share, path)
                ShareType.FTP -> FtpShareClient.openRandomAccessFile(share, path)
                ShareType.SFTP, ShareType.SCP -> SshShareClient.openRandomAccessFile(share, path)
                ShareType.NFS -> NfsShareClient.openRandomAccessFile(share, path)
                ShareType.DLNA -> DlnaShareClient.openRandomAccessFile(share, path)
                ShareType.WEBDAV -> WebDavShareClient.openRandomAccessFile(share, path, knownSize)
                ShareType.GOOGLE_DRIVE -> GoogleDriveShareClient.openRandomAccessFile(share, path)
                ShareType.ONEDRIVE -> OnedriveShareClient.openRandomAccessFile(share, path)
                ShareType.DROPBOX -> DropboxShareClient.openRandomAccessFile(share, path)
                ShareType.AWS_S3, ShareType.IDRIVE_E2 -> S3ShareClient.openRandomAccessFile(share, path)
                else -> throw IllegalStateException("Unsupported share type: ${share.type}")
            }
            // If the fresh handle reports a size, trust it; otherwise keep the known size.
            if (ra.size > 0) fileLength = ra.size
            ra
        } catch (e: Exception) {
            GoRoLog.e("UFMPlayer", "openHandle failed for $path", e)
            null
        }
    }

    override fun open(dataSpec: DataSpec): Long {
        currentUri = dataSpec.uri
        try {
            val openedHandle = openHandle(share, path, knownSize)
                ?: throw java.io.IOException("Unable to open network stream for $path")
            randomAccess = openedHandle
            opened = true
            fileLength = if (openedHandle.size > 0) openedHandle.size else knownSize
            streamPosition = dataSpec.position
            val remaining = if (dataSpec.length != -1L) {
                dataSpec.length
            } else {
                if (fileLength != -1L) fileLength - streamPosition else -1L
            }
            bytesRemaining = if (remaining == -1L) 0L else remaining
            cacheStartPos = -1L
            cacheEndPos = -1L
            return remaining
        } catch (e: Exception) {
            GoRoLog.e("UFMPlayer", "UfmMedia3DataSource open failed", e)
            throw (e as? java.io.IOException ?: java.io.IOException(e.message ?: "Failed to open network stream", e))
        }
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        val ra = randomAccess ?: throw java.io.IOException("Network stream handle is closed for $path")
        try {
            // Check if the requested range is in the cache
            val requestEnd = streamPosition + length
            if (streamPosition in cacheStartPos until cacheEndPos) {
                val cacheOffset = (streamPosition - cacheStartPos).toInt()
                val cacheAvailable = (cacheEndPos - streamPosition).toInt()
                val toCopy = minOf(length, cacheAvailable, buffer.size - offset)
                if (toCopy > 0) {
                    System.arraycopy(cacheBuffer, cacheOffset, buffer, offset, toCopy)
                    streamPosition += toCopy
                    bytesRemaining -= toCopy
                    return toCopy
                }
            }

            // Fill cache with a full CACHE_SIZE block (do not throttle to buffer.size)
            val fetchSize = CACHE_SIZE
            val remainingInFile = if (fileLength > 0) (fileLength - streamPosition).coerceAtLeast(0L) else Long.MAX_VALUE
            val actualFetchSize = minOf(fetchSize.toLong(), remainingInFile).coerceAtMost(CACHE_SIZE.toLong()).toInt()
            if (actualFetchSize <= 0) return C.RESULT_END_OF_INPUT

            val read = ra.read(streamPosition, cacheBuffer, actualFetchSize)
            if (read <= 0) return C.RESULT_END_OF_INPUT

            cacheStartPos = streamPosition
            cacheEndPos = streamPosition + read

            val toCopy = minOf(length, read, buffer.size - offset)
            if (toCopy > 0) {
                System.arraycopy(cacheBuffer, 0, buffer, offset, toCopy)
                streamPosition += toCopy
                bytesRemaining -= toCopy
            }
            return toCopy
        } catch (e: Exception) {
            // A read failure (e.g. SMB2 credit exhaustion or a NAS connection reset) must NOT
            // be reported as EOF — that makes ExoPlayer think the file ended and throw
            // "Source error / UnrecognizedInputFormatException". Reopen the handle on a fresh
            // connection (fresh credits) and retry once, exactly like the internal player's
            // resilience model. Only report EOF if the reopen also fails.
            GoRoLog.w("UFMPlayer", "UfmMedia3DataSource read failed at $streamPosition — reopening handle", e)
            try { randomAccess?.close() } catch (_: Exception) {}
            randomAccess = null
            return try {
                val newRa = openHandle(share, path, fileLength) ?: run {
                    GoRoLog.e("UFMPlayer", "UfmMedia3DataSource reopen failed", null)
                    throw java.io.IOException("Failed to reopen network stream at $streamPosition", e)
                }
                randomAccess = newRa
                // Repopulate the cache exactly like the success path so subsequent reads work.
                val retryRemaining = if (fileLength > 0) (fileLength - streamPosition).coerceAtLeast(0L) else Long.MAX_VALUE
                val retryFetchSize = minOf(CACHE_SIZE.toLong(), retryRemaining).coerceAtMost(CACHE_SIZE.toLong()).toInt()
                if (retryFetchSize <= 0) return C.RESULT_END_OF_INPUT
                val n = newRa.read(streamPosition, cacheBuffer, retryFetchSize)
                if (n <= 0) {
                    C.RESULT_END_OF_INPUT
                } else {
                    cacheStartPos = streamPosition
                    cacheEndPos = streamPosition + n
                    val toCopy = minOf(length, n, buffer.size - offset)
                    if (toCopy > 0) {
                        System.arraycopy(cacheBuffer, 0, buffer, offset, toCopy)
                        streamPosition += toCopy
                        bytesRemaining -= toCopy
                    }
                    toCopy
                }
            } catch (e2: Exception) {
                GoRoLog.e("UFMPlayer", "UfmMedia3DataSource reopen+read failed", e2)
                throw (e2 as? java.io.IOException ?: java.io.IOException(e2.message ?: "Network stream read failed", e2))
            }
        }
    }

    override fun getUri(): Uri? = currentUri

    override fun close() {
        opened = false
        try { randomAccess?.close() } catch (_: Exception) {}
        randomAccess = null
        streamPosition = 0
        cacheStartPos = -1L
        cacheEndPos = -1L
    }
}

class CommonMediaDataSource(
    private val randomAccess: IRandomAccessFile
) : MediaDataSource() {

    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
        val safeBuffer = ByteArray(size)
        val read = randomAccess.read(position, safeBuffer, size)
        if (read > 0) {
            System.arraycopy(safeBuffer, 0, buffer, offset, read)
        }
        return read
    }

    override fun getSize(): Long = -1L

    override fun close() = randomAccess.close()
}

// IRandomAccessFile.size() is available via the fileLength property
