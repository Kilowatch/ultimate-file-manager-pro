package za.kilowatch.ultimatefilemanager.guide

import androidx.annotation.StringRes
import za.kilowatch.ultimatefilemanager.R

enum class BrowserGuidePhase {
    TOP_BAR,
    MORE_MENU
}

enum class BrowserGuideContext {
    LOCAL_OR_SD,
    NETWORK_OR_CLOUD
}

/**
 * Canonical ordered steps for the Mobile Browser Toolbar & More Menu Quick Guide.
 * Pure Kotlin (no android.util.Log) so plain-JUnit tests run cleanly.
 */
enum class BrowserGuideStep(
    val phase: BrowserGuidePhase,
    @StringRes private val defaultTitleRes: Int,
    @StringRes private val defaultDescriptionRes: Int,
    @StringRes private val defaultHintRes: Int,
    @StringRes private val networkTitleRes: Int = defaultTitleRes,
    @StringRes private val networkDescriptionRes: Int = defaultDescriptionRes,
    @StringRes private val networkHintRes: Int = defaultHintRes
) {
    SEARCH(
        phase = BrowserGuidePhase.TOP_BAR,
        defaultTitleRes = R.string.browser_guide_step_search_title,
        defaultDescriptionRes = R.string.browser_guide_step_search_desc,
        defaultHintRes = R.string.browser_guide_step_search_hint
    ),
    VIEW_MODE(
        phase = BrowserGuidePhase.TOP_BAR,
        defaultTitleRes = R.string.browser_guide_step_view_mode_title,
        defaultDescriptionRes = R.string.browser_guide_step_view_mode_desc,
        defaultHintRes = R.string.browser_guide_step_view_mode_hint
    ),
    SORT(
        phase = BrowserGuidePhase.TOP_BAR,
        defaultTitleRes = R.string.browser_guide_step_sort_title,
        defaultDescriptionRes = R.string.browser_guide_step_sort_desc,
        defaultHintRes = R.string.browser_guide_step_sort_hint
    ),
    CREATE_NEW(
        phase = BrowserGuidePhase.TOP_BAR,
        defaultTitleRes = R.string.browser_guide_step_create_new_title,
        defaultDescriptionRes = R.string.browser_guide_step_create_new_desc,
        defaultHintRes = R.string.browser_guide_step_create_new_hint
    ),
    REFRESH_OR_INDEX(
        phase = BrowserGuidePhase.TOP_BAR,
        defaultTitleRes = R.string.browser_guide_step_reindex_title,
        defaultDescriptionRes = R.string.browser_guide_step_reindex_desc,
        defaultHintRes = R.string.browser_guide_step_reindex_hint,
        networkTitleRes = R.string.browser_guide_step_refresh_title,
        networkDescriptionRes = R.string.browser_guide_step_refresh_desc,
        networkHintRes = R.string.browser_guide_step_refresh_hint
    ),
    MORE(
        phase = BrowserGuidePhase.TOP_BAR,
        defaultTitleRes = R.string.browser_guide_step_more_title,
        defaultDescriptionRes = R.string.browser_guide_step_more_desc,
        defaultHintRes = R.string.browser_guide_step_more_hint
    ),
    NEW_TAB(
        phase = BrowserGuidePhase.MORE_MENU,
        defaultTitleRes = R.string.browser_guide_step_new_tab_title,
        defaultDescriptionRes = R.string.browser_guide_step_new_tab_desc,
        defaultHintRes = R.string.browser_guide_step_new_tab_hint
    ),
    TWIN_WINDOW(
        phase = BrowserGuidePhase.MORE_MENU,
        defaultTitleRes = R.string.browser_guide_step_twin_window_title,
        defaultDescriptionRes = R.string.browser_guide_step_twin_window_desc,
        defaultHintRes = R.string.browser_guide_step_twin_window_hint
    ),
    FLAT_VIEW(
        phase = BrowserGuidePhase.MORE_MENU,
        defaultTitleRes = R.string.browser_guide_step_flat_view_title,
        defaultDescriptionRes = R.string.browser_guide_step_flat_view_desc,
        defaultHintRes = R.string.browser_guide_step_flat_view_hint
    ),
    COPY_FOLDER_PATH(
        phase = BrowserGuidePhase.MORE_MENU,
        defaultTitleRes = R.string.browser_guide_step_copy_path_title,
        defaultDescriptionRes = R.string.browser_guide_step_copy_path_desc,
        defaultHintRes = R.string.browser_guide_step_copy_path_hint
    ),
    SAFELY_REMOVE_DRIVE(
        phase = BrowserGuidePhase.MORE_MENU,
        defaultTitleRes = R.string.browser_guide_step_safely_remove_title,
        defaultDescriptionRes = R.string.browser_guide_step_safely_remove_desc,
        defaultHintRes = R.string.browser_guide_step_safely_remove_hint
    ),
    SETTINGS(
        phase = BrowserGuidePhase.MORE_MENU,
        defaultTitleRes = R.string.browser_guide_step_settings_title,
        defaultDescriptionRes = R.string.browser_guide_step_settings_desc,
        defaultHintRes = R.string.browser_guide_step_settings_hint
    );

    @StringRes
    fun titleRes(context: BrowserGuideContext): Int = when (context) {
        BrowserGuideContext.LOCAL_OR_SD -> defaultTitleRes
        BrowserGuideContext.NETWORK_OR_CLOUD -> networkTitleRes
    }

    @StringRes
    fun descriptionRes(context: BrowserGuideContext): Int = when (context) {
        BrowserGuideContext.LOCAL_OR_SD -> defaultDescriptionRes
        BrowserGuideContext.NETWORK_OR_CLOUD -> networkDescriptionRes
    }

    @StringRes
    fun hintRes(context: BrowserGuideContext): Int = when (context) {
        BrowserGuideContext.LOCAL_OR_SD -> defaultHintRes
        BrowserGuideContext.NETWORK_OR_CLOUD -> networkHintRes
    }

    companion object {
        val ORDERED_STEPS: List<BrowserGuideStep> = entries
    }
}
