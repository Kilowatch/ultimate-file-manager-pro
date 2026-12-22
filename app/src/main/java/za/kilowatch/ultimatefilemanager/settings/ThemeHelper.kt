package za.kilowatch.ultimatefilemanager.settings

import android.app.Activity
import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.os.Build
import android.view.View
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.annotation.StyleRes
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.ContextCompat
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.util.DeviceUtils

/**
 * Helper to read/write and apply the theme preference.
 *
 * Mobile supports 15 curated themes (IDs 0..14):
 * - 1 System Default
 * - 4 Light (Light, Soft Sand, Arctic Frost, Sage Botanical)
 * - 7 Dark (Dark, Midnight Ocean, Nordic Slate, Emerald Pine, Royal Indigo, Crimson Ember, Mocha Dusk)
 * - 3 OLED (AMOLED Black, Obsidian Gold, Cyber Mint)
 *
 * Android TV remains unchanged (existing Light / Dark / System / AMOLED behavior).
 *
 * Colorblind Mode overlay is ALWAYS applied last with force = true so accessibility
 * preferences take precedence over every theme overlay and Material You dynamic colors.
 */
object ThemeHelper {
    private const val PREFS = "ufm_prefs"
    private const val KEY_THEME = "theme_mode"

    // Existing themes (IDs preserved for full backward compatibility)
    const val THEME_LIGHT = 0
    const val THEME_DARK = 1
    const val THEME_SYSTEM = 2
    const val THEME_AMOLED = 3

    // New modern Mobile themes (IDs 4..14)
    const val THEME_MIDNIGHT_OCEAN = 4
    const val THEME_NORDIC_SLATE = 5
    const val THEME_EMERALD_PINE = 6
    const val THEME_OBSIDIAN_GOLD = 7
    const val THEME_ROYAL_INDIGO = 8
    const val THEME_CRIMSON_EMBER = 9
    const val THEME_CYBER_MINT = 10
    const val THEME_MOCHA_DUSK = 11
    const val THEME_SOFT_SAND = 12
    const val THEME_ARCTIC_FROST = 13
    const val THEME_SAGE_BOTANICAL = 14

    enum class ThemeCategory {
        SYSTEM,
        LIGHT,
        DARK,
        OLED
    }

    data class ThemeDefinition(
        val id: Int,
        val category: ThemeCategory,
        val isLight: Boolean,
        val isOled: Boolean,
        @StringRes val nameRes: Int,
        @StringRes val descRes: Int,
        @DrawableRes val swatchRes: Int,
        @StyleRes val surfaceOverlayRes: Int,
        @StyleRes val accentOverlayRes: Int,
        @DrawableRes val rootBgDrawableRes: Int,
        val rootBgColorInt: Int
    )

