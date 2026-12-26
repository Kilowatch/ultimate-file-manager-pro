package za.kilowatch.ultimatefilemanager.tools.common

import android.content.Context
import org.json.JSONArray

/**
 * Persists recently used Tools Hub IDs (max 6) in `tools_hub_prefs`.
 * Registered in SettingsBackupManager for export/import across devices.
 */
object ToolPreferencesManager {

    const val PREFS_NAME = "tools_hub_prefs"
    private const val KEY_RECENT_TOOLS = "recent_tool_ids"
    private const val KEY_LAST_OUTPUT_DEST = "last_output_destination"
    private const val MAX_RECENT = 6

    fun recordToolUsed(context: Context, toolId: String) {
        val current = getRecentToolIds(context).toMutableList()
        current.remove(toolId)
        current.add(0, toolId)
        val trimmed = current.take(MAX_RECENT)
        val arr = JSONArray()
        trimmed.forEach { arr.put(it) }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_RECENT_TOOLS, arr.toString())
            .apply()
    }

    fun getRecentToolIds(context: Context): List<String> {
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_RECENT_TOOLS, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i -> arr.optString(i, null)?.takeIf { it.isNotBlank() } }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun saveLastOutputDestination(context: Context, destination: ToolOutputDestination) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_LAST_OUTPUT_DEST, destination.serialize())
            .apply()
    }

    fun getLastOutputDestination(context: Context): ToolOutputDestination? {
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_LAST_OUTPUT_DEST, null)
        return ToolOutputDestination.deserialize(raw)
    }
}
