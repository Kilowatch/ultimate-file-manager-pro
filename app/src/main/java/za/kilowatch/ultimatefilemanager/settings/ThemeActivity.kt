package za.kilowatch.ultimatefilemanager.settings

import android.content.Context
import android.content.res.ColorStateList
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.ImageView
import android.widget.RadioButton
import android.widget.TextView
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.google.android.material.card.MaterialCardView
import com.google.android.material.materialswitch.MaterialSwitch
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.util.DeviceUtils

/**
 * Theme selection screen (Appearance).
 * Mobile offers 15 curated themes grouped into Default, Light, Dark, and OLED & AMOLED,
 * plus Material You dynamic color on supported Android 12+ devices.
 * Android TV preserves its existing 4-theme D-pad picker.
 */
class ThemeActivity : AppCompatActivity() {

    // TV-only hardcoded views (Android TV remains unchanged)
    private lateinit var cardLight:  View
    private lateinit var cardDark:   View
    private lateinit var cardAmoled: View
    private lateinit var cardSystem: View
    private lateinit var rbLight:    RadioButton
    private lateinit var rbDark:     RadioButton
    private lateinit var rbAmoled:   RadioButton
    private lateinit var rbSystem:   RadioButton

    // Mobile-only dynamic 15-theme picker & UI style selector
    private var mobilePicker: ThemePickerUi.BoundPicker? = null
    private var mobileStylePicker: UiStylePickerUi.BoundStylePicker? = null
    private var cardMaterialYouRef: MaterialCardView? = null
    private var switchMaterialYouRef: MaterialSwitch? = null
    private var sectionMaterialYouRef: View? = null

