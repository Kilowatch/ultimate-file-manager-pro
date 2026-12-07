package za.kilowatch.ultimatefilemanager.download

import java.net.URLDecoder
import java.nio.charset.StandardCharsets

/**
 * Pure-Kotlin multi-segment partitioning, dynamic work-stealing, Content-Disposition parsing,
 * and resume validator (ETag / Last-Modified) logic. Zero Android imports for plain JUnit tests.
 */
object SegmentSplitter {

    enum class SegmentStatus {
        PENDING,
        ACTIVE,
        PAUSED,
        COMPLETED,
        ERROR
    }

    data class SegmentState(
        val index: Int,
        val startByte: Long,
        var endByte: Long, // inclusive; -1L for unknown-length single stream
        var downloadedBytes: Long = 0L,
        var status: SegmentStatus = SegmentStatus.PENDING
    ) {
        val totalBytes: Long
            get() = if (endByte < 0L) -1L else (endByte - startByte + 1L).coerceAtLeast(0L)

        val currentOffset: Long
            get() = startByte + downloadedBytes

        val remainingBytes: Long
            get() = if (endByte < 0L) Long.MAX_VALUE else (totalBytes - downloadedBytes).coerceAtLeast(0L)

        val progressFraction: Float
            get() {
                val total = totalBytes
                if (total <= 0L) return if (status == SegmentStatus.COMPLETED) 1f else 0f
                return (downloadedBytes.toFloat() / total.toFloat()).coerceIn(0f, 1f)
            }
    }

    /**
     * Partitions [totalBytes] into up to [requestedSegments] contiguous inclusive byte ranges.
     * Falls back to a single segment if [totalBytes] <= 0, [supportsRange] is false,
     * or the file is smaller than [minSplitSizeBytes].
     */
    fun computeInitialSegments(
        totalBytes: Long,
        requestedSegments: Int,
        minSplitSizeBytes: Long = DownloadPreferencesManager.DEFAULT_MIN_SPLIT_SIZE_BYTES,
        supportsRange: Boolean = true
    ): List<SegmentState> {
        if (!supportsRange || totalBytes <= 0L) {
            return listOf(
                SegmentState(
                    index = 0,
                    startByte = 0L,
                    endByte = if (totalBytes > 0L) totalBytes - 1L else -1L,
                    downloadedBytes = 0L,
                    status = SegmentStatus.PENDING
                )
            )
        }

        val safeRequested = requestedSegments.coerceIn(
            DownloadPreferencesManager.MIN_SEGMENTS,
            DownloadPreferencesManager.MAX_SEGMENTS
        )
        val safeMinSplit = minSplitSizeBytes.coerceAtLeast(256L * 1024L)

        if (safeRequested <= 1 || totalBytes < safeMinSplit) {
            return listOf(
                SegmentState(
                    index = 0,
                    startByte = 0L,
                    endByte = totalBytes - 1L,
                    downloadedBytes = 0L,
                    status = SegmentStatus.PENDING
                )
            )
        }

        // Never create more segments than totalBytes / (minSplit / 2) so chunks stay meaningful
        val maxUsefulSegments = (totalBytes / (safeMinSplit / 2L).coerceAtLeast(1L))
            .coerceIn(1L, safeRequested.toLong())
            .toInt()
        val count = maxUsefulSegments.coerceIn(1, safeRequested)

        val baseSize = totalBytes / count
        val remainder = totalBytes % count
        val segments = ArrayList<SegmentState>(count)
        var cursor = 0L
        for (i in 0 until count) {
            val length = baseSize + if (i < remainder) 1L else 0L
            val end = cursor + length - 1L
            segments.add(
                SegmentState(
                    index = i,
                    startByte = cursor,
                    endByte = end,
                    downloadedBytes = 0L,
                    status = SegmentStatus.PENDING
                )
            )
            cursor = end + 1L
        }
        return segments
    }

