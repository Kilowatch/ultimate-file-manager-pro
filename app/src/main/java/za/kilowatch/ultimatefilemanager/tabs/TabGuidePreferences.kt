package za.kilowatch.ultimatefilemanager.tabs

import android.content.Context

/**
 * Persists whether the user has already seen (completed or skipped) the interactive
 * mobile Tab Gestures Guide.
 *
 * Stored in `"ufm_prefs"` so it is:
 *  1. Automatically included in Settings Backup & Restore (`SettingsBackupManager`), and
 *  2. Never wiped by `TabSessionManager.clearSession()` (which clears `"tabs_preferences"`).
 */
object TabGuidePreferences {

    private const val PREFS_NAME = "ufm_prefs"
    private const val KEY_TAB_GUIDE_SEEN = "tab_guide_seen"

    fun hasSeenGuide(context: Context): Boolean {
        return context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_TAB_GUIDE_SEEN, false)
    }

    fun markGuideSeen(context: Context) {
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_TAB_GUIDE_SEEN, true)
            .apply()
    }
}
