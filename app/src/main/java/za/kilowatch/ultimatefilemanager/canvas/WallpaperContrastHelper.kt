package za.kilowatch.ultimatefilemanager.canvas

import android.app.Activity
import android.app.WallpaperManager
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.core.view.WindowCompat
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.settings.ThemeHelper
import kotlin.math.roundToInt

/**
 * Computes perceived luminance of the active wallpaper (top strip, factoring in dim %)
 * and adapts mobile toolbar title, frosted icon buttons, section header, status bar icons,
 * and a soft header gradient scrim so text/controls remain crisp over any wallpaper.
 */
object WallpaperContrastHelper {

    fun isWallpaperDark(context: Context, wp: CanvasWallpaperConfig): Boolean {
        val baseLum: Double = when (wp.source) {
            WallpaperSource.THEME_DEFAULT -> {
                return !ThemeHelper.isLightTheme(context)
            }
            WallpaperSource.BUILTIN -> {
                // All 6 curated offline gradients are dark atmospheric palettes
                0.14
            }
            WallpaperSource.SOLID_OR_GRADIENT -> {
                val c = wp.gradientStartInt ?: wp.solidColorInt ?: ThemeHelper.getRootBackgroundColor(context)
                colorLuminance(c)
            }
            WallpaperSource.GALLERY_IMAGE -> {
                val file = CustomCanvasRepository.getAssetFile(context, wp.assetFileName)
                if (file != null) {
                    sampleFileTopLuminance(file.absolutePath) ?: 0.25
                } else {
                    if (ThemeHelper.isLightTheme(context)) 0.90 else 0.12
                }
            }
            WallpaperSource.SYSTEM_WALLPAPER -> {
                try {
                    val wm = WallpaperManager.getInstance(context)
                    val d = wm.drawable ?: wm.peekDrawable()
                    if (d != null) {
                        val bmp = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
                        val c = android.graphics.Canvas(bmp)
                        d.setBounds(0, 0, 16, 16)
                        d.draw(c)
                        val lum = sampleBitmapTopLuminance(bmp)
                        bmp.recycle()
                        lum
                    } else {
                        if (ThemeHelper.isLightTheme(context)) 0.90 else 0.12
                    }
                } catch (_: Exception) {
                    if (ThemeHelper.isLightTheme(context)) 0.90 else 0.12
                }
            }
        }

        // Factor in dim scrim alpha (black overlay reduces perceived luminance)
        val dimFactor = 1.0 - (wp.dimPercent.coerceIn(0, 90) / 100.0)
        val effectiveLum = baseLum * dimFactor
        return effectiveLum < 0.50
    }

    /**
     * Applies adaptive ink colors, frosted button surfaces, status bar icon polarity,
     * and a subtle vertical top scrim behind the mobile header.
     */
    fun applyAdaptiveChrome(activity: Activity, wp: CanvasWallpaperConfig) {
        val hasCustomWallpaper = wp.source != WallpaperSource.THEME_DEFAULT
        val isDark = isWallpaperDark(activity, wp)
        val density = activity.resources.displayMetrics.density

        val inkColor = if (isDark) Color.WHITE else Color.parseColor("#FF111827")
        val inkCsl = ColorStateList.valueOf(inkColor)

        // Status bar icons polarity
        val window = activity.window
        WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightStatusBars = !isDark

        // Subtle header gradient scrim only when a custom wallpaper is active
        val header = activity.findViewById<View?>(R.id.layoutHeader)
        if (header != null) {
            if (hasCustomWallpaper) {
                val scrimPeak = if (isDark) Color.argb(96, 0, 0, 0) else Color.argb(115, 255, 255, 255)
                header.background = GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    intArrayOf(scrimPeak, Color.TRANSPARENT)
                )
            } else {
                header.background = null
            }
        }

        // Toolbar title & all TextViews inside the toolbar
        val toolbar = activity.findViewById<ViewGroup?>(R.id.toolbar)
        if (toolbar != null) {
            tintHeaderTexts(toolbar, inkColor)
        }

        // Toolbar frosted icon buttons (adaptive pill fill + crisp hairline border)
        val iconButtons = listOfNotNull(
            activity.findViewById<ImageView?>(R.id.btnCanvasEdit),
            activity.findViewById<ImageView?>(R.id.btnCanvasShare),
            activity.findViewById<ImageView?>(R.id.btnManageTiles),
            activity.findViewById<ImageView?>(R.id.btnEdgeMenuLeft),
            activity.findViewById<ImageView?>(R.id.btnEdgeMenuRight)
        )
        for (btn in iconButtons) {
            btn.imageTintList = inkCsl
            if (hasCustomWallpaper) {
                btn.background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 12f * density
                    setColor(if (isDark) Color.argb(72, 0, 0, 0) else Color.argb(200, 255, 255, 255))
                    setStroke(
                        (1f * density).roundToInt().coerceAtLeast(1),
                        if (isDark) Color.argb(70, 255, 255, 255) else Color.argb(45, 0, 0, 0)
                    )
                }
            } else {
                btn.setBackgroundResource(R.drawable.bg_btn_icon_frosted)
            }
        }

        // Section header title ("Devices") on classic views
        val sectionHeader = activity.findViewById<ViewGroup?>(R.id.layoutSectionHeader)
        if (sectionHeader != null) {
            tintHeaderTexts(sectionHeader, inkColor)
        }
    }

    private fun tintHeaderTexts(group: ViewGroup, color: Int) {
        for (i in 0 until group.childCount) {
            val child = group.getChildAt(i)
            when (child) {
                is TextView -> child.setTextColor(color)
                is ViewGroup -> if (child.id != R.id.layoutToggleViewMode) {
                    tintHeaderTexts(child, color)
                }
            }
        }
    }

    private fun sampleFileTopLuminance(path: String): Double? {
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(path, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 64) {
                sample *= 2
            }
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            val bmp = BitmapFactory.decodeFile(path, opts) ?: return null
            val lum = sampleBitmapTopLuminance(bmp)
            bmp.recycle()
            lum
        } catch (_: Exception) {
            null
        }
    }

    private fun sampleBitmapTopLuminance(bmp: Bitmap): Double {
        val w = bmp.width.coerceAtLeast(1)
        val topRows = (bmp.height * 0.20f).toInt().coerceIn(1, bmp.height)
        var sum = 0.0
        var count = 0
        for (y in 0 until topRows) {
            for (x in 0 until w) {
                sum += colorLuminance(bmp.getPixel(x, y))
                count++
            }
        }
        return if (count > 0) sum / count else 0.5
    }

    private fun colorLuminance(color: Int): Double {
        val r = Color.red(color) / 255.0
        val g = Color.green(color) / 255.0
        val b = Color.blue(color) / 255.0
        return 0.299 * r + 0.587 * g + 0.114 * b
    }
}
