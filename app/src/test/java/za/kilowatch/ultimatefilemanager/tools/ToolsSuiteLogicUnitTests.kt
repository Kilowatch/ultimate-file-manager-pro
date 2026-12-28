package za.kilowatch.ultimatefilemanager.tools

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import za.kilowatch.ultimatefilemanager.tools.common.ToolOutputDestination
import za.kilowatch.ultimatefilemanager.tools.model.CollageLayoutTemplates
import za.kilowatch.ultimatefilemanager.tools.model.PdfPageRangeParser
import za.kilowatch.ultimatefilemanager.tools.model.TargetSizeCalculator
import za.kilowatch.ultimatefilemanager.tools.model.ToolCatalog
import za.kilowatch.ultimatefilemanager.tools.model.ToolIds
import za.kilowatch.ultimatefilemanager.util.ExifCleanDestinationMode

/**
 * Plain-JUnit regression & logic verification suite covering pure-Kotlin helpers across
 * the Tools Suite (PDF, Image, Video, Audio, EXIF, and Output Destination).
 */
class ToolsSuiteLogicUnitTests {

    @Test
    fun `sanitizeFileName strips control chars, trailing dots, and clamps UTF-8 to 255 bytes`() {
        val dirty = "my\u0000file\nname\t:bad*chars?.pdf...   "
        val clean = ToolOutputDestination.sanitizeFileName(dirty)
        assertFalse(clean.contains('\u0000'))
        assertFalse(clean.contains('\n'))
        assertFalse(clean.contains('\t'))
        assertFalse(clean.endsWith('.'))
        assertFalse(clean.endsWith(' '))

        val hugeName = "a".repeat(300) + ".mp4"
        val clamped = ToolOutputDestination.sanitizeFileName(hugeName)
        assertTrue(clamped.toByteArray(Charsets.UTF_8).size <= 255)
        assertTrue(clamped.endsWith(".mp4"))
    }

    @Test
    fun `uniqueFileName prevents remote and local collisions case-insensitively`() {
        val existing = setOf("report.pdf", "REPORT_1.PDF")
        val next = ToolOutputDestination.uniqueFileName("report.pdf", existing)
        assertEquals("report_2.pdf", next)
    }

    @Test
    fun `joinRemotePath rejects path traversal segments`() {
        assertEquals("/folder/out.pdf", ToolOutputDestination.joinRemotePath("/folder/../.", "out.pdf"))
        assertEquals("/output", ToolOutputDestination.joinRemotePath("/", ".."))
    }

    @Test
    fun `collage templates provide at least 2 distinct layouts for every count from 2 to 9`() {
        for (count in 2..9) {
            val templates = CollageLayoutTemplates.templatesForCount(count)
            assertTrue("Expected >= 2 templates for $count photos, got ${templates.size}", templates.size >= 2)
            for (tpl in templates) {
                assertEquals("Template ${tpl.label} cell count mismatch", count, tpl.cells.size)
                for (cell in tpl.cells) {
                    assertTrue(cell.left >= 0f && cell.right <= 1.001f && cell.right > cell.left)
                    assertTrue(cell.top >= 0f && cell.bottom <= 1.001f && cell.bottom > cell.top)
                }
            }
        }
    }

    @Test
    fun `target size calculator meets reachable targets and flags unreachable targets`() {
        val reachable = TargetSizeCalculator.compressToTargetBytes(
            targetBytes = 50_000L,
            encode = { scale, quality -> ByteArray((100_000.0 * (quality / 100.0) * scale * scale).toInt().coerceAtLeast(1)) }
        )
        assertTrue(reachable.metTarget)
        assertTrue(reachable.bytes.size <= 50_000)

        val unreachable = TargetSizeCalculator.compressToTargetBytes(
            targetBytes = 100L,
            encode = { _, _ -> ByteArray(5_000) }
        )
        assertFalse(unreachable.metTarget)
        assertTrue(unreachable.requiredDownscale)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `target size calculator rejects zero target bytes`() {
        TargetSizeCalculator.compressToTargetBytes(0L) { _, _ -> ByteArray(1000) }
    }

    @Test
    fun `pdf page range parser splits ranges and chunks accurately`() {
        val groups = PdfPageRangeParser.parseRangeGroups("1-3, 5, 7-8", 10)
        assertEquals(listOf(listOf(0, 1, 2), listOf(4), listOf(6, 7)), groups)

        val chunks = PdfPageRangeParser.splitEveryN(5, 2)
        assertEquals(listOf(listOf(0, 1), listOf(2, 3), listOf(4)), chunks)
    }

    @Test
    fun `exif clean destination modes are explicit and distinct`() {
        val modes = ExifCleanDestinationMode.values()
        assertEquals(3, modes.size)
        assertNotEquals(
            ExifCleanDestinationMode.OVERWRITE_IN_PLACE,
            ExifCleanDestinationMode.SAVE_COPY_SAME_DIR
        )
        assertNotEquals(
            ExifCleanDestinationMode.SAVE_COPY_SAME_DIR,
            ExifCleanDestinationMode.SAVE_TO_CUSTOM_DIR
        )
    }

    @Test
    fun `tool catalog registers all 40 tools with unique IDs`() {
        assertEquals(40, ToolCatalog.allTools.size)
        assertEquals(40, ToolCatalog.allTools.map { it.id }.toSet().size)
        assertTrue(ToolCatalog.findById(ToolIds.VID_SPEED) != null)
        assertTrue(ToolCatalog.findById(ToolIds.PDF_WATERMARK) != null)
        assertTrue(ToolCatalog.findById(ToolIds.IMG_REMOVE_LOCATION) != null)
    }
}
