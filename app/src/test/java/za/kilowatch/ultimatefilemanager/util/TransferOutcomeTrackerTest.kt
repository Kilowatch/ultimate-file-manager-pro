package za.kilowatch.ultimatefilemanager.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class TransferOutcomeTrackerTest {

    @Test
    fun allSucceeded_reportsSuccessOnly() {
        val tracker = TransferOutcomeTracker()
        tracker.recordSuccess()
        tracker.recordSuccess()

        assertTrue(tracker.isAllSucceeded)
        assertFalse(tracker.isPartialFailure)
        assertFalse(tracker.isAllFailed)
        assertFalse(tracker.isAllSkipped)
        assertEquals(2, tracker.succeededCount)
        assertEquals(0, tracker.failedCount)
    }

    @Test
    fun skippedItems_areNeverCountedAsSucceeded() {
        val tracker = TransferOutcomeTracker()
        tracker.recordSkipped()
        tracker.recordSkipped()

        assertTrue(tracker.isAllSkipped)
        assertFalse(tracker.isAllSucceeded)
        assertEquals(0, tracker.succeededCount)
        assertEquals(2, tracker.skippedCount)
    }

    @Test
    fun partialFailure_countsEachOutcomeExplicitly() {
        val tracker = TransferOutcomeTracker()
        tracker.recordSuccess()
        tracker.recordSuccess()
        tracker.recordSuccess()
        tracker.recordSkipped()
        tracker.recordFailure("secret.txt", IOException("STATUS_ACCESS_DENIED"))

        assertTrue(tracker.isPartialFailure)
        assertFalse(tracker.isAllSucceeded)
        assertFalse(tracker.isAllFailed)
        assertEquals(3, tracker.succeededCount)
        assertEquals(1, tracker.skippedCount)
        assertEquals(1, tracker.failedCount)
        assertEquals(TransferErrorCategory.PERMISSION_DENIED, tracker.failedItems.first().category)
    }

    @Test
    fun allFailed_reportsAllFailedAndTruncatesPreviewAt15() {
        val tracker = TransferOutcomeTracker()
        for (i in 1..20) {
            tracker.recordFailure("file_$i.bin", IOException("NFS3ERR_ROFS"))
        }

        assertTrue(tracker.isAllFailed)
        assertEquals(20, tracker.failedCount)
        val (preview, overflow) = tracker.failurePreview(TransferOutcomeTracker.MAX_PREVIEW_ITEMS)
        assertEquals(15, preview.size)
        assertEquals(5, overflow)
        assertEquals(TransferErrorCategory.READ_ONLY_SERVER, preview.first().category)
    }

    @Test
    fun classifier_mapsSmbNfsAndVerificationErrors() {
        assertEquals(
            TransferErrorCategory.PERMISSION_DENIED,
            TransferErrorClassifier.classify(IOException("open failed: STATUS_ACCESS_DENIED"))
        )
        assertEquals(
            TransferErrorCategory.READ_ONLY_SERVER,
            TransferErrorClassifier.classify(IOException("STATUS_MEDIA_WRITE_PROTECTED"))
        )
        assertEquals(
            TransferErrorCategory.READ_ONLY_SERVER,
            TransferErrorClassifier.classify(IOException("nfs_open failed: EROFS Read-only file system"))
        )
        assertEquals(
            TransferErrorCategory.PERMISSION_DENIED,
            TransferErrorClassifier.classify(IOException("NFS3ERR_ACCES"))
        )
        assertEquals(
            TransferErrorCategory.SIZE_MISMATCH,
            TransferErrorClassifier.classify(IOException("Post-write verification failed: expected 100 bytes, found -1"))
        )
        assertEquals(
            TransferErrorCategory.STALE_HANDLE,
            TransferErrorClassifier.classify(IOException("NFS3ERR_STALE"))
        )
        // Filenames containing "403" must NOT be misclassified as HTTP 403 Permission Denied
        assertEquals(
            TransferErrorCategory.NOT_FOUND,
            TransferErrorClassifier.classify(IOException("IMG_4032.jpg not found"))
        )
        assertEquals(
            TransferErrorCategory.PERMISSION_DENIED,
            TransferErrorClassifier.classify(IOException("HTTP 403 Forbidden"))
        )
    }
}
