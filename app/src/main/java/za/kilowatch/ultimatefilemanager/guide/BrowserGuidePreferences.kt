package za.kilowatch.ultimatefilemanager.guide

import android.content.Context

/**
 * Persists whether the user has already seen (completed or skipped) the Mobile Browser
 * Toolbar & More Menu Quick Guide across Local, SD/USB, Network, and Online Cloud browsers.
 *
 * Stored in `"ufm_prefs"` so it is automatically included in Settings Backup & Restore
 * (`SettingsBackupManager`) with zero backup schema changes.
 */
object BrowserGuidePreferences {

    private const val PREFS_NAME = "ufm_prefs"
    private const val KEY_BROWSER_GUIDE_SEEN = "browser_guide_seen"

    fun hasSeenGuide(context: Context): Boolean {
        return context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_BROWSER_GUIDE_SEEN, false)
    }

    fun markGuideSeen(context: Context) {
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_BROWSER_GUIDE_SEEN, true)
            .apply()
    }
}
