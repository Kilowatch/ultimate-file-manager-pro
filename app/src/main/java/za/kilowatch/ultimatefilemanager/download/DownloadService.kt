package za.kilowatch.ultimatefilemanager.download

import android.app.ForegroundServiceStartNotAllowedException
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import za.kilowatch.ultimatefilemanager.R

/**
 * Foreground Service for active downloads.
 * Holds partial wake lock and Wi-Fi lock to ensure transfers complete without interruption.
 */
class DownloadService : Service(), DownloadTransferManager.TransferUpdateListener {

    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var notificationManager: NotificationManager? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    @Volatile
    private var lastNotificationUpdateTime = 0L
    @Volatile
    private var isDestroyed = false
    @Volatile
    private var isStopping = false
    private var latestStartId: Int = -1
    private var pendingStopRunnable: Runnable? = null
    private val pendingNotification = AtomicReference<Notification?>(null)
    private val notifyScheduled = AtomicBoolean(false)

    override fun onCreate() {
        super.onCreate()
        isStopping = false
        notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        createNotificationChannel()

        // Establish foreground state immediately so Context.startForegroundService()
        // is always satisfied before any lock acquisition or listener registration.
        safeStartForeground(buildNotification())

        acquireLocks()
        DownloadTransferManager.addListener(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        latestStartId = startId
        isStopping = false
        cancelPendingStop()

        // Mandatory foreground transition on every startCommand so repeated or
        // racing startForegroundService() calls never violate the Android FGS contract.
        safeStartForeground(buildNotification())

        when (intent?.action) {
            ACTION_PAUSE_ALL -> {
                DownloadTransferManager.pauseAll()
                scheduleStopIfIdle()
                return START_NOT_STICKY
            }
            ACTION_CANCEL_ALL -> {
                val activeOrQueued = DownloadTransferManager.getAllTransfers().filter {
                    it.state == DownloadTransferManager.TransferState.DOWNLOADING ||
                        it.state == DownloadTransferManager.TransferState.CHECKING ||
                        it.state == DownloadTransferManager.TransferState.QUEUED
                }
                for (item in activeOrQueued) {
                    DownloadTransferManager.cancelTransfer(item.id, deleteFiles = true)
                }
                scheduleStopIfIdle()
                return START_NOT_STICKY
            }
        }

        if (!hasActiveDownloads()) {
            Log.w(TAG, "No active downloads on startCommand — scheduling clean stop")
            scheduleStopIfIdle()
            return START_NOT_STICKY
        }

        // Idempotently re-acquire locks in case a new start arrived after performStop()
        // released them but before onDestroy() completed.
        acquireLocks()
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        super.onTimeout(startId, fgsType)
        Log.w(TAG, "DownloadService reached system timeout for fgsType $fgsType (startId $startId) — stopping service")
        isStopping = true
        cancelPendingStop()
        pendingNotification.set(null)
        // Demote from foreground immediately to prevent ForegroundServiceDidNotStopInTimeException on Android 15+
        stopForegroundCompat()
        releaseLocks()
        DownloadTransferManager.onServiceTimeout()
        showTimeoutNotification()
        stopSelf()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        @Suppress("DEPRECATION")
        val isCritical = level == TRIM_MEMORY_RUNNING_CRITICAL
        if (level >= TRIM_MEMORY_BACKGROUND || isCritical) {
            Log.w(TAG, "onTrimMemory(level=$level) — flushing active download progress to database")
            DownloadTransferManager.flushProgressToDatabase()
        }
    }

    override fun onLowMemory() {
        super.onLowMemory()
        Log.w(TAG, "onLowMemory — flushing active download progress to database")
        DownloadTransferManager.flushProgressToDatabase()
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        Log.i(TAG, "onTaskRemoved — flushing active download progress to database")
        DownloadTransferManager.flushProgressToDatabase()
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        isDestroyed = true
        isStopping = true
        cancelPendingStop()
        pendingNotification.set(null)
        DownloadTransferManager.removeListener(this)
        releaseLocks()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onTransfersChanged() {
        if (!hasActiveDownloads()) {
            scheduleStopIfIdle()
            return
        }
        isStopping = false
        cancelPendingStop()
        updateNotification(force = true)
    }

    override fun onTransferProgress(item: DownloadTransferManager.TransferItem) {
        updateNotification(force = false)
    }

    override fun onPreflightFailed(
        item: DownloadTransferManager.TransferItem,
        result: StoragePreflightValidator.ValidationResult
    ) {
        // Handled by UI
    }

    private fun safeStartForeground(notification: Notification) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ServiceCompat.startForeground(
                    this,
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        } catch (e: Exception) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && e is ForegroundServiceStartNotAllowedException) {
                Log.e(TAG, "startForeground not allowed in background: ${e.message}")
                mainHandler.post { performStop() }
                return
            }
            Log.e(TAG, "startForeground with FOREGROUND_SERVICE_TYPE_DATA_SYNC failed: ${e.message}")
            // Only attempt untyped fallback on API 26–33; on API 34+ omitting the
            // manifest-declared dataSync type throws MissingForegroundServiceTypeException.
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                try {
                    startForeground(NOTIFICATION_ID, notification)
                    return
                } catch (fallbackEx: Exception) {
                    Log.e(TAG, "Fallback startForeground failed: ${fallbackEx.message}")
                }
            }
            mainHandler.post { performStop() }
        }
    }

    private fun stopForegroundCompat() {
        try {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } catch (e: Exception) {
            Log.w(TAG, "stopForegroundCompat failed: ${e.message}")
        }
    }

    private fun hasActiveDownloads(): Boolean =
        DownloadTransferManager.getAllTransfers().any {
            it.state == DownloadTransferManager.TransferState.DOWNLOADING ||
                it.state == DownloadTransferManager.TransferState.CHECKING
        }

    private fun cancelPendingStop() {
        pendingStopRunnable?.let { mainHandler.removeCallbacks(it) }
        pendingStopRunnable = null
    }

    /**
     * Delays stopping the service slightly so we never strip the foreground flag
     * synchronously right after startForeground() in the same binder transaction.
     * Doing so causes RemoteServiceException$ForegroundServiceDidNotStartInTimeException
     * on Android 8–14 (especially API 31–33 / MIUI).
     */
    private fun scheduleStopIfIdle(delayMs: Long = 1000L) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { scheduleStopIfIdle(delayMs) }
            return
        }
        cancelPendingStop()
        val runnable = Runnable {
            pendingStopRunnable = null
            if (!isDestroyed && !hasActiveDownloads()) {
                performStop()
            }
        }
        pendingStopRunnable = runnable
        mainHandler.postDelayed(runnable, delayMs)
    }

    private fun performStop() {
        isStopping = true
        cancelPendingStop()
        pendingNotification.set(null)
        stopForegroundCompat()
        releaseLocks()
        if (latestStartId >= 0) {
            stopSelfResult(latestStartId)
        } else {
            stopSelf()
        }
    }

    private fun showTimeoutNotification() {
        try {
            val contentIntent = PendingIntent.getActivity(
                this,
                TIMEOUT_NOTIFICATION_ID,
                Intent(this, za.kilowatch.ultimatefilemanager.tasks.BackgroundTasksActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val notification = NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_download)
                .setContentTitle(getString(R.string.download_notif_channel_name))
                .setContentText(getString(R.string.download_timeout_stopped))
                .setContentIntent(contentIntent)
                .setAutoCancel(true)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .build()
            val nm = notificationManager
            notificationExecutor.execute {
                try {
                    nm?.notify(TIMEOUT_NOTIFICATION_ID, notification)
                } catch (e: Exception) {
                    Log.w(TAG, "Failed to show download timeout notification: ${e.message}")
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to show download timeout notification: ${e.message}")
        }
    }

    private fun acquireLocks() {
        try {
            if (wakeLock?.isHeld != true) {
                val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
                wakeLock = pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "UFM:DownloadWakeLock")?.apply {
                    setReferenceCounted(false)
                    acquire(6 * 60 * 60 * 1000L) // 6 hours max safety timeout (matches Android 15 dataSync limit)
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to acquire wakeLock: ${e.message}")
        }

        try {
            if (wifiLock?.isHeld != true) {
                val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
                val wifiMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                } else {
                    @Suppress("DEPRECATION")
                    WifiManager.WIFI_MODE_FULL_HIGH_PERF
                }
                wifiLock = wm?.createWifiLock(wifiMode, "UFM:DownloadWifiLock")?.apply {
                    setReferenceCounted(false)
                    acquire()
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to acquire wifiLock: ${e.message}")
        }
    }

    private fun releaseLocks() {
        try {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        } catch (_: Exception) {
        } finally {
            wakeLock = null
        }
        try {
            if (wifiLock?.isHeld == true) wifiLock?.release()
        } catch (_: Exception) {
        } finally {
            wifiLock = null
        }
    }

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.download_notif_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.download_notif_channel_desc)
            setShowBadge(false)
        }
        notificationManager?.createNotificationChannel(channel)
    }

    private fun buildNotification(): Notification {
        val transfers = DownloadTransferManager.getAllTransfers()
        val activeTransfers = transfers.filter {
            it.state == DownloadTransferManager.TransferState.DOWNLOADING ||
                it.state == DownloadTransferManager.TransferState.CHECKING
        }
        val queuedCount = transfers.count { it.state == DownloadTransferManager.TransferState.QUEUED }

        val totalSpeed = activeTransfers.sumOf { it.speedBytesPerSec }
        val speedStr = formatSpeed(totalSpeed)

        val title = if (activeTransfers.size == 1) {
            activeTransfers.first().title
        } else {
            getString(R.string.download_notif_active_count, activeTransfers.size)
        }

        val avgProgress = if (activeTransfers.isNotEmpty()) {
            activeTransfers.map { it.progressPercent }.average().toInt()
        } else 0

        val allChecking = activeTransfers.isNotEmpty() &&
            activeTransfers.all { it.state == DownloadTransferManager.TransferState.CHECKING }
        val baseStatus = if (allChecking) {
            getString(R.string.download_state_checking_percent, avgProgress)
        } else {
            "$speedStr • $avgProgress%"
        }
        val contentText = if (queuedCount > 0) {
            "$baseStatus • ${getString(R.string.download_notif_queued_suffix, queuedCount)}"
        } else {
            baseStatus
        }

        val contentIntent = PendingIntent.getActivity(
            this,
            NOTIFICATION_ID,
            Intent(this, za.kilowatch.ultimatefilemanager.tasks.BackgroundTasksActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val pauseAllIntent = PendingIntent.getBroadcast(
            this,
            1,
            Intent(this, DownloadActionReceiver::class.java).apply { action = ACTION_PAUSE_ALL },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val cancelAllIntent = PendingIntent.getBroadcast(
            this,
            2,
            Intent(this, DownloadActionReceiver::class.java).apply { action = ACTION_CANCEL_ALL },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_download)
            .setContentTitle(title)
            .setContentText(contentText)
            .setProgress(100, avgProgress, false)
            .setOngoing(true)
            .setContentIntent(contentIntent)
            .addAction(R.drawable.ic_pause, getString(R.string.download_action_pause_all), pauseAllIntent)
            .addAction(R.drawable.ic_close, getString(R.string.cancel), cancelAllIntent)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    private fun updateNotification(force: Boolean = false) {
        if (isDestroyed || isStopping) return
        // Avoid duplicate ongoing notification while unified BackgroundTaskService is active (clarifications A1)
        if (za.kilowatch.ultimatefilemanager.tasks.BackgroundTaskService.isRunning) {
            notificationManager?.cancel(NOTIFICATION_ID)
            return
        }
        val now = SystemClock.elapsedRealtime()
        if (!force && now - lastNotificationUpdateTime < 500L) {
            return
        }
        lastNotificationUpdateTime = now
        val notification = try {
            buildNotification()
        } catch (e: Exception) {
            Log.w(TAG, "Failed to build notification: ${e.message}")
            return
        }
        pendingNotification.set(notification)
        if (!notifyScheduled.compareAndSet(false, true)) return
        val nm = notificationManager
        notificationExecutor.execute {
            try {
                while (true) {
                    val next = pendingNotification.getAndSet(null)
                    if (next != null && !isDestroyed && !isStopping) {
                        try {
                            nm?.notify(NOTIFICATION_ID, next)
                        } catch (e: Exception) {
                            Log.w(TAG, "Failed to update notification: ${e.message}")
                        }
                    }
                    notifyScheduled.set(false)
                    if (pendingNotification.get() == null || isDestroyed || isStopping || !notifyScheduled.compareAndSet(false, true)) {
                        break
                    }
                }
            } catch (_: Throwable) {
                notifyScheduled.set(false)
            }
        }
    }

    private fun formatSpeed(bytesPerSec: Long): String {
        val locale = Locale.getDefault()
        return when {
            bytesPerSec >= 1024 * 1024 -> String.format(locale, "%.1f MB/s", bytesPerSec / (1024.0 * 1024.0))
            bytesPerSec >= 1024 -> String.format(locale, "%.0f KB/s", bytesPerSec / 1024.0)
            else -> "$bytesPerSec B/s"
        }
    }

    companion object {
        private const val TAG = "DownloadService"
        private val notificationExecutor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "ufm-download-notif").apply { isDaemon = true }
        }
        const val CHANNEL_ID = "ufm_downloads"
        const val NOTIFICATION_ID = 4099
        const val TIMEOUT_NOTIFICATION_ID = 4100
        const val ACTION_PAUSE_ALL = "za.kilowatch.ultimatefilemanager.download.ACTION_PAUSE_ALL"
        const val ACTION_CANCEL_ALL = "za.kilowatch.ultimatefilemanager.download.ACTION_CANCEL_ALL"
    }
}
