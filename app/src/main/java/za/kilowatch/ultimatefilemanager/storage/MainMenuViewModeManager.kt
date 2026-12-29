package za.kilowatch.ultimatefilemanager.storage

import android.content.Context

/**
 * Manages view preferences for the Main Menu (Storage Browser).
 */
object MainMenuViewModeManager {

    private const val PREFS_NAME = "ufm_main_menu_prefs"
    private const val KEY_VIEW_MODE = "main_menu_view_mode"
    private const val KEY_COLUMN_COUNT = "main_menu_column_count"
    private const val KEY_ITEM_SIZE = "main_menu_item_size"
    private const val PREF_PREFIX_EXPANDED = "category_expanded_"

    const val CATEGORY_STORAGE      = "category_storage"
    const val CATEGORY_RECENT_FILES = "category_recent_files"
    const val CATEGORY_CONNECT      = "category_connect"
    const val CATEGORY_SYNC         = "category_sync"
    const val CATEGORY_ORGANIZE     = "category_organize"
    const val CATEGORY_UTILITIES    = "category_utilities"
    const val CATEGORY_TOOLS        = "category_tools"
    const val CATEGORY_SECURITY     = "category_security"
    const val CATEGORY_SETTINGS     = "category_settings"

    enum class ViewMode {
        LIST,               // Classic single-column list (Default on TV)
        GRID,               // Classic multicolumn grid
        MODERN_CATEGORIZED, // Modern grouped/collapsible sections
        CUSTOM_CANVAS       // Mobile-only customizable bento dashboard
    }

    @Volatile private var cachedViewMode: ViewMode? = null
    @Volatile private var cachedColumnCount: Int? = null
    @Volatile private var cachedItemSize: ItemSize? = null

    fun saveViewMode(context: Context, mode: ViewMode) {
        cachedViewMode = mode
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putInt(KEY_VIEW_MODE, mode.ordinal)
            .apply()
    }

    fun loadViewMode(context: Context): ViewMode {
        cachedViewMode?.let { return it }
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val isTv = za.kilowatch.ultimatefilemanager.util.DeviceUtils.isTvDevice(context)
        val defaultMode = if (isTv) ViewMode.LIST else ViewMode.MODERN_CATEGORIZED
        val mode: ViewMode
        if (prefs.contains(KEY_VIEW_MODE)) {
            val ordinal = prefs.getInt(KEY_VIEW_MODE, defaultMode.ordinal)
            val loaded = ViewMode.entries.getOrElse(ordinal) { defaultMode }
            mode = if (isTv && loaded == ViewMode.CUSTOM_CANVAS) ViewMode.LIST else loaded
        } else {
            // Fresh install: defaults to MODERN_CATEGORIZED on mobile, LIST on TV
            mode = defaultMode
            prefs.edit().putInt(KEY_VIEW_MODE, mode.ordinal).apply()
        }
        cachedViewMode = mode
        return mode
    }

    fun saveColumnCount(context: Context, count: Int) {
        val validCount = if (count != 3 && count != 4) 3 else count
        cachedColumnCount = validCount
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putInt(KEY_COLUMN_COUNT, validCount)
            .apply()
    }

    fun loadColumnCount(context: Context): Int {
        cachedColumnCount?.let { return it }
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val count = prefs.getInt(KEY_COLUMN_COUNT, 3)
        
        // Migrate legacy 2-column or other unsupported values to 3
        val validCount = if (count != 3 && count != 4) {
            prefs.edit().putInt(KEY_COLUMN_COUNT, 3).apply()
            3
        } else count
        cachedColumnCount = validCount
        return validCount
    }

    enum class ItemSize { LARGE, MEDIUM, SMALL }

    fun saveItemSize(context: Context, size: ItemSize) {
        cachedItemSize = size
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putInt(KEY_ITEM_SIZE, size.ordinal)
            .apply()
    }

    fun loadItemSize(context: Context): ItemSize {
        cachedItemSize?.let { return it }
        val ordinal = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getInt(KEY_ITEM_SIZE, ItemSize.MEDIUM.ordinal)
        val size = ItemSize.entries.getOrElse(ordinal) { ItemSize.MEDIUM }
        cachedItemSize = size
        return size
    }

