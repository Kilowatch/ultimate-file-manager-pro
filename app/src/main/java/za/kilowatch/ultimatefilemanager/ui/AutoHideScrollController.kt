package za.kilowatch.ultimatefilemanager.ui

import android.view.View
import android.view.ViewGroup
import androidx.interpolator.view.animation.FastOutSlowInInterpolator
import androidx.recyclerview.widget.RecyclerView

/**
 * Pure Kotlin state machine for scroll-driven auto-hide logic (unit-testable with plain JUnit).
 */
class AutoHideStateMachine(private val thresholdPx: Int) {

    var isHidden: Boolean = false
        private set

    private var scrollAccum: Int = 0

    /**
     * Feeds a scroll delta [dy]. Returns `true` if [isHidden] changed.
     */
    fun onScrolled(dy: Int, canScrollUp: Boolean, featureEnabled: Boolean): Boolean {
        if (!featureEnabled) {
            return reveal()
        }
        if (!canScrollUp) {
            scrollAccum = 0
            return reveal()
        }
        if (dy == 0) return false

        // Reset accumulator on direction reversal so small flicks feel responsive
        scrollAccum = if ((dy > 0 && scrollAccum < 0) || (dy < 0 && scrollAccum > 0)) {
            dy
        } else {
            scrollAccum + dy
        }

        return when {
            scrollAccum > thresholdPx && !isHidden -> {
                isHidden = true
                scrollAccum = 0
                true
            }
            scrollAccum < -thresholdPx && isHidden -> {
                isHidden = false
                scrollAccum = 0
                true
            }
            else -> false
        }
    }

    /** Reveals if list is idle at top or can no longer scroll in either direction. */
    fun ensureReachable(canScrollUp: Boolean, canScrollDown: Boolean): Boolean {
        if (isHidden && (!canScrollUp || (!canScrollUp && !canScrollDown))) {
            return reveal()
        }
        return false
    }

    fun reveal(): Boolean {
        scrollAccum = 0
        if (!isHidden) return false
        isHidden = false
        return true
    }

    fun reset() {
        scrollAccum = 0
        isHidden = false
    }
}

/**
 * Shared auto-hide on scroll controller for both the Main Menu Bottom Floating Bar and the
 * Edit Mode Floating Quick Action Bar.
 *
 * Translates [barView] off the bottom without changing its `visibility` (preventing ConstraintLayout
 * FAB anchors from jumping mid-scroll) and blocks touches on [touchBlocker] while hidden.
 */
class AutoHideScrollController(
    private val barView: View,
    private val touchBlocker: ((blocked: Boolean) -> Unit)? = null,
    private val isFeatureEnabled: () -> Boolean,
    private val areAnimationsEnabled: () -> Boolean,
    private val isBarActive: () -> Boolean
) {
    private val density = barView.resources.displayMetrics.density
    private val stateMachine = AutoHideStateMachine((10f * density).toInt().coerceAtLeast(1))

    private var attachedRecycler: RecyclerView? = null

    private val scrollListener = object : RecyclerView.OnScrollListener() {
        override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
            if (!isBarActive()) return
            val enabled = isFeatureEnabled()
            if (!enabled) {
                if (stateMachine.reveal()) applyHiddenState(hidden = false, animate = false)
                return
            }
            val changed = stateMachine.onScrolled(
                dy = dy,
                canScrollUp = recyclerView.canScrollVertically(-1),
                featureEnabled = true
            )
            if (changed) {
                applyHiddenState(hidden = stateMachine.isHidden, animate = true)
            }
        }

        override fun onScrollStateChanged(recyclerView: RecyclerView, newState: Int) {
            if (newState == RecyclerView.SCROLL_STATE_IDLE && !recyclerView.canScrollVertically(-1)) {
                if (stateMachine.reveal()) {
                    applyHiddenState(hidden = false, animate = true)
                }
            }
        }
    }

    private val layoutChangeListener = View.OnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
        val rv = v as? RecyclerView ?: return@OnLayoutChangeListener
        if (stateMachine.ensureReachable(rv.canScrollVertically(-1), rv.canScrollVertically(1))) {
            applyHiddenState(hidden = false, animate = true)
        }
    }

    val isHidden: Boolean
        get() = stateMachine.isHidden

    fun attach(recyclerView: RecyclerView) {
        if (attachedRecycler === recyclerView) return
        detach()
        attachedRecycler = recyclerView
        recyclerView.addOnScrollListener(scrollListener)
        recyclerView.addOnLayoutChangeListener(layoutChangeListener)
    }

    fun detach() {
        attachedRecycler?.let { rv ->
            rv.removeOnScrollListener(scrollListener)
            rv.removeOnLayoutChangeListener(layoutChangeListener)
        }
        attachedRecycler = null
    }

    fun reveal(animate: Boolean = true) {
        val wasHidden = stateMachine.isHidden
        stateMachine.reveal()
        if (wasHidden || barView.translationY != 0f || barView.alpha != 1f) {
            applyHiddenState(hidden = false, animate = animate)
        }
    }

    fun reset() {
        stateMachine.reset()
        barView.animate().cancel()
        barView.translationY = 0f
        barView.alpha = 1f
        barView.isEnabled = true
        touchBlocker?.invoke(false)
    }

    private fun applyHiddenState(hidden: Boolean, animate: Boolean) {
        val lp = barView.layoutParams as? ViewGroup.MarginLayoutParams
        val bottomMargin = lp?.bottomMargin ?: (16f * density).toInt()
        val height = if (barView.height > 0) barView.height else (80f * density).toInt()
        val targetY = if (hidden) (height + bottomMargin + 24f * density) else 0f
        val targetAlpha = if (hidden) 0f else 1f

        barView.isEnabled = !hidden
        touchBlocker?.invoke(hidden)

        barView.animate().cancel()
        if (animate && areAnimationsEnabled()) {
            barView.animate()
                .translationY(targetY)
                .alpha(targetAlpha)
                .setDuration(if (hidden) 190L else 220L)
                .setInterpolator(FastOutSlowInInterpolator())
                .start()
        } else {
            barView.translationY = targetY
            barView.alpha = targetAlpha
        }
    }
}
