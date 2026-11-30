package za.kilowatch.ultimatefilemanager.onboarding

import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.RadioButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.materialswitch.MaterialSwitch
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.settings.MaterialYouPrefs
import za.kilowatch.ultimatefilemanager.settings.ThemeHelper

/**
 * Onboarding Step 1 (Mobile-only; skipped on Android TV): Appearance & Theme.
 * Lets new users choose System Default, Light, Dark, or AMOLED Black plus
 * Material You (Dynamic Color) on Android 12+, applying changes immediately.
 */
class OnboardingAppearanceActivity : BaseOnboardingStepActivity() {

    override val stepIndex: Int = 1
    override val stepTitleRes: Int = R.string.onboarding_appearance_title

    private var selectedTheme: Int = ThemeHelper.THEME_SYSTEM
    private var materialYouEnabled: Boolean = false

    private lateinit var cardSystem: MaterialCardView
    private lateinit var cardLight: MaterialCardView
    private lateinit var cardDark: MaterialCardView
    private lateinit var cardAmoled: MaterialCardView

    private lateinit var radioSystem: RadioButton
    private lateinit var radioLight: RadioButton
    private lateinit var radioDark: RadioButton
    private lateinit var radioAmoled: RadioButton

    private var cardMaterialYou: MaterialCardView? = null
    private var switchMaterialYou: MaterialSwitch? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(if (isTv) R.layout.activity_onboarding_appearance_tv else R.layout.activity_onboarding_appearance)
        setupCommonViews(findViewById(R.id.main))

        cardSystem = findViewById(R.id.cardThemeSystem)
        cardLight = findViewById(R.id.cardThemeLight)
        cardDark = findViewById(R.id.cardThemeDark)
        cardAmoled = findViewById(R.id.cardThemeAmoled)

        radioSystem = findViewById(R.id.radioThemeSystem)
        radioLight = findViewById(R.id.radioThemeLight)
        radioDark = findViewById(R.id.radioThemeDark)
        radioAmoled = findViewById(R.id.radioThemeAmoled)

        cardMaterialYou = findViewById(R.id.cardMaterialYou)
        switchMaterialYou = findViewById(R.id.switchMaterialYou)

        selectedTheme = ThemeHelper.getSavedTheme(this)
        materialYouEnabled = MaterialYouPrefs.isEnabled(this)

        cardSystem.setOnClickListener { selectTheme(ThemeHelper.THEME_SYSTEM) }
        cardLight.setOnClickListener { selectTheme(ThemeHelper.THEME_LIGHT) }
        cardDark.setOnClickListener { selectTheme(ThemeHelper.THEME_DARK) }
        cardAmoled.setOnClickListener { selectTheme(ThemeHelper.THEME_AMOLED) }

        val supportsMaterialYou = !isTv && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
        cardMaterialYou?.visibility = if (supportsMaterialYou) View.VISIBLE else View.GONE
        if (supportsMaterialYou) {
            switchMaterialYou?.isChecked = materialYouEnabled
            cardMaterialYou?.setOnClickListener {
                switchMaterialYou?.toggle()
            }
            switchMaterialYou?.setOnCheckedChangeListener { _, isChecked ->
                if (materialYouEnabled != isChecked) {
                    materialYouEnabled = isChecked
                    MaterialYouPrefs.setEnabled(this, isChecked)
                    recreate()
                }
            }
        }

        if (isTv) {
            setupTvCardFocus(cardSystem) { selectedTheme == ThemeHelper.THEME_SYSTEM }
            setupTvCardFocus(cardLight) { selectedTheme == ThemeHelper.THEME_LIGHT }
            setupTvCardFocus(cardDark) { selectedTheme == ThemeHelper.THEME_DARK }
            setupTvCardFocus(cardAmoled) { selectedTheme == ThemeHelper.THEME_AMOLED }
        }

        updateUI()

        if (isTv) {
            requestInitialTvFocus(
                when (selectedTheme) {
                    ThemeHelper.THEME_LIGHT -> cardLight
                    ThemeHelper.THEME_DARK -> cardDark
                    ThemeHelper.THEME_AMOLED -> cardAmoled
                    else -> cardSystem
                }
            )
        }
    }

    private fun selectTheme(mode: Int) {
        if (selectedTheme == mode) return
        selectedTheme = mode
        ThemeHelper.saveAndApply(this, mode)
        updateUI()
        recreate()
    }

    private fun updateUI() {
        val activeColor = getActiveAccentColor()
        val inactiveStroke = getInactiveStrokeColor()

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
            if (isTv) {
                applyCardSelectionStroke(card, selected)
            } else {
                card.strokeWidth = if (selected) dpToPx(2) else dpToPx(1)
                card.strokeColor = if (selected) activeColor else inactiveStroke
            }
        }
    }

    private fun dpToPx(dp: Int): Int {
        return (dp * resources.displayMetrics.density).toInt()
    }

    override fun onSaveCurrentSelection() {
        ThemeHelper.saveAndApply(this, selectedTheme)
        if (!isTv && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            MaterialYouPrefs.setEnabled(this, materialYouEnabled)
        }
    }
}
