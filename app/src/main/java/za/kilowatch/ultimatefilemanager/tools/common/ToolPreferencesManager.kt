package za.kilowatch.ultimatefilemanager.tools.common

import android.content.Context
import org.json.JSONArray

/**
 * Persists recently used Tools Hub IDs (max 6) in `tools_hub_prefs`.
 * Registered in SettingsBackupManager for export/import across devices.
 */
object ToolPreferencesManager {

    const val PREFS_NAME = "tools_hub_prefs"
    const val TILE_ID_PREFIX = "tool_shortcut_"
    private const val KEY_RECENT_TOOLS = "recent_tool_ids"
    private const val KEY_PINNED_TOOLS = "pinned_tool_ids"
    private const val KEY_LAST_OUTPUT_DEST = "last_output_destination"
    private const val MAX_RECENT = 6

    fun tileIdForTool(toolId: String): String = "$TILE_ID_PREFIX$toolId"

    fun isToolShortcutTileId(tileId: String): Boolean = tileId.startsWith(TILE_ID_PREFIX)

    fun toolIdFromTileId(tileId: String): String? =
        if (tileId.startsWith(TILE_ID_PREFIX)) tileId.removePrefix(TILE_ID_PREFIX).takeIf { it.isNotBlank() } else null

    /** Pure helper for adding a pinned tool ID (preserving existing order, deduplicating). */
    internal fun addPinnedId(current: List<String>, toolId: String): List<String> {
        if (toolId.isBlank() || toolId in current) return current
        return current + toolId
    }

    /** Pure helper for removing a pinned tool ID. */
    internal fun removePinnedId(current: List<String>, toolId: String): List<String> =
        current.filterNot { it == toolId }

    fun getPinnedToolIds(context: Context): List<String> {
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_PINNED_TOOLS, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length())
                .mapNotNull { i -> arr.optString(i, null)?.takeIf { it.isNotBlank() } }
                .distinct()
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun isToolPinned(context: Context, toolId: String): Boolean =
        toolId in getPinnedToolIds(context)

    fun pinTool(context: Context, toolId: String): Boolean {
        val current = getPinnedToolIds(context)
        val updated = addPinnedId(current, toolId)
        if (updated.size == current.size) return false
        savePinnedToolIds(context, updated)
        return true
    }

    fun unpinTool(context: Context, toolId: String): Boolean {
        val current = getPinnedToolIds(context)
        val updated = removePinnedId(current, toolId)
        if (updated.size == current.size) return false
        savePinnedToolIds(context, updated)
        return true
    }

    /** Toggles pin state for [toolId] and returns `true` if now pinned, `false` if now unpinned. */
    fun togglePinTool(context: Context, toolId: String): Boolean {
        return if (isToolPinned(context, toolId)) {
            unpinTool(context, toolId)
            false
        } else {
            pinTool(context, toolId)
            true
        }
    }

    private fun savePinnedToolIds(context: Context, ids: List<String>) {
        val arr = JSONArray()
        ids.forEach { arr.put(it) }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_PINNED_TOOLS, arr.toString())
            .apply()
    }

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
