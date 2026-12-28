package za.kilowatch.ultimatefilemanager.viewer

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.drawable.Animatable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.GestureDetector
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.PopupMenu
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import za.kilowatch.ultimatefilemanager.UfmApplication
import za.kilowatch.ultimatefilemanager.indexing.IndexingRepository
import za.kilowatch.ultimatefilemanager.recycle.RecycleBinManager
import za.kilowatch.ultimatefilemanager.storage.FileTagsManager
import za.kilowatch.ultimatefilemanager.storage.SortFilterPreferenceManager
import za.kilowatch.ultimatefilemanager.settings.ProtectedFilesManager
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.Util
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import za.kilowatch.ultimatefilemanager.viewer.subtitles.SubtitleStyleApplier
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.ViewPager2
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.asDrawable
import coil3.gif.AnimatedImageDecoder
import coil3.gif.GifDecoder
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.svg.SvgDecoder
import za.kilowatch.ultimatefilemanager.viewer.swipecleaner.SwipeCleanerGuideDialog
import za.kilowatch.ultimatefilemanager.viewer.swipecleaner.SwipeCleanerItem
import za.kilowatch.ultimatefilemanager.viewer.swipecleaner.SwipeCleanerOverlayController
import za.kilowatch.ultimatefilemanager.viewer.swipecleaner.SwipeCleanerPreferences
import za.kilowatch.ultimatefilemanager.viewer.swipecleaner.SwipeCleanerReviewActivity
import za.kilowatch.ultimatefilemanager.viewer.swipecleaner.SwipeCleanerReviewCache
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.network.DlnaShareClient
import za.kilowatch.ultimatefilemanager.network.DropboxShareClient
import za.kilowatch.ultimatefilemanager.network.FtpShareClient
import za.kilowatch.ultimatefilemanager.network.GoogleDriveShareClient

import za.kilowatch.ultimatefilemanager.network.NetworkHttpProxyServer
import za.kilowatch.ultimatefilemanager.network.NetworkShare
import za.kilowatch.ultimatefilemanager.network.NetworkShareRepository
import za.kilowatch.ultimatefilemanager.network.NfsShareClient
import za.kilowatch.ultimatefilemanager.network.OnedriveShareClient
import za.kilowatch.ultimatefilemanager.network.S3ShareClient
import za.kilowatch.ultimatefilemanager.network.ShareType
import za.kilowatch.ultimatefilemanager.network.SmbShareClient
import za.kilowatch.ultimatefilemanager.network.SshShareClient
import za.kilowatch.ultimatefilemanager.network.TvShareClient
import za.kilowatch.ultimatefilemanager.network.WebDavShareClient
import za.kilowatch.ultimatefilemanager.settings.ControlsTimeoutManager
import za.kilowatch.ultimatefilemanager.settings.LocaleHelper
import za.kilowatch.ultimatefilemanager.settings.ThemeHelper
import za.kilowatch.ultimatefilemanager.util.DeviceUtils
import za.kilowatch.ultimatefilemanager.util.NaturalSort
import za.kilowatch.ultimatefilemanager.util.GoRoLog
import java.io.File
import java.io.FileOutputStream

class SlideShowActivity : AppCompatActivity() {

    private lateinit var viewPager: ViewPager2
    private lateinit var toolbar: View
    private val editState = ImageViewerEditState()
    private var lastSelectedPath: String? = null
    private lateinit var controlsLayout: View // Video controls (SeekBar, buttons)
    private var tvImageControlBar: View? = null // TV pan/zoom buttons for images
    private lateinit var txtTitle: TextView
    private lateinit var txtInfo: TextView

    private var playlist: ArrayList<String> = ArrayList()
    private var initialPath: String = ""
    private var shareId: String = ""
    private var shareHost: String = ""
    private var shareName: String = ""
    private var provider: String = ""
    private var remotePathExtra: String = ""
    private var initialFileSize: Long = 0L
    private var sizesMap: HashMap<String, Long> = HashMap()

    private var isTv = false
    private var controlsVisible = true
    private var textStyleBarController: TextStyleBarController? = null
    private var drawStyleBarController: DrawStyleBarController? = null

    // Mobile-only Swipe Cleaner Mode
    private var swipeCleanerController: SwipeCleanerOverlayController? = null
    private var lastBottomSystemInsetPx: Int = 0
    private val isSwipeCleanerActive: Boolean
        get() = !isTv && swipeCleanerController?.isActive() == true

    private val swipeCleanerReviewLauncher = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            val token = result.data?.getStringExtra(SwipeCleanerReviewActivity.EXTRA_SESSION_TOKEN)
                ?: return@registerForActivityResult
            val reviewResult = SwipeCleanerReviewCache.consumeResult(token)
                ?: return@registerForActivityResult

            if (reviewResult.deletedIds.isNotEmpty()) {
                val removedAny = playlist.removeAll { it in reviewResult.deletedIds }
                reviewResult.deletedIds.forEach { sizesMap.remove(it) }
                if (removedAny) {
                    viewPager.adapter?.notifyDataSetChanged()
                }
                if (playlist.isEmpty()) {
                    finish()
                    return@registerForActivityResult
                }
            }

