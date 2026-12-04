package za.kilowatch.ultimatefilemanager.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import za.kilowatch.ultimatefilemanager.storage.QuickAccessManager

class FloatingBarBehaviorTest {

    @Test
    fun upgradeParityDefaults_matchZeroChangeRequirement() {
        assertTrue("Show Add (+) must default ON", QuickAccessManager.DEFAULT_SHOW_ADD)
        assertFalse("Bar Effects & Animations must default OFF", QuickAccessManager.DEFAULT_EFFECTS)
        assertFalse("Auto-hide on Scroll must default OFF", QuickAccessManager.DEFAULT_AUTO_HIDE)
    }

    @Test
    fun shouldAnimate_respectsEffectsToggleAndSystemAnimatorScale() {
        assertFalse(QuickAccessManager.shouldAnimate(effectsEnabled = false, animatorDurationScale = 1f))
        assertFalse(QuickAccessManager.shouldAnimate(effectsEnabled = true, animatorDurationScale = 0f))
        assertTrue(QuickAccessManager.shouldAnimate(effectsEnabled = true, animatorDurationScale = 1f))
        assertTrue(QuickAccessManager.shouldAnimate(effectsEnabled = true, animatorDurationScale = 0.5f))
    }

    @Test
    fun autoHideStateMachine_hidesOnScrollEitherDirectionAndRevealsOnIdle() {
        val sm = AutoHideStateMachine(thresholdPx = 30)

        // Small jitter below threshold does not hide
        assertFalse(sm.onScrolled(dy = 15, canScrollUp = true, featureEnabled = true))
        assertFalse(sm.isHidden)

        // Scrolling down (dy > 0) past threshold hides
        assertTrue(sm.onScrolled(dy = 20, canScrollUp = true, featureEnabled = true))
        assertTrue(sm.isHidden)

        // Stopping scroll (SCROLL_STATE_IDLE) reveals
        assertTrue(sm.onScrollIdle())
        assertFalse(sm.isHidden)

        // Scrolling up (dy < 0) past threshold ALSO hides
        assertTrue(sm.onScrolled(dy = -35, canScrollUp = true, featureEnabled = true))
        assertTrue(sm.isHidden)

        // Stopping scroll reveals again
        assertTrue(sm.onScrollIdle())
        assertFalse(sm.isHidden)
    }

    @Test
    fun autoHideStateMachine_neverStrandsHiddenWhenNonScrollableOrDisabled() {
        val sm = AutoHideStateMachine(thresholdPx = 20)

        // Hide first
        assertTrue(sm.onScrolled(dy = 40, canScrollUp = true, featureEnabled = true))
        assertTrue(sm.isHidden)

        // Shrink list so it is non-scrollable -> reveals immediately
        assertTrue(sm.ensureReachable(canScrollUp = false, canScrollDown = false))
        assertFalse(sm.isHidden)

        // Hide again, then disable feature -> reveals immediately
        assertTrue(sm.onScrolled(dy = 40, canScrollUp = true, featureEnabled = true))
        assertTrue(sm.isHidden)
        assertTrue(sm.onScrolled(dy = 10, canScrollUp = true, featureEnabled = false))
        assertFalse(sm.isHidden)
    }
}
