package za.kilowatch.ultimatefilemanager.download

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Handles Download Manager notification action buttons (Pause All / Cancel All)
 * without restarting [DownloadService] from the background.
 */
class DownloadActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        when (intent?.action) {
            DownloadService.ACTION_PAUSE_ALL -> {
                DownloadTransferManager.pauseAll()
            }
            DownloadService.ACTION_CANCEL_ALL -> {
                val activeOrQueued = DownloadTransferManager.getAllTransfers().filter {
                    it.state == DownloadTransferManager.TransferState.DOWNLOADING ||
                        it.state == DownloadTransferManager.TransferState.QUEUED
                }
                for (item in activeOrQueued) {
                    DownloadTransferManager.cancelTransfer(item.id, deleteFiles = true)
                }
            }
        }
    }
}
