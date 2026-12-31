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

    fun getEffectiveNightMode(context: Context, mode: Int = getSavedTheme(context)): Int {
        if (!DeviceUtils.isTvDevice(context)) {
            when (UiStylePrefs.getEffectiveStyle(context)) {
                UiStylePreset.GLASSMORPHISM   -> return AppCompatDelegate.MODE_NIGHT_YES
                UiStylePreset.MATERIAL_DESIGN -> return AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
                UiStylePreset.DEFAULT         -> Unit
            }
        }
        return getNightMode(mode)
    }

    fun applyEffectiveMode(context: Context) {
        AppCompatDelegate.setDefaultNightMode(getEffectiveNightMode(context))
    }

    /**
     * Returns true if applying [newNightMode] will flip the Activity's current
     * resolved light/dark polarity (meaning `AppCompatDelegate.setDefaultNightMode`
     * will already schedule Activity recreation automatically).
     */
    fun willNightPolarityChange(context: Context, newNightMode: Int): Boolean {
        val currentIsNight = (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        val targetIsNight = when (newNightMode) {
            AppCompatDelegate.MODE_NIGHT_YES -> true
            AppCompatDelegate.MODE_NIGHT_NO -> false
            else -> {
                val sysNight = (context.applicationContext.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                    Configuration.UI_MODE_NIGHT_YES
                sysNight
            }
        }
        return currentIsNight != targetIsNight
    }

    fun isOledId(mode: Int): Boolean = getDefinition(mode).isOled

    fun isOled(context: Context, mode: Int = getSavedTheme(context)): Boolean {
        val normalized = normalizeTheme(mode)
        if (DeviceUtils.isTvDevice(context)) {
            return normalized == THEME_AMOLED
        }
        if (UiStylePrefs.isPresetOverridingPalette(context)) return false
        return isOledId(normalized)
    }

    fun isLightTheme(context: Context, mode: Int = getSavedTheme(context)): Boolean {
        if (!DeviceUtils.isTvDevice(context)) {
            when (UiStylePrefs.getEffectiveStyle(context)) {
                UiStylePreset.GLASSMORPHISM -> return false
                UiStylePreset.MATERIAL_DESIGN -> {
                    val nightMask = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
                    return nightMask != Configuration.UI_MODE_NIGHT_YES
                }
                UiStylePreset.DEFAULT -> Unit
            }
        }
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
        when (UiStylePrefs.getEffectiveStyle(context)) {
            UiStylePreset.GLASSMORPHISM -> return ContextCompat.getColor(context, R.color.ui_style_glass_bg)
            UiStylePreset.MATERIAL_DESIGN -> return ContextCompat.getColor(context, R.color.ui_style_material_bg)
            UiStylePreset.DEFAULT -> Unit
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
        val uiStyle = if (isTv) UiStylePreset.DEFAULT else UiStylePrefs.getEffectiveStyle(context)
        applyEffectiveMode(context)

        // TV keeps the frozen pre-redesign Material 3 theme and existing 4-theme behavior.
        if (context is Activity && isTv) {
            context.setTheme(R.style.Theme_UltimateFileManager_Tv)
        }

        if (context is Activity) {
            val isMaterialYouActive = MaterialYouPrefs.isEnabled(context) &&
                !isTv &&
                uiStyle == UiStylePreset.DEFAULT &&
                !ColorblindPrefs.isEnabled(context) &&
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

            if (isTv) {
                if (mode == THEME_AMOLED) {
                    context.theme.applyStyle(R.style.ThemeOverlay_UFM_Amoled, /* force = */ true)
                    context.theme.applyStyle(R.style.ThemeOverlay_UFM_Amoled_Colors, /* force = */ true)
                }
            } else {
                when (uiStyle) {
                    UiStylePreset.GLASSMORPHISM -> {
                        context.theme.applyStyle(R.style.ThemeOverlay_UFM_UiStyle_Glassmorphism, /* force = */ true)
                    }
                    UiStylePreset.MATERIAL_DESIGN -> {
                        context.theme.applyStyle(R.style.ThemeOverlay_UFM_UiStyle_MaterialDesign, /* force = */ true)
                    }
                    UiStylePreset.DEFAULT -> {
                        val def = getDefinition(mode)
                        if (def.surfaceOverlayRes != 0) {
                            context.theme.applyStyle(def.surfaceOverlayRes, /* force = */ true)
                        }
                        if (def.accentOverlayRes != 0 && !isMaterialYouActive) {
                            context.theme.applyStyle(def.accentOverlayRes, /* force = */ true)
                        }
                    }
                }
            }
        }

        // Custom default icon color accent seeding (Mobile, Default UI style, Material You off, Colorblind off, API 31+).
        // DefaultIconColorManager.getCustomColor() returns null for the 11 new theme IDs (4..14).
        if (context is Activity &&
            !isTv &&
            uiStyle == UiStylePreset.DEFAULT &&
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
    fun applyThemeBackground(
        context: Context,
        rootView: View,
        allowGlobalCanvasWallpaper: Boolean = true,
        forceHomeCanvasWallpaper: Boolean = false
    ) {
        val mode = getSavedTheme(context)
        if (DeviceUtils.isTvDevice(context)) {
            if (mode == THEME_AMOLED) {
                rootView.setBackgroundColor(Color.BLACK)
            }
            return
        }
        val uiStyle = UiStylePrefs.getEffectiveStyle(context)
        // Material Design suppresses global Custom Canvas wallpaper for clean opaque M3 surfaces
        if (uiStyle == UiStylePreset.MATERIAL_DESIGN) {
            rootView.setBackgroundColor(ContextCompat.getColor(context, R.color.ui_style_material_bg))
            return
        }
        // Apply Custom Canvas wallpaper on Home always (when selected), or on all screens when applyGlobally is ON
        if (allowGlobalCanvasWallpaper) {
            try {
                val wp = za.kilowatch.ultimatefilemanager.canvas.CustomCanvasRepository
                    .loadOrCreateDefault(context).wallpaper
                if ((forceHomeCanvasWallpaper || wp.applyGlobally) &&
                    wp.source != za.kilowatch.ultimatefilemanager.canvas.WallpaperSource.THEME_DEFAULT
                ) {
                    if (applyGlobalWallpaperDrawable(context, rootView, wp)) return
                }
            } catch (_: Exception) {
                // Fall back to standard theme background cleanly
            }
        }
        if (uiStyle == UiStylePreset.GLASSMORPHISM) {
            rootView.setBackgroundResource(R.drawable.bg_ui_style_glassmorphism)
            return
        }
        val def = getDefinition(mode)
        when {
            def.isOled -> rootView.setBackgroundColor(Color.BLACK)
            def.rootBgDrawableRes != 0 -> rootView.setBackgroundResource(def.rootBgDrawableRes)
        }
    }

    private fun applyGlobalWallpaperDrawable(
        context: Context,
        rootView: View,
        wp: za.kilowatch.ultimatefilemanager.canvas.CanvasWallpaperConfig
    ): Boolean {
        val baseDrawable: android.graphics.drawable.Drawable? = when (wp.source) {
            za.kilowatch.ultimatefilemanager.canvas.WallpaperSource.BUILTIN -> {
                val entry = za.kilowatch.ultimatefilemanager.canvas.BuiltinWallpapers.findById(wp.builtinId)
                    ?: za.kilowatch.ultimatefilemanager.canvas.BuiltinWallpapers.ALPINE_MIST
                androidx.core.content.ContextCompat.getDrawable(context, entry.drawableRes)
            }
            za.kilowatch.ultimatefilemanager.canvas.WallpaperSource.SOLID_OR_GRADIENT -> {
                val s = wp.gradientStartInt
                val e = wp.gradientEndInt
                if (s != null && e != null) {
                    android.graphics.drawable.GradientDrawable(
                        android.graphics.drawable.GradientDrawable.Orientation.TL_BR,
                        intArrayOf(s, e)
                    )
                } else {
                    android.graphics.drawable.ColorDrawable(wp.solidColorInt ?: Color.BLACK)
                }
            }
            za.kilowatch.ultimatefilemanager.canvas.WallpaperSource.GALLERY_IMAGE -> {
                val file = za.kilowatch.ultimatefilemanager.canvas.CustomCanvasRepository
                    .getAssetFile(context, wp.assetFileName)
                file?.let { android.graphics.drawable.BitmapDrawable(context.resources, android.graphics.BitmapFactory.decodeFile(it.absolutePath)) }
            }
            za.kilowatch.ultimatefilemanager.canvas.WallpaperSource.SYSTEM_WALLPAPER -> {
                try {
                    val wm = android.app.WallpaperManager.getInstance(context)
                    wm.drawable ?: wm.peekDrawable()
                } catch (_: Exception) {
                    null
                }
            }
            za.kilowatch.ultimatefilemanager.canvas.WallpaperSource.THEME_DEFAULT -> null
        }
        baseDrawable ?: return false

        val isDark = za.kilowatch.ultimatefilemanager.canvas.WallpaperContrastHelper.isWallpaperDark(context, wp)
        val userDimAlpha = ((wp.dimPercent.coerceIn(0, 90) / 100f) * 255).toInt()
        val isHome = context is za.kilowatch.ultimatefilemanager.storage.StorageBrowserActivity

        // Stronger readability veil on secondary Activities (FileBrowser, Network, Gallery, Analyzer, etc.)
        val scrimColor = if (isDark) {
            val minAlpha = if (isHome) 48 else 132 // >= ~52% dark veil on secondary screens
            Color.argb(maxOf(userDimAlpha, minAlpha), 0, 0, 0)
        } else {
            val minAlpha = if (isHome) 48 else 148 // >= ~58% light veil on secondary screens
            Color.argb(maxOf(userDimAlpha, minAlpha), 255, 255, 255)
        }

        rootView.background = android.graphics.drawable.LayerDrawable(
            arrayOf(baseDrawable, android.graphics.drawable.ColorDrawable(scrimColor))
        )

        // Automatically adapt status bar icons, custom headers, toolbars, empty states & RecyclerView rows
        if (context is android.app.Activity && !isHome) {
            val activity = context
            val primaryInk = if (isDark) Color.WHITE else Color.parseColor("#FF111827")
            val secondaryInk = if (isDark) Color.parseColor("#FFD0D7E2") else Color.parseColor("#FF374151")
            val inkCsl = android.content.res.ColorStateList.valueOf(primaryInk)
            androidx.core.view.WindowCompat.getInsetsController(activity.window, activity.window.decorView)
                .isAppearanceLightStatusBars = !isDark

            rootView.post {
                if (!activity.isFinishing && !activity.isDestroyed) {
                    applyAdaptiveActivityInk(
                        rootView,
                        isDark,
                        primaryInk,
                        secondaryInk,
                        inkCsl,
                        context.resources.displayMetrics.density
                    )
                }
            }
        }
        return true
    }

    private val HEADER_VIEW_IDS: Set<Int> by lazy {
        setOf(
            za.kilowatch.ultimatefilemanager.R.id.toolbar,
            za.kilowatch.ultimatefilemanager.R.id.layoutToolbar,
            za.kilowatch.ultimatefilemanager.R.id.headerLayout,
            za.kilowatch.ultimatefilemanager.R.id.layoutHeader,
            za.kilowatch.ultimatefilemanager.R.id.toolbarContainer,
            za.kilowatch.ultimatefilemanager.R.id.layoutSectionHeader
        )
    }

    private const val TAG_ADAPTIVE_LISTENER = -0x55464D01

    private fun applyAdaptiveActivityInk(
        root: View,
        isDark: Boolean,
        primaryInk: Int,
        secondaryInk: Int,
        inkCsl: android.content.res.ColorStateList,
        density: Float
    ) {
        if (root !is android.view.ViewGroup) return
        val scrimPeak = if (isDark) Color.argb(120, 0, 0, 0) else Color.argb(140, 255, 255, 255)

        fun tintTransparentSubtree(view: View) {
            when (view) {
                is com.google.android.material.card.MaterialCardView -> {
                    // Preserve explicit solid/glass cards (e.g., mobile_glass_card) so their own contrast stays intact
                    return
                }
                is com.google.android.material.button.MaterialButton,
                is com.google.android.material.chip.Chip -> {
                    // Preserve self-styled filled/outlined buttons, FABs, and chips
                    return
                }
                is android.widget.Button -> {
                    if (view !is android.widget.CompoundButton) return
                    val alpha = Color.alpha(view.currentTextColor)
                    if (alpha > 0) {
                        val isSmall = view.textSize < 13f * density
                        view.setTextColor(if (isSmall) secondaryInk else primaryInk)
                    }
                }
                is android.widget.TextView -> {
                    val alpha = Color.alpha(view.currentTextColor)
                    if (alpha > 0) {
                        val isSmall = view.textSize < 13f * density
                        view.setTextColor(if (isSmall) secondaryInk else primaryInk)
                    }
                }
                is android.widget.ImageView -> {
                    // Only re-tint monochrome toolbar/action icons (not thumbnails/photos!)
                    val d = view.drawable
                    if (d != null && view.width in 1..(44 * density).toInt() && view.imageTintList != null) {
                        view.imageTintList = inkCsl
                    }
                }
                is android.view.ViewGroup -> {
                    for (i in 0 until view.childCount) {
                        tintTransparentSubtree(view.getChildAt(i))
                    }
                }
            }
        }

        fun attachRecyclerContrast(rv: androidx.recyclerview.widget.RecyclerView) {
            if (rv.getTag(TAG_ADAPTIVE_LISTENER) == true) return
            rv.setTag(TAG_ADAPTIVE_LISTENER, true)
            // Adapt already-attached rows immediately
            for (i in 0 until rv.childCount) {
                tintTransparentSubtree(rv.getChildAt(i))
            }
            // Adapt newly bound/recycled rows as user scrolls or navigates folders
            rv.addOnChildAttachStateChangeListener(object : androidx.recyclerview.widget.RecyclerView.OnChildAttachStateChangeListener {
                override fun onChildViewAttachedToWindow(view: View) {
                    view.post { tintTransparentSubtree(view) }
                }

                override fun onChildViewDetachedFromWindow(view: View) = Unit
            })
        }

        fun walk(group: android.view.ViewGroup, inHeader: Boolean) {
            for (i in 0 until group.childCount) {
                val child = group.getChildAt(i)
                val isHeaderContainer = child.id in HEADER_VIEW_IDS
                when {
                    child is com.google.android.material.appbar.MaterialToolbar -> {
                        child.setTitleTextColor(primaryInk)
                        child.setSubtitleTextColor(secondaryInk)
                        child.navigationIcon?.setTint(primaryInk)
                        walk(child, inHeader = true)
                    }
                    child is com.google.android.material.appbar.AppBarLayout -> {
                        child.background = android.graphics.drawable.GradientDrawable(
                            android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                            intArrayOf(scrimPeak, Color.TRANSPARENT)
                        )
                        walk(child, inHeader = true)
                    }
                    isHeaderContainer && child is android.view.ViewGroup -> {
                        child.background = android.graphics.drawable.GradientDrawable(
                            android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                            intArrayOf(scrimPeak, Color.TRANSPARENT)
                        )
                        walk(child, inHeader = true)
                    }
                    child is androidx.recyclerview.widget.RecyclerView -> {
                        attachRecyclerContrast(child)
                    }
                    child is com.google.android.material.card.MaterialCardView -> {
                        // Leave solid/glass cards untouched — they maintain their own surface contrast
                    }
                    child is android.widget.HorizontalScrollView -> {
                        // Breadcrumb bar: give it a readable frosted container + tint dynamic chips as they are added
                        if (child.id == za.kilowatch.ultimatefilemanager.R.id.layoutBreadcrumbsScroll) {
                            child.background = android.graphics.drawable.GradientDrawable().apply {
                                shape = android.graphics.drawable.GradientDrawable.RECTANGLE
                                cornerRadius = 12f * density
                                setColor(if (isDark) Color.argb(120, 0, 0, 0) else Color.argb(210, 255, 255, 255))
                                setStroke(
                                    (1f * density).toInt().coerceAtLeast(1),
                                    if (isDark) Color.argb(55, 255, 255, 255) else Color.argb(40, 0, 0, 0)
                                )
                            }
                            val inner = child.findViewById<android.view.ViewGroup?>(za.kilowatch.ultimatefilemanager.R.id.layoutBreadcrumbs)
                            if (inner != null) {
                                tintTransparentSubtree(inner)
                                inner.setOnHierarchyChangeListener(object : android.view.ViewGroup.OnHierarchyChangeListener {
                                    override fun onChildViewAdded(parent: View?, added: View?) {
                                        added?.post { tintTransparentSubtree(added) }
                                    }
                                    override fun onChildViewRemoved(parent: View?, removed: View?) = Unit
                                })
                            }
                        } else {
                            tintTransparentSubtree(child)
                        }
                    }
                    child is android.widget.TextView && child.id == za.kilowatch.ultimatefilemanager.R.id.badgeStorageType -> {
                        // Crisp high-contrast LOCAL / NETWORK / CLOUD badge pill
                        child.setTextColor(primaryInk)
                        child.background = android.graphics.drawable.GradientDrawable().apply {
                            shape = android.graphics.drawable.GradientDrawable.RECTANGLE
                            cornerRadius = 10f * density
                            setColor(if (isDark) Color.argb(115, 0, 0, 0) else Color.argb(220, 255, 255, 255))
                            setStroke(
                                (1f * density).toInt().coerceAtLeast(1),
                                if (isDark) Color.argb(85, 255, 255, 255) else Color.argb(50, 0, 0, 0)
                            )
                        }
                    }
                    child is com.google.android.material.button.MaterialButton ||
                    child is com.google.android.material.chip.Chip ||
                    (child is android.widget.Button && child !is android.widget.CompoundButton) -> {
                        // Leave self-styled buttons, FABs, and chips untouched — they manage their own contrast
                    }
                    child is android.widget.TextView -> {
                        val isSmall = child.textSize < 13f * density
                        child.setTextColor(if (inHeader || !isSmall) primaryInk else secondaryInk)
                    }
                    child is android.widget.ImageView && inHeader -> {
                        child.imageTintList = inkCsl
                        if (child.background != null) {
                            child.background = android.graphics.drawable.GradientDrawable().apply {
                                shape = android.graphics.drawable.GradientDrawable.RECTANGLE
                                cornerRadius = 12f * density
                                setColor(if (isDark) Color.argb(72, 0, 0, 0) else Color.argb(200, 255, 255, 255))
                                setStroke(
                                    (1f * density).toInt().coerceAtLeast(1),
                                    if (isDark) Color.argb(70, 255, 255, 255) else Color.argb(45, 0, 0, 0)
                                )
                            }
                        }
                    }
                    child is android.view.ViewGroup -> {
                        walk(child, inHeader = inHeader)
                    }
                }
            }
        }
        walk(root, inHeader = false)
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
        applyEffectiveMode(context)
    }

    fun getSavedTheme(context: Context): Int {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getInt(KEY_THEME, THEME_DARK)
        return normalizeThemeForDevice(raw, DeviceUtils.isTvDevice(context))
    }

    fun isAmoled(context: Context): Boolean = isOled(context)
}
