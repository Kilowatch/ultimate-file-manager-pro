package za.kilowatch.ultimatefilemanager.viewer.dialogs

import android.widget.LinearLayout
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.viewer.tools.SleepTimerEngine
import za.kilowatch.ultimatefilemanager.viewer.tools.SleepTimerMode
import za.kilowatch.ultimatefilemanager.viewer.tools.SleepTimerState

/**
 * In-player Sleep Timer dialog (15m, 30m, 45m, 60m, End of Video, +10m Extend, Cancel).
 */
class SleepTimerDialog : BasePlayerPanelDialog() {

    var currentState: SleepTimerState = SleepTimerState()
    var onStartMinutes: ((Int) -> Unit)? = null
    var onStartEndOfMedia: (() -> Unit)? = null
    var onExtendMinutes: ((Int) -> Unit)? = null
    var onCancelTimer: (() -> Unit)? = null

    override fun panelTitle(): String = getString(R.string.player_action_sleep_timer)

    override fun panelSubtitle(): String? = when (currentState.mode) {
        SleepTimerMode.COUNTDOWN -> getString(
            R.string.player_sleep_timer_remaining,
            SleepTimerEngine.formatRemaining(currentState.remainingMs)
        )
        SleepTimerMode.END_OF_MEDIA -> getString(R.string.player_sleep_timer_end_of_video)
        SleepTimerMode.OFF -> null
    }

    override fun buildContent(container: LinearLayout, footer: LinearLayout) {
        addSectionHeader(container, getString(R.string.player_sleep_timer_presets))
        val presets = listOf(15, 30, 45, 60, 90)
        addChipRow(container, presets.map { "${it}m" to false }) { idx ->
            onStartMinutes?.invoke(presets[idx])
            dismiss()
        }

        addActionRow(
            container,
            getString(R.string.player_sleep_timer_end_of_video),
            selected = currentState.mode == SleepTimerMode.END_OF_MEDIA
        ) {
            onStartEndOfMedia?.invoke()
            dismiss()
        }

        if (currentState.mode == SleepTimerMode.COUNTDOWN) {
            addActionRow(footer, getString(R.string.player_sleep_timer_extend_10m)) {
                onExtendMinutes?.invoke(10)
                dismiss()
            }
        }
        if (currentState.isActive) {
            addActionRow(footer, getString(R.string.player_sleep_timer_cancel)) {
                onCancelTimer?.invoke()
                dismiss()
            }
        }
    }
}
