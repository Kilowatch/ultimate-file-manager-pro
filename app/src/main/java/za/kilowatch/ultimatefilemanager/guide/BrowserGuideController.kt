package za.kilowatch.ultimatefilemanager.guide

import android.annotation.SuppressLint
import android.graphics.Color
import android.graphics.RectF
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.button.MaterialButton
import com.skydoves.balloon.ArrowOrientation
import com.skydoves.balloon.ArrowPositionRules
import com.skydoves.balloon.Balloon
import com.skydoves.balloon.BalloonAnimation
import com.skydoves.balloon.BalloonSizeSpec
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.tabs.TabGuideGestureType
import za.kilowatch.ultimatefilemanager.tabs.TabGuideSpotlightView

/**
 * Coordinates the Mobile-only Browser Toolbar & More Menu Quick Guide across standalone
 * Local, SD/USB, Network, and Online Cloud browsers.
 *
 * Combines:
 *  - [BrowserGuideStateMachine] for deterministic filtered step progression & Phase 1/2 transitions
 *  - [TabGuideSpotlightView] for dimmed cutouts, pulsing cues & selective touch pass-through
 *  - An in-activity More-menu overlay container beneath the spotlight for Phase 2 per-item cutouts
 *  - `com.github.skydoves:balloon:1.7.6` for UFMStandard frosted-glass callouts
 */
