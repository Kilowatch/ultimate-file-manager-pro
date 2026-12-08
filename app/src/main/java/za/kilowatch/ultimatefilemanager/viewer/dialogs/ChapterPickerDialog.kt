package za.kilowatch.ultimatefilemanager.viewer.dialogs

import android.widget.LinearLayout
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.viewer.engine.ChapterInfo

/**
 * Embedded chapter list picker with active-chapter highlight and one-click jump.
 */
class ChapterPickerDialog : BasePlayerPanelDialog() {

    var chapters: List<ChapterInfo> = emptyList()
    var currentPositionMs: Long = 0L
    var onChapterSelected: ((ChapterInfo) -> Unit)? = null

    override fun panelTitle(): String = getString(R.string.player_action_chapters)

    override fun buildContent(container: LinearLayout, footer: LinearLayout) {
        if (chapters.isEmpty()) {
            addSectionHeader(container, getString(R.string.player_chapters_none))
            return
        }
        val activeIdx = chapters.indexOfLast { it.startTimeMs <= currentPositionMs }.coerceAtLeast(0)
        chapters.forEachIndexed { idx, ch ->
            addActionRow(
                container = container,
                title = "${idx + 1}. ${ch.title}",
                subtitle = formatTime(ch.startTimeMs),
                selected = (idx == activeIdx)
            ) {
                onChapterSelected?.invoke(ch)
                dismiss()
            }
        }
    }

    private fun formatTime(ms: Long): String {
        val totalSec = (ms / 1000L).coerceAtLeast(0L)
        val h = totalSec / 3600L
        val m = (totalSec % 3600L) / 60L
        val s = totalSec % 60L
        return if (h > 0L) String.format(java.util.Locale.US, "%d:%02d:%02d", h, m, s)
        else String.format(java.util.Locale.US, "%02d:%02d", m, s)
    }
}
