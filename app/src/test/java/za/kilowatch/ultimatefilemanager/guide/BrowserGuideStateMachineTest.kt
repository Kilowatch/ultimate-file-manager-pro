package za.kilowatch.ultimatefilemanager.guide

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import za.kilowatch.ultimatefilemanager.R

class BrowserGuideStateMachineTest {

    @Test
    fun fullTwelveStepSequence_indexedAndRemovableDrive() {
        val sm = BrowserGuideStateMachine()
        assertTrue(sm.start(BrowserGuideStep.ORDERED_STEPS, isReplay = false))

        assertTrue(sm.isActive)
        assertFalse(sm.isReplay)
        assertEquals(12, sm.totalSteps())
        assertEquals(1, sm.stepNumber())
        assertEquals(BrowserGuideStep.SEARCH, sm.currentStep())
        assertFalse(sm.isMoreMenuRequired())
        assertTrue(sm.isFirstStep())
        assertFalse(sm.isLastStep())

        // Step through top bar up to MORE (Step 6)
        repeat(5) {
            assertEquals(BrowserGuideStateMachine.TransitionResult.SHOW_STEP, sm.next())
        }
        assertEquals(BrowserGuideStep.MORE, sm.currentStep())
        assertEquals(6, sm.stepNumber())
        assertFalse(sm.isMoreMenuRequired())

        // Advancing from MORE enters Phase 2 (NEW_TAB)
        assertEquals(BrowserGuideStateMachine.TransitionResult.SHOW_STEP, sm.next())
        assertEquals(BrowserGuideStep.NEW_TAB, sm.currentStep())
        assertEquals(7, sm.stepNumber())
        assertTrue(sm.isMoreMenuRequired())

        // Step through remaining More-menu items including FLAT_VIEW and SAFELY_REMOVE_DRIVE
        val expectedMoreSteps = listOf(
            BrowserGuideStep.TWIN_WINDOW,
            BrowserGuideStep.FLAT_VIEW,
            BrowserGuideStep.COPY_FOLDER_PATH,
            BrowserGuideStep.SAFELY_REMOVE_DRIVE,
            BrowserGuideStep.SETTINGS
        )
        for (expected in expectedMoreSteps) {
            assertEquals(BrowserGuideStateMachine.TransitionResult.SHOW_STEP, sm.next())
            assertEquals(expected, sm.currentStep())
            assertTrue(sm.isMoreMenuRequired())
        }

        assertTrue(sm.isLastStep())
        assertEquals(12, sm.stepNumber())

        // Final next completes the guide
        assertEquals(BrowserGuideStateMachine.TransitionResult.COMPLETED, sm.next())
        assertFalse(sm.isActive)
        assertNull(sm.currentStep())
        assertFalse(sm.isMoreMenuRequired())
    }

    @Test
    fun networkAndCloudSequence_tenSteps_omitsFlatViewAndSafelyRemove() {
        val networkSteps = BrowserGuideStep.ORDERED_STEPS.filter {
            it != BrowserGuideStep.FLAT_VIEW && it != BrowserGuideStep.SAFELY_REMOVE_DRIVE
        }
        val sm = BrowserGuideStateMachine()
        assertTrue(sm.start(networkSteps, isReplay = false))
        assertEquals(10, sm.totalSteps())

        // Context-specific string resources for Step 5
        assertEquals(
            R.string.browser_guide_step_reindex_title,
            BrowserGuideStep.REFRESH_OR_INDEX.titleRes(BrowserGuideContext.LOCAL_OR_SD)
        )
        assertEquals(
            R.string.browser_guide_step_refresh_title,
            BrowserGuideStep.REFRESH_OR_INDEX.titleRes(BrowserGuideContext.NETWORK_OR_CLOUD)
        )
    }

    @Test
    fun localNonIndexedNonRemovableSequence_nineSteps_omitsRefreshIndexFlatViewSafelyRemove() {
        val localSteps = BrowserGuideStep.ORDERED_STEPS.filter {
            it != BrowserGuideStep.REFRESH_OR_INDEX &&
                it != BrowserGuideStep.FLAT_VIEW &&
                it != BrowserGuideStep.SAFELY_REMOVE_DRIVE
        }
        val sm = BrowserGuideStateMachine()
        assertTrue(sm.start(localSteps, isReplay = false))
        assertEquals(9, sm.totalSteps())

        // Step 4 is CREATE_NEW, Step 5 jumps directly to MORE
        repeat(3) { sm.next() }
        assertEquals(BrowserGuideStep.CREATE_NEW, sm.currentStep())
        sm.next()
        assertEquals(BrowserGuideStep.MORE, sm.currentStep())
        assertEquals(5, sm.stepNumber())
    }

