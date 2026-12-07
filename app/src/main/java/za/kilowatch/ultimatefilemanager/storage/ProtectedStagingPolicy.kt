package za.kilowatch.ultimatefilemanager.storage

/**
 * Pure-Kotlin policy helper for protected-file staging decisions:
 * - Free-storage pre-check (`fileSize + 100 MB` safety margin)
 * - Immediate progress-dialog threshold (`> 5 MB`)
 * - Cache cleanup eviction (`24h TTL` + `250 MB LRU` cap), strictly skipping modified entries
 *
 * Intentionally free of `android.util.Log` and Android framework types so it can be exercised
 * directly by plain-JVM JUnit 4 unit tests.
 */
object ProtectedStagingPolicy {

    const val DEFAULT_SAFETY_MARGIN_BYTES: Long = 100L * 1024L * 1024L // 100 MB
    const val PROGRESS_IMMEDIATE_THRESHOLD_BYTES: Long = 5L * 1024L * 1024L // 5 MB
    const val PROGRESS_DELAY_MS: Long = 300L
    const val DEFAULT_TTL_MS: Long = 24L * 60L * 60L * 1000L // 24 hours
    const val DEFAULT_MAX_CACHE_BYTES: Long = 250L * 1024L * 1024L // 250 MB

    data class StagedEntry(
        val id: String,
        val sizeBytes: Long,
        val lastAccessMs: Long,
        val isModified: Boolean
    )

    /**
     * Returns true iff [availableBytes] has enough room for [fileSizeBytes] plus [safetyMarginBytes].
     */
    fun hasSufficientSpace(
        availableBytes: Long,
        fileSizeBytes: Long,
        safetyMarginBytes: Long = DEFAULT_SAFETY_MARGIN_BYTES
    ): Boolean {
        val safeFileSize = fileSizeBytes.coerceAtLeast(0L)
        val safeMargin = safetyMarginBytes.coerceAtLeast(0L)
        val required = if (Long.MAX_VALUE - safeFileSize < safeMargin) {
            Long.MAX_VALUE
        } else {
            safeFileSize + safeMargin
        }
        return availableBytes >= required
    }

    /**
     * Returns true when the staging progress dialog should be displayed immediately rather than
     * waiting for [PROGRESS_DELAY_MS].
     */
    fun shouldShowProgressImmediately(fileSizeBytes: Long): Boolean {
        return fileSizeBytes > PROGRESS_IMMEDIATE_THRESHOLD_BYTES
    }

    /**
     * Selects staged entries to evict based on:
     * 1. Entries older than [ttlMs] (where `nowMs - entry.lastAccessMs > ttlMs`), AND
     * 2. Oldest-first (LRU) entries until total remaining cache size is `<= maxTotalBytes`.
     *
     * Entries with `isModified == true` are NEVER selected for eviction so unsynced user edits
     * are never lost.
     */
    fun selectEntriesToEvict(
        entries: List<StagedEntry>,
        nowMs: Long,
        ttlMs: Long = DEFAULT_TTL_MS,
        maxTotalBytes: Long = DEFAULT_MAX_CACHE_BYTES
    ): List<StagedEntry> {
        val evicted = LinkedHashSet<StagedEntry>()

        // Pass 1: TTL expiry (unmodified only)
        for (entry in entries) {
            if (!entry.isModified && (nowMs - entry.lastAccessMs) > ttlMs) {
                evicted.add(entry)
            }
        }

        // Pass 2: LRU size cap (unmodified remaining entries, oldest first)
        val remaining = entries.filter { it !in evicted }
        var totalBytes = remaining.sumOf { it.sizeBytes.coerceAtLeast(0L) }
        if (totalBytes > maxTotalBytes) {
            val evictableByOldest = remaining
                .filter { !it.isModified }
                .sortedBy { it.lastAccessMs }
            for (candidate in evictableByOldest) {
                if (totalBytes <= maxTotalBytes) break
                evicted.add(candidate)
                totalBytes -= candidate.sizeBytes.coerceAtLeast(0L)
            }
        }

        return evicted.toList()
    }
}