    val ALL_THEMES: List<ThemeDefinition> = listOf(
        // System Default
        ThemeDefinition(
            id = THEME_SYSTEM,
            category = ThemeCategory.SYSTEM,
            isLight = false,
            isOled = false,
            nameRes = R.string.theme_system,
            descRes = R.string.theme_system_desc,
            swatchRes = R.drawable.bg_theme_system_swatch,
            surfaceOverlayRes = 0,
            accentOverlayRes = 0,
            rootBgDrawableRes = 0,
            rootBgColorInt = 0
        ),
        // Light Themes (4)
        ThemeDefinition(
            id = THEME_LIGHT,
            category = ThemeCategory.LIGHT,
            isLight = true,
            isOled = false,
            nameRes = R.string.theme_light,
            descRes = R.string.theme_light_desc,
            swatchRes = R.drawable.bg_theme_light_swatch,
            surfaceOverlayRes = 0,
            accentOverlayRes = 0,
            rootBgDrawableRes = 0,
            rootBgColorInt = 0
        ),
        ThemeDefinition(
            id = THEME_SOFT_SAND,
            category = ThemeCategory.LIGHT,
            isLight = true,
            isOled = false,
            nameRes = R.string.theme_soft_sand,
            descRes = R.string.theme_soft_sand_desc,
            swatchRes = R.drawable.bg_theme_soft_sand_swatch,
            surfaceOverlayRes = R.style.ThemeOverlay_UFM_SoftSand,
            accentOverlayRes = R.style.ThemeOverlay_UFM_SoftSand_Colors,
            rootBgDrawableRes = R.drawable.bg_theme_root_soft_sand,
            rootBgColorInt = 0xFFF6F1E9.toInt()
        ),
        ThemeDefinition(
            id = THEME_ARCTIC_FROST,
            category = ThemeCategory.LIGHT,
            isLight = true,
            isOled = false,
            nameRes = R.string.theme_arctic_frost,
            descRes = R.string.theme_arctic_frost_desc,
            swatchRes = R.drawable.bg_theme_arctic_frost_swatch,
            surfaceOverlayRes = R.style.ThemeOverlay_UFM_ArcticFrost,
            accentOverlayRes = R.style.ThemeOverlay_UFM_ArcticFrost_Colors,
            rootBgDrawableRes = R.drawable.bg_theme_root_arctic_frost,
            rootBgColorInt = 0xFFF0F5FA.toInt()
        ),
        ThemeDefinition(
            id = THEME_SAGE_BOTANICAL,
            category = ThemeCategory.LIGHT,
            isLight = true,
            isOled = false,
            nameRes = R.string.theme_sage_botanical,
            descRes = R.string.theme_sage_botanical_desc,
            swatchRes = R.drawable.bg_theme_sage_botanical_swatch,
            surfaceOverlayRes = R.style.ThemeOverlay_UFM_SageBotanical,
            accentOverlayRes = R.style.ThemeOverlay_UFM_SageBotanical_Colors,
            rootBgDrawableRes = R.drawable.bg_theme_root_sage_botanical,
            rootBgColorInt = 0xFFF1F5F2.toInt()
        ),
        // Dark Themes (7)
        ThemeDefinition(
            id = THEME_DARK,
            category = ThemeCategory.DARK,
            isLight = false,
            isOled = false,
            nameRes = R.string.theme_dark,
            descRes = R.string.theme_dark_desc,
            swatchRes = R.drawable.bg_theme_dark_swatch,
            surfaceOverlayRes = 0,
            accentOverlayRes = 0,
            rootBgDrawableRes = 0,
            rootBgColorInt = 0
        ),
        ThemeDefinition(
            id = THEME_MIDNIGHT_OCEAN,
            category = ThemeCategory.DARK,
            isLight = false,
            isOled = false,
            nameRes = R.string.theme_midnight_ocean,
            descRes = R.string.theme_midnight_ocean_desc,
            swatchRes = R.drawable.bg_theme_midnight_ocean_swatch,
            surfaceOverlayRes = R.style.ThemeOverlay_UFM_MidnightOcean,
            accentOverlayRes = R.style.ThemeOverlay_UFM_MidnightOcean_Colors,
            rootBgDrawableRes = R.drawable.bg_theme_root_midnight_ocean,
            rootBgColorInt = 0xFF0B1628.toInt()
        ),
        ThemeDefinition(
            id = THEME_NORDIC_SLATE,
            category = ThemeCategory.DARK,
            isLight = false,
            isOled = false,
            nameRes = R.string.theme_nordic_slate,
            descRes = R.string.theme_nordic_slate_desc,
            swatchRes = R.drawable.bg_theme_nordic_slate_swatch,
            surfaceOverlayRes = R.style.ThemeOverlay_UFM_NordicSlate,
            accentOverlayRes = R.style.ThemeOverlay_UFM_NordicSlate_Colors,
            rootBgDrawableRes = R.drawable.bg_theme_root_nordic_slate,
            rootBgColorInt = 0xFF1D2430.toInt()
        ),
        ThemeDefinition(
            id = THEME_EMERALD_PINE,
            category = ThemeCategory.DARK,
            isLight = false,
            isOled = false,
            nameRes = R.string.theme_emerald_pine,
            descRes = R.string.theme_emerald_pine_desc,
            swatchRes = R.drawable.bg_theme_emerald_pine_swatch,
            surfaceOverlayRes = R.style.ThemeOverlay_UFM_EmeraldPine,
            accentOverlayRes = R.style.ThemeOverlay_UFM_EmeraldPine_Colors,
            rootBgDrawableRes = R.drawable.bg_theme_root_emerald_pine,
            rootBgColorInt = 0xFF0E1B16.toInt()
        ),
        ThemeDefinition(
            id = THEME_ROYAL_INDIGO,
            category = ThemeCategory.DARK,
            isLight = false,
            isOled = false,
            nameRes = R.string.theme_royal_indigo,
            descRes = R.string.theme_royal_indigo_desc,
            swatchRes = R.drawable.bg_theme_royal_indigo_swatch,
            surfaceOverlayRes = R.style.ThemeOverlay_UFM_RoyalIndigo,
            accentOverlayRes = R.style.ThemeOverlay_UFM_RoyalIndigo_Colors,
            rootBgDrawableRes = R.drawable.bg_theme_root_royal_indigo,
            rootBgColorInt = 0xFF141326.toInt()
        ),
        ThemeDefinition(
            id = THEME_CRIMSON_EMBER,
            category = ThemeCategory.DARK,
            isLight = false,
            isOled = false,
            nameRes = R.string.theme_crimson_ember,
            descRes = R.string.theme_crimson_ember_desc,
            swatchRes = R.drawable.bg_theme_crimson_ember_swatch,
            surfaceOverlayRes = R.style.ThemeOverlay_UFM_CrimsonEmber,
            accentOverlayRes = R.style.ThemeOverlay_UFM_CrimsonEmber_Colors,
            rootBgDrawableRes = R.drawable.bg_theme_root_crimson_ember,
            rootBgColorInt = 0xFF1B1214.toInt()
        ),
        ThemeDefinition(
            id = THEME_MOCHA_DUSK,
            category = ThemeCategory.DARK,
            isLight = false,
            isOled = false,
            nameRes = R.string.theme_mocha_dusk,
            descRes = R.string.theme_mocha_dusk_desc,
            swatchRes = R.drawable.bg_theme_mocha_dusk_swatch,
            surfaceOverlayRes = R.style.ThemeOverlay_UFM_MochaDusk,
            accentOverlayRes = R.style.ThemeOverlay_UFM_MochaDusk_Colors,
            rootBgDrawableRes = R.drawable.bg_theme_root_mocha_dusk,
            rootBgColorInt = 0xFF1C1613.toInt()
        ),
        // OLED / AMOLED Themes (3)
        ThemeDefinition(
            id = THEME_AMOLED,
            category = ThemeCategory.OLED,
            isLight = false,
            isOled = true,
            nameRes = R.string.theme_amoled,
            descRes = R.string.theme_amoled_desc,
            swatchRes = R.drawable.bg_theme_amoled_swatch,
            surfaceOverlayRes = R.style.ThemeOverlay_UFM_Amoled,
            accentOverlayRes = R.style.ThemeOverlay_UFM_Amoled_Colors,
            rootBgDrawableRes = 0,
            rootBgColorInt = 0xFF000000.toInt()
        ),
        ThemeDefinition(
            id = THEME_OBSIDIAN_GOLD,
            category = ThemeCategory.OLED,
            isLight = false,
            isOled = true,
            nameRes = R.string.theme_obsidian_gold,
            descRes = R.string.theme_obsidian_gold_desc,
            swatchRes = R.drawable.bg_theme_obsidian_gold_swatch,
            surfaceOverlayRes = R.style.ThemeOverlay_UFM_ObsidianGold,
            accentOverlayRes = R.style.ThemeOverlay_UFM_ObsidianGold_Colors,
            rootBgDrawableRes = 0,
            rootBgColorInt = 0xFF000000.toInt()
        ),
        ThemeDefinition(
            id = THEME_CYBER_MINT,
            category = ThemeCategory.OLED,
            isLight = false,
            isOled = true,
            nameRes = R.string.theme_cyber_mint,
            descRes = R.string.theme_cyber_mint_desc,
            swatchRes = R.drawable.bg_theme_cyber_mint_swatch,
            surfaceOverlayRes = R.style.ThemeOverlay_UFM_CyberMint,
            accentOverlayRes = R.style.ThemeOverlay_UFM_CyberMint_Colors,
            rootBgDrawableRes = 0,
            rootBgColorInt = 0xFF000000.toInt()
        )
    )

