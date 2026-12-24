package za.kilowatch.ultimatefilemanager.settings

import android.content.Context
import android.content.SharedPreferences
import java.util.concurrent.Executors

/**
 * Manages the Twin Window layout preference on mobile devices.
 * 
 * Default: false (horizontal split)
 * Enabled: true (vertical split)
 */
object TwinWindowPreferenceManager {

    internal const val PREFS_NAME = "twin_window_prefs"
    private const val KEY_VERTICAL_SPLIT = "is_vertical_split"

    // Dedicated single-thread writer so disk persistence is serialized and never runs on the main
    // thread. We use commit() (NOT apply()): apply() posts the write to android.app.QueuedWork, and
    // the framework then calls QueuedWork.waitToFinish() on the main thread during
    // Activity.onPause()/onStop(), blocking it for the full fsync() duration — on slow devices or
    // during concurrent disk I/O that flush can exceed 5 s, causing an ANR.
    // commit() is synchronous but never touches QueuedWork, so the main thread is never blocked.
    // See SecureTokenStore, FileTagsManager, and PlayerStateManager KDoc for the same rationale.
    private val ioWriter = Executors.newSingleThreadExecutor { r ->
        Thread(r, "ufm-twin-prefs-writer").apply { isDaemon = true }
    }

    private fun editAsync(context: Context, block: SharedPreferences.Editor.() -> Unit) {
        val appContext = context.applicationContext
        ioWriter.execute {
            try {
                val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                val editor = prefs.edit()
                editor.block()
                editor.commit()
            } catch (e: Exception) {
                // Ignore write failures in background
            }
        }
    }

