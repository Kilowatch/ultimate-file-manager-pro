package za.kilowatch.ultimatefilemanager.download

/**
 * Pure-Kotlin batch URL parser and wildcard sequence expander.
 * Supports:
 * - Multi-line text / `.txt` files (one URL per line, ignoring blank lines and `#` comments)
 * - Numeric wildcard ranges such as `https://example.com/file_[01-10].zip`
 *   or stepped ranges `https://example.com/part_[001-020:2].bin`
 * - Safety cap of [MAX_BATCH_URLS] expanded URLs per batch.
 */
object BatchUrlExpander {

    const val MAX_BATCH_URLS = 500

    private val WILDCARD_REGEX = Regex("""\[(\d+)-(\d+)(?::(\d+))?]""")

    data class BatchParseResult(
        val validUrls: List<String>,
        val invalidLines: List<String>,
        val truncatedByCap: Boolean
    )

    /**
     * Parses multi-line text containing direct URLs and/or wildcard sequence patterns.
     */
    fun parseLines(rawText: String, maxUrls: Int = MAX_BATCH_URLS): BatchParseResult {
        val valid = LinkedHashSet<String>()
        val invalid = mutableListOf<String>()
        var truncated = false
        val safeCap = maxUrls.coerceIn(1, MAX_BATCH_URLS)

        val lines = rawText.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") }

        for (line in lines) {
            if (valid.size >= safeCap) {
                truncated = true
                break
            }

            if (WILDCARD_REGEX.containsMatchIn(line)) {
                val expanded = expandPattern(line, safeCap - valid.size)
                if (expanded.validUrls.isEmpty()) {
                    invalid.add(line)
                } else {
                    valid.addAll(expanded.validUrls)
                    if (expanded.truncatedByCap) truncated = true
                }
            } else {
                val extracted = HttpDownloadUrlExtractor.extractHttpUrl(line)
                if (extracted != null && HttpDownloadUrlExtractor.isValidHttpUrl(extracted)) {
                    valid.add(extracted)
                } else {
                    invalid.add(line)
                }
            }
        }

        return BatchParseResult(
            validUrls = valid.toList(),
            invalidLines = invalid,
            truncatedByCap = truncated
        )
    }

    /**
     * Expands a single URL pattern containing a numeric range token `[start-end]` or `[start-end:step]`.
     * Zero-padding width is derived from the `start` token length (e.g., `01` -> width 2).
     */
    fun expandPattern(pattern: String, maxUrls: Int = MAX_BATCH_URLS): BatchParseResult {
        val match = WILDCARD_REGEX.find(pattern)
        if (match == null) {
            return if (HttpDownloadUrlExtractor.isValidHttpUrl(pattern.trim())) {
                BatchParseResult(listOf(pattern.trim()), emptyList(), false)
            } else {
                BatchParseResult(emptyList(), listOf(pattern), false)
            }
        }

        val startStr = match.groupValues[1]
        val endStr = match.groupValues[2]
        val stepStr = match.groupValues[3]

        val start = startStr.toIntOrNull()
        val end = endStr.toIntOrNull()
        val step = if (stepStr.isBlank()) 1 else (stepStr.toIntOrNull() ?: 0)

        if (start == null || end == null || step <= 0 || end < start) {
            return BatchParseResult(emptyList(), listOf(pattern), false)
        }

        val padWidth = if (startStr.startsWith("0") && startStr.length > 1) startStr.length else 0
        val prefix = pattern.substring(0, match.range.first)
        val suffix = pattern.substring(match.range.last + 1)

        val safeCap = maxUrls.coerceIn(1, MAX_BATCH_URLS)
        val urls = ArrayList<String>()
        var truncated = false
        var current = start
        while (current <= end) {
            if (urls.size >= safeCap) {
                truncated = true
                break
            }
            val token = if (padWidth > 0) current.toString().padStart(padWidth, '0') else current.toString()
            val candidate = "$prefix$token$suffix"
            if (!HttpDownloadUrlExtractor.isValidHttpUrl(candidate)) {
                return BatchParseResult(emptyList(), listOf(pattern), false)
            }
            urls.add(candidate)
            current += step
        }

        return BatchParseResult(urls, emptyList(), truncated)
    }
}
