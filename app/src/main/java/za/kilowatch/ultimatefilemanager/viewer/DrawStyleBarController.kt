package za.kilowatch.ultimatefilemanager.viewer

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.View
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.button.MaterialButton
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.settings.ColorblindPalette
import za.kilowatch.ultimatefilemanager.util.DeviceUtils

/**
 * Binds `layout_draw_style_bar.xml` / `layout_draw_style_bar_tv.xml` to the active
 * [DrawingOverlayView] for compact brush color and thickness selection in Draw mode.
 */
class DrawStyleBarController(
    private val activity: AppCompatActivity,
    private val rootBar: View,
    private val getActiveOverlay: () -> DrawingOverlayView?
) {
    private val isTv = DeviceUtils.isTvDevice(activity)

    private val btnThin: MaterialButton? = rootBar.findViewById(R.id.btnDrawThin)
    private val btnMedium: MaterialButton? = rootBar.findViewById(R.id.btnDrawMedium)
    private val btnThick: MaterialButton? = rootBar.findViewById(R.id.btnDrawThick)

    private val palette = intArrayOf(
        Color.RED,
        Color.YELLOW,
        Color.parseColor("#22C55E"),
        Color.parseColor("#3B82F6"),
        Color.WHITE,
        Color.BLACK
    )
    private val swatchIds = intArrayOf(
        R.id.swatchDraw0,
        R.id.swatchDraw1,
        R.id.swatchDraw2,
        R.id.swatchDraw3,
        R.id.swatchDraw4,
        R.id.swatchDraw5
    )

    private data class SwatchHolder(val color: Int, val view: View, val drawable: GradientDrawable)
    private val swatchHolders = mutableListOf<SwatchHolder>()

    private var activeColor: Int = Color.RED
    private var activeThicknessFraction: Float = THICKNESS_MEDIUM

    init {
        setupSwatches()
        setupThicknessButtons()
        refreshVisuals()
    }

    fun show() {
        val overlay = getActiveOverlay()
        if (overlay != null) {
            activeColor = overlay.getDrawColor()
            activeThicknessFraction = overlay.getStrokeWidthFraction()
        }
        rootBar.visibility = View.VISIBLE
        refreshVisuals()
    }

    fun hide() {
        rootBar.visibility = View.GONE
    }

    private fun setupSwatches() {
        for (i in swatchIds.indices) {
            val view = rootBar.findViewById<View>(swatchIds[i]) ?: continue
            val color = palette[i]
            val drawable = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(color)
            }
            view.background = drawable
            view.contentDescription = activity.getString(R.string.draw_color_swatch, i + 1)
            view.setOnClickListener {
                activeColor = color
                getActiveOverlay()?.setDrawColor(color)
                refreshVisuals()
            }
            view.setOnFocusChangeListener { _, _ -> updateSwatchStrokes() }
            swatchHolders.add(SwatchHolder(color, view, drawable))
        }
    }

    private fun setupThicknessButtons() {
        btnThin?.setOnClickListener { applyThickness(THICKNESS_THIN) }
        btnMedium?.setOnClickListener { applyThickness(THICKNESS_MEDIUM) }
        btnThick?.setOnClickListener { applyThickness(THICKNESS_THICK) }
    }

    private fun applyThickness(fraction: Float) {
        activeThicknessFraction = fraction
        getActiveOverlay()?.setStrokeWidthFraction(fraction)
        refreshVisuals()
    }

    private fun refreshVisuals() {
        val density = activity.resources.displayMetrics.density
        val accent = ColorblindPalette.focusAccent(activity)

        val isThin = kotlin.math.abs(activeThicknessFraction - THICKNESS_THIN) < 0.002f
        val isMed = kotlin.math.abs(activeThicknessFraction - THICKNESS_MEDIUM) < 0.003f
        val isThick = !isThin && !isMed

        updateThicknessButton(btnThin, isThin, accent, density)
        updateThicknessButton(btnMedium, isMed, accent, density)
        updateThicknessButton(btnThick, isThick, accent, density)
        updateSwatchStrokes()
    }

    private fun updateThicknessButton(
        btn: MaterialButton?,
        selected: Boolean,
        accent: Int,
        density: Float
    ) {
        btn ?: return
        btn.isChecked = selected
        if (isTv) {
            btn.isSelected = selected
        } else {
            btn.strokeColor = ColorStateList.valueOf(if (selected) accent else 0x55FFFFFF)
            btn.strokeWidth = ((if (selected) 2 else 1) * density).toInt()
        }
    }

    private fun updateSwatchStrokes() {
        val density = activity.resources.displayMetrics.density
        val accent = ColorblindPalette.focusAccent(activity)
        val focusFill = ColorblindPalette.focusFill(activity)

        for (holder in swatchHolders) {
            val isSelected = holder.color == activeColor
            val isFocused = holder.view.hasFocus()
            val strokeColor = when {
                isTv && isFocused -> focusFill
                isSelected -> accent
                else -> 0x88FFFFFF.toInt()
            }
            val strokeWidth = when {
                isTv && isFocused -> (3 * density).toInt()
                isSelected -> (2.5f * density).toInt()
                else -> (1 * density).toInt()
            }
            holder.drawable.setStroke(strokeWidth, strokeColor)
        }
    }

    companion object {
        const val THICKNESS_THIN = 0.006f
        const val THICKNESS_MEDIUM = 0.012f
        const val THICKNESS_THICK = 0.024f
    }
}
