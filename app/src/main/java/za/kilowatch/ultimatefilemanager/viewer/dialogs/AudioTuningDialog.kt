package za.kilowatch.ultimatefilemanager.viewer.dialogs

import android.widget.LinearLayout
import com.google.android.material.button.MaterialButton
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.settings.PlayerPreferencesManager
import za.kilowatch.ultimatefilemanager.viewer.engine.EqPreset

/**
 * Audio Tuning panel: Volume Boost (100%–200%) and 5-band Equalizer with presets.
 */
class AudioTuningDialog : BasePlayerPanelDialog() {

    var onVolumeBoostChanged: ((Int) -> Unit)? = null
    var onEqualizerChanged: ((Boolean, IntArray) -> Unit)? = null
    var onPitchCorrectionChanged: ((Boolean) -> Unit)? = null

    override fun panelTitle(): String = getString(R.string.player_action_audio_tuning)

    override fun buildContent(container: LinearLayout, footer: LinearLayout) {
        val ctx = requireContext()
        var boostPercent = if (PlayerPreferencesManager.isVolumeBoostEnabled(ctx)) {
            PlayerPreferencesManager.getVolumeBoostPercent(ctx)
        } else 100
        var eqEnabled = PlayerPreferencesManager.isEqEnabled(ctx)
        var eqPreset = PlayerPreferencesManager.getEqPreset(ctx)
        val bands = PlayerPreferencesManager.getEqBandLevels(ctx)
        var pitchCorrection = PlayerPreferencesManager.isAudioPitchCorrectionEnabled(ctx)

        // Volume boost
        addSectionHeader(container, getString(R.string.player_volume_boost_title))
        val setBoost = addSliderOrStepper(
            container = container,
            label = getString(R.string.player_volume_boost_title),
            min = 100,
            max = 200,
            step = 10,
            initialValue = boostPercent,
            valueFormatter = { "$it%" }
        ) { v ->
            boostPercent = v
            PlayerPreferencesManager.setVolumeBoostEnabled(ctx, v > 100)
            PlayerPreferencesManager.setVolumeBoostPercent(ctx, v)
            onVolumeBoostChanged?.invoke(v)
        }

        // Equalizer toggle
        addSectionHeader(container, getString(R.string.player_eq_title))
        lateinit var eqToggleBtn: android.view.View
        eqToggleBtn = addActionRow(
            container,
            getString(R.string.player_eq_title),
            if (eqEnabled) getString(R.string.player_state_enabled) else getString(R.string.player_state_disabled),
            selected = eqEnabled
        ) {
            eqEnabled = !eqEnabled
            PlayerPreferencesManager.setEqEnabled(ctx, eqEnabled)
            onEqualizerChanged?.invoke(eqEnabled, bands)
            eqToggleBtn.isSelected = eqEnabled
            (eqToggleBtn as? MaterialButton)?.text =
                "${getString(R.string.player_eq_title)}  •  ${if (eqEnabled) getString(R.string.player_state_enabled) else getString(R.string.player_state_disabled)}"
        }

        fun refreshEqToggleUi() {
            eqToggleBtn.isSelected = eqEnabled
            (eqToggleBtn as? MaterialButton)?.text =
                "${getString(R.string.player_eq_title)}  •  ${if (eqEnabled) getString(R.string.player_state_enabled) else getString(R.string.player_state_disabled)}"
        }

        // Presets
        val presets = EqPreset.entries
        val bandLabels = arrayOf("60 Hz", "230 Hz", "910 Hz", "3.6 kHz", "14 kHz")
        val bandUpdaters = ArrayList<(Int) -> Unit>()

        val presetChips = addChipRow(container, presets.map { formatPresetName(it) to (it == eqPreset) }) {}
        presetChips.forEachIndexed { idx, btn ->
            btn.setOnClickListener {
                eqPreset = presets[idx]
                presetChips.forEachIndexed { j, b -> b.isSelected = (j == idx) }
                PlayerPreferencesManager.setEqPreset(ctx, eqPreset)
                if (eqPreset != EqPreset.CUSTOM) {
                    val presetBands = eqPreset.bandsDbCopy()
                    for (i in 0 until 5) {
                        bands[i] = presetBands[i]
                        bandUpdaters.getOrNull(i)?.invoke(bands[i])
                    }
                    PlayerPreferencesManager.setEqBandLevels(ctx, bands)
                }
                if (!eqEnabled && eqPreset != EqPreset.FLAT) {
                    eqEnabled = true
                    PlayerPreferencesManager.setEqEnabled(ctx, true)
                    refreshEqToggleUi()
                }
                onEqualizerChanged?.invoke(eqEnabled, bands)
            }
        }

        // 5-band sliders / steppers
        for (i in 0 until 5) {
            val updater = addSliderOrStepper(
                container = container,
                label = bandLabels[i],
                min = -12,
                max = 12,
                step = 1,
                initialValue = bands[i],
                valueFormatter = { if (it > 0) "+$it dB" else "$it dB" }
            ) { v ->
                bands[i] = v
                eqPreset = EqPreset.CUSTOM
                PlayerPreferencesManager.setEqPreset(ctx, EqPreset.CUSTOM)
                PlayerPreferencesManager.setEqBandLevels(ctx, bands)
                presetChips.forEachIndexed { j, b -> b.isSelected = (presets[j] == EqPreset.CUSTOM) }
                if (!eqEnabled) {
                    eqEnabled = true
                    PlayerPreferencesManager.setEqEnabled(ctx, true)
                    refreshEqToggleUi()
                }
                onEqualizerChanged?.invoke(eqEnabled, bands)
            }
            bandUpdaters.add(updater)
        }

        addSectionHeader(container, getString(R.string.player_pitch_correction_title))
        lateinit var pitchRow: android.view.View
        fun refreshPitchToggleUi() {
            pitchRow.isSelected = pitchCorrection
            (pitchRow as? MaterialButton)?.text =
                "${getString(R.string.player_pitch_correction_title)}  •  ${if (pitchCorrection) getString(R.string.player_state_enabled) else getString(R.string.player_state_disabled)}"
        }
        pitchRow = addActionRow(
            container,
            getString(R.string.player_pitch_correction_title),
            if (pitchCorrection) getString(R.string.player_state_enabled) else getString(R.string.player_state_disabled),
            selected = pitchCorrection
        ) {
            pitchCorrection = !pitchCorrection
            PlayerPreferencesManager.setAudioPitchCorrectionEnabled(ctx, pitchCorrection)
            onPitchCorrectionChanged?.invoke(pitchCorrection)
            refreshPitchToggleUi()
        }

        addActionRow(footer, getString(R.string.player_reset_defaults)) {
            boostPercent = 100
            eqEnabled = false
            eqPreset = EqPreset.FLAT
            pitchCorrection = true
            for (i in 0 until 5) {
                bands[i] = 0
                bandUpdaters.getOrNull(i)?.invoke(0)
            }
            setBoost(100)
            PlayerPreferencesManager.setVolumeBoostEnabled(ctx, false)
            PlayerPreferencesManager.setVolumeBoostPercent(ctx, 100)
            PlayerPreferencesManager.setEqEnabled(ctx, false)
            PlayerPreferencesManager.setEqPreset(ctx, EqPreset.FLAT)
            PlayerPreferencesManager.setEqBandLevels(ctx, bands)
            PlayerPreferencesManager.setAudioPitchCorrectionEnabled(ctx, true)
            presetChips.forEachIndexed { j, b -> b.isSelected = (j == 0) }
            refreshEqToggleUi()
            refreshPitchToggleUi()
            onVolumeBoostChanged?.invoke(100)
            onEqualizerChanged?.invoke(false, bands)
            onPitchCorrectionChanged?.invoke(true)
        }
    }

    private fun formatPresetName(preset: EqPreset): String = when (preset) {
        EqPreset.FLAT -> getString(R.string.player_eq_flat)
        EqPreset.BASS_BOOST -> getString(R.string.player_eq_bass)
        EqPreset.VOCAL -> getString(R.string.player_eq_vocal)
        EqPreset.CINEMA -> getString(R.string.player_eq_cinema)
        EqPreset.NIGHT -> getString(R.string.player_eq_night)
        EqPreset.CUSTOM -> getString(R.string.player_eq_custom)
    }
}
