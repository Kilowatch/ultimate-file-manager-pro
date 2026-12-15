package za.kilowatch.ultimatefilemanager.viewer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ImageViewerEditStateTest {

    @Test
    fun `viewer mode hides editing controls and shows edit trigger for non-GIF images`() {
        val state = ImageViewerEditState()
        assertFalse(state.isEditMode)
        assertTrue(state.isEditButtonVisible(isImage = true, isGif = false))
        assertFalse(state.areEditControlsVisible(isImage = true, isGif = false))
    }

    @Test
    fun `GIF and non-image items hide both edit trigger and editing controls`() {
        val state = ImageViewerEditState()
        assertFalse(state.isEditButtonVisible(isImage = true, isGif = true))
        assertFalse(state.areEditControlsVisible(isImage = true, isGif = true))
        assertFalse(state.enterEditMode(isImage = true, isGif = true))
        assertFalse(state.isEditMode)

        assertFalse(state.isEditButtonVisible(isImage = false, isGif = false))
        assertFalse(state.areEditControlsVisible(isImage = false, isGif = false))
        assertFalse(state.enterEditMode(isImage = false, isGif = false))
        assertFalse(state.isEditMode)
    }

    @Test
    fun `entering edit mode hides edit trigger and shows exit button and controls`() {
        val state = ImageViewerEditState()
        assertTrue(state.enterEditMode(isImage = true, isGif = false))
        assertTrue(state.isEditMode)
        assertFalse(state.isEditButtonVisible(isImage = true, isGif = false))
        assertTrue(state.isExitEditButtonVisible(isImage = true, isGif = false))
        assertTrue(state.areEditControlsVisible(isImage = true, isGif = false))

        state.exitEditMode()
        assertFalse(state.isEditMode)
        assertTrue(state.isEditButtonVisible(isImage = true, isGif = false))
        assertFalse(state.isExitEditButtonVisible(isImage = true, isGif = false))
        assertFalse(state.areEditControlsVisible(isImage = true, isGif = false))
    }

    @Test
    fun `save success clears committed ops while staying in edit mode and page change returns to viewer mode`() {
        val state = ImageViewerEditState()
        state.enterEditMode(isImage = true, isGif = false)
        state.pushCommittedOp(CommittedEditOp.RotateOp(90f))
        assertTrue(state.canUndoMain())

        state.onSaveSucceeded()
        assertTrue(state.isEditMode)
        assertFalse(state.canUndoMain())
        assertEquals(0, state.committedOpCount())

        state.onPageChanged()
        assertFalse(state.isEditMode)
        assertFalse(state.areEditControlsVisible(isImage = true, isGif = false))
    }

    @Test
    fun `tool mode transitions hide exit button and prompt discard only when uncommitted changes exist`() {
        val state = ImageViewerEditState()
        state.enterEditMode(isImage = true, isGif = false)
        assertTrue(state.enterTool(ImageViewerEditState.EditToolMode.DRAW))
        assertTrue(state.isToolActive(ImageViewerEditState.EditToolMode.DRAW))
        assertFalse(state.isExitEditButtonVisible(isImage = true, isGif = false))

        assertEquals(
            ImageViewerEditState.BackAction.EXIT_TOOL_MODE,
            state.decideBackAction(hasUnsavedEdits = false, hasUncommittedToolChanges = false)
        )
        assertEquals(
            ImageViewerEditState.BackAction.PROMPT_DISCARD_TOOL,
            state.decideBackAction(hasUnsavedEdits = false, hasUncommittedToolChanges = true)
        )

        state.exitTool()
        assertEquals(ImageViewerEditState.EditToolMode.NONE, state.activeTool)
        assertTrue(state.isExitEditButtonVisible(isImage = true, isGif = false))
    }

    @Test
    fun `enterTool fails outside edit mode and onPageChanged resets active tool`() {
        val state = ImageViewerEditState()
        assertFalse(state.enterTool(ImageViewerEditState.EditToolMode.CROP))
        assertEquals(ImageViewerEditState.EditToolMode.NONE, state.activeTool)

        state.enterEditMode(isImage = true, isGif = false)
        assertTrue(state.enterTool(ImageViewerEditState.EditToolMode.TEXT))
        assertEquals(
            ImageViewerEditState.BackAction.EXIT_TOOL_MODE,
            state.decideBackAction(hasUnsavedEdits = true, hasUncommittedToolChanges = false)
        )

        state.onPageChanged()
        assertFalse(state.isEditMode)
        assertEquals(ImageViewerEditState.EditToolMode.NONE, state.activeTool)
    }

    @Test
    fun `back action exits edit mode before finishing activity`() {
        val state = ImageViewerEditState()
        assertEquals(
            ImageViewerEditState.BackAction.FINISH_ACTIVITY,
            state.decideBackAction(hasUnsavedEdits = false)
        )
        assertEquals(
            ImageViewerEditState.BackAction.PROMPT_SAVE_OR_DISCARD_FINISH,
            state.decideBackAction(hasUnsavedEdits = true)
        )

        state.enterEditMode(isImage = true, isGif = false)
        assertEquals(
            ImageViewerEditState.BackAction.EXIT_EDIT_MODE,
            state.decideBackAction(hasUnsavedEdits = false)
        )
        assertEquals(
            ImageViewerEditState.BackAction.PROMPT_SAVE_OR_DISCARD_EXIT_EDIT,
            state.decideBackAction(hasUnsavedEdits = true)
        )
    }

    @Test
    fun `restore preserves edit mode only for editable images`() {
        val state = ImageViewerEditState(initialEditMode = true)
        assertTrue(state.isEditMode)

        state.restore(savedEditMode = false, isImage = true, isGif = false)
        assertFalse(state.isEditMode)

        state.restore(savedEditMode = true, isImage = true, isGif = false)
        assertTrue(state.isEditMode)

        state.restore(savedEditMode = true, isImage = false, isGif = false)
        assertFalse(state.isEditMode)

        state.restore(savedEditMode = true, isImage = true, isGif = true)
        assertFalse(state.isEditMode)
    }
}
