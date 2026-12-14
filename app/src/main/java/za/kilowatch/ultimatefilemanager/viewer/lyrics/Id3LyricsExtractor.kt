package za.kilowatch.ultimatefilemanager.viewer.lyrics

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.nio.charset.Charset

/**
 * Lightweight, pure-Kotlin ID3v2 (v2.2 / v2.3 / v2.4) lyrics extractor.
 *
 * Extracts embedded lyrics directly from MP3 streams without temp-file copies or
 * JAudioTagger mapping gaps, supporting:
 * - `USLT` (v2.3/v2.4) & `ULT` (v2.2) Unsynchronized Lyrics (plain or LRC-timestamped)
 * - `SYLT` (v2.3/v2.4) & `SLT` (v2.2) Synchronized Lyrics (binary timestamp-text pairs)
 * - `TXXX` user-defined text frames with lyrics descriptions (`LYRICS`, `SYNCEDLYRICS`, `UNSYNCEDLYRICS`)
 */
object Id3LyricsExtractor {

    private const val MAX_TAG_BYTES = 16 * 1024 * 1024 // 16 MB safety cap

    data class ExtractedLyrics(
        val syncedLines: List<LyricLine> = emptyList(),
        val unsyncedText: String = "",
        val language: String = ""
    )

    fun extract(input: InputStream): List<ExtractedLyrics> {
        val header = ByteArray(10)
        if (!readFully(input, header, 0, 10)) return emptyList()
        if (header[0] != 'I'.code.toByte() || header[1] != 'D'.code.toByte() || header[2] != '3'.code.toByte()) {
            return emptyList()
        }

        val majorVersion = header[3].toInt() and 0xFF
        if (majorVersion !in 2..4) return emptyList()

        val flags = header[5].toInt() and 0xFF
        val tagSize = readSyncSafeInt(header, 6)
        if (tagSize <= 0 || tagSize > MAX_TAG_BYTES) return emptyList()

        val rawTag = ByteArray(tagSize)
        if (!readFully(input, rawTag, 0, tagSize)) return emptyList()

        val tagUnsync = (flags and 0x80) != 0
        val hasExtHeader = (flags and 0x40) != 0 && majorVersion >= 3
        val tagData = if (tagUnsync && majorVersion < 4) removeUnsynchronisation(rawTag) else rawTag

        var offset = 0
        if (hasExtHeader && offset + 4 <= tagData.size) {
            val extSize = if (majorVersion == 4) {
                readSyncSafeInt(tagData, offset)
            } else {
                4 + readBigEndianInt(tagData, offset)
            }
            if (extSize > 0 && offset + extSize <= tagData.size) {
                offset += extSize
            }
        }

        val results = mutableListOf<ExtractedLyrics>()
        val frameHeaderSize = if (majorVersion == 2) 6 else 10

        while (offset + frameHeaderSize <= tagData.size) {
            if (tagData[offset] == 0.toByte()) break // Padding reached

            val frameId: String
            val frameSize: Int
            val frameFlags: Int
            if (majorVersion == 2) {
                frameId = String(tagData, offset, 3, Charsets.ISO_8859_1)
                frameSize = ((tagData[offset + 3].toInt() and 0xFF) shl 16) or
                    ((tagData[offset + 4].toInt() and 0xFF) shl 8) or
                    (tagData[offset + 5].toInt() and 0xFF)
                frameFlags = 0
            } else {
                frameId = String(tagData, offset, 4, Charsets.ISO_8859_1)
                frameSize = if (majorVersion == 4) {
                    readSyncSafeInt(tagData, offset + 4)
                } else {
                    readBigEndianInt(tagData, offset + 4)
                }
                frameFlags = ((tagData[offset + 8].toInt() and 0xFF) shl 8) or
                    (tagData[offset + 9].toInt() and 0xFF)
            }

            offset += frameHeaderSize
            if (frameSize <= 0 || offset + frameSize > tagData.size) break

            val isFrameUnsync = majorVersion == 4 && (frameFlags and 0x0002) != 0
            val hasDataLengthIndicator = majorVersion == 4 && (frameFlags and 0x0001) != 0
            var payload = tagData.copyOfRange(offset, offset + frameSize)
            offset += frameSize

            if (hasDataLengthIndicator && payload.size > 4) {
                payload = payload.copyOfRange(4, payload.size)
            }
            if (isFrameUnsync) {
                payload = removeUnsynchronisation(payload)
            }

            when (frameId) {
                "USLT", "ULT" -> parseUslt(payload)?.let { results.add(it) }
                "SYLT", "SLT" -> parseSylt(payload)?.let { results.add(it) }
                "TXXX", "TXX" -> parseTxxxLyrics(payload)?.let { results.add(it) }
            }
        }

        return results
    }

    private fun parseUslt(payload: ByteArray): ExtractedLyrics? {
        if (payload.size < 5) return null
        val encoding = payload[0].toInt() and 0xFF
        val lang = String(payload, 1, 3, Charsets.ISO_8859_1).trim('\u0000', ' ')
        val descEnd = findNullTerminator(payload, 4, encoding)
        val textStart = descEnd + terminatorLength(encoding)
        if (textStart >= payload.size) return null

        val text = decodeText(payload, textStart, payload.size - textStart, encoding).trim()
        if (text.isEmpty()) return null
        return ExtractedLyrics(unsyncedText = text, language = lang)
    }

