package za.kilowatch.ultimatefilemanager.viewer.lyrics

/**
 * Pure-Kotlin LRC & plain-text lyrics parser with zero Android framework dependencies.
 *
 * Supports:
 * - Standard `[mm:ss.xx]`, `[mm:ss.xxx]`, and `[mm:ss]` timestamps
 * - Multiple timestamps per line (`[00:12.00][01:05.00]Chorus`)
 * - LRC header metadata (`[ar:]`, `[ti:]`, `[al:]`, `[au:]`, `[by:]`, `[length:]`, `[re:]`, `[ve:]`, `[offset:]`)
 * - Enhanced LRC inline word tags (`<mm:ss.xx>`) stripped cleanly for line-level display
 * - UTF-8 BOM stripping and plain-text unsynced fallback
 */
object LrcParser {

    private val TIMESTAMP_REGEX = Regex("""\[(\d{1,3}):(\d{2})(?:[.:](\d{1,3}))?]""")
    private val INLINE_WORD_TAG_REGEX = Regex("""<\d{1,3}:\d{2}(?:[.:]\d{1,3})?>""")
    private val OFFSET_TAG_REGEX = Regex("""^\[offset:\s*([+-]?\d+)\s*]$""", RegexOption.IGNORE_CASE)
    private val META_TAG_REGEX = Regex("""^\[(ar|ti|al|au|by|length|re|ve|offset):.*]$""", RegexOption.IGNORE_CASE)

    data class ParseResult(
        val isSynced: Boolean,
        val lines: List<LyricLine>,
        val plainText: String,
        val lrcOffsetMs: Long
    )

    fun parse(rawContent: String): ParseResult {
        val cleaned = rawContent.removePrefix("\uFEFF").trim()
        if (cleaned.isEmpty()) {
            return ParseResult(isSynced = false, lines = emptyList(), plainText = "", lrcOffsetMs = 0L)
        }

        var lrcOffsetMs = 0L
        val timedLines = mutableListOf<LyricLine>()
        val plainBuilder = mutableListOf<String>()

        for (rawLine in cleaned.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty()) {
                plainBuilder.add("")
                continue
            }

            val offsetMatch = OFFSET_TAG_REGEX.matchEntire(line)
            if (offsetMatch != null) {
                lrcOffsetMs = offsetMatch.groupValues[1].toLongOrNull() ?: 0L
                continue
            }

            if (META_TAG_REGEX.matches(line)) {
                continue
            }

            val matches = TIMESTAMP_REGEX.findAll(line).toList()
            if (matches.isEmpty()) {
                val textOnly = INLINE_WORD_TAG_REGEX.replace(line, "").trim()
                if (textOnly.isNotEmpty()) {
                    plainBuilder.add(textOnly)
                }
                continue
            }

            val textStart = matches.last().range.last + 1
            val rawText = if (textStart <= line.length) line.substring(textStart) else ""
            val lyricText = INLINE_WORD_TAG_REGEX.replace(rawText, "").trim()

            for (m in matches) {
                val minutes = m.groupValues[1].toLongOrNull() ?: continue
                val seconds = m.groupValues[2].toLongOrNull() ?: continue
                val fracStr = m.groupValues[3]
                val millis = when (fracStr.length) {
                    0 -> 0L
                    1 -> (fracStr.toLongOrNull() ?: 0L) * 100L
                    2 -> (fracStr.toLongOrNull() ?: 0L) * 10L
                    else -> fracStr.take(3).toLongOrNull() ?: 0L
                }
                val timestampMs = (minutes * 60_000L) + (seconds * 1_000L) + millis
                timedLines.add(LyricLine(timestampMs = timestampMs, text = lyricText))
            }
            if (lyricText.isNotEmpty()) {
                plainBuilder.add(lyricText)
            }
        }

        if (timedLines.isNotEmpty()) {
            val sorted = timedLines.sortedBy { it.timestampMs }
            val plainFallback = sorted.joinToString("\n") { it.text }.trim()
            return ParseResult(
                isSynced = true,
                lines = sorted,
                plainText = plainFallback,
                lrcOffsetMs = lrcOffsetMs
            )
        }

        val plainText = plainBuilder.joinToString("\n").trim()
        return ParseResult(
            isSynced = false,
            lines = emptyList(),
            plainText = plainText,
            lrcOffsetMs = 0L
        )
    }

    /**
     * Binary search for the active lyric line at [positionMs] adjusted by [offsetMs].
     * Returns -1 if [lines] is empty or playback is before the first timestamp.
     */
    fun findActiveLineIndex(lines: List<LyricLine>, positionMs: Long, offsetMs: Long = 0L): Int {
        if (lines.isEmpty()) return -1
        val effectivePos = positionMs + offsetMs
        if (effectivePos < lines[0].timestampMs) return -1

        var low = 0
        var high = lines.lastIndex
        var best = 0
        while (low <= high) {
            val mid = (low + high) ushr 1
            val ts = lines[mid].timestampMs
            if (ts <= effectivePos) {
                best = mid
                low = mid + 1
            } else {
                high = mid - 1
            }
        }
        return best
    }
}
