package za.kilowatch.ultimatefilemanager.settings

import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.google.android.material.card.MaterialCardView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.network.NetworkBrowserActivity
import za.kilowatch.ultimatefilemanager.util.DeviceUtils
import za.kilowatch.ultimatefilemanager.util.TvFocusHelper
import za.kilowatch.ultimatefilemanager.viewer.UFMPlayerActivity
import za.kilowatch.ultimatefilemanager.viewer.dialogs.PlaybackHistoryDialog
import za.kilowatch.ultimatefilemanager.viewer.dialogs.PlayerLayoutCustomizerDialog
import za.kilowatch.ultimatefilemanager.viewer.engine.DecoderMode
import za.kilowatch.ultimatefilemanager.viewer.engine.MpvNativeBridge
import za.kilowatch.ultimatefilemanager.viewer.engine.MpvQualityProfile
import za.kilowatch.ultimatefilemanager.viewer.engine.MpvRendererMode
import za.kilowatch.ultimatefilemanager.viewer.engine.ResumeBehavior
import za.kilowatch.ultimatefilemanager.viewer.tools.ShaderManifestCodec
import za.kilowatch.ultimatefilemanager.viewer.engine.VideoEngineType
import za.kilowatch.ultimatefilemanager.viewer.subtitles.SubtitleStyleDialog
import za.kilowatch.ultimatefilemanager.viewer.tools.PlayerButtonConfig

/**
 * Dedicated Media & Player Settings screen hosting Media Playback and Player Controls & Gestures.
 * Accessible from both Main Settings and directly from UFMPlayerActivity.
 */
class MediaPlayerSettingsActivity : AppCompatActivity() {

    private var isTv = false
    private var handledFontChange = false
    private var handledLocaleChange = false

    // Media Playback
    private var switchSideBySideVideo: MaterialSwitch? = null
    private var txtSideBySideVideoSubtitle: TextView? = null
    private var switchSideBySideVideoShowControlsOnRepeat: MaterialSwitch? = null
    private var txtSideBySideVideoShowControlsOnRepeatSubtitle: TextView? = null
    private var switchAutoplayNext: MaterialSwitch? = null
    private var switchAutoSkipOnError: MaterialSwitch? = null
    private var txtAutoplayNextSubtitle: TextView? = null
    private var switchBackgroundVideoMode: MaterialSwitch? = null
    private var txtBackgroundVideoSubtitle: TextView? = null
    private var switchResumeAfterInterruption: MaterialSwitch? = null
    private var txtResumeAfterInterruptionSubtitle: TextView? = null

    // Player Controls & Gestures
    private var switchMiniPlayer: MaterialSwitch? = null
    private var txtMiniPlayerSubtitle: TextView? = null
    private var switchPlayerGestures: MaterialSwitch? = null
    private var switchPlayerButtonToasts: MaterialSwitch? = null
    private var txtPlayerButtonToastsSubtitle: TextView? = null
    private var switchTvPlayerFocusHints: MaterialSwitch? = null
    private var txtTvPlayerFocusHintsSubtitle: TextView? = null
    private var txtSkipLengthSubtitle: TextView? = null
    private var txtControlsTimeoutSubtitle: TextView? = null
    private var txtSubtitleStyleSubtitle: TextView? = null
    private var txtVideoEngineSubtitle: TextView? = null
    private var txtVideoDecoderSubtitle: TextView? = null
    private var txtVideoRendererSubtitle: TextView? = null
    private var txtMpvQualityProfileSubtitle: TextView? = null
    private var switchMpvInterpolation: MaterialSwitch? = null
    private var txtResumeBehaviorSubtitle: TextView? = null

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(LocaleHelper.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeHelper.applyTheme(this)
        super.onCreate(savedInstanceState)
        handledFontChange = savedInstanceState?.getBoolean("font_handled", false) ?: false
        handledLocaleChange = savedInstanceState?.getBoolean("locale_handled", false) ?: false
        enableEdgeToEdge()

        isTv = DeviceUtils.isTvDevice(this)
        setContentView(if (isTv) R.layout.activity_media_player_settings_tv else R.layout.activity_media_player_settings)

        findViewById<View>(R.id.main)?.let { mainView ->
            ViewCompat.setOnApplyWindowInsetsListener(mainView) { v, insets ->
                val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
                val tvPad = if (isTv) (27 * resources.displayMetrics.density).toInt() else 0
                v.setPadding(
                    systemBars.left + tvPad, systemBars.top + tvPad,
                    systemBars.right + tvPad, systemBars.bottom + tvPad
                )
                insets
            }
        }

        setupToolbar()
        setupMediaPlaybackSection()
        setupPlayerControlsSection()
        applySettingsCardIcons()
        if (isTv) {
            setupTvFocusForGroups()
        }
    }

    override fun onResume() {
        super.onResume()
        if (LocaleHelper.restartPending && !handledLocaleChange) {
            handledLocaleChange = true
            recreate()
            return
        }
        if (FontSizeHelper.restartPending && !handledFontChange) {
            handledFontChange = true
            recreate()
            return
        }
        refreshAllStates()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean("font_handled", handledFontChange)
        outState.putBoolean("locale_handled", handledLocaleChange)
    }

    private fun setupToolbar() {
        val btnBack = findViewById<View>(R.id.btnBack)
        btnBack?.setOnClickListener { finish() }

        if (isTv && btnBack is ImageView) {
            val whiteCsl = ColorStateList.valueOf(getColor(R.color.tv_text_primary))
            val blackCsl = ColorStateList.valueOf(ColorblindPalette.focusFillText(this))
            btnBack.imageTintList = whiteCsl
            btnBack.setOnFocusChangeListener { _, hasFocus ->
                btnBack.imageTintList = if (hasFocus) blackCsl else whiteCsl
            }
        }
    }

