package za.kilowatch.ultimatefilemanager.viewer.swipecleaner

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SwipeCleanerStateMachineTest {

    private fun item(
        id: String,
        size: Long = 1024L,
        isVideo: Boolean = false,
        isProtected: Boolean = false
    ) = SwipeCleanerItem(
        id = id,
        displayName = "$id.jpg",
        sizeBytes = size,
        isVideo = isVideo,
        isLocal = true,
        isSaf = false,
        isProtected = isProtected
    )

    @Test
    fun keepDeleteSkipAndDeckCompletion() {
        val sm = SwipeCleanerStateMachine(
            listOf(item("a", 100), item("b", 200), item("c", 300))
        )

        var snap = sm.snapshot()
        assertEquals("a", snap.currentItem?.id)
        assertEquals("b", snap.nextItem?.id)
        assertFalse(snap.canUndo)
        assertFalse(snap.isDeckComplete)

        // Swipe Right -> Keep "a"
        snap = sm.keepCurrent()
        assertEquals("b", snap.currentItem?.id)
        assertEquals(1, snap.keptCount)
        assertEquals(0, snap.queuedDeleteCount)
        assertTrue(snap.canUndo)

        // Swipe Left -> Queue Delete "b"
        val delResult = sm.queueDeleteCurrent()
        assertTrue(delResult is QueueDeleteResult.Queued)
        snap = (delResult as QueueDeleteResult.Queued).snapshot
        assertEquals("c", snap.currentItem?.id)
        assertEquals(1, snap.queuedDeleteCount)
        assertEquals(200L, snap.queuedDeleteTotalBytes)

        // Swipe Down -> Skip "c"
        snap = sm.skipCurrent()
        assertTrue(snap.isDeckComplete)
        assertNull(snap.currentItem)
        assertEquals(1, snap.keptCount)
        assertEquals(1, snap.skippedCount)
        assertEquals(1, snap.queuedDeleteCount)
    }

    @Test
    fun protectedFileCannotBeQueuedForDeletion() {
        val sm = SwipeCleanerStateMachine(
            listOf(item("locked", isProtected = true), item("normal"))
        )

        val result = sm.queueDeleteCurrent()
        assertTrue(result is QueueDeleteResult.ProtectedBlocked)
        val blocked = result as QueueDeleteResult.ProtectedBlocked
        assertEquals("locked", blocked.item.id)
        assertEquals("locked", blocked.snapshot.currentItem?.id)
        assertEquals(0, blocked.snapshot.queuedDeleteCount)
        assertFalse(blocked.snapshot.canUndo)
    }

    @Test
    fun swipeUpGoesBackToPreviousAndUndoesDeleteQueue() {
        val sm = SwipeCleanerStateMachine(
            listOf(item("a"), item("b"), item("c"))
        )

        // At start -> AtStart
        assertTrue(sm.goBackPrevious() is GoBackPreviousResult.AtStart)

        sm.keepCurrent() // a -> keep
        sm.queueDeleteCurrent() // b -> delete
        assertEquals("c", sm.snapshot().currentItem?.id)
        assertEquals(1, sm.snapshot().queuedDeleteCount)

        // Swipe Up -> restores "b" and removes it from delete queue
        val undo1 = sm.goBackPrevious()
        assertTrue(undo1 is GoBackPreviousResult.Restored)
        val snap1 = (undo1 as GoBackPreviousResult.Restored).snapshot
        assertEquals("b", snap1.currentItem?.id)
        assertEquals(0, snap1.queuedDeleteCount)
        assertEquals(1, snap1.keptCount)

        // Swipe Up again -> restores "a"
        val undo2 = sm.goBackPrevious()
        assertTrue(undo2 is GoBackPreviousResult.Restored)
        val snap2 = (undo2 as GoBackPreviousResult.Restored).snapshot
        assertEquals("a", snap2.currentItem?.id)
        assertEquals(0, snap2.keptCount)
        assertFalse(snap2.canUndo)
    }

    @Test
    fun rescuedItemFromReviewActivityIsReinsertedIntoRemainingDeck() {
        val sm = SwipeCleanerStateMachine(
            listOf(item("a"), item("b"), item("c"))
        )

        sm.queueDeleteCurrent() // a -> delete
        sm.queueDeleteCurrent() // b -> delete
        sm.keepCurrent() // c -> keep (deck now complete!)
        assertTrue(sm.snapshot().isDeckComplete)
        assertEquals(2, sm.snapshot().queuedDeleteCount)

        // User removes "a" in Review Activity, leaves "b" queued, and presses Back (nothing deleted)
        val afterReview = sm.applyReviewResult(
            remainingQueuedIds = setOf("b"),
            deletedIds = emptySet()
        )

        // Clarification Q4: rescued "a" is re-inserted into the deck so the user can swipe it again!
        assertFalse(afterReview.isDeckComplete)
        assertEquals("a", afterReview.currentItem?.id)
        assertEquals(listOf("b"), afterReview.queuedDeleteItems.map { it.id })
    }

    @Test
    fun committedDeletionsRemovedAndRescuedItemsReinsertedTogether() {
        val sm = SwipeCleanerStateMachine(
            listOf(item("a"), item("b"), item("c"), item("d"))
        )

        sm.queueDeleteCurrent() // a
        sm.queueDeleteCurrent() // b
        assertEquals("c", sm.snapshot().currentItem?.id)

        // User rescues "a" and commits deletion of "b"
        val snap = sm.applyReviewResult(
            remainingQueuedIds = emptySet(),
            deletedIds = setOf("b")
        )

        assertEquals(3, snap.totalCount)
        assertEquals(0, snap.queuedDeleteCount)
        assertEquals("a", snap.currentItem?.id)
        assertEquals("c", snap.nextItem?.id)
    }

    @Test
    fun reconcileDiscoveredItemsPreservesCurrentItemAndDeleteQueue() {
        val sm = SwipeCleanerStateMachine(listOf(item("b")))
        sm.queueDeleteCurrent() // b queued, deck complete

        val snap = sm.reconcileDiscoveredItems(
            listOf(item("a"), item("b"), item("c"))
        )

        assertFalse(snap.isDeckComplete)
        assertEquals("a", snap.currentItem?.id)
        assertEquals("c", snap.nextItem?.id)
        assertEquals(listOf("b"), snap.queuedDeleteItems.map { it.id })
        assertEquals(3, snap.totalCount)
    }

    @Test
    fun restartSkippedOnlyRequeuesSkippedItems() {
        val sm = SwipeCleanerStateMachine(listOf(item("a"), item("b"), item("c")))
        sm.keepCurrent() // a kept
        sm.skipCurrent() // b skipped
        sm.keepCurrent() // c kept
        assertTrue(sm.snapshot().isDeckComplete)

        val snap = sm.restartSkippedOnly()
        assertFalse(snap.isDeckComplete)
        assertEquals("b", snap.currentItem?.id)
        assertEquals(0, snap.skippedCount)
        assertEquals(2, snap.keptCount)
    }
}
