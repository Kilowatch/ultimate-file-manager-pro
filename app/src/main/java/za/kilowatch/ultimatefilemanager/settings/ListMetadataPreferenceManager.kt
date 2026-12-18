package za.kilowatch.ultimatefilemanager.settings

import android.content.Context

/**
 * Manages granular visibility options for list item metadata subtitles.
 * All five toggles default to true to preserve existing display behavior.
 */
object ListMetadataPreferenceManager {

    const val PREFS_NAME = "list_metadata_prefs"

    const val KEY_FOLDER_SHOW_ITEM_COUNT = "folder_show_item_count"
    const val KEY_FOLDER_SHOW_SIZE = "folder_show_size"
    const val KEY_FOLDER_SHOW_LAST_MODIFIED = "folder_show_last_modified"
    const val KEY_FILE_SHOW_SIZE = "file_show_size"
    const val KEY_FILE_SHOW_LAST_MODIFIED = "file_show_last_modified"

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun isFolderItemCountVisible(context: Context): Boolean =
        prefs(context).getBoolean(KEY_FOLDER_SHOW_ITEM_COUNT, true)

    fun setFolderItemCountVisible(context: Context, visible: Boolean) {
        prefs(context).edit().putBoolean(KEY_FOLDER_SHOW_ITEM_COUNT, visible).apply()
    }

    fun isFolderSizeVisible(context: Context): Boolean =
        prefs(context).getBoolean(KEY_FOLDER_SHOW_SIZE, true)

    fun setFolderSizeVisible(context: Context, visible: Boolean) {
        prefs(context).edit().putBoolean(KEY_FOLDER_SHOW_SIZE, visible).apply()
    }

    fun isFolderLastModifiedVisible(context: Context): Boolean =
        prefs(context).getBoolean(KEY_FOLDER_SHOW_LAST_MODIFIED, true)

    fun setFolderLastModifiedVisible(context: Context, visible: Boolean) {
        prefs(context).edit().putBoolean(KEY_FOLDER_SHOW_LAST_MODIFIED, visible).apply()
    }

    fun isFileSizeVisible(context: Context): Boolean =
        prefs(context).getBoolean(KEY_FILE_SHOW_SIZE, true)

    fun setFileSizeVisible(context: Context, visible: Boolean) {
        prefs(context).edit().putBoolean(KEY_FILE_SHOW_SIZE, visible).apply()
    }

    fun isFileLastModifiedVisible(context: Context): Boolean =
        prefs(context).getBoolean(KEY_FILE_SHOW_LAST_MODIFIED, true)

    fun setFileLastModifiedVisible(context: Context, visible: Boolean) {
        prefs(context).edit().putBoolean(KEY_FILE_SHOW_LAST_MODIFIED, visible).apply()
    }

    /**
     * Returns a compact 5-bit snapshot of all visibility preferences for cheap
     * change detection in browser onResume() hooks without allocations.
     */
    fun snapshot(context: Context): Int {
        val p = prefs(context)
        var mask = 0
        if (p.getBoolean(KEY_FOLDER_SHOW_ITEM_COUNT, true)) mask = mask or 1
        if (p.getBoolean(KEY_FOLDER_SHOW_SIZE, true)) mask = mask or 2
        if (p.getBoolean(KEY_FOLDER_SHOW_LAST_MODIFIED, true)) mask = mask or 4
        if (p.getBoolean(KEY_FILE_SHOW_SIZE, true)) mask = mask or 8
        if (p.getBoolean(KEY_FILE_SHOW_LAST_MODIFIED, true)) mask = mask or 16
        return mask
    }
}