    private const val KEY_CUSTOM_CATEGORIES = "main_menu_tile_categories"

    fun isCategoryExpanded(context: Context, categoryId: String): Boolean {
        val defaultExpanded = (categoryId == CATEGORY_STORAGE || categoryId == CATEGORY_RECENT_FILES || categoryId == CATEGORY_TOOLS)
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(PREF_PREFIX_EXPANDED + categoryId, defaultExpanded)
    }

    fun setCategoryExpanded(context: Context, categoryId: String, expanded: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(PREF_PREFIX_EXPANDED + categoryId, expanded)
            .apply()
    }

    fun saveTileCategory(context: Context, tileId: String, categoryId: String) {
        val map = loadAllTileCategories(context).toMutableMap()
        map[tileId] = categoryId
        saveAllTileCategories(context, map)
    }

    fun loadTileCategory(context: Context, tileId: String): String? {
        return loadAllTileCategories(context)[tileId]
    }

    fun loadAllTileCategories(context: Context): Map<String, String> {
        val json = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_CUSTOM_CATEGORIES, null) ?: return emptyMap()
        return try {
            val obj = org.json.JSONObject(json)
            val map = mutableMapOf<String, String>()
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                map[k] = obj.getString(k)
            }
            map
        } catch (_: Exception) {
            emptyMap()
        }
    }

    fun saveAllTileCategories(context: Context, map: Map<String, String>) {
        val obj = org.json.JSONObject()
        for ((k, v) in map) {
            obj.put(k, v)
        }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_CUSTOM_CATEGORIES, obj.toString())
            .apply()
    }

    private const val KEY_CATEGORY_ORDER = "main_menu_category_order"

    val DEFAULT_CATEGORY_ORDER: List<String> = listOf(
        CATEGORY_STORAGE,
        CATEGORY_RECENT_FILES,
        CATEGORY_CONNECT,
        CATEGORY_SYNC,
        CATEGORY_ORGANIZE,
        CATEGORY_UTILITIES,
        CATEGORY_TOOLS,
        CATEGORY_SECURITY,
        CATEGORY_SETTINGS
    )

    /**
     * Pure helper that merges [saved] category IDs with [defaults], inserting a missing
     * [CATEGORY_RECENT_FILES] immediately below [CATEGORY_STORAGE] (or at index 0 if Storage
     * is absent), inserting a missing [CATEGORY_TOOLS] immediately below [CATEGORY_UTILITIES]
     * (or at the end if Utilities is absent), and appending any other missing defaults at the end.
     */
    fun mergeCategoryOrder(
        saved: List<String>,
        defaults: List<String> = DEFAULT_CATEGORY_ORDER
    ): List<String> {
        val list = saved.filter { it.isNotBlank() }.distinct().toMutableList()
        var needsRecentFiles = false
        var needsTools = false
        for (def in defaults) {
            if (def.isBlank() || def in list) continue
            when (def) {
                CATEGORY_RECENT_FILES -> needsRecentFiles = true
                CATEGORY_TOOLS -> needsTools = true
                else -> list.add(def)
            }
        }
        if (needsRecentFiles && CATEGORY_RECENT_FILES !in list) {
            val storageIdx = list.indexOf(CATEGORY_STORAGE)
            val insertIdx = if (storageIdx >= 0) storageIdx + 1 else 0
            list.add(insertIdx, CATEGORY_RECENT_FILES)
        }
        if (needsTools && CATEGORY_TOOLS !in list) {
            val utilIdx = list.indexOf(CATEGORY_UTILITIES)
            val insertIdx = if (utilIdx >= 0) utilIdx + 1 else list.size
            list.add(insertIdx, CATEGORY_TOOLS)
        }
        return list
    }

    /**
     * Pure helper that preserves hidden categories from [previousOrder] at their prior slots
     * when saving a newly dragged [visibleOrder].
     */
    fun mergeVisibleCategoryOrder(
        previousOrder: List<String>,
        visibleOrder: List<String>
    ): List<String> {
        val visibleUnique = visibleOrder.distinct()
        val visibleSet = visibleUnique.toHashSet()
        val result = visibleUnique.toMutableList()
        previousOrder.distinct().forEachIndexed { oldIndex, catId ->
            if (catId !in visibleSet) {
                val targetIndex = oldIndex.coerceIn(0, result.size)
                result.add(targetIndex, catId)
            }
        }
        return result
    }

    fun loadCategoryOrder(context: Context): List<String> {
        val json = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_CATEGORY_ORDER, null) ?: return DEFAULT_CATEGORY_ORDER
        return try {
            val arr = org.json.JSONArray(json)
            val list = mutableListOf<String>()
            for (i in 0 until arr.length()) {
                list.add(arr.getString(i))
            }
            mergeCategoryOrder(list)
        } catch (_: Exception) {
            DEFAULT_CATEGORY_ORDER
        }
    }

    fun saveCategoryOrder(context: Context, order: List<String>) {
        val arr = org.json.JSONArray()
        for (cat in order) {
            arr.put(cat)
        }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_CATEGORY_ORDER, arr.toString())
            .apply()
    }

    fun saveCategoryOrderPreservingHidden(context: Context, visibleOrder: List<String>) {
        val merged = mergeVisibleCategoryOrder(loadCategoryOrder(context), visibleOrder)
        saveCategoryOrder(context, merged)
    }

    private const val KEY_CUSTOM_HEADER_DEFS = "main_menu_custom_header_defs"

    fun loadCustomCategories(context: Context): Map<String, String> {
        val json = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_CUSTOM_HEADER_DEFS, null) ?: return emptyMap()
        return try {
            val obj = org.json.JSONObject(json)
            val map = mutableMapOf<String, String>()
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                map[k] = obj.getString(k)
            }
            map
        } catch (_: Exception) {
            emptyMap()
        }
    }

    fun saveCustomCategory(context: Context, categoryId: String, title: String) {
        val map = loadCustomCategories(context).toMutableMap()
        map[categoryId] = title
        val obj = org.json.JSONObject()
        for ((k, v) in map) {
            obj.put(k, v)
        }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_CUSTOM_HEADER_DEFS, obj.toString())
            .apply()
    }

    fun deleteCustomCategory(context: Context, categoryId: String) {
        val map = loadCustomCategories(context).toMutableMap()
        map.remove(categoryId)
        val obj = org.json.JSONObject()
        for ((k, v) in map) {
            obj.put(k, v)
        }
        val order = loadCategoryOrder(context).toMutableList()
        order.remove(categoryId)
        saveCategoryOrder(context, order)

        val tileCatMap = loadAllTileCategories(context).toMutableMap()
        val toRemove = tileCatMap.filter { it.value == categoryId }.keys
        for (k in toRemove) {
            tileCatMap.remove(k)
        }
        saveAllTileCategories(context, tileCatMap)

        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_CUSTOM_HEADER_DEFS, obj.toString())
            .remove(PREF_PREFIX_EXPANDED + categoryId)
            .apply()
    }

    /**
     * Resets all custom categorized layout state to factory defaults:
     * - Restores category order to DEFAULT_CATEGORY_ORDER
     * - Clears all custom tile-to-category assignments
     * - Clears all custom category header definitions
     * - Clears all category collapse/expanded state overrides (defaults all to expanded)
     * - Resets overall tile ordering so items return to natural order
     */
    fun resetCategoryLayout(context: Context) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val editor = prefs.edit()
        editor.remove(KEY_CATEGORY_ORDER)
        editor.remove(KEY_CUSTOM_CATEGORIES)
        editor.remove(KEY_CUSTOM_HEADER_DEFS)
        for (key in prefs.all.keys) {
            if (key.startsWith(PREF_PREFIX_EXPANDED)) {
                editor.remove(key)
            }
        }
        editor.apply()
        TileOrderManager.save(context, emptyList())
    }
}

