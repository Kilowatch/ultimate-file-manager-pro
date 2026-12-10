package za.kilowatch.ultimatefilemanager.sync.advanced

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.Looper
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import za.kilowatch.ultimatefilemanager.R

/**
 * Lightweight foreground service (`dataSync`) that keeps [InstantSyncWatcher] recursive
 * `FileObserver` trees alive when UFM is in the background or closed.
 *
 * Automatically starts when at least one enabled watchable instant-sync profile exists,
 * stops itself cleanly when none remain, and handles Android 15+ `onTimeout` gracefully.
 */
class InstantSyncForegroundService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ensureNotificationChannel()
        if (!promoteToForeground(1, startId)) {
            return START_NOT_STICKY
        }

        // Perform profile count & watcher reconciliation off the main thread
        Thread {
            try {
                val count = InstantSyncWatcher.getWatchableProfileCount(applicationContext)
                if (count <= 0) {
                    stopSelf(startId)
                } else {
                    val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                    nm.notify(NOTIFICATION_ID, buildNotification(count))
                    InstantSyncWatcher.ensureWatchingAll(applicationContext)
                }
            } catch (e: Exception) {
                Log.w(TAG, "Failed to refresh InstantSyncForegroundService state", e)
            }
        }.apply {
            name = "ufm-instantsync-fgs-start"
            isDaemon = true
            start()
        }

        return START_STICKY
    }

    /**
     * Android 15+ (API 35+): `FOREGROUND_SERVICE_TYPE_DATA_SYNC` has a 6-hour rolling
     * runtime limit per 24 hours. Stop cleanly when notified so the OS never throws
     * `RemoteServiceException`; [InstantSyncFallbackWorker] continues catch-up syncs.
     */
    override fun onTimeout(startId: Int, fgsType: Int) {
        Log.i(TAG, "dataSync FGS timeout reached (startId=$startId, type=$fgsType) — stopping cleanly")
        stopSelf(startId)
    }

    override fun onDestroy() {
        super.onDestroy()
        Thread {
            try {
                if (!InstantSyncWatcher.hasWatchableInstantProfiles(applicationContext)) {
                    InstantSyncWatcher.stopAll()
                }
            } catch (e: Exception) {
                Log.w(TAG, "Error during InstantSyncForegroundService destroy check", e)
            }
        }.apply {
            name = "ufm-instantsync-destroy"
            isDaemon = true
            start()
        }
    }

    private fun promoteToForeground(watchCount: Int, startId: Int): Boolean {
        val notification = buildNotification(watchCount)
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            true
        } catch (e: Exception) {
            Log.w(TAG, "Unable to promote InstantSyncForegroundService to foreground", e)
            stopSelf(startId)
            false
        }
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.instant_sync_channel_name),
                NotificationManager.IMPORTANCE_MIN
            ).apply {
                setShowBadge(false)
                setSound(null, null)
                enableVibration(false)
            }
            nm.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(watchCount: Int): Notification {
        val tapIntent = Intent(this, AdvancedSyncActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingFlags = PendingIntent.FLAG_UPDATE_CURRENT or
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0
        val pendingIntent = PendingIntent.getActivity(this, 0, tapIntent, pendingFlags)

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(getString(R.string.instant_sync_monitoring_title))
            .setContentText(getString(R.string.instant_sync_monitoring_text, watchCount))
            .setSmallIcon(R.drawable.ic_sync_advanced)
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setContentIntent(pendingIntent)
            .build()
    }

    companion object {
        private const val TAG = "InstantSyncFGS"
        private const val CHANNEL_ID = "instant_sync_monitor_channel"
        private const val NOTIFICATION_ID = 2999

        /**
         * Ensures the foreground service is running iff at least one watchable instant-sync
         * profile is enabled. Safe to call from any thread (dispatches off main looper).
         *
         * @param allowStartFromBackground set to `false` when called from background WorkManager
         *   workers on API 31+ to avoid `ForegroundServiceStartNotAllowedException`.
         */
        fun syncServiceState(context: Context, allowStartFromBackground: Boolean = true) {
            val appCtx = context.applicationContext
            if (Looper.myLooper() == Looper.getMainLooper()) {
                Thread {
                    syncServiceStateInternal(appCtx, allowStartFromBackground)
                }.apply {
                    name = "ufm-instantsync-fgs-sync"
                    isDaemon = true
                    start()
                }
            } else {
                syncServiceStateInternal(appCtx, allowStartFromBackground)
            }
        }

        private fun syncServiceStateInternal(appCtx: Context, allowStartFromBackground: Boolean) {
            val shouldRun = try {
                InstantSyncWatcher.hasWatchableInstantProfiles(appCtx)
            } catch (e: Exception) {
                Log.w(TAG, "Failed to evaluate watchable instant profiles", e)
                false
            }
            val intent = Intent(appCtx, InstantSyncForegroundService::class.java)
            if (shouldRun) {
                if (!allowStartFromBackground && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    InstantSyncWatcher.ensureWatchingAll(appCtx)
                    return
                }
                try {
                    ContextCompat.startForegroundService(appCtx, intent)
                } catch (e: Exception) {
                    Log.w(TAG, "Could not start InstantSyncForegroundService (falling back to in-process + WorkManager)", e)
                    InstantSyncWatcher.ensureWatchingAll(appCtx)
                }
            } else {
                try {
                    appCtx.stopService(intent)
                } catch (e: Exception) {
                    Log.w(TAG, "Failed to stop InstantSyncForegroundService", e)
                }
            }
        }
    }
}
