package za.kilowatch.ultimatefilemanager.download

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.RandomAccessFile
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Plain JUnit 4 tests for [HttpTransferRechecker] covering complete files, checksum verification,
 * sparse .ufmpart segment reconciliation, crash-before-rename promotion, externally deleted partials,
 * non-range resets, unwritable folders, and mid-recheck cancellation.
 */
class HttpTransferRecheckerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun completeFileWithoutChecksumReturnsCompleted() {
        val dir = tempFolder.newFolder("complete_no_hash")
        val content = ByteArray(16 * 1024) { (it % 251).toByte() }
        val file = File(dir, "archive.bin").apply { writeBytes(content) }

        val outcome = HttpTransferRechecker.recheck(
            HttpTransferRechecker.Request(
                targetFolder = dir,
                fileName = file.name,
                totalBytes = content.size.toLong(),
                supportsRange = true,
                segments = emptyList()
            )
        )

        assertTrue(outcome is HttpTransferRechecker.RecheckOutcome.Completed)
        val completed = outcome as HttpTransferRechecker.RecheckOutcome.Completed
        assertEquals(file.canonicalPath, completed.file.canonicalPath)
        assertEquals(content.size.toLong(), completed.totalBytes)
    }

    @Test
    fun completeFileWithMatchingSha256ReturnsCompletedWithHash() {
        val dir = tempFolder.newFolder("complete_sha256_ok")
        val content = "Ultimate File Manager Pro — Force Recheck verification payload".toByteArray()
        val file = File(dir, "payload.dat").apply { writeBytes(content) }
        val expectedHash = DownloadChecksumVerifier.computeHash(file, DownloadChecksumVerifier.Algorithm.SHA256)
        assertNotNull(expectedHash)

        val progressEvents = mutableListOf<Int>()
        val outcome = HttpTransferRechecker.recheck(
            request = HttpTransferRechecker.Request(
                targetFolder = dir,
                fileName = file.name,
                totalBytes = content.size.toLong(),
                supportsRange = true,
                segments = emptyList(),
                expectedChecksum = expectedHash,
                expectedChecksumAlgo = "SHA-256"
            ),
            onProgress = { progressEvents.add(it) }
        )

        assertTrue(outcome is HttpTransferRechecker.RecheckOutcome.Completed)
        val completed = outcome as HttpTransferRechecker.RecheckOutcome.Completed
        assertEquals(expectedHash, completed.computedChecksum)
        assertTrue(progressEvents.contains(100))
    }

    @Test
    fun completeFileWithMismatchedMd5DeletesCorruptFileAndResetsToZero() {
        val dir = tempFolder.newFolder("complete_md5_bad")
        val file = File(dir, "corrupt.iso").apply { writeBytes(ByteArray(4096) { 0x5A }) }

        val outcome = HttpTransferRechecker.recheck(
            HttpTransferRechecker.Request(
                targetFolder = dir,
                fileName = file.name,
                totalBytes = 4096L,
                supportsRange = true,
                segments = emptyList(),
                expectedChecksum = "00000000000000000000000000000000",
                expectedChecksumAlgo = "MD5"
            )
        )

        assertTrue(outcome is HttpTransferRechecker.RecheckOutcome.NeedsResume)
        val needsResume = outcome as HttpTransferRechecker.RecheckOutcome.NeedsResume
        assertTrue(needsResume.resetProgress)
        assertEquals(0L, needsResume.downloadedBytes)
        assertEquals(0, needsResume.progressPercent)
        assertFalse("Corrupt target file must be deleted", file.exists())
    }

    @Test
    fun sparsePartFileReconcilesValidAndTruncatedSegments() {
        val dir = tempFolder.newFolder("sparse_reconcile")
        val partFile = File(dir, "movie.mkv${HttpTransferRechecker.DEFAULT_PART_SUFFIX}")
        // Total = 1000 bytes split into 2 segments: [0..499] and [500..999]
        // Suppose on-disk .ufmpart is only 650 bytes long:
        // Segment 0 claims 500 bytes (COMPLETED) -> valid (offset 500 <= 650)
        // Segment 1 claims 300 bytes (offset 800 > 650) -> must be clamped to 150 bytes (650 - 500) & PAUSED
        RandomAccessFile(partFile, "rw").use { raf ->
            raf.setLength(650L)
        }

        val seg0 = SegmentSplitter.SegmentState(
            index = 0,
            startByte = 0L,
            endByte = 499L,
            downloadedBytes = 500L,
            status = SegmentSplitter.SegmentStatus.COMPLETED
        )
        val seg1 = SegmentSplitter.SegmentState(
            index = 1,
            startByte = 500L,
            endByte = 999L,
            downloadedBytes = 300L,
            status = SegmentSplitter.SegmentStatus.ACTIVE
        )

        val outcome = HttpTransferRechecker.recheck(
            HttpTransferRechecker.Request(
                targetFolder = dir,
                fileName = "movie.mkv",
                totalBytes = 1000L,
                supportsRange = true,
                segments = listOf(seg0, seg1)
            )
        )

        assertTrue(outcome is HttpTransferRechecker.RecheckOutcome.NeedsResume)
        val needsResume = outcome as HttpTransferRechecker.RecheckOutcome.NeedsResume
        assertFalse(needsResume.resetProgress)
        assertEquals(650L, needsResume.downloadedBytes)
        assertEquals(65, needsResume.progressPercent)
        assertEquals(2, needsResume.segments.size)
        assertEquals(SegmentSplitter.SegmentStatus.COMPLETED, needsResume.segments[0].status)
        assertEquals(500L, needsResume.segments[0].downloadedBytes)
        assertEquals(SegmentSplitter.SegmentStatus.PAUSED, needsResume.segments[1].status)
        assertEquals(150L, needsResume.segments[1].downloadedBytes)
    }

    @Test
    fun crashBeforeRenamePromotesCompletePartFileToTarget() {
        val dir = tempFolder.newFolder("crash_before_rename")
        val content = ByteArray(2000) { (it % 127).toByte() }
        val partFile = File(dir, "update.apk${HttpTransferRechecker.DEFAULT_PART_SUFFIX}").apply {
            writeBytes(content)
        }
        val expectedHash = DownloadChecksumVerifier.computeHash(partFile, DownloadChecksumVerifier.Algorithm.SHA256)

        val seg0 = SegmentSplitter.SegmentState(0, 0L, 999L, 1000L, SegmentSplitter.SegmentStatus.COMPLETED)
        val seg1 = SegmentSplitter.SegmentState(1, 1000L, 1999L, 1000L, SegmentSplitter.SegmentStatus.COMPLETED)

        val outcome = HttpTransferRechecker.recheck(
            HttpTransferRechecker.Request(
                targetFolder = dir,
                fileName = "update.apk",
                totalBytes = 2000L,
                supportsRange = true,
                segments = listOf(seg0, seg1),
                expectedChecksum = expectedHash
            )
        )

        assertTrue(outcome is HttpTransferRechecker.RecheckOutcome.Completed)
        val completed = outcome as HttpTransferRechecker.RecheckOutcome.Completed
        assertEquals("update.apk", completed.file.name)
        assertTrue(completed.file.exists())
        assertFalse(partFile.exists())
        assertEquals(2000L, completed.totalBytes)
        assertEquals(expectedHash, completed.computedChecksum)
    }

    @Test
    fun externallyDeletedPartFileResetsProgressToZero() {
        val dir = tempFolder.newFolder("deleted_part")
        val seg0 = SegmentSplitter.SegmentState(0, 0L, 999L, 500L, SegmentSplitter.SegmentStatus.PAUSED)

        val outcome = HttpTransferRechecker.recheck(
            HttpTransferRechecker.Request(
                targetFolder = dir,
                fileName = "gone.zip",
                totalBytes = 1000L,
                supportsRange = true,
                segments = listOf(seg0)
            )
        )

        assertTrue(outcome is HttpTransferRechecker.RecheckOutcome.NeedsResume)
        val needsResume = outcome as HttpTransferRechecker.RecheckOutcome.NeedsResume
        assertTrue(needsResume.resetProgress)
        assertEquals(0L, needsResume.downloadedBytes)
        assertEquals(0, needsResume.progressPercent)
        assertTrue(needsResume.segments.isEmpty())
    }

    @Test
    fun nonRangePartialFileIsDeletedAndResetToZero() {
        val dir = tempFolder.newFolder("non_range_part")
        val partFile = File(dir, "stream.bin${HttpTransferRechecker.DEFAULT_PART_SUFFIX}").apply {
            writeBytes(ByteArray(512))
        }
        val seg0 = SegmentSplitter.SegmentState(0, 0L, 999L, 512L, SegmentSplitter.SegmentStatus.PAUSED)

        val outcome = HttpTransferRechecker.recheck(
            HttpTransferRechecker.Request(
                targetFolder = dir,
                fileName = "stream.bin",
                totalBytes = 1000L,
                supportsRange = false,
                segments = listOf(seg0)
            )
        )

        assertTrue(outcome is HttpTransferRechecker.RecheckOutcome.NeedsResume)
        val needsResume = outcome as HttpTransferRechecker.RecheckOutcome.NeedsResume
        assertTrue(needsResume.resetProgress)
        assertEquals(0L, needsResume.downloadedBytes)
        assertFalse(partFile.exists())
    }

    @Test
    fun cancelledRecheckReturnsCancelledWithoutModifyingFiles() {
        val dir = tempFolder.newFolder("cancelled_recheck")
        val file = File(dir, "large.bin").apply { writeBytes(ByteArray(2048)) }
        val cancelled = AtomicBoolean(true)

        val outcome = HttpTransferRechecker.recheck(
            request = HttpTransferRechecker.Request(
                targetFolder = dir,
                fileName = file.name,
                totalBytes = 2048L,
                supportsRange = true,
                segments = emptyList()
            ),
            cancelled = cancelled
        )

        assertEquals(HttpTransferRechecker.RecheckOutcome.Cancelled, outcome)
        assertTrue(file.exists())
    }

    @Test
    fun targetFolderAsRegularFileReturnsTargetFolderUnavailableError() {
        val notADir = tempFolder.newFile("not_a_directory")

        val outcome = HttpTransferRechecker.recheck(
            HttpTransferRechecker.Request(
                targetFolder = notADir,
                fileName = "test.bin",
                totalBytes = 100L,
                supportsRange = true,
                segments = emptyList()
            )
        )

        assertTrue(outcome is HttpTransferRechecker.RecheckOutcome.Error)
        val error = outcome as HttpTransferRechecker.RecheckOutcome.Error
        assertEquals(HttpTransferRechecker.ErrorReason.TARGET_FOLDER_UNAVAILABLE, error.reason)
    }

    @Test
    fun pathTraversalFileNameReturnsInvalidFilePathError() {
        val dir = tempFolder.newFolder("traversal_guard")
        val outside = File(dir.parentFile, "secret.txt").apply { writeText("do-not-touch") }

        val outcome = HttpTransferRechecker.recheck(
            HttpTransferRechecker.Request(
                targetFolder = dir,
                fileName = "../secret.txt",
                totalBytes = outside.length(),
                supportsRange = true,
                segments = emptyList()
            )
        )

        assertTrue(outcome is HttpTransferRechecker.RecheckOutcome.Error)
        val error = outcome as HttpTransferRechecker.RecheckOutcome.Error
        assertEquals(HttpTransferRechecker.ErrorReason.INVALID_FILE_PATH, error.reason)
        assertTrue("Outside file must remain untouched", outside.exists())
    }

    @Test
    fun oversizedPartFileIsDeletedAndResetToZero() {
        val dir = tempFolder.newFolder("oversized_part")
        val partFile = File(dir, "video.mp4${HttpTransferRechecker.DEFAULT_PART_SUFFIX}").apply {
            writeBytes(ByteArray(1500))
        }
        val seg0 = SegmentSplitter.SegmentState(0, 0L, 999L, 1000L, SegmentSplitter.SegmentStatus.COMPLETED)

        val outcome = HttpTransferRechecker.recheck(
            HttpTransferRechecker.Request(
                targetFolder = dir,
                fileName = "video.mp4",
                totalBytes = 1000L,
                supportsRange = true,
                segments = listOf(seg0)
            )
        )

        assertTrue(outcome is HttpTransferRechecker.RecheckOutcome.NeedsResume)
        val needsResume = outcome as HttpTransferRechecker.RecheckOutcome.NeedsResume
        assertTrue(needsResume.resetProgress)
        assertEquals(0L, needsResume.downloadedBytes)
        assertFalse("Oversized corrupt .ufmpart must be deleted", partFile.exists())
    }

    @Test
    fun invalidTargetFileWithExistingPartFileFallsThroughToReconcilePart() {
        val dir = tempFolder.newFolder("invalid_target_with_part")
        val targetFile = File(dir, "game.bin").apply { writeBytes(ByteArray(10)) } // truncated stub
        val partFile = File(dir, "game.bin${HttpTransferRechecker.DEFAULT_PART_SUFFIX}")
        RandomAccessFile(partFile, "rw").use { it.setLength(500L) }
        val seg0 = SegmentSplitter.SegmentState(0, 0L, 999L, 500L, SegmentSplitter.SegmentStatus.PAUSED)

        val outcome = HttpTransferRechecker.recheck(
            HttpTransferRechecker.Request(
                targetFolder = dir,
                fileName = "game.bin",
                totalBytes = 1000L,
                supportsRange = true,
                segments = listOf(seg0)
            )
        )

        assertTrue(outcome is HttpTransferRechecker.RecheckOutcome.NeedsResume)
        val needsResume = outcome as HttpTransferRechecker.RecheckOutcome.NeedsResume
        assertFalse(needsResume.resetProgress)
        assertEquals(500L, needsResume.downloadedBytes)
        assertEquals(50, needsResume.progressPercent)
        assertFalse("Invalid stub target file should be removed", targetFile.exists())
        assertTrue("Valid .ufmpart should be preserved for resume", partFile.exists())
    }
}
