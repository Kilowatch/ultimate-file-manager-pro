package za.kilowatch.ultimatefilemanager.viewer.lyrics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LrcParserTest {

    @Test
    fun parsesStandardAndMillisecondTimestamps() {
        val raw = """
            [ar:Test Artist]
            [ti:Test Song]
            [offset:250]
            [00:05.50]First line
            [00:10.125]Second line
            [01:02]Third line
        """.trimIndent()

        val result = LrcParser.parse(raw)
        assertTrue(result.isSynced)
        assertEquals(250L, result.lrcOffsetMs)
        assertEquals(3, result.lines.size)
        assertEquals(5_500L, result.lines[0].timestampMs)
        assertEquals("First line", result.lines[0].text)
        assertEquals(10_125L, result.lines[1].timestampMs)
        assertEquals("Second line", result.lines[1].text)
        assertEquals(62_000L, result.lines[2].timestampMs)
        assertEquals("Third line", result.lines[2].text)
    }

    @Test
    fun expandsMultiTimestampLinesAndSortsChronologically() {
        val raw = """
            [00:10.00][00:45.00]Chorus line
            [00:20.00]Verse line
        """.trimIndent()

        val result = LrcParser.parse(raw)
        assertTrue(result.isSynced)
        assertEquals(3, result.lines.size)
        assertEquals(10_000L, result.lines[0].timestampMs)
        assertEquals("Chorus line", result.lines[0].text)
        assertEquals(20_000L, result.lines[1].timestampMs)
        assertEquals("Verse line", result.lines[1].text)
        assertEquals(45_000L, result.lines[2].timestampMs)
        assertEquals("Chorus line", result.lines[2].text)
    }

    @Test
    fun stripsEnhancedLrcInlineTagsAndUtf8Bom() {
        val raw = "\uFEFF[00:01.00]<00:01.00>Hello <00:01.50>world"
        val result = LrcParser.parse(raw)
        assertTrue(result.isSynced)
        assertEquals(1, result.lines.size)
        assertEquals("Hello world", result.lines[0].text)
    }

    @Test
    fun fallsBackToUnsyncedPlainTextWhenNoTimestamps() {
        val raw = """
            Line one of lyrics
            Line two of lyrics
        """.trimIndent()

        val result = LrcParser.parse(raw)
        assertFalse(result.isSynced)
        assertTrue(result.lines.isEmpty())
        assertTrue(result.plainText.contains("Line one of lyrics"))
        assertTrue(result.plainText.contains("Line two of lyrics"))
    }

    @Test
    fun binarySearchFindsActiveLineWithOffset() {
        val lines = listOf(
            LyricLine(1_000L, "One"),
            LyricLine(5_000L, "Two"),
            LyricLine(10_000L, "Three")
        )
        assertEquals(-1, LrcParser.findActiveLineIndex(lines, 500L, 0L))
        assertEquals(0, LrcParser.findActiveLineIndex(lines, 1_000L, 0L))
        assertEquals(0, LrcParser.findActiveLineIndex(lines, 4_999L, 0L))
        assertEquals(1, LrcParser.findActiveLineIndex(lines, 5_000L, 0L))
        assertEquals(2, LrcParser.findActiveLineIndex(lines, 9_600L, 500L))
        assertEquals(1, LrcParser.findActiveLineIndex(lines, 10_200L, -500L))
    }
}
