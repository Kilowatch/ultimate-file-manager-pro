package za.kilowatch.ultimatefilemanager.settings

import android.content.Context

/**
 * Persists user toggle preferences for the Empty Folder Cleaner.
 * Registered in [SettingsBackupManager] under [PREFS_NAME].
 */
object EmptyFolderCleanerPreferenceManager {

    const val PREFS_NAME = "prefs_empty_folder_cleaner"
    private const val KEY_INCLUDE_NOMEDIA_ONLY = "include_nomedia_only"
    private const val KEY_PROTECT_STANDARD_FOLDERS = "protect_standard_folders"

    fun isIncludeNomediaOnly(context: Context): Boolean {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_INCLUDE_NOMEDIA_ONLY, true)
    }

    fun setIncludeNomediaOnly(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_INCLUDE_NOMEDIA_ONLY, enabled)
            .apply()
    }

    fun isProtectStandardFolders(context: Context): Boolean {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_PROTECT_STANDARD_FOLDERS, true)
    }

    fun setProtectStandardFolders(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_PROTECT_STANDARD_FOLDERS, enabled)
            .apply()
    }
}
