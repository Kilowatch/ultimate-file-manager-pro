package za.kilowatch.ultimatefilemanager.canvas

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CanvasUndoRedoStackTest {

    @Test
    fun undoRedo_worksAndClearsRedoOnNewPush() {
        val stack = CanvasUndoRedoStack<String>(maxHistory = 3)
        assertFalse(stack.canUndo)
        assertFalse(stack.canRedo)

        stack.push("v1")
        assertTrue(stack.canUndo)
        val undone = stack.undo("v2")
        assertEquals("v1", undone)
        assertTrue(stack.canRedo)

        // New edit after undo clears redo branch
        stack.push("v1")
        assertFalse(stack.canRedo)
        assertNull(stack.redo("v3"))
    }

    @Test
    fun push_enforcesMaxHistoryBound() {
        val stack = CanvasUndoRedoStack<Int>(maxHistory = 3)
        stack.push(1)
        stack.push(2)
        stack.push(3)
        stack.push(4)
        assertEquals(3, stack.undoSize)
        assertEquals(4, stack.undo(5))
        assertEquals(3, stack.undo(4))
        assertEquals(2, stack.undo(3))
        assertNull(stack.undo(2))
    }

    @Test(expected = IllegalArgumentException::class)
    fun zeroMaxHistory_throws() {
        CanvasUndoRedoStack<Int>(maxHistory = 0)
    }
}
