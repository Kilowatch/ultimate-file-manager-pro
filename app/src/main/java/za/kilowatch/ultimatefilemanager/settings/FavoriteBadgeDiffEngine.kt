package za.kilowatch.ultimatefilemanager.settings

import java.util.Locale

/**
 * Pure-Kotlin badge diffing, filtering, formatting, and path normalization engine
 * for Favorite Folder Notification Badges (Issue #107).
 *
 * Intentionally free of Android framework imports (including `android.util.Log`)
 * so it can be exercised directly by plain-JUnit 4 unit tests.
 */
object FavoriteBadgeDiffEngine {

    /** Safety cap on stored seen-filename snapshots per folder to prevent SharedPreferences bloat. */
    const val MAX_SNAPSHOT_ENTRIES = 5000

    /** Valid user-selectable background poll intervals in minutes. */
    val ALLOWED_POLL_INTERVALS_MINUTES = listOf(15, 30, 60)

    const val DEFAULT_POLL_INTERVAL_MINUTES = 15

    private val TEMP_SUFFIXES = listOf(
        ".tmp",
        ".temp",
        ".part",
        ".crdownload",
        ".download",
        ".partial"
    )

    data class BadgeDiffResult(
        val updatedSeenNames: Set<String>,
        val unseenNames: Set<String>,
        val unseenCount: Int,
        val wasInitialBaseline: Boolean
    )

    /**
     * Computes unseen direct-child files against a previously stored [seenNames] snapshot.
     *
     * - When [seenNames] is `null` (first scan after enabling monitoring or after a cross-device
     *   restore), establishes the current files as the baseline with `unseenCount = 0`.
     * - Both [seenNames] and [currentFileNames] are bounded with [capSnapshot] so folders with
     *   more than [MAX_SNAPSHOT_ENTRIES] files compare against a consistent window.
     */
    fun computeDiff(
        seenNames: Set<String>?,
        currentFileNames: Set<String>
    ): BadgeDiffResult {
        val boundedCurrent = capSnapshot(currentFileNames)
        if (seenNames == null) {
            return BadgeDiffResult(
                updatedSeenNames = boundedCurrent,
                unseenNames = emptySet(),
                unseenCount = 0,
                wasInitialBaseline = true
            )
        }
        val boundedSeen = capSnapshot(seenNames)
        val unseen = boundedCurrent.filterTo(LinkedHashSet()) { it !in boundedSeen }
        return BadgeDiffResult(
            updatedSeenNames = boundedSeen,
            unseenNames = unseen,
            unseenCount = unseen.size,
            wasInitialBaseline = false
        )
    }

    /**
     * Caps a filename snapshot set to [MAX_SNAPSHOT_ENTRIES] deterministic entries.
     */
    fun capSnapshot(names: Set<String>): Set<String> {
        if (names.size <= MAX_SNAPSHOT_ENTRIES) return names
        return names.asSequence().sorted().take(MAX_SNAPSHOT_ENTRIES).toCollection(LinkedHashSet())
    }

    /**
     * Formats an unseen file count for display inside a badge pill:
     * - `<= 0` → `null` (hide badge)
     * - `1..99` → exact number string
     * - `>= 100` → `"99+"`
     */
    fun formatBadgeCount(count: Int): String? = when {
        count <= 0 -> null
        count > 99 -> "99+"
        else -> count.toString()
    }

    /**
     * Returns `true` only for local or SAF favorite folders (excludes individual files,
     * network/cloud favorites, and storage-root tiles).
     */
    fun isEligible(
        isFolder: Boolean,
        isNetwork: Boolean,
        isStorageTileFavorite: Boolean
    ): Boolean = isFolder && !isNetwork && !isStorageTileFavorite

    /**
     * Returns `true` for common in-progress temporary download/recording filenames that should
     * be ignored so incomplete writes do not create spurious badge counts.
     */
    fun isTempFileName(name: String): Boolean {
        val lower = name.trim().lowercase(Locale.ROOT)
        if (lower.isEmpty()) return true
        if (lower.startsWith(".pending-")) return true
        return TEMP_SUFFIXES.any { lower.endsWith(it) }
    }

    /**
     * Sums unseen badge counts across all child tile IDs belonging to a Custom Tile.
     */
    fun aggregateCounts(
        childIds: Collection<String>,
        countsByFavoriteId: Map<String, Int>
    ): Int {
        var total = 0
        for (id in childIds) {
            val count = countsByFavoriteId[id] ?: 0
            if (count > 0) total += count
        }
        return total
    }

    /**
     * Normalizes local and `saf://` folder paths for reliable equality checks when opening
     * a folder in any browser mode. Mirrors `SafFile.cleanSafPath` for `File("saf://...")`
     * collapsed slash forms (`/saf:/`, `/saf:`, `saf:/`) and preserves `"/"` and `"saf://"`.
     */
    fun normalizePath(path: String): String {
        val trimmed = path.trim()
        if (trimmed.isEmpty()) return ""
        if (trimmed == "/") return "/"

        val cleaned = when {
            trimmed.startsWith("/saf://") -> trimmed.substring(1)
            trimmed.startsWith("/saf:/") -> "saf://" + trimmed.removePrefix("/saf:/")
            trimmed == "/saf:" -> "saf://"
            trimmed.startsWith("saf:/") && !trimmed.startsWith("saf://") -> "saf://" + trimmed.removePrefix("saf:/")
            else -> trimmed
        }

        if (cleaned.startsWith("saf://")) {
            val rest = cleaned.removePrefix("saf://").trimEnd('/')
            return if (rest.isEmpty()) "saf://" else "saf://$rest"
        }

        val withoutTrailing = cleaned.trimEnd('/')
        return if (withoutTrailing.isEmpty()) "/" else withoutTrailing
    }

    /**
     * Coerces a persisted or requested poll interval to one of [ALLOWED_POLL_INTERVALS_MINUTES].
     */
    fun coercePollIntervalMinutes(minutes: Int): Int {
        return if (minutes in ALLOWED_POLL_INTERVALS_MINUTES) {
            minutes
        } else {
            DEFAULT_POLL_INTERVAL_MINUTES
        }
    }
}
