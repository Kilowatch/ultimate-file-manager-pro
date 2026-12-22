package za.kilowatch.ultimatefilemanager.canvas

import android.app.WallpaperManager
import android.content.Context
import android.graphics.Color
import android.graphics.RenderEffect
import android.graphics.Shader
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.util.AttributeSet
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import coil3.load
import coil3.request.crossfade
import za.kilowatch.ultimatefilemanager.settings.ThemeHelper

/**
 * Renders the 5 Custom Canvas wallpaper sources behind the bento grid, with blur and dim scrim.
 * - API 31+: hardware RenderEffect blur on the wallpaper ImageView.
 * - API 26–30: graceful tint/dim fallback with zero jank or RenderScript crashes.
 */
class CustomCanvasWallpaperLayer @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : FrameLayout(context, attrs, defStyleAttr) {

    private val imgWallpaper = ImageView(context).apply {
        scaleType = ImageView.ScaleType.CENTER_CROP
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    private val scrimView = View(context).apply {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    init {
        addView(imgWallpaper, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(scrimView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    /**
     * Applies [config]. Returns an optional fallback warning string resource if a custom or
     * system wallpaper could not be loaded and reverted to the theme default.
     */
    fun apply(config: CanvasWallpaperConfig): Int? {
        var fallbackMsgRes: Int? = null
        imgWallpaper.setImageDrawable(null)
        imgWallpaper.background = null

        when (config.source) {
            WallpaperSource.THEME_DEFAULT -> {
                ThemeHelper.applyThemeBackground(context, imgWallpaper, allowGlobalCanvasWallpaper = false)
            }
            WallpaperSource.BUILTIN -> {
                val entry = BuiltinWallpapers.findById(config.builtinId) ?: BuiltinWallpapers.ALPINE_MIST
                imgWallpaper.setImageResource(entry.drawableRes)
            }
            WallpaperSource.SOLID_OR_GRADIENT -> {
                val solid = config.solidColorInt
                val gStart = config.gradientStartInt
                val gEnd = config.gradientEndInt
                if (gStart != null && gEnd != null) {
                    imgWallpaper.background = GradientDrawable(
                        GradientDrawable.Orientation.TL_BR,
                        intArrayOf(gStart, gEnd)
                    )
                } else {
                    imgWallpaper.setBackgroundColor(solid ?: ThemeHelper.getRootBackgroundColor(context))
                }
            }
            WallpaperSource.GALLERY_IMAGE -> {
                val assetFile = CustomCanvasRepository.getAssetFile(context, config.assetFileName)
                if (assetFile != null) {
                    imgWallpaper.load(assetFile) {
                        crossfade(true)
                    }
                } else {
                    ThemeHelper.applyThemeBackground(context, imgWallpaper, allowGlobalCanvasWallpaper = false)
                    fallbackMsgRes = za.kilowatch.ultimatefilemanager.R.string.canvas_wp_fallback_notice
                }
            }
            WallpaperSource.SYSTEM_WALLPAPER -> {
                val loaded = try {
                    val wm = WallpaperManager.getInstance(context)
                    val drawable = wm.drawable ?: wm.peekDrawable()
                    if (drawable != null) {
                        imgWallpaper.setImageDrawable(drawable)
                        true
                    } else {
                        false
                    }
                } catch (_: SecurityException) {
                    false
                } catch (_: Exception) {
                    false
                }
                if (!loaded) {
                    ThemeHelper.applyThemeBackground(context, imgWallpaper, allowGlobalCanvasWallpaper = false)
                    fallbackMsgRes = za.kilowatch.ultimatefilemanager.R.string.canvas_wp_system_unavailable
                }
            }
        }

        // Apply blur (API 31+ RenderEffect)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val radiusPx = (config.blurPercent.coerceIn(0, 100) / 100f) * 32f * resources.displayMetrics.density
            if (radiusPx >= 1f) {
                imgWallpaper.setRenderEffect(
                    RenderEffect.createBlurEffect(radiusPx, radiusPx, Shader.TileMode.CLAMP)
                )
            } else {
                imgWallpaper.setRenderEffect(null)
            }
        }

        // Apply dim scrim (on API 26–30 add a slight extra veil when blur > 0 on non-theme wallpapers for legibility)
        val baseDim = config.dimPercent.coerceIn(0, 90) / 100f
        val apiFallbackBonus = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S && config.source != WallpaperSource.THEME_DEFAULT) {
            (config.blurPercent.coerceIn(0, 100) / 100f) * 0.22f
        } else {
            0f
        }
        val effectiveAlpha = (baseDim + apiFallbackBonus).coerceIn(0f, 0.90f)
        val scrimColor = Color.argb((effectiveAlpha * 255).toInt(), 0, 0, 0)
        scrimView.setBackgroundColor(scrimColor)

        return fallbackMsgRes
    }
}
