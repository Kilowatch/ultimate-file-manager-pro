package za.kilowatch.ultimatefilemanager.onboarding

import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.TextView
import com.google.android.material.card.MaterialCardView
import com.google.android.material.materialswitch.MaterialSwitch
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.settings.DefaultIconColorManager
import za.kilowatch.ultimatefilemanager.settings.MaterialYouPrefs
import za.kilowatch.ultimatefilemanager.settings.ThemeHelper
import za.kilowatch.ultimatefilemanager.settings.ThemePickerUi
import za.kilowatch.ultimatefilemanager.settings.UiStylePickerUi
import za.kilowatch.ultimatefilemanager.settings.UiStylePrefs
import za.kilowatch.ultimatefilemanager.settings.UiStylePreset

/**
 * Onboarding Step 1 (Mobile-only; skipped on Android TV): Appearance & Theme.
 * Lets new users choose from all 15 curated themes (grouped into Default, Light,
 * Dark, and OLED & AMOLED) plus Material You (Dynamic Color) on Android 12+,
 * applying changes immediately with a live preview card at the top.
 */
class OnboardingAppearanceActivity : BaseOnboardingStepActivity() {

    override val stepIndex: Int = 1
    override val stepTitleRes: Int = R.string.onboarding_appearance_title

    private var selectedTheme: Int = ThemeHelper.THEME_SYSTEM
    private var selectedUiStyle: UiStylePreset = UiStylePreset.DEFAULT
    private var materialYouEnabled: Boolean = false

    // TV-only hardcoded views (Android TV remains unchanged)
    private lateinit var cardSystem: MaterialCardView
    private lateinit var cardLight: MaterialCardView
    private lateinit var cardDark: MaterialCardView
    private lateinit var cardAmoled: MaterialCardView
    private lateinit var radioSystem: RadioButton
    private lateinit var radioLight: RadioButton
    private lateinit var radioDark: RadioButton
    private lateinit var radioAmoled: RadioButton

    // Mobile-only dynamic 15-theme picker + UI style selector + live preview
    private var mobilePicker: ThemePickerUi.BoundPicker? = null
    private var mobileStylePicker: UiStylePickerUi.BoundStylePicker? = null
    private var imgPreviewSwatch: ImageView? = null
    private var txtPreviewThemeName: TextView? = null
    private var txtPreviewThemeDesc: TextView? = null

    private var cardMaterialYou: MaterialCardView? = null
    private var switchMaterialYou: MaterialSwitch? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(if (isTv) R.layout.activity_onboarding_appearance_tv else R.layout.activity_onboarding_appearance)
        setupCommonViews(findViewById(R.id.main))

        selectedTheme = ThemeHelper.getSavedTheme(this)
        selectedUiStyle = UiStylePrefs.getEffectiveStyle(this)
        materialYouEnabled = MaterialYouPrefs.isEnabled(this)

