package za.kilowatch.ultimatefilemanager.viewer

/**
 * Pure-Kotlin state machine governing image editing mode, modal tool isolation,
 * committed operation history, and back/exit transitions for [ImageViewerActivity] and [SlideShowActivity].
 */
class ImageViewerEditState(
    initialEditMode: Boolean = false
) {
    enum class EditToolMode {
        NONE,
        DRAW,
        CROP,
        TEXT
    }

    enum class BackAction {
        PROMPT_DISCARD_TOOL,
        EXIT_TOOL_MODE,
        EXIT_EDIT_MODE,
        PROMPT_SAVE_OR_DISCARD_EXIT_EDIT,
        PROMPT_SAVE_OR_DISCARD_FINISH,
        FINISH_ACTIVITY
    }

    var isEditMode: Boolean = initialEditMode
        private set

    var activeTool: EditToolMode = EditToolMode.NONE
        private set

    private val committedOps = mutableListOf<CommittedEditOp>()

    fun isEditButtonVisible(isImage: Boolean, isGif: Boolean): Boolean =
        isImage && !isGif && !isEditMode

    fun isExitEditButtonVisible(isImage: Boolean, isGif: Boolean): Boolean =
        isEditMode && isImage && !isGif && activeTool == EditToolMode.NONE

    fun areEditControlsVisible(isImage: Boolean, isGif: Boolean): Boolean =
        isEditMode && isImage && !isGif

    fun isToolActive(tool: EditToolMode): Boolean =
        isEditMode && activeTool == tool

    fun canUndoMain(): Boolean =
        isEditMode && activeTool == EditToolMode.NONE && committedOps.isNotEmpty()

    fun committedOpCount(): Int = committedOps.size

    fun enterEditMode(isImage: Boolean, isGif: Boolean): Boolean {
        if (!isImage || isGif) return false
        isEditMode = true
        activeTool = EditToolMode.NONE
        return true
    }

    fun exitEditMode() {
        activeTool = EditToolMode.NONE
        isEditMode = false
    }

    fun enterTool(tool: EditToolMode): Boolean {
        if (!isEditMode || tool == EditToolMode.NONE) return false
        activeTool = tool
        return true
    }

    fun exitTool() {
        activeTool = EditToolMode.NONE
    }

    fun pushCommittedOp(op: CommittedEditOp) {
        committedOps.add(op)
    }

    fun popCommittedOp(): CommittedEditOp? {
        if (committedOps.isEmpty()) return null
        return committedOps.removeAt(committedOps.lastIndex)
    }

    fun clearCommittedOps() {
        committedOps.clear()
    }

    fun onPageChanged() {
        activeTool = EditToolMode.NONE
        isEditMode = false
        committedOps.clear()
    }

    fun onSaveSucceeded() {
        activeTool = EditToolMode.NONE
        committedOps.clear()
    }

    fun restore(savedEditMode: Boolean, isImage: Boolean, isGif: Boolean) {
        isEditMode = savedEditMode && isImage && !isGif
        activeTool = EditToolMode.NONE
    }

    fun decideBackAction(
        hasUnsavedEdits: Boolean,
        hasUncommittedToolChanges: Boolean = false
    ): BackAction = when {
        isEditMode && activeTool != EditToolMode.NONE && hasUncommittedToolChanges ->
            BackAction.PROMPT_DISCARD_TOOL
        isEditMode && activeTool != EditToolMode.NONE ->
            BackAction.EXIT_TOOL_MODE
        isEditMode && hasUnsavedEdits ->
            BackAction.PROMPT_SAVE_OR_DISCARD_EXIT_EDIT
        isEditMode ->
            BackAction.EXIT_EDIT_MODE
        hasUnsavedEdits ->
            BackAction.PROMPT_SAVE_OR_DISCARD_FINISH
        else ->
            BackAction.FINISH_ACTIVITY
    }
}
