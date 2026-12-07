package za.kilowatch.ultimatefilemanager.network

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
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.RemoteInput
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.ui.elevated.ElevatedAccessActivity
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Shizuku-style foreground service for Mobile Android 11+ Wireless Debugging pairing.
 *
 * 1. Starts in the foreground before launching Developer Options.
 * 2. Listens for local `_adb-tls-pairing._tcp.` via [LocalAdbDiscovery].
 * 3. Automatically updates the notification with an inline [RemoteInput] Direct Reply box
 *    when the pairing code dialog is shown so the user can submit the 6-digit code without
 *    leaving Settings.
 * 4. Auto-stops after 5 minutes of inactivity or when the user taps Cancel.
 */
class LocalAdbPairingService : Service() {

    companion object {
        private const val TAG = "LocalAdbPairingService"
        const val CHANNEL_ID = "ufm_local_adb_pairing_channel"
        const val NOTIFICATION_ID = 7004
        const val RESULT_NOTIFICATION_ID = 7005
        const val KEY_PAIRING_CODE = "ufm_pairing_code"
        const val ACTION_START = "za.kilowatch.ultimatefilemanager.action.LOCAL_ADB_PAIR_START"
        const val ACTION_SUBMIT_CODE = "za.kilowatch.ultimatefilemanager.action.LOCAL_ADB_PAIR_SUBMIT"
        const val ACTION_CANCEL = "za.kilowatch.ultimatefilemanager.action.LOCAL_ADB_PAIR_CANCEL"
        const val EXTRA_PAIRING_CODE = "extra_pairing_code"
        private const val TIMEOUT_MS = 5L * 60L * 1000L // 5 minutes

        fun start(context: Context): Boolean {
            val intent = Intent(context, LocalAdbPairingService::class.java).apply {
                action = ACTION_START
            }
            return try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
                true
            } catch (e: Exception) {
                Log.w(TAG, "Unable to start LocalAdbPairingService: ${e.message}")
                LocalElevatedAdbManager.setPairingActive(context, false)
                false
            }
        }