            swipeCleanerController?.applyReviewResult(
                reviewResult.remainingQueuedIds,
                reviewResult.deletedIds
            )
        }
    }

    // Single ExoPlayer instance shared across pages
    private var player: ExoPlayer? = null
    private var activePlayerView: PlayerView? = null

    // Video state tracking
    private lateinit var btnPlayPause: View
    private lateinit var btnNext: View
    private lateinit var btnPrev: View
    private lateinit var btnShuffle: View
    private lateinit var btnRepeat: View
    private lateinit var seekBar: SeekBar
    private lateinit var txtElapsed: TextView
    private lateinit var txtRemaining: TextView

    private var isShuffle = false
    private var isRepeat = false
    private var isTracking = false

    private var isSlideshowPlaying = false
    private var slideshowStep = 4 // step 4 = 2.5s (0.5s + 4 * 0.5s)
    private val slideshowIntervalMs: Long
        get() = ((0.5f + slideshowStep * 0.5f) * 1000).toLong()

    private val slideshowRunnable = object : Runnable {
        override fun run() {
            if (isSlideshowPlaying) {
                navigateNext()
            }
        }
    }

    private var wasSlideshowPlayingBeforeDialog = false
    private var wasVideoPlayingBeforeDialog = false
    private var isInfoDialogShowing = false

    private val destPickerLauncher = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK && result.data != null) {
            ViewerTransferHelper.handlePickerResult(this, result.data!!)
            showTransferDialog(viewPager.currentItem)
        } else {
            resumePlaybackAfterDialog()
        }
    }

    private fun pausePlaybackForDialog() {
        wasSlideshowPlayingBeforeDialog = isSlideshowPlaying
        wasVideoPlayingBeforeDialog = player?.isPlaying == true
        handler.removeCallbacks(slideshowRunnable)
        player?.pause()
    }

    private fun resumePlaybackAfterDialog() {
        if (wasVideoPlayingBeforeDialog) {
            player?.play()
        }
        if (wasSlideshowPlayingBeforeDialog && playlist.isNotEmpty()) {
            handler.removeCallbacks(slideshowRunnable)
            handler.postDelayed(slideshowRunnable, slideshowIntervalMs)
        }
    }

    private fun showTransferDialog(position: Int) {
        if (isTv) return
        val path = playlist.getOrNull(position) ?: return
        val fileName = path.substringAfterLast("/")
        val isNetwork = shareId.isNotEmpty() || shareHost.isNotEmpty()

        pausePlaybackForDialog()

        val srcLocalFile = if (!isNetwork) File(path) else null
        val srcShare = if (isNetwork) {
            NetworkShareRepository.getInstance(this).getById(shareId)
                ?: NetworkShare(
                    id = shareId,
                    host = shareHost,
                    name = shareName,
                    type = try { ShareType.valueOf(provider) } catch (_: Exception) { ShareType.SMB }
                )
        } else null
        val srcNetPath = if (isNetwork) path else null

        ViewerTransferHelper.showTransferDialog(
            activity = this,
            fileName = fileName,
            srcLocalFile = srcLocalFile,
            srcShare = srcShare,
            srcNetPath = srcNetPath,
            onRequestPickDestination = {
                destPickerLauncher.launch(ViewerTransferHelper.createPickerIntent(this))
            },
            onMoveSuccess = {
                onItemDeleted(position)
            },
            onDismissOrCancel = {
                resumePlaybackAfterDialog()
            }
        )
    }

    private val handler = Handler(Looper.getMainLooper())

    private val coilLoaderLazy = lazy {
        ImageLoader.Builder(this)
            .components {
                if (Build.VERSION.SDK_INT >= 28) {
                    add(AnimatedImageDecoder.Factory())
                } else {
                    add(GifDecoder.Factory())
                }
                add(AnimatedPngDecoder.Factory())
                add(AvifDecoder.Factory())
                add(JxlDecoder.Factory())
                add(DngDecoder.Factory())
                add(SvgDecoder.Factory())
                add(SvgzDecoder.Factory())
            }
            .build()
    }

    private val coilLoader by coilLoaderLazy

    private val hideControlsRunnable = Runnable {
        hideControls()
    }
    private var tvViewMode = TvImageKeyPolicy.TvViewMode.NORMAL
    private var txtTvZoomHint: TextView? = null
    private val hideZoomHintRunnable = Runnable {
        txtTvZoomHint?.visibility = View.GONE
    }

    private val playerListener = object : Player.Listener {
        override fun onPlaybackStateChanged(state: Int) {
            updatePlayPauseIcon()
            if (state == Player.STATE_ENDED) {
                if (isRepeat) {
                    player?.seekTo(0)
                    player?.play()
                } else {
                    navigateNext()
                }
            }
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            updatePlayPauseIcon()
            if (isPlaying) {
                window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                resetHideTimer()
            } else {
                window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                handler.removeCallbacks(hideControlsRunnable)
            }
        }

        override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
            GoRoLog.e("SlideShowPlayer", "Playback error: ${error.message}", error)
            Toast.makeText(this@SlideShowActivity, "Playback error: ${error.localizedMessage}", Toast.LENGTH_LONG).show()
            if (isSlideshowPlaying) {
                handler.postDelayed({ navigateNext() }, 2000)
            }
        }
    }

    private val progressUpdater = object : Runnable {
        override fun run() {
            player?.let { p ->
                if (!isTracking && p.isPlaying && (!isTv || !seekBar.isFocused)) {
                    val pos = p.currentPosition.toInt()
                    val dur = p.duration
                    if (dur > 0L) {
                        seekBar.max = dur.toInt()
                        seekBar.progress = pos
                        updateTimeLabels(pos, dur.toInt())
                    }
                }
            }
            if (!isFinishing && !isDestroyed) {
                handler.postDelayed(this, 1000)
            }
        }
    }

    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(LocaleHelper.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeHelper.applyTheme(this)
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        
        // Edge-to-edge
        WindowCompat.setDecorFitsSystemWindows(window, false)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isNavigationBarContrastEnforced = false
            window.isStatusBarContrastEnforced = false
        }
        window.statusBarColor = android.graphics.Color.TRANSPARENT
        window.navigationBarColor = android.graphics.Color.TRANSPARENT

        // Keep screen awake during slideshow
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        isTv = DeviceUtils.isTvDevice(this)
        setContentView(
            if (isTv) R.layout.activity_slideshow_tv
            else R.layout.activity_slideshow
        )

        // Start with controls hidden on TV so D-pad navigation works immediately
        controlsVisible = !isTv

        // Window insets
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main)) { v, insets ->
            val sb = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            val hPad = (16 * resources.displayMetrics.density).toInt()
            findViewById<View>(R.id.toolbar)?.setPadding(sb.left + hPad, sb.top, sb.right + hPad, 0)
            val viewPager = findViewById<ViewPager2>(R.id.viewPager)
            if (viewPager != null) {
                val recyclerView = viewPager.getChildAt(0) as? RecyclerView
                if (recyclerView != null) {
                    recyclerView.setPadding(0, 0, 0, 0)
                    recyclerView.clipToPadding = false
                } else {
                    viewPager.setPadding(0, 0, 0, 0)
                }
            }
            val controlsLayout = findViewById<View>(R.id.controlsLayout)
            if (controlsLayout != null) {
                val basePaddingBottom = (24 * resources.displayMetrics.density).toInt()
                controlsLayout.setPadding(
                    sb.left + (24 * resources.displayMetrics.density).toInt(),
                    controlsLayout.paddingTop,
                    sb.right + (24 * resources.displayMetrics.density).toInt(),
                    basePaddingBottom + sb.bottom
                )
            }
            val layoutPhotoActions = findViewById<View>(R.id.layoutPhotoActions)
            if (layoutPhotoActions != null) {
                val basePaddingBottom = (12 * resources.displayMetrics.density).toInt()
                layoutPhotoActions.setPadding(
                    sb.left + (16 * resources.displayMetrics.density).toInt(),
                    layoutPhotoActions.paddingTop,
                    sb.right + (16 * resources.displayMetrics.density).toInt(),
                    basePaddingBottom + sb.bottom
                )
            }
            lastBottomSystemInsetPx = sb.bottom
            swipeCleanerController?.applyBottomInsets(sb.bottom)
            WindowInsetsCompat.CONSUMED
        }

        // Parse Intents
        shareId = intent.getStringExtra("shareId") ?: ""
        shareHost = intent.getStringExtra("shareHost") ?: ""
        shareName = intent.getStringExtra("shareName") ?: ""
        provider = intent.getStringExtra("provider") ?: ""
        initialFileSize = intent.getLongExtra("initialSize", 0L)
        remotePathExtra = intent.getStringExtra(za.kilowatch.ultimatefilemanager.network.NetworkBrowserActivity.EXTRA_REMOTE_PATH) ?: ""
        initialPath = intent.getStringExtra("initialPath") ?: ""
        val cacheKey = intent.getStringExtra("playlistCacheKey") ?: ""
        val cachedSizes = PlaylistCache.getSizes(cacheKey)
        sizesMap = when {
            cachedSizes != null -> HashMap(cachedSizes)
            intent.hasExtra("sizesMap") -> {
                try {
                    @Suppress("UNCHECKED_CAST", "DEPRECATION")
                    (intent.getSerializableExtra("sizesMap") as? HashMap<String, Long>) ?: HashMap()
                } catch (_: Exception) {
                    HashMap()
                }
            }
            else -> HashMap()
        }
        
        // Prefer cache to avoid TransactionTooLargeException for large folders
        val cachedPlaylist = PlaylistCache.take(cacheKey)

        playlist = when {
            cachedPlaylist != null -> ArrayList(cachedPlaylist)
            // Legacy path: small playlists still passed directly (e.g. from TwinWindow / network browser)
            intent.hasExtra("playlist") -> intent.getStringArrayListExtra("playlist") ?: ArrayList()
            else -> ArrayList()
        }

        // Fallback: populate with initial item without blocking the main looper on filesystem scans
        if (playlist.isEmpty() && initialPath.isNotEmpty()) {
            playlist.add(initialPath)
        }

        initViews()
        setupViewPager()
        setupControls()

        // Jump to initial item
        val startIndex = playlist.indexOf(initialPath).coerceAtLeast(0)
        viewPager.setCurrentItem(startIndex, false)
        updatePageState(startIndex)
        if (savedInstanceState?.getBoolean(KEY_IS_EDIT_MODE, false) == true) {
            val path = playlist.getOrNull(startIndex) ?: ""
            val ext = path.substringAfterLast('.', "").lowercase()
            val isImage = ext in FileViewerRouter.IMAGE_EXTENSIONS
            val isGif = ext == "gif"
            editState.restore(savedEditMode = true, isImage = isImage, isGif = isGif)
            applyEditControlsVisibility(isImage = isImage, isGif = isGif)
            if (isTv && editState.isEditMode && !controlsVisible) {
                showControls()
            }
        }

        // Asynchronously discover sibling images/videos on background IO if started from a single file
        if (playlist.size <= 1 && initialPath.isNotEmpty()) {
            discoverSiblingMedia(initialPath)
        }

        // Mobile-only Swipe Cleaner Mode initialization
        if (!isTv) {
            if (SwipeCleanerPreferences.isSlideshowEnabled(this)) {
                if (isSwipeCleanerEligible()) {
                    enterSwipeCleanerMode(fromStartup = true)
                    Toast.makeText(this, R.string.swipe_cleaner_opened_active_toast, Toast.LENGTH_LONG).show()
                } else {
                    updateModeBadgeUi(active = false)
                    Toast.makeText(this, R.string.swipe_cleaner_ineligible_toast, Toast.LENGTH_SHORT).show()
                }
            } else {
                updateModeBadgeUi(active = false)
            }
        }

        // Show controls briefly on open, then auto-hide into clean full-screen mode (TV + Mobile)
        showControls()

    }

    private fun initViews() {
        viewPager = findViewById(R.id.viewPager)
        toolbar = findViewById(R.id.toolbar) ?: findViewById(R.id.layoutTvHeader)
        controlsLayout = findViewById(R.id.controlsLayout)
        tvImageControlBar = findViewById(R.id.tvImageControlBar)
        txtTitle = findViewById(R.id.txtTitle)
        txtInfo = findViewById(R.id.txtInfo)

        findViewById<View>(R.id.btnBack)?.setOnClickListener { handleBackRequest() }

        // Setup image edit actions
        findViewById<View>(R.id.btnRotateLeft)?.setOnClickListener { rotateImage(-90f) }
        findViewById<View>(R.id.btnRotateRight)?.setOnClickListener { rotateImage(90f) }
        findViewById<View>(R.id.btnEditMode)?.setOnClickListener { toggleEditMode() }
        findViewById<View>(R.id.btnExitEditMode)?.setOnClickListener { handleBackRequest() }
        findViewById<View>(R.id.btnDrawToggle)?.setOnClickListener { toggleDrawMode() }
        findViewById<View>(R.id.btnCropToggle)?.setOnClickListener { toggleCropMode() }
        findViewById<View>(R.id.btnTextToggle)?.setOnClickListener { toggleTextMode() }
        findViewById<View>(R.id.btnImageSave)?.setOnClickListener { saveImage() }
        findViewById<View>(R.id.btnEditToolUndo)?.setOnClickListener { handleUndoAction() }
        findViewById<View>(R.id.btnEditToolCancel)?.setOnClickListener { handleBackRequest() }
        findViewById<View>(R.id.btnEditToolDone)?.setOnClickListener { commitActiveToolSession() }

        findViewById<View>(R.id.layoutDrawStyleBar)?.let { bar ->
            drawStyleBarController = DrawStyleBarController(
                activity = this,
                rootBar = bar,
                getActiveOverlay = { (getActiveViewHolder() as? SlideShowAdapter.ImageViewHolder)?.drawingOverlay }
            )
        }

        findViewById<View>(R.id.layoutTextStyleBar)?.let { bar ->
            textStyleBarController = TextStyleBarController(
                activity = this,
                rootBar = bar,
                getActiveOverlay = { (getActiveViewHolder() as? SlideShowAdapter.ImageViewHolder)?.drawingOverlay }
            )
        }

        onBackPressedDispatcher.addCallback(this, object : androidx.activity.OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (editState.isEditMode) {
                    handleBackRequest()
                } else if (isTv && (isCurrentImage() || getActiveZoomListener() != null || tvViewMode != TvImageKeyPolicy.TvViewMode.NORMAL)) {
                    when (TvImageKeyPolicy.resolveBackAction(tvViewMode, controlsVisible, isEditMode = false)) {
                        TvImageKeyPolicy.TvKeyAction.HIDE_CONTROLS -> hideControls()
                        TvImageKeyPolicy.TvKeyAction.ENTER_ZOOM_MODE -> {
                            tvViewMode = TvImageKeyPolicy.TvViewMode.ZOOM
                            showZoomHint(R.string.tv_zoom_mode_hint)
                        }
                        TvImageKeyPolicy.TvKeyAction.RESET_AND_EXIT_ZOOM -> {
                            getActiveZoomListener()?.reset()
                            tvViewMode = TvImageKeyPolicy.TvViewMode.NORMAL
                            hideZoomHint()
                        }
                        else -> handleBackRequest()
                    }
                } else if (isTv && controlsVisible) {
                    hideControls()
                } else {
                    handleBackRequest()
                }
            }
        })

        // Delete and Rename actions
        findViewById<View>(R.id.btnRename)?.setOnClickListener { showRenameDialog() }
        findViewById<View>(R.id.btnDelete)?.setOnClickListener { showDeleteConfirmation() }
        findViewById<View>(R.id.btnRenameTv)?.setOnClickListener { showRenameDialog() }
        findViewById<View>(R.id.btnDeleteTv)?.setOnClickListener { showDeleteConfirmation() }

        // Image info
        findViewById<View>(R.id.btnInfo)?.setOnClickListener { showCurrentItemInfo() }

        // Swipe Cleaner Mode header controls (Mobile only)
        findViewById<View>(R.id.btnDisableSwipeCleaner)?.setOnClickListener { requestDisableSwipeCleanerMode() }
        findViewById<View>(R.id.btnSwipeCleanerGuide)?.setOnClickListener { showSwipeCleanerGuide() }

        // More options menu (3 dots)
        findViewById<View>(R.id.btnMore)?.setOnClickListener { showOverflowMenu(it) }

        // PDF dialog
        findViewById<View>(R.id.btnConvertToPdf)?.setOnClickListener { showConvertToPdfDialog() }

        setupSlideshowControls()

        if (isTv) {
            setupTvImageActions()
        }
    }

    private fun setupSlideshowControls() {
        val txtIntervalTv = findViewById<TextView>(R.id.txtSlideshowIntervalTv)
        val btnPlayPauseTv = findViewById<View>(R.id.btnSlideshowPlayPauseTv)
        val imgPlayPauseTv = findViewById<ImageView>(R.id.imgSlideshowPlayPauseTv)
        val btnDecTv = findViewById<View>(R.id.btnSlideshowDecTv)
        val btnIncTv = findViewById<View>(R.id.btnSlideshowIncTv)
        val btnSlideshowPlayPause = findViewById<View>(R.id.btnSlideshowPlayPause)
        val imgSlideshowPlayPause = findViewById<ImageView>(R.id.imgSlideshowPlayPause)

        fun updateIntervalDisplay() {
            val sec = 0.5f + slideshowStep * 0.5f
            val text = String.format(java.util.Locale.US, "%.1fs", sec)
            txtIntervalTv?.text = text
            if (isSlideshowPlaying && isCurrentImage()) {
                handler.removeCallbacks(slideshowRunnable)
                handler.postDelayed(slideshowRunnable, slideshowIntervalMs)
            }
        }

        fun toggleSlideshowPlayPause() {
            isSlideshowPlaying = !isSlideshowPlaying
            val iconRes = if (isSlideshowPlaying) R.drawable.ic_pause else R.drawable.ic_play
            imgSlideshowPlayPause?.setImageResource(iconRes)
            imgPlayPauseTv?.setImageResource(iconRes)
            handler.removeCallbacks(slideshowRunnable)
            if (isSlideshowPlaying) {
                if (isCurrentImage()) {
                    handler.postDelayed(slideshowRunnable, slideshowIntervalMs)
                } else if (isCurrentItemVideo()) {
                    player?.let { p ->
                        if (!p.isPlaying) p.play()
                    }
                }
                if (!editState.isEditMode) {
                    hideControls()
                }
            }
        }

        updateIntervalDisplay()

        btnSlideshowPlayPause?.setOnClickListener { toggleSlideshowPlayPause() }
        btnPlayPauseTv?.setOnClickListener { toggleSlideshowPlayPause() }

        btnDecTv?.setOnClickListener {
            slideshowStep = (slideshowStep - 1).coerceAtLeast(0)
            updateIntervalDisplay()
        }
        btnIncTv?.setOnClickListener {
            slideshowStep = (slideshowStep + 1).coerceAtMost(9)
            updateIntervalDisplay()
        }
    }

    private fun setupViewPager() {
        val adapter = SlideShowAdapter(
            context = this,
            scope = lifecycleScope,
            playlist = playlist,
            shareId = shareId,
            shareHost = shareHost,
            shareName = shareName,
            provider = provider,
            remotePath = remotePathExtra,
            coilLoader = coilLoader,
            viewPager = viewPager,
            onItemClick = { toggleControls() },
            onItemLongClick = { position -> showTransferDialog(position) }
        )
        viewPager.adapter = adapter
        viewPager.registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
            override fun onPageSelected(position: Int) {
                if (!isSwipeCleanerActive) {
                    updatePageState(position)
                }
            }
        })
    }

    private fun setupControls() {
        btnPlayPause = findViewById(R.id.btnPlayPause)
        btnNext = findViewById(R.id.btnNext)
        btnPrev = findViewById(R.id.btnPrev)
        btnShuffle = findViewById(R.id.btnShuffle)
        btnRepeat = findViewById(R.id.btnRepeat)
        seekBar = findViewById(R.id.seekBar)
        txtElapsed = findViewById(R.id.txtElapsed)
        txtRemaining = findViewById(R.id.txtRemaining)

        updateAlpha(btnShuffle, isShuffle)
        updateAlpha(btnRepeat, isRepeat)

        seekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) {
                    val duration = player?.duration ?: 0L
                    updateTimeLabels(progress, if (duration > 0) duration.toInt() else 0)
                }
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {
                isTracking = true
            }
            override fun onStopTrackingTouch(sb: SeekBar?) {
                isTracking = false
                player?.seekTo(sb?.progress?.toLong() ?: 0L)
                resetHideTimer()
            }
        })

        btnPlayPause.setOnClickListener {
            resetHideTimer()
            player?.let { p ->
                if (p.isPlaying) p.pause() else {
                    p.play()
                    handler.post(progressUpdater)
                }
            }
        }
        btnNext.setOnClickListener { resetHideTimer(); navigateNext() }
        btnPrev.setOnClickListener { resetHideTimer(); navigatePrev() }
        btnShuffle.setOnClickListener {
            resetHideTimer()
            isShuffle = !isShuffle
            updateAlpha(btnShuffle, isShuffle)
        }
        btnRepeat.setOnClickListener {
            resetHideTimer()
            isRepeat = !isRepeat
            updateAlpha(btnRepeat, isRepeat)
        }

        if (isTv) {
            btnPlayPause.isFocusable = true
            btnNext.isFocusable = true
            btnPrev.isFocusable = true
            btnShuffle.isFocusable = true
            btnRepeat.isFocusable = true
            seekBar.isFocusable = true
        }
    }

    private fun setupTvImageActions() {
        val panStep = 80f
        val zoomIn = 1.2f
        val zoomOut = 1f / zoomIn

        val iconTint = ContextCompat.getColor(this, R.color.tv_icon_tint)
        val blackIcon = za.kilowatch.ultimatefilemanager.settings.ColorblindPalette.focusFillText(this)

        fun wire(btnId: Int, action: () -> Unit) {
            val container = findViewById<ViewGroup>(btnId) ?: return
            val icon = container.getChildAt(0) as? ImageView
            container.setOnClickListener { action() }
            container.setOnFocusChangeListener { _, hasFocus ->
                icon?.setColorFilter(if (hasFocus) blackIcon else iconTint)
            }
        }

        txtTvZoomHint = findViewById(R.id.txtTvZoomHint)
        viewPager.isFocusable = false
        viewPager.isFocusableInTouchMode = false
        (viewPager.getChildAt(0) as? RecyclerView)?.apply {
            isFocusable = false
            isFocusableInTouchMode = false
        }

        wire(R.id.btnZoomIn) {
            val controller = getActiveZoomListener()
            hideControls(immediate = true)
            tvViewMode = TvImageKeyPolicy.TvViewMode.ZOOM
            if (controller != null && !controller.isZoomedIn) {
                controller.zoomBy(zoomIn)
            }
            showZoomHint(R.string.tv_zoom_mode_hint)
        }
        wire(R.id.btnRotateLeft) { rotateImage(-90f) }
        wire(R.id.btnRotateRight) { rotateImage(90f) }
        wire(R.id.btnFitReset) {
            getActiveZoomListener()?.reset()
            tvViewMode = TvImageKeyPolicy.TvViewMode.NORMAL
            hideZoomHint()
            viewPager.isUserInputEnabled = !hasActiveUnsavedEdits()
        }
        wire(R.id.btnEditModeTv) { toggleEditMode() }
        wire(R.id.btnExitEditModeTv) { handleBackRequest() }
        wire(R.id.btnDrawToggleTv) { toggleDrawMode() }
        wire(R.id.btnCropToggleTv) { toggleCropMode() }
        wire(R.id.btnTextToggleTv) { toggleTextMode() }
        wire(R.id.btnImageSaveTv) { saveImage() }
        wire(R.id.btnEditToolUndoTv) { handleUndoAction() }
        wire(R.id.btnEditToolCancelTv) { handleBackRequest() }
        wire(R.id.btnEditToolDoneTv) { commitActiveToolSession() }
        wire(R.id.btnRename) { showRenameDialog() }
        wire(R.id.btnDelete) { showDeleteConfirmation() }

        // Header buttons TV focus states
        fun wireHeaderButton(btnId: Int) {
            val btn = findViewById<ImageView>(btnId) ?: return
            btn.setOnFocusChangeListener { _, hasFocus ->
                btn.setColorFilter(if (hasFocus) blackIcon else iconTint)
            }
        }
        wireHeaderButton(R.id.btnBack)
        wireHeaderButton(R.id.btnConvertToPdf)
        wireHeaderButton(R.id.btnRenameTv)
        wireHeaderButton(R.id.btnDeleteTv)
        wireHeaderButton(R.id.btnInfo)
        wireHeaderButton(R.id.btnMore)
    }

    private fun getActiveViewHolder(): RecyclerView.ViewHolder? {
        val recyclerView = viewPager.getChildAt(0) as? RecyclerView ?: return null
        return recyclerView.findViewHolderForAdapterPosition(viewPager.currentItem)
    }

    private fun getActiveZoomListener(): ImageZoomGestureController? {
        val holder = getActiveViewHolder() as? SlideShowAdapter.ImageViewHolder
        return holder?.zoomTouchListener
    }

    private fun updatePageState(position: Int) {
        val path = playlist.getOrNull(position) ?: return
        val fileName = path.substringAfterLast("/")
        txtTitle.text = fileName

        val ext = path.substringAfterLast('.', "").lowercase()
        val isVideo = ext in FileViewerRouter.VIDEO_EXTENSIONS
        val isImage = ext in FileViewerRouter.IMAGE_EXTENSIONS
        val isGif = ext == "gif"
        val isNewPage = lastSelectedPath != null && lastSelectedPath != path
        lastSelectedPath = path
        if (isNewPage) {
            editState.onPageChanged()
            drawStyleBarController?.hide()
            textStyleBarController?.hide()
            viewPager.isUserInputEnabled = true
        }

        // Stop video playback on swipe
        resetPlayer()
        if (isTv) {
            tvViewMode = TvImageKeyPolicy.TvViewMode.NORMAL
            hideZoomHint()
            getActiveZoomListener()?.reset()
        }
        handler.removeCallbacks(slideshowRunnable)
        if (isSlideshowPlaying && isImage) {
            handler.postDelayed(slideshowRunnable, slideshowIntervalMs)
        }

        val layoutPhotoActions = findViewById<View>(R.id.layoutPhotoActions)
        if (isTv) {
            findViewById<View>(R.id.btnConvertToPdf)?.visibility = if (isImage && !isGif) View.VISIBLE else View.GONE
            findViewById<View>(R.id.btnRenameTv)?.visibility = if (isImage) View.VISIBLE else View.GONE
            findViewById<View>(R.id.btnDeleteTv)?.visibility = View.VISIBLE
            tvImageControlBar?.visibility = if (isImage && controlsVisible) View.VISIBLE else View.GONE
            controlsLayout.visibility = if (isVideo && controlsVisible) View.VISIBLE else View.GONE
            layoutPhotoActions?.visibility = View.GONE
        } else {
            controlsLayout.visibility = if (isVideo && controlsVisible) View.VISIBLE else View.GONE
            layoutPhotoActions?.visibility = if (isImage && controlsVisible) View.VISIBLE else View.GONE
            tvImageControlBar?.visibility = View.GONE

            // Hide rotate for GIF files on mobile
            findViewById<View>(R.id.btnRotateLeft)?.visibility = if (!isGif) View.VISIBLE else View.GONE
            findViewById<View>(R.id.btnRotateRight)?.visibility = if (!isGif) View.VISIBLE else View.GONE
        }
        applyEditControlsVisibility(isImage = isImage, isGif = isGif)

        if (isImage) {
            txtInfo.visibility = View.GONE
            // Read local dimensions/sizes if available to update info text.
            // File.exists()/length() are native access()/stat() syscalls that can
            // block for >5s on slow TV storage (e.g. USB/NFS), and updatePageState()
            // runs synchronously inside ViewPager2.setCurrentItem() from onKeyDown —
            // so the filesystem stat is done off the main thread.
            val localFile = File(path)
            val isLocalImage = shareId.isEmpty()
            lifecycleScope.launch(Dispatchers.IO) {
                val size = if (isLocalImage && localFile.exists()) {
                    localFile.length()
                } else if (sizesMap.containsKey(path)) {
                    sizesMap[path]
                } else {
                    null
                }
                withContext(Dispatchers.Main) {
                    // Only apply if this page is still the one being shown (the user
                    // may have navigated on while the stat was in flight).
                    if (size != null && viewPager.currentItem == position) {
                        txtInfo.text = formatFileSize(size)
                        txtInfo.visibility = View.VISIBLE
                    }
                }
            }
        }

        if (isVideo) {
            setupAndPlayVideo(path)
        }
    }

    private fun setupAndPlayVideo(path: String) {
        val holder = getActiveViewHolder() as? SlideShowAdapter.VideoViewHolder ?: return
        activePlayerView = holder.playerView

        val isLocal = shareId.isEmpty() && shareHost.isEmpty()
        val context = this

        if (!isLocal) holder.progressBar.visibility = View.VISIBLE

        Thread {
            try {
                val extractorsFactory = za.kilowatch.ultimatefilemanager.media.UfmExtractorsFactory()
                val mediaSource = if (isLocal) {
                    val isSaf = za.kilowatch.ultimatefilemanager.storage.SafTreeManager.isSafPath(path) ||
                                za.kilowatch.ultimatefilemanager.storage.SafTreeManager.hasTreePermissionForPath(context, path)
                    val docUri = if (isSaf) za.kilowatch.ultimatefilemanager.storage.SafTreeManager.getDocumentUriForPath(context, path) ?: Uri.parse(path) else Uri.fromFile(File(path))
                    val dataSourceFactory = DefaultDataSource.Factory(context)
                    DefaultMediaSourceFactory(dataSourceFactory, extractorsFactory)
                        .createMediaSource(MediaItem.fromUri(docUri))
                } else {
                    var share = NetworkShareRepository.getInstance(context).getById(shareId)
                        ?: za.kilowatch.ultimatefilemanager.network.OnlineStorageRepository.getInstance(context).getById(shareId)?.toNetworkShare()
                        ?: NetworkShare(
                            id = shareId,
                            host = shareHost,
                            name = shareName,
                            type = ShareType.valueOf(provider),
                            allowInsecureTls = intent.getBooleanExtra("allowInsecureTls", false)
                        )
                    // Server-mode SMB: override remotePath from intent extra
                    if (share.isServerMode && remotePathExtra.isNotEmpty()) {
                        share = share.copy(remotePath = remotePathExtra)
                    }

                    if (provider == "GOOGLE_DRIVE" || provider == "ONEDRIVE") {
                        val (url, token) = if (provider == "GOOGLE_DRIVE") {
                            GoogleDriveShareClient.getStreamingUrlAndTokenSync(share, path)
                        } else {
                            OnedriveShareClient.getStreamingUrlAndTokenSync(share, path)
                        }
                        val dataSourceFactory = DefaultHttpDataSource.Factory()
                            .setAllowCrossProtocolRedirects(true)
                            .setConnectTimeoutMs(30000)
                            .setReadTimeoutMs(30000)
                            .setDefaultRequestProperties(
                                if (token.isNotEmpty()) mapOf("Authorization" to "Bearer $token") else emptyMap()
                            )
                            .setUserAgent(Util.getUserAgent(context, "UFM"))
                        DefaultMediaSourceFactory(dataSourceFactory, extractorsFactory).createMediaSource(MediaItem.fromUri(Uri.parse(url)))
                    } else if (provider == "NFS") {
                        val ext = path.substringAfterLast('.').lowercase()
                        val mime = za.kilowatch.ultimatefilemanager.util.MimeTypeHelper.getOrFallback(ext)
                        val fileSize = sizesMap[path] ?: 0L
                        val proxyUrl = NetworkHttpProxyServer.register(share, path, mime, fileSize)
                        val dataSourceFactory = DefaultHttpDataSource.Factory()
                            .setAllowCrossProtocolRedirects(true)
                            .setConnectTimeoutMs(30000)
                            .setReadTimeoutMs(30000)
                            .setUserAgent(Util.getUserAgent(context, "UFM"))
                        DefaultMediaSourceFactory(dataSourceFactory, extractorsFactory).createMediaSource(MediaItem.fromUri(Uri.parse(proxyUrl)))
                    } else {
                        val dataSourceFactory = DataSource.Factory { UfmMedia3DataSource(share, path) }
                        DefaultMediaSourceFactory(dataSourceFactory, extractorsFactory).createMediaSource(MediaItem.fromUri(Uri.parse("ufm://${path.replace(" ", "%20")}")))
                    }
                }

                runOnUiThread {
                    if (isDestroyed || isFinishing) return@runOnUiThread
                    val newPlayer = ExoPlayer.Builder(context).build()
                    player = newPlayer
                    holder.playerView.player = newPlayer
                    SubtitleStyleApplier.apply(holder.playerView, context)
                    newPlayer.setMediaSource(mediaSource)
                    newPlayer.prepare()
                    newPlayer.addListener(playerListener)
                    newPlayer.playWhenReady = true
                    newPlayer.play()
                    if (!isLocal) holder.progressBar.visibility = View.GONE
                    handler.post(progressUpdater)
                    resetHideTimer()
                }
            } catch (e: Exception) {
                GoRoLog.e("SlideShow", "ExoPlayer setup failed", e)
                runOnUiThread { holder.progressBar.visibility = View.GONE }
            }
        }.start()
    }

    private fun resetPlayer() {
        handler.removeCallbacks(progressUpdater)
        handler.removeCallbacks(hideControlsRunnable)
        player?.let {
            it.stop()
            it.release()
        }
        player = null
        activePlayerView?.player = null
        activePlayerView = null
        seekBar.progress = 0
        updatePlayPauseIcon()
    }

    private fun hasActiveUnsavedEdits(): Boolean {
        val holder = getActiveViewHolder() as? SlideShowAdapter.ImageViewHolder ?: return false
        return holder.drawingOverlay.hasUnsavedEdits() || (holder.zoomTouchListener?.rotationDegrees ?: 0f) != 0f
    }

    private fun clearActiveImageEdits() {
        val holder = getActiveViewHolder() as? SlideShowAdapter.ImageViewHolder ?: return
        holder.drawingOverlay.clearDrawing()
        holder.drawingOverlay.isDrawingMode = false
        holder.drawingOverlay.isCropMode = false
        holder.drawingOverlay.isTextMode = false
        holder.drawingOverlay.visibility = View.GONE
        holder.zoomTouchListener?.reset()
        editState.clearCommittedOps()
        drawStyleBarController?.hide()
        textStyleBarController?.hide()
        syncSlideShowToolButtonStates(
            holder.drawingOverlay,
            findViewById(if (isTv) R.id.btnDrawToggleTv else R.id.btnDrawToggle),
            findViewById(if (isTv) R.id.btnCropToggleTv else R.id.btnCropToggle),
            findViewById(if (isTv) R.id.btnTextToggleTv else R.id.btnTextToggle)
        )
        viewPager.isUserInputEnabled = true
        updateSaveAndUndoIndicators()
    }

    private fun navigateNext() {
        if (playlist.isEmpty()) return
        if (editState.activeTool != ImageViewerEditState.EditToolMode.NONE) {
            handleBackRequest()
            return
        }
        if (hasActiveUnsavedEdits()) {
            ImageSaveDialog.showUnsavedChangesDialog(
                activity = this,
                onSave = { saveImage() },
                onDiscard = { clearActiveImageEdits(); navigateNext() }
            )
            return
        }
        if (isShuffle) {
            val next = (0 until playlist.size).random()
            viewPager.currentItem = next
        } else {
            val current = viewPager.currentItem
            if (current < playlist.size - 1) {
                viewPager.currentItem = current + 1
            } else {
                viewPager.currentItem = 0 // Wrap around
            }
        }
    }

    private fun navigatePrev() {
        if (playlist.isEmpty()) return
        if (editState.activeTool != ImageViewerEditState.EditToolMode.NONE) {
            handleBackRequest()
            return
        }
        if (hasActiveUnsavedEdits()) {
            ImageSaveDialog.showUnsavedChangesDialog(
                activity = this,
                onSave = { saveImage() },
                onDiscard = { clearActiveImageEdits(); navigatePrev() }
            )
            return
        }
        if (isShuffle) {
            val prev = (0 until playlist.size).random()
            viewPager.currentItem = prev
        } else {
            val current = viewPager.currentItem
            if (current > 0) {
                viewPager.currentItem = current - 1
            } else {
                viewPager.currentItem = playlist.size - 1 // Wrap around
            }
        }
    }

    private fun rotateImage(delta: Float, recordOp: Boolean = true) {
        val holder = getActiveViewHolder() as? SlideShowAdapter.ImageViewHolder
        getActiveZoomListener()?.rotateBy(delta)
        holder?.drawingOverlay?.rotateAllLayers(delta)
        if (recordOp && editState.isEditMode && editState.activeTool == ImageViewerEditState.EditToolMode.NONE) {
            editState.pushCommittedOp(CommittedEditOp.RotateOp(delta))
        }
        holder?.drawingOverlay?.let { updateDrawingOverlayState(it) }
            ?: run { viewPager.isUserInputEnabled = !hasActiveUnsavedEdits() }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(KEY_IS_EDIT_MODE, editState.isEditMode)
    }

    private fun currentImageFlags(): Pair<Boolean, Boolean> {
        val path = playlist.getOrNull(viewPager.currentItem) ?: return false to false
        val ext = path.substringAfterLast('.', "").lowercase()
        return (ext in FileViewerRouter.IMAGE_EXTENSIONS) to (ext == "gif")
    }

    private fun hasUncommittedToolChanges(): Boolean {
        val overlay = (getActiveViewHolder() as? SlideShowAdapter.ImageViewHolder)?.drawingOverlay ?: return false
        return when (editState.activeTool) {
            ImageViewerEditState.EditToolMode.DRAW -> overlay.hasUncommittedDrawChanges()
            ImageViewerEditState.EditToolMode.CROP -> overlay.hasUncommittedCropChanges()
            ImageViewerEditState.EditToolMode.TEXT -> overlay.hasUncommittedTextChanges()
            ImageViewerEditState.EditToolMode.NONE -> false
        }
    }

    private fun toggleEditMode() {
        val (isImage, isGif) = currentImageFlags()
        if (!editState.isEditMode) {
            if (editState.enterEditMode(isImage = isImage, isGif = isGif)) {
                if (isSlideshowPlaying) {
                    isSlideshowPlaying = false
                    handler.removeCallbacks(slideshowRunnable)
                    findViewById<ImageView>(R.id.imgSlideshowPlayPause)?.setImageResource(R.drawable.ic_play)
                    findViewById<ImageView>(R.id.imgSlideshowPlayPauseTv)?.setImageResource(R.drawable.ic_play)
                }
                applyEditControlsVisibility(isImage = isImage, isGif = isGif)
                if (isTv) findViewById<View>(R.id.btnDrawToggleTv)?.requestFocus()
            }
        } else {
            handleBackRequest()
        }
    }

    private fun exitEditMode() {
        editState.exitEditMode()
        val (isImage, isGif) = currentImageFlags()
        applyEditControlsVisibility(isImage = isImage, isGif = isGif)
    }

    private fun applyEditControlsVisibility(isImage: Boolean, isGif: Boolean) {
        val editBtnVis = if (editState.isEditButtonVisible(isImage = isImage, isGif = isGif)) View.VISIBLE else View.GONE
        val exitEditVis = if (editState.isExitEditButtonVisible(isImage = isImage, isGif = isGif)) View.VISIBLE else View.GONE
        val inEdit = editState.areEditControlsVisible(isImage = isImage, isGif = isGif)
        val activeTool = editState.activeTool
        val inTool = inEdit && activeTool != ImageViewerEditState.EditToolMode.NONE

        val drawVis = if (inEdit && (!inTool || activeTool == ImageViewerEditState.EditToolMode.DRAW)) View.VISIBLE else View.GONE
        val cropVis = if (inEdit && (!inTool || activeTool == ImageViewerEditState.EditToolMode.CROP)) View.VISIBLE else View.GONE
        val textVis = if (inEdit && (!inTool || activeTool == ImageViewerEditState.EditToolMode.TEXT)) View.VISIBLE else View.GONE
        val saveVis = if (inEdit && !inTool) View.VISIBLE else View.GONE
        val rotateVis = if (isImage && !isGif && !inTool) View.VISIBLE else View.GONE
        val undoVis = if (inEdit) View.VISIBLE else View.GONE
        val toolActionVis = if (inTool) View.VISIBLE else View.GONE
        val fileOpsVis = if (inEdit) View.GONE else View.VISIBLE

        val editBtn = findViewById<View>(if (isTv) R.id.btnEditModeTv else R.id.btnEditMode)
        val exitBtn = findViewById<View>(if (isTv) R.id.btnExitEditModeTv else R.id.btnExitEditMode)
        val drawBtn = findViewById<View>(if (isTv) R.id.btnDrawToggleTv else R.id.btnDrawToggle)
        val cropBtn = findViewById<View>(if (isTv) R.id.btnCropToggleTv else R.id.btnCropToggle)
        val textBtn = findViewById<View>(if (isTv) R.id.btnTextToggleTv else R.id.btnTextToggle)
        val saveBtn = findViewById<View>(if (isTv) R.id.btnImageSaveTv else R.id.btnImageSave)
        val undoBtn = findViewById<View>(if (isTv) R.id.btnEditToolUndoTv else R.id.btnEditToolUndo)
        val cancelBtn = findViewById<View>(if (isTv) R.id.btnEditToolCancelTv else R.id.btnEditToolCancel)
        val doneBtn = findViewById<View>(if (isTv) R.id.btnEditToolDoneTv else R.id.btnEditToolDone)
        val rotL = findViewById<View>(R.id.btnRotateLeft)
        val rotR = findViewById<View>(R.id.btnRotateRight)

        val renameBtn = findViewById<View>(R.id.btnRename)
        val deleteBtn = findViewById<View>(R.id.btnDelete)

        val focused = if (isTv) currentFocus else null

        editBtn?.visibility = editBtnVis
        exitBtn?.visibility = exitEditVis
        drawBtn?.visibility = drawVis
        cropBtn?.visibility = cropVis
        textBtn?.visibility = textVis
        saveBtn?.visibility = saveVis
        rotL?.visibility = rotateVis
        rotR?.visibility = rotateVis
        undoBtn?.visibility = undoVis
        cancelBtn?.visibility = toolActionVis
        doneBtn?.visibility = toolActionVis
        renameBtn?.visibility = fileOpsVis
        deleteBtn?.visibility = fileOpsVis

        if (isTv && focused != null) {
            val isEditFocus = focused === editBtn || focused === exitBtn ||
                focused === drawBtn || focused === cropBtn ||
                focused === textBtn || focused === saveBtn ||
                focused === undoBtn || focused === cancelBtn ||
                focused === doneBtn || focused === rotL || focused === rotR ||
                focused === renameBtn || focused === deleteBtn
            if (isEditFocus && focused.visibility != View.VISIBLE) {
                when {
                    inTool -> doneBtn?.requestFocus()
                    inEdit -> drawBtn?.requestFocus()
                    editBtnVis == View.VISIBLE -> editBtn?.requestFocus()
                    else -> findViewById<View>(R.id.btnZoomIn)?.requestFocus()
                        ?: findViewById<View>(R.id.btnBack)?.requestFocus()
                }
            }
        }

        val overlay = (getActiveViewHolder() as? SlideShowAdapter.ImageViewHolder)?.drawingOverlay
        syncSlideShowToolButtonStates(overlay, drawBtn, cropBtn, textBtn)
        updateSaveAndUndoIndicators()
    }

    private fun syncSlideShowToolButtonStates(
        overlay: DrawingOverlayView?,
        drawBtn: View?,
        cropBtn: View?,
        textBtn: View?
    ) {
        val drawActive = overlay?.isDrawingMode == true
        val cropActive = overlay?.isCropMode == true
        val textActive = overlay?.isTextMode == true

        drawBtn?.isSelected = drawActive
        drawBtn?.isActivated = drawActive
        cropBtn?.isSelected = cropActive
        cropBtn?.isActivated = cropActive
        textBtn?.isSelected = textActive
        textBtn?.isActivated = textActive

        if (!isTv) {
            drawBtn?.setBackgroundResource(
                if (drawActive) R.drawable.bg_btn_tool_active_green else R.drawable.bg_btn_accent_rounded
            )
            cropBtn?.setBackgroundResource(
                if (cropActive) R.drawable.bg_btn_tool_active_green else R.drawable.bg_btn_accent_rounded
            )
            textBtn?.setBackgroundResource(
                if (textActive) R.drawable.bg_btn_tool_active_green else R.drawable.bg_btn_accent_rounded
            )
        }
    }

    private fun updateSaveAndUndoIndicators() {
        val unsaved = hasActiveUnsavedEdits()
        val saveBtn = findViewById<View>(if (isTv) R.id.btnImageSaveTv else R.id.btnImageSave)
        if (isTv) {
            saveBtn?.isActivated = unsaved
        } else {
            saveBtn?.setBackgroundResource(
                if (unsaved) R.drawable.bg_btn_save_unsaved_red else R.drawable.bg_btn_tool_active_green
            )
        }

        val overlay = (getActiveViewHolder() as? SlideShowAdapter.ImageViewHolder)?.drawingOverlay
        val undoBtn = findViewById<View>(if (isTv) R.id.btnEditToolUndoTv else R.id.btnEditToolUndo)
        val canUndo = when (editState.activeTool) {
            ImageViewerEditState.EditToolMode.DRAW -> overlay?.canUndoDraw() == true
            ImageViewerEditState.EditToolMode.CROP -> overlay?.canUndoCrop() == true
            ImageViewerEditState.EditToolMode.TEXT -> overlay?.canUndoText() == true
            ImageViewerEditState.EditToolMode.NONE -> editState.canUndoMain()
        }
        undoBtn?.isEnabled = canUndo
        undoBtn?.alpha = if (canUndo) 1.0f else 0.4f
    }

    private fun handleBackRequest() {
        if (isSwipeCleanerActive) {
            val queuedCount = swipeCleanerController?.getQueuedCount() ?: 0
            if (queuedCount > 0) {
                SwipeCleanerGuideDialog.showPendingDeleteGuardDialog(
                    context = this,
                    queuedCount = queuedCount,
                    onReview = { launchSwipeCleanerReview(swipeCleanerController?.getQueuedItems().orEmpty()) },
                    onDiscard = {
                        swipeCleanerController?.clearQueue()
                        finish()
                    }
                )
            } else {
                finish()
            }
            return
        }
        when (editState.decideBackAction(hasActiveUnsavedEdits(), hasUncommittedToolChanges())) {
            ImageViewerEditState.BackAction.PROMPT_DISCARD_TOOL -> {
                ImageEditDiscardDialog.show(this) {
                    discardActiveToolSession()
                }
            }
            ImageViewerEditState.BackAction.EXIT_TOOL_MODE -> {
                discardActiveToolSession()
            }
            ImageViewerEditState.BackAction.PROMPT_SAVE_OR_DISCARD_EXIT_EDIT -> {
                ImageSaveDialog.showUnsavedChangesDialog(
                    activity = this,
                    onSave = { saveImage(finishAfterSave = false) },
                    onDiscard = {
                        clearActiveImageEdits()
                        exitEditMode()
                    }
                )
            }
            ImageViewerEditState.BackAction.EXIT_EDIT_MODE -> {
                clearActiveImageEdits()
                exitEditMode()
            }
            ImageViewerEditState.BackAction.PROMPT_SAVE_OR_DISCARD_FINISH -> {
                ImageSaveDialog.showUnsavedChangesDialog(
                    activity = this,
                    onSave = { saveImage(finishAfterSave = true) },
                    onDiscard = {
                        clearActiveImageEdits()
                        finish()
                    }
                )
            }
            ImageViewerEditState.BackAction.FINISH_ACTIVITY -> finish()
        }
    }

    private fun updateDrawingOverlayState(drawingOverlay: DrawingOverlayView) {
        drawingOverlay.onToolSessionStateChanged = { updateSaveAndUndoIndicators() }
        val isEditActive = drawingOverlay.isDrawingMode || drawingOverlay.isCropMode || drawingOverlay.isTextMode
        drawingOverlay.visibility = if (isEditActive || drawingOverlay.hasUnsavedEdits()) View.VISIBLE else View.GONE
        viewPager.isUserInputEnabled = !isEditActive && !hasActiveUnsavedEdits()
        val (isImage, isGif) = currentImageFlags()
        applyEditControlsVisibility(isImage = isImage, isGif = isGif)

        if (drawingOverlay.isDrawingMode) {
            drawStyleBarController?.show()
        } else {
            drawStyleBarController?.hide()
        }

        if (drawingOverlay.isTextMode) {
            textStyleBarController?.bindOverlayCallbacks(drawingOverlay)
            textStyleBarController?.show()
        } else {
            textStyleBarController?.hide()
        }
    }

    private fun toggleDrawMode() {
        val holder = getActiveViewHolder() as? SlideShowAdapter.ImageViewHolder ?: return
        val drawingOverlay = holder.drawingOverlay
        if (editState.isToolActive(ImageViewerEditState.EditToolMode.DRAW)) return
        editState.enterTool(ImageViewerEditState.EditToolMode.DRAW)
        drawingOverlay.isDrawingMode = true
        drawingOverlay.isCropMode = false
        drawingOverlay.isTextMode = false
        drawingOverlay.beginDrawSession()
        Toast.makeText(this, R.string.drawing_mode, Toast.LENGTH_SHORT).show()
        updateDrawingOverlayState(drawingOverlay)
        if (isTv) findViewById<View>(R.id.btnEditToolDoneTv)?.requestFocus()
    }

    private fun toggleCropMode() {
        val holder = getActiveViewHolder() as? SlideShowAdapter.ImageViewHolder ?: return
        val drawingOverlay = holder.drawingOverlay
        if (editState.isToolActive(ImageViewerEditState.EditToolMode.CROP)) return
        editState.enterTool(ImageViewerEditState.EditToolMode.CROP)
        drawingOverlay.isCropMode = true
        drawingOverlay.isDrawingMode = false
        drawingOverlay.isTextMode = false
        drawingOverlay.beginCropSession()
        Toast.makeText(this, R.string.crop_mode_active, Toast.LENGTH_SHORT).show()
        updateDrawingOverlayState(drawingOverlay)
        if (isTv) findViewById<View>(R.id.btnEditToolDoneTv)?.requestFocus()
    }

    private fun toggleTextMode() {
        val holder = getActiveViewHolder() as? SlideShowAdapter.ImageViewHolder ?: return
        val drawingOverlay = holder.drawingOverlay
        if (editState.isToolActive(ImageViewerEditState.EditToolMode.TEXT)) return
        editState.enterTool(ImageViewerEditState.EditToolMode.TEXT)
        drawingOverlay.isTextMode = true
        drawingOverlay.isDrawingMode = false
        drawingOverlay.isCropMode = false
        drawingOverlay.beginTextSession()
        Toast.makeText(this, R.string.text_annot_mode_active, Toast.LENGTH_SHORT).show()
        updateDrawingOverlayState(drawingOverlay)
        if (isTv) findViewById<View>(R.id.btnEditToolDoneTv)?.requestFocus()
    }

    private fun commitActiveToolSession() {
        val holder = getActiveViewHolder() as? SlideShowAdapter.ImageViewHolder ?: return
        val drawingOverlay = holder.drawingOverlay
        val prevTool = editState.activeTool
        when (prevTool) {
            ImageViewerEditState.EditToolMode.DRAW -> {
                val count = drawingOverlay.commitDrawSession()
                if (count > 0) editState.pushCommittedOp(CommittedEditOp.DrawSessionOp(count))
                drawingOverlay.isDrawingMode = false
            }
            ImageViewerEditState.EditToolMode.CROP -> {
                val pair = drawingOverlay.commitCropSession()
                if (pair != null) editState.pushCommittedOp(CommittedEditOp.CropOp(pair.first, pair.second))
                drawingOverlay.isCropMode = false
            }
            ImageViewerEditState.EditToolMode.TEXT -> {
                val pair = drawingOverlay.commitTextSession()
                if (pair != null) editState.pushCommittedOp(CommittedEditOp.TextSessionOp(pair.first, pair.second))
                drawingOverlay.isTextMode = false
            }
            ImageViewerEditState.EditToolMode.NONE -> return
        }
        editState.exitTool()
        updateDrawingOverlayState(drawingOverlay)
        if (isTv) focusToolToggleButton(prevTool)
    }

    private fun discardActiveToolSession() {
        val holder = getActiveViewHolder() as? SlideShowAdapter.ImageViewHolder ?: return
        val drawingOverlay = holder.drawingOverlay
        val prevTool = editState.activeTool
        when (prevTool) {
            ImageViewerEditState.EditToolMode.DRAW -> {
                drawingOverlay.cancelDrawSession()
                drawingOverlay.isDrawingMode = false
            }
            ImageViewerEditState.EditToolMode.CROP -> {
                drawingOverlay.cancelCropSession()
                drawingOverlay.isCropMode = false
            }
            ImageViewerEditState.EditToolMode.TEXT -> {
                drawingOverlay.cancelTextSession()
                drawingOverlay.isTextMode = false
            }
            ImageViewerEditState.EditToolMode.NONE -> return
        }
        editState.exitTool()
        updateDrawingOverlayState(drawingOverlay)
        if (isTv) focusToolToggleButton(prevTool)
    }

    private fun focusToolToggleButton(tool: ImageViewerEditState.EditToolMode) {
        val id = when (tool) {
            ImageViewerEditState.EditToolMode.DRAW -> R.id.btnDrawToggleTv
            ImageViewerEditState.EditToolMode.CROP -> R.id.btnCropToggleTv
            ImageViewerEditState.EditToolMode.TEXT -> R.id.btnTextToggleTv
            ImageViewerEditState.EditToolMode.NONE -> R.id.btnEditModeTv
        }
        findViewById<View>(id)?.requestFocus()
    }

    private fun handleUndoAction() {
        val holder = getActiveViewHolder() as? SlideShowAdapter.ImageViewHolder ?: return
        val drawingOverlay = holder.drawingOverlay
        when (editState.activeTool) {
            ImageViewerEditState.EditToolMode.DRAW -> drawingOverlay.undoDrawStroke()
            ImageViewerEditState.EditToolMode.CROP -> drawingOverlay.undoCropStep()
            ImageViewerEditState.EditToolMode.TEXT -> drawingOverlay.undoTextStep()
            ImageViewerEditState.EditToolMode.NONE -> {
                val op = editState.popCommittedOp() ?: return
                when (op) {
                    is CommittedEditOp.DrawSessionOp -> drawingOverlay.popCommittedDrawStrokes(op.countAdded)
                    is CommittedEditOp.CropOp -> drawingOverlay.setCommittedCropRect(op.previousCrop)
                    is CommittedEditOp.TextSessionOp -> drawingOverlay.restoreTextAnnotations(op.previousSnapshot)
                    is CommittedEditOp.RotateOp -> rotateImage(-op.deltaDegrees, recordOp = false)
                }
                updateDrawingOverlayState(drawingOverlay)
            }
        }
    }

    private fun saveImage(finishAfterSave: Boolean = false) {
        val position = viewPager.currentItem
        val path = playlist.getOrNull(position) ?: return
        val isNetwork = shareId.isNotEmpty() || shareHost.isNotEmpty()
        val file = if (isNetwork) {
            File(cacheDir, "ufm_slideshow_${path.hashCode()}.${File(path).extension}")
        } else if (za.kilowatch.ultimatefilemanager.storage.SafTreeManager.isSafPath(path)) {
            za.kilowatch.ultimatefilemanager.storage.SafFile(path)
        } else {
            File(path)
        }
        val holder = getActiveViewHolder() as? SlideShowAdapter.ImageViewHolder ?: return

        ImageSaveDialog.showSavePrompt(
            activity = this,
            sourceFile = file,
            contentUriOverride = null,
            isNetwork = isNetwork
        ) { mode ->
            executeSlideShowSave(file, holder, isNetwork, mode, forceJpg = false, finishAfterSave = finishAfterSave)
        }
    }

    private fun executeSlideShowSave(
        file: File,
        holder: SlideShowAdapter.ImageViewHolder,
        isNetwork: Boolean,
        mode: ImageSaveMode,
        forceJpg: Boolean,
        finishAfterSave: Boolean
    ) {
        holder.progressBar.visibility = View.VISIBLE
        lifecycleScope.launch {
            val result = ImageSaveHelper.saveEditedImage(
                context = this@SlideShowActivity,
                coilLoader = coilLoader,
                sourceFile = file,
                contentUriOverride = null,
                isNetwork = isNetwork,
                drawingOverlay = holder.drawingOverlay,
                rotationDegrees = holder.zoomTouchListener?.rotationDegrees ?: 0f,
                saveMode = mode,
                forceJpg = forceJpg
            )
            if (isFinishing || isDestroyed) return@launch
            holder.progressBar.visibility = View.GONE

            when (result) {
                is ImageSaveResult.Success -> {
                    val savedMsg = if (result.replacedOriginal) {
                        getString(R.string.image_save_replaced_success, result.savedFileName)
                    } else {
                        getString(R.string.image_saved, result.savedFileName)
                    }
                    Toast.makeText(this@SlideShowActivity, savedMsg, Toast.LENGTH_LONG).show()
                    holder.drawingOverlay.clearDrawing()
                    holder.drawingOverlay.isDrawingMode = false
                    holder.drawingOverlay.isCropMode = false
                    holder.drawingOverlay.isTextMode = false
                    holder.zoomTouchListener?.reset()
                    editState.onSaveSucceeded()
                    updateDrawingOverlayState(holder.drawingOverlay)
                    val (isImage, isGif) = currentImageFlags()
                    applyEditControlsVisibility(isImage = isImage, isGif = isGif)
                    if (finishAfterSave) {
                        finish()
                    } else if (result.replacedOriginal) {
                        holder.loadImage(result.savedPath)
                    }
                }
                is ImageSaveResult.HeicEncoderFailed -> {
                    ImageSaveDialog.showHeicRuntimeFallbackPrompt(this@SlideShowActivity) {
                        executeSlideShowSave(file, holder, isNetwork, ImageSaveMode.SAVE_AS_COPY, forceJpg = true, finishAfterSave = finishAfterSave)
                    }
                }
                is ImageSaveResult.Error -> {
                    val msg = when {
                        result.isLowStorage -> getString(R.string.image_save_low_storage)
                        result.isPermissionDenied -> getString(R.string.image_save_permission_denied)
                        else -> getString(R.string.image_save_error, result.message)
                    }
                    Toast.makeText(this@SlideShowActivity, msg, Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun showConvertToPdfDialog() {
        val position = viewPager.currentItem
        val filePath = playlist.getOrNull(position) ?: return
        val file = File(filePath)
        if (shareId.isNotEmpty() || shareHost.isNotEmpty()) {
            Toast.makeText(this, R.string.viewer_pdf_local_only, Toast.LENGTH_SHORT).show()
            return
        }
        val dialog = za.kilowatch.ultimatefilemanager.ui.ConvertToPdfDialog().apply {
            arguments = Bundle().apply {
                putString("original_filename", file.nameWithoutExtension)
                putString("image_path", file.absolutePath)
            }
        }
        dialog.show(supportFragmentManager, "ConvertToPdfDialog")
    }

    private fun toggleControls() {
        if (controlsVisible) {
            hideControls()
        } else {
            showControls()
        }
    }

    private fun isFocusInTvOverlays(): Boolean {
        val focused = currentFocus ?: return false
        var p: android.view.ViewParent? = focused.parent
        while (p != null) {
            if (p === toolbar || p === tvImageControlBar || p === controlsLayout) return true
            p = p.parent
        }
        return false
    }

    private fun showZoomHint(textRes: Int) {
        val hintView = txtTvZoomHint ?: return
        handler.removeCallbacks(hideZoomHintRunnable)
        hintView.animate().cancel()
        hintView.setText(textRes)
        hintView.alpha = 0f
        hintView.visibility = View.VISIBLE
        hintView.animate().alpha(1f).setDuration(160L).start()
        handler.postDelayed(hideZoomHintRunnable, 2200L)
    }

    private fun hideZoomHint() {
        handler.removeCallbacks(hideZoomHintRunnable)
        val hintView = txtTvZoomHint ?: return
        hintView.animate().cancel()
        hintView.visibility = View.GONE
        hintView.alpha = 1f
    }

    private fun showControls() {
        controlsVisible = true
        hideZoomHint()
        toolbar.animate().cancel()
        toolbar.visibility = View.VISIBLE
        toolbar.alpha = 1f

        // Show status/navigation bars
        WindowCompat.getInsetsController(window, window.decorView).show(WindowInsetsCompat.Type.systemBars())

        if (isSwipeCleanerActive) {
            findViewById<View>(R.id.layoutPhotoActions)?.apply {
                animate().cancel()
                visibility = View.GONE
            }
            controlsLayout.animate().cancel()
            controlsLayout.visibility = View.GONE
            swipeCleanerController?.setControlsVisible(true, animate = true)
            resetHideTimer()
            return
        }

        val path = playlist.getOrNull(viewPager.currentItem) ?: return
        val ext = path.substringAfterLast('.', "").lowercase()
        val isVideo = ext in FileViewerRouter.VIDEO_EXTENSIONS
        val isImage = ext in FileViewerRouter.IMAGE_EXTENSIONS

        val layoutPhotoActions = findViewById<View>(R.id.layoutPhotoActions)
        layoutPhotoActions?.animate()?.cancel()
        if (isImage && !isTv) {
            layoutPhotoActions?.visibility = View.VISIBLE
            layoutPhotoActions?.alpha = 1f
            resetHideTimer()
        } else {
            layoutPhotoActions?.visibility = View.GONE
        }

        controlsLayout.animate().cancel()
        if (isVideo) {
            controlsLayout.visibility = View.VISIBLE
            controlsLayout.alpha = 1f
            resetHideTimer()
        } else {
            controlsLayout.visibility = View.GONE
        }

        if (isTv) {
            tvImageControlBar?.animate()?.cancel()
            if (isImage) {
                tvImageControlBar?.visibility = View.VISIBLE
                tvImageControlBar?.alpha = 1f
                val target = findViewById<View>(R.id.btnZoomIn)?.takeIf { it.visibility == View.VISIBLE }
                    ?: findViewById<View>(R.id.btnRotateLeft)?.takeIf { it.visibility == View.VISIBLE }
                    ?: findViewById<View>(R.id.btnBack)
                if (target != null && !isFocusInTvOverlays()) {
                    target.post {
                        if (controlsVisible && !isFocusInTvOverlays()) {
                            target.requestFocus()
                        }
                    }
                }
                resetHideTimer()
            } else {
                tvImageControlBar?.visibility = View.GONE
                btnPlayPause.requestFocus()
            }
        }
    }

    private fun hideControls(immediate: Boolean = isTv && isCurrentImage()) {
        if (editState.isEditMode) return
        controlsVisible = false
        handler.removeCallbacks(hideControlsRunnable)
        if (isTv && isFocusInTvOverlays()) {
            currentFocus?.clearFocus()
        }

        // Hide status/navigation bars
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.hide(WindowInsetsCompat.Type.systemBars())
        controller.systemBarsBehavior = androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE

        toolbar.animate().cancel()
        controlsLayout.animate().cancel()
        tvImageControlBar?.animate()?.cancel()
        val layoutPhotoActions = findViewById<View>(R.id.layoutPhotoActions)
        layoutPhotoActions?.animate()?.cancel()

        if (isSwipeCleanerActive) {
            controlsLayout.visibility = View.GONE
            layoutPhotoActions?.visibility = View.GONE
            swipeCleanerController?.setControlsVisible(false, animate = !immediate)
            if (immediate) {
                toolbar.alpha = 0f
                toolbar.visibility = View.GONE
            } else {
                toolbar.animate().alpha(0f).setDuration(250).withEndAction {
                    if (!controlsVisible) toolbar.visibility = View.GONE
                }
            }
            return
        }

        if (immediate) {
            toolbar.alpha = 0f
            toolbar.visibility = View.GONE
            controlsLayout.alpha = 0f
            controlsLayout.visibility = View.GONE
            tvImageControlBar?.alpha = 0f
            tvImageControlBar?.visibility = View.GONE
            layoutPhotoActions?.alpha = 0f
            layoutPhotoActions?.visibility = View.GONE
            return
        }

        toolbar.animate().alpha(0f).setDuration(250).withEndAction {
            if (!controlsVisible) toolbar.visibility = View.GONE
        }
        controlsLayout.animate().alpha(0f).setDuration(250).withEndAction {
            if (!controlsVisible) controlsLayout.visibility = View.GONE
        }
        tvImageControlBar?.animate()?.alpha(0f)?.setDuration(250)?.withEndAction {
            if (!controlsVisible) tvImageControlBar?.visibility = View.GONE
        }
        layoutPhotoActions?.animate()?.alpha(0f)?.setDuration(250)?.withEndAction {
            if (!controlsVisible) layoutPhotoActions.visibility = View.GONE
        }
    }

    private fun showDeleteConfirmation() {
        val position = viewPager.currentItem
        val path = playlist.getOrNull(position) ?: return
        val fileName = path.substringAfterLast("/")
        val file = File(path)
        val isLocal = shareId.isEmpty() && shareHost.isEmpty()

        if (isLocal) {
            val isProtected = ProtectedFilesManager.isOrContainsProtected(this, path)
            if (isProtected) {
                ProtectedFilesManager.showProtectedDeleteDialog(this, isTv)
                return
            }
        }

        val layoutRes = if (isTv) R.layout.dialog_file_delete_confirm_tv else R.layout.dialog_file_delete_confirm
        val dialogView = LayoutInflater.from(this).inflate(layoutRes, null)

        val dialog = MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(dialogView)
            .create()

        val txtTitle = dialogView.findViewById<TextView>(R.id.txtTitle)
        val txtDeleteMessage = dialogView.findViewById<TextView>(R.id.txtDeleteMessage)
        val btnDeleteConfirm = dialogView.findViewById<View>(R.id.btnDeleteConfirm)
        val btnCancel = dialogView.findViewById<View>(R.id.btnCancel)

        val recycleEnabled = isLocal &&
            za.kilowatch.ultimatefilemanager.recycle.FolderDeleteRulesManager
                .resolveForLocalItem(this, file)
                .shouldMoveToRecycleBin
        var isForcePermanent: () -> Boolean = { false }
        if (recycleEnabled) {
            val helper = za.kilowatch.ultimatefilemanager.recycle.DeleteFlowDialogHelper
            helper.applyRecycleBinDialogCopy(
                context = this,
                txtTitle = txtTitle,
                txtDeleteMessage = txtDeleteMessage,
                btnConfirm = btnDeleteConfirm as? TextView,
                totalCount = 1,
                folderCount = 0,
                fileCount = 1,
                singleItemName = fileName,
                forcePermanent = false
            )
            isForcePermanent = helper.bindPermanentDeleteToggle(dialogView, isTv) { checked ->
                helper.applyRecycleBinDialogCopy(
                    context = this,
                    txtTitle = txtTitle,
                    txtDeleteMessage = txtDeleteMessage,
                    btnConfirm = btnDeleteConfirm as? TextView,
                    totalCount = 1,
                    folderCount = 0,
                    fileCount = 1,
                    singleItemName = fileName,
                    forcePermanent = checked
                )
            }
        } else {
            txtTitle?.text = getString(R.string.delete_title)
            txtDeleteMessage?.text = getString(R.string.delete_single_confirm, fileName)
            (btnDeleteConfirm as? TextView)?.text = getString(R.string.delete_confirm)
        }

        btnDeleteConfirm?.setOnClickListener {
            val shouldRecycle = recycleEnabled && !isForcePermanent()
            dialog.dismiss()
            if (isLocal) {
                performDeleteLocal(file, position, shouldRecycle)
            } else {
                performDeleteNetwork(path, position)
            }
        }

        btnCancel?.setOnClickListener {
            dialog.dismiss()
        }

        dialog.show()
        dialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))
    }

    private fun performDeleteLocal(file: File, position: Int, recycleEnabled: Boolean) {
        val fileName = file.name
        val filePath = file.absolutePath
        val isSaf = za.kilowatch.ultimatefilemanager.storage.SafTreeManager.isSaf(this@SlideShowActivity, filePath)
        val shouldRecycle = recycleEnabled

        lifecycleScope.launch(Dispatchers.IO) {
            val success = if (shouldRecycle) {
                val (storageId, storageType, _) = IndexingRepository.resolveStorageForPath(filePath)
                RecycleBinManager.moveToTrash(this@SlideShowActivity, file, storageType, storageId, storageId)
            } else if (isSaf) {
                za.kilowatch.ultimatefilemanager.storage.SafTreeManager.delete(this@SlideShowActivity, filePath)
            } else {
                file.delete()
            }

            if (success) {
                UfmApplication.indexingRepository.deleteTreeFromIndex(filePath)
            }

            withContext(Dispatchers.Main) {
                if (success) {
                    val feedback = if (shouldRecycle) {
                        getString(R.string.item_moved_to_recycle_bin, fileName)
                    } else {
                        getString(R.string.item_deleted, fileName)
                    }
                    Toast.makeText(this@SlideShowActivity, feedback, Toast.LENGTH_SHORT).show()
                    onItemDeleted(position)
                } else {
                    Toast.makeText(this@SlideShowActivity, R.string.delete_error, Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun performDeleteNetwork(path: String, position: Int) {
        val fileName = path.substringAfterLast("/")
        lifecycleScope.launch(Dispatchers.IO) {
            var success = false
            try {
                val share = NetworkShareRepository.getInstance(this@SlideShowActivity).getById(shareId)
                    ?: NetworkShare(
                        id = shareId,
                        host = shareHost,
                        name = shareName,
                        type = ShareType.valueOf(provider)
                    )
                when (share.type) {
                    ShareType.SMB -> SmbShareClient.deleteFile(share, path)
                    ShareType.FTP -> FtpShareClient.deleteFile(share, path)
                    ShareType.TV  -> TvShareClient.deleteFile(share, path)
                    ShareType.SFTP, ShareType.SCP -> SshShareClient.delete(share, path, false)
                    ShareType.ONEDRIVE -> OnedriveShareClient.deleteFile(share, path)
                    ShareType.GOOGLE_DRIVE -> GoogleDriveShareClient.deleteFile(share, path)
                    ShareType.DROPBOX -> DropboxShareClient.deleteFile(share, path)
                    ShareType.AWS_S3, ShareType.IDRIVE_E2 -> S3ShareClient.deleteFile(share, path)
                    ShareType.WEBDAV -> WebDavShareClient.deleteFile(share, path)
                    ShareType.NFS -> NfsShareClient.deleteFile(share, path)
                    ShareType.DLNA -> throw UnsupportedOperationException("DLNA is read-only")
                }
                success = true
            } catch (e: Exception) {
                GoRoLog.e("SlideShowActivity", "Failed to delete network file: $path", e)
            }

            withContext(Dispatchers.Main) {
                if (success) {
                    Toast.makeText(this@SlideShowActivity, getString(R.string.item_deleted, fileName), Toast.LENGTH_SHORT).show()
                    onItemDeleted(position)
                } else {
                    Toast.makeText(this@SlideShowActivity, R.string.delete_error, Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun onItemDeleted(position: Int) {
        val path = playlist.getOrNull(position)
        if (path != null) {
            sizesMap.remove(path)
        }
        val adapter = viewPager.adapter as? SlideShowAdapter
        adapter?.removeItem(position)

        if (playlist.isEmpty()) {
            finish()
        } else {
            val nextPos = position.coerceAtMost(playlist.size - 1)
            viewPager.setCurrentItem(nextPos, false)
            updatePageState(nextPos)
        }
    }

    private fun showRenameDialog() {
        val position = viewPager.currentItem
        val path = playlist.getOrNull(position) ?: return
        val currentFileName = path.substringAfterLast("/")
        val isLocal = shareId.isEmpty() && shareHost.isEmpty()
        val file = File(path)

        val layoutRes = if (isTv) R.layout.dialog_file_rename_tv else R.layout.dialog_file_rename
        val dialogView = LayoutInflater.from(this).inflate(layoutRes, null)

        val dialog = MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(dialogView)
            .create()

        val txtOriginalName = dialogView.findViewById<TextView>(R.id.txtOriginalName)
        val editFileName = dialogView.findViewById<com.google.android.material.textfield.TextInputEditText>(R.id.editFileName)
            ?: dialogView.findViewById<EditText>(R.id.editFileName)
        val btnSaveRename = dialogView.findViewById<View>(R.id.btnSaveRename)
        val btnCancel = dialogView.findViewById<View>(R.id.btnCancel)

        txtOriginalName?.text = currentFileName
        editFileName?.setText(currentFileName)
        val dotIndex = currentFileName.lastIndexOf('.')
        if (dotIndex > 0) {
            editFileName?.setSelection(0, dotIndex)
        } else {
            editFileName?.selectAll()
        }

        btnSaveRename?.setOnClickListener {
            val newName = editFileName?.text?.toString()?.trim().orEmpty()
            if (newName.isNotEmpty() && newName != currentFileName) {
                dialog.dismiss()
                if (isLocal) {
                    performRenameLocal(file, newName, position)
                } else {
                    performRenameNetwork(path, newName, position)
                }
            } else if (newName == currentFileName) {
                dialog.dismiss()
            }
        }

        btnCancel?.setOnClickListener {
            dialog.dismiss()
        }

        dialog.show()
        dialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))
    }

    private fun performRenameLocal(file: File, newName: String, position: Int) {
        val isSaf = za.kilowatch.ultimatefilemanager.storage.SafTreeManager.isSaf(this@SlideShowActivity, file.absolutePath)
        lifecycleScope.launch(Dispatchers.IO) {
            val success: Boolean
            val targetPath: String

            if (isSaf) {
                success = za.kilowatch.ultimatefilemanager.storage.SafTreeManager.rename(this@SlideShowActivity, file.absolutePath, newName)
                val parent = file.parentFile?.absolutePath ?: ""
                targetPath = za.kilowatch.ultimatefilemanager.storage.SafTreeManager.getSafChildPath(parent, newName)
            } else {
                val newFile = File(file.parent, newName)
                if (newFile.exists()) {
                    withContext(Dispatchers.Main) {
                        Toast.makeText(this@SlideShowActivity, R.string.rename_error, Toast.LENGTH_SHORT).show()
                    }
                    return@launch
                }
                success = file.renameTo(newFile)
                targetPath = newFile.absolutePath
            }

            if (success) {
                FileTagsManager.onPathMoved(this@SlideShowActivity, file.absolutePath, targetPath)
                UfmApplication.indexingRepository.deleteTreeFromIndex(file.absolutePath)
            }
            withContext(Dispatchers.Main) {
                if (success) {
                    val adapter = viewPager.adapter as? SlideShowAdapter
                    adapter?.updateItem(position, targetPath)
                    txtTitle.text = newName
                    Toast.makeText(this@SlideShowActivity, R.string.rename_success, Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(this@SlideShowActivity, R.string.rename_error, Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun performRenameNetwork(path: String, newName: String, position: Int) {
        lifecycleScope.launch(Dispatchers.IO) {
            var success = false
            val parentPath = path.substringBeforeLast('/', "")
            val targetPath = if (parentPath.isEmpty()) newName else "$parentPath/$newName"
            try {
                val share = NetworkShareRepository.getInstance(this@SlideShowActivity).getById(shareId)
                    ?: NetworkShare(
                        id = shareId,
                        host = shareHost,
                        name = shareName,
                        type = ShareType.valueOf(provider)
                    )
                when (share.type) {
                    ShareType.SMB -> SmbShareClient.rename(share, path, targetPath)
                    ShareType.FTP -> FtpShareClient.rename(share, path, targetPath)
                    ShareType.TV  -> TvShareClient.rename(share, path, targetPath)
                    ShareType.SFTP, ShareType.SCP -> SshShareClient.rename(share, path, targetPath)
                    ShareType.ONEDRIVE -> OnedriveShareClient.rename(share, path, targetPath)
                    ShareType.GOOGLE_DRIVE -> GoogleDriveShareClient.rename(share, path, targetPath)
                    ShareType.DROPBOX -> DropboxShareClient.rename(share, path, targetPath)
                    ShareType.AWS_S3, ShareType.IDRIVE_E2 -> S3ShareClient.rename(share, path, targetPath)
                    ShareType.WEBDAV -> WebDavShareClient.rename(share, path, targetPath, false)
                    ShareType.NFS -> NfsShareClient.rename(share, path, targetPath)
                    ShareType.DLNA -> throw UnsupportedOperationException("DLNA is read-only")
                }
                success = true
            } catch (e: Exception) {
                GoRoLog.e("SlideShowActivity", "Failed to rename network file: $path", e)
            }

            withContext(Dispatchers.Main) {
                if (success) {
                    val adapter = viewPager.adapter as? SlideShowAdapter
                    adapter?.updateItem(position, targetPath)
                    txtTitle.text = newName
                    Toast.makeText(this@SlideShowActivity, R.string.rename_success, Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(this@SlideShowActivity, R.string.rename_error, Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun showSlideshowSpeedDialog() {
        val speeds = arrayOf("0.5s", "1.0s", "1.5s", "2.0s", "2.5s", "3.0s", "3.5s", "4.0s", "4.5s", "5.0s")
        val currentSelection = slideshowStep.coerceIn(0, 9)

        val dialogView = LayoutInflater.from(this).inflate((if (za.kilowatch.ultimatefilemanager.util.DeviceUtils.isTvDevice(this)) R.layout.dialog_slideshow_speed_tv else R.layout.dialog_slideshow_speed), null)
        val dialog = MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(dialogView)
            .create()

        dialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))

        val container = dialogView.findViewById<LinearLayout>(R.id.speedOptionsContainer)
        val density = resources.displayMetrics.density
        val primaryColor = za.kilowatch.ultimatefilemanager.util.ThemeColors.primary(this)

        speeds.forEachIndexed { index, speedText ->
            val isSelected = (index == currentSelection)
            val row = LinearLayout(this).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    bottomMargin = (8 * density).toInt()
                }
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                setPadding((12 * density).toInt(), (12 * density).toInt(), (12 * density).toInt(), (12 * density).toInt())
                setBackgroundResource(R.drawable.bg_reindex_option_card)
                isClickable = true
                isFocusable = true
            }

            val iconFrame = FrameLayout(this).apply {
                layoutParams = LinearLayout.LayoutParams((38 * density).toInt(), (38 * density).toInt()).apply {
                    marginEnd = (12 * density).toInt()
                }
                setBackgroundResource(R.drawable.bg_btn_icon_frosted)
            }
            val iconView = ImageView(this).apply {
                layoutParams = FrameLayout.LayoutParams((20 * density).toInt(), (20 * density).toInt(), android.view.Gravity.CENTER)
                setImageResource(R.drawable.ic_controls_timeout)
                setColorFilter(primaryColor)
            }
            iconFrame.addView(iconView)
            row.addView(iconFrame)

            val textView = TextView(this).apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                text = speedText
                setTextColor(ContextCompat.getColor(this@SlideShowActivity, R.color.mobile_text_primary))
                textSize = 15f
                typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
            }
            row.addView(textView)

            val checkView = ImageView(this).apply {
                layoutParams = LinearLayout.LayoutParams((22 * density).toInt(), (22 * density).toInt())
                setImageResource(R.drawable.ic_check_circle)
                setColorFilter(primaryColor)
                visibility = if (isSelected) View.VISIBLE else View.GONE
            }
            row.addView(checkView)

            row.setOnClickListener {
                slideshowStep = index
                val sec = 0.5f + slideshowStep * 0.5f
                val txtIntervalTv = findViewById<TextView>(R.id.txtSlideshowIntervalTv)
                txtIntervalTv?.text = String.format(java.util.Locale.US, "%.1fs", sec)
                Toast.makeText(this, getString(R.string.slideshow_interval_seconds, sec), Toast.LENGTH_SHORT).show()
                if (isSlideshowPlaying && isCurrentImage()) {
                    handler.removeCallbacks(slideshowRunnable)
                    handler.postDelayed(slideshowRunnable, slideshowIntervalMs)
                }
                dialog.dismiss()
            }

            container?.addView(row)
        }

        dialogView.findViewById<View>(R.id.btnCancel)?.setOnClickListener {
            dialog.dismiss()
        }

        dialog.show()
    }

    private fun resolvePlaybackFile(path: String, isLocal: Boolean): File =
        if (!isLocal) {
            File(cacheDir, "ufm_slideshow_${path.hashCode()}.${File(path).extension}")
        } else if (za.kilowatch.ultimatefilemanager.storage.SafTreeManager.isSafPath(path)) {
            za.kilowatch.ultimatefilemanager.storage.SafFile(path)
        } else {
            File(path)
        }

    private fun showCurrentItemInfo() {
        if (isInfoDialogShowing) return
        val path = if (isSwipeCleanerActive) {
            swipeCleanerController?.getCurrentItemId()
        } else {
            playlist.getOrNull(viewPager.currentItem)
        } ?: return
        val isLocal = shareId.isEmpty() && shareHost.isEmpty()
        val currentFile = resolvePlaybackFile(path, isLocal)
        isInfoDialogShowing = true
        pausePlaybackForDialog()
        ImageInfoDialog.show(
            activity = this,
            file = currentFile,
            isNetwork = !isLocal,
            displayPathOverride = if (!isLocal) path else null,
            onDismiss = {
                isInfoDialogShowing = false
                resumePlaybackAfterDialog()
            }
        )
    }

    private fun showOverflowMenu(anchor: View) {
        val popupView = layoutInflater.inflate(R.layout.popup_slideshow_options_menu, null)
        ViewerFileActionsHelper.applyTvPopupMenuStyling(this, popupView, isTv)
        val popupWidthPx = ((if (isTv) 220 else 252) * resources.displayMetrics.density).toInt()
        val popupWindow = android.widget.PopupWindow(
            popupView,
            popupWidthPx,
            android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
            true
        ).apply {
            elevation = 16f * resources.displayMetrics.density
            isOutsideTouchable = true
            isFocusable = true
            setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))
            animationStyle = android.R.style.Animation_Dialog
        }

        val position = viewPager.currentItem
        val path = if (isSwipeCleanerActive) {
            swipeCleanerController?.getCurrentItemId() ?: playlist.getOrNull(position)
        } else {
            playlist.getOrNull(position)
        }
        val ext = path?.substringAfterLast('.', "")?.lowercase() ?: ""
        val isImage = ext in FileViewerRouter.IMAGE_EXTENSIONS
        val isLocal = shareId.isEmpty() && shareHost.isEmpty()
        val canConvertToPdf = isImage && isLocal && ext != "gif"
        val currentFile = path?.let { resolvePlaybackFile(it, isLocal) }

        val itemShare = popupView.findViewById<View>(R.id.menuItemShare)
        if (!isLocal || currentFile == null) {
            itemShare?.visibility = View.GONE
        } else {
            itemShare?.setOnClickListener {
                popupWindow.dismiss()
                ViewerFileActionsHelper.shareFile(this, currentFile)
            }
        }

        val itemPdf = popupView.findViewById<View>(R.id.menuItemConvertToPdf)
        val dividerPdf = popupView.findViewById<View>(R.id.dividerPdf)
        if (!canConvertToPdf) {
            itemPdf?.visibility = View.GONE
            dividerPdf?.visibility = View.GONE
        } else {
            itemPdf?.visibility = View.VISIBLE
            dividerPdf?.visibility = View.VISIBLE
            itemPdf?.setOnClickListener {
                popupWindow.dismiss()
                showConvertToPdfDialog()
            }
        }

        val dividerAfterPdf = popupView.findViewById<View>(R.id.dividerAfterPdf)
        if (itemShare?.visibility != View.VISIBLE && itemPdf?.visibility != View.VISIBLE) {
            dividerAfterPdf?.visibility = View.GONE
        }

        val itemSpeed = popupView.findViewById<View>(R.id.menuItemSlideshowSpeed)
        itemSpeed?.setOnClickListener {
            popupWindow.dismiss()
            showSlideshowSpeedDialog()
        }

        popupView.findViewById<View>(R.id.menuItemTools)?.setOnClickListener {
            popupWindow.dismiss()
            if (currentFile != null) {
                ViewerFileActionsHelper.showFullTools(
                    activity = this,
                    file = currentFile,
                    isNetwork = !isLocal,
                    callbacks = ViewerFileActionsHelper.Callbacks(
                        onConvertToPdf = if (canConvertToPdf) ({ showConvertToPdfDialog() }) else null,
                        onRename = { showRenameDialog() },
                        onDelete = { showDeleteConfirmation() },
                        onDismissReturnFocus = { anchor.requestFocus() }
                    )
                )
            }
        }

        val dividerSwipeCleaner = popupView.findViewById<View>(R.id.dividerSwipeCleaner)
        val itemSwipeCleanerToggle = popupView.findViewById<View>(R.id.menuItemSwipeCleanerToggle)
        val txtSwipeCleanerStatus = popupView.findViewById<TextView>(R.id.txtSwipeCleanerMenuStatus)
        val itemSwipeCleanerGuide = popupView.findViewById<View>(R.id.menuItemSwipeCleanerGuide)
        if (!isTv && isSwipeCleanerEligible()) {
            dividerSwipeCleaner?.visibility = View.VISIBLE
            itemSwipeCleanerToggle?.visibility = View.VISIBLE
            itemSwipeCleanerGuide?.visibility = View.VISIBLE
            val active = isSwipeCleanerActive
            txtSwipeCleanerStatus?.setText(
                if (active) R.string.swipe_cleaner_menu_on else R.string.swipe_cleaner_menu_off
            )
            txtSwipeCleanerStatus?.setBackgroundResource(
                if (active) R.drawable.bg_swipe_mode_pill_active else R.drawable.bg_swipe_mode_pill_normal
            )
            itemSwipeCleanerToggle?.setOnClickListener {
                popupWindow.dismiss()
                if (isSwipeCleanerActive) {
                    requestDisableSwipeCleanerMode()
                } else {
                    enterSwipeCleanerMode(fromStartup = false)
                }
            }
            itemSwipeCleanerGuide?.setOnClickListener {
                popupWindow.dismiss()
                showSwipeCleanerGuide()
            }
        }

        val xOffset = -(popupWidthPx - anchor.width)
        popupWindow.showAsDropDown(anchor, xOffset, (4 * resources.displayMetrics.density).toInt())
        if (isTv) {
            val firstFocusTarget = when {
                itemShare?.visibility == View.VISIBLE -> itemShare
                itemPdf?.visibility == View.VISIBLE -> itemPdf
                else -> itemSpeed
            }
            firstFocusTarget?.requestFocus()
        }
    }

    private fun resetHideTimer() {
        handler.removeCallbacks(hideControlsRunnable)
        if (!controlsVisible || editState.isEditMode) return
        handler.postDelayed(hideControlsRunnable, ControlsTimeoutManager.loadDurationMs(this))
    }

    private fun isCurrentItemVideo(): Boolean {
        val path = playlist.getOrNull(viewPager.currentItem) ?: return false
        val ext = path.substringAfterLast('.', "").lowercase()
        return ext in FileViewerRouter.VIDEO_EXTENSIONS
    }

    private fun isCurrentImage(): Boolean {
        val path = playlist.getOrNull(viewPager.currentItem) ?: return false
        val ext = path.substringAfterLast('.', "").lowercase()
        return ext in FileViewerRouter.IMAGE_EXTENSIONS
    }

    private fun isVideoPlaying(): Boolean {
        return player?.isPlaying == true
    }

    private fun updatePlayPauseIcon() {
        val isPlaying = player?.isPlaying ?: false
        val icon = if (isPlaying) R.drawable.ic_pause else R.drawable.ic_play
        if (btnPlayPause is ImageButton) {
            (btnPlayPause as ImageButton).setImageResource(icon)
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

    private fun formatFileSize(bytes: Long): String {
        return when {
            bytes < 1024 -> getString(R.string.bytes_b)
            bytes < 1024 * 1024 -> "${bytes / 1024} KB"
            else -> String.format(getString(R.string.q1f_mb), bytes / (1024.0 * 1024.0))
        }
    }

    private fun updateAlpha(view: View, isActive: Boolean) {
        view.alpha = if (isActive) 1.0f else (if (isTv) 0.5f else 0.4f)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (isTv && !controlsVisible && !editState.isEditMode && event.keyCode != KeyEvent.KEYCODE_BACK) {
            val isImageOrZoomMode = isCurrentImage() || getActiveZoomListener() != null || tvViewMode != TvImageKeyPolicy.TvViewMode.NORMAL
            if (isImageOrZoomMode) {
                val mappedKey = mapTvKey(event.keyCode)
                if (mappedKey != TvImageKeyPolicy.TvKey.OTHER) {
                    if (event.action == KeyEvent.ACTION_DOWN) {
                        return handleTvImageKeyEvent(event.keyCode, event)
                    }
                    if (event.action == KeyEvent.ACTION_UP) {
                        return true
                    }
                }
            }
        }
        if (event.action == KeyEvent.ACTION_DOWN) {
            resetHideTimer()
        }
        return super.dispatchKeyEvent(event)
    }

    private fun mapTvKey(keyCode: Int): TvImageKeyPolicy.TvKey = when (keyCode) {
        KeyEvent.KEYCODE_DPAD_LEFT -> TvImageKeyPolicy.TvKey.LEFT
        KeyEvent.KEYCODE_DPAD_RIGHT -> TvImageKeyPolicy.TvKey.RIGHT
        KeyEvent.KEYCODE_DPAD_UP -> TvImageKeyPolicy.TvKey.UP
        KeyEvent.KEYCODE_DPAD_DOWN -> TvImageKeyPolicy.TvKey.DOWN
        KeyEvent.KEYCODE_DPAD_CENTER -> TvImageKeyPolicy.TvKey.CENTER
        KeyEvent.KEYCODE_ENTER -> TvImageKeyPolicy.TvKey.ENTER
        KeyEvent.KEYCODE_MENU -> TvImageKeyPolicy.TvKey.MENU
        else -> TvImageKeyPolicy.TvKey.OTHER
    }

    private fun handleTvImageKeyEvent(keyCode: Int, event: KeyEvent?): Boolean {
        val mappedKey = mapTvKey(keyCode)
        if (controlsVisible && mappedKey != TvImageKeyPolicy.TvKey.OTHER) {
            resetHideTimer()
        }
        val isRepeat = (event?.repeatCount ?: 0) > 0
        val panStep = 80f
        val zoomIn = 1.25f
        val zoomOut = 1f / zoomIn
        return when (TvImageKeyPolicy.resolveKeyAction(mappedKey, tvViewMode, controlsVisible, editState.isEditMode)) {
            TvImageKeyPolicy.TvKeyAction.NAV_PREV -> { navigatePrev(); true }
            TvImageKeyPolicy.TvKeyAction.NAV_NEXT -> { navigateNext(); true }
            TvImageKeyPolicy.TvKeyAction.SHOW_CONTROLS -> {
                if (!isRepeat) showControls()
                true
            }
            TvImageKeyPolicy.TvKeyAction.ZOOM_IN -> {
                getActiveZoomListener()?.zoomBy(zoomIn)
                true
            }
            TvImageKeyPolicy.TvKeyAction.ZOOM_OUT -> {
                getActiveZoomListener()?.zoomBy(zoomOut)
                true
            }
            TvImageKeyPolicy.TvKeyAction.ENTER_PAN_MODE -> {
                if (!isRepeat) {
                    tvViewMode = TvImageKeyPolicy.TvViewMode.PAN
                    showZoomHint(R.string.tv_pan_mode_hint)
                }
                true
            }
            TvImageKeyPolicy.TvKeyAction.ENTER_ZOOM_MODE -> {
                if (!isRepeat) {
                    tvViewMode = TvImageKeyPolicy.TvViewMode.ZOOM
                    showZoomHint(R.string.tv_zoom_mode_hint)
                }
                true
            }
            TvImageKeyPolicy.TvKeyAction.PAN_LEFT -> {
                getActiveZoomListener()?.panBy(panStep, 0f)
                true
            }
            TvImageKeyPolicy.TvKeyAction.PAN_RIGHT -> {
                getActiveZoomListener()?.panBy(-panStep, 0f)
                true
            }
            TvImageKeyPolicy.TvKeyAction.PAN_UP -> {
                getActiveZoomListener()?.panBy(0f, panStep)
                true
            }
            TvImageKeyPolicy.TvKeyAction.PAN_DOWN -> {
                getActiveZoomListener()?.panBy(0f, -panStep)
                true
            }
            TvImageKeyPolicy.TvKeyAction.CONSUME_NO_OP -> true
            TvImageKeyPolicy.TvKeyAction.PASS_TO_SUPER -> super.onKeyDown(keyCode, event)
            else -> super.onKeyDown(keyCode, event)
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (isTv) {
            val isImageOrZoomMode = isCurrentImage() || getActiveZoomListener() != null || tvViewMode != TvImageKeyPolicy.TvViewMode.NORMAL
            if (isImageOrZoomMode && keyCode != KeyEvent.KEYCODE_BACK) {
                return handleTvImageKeyEvent(keyCode, event)
            }
            if (!controlsVisible) {
                when (keyCode) {
                    KeyEvent.KEYCODE_DPAD_LEFT -> {
                        navigatePrev()
                        return true
                    }
                    KeyEvent.KEYCODE_DPAD_RIGHT -> {
                        navigateNext()
                        return true
                    }
                    KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                        showControls()
                        return true
                    }
                }
            } else {
                resetHideTimer()
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onResume() {
        super.onResume()
        if (!isSwipeCleanerActive && isSlideshowPlaying && isCurrentImage()) {
            handler.removeCallbacks(slideshowRunnable)
            handler.postDelayed(slideshowRunnable, slideshowIntervalMs)
        }
        if (controlsVisible && !editState.isEditMode) {
            resetHideTimer()
        }
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(slideshowRunnable)
        handler.removeCallbacks(hideControlsRunnable)
        handler.removeCallbacks(hideZoomHintRunnable)
        txtTvZoomHint?.animate()?.cancel()
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        viewPager.post {
            getActiveZoomListener()?.fitImageToView()
        }
    }

    override fun onDestroy() {
        try {
            viewPager.adapter = null
        } catch (_: Exception) {}
        super.onDestroy()
        handler.removeCallbacks(slideshowRunnable)
        resetPlayer()
        // Shut down the per-Activity ImageLoader. Nothing else owns it — the app-wide Coil
        // singleton is a different instance — so without this its dispatcher threads and the
        // bitmaps it decoded from the volume outlive the Activity for the process lifetime.
        // Done before the unmount so the native memory is freed rather than left to GC.
        try {
            if (coilLoaderLazy.isInitialized()) coilLoader.shutdown()
        } catch (e: Exception) {
            za.kilowatch.ultimatefilemanager.util.GoRoLog.w("SlideShowActivity", "onDestroy: ImageLoader shutdown failed: ${e.message}")
        }
        // Clean up slideshow temp cache images
        val cacheFiles = cacheDir.listFiles { f -> f.name.startsWith("ufm_slideshow_") }
        cacheFiles?.forEach { it.delete() }
    }

    private fun discoverSiblingMedia(initialPath: String) {
        val ext = initialPath.substringAfterLast('.', "").lowercase()
        val isImageOrVideo = (ext in FileViewerRouter.IMAGE_EXTENSIONS || ext in FileViewerRouter.VIDEO_EXTENSIONS) && ext != "svg" && ext != "svgz"
        if (!isImageOrVideo) return

        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val isSaf = za.kilowatch.ultimatefilemanager.storage.SafTreeManager.isSaf(this@SlideShowActivity, File(initialPath))
                val isLocal = shareId.isEmpty() && shareHost.isEmpty() && provider.isEmpty()
                val discoveredPaths = if (isSaf) {
                    val currentFile = File(initialPath)
                    val parentPath = currentFile.parent ?: ""
                    if (parentPath.isNotEmpty()) {
                        val sortState = SortFilterPreferenceManager.loadForLocalPath(this@SlideShowActivity, parentPath)
                            ?: SortFilterPreferenceManager.loadGlobal(this@SlideShowActivity)
                        val comparator = SortFilterPreferenceManager.getFileComparator(sortState, this@SlideShowActivity)
                        val files = za.kilowatch.ultimatefilemanager.storage.SafTreeManager.listFiles(this@SlideShowActivity, parentPath).filter { f ->
                            val e = f.extension.lowercase()
                            !f.isDirectory && !f.name.startsWith(".") &&
                            (e in FileViewerRouter.IMAGE_EXTENSIONS || e in FileViewerRouter.VIDEO_EXTENSIONS) &&
                            e != "svg" && e != "svgz"
                        }.sortedWith(comparator)
                        files.map { it.absolutePath }
                    } else null
                } else if (isLocal) {
                    val currentFile = File(initialPath)
                    val parentDir = currentFile.parentFile
                    if (parentDir != null && parentDir.isDirectory) {
                        val sortState = SortFilterPreferenceManager.loadForLocalPath(this@SlideShowActivity, parentDir.absolutePath)
                            ?: SortFilterPreferenceManager.loadGlobal(this@SlideShowActivity)
                        val comparator = SortFilterPreferenceManager.getFileComparator(sortState, this@SlideShowActivity)
                        val files = parentDir.listFiles { f ->
                            val e = f.extension.lowercase()
                            f.isFile && !f.name.startsWith(".") &&
                            (e in FileViewerRouter.IMAGE_EXTENSIONS || e in FileViewerRouter.VIDEO_EXTENSIONS) &&
                            e != "svg" && e != "svgz"
                        }?.sortedWith(comparator)
                        files?.map { it.absolutePath }
                    } else null
                } else null

                if (!discoveredPaths.isNullOrEmpty() && discoveredPaths.size > 1) {
                    withContext(Dispatchers.Main) {
                        if (isDestroyed || isFinishing) return@withContext
                        val currentItemPath = playlist.getOrNull(viewPager.currentItem) ?: initialPath
                        playlist.clear()
                        playlist.addAll(discoveredPaths)
                        viewPager.adapter?.notifyDataSetChanged()
                        val newIndex = playlist.indexOf(currentItemPath).coerceAtLeast(0)
                        viewPager.setCurrentItem(newIndex, false)
                        if (isSwipeCleanerActive) {
                            swipeCleanerController?.reconcileItems(buildSwipeCleanerItems())
                        } else {
                            updatePageState(newIndex)
                        }
                    }
                }
            } catch (_: Exception) {}
        }
    }

    // ── Mobile-Only Swipe Cleaner Mode ──

    private fun isLocalMedia(): Boolean = shareId.isEmpty() && shareHost.isEmpty()

    private fun resolveShareType(): ShareType? =
        runCatching { if (provider.isNotEmpty()) ShareType.valueOf(provider) else null }.getOrNull()

    private fun resolveNetworkShare(): NetworkShare? {
        if (isLocalMedia()) return null
        var share = NetworkShareRepository.getInstance(this).getById(shareId)
            ?: za.kilowatch.ultimatefilemanager.network.OnlineStorageRepository.getInstance(this)
                .getById(shareId)?.toNetworkShare()
            ?: resolveShareType()?.let { type ->
                NetworkShare(
                    id = shareId,
                    host = shareHost,
                    name = shareName,
                    type = type,
                    allowInsecureTls = intent.getBooleanExtra("allowInsecureTls", false)
                )
            }
        if (share != null && share.isServerMode && remotePathExtra.isNotEmpty()) {
            share = share.copy(remotePath = remotePathExtra)
        }
        return share
    }

    private fun isSwipeCleanerEligible(): Boolean {
        if (isTv || playlist.isEmpty()) return false
        if (isLocalMedia()) return true
        val resolvedShareType = resolveNetworkShare()?.type ?: resolveShareType()
        return resolvedShareType != ShareType.DLNA
    }

    private fun updateModeBadgeUi(active: Boolean) {
        if (isTv) return
        val badge = findViewById<TextView>(R.id.txtModeBadge) ?: return
        badge.visibility = View.VISIBLE
        if (active) {
            badge.setText(R.string.swipe_cleaner_mode_badge_active)
            badge.setBackgroundResource(R.drawable.bg_swipe_mode_pill_active)
        } else {
            badge.setText(R.string.swipe_cleaner_mode_badge_normal)
            badge.setBackgroundResource(R.drawable.bg_swipe_mode_pill_normal)
        }
    }

    private fun buildSwipeCleanerItems(): List<SwipeCleanerItem> {
        val isLocal = isLocalMedia()
        return playlist.map { path ->
            val displayName = path.substringAfterLast('/')
            val ext = path.substringAfterLast('.', "").lowercase()
            val isVideo = ext in FileViewerRouter.VIDEO_EXTENSIONS
            val isSaf = isLocal && (
                za.kilowatch.ultimatefilemanager.storage.SafTreeManager.isSafPath(path) ||
                    za.kilowatch.ultimatefilemanager.storage.SafTreeManager.hasTreePermissionForPath(this, path)
                )
            val sizeBytes = sizesMap[path] ?: if (isLocal && !isSaf) {
                runCatching { File(path).length() }.getOrDefault(0L)
            } else {
                0L
            }
            val isProtected = isLocal && ProtectedFilesManager.isOrContainsProtected(this, path)
            SwipeCleanerItem(
                id = path,
                displayName = displayName,
                sizeBytes = sizeBytes,
                isVideo = isVideo,
                isLocal = isLocal,
                isSaf = isSaf,
                isProtected = isProtected
            )
        }
    }

    private fun ensureSwipeCleanerController(): SwipeCleanerOverlayController? {
        if (isTv) return null
        swipeCleanerController?.let { return it }
        val container = findViewById<ViewGroup>(R.id.swipeCleanerContainer) ?: return null
        return SwipeCleanerOverlayController(
            context = this,
            container = container,
            callbacks = object : SwipeCleanerOverlayController.HostCallbacks {
                override fun onToggleControls() {
                    toggleControls()
                }

                override fun onControlsInteraction() {
                    resetHideTimer()
                }

                override fun onDisableModeRequested() {
                    requestDisableSwipeCleanerMode()
                }

                override fun onOpenReviewRequested(queuedItems: List<SwipeCleanerItem>) {
                    launchSwipeCleanerReview(queuedItems)
                }

                override fun onCurrentItemChanged(item: SwipeCleanerItem?, index: Int, total: Int) {
                    if (item != null) {
                        txtTitle.text = item.displayName
                        val progress = getString(R.string.swipe_cleaner_progress_counter, index + 1, total)
                        txtInfo.text = if (item.sizeBytes > 0L) {
                            "$progress  •  ${formatFileSize(item.sizeBytes)}"
                        } else {
                            progress
                        }
                        txtInfo.visibility = View.VISIBLE
                    } else {
                        txtTitle.setText(R.string.swipe_cleaner_summary_title)
                        txtInfo.text = getString(R.string.swipe_cleaner_progress_counter, total, total)
                        txtInfo.visibility = View.VISIBLE
                    }
                }

                override fun onLoadCardPreview(imageView: ImageView, item: SwipeCleanerItem) {
                    loadSwipeCleanerPreview(imageView, item)
                }

                override fun onProtectedFileBlocked(item: SwipeCleanerItem) {
                    Toast.makeText(
                        this@SlideShowActivity,
                        R.string.swipe_cleaner_protected_blocked_toast,
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        ).also { swipeCleanerController = it }
    }

    private fun loadSwipeCleanerPreview(imageView: ImageView, item: SwipeCleanerItem) {
        (imageView.getTag(R.id.swipeCardView) as? coil3.request.Disposable)?.dispose()
        imageView.setTag(R.id.swipeCleanerRoot, item.id)
        (imageView.drawable as? Animatable)?.stop()

        val data: Any? = when {
            item.isSaf -> za.kilowatch.ultimatefilemanager.storage.SafTreeManager
                .getDocumentUriForPath(this, item.id) ?: Uri.parse(item.id)
            item.isLocal -> File(item.id)
            else -> {
                val cached = File(cacheDir, "ufm_slideshow_${item.id.hashCode()}.${File(item.id).extension}")
                if (cached.exists()) cached else null
            }
        }
        if (data == null) {
            imageView.setImageResource(R.drawable.ic_photo_video)
            return
        }
        val expectedId = item.id
        val request = ImageRequest.Builder(this)
            .data(data)
            .allowHardware(false)
            .target(
                onStart = {
                    if (imageView.getTag(R.id.swipeCleanerRoot) == expectedId) {
                        imageView.setImageResource(R.drawable.ic_photo_video)
                    }
                },
                onSuccess = { image ->
                    if (imageView.getTag(R.id.swipeCleanerRoot) != expectedId) return@target
                    val drawable = image.asDrawable(resources)
                    imageView.setImageDrawable(drawable)
                    (drawable as? Animatable)?.start()
                },
                onError = {
                    if (imageView.getTag(R.id.swipeCleanerRoot) == expectedId) {
                        imageView.setImageResource(R.drawable.ic_photo_video)
                    }
                }
            )
            .build()
        val disposable = SingletonImageLoader.get(this).enqueue(request)
        imageView.setTag(R.id.swipeCardView, disposable)
    }

    private fun enterSwipeCleanerMode(fromStartup: Boolean) {
        if (isTv || !isSwipeCleanerEligible()) return

        if (editState.isEditMode) {
            if (hasActiveUnsavedEdits() || hasUncommittedToolChanges()) {
                ImageSaveDialog.showUnsavedChangesDialog(
                    activity = this,
                    onSave = { saveImage(finishAfterSave = false) },
                    onDiscard = {
                        clearActiveImageEdits()
                        exitEditMode()
                        enterSwipeCleanerMode(fromStartup)
                    }
                )
                return
            } else {
                clearActiveImageEdits()
                exitEditMode()
            }
        }

        if (!fromStartup) {
            SwipeCleanerPreferences.setSlideshowEnabled(this, true)
            Toast.makeText(this, R.string.swipe_cleaner_enabled_toast, Toast.LENGTH_SHORT).show()
        }

        // Pause slideshow auto-advance and release ExoPlayer so SurfaceView never clips cards
        isSlideshowPlaying = false
        handler.removeCallbacks(slideshowRunnable)
        findViewById<ImageView>(R.id.imgSlideshowPlayPause)?.setImageResource(R.drawable.ic_play)
        resetPlayer()

        viewPager.isUserInputEnabled = false
        viewPager.visibility = View.INVISIBLE

        findViewById<View>(R.id.layoutPhotoActions)?.visibility = View.GONE
        controlsLayout.visibility = View.GONE
        findViewById<View>(R.id.btnSlideshowPlayPause)?.visibility = View.GONE
        findViewById<View>(R.id.btnDisableSwipeCleaner)?.visibility = View.VISIBLE
        findViewById<View>(R.id.btnSwipeCleanerGuide)?.visibility = View.VISIBLE
        updateModeBadgeUi(active = true)

        val controller = ensureSwipeCleanerController() ?: return
        val items = buildSwipeCleanerItems()
        val startIndex = viewPager.currentItem.coerceIn(0, (items.size - 1).coerceAtLeast(0))
        controller.show(items, startIndex)
        controller.applyBottomInsets(lastBottomSystemInsetPx)
        controller.setControlsVisible(controlsVisible, animate = false)

        if (!SwipeCleanerPreferences.hasSeenGuide(this)) {
            SwipeCleanerPreferences.markGuideSeen(this)
            handler.removeCallbacks(hideControlsRunnable)
            SwipeCleanerGuideDialog.showGuide(this) {
                resetHideTimer()
            }
        } else {
            resetHideTimer()
        }
    }

    private fun requestDisableSwipeCleanerMode() {
        if (!isSwipeCleanerActive) return
        val queuedCount = swipeCleanerController?.getQueuedCount() ?: 0
        if (queuedCount > 0) {
            handler.removeCallbacks(hideControlsRunnable)
            SwipeCleanerGuideDialog.showPendingDeleteGuardDialog(
                context = this,
                queuedCount = queuedCount,
                onReview = { launchSwipeCleanerReview(swipeCleanerController?.getQueuedItems().orEmpty()) },
                onDiscard = {
                    swipeCleanerController?.clearQueue()
                    disableSwipeCleanerMode()
                },
                onCancel = {
                    resetHideTimer()
                }
            )
        } else {
            disableSwipeCleanerMode()
        }
    }

    private fun disableSwipeCleanerMode() {
        val currentId = swipeCleanerController?.getCurrentItemId()
        SwipeCleanerPreferences.setSlideshowEnabled(this, false)
        swipeCleanerController?.hide()

        viewPager.visibility = View.VISIBLE
        viewPager.isUserInputEnabled = true

        findViewById<View>(R.id.btnSlideshowPlayPause)?.visibility = View.VISIBLE
        findViewById<View>(R.id.btnDisableSwipeCleaner)?.visibility = View.GONE
        findViewById<View>(R.id.btnSwipeCleanerGuide)?.visibility = View.GONE
        updateModeBadgeUi(active = false)

        if (playlist.isNotEmpty()) {
            val targetPos = (if (currentId != null) playlist.indexOf(currentId) else viewPager.currentItem)
                .let { if (it < 0) viewPager.currentItem else it }
                .coerceIn(0, playlist.lastIndex)
            viewPager.setCurrentItem(targetPos, false)
            updatePageState(targetPos)
        }

        if (controlsVisible) {
            showControls()
        }

        Toast.makeText(this, R.string.swipe_cleaner_disabled_toast, Toast.LENGTH_SHORT).show()
    }

    private fun launchSwipeCleanerReview(queuedItems: List<SwipeCleanerItem>) {
        if (queuedItems.isEmpty()) return
        val token = SwipeCleanerReviewCache.putSession(queuedItems, resolveNetworkShare())
        swipeCleanerReviewLauncher.launch(SwipeCleanerReviewActivity.createIntent(this, token))
    }

    private fun showSwipeCleanerGuide() {
        SwipeCleanerPreferences.markGuideSeen(this)
        SwipeCleanerGuideDialog.showGuide(this)
    }

    companion object {
        private const val KEY_IS_EDIT_MODE = "key_is_edit_mode"
    }
}

// ── SlideShowAdapter ──
class SlideShowAdapter(
    private val context: Context,
    private val scope: androidx.lifecycle.LifecycleCoroutineScope,
    private val playlist: ArrayList<String>,
    private val shareId: String,
    private val shareHost: String,
    private val shareName: String,
    private val provider: String,
    private val remotePath: String,
    private val coilLoader: ImageLoader,
    private val viewPager: ViewPager2,
    private val onItemClick: () -> Unit,
    private val onItemLongClick: (Int) -> Unit = {}
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    companion object {
        private const val TYPE_IMAGE = 0
        private const val TYPE_VIDEO = 1
    }

    override fun getItemViewType(position: Int): Int {
        val path = playlist[position]
        val ext = path.substringAfterLast('.', "").lowercase()
        return if (ext in FileViewerRouter.VIDEO_EXTENSIONS) TYPE_VIDEO else TYPE_IMAGE
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return if (viewType == TYPE_VIDEO) {
            val view = inflater.inflate(R.layout.item_slideshow_video, parent, false)
            VideoViewHolder(view, onItemClick) { holderPos ->
                if (holderPos != RecyclerView.NO_POSITION) onItemLongClick(holderPos)
            }
        } else {
            val view = inflater.inflate(R.layout.item_slideshow_image, parent, false)
            ImageViewHolder(view, scope, viewPager, coilLoader, shareId, shareHost, shareName, provider, remotePath, onItemClick) { holderPos ->
                if (holderPos != RecyclerView.NO_POSITION) onItemLongClick(holderPos)
            }
        }
    }

    override fun onViewRecycled(holder: RecyclerView.ViewHolder) {
        super.onViewRecycled(holder)
        if (holder is ImageViewHolder) {
            holder.recycle()
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        val path = playlist[position]
        if (holder is ImageViewHolder) {
            holder.bind(path)
        } else if (holder is VideoViewHolder) {
            holder.bind(path)
        }
    }

    override fun getItemCount(): Int = playlist.size

    fun removeItem(position: Int) {
        if (position in 0 until playlist.size) {
            playlist.removeAt(position)
            notifyItemRemoved(position)
            notifyItemRangeChanged(position, playlist.size - position)
        }
    }

    fun updateItem(position: Int, newPath: String) {
        if (position in 0 until playlist.size) {
            playlist[position] = newPath
            notifyItemChanged(position)
        }
    }

    // Image Page ViewHolder
    class ImageViewHolder(
        itemView: View,
        private val scope: androidx.lifecycle.LifecycleCoroutineScope,
        private val viewPager: ViewPager2,
        private val coilLoader: ImageLoader,
        private val shareId: String,
        private val shareHost: String,
        private val shareName: String,
        private val provider: String,
        private val remotePath: String,
        private val onItemClick: () -> Unit,
        private val onItemLongClick: (Int) -> Unit
    ) : RecyclerView.ViewHolder(itemView) {
        val imageView: ImageView = itemView.findViewById(R.id.imageView)
        val drawingOverlay: DrawingOverlayView = itemView.findViewById(R.id.drawingOverlay)
        val progressBar: ProgressBar = itemView.findViewById(R.id.progressBar)
        var zoomTouchListener: ImageZoomGestureController? = null
        private var loadJob: kotlinx.coroutines.Job? = null
        private var boundPath: String? = null

        init {
            imageView.addOnLayoutChangeListener { _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
                val newW = right - left
                val newH = bottom - top
                val oldW = oldRight - oldLeft
                val oldH = oldBottom - oldTop
                if ((newW != oldW || newH != oldH) && newW > 0 && newH > 0) {
                    zoomTouchListener?.fitImageToView()
                }
            }
        }

        fun recycle() {
            loadJob?.cancel()
            loadJob = null
            boundPath = null
            zoomTouchListener?.cancelAnimation()
            (imageView.drawable as? Animatable)?.stop()
            imageView.setImageDrawable(null)
            drawingOverlay.clearDrawing()
            drawingOverlay.isDrawingMode = false
            drawingOverlay.isCropMode = false
            drawingOverlay.isTextMode = false
            drawingOverlay.visibility = View.GONE
        }

        fun bind(path: String) {
            loadJob?.cancel()
            loadJob = null
            boundPath = path
            zoomTouchListener?.cancelAnimation()
            drawingOverlay.clearDrawing()
            drawingOverlay.isDrawingMode = false
            drawingOverlay.isCropMode = false
            drawingOverlay.isTextMode = false
            drawingOverlay.visibility = View.GONE
            zoomTouchListener = ImageZoomGestureController(
                imageView = imageView,
                isEditModeActive = {
                    drawingOverlay.visibility == View.VISIBLE &&
                        (drawingOverlay.isDrawingMode || drawingOverlay.isTextMode)
                },
                onSingleTap = onItemClick,
                onLongPress = {
                    val pos = bindingAdapterPosition
                    if (pos != RecyclerView.NO_POSITION) onItemLongClick(pos)
                },
                onDisplayRectChanged = { rect ->
                    drawingOverlay.setImageDisplayRect(rect)
                }
            )
            imageView.setOnTouchListener(zoomTouchListener)

            imageView.scaleType = ImageView.ScaleType.MATRIX

            // Single tap and long click listener fallback
            itemView.setOnClickListener { onItemClick() }
            imageView.setOnClickListener { onItemClick() }
            itemView.setOnLongClickListener {
                val pos = bindingAdapterPosition
                if (pos != RecyclerView.NO_POSITION) onItemLongClick(pos)
                true
            }

            val isLocal = shareId.isEmpty() && shareHost.isEmpty()
            if (isLocal) {
                loadImage(path)
            } else {
                val cacheFile = File(itemView.context.cacheDir, "ufm_slideshow_${path.hashCode()}.${File(path).extension}")
                if (cacheFile.exists()) {
                    loadImage(cacheFile.absolutePath)
                } else {
                    progressBar.visibility = View.VISIBLE
                    downloadNetworkFile(itemView.context, shareId, shareHost, shareName, provider, remotePath, path, cacheFile) { success ->
                        progressBar.visibility = View.GONE
                        if (success) {
                            loadImage(cacheFile.absolutePath)
                        } else {
                            Toast.makeText(itemView.context, "Failed to load network image: ${File(path).name}", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            }
        }

        fun loadImage(path: String) {
            val isSaf = za.kilowatch.ultimatefilemanager.storage.SafTreeManager.isSafPath(path) ||
                        za.kilowatch.ultimatefilemanager.storage.SafTreeManager.hasTreePermissionForPath(itemView.context, path)
            val docUri = if (isSaf) za.kilowatch.ultimatefilemanager.storage.SafTreeManager.getDocumentUriForPath(itemView.context, path) ?: Uri.parse(path) else null
            val dataObj: Any = if (isSaf && docUri != null) docUri else File(path)

            val request = ImageRequest.Builder(itemView.context)
                .data(dataObj)
                .allowHardware(false)
                .target(
                    onStart = { progressBar.visibility = View.VISIBLE },
                    onSuccess = { image ->
                        progressBar.visibility = View.GONE
                        val drawable = image.asDrawable(itemView.resources)
                        imageView.setImageDrawable(drawable)
                        (drawable as? Animatable)?.start()

                        val w = drawable.intrinsicWidth.takeIf { it > 0 } ?: imageView.width
                        val h = drawable.intrinsicHeight.takeIf { it > 0 } ?: imageView.height

                        imageView.post {
                            zoomTouchListener?.setImageDimensions(w, h)
                        }
                    },
                    onError = {
                        val expectedPath = boundPath
                        loadJob = scope.launch(Dispatchers.IO) {
                            val bmp = try {
                                if (isSaf) {
                                    val inStream = za.kilowatch.ultimatefilemanager.storage.SafTreeManager.openInputStream(itemView.context, path)
                                    inStream?.use { s ->
                                        android.graphics.BitmapFactory.decodeStream(s)
                                    }
                                } else {
                                    val exif = android.media.ExifInterface(path)
                                    exif.thumbnailBitmap ?: exif.thumbnailBytes?.let { bytes ->
                                        android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                                    } ?: try {
                                        za.kilowatch.ultimatefilemanager.media.FFmpegThumbnailHelper.extractVideoFrame(path, 0, 1920, 1080)
                                    } catch (_: Throwable) { null }
                                }
                            } catch (_: Throwable) {
                                try {
                                    za.kilowatch.ultimatefilemanager.media.FFmpegThumbnailHelper.extractVideoFrame(path, 0, 1920, 1080)
                                } catch (_: Throwable) { null }
                            }
                            withContext(Dispatchers.Main) {
                                if (boundPath != expectedPath) {
                                    bmp?.recycle()
                                    return@withContext
                                }
                                progressBar.visibility = View.GONE
                                if (bmp != null) {
                                    imageView.setImageBitmap(bmp)
                                    val w = bmp.width
                                    val h = bmp.height
                                    imageView.post {
                                        if (boundPath == expectedPath) {
                                            zoomTouchListener?.setImageDimensions(w, h)
                                        }
                                    }
                                }
                            }
                        }
                    }
                )
                .build()
            coilLoader.enqueue(request)
        }

        private fun downloadNetworkFile(
            context: Context,
            shareId: String,
            shareHost: String,
            shareName: String,
            provider: String,
            shareRemotePath: String,
            fileRemotePath: String,
            destFile: File,
            onComplete: (Boolean) -> Unit
        ) {
            val shareType = runCatching { ShareType.valueOf(provider) }.getOrNull()
            var share = NetworkShareRepository.getInstance(context).getById(shareId)
                ?: if (shareType != null) {
                    NetworkShare(
                        id = shareId,
                        host = shareHost,
                        name = shareName,
                        type = shareType
                    )
                } else {
                    onComplete(false)
                    return
                }
            // Server-mode shares need remotePath from the intent (browser updates it at navigation time)
            if (share.isServerMode && shareRemotePath.isNotEmpty()) {
                share = share.copy(remotePath = shareRemotePath)
            }

            loadJob = scope.launch(Dispatchers.IO) {
                var success = false
                try {
                    val inStream = when (share.type) {
                        ShareType.SMB -> SmbShareClient.openInputStream(share, fileRemotePath)
                        ShareType.FTP -> FtpShareClient.openInputStream(share, fileRemotePath)
                        ShareType.TV  -> TvShareClient.openInputStream(share, fileRemotePath)
                        ShareType.SFTP, ShareType.SCP -> SshShareClient.openInputStream(share, fileRemotePath)
                        ShareType.ONEDRIVE -> OnedriveShareClient.openInputStream(share, fileRemotePath).first
                        ShareType.GOOGLE_DRIVE -> GoogleDriveShareClient.openInputStream(share, fileRemotePath).first
                        ShareType.DROPBOX -> DropboxShareClient.openInputStream(share, fileRemotePath).first
                        ShareType.AWS_S3, ShareType.IDRIVE_E2 -> S3ShareClient.openInputStream(share, fileRemotePath).first
                        ShareType.WEBDAV                      -> WebDavShareClient.openInputStream(share, fileRemotePath).first
                        ShareType.NFS                         -> NfsShareClient.openInputStream(share, fileRemotePath)
                        ShareType.DLNA                        -> DlnaShareClient.openInputStream(share, fileRemotePath)
                    }
                    destFile.parentFile?.mkdirs()
                    inStream.use { inp ->
                        destFile.outputStream().use { out ->
                            inp.copyTo(out)
                        }
                    }
                    success = true
                } catch (e: Exception) {
                    GoRoLog.e("SlideShowAdapter", "Failed to download $fileRemotePath", e)
                }
                withContext(Dispatchers.Main) {
                    onComplete(success)
                }
            }
        }
    }

    // Video Page ViewHolder
    class VideoViewHolder(
        itemView: View,
        private val onItemClick: () -> Unit,
        private val onItemLongClick: (Int) -> Unit
    ) : RecyclerView.ViewHolder(itemView) {
        val playerView: PlayerView = itemView.findViewById(R.id.playerView)
        val progressBar: ProgressBar = itemView.findViewById(R.id.progressBar)

        fun bind(path: String) {
            val clickListener = View.OnClickListener { onItemClick() }
            val longClickListener = View.OnLongClickListener {
                val pos = bindingAdapterPosition
                if (pos != RecyclerView.NO_POSITION) onItemLongClick(pos)
                true
            }
            itemView.setOnClickListener(clickListener)
            itemView.setOnLongClickListener(longClickListener)
            playerView.setOnClickListener(clickListener)
            playerView.setOnLongClickListener(longClickListener)
            playerView.videoSurfaceView?.setOnClickListener(clickListener)
            playerView.videoSurfaceView?.setOnLongClickListener(longClickListener)
        }
    }
}
