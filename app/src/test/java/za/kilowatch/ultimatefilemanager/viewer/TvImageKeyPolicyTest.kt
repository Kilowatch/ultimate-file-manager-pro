package za.kilowatch.ultimatefilemanager.viewer

import org.junit.Assert.assertEquals
import org.junit.Test
import za.kilowatch.ultimatefilemanager.viewer.TvImageKeyPolicy.TvKey
import za.kilowatch.ultimatefilemanager.viewer.TvImageKeyPolicy.TvKeyAction
import za.kilowatch.ultimatefilemanager.viewer.TvImageKeyPolicy.TvViewMode

class TvImageKeyPolicyTest {

    @Test
    fun normalMode_flipsImagesAndShowsControlsAndExitsOnBack() {
        assertEquals(
            TvKeyAction.NAV_PREV,
            TvImageKeyPolicy.resolveKeyAction(TvKey.LEFT, TvViewMode.NORMAL, controlsVisible = false, isEditMode = false)
        )
        assertEquals(
            TvKeyAction.NAV_NEXT,
            TvImageKeyPolicy.resolveKeyAction(TvKey.RIGHT, TvViewMode.NORMAL, controlsVisible = false, isEditMode = false)
        )
        assertEquals(
            TvKeyAction.SHOW_CONTROLS,
            TvImageKeyPolicy.resolveKeyAction(TvKey.CENTER, TvViewMode.NORMAL, controlsVisible = false, isEditMode = false)
        )
        assertEquals(
            TvKeyAction.SHOW_CONTROLS,
            TvImageKeyPolicy.resolveKeyAction(TvKey.ENTER, TvViewMode.NORMAL, controlsVisible = false, isEditMode = false)
        )
        assertEquals(
            TvKeyAction.SHOW_CONTROLS,
            TvImageKeyPolicy.resolveKeyAction(TvKey.MENU, TvViewMode.NORMAL, controlsVisible = false, isEditMode = false)
        )
        assertEquals(
            TvKeyAction.CONSUME_NO_OP,
            TvImageKeyPolicy.resolveKeyAction(TvKey.UP, TvViewMode.NORMAL, controlsVisible = false, isEditMode = false)
        )
        assertEquals(
            TvKeyAction.CONSUME_NO_OP,
            TvImageKeyPolicy.resolveKeyAction(TvKey.DOWN, TvViewMode.NORMAL, controlsVisible = false, isEditMode = false)
        )
        assertEquals(
            TvKeyAction.FINISH,
            TvImageKeyPolicy.resolveBackAction(TvViewMode.NORMAL, controlsVisible = false, isEditMode = false)
        )
    }

    @Test
    fun zoomMode_zoomsUpDown_ignoresLeftRight_entersPanOnOk_resetsOnBack() {
        assertEquals(
            TvKeyAction.ZOOM_IN,
            TvImageKeyPolicy.resolveKeyAction(TvKey.UP, TvViewMode.ZOOM, controlsVisible = false, isEditMode = false)
        )
        assertEquals(
            TvKeyAction.ZOOM_OUT,
            TvImageKeyPolicy.resolveKeyAction(TvKey.DOWN, TvViewMode.ZOOM, controlsVisible = false, isEditMode = false)
        )
        assertEquals(
            TvKeyAction.CONSUME_NO_OP,
            TvImageKeyPolicy.resolveKeyAction(TvKey.LEFT, TvViewMode.ZOOM, controlsVisible = false, isEditMode = false)
        )
        assertEquals(
            TvKeyAction.CONSUME_NO_OP,
            TvImageKeyPolicy.resolveKeyAction(TvKey.RIGHT, TvViewMode.ZOOM, controlsVisible = false, isEditMode = false)
        )
        assertEquals(
            TvKeyAction.ENTER_PAN_MODE,
            TvImageKeyPolicy.resolveKeyAction(TvKey.CENTER, TvViewMode.ZOOM, controlsVisible = false, isEditMode = false)
        )
        assertEquals(
            TvKeyAction.ENTER_PAN_MODE,
            TvImageKeyPolicy.resolveKeyAction(TvKey.ENTER, TvViewMode.ZOOM, controlsVisible = false, isEditMode = false)
        )
        assertEquals(
            TvKeyAction.SHOW_CONTROLS,
            TvImageKeyPolicy.resolveKeyAction(TvKey.MENU, TvViewMode.ZOOM, controlsVisible = false, isEditMode = false)
        )
        assertEquals(
            TvKeyAction.RESET_AND_EXIT_ZOOM,
            TvImageKeyPolicy.resolveBackAction(TvViewMode.ZOOM, controlsVisible = false, isEditMode = false)
        )
    }

