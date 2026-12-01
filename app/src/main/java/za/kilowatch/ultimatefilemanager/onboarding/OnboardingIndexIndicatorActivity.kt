package za.kilowatch.ultimatefilemanager.onboarding

import android.os.Bundle
import android.view.View
import android.widget.RadioButton
import com.google.android.material.card.MaterialCardView
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.settings.IndexIndicatorPreferenceManager

/**
 * Onboarding Step 10: Index Indicator Badge (Lightning Bolt).
 * Pre-selects Hide (Off) by default for fresh installs, while preserving the user's
 * current saved preference in Reconfigure Mode (including upgrading users where it defaults to On).
 */
class OnboardingIndexIndicatorActivity : BaseOnboardingStepActivity() {

    override val stepIndex: Int = 10
    override val stepTitleRes: Int = R.string.onboarding_index_indicator_title

    private var showIndicator: Boolean = false

    private lateinit var cardHide: MaterialCardView
    private lateinit var cardShow: MaterialCardView

    private lateinit var radioHide: RadioButton
    private lateinit var radioShow: RadioButton

    private lateinit var previewBoltFolder: View
    private lateinit var previewBoltFile: View

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(if (isTv) R.layout.activity_onboarding_index_indicator_tv else R.layout.activity_onboarding_index_indicator)
        setupCommonViews(findViewById(R.id.main))

        cardHide = findViewById(R.id.cardOptionHide)
        cardShow = findViewById(R.id.cardOptionShow)

        radioHide = findViewById(R.id.radioOptionHide)
        radioShow = findViewById(R.id.radioOptionShow)

        previewBoltFolder = findViewById(R.id.previewBoltFolder)
        previewBoltFile = findViewById(R.id.previewBoltFile)

        showIndicator = if (isReconfigureMode) {
            IndexIndicatorPreferenceManager.isEnabled(this)
        } else {
            false
        }

        cardHide.setOnClickListener { setShowIndicatorState(false) }
        cardShow.setOnClickListener { setShowIndicatorState(true) }

        if (isTv) {
            setupTvCardFocus(cardHide) { !showIndicator }
            setupTvCardFocus(cardShow) { showIndicator }
        }

        updateUI()

        if (isTv) {
            requestInitialTvFocus(if (showIndicator) cardShow else cardHide)
        }
    }

    private fun setShowIndicatorState(show: Boolean) {
        showIndicator = show
        updateUI()
    }

    private fun updateUI() {
        val activeColor = getActiveAccentColor()
        val inactiveStroke = getInactiveStrokeColor()

        radioHide.isChecked = !showIndicator
        radioShow.isChecked = showIndicator

        if (isTv) {
            applyCardSelectionStroke(cardHide, !showIndicator)
            applyCardSelectionStroke(cardShow, showIndicator)
        } else {
            cardHide.strokeWidth = if (!showIndicator) dpToPx(2) else dpToPx(1)
            cardHide.strokeColor = if (!showIndicator) activeColor else inactiveStroke

            cardShow.strokeWidth = if (showIndicator) dpToPx(2) else dpToPx(1)
            cardShow.strokeColor = if (showIndicator) activeColor else inactiveStroke
        }

        val boltVisibility = if (showIndicator) View.VISIBLE else View.GONE
        previewBoltFolder.visibility = boltVisibility
        previewBoltFile.visibility = boltVisibility
    }

    private fun dpToPx(dp: Int): Int {
        return (dp * resources.displayMetrics.density).toInt()
    }

    override fun onSaveCurrentSelection() {
        IndexIndicatorPreferenceManager.setEnabled(this, showIndicator)
    }
}
