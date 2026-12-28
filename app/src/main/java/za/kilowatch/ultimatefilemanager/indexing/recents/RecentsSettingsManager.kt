package za.kilowatch.ultimatefilemanager.indexing.recents

import android.content.Context
import android.content.SharedPreferences
import za.kilowatch.ultimatefilemanager.storage.recents.HOME_RECENTS_DEFAULT_COUNT
import za.kilowatch.ultimatefilemanager.storage.recents.clampHomeRecentsCount

/**
 * Manages user preferences for the Recent Files feature.
 * Independent of the full content indexer.
 */
object RecentsSettingsManager {

    const val PREFS_NAME = "ufm_recents_prefs"
    private const val KEY_ENABLED = "recents_enabled"
    private const val KEY_VIEW_MODE = "recents_view_mode" // 0: list, 1: grid
    private const val KEY_SHOW_ON_HOME_PAGE = "recents_show_on_home_page"
    private const val KEY_HOME_PAGE_COUNT = "recents_home_page_count"
    private const val KEY_CANVAS_CARD_REMOVED = "recents_canvas_card_removed"

    private fun getPrefs(context: Context): SharedPreferences {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    fun isEnabled(context: Context): Boolean {
        return getPrefs(context).getBoolean(KEY_ENABLED, true)
    }

    fun setEnabled(context: Context, enabled: Boolean) {
        getPrefs(context).edit().putBoolean(KEY_ENABLED, enabled).apply()
    }

    /**
     * Mobile-only toggle controlling whether the dedicated Recent Files category appears
     * on the Main Menu (Modern Categorized mode). Disabled by default.
     */
    fun isShowOnHomePageEnabled(context: Context): Boolean {
        val prefs = getPrefs(context)
        return try {
            prefs.getBoolean(KEY_SHOW_ON_HOME_PAGE, false)
        } catch (_: ClassCastException) {
            false
        }
    }

    fun setShowOnHomePageEnabled(context: Context, enabled: Boolean) {
        val editor = getPrefs(context).edit().putBoolean(KEY_SHOW_ON_HOME_PAGE, enabled)
        if (enabled) {
            editor.putBoolean(KEY_CANVAS_CARD_REMOVED, false)
        }
        editor.apply()
    }

    /**
     * Tracks whether the user explicitly deleted the Recent Files card inside Custom Canvas
     * Edit Mode so it is not re-inserted automatically until they re-add it via Add Card or
     * re-enable "Show recent files on home page" in Settings.
     */
    fun isCanvasCardRemoved(context: Context): Boolean {
        val prefs = getPrefs(context)
        return try {
            prefs.getBoolean(KEY_CANVAS_CARD_REMOVED, false)
        } catch (_: ClassCastException) {
            false
        }
    }

    fun setCanvasCardRemoved(context: Context, removed: Boolean) {
        getPrefs(context).edit().putBoolean(KEY_CANVAS_CARD_REMOVED, removed).apply()
    }

    /**
     * Maximum number of recent files displayed in the mobile home page Recent Files category.
     * Defaults to 5, safely clamped to 1..200 even if restored from an edited backup.
     */
    fun getHomePageCount(context: Context): Int {
        val prefs = getPrefs(context)
        return try {
            clampHomeRecentsCount(prefs.getInt(KEY_HOME_PAGE_COUNT, HOME_RECENTS_DEFAULT_COUNT))
        } catch (_: ClassCastException) {
            val raw = prefs.all[KEY_HOME_PAGE_COUNT]
            val parsed = when (raw) {
                is Number -> raw.toLong().coerceIn(
                    za.kilowatch.ultimatefilemanager.storage.recents.HOME_RECENTS_MIN_COUNT.toLong(),
                    za.kilowatch.ultimatefilemanager.storage.recents.HOME_RECENTS_MAX_COUNT.toLong()
                ).toInt()
                is String -> za.kilowatch.ultimatefilemanager.storage.recents.parseHomeRecentsCountInput(raw)
                    ?: HOME_RECENTS_DEFAULT_COUNT
                else -> HOME_RECENTS_DEFAULT_COUNT
            }
            clampHomeRecentsCount(parsed)
        }
    }

    fun setHomePageCount(context: Context, count: Int) {
        getPrefs(context).edit().putInt(KEY_HOME_PAGE_COUNT, clampHomeRecentsCount(count)).apply()
    }

    fun isGridView(context: Context): Boolean {
        val mode = loadViewMode(context)
        return za.kilowatch.ultimatefilemanager.storage.ViewModeManager.isGrid(mode)
    }

    fun setGridView(context: Context, isGrid: Boolean) {
        val mode = if (isGrid) za.kilowatch.ultimatefilemanager.storage.ViewModeManager.ViewMode.GRID_MEDIUM
                   else za.kilowatch.ultimatefilemanager.storage.ViewModeManager.ViewMode.LIST_MEDIUM
        saveViewMode(context, mode)
    }

    fun loadViewMode(context: Context): za.kilowatch.ultimatefilemanager.storage.ViewModeManager.ViewMode {
        return za.kilowatch.ultimatefilemanager.storage.ViewModeManager.load(context)
    }

    fun saveViewMode(context: Context, mode: za.kilowatch.ultimatefilemanager.storage.ViewModeManager.ViewMode) {
        za.kilowatch.ultimatefilemanager.storage.ViewModeManager.save(context, mode)
    }
}