    private fun setupMediaPlaybackSection() {
        findViewById<View>(R.id.cardSideBySideVideo)?.let { card ->
            switchSideBySideVideo = findViewById(R.id.switchSideBySideVideo)
            txtSideBySideVideoSubtitle = findViewById(R.id.txtSideBySideVideoSubtitle)
            val enabled = SideBySideVideoPreferenceManager.isEnabled(this)
            switchSideBySideVideo?.isChecked = enabled
            updateSideBySideVideoSubtitle(enabled)
            card.setOnClickListener { toggleSideBySideVideo() }
            switchSideBySideVideo?.setOnCheckedChangeListener(null)
        }

        findViewById<View>(R.id.cardSideBySideVideoShowControlsOnRepeat)?.let { card ->
            switchSideBySideVideoShowControlsOnRepeat = findViewById(R.id.switchSideBySideVideoShowControlsOnRepeat)
            txtSideBySideVideoShowControlsOnRepeatSubtitle = findViewById(R.id.txtSideBySideVideoShowControlsOnRepeatSubtitle)
            val enabled = SideBySideVideoPreferenceManager.isShowControlsOnRepeat(this)
            switchSideBySideVideoShowControlsOnRepeat?.isChecked = enabled
            updateSideBySideVideoShowControlsOnRepeatSubtitle(enabled)
            card.setOnClickListener { toggleSideBySideVideoShowControlsOnRepeat() }
            switchSideBySideVideoShowControlsOnRepeat?.setOnCheckedChangeListener(null)
        }

        findViewById<View>(R.id.cardAutoplayNext)?.let { card ->
            switchAutoplayNext = findViewById(R.id.switchAutoplayNext)
            txtAutoplayNextSubtitle = findViewById(R.id.txtAutoplayNextSubtitle)
            val enabled = AutoplayPreferenceManager.isEnabled(this)
            switchAutoplayNext?.isChecked = enabled
            updateAutoplayNextSubtitle(enabled)
            card.setOnClickListener { toggleAutoplayNext() }
            switchAutoplayNext?.setOnCheckedChangeListener(null)
        }

        findViewById<View>(R.id.cardAutoSkipOnError)?.let { card ->
            switchAutoSkipOnError = findViewById(R.id.switchAutoSkipOnError)
            switchAutoSkipOnError?.isChecked = PlayerPreferencesManager.isAutoSkipOnErrorEnabled(this)
            card.setOnClickListener { toggleAutoSkipOnError() }
            switchAutoSkipOnError?.setOnCheckedChangeListener(null)
        }

        findViewById<View>(R.id.cardBackgroundVideoMode)?.let { card ->
            switchBackgroundVideoMode = findViewById(R.id.switchBackgroundVideoMode)
            txtBackgroundVideoSubtitle = findViewById(R.id.txtBackgroundVideoSubtitle)
            val mode = PlayerPreferencesManager.getBackgroundVideoMode(this)
            switchBackgroundVideoMode?.isChecked = mode == BackgroundVideoMode.PIP
            updateBackgroundVideoSubtitle(mode)
            card.setOnClickListener { toggleBackgroundVideoMode() }
            switchBackgroundVideoMode?.setOnCheckedChangeListener(null)
        }

        findViewById<View>(R.id.cardResumeAfterInterruption)?.let { card ->
            switchResumeAfterInterruption = findViewById(R.id.switchResumeAfterInterruption)
            txtResumeAfterInterruptionSubtitle = findViewById(R.id.txtResumeAfterInterruptionSubtitle)
            val enabled = PlayerPreferencesManager.isResumeAfterInterruption(this)
            switchResumeAfterInterruption?.isChecked = enabled
            updateResumeAfterInterruptionSubtitle(enabled)
            card.setOnClickListener { toggleResumeAfterInterruption() }
            switchResumeAfterInterruption?.setOnCheckedChangeListener(null)
        }
    }

