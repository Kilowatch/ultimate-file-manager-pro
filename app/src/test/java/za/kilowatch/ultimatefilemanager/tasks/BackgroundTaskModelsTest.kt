package za.kilowatch.ultimatefilemanager.tasks

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BackgroundTaskModelsTest {

    @Test
    fun orderingPlacesAttentionThenActiveThenPausedThenHistory() {
        val tasks = listOf(
            BackgroundTaskState(id = "h", type = BackgroundTaskType.COPY, title = "Done", status = BackgroundTaskStatus.COMPLETED, updatedAtMs = 400),
            BackgroundTaskState(id = "p", type = BackgroundTaskType.MOVE, title = "Paused", status = BackgroundTaskStatus.PAUSED, updatedAtMs = 300),
            BackgroundTaskState(id = "a", type = BackgroundTaskType.COMPRESS, title = "Active", status = BackgroundTaskStatus.RUNNING, updatedAtMs = 200),
            BackgroundTaskState(id = "c", type = BackgroundTaskType.EXTRACT, title = "Conflict", status = BackgroundTaskStatus.WAITING_CONFLICT, updatedAtMs = 100)
        )

        val sorted = BackgroundTaskOrdering.sortTasks(tasks)
        assertEquals(listOf("c", "a", "p", "h"), sorted.map { it.id })

        val grouped = BackgroundTaskOrdering.buildGroupedList(tasks)
        assertEquals(8, grouped.size)
        assertEquals(TaskGroup.ATTENTION, (grouped[0] as BackgroundTaskListItem.Header).group)
        assertEquals(TaskGroup.ACTIVE, (grouped[2] as BackgroundTaskListItem.Header).group)
        assertEquals(TaskGroup.PAUSED, (grouped[4] as BackgroundTaskListItem.Header).group)
        assertEquals(TaskGroup.HISTORY, (grouped[6] as BackgroundTaskListItem.Header).group)
    }

    @Test
    fun progressMathClampsPercentAndEtaAndEnforcesMonotonicity() {
        assertEquals(100, BackgroundTaskProgressMath.computePercent(150, 100, 0, 0, BackgroundTaskStatus.RUNNING))
        assertEquals(0, BackgroundTaskProgressMath.computePercent(-10, 100, 0, 0, BackgroundTaskStatus.RUNNING))
        assertEquals(50, BackgroundTaskProgressMath.computePercent(0, 0, 1, 2, BackgroundTaskStatus.RUNNING))
        assertEquals(100, BackgroundTaskProgressMath.computePercent(0, 0, 0, 0, BackgroundTaskStatus.COMPLETED))
        assertEquals(0L, BackgroundTaskProgressMath.clampEtaMs(-500L))
        assertEquals(0L, BackgroundTaskProgressMath.clampSpeed(-12L))
        assertEquals(500L, BackgroundTaskProgressMath.monotonicBytes(500L, 400L))
        assertEquals(600L, BackgroundTaskProgressMath.monotonicBytes(500L, 600L))
        assertTrue(BackgroundTaskProgressMath.isIndeterminate(0L, 0, false))
        assertTrue(BackgroundTaskProgressMath.isIndeterminate(100L, 1, true))
        assertFalse(BackgroundTaskProgressMath.isIndeterminate(100L, 0, false))
    }

    @Test
    fun vaultRedactorAlwaysRedactsForNotificationsAndWhenLocked() {
        val sensitive = BackgroundTaskState(
            id = "v1",
            type = BackgroundTaskType.VAULT_ENCRYPT,
            title = "Secret Taxes",
            subtitle = "/storage/emulated/0/Taxes",
            destinationLabel = "Vault/Private",
            currentItemName = "passport.pdf",
            isVaultSensitive = true,
            conflictInfo = BackgroundConflictInfo(itemName = "passport.pdf", isFolder = false)
        )

        val notif = BackgroundTaskRedactor.redactIfNeeded(sensitive, vaultUnlocked = true, forNotification = true)
        assertEquals(BackgroundTaskRedactor.REDACTED_VAULT_TITLE, notif.title)
        assertEquals("", notif.currentItemName)
        assertEquals("", notif.destinationLabel)
        assertEquals("Encrypted item", notif.conflictInfo?.itemName)

        val lockedUi = BackgroundTaskRedactor.redactIfNeeded(sensitive, vaultUnlocked = false, forNotification = false)
        assertEquals(BackgroundTaskRedactor.REDACTED_VAULT_TITLE, lockedUi.title)

        val unlockedUi = BackgroundTaskRedactor.redactIfNeeded(sensitive, vaultUnlocked = true, forNotification = false)
        assertEquals("Secret Taxes", unlockedUi.title)
    }

    @Test
    fun pauseGatePausesAndResumesCleanly() = runBlocking {
        val gate = BackgroundTaskPauseGate()
        var sawPaused = false
        var sawResumed = false

        assertTrue(gate.requestPause())
        val job = async {
            gate.checkPoint { paused ->
                if (paused) sawPaused = true else sawResumed = true
            }
            "done"
        }

        delay(20)
        assertTrue(gate.isPaused)
        assertTrue(sawPaused)
        assertFalse(job.isCompleted)

        gate.resume()
        assertEquals("done", job.await())
        assertTrue(sawResumed)
        assertFalse(gate.isPaused)
    }

    @Test
    fun pauseGateCancelWakesPausedCoroutine() = runBlocking {
        val gate = BackgroundTaskPauseGate()
        gate.requestPause()

        var caughtCancel = false
        val job = async {
            try {
                gate.checkPoint()
            } catch (_: CancellationException) {
                caughtCancel = true
            }
        }

        delay(20)
        gate.requestCancel()
        job.await()
        assertTrue(caughtCancel)
        assertTrue(gate.isCancelled)
        assertFalse(gate.requestPause())
    }

    @Test
    fun pauseGateBlockingAwaitPausesAndResumesCleanly() {
        val gate = BackgroundTaskPauseGate()
        val pausedLatch = java.util.concurrent.CountDownLatch(1)
        val finishedLatch = java.util.concurrent.CountDownLatch(1)
        var sawPaused = false
        var sawResumed = false

        assertTrue(gate.requestPause())
        val worker = Thread {
            gate.awaitIfPausedBlocking { paused ->
                if (paused) {
                    sawPaused = true
                    pausedLatch.countDown()
                } else {
                    sawResumed = true
                }
            }
            finishedLatch.countDown()
        }
        worker.start()

        assertTrue(pausedLatch.await(2, java.util.concurrent.TimeUnit.SECONDS))
        assertTrue(gate.isPaused)
        assertTrue(sawPaused)
        assertEquals(1L, finishedLatch.count)

        gate.resume()
        assertTrue(finishedLatch.await(2, java.util.concurrent.TimeUnit.SECONDS))
        assertTrue(sawResumed)
        assertFalse(gate.isPaused)
    }
}
