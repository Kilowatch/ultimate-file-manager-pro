package za.kilowatch.ultimatefilemanager.network

import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.app.RemoteInput

/**
 * Receives Direct Reply pairing code submissions and Cancel taps from [LocalAdbPairingService]'s
 * notification without bringing an Activity to the foreground over Developer Options.
 */
class LocalAdbPairingReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        when (intent?.action) {
            LocalAdbPairingService.ACTION_CANCEL -> {
                LocalAdbPairingService.cancel(context)
            }
            LocalAdbPairingService.ACTION_SUBMIT_CODE -> {
                val results = RemoteInput.getResultsFromIntent(intent)
                val code = results?.getCharSequence(LocalAdbPairingService.KEY_PAIRING_CODE)?.toString().orEmpty()
                val submitIntent = Intent(context, LocalAdbPairingService::class.java).apply {
                    action = LocalAdbPairingService.ACTION_SUBMIT_CODE
                    putExtra(LocalAdbPairingService.EXTRA_PAIRING_CODE, code)
                }
                try {
                    context.startService(submitIntent)
                } catch (e: Exception) {
                    // Service may have timed out or been killed while app is in background
                    Log.w("LocalAdbPairingReceiver", "Pairing service unavailable: ${e.message}")
                    LocalElevatedAdbManager.setPairingActive(context, false)
                    try {
                        context.getSystemService(NotificationManager::class.java)
                            ?.cancel(LocalAdbPairingService.NOTIFICATION_ID)
                    } catch (_: Exception) {
                    }
                }
            }
        }
    }
}
