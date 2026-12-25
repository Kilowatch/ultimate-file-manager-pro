package za.kilowatch.ultimatefilemanager.tools.model

/**
 * Pure-Kotlin parser for PDF page range specifications (1-indexed user input -> 0-indexed page lists).
 */
object PdfPageRangeParser {

    /**
     * Parses expressions such as "1-3, 5, 7-10" into groups of 0-indexed page numbers.
     * Each comma-separated segment produces one output PDF group.
     * Throws IllegalArgumentException on malformed syntax or out-of-range pages.
     */
    fun parseRangeGroups(spec: String, totalPages: Int): List<List<Int>> {
        require(totalPages > 0) { "PDF has no pages" }
        val trimmed = spec.trim()
        require(trimmed.isNotEmpty()) { "Page range cannot be empty" }

        val groups = mutableListOf<List<Int>>()
        for (rawSegment in trimmed.split(",")) {
            val seg = rawSegment.trim()
            if (seg.isEmpty()) continue
            if (seg.contains("-")) {
                val parts = seg.split("-")
                require(parts.size == 2) { "Invalid range segment: $seg" }
                val start = parts[0].trim().toIntOrNull()
                    ?: throw IllegalArgumentException("Invalid start page in: $seg")
                val end = parts[1].trim().toIntOrNull()
                    ?: throw IllegalArgumentException("Invalid end page in: $seg")
                require(start in 1..totalPages && end in 1..totalPages && start <= end) {
                    "Range $start-$end out of bounds (1..$totalPages)"
                }
                groups.add((start - 1 until end).toList())
            } else {
                val page = seg.toIntOrNull()
                    ?: throw IllegalArgumentException("Invalid page number: $seg")
                require(page in 1..totalPages) {
                    "Page $page out of bounds (1..$totalPages)"
                }
                groups.add(listOf(page - 1))
            }
        }
        require(groups.isNotEmpty()) { "No valid page ranges found" }
        return groups
    }

    /**
     * Splits [totalPages] into consecutive chunks of size [chunkSize] (0-indexed).
     */
    fun splitEveryN(totalPages: Int, chunkSize: Int): List<List<Int>> {
        require(totalPages > 0) { "PDF has no pages" }
        require(chunkSize > 0) { "Chunk size must be positive" }
        return (0 until totalPages).chunked(chunkSize)
    }
}
