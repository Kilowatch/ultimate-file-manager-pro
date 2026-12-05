package za.kilowatch.ultimatefilemanager.server

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.util.DeviceUtils
import za.kilowatch.ultimatefilemanager.widget.FtpSftpWidgetProvider
import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.Locale
import kotlinx.coroutines.*

/**
 * Foreground service that manages the FTP, SFTP, and DLNA server lifecycles.
 *
 * Shows a persistent notification with the server address(es) when active.
 * Stops servers when the app's task is removed (swipe-away) via [onTaskRemoved].
 *
 * Security notes:
 * - Anonymous login is NOT supported. All access requires a named profile.
 * - H-4: All shared-state flags are @Volatile to prevent data races between
 *   the IO threads that start servers and the Main thread that reads status.
 */
class FileServerService : Service() {

    companion object {
        private const val TAG = "FileServerService"
        private const val CHANNEL_ID = "ufm_file_server_channel"
        private const val NOTIFICATION_ID = 9910
        private const val PREFS_NAME = "file_server_prefs"
        private const val KEY_FTP_ENABLED = "ftp_enabled"
        private const val KEY_SFTP_ENABLED = "sftp_enabled"
        private const val KEY_DLNA_SERVER_ENABLED = "dlna_server_enabled"
        private const val KEY_DLNA_RENDERER_ENABLED = "dlna_renderer_enabled"

        private const val ACTION_START_FTP = "action_start_ftp"
        private const val ACTION_START_DLNA = "action_start_dlna"
        private const val ACTION_STOP_DLNA = "action_stop_dlna"
        private const val ACTION_RESCAN_DLNA = "action_rescan_dlna"
        private const val ACTION_START_RENDERER = "action_start_renderer"
        private const val ACTION_STOP_RENDERER = "action_stop_renderer"
        private const val ACTION_START_SFTP = "action_start_sftp"
        private const val ACTION_STOP_FTP = "action_stop_ftp"
        private const val ACTION_STOP_SFTP = "action_stop_sftp"
        private const val ACTION_STOP_ALL = "action_stop_all"
        private const val ACTION_REFRESH = "action_refresh"

        /** Observable server state for the UI. */
        private val _serverState = MutableLiveData(ServerState())
        val serverState: LiveData<ServerState> = _serverState

        // H-4: @Volatile prevents torn reads across Main/IO threads.
        @Volatile private var ftpServer: UfmFtpServer? = null
        @Volatile private var sftpServer: UfmSftpServer? = null
        @Volatile private var isFtpStarting = false
        @Volatile private var isSftpStarting = false
        @Volatile private var dlnaServer: UfmDlnaServer? = null
        @Volatile private var startingDlnaServer: UfmDlnaServer? = null
        @Volatile private var dlnaStopRequested = false
        @Volatile private var dlnaRenderer: DlnaRendererServer? = null
        @Volatile private var isDlnaStarting = false
        @Volatile private var isRendererStarting = false
        @Volatile private var cachedIpAddress: String = "0.0.0.0"
        private val stateLock = Any()

        fun startFtp(context: Context) {
            val intent = Intent(context, FileServerService::class.java).apply {
                action = ACTION_START_FTP
            }
            startServiceSafely(context, intent)
        }

        fun startSftp(context: Context) {
            val intent = Intent(context, FileServerService::class.java).apply {
                action = ACTION_START_SFTP
            }
            startServiceSafely(context, intent)
        }

        fun stopFtp(context: Context) {
            val intent = Intent(context, FileServerService::class.java).apply {
                action = ACTION_STOP_FTP
            }
            startServiceSafely(context, intent)
        }

        fun stopSftp(context: Context) {
            val intent = Intent(context, FileServerService::class.java).apply {
                action = ACTION_STOP_SFTP
            }
            startServiceSafely(context, intent)
        }

        fun stopAll(context: Context) {
            val intent = Intent(context, FileServerService::class.java).apply {
                action = ACTION_STOP_ALL
            }
            try {
                context.startService(intent)
            } catch (_: Exception) { }
        }

        fun refreshNotification(context: Context) {
            val intent = Intent(context, FileServerService::class.java).apply {
                action = ACTION_REFRESH
            }
            try { context.startService(intent) } catch (_: Exception) { }
        }

        fun startDlna(context: Context) {
            val intent = Intent(context, FileServerService::class.java).apply { action = ACTION_START_DLNA }
            startServiceSafely(context, intent)
        }

        fun stopDlna(context: Context) {
            val intent = Intent(context, FileServerService::class.java).apply { action = ACTION_STOP_DLNA }
            startServiceSafely(context, intent)
        }

        fun rescanDlna(context: Context) {
            val server = dlnaServer
            if (server != null && server.isRunning) {
                server.reloadFoldersAndRescan()
                return
            }
            val intent = Intent(context, FileServerService::class.java).apply { action = ACTION_RESCAN_DLNA }
            try { context.startService(intent) } catch (_: Exception) { }
        }

        fun startRenderer(context: Context) {
            val intent = Intent(context, FileServerService::class.java).apply { action = ACTION_START_RENDERER }
            startServiceSafely(context, intent)
        }

        fun stopRenderer(context: Context) {
            val intent = Intent(context, FileServerService::class.java).apply { action = ACTION_STOP_RENDERER }
            startServiceSafely(context, intent)
        }

        fun isDlnaServerEnabled(context: Context): Boolean {
            return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getBoolean(KEY_DLNA_SERVER_ENABLED, false)
        }

        fun isDlnaRendererEnabled(context: Context): Boolean {
            return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getBoolean(KEY_DLNA_RENDERER_ENABLED, false)
        }

        fun setDlnaServerEnabled(context: Context, enabled: Boolean) {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit().putBoolean(KEY_DLNA_SERVER_ENABLED, enabled).apply()
        }

        fun setDlnaRendererEnabled(context: Context, enabled: Boolean) {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit().putBoolean(KEY_DLNA_RENDERER_ENABLED, enabled).apply()
        }

        /** Persists the FTP/SFTP enabled preference. */
        fun setFtpEnabled(context: Context, enabled: Boolean) {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit().putBoolean(KEY_FTP_ENABLED, enabled).apply()
        }

        fun setSftpEnabled(context: Context, enabled: Boolean) {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit().putBoolean(KEY_SFTP_ENABLED, enabled).apply()
        }

        fun isFtpEnabled(context: Context): Boolean {
            return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getBoolean(KEY_FTP_ENABLED, false)
        }

        fun isSftpEnabled(context: Context): Boolean {
            return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getBoolean(KEY_SFTP_ENABLED, false)
        }

        private fun startServiceSafely(context: Context, intent: Intent) {
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            } catch (e: Exception) {
                Log.e(TAG, "Failed to start FileServerService", e)
            }
        }
    }


    private val serviceJob = SupervisorJob()
    private val serviceScope = CoroutineScope(Dispatchers.Main + serviceJob)

    // Scope for blocking server shutdown. Kept separate from serviceJob so
    // onDestroy's serviceJob.cancel() can never cancel an in-flight stop —
    // a cancelled stop would leave the FTP/SFTP/DLNA server listening.
    private val serverStopScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        DlnaMediaIndex.onScanStateChanged = {
            postCurrentStateSnapshot()
        }
        serviceScope.launch(Dispatchers.IO) {
            cachedIpAddress = getDeviceIpAddress()
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Android 8.0+ requires that any service started via startForegroundService()
        // MUST call startForeground() within seconds, even if it is about to stop.
        val ftpRunning = ftpServer?.isRunning == true
        val sftpRunning = sftpServer?.isRunning == true
        val curDlnaRunning = dlnaServer?.isRunning == true
        val curRendererRunning = dlnaRenderer?.isRunning == true
        showForegroundNotification(
            ftpRunning || isFtpStarting,
            sftpRunning || isSftpStarting,
            curDlnaRunning || isDlnaStarting,
            curRendererRunning || isRendererStarting
        )

        when (intent?.action) {
            ACTION_START_FTP -> startFtpServer()
            ACTION_START_SFTP -> startSftpServer()
            ACTION_START_DLNA -> startDlnaServer()
            ACTION_RESCAN_DLNA -> dlnaServer?.takeIf { it.isRunning }?.reloadFoldersAndRescan()
            ACTION_START_RENDERER -> startRendererServer()
            ACTION_STOP_FTP -> { stopFtpServer(); setFtpEnabled(this, false) }
            ACTION_STOP_SFTP -> { stopSftpServer(); setSftpEnabled(this, false) }
            ACTION_STOP_DLNA -> { stopDlnaServer(); setDlnaServerEnabled(this, false) }
            ACTION_STOP_RENDERER -> { stopRendererServer(); setDlnaRendererEnabled(this, false) }
            ACTION_STOP_ALL -> {
                stopFtpServer()
                stopSftpServer()
                stopDlnaServer()
                stopRendererServer()
                setFtpEnabled(this, false)
                setSftpEnabled(this, false)
                setDlnaServerEnabled(this, false)
                setDlnaRendererEnabled(this, false)
                FtpSftpWidgetProvider.updateAllWidgets(this)
                updateState(false, false, false, false)
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_REFRESH -> { /* already called showForegroundNotification above */ }
        }

        // Re-check status after actions
        val fRunning = ftpServer?.isRunning == true
        val sRunning = sftpServer?.isRunning == true
        val dlnaRunning = dlnaServer?.isRunning == true
        val rendererRunning = dlnaRenderer?.isRunning == true

        if (!fRunning && !sRunning && !dlnaRunning && !rendererRunning && !isFtpStarting && !isSftpStarting && !isDlnaStarting && !isRendererStarting) {
            updateState(false, false, false, false)
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }

        // Update notification with new status
        showForegroundNotification(fRunning || isFtpStarting, sRunning || isSftpStarting, dlnaRunning || isDlnaStarting, rendererRunning || isRendererStarting)
        updateState(fRunning, sRunning, dlnaRunning, rendererRunning)

        return START_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        Log.i(TAG, "App task removed — stopping all servers")
        // Demote from foreground FIRST — required by Android 15 to avoid
        // ForegroundServiceDidNotStopInTimeException.
        stopForeground(STOP_FOREGROUND_REMOVE)
        // Server shutdown is blocking I/O — each stop method dispatches to
        // serverStopScope, so the main thread is never held.
        stopFtpServer()
        stopSftpServer()
        stopDlnaServer()
        stopRendererServer()
        setFtpEnabled(this, false)
        setSftpEnabled(this, false)
        setDlnaServerEnabled(this, false)
        setDlnaRendererEnabled(this, false)
        updateState(false, false, false, false)
        stopSelf()
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        super.onTimeout(startId, fgsType)
        Log.w(TAG, "FileServerService reached system timeout for fgsType $fgsType (startId $startId) — stopping service")
        // Demote from foreground immediately to prevent ForegroundServiceDidNotStopInTimeException on Android 15
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopFtpServer()
        stopSftpServer()
        stopDlnaServer()
        stopRendererServer()
        setFtpEnabled(this, false)
        setSftpEnabled(this, false)
        setDlnaServerEnabled(this, false)
        setDlnaRendererEnabled(this, false)
        FtpSftpWidgetProvider.updateAllWidgets(this)
        updateState(false, false, false, false)
        showTimeoutNotification()
        stopSelf()
    }

    private fun showTimeoutNotification() {
        try {
            val contentIntent = Intent(this, ServerHostActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val pendingIntent = PendingIntent.getActivity(
                this, 0, contentIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val notification = NotificationCompat.Builder(this, CHANNEL_ID)
                .setContentTitle(getString(R.string.file_server_title))
                .setContentText(getString(R.string.file_server_timeout_stopped))
                .setSmallIcon(R.drawable.ic_file_server)
                .setAutoCancel(true)
                .setContentIntent(pendingIntent)
                .build()
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.notify(NOTIFICATION_ID + 10, notification)
        } catch (_: Exception) {}
    }

    override fun onDestroy() {
        DlnaMediaIndex.onScanStateChanged = null
        super.onDestroy()
        // Demote from foreground before any cleanup — prevents
        // ForegroundServiceDidNotStopInTimeException on Android 15.
        stopForeground(STOP_FOREGROUND_REMOVE)
        // Server shutdown is blocking I/O — the stop methods dispatch to
        // serverStopScope (not serviceJob), so cancelling serviceJob below
        // cannot cancel the in-flight shutdown.
        stopFtpServer()
        stopSftpServer()
        stopDlnaServer()
        stopRendererServer()
        serviceJob.cancel()
        updateState(false, false, false, false)
    }

    private fun startFtpServer() {
        if (ftpServer?.isRunning == true || isFtpStarting) return
        isFtpStarting = true
        serviceScope.launch(Dispatchers.IO) {
            try {
                val ip = getDeviceIpAddress()
                val server = UfmFtpServer(this@FileServerService)
                server.start(bindAddress = ip)
                ftpServer = server
                setFtpEnabled(this@FileServerService, true)
                
                withContext(Dispatchers.Main) {
                    isFtpStarting = false
                    val sRunning = sftpServer?.isRunning == true
                    val dRunning = dlnaServer?.isRunning == true
                    val rRunning = dlnaRenderer?.isRunning == true
                    showForegroundNotification(true, sRunning || isSftpStarting, dRunning || isDlnaStarting, rRunning || isRendererStarting)
                    updateState(true, sRunning, dRunning, rRunning)
                }
            } catch (e: Exception) {
                Log.e(TAG, "Failed to start FTP server", e)
                withContext(Dispatchers.Main) {
                    isFtpStarting = false
                    setFtpEnabled(this@FileServerService, false)
                    FtpSftpWidgetProvider.updateAllWidgets(this@FileServerService)
                    checkServiceCleanup()
                }
            }
        }
    }

    private fun checkServiceCleanup() {
        val fRunning = ftpServer?.isRunning == true
        val sRunning = sftpServer?.isRunning == true
        val dRunning = dlnaServer?.isRunning == true
        val rRunning = dlnaRenderer?.isRunning == true
        if (!fRunning && !sRunning && !dRunning && !rRunning && !isFtpStarting && !isSftpStarting && !isDlnaStarting && !isRendererStarting) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun stopFtpServer() {
        isFtpStarting = false
        val server = ftpServer
        ftpServer = null
        // FTP shutdown blocks on the Mina acceptor unbind (DefaultIoFuture.await0)
        // — must run off the main thread.
        serverStopScope.launch {
            server?.stop()
        }
    }

    private fun startSftpServer() {
        if (sftpServer?.isRunning == true || isSftpStarting) return
        isSftpStarting = true
        serviceScope.launch(Dispatchers.IO) {
            try {
                val ip = getDeviceIpAddress()
                val server = UfmSftpServer(this@FileServerService)
                server.start(bindAddress = ip)
                sftpServer = server
                setSftpEnabled(this@FileServerService, true)

                withContext(Dispatchers.Main) {
                    isSftpStarting = false
                    val fRunning = ftpServer?.isRunning == true
                    val dRunning = dlnaServer?.isRunning == true
                    val rRunning = dlnaRenderer?.isRunning == true
                    showForegroundNotification(fRunning || isFtpStarting, true, dRunning || isDlnaStarting, rRunning || isRendererStarting)
                    updateState(fRunning, true, dRunning, rRunning)
                }
            } catch (e: Exception) {
                Log.e(TAG, "Failed to start SFTP server", e)
                withContext(Dispatchers.Main) {
                    isSftpStarting = false
                    setSftpEnabled(this@FileServerService, false)
                    FtpSftpWidgetProvider.updateAllWidgets(this@FileServerService)
                    checkServiceCleanup()
                }
            }
        }
    }

    private fun stopSftpServer() {
        isSftpStarting = false
        val server = sftpServer
        sftpServer = null
        // SFTP shutdown is blocking I/O — must run off the main thread.
        serverStopScope.launch {
            server?.stop()
        }
    }

    private fun startDlnaServer() {
        if (dlnaServer?.isRunning == true || isDlnaStarting) return
        dlnaStopRequested = false
        isDlnaStarting = true
        serviceScope.launch(Dispatchers.IO) {
            var server: UfmDlnaServer? = null
            try {
                val ip = getDeviceIpAddress()
                cachedIpAddress = ip
                server = UfmDlnaServer(this@FileServerService)
                startingDlnaServer = server
                if (dlnaStopRequested) {
                    startingDlnaServer = null
                    withContext(Dispatchers.Main) {
                        isDlnaStarting = false
                        checkServiceCleanup()
                    }
                    return@launch
                }
                val started = server.start(bindAddress = ip)
                startingDlnaServer = null
                if (!started || dlnaStopRequested) {
                    if (started) server.stop()
                    Log.e(TAG, "DLNA server failed or aborted start on $ip (started=$started, stopRequested=$dlnaStopRequested)")
                    withContext(Dispatchers.Main) {
                        isDlnaStarting = false
                        setDlnaServerEnabled(this@FileServerService, false)
                        FtpSftpWidgetProvider.updateAllWidgets(this@FileServerService)
                        refreshNotificationAfterChange()
                        checkServiceCleanup()
                    }
                    return@launch
                }
                dlnaServer = server
                setDlnaServerEnabled(this@FileServerService, true)
                try {
                    withContext(Dispatchers.Main) {
                        isDlnaStarting = false
                        refreshNotificationAfterChange()
                    }
                } catch (_: kotlinx.coroutines.CancellationException) {
                    isDlnaStarting = false
                }
            } catch (e: Exception) {
                startingDlnaServer = null
                server?.stop()
                Log.e(TAG, "Failed to start DLNA server", e)
                withContext(Dispatchers.Main) {
                    isDlnaStarting = false
                    setDlnaServerEnabled(this@FileServerService, false)
                    FtpSftpWidgetProvider.updateAllWidgets(this@FileServerService)
                    refreshNotificationAfterChange()
                    checkServiceCleanup()
                }
            }
        }
    }

    private fun stopDlnaServer() {
        dlnaStopRequested = true
        isDlnaStarting = false
        val server = dlnaServer
        val inFlight = startingDlnaServer
        dlnaServer = null
        startingDlnaServer = null
        // SSDP bye-bye sends UDP multicast — must run off main thread
        serverStopScope.launch {
            inFlight?.stop()
            if (server != null && server !== inFlight) {
                server.stop()
            }
        }
    }

    private fun startRendererServer() {
        if (dlnaRenderer?.isRunning == true || isRendererStarting) return
        isRendererStarting = true
        serviceScope.launch(Dispatchers.IO) {
            try {
                val ip = getDeviceIpAddress()
                cachedIpAddress = ip
                val renderer = DlnaRendererServer(this@FileServerService)
                val started = renderer.start(bindAddress = ip)
                if (!started) {
                    Log.e(TAG, "DLNA renderer failed to start on $ip")
                    withContext(Dispatchers.Main) {
                        isRendererStarting = false
                        setDlnaRendererEnabled(this@FileServerService, false)
                        FtpSftpWidgetProvider.updateAllWidgets(this@FileServerService)
                        refreshNotificationAfterChange()
                        checkServiceCleanup()
                    }
                    return@launch
                }
                dlnaRenderer = renderer
                setDlnaRendererEnabled(this@FileServerService, true)
                try {
                    withContext(Dispatchers.Main) {
                        isRendererStarting = false
                        refreshNotificationAfterChange()
                    }
                } catch (_: kotlinx.coroutines.CancellationException) {
                    // UI update cancelled, but server is running
                    isRendererStarting = false
                }
            } catch (e: Exception) {
                Log.e(TAG, "Failed to start DLNA renderer", e)
                withContext(Dispatchers.Main) {
                    isRendererStarting = false
                    setDlnaRendererEnabled(this@FileServerService, false)
                    FtpSftpWidgetProvider.updateAllWidgets(this@FileServerService)
                    refreshNotificationAfterChange()
                    checkServiceCleanup()
                }
            }
        }
    }

    private fun stopRendererServer() {
        isRendererStarting = false
        val server = dlnaRenderer
        dlnaRenderer = null
        // SSDP bye-bye sends UDP multicast — must run off main thread
        serverStopScope.launch {
            server?.stop()
        }
    }

    private fun showForegroundNotification(ftpRunning: Boolean, sftpRunning: Boolean, dlnaRunning: Boolean = false, rendererRunning: Boolean = false) {
        val ip = cachedIpAddress
        val lines = mutableListOf<String>()
        if (ftpRunning) lines.add("FTP: $ip:${UfmFtpServer.PORT} ⚠️ Unencrypted")
        if (sftpRunning) lines.add("SFTP: $ip:${UfmSftpServer.PORT} 🔒 Encrypted")
        if (dlnaRunning) {
            val dlnaPort = DlnaServerPrefs.getDlnaServerPort(this)
            lines.add("DLNA: $ip:$dlnaPort 📡 Media streaming")
        }
        if (rendererRunning) lines.add("DLNA Renderer: $ip 📡")

        val title = when {
            (ftpRunning || sftpRunning) && (dlnaRunning || rendererRunning) -> getString(R.string.file_server_title)
            ftpRunning && sftpRunning -> getString(R.string.file_server_ftp_sftp_running)
            ftpRunning -> getString(R.string.file_server_ftp_running)
            sftpRunning -> getString(R.string.file_server_sftp_running)
            dlnaRunning || rendererRunning -> getString(R.string.dlna_server_title)
            else -> getString(R.string.file_server_title)
        }

        val isMobile = !DeviceUtils.isTvDevice(this)

        val notificationBuilder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(title)
            .setContentText(lines.joinToString(" • "))
            .setSmallIcon(R.drawable.ic_file_server)
            .setOngoing(true)
            .setSilent(true)
            .setStyle(NotificationCompat.BigTextStyle().bigText(lines.joinToString("\n")))

        if (isMobile) {
            // Tap to open ServerHostActivity
            val contentIntent = Intent(this, ServerHostActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            notificationBuilder.setContentIntent(
                PendingIntent.getActivity(
                    this, 0, contentIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
            )
            // "Stop" action button
            val stopIntent = Intent(this, FileServerService::class.java).apply {
                action = ACTION_STOP_ALL
            }
            notificationBuilder.addAction(
                R.drawable.ic_close,
                getString(R.string.file_server_notification_stop),
                PendingIntent.getService(
                    this, 1, stopIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
            )
        }

        // Keep the widget in sync with the current server state
        FtpSftpWidgetProvider.updateAllWidgets(this)

        val notification = notificationBuilder.build()

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        } catch (e: Exception) {
            Log.e(TAG, "startForeground failed — stopping service gracefully", e)
            stopSelf()
        }
    }

    private fun refreshNotificationAfterChange() {
        val fRunning = ftpServer?.isRunning == true
        val sRunning = sftpServer?.isRunning == true
        val dRunning = dlnaServer?.isRunning == true
        val rRunning = dlnaRenderer?.isRunning == true
        showForegroundNotification(fRunning || isFtpStarting, sRunning || isSftpStarting, dRunning || isDlnaStarting, rRunning || isRendererStarting)
        updateState(fRunning, sRunning, dRunning, rRunning)
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.file_server_title),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.file_server_notification_desc)
            }
            (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
                .createNotificationChannel(channel)
        }
    }

    private fun postCurrentStateSnapshot() {
        synchronized(stateLock) {
            val ftpRunning = ftpServer?.isRunning == true
            val sftpRunning = sftpServer?.isRunning == true
            val dlnaRunning = dlnaServer?.isRunning == true
            val rendererRunning = dlnaRenderer?.isRunning == true
            val dlnaPort = if (dlnaRunning) DlnaServerPrefs.getDlnaServerPort(this) else 0
            val scan = DlnaMediaIndex.scanState
            _serverState.postValue(ServerState(
                ftpRunning = ftpRunning,
                sftpRunning = sftpRunning,
                dlnaRunning = dlnaRunning,
                rendererRunning = rendererRunning,
                ipAddress = cachedIpAddress,
                dlnaPort = dlnaPort,
                dlnaScanning = dlnaRunning && scan.isScanning,
                dlnaIndexedCount = if (dlnaRunning) scan.indexedMediaCount else 0,
                dlnaFolderCount = if (dlnaRunning) scan.folderCount else 0
            ))
        }
    }

    private fun updateState(ftpRunning: Boolean, sftpRunning: Boolean, dlnaRunning: Boolean = false, rendererRunning: Boolean = false) {
        synchronized(stateLock) {
            val ip = cachedIpAddress
            val dlnaPort = if (dlnaRunning) DlnaServerPrefs.getDlnaServerPort(this) else 0
            val scan = DlnaMediaIndex.scanState
            _serverState.postValue(ServerState(
                ftpRunning = ftpRunning,
                sftpRunning = sftpRunning,
                dlnaRunning = dlnaRunning,
                rendererRunning = rendererRunning,
                ipAddress = ip,
                dlnaPort = dlnaPort,
                dlnaScanning = dlnaRunning && scan.isScanning,
                dlnaIndexedCount = if (dlnaRunning) scan.indexedMediaCount else 0,
                dlnaFolderCount = if (dlnaRunning) scan.folderCount else 0
            ))
        }
    }

    fun getDeviceIpAddress(): String {
        val isTv = DeviceUtils.isTvDevice(this)

        // On TVs, skip WifiManager entirely — TVs are almost always on Ethernet
        // and WifiManager.connectionInfo.ipAddress returns 0 for wired connections,
        // which causes servers to advertise http://0.0.0.0:xxxx as their LOCATION.
        if (!isTv) {
            try {
                val wifiManager = applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
                @Suppress("DEPRECATION")
                val ip = wifiManager?.connectionInfo?.ipAddress ?: 0
                if (ip != 0) {
                    return String.format(
                        Locale.US,
                        "%d.%d.%d.%d",
                        ip and 0xff,
                        ip shr 8 and 0xff,
                        ip shr 16 and 0xff,
                        ip shr 24 and 0xff
                    )
                }
            } catch (_: Exception) { }
        }

        // Enumerate network interfaces — works for both Ethernet (TV) and WiFi.
        // On TV, prefer eth0 first (most common wired interface name), then wlan0,
        // then any other non-loopback IPv4 address.
        try {
            val interfaces = NetworkInterface.getNetworkInterfaces()
            val candidates = mutableListOf<String>()
            while (interfaces != null && interfaces.hasMoreElements()) {
                val iface = interfaces.nextElement()
                if (iface.isLoopback || !iface.isUp) continue
                val addresses = iface.inetAddresses
                while (addresses.hasMoreElements()) {
                    val addr = addresses.nextElement()
                    if (addr is Inet4Address && !addr.isLoopbackAddress) {
                        val ip = addr.hostAddress ?: continue
                        // Prioritise known TV Ethernet interface names
                        when {
                            iface.name.startsWith("eth") -> candidates.add(0, ip)
                            iface.name.startsWith("wlan") -> candidates.add(ip)
                            else -> candidates.add(ip)
                        }
                    }
                }
            }
            if (candidates.isNotEmpty()) return candidates.first()
        } catch (_: Exception) { }

        return "0.0.0.0"
    }
}

/**
 * Observable state of the file servers.
 */
data class ServerState(
    val ftpRunning: Boolean = false,
    val sftpRunning: Boolean = false,
    val dlnaRunning: Boolean = false,
    val rendererRunning: Boolean = false,
    val ipAddress: String = "0.0.0.0",
    val dlnaPort: Int = 0,
    val dlnaScanning: Boolean = false,
    val dlnaIndexedCount: Int = 0,
    val dlnaFolderCount: Int = 0
) {
    val ftpAddress: String get() = "$ipAddress:${UfmFtpServer.PORT}"
    val sftpAddress: String get() = "$ipAddress:${UfmSftpServer.PORT}"
    val dlnaAddress: String get() = if (dlnaRunning && dlnaPort > 0) "$ipAddress:$dlnaPort" else "N/A"
    val anyRunning: Boolean get() = ftpRunning || sftpRunning || dlnaRunning || rendererRunning
}