        if (isTv) {
            cardSystem = findViewById(R.id.cardThemeSystem)
            cardLight = findViewById(R.id.cardThemeLight)
            cardDark = findViewById(R.id.cardThemeDark)
            cardAmoled = findViewById(R.id.cardThemeAmoled)

            radioSystem = findViewById(R.id.radioThemeSystem)
            radioLight = findViewById(R.id.radioThemeLight)
            radioDark = findViewById(R.id.radioThemeDark)
            radioAmoled = findViewById(R.id.radioThemeAmoled)

            cardSystem.setOnClickListener { selectTheme(ThemeHelper.THEME_SYSTEM) }
            cardLight.setOnClickListener { selectTheme(ThemeHelper.THEME_LIGHT) }
            cardDark.setOnClickListener { selectTheme(ThemeHelper.THEME_DARK) }
            cardAmoled.setOnClickListener { selectTheme(ThemeHelper.THEME_AMOLED) }

            setupTvCardFocus(cardSystem) { selectedTheme == ThemeHelper.THEME_SYSTEM }
            setupTvCardFocus(cardLight) { selectedTheme == ThemeHelper.THEME_LIGHT }
            setupTvCardFocus(cardDark) { selectedTheme == ThemeHelper.THEME_DARK }
            setupTvCardFocus(cardAmoled) { selectedTheme == ThemeHelper.THEME_AMOLED }

            updateUI()

            requestInitialTvFocus(
                when (selectedTheme) {
                    ThemeHelper.THEME_LIGHT -> cardLight
                    ThemeHelper.THEME_DARK -> cardDark
                    ThemeHelper.THEME_AMOLED -> cardAmoled
                    else -> cardSystem
                }
            )
        } else {
            imgPreviewSwatch = findViewById(R.id.imgPreviewSwatch)
            txtPreviewThemeName = findViewById(R.id.txtPreviewThemeName)
            txtPreviewThemeDesc = findViewById(R.id.txtPreviewThemeDesc)

            val container = findViewById<LinearLayout>(R.id.layoutThemeGroups)
            mobilePicker = ThemePickerUi.populateGroups(
                context = this,
                container = container,
                initialSelectedThemeId = selectedTheme,
                onThemeSelected = { selectTheme(it) }
            )
            mobileStylePicker = UiStylePickerUi.bind(
                root = findViewById(R.id.main),
                initialStyle = selectedUiStyle,
                onStyleSelected = { selectUiStyle(it) }
            )

            cardMaterialYou = findViewById(R.id.cardMaterialYou)
            switchMaterialYou = findViewById(R.id.switchMaterialYou)

            val supportsMaterialYou = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
            cardMaterialYou?.visibility = if (supportsMaterialYou) View.VISIBLE else View.GONE
            if (supportsMaterialYou) {
                switchMaterialYou?.isChecked = materialYouEnabled
                cardMaterialYou?.setOnClickListener {
                    if (selectedUiStyle == UiStylePreset.DEFAULT) {
                        switchMaterialYou?.toggle()
                    }
                }
                switchMaterialYou?.setOnCheckedChangeListener { _, isChecked ->
                    if (selectedUiStyle != UiStylePreset.DEFAULT) return@setOnCheckedChangeListener
                    if (materialYouEnabled != isChecked) {
                        materialYouEnabled = isChecked
                        MaterialYouPrefs.setEnabled(this, isChecked)
                        DefaultIconColorManager.invalidateCache()
                        recreate()
                    }
                }
            }

            updateUI()
        }
    }

    private fun selectUiStyle(style: UiStylePreset) {
        if (isTv || selectedUiStyle == style) return
        selectedUiStyle = style
        UiStylePrefs.saveStyle(this, style)
        val newNightMode = ThemeHelper.getEffectiveNightMode(this)
        val polarityChanges = ThemeHelper.willNightPolarityChange(this, newNightMode)
        ThemeHelper.applyEffectiveMode(this)
        DefaultIconColorManager.invalidateCache()
        updateUI()
        if (!polarityChanges) {
            recreate()
        }
    }

    private fun selectTheme(mode: Int) {
        if (!isTv && selectedUiStyle != UiStylePreset.DEFAULT) return
        val oldTheme = selectedTheme
        if (oldTheme == mode) return
        selectedTheme = mode
        val sameNightMode = ThemeHelper.getNightMode(oldTheme) == ThemeHelper.getNightMode(mode)
        ThemeHelper.saveAndApply(this, mode)
        DefaultIconColorManager.invalidateCache()
        updateUI()
        if (sameNightMode) {
            recreate()
        }
    }

    private fun updateUI() {
        if (!isTv) {
            mobileStylePicker?.updateSelection(selectedUiStyle)
            mobilePicker?.updateSelection(selectedTheme)
            val paletteEnabled = selectedUiStyle == UiStylePreset.DEFAULT
            mobilePicker?.setEnabledState(paletteEnabled)
            cardMaterialYou?.alpha = if (paletteEnabled) 1f else 0.45f
            cardMaterialYou?.isEnabled = paletteEnabled
            cardMaterialYou?.isClickable = paletteEnabled
            switchMaterialYou?.isEnabled = paletteEnabled

            if (selectedUiStyle != UiStylePreset.DEFAULT) {
                imgPreviewSwatch?.setImageResource(UiStylePickerUi.getIconRes(selectedUiStyle))
                txtPreviewThemeName?.text = getString(UiStylePickerUi.getNameRes(selectedUiStyle))
                txtPreviewThemeDesc?.text = getString(UiStylePickerUi.getDescRes(selectedUiStyle))
            } else {
                val def = ThemeHelper.getDefinition(selectedTheme)
                imgPreviewSwatch?.setImageResource(def.swatchRes)
                txtPreviewThemeName?.text = getString(def.nameRes)
                txtPreviewThemeDesc?.text = getString(def.descRes)
            }
            return
        }

        radioSystem.isChecked = selectedTheme == ThemeHelper.THEME_SYSTEM
        radioLight.isChecked = selectedTheme == ThemeHelper.THEME_LIGHT
        radioDark.isChecked = selectedTheme == ThemeHelper.THEME_DARK
        radioAmoled.isChecked = selectedTheme == ThemeHelper.THEME_AMOLED

        val pairs = listOf(
            cardSystem to (selectedTheme == ThemeHelper.THEME_SYSTEM),
            cardLight to (selectedTheme == ThemeHelper.THEME_LIGHT),
            cardDark to (selectedTheme == ThemeHelper.THEME_DARK),
            cardAmoled to (selectedTheme == ThemeHelper.THEME_AMOLED)
        )
        for ((card, selected) in pairs) {
            applyCardSelectionStroke(card, selected)
        }
    }

    override fun onSaveCurrentSelection() {
        if (!isTv && UiStylePrefs.getSavedStyle(this) != selectedUiStyle) {
            UiStylePrefs.saveStyle(this, selectedUiStyle)
            ThemeHelper.applyEffectiveMode(this)
        }
        if (ThemeHelper.getSavedTheme(this) != selectedTheme) {
            ThemeHelper.saveAndApply(this, selectedTheme)
        }
        if (!isTv && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (MaterialYouPrefs.isEnabled(this) != materialYouEnabled) {
                MaterialYouPrefs.setEnabled(this, materialYouEnabled)
            }
        }
    }
}
