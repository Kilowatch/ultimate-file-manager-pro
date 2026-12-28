package za.kilowatch.ultimatefilemanager.viewer

import android.graphics.Color
import android.graphics.Matrix
import android.graphics.drawable.Animatable
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.PopupWindow
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.LifecycleCoroutineScope
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.ViewPager2
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.asDrawable
import coil3.request.Disposable
import coil3.request.ImageRequest
import coil3.request.allowHardware
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.settings.ControlsTimeoutManager
import za.kilowatch.ultimatefilemanager.settings.LocaleHelper
import za.kilowatch.ultimatefilemanager.settings.ProtectedFilesManager
import za.kilowatch.ultimatefilemanager.settings.ThemeHelper
import za.kilowatch.ultimatefilemanager.storage.SafFile
import za.kilowatch.ultimatefilemanager.storage.SafTreeManager
import za.kilowatch.ultimatefilemanager.util.DeviceUtils
import za.kilowatch.ultimatefilemanager.util.GoRoLog
import za.kilowatch.ultimatefilemanager.util.NaturalSort
import za.kilowatch.ultimatefilemanager.viewer.swipecleaner.SwipeCleanerGuideDialog
import za.kilowatch.ultimatefilemanager.viewer.swipecleaner.SwipeCleanerItem
import za.kilowatch.ultimatefilemanager.viewer.swipecleaner.SwipeCleanerOverlayController
import za.kilowatch.ultimatefilemanager.viewer.swipecleaner.SwipeCleanerPreferences
import za.kilowatch.ultimatefilemanager.viewer.swipecleaner.SwipeCleanerReviewActivity
import za.kilowatch.ultimatefilemanager.viewer.swipecleaner.SwipeCleanerReviewCache
import java.io.File
import java.util.WeakHashMap

class ImageViewerActivity : AppCompatActivity() {

    private lateinit var viewPager: ViewPager2
    private lateinit var txtTitle: TextView
    private lateinit var txtInfo: TextView
    private lateinit var btnEditMode: View
    private lateinit var btnExitEditMode: View
    private lateinit var btnDrawToggle: View
    private lateinit var btnCropToggle: View
    private lateinit var btnTextToggle: View
    private lateinit var btnImageSave: View
    private lateinit var btnEditToolUndo: View
    private lateinit var btnEditToolCancel: View
    private lateinit var btnEditToolDone: View
    private var btnRotateLeft: View? = null
    private var btnRotateRight: View? = null
    private lateinit var textStyleBarController: TextStyleBarController
    private lateinit var drawStyleBarController: DrawStyleBarController

    private val editState = ImageViewerEditState()
    private var lastSelectedPath: String? = null
    private var isTv = false
    private var controlsVisible = false
    private var tvViewMode = TvImageKeyPolicy.TvViewMode.NORMAL
    private var layoutTvHeader: View? = null
    private var layoutTvBottomOverlay: View? = null
    private var txtTvZoomHint: TextView? = null
    private val tvHandler = Handler(Looper.getMainLooper())
    private val hideControlsRunnable = Runnable { hideControls() }
    private val hideZoomHintRunnable = Runnable { txtTvZoomHint?.visibility = View.GONE }
    private val imageList = ArrayList<File>()
    private lateinit var pagerAdapter: ImagePagerAdapter
    private var initialContentUri: Uri? = null

    // Mobile Swipe Cleaner Mode state
    private enum class PendingSwipeCleanerAction { NONE, DISABLE_MODE, FINISH_ACTIVITY }
    private var swipeCleanerContainer: FrameLayout? = null
    private var txtModeBadge: TextView? = null
    private var btnDisableSwipeCleaner: View? = null
    private var btnSwipeCleanerGuide: View? = null
    private var swipeCleanerController: SwipeCleanerOverlayController? = null
    private var lastBottomInsetPx: Int = 0
    private var isSwipeCleanerDialogOpen: Boolean = false
    private var pendingSwipeCleanerAction: PendingSwipeCleanerAction = PendingSwipeCleanerAction.NONE
    private val swipeCleanerCardDisposables = WeakHashMap<ImageView, Disposable>()
    private val swipeCleanerCardJobs = WeakHashMap<ImageView, Job>()
    private val swipeCleanerCardItemIds = WeakHashMap<ImageView, String>()

