package za.kilowatch.ultimatefilemanager.settings

import android.content.Context
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import za.kilowatch.ultimatefilemanager.util.DeviceUtils

/**
 * Persistence, TV-isolation guard, and blur-capability helper for the mobile
 * top-level UI style switcher ([UiStylePreset]).
 *
 * Stored inside `"ufm_prefs"` so it is automatically pre-warmed on cold start
 * in [za.kilowatch.ultimatefilemanager.UfmApplication] and backed up / restored
 * by [SettingsBackupManager] without bumping the backup schema version.
 */
object UiStylePrefs {

    private const val PREFS_NAME = "ufm_prefs"
    const val KEY_UI_STYLE_PRESET = "ui_style_preset"

    @Volatile
    private var cachedStyle: UiStylePreset? = null

    /**
     * Returns the raw persisted [UiStylePreset], defaulting to [UiStylePreset.DEFAULT].
     */
    fun getSavedStyle(context: Context): UiStylePreset {
        cachedStyle?.let { return it }
        val prefs = (context.applicationContext ?: context).getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val parsed = UiStylePreset.fromPrefValue(prefs.getString(KEY_UI_STYLE_PRESET, null))
        cachedStyle = parsed
        return parsed
    }

    /**
     * Returns the active [UiStylePreset] for runtime theming.
     *
     * Always returns [UiStylePreset.DEFAULT] on Android TV so TV layouts,
     * themes, and D-pad focus remain completely unaffected even if a mobile
     * backup or Theme Pack is restored onto a TV device.
     */
    fun getEffectiveStyle(context: Context): UiStylePreset {
        if (DeviceUtils.isTvDevice(context)) return UiStylePreset.DEFAULT
        return getSavedStyle(context)
    }

    /**
     * Persists [style] into `ufm_prefs` and updates the in-memory cache.
     */
    fun saveStyle(context: Context, style: UiStylePreset) {
        cachedStyle = style
        (context.applicationContext ?: context)
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_UI_STYLE_PRESET, style.prefValue)
            .apply()
    }

    /**
     * Clears the in-memory cache (called after Settings Backup restore).
     */
    fun invalidateCache() {
        cachedStyle = null
    }

    /**
     * True when a non-Default mobile UI style preset is active and overriding
     * the user's color palette, theme mode, and Material You selections.
     */
    fun isPresetOverridingPalette(context: Context): Boolean {
        return getEffectiveStyle(context) != UiStylePreset.DEFAULT
    }

    /**
     * True when real-time backdrop/window blur should be enabled for Glassmorphism.
     *
     * Requires API 31+ (RenderEffect / Window blur), mobile device, active
     * [UiStylePreset.GLASSMORPHISM], and respects device power-save mode and
     * system animator/transparency reduction settings so older or constrained
     * devices fall back cleanly to high-legibility frosted translucency.
     */
    fun isGlassBlurAllowed(context: Context): Boolean {
        if (getEffectiveStyle(context) != UiStylePreset.GLASSMORPHISM) return false
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return false
        val powerManager = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        if (powerManager?.isPowerSaveMode == true) return false
        val animatorScale = runCatching {
            Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        }.getOrDefault(1f)
        if (animatorScale <= 0f) return false
        return true
    }
}
