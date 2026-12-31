package za.kilowatch.ultimatefilemanager.settings

import android.content.Context
import android.graphics.Typeface
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import com.google.android.material.card.MaterialCardView
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.util.ThemeColors

/**
 * Shared builder for the Mobile 4-group, 15-theme picker used by both
 * [ThemeActivity] and [za.kilowatch.ultimatefilemanager.onboarding.OnboardingAppearanceActivity].
 *
 * Groups [ThemeHelper.ALL_THEMES] into:
 * 1. Default (System Default)
 * 2. Light Themes (4)
 * 3. Dark Themes (7)
 * 4. OLED & AMOLED (3)
 */
internal object ThemePickerUi {

    data class BoundPicker(
        val rows: Map<Int, View>,
        val radios: Map<Int, RadioButton>,
        val container: View
    ) {
        fun updateSelection(selectedThemeId: Int) {
            val normalized = ThemeHelper.normalizeTheme(selectedThemeId)
            for ((id, radio) in radios) {
                val isSelected = id == normalized
                radio.isChecked = isSelected
                rows[id]?.let { row ->
                    row.isSelected = isSelected
                    ViewCompat.setStateDescription(
                        row,
                        if (isSelected) row.context.getString(R.string.cd_theme_selected) else null
                    )
                }
            }
        }

        fun setEnabledState(enabled: Boolean) {
            container.alpha = if (enabled) 1f else 0.45f
            for (row in rows.values) {
                row.isEnabled = enabled
                row.isClickable = enabled
                row.isFocusable = enabled
            }
            for (radio in radios.values) {
                radio.isEnabled = enabled
            }
        }
    }

    private val SECTION_ORDER: List<Pair<ThemeHelper.ThemeCategory, Int>> = listOf(
        ThemeHelper.ThemeCategory.SYSTEM to R.string.theme_section_system,
        ThemeHelper.ThemeCategory.LIGHT to R.string.theme_section_light,
        ThemeHelper.ThemeCategory.DARK to R.string.theme_section_dark,
        ThemeHelper.ThemeCategory.OLED to R.string.theme_section_oled
    )

    fun populateGroups(
        context: Context,
        container: LinearLayout,
        initialSelectedThemeId: Int,
        onThemeSelected: (Int) -> Unit
    ): BoundPicker {
        container.removeAllViews()
        val inflater = LayoutInflater.from(context)
        val density = context.resources.displayMetrics.density
        val rows = linkedMapOf<Int, View>()
        val radios = linkedMapOf<Int, RadioButton>()

        val primaryColor = ThemeColors.primary(context)
        val cardBg = ThemeColors.resolveAttr(
            context,
            R.attr.ufmCardSurface,
            ContextCompat.getColor(context, R.color.mobile_glass_card)
        )
        val cardStroke = ThemeColors.resolveAttr(
            context,
            R.attr.ufmSurfaceStroke,
            ContextCompat.getColor(context, R.color.mobile_glass_stroke)
        )

        for ((category, titleRes) in SECTION_ORDER) {
            val themes = ThemeHelper.ALL_THEMES.filter { it.category == category }
            if (themes.isEmpty()) continue

            // Section header
            val header = TextView(context).apply {
                text = context.getString(titleRes)
                setTextColor(primaryColor)
                textSize = 13f
                typeface = Typeface.create("sans-serif-black", Typeface.NORMAL)
                letterSpacing = 0.05f
                isAllCaps = true
                setPadding(
                    (4 * density).toInt(),
                    (14 * density).toInt(),
                    (4 * density).toInt(),
                    (8 * density).toInt()
                )
            }
            ViewCompat.setAccessibilityHeading(header, true)
            container.addView(header)

            // Grouped glass card
            val groupCard = MaterialCardView(context).apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply {
                    bottomMargin = (10 * density).toInt()
                }
                setCardBackgroundColor(cardBg)
                radius = 16f * density
                cardElevation = 0f
                strokeWidth = (1 * density).toInt().coerceAtLeast(1)
                strokeColor = cardStroke
            }

            val groupList = LinearLayout(context).apply {
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
                orientation = LinearLayout.VERTICAL
            }

            themes.forEachIndexed { index, def ->
                val row = inflater.inflate(R.layout.item_theme_option, groupList, false)
                val imgSwatch = row.findViewById<ImageView>(R.id.imgThemeSwatch)
                val txtName = row.findViewById<TextView>(R.id.txtThemeName)
                val txtDesc = row.findViewById<TextView>(R.id.txtThemeDesc)
                val rb = row.findViewById<RadioButton>(R.id.rbTheme)

                val name = context.getString(def.nameRes)
                val desc = context.getString(def.descRes)

                imgSwatch.setImageResource(def.swatchRes)
                txtName.text = name
                txtDesc.text = desc
                row.contentDescription = "$name. $desc"

                row.setOnClickListener { onThemeSelected(def.id) }

                groupList.addView(row)
                rows[def.id] = row
                radios[def.id] = rb

                if (index < themes.lastIndex) {
                    val divider = View(context).apply {
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            (1 * density).toInt().coerceAtLeast(1)
                        ).apply {
                            marginStart = (14 * density).toInt()
                            marginEnd = (14 * density).toInt()
                        }
                        setBackgroundColor(cardStroke)
                    }
                    groupList.addView(divider)
                }
            }

            groupCard.addView(groupList)
            container.addView(groupCard)
        }

        val bound = BoundPicker(rows = rows, radios = radios, container = container)
        bound.updateSelection(initialSelectedThemeId)
        return bound
    }
}
