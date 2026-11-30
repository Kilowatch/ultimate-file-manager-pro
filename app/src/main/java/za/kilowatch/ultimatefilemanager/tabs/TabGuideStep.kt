package za.kilowatch.ultimatefilemanager.tabs

import androidx.annotation.StringRes
import za.kilowatch.ultimatefilemanager.R

enum class TabGuideGestureType {
    TAP,
    SWIPE_DOWN,
    SWIPE_HORIZONTAL,
    LONG_PRESS_DRAG,
    DOUBLE_TAP,
    SWIPE_UP
}

enum class TabGuideStep(
    @StringRes val titleRes: Int,
    @StringRes val descriptionRes: Int,
    @StringRes val hintRes: Int,
    val gestureType: TabGuideGestureType
) {
    ADD_TAB(
        titleRes = R.string.tab_guide_step_add_title,
        descriptionRes = R.string.tab_guide_step_add_desc,
        hintRes = R.string.tab_guide_step_add_hint,
        gestureType = TabGuideGestureType.TAP
    ),
    SWIPE_DOWN_DUPLICATE(
        titleRes = R.string.tab_guide_step_duplicate_title,
        descriptionRes = R.string.tab_guide_step_duplicate_desc,
        hintRes = R.string.tab_guide_step_duplicate_hint,
        gestureType = TabGuideGestureType.SWIPE_DOWN
    ),
    SWIPE_HORIZONTAL_SWITCH(
        titleRes = R.string.tab_guide_step_switch_title,
        descriptionRes = R.string.tab_guide_step_switch_desc,
        hintRes = R.string.tab_guide_step_switch_hint,
        gestureType = TabGuideGestureType.SWIPE_HORIZONTAL
    ),
    LONG_PRESS_REORDER(
        titleRes = R.string.tab_guide_step_reorder_title,
        descriptionRes = R.string.tab_guide_step_reorder_desc,
        hintRes = R.string.tab_guide_step_reorder_hint,
        gestureType = TabGuideGestureType.LONG_PRESS_DRAG
    ),
    DOUBLE_TAP_RENAME(
        titleRes = R.string.tab_guide_step_rename_title,
        descriptionRes = R.string.tab_guide_step_rename_desc,
        hintRes = R.string.tab_guide_step_rename_hint,
        gestureType = TabGuideGestureType.DOUBLE_TAP
    ),
    SWIPE_UP_CLOSE(
        titleRes = R.string.tab_guide_step_close_title,
        descriptionRes = R.string.tab_guide_step_close_desc,
        hintRes = R.string.tab_guide_step_close_hint,
        gestureType = TabGuideGestureType.SWIPE_UP
    );

    companion object {
        val ORDERED_STEPS: List<TabGuideStep> = values().toList()
    }
}
