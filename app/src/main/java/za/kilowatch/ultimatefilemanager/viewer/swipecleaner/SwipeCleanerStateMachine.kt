package za.kilowatch.ultimatefilemanager.viewer.swipecleaner

/**
 * Pure-Kotlin state machine for Mobile Swipe Cleaner Mode (Issue #101).
 *
 * Gesture semantics:
 * - Swipe Right -> [keepCurrent]
 * - Swipe Left -> [queueDeleteCurrent] (blocked if [SwipeCleanerItem.isProtected])
 * - Swipe Down -> [skipCurrent]
 * - Swipe Up -> [goBackPrevious] (multi-step undo back to previous item)
 *
 * Review Activity sync ([applyReviewResult]):
 * - Deleted items are permanently removed from the deck and history.
 * - Rescued items (previously queued, absent from both remainingQueuedIds and deletedIds)
 *   are re-inserted back into the remaining swipe deck at [currentIndex] so the user can
 *   swipe them again immediately upon returning (Clarification Q4).
 */
class SwipeCleanerStateMachine(
    initialItems: List<SwipeCleanerItem>,
    startIndex: Int = 0
) {
    private val items: MutableList<SwipeCleanerItem> = initialItems.toMutableList()
    private var currentIndex: Int = if (items.isEmpty()) 0 else startIndex.coerceIn(0, items.lastIndex)

    private val keptIds = LinkedHashSet<String>()
    private val skippedIds = LinkedHashSet<String>()
    private val queuedDeleteIds = LinkedHashSet<String>()
    private val historyStack = ArrayDeque<SwipeHistoryEntry>()

    fun snapshot(): SwipeCleanerSnapshot {
        val itemById = items.associateBy { it.id }
        val queuedItems = queuedDeleteIds.mapNotNull { itemById[it] }
        val isComplete = items.isEmpty() || currentIndex >= items.size
        val current = if (!isComplete) items[currentIndex] else null
        val next = if (!isComplete && currentIndex + 1 < items.size) items[currentIndex + 1] else null

        return SwipeCleanerSnapshot(
            currentItem = current,
            nextItem = next,
            currentIndex = currentIndex.coerceAtMost(items.size),
            totalCount = items.size,
            keptCount = keptIds.size,
            skippedCount = skippedIds.size,
            queuedDeleteItems = queuedItems,
            canUndo = historyStack.isNotEmpty(),
            isDeckComplete = isComplete
        )
    }

    fun keepCurrent(): SwipeCleanerSnapshot {
        val current = currentItemOrNull() ?: return snapshot()
        historyStack.addLast(SwipeHistoryEntry(current.id, SwipeDecision.KEEP, currentIndex))
        queuedDeleteIds.remove(current.id)
        skippedIds.remove(current.id)
        keptIds.add(current.id)
        currentIndex = (currentIndex + 1).coerceAtMost(items.size)
        return snapshot()
    }

    fun queueDeleteCurrent(): QueueDeleteResult {
        val current = currentItemOrNull() ?: return QueueDeleteResult.NoCurrentItem(snapshot())
        if (current.isProtected) {
            return QueueDeleteResult.ProtectedBlocked(current, snapshot())
        }
        historyStack.addLast(SwipeHistoryEntry(current.id, SwipeDecision.DELETE, currentIndex))
        keptIds.remove(current.id)
        skippedIds.remove(current.id)
        queuedDeleteIds.add(current.id)
        currentIndex = (currentIndex + 1).coerceAtMost(items.size)
        return QueueDeleteResult.Queued(snapshot())
    }

    fun skipCurrent(): SwipeCleanerSnapshot {
        val current = currentItemOrNull() ?: return snapshot()
        historyStack.addLast(SwipeHistoryEntry(current.id, SwipeDecision.SKIP, currentIndex))
        keptIds.remove(current.id)
        queuedDeleteIds.remove(current.id)
        skippedIds.add(current.id)
        currentIndex = (currentIndex + 1).coerceAtMost(items.size)
        return snapshot()
    }

    fun goBackPrevious(): GoBackPreviousResult {
        while (historyStack.isNotEmpty()) {
            val entry = historyStack.removeLast()
            val idx = items.indexOfFirst { it.id == entry.itemId }
            if (idx == -1) {
                // Item was already deleted/removed; continue popping to find a live item.
                continue
            }
            when (entry.decision) {
                SwipeDecision.KEEP -> keptIds.remove(entry.itemId)
                SwipeDecision.DELETE -> queuedDeleteIds.remove(entry.itemId)
                SwipeDecision.SKIP -> skippedIds.remove(entry.itemId)
            }
            currentIndex = idx
            return GoBackPreviousResult.Restored(entry, snapshot())
        }
        return GoBackPreviousResult.AtStart(snapshot())
    }

    fun removeFromDeleteQueue(itemId: String): SwipeCleanerSnapshot {
        if (!queuedDeleteIds.remove(itemId)) return snapshot()
        reinsertRescuedItems(listOf(itemId))
        return snapshot()
    }

    fun clearDeleteQueue(): SwipeCleanerSnapshot {
        if (queuedDeleteIds.isEmpty()) return snapshot()
        val rescued = queuedDeleteIds.toList()
        queuedDeleteIds.clear()
        reinsertRescuedItems(rescued)
        return snapshot()
    }

    /**
     * Synchronizes deck state after returning from SwipeCleanerReviewActivity.
     *
     * @param remainingQueuedIds IDs still marked for deletion in the Review Activity.
     * @param deletedIds IDs that were confirmed and deleted in the Review Activity.
     */
    fun applyReviewResult(
        remainingQueuedIds: Set<String>,
        deletedIds: Set<String>
    ): SwipeCleanerSnapshot {
        val previousCurrentId = currentItemOrNull()?.id
        val previouslyQueuedOrder = queuedDeleteIds.toList()

        // 1. Remove deleted items completely from deck, sets, and history.
        if (deletedIds.isNotEmpty()) {
            val currentIdxBefore = currentIndex
            var removedBeforeCurrent = 0
            for (i in 0 until currentIdxBefore.coerceAtMost(items.size)) {
                if (items[i].id in deletedIds) {
                    removedBeforeCurrent++
                }
            }
            items.removeAll { it.id in deletedIds }
            keptIds.removeAll(deletedIds)
            skippedIds.removeAll(deletedIds)
            queuedDeleteIds.removeAll(deletedIds)
            pruneHistory { it.itemId in deletedIds }

            currentIndex = when {
                previousCurrentId != null && previousCurrentId !in deletedIds -> {
                    val newIdx = items.indexOfFirst { it.id == previousCurrentId }
                    if (newIdx >= 0) newIdx else (currentIdxBefore - removedBeforeCurrent).coerceIn(0, items.size)
                }
                else -> (currentIdxBefore - removedBeforeCurrent).coerceIn(0, items.size)
            }
        }

        // 2. Identify items rescued (removed from deletion list) by the user in Review Activity.
        val rescuedIds = previouslyQueuedOrder.filter { id ->
            id !in remainingQueuedIds && id !in deletedIds
        }
        queuedDeleteIds.clear()
        val liveIds = items.mapTo(HashSet()) { it.id }
        previouslyQueuedOrder.forEach { id ->
            if (id in remainingQueuedIds && id in liveIds) {
                queuedDeleteIds.add(id)
            }
        }

        // 3. Re-insert rescued items back into the remaining swipe deck at currentIndex (Clarification Q4).
        if (rescuedIds.isNotEmpty()) {
            reinsertRescuedItems(rescuedIds)
        }

        return snapshot()
    }

    /**
     * Reconciles asynchronously discovered sibling items without clobbering the current card,
     * history stack, or queued deletions.
     */
    fun reconcileDiscoveredItems(fullOrderedList: List<SwipeCleanerItem>): SwipeCleanerSnapshot {
        if (fullOrderedList.isEmpty()) return snapshot()
        val existingById = items.associateBy { it.id }
        val newById = fullOrderedList.associateBy { it.id }
        val currentId = currentItemOrNull()?.id
        val wasComplete = items.isNotEmpty() && currentIndex >= items.size

        // Preserve items already decided (in their current positions) and insert newly discovered
        // items in their natural order after the current card (or append if deck was complete).
        val merged = mutableListOf<SwipeCleanerItem>()
        val seen = HashSet<String>()

        // Keep existing order for already-known items (updating metadata like size/protected if refreshed)
        for (old in items) {
            val updated = newById[old.id] ?: old
            merged.add(updated)
            seen.add(updated.id)
        }

        // Collect newly discovered items not yet in deck
        val newlyDiscovered = fullOrderedList.filter { it.id !in seen }
        if (newlyDiscovered.isNotEmpty()) {
            if (wasComplete) {
                // Append after completed items so user can swipe newly discovered siblings
                merged.addAll(newlyDiscovered)
            } else {
                // Insert right after currentIndex so user sees newly discovered siblings naturally
                val insertAt = (currentIndex + 1).coerceAtMost(merged.size)
                merged.addAll(insertAt, newlyDiscovered)
            }
        }

        items.clear()
        items.addAll(merged)

        if (currentId != null) {
            val idx = items.indexOfFirst { it.id == currentId }
            if (idx >= 0) currentIndex = idx
        } else if (wasComplete && newlyDiscovered.isNotEmpty()) {
            // Point to the first newly discovered item
            currentIndex = (items.size - newlyDiscovered.size).coerceAtLeast(0)
        } else if (existingById.isEmpty() && items.isNotEmpty()) {
            currentIndex = 0
        }

        return snapshot()
    }

    fun restartSkippedOnly(): SwipeCleanerSnapshot {
        if (skippedIds.isEmpty()) return snapshot()
        val toRevisit = skippedIds.toList()
        skippedIds.clear()
        pruneHistory { it.itemId in toRevisit && it.decision == SwipeDecision.SKIP }
        reinsertItemsAtCurrent(toRevisit)
        return snapshot()
    }

    fun restartAll(): SwipeCleanerSnapshot {
        keptIds.clear()
        skippedIds.clear()
        // Preserve queuedDeleteIds? On full restart, keep existing delete queue untouched
        // only if user hasn't cleared it, OR reset navigation to 0 while keeping non-queued swipeable.
        // Simpler and clearest: reset deck cursor to 0, clear kept/skipped/history, keep delete queue intact.
        historyStack.clear()
        currentIndex = 0
        return snapshot()
    }

    fun getCurrentItemId(): String? = currentItemOrNull()?.id

    private fun currentItemOrNull(): SwipeCleanerItem? =
        if (currentIndex in items.indices) items[currentIndex] else null

    private fun reinsertRescuedItems(rescuedIds: List<String>) {
        val rescuedSet = rescuedIds.toSet()
        pruneHistory { it.itemId in rescuedSet && it.decision == SwipeDecision.DELETE }
        keptIds.removeAll(rescuedSet)
        skippedIds.removeAll(rescuedSet)
        reinsertItemsAtCurrent(rescuedIds)
    }

    private fun reinsertItemsAtCurrent(itemIds: List<String>) {
        val toReinsert = mutableListOf<SwipeCleanerItem>()
        val targetSet = itemIds.toSet()
        var removedBeforeCurrent = 0
        val currentIdxBefore = currentIndex.coerceIn(0, items.size)

        val iterator = items.iterator()
        var index = 0
        while (iterator.hasNext()) {
            val item = iterator.next()
            if (item.id in targetSet) {
                toReinsert.add(item)
                iterator.remove()
                if (index < currentIdxBefore) {
                    removedBeforeCurrent++
                }
            }
            index++
        }

        if (toReinsert.isEmpty()) return

        // Preserve order from itemIds
        val byId = toReinsert.associateBy { it.id }
        val ordered = itemIds.mapNotNull { byId[it] }
        val insertPos = (currentIdxBefore - removedBeforeCurrent).coerceIn(0, items.size)
        items.addAll(insertPos, ordered)
        currentIndex = insertPos
    }

    private fun pruneHistory(predicate: (SwipeHistoryEntry) -> Boolean) {
        if (historyStack.isEmpty()) return
        val kept = historyStack.filterNot(predicate)
        historyStack.clear()
        historyStack.addAll(kept)
    }
}
