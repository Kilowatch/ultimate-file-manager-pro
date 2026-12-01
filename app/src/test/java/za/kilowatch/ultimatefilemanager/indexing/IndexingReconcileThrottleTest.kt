package za.kilowatch.ultimatefilemanager.indexing

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Plain-JUnit tests verifying the foreground-resume reconciliation cooldown helper.
 */
class IndexingReconcileThrottleTest {

    @Test
    fun withinCooldown_withoutForce_skipsReconcile() {
        assertFalse(
            IndexingRepository.shouldRunReconcile(
                nowMs = 20_000L,
                lastRunMs = 10_000L,
                force = false,
                cooldownMs = 15_000L
            )
        )
    }

    @Test
    fun afterCooldown_withoutForce_runsReconcile() {
        assertTrue(
            IndexingRepository.shouldRunReconcile(
                nowMs = 25_000L,
                lastRunMs = 10_000L,
                force = false,
                cooldownMs = 15_000L
            )
        )
    }

    @Test
    fun withinCooldown_withForce_runsReconcile() {
        assertTrue(
            IndexingRepository.shouldRunReconcile(
                nowMs = 11_000L,
                lastRunMs = 10_000L,
                force = true,
                cooldownMs = 15_000L
            )
        )
    }
}