    /**
     * Dynamic work-stealing: finds the ACTIVE segment with the largest remaining byte range.
     * If its remaining bytes >= [minSplitSizeBytes], bisects its remaining range in half,
     * shrinks the donor's [SegmentState.endByte], and appends & returns a new [SegmentState]
     * covering the upper half. Returns `null` if no segment is eligible for splitting.
     *
     * Caller must hold the lock protecting [segments].
     */
    fun stealLargestSegment(
        segments: MutableList<SegmentState>,
        minSplitSizeBytes: Long = DownloadPreferencesManager.DEFAULT_MIN_SPLIT_SIZE_BYTES
    ): SegmentState? {
        val threshold = minSplitSizeBytes.coerceAtLeast(256L * 1024L)
        val donor = segments
            .filter { it.status == SegmentStatus.ACTIVE && it.endByte > 0L && it.remainingBytes >= threshold }
            .maxByOrNull { it.remainingBytes }
            ?: return null

        val remaining = donor.remainingBytes
        val half = remaining / 2L
        if (half <= 0L) return null

        val newStart = donor.currentOffset + half
        val originalEnd = donor.endByte
        if (newStart > originalEnd) return null

        donor.endByte = newStart - 1L
        val nextIndex = (segments.maxOfOrNull { it.index } ?: -1) + 1
        val stolen = SegmentState(
            index = nextIndex,
            startByte = newStart,
            endByte = originalEnd,
            downloadedBytes = 0L,
            status = SegmentStatus.PENDING
        )
        segments.add(stolen)
        return stolen
    }

    /**
     * Parses a filename from an HTTP `Content-Disposition` header (supporting both RFC 5987
     * `filename*=UTF-8''...` and standard `filename="..."` / `filename=...`) and sanitizes it
     * against path traversal and illegal filesystem characters.
     */
    fun parseContentDispositionFileName(header: String?): String? {
        if (header.isNullOrBlank()) return null

        // 1. Prefer RFC 5987 filename*=charset'lang'percent-encoded-value
        val extRegex = Regex("""filename\*\s*=\s*(?:([^']*)'[^']*')?([^;\r\n]+)""", RegexOption.IGNORE_CASE)
        extRegex.find(header)?.let { match ->
            val charsetName = match.groupValues[1].trim().ifBlank { "UTF-8" }
            val rawValue = match.groupValues[2].trim().trim('"')
            val decoded = try {
                URLDecoder.decode(rawValue, charsetName)
            } catch (_: Exception) {
                try {
                    URLDecoder.decode(rawValue, StandardCharsets.UTF_8.name())
                } catch (_: Exception) {
                    rawValue
                }
            }
            sanitizeFileName(decoded)?.let { return it }
        }

        // 2. Fallback to standard filename="..." or filename=...
        val quotedRegex = Regex("""filename\s*=\s*"([^"\r\n]+)"""", RegexOption.IGNORE_CASE)
        quotedRegex.find(header)?.let { match ->
            sanitizeFileName(match.groupValues[1])?.let { return it }
        }

        val unquotedRegex = Regex("""filename\s*=\s*([^;\r\n]+)""", RegexOption.IGNORE_CASE)
        unquotedRegex.find(header)?.let { match ->
            sanitizeFileName(match.groupValues[1].trim().trim('"'))?.let { return it }
        }

        return null
    }

    /**
     * Strips path separators, traversal sequences, control chars, and illegal filename characters.
     */
    fun sanitizeFileName(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        // Extract basename across both POSIX and Windows separators
        val base = raw.substringAfterLast('/').substringAfterLast('\\')
        val cleaned = buildString(base.length) {
            for (ch in base) {
                if (ch.code < 0x20 || ch.code == 0x7F) continue
                when (ch) {
                    '/', '\\', ':', '*', '?', '"', '<', '>', '|' -> append('_')
                    else -> append(ch)
                }
            }
        }.replace("..", "_").trim().trimStart('.')

        if (cleaned.isBlank() || cleaned.all { it == '.' || it == '_' }) return null
        return if (cleaned.length > 200) cleaned.substring(0, 200) else cleaned
    }

    /**
     * Checks whether a remote server's current `ETag` and `Last-Modified` validators are compatible
     * with the saved validators from when a download started.
     * Returns `false` only when both saved and server values exist and conflict.
     */
    fun isResumeValidatorCompatible(
        savedEtag: String?,
        savedLastModified: String?,
        serverEtag: String?,
        serverLastModified: String?
    ): Boolean {
        val normSavedEtag = normalizeEtag(savedEtag)
        val normServerEtag = normalizeEtag(serverEtag)
        if (normSavedEtag != null && normServerEtag != null) {
            return normSavedEtag == normServerEtag
        }

        val normSavedLm = savedLastModified?.trim()?.takeIf { it.isNotEmpty() }
        val normServerLm = serverLastModified?.trim()?.takeIf { it.isNotEmpty() }
        if (normSavedLm != null && normServerLm != null) {
            return normSavedLm.equals(normServerLm, ignoreCase = true)
        }

        return true
    }

    private fun normalizeEtag(etag: String?): String? {
        val trimmed = etag?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return trimmed.removePrefix("W/").removePrefix("w/").trim()
    }
}
