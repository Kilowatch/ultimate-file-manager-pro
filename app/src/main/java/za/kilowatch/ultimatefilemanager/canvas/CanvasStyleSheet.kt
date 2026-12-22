package za.kilowatch.ultimatefilemanager.canvas

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.widget.TextView
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.ChipGroup
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.slider.Slider
import com.google.android.material.textfield.TextInputEditText
import za.kilowatch.ultimatefilemanager.R

/**
 * Dual-purpose glass bottom sheet for global Canvas style AND optional per-card style overrides
 * (including frame style Glass / Photo Cover / Polaroid, Polaroid tilt, custom label, cover pick,
 * and "Reset to Global Style").
 */
object CanvasStyleSheet {

    interface GlobalCallback {
        fun onGlobalStyleChanged(style: CanvasStyleConfig)
    }

    interface CardCallback {
        fun onCardStyleChanged(updatedCard: CanvasCard)
        fun onPickCoverImage(card: CanvasCard)
    }

    fun showGlobal(context: Context, initial: CanvasStyleConfig, callback: GlobalCallback) {
        val dialog = BottomSheetDialog(context, R.style.UFM_Dialog)
        val root = LayoutInflater.from(context).inflate(R.layout.sheet_canvas_style, null)
        dialog.setContentView(root)
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        root.findViewById<TextView>(R.id.txtStyleSheetTitle).text = context.getString(R.string.canvas_style_title)
        root.findViewById<View>(R.id.layoutPerCardControls).visibility = View.GONE
        root.findViewById<View>(R.id.btnResetGlobalStyle).visibility = View.GONE

        val sliderOpacity = root.findViewById<Slider>(R.id.sliderStyleOpacity)
        val sliderBlur = root.findViewById<Slider>(R.id.sliderStyleBlur)
        val sliderRadius = root.findViewById<Slider>(R.id.sliderStyleRadius)
        val switchBorder = root.findViewById<MaterialSwitch>(R.id.switchStyleBorder)
        val switchCenter = root.findViewById<MaterialSwitch>(R.id.switchStyleCenterContent)
        val sliderBorderOpacity = root.findViewById<Slider>(R.id.sliderBorderOpacity)
        val chipContrast = root.findViewById<ChipGroup>(R.id.chipGroupContrast)

        sliderOpacity.value = ((initial.glassOpacityPercent / 2) * 2).coerceIn(10, 100).toFloat()
        sliderBlur.value = ((initial.blurPercent / 5) * 5).coerceIn(0, 100).toFloat()
        sliderRadius.value = ((initial.cornerRadiusDp / 2) * 2).coerceIn(4, 32).toFloat()
        switchBorder.isChecked = initial.borderVisible
        switchCenter.isChecked = initial.centerContent
        sliderBorderOpacity.value = ((initial.borderOpacityPercent / 5) * 5).coerceIn(0, 100).toFloat()

        chipContrast.check(
            when (initial.contrastMode) {
                ContrastMode.AUTO -> R.id.chipContrastAuto
                ContrastMode.LIGHT_TEXT -> R.id.chipContrastLight
                ContrastMode.DARK_TEXT -> R.id.chipContrastDark
            }
        )

        root.findViewById<View>(R.id.btnStyleCancel).setOnClickListener { dialog.dismiss() }
        root.findViewById<View>(R.id.btnStyleApply).setOnClickListener {
            val contrast = when (chipContrast.checkedChipId) {
                R.id.chipContrastLight -> ContrastMode.LIGHT_TEXT
                R.id.chipContrastDark -> ContrastMode.DARK_TEXT
                else -> ContrastMode.AUTO
            }
            val updated = initial.copy(
                glassOpacityPercent = sliderOpacity.value.toInt(),
                blurPercent = sliderBlur.value.toInt(),
                cornerRadiusDp = sliderRadius.value.toInt(),
                borderVisible = switchBorder.isChecked,
                borderOpacityPercent = sliderBorderOpacity.value.toInt(),
                contrastMode = contrast,
                centerContent = switchCenter.isChecked
            ).normalized()
            dialog.dismiss()
            callback.onGlobalStyleChanged(updated)
        }

        dialog.show()
    }

