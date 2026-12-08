package za.kilowatch.ultimatefilemanager.viewer.dialogs

import android.widget.LinearLayout
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.settings.PlayerPreferencesManager
import za.kilowatch.ultimatefilemanager.viewer.engine.HdrToneMappingMode
import za.kilowatch.ultimatefilemanager.viewer.engine.PictureSettings

/**
 * Real-time Video & Picture Tuning panel: Brightness, Contrast, Saturation, Gamma, Hue,
 * HDR-to-SDR Tone-Mapping, and Debanding (Mobile sliders / Android TV D-pad steppers).
 */
class VideoTuningDialog : BasePlayerPanelDialog() {

    var onPictureChanged: ((PictureSettings) -> Unit)? = null
    var onHdrModeChanged: ((HdrToneMappingMode) -> Unit)? = null
    var onDebandChanged: ((Boolean) -> Unit)? = null

    override fun panelTitle(): String = getString(R.string.player_action_video_tuning)

    override fun buildContent(container: LinearLayout, footer: LinearLayout) {
        val ctx = requireContext()
        var settings = PlayerPreferencesManager.getPictureSettings(ctx)
        var hdrMode = PlayerPreferencesManager.getHdrToneMappingMode(ctx)
        var deband = PlayerPreferencesManager.isDebandEnabled(ctx)

        addSectionHeader(container, getString(R.string.player_picture_adjustments))
        val setBrightness = addSliderOrStepper(container, getString(R.string.player_pic_brightness), -100, 100, 5, settings.brightness) { v ->
            settings = settings.copy(brightness = v)
            PlayerPreferencesManager.setPictureSettings(ctx, settings)
            onPictureChanged?.invoke(settings)
        }
        val setContrast = addSliderOrStepper(container, getString(R.string.player_pic_contrast), -100, 100, 5, settings.contrast) { v ->
            settings = settings.copy(contrast = v)
            PlayerPreferencesManager.setPictureSettings(ctx, settings)
            onPictureChanged?.invoke(settings)
        }
        val setSaturation = addSliderOrStepper(container, getString(R.string.player_pic_saturation), -100, 100, 5, settings.saturation) { v ->
            settings = settings.copy(saturation = v)
            PlayerPreferencesManager.setPictureSettings(ctx, settings)
            onPictureChanged?.invoke(settings)
        }
        val setGamma = addSliderOrStepper(container, getString(R.string.player_pic_gamma), -100, 100, 5, settings.gamma) { v ->
            settings = settings.copy(gamma = v)
            PlayerPreferencesManager.setPictureSettings(ctx, settings)
            onPictureChanged?.invoke(settings)
        }
        val setHue = addSliderOrStepper(container, getString(R.string.player_pic_hue), -100, 100, 5, settings.hue) { v ->
            settings = settings.copy(hue = v)
            PlayerPreferencesManager.setPictureSettings(ctx, settings)
            onPictureChanged?.invoke(settings)
        }

        addSectionHeader(container, getString(R.string.player_hdr_tone_mapping))
        val hdrModes = HdrToneMappingMode.entries
        val hdrChips = addChipRow(container, hdrModes.map { it.name.replace('_', '.') to (it == hdrMode) }) { idx ->
            hdrMode = hdrModes[idx]
            PlayerPreferencesManager.setHdrToneMappingMode(ctx, hdrMode)
            onHdrModeChanged?.invoke(hdrMode)
        }
        hdrChips.forEachIndexed { idx, btn ->
            btn.setOnClickListener {
                hdrMode = hdrModes[idx]
                hdrChips.forEachIndexed { j, b -> b.isSelected = (j == idx) }
                PlayerPreferencesManager.setHdrToneMappingMode(ctx, hdrMode)
                onHdrModeChanged?.invoke(hdrMode)
            }
        }

        addSectionHeader(container, getString(R.string.player_deband_title))
        lateinit var debandRow: android.view.View
        debandRow = addActionRow(
            container,
            getString(R.string.player_deband_title),
            if (deband) getString(R.string.player_state_enabled) else getString(R.string.player_state_disabled),
            selected = deband
        ) {
            deband = !deband
            PlayerPreferencesManager.setDebandEnabled(ctx, deband)
            onDebandChanged?.invoke(deband)
            debandRow.isSelected = deband
            (debandRow as? com.google.android.material.button.MaterialButton)?.text =
                "${getString(R.string.player_deband_title)}  •  ${if (deband) getString(R.string.player_state_enabled) else getString(R.string.player_state_disabled)}"
        }

        addActionRow(footer, getString(R.string.player_reset_defaults)) {
            settings = PictureSettings()
            hdrMode = HdrToneMappingMode.AUTO
            deband = false
            PlayerPreferencesManager.setPictureSettings(ctx, settings)
            PlayerPreferencesManager.setHdrToneMappingMode(ctx, hdrMode)
            PlayerPreferencesManager.setDebandEnabled(ctx, false)
            setBrightness(0); setContrast(0); setSaturation(0); setGamma(0); setHue(0)
            hdrChips.forEachIndexed { j, b -> b.isSelected = (j == 0) }
            debandRow.isSelected = false
            (debandRow as? com.google.android.material.button.MaterialButton)?.text =
                "${getString(R.string.player_deband_title)}  •  ${getString(R.string.player_state_disabled)}"
            onPictureChanged?.invoke(settings)
            onHdrModeChanged?.invoke(hdrMode)
            onDebandChanged?.invoke(false)
        }
    }
}