    private fun setupPlayerControlsSection() {
        findViewById<View>(R.id.cardMiniPlayer)?.let { card ->
            switchMiniPlayer = findViewById(R.id.switchMiniPlayer)
            txtMiniPlayerSubtitle = findViewById(R.id.txtMiniPlayerSubtitle)
            val enabled = PlayerPreferencesManager.isMiniPlayerEnabled(this)
            switchMiniPlayer?.isChecked = enabled
            updateMiniPlayerSubtitle(enabled)
            card.setOnClickListener { toggleMiniPlayer() }
            switchMiniPlayer?.setOnCheckedChangeListener(null)
        }

        findViewById<View>(R.id.cardPlayerGestures)?.let { card ->
            switchPlayerGestures = findViewById(R.id.switchPlayerGestures)
            switchPlayerGestures?.isChecked = PlayerPreferencesManager.isGesturesEnabled(this)
            card.setOnClickListener { togglePlayerGestures() }
            switchPlayerGestures?.setOnCheckedChangeListener(null)
        }

        findViewById<View>(R.id.cardPlayerButtonToasts)?.let { card ->
            switchPlayerButtonToasts = findViewById(R.id.switchPlayerButtonToasts)
            txtPlayerButtonToastsSubtitle = findViewById(R.id.txtPlayerButtonToastsSubtitle)
            val enabled = PlayerPreferencesManager.isButtonToastsEnabled(this)
            switchPlayerButtonToasts?.isChecked = enabled
            updatePlayerButtonToastsSubtitle(enabled)
            card.setOnClickListener { togglePlayerButtonToasts() }
            switchPlayerButtonToasts?.setOnCheckedChangeListener(null)
        }

        findViewById<View>(R.id.cardSkipLength)?.let { card ->
            txtSkipLengthSubtitle = findViewById(R.id.txtSkipLengthSubtitle)
            updateSkipLengthSubtitle()
            card.setOnClickListener { showSkipLengthDialog() }
        }

        findViewById<View>(R.id.cardControlsTimeout)?.let { card ->
            txtControlsTimeoutSubtitle = findViewById(R.id.txtControlsTimeoutSubtitle)
            txtControlsTimeoutSubtitle?.text = ControlsTimeoutManager.formatSaved(this)
            card.setOnClickListener {
                startActivity(Intent(this, ControlsTimeoutActivity::class.java))
            }
        }

        findViewById<View>(R.id.cardSubtitleStyle)?.let { card ->
            txtSubtitleStyleSubtitle = findViewById(R.id.txtSubtitleStyleSubtitle)
            updateSubtitleStyleSubtitle()
            card.setOnClickListener {
                SubtitleStyleDialog.show(supportFragmentManager, this) {
                    updateSubtitleStyleSubtitle()
                }
            }
        }

        findViewById<View>(R.id.cardVideoEngine)?.let { card ->
            txtVideoEngineSubtitle = findViewById(R.id.txtVideoEngineSubtitle)
            card.setOnClickListener {
                if (isMpvBlockedOnDevice()) {
                    Toast.makeText(
                        this,
                        getString(R.string.player_engine_mpv_unsupported),
                        Toast.LENGTH_LONG
                    ).show()
                    return@setOnClickListener
                }
                val cur = PlayerPreferencesManager.getEffectiveVideoEngineType(this)
                if (cur == VideoEngineType.MPV_PRO) {
                    PlayerPreferencesManager.setVideoEngineType(this, VideoEngineType.STANDARD)
                    updateVideoEngineSubtitle()
                } else {
                    // User explicitly selected MPV Pro — probe device support on demand (never auto-probed)
                    if (PlayerPreferencesManager.isMpvVerifiedSupported(this) &&
                        !PlayerPreferencesManager.isMpvSessionFallbackActive()
                    ) {
                        PlayerPreferencesManager.setVideoEngineType(this, VideoEngineType.MPV_PRO)
                        updateVideoEngineSubtitle()
                    } else {
                        val retestCard = findViewById<View>(R.id.cardMpvRetest)
                        card.isEnabled = false
                        retestCard?.isEnabled = false
                        lifecycleScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                            val result = MpvNativeBridge.probeDeviceSupportDetailed()
                            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                                if (isFinishing || isDestroyed) return@withContext
                                card.isEnabled = true
                                retestCard?.isEnabled = true
                                when (result.status) {
                                    MpvNativeBridge.ProbeStatus.SUPPORTED -> {
                                        PlayerPreferencesManager.setMpvDeviceSupport(
                                            this@MediaPlayerSettingsActivity,
                                            PlayerPreferencesManager.MPV_SUPPORT_SUPPORTED
                                        )
                                        PlayerPreferencesManager.setVideoEngineType(
                                            this@MediaPlayerSettingsActivity,
                                            VideoEngineType.MPV_PRO
                                        )
                                    }
                                    MpvNativeBridge.ProbeStatus.UNSUPPORTED_LINK_ERROR -> {
                                        PlayerPreferencesManager.setMpvDeviceSupport(
                                            this@MediaPlayerSettingsActivity,
                                            PlayerPreferencesManager.MPV_SUPPORT_UNSUPPORTED
                                        )
                                        Toast.makeText(
                                            this@MediaPlayerSettingsActivity,
                                            getString(R.string.player_mpv_unavailable_fallback),
                                            Toast.LENGTH_LONG
                                        ).show()
                                    }
                                    MpvNativeBridge.ProbeStatus.TRANSIENT_FAILURE -> {
                                        PlayerPreferencesManager.setMpvSessionFallback(true, result.reason)
                                        Toast.makeText(
                                            this@MediaPlayerSettingsActivity,
                                            getString(
                                                R.string.player_mpv_transient_fallback,
                                                MpvNativeBridge.sanitizeReasonForUi(result.reason)
                                            ),
                                            Toast.LENGTH_LONG
                                        ).show()
                                    }
                                }
                                updateVideoEngineSubtitle()
                            }
                        }
                    }
                }
            }
            updateVideoEngineSubtitle()
        }

        findViewById<View>(R.id.cardMpvRetest)?.let { card ->
            card.setOnClickListener {
                val engineCard = findViewById<View>(R.id.cardVideoEngine)
                card.isEnabled = false
                engineCard?.isEnabled = false
                PlayerPreferencesManager.resetMpvDeviceSupport(this)
                MpvNativeBridge.resetTransientLoadFailure()
                lifecycleScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                    val result = MpvNativeBridge.probeDeviceSupportDetailed()
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                        if (isFinishing || isDestroyed) return@withContext
                        card.isEnabled = true
                        engineCard?.isEnabled = true
                        when (result.status) {
                            MpvNativeBridge.ProbeStatus.SUPPORTED -> {
                                PlayerPreferencesManager.setMpvDeviceSupport(
                                    this@MediaPlayerSettingsActivity,
                                    PlayerPreferencesManager.MPV_SUPPORT_SUPPORTED
                                )
                                PlayerPreferencesManager.setVideoEngineType(
                                    this@MediaPlayerSettingsActivity,
                                    VideoEngineType.MPV_PRO
                                )
                                Toast.makeText(
                                    this@MediaPlayerSettingsActivity,
                                    getString(R.string.player_mpv_retest_success),
                                    Toast.LENGTH_LONG
                                ).show()
                            }
                            MpvNativeBridge.ProbeStatus.UNSUPPORTED_LINK_ERROR -> {
                                PlayerPreferencesManager.setMpvDeviceSupport(
                                    this@MediaPlayerSettingsActivity,
                                    PlayerPreferencesManager.MPV_SUPPORT_UNSUPPORTED
                                )
                                Toast.makeText(
                                    this@MediaPlayerSettingsActivity,
                                    getString(
                                        R.string.player_mpv_retest_failed,
                                        MpvNativeBridge.sanitizeReasonForUi(result.reason)
                                    ),
                                    Toast.LENGTH_LONG
                                ).show()
                            }
                            MpvNativeBridge.ProbeStatus.TRANSIENT_FAILURE -> {
                                PlayerPreferencesManager.setMpvSessionFallback(true, result.reason)
                                Toast.makeText(
                                    this@MediaPlayerSettingsActivity,
                                    getString(
                                        R.string.player_mpv_retest_failed,
                                        MpvNativeBridge.sanitizeReasonForUi(result.reason)
                                    ),
                                    Toast.LENGTH_LONG
                                ).show()
                            }
                        }
                        val hadFocus = card.hasFocus()
                        updateVideoEngineSubtitle()
                        if (isTv && hadFocus && card.visibility != View.VISIBLE) {
                            engineCard?.requestFocus()
                        }
                    }
                }
            }
        }

        findViewById<View>(R.id.cardVideoDecoder)?.let { card ->
            txtVideoDecoderSubtitle = findViewById(R.id.txtVideoDecoderSubtitle)
            card.setOnClickListener {
                if (isMpvBlockedOnDevice()) {
                    return@setOnClickListener
                }
                val list = DecoderMode.entries
                val cur = PlayerPreferencesManager.getDecoderMode(this)
                val next = list[(cur.ordinal + 1) % list.size]
                PlayerPreferencesManager.setDecoderMode(this, next)
                updateVideoDecoderSubtitle()
            }
            updateVideoDecoderSubtitle()
        }

        findViewById<View>(R.id.cardVideoRenderer)?.let { card ->
            txtVideoRendererSubtitle = findViewById(R.id.txtVideoRendererSubtitle)
            card.setOnClickListener {
                if (isMpvBlockedOnDevice()) {
                    return@setOnClickListener
                }
                val list = MpvRendererMode.entries
                val cur = PlayerPreferencesManager.getMpvRendererMode(this)
                val next = list[(cur.ordinal + 1) % list.size]
                PlayerPreferencesManager.setMpvRendererMode(this, next)
                updateVideoRendererSubtitle()
            }
            updateVideoRendererSubtitle()
        }

        findViewById<View>(R.id.cardMpvQualityProfile)?.let { card ->
            txtMpvQualityProfileSubtitle = findViewById(R.id.txtMpvQualityProfileSubtitle)
            card.setOnClickListener {
                if (isMpvBlockedOnDevice()) return@setOnClickListener
                val list = MpvQualityProfile.entries
                val cur = PlayerPreferencesManager.getMpvQualityProfile(this)
                val next = list[(cur.ordinal + 1) % list.size]
                PlayerPreferencesManager.setMpvQualityProfile(this, next)
                updateMpvQualityProfileSubtitle()
            }
            updateMpvQualityProfileSubtitle()
        }

        findViewById<View>(R.id.cardMpvInterpolation)?.let { card ->
            switchMpvInterpolation = findViewById(R.id.switchMpvInterpolation)
            switchMpvInterpolation?.isChecked = PlayerPreferencesManager.isMpvInterpolationEnabled(this)
            card.setOnClickListener {
                if (isMpvBlockedOnDevice()) return@setOnClickListener
                val next = !PlayerPreferencesManager.isMpvInterpolationEnabled(this)
                PlayerPreferencesManager.setMpvInterpolationEnabled(this, next)
                switchMpvInterpolation?.isChecked = next
            }
        }

        findViewById<View>(R.id.cardMpvConfEditor)?.setOnClickListener {
            if (!isMpvBlockedOnDevice()) {
                showMpvConfEditorDialog()
            }
        }

        findViewById<View>(R.id.cardResumeBehavior)?.let { card ->
            txtResumeBehaviorSubtitle = findViewById(R.id.txtResumeBehaviorSubtitle)
            updateResumeBehaviorSubtitle()
            card.setOnClickListener {
                val list = ResumeBehavior.entries
                val cur = PlayerPreferencesManager.getResumeBehavior(this)
                val next = list[(cur.ordinal + 1) % list.size]
                PlayerPreferencesManager.setResumeBehavior(this, next)
                updateResumeBehaviorSubtitle()
            }
        }

        findViewById<View>(R.id.cardPlaybackHistory)?.setOnClickListener {
            PlaybackHistoryDialog().apply {
                onResumeEntry = { entry ->
                    val intent = Intent(this@MediaPlayerSettingsActivity, UFMPlayerActivity::class.java).apply {
                        putExtra("initialPath", entry.path)
                        if (entry.shareId != null) {
                            putExtra("shareId", entry.shareId)
                            putExtra(
                                NetworkBrowserActivity.EXTRA_REMOTE_PATH,
                                entry.remotePath ?: entry.path
                            )
                        }
                    }
                    startActivity(intent)
                }
            }.show(supportFragmentManager, "SettingsPlaybackHistory")
        }

        findViewById<View>(R.id.cardCustomizePlayerControls)?.setOnClickListener {
            PlayerLayoutCustomizerDialog().apply {
                initialProfile = if (isTv) PlayerButtonConfig.PROFILE_TV else PlayerButtonConfig.PROFILE_PORTRAIT
            }.show(supportFragmentManager, "SettingsLayoutCustomizer")
        }

        findViewById<View>(R.id.cardTvPlayerFocusHints)?.let { card ->
            switchTvPlayerFocusHints = findViewById(R.id.switchTvPlayerFocusHints)
            txtTvPlayerFocusHintsSubtitle = findViewById(R.id.txtTvPlayerFocusHintsSubtitle)
            val enabled = PlayerPreferencesManager.isTvFocusHintsEnabled(this)
            switchTvPlayerFocusHints?.isChecked = enabled
            updateTvPlayerFocusHintsSubtitle(enabled)
            card.setOnClickListener { toggleTvPlayerFocusHints() }
            switchTvPlayerFocusHints?.setOnCheckedChangeListener(null)
        }
    }

    private fun refreshAllStates() {
        val sbsEnabled = SideBySideVideoPreferenceManager.isEnabled(this)
        switchSideBySideVideo?.isChecked = sbsEnabled
        updateSideBySideVideoSubtitle(sbsEnabled)

        val sbsRepeat = SideBySideVideoPreferenceManager.isShowControlsOnRepeat(this)
        switchSideBySideVideoShowControlsOnRepeat?.isChecked = sbsRepeat
        updateSideBySideVideoShowControlsOnRepeatSubtitle(sbsRepeat)

        val autoplay = AutoplayPreferenceManager.isEnabled(this)
        switchAutoplayNext?.isChecked = autoplay
        updateAutoplayNextSubtitle(autoplay)

        switchAutoSkipOnError?.isChecked = PlayerPreferencesManager.isAutoSkipOnErrorEnabled(this)

        val bgMode = PlayerPreferencesManager.getBackgroundVideoMode(this)
        switchBackgroundVideoMode?.isChecked = bgMode == BackgroundVideoMode.PIP
        updateBackgroundVideoSubtitle(bgMode)

        val mpEnabled = PlayerPreferencesManager.isMiniPlayerEnabled(this)
        switchMiniPlayer?.isChecked = mpEnabled
        updateMiniPlayerSubtitle(mpEnabled)

        val resumeInterruption = PlayerPreferencesManager.isResumeAfterInterruption(this)
        switchResumeAfterInterruption?.isChecked = resumeInterruption
        updateResumeAfterInterruptionSubtitle(resumeInterruption)

        switchPlayerGestures?.isChecked = PlayerPreferencesManager.isGesturesEnabled(this)

        val toasts = PlayerPreferencesManager.isButtonToastsEnabled(this)
        switchPlayerButtonToasts?.isChecked = toasts
        updatePlayerButtonToastsSubtitle(toasts)

        val tvFocusHints = PlayerPreferencesManager.isTvFocusHintsEnabled(this)
        switchTvPlayerFocusHints?.isChecked = tvFocusHints
        updateTvPlayerFocusHintsSubtitle(tvFocusHints)

        txtControlsTimeoutSubtitle?.text = ControlsTimeoutManager.formatSaved(this)
        updateSkipLengthSubtitle()
        updateSubtitleStyleSubtitle()
        updateVideoEngineSubtitle()
        updateVideoDecoderSubtitle()
        updateResumeBehaviorSubtitle()
    }

    private fun toggleSideBySideVideo() {
        val sw = switchSideBySideVideo ?: return
        val newValue = !sw.isChecked
        sw.isChecked = newValue
        SideBySideVideoPreferenceManager.setEnabled(this, newValue)
        updateSideBySideVideoSubtitle(newValue)
    }

    private fun updateSideBySideVideoSubtitle(enabled: Boolean) {
        txtSideBySideVideoSubtitle?.text = if (enabled) {
            getString(R.string.settings_side_by_side_video_subtitle_on)
        } else {
            getString(R.string.settings_side_by_side_video_subtitle_off)
        }
    }

    private fun toggleSideBySideVideoShowControlsOnRepeat() {
        val sw = switchSideBySideVideoShowControlsOnRepeat ?: return
        val newValue = !sw.isChecked
        sw.isChecked = newValue
        SideBySideVideoPreferenceManager.setShowControlsOnRepeat(this, newValue)
        updateSideBySideVideoShowControlsOnRepeatSubtitle(newValue)
    }

    private fun updateSideBySideVideoShowControlsOnRepeatSubtitle(enabled: Boolean) {
        txtSideBySideVideoShowControlsOnRepeatSubtitle?.text = if (enabled) {
            getString(R.string.settings_side_by_side_video_show_controls_on_repeat_subtitle_on)
        } else {
            getString(R.string.settings_side_by_side_video_show_controls_on_repeat_subtitle_off)
        }
    }

    private fun toggleAutoSkipOnError() {
        val sw = switchAutoSkipOnError ?: return
        val next = !sw.isChecked
        sw.isChecked = next
        PlayerPreferencesManager.setAutoSkipOnErrorEnabled(this, next)
    }

    private fun toggleAutoplayNext() {
        val sw = switchAutoplayNext ?: return
        val newValue = !sw.isChecked
        sw.isChecked = newValue
        AutoplayPreferenceManager.setEnabled(this, newValue)
        updateAutoplayNextSubtitle(newValue)
    }

    private fun updateAutoplayNextSubtitle(enabled: Boolean) {
        txtAutoplayNextSubtitle?.text = if (enabled) {
            getString(R.string.settings_autoplay_next_subtitle_on)
        } else {
            getString(R.string.settings_autoplay_next_subtitle_off)
        }
    }

    private fun toggleBackgroundVideoMode() {
        val newMode = PlayerPreferencesManager.cycleBackgroundVideoMode(this)
        switchBackgroundVideoMode?.isChecked = newMode == BackgroundVideoMode.PIP
        updateBackgroundVideoSubtitle(newMode)
    }

    private fun updateBackgroundVideoSubtitle(mode: BackgroundVideoMode) {
        txtBackgroundVideoSubtitle?.text = when (mode) {
            BackgroundVideoMode.PIP -> getString(R.string.settings_background_video_subtitle_pip)
            BackgroundVideoMode.AUDIO_ONLY -> getString(R.string.settings_background_video_subtitle_audio)
        }
    }

    private fun toggleMiniPlayer() {
        val sw = switchMiniPlayer ?: return
        val newValue = !sw.isChecked
        sw.isChecked = newValue
        PlayerPreferencesManager.setMiniPlayerEnabled(this, newValue)
        updateMiniPlayerSubtitle(newValue)
    }

    private fun updateMiniPlayerSubtitle(enabled: Boolean) {
        txtMiniPlayerSubtitle?.text = if (enabled) {
            getString(R.string.settings_mini_player_subtitle_on)
        } else {
            getString(R.string.settings_mini_player_subtitle_off)
        }
    }

    private fun toggleResumeAfterInterruption() {
        val sw = switchResumeAfterInterruption ?: return
        val newValue = !sw.isChecked
        sw.isChecked = newValue
        PlayerPreferencesManager.setResumeAfterInterruption(this, newValue)
        updateResumeAfterInterruptionSubtitle(newValue)
    }

    private fun updateResumeAfterInterruptionSubtitle(enabled: Boolean) {
        txtResumeAfterInterruptionSubtitle?.text = if (enabled) {
            getString(R.string.settings_resume_playback_subtitle_on)
        } else {
            getString(R.string.settings_resume_playback_subtitle_off)
        }
    }

    private fun togglePlayerGestures() {
        val sw = switchPlayerGestures ?: return
        val newValue = !sw.isChecked
        sw.isChecked = newValue
        PlayerPreferencesManager.setGesturesEnabled(this, newValue)
    }

    private fun togglePlayerButtonToasts() {
        val sw = switchPlayerButtonToasts ?: return
        val newValue = !sw.isChecked
        sw.isChecked = newValue
        PlayerPreferencesManager.setButtonToastsEnabled(this, newValue)
        updatePlayerButtonToastsSubtitle(newValue)
    }

    private fun updatePlayerButtonToastsSubtitle(enabled: Boolean) {
        txtPlayerButtonToastsSubtitle?.text = if (enabled) {
            getString(R.string.settings_player_toasts_subtitle_on)
        } else {
            getString(R.string.settings_player_toasts_subtitle_off)
        }
    }

    private fun toggleTvPlayerFocusHints() {
        val sw = switchTvPlayerFocusHints ?: return
        val newValue = !sw.isChecked
        sw.isChecked = newValue
        PlayerPreferencesManager.setTvFocusHintsEnabled(this, newValue)
        updateTvPlayerFocusHintsSubtitle(newValue)
    }

    private fun updateTvPlayerFocusHintsSubtitle(enabled: Boolean) {
        txtTvPlayerFocusHintsSubtitle?.text = if (enabled) {
            getString(R.string.settings_tv_player_focus_hints_subtitle_on)
        } else {
            getString(R.string.settings_tv_player_focus_hints_subtitle_off)
        }
    }

    private fun updateSkipLengthSubtitle() {
        txtSkipLengthSubtitle?.text = PlayerPreferencesManager.formatSkipLabel(this)
    }

    private fun updateSubtitleStyleSubtitle() {
        txtSubtitleStyleSubtitle?.text = PlayerPreferencesManager.formatSubtitleStyleSummary(this)
    }

    private fun isMpvBlockedOnDevice(): Boolean =
        PlayerPreferencesManager.isMpvPermanentlyUnsupported(this)

    private fun updateVideoEngineSubtitle() {
        val mpvUnsupported = isMpvBlockedOnDevice()
        val sessionFallback = PlayerPreferencesManager.isMpvSessionFallbackActive()
        val effectiveEngine = PlayerPreferencesManager.getEffectiveVideoEngineType(this)
        val showMpvOptions = !mpvUnsupported && effectiveEngine == VideoEngineType.MPV_PRO
        val showRetest = mpvUnsupported || sessionFallback

        findViewById<View>(R.id.cardVideoEngine)?.apply {
            visibility = View.VISIBLE
            alpha = if (mpvUnsupported && !hasFocus()) 0.5f else 1.0f
            isFocusable = true
            isClickable = true
        }
        findViewById<View>(R.id.dividerMpvRetest)?.visibility = if (showRetest) View.VISIBLE else View.GONE
        findViewById<View>(R.id.cardMpvRetest)?.visibility = if (showRetest) View.VISIBLE else View.GONE
        findViewById<View>(R.id.cardVideoDecoder)?.visibility = if (showMpvOptions) View.VISIBLE else View.GONE
        findViewById<View>(R.id.dividerVideoRenderer)?.visibility = if (showMpvOptions) View.VISIBLE else View.GONE
        findViewById<View>(R.id.cardVideoRenderer)?.visibility = if (showMpvOptions) View.VISIBLE else View.GONE
        findViewById<View>(R.id.dividerMpvQualityProfile)?.visibility = if (showMpvOptions) View.VISIBLE else View.GONE
        findViewById<View>(R.id.cardMpvQualityProfile)?.visibility = if (showMpvOptions) View.VISIBLE else View.GONE
        findViewById<View>(R.id.dividerMpvInterpolation)?.visibility = if (showMpvOptions) View.VISIBLE else View.GONE
        findViewById<View>(R.id.cardMpvInterpolation)?.visibility = if (showMpvOptions) View.VISIBLE else View.GONE
        findViewById<View>(R.id.dividerMpvConfEditor)?.visibility = if (showMpvOptions) View.VISIBLE else View.GONE
        findViewById<View>(R.id.cardMpvConfEditor)?.visibility = if (showMpvOptions) View.VISIBLE else View.GONE

        val tv = txtVideoEngineSubtitle ?: return
        tv.text = when {
            mpvUnsupported -> getString(R.string.player_engine_mpv_unsupported)
            sessionFallback -> getString(
                R.string.player_mpv_transient_fallback,
                MpvNativeBridge.sanitizeReasonForUi(PlayerPreferencesManager.lastMpvSessionFallbackReason)
            )
            effectiveEngine == VideoEngineType.MPV_PRO || effectiveEngine == VideoEngineType.AUTO ->
                getString(R.string.player_engine_mpv_pro)
            else -> getString(R.string.player_engine_standard)
        }
    }

    private fun updateVideoDecoderSubtitle() {
        val tv = txtVideoDecoderSubtitle ?: return
        tv.text = when (PlayerPreferencesManager.getDecoderMode(this)) {
            DecoderMode.AUTO -> getString(R.string.player_decoder_auto)
            DecoderMode.HW -> getString(R.string.player_decoder_hw)
            DecoderMode.HW_PLUS -> getString(R.string.player_decoder_hw_plus)
            DecoderMode.SW -> getString(R.string.player_decoder_sw)
        }
    }

    private fun updateVideoRendererSubtitle() {
        val tv = txtVideoRendererSubtitle ?: return
        tv.text = getString(PlayerPreferencesManager.getRendererLabelRes(PlayerPreferencesManager.getMpvRendererMode(this)))
    }

    private fun updateMpvQualityProfileSubtitle() {
        val tv = txtMpvQualityProfileSubtitle ?: return
        tv.text = getString(PlayerPreferencesManager.getQualityProfileLabelRes(PlayerPreferencesManager.getMpvQualityProfile(this)))
    }

    private fun showMpvConfEditorDialog() {
        val layoutRes = if (isTv) R.layout.dialog_mpv_conf_editor_tv else R.layout.dialog_mpv_conf_editor
        val dialogView = LayoutInflater.from(this).inflate(layoutRes, null)
        val edtConf = dialogView.findViewById<com.google.android.material.textfield.TextInputEditText>(R.id.edtMpvConf)
        val btnReset = dialogView.findViewById<Button>(R.id.btnResetMpvConf)
        val btnCancel = dialogView.findViewById<Button>(R.id.btnCancelMpvConf)
        val btnSave = dialogView.findViewById<Button>(R.id.btnSaveMpvConf)

        val confDir = java.io.File(filesDir, "mpv_config").apply { if (!exists()) mkdirs() }
        val confFile = java.io.File(confDir, "mpv.conf")
        if (confFile.isFile && confFile.length() <= 64L * 1024L) {
            edtConf.setText(runCatching { confFile.readText() }.getOrDefault(""))
        }

        val dialog = MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(dialogView)
            .setCancelable(true)
            .create()
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        btnReset.setOnClickListener {
            runCatching { if (confFile.exists()) confFile.delete() }
            edtConf.setText("")
            Toast.makeText(this, getString(R.string.player_mpv_conf_saved), Toast.LENGTH_SHORT).show()
            dialog.dismiss()
        }
        btnCancel.setOnClickListener { dialog.dismiss() }
        btnSave.setOnClickListener {
            val text = edtConf.text?.toString() ?: ""
            if (!ShaderManifestCodec.isValidMpvConfText(text)) {
                Toast.makeText(this, getString(R.string.player_mpv_conf_too_large), Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            if (text.isBlank()) {
                runCatching { if (confFile.exists()) confFile.delete() }
            } else {
                confFile.writeText(text)
            }
            Toast.makeText(this, getString(R.string.player_mpv_conf_saved), Toast.LENGTH_SHORT).show()
            dialog.dismiss()
        }

        if (isTv) {
            setupTvCardFocus(btnReset)
            setupTvCardFocus(btnCancel)
            setupTvCardFocus(btnSave)
        }
        dialog.show()
        if (isTv) {
            btnSave.post { btnSave.requestFocus() }
        }
    }

    private fun updateResumeBehaviorSubtitle() {
        val tv = txtResumeBehaviorSubtitle ?: return
        tv.text = when (PlayerPreferencesManager.getResumeBehavior(this)) {
            ResumeBehavior.ALWAYS -> getString(R.string.settings_resume_always)
            ResumeBehavior.ASK -> getString(R.string.settings_resume_ask)
            ResumeBehavior.NEVER -> getString(R.string.settings_resume_never)
        }
    }

    private fun showSkipLengthDialog() {
        val layoutRes = if (isTv) R.layout.dialog_skip_length_tv else R.layout.dialog_skip_length
        val dialogView = LayoutInflater.from(this).inflate(layoutRes, null)
        val currentSeconds = PlayerPreferencesManager.getSkipLengthSeconds(this)

        val dialog = MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(dialogView)
            .create()
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        val options = listOf(
            Triple(R.id.btnSkip3s, R.id.checkSkip3s, 3),
            Triple(R.id.btnSkip5s, R.id.checkSkip5s, 5),
            Triple(R.id.btnSkip10s, R.id.checkSkip10s, 10),
            Triple(R.id.btnSkip20s, R.id.checkSkip20s, 20),
            Triple(R.id.btnSkip30s, R.id.checkSkip30s, 30),
            Triple(R.id.btnSkipDisable, R.id.checkSkipDisable, PlayerPreferencesManager.SKIP_DISABLED)
        )

        var defaultFocusView: View? = null
        options.forEach { (btnId, checkId, seconds) ->
            val btn = dialogView.findViewById<View>(btnId)
            val check = dialogView.findViewById<ImageView>(checkId)
            val isSelected = currentSeconds == seconds
            check?.visibility = if (isSelected) View.VISIBLE else View.GONE
            if (isSelected) defaultFocusView = btn

            btn?.setOnClickListener {
                dialog.dismiss()
                PlayerPreferencesManager.setSkipLengthSeconds(this, seconds)
                updateSkipLengthSubtitle()
                val label = PlayerPreferencesManager.formatSkipLabel(this)
                Toast.makeText(this, getString(R.string.skip_length_toast_set, label), Toast.LENGTH_SHORT).show()
            }

            if (isTv && btn != null) {
                setupTvCardFocus(btn)
            }
        }

        dialogView.findViewById<View>(R.id.btnCancel)?.setOnClickListener { dialog.dismiss() }
        dialog.show()

        if (isTv) {
            (defaultFocusView ?: dialogView.findViewById(R.id.btnSkip10s))?.requestFocus()
        }
    }

    private fun applySettingsCardIcons() {
        data class CardIcon(val cardId: Int, val iconId: String, val defaultRes: Int)
        val cardIcons = listOf(
            CardIcon(R.id.cardSideBySideVideo, "settings_side_by_side_video", R.drawable.ic_play),
            CardIcon(R.id.cardSideBySideVideoShowControlsOnRepeat, "settings_side_by_side_video_show_controls_on_repeat", R.drawable.ic_repeat),
            CardIcon(R.id.cardAutoplayNext, "settings_autoplay_next", R.drawable.ic_play),
            CardIcon(R.id.cardBackgroundVideoMode, "settings_background_video", R.drawable.ic_play),
            CardIcon(R.id.cardMiniPlayer, "settings_mini_player", R.drawable.ic_list_view_custom),
            CardIcon(R.id.cardPlayerGestures, "settings_player_gestures", R.drawable.ic_tune),
            CardIcon(R.id.cardPlayerButtonToasts, "settings_player_button_toasts", R.drawable.ic_notifications),
            CardIcon(R.id.cardResumeAfterInterruption, "settings_resume_interruption", R.drawable.ic_phone),
            CardIcon(R.id.cardSkipLength, "settings_skip_length", R.drawable.ic_skip_forward),
            CardIcon(R.id.cardControlsTimeout, "settings_controls_timeout", R.drawable.ic_controls_timeout),
            CardIcon(R.id.cardSubtitleStyle, "settings_subtitle_style", R.drawable.ic_subtitles),
            CardIcon(R.id.cardVideoEngine, "media_engine", R.drawable.ic_player_engine),
            CardIcon(R.id.cardMpvRetest, "media_engine", R.drawable.ic_player_engine),
            CardIcon(R.id.cardVideoDecoder, "media_tuning", R.drawable.ic_player_tuning),
            CardIcon(R.id.cardVideoRenderer, "media_shaders", R.drawable.ic_player_shaders),
            CardIcon(R.id.cardMpvQualityProfile, "media_shaders", R.drawable.ic_player_shaders),
            CardIcon(R.id.cardMpvInterpolation, "media_tuning", R.drawable.ic_player_frame_step),
            CardIcon(R.id.cardMpvConfEditor, "media_tuning", R.drawable.ic_player_tuning),
            CardIcon(R.id.cardResumeBehavior, "media_history", R.drawable.ic_player_history),
            CardIcon(R.id.cardPlaybackHistory, "media_history", R.drawable.ic_player_history),
            CardIcon(R.id.cardCustomizePlayerControls, "media_more", R.drawable.ic_player_more),
            CardIcon(R.id.cardTvPlayerFocusHints, "settings_tv_player_focus_hints", R.drawable.ic_control_focus_labels)
        )
        for (card in cardIcons) {
            val container = findViewById<ViewGroup>(card.cardId) ?: continue
            val iconView = findIconImageView(container) ?: continue
            IconCustomizationManager.applyToView(this, iconView, card.iconId, card.defaultRes)
        }
    }

    private fun findIconImageView(group: ViewGroup): ImageView? {
        for (i in 0 until group.childCount) {
            val child = group.getChildAt(i)
            if (child is ImageView && child.id != R.id.imgExpandArrow && child.id != R.id.btnBack) {
                return child
            } else if (child is ViewGroup) {
                val found = findIconImageView(child)
                if (found != null) return found
            }
        }
        return null
    }

    private fun setupTvFocusForGroups() {
        val groupIds = intArrayOf(R.id.cardGroupMediaPlayback, R.id.cardGroupPlayerControls)
        for (groupId in groupIds) {
            val cardGroup = findViewById<MaterialCardView>(groupId) ?: continue
            val container = cardGroup.getChildAt(0) as? ViewGroup ?: continue
            for (i in 0 until container.childCount) {
                val row = container.getChildAt(i)
                if (row.isFocusable) {
                    setupTvCardFocus(row)
                }
            }
        }
    }

    private fun setupTvCardFocus(card: View) {
        val colors = TvFocusHelper.colors(this)
        val transparent = Color.TRANSPARENT
        val primaryText = getColor(R.color.tv_text_primary)
        val secondText = getColor(R.color.tv_text_secondary)
        val iconTint = getColor(R.color.tv_icon_tint)

        card.setOnFocusChangeListener { _, hasFocus ->
            if (card.id == R.id.cardVideoEngine && isMpvBlockedOnDevice()) {
                card.alpha = if (hasFocus) 1.0f else 0.5f
            }
            if (card is MaterialCardView) {
                TvFocusHelper.applyCardFocus(card, colors, hasFocus)
            } else {
                TvFocusHelper.applyMarker(card, hasFocus)
                card.setBackgroundColor(if (hasFocus) colors.fill else transparent)
            }
            if (hasFocus) {
                setChildTextColors(card, colors.onFill)
                setChildImageTints(card, colors.onFill)
            } else {
                setChildTextColorsTwo(card, primaryText, secondText)
                setChildImageTints(card, iconTint)
            }
        }
    }

    private fun setChildImageTints(view: View, color: Int) {
        if (view is ImageView && view.id != R.id.btnBack) {
            view.imageTintList = ColorStateList.valueOf(color)
            return
        }
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) setChildImageTints(view.getChildAt(i), color)
        }
    }

    private fun setChildTextColors(view: View, color: Int) {
        if (view is Button) return
        if (view is TextView) {
            view.setTextColor(color)
            return
        }
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) setChildTextColors(view.getChildAt(i), color)
        }
    }

    private fun setChildTextColorsTwo(view: View, primary: Int, secondary: Int) {
        if (view is Button) return
        if (view is TextView) {
            view.setTextColor(if (view.textSize > resources.displayMetrics.scaledDensity * 15) primary else secondary)
            return
        }
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) setChildTextColorsTwo(view.getChildAt(i), primary, secondary)
        }
    }
}
