package za.kilowatch.ultimatefilemanager.viewer

/**
 * Pure-Kotlin state machine governing image editing mode visibility and transitions
 * for [ImageViewerActivity] and [SlideShowActivity].
 */
class ImageViewerEditState(
    initialEditMode: Boolean = false
) {
    enum class BackAction {
        EXIT_EDIT_MODE,
        PROMPT_SAVE_OR_DISCARD_EXIT_EDIT,
        PROMPT_SAVE_OR_DISCARD_FINISH,
        FINISH_ACTIVITY
    }

    var isEditMode: Boolean = initialEditMode
        private set

    fun isEditButtonVisible(isImage: Boolean, isGif: Boolean): Boolean =
        isImage && !isGif

    fun areEditControlsVisible(isImage: Boolean, isGif: Boolean): Boolean =
        isEditMode && isImage && !isGif

    fun enterEditMode(isImage: Boolean, isGif: Boolean): Boolean {
        if (!isImage || isGif) return false
        isEditMode = true
        return true
    }

    fun exitEditMode() {
        isEditMode = false
    }

    fun onPageChanged() {
        isEditMode = false
    }

    fun onSaveSucceeded() {
        isEditMode = false
    }

    fun restore(savedEditMode: Boolean, isImage: Boolean, isGif: Boolean) {
        isEditMode = savedEditMode && isImage && !isGif
    }

    fun decideBackAction(hasUnsavedEdits: Boolean): BackAction = when {
        isEditMode && hasUnsavedEdits -> BackAction.PROMPT_SAVE_OR_DISCARD_EXIT_EDIT
        isEditMode -> BackAction.EXIT_EDIT_MODE
        hasUnsavedEdits -> BackAction.PROMPT_SAVE_OR_DISCARD_FINISH
        else -> BackAction.FINISH_ACTIVITY
    }
}
