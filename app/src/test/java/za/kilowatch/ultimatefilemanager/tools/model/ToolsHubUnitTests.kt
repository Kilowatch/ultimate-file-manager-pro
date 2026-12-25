package za.kilowatch.ultimatefilemanager.tools.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolsHubUnitTests {

    @Test
    fun toolCatalog_containsAll36Issue98ToolsWithUniqueIds() {
        val all = ToolCatalog.allTools
        val uniqueIds = all.map { it.id }.toSet()
        assertEquals("Every tool must have a unique ID", all.size, uniqueIds.size)

        val pdfCount = all.count { it.category == ToolCategory.PDF }
        val imgCount = all.count { it.category == ToolCategory.IMAGE }
        val vidCount = all.count { it.category == ToolCategory.VIDEO }
        val audCount = all.count { it.category == ToolCategory.AUDIO }

        assertEquals(14, pdfCount)
        assertEquals(8, imgCount)
        assertEquals(7, vidCount)
        assertEquals(7, audCount)
    }

    @Test
    fun toolSearchEngine_ranksExactAndPrefixMatchesAndCombinesCategoryFilter() {
        val fakeTools = listOf(
            SearchableTool(
                ToolCatalog.findById(ToolIds.AUD_VIDEO_TO_MP3)!!,
                "Video to MP3", "Extract audio as MP3", "audio video mp3", "Audio Tools"
            ),
            SearchableTool(
                ToolCatalog.findById(ToolIds.VID_TO_GIF)!!,
                "Video to GIF", "Convert clip to animated GIF", "video gif animated", "Video Tools"
            ),
            SearchableTool(
                ToolCatalog.findById(ToolIds.PDF_OCR_SEARCHABLE)!!,
                "Searchable PDF (OCR)", "Recognize text offline", "pdf ocr scan", "PDF Tools"
            )
        )

        val ocrMatches = ToolSearchEngine.filter(fakeTools, "ocr")
        assertEquals(1, ocrMatches.size)
        assertEquals(ToolIds.PDF_OCR_SEARCHABLE, ocrMatches.first().definition.id)

        val videoMatches = ToolSearchEngine.filter(fakeTools, "video", ToolCategory.VIDEO)
        assertEquals(1, videoMatches.size)
        assertEquals(ToolIds.VID_TO_GIF, videoMatches.first().definition.id)

        val emptyMatches = ToolSearchEngine.filter(fakeTools, "nonexistent_xyz")
        assertTrue(emptyMatches.isEmpty())
    }

    @Test
    fun targetSizeCalculator_convergesUnderTargetAndDownscalesWhenNeeded() {
        // Simulated encoder: size = 500_000 * scale^2 * (quality / 100)
        val res = TargetSizeCalculator.compressToTargetBytes(
            targetBytes = 100_000L,
            allowDownscale = true
        ) { scale, quality ->
            val bytes = (500_000.0 * scale * scale * (quality / 100.0)).toInt().coerceAtLeast(1024)
            ByteArray(bytes)
        }
        assertTrue(res.metTarget)
        assertTrue(res.bytes.size <= 100_000)
        assertFalse(res.requiredDownscale)

        // Very tight target that requires downscaling below minQuality
        val tight = TargetSizeCalculator.compressToTargetBytes(
            targetBytes = 5_000L,
            allowDownscale = true
        ) { scale, quality ->
            val bytes = (500_000.0 * scale * scale * (quality / 100.0)).toInt().coerceAtLeast(500)
            ByteArray(bytes)
        }
        assertTrue(tight.metTarget)
        assertTrue(tight.requiredDownscale)
        assertTrue(tight.bytes.size <= 5_000)
    }

    @Test
    fun pdfPageRangeParser_parsesRangesAndRejectsOutOfBounds() {
        val groups = PdfPageRangeParser.parseRangeGroups("1-3, 5, 7-8", totalPages = 10)
        assertEquals(listOf(listOf(0, 1, 2), listOf(4), listOf(6, 7)), groups)

        val chunks = PdfPageRangeParser.splitEveryN(totalPages = 7, chunkSize = 3)
        assertEquals(listOf(listOf(0, 1, 2), listOf(3, 4, 5), listOf(6)), chunks)

        var threw = false
        try {
            PdfPageRangeParser.parseRangeGroups("1-15", totalPages = 10)
        } catch (_: IllegalArgumentException) {
            threw = true
        }
        assertTrue("Out of bounds range must throw IllegalArgumentException", threw)
    }

    @Test
    fun collageLayoutTemplates_covers2Through9PhotosWithinNormalizedBounds() {
        for (count in 2..9) {
            val templates = CollageLayoutTemplates.templatesForCount(count)
            assertTrue("Expected >=1 template for $count photos", templates.isNotEmpty())
            for (t in templates) {
                assertEquals(count, t.cells.size)
                for (c in t.cells) {
                    assertTrue(c.left in 0f..1f && c.right in 0f..1f && c.left < c.right)
                    assertTrue(c.top in 0f..1f && c.bottom in 0f..1f && c.top < c.bottom)
                }
            }
        }
    }
}
