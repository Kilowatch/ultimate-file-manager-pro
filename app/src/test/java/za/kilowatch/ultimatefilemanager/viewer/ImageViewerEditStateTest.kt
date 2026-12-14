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
    fun `entering edit mode reveals controls and exiting hides them`() {
        val state = ImageViewerEditState()
        assertTrue(state.enterEditMode(isImage = true, isGif = false))
        assertTrue(state.isEditMode)
        assertTrue(state.areEditControlsVisible(isImage = true, isGif = false))

        state.exitEditMode()
        assertFalse(state.isEditMode)
        assertFalse(state.areEditControlsVisible(isImage = true, isGif = false))
    }

    @Test
    fun `save success and page change both return to viewer mode`() {
        val state = ImageViewerEditState()
        state.enterEditMode(isImage = true, isGif = false)
        assertTrue(state.areEditControlsVisible(isImage = true, isGif = false))

        state.onSaveSucceeded()
        assertFalse(state.isEditMode)
        assertFalse(state.areEditControlsVisible(isImage = true, isGif = false))

        state.enterEditMode(isImage = true, isGif = false)
        state.onPageChanged()
        assertFalse(state.isEditMode)
        assertFalse(state.areEditControlsVisible(isImage = true, isGif = false))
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
