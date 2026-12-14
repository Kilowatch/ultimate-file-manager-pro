package za.kilowatch.ultimatefilemanager.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class ShareReceiverHelperTest {

    @Test
    fun sanitizeFileName_preservesUnicodeDashesSpacesAndDots() {
        val input = "Package info –– com.magic.apps.pack.view.txt"
        assertEquals("Package info –– com.magic.apps.pack.view.txt", ShareReceiverHelper.sanitizeFileName(input))
    }

    @Test
    fun sanitizeFileName_replacesIllegalFilesystemChars() {
        assertEquals("a_b_c.txt", ShareReceiverHelper.sanitizeFileName("a/b:c.txt"))
        assertEquals("shared_file", ShareReceiverHelper.sanitizeFileName("   "))
    }

    @Test
    fun formatDuplicateName_appendsSpaceParenthesizedCounter() {
        assertEquals("apps-2026-12-07 (1).json", ShareReceiverHelper.formatDuplicateName("apps-2026-12-07.json", 1))
        assertEquals("apps-2026-12-07 (2).md", ShareReceiverHelper.formatDuplicateName("apps-2026-12-07.md", 2))
        assertEquals("README (1)", ShareReceiverHelper.formatDuplicateName("README", 1))
    }

    @Test
    fun extensionForMimeType_resolvesTextCsvMarkdownJson() {
        assertEquals("txt", ShareReceiverHelper.extensionForMimeType("text/plain; charset=utf-8"))
        assertEquals("csv", ShareReceiverHelper.extensionForMimeType("text/csv"))
        assertEquals("md", ShareReceiverHelper.extensionForMimeType("text/markdown"))
        assertEquals("json", ShareReceiverHelper.extensionForMimeType("application/json"))
    }
}
