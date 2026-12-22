package za.kilowatch.ultimatefilemanager.canvas

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.LayoutInflater
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.slider.Slider
import za.kilowatch.ultimatefilemanager.R

/**
 * Clean UFMStandard bottom sheet for choosing any of the 5 wallpaper sources,
 * Blur / Dim / Tile Opacity (with Reset to Default), and Apply Across All Screens.
 * Respects edge-to-edge system bar insets so buttons are never clipped behind nav bars.
 */
object CanvasWallpaperSheet {

    const val DEFAULT_TILE_OPACITY = 80

    interface Callback {
        fun onWallpaperChanged(config: CanvasWallpaperConfig)
        fun onPickGalleryWallpaper()
    }

    private val GRADIENT_SWATCHES: List<Pair<Int, Int>> = listOf(
        Color.parseColor("#FF0F2027") to Color.parseColor("#FF2C5364"),
        Color.parseColor("#FF141E30") to Color.parseColor("#FF243B55"),
        Color.parseColor("#FF232526") to Color.parseColor("#FF414345"),
        Color.parseColor("#FF1D2B64") to Color.parseColor("#FF3A6073"),
        Color.parseColor("#FF2C1654") to Color.parseColor("#FF111827"),
        Color.parseColor("#FF0D1B1E") to Color.parseColor("#FF1F4037")
    )

    fun show(context: Context, initial: CanvasWallpaperConfig, callback: Callback) {
        val dialog = BottomSheetDialog(context, R.style.UFM_Dialog)
        val root = LayoutInflater.from(context).inflate(R.layout.sheet_canvas_wallpaper, null)
        dialog.setContentView(root)
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        dialog.setOnShowListener {
            val bottomSheet = dialog.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)
            if (bottomSheet != null) {
                BottomSheetBehavior.from(bottomSheet).apply {
                    state = BottomSheetBehavior.STATE_EXPANDED
                    skipCollapsed = true
                }
            }
        }