class BrowserGuideController(
    private val activity: AppCompatActivity,
    private val spotlightView: TabGuideSpotlightView,
    private val menuOverlayContainer: FrameLayout,
    private val host: BrowserGuideHost
) {

    interface BrowserGuideHost {
        val guideContext: BrowserGuideContext
        fun isEligibleForAutoStart(): Boolean
        fun resolveTopBarTarget(step: BrowserGuideStep): View?
        fun isFlatViewVisible(): Boolean
        fun isSafelyRemoveVisible(): Boolean
    }

    private val stateMachine = BrowserGuideStateMachine()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val density = activity.resources.displayMetrics.density

    private var activeBalloon: Balloon? = null
    private var inActivityMenuView: View? = null
    private var pendingAdvanceRunnable: Runnable? = null
    private var pendingAnchorRunnable: Runnable? = null
    private var lastSpotlightWidth = 0
    private var lastSpotlightHeight = 0

    // Pending rotation restore state (applied once the browser layout is ready)
    private var hasPendingRestore = false
    private var pendingRestoreStepIndex = 0
    private var pendingRestoreIsReplay = false

    private val layoutChangeListener = View.OnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
        if (!stateMachine.isActive) return@OnLayoutChangeListener
        if (v.width != lastSpotlightWidth || v.height != lastSpotlightHeight) {
            lastSpotlightWidth = v.width
            lastSpotlightHeight = v.height
            if (inActivityMenuView != null) {
                repositionInActivityMenu()
            }
            scheduleRenderCurrentStep(delayMs = 120L)
        }
    }

    val isActive: Boolean
        get() = stateMachine.isActive

    fun restoreInstanceState(savedInstanceState: Bundle?) {
        if (savedInstanceState == null) return
        if (savedInstanceState.getBoolean(KEY_GUIDE_ACTIVE, false)) {
            hasPendingRestore = true
            pendingRestoreStepIndex = savedInstanceState.getInt(KEY_GUIDE_STEP_INDEX, 0)
            pendingRestoreIsReplay = savedInstanceState.getBoolean(KEY_GUIDE_IS_REPLAY, false)
        }
    }

    fun saveInstanceState(outState: Bundle) {
        if (stateMachine.isActive) {
            outState.putBoolean(KEY_GUIDE_ACTIVE, true)
            outState.putInt(KEY_GUIDE_STEP_INDEX, stateMachine.currentStepIndex().coerceAtLeast(0))
            outState.putBoolean(KEY_GUIDE_IS_REPLAY, stateMachine.isReplay)
        }
    }

    /**
     * Restores an active guide after rotation, or auto-launches the first-run guide once globally
     * if the user has not seen it yet and the host is currently eligible.
     */
    fun maybeStartOrRestore(): Boolean {
        if (activity.isFinishing || activity.isDestroyed) return false
        if (stateMachine.isActive) return true

        if (hasPendingRestore) {
            val restoreIdx = pendingRestoreStepIndex
            val restoreReplay = pendingRestoreIsReplay
            hasPendingRestore = false
            return startInternal(isReplay = restoreReplay, initialIndex = restoreIdx)
        }

        if (!host.isEligibleForAutoStart()) return false
        if (BrowserGuidePreferences.hasSeenGuide(activity)) return false
        return startInternal(isReplay = false, initialIndex = 0)
    }

    /**
     * Launches the guide on demand from the More menu ("Quick Guide").
     * Never alters the persisted "seen" state if dismissed early.
     */
    fun startReplay() {
        if (activity.isFinishing || activity.isDestroyed) return
        hasPendingRestore = false
        if (stateMachine.isActive) {
            dismiss(markSeen = false)
        }
        startInternal(isReplay = true, initialIndex = 0)
    }

    private fun startInternal(isReplay: Boolean, initialIndex: Int): Boolean {
        val activeSteps = buildActiveSteps()
        if (!stateMachine.start(steps = activeSteps, isReplay = isReplay, initialIndex = initialIndex)) {
            return false
        }
        // Make spotlightView VISIBLE immediately (with hasTarget=false it draws nothing and
        // passes all touches through) so ConstraintLayout measures its full-screen bounds
        // before renderCurrentStep() runs.
        if (spotlightView.visibility != View.VISIBLE) {
            spotlightView.visibility = View.VISIBLE
        }
        lastSpotlightWidth = spotlightView.width
        lastSpotlightHeight = spotlightView.height
        spotlightView.addOnLayoutChangeListener(layoutChangeListener)
        scheduleRenderCurrentStep(delayMs = 140L)
        return true
    }

    private fun buildActiveSteps(): List<BrowserGuideStep> {
        val steps = mutableListOf<BrowserGuideStep>()
        var hasMoreButton = false

        for (step in BrowserGuideStep.ORDERED_STEPS) {
            when (step.phase) {
                BrowserGuidePhase.TOP_BAR -> {
                    val target = host.resolveTopBarTarget(step)
                    if (target != null && target.visibility == View.VISIBLE) {
                        steps.add(step)
                        if (step == BrowserGuideStep.MORE) {
                            hasMoreButton = true
                        }
                    }
                }
                BrowserGuidePhase.MORE_MENU -> {
                    if (!hasMoreButton) continue
                    val include = when (step) {
                        BrowserGuideStep.FLAT_VIEW -> host.isFlatViewVisible()
                        BrowserGuideStep.SAFELY_REMOVE_DRIVE -> host.isSafelyRemoveVisible()
                        else -> true
                    }
                    if (include) {
                        steps.add(step)
                    }
                }
            }
        }
        return steps
    }

    /**
     * Intercepts clicks on the 6 top-bar buttons while the guide is active.
     * - Steps 1–5: safe preview tap (checkmark + auto-advance) without opening sheets/changing state.
     * - Step 6 (More): opens the Phase 2 in-activity More menu and advances immediately to New Tab.
     * Returns true when consumed by the guide, false when normal click handling should proceed.
     */
    fun interceptTopBarClick(step: BrowserGuideStep): Boolean {
        if (!stateMachine.isActive) return false

        if (step == BrowserGuideStep.MORE && stateMachine.currentStep() == BrowserGuideStep.MORE) {
            cancelPendingAdvance()
            when (stateMachine.onMoreButtonTapped()) {
                BrowserGuideStateMachine.TransitionResult.SHOW_STEP -> {
                    scheduleRenderCurrentStep(delayMs = 40L)
                }
                BrowserGuideStateMachine.TransitionResult.COMPLETED -> {
                    dismiss(markSeen = stateMachine.shouldMarkSeenOnDismiss())
                }
                BrowserGuideStateMachine.TransitionResult.INACTIVE -> Unit
            }
            return true
        }

        if (step != BrowserGuideStep.MORE && stateMachine.currentStep() == step) {
            triggerPreviewTap(step)
            return true
        }

        return true
    }

    private fun triggerPreviewTap(step: BrowserGuideStep) {
        if (!stateMachine.onPreviewTap(step)) return
        cancelPendingAdvance()

        spotlightView.showSuccessFeedback()
        activeBalloon?.getContentView()?.let { content ->
            val txtHint = content.findViewById<TextView>(R.id.txtGuideHint)
            val imgIcon = content.findViewById<ImageView>(R.id.imgGuideStatusIcon)
            txtHint?.text = activity.getString(
                if (stateMachine.isLastStep()) R.string.browser_guide_live_success_final
                else R.string.browser_guide_live_success
            )
            imgIcon?.setImageResource(R.drawable.ic_check)
            imgIcon?.setColorFilter(Color.parseColor("#22C55E"))
        }

        val runnable = Runnable {
            if (!stateMachine.isActive) return@Runnable
            advanceNext()
        }
        pendingAdvanceRunnable = runnable
        mainHandler.postDelayed(runnable, 700L)
    }

    fun onBackPressed(): Boolean {
        return when (stateMachine.handleBackPress()) {
            BrowserGuideStateMachine.BackAction.NOT_HANDLED -> false
            BrowserGuideStateMachine.BackAction.PREVIOUS_STEP -> {
                cancelPendingAdvance()
                if (!stateMachine.isMoreMenuRequired()) {
                    closeInActivityMenu()
                }
                scheduleRenderCurrentStep(delayMs = 50L)
                true
            }
            BrowserGuideStateMachine.BackAction.DISMISS -> {
                dismiss(markSeen = stateMachine.shouldMarkSeenOnDismiss())
                true
            }
        }
    }

    fun dismiss(markSeen: Boolean) {
        cancelPendingAdvance()
        cancelPendingAnchor()
        hasPendingRestore = false
        spotlightView.removeOnLayoutChangeListener(layoutChangeListener)
        dismissBalloonOnly()
        closeInActivityMenu()
        spotlightView.clear()
        if (stateMachine.isActive) {
            stateMachine.skip()
        }
        if (markSeen) {
            BrowserGuidePreferences.markGuideSeen(activity)
        }
    }

    private fun advanceNext() {
        cancelPendingAdvance()
        when (stateMachine.next()) {
            BrowserGuideStateMachine.TransitionResult.SHOW_STEP -> {
                scheduleRenderCurrentStep(delayMs = 50L)
            }
            BrowserGuideStateMachine.TransitionResult.COMPLETED -> {
                dismiss(markSeen = stateMachine.shouldMarkSeenOnDismiss())
            }
            BrowserGuideStateMachine.TransitionResult.INACTIVE -> {
                dismiss(markSeen = false)
            }
        }
    }

    private fun goPrevious() {
        cancelPendingAdvance()
        if (stateMachine.previous() == BrowserGuideStateMachine.TransitionResult.SHOW_STEP) {
            if (!stateMachine.isMoreMenuRequired()) {
                closeInActivityMenu()
            }
            scheduleRenderCurrentStep(delayMs = 50L)
        }
    }

    private fun scheduleRenderCurrentStep(delayMs: Long) {
        cancelPendingAnchor()
        val runnable = Runnable { renderCurrentStep() }
        pendingAnchorRunnable = runnable
        mainHandler.postDelayed(runnable, delayMs)
    }

    private fun renderCurrentStep() {
        if (activity.isFinishing || activity.isDestroyed) return
        val step = stateMachine.currentStep() ?: return

        if (spotlightView.width == 0 || spotlightView.height == 0) {
            if (spotlightView.visibility != View.VISIBLE) {
                spotlightView.visibility = View.VISIBLE
            }
            scheduleRenderCurrentStep(delayMs = 50L)
            return
        }

        if (stateMachine.isMoreMenuRequired()) {
            val menuReady = ensureInActivityMenuOpen()
            if (!menuReady) {
                // Menu was just inflated; wait one frame for layout measurement (tracked for clean cancellation)
                scheduleRenderCurrentStep(delayMs = 16L)
                return
            }
        } else {
            closeInActivityMenu()
        }

        val targetView = when (step.phase) {
            BrowserGuidePhase.TOP_BAR -> host.resolveTopBarTarget(step)
            BrowserGuidePhase.MORE_MENU -> resolveMoreMenuTarget(step)
        }

        if (targetView == null || targetView.visibility != View.VISIBLE || targetView.width == 0 || targetView.height == 0) {
            advanceNext()
            return
        }

        val targetBounds = viewBoundsInSpotlight(targetView)
        val padH = (if (step.phase == BrowserGuidePhase.TOP_BAR) 4f else 6f) * density
        val padV = (if (step.phase == BrowserGuidePhase.TOP_BAR) 4f else 2f) * density

        val cutout = RectF(
            targetBounds.left - padH,
            targetBounds.top - padV,
            targetBounds.right + padH,
            targetBounds.bottom + padV
        )
        val passThrough = RectF(
            cutout.left - 4f * density,
            cutout.top - 4f * density,
            cutout.right + 4f * density,
            cutout.bottom + 4f * density
        )

        spotlightView.setTarget(
            cutout = cutout,
            passThrough = passThrough,
            cornerRadiusPx = 10f * density,
            gestureType = TabGuideGestureType.TAP
        )

        showCalloutForStep(step, targetView, cutout)
    }

    @SuppressLint("RtlHardcoded")
    private fun ensureInActivityMenuOpen(): Boolean {
        if (inActivityMenuView != null) {
            repositionInActivityMenu()
            return true
        }

        val menuView = activity.layoutInflater.inflate(
            R.layout.popup_header_options_menu,
            menuOverlayContainer,
            false
        )

        val showFlatView = host.isFlatViewVisible()
        menuView.findViewById<View>(R.id.menuItemFlatView)?.visibility =
            if (showFlatView) View.VISIBLE else View.GONE
        menuView.findViewById<View>(R.id.dividerFlatView)?.visibility =
            if (showFlatView) View.VISIBLE else View.GONE

        val showEject = host.isSafelyRemoveVisible()
        menuView.findViewById<View>(R.id.menuItemEjectDrive)?.visibility =
            if (showEject) View.VISIBLE else View.GONE

        menuView.findViewById<View>(R.id.menuItemTabGuide)?.visibility = View.GONE
        menuView.findViewById<View>(R.id.menuItemQuickGuide)?.visibility = View.VISIBLE

        // Non-navigating, non-destructive preview listeners during the guide
        menuView.findViewById<View>(R.id.menuItemNewTab)?.setOnClickListener {
            triggerPreviewTap(BrowserGuideStep.NEW_TAB)
        }
        menuView.findViewById<View>(R.id.menuItemTwinWindow)?.setOnClickListener {
            triggerPreviewTap(BrowserGuideStep.TWIN_WINDOW)
        }
        menuView.findViewById<View>(R.id.menuItemFlatView)?.setOnClickListener {
            triggerPreviewTap(BrowserGuideStep.FLAT_VIEW)
        }
        menuView.findViewById<View>(R.id.menuItemCopyFolderPath)?.setOnClickListener {
            triggerPreviewTap(BrowserGuideStep.COPY_FOLDER_PATH)
        }
        menuView.findViewById<View>(R.id.menuItemEjectDrive)?.setOnClickListener {
            triggerPreviewTap(BrowserGuideStep.SAFELY_REMOVE_DRIVE)
        }
        menuView.findViewById<View>(R.id.menuItemSettings)?.setOnClickListener {
            triggerPreviewTap(BrowserGuideStep.SETTINGS)
        }
        menuView.findViewById<View>(R.id.menuItemQuickGuide)?.setOnClickListener { /* preview no-op */ }

        val popupWidth = (215 * density).toInt()
        val lp = FrameLayout.LayoutParams(popupWidth, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            gravity = Gravity.TOP or Gravity.LEFT
        }
        menuOverlayContainer.removeAllViews()
        menuOverlayContainer.addView(menuView, lp)
        menuOverlayContainer.visibility = View.VISIBLE
        inActivityMenuView = menuView
        repositionInActivityMenu()
        return false
    }

    @SuppressLint("RtlHardcoded")
    private fun repositionInActivityMenu() {
        val menuView = inActivityMenuView ?: return
        val moreBtn = host.resolveTopBarTarget(BrowserGuideStep.MORE) ?: return
        val containerWidth = spotlightView.width.takeIf { it > 0 }
            ?: menuOverlayContainer.width.takeIf { it > 0 }
            ?: activity.resources.displayMetrics.widthPixels
        if (containerWidth <= 0) return

        // Use spotlightView (already laid out with identical parent bounds) so coordinates are exact on frame 1
        val anchorBounds = viewBoundsInSpotlight(moreBtn)
        val popupWidth = (215 * density).toInt()
        val marginPx = (8 * density).toInt()
        val isRtl = spotlightView.layoutDirection == View.LAYOUT_DIRECTION_RTL

        val rawLeft = if (isRtl) {
            anchorBounds.left.toInt()
        } else {
            (anchorBounds.right - popupWidth).toInt()
        }
        val maxLeft = (containerWidth - popupWidth - marginPx).coerceAtLeast(marginPx)
        val clampedLeft = rawLeft.coerceIn(marginPx, maxLeft)
        val top = (anchorBounds.bottom + 4f * density).toInt().coerceAtLeast(marginPx)

        val lp = (menuView.layoutParams as? FrameLayout.LayoutParams) ?: FrameLayout.LayoutParams(
            popupWidth,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        lp.width = popupWidth
        lp.gravity = Gravity.TOP or Gravity.LEFT
        lp.leftMargin = clampedLeft
        lp.topMargin = top
        menuView.layoutParams = lp
    }

    private fun closeInActivityMenu() {
        if (inActivityMenuView != null) {
            menuOverlayContainer.removeAllViews()
            menuOverlayContainer.visibility = View.GONE
            inActivityMenuView = null
        }
    }

    private fun resolveMoreMenuTarget(step: BrowserGuideStep): View? {
        val root = inActivityMenuView ?: return null
        val id = when (step) {
            BrowserGuideStep.NEW_TAB -> R.id.menuItemNewTab
            BrowserGuideStep.TWIN_WINDOW -> R.id.menuItemTwinWindow
            BrowserGuideStep.FLAT_VIEW -> R.id.menuItemFlatView
            BrowserGuideStep.COPY_FOLDER_PATH -> R.id.menuItemCopyFolderPath
            BrowserGuideStep.SAFELY_REMOVE_DRIVE -> R.id.menuItemEjectDrive
            BrowserGuideStep.SETTINGS -> R.id.menuItemSettings
            else -> return null
        }
        return root.findViewById(id)
    }

    private fun showCalloutForStep(step: BrowserGuideStep, anchor: View, cutout: RectF) {
        dismissBalloonOnly()
        if (activity.isFinishing || activity.isDestroyed) return

        val spaceBelow = spotlightView.height - cutout.bottom
        val showBelow = spaceBelow >= 200f * density
        val arrowOrientation = if (showBelow) ArrowOrientation.TOP else ArrowOrientation.BOTTOM

        val balloon = Balloon.Builder(activity)
            .setLayout(R.layout.layout_tab_guide_callout)
            .setWidth(BalloonSizeSpec.WRAP)
            .setHeight(BalloonSizeSpec.WRAP)
            .setBackgroundColor(Color.TRANSPARENT)
            .setArrowSize(10)
            .setArrowOrientation(arrowOrientation)
            .setArrowPositionRules(ArrowPositionRules.ALIGN_ANCHOR)
            .setArrowColor(resolveColorPrimary())
            .setCornerRadius(16f)
            .setElevation(18)
            .setMarginHorizontal(12)
            .setIsVisibleOverlay(false)
            .setFocusable(false)
            .setDismissWhenTouchOutside(false)
            .setDismissWhenClicked(false)
            .setBalloonAnimation(BalloonAnimation.FADE)
            .setLifecycleOwner(activity)
            .build()

        val content = balloon.getContentView()
        val ctx = host.guideContext

        content.findViewById<TextView>(R.id.txtGuideStepProgress)?.text = activity.getString(
            R.string.tab_guide_step_progress,
            stateMachine.stepNumber(),
            stateMachine.totalSteps()
        )
        content.findViewById<TextView>(R.id.txtGuideTitle)?.text =
            activity.getString(step.titleRes(ctx))
        content.findViewById<TextView>(R.id.txtGuideDescription)?.text =
            activity.getString(step.descriptionRes(ctx))
        content.findViewById<TextView>(R.id.txtGuideHint)?.text =
            activity.getString(step.hintRes(ctx))

        content.findViewById<ImageView>(R.id.imgGuideStatusIcon)?.apply {
            setImageResource(R.drawable.ic_touch_app)
            setColorFilter(resolveColorPrimary())
        }

        val btnBack = content.findViewById<MaterialButton>(R.id.btnGuideBack)
        val btnNext = content.findViewById<MaterialButton>(R.id.btnGuideNext)
        val btnSkip = content.findViewById<MaterialButton>(R.id.btnGuideSkip)

        btnBack?.visibility = if (stateMachine.isFirstStep()) View.INVISIBLE else View.VISIBLE
        btnBack?.isEnabled = !stateMachine.isFirstStep()
        btnBack?.setOnClickListener { goPrevious() }

        btnNext?.text = activity.getString(
            if (stateMachine.isLastStep()) R.string.tab_guide_btn_done
            else R.string.tab_guide_btn_next
        )
        btnNext?.setOnClickListener { advanceNext() }

        btnSkip?.setOnClickListener {
            dismiss(markSeen = stateMachine.shouldMarkSeenOnDismiss())
        }

        activeBalloon = balloon
        try {
            val yOffset = (6 * density).toInt()
            if (showBelow) {
                balloon.showAlignBottom(anchor, 0, yOffset)
            } else {
                balloon.showAlignTop(anchor, 0, -yOffset)
            }
        } catch (_: WindowManager.BadTokenException) {
            activeBalloon = null
        } catch (_: IllegalStateException) {
            activeBalloon = null
        } catch (_: IllegalArgumentException) {
            activeBalloon = null
        }
    }

    private fun dismissBalloonOnly() {
        val current = activeBalloon
        activeBalloon = null
        if (current != null) {
            try {
                current.dismiss()
            } catch (_: WindowManager.BadTokenException) {
                // Window already detached
            } catch (_: IllegalStateException) {
                // Window already detached
            } catch (_: IllegalArgumentException) {
                // Window already detached
            }
        }
    }

    private fun cancelPendingAdvance() {
        pendingAdvanceRunnable?.let { mainHandler.removeCallbacks(it) }
        pendingAdvanceRunnable = null
    }

    private fun cancelPendingAnchor() {
        pendingAnchorRunnable?.let { mainHandler.removeCallbacks(it) }
        pendingAnchorRunnable = null
    }

    private fun viewBoundsInSpotlight(target: View): RectF = viewBoundsInView(target, spotlightView)

    private fun viewBoundsInView(target: View, container: View): RectF {
        val targetLoc = IntArray(2)
        val containerLoc = IntArray(2)
        target.getLocationInWindow(targetLoc)
        container.getLocationInWindow(containerLoc)
        val left = (targetLoc[0] - containerLoc[0]).toFloat()
        val top = (targetLoc[1] - containerLoc[1]).toFloat()
        return RectF(left, top, left + target.width, top + target.height)
    }

    private fun resolveColorPrimary(): Int {
        val tv = TypedValue()
        return if (activity.theme.resolveAttribute(androidx.appcompat.R.attr.colorPrimary, tv, true)) {
            tv.data
        } else {
            Color.parseColor("#38BDF8")
        }
    }

    companion object {
        private const val KEY_GUIDE_ACTIVE = "browser_guide_active"
        private const val KEY_GUIDE_STEP_INDEX = "browser_guide_step_index"
        private const val KEY_GUIDE_IS_REPLAY = "browser_guide_is_replay"
    }
}