    fun showForCard(
        context: Context,
        card: CanvasCard,
        globalStyle: CanvasStyleConfig,
        callback: CardCallback
    ) {
        val dialog = BottomSheetDialog(context, R.style.UFM_Dialog)
        val root = LayoutInflater.from(context).inflate(R.layout.sheet_canvas_style, null)
        dialog.setContentView(root)
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        root.findViewById<TextView>(R.id.txtStyleSheetTitle).text = context.getString(R.string.canvas_style_card_title)
        root.findViewById<View>(R.id.layoutPerCardControls).visibility = View.VISIBLE
        root.findViewById<View>(R.id.layoutContrastSection).visibility = View.GONE
        root.findViewById<View>(R.id.txtStyleBlurLabel).visibility = View.GONE
        root.findViewById<View>(R.id.sliderStyleBlur).visibility = View.GONE
        root.findViewById<View>(R.id.txtBorderOpacityLabel).visibility = View.GONE
        root.findViewById<View>(R.id.sliderBorderOpacity).visibility = View.GONE

        val edtLabel = root.findViewById<TextInputEditText>(R.id.edtCardLabel)
        val chipFrame = root.findViewById<ChipGroup>(R.id.chipGroupFrameStyle)
        val btnCover = root.findViewById<MaterialButton>(R.id.btnChooseCardCover)
        val txtTilt = root.findViewById<View>(R.id.txtPolaroidTiltLabel)
        val sliderTilt = root.findViewById<Slider>(R.id.sliderPolaroidTilt)
        val sliderOpacity = root.findViewById<Slider>(R.id.sliderStyleOpacity)
        val sliderRadius = root.findViewById<Slider>(R.id.sliderStyleRadius)
        val switchBorder = root.findViewById<MaterialSwitch>(R.id.switchStyleBorder)
        val switchCenter = root.findViewById<MaterialSwitch>(R.id.switchStyleCenterContent)
        val btnReset = root.findViewById<MaterialButton>(R.id.btnResetGlobalStyle)

        btnReset.visibility = View.VISIBLE
        edtLabel.setText(card.label)

        val ov = card.override ?: CardStyleOverride()
        val showFrameOptions = card.type == CanvasCardType.PINNED_FOLDER || card.type == CanvasCardType.IMAGE_TILE
        chipFrame.visibility = if (showFrameOptions) View.VISIBLE else View.GONE
        btnCover.visibility = if (showFrameOptions) View.VISIBLE else View.GONE

        val currentFrame = ov.frameStyle ?: if (card.type == CanvasCardType.IMAGE_TILE) {
            CanvasFrameStyle.POLAROID
        } else {
            CanvasFrameStyle.GLASS
        }
        chipFrame.check(
            when (currentFrame) {
                CanvasFrameStyle.GLASS -> R.id.chipFrameGlass
                CanvasFrameStyle.PHOTO_COVER -> R.id.chipFramePhoto
                CanvasFrameStyle.POLAROID -> R.id.chipFramePolaroid
            }
        )

        fun syncTilt(isPolaroid: Boolean) {
            val vis = if (isPolaroid && card.type == CanvasCardType.IMAGE_TILE) View.VISIBLE else View.GONE
            txtTilt.visibility = vis
            sliderTilt.visibility = vis
        }
        syncTilt(currentFrame == CanvasFrameStyle.POLAROID)
        val rawTilt = (ov.polaroidTiltDeg ?: -2f).takeIf { it.isFinite() }?.coerceIn(-6f, 6f) ?: -2f
        sliderTilt.value = (kotlin.math.round(rawTilt * 2f) / 2f).coerceIn(-6f, 6f)

        chipFrame.setOnCheckedStateChangeListener { _, checkedIds ->
            syncTilt(checkedIds.firstOrNull() == R.id.chipFramePolaroid)
        }

        val effOpacity = ((ov.opacityPercent ?: globalStyle.glassOpacityPercent) / 2) * 2
        val effRadius = ((ov.cornerRadiusDp ?: globalStyle.cornerRadiusDp) / 2) * 2
        val effBorder = ov.borderVisible ?: globalStyle.borderVisible
        val effCenter = ov.centerContent ?: globalStyle.centerContent
        sliderOpacity.value = effOpacity.coerceIn(10, 100).toFloat()
        sliderRadius.value = effRadius.coerceIn(4, 32).toFloat()
        switchBorder.isChecked = effBorder
        switchCenter.isChecked = effCenter

        btnCover.setOnClickListener {
            dialog.dismiss()
            callback.onPickCoverImage(card)
        }

        btnReset.setOnClickListener {
            dialog.dismiss()
            callback.onCardStyleChanged(card.copy(override = null))
        }

        root.findViewById<View>(R.id.btnStyleCancel).setOnClickListener { dialog.dismiss() }
        root.findViewById<View>(R.id.btnStyleApply).setOnClickListener {
            val newFrame = when (chipFrame.checkedChipId) {
                R.id.chipFramePhoto -> CanvasFrameStyle.PHOTO_COVER
                R.id.chipFramePolaroid -> CanvasFrameStyle.POLAROID
                R.id.chipFrameGlass -> CanvasFrameStyle.GLASS
                else -> ov.frameStyle
            }
            val chosenOpacity = sliderOpacity.value.toInt()
            val chosenRadius = sliderRadius.value.toInt()
            val chosenBorder = switchBorder.isChecked
            val chosenCenter = switchCenter.isChecked
            val newOverride = ov.copy(
                frameStyle = if (showFrameOptions) newFrame else ov.frameStyle,
                opacityPercent = if (chosenOpacity != effOpacity) chosenOpacity else ov.opacityPercent,
                cornerRadiusDp = if (chosenRadius != effRadius) chosenRadius else ov.cornerRadiusDp,
                borderVisible = if (chosenBorder != effBorder) chosenBorder else ov.borderVisible,
                polaroidTiltDeg = if (newFrame == CanvasFrameStyle.POLAROID) sliderTilt.value else ov.polaroidTiltDeg,
                centerContent = if (chosenCenter != effCenter) chosenCenter else ov.centerContent
            ).normalized().takeUnless { it.isEmpty() }
            val newLabel = edtLabel.text?.toString()?.trim().takeIf { !it.isNullOrEmpty() } ?: card.label
            dialog.dismiss()
            callback.onCardStyleChanged(card.copy(label = newLabel.take(120), override = newOverride))
        }

        dialog.show()
    }
}