        // Edge-to-edge bottom navigation bar inset protection
        val content = root.findViewById<View>(R.id.wpSheetContent)
        val baseBottomPad = content.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
            val navBarBottom = insets.getInsets(WindowInsetsCompat.Type.systemBars()).bottom
            content.setPadding(content.paddingLeft, content.paddingTop, content.paddingRight, baseBottomPad + navBarBottom)
            insets
        }

        var working = initial
        val density = context.resources.displayMetrics.density

        val checkTheme = root.findViewById<View>(R.id.checkWpTheme)
        val checkBuiltin = root.findViewById<View>(R.id.checkWpBuiltin)
        val checkGallery = root.findViewById<View>(R.id.checkWpGallery)
        val checkGradient = root.findViewById<View>(R.id.checkWpGradient)
        val checkSystem = root.findViewById<View>(R.id.checkWpSystem)

        val scrollBuiltin = root.findViewById<HorizontalScrollView>(R.id.scrollBuiltinWallpapers)
        val layoutBuiltin = root.findViewById<LinearLayout>(R.id.layoutBuiltinWallpapers)
        val scrollGradients = root.findViewById<HorizontalScrollView>(R.id.scrollSolidGradients)
        val layoutGradients = root.findViewById<LinearLayout>(R.id.layoutSolidGradients)

        val sliderBlur = root.findViewById<Slider>(R.id.sliderWpBlur)
        val sliderDim = root.findViewById<Slider>(R.id.sliderWpDim)
        val sliderTileOpacity = root.findViewById<Slider>(R.id.sliderWpTileOpacity)
        val btnResetOpacity = root.findViewById<View>(R.id.btnWpResetTileOpacity)
        val switchGlobal = root.findViewById<MaterialSwitch>(R.id.switchWpApplyGlobally)

        fun syncSelection(source: WallpaperSource) {
            checkTheme.visibility = if (source == WallpaperSource.THEME_DEFAULT) View.VISIBLE else View.GONE
            checkBuiltin.visibility = if (source == WallpaperSource.BUILTIN) View.VISIBLE else View.GONE
            checkGallery.visibility = if (source == WallpaperSource.GALLERY_IMAGE) View.VISIBLE else View.GONE
            checkGradient.visibility = if (source == WallpaperSource.SOLID_OR_GRADIENT) View.VISIBLE else View.GONE
            checkSystem.visibility = if (source == WallpaperSource.SYSTEM_WALLPAPER) View.VISIBLE else View.GONE

            scrollBuiltin.visibility = if (source == WallpaperSource.BUILTIN) View.VISIBLE else View.GONE
            scrollGradients.visibility = if (source == WallpaperSource.SOLID_OR_GRADIENT) View.VISIBLE else View.GONE
        }

        // Populate built-in offline wallpapers
        val swatchW = (64 * density).toInt()
        val swatchH = (84 * density).toInt()
        val swatchMargin = (8 * density).toInt()
        for (entry in BuiltinWallpapers.ALL) {
            val view = View(context).apply {
                setBackgroundResource(entry.drawableRes)
                contentDescription = context.getString(entry.nameRes)
                alpha = if (working.source == WallpaperSource.BUILTIN && working.builtinId == entry.id) 1f else 0.72f
                layoutParams = LinearLayout.LayoutParams(swatchW, swatchH).apply {
                    marginEnd = swatchMargin
                }
                setOnClickListener {
                    working = working.copy(source = WallpaperSource.BUILTIN, builtinId = entry.id)
                    for (i in 0 until layoutBuiltin.childCount) {
                        layoutBuiltin.getChildAt(i).alpha = if (layoutBuiltin.getChildAt(i) === it) 1f else 0.72f
                    }
                }
            }
            layoutBuiltin.addView(view)
        }

        // Populate gradient swatches
        GRADIENT_SWATCHES.forEachIndexed { idx, (start, end) ->
            val view = View(context).apply {
                background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(start, end)).apply {
                    cornerRadius = 12 * density
                }
                contentDescription = "${context.getString(R.string.canvas_wp_solid_gradient)} ${idx + 1}"
                layoutParams = LinearLayout.LayoutParams(swatchW, swatchH).apply {
                    marginEnd = swatchMargin
                }
                setOnClickListener {
                    working = working.copy(
                        source = WallpaperSource.SOLID_OR_GRADIENT,
                        gradientStartInt = start,
                        gradientEndInt = end
                    )
                    for (i in 0 until layoutGradients.childCount) {
                        layoutGradients.getChildAt(i).alpha = if (layoutGradients.getChildAt(i) === it) 1f else 0.72f
                    }
                }
            }
            layoutGradients.addView(view)
        }

        syncSelection(initial.source)

        root.findViewById<View>(R.id.rowWpTheme).setOnClickListener {
            working = working.copy(source = WallpaperSource.THEME_DEFAULT)
            syncSelection(WallpaperSource.THEME_DEFAULT)
        }
        root.findViewById<View>(R.id.rowWpBuiltin).setOnClickListener {
            working = working.copy(source = WallpaperSource.BUILTIN)
            syncSelection(WallpaperSource.BUILTIN)
        }
        root.findViewById<View>(R.id.rowWpGallery).setOnClickListener {
            dialog.dismiss()
            callback.onPickGalleryWallpaper()
        }
        root.findViewById<View>(R.id.rowWpGradient).setOnClickListener {
            working = working.copy(source = WallpaperSource.SOLID_OR_GRADIENT)
            syncSelection(WallpaperSource.SOLID_OR_GRADIENT)
        }
        root.findViewById<View>(R.id.rowWpSystem).setOnClickListener {
            working = working.copy(source = WallpaperSource.SYSTEM_WALLPAPER)
            syncSelection(WallpaperSource.SYSTEM_WALLPAPER)
        }

        sliderBlur.value = ((initial.blurPercent / 5) * 5).coerceIn(0, 100).toFloat()
        sliderDim.value = ((initial.dimPercent / 5) * 5).coerceIn(0, 90).toFloat()
        sliderTileOpacity.value = ((initial.tileOpacityPercent / 5) * 5).coerceIn(10, 100).toFloat()
        switchGlobal.isChecked = initial.applyGlobally

        btnResetOpacity.setOnClickListener {
            sliderTileOpacity.value = DEFAULT_TILE_OPACITY.toFloat()
        }

        root.findViewById<View>(R.id.btnWpCancel).setOnClickListener { dialog.dismiss() }
        root.findViewById<View>(R.id.btnWpApply).setOnClickListener {
            val finalConfig = working.copy(
                blurPercent = sliderBlur.value.toInt(),
                dimPercent = sliderDim.value.toInt(),
                tileOpacityPercent = sliderTileOpacity.value.toInt(),
                applyGlobally = switchGlobal.isChecked
            ).normalized()
            dialog.dismiss()
            callback.onWallpaperChanged(finalConfig)
        }

        dialog.show()
    }
}
