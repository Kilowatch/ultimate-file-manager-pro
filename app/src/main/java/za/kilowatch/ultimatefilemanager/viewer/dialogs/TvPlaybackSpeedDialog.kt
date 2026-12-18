package za.kilowatch.ultimatefilemanager.viewer.dialogs

import android.widget.LinearLayout
import za.kilowatch.ultimatefilemanager.R
import java.util.Locale
import kotlin.math.abs

/**
 * Android TV playback speed picker panel extending [BasePlayerPanelDialog].
 *
 * Extracted as a public top-level class with a public no-argument constructor so
 * [androidx.fragment.app.FragmentTransaction] can safely manage instance state.
 */
class TvPlaybackSpeedDialog : BasePlayerPanelDialog() {

    var currentSpeed: Float = 1.0f
    var onSpeedSelected: ((Float) -> Unit)? = null

    override fun panelTitle(): String = getString(R.string.player_action_speed)

    override fun buildContent(container: LinearLayout, footer: LinearLayout) {
        val options = PRESETS.map { speed ->
            String.format(Locale.US, "%.2fx", speed) to (abs(speed - currentSpeed) < 0.01f)
        }
        addChipRow(container, options) { idx ->
            onSpeedSelected?.invoke(PRESETS[idx])
            dismiss()
        }
    }

    companion object {
        const val TAG = "TvSpeedPicker"
        val PRESETS = listOf(0.25f, 0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 1.75f, 2.0f, 2.5f, 3.0f, 4.0f)
    }
}