    private val THEME_MAP: Map<Int, ThemeDefinition> = ALL_THEMES.associateBy { it.id }

    // ── Public API ──────────────────────────────────────────────────────────

    /**
     * Normalize an arbitrary integer theme ID to a valid supported theme ID.
     * Unknown or out-of-range values fall back safely to [THEME_DARK].
     */
    fun normalizeTheme(mode: Int): Int = if (THEME_MAP.containsKey(mode)) mode else THEME_DARK

    fun getDefinition(mode: Int): ThemeDefinition =
        THEME_MAP[normalizeTheme(mode)] ?: THEME_MAP.getValue(THEME_DARK)

    fun getThemeName(context: Context, mode: Int): String =
        context.getString(getDefinition(mode).nameRes)

    fun getNightMode(mode: Int): Int {
        val def = getDefinition(mode)
        return when (def.category) {
            ThemeCategory.SYSTEM -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
            ThemeCategory.LIGHT  -> AppCompatDelegate.MODE_NIGHT_NO
            ThemeCategory.DARK,
            ThemeCategory.OLED   -> AppCompatDelegate.MODE_NIGHT_YES
        }
    }

    fun isOledId(mode: Int): Boolean = getDefinition(mode).isOled

    fun isOled(context: Context, mode: Int = getSavedTheme(context)): Boolean {
        val normalized = normalizeTheme(mode)
        if (DeviceUtils.isTvDevice(context)) {
            return normalized == THEME_AMOLED
        }
        return isOledId(normalized)
    }

