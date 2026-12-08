package za.kilowatch.ultimatefilemanager.viewer.dialogs

import android.widget.LinearLayout
import android.widget.Toast
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.viewer.history.PlaybackHistoryEntity
import za.kilowatch.ultimatefilemanager.viewer.history.PlaybackHistoryRepository
import java.io.File

/**
 * Dedicated Playback History panel (capped at last 100 videos):
 * resume any item, remove individual entries, handle deleted local files, or clear all.
 */
class PlaybackHistoryDialog : BasePlayerPanelDialog() {

    var onResumeEntry: ((PlaybackHistoryEntity) -> Unit)? = null

    private var bodyContainer: LinearLayout? = null

    override fun panelTitle(): String = getString(R.string.player_action_history)

    override fun buildContent(container: LinearLayout, footer: LinearLayout) {
        bodyContainer = container
        loadHistory()

        addActionRow(footer, getString(R.string.player_history_clear_all)) {
            val repo = PlaybackHistoryRepository(requireContext())
            lifecycleScope.launch(Dispatchers.IO) {
                repo.clearAll()
                withContext(Dispatchers.Main) {
                    if (isAdded) loadHistory()
                }
            }
        }
    }

    private fun loadHistory() {
        val ctx = context ?: return
        val repo = PlaybackHistoryRepository(ctx)
        lifecycleScope.launch(Dispatchers.IO) {
            val items = repo.getRecentHistory()
            withContext(Dispatchers.Main) {
                if (!isAdded) return@withContext
                renderItems(items, repo)
            }
        }
    }

    private fun renderItems(items: List<PlaybackHistoryEntity>, repo: PlaybackHistoryRepository) {
        val container = bodyContainer ?: return
        container.removeAllViews()
        if (items.isEmpty()) {
            addSectionHeader(container, getString(R.string.player_history_empty))
            return
        }
        items.forEach { entry ->
            val progressText = if (entry.completed) {
                getString(R.string.player_history_completed)
            } else {
                "${formatTime(entry.lastPositionMs)} / ${formatTime(entry.durationMs)}"
            }
            val sourceTag = if (entry.shareId != null) {
                getString(R.string.player_history_network_badge)
            } else {
                getString(R.string.player_history_local_badge)
            }
            addActionRow(
                container = container,
                title = entry.title,
                subtitle = "$sourceTag • $progressText"
            ) {
                lifecycleScope.launch(Dispatchers.IO) {
                    val missing = entry.shareId == null &&
                        !entry.path.startsWith("content://") &&
                        !File(entry.path).exists()
                    if (missing) {
                        repo.removeEntry(entry.mediaKey)
                        withContext(Dispatchers.Main) {
                            if (!isAdded) return@withContext
                            Toast.makeText(
                                requireContext(),
                                getString(R.string.player_history_file_missing),
                                Toast.LENGTH_SHORT
                            ).show()
                            loadHistory()
                        }
                    } else {
                        withContext(Dispatchers.Main) {
                            if (!isAdded) return@withContext
                            onResumeEntry?.invoke(entry)
                            dismiss()
                        }
                    }
                }
            }
            addChipRow(container, listOf(getString(R.string.delete) to false)) {
                lifecycleScope.launch(Dispatchers.IO) {
                    repo.removeEntry(entry.mediaKey)
                    withContext(Dispatchers.Main) {
                        if (isAdded) loadHistory()
                    }
                }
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