    private var isTv = false

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(LocaleHelper.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeHelper.applyTheme(this)
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        isTv = DeviceUtils.isTvDevice(this)
        if (isTv) {
            setContentView(R.layout.activity_theme_tv)
        } else {
            setContentView(R.layout.activity_theme)
        }

        // Replace root gradient with pure black when AMOLED is active.
        ThemeHelper.applyAmoledBackground(this, findViewById(R.id.main))

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main)) { v, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            val tvPad = if (isTv) (27 * resources.displayMetrics.density).toInt() else 0
            v.setPadding(
                systemBars.left + tvPad, systemBars.top + tvPad,
                systemBars.right + tvPad, systemBars.bottom + tvPad
            )
            insets
        }

        val btnBack = findViewById<ImageView?>(R.id.btnBack)
        if (isTv) {
            val whiteCsl = ColorStateList.valueOf(getColor(R.color.tv_text_primary))
            val blackCsl = ColorStateList.valueOf(ColorblindPalette.focusFillText(this))
            btnBack?.imageTintList = whiteCsl
            btnBack?.setOnFocusChangeListener { _, hasFocus ->
                btnBack.imageTintList = if (hasFocus) blackCsl else whiteCsl
            }
        }
        btnBack?.setOnClickListener { finish() }

        if (isTv) {
            cardLight  = findViewById(R.id.cardLight)
            cardDark   = findViewById(R.id.cardDark)
            cardAmoled = findViewById(R.id.cardAmoled)
            cardSystem = findViewById(R.id.cardSystem)
            rbLight    = findViewById(R.id.rbLight)
            rbDark     = findViewById(R.id.rbDark)
            rbAmoled   = findViewById(R.id.rbAmoled)
            rbSystem   = findViewById(R.id.rbSystem)

            // Set current selection
            updateSelection(ThemeHelper.getSavedTheme(this))

            cardLight.setOnClickListener  { selectTheme(ThemeHelper.THEME_LIGHT)  }
            cardDark.setOnClickListener   { selectTheme(ThemeHelper.THEME_DARK)   }
            cardAmoled.setOnClickListener { selectTheme(ThemeHelper.THEME_AMOLED) }
            cardSystem.setOnClickListener { selectTheme(ThemeHelper.THEME_SYSTEM) }

            setupTvCardFocus(cardLight)
            setupTvCardFocus(cardDark)
            setupTvCardFocus(cardAmoled)
            setupTvCardFocus(cardSystem)
        } else {
            val container = findViewById<android.widget.LinearLayout>(R.id.layoutThemeGroups)
            mobilePicker = ThemePickerUi.populateGroups(
                context = this,
                container = container,
                initialSelectedThemeId = ThemeHelper.getSavedTheme(this),
                onThemeSelected = { selectTheme(it) }
            )
            mobileStylePicker = UiStylePickerUi.bind(
                root = findViewById(R.id.main),
                initialStyle = UiStylePrefs.getEffectiveStyle(this),
                onStyleSelected = { selectUiStyle(it) }
            )
        }

        // Material You (dynamic color) toggle — mobile only and Android 12+ only.
        if (!isTv) {
            val sectionMy = findViewById<View?>(R.id.layoutMaterialYouSection)
            val cardMy = findViewById<MaterialCardView?>(R.id.cardMaterialYou)
            val switchMy = findViewById<MaterialSwitch?>(R.id.switchMaterialYou)
            sectionMaterialYouRef = sectionMy
            cardMaterialYouRef = cardMy
            switchMaterialYouRef = switchMy
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
                sectionMy?.visibility = View.GONE
            } else if (cardMy != null && switchMy != null) {
                switchMy.isChecked = MaterialYouPrefs.isEnabled(this)
                cardMy.setOnClickListener {
                    if (!UiStylePrefs.isPresetOverridingPalette(this)) {
                        switchMy.toggle()
                    }
                }
                switchMy.setOnCheckedChangeListener { _, isChecked ->
                    if (UiStylePrefs.isPresetOverridingPalette(this)) return@setOnCheckedChangeListener
                    if (MaterialYouPrefs.isEnabled(this) == isChecked) return@setOnCheckedChangeListener
                    MaterialYouPrefs.setEnabled(this, isChecked)
                    DefaultIconColorManager.invalidateCache()
                    za.kilowatch.ultimatefilemanager.UfmApplication.instance.recreateAllActivities()
                }
            }
            updatePaletteOverrideUi(UiStylePrefs.getEffectiveStyle(this))
        }
    }

    private fun setupTvCardFocus(card: View) {
        if (card !is MaterialCardView) return
        val yellowFill    = ColorblindPalette.focusFill(this)
        val blackText     = ColorblindPalette.focusFillText(this)
        val glassColor    = getColor(R.color.tv_glass_white_10)
        val primaryText   = getColor(R.color.tv_text_primary)
        val secondaryText = getColor(R.color.tv_text_secondary)

        card.setOnFocusChangeListener { _, hasFocus ->
            // The FR-06 marker is NOT assigned here. This card declares
            // `@drawable/selector_tv_card` as its XML foreground, and that selector's
            // focused state already carries the marker. Writing to `foreground` would
            // overwrite the whole selector, and since `marker()` returns null on blur
            // the card would permanently lose its glow rings and accent border the
            // first time it was focused -- with Colorblind Mode Off (FR-19).
            if (hasFocus) {
                card.setCardBackgroundColor(yellowFill)
                setCardTextColors(card, blackText, blackText)
                setCardRadioTint(card, blackText)
            } else {
                card.setCardBackgroundColor(glassColor)
                setCardTextColors(card, primaryText, secondaryText)
                setCardRadioTint(card, ColorblindPalette.focusAccent(this))
            }
        }
    }

    private fun setCardTextColors(view: View, primaryColor: Int, secondaryColor: Int) {
        if (view is TextView) {
            val isSubtitle = view.textSize < resources.displayMetrics.density * 16
            view.setTextColor(if (isSubtitle) secondaryColor else primaryColor)
            return
        }
        if (view is android.view.ViewGroup) {
            for (i in 0 until view.childCount) {
                setCardTextColors(view.getChildAt(i), primaryColor, secondaryColor)
            }
        }
    }

    private fun setCardRadioTint(view: View, color: Int) {
        if (view is RadioButton) {
            view.buttonTintList = ColorStateList.valueOf(color)
            return
        }
        if (view is android.view.ViewGroup) {
            for (i in 0 until view.childCount) {
                setCardRadioTint(view.getChildAt(i), color)
            }
        }
    }

    private fun selectUiStyle(style: UiStylePreset) {
        if (isTv) return
        val oldStyle = UiStylePrefs.getEffectiveStyle(this)
        if (oldStyle == style) return

        UiStylePrefs.saveStyle(this, style)
        mobileStylePicker?.updateSelection(style)
        updatePaletteOverrideUi(style)
        val newNightMode = ThemeHelper.getEffectiveNightMode(this)
        val polarityChanges = ThemeHelper.willNightPolarityChange(this, newNightMode)
        ThemeHelper.applyEffectiveMode(this)
        DefaultIconColorManager.invalidateCache()
        if (!polarityChanges) {
            za.kilowatch.ultimatefilemanager.UfmApplication.instance.recreateAllActivities()
        }
    }

    private fun updatePaletteOverrideUi(style: UiStylePreset) {
        val paletteEnabled = style == UiStylePreset.DEFAULT
        mobilePicker?.setEnabledState(paletteEnabled)
        sectionMaterialYouRef?.alpha = if (paletteEnabled) 1f else 0.45f
        cardMaterialYouRef?.isEnabled = paletteEnabled
        cardMaterialYouRef?.isClickable = paletteEnabled
        switchMaterialYouRef?.isEnabled = paletteEnabled
    }

    private fun selectTheme(theme: Int) {
        if (!isTv && UiStylePrefs.isPresetOverridingPalette(this)) return
        val oldTheme = ThemeHelper.getSavedTheme(this)
        if (oldTheme == theme) return

        updateSelection(theme)
        ThemeHelper.saveAndApply(this, theme)
        DefaultIconColorManager.invalidateCache()

        val sameNightMode = ThemeHelper.getNightMode(oldTheme) == ThemeHelper.getNightMode(theme)

        if (sameNightMode) {
            za.kilowatch.ultimatefilemanager.UfmApplication.instance.recreateAllActivities()
        }
    }

    private fun updateSelection(theme: Int) {
        if (!isTv) {
            mobilePicker?.updateSelection(theme)
            return
        }
        val activeColor   = getColor(R.color.tv_accent)
        val inactiveColor = getColor(R.color.tv_glass_border)

        rbLight.isChecked  = theme == ThemeHelper.THEME_LIGHT
        rbDark.isChecked   = theme == ThemeHelper.THEME_DARK
        rbAmoled.isChecked = theme == ThemeHelper.THEME_AMOLED
        rbSystem.isChecked = theme == ThemeHelper.THEME_SYSTEM

        (cardLight as? MaterialCardView)?.strokeColor  = if (theme == ThemeHelper.THEME_LIGHT)  activeColor else inactiveColor
        (cardDark as? MaterialCardView)?.strokeColor   = if (theme == ThemeHelper.THEME_DARK)   activeColor else inactiveColor
        (cardAmoled as? MaterialCardView)?.strokeColor = if (theme == ThemeHelper.THEME_AMOLED) activeColor else inactiveColor
        (cardSystem as? MaterialCardView)?.strokeColor = if (theme == ThemeHelper.THEME_SYSTEM) activeColor else inactiveColor
    }
}
