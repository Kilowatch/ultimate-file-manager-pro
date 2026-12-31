package za.kilowatch.ultimatefilemanager.settings

import android.content.Context
import android.view.View
import android.widget.RadioButton
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.core.view.ViewCompat
import za.kilowatch.ultimatefilemanager.R

/**
 * Shared mobile-only UI controller for [R.layout.layout_ui_style_selector],
 * used by both [ThemeActivity] and [za.kilowatch.ultimatefilemanager.onboarding.OnboardingAppearanceActivity].
 */
internal object UiStylePickerUi {

    data class BoundStylePicker(
        private val rows: Map<UiStylePreset, View>,
        private val radios: Map<UiStylePreset, RadioButton>,
        private val overrideNoticeCard: View?
    ) {
        fun updateSelection(selected: UiStylePreset) {
            for ((preset, radio) in radios) {
                val isSelected = preset == selected
                radio.isChecked = isSelected
                rows[preset]?.let { row ->
                    row.isSelected = isSelected
                    ViewCompat.setStateDescription(
                        row,
                        if (isSelected) row.context.getString(R.string.cd_theme_selected) else null
                    )
                }
            }
            overrideNoticeCard?.visibility =
                if (selected != UiStylePreset.DEFAULT) View.VISIBLE else View.GONE
        }
    }

    fun bind(
        root: View,
        initialStyle: UiStylePreset,
        onStyleSelected: (UiStylePreset) -> Unit
    ): BoundStylePicker {
        val context = root.context
        val rowDefault = root.findViewById<View>(R.id.rowUiStyleDefault)
        val rowGlass = root.findViewById<View>(R.id.rowUiStyleGlassmorphism)
        val rowMaterial = root.findViewById<View>(R.id.rowUiStyleMaterialDesign)

        val rbDefault = root.findViewById<RadioButton>(R.id.rbUiStyleDefault)
        val rbGlass = root.findViewById<RadioButton>(R.id.rbUiStyleGlassmorphism)
        val rbMaterial = root.findViewById<RadioButton>(R.id.rbUiStyleMaterialDesign)

        val noticeCard = root.findViewById<View>(R.id.cardUiStyleOverrideNotice)

        val rows = linkedMapOf(
            UiStylePreset.DEFAULT to rowDefault,
            UiStylePreset.GLASSMORPHISM to rowGlass,
            UiStylePreset.MATERIAL_DESIGN to rowMaterial
        )
        val radios = linkedMapOf(
            UiStylePreset.DEFAULT to rbDefault,
            UiStylePreset.GLASSMORPHISM to rbGlass,
            UiStylePreset.MATERIAL_DESIGN to rbMaterial
        )

        for ((preset, row) in rows) {
            val title = context.getString(getNameRes(preset))
            val desc = context.getString(getDescRes(preset))
            row.contentDescription = context.getString(R.string.cd_ui_style_option, title, desc)
            row.setOnClickListener { onStyleSelected(preset) }
        }

        val bound = BoundStylePicker(rows = rows, radios = radios, overrideNoticeCard = noticeCard)
        bound.updateSelection(initialStyle)
        return bound
    }

    @StringRes
    fun getNameRes(preset: UiStylePreset): Int = when (preset) {
        UiStylePreset.DEFAULT -> R.string.ui_style_default
        UiStylePreset.GLASSMORPHISM -> R.string.ui_style_glassmorphism
        UiStylePreset.MATERIAL_DESIGN -> R.string.ui_style_material_design
    }

    @StringRes
    fun getDescRes(preset: UiStylePreset): Int = when (preset) {
        UiStylePreset.DEFAULT -> R.string.ui_style_default_desc
        UiStylePreset.GLASSMORPHISM -> R.string.ui_style_glassmorphism_desc
        UiStylePreset.MATERIAL_DESIGN -> R.string.ui_style_material_design_desc
    }

    @DrawableRes
    fun getIconRes(preset: UiStylePreset): Int = when (preset) {
        UiStylePreset.DEFAULT -> R.drawable.ic_ui_style_default
        UiStylePreset.GLASSMORPHISM -> R.drawable.ic_ui_style_glassmorphism
        UiStylePreset.MATERIAL_DESIGN -> R.drawable.ic_ui_style_material
    }

    fun getDisplayName(context: Context, preset: UiStylePreset): String =
        context.getString(getNameRes(preset))
}
