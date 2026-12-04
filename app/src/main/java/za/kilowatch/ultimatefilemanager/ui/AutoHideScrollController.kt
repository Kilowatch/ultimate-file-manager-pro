package za.kilowatch.ultimatefilemanager.ui

import android.view.View
import android.view.ViewGroup
import androidx.interpolator.view.animation.FastOutSlowInInterpolator
import androidx.recyclerview.widget.RecyclerView
import kotlin.math.abs

/**
 * Pure Kotlin state machine for scroll-driven auto-hide logic (unit-testable with plain JUnit).
 *
 * Behavior:
 * - Hides while actively scrolling in EITHER direction (up or down) once cumulative movement
 *   exceeds [thresholdPx].
 * - Reveals smoothly when scrolling stops ([onScrollIdle]), when the list can no longer scroll,
 *   or when the feature is disabled.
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
        if (dy == 0) return false

        scrollAccum += abs(dy)
        if (scrollAccum > thresholdPx && !isHidden) {
            isHidden = true
            scrollAccum = 0
            return true
        }
        return false
    }

    /** Called when the user stops scrolling (RecyclerView enters SCROLL_STATE_IDLE). */
    fun onScrollIdle(): Boolean {
        return reveal()
    }

    /** Reveals if list can no longer scroll in either direction. */
    fun ensureReachable(canScrollUp: Boolean, canScrollDown: Boolean): Boolean {
        if (isHidden && !canScrollUp && !canScrollDown) {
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
 * - Hides smoothly while scrolling in either direction (up or down).
 * - Automatically slides back into view shortly after scrolling stops (SCROLL_STATE_IDLE).
 * - Translates [barView] off the bottom without changing `visibility` (so sibling FABs never jump)
 *   and blocks touches on [touchBlocker] while hidden.
 */
class AutoHideScrollController(
    private val barView: View,
    private val touchBlocker: ((blocked: Boolean) -> Unit)? = null,
    private val isFeatureEnabled: () -> Boolean,
    private val areAnimationsEnabled: () -> Boolean,
    private val isBarActive: () -> Boolean
) {
    private val density = barView.resources.displayMetrics.density
    private val stateMachine = AutoHideStateMachine((8f * density).toInt().coerceAtLeast(1))

    private var attachedRecycler: RecyclerView? = null

    private val idleRevealRunnable = Runnable {
        if (stateMachine.onScrollIdle()) {
            applyHiddenState(hidden = false, animate = true)
        }
    }

    private val scrollListener = object : RecyclerView.OnScrollListener() {
        override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
            if (!isBarActive()) return
            val enabled = isFeatureEnabled()
            if (!enabled) {
                barView.removeCallbacks(idleRevealRunnable)
                if (stateMachine.reveal()) applyHiddenState(hidden = false, animate = false)
                return
            }
            if (dy != 0) {
                barView.removeCallbacks(idleRevealRunnable)
            }
            val changed = stateMachine.onScrolled(
                dy = dy,
                canScrollUp = recyclerView.canScrollVertically(-1),
                featureEnabled = true
            )
            if (changed) {
                applyHiddenState(hidden = true, animate = true)
            }
        }

        override fun onScrollStateChanged(recyclerView: RecyclerView, newState: Int) {
            if (!isBarActive()) return
            when (newState) {
                RecyclerView.SCROLL_STATE_DRAGGING,
                RecyclerView.SCROLL_STATE_SETTLING -> {
                    barView.removeCallbacks(idleRevealRunnable)
                }
                RecyclerView.SCROLL_STATE_IDLE -> {
                    if (stateMachine.isHidden) {
                        barView.removeCallbacks(idleRevealRunnable)
                        barView.postDelayed(idleRevealRunnable, REVEAL_ON_IDLE_DELAY_MS)
                    }
                }
            }
        }
    }

    private val layoutChangeListener = View.OnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
        val rv = v as? RecyclerView ?: return@OnLayoutChangeListener
        if (stateMachine.ensureReachable(rv.canScrollVertically(-1), rv.canScrollVertically(1))) {
            barView.removeCallbacks(idleRevealRunnable)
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
        barView.removeCallbacks(idleRevealRunnable)
        attachedRecycler?.let { rv ->
            rv.removeOnScrollListener(scrollListener)
            rv.removeOnLayoutChangeListener(layoutChangeListener)
        }
        attachedRecycler = null
    }

    fun reveal(animate: Boolean = true) {
        barView.removeCallbacks(idleRevealRunnable)
        val wasHidden = stateMachine.isHidden
        stateMachine.reveal()
        if (wasHidden || barView.translationY != 0f || barView.alpha != 1f) {
            applyHiddenState(hidden = false, animate = animate)
        }
    }

    fun reset() {
        barView.removeCallbacks(idleRevealRunnable)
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
                .setDuration(if (hidden) 180L else 240L)
                .setInterpolator(FastOutSlowInInterpolator())
                .start()
        } else {
            barView.translationY = targetY
            barView.alpha = targetAlpha
        }
    }

    companion object {
        private const val REVEAL_ON_IDLE_DELAY_MS = 280L
    }
}