    fun isLightTheme(context: Context, mode: Int = getSavedTheme(context)): Boolean {
        val def = getDefinition(mode)
        return when (def.category) {
            ThemeCategory.LIGHT  -> true
            ThemeCategory.SYSTEM -> {
                val nightMask = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
                nightMask != Configuration.UI_MODE_NIGHT_YES
            }
            ThemeCategory.DARK,
            ThemeCategory.OLED   -> false
        }
    }

    fun getRootBackgroundColor(context: Context, mode: Int = getSavedTheme(context)): Int {
        val def = getDefinition(mode)
        if (DeviceUtils.isTvDevice(context)) {
            return if (def.id == THEME_AMOLED) Color.BLACK else ContextCompat.getColor(context, R.color.tv_bg_gradient_end)
        }
        return if (def.isOled) {
            Color.BLACK
        } else if (def.rootBgColorInt != 0) {
            def.rootBgColorInt
        } else {
            ContextCompat.getColor(context, R.color.tv_bg_gradient_end)
        }
    }

    /**
     * Apply night-mode flag and theme overlays. Call this before [Activity.super.onCreate].
     */
    fun applyTheme(context: Context) {
        val mode = getSavedTheme(context)
        val isTv = DeviceUtils.isTvDevice(context)
        applyMode(mode)

        // TV keeps the frozen pre-redesign Material 3 theme and existing 4-theme behavior.
        if (context is Activity && isTv) {
            context.setTheme(R.style.Theme_UltimateFileManager_Tv)
        }

        if (context is Activity) {
            val isMaterialYouActive = MaterialYouPrefs.isEnabled(context) &&
                !isTv &&
                !ColorblindPrefs.isEnabled(context) &&
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

            if (isTv) {
                if (mode == THEME_AMOLED) {
                    context.theme.applyStyle(R.style.ThemeOverlay_UFM_Amoled, /* force = */ true)
                    context.theme.applyStyle(R.style.ThemeOverlay_UFM_Amoled_Colors, /* force = */ true)
                }
            } else {
                val def = getDefinition(mode)
                if (def.surfaceOverlayRes != 0) {
                    context.theme.applyStyle(def.surfaceOverlayRes, /* force = */ true)
                }
                if (def.accentOverlayRes != 0 && !isMaterialYouActive) {
                    context.theme.applyStyle(def.accentOverlayRes, /* force = */ true)
                }
            }
        }

        // Custom default icon color accent seeding (Mobile, Material You off, Colorblind off, API 31+).
        // DefaultIconColorManager.getCustomColor() returns null for the 11 new theme IDs (4..14).
        if (context is Activity &&
            !isTv &&
            !MaterialYouPrefs.isEnabled(context) &&
            !ColorblindPrefs.isEnabled(context) &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
        ) {
            val customColor = DefaultIconColorManager.getCustomColor(context, mode)
            if (customColor != null) {
                try {
                    val bitmap = android.graphics.Bitmap.createBitmap(1, 1, android.graphics.Bitmap.Config.ARGB_8888)
                    try {
                        bitmap.setPixel(0, 0, customColor)
                        val options = com.google.android.material.color.DynamicColorsOptions.Builder()
                            .setContentBasedSource(bitmap)
                            .build()
                        com.google.android.material.color.DynamicColors.applyToActivityIfAvailable(
                            context, options
                        )
                    } finally {
                        bitmap.recycle()
                    }
                } catch (_: Exception) { }
            }
        }

        // Colorblind Accessibility Mode — ALWAYS applied last with force = true.
        if (context is Activity && ColorblindPrefs.isEnabled(context)) {
            val overlay = colorblindOverlay(context)
            if (overlay != 0) {
                context.theme.applyStyle(overlay, /* force = */ true)
            }
        }
    }

