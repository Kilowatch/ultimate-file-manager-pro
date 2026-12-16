package za.kilowatch.ultimatefilemanager.viewer.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ConsecutiveFailureTrackerTest {

    @Test
    fun tripsCircuitBreakerOnThirdConsecutiveFailure() {
        val tracker = ConsecutiveFailureTracker(maxConsecutiveFailures = 3)
        assertTrue("1st failure should permit auto-skip", tracker.recordFailure())
        assertEquals(1, tracker.consecutiveFailures)
        assertTrue("2nd failure should permit auto-skip", tracker.recordFailure())
        assertEquals(2, tracker.consecutiveFailures)
        assertFalse("3rd consecutive failure must trip circuit breaker", tracker.recordFailure())
        assertEquals(3, tracker.consecutiveFailures)
    }

    @Test
    fun recordSuccessResetsConsecutiveFailures() {
        val tracker = ConsecutiveFailureTracker(maxConsecutiveFailures = 3)
        assertTrue(tracker.recordFailure())
        assertTrue(tracker.recordFailure())
        tracker.recordSuccess()
        assertEquals(0, tracker.consecutiveFailures)
        assertTrue("Failure after success starts fresh count", tracker.recordFailure())
        assertTrue(tracker.recordFailure())
        assertFalse(tracker.recordFailure())
    }

    @Test
    fun resetClearsCounter() {
        val tracker = ConsecutiveFailureTracker(maxConsecutiveFailures = 3)
        tracker.recordFailure()
        tracker.recordFailure()
        tracker.recordFailure()
        tracker.reset()
        assertEquals(0, tracker.consecutiveFailures)
        assertTrue(tracker.recordFailure())
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsNonPositiveThreshold() {
        ConsecutiveFailureTracker(maxConsecutiveFailures = 0)
    }
}