    @Test
    fun panMode_pansAllDirections_returnsToZoomOnOkOrBack() {
        assertEquals(
            TvKeyAction.PAN_LEFT,
            TvImageKeyPolicy.resolveKeyAction(TvKey.LEFT, TvViewMode.PAN, controlsVisible = false, isEditMode = false)
        )
        assertEquals(
            TvKeyAction.PAN_RIGHT,
            TvImageKeyPolicy.resolveKeyAction(TvKey.RIGHT, TvViewMode.PAN, controlsVisible = false, isEditMode = false)
        )
        assertEquals(
            TvKeyAction.PAN_UP,
            TvImageKeyPolicy.resolveKeyAction(TvKey.UP, TvViewMode.PAN, controlsVisible = false, isEditMode = false)
        )
        assertEquals(
            TvKeyAction.PAN_DOWN,
            TvImageKeyPolicy.resolveKeyAction(TvKey.DOWN, TvViewMode.PAN, controlsVisible = false, isEditMode = false)
        )
        assertEquals(
            TvKeyAction.ENTER_ZOOM_MODE,
            TvImageKeyPolicy.resolveKeyAction(TvKey.CENTER, TvViewMode.PAN, controlsVisible = false, isEditMode = false)
        )
        assertEquals(
            TvKeyAction.ENTER_ZOOM_MODE,
            TvImageKeyPolicy.resolveKeyAction(TvKey.ENTER, TvViewMode.PAN, controlsVisible = false, isEditMode = false)
        )
        assertEquals(
            TvKeyAction.ENTER_ZOOM_MODE,
            TvImageKeyPolicy.resolveBackAction(TvViewMode.PAN, controlsVisible = false, isEditMode = false)
        )
        assertEquals(
            TvKeyAction.ENTER_ZOOM_MODE,
            TvImageKeyPolicy.resolveKeyAction(TvKey.BACK, TvViewMode.PAN, controlsVisible = false, isEditMode = false)
        )
    }

    @Test
    fun controlsVisible_passesDpadToSuperAndHidesOnBack() {
        for (mode in TvViewMode.values()) {
            assertEquals(
                TvKeyAction.PASS_TO_SUPER,
                TvImageKeyPolicy.resolveKeyAction(TvKey.LEFT, mode, controlsVisible = true, isEditMode = false)
            )
            assertEquals(
                TvKeyAction.PASS_TO_SUPER,
                TvImageKeyPolicy.resolveKeyAction(TvKey.RIGHT, mode, controlsVisible = true, isEditMode = false)
            )
            assertEquals(
                TvKeyAction.PASS_TO_SUPER,
                TvImageKeyPolicy.resolveKeyAction(TvKey.CENTER, mode, controlsVisible = true, isEditMode = false)
            )
            assertEquals(
                TvKeyAction.HIDE_CONTROLS,
                TvImageKeyPolicy.resolveBackAction(mode, controlsVisible = true, isEditMode = false)
            )
        }
    }

    @Test
    fun editMode_alwaysTakesPrecedence() {
        for (mode in TvViewMode.values()) {
            assertEquals(
                TvKeyAction.PASS_TO_SUPER,
                TvImageKeyPolicy.resolveKeyAction(TvKey.LEFT, mode, controlsVisible = false, isEditMode = true)
            )
            assertEquals(
                TvKeyAction.PASS_TO_SUPER,
                TvImageKeyPolicy.resolveKeyAction(TvKey.RIGHT, mode, controlsVisible = true, isEditMode = true)
            )
            assertEquals(
                TvKeyAction.HANDLE_EDIT_BACK,
                TvImageKeyPolicy.resolveBackAction(mode, controlsVisible = true, isEditMode = true)
            )
            assertEquals(
                TvKeyAction.HANDLE_EDIT_BACK,
                TvImageKeyPolicy.resolveBackAction(mode, controlsVisible = false, isEditMode = true)
            )
        }
    }

    @Test
    fun backKey_neverPassesToSuperInAnyState() {
        for (mode in TvViewMode.values()) {
            for (controlsVisible in listOf(false, true)) {
                for (isEditMode in listOf(false, true)) {
                    val action = TvImageKeyPolicy.resolveKeyAction(TvKey.BACK, mode, controlsVisible, isEditMode)
                    org.junit.Assert.assertNotEquals(TvKeyAction.PASS_TO_SUPER, action)
                }
            }
        }
    }
}
