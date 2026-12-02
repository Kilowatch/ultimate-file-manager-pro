package za.kilowatch.ultimatefilemanager.util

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
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import za.kilowatch.ultimatefilemanager.R

/**
 * Foreground service that keeps the process and CPU alive during file transfers.
 *
 * Android kills TCP connections (SMB/FTP sockets) a few seconds after screen-off
 * unless the app has a visible foreground service. This service shows a persistent
 * notification ("Transferring files…") with a **Cancel** action and is started/stopped
 * exclusively by [TransferManager] (the single transfer holder — no Activity or engine
 * ever starts/stops it directly).
 *
 * The service holds a [PowerManager.PARTIAL_WAKE_LOCK] and a [WifiManager.WifiLock] for
 * the full duration of the transfer: a foreground service alone only prevents
 * process-death — without a PARTIAL_WAKE_LOCK the CPU can still be suspended when the
 * screen turns off, interrupting active socket I/O on NAS transfers.
 *
 * The actual I/O runs in [TransferManager]'s application-scoped coroutine. This service
 * only:
 *  - keeps the process/CPU/Wi-Fi alive,
 *  - hosts the progress + retry notification,
 *  - hosts the Cancel action (routed to [TransferManager.cancelAll]).
 */
class TransferService : Service() {

    companion object {
        private const val TAG = "TransferService"
        private const val CHANNEL_ID = "ufm_transfer_channel"
        private const val NOTIFICATION_ID = 9901

        /** 2-hour safety cap — any transfer running longer will have its lock released. */
        private const val WAKE_LOCK_TIMEOUT_MS = 2 * 60 * 60 * 1000L

        const val EXTRA_TITLE = "extra_title"
        const val EXTRA_TEXT = "extra_text"

        /** Action on the notification's Cancel button. */
        const val ACTION_CANCEL = "za.kilowatch.ufm.action.CANCEL_TRANSFER"

        /** Live service instance, set in onStartCommand / cleared in onDestroy. */
        @Volatile
        private var activeInstance: TransferService? = null

        /**
         * Single-threaded daemon executor for NotificationManager.notify() / cancel()
         * Binder IPCs so slow system_server notification processing cannot block the
         * main thread and cause ANRs, while keeping notify/cancel strictly serialized.
         */
        private val notificationExecutor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "ufm-transfer-notif").apply { isDaemon = true }
        }

        fun start(context: Context, title: String? = null, text: String? = null) {
            val appContext = context.applicationContext
            val intent = Intent(appContext, TransferService::class.java).apply {
                if (title != null) putExtra(EXTRA_TITLE, title)
                if (text != null) putExtra(EXTRA_TEXT, text)
            }

            // Prefer standard startService() when the app process is in foreground.
            // When started via startService(), the service still promotes itself to foreground
            // in onCreate() with startForeground(), but Android DOES NOT arm the fatal
            // 5-second ForegroundServiceDidNotStartInTimeException watchdog. This avoids crashes
            // when the main looper is busy during activity transitions or if transfers finish quickly.
            val isForeground = try {
                androidx.lifecycle.ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(
                    androidx.lifecycle.Lifecycle.State.STARTED
                )
            } catch (_: Exception) {
                true
            }

            if (isForeground) {
                try {
                    appContext.startService(intent)
                    return
                } catch (e: Exception) {
                    Log.w(TAG, "startService failed in foreground (${e.message}), attempting startForegroundService fallback")
                }
            }

            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    ContextCompat.startForegroundService(appContext, intent)
                } else {
                    appContext.startService(intent)
                }
            } catch (e: Exception) {
                Log.e(TAG, "Failed to start TransferService: ${e.message}")
            }
        }

        fun stop(context: Context) {
            try {
                val appContext = context.applicationContext
                appContext.stopService(Intent(appContext, TransferService::class.java))
            } catch (e: Exception) {
                Log.e(TAG, "Failed to stop TransferService: ${e.message}")
            }
        }

        /**
         * Re-publish the live notification. No-op if the service is not currently up.
         * Safe to call from any thread; notification Binder IPCs are coalesced and
         * dispatched asynchronously on a dedicated background thread.
         */
        fun update(context: Context, title: String, text: String, indeterminate: Boolean, percent: Int?) {
            activeInstance?.publish(title, text, indeterminate, percent)
        }
    }

    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

    private val mainHandler = Handler(Looper.getMainLooper())
    @Volatile
    private var isDestroyed = false
    private val pendingNotification = AtomicReference<android.app.Notification?>(null)
    private val notifyScheduled = AtomicBoolean(false)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        activeInstance = this
        createChannel()

        // Establish foreground state immediately on creation so the system contract
        // of context.startForegroundService() is satisfied unconditionally, even if
        // onStartCommand is delayed or stopService is dispatched in quick succession.
        val notification = buildNotification(
            getString(R.string.ufm_file_transfer),
            getString(R.string.transferring_files_1),
            indeterminate = true,
            percent = null
        )
        safeStartForeground(notification)
    }

    private fun safeStartForeground(notification: android.app.Notification) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        } catch (e: Exception) {
            Log.e(TAG, "startForeground with FOREGROUND_SERVICE_TYPE_DATA_SYNC failed: ${e.message}")
            try {
                startForeground(NOTIFICATION_ID, notification)
            } catch (t: Throwable) {
                Log.e(TAG, "Fallback startForeground failed: ${t.message}")
                mainHandler.post { stopSelf() }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        activeInstance = this

        val title = intent?.getStringExtra(EXTRA_TITLE) ?: getString(R.string.ufm_file_transfer)
        val text  = intent?.getStringExtra(EXTRA_TEXT)  ?: getString(R.string.transferring_files_1)

        // Mandatory foreground transition: update notification with explicit title/text
        val notification = buildNotification(title, text, indeterminate = true, percent = null)
        safeStartForeground(notification)

        // Notification Cancel button → cancel the active transfer(s).
        if (intent?.action == ACTION_CANCEL) {
            TransferManager.cancelAll()
            return START_NOT_STICKY
        }

        // Guard: If onStartCommand runs with no active transfer or stream, stop cleanly.
        // Post stopSelf with a short delay rather than immediately or calling stopForeground(STOP_FOREGROUND_REMOVE)
        // synchronously right after startForeground(). Stripping the foreground flag in the same
        // binder transaction causes Android framework (SDK 26-34) ActiveServices to treat the
        // startForegroundService() contract as violated, throwing RemoteServiceException.
        if (!TransferManager.isActiveTransfers()) {
            Log.w(TAG, "No active transfer or stream on startCommand — scheduling clean stop")
            mainHandler.postDelayed({
                if (!TransferManager.isActiveTransfers() && activeInstance == this) {
                    stopSelf()
                }
            }, 1000L)
            return START_NOT_STICKY
        }

        try {
            acquireLocks()
        } catch (e: Throwable) {
            Log.w(TAG, "acquireLocks failed in onStartCommand: ${e.message}")
        }

        // START_NOT_STICKY: File transfers run in an application-scoped coroutine that dies with the process.
        // Returning START_NOT_STICKY ensures the system never auto-restarts this service in the background
        // upon reboot or process death, preventing ForegroundServiceStartNotAllowedException on Android 15+.
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        super.onTimeout(startId, fgsType)
        Log.w(TAG, "TransferService reached system timeout for fgsType $fgsType (startId $startId)")
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                stopForeground(STOP_FOREGROUND_REMOVE)
            } else {
                @Suppress("DEPRECATION")
                stopForeground(true)
            }
        } catch (_: Exception) {}
        TransferManager.cancelAll()
        stopSelf()
    }

    override fun onDestroy() {
        isDestroyed = true
        pendingNotification.set(null)
        if (activeInstance === this) {
            activeInstance = null
        }
        try {
            releaseLocks()
        } catch (e: Throwable) {
            Log.w(TAG, "releaseLocks failed in onDestroy: ${e.message}")
        }
        val appCtx = applicationContext
        notificationExecutor.execute {
            if (activeInstance == null) {
                try {
                    val nm = appCtx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                    nm?.cancel(NOTIFICATION_ID)
                } catch (e: Throwable) {
                    Log.w(TAG, "cancel notification failed in onDestroy: ${e.message}")
                }
            }
        }
        super.onDestroy()
    }

    // ── Notification (build + foreground) ──────────────────────────────────────

    private fun publish(title: String, text: String, indeterminate: Boolean, percent: Int?) {
        if (isDestroyed) return
        val notification = buildNotification(title, text, indeterminate, percent)
        pendingNotification.set(notification)
        if (!notifyScheduled.compareAndSet(false, true)) return
        val appCtx = applicationContext
        notificationExecutor.execute {
            try {
                while (true) {
                    val next = pendingNotification.getAndSet(null)
                    if (next != null && !isDestroyed) {
                        try {
                            val nm = appCtx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                            nm?.notify(NOTIFICATION_ID, next)
                        } catch (_: Exception) {
                            // Service already stopping / app in background — ignore.
                        }
                    }
                    notifyScheduled.set(false)
                    if (pendingNotification.get() == null || isDestroyed || !notifyScheduled.compareAndSet(false, true)) {
                        break
                    }
                }
            } catch (_: Throwable) {
                notifyScheduled.set(false)
            }
        }
    }

    private fun buildNotification(title: String, text: String, indeterminate: Boolean, percent: Int?): android.app.Notification {
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(title)
            .setContentText(text)
            .setSmallIcon(R.drawable.ic_network)
            .setOngoing(true)
            .setSilent(true)
            .apply {
                if (percent != null && !indeterminate) {
                    setProgress(100, percent.coerceIn(0, 100), false)
                } else {
                    setProgress(0, 0, true)
                }
            }
            .addAction(cancelAction())
            .build()
    }

    private fun cancelAction(): NotificationCompat.Action {
        val cancelIntent = Intent(this, TransferService::class.java).setAction(ACTION_CANCEL)
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }
        val pi = PendingIntent.getService(this, 0, cancelIntent, flags)
        return NotificationCompat.Action.Builder(
            R.drawable.ic_close,
            getString(R.string.cancel),
            pi
        ).build()
    }

    // ── Lock management ───────────────────────────────────────────────────────

    private fun acquireLocks() {
        // PARTIAL_WAKE_LOCK: keeps the CPU running even when the screen is off.
        // This is the critical piece that prevents TCP socket interruption on NAS copies.
        if (wakeLock == null) {
            try {
                val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
                if (pm != null) {
                    val lock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "UFM:TransferService").apply {
                        setReferenceCounted(false)
                        acquire(WAKE_LOCK_TIMEOUT_MS)
                    }
                    wakeLock = lock
                    Log.d(TAG, "PARTIAL_WAKE_LOCK acquired (timeout ${WAKE_LOCK_TIMEOUT_MS / 1000}s)")
                }
            } catch (e: SecurityException) {
                wakeLock = null
                Log.w(TAG, "WAKE_LOCK permission denied or restricted by OS: ${e.message}")
            } catch (e: Throwable) {
                wakeLock = null
                Log.w(TAG, "Failed to acquire PARTIAL_WAKE_LOCK: ${e.message}")
            }
        }

        // WifiLock: prevents the Wi-Fi radio from entering low-power mode,
        // which would throttle or drop active NAS socket connections.
        if (wifiLock == null) {
            try {
                val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
                if (wm != null) {
                    val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
                        WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                    else
                        @Suppress("DEPRECATION") WifiManager.WIFI_MODE_FULL_HIGH_PERF
                    val lock = wm.createWifiLock(mode, "UFM:TransferService").apply {
                        setReferenceCounted(false)
                        acquire()
                    }
                    wifiLock = lock
                    Log.d(TAG, "WifiLock acquired (mode=$mode)")
                }
            } catch (e: SecurityException) {
                wifiLock = null
                Log.w(TAG, "WifiLock permission denied or restricted by OS: ${e.message}")
            } catch (e: Throwable) {
                wifiLock = null
                Log.w(TAG, "Failed to acquire WifiLock: ${e.message}")
            }
        }
    }

    private fun releaseLocks() {
        try {
            wakeLock?.let {
                if (it.isHeld) {
                    it.release()
                    Log.d(TAG, "PARTIAL_WAKE_LOCK released")
                }
            }
        } catch (e: Throwable) {
            Log.w(TAG, "Error releasing PARTIAL_WAKE_LOCK: ${e.message}")
        } finally {
            wakeLock = null
        }

        try {
            wifiLock?.let {
                if (it.isHeld) {
                    it.release()
                    Log.d(TAG, "WifiLock released")
                }
            }
        } catch (e: Throwable) {
            Log.w(TAG, "Error releasing WifiLock: ${e.message}")
        } finally {
            wifiLock = null
        }
    }

    // ── Notification channel ──────────────────────────────────────────────────

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.file_transfer),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.keeps_file_transfers_alive_during_screenoff)
            }
            (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
                .createNotificationChannel(channel)
        }
    }
}
