package za.kilowatch.ultimatefilemanager.tabs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TabGuideStateMachineTest {

    @Test
    fun `ordered steps follow safety-first order`() {
        assertEquals(
            listOf(
                TabGuideStep.ADD_TAB,
                TabGuideStep.SWIPE_DOWN_DUPLICATE,
                TabGuideStep.SWIPE_HORIZONTAL_SWITCH,
                TabGuideStep.LONG_PRESS_REORDER,
                TabGuideStep.DOUBLE_TAP_RENAME,
                TabGuideStep.SWIPE_UP_CLOSE
            ),
            TabGuideStep.ORDERED_STEPS
        )
    }

    @Test
    fun `start initializes at step 1 and tracks original tab and replay flag`() {
        val sm = TabGuideStateMachine()
        assertFalse(sm.isActive)
        assertNull(sm.currentStep())

        assertTrue(sm.start(originalTabId = "tab-1", isReplay = false))
        assertTrue(sm.isActive)
        assertFalse(sm.isReplay)
        assertEquals("tab-1", sm.originalTabId)
        assertEquals(TabGuideStep.ADD_TAB, sm.currentStep())
        assertEquals(1, sm.stepNumber())
        assertEquals(6, sm.totalSteps())
        assertTrue(sm.isFirstStep())
        assertFalse(sm.isLastStep())
    }

    @Test
    fun `next advances through all 6 steps and completes after final step`() {
        val sm = TabGuideStateMachine()
        sm.start("tab-1", isReplay = false)

        for (expectedStep in 2..6) {
            assertEquals(TabGuideStateMachine.TransitionResult.SHOW_STEP, sm.next())
            assertEquals(expectedStep, sm.stepNumber())
        }
        assertTrue(sm.isLastStep())
        assertEquals(TabGuideStep.SWIPE_UP_CLOSE, sm.currentStep())

        assertEquals(TabGuideStateMachine.TransitionResult.COMPLETED, sm.next())
        assertFalse(sm.isActive)
        assertNull(sm.currentStep())
        assertEquals(TabGuideStateMachine.TransitionResult.INACTIVE, sm.next())
    }

    @Test
    fun `back press steps backward on steps 2-6 and dismisses on step 1`() {
        val sm = TabGuideStateMachine()
        assertEquals(TabGuideStateMachine.BackAction.NOT_HANDLED, sm.handleBackPress())

        sm.start("tab-1", isReplay = true)
        sm.next() // Step 2
        sm.next() // Step 3
        assertEquals(TabGuideStep.SWIPE_HORIZONTAL_SWITCH, sm.currentStep())

        assertEquals(TabGuideStateMachine.BackAction.PREVIOUS_STEP, sm.handleBackPress())
        assertEquals(TabGuideStep.SWIPE_DOWN_DUPLICATE, sm.currentStep())

        assertEquals(TabGuideStateMachine.BackAction.PREVIOUS_STEP, sm.handleBackPress())
        assertEquals(TabGuideStep.ADD_TAB, sm.currentStep())

        assertEquals(TabGuideStateMachine.BackAction.DISMISS, sm.handleBackPress())
        assertFalse(sm.isActive)
    }

    @Test
    fun `live gesture matches only current step and fires once per step`() {
        val sm = TabGuideStateMachine()
        sm.start("tab-1", isReplay = false)

        // Wrong step ignored
        assertFalse(sm.onLiveGesture(TabGuideStep.SWIPE_DOWN_DUPLICATE))

        // Matching step accepted once
        assertTrue(sm.onLiveGesture(TabGuideStep.ADD_TAB))
        // Duplicate live trigger before advancing ignored
        assertFalse(sm.onLiveGesture(TabGuideStep.ADD_TAB))

        // After advancing, next step accepts its matching gesture
        sm.next()
        assertTrue(sm.onLiveGesture(TabGuideStep.SWIPE_DOWN_DUPLICATE))
    }

    @Test
    fun `selectCloseTargetIndex prefers non-original duplicate tab`() {
        val sm = TabGuideStateMachine()
        sm.start(originalTabId = "orig", isReplay = false)

        // Active tab is the duplicate -> target duplicate
        assertEquals(1, sm.selectCloseTargetIndex(listOf("orig", "dup-1"), activeTabId = "dup-1"))

        // Active tab is the original, but a duplicate exists -> still target duplicate
        assertEquals(1, sm.selectCloseTargetIndex(listOf("orig", "dup-1"), activeTabId = "orig"))

        // Only original tab exists -> falls back to index 0
        assertEquals(0, sm.selectCloseTargetIndex(listOf("orig"), activeTabId = "orig"))

        // Empty list -> -1
        assertEquals(-1, sm.selectCloseTargetIndex(emptyList(), activeTabId = null))
    }

    @Test
    fun `shouldProtectLastTabOnClose protects sole tab only on final swipe up step`() {
        val sm = TabGuideStateMachine()
        assertFalse(sm.shouldProtectLastTabOnClose(tabCount = 1))

        sm.start(originalTabId = "orig", isReplay = false)
        // Not on SWIPE_UP_CLOSE yet
        assertFalse(sm.shouldProtectLastTabOnClose(tabCount = 1))

        // Advance to SWIPE_UP_CLOSE (step 6)
        repeat(5) { sm.next() }
        assertEquals(TabGuideStep.SWIPE_UP_CLOSE, sm.currentStep())

        // With 1 tab -> protect!
        assertTrue(sm.shouldProtectLastTabOnClose(tabCount = 1))
        // With 2 tabs -> safe to close duplicate
        assertFalse(sm.shouldProtectLastTabOnClose(tabCount = 2))
    }

    @Test
    fun `skip deactivates guide immediately`() {
        val sm = TabGuideStateMachine()
        sm.start("orig", isReplay = false)
        sm.next()
        sm.skip()

        assertFalse(sm.isActive)
        assertNull(sm.currentStep())
    }
}
