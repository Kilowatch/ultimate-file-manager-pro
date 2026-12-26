package za.kilowatch.ultimatefilemanager.tools

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import za.kilowatch.ultimatefilemanager.tools.common.ToolOutputDestination

class ToolOutputDestinationTest {

    @Test
    fun `local destination serialize and deserialize round-trip`() {
        val original = ToolOutputDestination.Local(
            dirPath = "/storage/emulated/0/Documents/UFM Tools",
            displayLabel = "/storage/emulated/0/Documents/UFM Tools"
        )
        val restored = ToolOutputDestination.deserialize(original.serialize())
        assertEquals(original, restored)
    }

    @Test
    fun `network destination serialize and deserialize round-trip`() {
        val original = ToolOutputDestination.Network(
            shareId = "smb-share-42",
            remotePath = "/Media/Exports",
            displayLabel = "NAS:/Media/Exports"
        )
        val restored = ToolOutputDestination.deserialize(original.serialize())
        assertEquals(original, restored)
    }

    @Test
    fun `deserialize handles blank and malformed values safely`() {
        assertNull(ToolOutputDestination.deserialize(null))
        assertNull(ToolOutputDestination.deserialize(""))
        assertNull(ToolOutputDestination.deserialize("X\tinvalid"))
        assertNull(ToolOutputDestination.deserialize("L\t"))
        assertNull(ToolOutputDestination.deserialize("N\t"))
    }

    @Test
    fun `splitSmbServerModePath extracts share segment and remainder`() {
        assertEquals(
            Pair("/Media", "Photos/2026"),
            ToolOutputDestination.splitSmbServerModePath("/Media/Photos/2026")
        )
        assertEquals(
            Pair("/Media", ""),
            ToolOutputDestination.splitSmbServerModePath("/Media")
        )
        assertNull(ToolOutputDestination.splitSmbServerModePath("   /  "))
    }

    @Test
    fun `joinRemotePath normalizes slashes and rejects traversal segments`() {
        assertEquals("/out.pdf", ToolOutputDestination.joinRemotePath("/", "out.pdf"))
        assertEquals("/out.pdf", ToolOutputDestination.joinRemotePath("", "out.pdf"))
        assertEquals("/Media/Exports/out.pdf", ToolOutputDestination.joinRemotePath("/Media/Exports/", "out.pdf"))
        assertEquals("/Media/output", ToolOutputDestination.joinRemotePath("/Media/../..", ".."))
        assertEquals("/Media/output", ToolOutputDestination.joinRemotePath("/Media/.", "."))
    }

    @Test
    fun `uniqueFileName avoids collisions case-insensitively and sanitizes traversal names`() {
        val existing = setOf("Report.pdf", "report_1.pdf")
        assertEquals("report_2.pdf", ToolOutputDestination.uniqueFileName("report.pdf", existing))
        assertEquals("fresh.pdf", ToolOutputDestination.uniqueFileName("fresh.pdf", existing))
        assertEquals("output", ToolOutputDestination.uniqueFileName("..", existing))
        assertEquals("output", ToolOutputDestination.uniqueFileName(".", existing))
    }

    @Test
    fun `buildCustomFileName sanitizes custom input and avoids duplicate extensions`() {
        assertEquals("MyReport.pdf", ToolOutputDestination.buildCustomFileName("MyReport", "fallback", "pdf"))
        assertEquals("MyReport.pdf", ToolOutputDestination.buildCustomFileName("MyReport.PDF", "fallback", "pdf"))
        assertEquals("fallback.pdf", ToolOutputDestination.buildCustomFileName("   ", "fallback", "pdf"))
        assertEquals("fallback.pdf", ToolOutputDestination.buildCustomFileName("..", "fallback", "pdf"))
        assertEquals("a_b_c.mp3", ToolOutputDestination.buildCustomFileName("a/b:c", "fallback", "mp3"))
    }

    @Test
    fun `sanitizePrefix returns null for blank or traversal values`() {
        assertEquals("Holiday", ToolOutputDestination.sanitizePrefix(" Holiday "))
        assertNull(ToolOutputDestination.sanitizePrefix("   "))
        assertNull(ToolOutputDestination.sanitizePrefix(".."))
    }
}