    @Test
    fun onPreviewTap_firesOncePerStep_andIgnoresMoreOrWrongStep() {
        val sm = BrowserGuideStateMachine()
        sm.start(BrowserGuideStep.ORDERED_STEPS, isReplay = false)

        // Wrong step ignored
        assertFalse(sm.onPreviewTap(BrowserGuideStep.SORT))
        // Current step fires once, second tap ignored
        assertTrue(sm.onPreviewTap(BrowserGuideStep.SEARCH))
        assertFalse(sm.onPreviewTap(BrowserGuideStep.SEARCH))

        // Advance to MORE
        repeat(5) { sm.next() }
        assertEquals(BrowserGuideStep.MORE, sm.currentStep())
        // MORE uses onMoreButtonTapped, not onPreviewTap
        assertFalse(sm.onPreviewTap(BrowserGuideStep.MORE))
        assertEquals(BrowserGuideStateMachine.TransitionResult.SHOW_STEP, sm.onMoreButtonTapped())
        assertEquals(BrowserGuideStep.NEW_TAB, sm.currentStep())
        assertTrue(sm.isMoreMenuRequired())

        // Preview tap inside More menu fires once
        assertTrue(sm.onPreviewTap(BrowserGuideStep.NEW_TAB))
        assertFalse(sm.onPreviewTap(BrowserGuideStep.NEW_TAB))
    }

    @Test
    fun handleBackPress_stepsBackwardAndClosesMoreMenuWhenReturningToMore() {
        val sm = BrowserGuideStateMachine()
        sm.start(BrowserGuideStep.ORDERED_STEPS, isReplay = false)

        // Move to NEW_TAB (index 6)
        repeat(6) { sm.next() }
        assertEquals(BrowserGuideStep.NEW_TAB, sm.currentStep())
        assertTrue(sm.isMoreMenuRequired())

        // Back from NEW_TAB returns to MORE and no longer requires More menu
        assertEquals(BrowserGuideStateMachine.BackAction.PREVIOUS_STEP, sm.handleBackPress())
        assertEquals(BrowserGuideStep.MORE, sm.currentStep())
        assertFalse(sm.isMoreMenuRequired())

        // Step back to Step 1
        repeat(5) {
            assertEquals(BrowserGuideStateMachine.BackAction.PREVIOUS_STEP, sm.handleBackPress())
        }
        assertTrue(sm.isFirstStep())

        // Back on Step 1 dismisses
        assertEquals(BrowserGuideStateMachine.BackAction.DISMISS, sm.handleBackPress())
        assertFalse(sm.isActive)
        // Inactive returns NOT_HANDLED
        assertEquals(BrowserGuideStateMachine.BackAction.NOT_HANDLED, sm.handleBackPress())
    }

    @Test
    fun shouldMarkSeenOnDismiss_trueOnFirstRun_falseOnReplay() {
        val firstRun = BrowserGuideStateMachine()
        firstRun.start(BrowserGuideStep.ORDERED_STEPS, isReplay = false)
        assertTrue(firstRun.shouldMarkSeenOnDismiss())

        val replay = BrowserGuideStateMachine()
        replay.start(BrowserGuideStep.ORDERED_STEPS, isReplay = true)
        assertFalse(replay.shouldMarkSeenOnDismiss())
    }

    @Test
    fun rotationRestore_preservesExactStepAndPhase() {
        val sm = BrowserGuideStateMachine()
        assertTrue(sm.start(BrowserGuideStep.ORDERED_STEPS, isReplay = true, initialIndex = 8))

        assertTrue(sm.isActive)
        assertTrue(sm.isReplay)
        assertEquals(8, sm.currentStepIndex())
        assertEquals(9, sm.stepNumber())
        assertEquals(BrowserGuideStep.FLAT_VIEW, sm.currentStep())
        assertTrue(sm.isMoreMenuRequired())
    }

    @Test
    fun emptySteps_refusesToStart() {
        val sm = BrowserGuideStateMachine()
        assertFalse(sm.start(emptyList(), isReplay = false))
        assertFalse(sm.isActive)
    }
}