    private val swipeCleanerReviewLauncher = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            val token = result.data?.getStringExtra(SwipeCleanerReviewActivity.EXTRA_SESSION_TOKEN)
            if (!token.isNullOrEmpty()) {
                val reviewResult = SwipeCleanerReviewCache.consumeResult(token)
                if (reviewResult != null) {
                    if (reviewResult.deletedIds.isNotEmpty()) {
                        var removedAny = false
                        val iter = imageList.iterator()
                        while (iter.hasNext()) {
                            if (iter.next().absolutePath in reviewResult.deletedIds) {
                                iter.remove()
                                removedAny = true
                            }
                        }
                        if (removedAny) {
                            pagerAdapter.notifyDataSetChanged()
                        }
                    }
                    if (imageList.isEmpty()) {
                        pendingSwipeCleanerAction = PendingSwipeCleanerAction.NONE
                        finish()
                        return@registerForActivityResult
                    }
                    swipeCleanerController?.applyReviewResult(
                        reviewResult.remainingQueuedIds,
                        reviewResult.deletedIds
                    )
                }
            }
            val pending = pendingSwipeCleanerAction
            pendingSwipeCleanerAction = PendingSwipeCleanerAction.NONE
            if (pending != PendingSwipeCleanerAction.NONE && (swipeCleanerController?.getQueuedCount() ?: 0) == 0) {
                when (pending) {
                    PendingSwipeCleanerAction.DISABLE_MODE -> disableSwipeCleanerMode(showToast = true)
                    PendingSwipeCleanerAction.FINISH_ACTIVITY -> finish()
                    PendingSwipeCleanerAction.NONE -> Unit
                }
            }
        } else {
            pendingSwipeCleanerAction = PendingSwipeCleanerAction.NONE
        }
    }

    private val destPickerLauncher = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val data = result.data
        if (result.resultCode == RESULT_OK && data != null) {
            ViewerTransferHelper.handlePickerResult(this, data)
            showTransferDialog()
        }
    }

    private val coilLoader: ImageLoader
        get() = SingletonImageLoader.get(this)

    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(LocaleHelper.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeHelper.applyTheme(this)
        super.onCreate(savedInstanceState)
        // Always keep the dark viewer backdrop regardless of system Light Mode or TV theme overlays.
        window.setBackgroundDrawable(ColorDrawable(VIEWER_BG_COLOR))
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT)
        )
        isTv = DeviceUtils.isTvDevice(this)
        setContentView(
            if (isTv) R.layout.activity_image_viewer_tv
            else R.layout.activity_image_viewer
        )

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main)) { _, insets ->
            val sb = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            val tvSafeH = if (isTv) resources.getDimensionPixelSize(R.dimen.tv_safe_horizontal) else 0
            val padL = maxOf(tvSafeH, sb.left)
            val padR = maxOf(tvSafeH, sb.right)
            findViewById<View>(R.id.toolbar)?.setPadding(sb.left, sb.top, sb.right, 0)
            findViewById<View>(R.id.layoutTvHeader)?.setPadding(padL, sb.top, padR, 0)
            findViewById<View>(R.id.layoutPhotoActions)?.setPadding(sb.left, 12, sb.right, sb.bottom + 12)
            findViewById<View>(R.id.tvControlBar)?.setPadding(padL, 12, padR, sb.bottom + 12)
            lastBottomInsetPx = sb.bottom
            swipeCleanerController?.applyBottomInsets(sb.bottom)
            WindowInsetsCompat.CONSUMED
        }

        viewPager = findViewById(R.id.viewPager)
        txtTitle = findViewById(R.id.txtTitle)
        txtInfo = findViewById(R.id.txtInfo)
        layoutTvHeader = findViewById(R.id.layoutTvHeader)
        layoutTvBottomOverlay = findViewById(R.id.layoutTvBottomOverlay)
        txtTvZoomHint = findViewById(R.id.txtTvZoomHint)
        swipeCleanerContainer = findViewById(R.id.swipeCleanerContainer)
        txtModeBadge = findViewById(R.id.txtModeBadge)
        btnDisableSwipeCleaner = findViewById(R.id.btnDisableSwipeCleaner)
        btnSwipeCleanerGuide = findViewById(R.id.btnSwipeCleanerGuide)

        findViewById<View>(R.id.btnBack)?.setOnClickListener {
            if (isTv) resetHideTimer()
            if (editState.isEditMode || isSwipeCleanerActive()) {
                handleBackRequest()
            } else {
                finish()
            }
        }
        btnDisableSwipeCleaner?.setOnClickListener {
            resetHideTimer()
            requestDisableSwipeCleanerMode()
        }
        btnSwipeCleanerGuide?.setOnClickListener {
            resetHideTimer()
            showSwipeCleanerGuide()
        }
        findViewById<View>(R.id.btnInfo)?.setOnClickListener {
            resetHideTimer()
            showImageInfo()
        }
        findViewById<View>(R.id.btnMore)?.setOnClickListener {
            resetHideTimer()
            showOverflowMenu(it)
        }

        textStyleBarController = TextStyleBarController(
            activity = this,
            rootBar = findViewById(R.id.layoutTextStyleBar),
            getActiveOverlay = { getActiveHolder()?.drawingOverlay }
        )
        drawStyleBarController = DrawStyleBarController(
            activity = this,
            rootBar = findViewById(R.id.layoutDrawStyleBar),
            getActiveOverlay = { getActiveHolder()?.drawingOverlay }
        )

        btnRotateLeft = findViewById(R.id.btnRotateLeft)
        btnRotateRight = findViewById(R.id.btnRotateRight)

        if (isTv) {
            btnEditMode = findViewById(R.id.btnEditModeTv)
            btnExitEditMode = findViewById(R.id.btnExitEditModeTv)
            btnDrawToggle = findViewById(R.id.btnDrawToggleTv)
            btnCropToggle = findViewById(R.id.btnCropToggleTv)
            btnTextToggle = findViewById(R.id.btnTextToggleTv)
            btnImageSave = findViewById(R.id.btnImageSaveTv)
            btnEditToolUndo = findViewById(R.id.btnEditToolUndoTv)
            btnEditToolCancel = findViewById(R.id.btnEditToolCancelTv)
            btnEditToolDone = findViewById(R.id.btnEditToolDoneTv)
            setupTvControls()
        } else {
            btnEditMode = findViewById(R.id.btnEditMode)
            btnExitEditMode = findViewById(R.id.btnExitEditMode)
            btnDrawToggle = findViewById(R.id.btnDrawToggle)
            btnCropToggle = findViewById(R.id.btnCropToggle)
            btnTextToggle = findViewById(R.id.btnTextToggle)
            btnImageSave = findViewById(R.id.btnImageSave)
            btnEditToolUndo = findViewById(R.id.btnEditToolUndo)
            btnEditToolCancel = findViewById(R.id.btnEditToolCancel)
            btnEditToolDone = findViewById(R.id.btnEditToolDone)
            setupMobileControls()
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                handleBackRequest()
            }
        })

        setupViewer()
        if (isFinishing) return
        val savedEditMode = savedInstanceState?.getBoolean(KEY_IS_EDIT_MODE, false) ?: false
        if (savedEditMode && !isSwipeCleanerActive()) {
            val isGif = getCurrentFile()?.extension.equals("gif", ignoreCase = true)
            editState.restore(savedEditMode = true, isImage = true, isGif = isGif)
            updateEditControlsVisibility(isGif)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(KEY_IS_EDIT_MODE, editState.isEditMode)
    }

    companion object {
        private const val KEY_IS_EDIT_MODE = "key_is_edit_mode"
        private const val VIEWER_BG_COLOR = 0xFF0D0D1A.toInt()
        private const val PROGRESS_DELAY_MS = 150L
        private const val TV_PAN_STEP_PX = 80f
        private const val TV_ZOOM_FACTOR = 1.25f
        private const val TV_ZOOM_HINT_DURATION_MS = 2200L
    }

    override fun onResume() {
        super.onResume()
        if (controlsVisible && !editState.isEditMode) {
            resetHideTimer()
        }
    }

    override fun onPause() {
        tvHandler.removeCallbacks(hideControlsRunnable)
        tvHandler.removeCallbacks(hideZoomHintRunnable)
        txtTvZoomHint?.animate()?.cancel()
        super.onPause()
    }

    override fun onDestroy() {
        tvHandler.removeCallbacks(hideControlsRunnable)
        tvHandler.removeCallbacks(hideZoomHintRunnable)
        txtTvZoomHint?.animate()?.cancel()
        swipeCleanerCardDisposables.values.forEach { it.dispose() }
        swipeCleanerCardDisposables.clear()
        swipeCleanerCardJobs.values.forEach { it.cancel() }
        swipeCleanerCardJobs.clear()
        swipeCleanerCardItemIds.clear()
        if (::viewPager.isInitialized) {
            try {
                // Detaching adapter triggers onViewRecycled for every attached ViewHolder (active + offscreen)
                viewPager.adapter = null
            } catch (e: Exception) {
                GoRoLog.w("ImageViewerActivity", "onDestroy: adapter cleanup failed: ${e.message}")
            }
        }
        super.onDestroy()
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        viewPager.post { getActiveHolder()?.zoomController?.fitImageToView() }
    }

    private fun getCurrentFile(): File? = imageList.getOrNull(viewPager.currentItem)

    private fun getActiveHolder(): ImagePagerAdapter.PageViewHolder? {
        val rv = viewPager.getChildAt(0) as? RecyclerView ?: return null
        return rv.findViewHolderForAdapterPosition(viewPager.currentItem) as? ImagePagerAdapter.PageViewHolder
    }

    private fun hasUnsavedEdits(): Boolean {
        val holder = getActiveHolder() ?: return false
        val rot = holder.zoomController?.rotationDegrees ?: 0f
        return holder.drawingOverlay.hasUnsavedEdits() || rot != 0f
    }

    private fun hasUncommittedToolChanges(): Boolean {
        val overlay = getActiveHolder()?.drawingOverlay ?: return false
        return when (editState.activeTool) {
            ImageViewerEditState.EditToolMode.DRAW -> overlay.hasUncommittedDrawChanges()
            ImageViewerEditState.EditToolMode.CROP -> overlay.hasUncommittedCropChanges()
            ImageViewerEditState.EditToolMode.TEXT -> overlay.hasUncommittedTextChanges()
            ImageViewerEditState.EditToolMode.NONE -> false
        }
    }

    private fun handleBackRequest() {
        if (isSwipeCleanerActive()) {
            val queuedCount = swipeCleanerController?.getQueuedCount() ?: 0
            if (queuedCount > 0) {
                pauseAutoHideForDialog()
                SwipeCleanerGuideDialog.showPendingDeleteGuardDialog(
                    context = this,
                    queuedCount = queuedCount,
                    onReview = {
                        resumeAutoHideAfterDialog()
                        pendingSwipeCleanerAction = PendingSwipeCleanerAction.FINISH_ACTIVITY
                        launchSwipeCleanerReview(swipeCleanerController?.getQueuedItems().orEmpty())
                    },
                    onDiscard = {
                        resumeAutoHideAfterDialog()
                        swipeCleanerController?.clearQueue()
                        finish()
                    },
                    onCancel = {
                        resumeAutoHideAfterDialog()
                    }
                )
                return
            }
            finish()
            return
        }
        if (isTv && !editState.isEditMode) {
            when (TvImageKeyPolicy.resolveBackAction(tvViewMode, controlsVisible, isEditMode = false)) {
                TvImageKeyPolicy.TvKeyAction.HIDE_CONTROLS -> {
                    hideControls()
                    return
                }
                TvImageKeyPolicy.TvKeyAction.ENTER_ZOOM_MODE -> {
                    tvViewMode = TvImageKeyPolicy.TvViewMode.ZOOM
                    showZoomHint(R.string.tv_zoom_mode_hint)
                    return
                }
                TvImageKeyPolicy.TvKeyAction.RESET_AND_EXIT_ZOOM -> {
                    getActiveHolder()?.zoomController?.reset()
                    tvViewMode = TvImageKeyPolicy.TvViewMode.NORMAL
                    hideZoomHint()
                    return
                }
                TvImageKeyPolicy.TvKeyAction.FINISH -> {
                    finish()
                    return
                }
                else -> Unit
            }
        }
        when (editState.decideBackAction(hasUnsavedEdits(), hasUncommittedToolChanges())) {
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
                    onSave = { promptSaveImage(finishAfterSave = false) },
                    onDiscard = {
                        clearActiveEdits()
                        exitEditMode()
                    }
                )
            }
            ImageViewerEditState.BackAction.EXIT_EDIT_MODE -> {
                clearActiveEdits()
                exitEditMode()
            }
            ImageViewerEditState.BackAction.PROMPT_SAVE_OR_DISCARD_FINISH -> {
                ImageSaveDialog.showUnsavedChangesDialog(
                    activity = this,
                    onSave = { promptSaveImage(finishAfterSave = true) },
                    onDiscard = {
                        clearActiveEdits()
                        finish()
                    }
                )
            }
            ImageViewerEditState.BackAction.FINISH_ACTIVITY -> finish()
        }
    }

    private fun toggleEditMode() {
        val file = getCurrentFile() ?: return
        val isGif = file.extension.equals("gif", ignoreCase = true)
        if (!editState.isEditMode) {
            if (editState.enterEditMode(isImage = true, isGif = isGif)) {
                tvHandler.removeCallbacks(hideControlsRunnable)
                if (isTv) {
                    tvViewMode = TvImageKeyPolicy.TvViewMode.NORMAL
                    hideZoomHint()
                }
                if (!controlsVisible) showControls()
                updateEditControlsVisibility(isGif)
                if (isTv) btnDrawToggle.requestFocus()
            }
        } else {
            handleBackRequest()
        }
    }

    private fun exitEditMode() {
        editState.exitEditMode()
        val isGif = getCurrentFile()?.extension.equals("gif", ignoreCase = true)
        updateEditControlsVisibility(isGif)
        resetHideTimer()
    }

    private fun updateEditControlsVisibility(isGif: Boolean) {
        val editBtnVis = if (editState.isEditButtonVisible(isImage = true, isGif = isGif)) View.VISIBLE else View.GONE
        val exitEditVis = if (editState.isExitEditButtonVisible(isImage = true, isGif = isGif)) View.VISIBLE else View.GONE
        val inEdit = editState.areEditControlsVisible(isImage = true, isGif = isGif)
        val activeTool = editState.activeTool
        val inTool = inEdit && activeTool != ImageViewerEditState.EditToolMode.NONE

        val drawVis = if (inEdit && (!inTool || activeTool == ImageViewerEditState.EditToolMode.DRAW)) View.VISIBLE else View.GONE
        val cropVis = if (inEdit && (!inTool || activeTool == ImageViewerEditState.EditToolMode.CROP)) View.VISIBLE else View.GONE
        val textVis = if (inEdit && (!inTool || activeTool == ImageViewerEditState.EditToolMode.TEXT)) View.VISIBLE else View.GONE
        val saveVis = if (inEdit && !inTool) View.VISIBLE else View.GONE
        val rotateVis = if (!isGif && !inTool) View.VISIBLE else View.GONE
        val undoVis = if (inEdit) View.VISIBLE else View.GONE
        val toolActionVis = if (inTool) View.VISIBLE else View.GONE

        val focused = if (isTv) currentFocus else null

        btnEditMode.visibility = editBtnVis
        btnExitEditMode.visibility = exitEditVis
        btnDrawToggle.visibility = drawVis
        btnCropToggle.visibility = cropVis
        btnTextToggle.visibility = textVis
        btnImageSave.visibility = saveVis
        btnRotateLeft?.visibility = rotateVis
        btnRotateRight?.visibility = rotateVis
        btnEditToolUndo.visibility = undoVis
        btnEditToolCancel.visibility = toolActionVis
        btnEditToolDone.visibility = toolActionVis

        if (isTv && focused != null) {
            val isEditFocus = focused === btnEditMode || focused === btnExitEditMode ||
                focused === btnDrawToggle || focused === btnCropToggle ||
                focused === btnTextToggle || focused === btnImageSave ||
                focused === btnEditToolUndo || focused === btnEditToolCancel ||
                focused === btnEditToolDone || focused === btnRotateLeft || focused === btnRotateRight
            if (isEditFocus && focused.visibility != View.VISIBLE) {
                when {
                    inTool -> btnEditToolDone.requestFocus()
                    inEdit -> btnDrawToggle.requestFocus()
                    editBtnVis == View.VISIBLE -> btnEditMode.requestFocus()
                    else -> findViewById<View>(R.id.btnZoomIn)?.requestFocus()
                        ?: findViewById<View>(R.id.btnBack)?.requestFocus()
                }
            }
        }

        updateSaveAndUndoIndicators()
    }

    private fun updateSaveAndUndoIndicators() {
        val unsaved = hasUnsavedEdits()
        if (isTv) {
            btnImageSave.isActivated = unsaved
        } else {
            btnImageSave.setBackgroundResource(
                if (unsaved) R.drawable.bg_btn_save_unsaved_red else R.drawable.bg_btn_tool_active_green
            )
        }

        val overlay = getActiveHolder()?.drawingOverlay
        val canUndo = when (editState.activeTool) {
            ImageViewerEditState.EditToolMode.DRAW -> overlay?.canUndoDraw() == true
            ImageViewerEditState.EditToolMode.CROP -> overlay?.canUndoCrop() == true
            ImageViewerEditState.EditToolMode.TEXT -> overlay?.canUndoText() == true
            ImageViewerEditState.EditToolMode.NONE -> editState.canUndoMain()
        }
        btnEditToolUndo.isEnabled = canUndo
        btnEditToolUndo.alpha = if (canUndo) 1.0f else 0.4f
    }

    private fun clearActiveEdits() {
        val holder = getActiveHolder() ?: return
        holder.drawingOverlay.isDrawingMode = false
        holder.drawingOverlay.isCropMode = false
        holder.drawingOverlay.isTextMode = false
        holder.drawingOverlay.clearDrawing()
        holder.drawingOverlay.visibility = View.GONE
        holder.zoomController?.reset()
        editState.clearCommittedOps()
        drawStyleBarController.hide()
        textStyleBarController.hide()
        syncEditButtonStates(holder.drawingOverlay)
        viewPager.isUserInputEnabled = true
        updateSaveAndUndoIndicators()
    }

    private fun syncEditButtonStates(overlay: DrawingOverlayView?) {
        val drawActive = overlay?.isDrawingMode == true
        val cropActive = overlay?.isCropMode == true
        val textActive = overlay?.isTextMode == true

        btnDrawToggle.isSelected = drawActive
        btnDrawToggle.isActivated = drawActive
        btnCropToggle.isSelected = cropActive
        btnCropToggle.isActivated = cropActive
        btnTextToggle.isSelected = textActive
        btnTextToggle.isActivated = textActive

        if (!isTv) {
            btnDrawToggle.setBackgroundResource(
                if (drawActive) R.drawable.bg_btn_tool_active_green else R.drawable.bg_btn_accent_rounded
            )
            btnCropToggle.setBackgroundResource(
                if (cropActive) R.drawable.bg_btn_tool_active_green else R.drawable.bg_btn_accent_rounded
            )
            btnTextToggle.setBackgroundResource(
                if (textActive) R.drawable.bg_btn_tool_active_green else R.drawable.bg_btn_accent_rounded
            )
        }
    }

    private fun applyRotate(delta: Float, recordOp: Boolean = true) {
        val holder = getActiveHolder() ?: return
        holder.zoomController?.rotateBy(delta)
        holder.drawingOverlay.rotateAllLayers(delta)
        if (recordOp && editState.isEditMode && editState.activeTool == ImageViewerEditState.EditToolMode.NONE) {
            editState.pushCommittedOp(CommittedEditOp.RotateOp(delta))
        }
        updateOverlayState(holder.drawingOverlay)
    }

    private fun updatePagerSwipeLock() {
        val holder = getActiveHolder()
        val overlay = holder?.drawingOverlay
        val isEditActive = overlay != null && (overlay.isDrawingMode || overlay.isCropMode || overlay.isTextMode)
        viewPager.isUserInputEnabled = !isEditActive && !hasUnsavedEdits()
    }

    private fun setupMobileControls() {
        btnRotateLeft?.setOnClickListener {
            resetHideTimer()
            applyRotate(-90f)
        }
        btnRotateRight?.setOnClickListener {
            resetHideTimer()
            applyRotate(90f)
        }
        btnEditMode.setOnClickListener { toggleEditMode() }
        btnExitEditMode.setOnClickListener { handleBackRequest() }
        btnDrawToggle.setOnClickListener { toggleDrawMode() }
        btnCropToggle.setOnClickListener { toggleCropMode() }
        btnTextToggle.setOnClickListener { toggleTextMode() }
        btnImageSave.setOnClickListener { promptSaveImage() }
        btnEditToolUndo.setOnClickListener { handleUndoAction() }
        btnEditToolCancel.setOnClickListener { handleBackRequest() }
        btnEditToolDone.setOnClickListener { commitActiveToolSession() }
        // Show controls briefly on open, then auto-hide into clean full-screen mode
        showControls()
    }

    private fun setupTvControls() {
        findViewById<View>(R.id.btnZoomIn)?.setOnClickListener {
            // Pressing Zoom icon hides all controls immediately and enters clean ZOOM mode
            val controller = getActiveHolder()?.zoomController
            hideControls()
            tvViewMode = TvImageKeyPolicy.TvViewMode.ZOOM
            if (controller != null && !controller.isZoomedIn) {
                controller.zoomBy(TV_ZOOM_FACTOR)
            }
            showZoomHint(R.string.tv_zoom_mode_hint)
        }
        btnRotateLeft?.setOnClickListener {
            resetHideTimer()
            applyRotate(-90f)
        }
        btnRotateRight?.setOnClickListener {
            resetHideTimer()
            applyRotate(90f)
        }
        findViewById<View>(R.id.btnFitReset)?.setOnClickListener {
            resetHideTimer()
            getActiveHolder()?.zoomController?.reset()
            tvViewMode = TvImageKeyPolicy.TvViewMode.NORMAL
            hideZoomHint()
            updatePagerSwipeLock()
        }
        btnEditMode.setOnClickListener { toggleEditMode() }
        btnExitEditMode.setOnClickListener { handleBackRequest() }
        btnDrawToggle.setOnClickListener { toggleDrawMode() }
        btnCropToggle.setOnClickListener { toggleCropMode() }
        btnTextToggle.setOnClickListener { toggleTextMode() }
        btnImageSave.setOnClickListener { promptSaveImage() }
        btnEditToolUndo.setOnClickListener { handleUndoAction() }
        btnEditToolCancel.setOnClickListener { handleBackRequest() }
        btnEditToolDone.setOnClickListener { commitActiveToolSession() }

        // Show controls briefly on open, then auto-hide into clean full-screen mode
        (viewPager.getChildAt(0) as? RecyclerView)?.apply {
            isFocusable = false
            isFocusableInTouchMode = false
        }
        viewPager.isFocusable = false
        viewPager.isFocusableInTouchMode = false
        showControls()
    }

    private fun isFocusInTvOverlays(): Boolean {
        val focused = currentFocus ?: return false
        var p: android.view.ViewParent? = focused.parent
        while (p != null) {
            if (p === layoutTvHeader || p === layoutTvBottomOverlay) return true
            p = p.parent
        }
        return false
    }

    private fun toggleControls() {
        if (controlsVisible) {
            hideControls()
        } else {
            showControls()
        }
    }

    private fun showControls() {
        controlsVisible = true
        if (isTv) {
            hideZoomHint()
            layoutTvHeader?.visibility = View.VISIBLE
            layoutTvBottomOverlay?.visibility = View.VISIBLE
        } else {
            findViewById<View>(R.id.toolbar)?.visibility = View.VISIBLE
            if (isSwipeCleanerActive()) {
                findViewById<View>(R.id.layoutPhotoActions)?.visibility = View.GONE
                swipeCleanerController?.setControlsVisible(true, animate = true)
            } else {
                findViewById<View>(R.id.layoutPhotoActions)?.visibility = View.VISIBLE
            }
        }
        WindowCompat.getInsetsController(window, window.decorView)
            .show(WindowInsetsCompat.Type.systemBars())
        if (isTv) {
            val target = findViewById<View>(R.id.btnZoomIn)?.takeIf { it.visibility == View.VISIBLE }
                ?: findViewById<View>(R.id.btnRotateLeft)?.takeIf { it.visibility == View.VISIBLE }
                ?: findViewById<View>(R.id.btnBack)
            if (target != null && !isFocusInTvOverlays()) {
                // Post so focus transfers reliably after overlays transition from GONE -> VISIBLE
                target.post {
                    if (controlsVisible && !isFocusInTvOverlays()) {
                        target.requestFocus()
                    }
                }
            }
        }
        resetHideTimer()
    }

    private fun hideControls() {
        if (editState.isEditMode || isSwipeCleanerDialogOpen) return
        tvHandler.removeCallbacks(hideControlsRunnable)
        controlsVisible = false
        if (isTv) {
            if (isFocusInTvOverlays()) {
                currentFocus?.clearFocus()
            }
            layoutTvHeader?.visibility = View.GONE
            layoutTvBottomOverlay?.visibility = View.GONE
        } else {
            findViewById<View>(R.id.toolbar)?.visibility = View.GONE
            if (isSwipeCleanerActive()) {
                swipeCleanerController?.setControlsVisible(false, animate = true)
            } else {
                findViewById<View>(R.id.layoutPhotoActions)?.visibility = View.GONE
            }
        }
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.systemBars())
    }

    private fun resetHideTimer() {
        tvHandler.removeCallbacks(hideControlsRunnable)
        if (!controlsVisible || editState.isEditMode || isSwipeCleanerDialogOpen) return
        val delayMs = ControlsTimeoutManager.loadDurationMs(this)
        tvHandler.postDelayed(hideControlsRunnable, delayMs)
    }

    private fun pauseAutoHideForDialog() {
        isSwipeCleanerDialogOpen = true
        tvHandler.removeCallbacks(hideControlsRunnable)
    }

    private fun resumeAutoHideAfterDialog() {
        isSwipeCleanerDialogOpen = false
        resetHideTimer()
    }

    private fun showZoomHint(textRes: Int) {
        val hintView = txtTvZoomHint ?: return
        tvHandler.removeCallbacks(hideZoomHintRunnable)
        hintView.animate().cancel()
        hintView.setText(textRes)
        hintView.alpha = 0f
        hintView.visibility = View.VISIBLE
        hintView.animate().alpha(1f).setDuration(160L).start()
        hintView.announceForAccessibility(hintView.text)
        tvHandler.postDelayed(hideZoomHintRunnable, TV_ZOOM_HINT_DURATION_MS)
    }

    private fun hideZoomHint() {
        tvHandler.removeCallbacks(hideZoomHintRunnable)
        val hintView = txtTvZoomHint ?: return
        hintView.animate().cancel()
        hintView.visibility = View.GONE
        hintView.alpha = 1f
    }

    private fun navigatePrev() {
        val current = viewPager.currentItem
        if (current > 0) {
            viewPager.setCurrentItem(current - 1, false)
        }
    }

    private fun navigateNext() {
        val current = viewPager.currentItem
        if (current < imageList.lastIndex) {
            viewPager.setCurrentItem(current + 1, false)
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (!isTv) return super.onKeyDown(keyCode, event)

        // Let onBackPressedDispatcher handle KEYCODE_BACK cleanly in one place (no double-dispatch).
        if (keyCode == KeyEvent.KEYCODE_BACK) {
            return super.onKeyDown(keyCode, event)
        }

        val mappedKey = when (keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> TvImageKeyPolicy.TvKey.LEFT
            KeyEvent.KEYCODE_DPAD_RIGHT -> TvImageKeyPolicy.TvKey.RIGHT
            KeyEvent.KEYCODE_DPAD_UP -> TvImageKeyPolicy.TvKey.UP
            KeyEvent.KEYCODE_DPAD_DOWN -> TvImageKeyPolicy.TvKey.DOWN
            KeyEvent.KEYCODE_DPAD_CENTER -> TvImageKeyPolicy.TvKey.CENTER
            KeyEvent.KEYCODE_ENTER -> TvImageKeyPolicy.TvKey.ENTER
            KeyEvent.KEYCODE_MENU -> TvImageKeyPolicy.TvKey.MENU
            else -> TvImageKeyPolicy.TvKey.OTHER
        }

        if (controlsVisible && mappedKey != TvImageKeyPolicy.TvKey.OTHER) {
            resetHideTimer()
        }

        val zoomOut = 1f / TV_ZOOM_FACTOR
        val isRepeat = (event?.repeatCount ?: 0) > 0

        return when (TvImageKeyPolicy.resolveKeyAction(mappedKey, tvViewMode, controlsVisible, editState.isEditMode)) {
            TvImageKeyPolicy.TvKeyAction.NAV_PREV -> { navigatePrev(); true }
            TvImageKeyPolicy.TvKeyAction.NAV_NEXT -> { navigateNext(); true }
            TvImageKeyPolicy.TvKeyAction.SHOW_CONTROLS -> {
                if (!isRepeat) showControls()
                true
            }
            TvImageKeyPolicy.TvKeyAction.ZOOM_IN -> {
                getActiveHolder()?.zoomController?.zoomBy(TV_ZOOM_FACTOR)
                true
            }
            TvImageKeyPolicy.TvKeyAction.ZOOM_OUT -> {
                getActiveHolder()?.zoomController?.zoomBy(zoomOut)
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
                getActiveHolder()?.zoomController?.panBy(TV_PAN_STEP_PX, 0f)
                true
            }
            TvImageKeyPolicy.TvKeyAction.PAN_RIGHT -> {
                getActiveHolder()?.zoomController?.panBy(-TV_PAN_STEP_PX, 0f)
                true
            }
            TvImageKeyPolicy.TvKeyAction.PAN_UP -> {
                getActiveHolder()?.zoomController?.panBy(0f, TV_PAN_STEP_PX)
                true
            }
            TvImageKeyPolicy.TvKeyAction.PAN_DOWN -> {
                getActiveHolder()?.zoomController?.panBy(0f, -TV_PAN_STEP_PX)
                true
            }
            TvImageKeyPolicy.TvKeyAction.CONSUME_NO_OP -> true
            TvImageKeyPolicy.TvKeyAction.HIDE_CONTROLS,
            TvImageKeyPolicy.TvKeyAction.RESET_AND_EXIT_ZOOM,
            TvImageKeyPolicy.TvKeyAction.HANDLE_EDIT_BACK,
            TvImageKeyPolicy.TvKeyAction.FINISH -> {
                handleBackRequest()
                true
            }
            TvImageKeyPolicy.TvKeyAction.PASS_TO_SUPER -> super.onKeyDown(keyCode, event)
        }
    }

    private fun setupViewer() {
        val filePath = intent.getStringExtra(FileViewerRouter.EXTRA_FILE_PATH) ?: run {
            finish(); return
        }
        val fileName = intent.getStringExtra(FileViewerRouter.EXTRA_FILE_NAME)
            ?: File(filePath).name.ifBlank { getString(R.string.image_3) }
        initialContentUri = intent.getStringExtra(FileViewerRouter.EXTRA_CONTENT_URI)?.let { Uri.parse(it) }

        val initialFile = if (SafTreeManager.isSafPath(filePath)) SafFile(filePath) else File(filePath)
        txtTitle.text = fileName
        imageList.clear()
        imageList.add(initialFile)

        pagerAdapter = ImagePagerAdapter(
            files = imageList,
            coilLoader = coilLoader,
            scope = lifecycleScope,
            initialFilePath = filePath,
            initialContentUri = initialContentUri,
            onMetadataReady = { position, width, height, fileSize ->
                if (!isSwipeCleanerActive() && position == viewPager.currentItem) {
                    val file = imageList.getOrNull(position)
                    val extLower = file?.extension?.lowercase().orEmpty()
                    val badge = if (DngDecodeHelper.isRawExtension(extLower)) "  \u2022  ${extLower.uppercase()}" else ""
                    val sizeText = ImageInfoFormatter.formatFileSize(fileSize)
                    val sizePart = if (!sizeText.isNullOrBlank()) "  \u2022  $sizeText" else ""
                    txtInfo.text = "$width \u00d7 $height$sizePart$badge"
                    txtInfo.visibility = View.VISIBLE
                }
            },
            onOverlayBound = { overlay ->
                overlay.onToolSessionStateChanged = { updateSaveAndUndoIndicators() }
                textStyleBarController.bindOverlayCallbacks(overlay)
            },
            onSingleTap = {
                if (!isTv) toggleControls()
            },
            onLongPress = {
                if (!isTv) showTransferDialog()
            }
        )

        viewPager.adapter = pagerAdapter
        viewPager.offscreenPageLimit = 1
        viewPager.registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
            override fun onPageSelected(position: Int) {
                super.onPageSelected(position)
                updateHeaderForPosition(position)
            }
        })

        updateHeaderForPosition(0)
        if (!isTv) {
            updateSwipeCleanerModeBadge()
            if (SwipeCleanerPreferences.isImageViewerEnabled(this)) {
                if (isSwipeCleanerEligible()) {
                    enterSwipeCleanerMode(persistPreference = false, showOpenedToast = true)
                } else {
                    Toast.makeText(this, R.string.swipe_cleaner_ineligible_toast, Toast.LENGTH_SHORT).show()
                }
            }
        }
        discoverSiblingImages(initialFile)
    }

    private fun updateHeaderForPosition(position: Int) {
        if (isSwipeCleanerActive()) return
        val file = imageList.getOrNull(position) ?: return
        txtTitle.text = file.name
        val isNewPage = lastSelectedPath != null && lastSelectedPath != file.absolutePath
        lastSelectedPath = file.absolutePath
        if (isNewPage) {
            editState.onPageChanged()
            drawStyleBarController.hide()
            textStyleBarController.hide()
            syncEditButtonStates(null)
            viewPager.isUserInputEnabled = true
            if (isTv) {
                tvViewMode = TvImageKeyPolicy.TvViewMode.NORMAL
                hideZoomHint()
                getActiveHolder()?.zoomController?.reset()
            }
        }
        val isGif = file.extension.equals("gif", ignoreCase = true)
        updateEditControlsVisibility(isGif)
    }

    private fun discoverSiblingImages(initialFile: File) {
        if (initialContentUri != null && !SafTreeManager.isSaf(this, initialFile)) return
        if (initialFile.absolutePath.startsWith(cacheDir.absolutePath)) return

        val parentDir = initialFile.parentFile ?: return
        lifecycleScope.launch(Dispatchers.IO) {
            val isSaf = SafTreeManager.isSaf(this@ImageViewerActivity, initialFile)
            val rawFiles = try {
                if (isSaf) {
                    SafTreeManager.listFiles(this@ImageViewerActivity, parentDir.absolutePath)
                } else {
                    parentDir.listFiles()?.toList() ?: emptyList()
                }
            } catch (_: Throwable) {
                emptyList()
            }

            val siblings = rawFiles.filter { candidate ->
                !candidate.isDirectory && candidate.extension.lowercase() in FileViewerRouter.IMAGE_EXTENSIONS
            }.sortedWith(NaturalSort.byName { it.name })

            if (siblings.size <= 1) return@launch
            val targetIdx = siblings.indexOfFirst { it.absolutePath == initialFile.absolutePath }
            if (targetIdx < 0) return@launch

            withContext(Dispatchers.Main) {
                if (isFinishing || isDestroyed) return@withContext
                // Insert siblings around the existing initial item without rebinding the active ViewHolder
                val before = siblings.subList(0, targetIdx)
                val after = siblings.subList(targetIdx + 1, siblings.size)
                if (before.isNotEmpty()) {
                    imageList.addAll(0, before)
                    pagerAdapter.notifyItemRangeInserted(0, before.size)
                }
                if (after.isNotEmpty()) {
                    val insertPos = imageList.size
                    imageList.addAll(after)
                    pagerAdapter.notifyItemRangeInserted(insertPos, after.size)
                }
                viewPager.setCurrentItem(targetIdx, false)
                if (isSwipeCleanerActive()) {
                    swipeCleanerController?.reconcileItems(buildSwipeCleanerItems())
                }
            }
        }
    }

    private fun updateOverlayState(overlay: DrawingOverlayView) {
        val isEditActive = overlay.isDrawingMode || overlay.isCropMode || overlay.isTextMode
        overlay.visibility = if (isEditActive || overlay.hasUnsavedEdits()) View.VISIBLE else View.GONE
        syncEditButtonStates(overlay)
        updatePagerSwipeLock()
        val isGif = getCurrentFile()?.extension.equals("gif", ignoreCase = true)
        updateEditControlsVisibility(isGif)

        if (overlay.isDrawingMode) {
            drawStyleBarController.show()
        } else {
            drawStyleBarController.hide()
        }

        if (overlay.isTextMode) {
            textStyleBarController.bindOverlayCallbacks(overlay)
            textStyleBarController.show()
        } else {
            textStyleBarController.hide()
        }
    }

    private fun toggleDrawMode() {
        val overlay = getActiveHolder()?.drawingOverlay ?: return
        if (editState.isToolActive(ImageViewerEditState.EditToolMode.DRAW)) return
        editState.enterTool(ImageViewerEditState.EditToolMode.DRAW)
        overlay.isDrawingMode = true
        overlay.isCropMode = false
        overlay.isTextMode = false
        overlay.beginDrawSession()
        Toast.makeText(this, R.string.drawing_mode, Toast.LENGTH_SHORT).show()
        updateOverlayState(overlay)
        if (isTv) btnEditToolDone.requestFocus()
    }

    private fun toggleCropMode() {
        val overlay = getActiveHolder()?.drawingOverlay ?: return
        if (editState.isToolActive(ImageViewerEditState.EditToolMode.CROP)) return
        editState.enterTool(ImageViewerEditState.EditToolMode.CROP)
        overlay.isCropMode = true
        overlay.isDrawingMode = false
        overlay.isTextMode = false
        overlay.beginCropSession()
        Toast.makeText(this, R.string.crop_mode_active, Toast.LENGTH_SHORT).show()
        updateOverlayState(overlay)
        if (isTv) btnEditToolDone.requestFocus()
    }

    private fun toggleTextMode() {
        val overlay = getActiveHolder()?.drawingOverlay ?: return
        if (editState.isToolActive(ImageViewerEditState.EditToolMode.TEXT)) return
        editState.enterTool(ImageViewerEditState.EditToolMode.TEXT)
        overlay.isTextMode = true
        overlay.isDrawingMode = false
        overlay.isCropMode = false
        overlay.beginTextSession()
        Toast.makeText(this, R.string.text_annot_mode_active, Toast.LENGTH_SHORT).show()
        updateOverlayState(overlay)
        if (isTv) btnEditToolDone.requestFocus()
    }

    private fun commitActiveToolSession() {
        val overlay = getActiveHolder()?.drawingOverlay ?: return
        val prevTool = editState.activeTool
        when (prevTool) {
            ImageViewerEditState.EditToolMode.DRAW -> {
                val count = overlay.commitDrawSession()
                if (count > 0) editState.pushCommittedOp(CommittedEditOp.DrawSessionOp(count))
                overlay.isDrawingMode = false
            }
            ImageViewerEditState.EditToolMode.CROP -> {
                val pair = overlay.commitCropSession()
                if (pair != null) editState.pushCommittedOp(CommittedEditOp.CropOp(pair.first, pair.second))
                overlay.isCropMode = false
            }
            ImageViewerEditState.EditToolMode.TEXT -> {
                val pair = overlay.commitTextSession()
                if (pair != null) editState.pushCommittedOp(CommittedEditOp.TextSessionOp(pair.first, pair.second))
                overlay.isTextMode = false
            }
            ImageViewerEditState.EditToolMode.NONE -> return
        }
        editState.exitTool()
        updateOverlayState(overlay)
        if (isTv) focusToolToggleButton(prevTool)
    }

    private fun discardActiveToolSession() {
        val overlay = getActiveHolder()?.drawingOverlay ?: return
        val prevTool = editState.activeTool
        when (prevTool) {
            ImageViewerEditState.EditToolMode.DRAW -> {
                overlay.cancelDrawSession()
                overlay.isDrawingMode = false
            }
            ImageViewerEditState.EditToolMode.CROP -> {
                overlay.cancelCropSession()
                overlay.isCropMode = false
            }
            ImageViewerEditState.EditToolMode.TEXT -> {
                overlay.cancelTextSession()
                overlay.isTextMode = false
            }
            ImageViewerEditState.EditToolMode.NONE -> return
        }
        editState.exitTool()
        updateOverlayState(overlay)
        if (isTv) focusToolToggleButton(prevTool)
    }

    private fun focusToolToggleButton(tool: ImageViewerEditState.EditToolMode) {
        when (tool) {
            ImageViewerEditState.EditToolMode.DRAW -> btnDrawToggle.requestFocus()
            ImageViewerEditState.EditToolMode.CROP -> btnCropToggle.requestFocus()
            ImageViewerEditState.EditToolMode.TEXT -> btnTextToggle.requestFocus()
            ImageViewerEditState.EditToolMode.NONE -> btnEditMode.requestFocus()
        }
    }

    private fun handleUndoAction() {
        val overlay = getActiveHolder()?.drawingOverlay ?: return
        when (editState.activeTool) {
            ImageViewerEditState.EditToolMode.DRAW -> overlay.undoDrawStroke()
            ImageViewerEditState.EditToolMode.CROP -> overlay.undoCropStep()
            ImageViewerEditState.EditToolMode.TEXT -> overlay.undoTextStep()
            ImageViewerEditState.EditToolMode.NONE -> {
                val op = editState.popCommittedOp() ?: return
                when (op) {
                    is CommittedEditOp.DrawSessionOp -> overlay.popCommittedDrawStrokes(op.countAdded)
                    is CommittedEditOp.CropOp -> overlay.setCommittedCropRect(op.previousCrop)
                    is CommittedEditOp.TextSessionOp -> overlay.restoreTextAnnotations(op.previousSnapshot)
                    is CommittedEditOp.RotateOp -> applyRotate(-op.deltaDegrees, recordOp = false)
                }
                updateOverlayState(overlay)
            }
        }
    }

    private fun promptSaveImage(finishAfterSave: Boolean = false) {
        val file = getCurrentFile() ?: return
        val holder = getActiveHolder() ?: return
        val uriOverride = if (file.absolutePath == intent.getStringExtra(FileViewerRouter.EXTRA_FILE_PATH)) {
            initialContentUri
        } else null
        val isNetwork = file.absolutePath.startsWith(cacheDir.absolutePath)

        ImageSaveDialog.showSavePrompt(
            activity = this,
            sourceFile = file,
            contentUriOverride = uriOverride,
            isNetwork = isNetwork
        ) { mode ->
            executeSave(file, holder, uriOverride, isNetwork, mode, forceJpg = false, finishAfterSave = finishAfterSave)
        }
    }

    private fun executeSave(
        file: File,
        holder: ImagePagerAdapter.PageViewHolder,
        uriOverride: Uri?,
        isNetwork: Boolean,
        mode: ImageSaveMode,
        forceJpg: Boolean,
        finishAfterSave: Boolean
    ) {
        lifecycleScope.launch {
            val result = ImageSaveHelper.saveEditedImage(
                context = this@ImageViewerActivity,
                coilLoader = coilLoader,
                sourceFile = file,
                contentUriOverride = uriOverride,
                isNetwork = isNetwork,
                drawingOverlay = holder.drawingOverlay,
                rotationDegrees = holder.zoomController?.rotationDegrees ?: 0f,
                saveMode = mode,
                forceJpg = forceJpg
            )
            if (isFinishing || isDestroyed) return@launch

            when (result) {
                is ImageSaveResult.Success -> {
                    val msg = if (result.replacedOriginal) {
                        getString(R.string.image_save_replaced_success, result.savedFileName)
                    } else {
                        getString(R.string.image_saved, result.savedFileName)
                    }
                    Toast.makeText(this@ImageViewerActivity, msg, Toast.LENGTH_LONG).show()
                    clearActiveEdits()
                    editState.onSaveSucceeded()
                    updateEditControlsVisibility(file.extension.equals("gif", ignoreCase = true))
                    if (result.replacedOriginal) {
                        // Evict cached bitmap so in-place rebind or immediate reopen never serves pre-edit pixels.
                        coilLoader.memoryCache?.clear()
                    }
                    if (finishAfterSave) {
                        finish()
                    } else if (result.replacedOriginal) {
                        holder.bind(file)
                    }
                }
                is ImageSaveResult.HeicEncoderFailed -> {
                    ImageSaveDialog.showHeicRuntimeFallbackPrompt(this@ImageViewerActivity) {
                        executeSave(file, holder, uriOverride, isNetwork, ImageSaveMode.SAVE_AS_COPY, forceJpg = true, finishAfterSave = finishAfterSave)
                    }
                }
                is ImageSaveResult.Error -> {
                    val msg = when {
                        result.isLowStorage -> getString(R.string.image_save_low_storage)
                        result.isPermissionDenied -> getString(R.string.image_save_permission_denied)
                        else -> getString(R.string.image_save_error, result.message)
                    }
                    Toast.makeText(this@ImageViewerActivity, msg, Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun showImageInfo() {
        val file = getActiveImageFile() ?: return
        val uriOverride = if (file.absolutePath == intent.getStringExtra(FileViewerRouter.EXTRA_FILE_PATH)) {
            initialContentUri
        } else null
        val isNetwork = file.absolutePath.startsWith(cacheDir.absolutePath)
        val holder = if (isSwipeCleanerActive()) null else getActiveHolder()
        pauseAutoHideForDialog()
        ImageInfoDialog.show(
            activity = this,
            file = file,
            contentUriOverride = uriOverride,
            isNetwork = isNetwork,
            fallbackWidth = holder?.decodedWidth ?: 0,
            fallbackHeight = holder?.decodedHeight ?: 0,
            onDismiss = { resumeAutoHideAfterDialog() }
        )
    }

    private fun showConvertToPdfDialog() {
        val file = getCurrentFile() ?: return
        val dialog = za.kilowatch.ultimatefilemanager.ui.ConvertToPdfDialog().apply {
            arguments = Bundle().apply {
                putString("original_filename", file.nameWithoutExtension)
                putString("image_path", file.absolutePath)
            }
        }
        dialog.show(supportFragmentManager, "ConvertToPdfDialog")
    }

    private fun showTransferDialog() {
        val file = getCurrentFile() ?: return
        ViewerTransferHelper.showTransferDialog(
            activity = this,
            fileName = file.name,
            srcLocalFile = file,
            srcShare = null,
            srcNetPath = null,
            onRequestPickDestination = {
                destPickerLauncher.launch(ViewerTransferHelper.createPickerIntent(this))
            },
            onMoveSuccess = { onCurrentFileRemoved() }
        )
    }

    private fun showOverflowMenu(anchor: View) {
        val file = getActiveImageFile() ?: getCurrentFile() ?: imageList.firstOrNull() ?: return
        val isNetwork = file.absolutePath.startsWith(cacheDir.absolutePath)
        val isGif = file.extension.equals("gif", ignoreCase = true)
        val uriOverride = if (file.absolutePath == intent.getStringExtra(FileViewerRouter.EXTRA_FILE_PATH)) {
            initialContentUri
        } else null
        val showSwipeCleanerMenu = !isTv && isSwipeCleanerEligible()

        val popupView = LayoutInflater.from(this).inflate(R.layout.popup_viewer_options_menu, null)
        ViewerFileActionsHelper.applyTvPopupMenuStyling(this, popupView, isTv)

        val popupWidth = ((if (showSwipeCleanerMenu) 252 else 220) * resources.displayMetrics.density).toInt()
        val popupWindow = PopupWindow(
            popupView,
            popupWidth,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            true
        ).apply {
            elevation = 16f
            isOutsideTouchable = true
        }
        pauseAutoHideForDialog()
        popupWindow.setOnDismissListener { resumeAutoHideAfterDialog() }

        val itemShare = popupView.findViewById<View>(R.id.menuItemShare)
        val itemPdf = popupView.findViewById<View>(R.id.menuItemConvertToPdf)
        val dividerPdf = popupView.findViewById<View>(R.id.dividerPdf)
        val itemTools = popupView.findViewById<View>(R.id.menuItemTools)

        if (isNetwork || isGif) {
            itemPdf.visibility = View.GONE
            dividerPdf.visibility = View.GONE
        }

        if (showSwipeCleanerMenu) {
            val dividerSwipeCleaner = popupView.findViewById<View>(R.id.dividerSwipeCleaner)
            val itemSwipeToggle = popupView.findViewById<View>(R.id.menuItemSwipeCleanerToggle)
            val txtSwipeStatus = popupView.findViewById<TextView>(R.id.txtSwipeCleanerMenuStatus)
            val itemSwipeGuide = popupView.findViewById<View>(R.id.menuItemSwipeCleanerGuide)

            dividerSwipeCleaner?.visibility = View.VISIBLE
            itemSwipeToggle?.visibility = View.VISIBLE
            itemSwipeGuide?.visibility = View.VISIBLE

            val active = isSwipeCleanerActive()
            txtSwipeStatus?.setText(
                if (active) R.string.swipe_cleaner_menu_on else R.string.swipe_cleaner_menu_off
            )
            txtSwipeStatus?.setBackgroundResource(
                if (active) R.drawable.bg_swipe_mode_pill_active else R.drawable.bg_swipe_mode_pill_normal
            )

            itemSwipeToggle?.setOnClickListener {
                popupWindow.dismiss()
                if (isSwipeCleanerActive()) {
                    requestDisableSwipeCleanerMode()
                } else {
                    enterSwipeCleanerMode(persistPreference = true, showOpenedToast = false)
                }
            }
            itemSwipeGuide?.setOnClickListener {
                popupWindow.dismiss()
                showSwipeCleanerGuide()
            }
        }

        itemShare.setOnClickListener {
            popupWindow.dismiss()
            ViewerFileActionsHelper.shareFile(this, file, uriOverride)
        }
        itemPdf.setOnClickListener {
            popupWindow.dismiss()
            showConvertToPdfDialog()
        }
        itemTools.setOnClickListener {
            popupWindow.dismiss()
            ViewerFileActionsHelper.showFullTools(
                activity = this,
                file = file,
                isNetwork = isNetwork,
                contentUriOverride = uriOverride,
                callbacks = ViewerFileActionsHelper.Callbacks(
                    onConvertToPdf = { showConvertToPdfDialog() },
                    onTransfer = { showTransferDialog() },
                    onFileRenamed = { newFile ->
                        val pos = imageList.indexOfFirst { it.absolutePath == file.absolutePath }
                            .takeIf { it >= 0 } ?: viewPager.currentItem
                        if (pos in imageList.indices) {
                            imageList[pos] = newFile
                            pagerAdapter.notifyItemChanged(pos)
                            if (isSwipeCleanerActive()) {
                                swipeCleanerController?.reconcileItems(buildSwipeCleanerItems())
                            } else {
                                updateHeaderForPosition(pos)
                            }
                        }
                    },
                    onFileDeleted = {
                        if (isSwipeCleanerActive()) {
                            val idx = imageList.indexOfFirst { it.absolutePath == file.absolutePath }
                            if (idx in imageList.indices) {
                                imageList.removeAt(idx)
                                pagerAdapter.notifyItemRemoved(idx)
                            }
                            if (imageList.isEmpty()) {
                                finish()
                            } else {
                                swipeCleanerController?.reconcileItems(buildSwipeCleanerItems())
                            }
                        } else {
                            onCurrentFileRemoved()
                        }
                    },
                    onDismissReturnFocus = { findViewById<View>(R.id.btnMore)?.requestFocus() }
                )
            )
        }

        popupWindow.showAsDropDown(anchor, -popupWidth + anchor.width, (8 * resources.displayMetrics.density).toInt())
        if (isTv) itemShare.requestFocus()
    }

    private fun onCurrentFileRemoved() {
        val pos = viewPager.currentItem
        if (pos in imageList.indices) {
            imageList.removeAt(pos)
            pagerAdapter.notifyItemRemoved(pos)
        }
        if (imageList.isEmpty()) {
            finish()
        } else {
            val next = pos.coerceAtMost(imageList.lastIndex)
            viewPager.setCurrentItem(next, false)
            updateHeaderForPosition(next)
        }
    }

    // ── Mobile Swipe Cleaner Mode ──

    private fun isSwipeCleanerActive(): Boolean = !isTv && swipeCleanerController?.isActive() == true

    private fun isSwipeCleanerEligible(): Boolean {
        if (isTv || imageList.isEmpty()) return false
        val currentFile = getCurrentFile() ?: imageList.firstOrNull() ?: return false
        val isNetwork = currentFile.absolutePath.startsWith(cacheDir.absolutePath)
        if (isNetwork) return false
        if (initialContentUri != null && !SafTreeManager.isSaf(this, currentFile)) return false
        return true
    }

    private fun getActiveImageFile(): File? {
        if (isSwipeCleanerActive()) {
            val currentId = swipeCleanerController?.getCurrentItem()?.id ?: return null
            return imageList.firstOrNull { it.absolutePath == currentId }
        }
        return getCurrentFile()
    }

    private fun updateSwipeCleanerModeBadge() {
        if (isTv) return
        val badge = txtModeBadge ?: return
        badge.visibility = View.VISIBLE
        if (isSwipeCleanerActive()) {
            badge.setText(R.string.swipe_cleaner_mode_badge_active)
            badge.setBackgroundResource(R.drawable.bg_swipe_mode_pill_active)
        } else {
            badge.setText(R.string.swipe_cleaner_mode_badge_normal)
            badge.setBackgroundResource(R.drawable.bg_swipe_mode_pill_normal)
        }
    }

    private fun buildSwipeCleanerItems(): List<SwipeCleanerItem> {
        return imageList.map { file ->
            val isSaf = SafTreeManager.isSaf(this, file)
            val sizeBytes = try {
                if (isSaf) SafTreeManager.getFileSize(this, file.absolutePath).coerceAtLeast(0L)
                else file.length().coerceAtLeast(0L)
            } catch (_: Throwable) {
                0L
            }
            val isProtected = ProtectedFilesManager.isOrContainsProtected(this, file.absolutePath)
            SwipeCleanerItem(
                id = file.absolutePath,
                displayName = file.name,
                sizeBytes = sizeBytes,
                isVideo = false,
                isLocal = true,
                isSaf = isSaf,
                isProtected = isProtected
            )
        }
    }

    private fun enterSwipeCleanerMode(persistPreference: Boolean, showOpenedToast: Boolean) {
        if (isTv) return
        if (!isSwipeCleanerEligible()) {
            Toast.makeText(this, R.string.swipe_cleaner_ineligible_toast, Toast.LENGTH_SHORT).show()
            updateSwipeCleanerModeBadge()
            return
        }

        if (editState.isEditMode) {
            if (hasUnsavedEdits() || hasUncommittedToolChanges()) {
                pauseAutoHideForDialog()
                ImageSaveDialog.showUnsavedChangesDialog(
                    activity = this,
                    onSave = {
                        resumeAutoHideAfterDialog()
                        promptSaveImage(finishAfterSave = false)
                    },
                    onDiscard = {
                        resumeAutoHideAfterDialog()
                        clearActiveEdits()
                        exitEditMode()
                        enterSwipeCleanerMode(persistPreference, showOpenedToast)
                    }
                )
                return
            } else {
                clearActiveEdits()
                exitEditMode()
            }
        }

        if (persistPreference) {
            SwipeCleanerPreferences.setImageViewerEnabled(this, true)
        }

        val container = swipeCleanerContainer ?: return
        if (swipeCleanerController == null) {
            swipeCleanerController = SwipeCleanerOverlayController(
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
                            val counter = getString(R.string.swipe_cleaner_progress_counter, index + 1, total)
                            val sizeText = ImageInfoFormatter.formatFileSize(item.sizeBytes)
                            txtInfo.text = if (!sizeText.isNullOrBlank()) "$counter  \u2022  $sizeText" else counter
                            txtInfo.visibility = View.VISIBLE
                        } else {
                            txtTitle.text = getString(R.string.swipe_cleaner_summary_title)
                            txtInfo.visibility = View.GONE
                        }
                    }

                    override fun onLoadCardPreview(imageView: ImageView, item: SwipeCleanerItem) {
                        loadSwipeCleanerCardPreview(imageView, item)
                    }

                    override fun onProtectedFileBlocked(item: SwipeCleanerItem) {
                        Toast.makeText(
                            this@ImageViewerActivity,
                            R.string.swipe_cleaner_protected_blocked_toast,
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            )
        }

        viewPager.isUserInputEnabled = false
        viewPager.visibility = View.INVISIBLE
        findViewById<View>(R.id.layoutPhotoActions)?.visibility = View.GONE
        drawStyleBarController.hide()
        textStyleBarController.hide()
        btnDisableSwipeCleaner?.visibility = View.VISIBLE
        btnSwipeCleanerGuide?.visibility = View.VISIBLE

        swipeCleanerController?.show(buildSwipeCleanerItems(), viewPager.currentItem)
        swipeCleanerController?.applyBottomInsets(lastBottomInsetPx)
        swipeCleanerController?.setControlsVisible(controlsVisible, animate = false)
        updateSwipeCleanerModeBadge()

        if (showOpenedToast) {
            Toast.makeText(this, R.string.swipe_cleaner_opened_active_toast, Toast.LENGTH_SHORT).show()
        } else if (persistPreference) {
            Toast.makeText(this, R.string.swipe_cleaner_enabled_toast, Toast.LENGTH_SHORT).show()
        }

        if (!SwipeCleanerPreferences.hasSeenGuide(this)) {
            SwipeCleanerPreferences.markGuideSeen(this)
            showSwipeCleanerGuide()
        } else {
            resetHideTimer()
        }
    }

    private fun requestDisableSwipeCleanerMode() {
        if (!isSwipeCleanerActive()) return
        val queuedCount = swipeCleanerController?.getQueuedCount() ?: 0
        if (queuedCount > 0) {
            pauseAutoHideForDialog()
            SwipeCleanerGuideDialog.showPendingDeleteGuardDialog(
                context = this,
                queuedCount = queuedCount,
                onReview = {
                    resumeAutoHideAfterDialog()
                    pendingSwipeCleanerAction = PendingSwipeCleanerAction.DISABLE_MODE
                    launchSwipeCleanerReview(swipeCleanerController?.getQueuedItems().orEmpty())
                },
                onDiscard = {
                    resumeAutoHideAfterDialog()
                    swipeCleanerController?.clearQueue()
                    disableSwipeCleanerMode(showToast = true)
                },
                onCancel = {
                    resumeAutoHideAfterDialog()
                }
            )
        } else {
            disableSwipeCleanerMode(showToast = true)
        }
    }

    private fun disableSwipeCleanerMode(showToast: Boolean) {
        val currentId = swipeCleanerController?.getCurrentItemId()
        SwipeCleanerPreferences.setImageViewerEnabled(this, false)
        swipeCleanerController?.hide()
        btnDisableSwipeCleaner?.visibility = View.GONE
        btnSwipeCleanerGuide?.visibility = View.GONE
        viewPager.visibility = View.VISIBLE
        viewPager.isUserInputEnabled = true

        if (imageList.isNotEmpty()) {
            val targetIndex = if (currentId != null) {
                imageList.indexOfFirst { it.absolutePath == currentId }.takeIf { it >= 0 }
                    ?: viewPager.currentItem.coerceIn(0, imageList.lastIndex)
            } else {
                viewPager.currentItem.coerceIn(0, imageList.lastIndex)
            }
            viewPager.setCurrentItem(targetIndex, false)
            updateHeaderForPosition(targetIndex)
        }

        if (controlsVisible) {
            findViewById<View>(R.id.layoutPhotoActions)?.visibility = View.VISIBLE
        }
        updateSwipeCleanerModeBadge()
        if (showToast) {
            Toast.makeText(this, R.string.swipe_cleaner_disabled_toast, Toast.LENGTH_SHORT).show()
        }
        resetHideTimer()
    }

    private fun launchSwipeCleanerReview(queuedItems: List<SwipeCleanerItem>) {
        if (queuedItems.isEmpty()) return
        val token = SwipeCleanerReviewCache.putSession(queuedItems)
        swipeCleanerReviewLauncher.launch(SwipeCleanerReviewActivity.createIntent(this, token))
    }

    private fun showSwipeCleanerGuide() {
        pauseAutoHideForDialog()
        SwipeCleanerGuideDialog.showGuide(this) {
            resumeAutoHideAfterDialog()
        }
    }

    private fun loadSwipeCleanerCardPreview(imageView: ImageView, item: SwipeCleanerItem) {
        swipeCleanerCardDisposables.remove(imageView)?.dispose()
        swipeCleanerCardJobs.remove(imageView)?.cancel()
        swipeCleanerCardItemIds[imageView] = item.id
        (imageView.drawable as? Animatable)?.stop()
        imageView.setImageDrawable(null)

        val file = imageList.firstOrNull { it.absolutePath == item.id }
            ?: if (item.isSaf) SafFile(item.id) else File(item.id)
        val dataToLoad: Any = if (item.isSaf) {
            (file as? SafFile)?.documentUri
                ?: SafTreeManager.getDocumentUriForPath(this, file.absolutePath)
                ?: file
        } else {
            file
        }

        val expectedId = item.id
        val request = ImageRequest.Builder(this)
            .data(dataToLoad)
            .allowHardware(false)
            .target(
                onSuccess = { image ->
                    if (swipeCleanerCardItemIds[imageView] != expectedId) return@target
                    val drawable = image.asDrawable(resources)
                    imageView.setImageDrawable(drawable)
                    (drawable as? Animatable)?.start()
                },
                onError = {
                    if (swipeCleanerCardItemIds[imageView] != expectedId) return@target
                    val resolvedUri = dataToLoad as? Uri
                    val job = lifecycleScope.launch(Dispatchers.IO) {
                        val bmp = try {
                            DngDecodeHelper.decodeForViewer(
                                this@ImageViewerActivity,
                                if (resolvedUri == null) file else null,
                                resolvedUri,
                                2048
                            )
                        } catch (_: Throwable) {
                            null
                        }
                        withContext(Dispatchers.Main) {
                            if (isFinishing || isDestroyed || swipeCleanerCardItemIds[imageView] != expectedId) {
                                bmp?.recycle()
                                return@withContext
                            }
                            if (bmp != null) {
                                imageView.setImageBitmap(bmp)
                            }
                        }
                    }
                    swipeCleanerCardJobs[imageView] = job
                }
            )
            .build()
        swipeCleanerCardDisposables[imageView] = coilLoader.enqueue(request)
    }

    // ── ViewPager2 Image Adapter ──
    private class ImagePagerAdapter(
        private val files: List<File>,
        private val coilLoader: ImageLoader,
        private val scope: LifecycleCoroutineScope,
        private val initialFilePath: String,
        private val initialContentUri: Uri?,
        private val onMetadataReady: (position: Int, width: Int, height: Int, fileSize: Long?) -> Unit,
        private val onOverlayBound: (DrawingOverlayView) -> Unit,
        private val onSingleTap: () -> Unit,
        private val onLongPress: () -> Unit
    ) : RecyclerView.Adapter<ImagePagerAdapter.PageViewHolder>() {

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): PageViewHolder {
            val view = LayoutInflater.from(parent.context)
                .inflate(R.layout.item_slideshow_image, parent, false)
            return PageViewHolder(view)
        }

        override fun onBindViewHolder(holder: PageViewHolder, position: Int) {
            holder.bind(files[position])
        }

        override fun onViewRecycled(holder: PageViewHolder) {
            super.onViewRecycled(holder)
            holder.recycle()
        }

        override fun getItemCount(): Int = files.size

        inner class PageViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
            val imageView: ImageView = itemView.findViewById(R.id.imageView)
            val drawingOverlay: DrawingOverlayView = itemView.findViewById(R.id.drawingOverlay)
            val progressBar: ProgressBar = itemView.findViewById(R.id.progressBar)
            var zoomController: ImageZoomGestureController? = null
            var decodedWidth: Int = 0
            var decodedHeight: Int = 0
            private var loadJob: Job? = null
            private var coilDisposable: Disposable? = null
            private var boundPath: String? = null
            private val showProgressRunnable = Runnable {
                progressBar.visibility = View.VISIBLE
            }

            init {
                imageView.scaleType = ImageView.ScaleType.MATRIX
                imageView.addOnLayoutChangeListener { _, l, t, r, b, ol, ot, or, ob ->
                    val w = r - l
                    val h = b - t
                    if ((w != or - ol || h != ob - ot) && (w > 0 && h > 0)) {
                        if (imageView.drawable != null && (decodedWidth <= 0 || decodedHeight <= 0)) {
                            decodedWidth = w
                            decodedHeight = h
                            zoomController?.setImageDimensions(decodedWidth, decodedHeight)
                        } else {
                            zoomController?.fitImageToView()
                        }
                    }
                }
            }

            private fun cancelPendingLoadAndSpinner() {
                coilDisposable?.dispose()
                coilDisposable = null
                loadJob?.cancel()
                loadJob = null
                progressBar.removeCallbacks(showProgressRunnable)
                progressBar.visibility = View.GONE
            }

            fun recycle() {
                cancelPendingLoadAndSpinner()
                boundPath = null
                zoomController?.cancelAnimation()
                (imageView.drawable as? Animatable)?.stop()
                imageView.setImageDrawable(null)
                imageView.imageMatrix = Matrix()
                drawingOverlay.clearDrawing()
            }

            fun bind(file: File) {
                cancelPendingLoadAndSpinner()
                boundPath = file.absolutePath

                zoomController?.cancelAnimation()
                (imageView.drawable as? Animatable)?.stop()
                imageView.setImageDrawable(null)
                imageView.imageMatrix = Matrix()
                drawingOverlay.clearDrawing()
                drawingOverlay.isDrawingMode = false
                drawingOverlay.isCropMode = false
                drawingOverlay.isTextMode = false
                drawingOverlay.visibility = View.GONE
                onOverlayBound(drawingOverlay)

                zoomController = ImageZoomGestureController(
                    imageView = imageView,
                    isEditModeActive = {
                        drawingOverlay.visibility == View.VISIBLE &&
                            (drawingOverlay.isDrawingMode || drawingOverlay.isTextMode)
                    },
                    onSingleTap = onSingleTap,
                    onLongPress = onLongPress,
                    onDisplayRectChanged = { rect ->
                        drawingOverlay.setImageDisplayRect(rect)
                    }
                )
                imageView.setOnTouchListener(zoomController)

                val ctx = itemView.context
                val uriOverride = if (file.absolutePath == initialFilePath) initialContentUri else null
                val isSaf = SafTreeManager.isSaf(ctx, file)
                val dataToLoad: Any = when {
                    uriOverride != null -> uriOverride
                    isSaf -> (file as? SafFile)?.documentUri
                        ?: SafTreeManager.getDocumentUriForPath(ctx, file.absolutePath)
                        ?: file
                    else -> file
                }

                // Debounce spinner so fast local / memory-cached loads never flash a 1-frame ProgressBar.
                progressBar.postDelayed(showProgressRunnable, PROGRESS_DELAY_MS)
                val expectedPath = file.absolutePath
                val request = ImageRequest.Builder(ctx)
                    .data(dataToLoad)
                    .allowHardware(false)
                    .target(
                        onStart = { /* Spinner visibility is debounced via showProgressRunnable */ },
                        onSuccess = { image ->
                            if (boundPath != expectedPath) return@target
                            progressBar.removeCallbacks(showProgressRunnable)
                            progressBar.visibility = View.GONE
                            val drawable = image.asDrawable(ctx.resources)
                            decodedWidth = drawable.intrinsicWidth.takeIf { it > 0 } ?: imageView.width
                            decodedHeight = drawable.intrinsicHeight.takeIf { it > 0 } ?: imageView.height
                            imageView.setImageDrawable(drawable)
                            // Fit synchronously on the same frame to avoid a 1-frame 1:1 identity-matrix flash.
                            zoomController?.setImageDimensions(decodedWidth, decodedHeight)
                            (drawable as? Animatable)?.start()
                            val pos = bindingAdapterPosition
                            if (pos != RecyclerView.NO_POSITION) {
                                loadJob = scope.launch(Dispatchers.IO) {
                                    val size = try {
                                        if (isSaf) SafTreeManager.getFileSize(ctx, file.absolutePath).takeIf { it > 0L }
                                        else file.length().takeIf { it >= 0L }
                                    } catch (_: Throwable) { null }
                                    withContext(Dispatchers.Main) {
                                        if (boundPath == expectedPath) {
                                            onMetadataReady(pos, decodedWidth, decodedHeight, size)
                                        }
                                    }
                                }
                            }
                        },
                        onError = {
                            if (boundPath != expectedPath) return@target
                            val resolvedUri = dataToLoad as? Uri
                            loadJob = scope.launch(Dispatchers.IO) {
                                val bmp = try {
                                    DngDecodeHelper.decodeForViewer(
                                        ctx,
                                        if (resolvedUri == null) file else null,
                                        resolvedUri,
                                        2048
                                    )
                                } catch (_: Throwable) { null }
                                val size = try {
                                    if (isSaf) SafTreeManager.getFileSize(ctx, file.absolutePath).takeIf { it > 0L }
                                    else file.length().takeIf { it >= 0L }
                                } catch (_: Throwable) { null }
                                withContext(Dispatchers.Main) {
                                    if (boundPath != expectedPath) {
                                        bmp?.recycle()
                                        return@withContext
                                    }
                                    progressBar.removeCallbacks(showProgressRunnable)
                                    progressBar.visibility = View.GONE
                                    if (bmp != null) {
                                        decodedWidth = bmp.width
                                        decodedHeight = bmp.height
                                        imageView.setImageBitmap(bmp)
                                        zoomController?.setImageDimensions(decodedWidth, decodedHeight)
                                        val pos = bindingAdapterPosition
                                        if (pos != RecyclerView.NO_POSITION) {
                                            onMetadataReady(pos, decodedWidth, decodedHeight, size)
                                        }
                                    }
                                }
                            }
                        }
                    )
                    .build()
                coilDisposable = coilLoader.enqueue(request)
            }
        }
    }
}
