package za.kilowatch.ultimatefilemanager.storage

import android.content.Context
import za.kilowatch.ultimatefilemanager.indexing.UfmIndexingDatabase
import java.io.File
import java.util.Locale

/** Per-item stats shown by Storage Usage Bars. */
data class DirectoryUsageStats(
    val size: Long,
    val fileCount: Int,
    val percent: Float
)

/**
 * Storage Usage Bars: preference resolution (global default + per-folder override, nearest
 * ancestor wins) and indexed aggregation. All Room work must run off the main thread.
 */
object UsageBarsHelper {
    private const val PREFS = "usage_bars_prefs"
    private const val KEY_GLOBAL = "global_enabled"
    private const val KEY_FOLDER_PREFIX = "folder_"
    private const val KEY_PREV_SORT_GLOBAL = "prev_sort_global"
    private const val KEY_PREV_SORT_FOLDER_PREFIX = "prev_sort_folder_"

    /** Resolves the effective flag for [path]: nearest folder override, else global (default off). */
    fun isEnabled(context: Context, path: String): Boolean {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        var cur: String? = path
        while (!cur.isNullOrEmpty()) {
            val key = KEY_FOLDER_PREFIX + SortFilterPreferenceManager.folderKey(cur)
            if (prefs.contains(key)) return prefs.getBoolean(key, false)
            val parent = File(cur).parent
            if (parent == cur) break
            cur = parent
        }
        return prefs.getBoolean(KEY_GLOBAL, false)
    }

    /**
     * Saves the flag as global default, or as an override for [path] only when [folderScope].
     * Also records [prevSort] ("mode,order") when enabling via the sort prompt, or clears it when disabling.
     */
    fun save(
        context: Context,
        path: String,
        folderScope: Boolean,
        enabled: Boolean,
        prevSort: Pair<SortFilterSheet.SortMode, SortFilterSheet.SortOrder>? = null
    ) {
        val e = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
        val fKey = SortFilterPreferenceManager.folderKey(path)
        if (folderScope) {
            e.putBoolean(KEY_FOLDER_PREFIX + fKey, enabled)
            if (enabled && prevSort != null) {
                e.putString(KEY_PREV_SORT_FOLDER_PREFIX + fKey, "${prevSort.first.ordinal},${prevSort.second.ordinal}")
            } else {
                e.remove(KEY_PREV_SORT_FOLDER_PREFIX + fKey)
            }
        } else {
            e.putBoolean(KEY_GLOBAL, enabled)
            // Mirrors sort settings: choosing Global clears this folder's own override
            e.remove(KEY_FOLDER_PREFIX + fKey)
            e.remove(KEY_PREV_SORT_FOLDER_PREFIX + fKey)
            if (enabled && prevSort != null) {
                e.putString(KEY_PREV_SORT_GLOBAL, "${prevSort.first.ordinal},${prevSort.second.ordinal}")
            } else {
                e.remove(KEY_PREV_SORT_GLOBAL)
            }
        }
        e.apply()
    }

    /** Returns the sort mode & order saved before enabling usage bars for [path] (nearest override, else global). */
    fun getPreviousSort(context: Context, path: String): Pair<SortFilterSheet.SortMode, SortFilterSheet.SortOrder>? {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        var cur: String? = path
        var raw: String? = null
        while (!cur.isNullOrEmpty()) {
            val fk = SortFilterPreferenceManager.folderKey(cur)
            if (prefs.contains(KEY_FOLDER_PREFIX + fk)) {
                raw = prefs.getString(KEY_PREV_SORT_FOLDER_PREFIX + fk, null)
                break
            }
            val parent = File(cur).parent
            if (parent == cur) break
            cur = parent
        }
        if (raw == null && !prefs.contains(KEY_FOLDER_PREFIX + SortFilterPreferenceManager.folderKey(path))) {
            raw = prefs.getString(KEY_PREV_SORT_GLOBAL, null)
        }
        val parts = raw?.split(",") ?: return null
        if (parts.size != 2) return null
        val mode = SortFilterSheet.SortMode.entries.getOrNull(parts[0].toIntOrNull() ?: -1) ?: return null
        val order = SortFilterSheet.SortOrder.entries.getOrNull(parts[1].toIntOrNull() ?: -1) ?: return null
        return mode to order
    }