    /** Returns true when the user has enabled the vertical layout for Twin Window. Defaults to vertical on TV. */
    fun isVerticalSplit(context: Context): Boolean {
        val isTv = za.kilowatch.ultimatefilemanager.util.DeviceUtils.isTvDevice(context)
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_VERTICAL_SPLIT, isTv) // default horizontal on mobile, vertical on TV
    }

    /** Persists the vertical split state. */
    fun setVerticalSplit(context: Context, isVertical: Boolean) {
        editAsync(context) {
            putBoolean(KEY_VERTICAL_SPLIT, isVertical)
        }
    }

    internal const val KEY_HORIZONTAL_SPLIT_RATIO = "horizontal_split_ratio"
    internal const val KEY_VERTICAL_SPLIT_RATIO = "vertical_split_ratio"

    @Volatile
    private var cachedHorizontalRatio: Float? = null

    @Volatile
    private var cachedVerticalRatio: Float? = null

    /**
     * Returns the saved Twin Window split ratio for the given layout mode
     * (`false` = horizontal top/bottom height ratio, `true` = vertical left/right width ratio),
     * clamped to `[0.10f, 0.90f]`. Defaults to `0.5f`.
     */
    fun getSplitRatio(context: Context, isVertical: Boolean): Float {
        val cached = if (isVertical) cachedVerticalRatio else cachedHorizontalRatio
        if (cached != null) {
            return za.kilowatch.ultimatefilemanager.storage.TwinWindowSplitPolicy.clampRatio(cached)
        }
        val key = if (isVertical) KEY_VERTICAL_SPLIT_RATIO else KEY_HORIZONTAL_SPLIT_RATIO
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getFloatSafely(
            key,
            za.kilowatch.ultimatefilemanager.storage.TwinWindowSplitPolicy.DEFAULT_RATIO,
            min = za.kilowatch.ultimatefilemanager.storage.TwinWindowSplitPolicy.MIN_RATIO,
            max = za.kilowatch.ultimatefilemanager.storage.TwinWindowSplitPolicy.MAX_RATIO,
            onRepair = { repaired -> editAsync(context) { putFloat(key, repaired) } }
        )
        return raw
    }

    /**
     * Persists the Twin Window split ratio for the given layout mode, clamped to `[0.10f, 0.90f]`.
     */
    fun setSplitRatio(context: Context, isVertical: Boolean, ratio: Float) {
        val key = if (isVertical) KEY_VERTICAL_SPLIT_RATIO else KEY_HORIZONTAL_SPLIT_RATIO
        val clamped = za.kilowatch.ultimatefilemanager.storage.TwinWindowSplitPolicy.clampRatio(ratio)
        if (isVertical) {
            cachedVerticalRatio = clamped
        } else {
            cachedHorizontalRatio = clamped
        }
        editAsync(context) {
            putFloat(key, clamped)
        }
    }

    /** Clears in-memory split ratio cache (intended for unit tests). */
    internal fun clearSplitRatioCacheForTest() {
        cachedHorizontalRatio = null
        cachedVerticalRatio = null
    }

    private const val KEY_DEFAULT_STARTUP = "is_default_startup"

    /** Returns true when the user has enabled Twin Window as the default startup screen. */
    fun isDefaultStartup(context: Context): Boolean {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_DEFAULT_STARTUP, false)
    }

    /** Persists the default startup state. */
    fun setDefaultStartup(context: Context, isDefault: Boolean) {
        editAsync(context) {
            putBoolean(KEY_DEFAULT_STARTUP, isDefault)
        }
    }

    // ── Pane 2 remembered storage ─────────────────────────────────────────────

    private const val KEY_PANE2_TYPE        = "pane2_type"
    private const val KEY_PANE2_LOCAL_PATH   = "pane2_local_path"
    private const val KEY_PANE2_LOCAL_LABEL  = "pane2_local_label"
    private const val KEY_PANE2_SHARE_ID     = "pane2_share_id"
    private const val KEY_PANE2_INITIAL_PATH = "pane2_initial_path"

    /**
     * Persists the user's pane 2 storage choice so Twin Window can restore it on next launch.
     *
     * @param type      One of "local", "network", or "apps".
     * @param path      Mount-root path for local storage (e.g. "/storage/xxxx-xxxx" for SD card).
     * @param label     Human-readable label shown in the pane header.
     * @param shareId   Network share ID when type == "network".
     */
    fun savePane2Selection(
        context: Context,
        type: String,
        path: String? = null,
        label: String? = null,
        shareId: String? = null
    ) {
        editAsync(context) {
            putString(KEY_PANE2_TYPE, type)
            putString(KEY_PANE2_LOCAL_PATH, path)
            putString(KEY_PANE2_LOCAL_LABEL, label)
            putString(KEY_PANE2_SHARE_ID, shareId)
        }
    }

    /** Returns the remembered pane 2 type ("local", "network", "apps"). Defaults to "local". */
    fun getPane2Type(context: Context): String =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_PANE2_TYPE, "local") ?: "local"

    /** Returns the remembered pane 2 local mount path, or null if none saved. */
    fun getPane2LocalPath(context: Context): String? =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_PANE2_LOCAL_PATH, null)

    /** Returns the remembered pane 2 local label, or null if none saved. */
    fun getPane2LocalLabel(context: Context): String? =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_PANE2_LOCAL_LABEL, null)

    /** Returns the remembered pane 2 network share ID, or null if none saved. */
    fun getPane2ShareId(context: Context): String? =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_PANE2_SHARE_ID, null)

    /**
     * Returns the remembered pane 2 subfolder path (relative to the drive root for network,
     * or absolute for local storage), or null if none saved.
     */
    fun getPane2InitialPath(context: Context): String? =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_PANE2_INITIAL_PATH, null)

    /** Persists the current subfolder shown in pane 2 so it can be restored on next launch. */
    fun savePane2InitialPath(context: Context, path: String?) {
        editAsync(context) {
            putString(KEY_PANE2_INITIAL_PATH, path)
        }
    }

    /** Clears the remembered pane 2 selection (resets to default Internal Storage on next launch). */
    fun clearPane2Selection(context: Context) {
        editAsync(context) {
            remove(KEY_PANE2_TYPE)
            remove(KEY_PANE2_LOCAL_PATH)
            remove(KEY_PANE2_LOCAL_LABEL)
            remove(KEY_PANE2_SHARE_ID)
            remove(KEY_PANE2_INITIAL_PATH)
        }
    }
}
