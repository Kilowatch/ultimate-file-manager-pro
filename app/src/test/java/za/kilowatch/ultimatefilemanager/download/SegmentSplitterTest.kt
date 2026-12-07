package za.kilowatch.ultimatefilemanager.download

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SegmentSplitterTest {

    @Test
    fun computeInitialSegments_splitsLargeFileEvenly() {
        val total = 10L * 1024L * 1024L // 10 MB
        val segments = SegmentSplitter.computeInitialSegments(
            totalBytes = total,
            requestedSegments = 8,
            minSplitSizeBytes = 2L * 1024L * 1024L,
            supportsRange = true
        )
        assertEquals(8, segments.size)
        assertEquals(0L, segments.first().startByte)
        assertEquals(total - 1L, segments.last().endByte)
        assertEquals(total, segments.sumOf { it.totalBytes })
        for (i in 1 until segments.size) {
            assertEquals(segments[i - 1].endByte + 1L, segments[i].startByte)
        }
    }

    @Test
    fun computeInitialSegments_fallsBackToSingleSegmentBelowThresholdOrNoRange() {
        val small = SegmentSplitter.computeInitialSegments(
            totalBytes = 500_000L,
            requestedSegments = 8,
            minSplitSizeBytes = 2L * 1024L * 1024L,
            supportsRange = true
        )
        assertEquals(1, small.size)
        assertEquals(499_999L, small[0].endByte)

        val noRange = SegmentSplitter.computeInitialSegments(
            totalBytes = 20L * 1024L * 1024L,
            requestedSegments = 8,
            supportsRange = false
        )
        assertEquals(1, noRange.size)

        val unknownLen = SegmentSplitter.computeInitialSegments(
            totalBytes = -1L,
            requestedSegments = 8,
            supportsRange = true
        )
        assertEquals(1, unknownLen.size)
        assertEquals(-1L, unknownLen[0].endByte)
    }

    @Test
    fun stealLargestSegment_bisectsDonorAtomically() {
        val segments = mutableListOf(
            SegmentSplitter.SegmentState(
                index = 0,
                startByte = 0L,
                endByte = 9_999_999L,
                downloadedBytes = 1_000_000L,
                status = SegmentSplitter.SegmentStatus.ACTIVE
            )
        )
        val stolen = SegmentSplitter.stealLargestSegment(segments, minSplitSizeBytes = 2L * 1024L * 1024L)
        assertNotNull(stolen)
        assertEquals(2, segments.size)
        assertEquals(segments[0].endByte + 1L, stolen!!.startByte)
        assertEquals(9_999_999L, stolen.endByte)
        assertEquals(10_000_000L, segments[0].totalBytes + stolen.totalBytes)
    }

    @Test
    fun parseContentDisposition_handlesRfc5987AndQuotedAndSanitizesTraversal() {
        assertEquals(
            "report 2026.pdf",
            SegmentSplitter.parseContentDispositionFileName("attachment; filename*=UTF-8''report%202026.pdf")
        )
        assertEquals(
            "archive.zip",
            SegmentSplitter.parseContentDispositionFileName("attachment; filename=\"archive.zip\"")
        )
        assertEquals(
            "passwd",
            SegmentSplitter.parseContentDispositionFileName("attachment; filename=\"../../etc/passwd\"")
        )
    }

    @Test
    fun isResumeValidatorCompatible_detectsEtagAndLastModifiedMismatch() {
        assertTrue(SegmentSplitter.isResumeValidatorCompatible("\"abc\"", null, "W/\"abc\"", null))
        assertFalse(SegmentSplitter.isResumeValidatorCompatible("\"abc\"", null, "\"xyz\"", null))
        assertFalse(
            SegmentSplitter.isResumeValidatorCompatible(
                null,
                "Wed, 21 Oct 2025 07:28:00 GMT",
                null,
                "Thu, 22 Oct 2025 07:28:00 GMT"
            )
        )
        assertTrue(SegmentSplitter.isResumeValidatorCompatible(null, null, "\"abc\"", null))
    }
}