    /** True when the storage holding [path] has a completed index. */
    fun isIndexed(path: String): Boolean = try {
        val (storageId, _, _) = za.kilowatch.ultimatefilemanager.indexing.IndexingRepository.resolveStorageForPath(path)
        storageId.isNotEmpty() &&
            za.kilowatch.ultimatefilemanager.UfmApplication.indexingRepository.isStorageFullyIndexed(storageId)
    } catch (_: Exception) { false }

    /**
     * Loads usage stats for the immediate children of [parentPath] from the Room index.
     * Percentages are relative to the sum of ALL indexed children (hidden included).
     * Returns map keyed by child absolute path.
     */
    suspend fun load(context: Context, parentPath: String): Map<String, DirectoryUsageStats> {
        val parent = parentPath.trimEnd('/')
        val (storageId, _, _) = za.kilowatch.ultimatefilemanager.indexing.IndexingRepository.resolveStorageForPath(parent)
        if (storageId.isEmpty()) return emptyMap()
        // Case-sensitive GLOB; the "/" boundary prevents /Foo matching /Foo2
        val rows = UfmIndexingDatabase.getInstance(context).fileIndexDao()
            .getChildUsage(storageId, globEscape(parent) + "/*", parent.length + 2)
        val total = rows.sumOf { it.totalSize }
        return rows.associate { r ->
            val pct = if (total > 0) r.totalSize * 100f / total else 0f
            "$parent/${r.childName}" to DirectoryUsageStats(r.totalSize, r.fileCount, pct)
        }
    }

    /** Escapes GLOB metacharacters (* ? [) so a literal path can be used as a GLOB prefix. */
    fun globEscape(s: String): String {
        val sb = StringBuilder(s.length + 4)
        for (c in s) when (c) { '*', '?', '[' -> sb.append('[').append(c).append(']'); else -> sb.append(c) }
        return sb.toString()
    }

    /** Folder sizes (recursive, from the index) used by "Sort by Size"; refreshed by [primeSortSizes]. */
    @Volatile
    var sortSizeCache: Map<String, Long> = emptyMap()

    /**
     * Loads indexed recursive folder sizes for the listing's parent so folders sort by real size.
     * Must be called off the main thread; silently skips (folders sort as 0) otherwise or when unindexed.
     */
    fun primeSortSizes(context: Context, files: List<File>) {
        val parent = files.firstOrNull()?.parent
        if (parent == null || android.os.Looper.myLooper() == android.os.Looper.getMainLooper() || !isIndexed(parent)) {
            sortSizeCache = emptyMap(); return
        }
        sortSizeCache = try {
            kotlinx.coroutines.runBlocking { load(context, parent) }.mapValues { it.value.size }
        } catch (_: Exception) { emptyMap() }
    }

    /** Removes the per-folder override stored under a [SortFilterPreferenceManager.folderKey] key. */
    fun clearFolderKey(context: Context, key: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(KEY_FOLDER_PREFIX + key).apply()
    }

    /** Removes every per-folder override (keeps the global default). */
    fun clearAllFolders(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val e = prefs.edit()
        prefs.all.keys.filter { it.startsWith(KEY_FOLDER_PREFIX) }.forEach { e.remove(it) }
        e.apply()
    }

    /** Formats percent: "42.5%", "<0.1%" for tiny non-zero, "0.0%" for zero. */
    fun formatPercent(percent: Float, size: Long): String = when {
        size <= 0L || percent <= 0f -> "0.0%"
        percent < 0.1f -> "<0.1%"
        else -> String.format(Locale.US, "%.1f%%", percent)
    }
}