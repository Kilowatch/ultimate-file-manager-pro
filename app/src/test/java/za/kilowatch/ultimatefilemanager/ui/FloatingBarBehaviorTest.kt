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
    fun autoHideStateMachine_hidesDownRevealsUpAndRespectsDeadZone() {
        val sm = AutoHideStateMachine(thresholdPx = 30)

        // Small jitter below threshold does not hide
        assertFalse(sm.onScrolled(dy = 15, canScrollUp = true, featureEnabled = true))
        assertFalse(sm.isHidden)

        // Cumulative downward scroll past threshold hides
        assertTrue(sm.onScrolled(dy = 20, canScrollUp = true, featureEnabled = true))
        assertTrue(sm.isHidden)

        // Small upward jitter below threshold stays hidden
        assertFalse(sm.onScrolled(dy = -10, canScrollUp = true, featureEnabled = true))
        assertTrue(sm.isHidden)

        // Cumulative upward scroll past threshold reveals
        assertTrue(sm.onScrolled(dy = -25, canScrollUp = true, featureEnabled = true))
        assertFalse(sm.isHidden)
    }

    @Test
    fun autoHideStateMachine_neverStrandsHiddenAtTopOrNonScrollableOrDisabled() {
        val sm = AutoHideStateMachine(thresholdPx = 20)

        // Hide first
        assertTrue(sm.onScrolled(dy = 40, canScrollUp = true, featureEnabled = true))
        assertTrue(sm.isHidden)

        // Reaching top of list reveals immediately
        assertTrue(sm.onScrolled(dy = 0, canScrollUp = false, featureEnabled = true))
        assertFalse(sm.isHidden)

        // Hide again, then shrink list so it is non-scrollable
        assertTrue(sm.onScrolled(dy = 40, canScrollUp = true, featureEnabled = true))
        assertTrue(sm.isHidden)
        assertTrue(sm.ensureReachable(canScrollUp = false, canScrollDown = false))
        assertFalse(sm.isHidden)

        // Hide again, then disable feature
        assertTrue(sm.onScrolled(dy = 40, canScrollUp = true, featureEnabled = true))
        assertTrue(sm.isHidden)
        assertTrue(sm.onScrolled(dy = 10, canScrollUp = true, featureEnabled = false))
        assertFalse(sm.isHidden)
    }

    @Test
    fun autoHideStateMachine_directionReversalResetsAccumulator() {
        val sm = AutoHideStateMachine(thresholdPx = 30)

        // Scroll down 25 (just under 30), then reverse up 5, then down 20 -> total down is 20 (still < 30)
        assertFalse(sm.onScrolled(dy = 25, canScrollUp = true, featureEnabled = true))
        assertFalse(sm.onScrolled(dy = -5, canScrollUp = true, featureEnabled = true))
        assertFalse(sm.onScrolled(dy = 20, canScrollUp = true, featureEnabled = true))
        assertFalse(sm.isHidden)

        // Another 15 down -> 35 > 30 -> hides
        assertTrue(sm.onScrolled(dy = 15, canScrollUp = true, featureEnabled = true))
        assertTrue(sm.isHidden)
    }
}