        fun cancel(context: Context) {
            val intent = Intent(context, LocalAdbPairingService::class.java).apply {
                action = ACTION_CANCEL
            }
            try {
                context.startService(intent)
            } catch (_: Exception) {
                // Service already stopped — ensure state & notification are cleaned up
                LocalElevatedAdbManager.setPairingActive(context, false)
                try {
                    val nm = context.getSystemService(NotificationManager::class.java)
                    nm?.cancel(NOTIFICATION_ID)
                } catch (_: Exception) {
                }
            }
        }
    }

    private val serviceScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private var discoveryJob: Job? = null
    private var timeoutJob: Job? = null
    @Volatile
    private var discoveredEndpoint: LocalAdbEndpoint? = null
    @Volatile
    private var isInForeground: Boolean = false
    private val isSubmittingCode = AtomicBoolean(false)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_CANCEL -> {
                Log.i(TAG, "Pairing cancelled by user")
                if (!isInForeground) {
                    promoteForeground(buildSearchingNotification())
                }
                stopPairingAndSelf()
                return START_NOT_STICKY
            }
            ACTION_SUBMIT_CODE -> {
                val code = intent.getStringExtra(EXTRA_PAIRING_CODE).orEmpty()
                if (!isInForeground) {
                    promoteForeground(buildPairingInProgressNotification())
                }
                handleSubmittedCode(code)
                return START_NOT_STICKY
            }
            else -> {
                startSearchingFlow()
                return START_NOT_STICKY
            }
        }
    }

    private fun promoteForeground(notification: Notification) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            isInForeground = true
        } catch (e: Exception) {
            Log.w(TAG, "promoteForeground failed: ${e.message}")
        }
    }

    private fun startSearchingFlow() {
        discoveredEndpoint = null
        isSubmittingCode.set(false)
        LocalElevatedAdbManager.setPairingActive(this, true)
        promoteForeground(buildSearchingNotification())

        // Start 5-minute auto-timeout
        timeoutJob?.cancel()
        timeoutJob = serviceScope.launch {
            delay(TIMEOUT_MS)
            Log.i(TAG, "Pairing listener timed out after 5 minutes")
            postResultNotification(
                title = getString(R.string.local_adb_pairing_failed_title),
                text = getString(R.string.local_adb_pairing_timeout_text)
            )
            stopPairingAndSelf()
        }

        // Start listening for local _adb-tls-pairing._tcp
        discoveryJob?.cancel()
        discoveryJob = serviceScope.launch {
            try {
                LocalAdbDiscovery.observePairingService(applicationContext).collect { endpoint ->
                    val prev = discoveredEndpoint
                    val isSameEndpoint = prev != null && prev.host == endpoint.host && prev.port == endpoint.port
                    discoveredEndpoint = endpoint
                    // Avoid clobbering active Direct Reply input, in-progress pairing, or retry state
                    if (!isSameEndpoint && !isSubmittingCode.get()) {
                        Log.i(TAG, "Local pairing service found at ${endpoint.host}:${endpoint.port}")
                        updateNotification(buildPairingFoundNotification(isRetry = false))
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Pairing service observation ended: ${e.message}")
            }
        }
    }

    private fun handleSubmittedCode(code: String) {
        val endpoint = discoveredEndpoint
        if (endpoint == null) {
            if (discoveryJob?.isActive != true) {
                startSearchingFlow()
            } else {
                updateNotification(buildSearchingNotification())
            }
            return
        }
        if (!isSubmittingCode.compareAndSet(false, true)) {
            return
        }
        updateNotification(buildPairingInProgressNotification())
        serviceScope.launch {
            try {
                val result = LocalElevatedAdbManager.pair(
                    context = applicationContext,
                    host = endpoint.host,
                    port = endpoint.port,
                    pairingCode = code
                )
                if (result.isSuccess) {
                    postResultNotification(
                        title = getString(R.string.local_adb_pairing_success_title),
                        text = getString(R.string.local_adb_pairing_success_text)
                    )
                    stopPairingAndSelf()
                } else {
                    isSubmittingCode.set(false)
                    updateNotification(buildPairingFoundNotification(isRetry = true))
                }
            } catch (e: Exception) {
                Log.w(TAG, "handleSubmittedCode error: ${e.message}")
                isSubmittingCode.set(false)
                updateNotification(buildPairingFoundNotification(isRetry = true))
            }
        }
    }

    private fun stopPairingAndSelf() {
        discoveryJob?.cancel()
        timeoutJob?.cancel()
        isSubmittingCode.set(false)
        LocalElevatedAdbManager.setPairingActive(this, false)
        if (isInForeground) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            isInForeground = false
        }
        stopSelf()
    }

    override fun onDestroy() {
        discoveryJob?.cancel()
        timeoutJob?.cancel()
        serviceScope.cancel()
        LocalElevatedAdbManager.setPairingActive(this, false)
        super.onDestroy()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.local_adb_pairing_channel_name),
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = getString(R.string.local_adb_pairing_channel_desc)
            }
            val nm = getSystemService(NotificationManager::class.java)
            nm?.createNotificationChannel(channel)
        }
    }

    private fun updateNotification(notification: Notification) {
        val nm = getSystemService(NotificationManager::class.java)
        nm?.notify(NOTIFICATION_ID, notification)
    }

    private fun postResultNotification(title: String, text: String) {
        val openIntent = Intent(this, ElevatedAccessActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentPi = PendingIntent.getActivity(
            this,
            7005,
            openIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_shield_protected)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(contentPi)
            .build()
        val nm = getSystemService(NotificationManager::class.java)
        nm?.notify(RESULT_NOTIFICATION_ID, notification)
    }

    private fun cancelPendingIntent(): PendingIntent {
        val intent = Intent(this, LocalAdbPairingReceiver::class.java).apply {
            action = ACTION_CANCEL
        }
        return PendingIntent.getBroadcast(
            this,
            7010,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
    }

    private fun buildSearchingNotification(): Notification {
        val text = getString(R.string.local_adb_pairing_searching_text)
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_shield_protected)
            .setContentTitle(getString(R.string.local_adb_pairing_searching_title))
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .addAction(0, getString(R.string.local_adb_pairing_action_cancel), cancelPendingIntent())
            .build()
    }

    private fun buildPairingFoundNotification(isRetry: Boolean): Notification {
        val remoteInput = RemoteInput.Builder(KEY_PAIRING_CODE)
            .setLabel(getString(R.string.local_adb_pairing_code_hint))
            .build()

        val replyIntent = Intent(this, LocalAdbPairingReceiver::class.java).apply {
            action = ACTION_SUBMIT_CODE
        }
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }
        val replyPi = PendingIntent.getBroadcast(this, 7011, replyIntent, flags)

        val replyAction = NotificationCompat.Action.Builder(
            R.drawable.ic_shield_protected,
            getString(R.string.local_adb_pairing_action_enter_code),
            replyPi
        ).addRemoteInput(remoteInput).build()

        val title = if (isRetry) {
            getString(R.string.local_adb_pairing_failed_title)
        } else {
            getString(R.string.local_adb_pairing_found_title)
        }
        val text = if (isRetry) {
            getString(R.string.local_adb_pairing_failed_text)
        } else {
            getString(R.string.local_adb_pairing_found_text)
        }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_shield_protected)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setOngoing(true)
            .setOnlyAlertOnce(!isRetry)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .addAction(replyAction)
            .addAction(0, getString(R.string.local_adb_pairing_action_cancel), cancelPendingIntent())
            .build()
    }

    private fun buildPairingInProgressNotification(): Notification {
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_shield_protected)
            .setContentTitle(getString(R.string.local_adb_pairing_in_progress_title))
            .setProgress(0, 0, true)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .build()
    }
}
