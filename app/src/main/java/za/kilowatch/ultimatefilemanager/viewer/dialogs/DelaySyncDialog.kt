package za.kilowatch.ultimatefilemanager.viewer.dialogs

import android.widget.LinearLayout
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.viewer.engine.PlaybackControlMath

/**
 * Real-time Audio Delay & Subtitle Delay synchronization panel (±50ms / ±500ms, clamped ±10s).
 */
class DelaySyncDialog : BasePlayerPanelDialog() {

    var initialAudioDelayMs: Long = 0L
    var initialSubDelayMs: Long = 0L
    var supportsAudioDelay: Boolean = true
    var onAudioDelayChanged: ((Long) -> Unit)? = null
    var onSubDelayChanged: ((Long) -> Unit)? = null

    private var audioDelayMs: Long = 0L
    private var subDelayMs: Long = 0L

    override fun panelTitle(): String = getString(R.string.player_delay_sync_title)

    override fun buildContent(container: LinearLayout, footer: LinearLayout) {
        audioDelayMs = initialAudioDelayMs
        subDelayMs = initialSubDelayMs

        // Subtitle delay
        addSectionHeader(container, getString(R.string.player_subtitle_delay_label))
        val updateSub = addSliderOrStepper(
            container = container,
            label = getString(R.string.player_subtitle_delay_label),
            min = PlaybackControlMath.MIN_DELAY_MS.toInt(),
            max = PlaybackControlMath.MAX_DELAY_MS.toInt(),
            step = PlaybackControlMath.DELAY_STEP_FINE_MS.toInt(),
            initialValue = subDelayMs.toInt(),
            valueFormatter = { formatMs(it.toLong()) }
        ) { newVal ->
            subDelayMs = PlaybackControlMath.clampDelayMs(newVal.toLong())
            onSubDelayChanged?.invoke(subDelayMs)
        }
        addChipRow(
            container,
            listOf("-500 ms" to false, "-50 ms" to false, "0 ms" to false, "+50 ms" to false, "+500 ms" to false)
        ) { idx ->
            subDelayMs = when (idx) {
                0 -> PlaybackControlMath.stepDelayMs(subDelayMs, -500L)
                1 -> PlaybackControlMath.stepDelayMs(subDelayMs, -50L)
                2 -> 0L
                3 -> PlaybackControlMath.stepDelayMs(subDelayMs, 50L)
                else -> PlaybackControlMath.stepDelayMs(subDelayMs, 500L)
            }
            updateSub(subDelayMs.toInt())
            onSubDelayChanged?.invoke(subDelayMs)
        }

        // Audio delay
        addSectionHeader(
            container,
            if (supportsAudioDelay) getString(R.string.player_audio_delay_label)
            else "${getString(R.string.player_audio_delay_label)} (${getString(R.string.player_mpv_only_badge)})"
        )
        if (supportsAudioDelay) {
            val updateAudio = addSliderOrStepper(
                container = container,
                label = getString(R.string.player_audio_delay_label),
                min = PlaybackControlMath.MIN_DELAY_MS.toInt(),
                max = PlaybackControlMath.MAX_DELAY_MS.toInt(),
                step = PlaybackControlMath.DELAY_STEP_FINE_MS.toInt(),
                initialValue = audioDelayMs.toInt(),
                valueFormatter = { formatMs(it.toLong()) }
            ) { newVal ->
                audioDelayMs = PlaybackControlMath.clampDelayMs(newVal.toLong())
                onAudioDelayChanged?.invoke(audioDelayMs)
            }
            addChipRow(
                container,
                listOf("-500 ms" to false, "-50 ms" to false, "0 ms" to false, "+50 ms" to false, "+500 ms" to false)
            ) { idx ->
                audioDelayMs = when (idx) {
                    0 -> PlaybackControlMath.stepDelayMs(audioDelayMs, -500L)
                    1 -> PlaybackControlMath.stepDelayMs(audioDelayMs, -50L)
                    2 -> 0L
                    3 -> PlaybackControlMath.stepDelayMs(audioDelayMs, 50L)
                    else -> PlaybackControlMath.stepDelayMs(audioDelayMs, 500L)
                }
                updateAudio(audioDelayMs.toInt())
                onAudioDelayChanged?.invoke(audioDelayMs)
            }
        }
    }

    private fun formatMs(ms: Long): String = if (ms > 0) "+$ms ms" else "$ms ms"
}
