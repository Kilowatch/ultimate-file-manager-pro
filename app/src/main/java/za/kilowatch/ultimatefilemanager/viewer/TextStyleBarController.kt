package za.kilowatch.ultimatefilemanager.viewer

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.widget.LinearLayout
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.button.MaterialButton
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.settings.ColorblindPalette
import za.kilowatch.ultimatefilemanager.util.DeviceUtils

/**
 * Binds `layout_text_style_bar.xml` / `layout_text_style_bar_tv.xml` to the active
 * [DrawingOverlayView] in both [ImageViewerActivity] and [SlideShowActivity].
 */
class TextStyleBarController(
    private val activity: AppCompatActivity,
    private val rootBar: View,
    private val getActiveOverlay: () -> DrawingOverlayView?
) {
    private val isTv = DeviceUtils.isTvDevice(activity)

    private var activeColor: Int = Color.WHITE
    private var activeFont: TextFontFamily = TextFontFamily.SANS
    private var activeBold: Boolean = false
    private var activeItalic: Boolean = false
    private var activeFontSizeFraction: Float = 0.08f

    private val btnAdd: MaterialButton? = rootBar.findViewById(R.id.btnTextAdd)
    private val btnEdit: MaterialButton? = rootBar.findViewById(R.id.btnTextEdit)
    private val btnDelete: MaterialButton? = rootBar.findViewById(R.id.btnTextDelete)
    private val btnBold: MaterialButton? = rootBar.findViewById(R.id.btnTextBold)
    private val btnItalic: MaterialButton? = rootBar.findViewById(R.id.btnTextItalic)
    private val btnFontCycle: MaterialButton? = rootBar.findViewById(R.id.btnTextFontCycle)
    private val btnSizeDec: MaterialButton? = rootBar.findViewById(R.id.btnTextSizeDec)
    private val btnSizeInc: MaterialButton? = rootBar.findViewById(R.id.btnTextSizeInc)
    private val btnRotateLeft: MaterialButton? = rootBar.findViewById(R.id.btnTextRotateLeft)
    private val btnRotateRight: MaterialButton? = rootBar.findViewById(R.id.btnTextRotateRight)
    private val swatchContainer: LinearLayout? = rootBar.findViewById(R.id.layoutTextColorSwatches)

    private data class SwatchHolder(val color: Int, val view: View, val drawable: GradientDrawable)
    private val swatchHolders = mutableListOf<SwatchHolder>()

    init {
        buildColorSwatches()
        wireButtons()
        refreshToggleVisuals()
    }

    fun show() {
        rootBar.visibility = View.VISIBLE
        syncFromOverlay(getActiveOverlay()?.getSelectedText())
        if (isTv) {
            btnAdd?.requestFocus()
        }
    }

    fun hide() {
        rootBar.visibility = View.GONE
    }

    fun bindOverlayCallbacks(overlay: DrawingOverlayView) {
        overlay.onRequestAddText = { nx, ny ->
            TextAnnotationDialog.show(activity, initialText = "", isEdit = false) { entered ->
                overlay.addTextAnnotation(
                    text = entered,
                    normX = nx,
                    normY = ny,
                    color = activeColor,
                    fontSizeFraction = activeFontSizeFraction,
                    fontFamily = activeFont,
                    isBold = activeBold,
                    isItalic = activeItalic
                )
            }
        }
        overlay.onRequestEditText = { item ->
            TextAnnotationDialog.show(activity, initialText = item.text, isEdit = true) { entered ->
                overlay.updateSelectedText { it.copy(text = entered) }
            }
        }
        overlay.onTextSelectionChanged = { selected ->
            syncFromOverlay(selected)
        }
    }

    private fun syncFromOverlay(selected: TextAnnotation?) {
        if (selected != null) {
            activeColor = selected.color
            activeFont = selected.fontFamily
            activeBold = selected.isBold
            activeItalic = selected.isItalic
            activeFontSizeFraction = selected.fontSizeFraction
        }
        val hasSel = selected != null
        // On TV, move focus safely to btnAdd BEFORE disabling focused btnEdit/btnDelete
        if (isTv && !hasSel && (btnEdit?.hasFocus() == true || btnDelete?.hasFocus() == true)) {
            btnAdd?.requestFocus()
        }
        btnEdit?.isEnabled = hasSel
        btnDelete?.isEnabled = hasSel
        btnEdit?.alpha = if (hasSel) 1f else 0.45f
        btnDelete?.alpha = if (hasSel) 1f else 0.45f
        refreshToggleVisuals()
    }

    private fun wireButtons() {
        btnAdd?.setOnClickListener {
            val overlay = getActiveOverlay() ?: return@setOnClickListener
            TextAnnotationDialog.show(activity, initialText = "", isEdit = false) { entered ->
                overlay.addTextAnnotation(
                    text = entered,
                    normX = 0.5f,
                    normY = 0.5f,
                    color = activeColor,
                    fontSizeFraction = activeFontSizeFraction,
                    fontFamily = activeFont,
                    isBold = activeBold,
                    isItalic = activeItalic
                )
            }
        }
        btnEdit?.setOnClickListener {
            val overlay = getActiveOverlay() ?: return@setOnClickListener
            val sel = overlay.getSelectedText() ?: return@setOnClickListener
            TextAnnotationDialog.show(activity, initialText = sel.text, isEdit = true) { entered ->
                overlay.updateSelectedText { it.copy(text = entered) }
            }
        }
        btnDelete?.setOnClickListener {
            getActiveOverlay()?.deleteSelectedText()
        }
        btnBold?.setOnClickListener {
            activeBold = !activeBold
            getActiveOverlay()?.updateSelectedText { it.copy(isBold = activeBold) }
            refreshToggleVisuals()
        }
        btnItalic?.setOnClickListener {
            activeItalic = !activeItalic
            getActiveOverlay()?.updateSelectedText { it.copy(isItalic = activeItalic) }
            refreshToggleVisuals()
        }
        btnFontCycle?.setOnClickListener {
            val values = TextFontFamily.entries
            activeFont = values[(activeFont.ordinal + 1) % values.size]
            getActiveOverlay()?.updateSelectedText { it.copy(fontFamily = activeFont) }
            refreshToggleVisuals()
        }
        btnSizeDec?.setOnClickListener {
            activeFontSizeFraction = TextAnnotationMath.clampFontSizeFraction(activeFontSizeFraction - 0.015f)
            getActiveOverlay()?.resizeSelectedText(-0.015f)
        }
        btnSizeInc?.setOnClickListener {
            activeFontSizeFraction = TextAnnotationMath.clampFontSizeFraction(activeFontSizeFraction + 0.015f)
            getActiveOverlay()?.resizeSelectedText(0.015f)
        }
        btnRotateLeft?.setOnClickListener {
            getActiveOverlay()?.rotateSelectedText(-15f)
        }
        btnRotateRight?.setOnClickListener {
            getActiveOverlay()?.rotateSelectedText(15f)
        }

        // TV D-pad nudge controls
        rootBar.findViewById<View>(R.id.btnTextNudgeLeft)?.setOnClickListener {
            getActiveOverlay()?.nudgeSelectedText(-0.04f, 0f)
        }
        rootBar.findViewById<View>(R.id.btnTextNudgeRight)?.setOnClickListener {
            getActiveOverlay()?.nudgeSelectedText(0.04f, 0f)
        }
        rootBar.findViewById<View>(R.id.btnTextNudgeUp)?.setOnClickListener {
            getActiveOverlay()?.nudgeSelectedText(0f, -0.04f)
        }
        rootBar.findViewById<View>(R.id.btnTextNudgeDown)?.setOnClickListener {
            getActiveOverlay()?.nudgeSelectedText(0f, 0.04f)
        }
    }

    private fun buildColorSwatches() {
        val container = swatchContainer ?: return
        container.removeAllViews()
        swatchHolders.clear()
        val density = activity.resources.displayMetrics.density
        val sizePx = ((if (isTv) 36 else 32) * density).toInt()
        val marginPx = (8 * density).toInt()

        TextAnnotationRenderer.PRESET_COLORS.forEachIndexed { idx, color ->
            val drawable = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(color)
            }
            val swatch = View(activity).apply {
                layoutParams = LinearLayout.LayoutParams(sizePx, sizePx).apply {
                    marginEnd = marginPx
                }
                background = drawable
                contentDescription = activity.getString(R.string.text_annot_color_swatch, idx + 1)
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    activeColor = color
                    getActiveOverlay()?.updateSelectedText { it.copy(color = color) }
                    refreshToggleVisuals()
                }
                setOnFocusChangeListener { _, _ -> updateSwatchStrokes() }
            }
            container.addView(swatch)
            swatchHolders.add(SwatchHolder(color, swatch, drawable))
        }
    }

    private fun refreshToggleVisuals() {
        val density = activity.resources.displayMetrics.density
        val accent = ColorblindPalette.focusAccent(activity)

        btnFontCycle?.setText(
            when (activeFont) {
                TextFontFamily.SANS -> R.string.text_annot_font_sans
                TextFontFamily.SERIF -> R.string.text_annot_font_serif
                TextFontFamily.MONOSPACE -> R.string.text_annot_font_mono
                TextFontFamily.CONDENSED -> R.string.text_annot_font_condensed
                TextFontFamily.CURSIVE -> R.string.text_annot_font_cursive
            }
        )

        btnBold?.isChecked = activeBold
        btnItalic?.isChecked = activeItalic
        if (isTv) {
            btnBold?.isSelected = activeBold
            btnItalic?.isSelected = activeItalic
        } else {
            btnBold?.strokeColor = ColorStateList.valueOf(if (activeBold) accent else 0x55FFFFFF)
            btnBold?.strokeWidth = ((if (activeBold) 2 else 1) * density).toInt()
            btnItalic?.strokeColor = ColorStateList.valueOf(if (activeItalic) accent else 0x55FFFFFF)
            btnItalic?.strokeWidth = ((if (activeItalic) 2 else 1) * density).toInt()
        }

        updateSwatchStrokes()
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
            val strokeWidthPx = when {
                isTv && isFocused -> (3 * density).toInt()
                isSelected -> (3 * density).toInt()
                else -> (1 * density).toInt()
            }
            holder.drawable.setStroke(strokeWidthPx, strokeColor)
        }
    }
}