    /**
     * Resolve the `ThemeOverlay.UFM.Colorblind.<Type>.<Strength>` style for the
     * saved settings, or `0` when the mode is Off.
     */
    private fun colorblindOverlay(context: Context): Int {
        val strength = when (ColorblindPrefs.getStrength(context)) {
            ColorblindPrefs.STRENGTH_LOW  -> 0
            ColorblindPrefs.STRENGTH_HIGH -> 2
            else                          -> 1   // STRENGTH_MEDIUM, the default
        }
        return when (ColorblindPrefs.getType(context)) {
            ColorblindPrefs.TYPE_RED_GREEN     -> RED_GREEN_OVERLAYS[strength]
            ColorblindPrefs.TYPE_BLUE_YELLOW   -> BLUE_YELLOW_OVERLAYS[strength]
            ColorblindPrefs.TYPE_HIGH_CONTRAST -> HIGH_CONTRAST_OVERLAYS[strength]
            else                               -> 0
        }
    }

    private val RED_GREEN_OVERLAYS = intArrayOf(
        R.style.ThemeOverlay_UFM_Colorblind_RedGreen_Low,
        R.style.ThemeOverlay_UFM_Colorblind_RedGreen_Medium,
        R.style.ThemeOverlay_UFM_Colorblind_RedGreen_High,
    )

    private val BLUE_YELLOW_OVERLAYS = intArrayOf(
        R.style.ThemeOverlay_UFM_Colorblind_BlueYellow_Low,
        R.style.ThemeOverlay_UFM_Colorblind_BlueYellow_Medium,
        R.style.ThemeOverlay_UFM_Colorblind_BlueYellow_High,
    )

    private val HIGH_CONTRAST_OVERLAYS = intArrayOf(
        R.style.ThemeOverlay_UFM_Colorblind_HighContrast_Low,
        R.style.ThemeOverlay_UFM_Colorblind_HighContrast_Medium,
        R.style.ThemeOverlay_UFM_Colorblind_HighContrast_High,
    )

    /**
     * Apply the active theme's root background to [rootView]:
     * - OLED themes (`AMOLED Black`, `Obsidian Gold`, `Cyber Mint`): pure solid `#FF000000`.
     * - New non-OLED Mobile themes: subtle vertical gradient drawable matching the palette.
     * - Default Light/Dark/System (and TV non-AMOLED): leaves the layout XML background intact.
     */
    fun applyThemeBackground(context: Context, rootView: View) {
        val mode = getSavedTheme(context)
        if (DeviceUtils.isTvDevice(context)) {
            if (mode == THEME_AMOLED) {
                rootView.setBackgroundColor(Color.BLACK)
            }
            return
        }
        val def = getDefinition(mode)
        when {
            def.isOled -> rootView.setBackgroundColor(Color.BLACK)
            def.rootBgDrawableRes != 0 -> rootView.setBackgroundResource(def.rootBgDrawableRes)
        }
    }

    /**
     * Legacy helper delegating to [applyThemeBackground].
     */
    fun applyAmoledBackground(context: Context, rootView: View) {
        applyThemeBackground(context, rootView)
    }

    /**
     * Normalize theme IDs for the given device class. Android TV only supports
     * the original 4 theme IDs (0..3), clamping any mobile-only IDs (4..14) to [THEME_DARK].
     */
    fun normalizeThemeForDevice(mode: Int, isTv: Boolean): Int {
        val normalized = normalizeTheme(mode)
        return if (isTv && normalized !in THEME_LIGHT..THEME_AMOLED) THEME_DARK else normalized
    }

    fun saveAndApply(context: Context, theme: Int) {
        val normalized = normalizeThemeForDevice(theme, DeviceUtils.isTvDevice(context))
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putInt(KEY_THEME, normalized)
            .apply()
        applyMode(normalized)
    }

    fun getSavedTheme(context: Context): Int {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getInt(KEY_THEME, THEME_DARK)
        return normalizeThemeForDevice(raw, DeviceUtils.isTvDevice(context))
    }

    fun isAmoled(context: Context): Boolean = isOled(context)

    // ── Internal ────────────────────────────────────────────────────────────

    private fun applyMode(mode: Int) {
        AppCompatDelegate.setDefaultNightMode(getNightMode(mode))
    }
}
