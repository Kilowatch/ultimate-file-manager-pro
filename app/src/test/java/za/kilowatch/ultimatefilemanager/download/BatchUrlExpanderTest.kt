package za.kilowatch.ultimatefilemanager.download

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BatchUrlExpanderTest {

    @Test
    fun expandPattern_expandsZeroPaddedSequence() {
        val res = BatchUrlExpander.expandPattern("https://example.com/file_[01-05].zip")
        assertEquals(5, res.validUrls.size)
        assertEquals("https://example.com/file_01.zip", res.validUrls.first())
        assertEquals("https://example.com/file_05.zip", res.validUrls.last())
        assertFalse(res.truncatedByCap)
    }

    @Test
    fun expandPattern_supportsStepAndMaxCap() {
        val stepped = BatchUrlExpander.expandPattern("https://example.com/p_[1-10:2].bin")
        assertEquals(
            listOf(
                "https://example.com/p_1.bin",
                "https://example.com/p_3.bin",
                "https://example.com/p_5.bin",
                "https://example.com/p_7.bin",
                "https://example.com/p_9.bin"
            ),
            stepped.validUrls
        )

        val capped = BatchUrlExpander.expandPattern("https://example.com/item_[1-1000].bin", maxUrls = 50)
        assertEquals(50, capped.validUrls.size)
        assertTrue(capped.truncatedByCap)
    }

    @Test
    fun parseLines_filtersInvalidAndCommentsAndDeduplicates() {
        val raw = """
            # Comment line
            https://example.com/a.zip
            not-a-valid-url
            https://example.com/a.zip
            https://example.com/part_[01-03].rar
            ftp://unsupported.example.com/file.bin
        """.trimIndent()

        val result = BatchUrlExpander.parseLines(raw)
        assertEquals(4, result.validUrls.size)
        assertEquals(2, result.invalidLines.size)
        assertFalse(result.truncatedByCap)
    }
}
