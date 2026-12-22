package za.kilowatch.ultimatefilemanager.canvas

/**
 * Pure Kotlin bounded Undo/Redo stack for Custom Canvas Edit Mode.
 * Free of Android dependencies and android.util.Log for plain-JUnit testing.
 */
class CanvasUndoRedoStack<T>(private val maxHistory: Int = DEFAULT_MAX_HISTORY) {

    init {
        require(maxHistory > 0) { "maxHistory must be positive" }
    }

    private val undoStack = ArrayDeque<T>()
    private val redoStack = ArrayDeque<T>()

    fun allStates(): List<T> = undoStack.toList() + redoStack.toList()

    val canUndo: Boolean get() = undoStack.isNotEmpty()
    val canRedo: Boolean get() = redoStack.isNotEmpty()
    val undoSize: Int get() = undoStack.size
    val redoSize: Int get() = redoStack.size

    /**
     * Records [previousState] before applying a new edit. Clears the redo branch.
     */
    fun push(previousState: T) {
        if (undoStack.isNotEmpty() && undoStack.last() == previousState) return
        undoStack.addLast(previousState)
        while (undoStack.size > maxHistory) {
            undoStack.removeFirst()
        }
        redoStack.clear()
    }

    /**
     * Returns the previous state while pushing [currentState] onto the redo stack,
     * or null if undo is unavailable.
     */
    fun undo(currentState: T): T? {
        if (undoStack.isEmpty()) return null
        val prev = undoStack.removeLast()
        redoStack.addLast(currentState)
        while (redoStack.size > maxHistory) {
            redoStack.removeFirst()
        }
        return prev
    }

    /**
     * Returns the next state while pushing [currentState] onto the undo stack,
     * or null if redo is unavailable.
     */
    fun redo(currentState: T): T? {
        if (redoStack.isEmpty()) return null
        val next = redoStack.removeLast()
        undoStack.addLast(currentState)
        while (undoStack.size > maxHistory) {
            undoStack.removeFirst()
        }
        return next
    }

    fun clear() {
        undoStack.clear()
        redoStack.clear()
    }

    companion object {
        const val DEFAULT_MAX_HISTORY = 30
    }
}