    private fun parseSylt(payload: ByteArray): ExtractedLyrics? {
        // [encoding:1][lang:3][timestampFormat:1][contentType:1][descriptor\0][text\0 + timestamp:4]...
        if (payload.size < 8) return null
        val encoding = payload[0].toInt() and 0xFF
        val lang = String(payload, 1, 3, Charsets.ISO_8859_1).trim('\u0000', ' ')
        val timestampFormat = payload[4].toInt() and 0xFF
        if (timestampFormat != 2) {
            // Format 2 = milliseconds; Format 1 = MPEG frames (cannot convert without frame rate)
            // Still try if values look reasonable? Skip non-ms to avoid garbage timestamps.
            return null
        }
        val descEnd = findNullTerminator(payload, 6, encoding)
        var pos = descEnd + terminatorLength(encoding)
        val lines = mutableListOf<LyricLine>()

        while (pos < payload.size) {
            val textEnd = findNullTerminator(payload, pos, encoding)
            val termLen = terminatorLength(encoding)
            val tsPos = textEnd + termLen
            if (tsPos + 4 > payload.size) break
            val lineText = decodeText(payload, pos, textEnd - pos, encoding)
                .replace("\r", "")
                .replace("\n", " ")
                .trim()
            val tsMs = readBigEndianUInt32(payload, tsPos)
            lines.add(LyricLine(timestampMs = tsMs, text = lineText))
            pos = tsPos + 4
        }

        if (lines.isEmpty()) return null
        return ExtractedLyrics(syncedLines = lines.sortedBy { it.timestampMs }, language = lang)
    }

    private fun parseTxxxLyrics(payload: ByteArray): ExtractedLyrics? {
        if (payload.size < 2) return null
        val encoding = payload[0].toInt() and 0xFF
        val descEnd = findNullTerminator(payload, 1, encoding)
        val desc = decodeText(payload, 1, descEnd - 1, encoding).trim()
        val isLyricsDesc = desc.equals("LYRICS", ignoreCase = true) ||
            desc.equals("UNSYNCEDLYRICS", ignoreCase = true) ||
            desc.equals("SYNCEDLYRICS", ignoreCase = true) ||
            desc.equals("LYRIC", ignoreCase = true)
        if (!isLyricsDesc) return null

        val valStart = descEnd + terminatorLength(encoding)
        if (valStart >= payload.size) return null
        val text = decodeText(payload, valStart, payload.size - valStart, encoding).trim()
        if (text.isEmpty()) return null
        return ExtractedLyrics(unsyncedText = text)
    }

    private fun decodeText(bytes: ByteArray, offset: Int, length: Int, encoding: Int): String {
        if (length <= 0 || offset < 0 || offset + length > bytes.size) return ""
        return when (encoding) {
            0 -> String(bytes, offset, length, Charsets.ISO_8859_1)
            1 -> String(bytes, offset, length, Charsets.UTF_16) // Handles BOM automatically
            2 -> String(bytes, offset, length, Charset.forName("UTF-16BE"))
            3 -> String(bytes, offset, length, Charsets.UTF_8)
            else -> String(bytes, offset, length, Charsets.UTF_8)
        }.trimEnd('\u0000')
    }

    private fun findNullTerminator(bytes: ByteArray, start: Int, encoding: Int): Int {
        val isTwoByte = encoding == 1 || encoding == 2
        var i = start
        if (isTwoByte) {
            while (i + 1 < bytes.size) {
                if (bytes[i] == 0.toByte() && bytes[i + 1] == 0.toByte()) return i
                i += 2
            }
            return bytes.size
        } else {
            while (i < bytes.size) {
                if (bytes[i] == 0.toByte()) return i
                i++
            }
            return bytes.size
        }
    }

    private fun terminatorLength(encoding: Int): Int = if (encoding == 1 || encoding == 2) 2 else 1

    private fun removeUnsynchronisation(data: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(data.size)
        var i = 0
        while (i < data.size) {
            val b = data[i]
            out.write(b.toInt() and 0xFF)
            if (b == 0xFF.toByte() && i + 1 < data.size && data[i + 1] == 0x00.toByte()) {
                i++ // Skip inserted 0x00 byte
            }
            i++
        }
        return out.toByteArray()
    }

    private fun readSyncSafeInt(bytes: ByteArray, offset: Int): Int {
        return ((bytes[offset].toInt() and 0x7F) shl 21) or
            ((bytes[offset + 1].toInt() and 0x7F) shl 14) or
            ((bytes[offset + 2].toInt() and 0x7F) shl 7) or
            (bytes[offset + 3].toInt() and 0x7F)
    }

    private fun readBigEndianInt(bytes: ByteArray, offset: Int): Int {
        return ((bytes[offset].toInt() and 0xFF) shl 24) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 16) or
            ((bytes[offset + 2].toInt() and 0xFF) shl 8) or
            (bytes[offset + 3].toInt() and 0xFF)
    }

    private fun readBigEndianUInt32(bytes: ByteArray, offset: Int): Long {
        return ((bytes[offset].toLong() and 0xFFL) shl 24) or
            ((bytes[offset + 1].toLong() and 0xFFL) shl 16) or
            ((bytes[offset + 2].toLong() and 0xFFL) shl 8) or
            (bytes[offset + 3].toLong() and 0xFFL)
    }

    private fun readFully(input: InputStream, buffer: ByteArray, offset: Int, length: Int): Boolean {
        var total = 0
        while (total < length) {
            val read = input.read(buffer, offset + total, length - total)
            if (read <= 0) return false
            total += read
        }
        return true
    }
}
