package za.kilowatch.ultimatefilemanager.viewer

/**
 * Pure-Kotlin D-pad and Back key routing policy for Android TV [ImageViewerActivity].
 *
 * Intentionally free of Android framework / `android.util.Log` dependencies so it can be
 * exercised directly by plain JUnit 4 unit tests.
 *
 * 3-mode state machine (zero persistent magnifying-glass icons):
 * - [TvViewMode.NORMAL]: clean full screen at default fit. Left/Right flip sibling images;
 *   OK/Center/Menu reveals overlay controls; Back closes the viewer.
 * - [TvViewMode.ZOOM]: clean full screen with controls hidden. Up/Down zoom in and out;
 *   OK/Center locks zoom level and enters [TvViewMode.PAN]; Left/Right are ignored so images
 *   never flip accidentally; Back resets zoom to fit and returns to [TvViewMode.NORMAL].
 * - [TvViewMode.PAN]: clean full screen with controls hidden. Left/Right/Up/Down pan strictly
 *   within clamped image bounds; OK/Center or Back returns to [TvViewMode.ZOOM] preserving
 *   the current zoom level.
 */
object TvImageKeyPolicy {

    enum class TvViewMode {
        NORMAL,
        ZOOM,
        PAN
    }

    enum class TvKey {
        LEFT,
        RIGHT,
        UP,
        DOWN,
        CENTER,
        ENTER,
        MENU,
        BACK,
        OTHER
    }

    enum class TvKeyAction {
        PASS_TO_SUPER,
        CONSUME_NO_OP,
        SHOW_CONTROLS,
        HIDE_CONTROLS,
        ENTER_PAN_MODE,
        ENTER_ZOOM_MODE,
        NAV_PREV,
        NAV_NEXT,
        PAN_LEFT,
        PAN_RIGHT,
        PAN_UP,
        PAN_DOWN,
        ZOOM_IN,
        ZOOM_OUT,
        RESET_AND_EXIT_ZOOM,
        HANDLE_EDIT_BACK,
        FINISH
    }

    fun resolveKeyAction(
        key: TvKey,
        viewMode: TvViewMode,
        controlsVisible: Boolean,
        isEditMode: Boolean
    ): TvKeyAction {
        if (key == TvKey.BACK) {
            return resolveBackAction(viewMode, controlsVisible, isEditMode)
        }
        if (isEditMode || controlsVisible) {
            return TvKeyAction.PASS_TO_SUPER
        }

        return when (viewMode) {
            TvViewMode.NORMAL -> when (key) {
                TvKey.LEFT -> TvKeyAction.NAV_PREV
                TvKey.RIGHT -> TvKeyAction.NAV_NEXT
                TvKey.CENTER, TvKey.ENTER, TvKey.MENU -> TvKeyAction.SHOW_CONTROLS
                TvKey.UP, TvKey.DOWN -> TvKeyAction.CONSUME_NO_OP
                TvKey.OTHER, TvKey.BACK -> TvKeyAction.PASS_TO_SUPER
            }
            TvViewMode.ZOOM -> when (key) {
                TvKey.UP -> TvKeyAction.ZOOM_IN
                TvKey.DOWN -> TvKeyAction.ZOOM_OUT
                TvKey.CENTER, TvKey.ENTER -> TvKeyAction.ENTER_PAN_MODE
                TvKey.MENU -> TvKeyAction.SHOW_CONTROLS
                TvKey.LEFT, TvKey.RIGHT -> TvKeyAction.CONSUME_NO_OP
                TvKey.OTHER, TvKey.BACK -> TvKeyAction.PASS_TO_SUPER
            }
            TvViewMode.PAN -> when (key) {
                TvKey.LEFT -> TvKeyAction.PAN_LEFT
                TvKey.RIGHT -> TvKeyAction.PAN_RIGHT
                TvKey.UP -> TvKeyAction.PAN_UP
                TvKey.DOWN -> TvKeyAction.PAN_DOWN
                TvKey.CENTER, TvKey.ENTER -> TvKeyAction.ENTER_ZOOM_MODE
                TvKey.MENU -> TvKeyAction.SHOW_CONTROLS
                TvKey.OTHER, TvKey.BACK -> TvKeyAction.PASS_TO_SUPER
            }
        }
    }

    fun resolveBackAction(
        viewMode: TvViewMode,
        controlsVisible: Boolean,
        isEditMode: Boolean
    ): TvKeyAction {
        return when {
            isEditMode -> TvKeyAction.HANDLE_EDIT_BACK
            controlsVisible -> TvKeyAction.HIDE_CONTROLS
            viewMode == TvViewMode.PAN -> TvKeyAction.ENTER_ZOOM_MODE
            viewMode == TvViewMode.ZOOM -> TvKeyAction.RESET_AND_EXIT_ZOOM
            else -> TvKeyAction.FINISH
        }
    }
}
