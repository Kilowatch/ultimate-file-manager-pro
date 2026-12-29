package za.kilowatch.ultimatefilemanager.onboarding

import android.os.Bundle
import android.view.View
import android.widget.TextView
import android.widget.Toast
import com.google.android.material.card.MaterialCardView
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.settings.PlayerPreferencesManager
import za.kilowatch.ultimatefilemanager.viewer.engine.VideoEngineType

/**
 * Onboarding Step 11: UFM Media Player Engine Selection.
 * Defaults to Standard Player on first-run setup; pre-selects saved engine in reconfigure mode.
 */
class OnboardingMediaPlayerActivity : BaseOnboardingStepActivity() {

    companion object {
        private const val KEY_SELECTED_ENGINE = "key_selected_engine"
    }

    override val stepIndex: Int = 11
    override val stepTitleRes: Int = R.string.onboarding_media_player_title

    private var selectedEngine: VideoEngineType = VideoEngineType.STANDARD

    private lateinit var cardStandard: MaterialCardView
    private lateinit var cardMpv: MaterialCardView
    private lateinit var badgeStandardSelected: TextView
    private lateinit var badgeMpvSelected: TextView
    private lateinit var cardMpvWarning: MaterialCardView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(if (isTv) R.layout.activity_onboarding_media_player_tv else R.layout.activity_onboarding_media_player)
        setupCommonViews(findViewById(R.id.main))
        findViewById<TextView>(R.id.txtStepDescription)?.setText(R.string.onboarding_media_player_subtitle)

        cardStandard = findViewById(R.id.cardOptionStandard)
        cardMpv = findViewById(R.id.cardOptionMpv)
        badgeStandardSelected = findViewById(R.id.badgeStandardSelected)
        badgeMpvSelected = findViewById(R.id.badgeMpvSelected)
        cardMpvWarning = findViewById(R.id.cardMpvWarning)

        selectedEngine = when {
            savedInstanceState != null -> {
                val restored = savedInstanceState.getString(KEY_SELECTED_ENGINE)
                if (restored == VideoEngineType.MPV_PRO.value) VideoEngineType.MPV_PRO else VideoEngineType.STANDARD
            }
            isReconfigureMode -> {
                if (PlayerPreferencesManager.getPersistedVideoEngineType(this) == VideoEngineType.MPV_PRO) {
                    VideoEngineType.MPV_PRO
                } else {
                    VideoEngineType.STANDARD
                }
            }
            else -> VideoEngineType.STANDARD
        }

        val mpvUnsupported = PlayerPreferencesManager.isMpvPermanentlyUnsupported(this)
        if (mpvUnsupported) {
            selectedEngine = VideoEngineType.STANDARD
            cardMpv.alpha = 0.5f
            cardMpv.isFocusable = true
            cardMpv.isClickable = true
        }

        cardStandard.setOnClickListener { selectEngine(VideoEngineType.STANDARD) }
        cardMpv.setOnClickListener {
            if (mpvUnsupported) {
                Toast.makeText(
                    this,
                    getString(R.string.player_engine_mpv_unsupported),
                    Toast.LENGTH_LONG
                ).show()
            } else {
                selectEngine(VideoEngineType.MPV_PRO)
            }
        }

        if (isTv) {
            setupTvCardFocus(cardStandard) { selectedEngine == VideoEngineType.STANDARD }
            setupTvCardFocus(cardMpv) { selectedEngine == VideoEngineType.MPV_PRO }
            if (mpvUnsupported) {
                val baseListener = cardMpv.onFocusChangeListener
                cardMpv.setOnFocusChangeListener { v, hasFocus ->
                    v.alpha = if (hasFocus) 1.0f else 0.5f
                    baseListener?.onFocusChange(v, hasFocus)
                }
            }
        }

        updateUI()

        if (isTv) {
            requestInitialTvFocus(if (selectedEngine == VideoEngineType.MPV_PRO) cardMpv else cardStandard)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(KEY_SELECTED_ENGINE, selectedEngine.value)
    }

    private fun selectEngine(engine: VideoEngineType) {
        if (selectedEngine == engine) return
        selectedEngine = engine
        updateUI()
    }

    private fun updateUI() {
        val isStandard = selectedEngine == VideoEngineType.STANDARD
        val isMpv = !isStandard

        cardStandard.isSelected = isStandard
        cardMpv.isSelected = isMpv

        badgeStandardSelected.visibility = if (isStandard) View.VISIBLE else View.GONE
        badgeMpvSelected.visibility = if (isMpv) View.VISIBLE else View.GONE

        if (isTv) {
            applyCardSelectionStroke(cardStandard, isStandard)
            applyCardSelectionStroke(cardMpv, isMpv)
        } else {
            val activeColor = getActiveAccentColor()
            val inactiveStroke = getInactiveStrokeColor()
            cardStandard.strokeWidth = if (isStandard) dpToPx(2) else dpToPx(1)
            cardStandard.strokeColor = if (isStandard) activeColor else inactiveStroke

            cardMpv.strokeWidth = if (isMpv) dpToPx(2) else dpToPx(1)
            cardMpv.strokeColor = if (isMpv) activeColor else inactiveStroke
        }

        cardMpvWarning.visibility = if (isMpv) View.VISIBLE else View.GONE
    }

    private fun dpToPx(dp: Int): Int {
        return (dp * resources.displayMetrics.density).toInt()
    }

    override fun onSaveCurrentSelection() {
        PlayerPreferencesManager.setVideoEngineType(this, selectedEngine)
    }
}
