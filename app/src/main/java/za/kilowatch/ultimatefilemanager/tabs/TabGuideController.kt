package za.kilowatch.ultimatefilemanager.tabs

import android.graphics.Color
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.View
import android.view.WindowManager
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.ViewPager2
import com.google.android.material.button.MaterialButton
import com.skydoves.balloon.ArrowOrientation
import com.skydoves.balloon.ArrowPositionRules
import com.skydoves.balloon.Balloon
import com.skydoves.balloon.BalloonAnimation
import com.skydoves.balloon.BalloonSizeSpec
import za.kilowatch.ultimatefilemanager.R

/**
 * Coordinates the 6-step hybrid interactive Tab Gestures Guide in [TabbedBrowserActivity].
 *
 * Combines:
 *  - [TabGuideStateMachine] for deterministic step transitions & single-tab close safety
 *  - [TabGuideSpotlightView] for dimmed cutout, pulsing animated gesture cues & selective touch pass-through
 *  - `com.github.skydoves:balloon:1.7.6` for UFMStandard frosted-glass directional pointer callouts
 */
class TabGuideController(
    private val activity: AppCompatActivity,
    private val spotlightView: TabGuideSpotlightView,
    private val recyclerTabs: RecyclerView,
    private val viewPagerTabs: ViewPager2,
    private val tabsProvider: () -> List<TabModel>,
    private val activeTabIdProvider: () -> String?
) {

    private val stateMachine = TabGuideStateMachine()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val density = activity.resources.displayMetrics.density

    private var activeBalloon: Balloon? = null
    private var pendingAdvanceRunnable: Runnable? = null
    private var pendingAnchorRunnable: Runnable? = null
    private var onGuideFinishedCallback: (() -> Unit)? = null
    private var isInlineRenamePaused = false
    private var lastSpotlightWidth = 0
    private var lastSpotlightHeight = 0

    private val layoutChangeListener = View.OnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
        if (!stateMachine.isActive || isInlineRenamePaused) return@OnLayoutChangeListener
        if (v.width != lastSpotlightWidth || v.height != lastSpotlightHeight) {
            lastSpotlightWidth = v.width
            lastSpotlightHeight = v.height
            scheduleRenderCurrentStep(delayMs = 120L)
        }
    }

    val isActive: Boolean
        get() = stateMachine.isActive

    fun maybeStartFirstRun(originalTabId: String?, onFinished: (() -> Unit)? = null): Boolean {
        if (stateMachine.isActive) return false
        if (TabGuidePreferences.hasSeenGuide(activity)) return false
        onGuideFinishedCallback = onFinished
        startInternal(originalTabId = originalTabId, isReplay = false)
        return stateMachine.isActive
    }

    fun startReplay(originalTabId: String?) {
        if (stateMachine.isActive) {
            dismiss(markSeen = false)
        }
        onGuideFinishedCallback = null
        startInternal(originalTabId = originalTabId, isReplay = true)
    }

    private fun startInternal(originalTabId: String?, isReplay: Boolean) {
        if (!stateMachine.start(originalTabId = originalTabId, isReplay = isReplay)) return
        isInlineRenamePaused = false
        lastSpotlightWidth = spotlightView.width
        lastSpotlightHeight = spotlightView.height
        spotlightView.addOnLayoutChangeListener(layoutChangeListener)
        scheduleRenderCurrentStep(delayMs = 120L)
    }

    fun onLiveGesture(step: TabGuideStep) {
        if (!stateMachine.onLiveGesture(step)) return
        isInlineRenamePaused = false
        cancelPendingAdvance()

        spotlightView.showSuccessFeedback()
        activeBalloon?.getContentView()?.let { content ->
            val txtHint = content.findViewById<TextView>(R.id.txtGuideHint)
            val imgIcon = content.findViewById<ImageView>(R.id.imgGuideStatusIcon)
            txtHint?.text = activity.getString(
                if (stateMachine.isLastStep()) R.string.tab_guide_live_success_final
                else R.string.tab_guide_live_success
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

    fun onInlineRenameStarted() {
        if (!stateMachine.isActive || stateMachine.currentStep() != TabGuideStep.DOUBLE_TAP_RENAME) return
        isInlineRenamePaused = true
        dismissBalloonOnly()
    }

    fun onTabsChanged() {
        if (!stateMachine.isActive || isInlineRenamePaused) return
        if (tabsProvider().isEmpty()) {
            dismiss(markSeen = !stateMachine.isReplay)
            return
        }
        if (pendingAdvanceRunnable == null) {
            scheduleRenderCurrentStep(delayMs = 100L)
        }
    }

    fun shouldProtectLastTabOnClose(tabCount: Int): Boolean {
        return stateMachine.shouldProtectLastTabOnClose(tabCount)
    }

    fun onBackPressed(): Boolean {
        return when (stateMachine.handleBackPress()) {
            TabGuideStateMachine.BackAction.NOT_HANDLED -> false
            TabGuideStateMachine.BackAction.PREVIOUS_STEP -> {
                cancelPendingAdvance()
                isInlineRenamePaused = false
                scheduleRenderCurrentStep(delayMs = 50L)
                true
            }
            TabGuideStateMachine.BackAction.DISMISS -> {
                dismiss(markSeen = !stateMachine.isReplay)
                true
            }
        }
    }

    fun dismiss(markSeen: Boolean) {
        cancelPendingAdvance()
        cancelPendingAnchor()
        isInlineRenamePaused = false
        spotlightView.removeOnLayoutChangeListener(layoutChangeListener)
        dismissBalloonOnly()
        spotlightView.clear()
        if (stateMachine.isActive) {
            stateMachine.skip()
        }
        val finishCallback = onGuideFinishedCallback
        onGuideFinishedCallback = null
        if (markSeen) {
            TabGuidePreferences.markGuideSeen(activity)
            if (!activity.isFinishing && !activity.isDestroyed) {
                finishCallback?.invoke()
            }
        }
    }

    private fun advanceNext() {
        cancelPendingAdvance()
        isInlineRenamePaused = false
        when (stateMachine.next()) {
            TabGuideStateMachine.TransitionResult.SHOW_STEP -> scheduleRenderCurrentStep(delayMs = 60L)
            TabGuideStateMachine.TransitionResult.COMPLETED -> dismiss(markSeen = true)
            TabGuideStateMachine.TransitionResult.INACTIVE -> dismiss(markSeen = false)
        }
    }

    private fun goPrevious() {
        cancelPendingAdvance()
        isInlineRenamePaused = false
        if (stateMachine.previous() == TabGuideStateMachine.TransitionResult.SHOW_STEP) {
            scheduleRenderCurrentStep(delayMs = 50L)
        }
    }

    private fun scheduleRenderCurrentStep(delayMs: Long) {
        cancelPendingAnchor()
        val runnable = Runnable {
            renderCurrentStep()
        }
        pendingAnchorRunnable = runnable
        mainHandler.postDelayed(runnable, delayMs)
    }

    private fun renderCurrentStep() {
        if (activity.isFinishing || activity.isDestroyed) return
        val step = stateMachine.currentStep() ?: return
        val tabs = tabsProvider()
        if (tabs.isEmpty()) {
            dismiss(markSeen = false)
            return
        }

        if (step == TabGuideStep.SWIPE_HORIZONTAL_SWITCH) {
            renderHorizontalSwipeStep(step)
            return
        }

        val targetAdapterPos = resolveTargetAdapterPosition(step, tabs)
        if (targetAdapterPos < 0) {
            dismiss(markSeen = false)
            return
        }

        // Ensure target item is scrolled into view before measuring coordinates
        recyclerTabs.scrollToPosition(targetAdapterPos)
        recyclerTabs.post {
            if (!stateMachine.isActive || activity.isFinishing || activity.isDestroyed) return@post
            val holder = recyclerTabs.findViewHolderForAdapterPosition(targetAdapterPos)
            val targetView = holder?.itemView ?: recyclerTabs
            renderTabTargetStep(step, targetView)
        }
    }

    private fun resolveTargetAdapterPosition(step: TabGuideStep, tabs: List<TabModel>): Int {
        val activeId = activeTabIdProvider()
        val activeIndex = tabs.indexOfFirst { it.id == activeId }.let { if (it >= 0) it else 0 }
        return when (step) {
            TabGuideStep.ADD_TAB -> tabs.size // AddTabViewHolder sits at index tabs.size
            TabGuideStep.SWIPE_UP_CLOSE -> stateMachine.selectCloseTargetIndex(
                tabIds = tabs.map { it.id },
                activeTabId = activeId
            )
            else -> activeIndex
        }
    }

    private fun renderTabTargetStep(step: TabGuideStep, targetView: View) {
        val rect = viewBoundsInSpotlight(targetView)
        if (rect.width() <= 0f || rect.height() <= 0f) return

        val pad = 4f * density
        val cutout = RectF(
            (rect.left - pad).coerceAtLeast(0f),
            (rect.top - pad).coerceAtLeast(0f),
            (rect.right + pad).coerceAtMost(spotlightView.width.toFloat()),
            (rect.bottom + pad).coerceAtMost(spotlightView.height.toFloat())
        )

        // Expand pass-through corridor so vertical/horizontal gestures on tabs never clip
        val passThrough = when (step) {
            TabGuideStep.SWIPE_DOWN_DUPLICATE -> RectF(
                cutout.left - 8f * density,
                cutout.top - 8f * density,
                cutout.right + 8f * density,
                cutout.bottom + 56f * density
            )
            TabGuideStep.SWIPE_UP_CLOSE -> RectF(
                cutout.left - 8f * density,
                (cutout.top - 48f * density).coerceAtLeast(0f),
                cutout.right + 8f * density,
                cutout.bottom + 12f * density
            )
            TabGuideStep.LONG_PRESS_REORDER -> RectF(
                0f,
                cutout.top - 8f * density,
                spotlightView.width.toFloat(),
                cutout.bottom + 12f * density
            )
            else -> RectF(
                cutout.left - 8f * density,
                cutout.top - 8f * density,
                cutout.right + 8f * density,
                cutout.bottom + 8f * density
            )
        }

        spotlightView.setTarget(
            cutout = cutout,
            passThrough = passThrough,
            cornerRadiusPx = 10f * density,
            gestureType = step.gestureType
        )

        val yOffsetPx = when (step) {
            TabGuideStep.SWIPE_DOWN_DUPLICATE -> (46f * density).toInt()
            else -> (14f * density).toInt()
        }
        showCalloutBalloon(step = step, anchor = targetView, arrowOrientation = ArrowOrientation.TOP, yOffPx = yOffsetPx)
    }

    private fun renderHorizontalSwipeStep(step: TabGuideStep) {
        val pagerRect = viewBoundsInSpotlight(viewPagerTabs)
        if (pagerRect.width() <= 0f || pagerRect.height() <= 0f) return

        val insetH = 16f * density
        val bandTop = pagerRect.top + 16f * density
        val bandBottom = (bandTop + 140f * density).coerceAtMost(pagerRect.bottom - 16f * density)
        val cutout = RectF(
            pagerRect.left + insetH,
            bandTop,
            pagerRect.right - insetH,
            bandBottom
        )

        // Allow horizontal swiping anywhere in the ViewPager2 area above the callout card
        val passThrough = RectF(
            pagerRect.left,
            pagerRect.top,
            pagerRect.right,
            (bandBottom + 24f * density).coerceAtMost(pagerRect.bottom)
        )

        spotlightView.setTarget(
            cutout = cutout,
            passThrough = passThrough,
            cornerRadiusPx = 16f * density,
            gestureType = step.gestureType
        )

        // Anchor balloon dynamically below the highlighted swipe band relative to recyclerTabs bottom
        val recyclerBottom = viewBoundsInSpotlight(recyclerTabs).bottom
        val yOffPx = (bandBottom - recyclerBottom + 12f * density).toInt().coerceAtLeast((12f * density).toInt())
        showCalloutBalloon(step = step, anchor = recyclerTabs, arrowOrientation = ArrowOrientation.TOP, yOffPx = yOffPx)
    }

    private fun showCalloutBalloon(
        step: TabGuideStep,
        anchor: View,
        arrowOrientation: ArrowOrientation,
        yOffPx: Int
    ) {
        dismissBalloonOnly()
        if (!anchor.isAttachedToWindow || activity.isFinishing || activity.isDestroyed) return

        val arrowColor = resolveColorPrimary()
        val balloon = Balloon.Builder(activity)
            .setLayout(R.layout.layout_tab_guide_callout)
            .setWidth(BalloonSizeSpec.WRAP)
            .setHeight(BalloonSizeSpec.WRAP)
            .setBackgroundColor(Color.TRANSPARENT)
            .setArrowSize(10)
            .setArrowOrientation(arrowOrientation)
            .setArrowPositionRules(ArrowPositionRules.ALIGN_ANCHOR)
            .setArrowColor(arrowColor)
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

        bindCalloutContent(balloon.getContentView(), step)
        activeBalloon = balloon

        try {
            balloon.showAlignBottom(anchor = anchor, xOff = 0, yOff = yOffPx)
        } catch (_: WindowManager.BadTokenException) {
            // Activity window token lost during rapid teardown
        } catch (_: IllegalStateException) {
            // Anchor detached before popup could attach
        } catch (_: IllegalArgumentException) {
            // Invalid anchor window state
        }
    }

    private fun bindCalloutContent(contentView: View, step: TabGuideStep) {
        val txtProgress = contentView.findViewById<TextView>(R.id.txtGuideStepProgress)
        val txtTitle = contentView.findViewById<TextView>(R.id.txtGuideTitle)
        val txtDesc = contentView.findViewById<TextView>(R.id.txtGuideDescription)
        val txtHint = contentView.findViewById<TextView>(R.id.txtGuideHint)
        val btnSkip = contentView.findViewById<MaterialButton>(R.id.btnGuideSkip)
        val btnBack = contentView.findViewById<MaterialButton>(R.id.btnGuideBack)
        val btnNext = contentView.findViewById<MaterialButton>(R.id.btnGuideNext)

        txtProgress.text = activity.getString(
            R.string.tab_guide_step_progress,
            stateMachine.stepNumber(),
            stateMachine.totalSteps()
        )
        txtTitle.setText(step.titleRes)
        txtDesc.setText(step.descriptionRes)
        txtHint.setText(step.hintRes)

        btnBack.visibility = if (stateMachine.isFirstStep()) View.INVISIBLE else View.VISIBLE
        btnNext.setText(if (stateMachine.isLastStep()) R.string.tab_guide_btn_done else R.string.tab_guide_btn_next)

        btnSkip.setOnClickListener { dismiss(markSeen = !stateMachine.isReplay) }
        btnBack.setOnClickListener { goPrevious() }
        btnNext.setOnClickListener { advanceNext() }
    }

    private fun viewBoundsInSpotlight(target: View): RectF {
        val targetLoc = IntArray(2)
        val overlayLoc = IntArray(2)
        target.getLocationInWindow(targetLoc)
        spotlightView.getLocationInWindow(overlayLoc)
        val left = (targetLoc[0] - overlayLoc[0]).toFloat()
        val top = (targetLoc[1] - overlayLoc[1]).toFloat()
        return RectF(left, top, left + target.width, top + target.height)
    }

    private fun dismissBalloonOnly() {
        try {
            activeBalloon?.dismiss()
        } catch (_: WindowManager.BadTokenException) {
            // Window already removed
        } catch (_: IllegalStateException) {
            // Popup not attached
        } catch (_: IllegalArgumentException) {
            // View not attached to window manager
        }
        activeBalloon = null
    }

    private fun cancelPendingAdvance() {
        pendingAdvanceRunnable?.let { mainHandler.removeCallbacks(it) }
        pendingAdvanceRunnable = null
    }

    private fun cancelPendingAnchor() {
        pendingAnchorRunnable?.let { mainHandler.removeCallbacks(it) }
        pendingAnchorRunnable = null
    }

    private fun resolveColorPrimary(): Int {
        val tv = TypedValue()
        return if (activity.theme.resolveAttribute(androidx.appcompat.R.attr.colorPrimary, tv, true)) {
            tv.data
        } else {
            Color.parseColor("#38BDF8")
        }
    }
}
