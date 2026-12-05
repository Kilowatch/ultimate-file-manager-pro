package za.kilowatch.ultimatefilemanager.server

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

/**
 * SharedPreferences wrapper for DLNA server/renderer configuration.
 * Stored in the same preferences file as FTP/SFTP server settings.
 *
 * Security: Both server and renderer are OFF by default on fresh install (SR-03, SR-04).
 * Shared folder URIs are stored as JSON — no plain-text credential leakage risk
 * since DLNA has no authentication.
 */
object DlnaServerPrefs {

    private const val TAG = "DlnaServerPrefs"
    private const val PREFS_NAME = "file_server_prefs"

    // Keys
    private const val KEY_DLNA_SERVER_ENABLED = "dlna_server_enabled"
    private const val KEY_DLNA_RENDERER_ENABLED = "dlna_renderer_enabled"
    private const val KEY_DLNA_SERVER_NAME = "dlna_server_name"
    private const val KEY_DLNA_RENDERER_NAME = "dlna_renderer_name"
    private const val KEY_DLNA_SHARED_FOLDERS = "dlna_shared_folders"
    private const val KEY_DLNA_SERVER_PORT = "dlna_server_port"

    // Defaults
    private const val DEFAULT_SERVER_NAME = "UFM Media Server"
    private const val DEFAULT_RENDERER_NAME = "UFM Player"
    const val DEFAULT_SERVER_PORT = 8200

    private fun getPrefs(context: Context): SharedPreferences {
        return context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    // --- Server enabled ---

    fun isDlnaServerEnabled(context: Context): Boolean {
        return getPrefs(context).getBoolean(KEY_DLNA_SERVER_ENABLED, false)
    }

    fun setDlnaServerEnabled(context: Context, enabled: Boolean) {
        getPrefs(context).edit().putBoolean(KEY_DLNA_SERVER_ENABLED, enabled).apply()
    }

    // --- Renderer enabled ---

    fun isDlnaRendererEnabled(context: Context): Boolean {
        return getPrefs(context).getBoolean(KEY_DLNA_RENDERER_ENABLED, false)
    }

    fun setDlnaRendererEnabled(context: Context, enabled: Boolean) {
        getPrefs(context).edit().putBoolean(KEY_DLNA_RENDERER_ENABLED, enabled).apply()
    }

    // --- Server name ---

    fun getDlnaServerName(context: Context): String {
        return getPrefs(context).getString(KEY_DLNA_SERVER_NAME, DEFAULT_SERVER_NAME) ?: DEFAULT_SERVER_NAME
    }

    fun setDlnaServerName(context: Context, name: String) {
        getPrefs(context).edit().putString(KEY_DLNA_SERVER_NAME, name).apply()
    }

    // --- Renderer name ---

    fun getDlnaRendererName(context: Context): String {
        return getPrefs(context).getString(KEY_DLNA_RENDERER_NAME, DEFAULT_RENDERER_NAME) ?: DEFAULT_RENDERER_NAME
    }

    fun setDlnaRendererName(context: Context, name: String) {
        getPrefs(context).edit().putString(KEY_DLNA_RENDERER_NAME, name).apply()
    }

    // --- Server port ---

    fun getDlnaServerPort(context: Context): Int {
        return getPrefs(context).getInt(KEY_DLNA_SERVER_PORT, DEFAULT_SERVER_PORT)
    }

    fun setDlnaServerPort(context: Context, port: Int) {
        getPrefs(context).edit().putInt(KEY_DLNA_SERVER_PORT, port).apply()
    }

    // --- Shared folders ---

    fun getSharedFolders(context: Context): List<SharedFolder> {
        val json = getPrefs(context).getString(KEY_DLNA_SHARED_FOLDERS, null) ?: return emptyList()
        return try {
            val arr = JSONArray(json)
            (0 until arr.length()).mapNotNull { i ->
                try {
                    val obj = arr.getJSONObject(i)
                    val uri = obj.optString("uri", "").trim()
                    val label = obj.optString("label", "").trim()
                    if (uri.isNotEmpty() && label.isNotEmpty()) {
                        SharedFolder(uri = uri, label = label)
                    } else {
                        null
                    }
                } catch (e: Exception) {
                    DlnaLog.w(TAG, "Skipping malformed shared folder JSON entry at $i", e)
                    null
                }
            }
        } catch (e: Exception) {
            DlnaLog.w(TAG, "Failed to parse shared folders JSON", e)
            emptyList()
        }
    }

    fun setSharedFolders(context: Context, folders: List<SharedFolder>) {
        val arr = JSONArray()
        for (f in folders) {
            if (!validateFolderUri(f.uri)) {
                DlnaLog.w(TAG, "Skipping unsafe shared folder URI")
                continue
            }
            val obj = JSONObject()
            obj.put("uri", f.uri)
            obj.put("label", f.label)
            arr.put(obj)
        }
        getPrefs(context).edit().putString(KEY_DLNA_SHARED_FOLDERS, arr.toString()).apply()
    }

    // --- Validation ---

    /**
     * Validates that folder URIs don't point to sensitive system paths.
     * Rejects: "/", "/system", "/proc", "/sys", "/dev", "/data/data", "/root", "/storage/emulated"
     */
    fun validateFolderUri(uri: String): Boolean {
        if (uri.isBlank()) return false
        val trimmed = uri.trim()
        if (trimmed.contains('\u0000') || trimmed.contains('\\')) return false
        val lower = trimmed.lowercase()
        val dangerousPrefixes = listOf(
            "/system", "/proc", "/sys", "/dev", "/root",
            "/data/data", "/data/user"
        )
        val dangerousExact = setOf("/", "/storage/emulated")

        val pathPart = when {
            lower.startsWith("file://localhost/") -> lower.removePrefix("file://localhost")
            lower.startsWith("file://") -> lower.removePrefix("file://")
            lower.startsWith("file:/") -> lower.removePrefix("file:")
            lower.startsWith("saf:///") -> lower.removePrefix("saf://")
            lower.startsWith("/") -> lower
            else -> return !lower.contains("/../") && !lower.endsWith("/..")
        }.substringBefore("?").substringBefore("#")

        // Canonicalize '.' and '..' segments so /sdcard/../system is caught
        val stack = mutableListOf<String>()
        for (seg in pathPart.split('/')) {
            when (seg) {
                "", "." -> Unit
                ".." -> if (stack.isNotEmpty()) stack.removeAt(stack.size - 1)
                else -> stack.add(seg)
            }
        }
        val normalizedPath = "/" + stack.joinToString("/")
        if (normalizedPath in dangerousExact) return false
        return dangerousPrefixes.none { normalizedPath == it || normalizedPath.startsWith("$it/") }
    }

    /**
     * Data class representing a configured shared folder.
     */
    data class SharedFolder(
        val uri: String,    // e.g. "file:///sdcard/Movies" or "smb://shareId/movies"
        val label: String   // e.g. "Movies"
    )
}
