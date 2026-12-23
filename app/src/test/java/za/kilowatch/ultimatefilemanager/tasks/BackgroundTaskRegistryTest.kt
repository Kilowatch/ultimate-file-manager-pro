package za.kilowatch.ultimatefilemanager.tasks

import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class BackgroundTaskRegistryTest {

    @Before
    fun setUp() {
        BackgroundTaskRegistry.onServiceSync = { }
        BackgroundTaskRegistry.clearAllForTest()
        BackgroundTaskRegistry.setVaultUnlockedProvider { false }
    }

    @After
    fun tearDown() {
        BackgroundTaskRegistry.clearAllForTest()
        BackgroundTaskRegistry.onServiceSync = null
        BackgroundTaskRegistry.setVaultUnlockedProvider { false }
    }

    @Test
    fun concurrentConflictsResolveIndependently() = runBlocking {
        val t1 = BackgroundTaskRegistry.register(type = BackgroundTaskType.COPY, title = "Copy A")
        val t2 = BackgroundTaskRegistry.register(type = BackgroundTaskType.MOVE, title = "Move B")

        val d1 = async {
            BackgroundTaskRegistry.awaitConflictResolution(
                t1,
                BackgroundConflictInfo("a.txt", isFolder = false, sourceSizeBytes = 10, destSizeBytes = 20)
            )
        }
        val d2 = async {
            BackgroundTaskRegistry.awaitConflictResolution(
                t2,
                BackgroundConflictInfo("b.txt", isFolder = false, sourceSizeBytes = 30, destSizeBytes = 40)
            )
        }

        delay(20)
        assertEquals(BackgroundTaskStatus.WAITING_CONFLICT, BackgroundTaskRegistry.getTask(t1)?.status)
        assertEquals(BackgroundTaskStatus.WAITING_CONFLICT, BackgroundTaskRegistry.getTask(t2)?.status)
        assertEquals(2, BackgroundTaskRegistry.summaryCounts().conflictCount)

        assertTrue(BackgroundTaskRegistry.resolveConflict(t1, BackgroundConflictDecision(TaskConflictAction.OVERWRITE, applyToAll = true)))
        assertEquals(TaskConflictAction.OVERWRITE, d1.await().action)
        assertEquals(BackgroundTaskStatus.RUNNING, BackgroundTaskRegistry.getTask(t1)?.status)
        assertEquals(BackgroundTaskStatus.WAITING_CONFLICT, BackgroundTaskRegistry.getTask(t2)?.status)

        assertTrue(BackgroundTaskRegistry.resolveConflict(t2, BackgroundConflictDecision(TaskConflictAction.SKIP, applyToAll = false)))
        assertEquals(TaskConflictAction.SKIP, d2.await().action)
        assertEquals(BackgroundTaskStatus.RUNNING, BackgroundTaskRegistry.getTask(t2)?.status)
        assertEquals(0, BackgroundTaskRegistry.summaryCounts().conflictCount)
    }

    @Test
    fun bulkControlsRespectTaskStatesAndPreserveOngoingDuringClearHistory() {
        val runningGate = BackgroundTaskPauseGate()
        val running = BackgroundTaskRegistry.register(
            type = BackgroundTaskType.COPY,
            title = "Running",
            pauseGate = runningGate
        )
        val paused = BackgroundTaskRegistry.register(type = BackgroundTaskType.MOVE, title = "Paused")
        val done = BackgroundTaskRegistry.register(type = BackgroundTaskType.DELETE, title = "Done")

        BackgroundTaskRegistry.pause(paused)
        BackgroundTaskRegistry.markCompleted(done)

        BackgroundTaskRegistry.pauseAll()
        assertEquals(BackgroundTaskStatus.PAUSING, BackgroundTaskRegistry.getTask(running)?.status)
        assertEquals(BackgroundTaskStatus.PAUSED, BackgroundTaskRegistry.getTask(paused)?.status)
        assertEquals(BackgroundTaskStatus.COMPLETED, BackgroundTaskRegistry.getTask(done)?.status)

        BackgroundTaskRegistry.resumeAll()
        assertEquals(BackgroundTaskStatus.RUNNING, BackgroundTaskRegistry.getTask(running)?.status)
        assertEquals(BackgroundTaskStatus.RUNNING, BackgroundTaskRegistry.getTask(paused)?.status)

        BackgroundTaskRegistry.clearHistory()
        assertNull(BackgroundTaskRegistry.getTask(done))
        assertNotNull(BackgroundTaskRegistry.getTask(running))
        assertNotNull(BackgroundTaskRegistry.getTask(paused))

        BackgroundTaskRegistry.cancelAll()
        assertEquals(BackgroundTaskStatus.CANCELLED, BackgroundTaskRegistry.getTask(running)?.status)
        assertEquals(BackgroundTaskStatus.CANCELLED, BackgroundTaskRegistry.getTask(paused)?.status)
    }

    @Test
    fun terminalStateCannotBeOverwrittenByLateCompletion() {
        val id = BackgroundTaskRegistry.register(type = BackgroundTaskType.COMPRESS, title = "Archive.zip")
        BackgroundTaskRegistry.cancel(id)
        assertEquals(BackgroundTaskStatus.CANCELLED, BackgroundTaskRegistry.getTask(id)?.status)

        BackgroundTaskRegistry.markCompleted(id)
        BackgroundTaskRegistry.markFailed(id, "late error")
        assertEquals(BackgroundTaskStatus.CANCELLED, BackgroundTaskRegistry.getTask(id)?.status)
    }

    @Test
    fun failedTaskRetryRunsAndCompletes() {
        val latch = CountDownLatch(1)
        val id = BackgroundTaskRegistry.register(
            type = BackgroundTaskType.NETWORK_UPLOAD,
            title = "Upload",
            onRetry = {
                latch.countDown()
            }
        )
        assertTrue(BackgroundTaskRegistry.getTask(id)?.supportsRetry == true)
        BackgroundTaskRegistry.markFailed(id, "Network lost")
        assertEquals(BackgroundTaskStatus.FAILED, BackgroundTaskRegistry.getTask(id)?.status)

        BackgroundTaskRegistry.retry(id)
        assertTrue(latch.await(2, TimeUnit.SECONDS))
        // Wait briefly for auto-complete after retry lambda returns
        val deadline = System.currentTimeMillis() + 1000L
        while (BackgroundTaskRegistry.getTask(id)?.status == BackgroundTaskStatus.RUNNING &&
            System.currentTimeMillis() < deadline
        ) {
            Thread.sleep(10)
        }
        assertEquals(BackgroundTaskStatus.COMPLETED, BackgroundTaskRegistry.getTask(id)?.status)
    }

    @Test
    fun vaultTaskRedactsTitleSubtitleItemAndErrorWhenLockedOrForNotifications() {
        val id = BackgroundTaskRegistry.register(
            type = BackgroundTaskType.VAULT_DECRYPT,
            title = "Private Docs",
            subtitle = "/vault/private",
            destinationLabel = "/vault/private/dest",
            isVaultSensitive = true
        )
        BackgroundTaskRegistry.updateProgress(id, currentItemName = "PrivatePassport.pdf")
        BackgroundTaskRegistry.markFailed(id, "Failed to read /vault/private/PrivatePassport.pdf")

        val raw = BackgroundTaskRegistry.getTask(id)!!
        val forNotif = BackgroundTaskRegistry.redactedForNotification(raw)
        val forLockedDisplay = BackgroundTaskRegistry.redactedForDisplay(raw)

        assertEquals(BackgroundTaskRedactor.REDACTED_VAULT_TITLE, forNotif.title)
        assertEquals(BackgroundTaskRedactor.REDACTED_VAULT_ERROR, forNotif.errorMessage)
        assertEquals("", forNotif.currentItemName)
        assertEquals("", forNotif.destinationLabel)
        assertEquals(BackgroundTaskRedactor.REDACTED_VAULT_TITLE, forLockedDisplay.title)
        assertEquals(BackgroundTaskRedactor.REDACTED_VAULT_ERROR, forLockedDisplay.errorMessage)
        assertFalse(forNotif.currentItemName.contains("Private"))

        BackgroundTaskRegistry.setVaultUnlockedProvider { true }
        assertEquals("Private Docs", BackgroundTaskRegistry.redactedForDisplay(raw).title)
        assertEquals(BackgroundTaskRedactor.REDACTED_VAULT_TITLE, BackgroundTaskRegistry.redactedForNotification(raw).title)
    }
}
