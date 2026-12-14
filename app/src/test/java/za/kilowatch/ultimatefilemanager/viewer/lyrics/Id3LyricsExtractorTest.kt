package za.kilowatch.ultimatefilemanager.viewer.lyrics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

class Id3LyricsExtractorTest {

    @Test
    fun extractsId3v23UsltUtf8AndTxxx() {
        val usltBody = ByteArrayOutputStream().apply {
            write(3) // UTF-8
            write("eng".toByteArray(Charsets.ISO_8859_1))
            write(0) // empty descriptor
            write("[00:05.00]Hello ID3".toByteArray(Charsets.UTF_8))
        }.toByteArray()

        val tagBytes = buildId3v23Tag(listOf("USLT" to usltBody))
        val extracted = Id3LyricsExtractor.extract(ByteArrayInputStream(tagBytes))
        assertEquals(1, extracted.size)
        assertEquals("eng", extracted[0].language)
        assertEquals("[00:05.00]Hello ID3", extracted[0].unsyncedText)
    }

    @Test
    fun extractsId3v24SyltSyncedLyrics() {
        val syltBody = ByteArrayOutputStream().apply {
            write(3) // UTF-8
            write("eng".toByteArray(Charsets.ISO_8859_1))
            write(2) // Timestamp format: milliseconds
            write(1) // Content type: lyrics
            write(0) // empty descriptor
            write("Line one".toByteArray(Charsets.UTF_8))
            write(0)
            write(byteArrayOf(0x00, 0x00, 0x07, 0xD0.toByte())) // 2000ms
            write("Line two".toByteArray(Charsets.UTF_8))
            write(0)
            write(byteArrayOf(0x00, 0x00, 0x13, 0x88.toByte())) // 5000ms
        }.toByteArray()

        val tagBytes = buildId3v24Tag(listOf("SYLT" to syltBody))
        val extracted = Id3LyricsExtractor.extract(ByteArrayInputStream(tagBytes))
        assertEquals(1, extracted.size)
        assertTrue(extracted[0].syncedLines.size == 2)
        assertEquals(2000L, extracted[0].syncedLines[0].timestampMs)
        assertEquals("Line one", extracted[0].syncedLines[0].text)
        assertEquals(5000L, extracted[0].syncedLines[1].timestampMs)
        assertEquals("Line two", extracted[0].syncedLines[1].text)
    }

    @Test
    fun extractsTxxxLyricsFrame() {
        val txxxBody = ByteArrayOutputStream().apply {
            write(3) // UTF-8
            write("LYRICS".toByteArray(Charsets.UTF_8))
            write(0)
            write("Custom TXXX lyrics".toByteArray(Charsets.UTF_8))
        }.toByteArray()

        val tagBytes = buildId3v23Tag(listOf("TXXX" to txxxBody))
        val extracted = Id3LyricsExtractor.extract(ByteArrayInputStream(tagBytes))
        assertEquals(1, extracted.size)
        assertEquals("Custom TXXX lyrics", extracted[0].unsyncedText)
    }

    private fun buildId3v23Tag(frames: List<Pair<String, ByteArray>>): ByteArray {
        val body = ByteArrayOutputStream()
        for ((id, payload) in frames) {
            body.write(id.toByteArray(Charsets.ISO_8859_1))
            body.write(bigEndianInt(payload.size))
            body.write(byteArrayOf(0, 0))
            body.write(payload)
        }
        val bodyBytes = body.toByteArray()
        return ByteArrayOutputStream().apply {
            write("ID3".toByteArray(Charsets.ISO_8859_1))
            write(3)
            write(0)
            write(0)
            write(syncSafeInt(bodyBytes.size))
            write(bodyBytes)
        }.toByteArray()
    }

    private fun buildId3v24Tag(frames: List<Pair<String, ByteArray>>): ByteArray {
        val body = ByteArrayOutputStream()
        for ((id, payload) in frames) {
            body.write(id.toByteArray(Charsets.ISO_8859_1))
            body.write(syncSafeInt(payload.size))
            body.write(byteArrayOf(0, 0))
            body.write(payload)
        }
        val bodyBytes = body.toByteArray()
        return ByteArrayOutputStream().apply {
            write("ID3".toByteArray(Charsets.ISO_8859_1))
            write(4)
            write(0)
            write(0)
            write(syncSafeInt(bodyBytes.size))
            write(bodyBytes)
        }.toByteArray()
    }

    private fun bigEndianInt(v: Int): ByteArray = byteArrayOf(
        ((v ushr 24) and 0xFF).toByte(),
        ((v ushr 16) and 0xFF).toByte(),
        ((v ushr 8) and 0xFF).toByte(),
        (v and 0xFF).toByte()
    )

    private fun syncSafeInt(v: Int): ByteArray = byteArrayOf(
        ((v ushr 21) and 0x7F).toByte(),
        ((v ushr 14) and 0x7F).toByte(),
        ((v ushr 7) and 0x7F).toByte(),
        (v and 0x7F).toByte()
    )
}
