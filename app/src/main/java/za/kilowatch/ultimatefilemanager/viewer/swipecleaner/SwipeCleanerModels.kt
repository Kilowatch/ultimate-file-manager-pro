package za.kilowatch.ultimatefilemanager.viewer.swipecleaner

/**
 * Pure-Kotlin data models for Swipe Cleaner Mode.
 * Keep free of Android framework / android.util.Log imports for plain-JUnit tests.
 */
data class SwipeCleanerItem(
    val id: String,
    val displayName: String,
    val sizeBytes: Long,
    val isVideo: Boolean,
    val isLocal: Boolean,
    val isSaf: Boolean,
    val isProtected: Boolean = false
)

enum class SwipeDecision {
    KEEP,
    DELETE,
    SKIP
}

data class SwipeHistoryEntry(
    val itemId: String,
    val decision: SwipeDecision,
    val previousIndex: Int
)

data class SwipeCleanerSnapshot(
    val currentItem: SwipeCleanerItem?,
    val nextItem: SwipeCleanerItem?,
    val currentIndex: Int,
    val totalCount: Int,
    val keptCount: Int,
    val skippedCount: Int,
    val queuedDeleteItems: List<SwipeCleanerItem>,
    val canUndo: Boolean,
    val isDeckComplete: Boolean
) {
    val queuedDeleteCount: Int get() = queuedDeleteItems.size
    val queuedDeleteTotalBytes: Long get() = queuedDeleteItems.sumOf { it.sizeBytes.coerceAtLeast(0L) }
}

sealed class QueueDeleteResult {
    data class Queued(val snapshot: SwipeCleanerSnapshot) : QueueDeleteResult()
    data class ProtectedBlocked(val item: SwipeCleanerItem, val snapshot: SwipeCleanerSnapshot) : QueueDeleteResult()
    data class NoCurrentItem(val snapshot: SwipeCleanerSnapshot) : QueueDeleteResult()
}

sealed class GoBackPreviousResult {
    data class Restored(val entry: SwipeHistoryEntry, val snapshot: SwipeCleanerSnapshot) : GoBackPreviousResult()
    data class AtStart(val snapshot: SwipeCleanerSnapshot) : GoBackPreviousResult()
}
