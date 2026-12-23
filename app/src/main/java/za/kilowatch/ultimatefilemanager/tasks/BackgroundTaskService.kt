package za.kilowatch.ultimatefilemanager.tasks

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import za.kilowatch.ultimatefilemanager.R
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Unbound foreground service (dataSync) hosting the unified persistent notification
 * for all active, paused, and conflict-waiting background tasks.
 *
 * Redacts Vault task names/paths/errors unconditionally (SEC-§8.12 / clarifications A5).
 * Gracefully skips notification posting if POST_NOTIFICATIONS is denied on API 33+ (FR-19).
 */
class BackgroundTaskService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val notificationExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "ufm-bg-task-notif").apply { isDaemon = true }
    }
    private val isDestroyedFlag = AtomicBoolean(false)
    private val lastNotifUpdateMs = AtomicLong(0L)
    private val idleStopScheduled = AtomicBoolean(false)
    private val latestStartId = AtomicInteger(0)

    private val conflictLock = Any()
    private val lastPostedConflictIds = HashSet<String>()

    private var lastSummarySignature: String = ""
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

    private val stopIfIdleRunnable = Runnable {
        idleStopScheduled.set(false)
        if (BackgroundTaskRegistry.summaryCounts().totalOngoing == 0) {
            releaseLocks()
            stopForegroundCompat()
            stopSelfResult(latestStartId.get())
        }
    }

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        isDestroyedFlag.set(false)
        createChannel()
        serviceScope.launch {
            BackgroundTaskRegistry.tasks.collectLatest { list ->
                val counts = BackgroundTaskOrdering.summarize(list)
                val sig = "${counts.activeCount}:${counts.pausedCount}:${counts.conflictCount}"
                val stateChanged = sig != lastSummarySignature
                lastSummarySignature = sig

                if (counts.activeCount > 0) acquireLocks() else releaseLocks()

                if (stateChanged) {
                    updateNotifications(list, force = true)
                } else {
                    val elapsed = System.currentTimeMillis() - lastNotifUpdateMs.get()
                    if (elapsed < NOTIF_THROTTLE_MS) {
                        delay(NOTIF_THROTTLE_MS - elapsed)
                    }
                    updateNotifications(BackgroundTaskRegistry.snapshot(), force = true)
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        latestStartId.set(startId)
        val current = BackgroundTaskRegistry.snapshot()
        val counts = BackgroundTaskOrdering.summarize(current)

        val summaryNotif = buildSummaryNotification(current, counts)
        safeStartForeground(SUMMARY_NOTIFICATION_ID, summaryNotif)

        if (counts.totalOngoing == 0) {
            scheduleStopIfIdle(IDLE_STOP_DELAY_MS)
        } else {
            cancelIdleStop()
            if (counts.activeCount > 0) acquireLocks() else releaseLocks()
            updateNotifications(current, force = true)
        }
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onTimeout(startId: Int, fgsType: Int) {
        releaseLocks()
        clearConflictNotificationsNow()
        stopForegroundCompat()
        BackgroundTaskRegistry.pauseAll()
        if (canPostNotifications()) {
            val nm = getSystemService(NotificationManager::class.java)
            val openIntent = buildOpenTasksPendingIntent(null, 9949)
            val timeoutNotif = NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_background_tasks)
                .setContentTitle(getString(R.string.background_tasks_notif_timeout_title))
                .setContentText(getString(R.string.background_tasks_notif_timeout_text))
                .setStyle(
                    NotificationCompat.BigTextStyle()
                        .bigText(getString(R.string.background_tasks_notif_timeout_text))
                )
                .setAutoCancel(true)
                .setContentIntent(openIntent)
                .build()
            nm?.notify(TIMEOUT_NOTIFICATION_ID, timeoutNotif)
        }
        stopSelf()
    }

    override fun onDestroy() {
        isRunning = false
        isDestroyedFlag.set(true)
        cancelIdleStop()
        serviceScope.cancel()
        clearConflictNotificationsNow()
        notificationExecutor.shutdownNow()
        releaseLocks()
        super.onDestroy()
    }

    private fun safeStartForeground(id: Int, notification: Notification) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ServiceCompat.startForeground(
                    this,
                    id,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                )
            } else {
                startForeground(id, notification)
            }
        } catch (_: Exception) {
            // Avoid ForegroundServiceStartNotAllowedException crashing active tasks.
        }
    }

    private fun stopForegroundCompat() {
        try {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        } catch (_: Exception) {
            // Ignore if already detached.
        }
    }

    private fun updateNotifications(tasks: List<BackgroundTaskState>, force: Boolean) {
        if (isDestroyedFlag.get()) return
        val counts = BackgroundTaskOrdering.summarize(tasks)
        if (counts.totalOngoing == 0) {
            clearConflictNotificationsNow()
            scheduleStopIfIdle(IDLE_STOP_DELAY_MS)
            return
        }
        cancelIdleStop()

        val now = System.currentTimeMillis()
        if (!force && now - lastNotifUpdateMs.get() < NOTIF_THROTTLE_MS) {
            return
        }
        lastNotifUpdateMs.set(now)

        if (!canPostNotifications()) return

        try {
            notificationExecutor.execute {
                if (isDestroyedFlag.get()) return@execute
                val nm = getSystemService(NotificationManager::class.java) ?: return@execute
                nm.notify(SUMMARY_NOTIFICATION_ID, buildSummaryNotification(tasks, counts))

                val activeConflicts = tasks.filter { it.status == BackgroundTaskStatus.WAITING_CONFLICT }
                val activeConflictIds = activeConflicts.mapTo(HashSet()) { it.id }

                val toCancel = synchronized(conflictLock) {
                    val stale = lastPostedConflictIds.filter { it !in activeConflictIds }
                    lastPostedConflictIds.clear()
                    lastPostedConflictIds.addAll(activeConflictIds)
                    stale
                }
                for (oldId in toCancel) {
                    nm.cancel(conflictNotificationId(oldId))
                }

                for (conflictTask in activeConflicts) {
                    val safeTask = redactedLocalized(conflictTask)
                    val notifId = conflictNotificationId(conflictTask.id)
                    val notif = NotificationCompat.Builder(this, CHANNEL_ID)
                        .setSmallIcon(R.drawable.ic_warning_badge)
                        .setContentTitle(getString(R.string.background_tasks_notif_conflict_title))
                        .setContentText(safeTask.title)
                        .setOngoing(true)
                        .setOnlyAlertOnce(true)
                        .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                        .setContentIntent(buildOpenTasksPendingIntent(conflictTask.id, notifId))
                        .addAction(
                            0,
                            getString(R.string.background_tasks_action_cancel),
                            buildActionPendingIntent(
                                BackgroundTaskActionReceiver.ACTION_CANCEL_TASK,
                                conflictTask.id,
                                notifId + 1000
                            )
                        )
                        .build()
                    nm.notify(notifId, notif)
                }
            }
        } catch (_: RejectedExecutionException) {
            // Service is tearing down; safe to ignore.
        }
    }

    private fun clearConflictNotificationsNow() {
        val nm = getSystemService(NotificationManager::class.java) ?: return
        val toCancel = synchronized(conflictLock) {
            val copy = lastPostedConflictIds.toList()
            lastPostedConflictIds.clear()
            copy
        }
        for (oldId in toCancel) {
            nm.cancel(conflictNotificationId(oldId))
        }
    }

    private fun redactedLocalized(task: BackgroundTaskState): BackgroundTaskState {
        return BackgroundTaskRedactor.redactIfNeeded(
            state = task,
            vaultUnlocked = BackgroundTaskRegistry.isVaultUnlocked(),
            forNotification = true,
            redactedTitle = getString(R.string.background_tasks_vault_redacted_title),
            redactedSubtitle = getString(R.string.background_tasks_vault_redacted_subtitle)
        )
    }

    private fun buildSummaryNotification(
        tasks: List<BackgroundTaskState>,
        counts: TaskSummaryCounts
    ): Notification {
        val ongoing = tasks.filter { it.status.isActiveOrWaiting }
        val singleTask = ongoing.singleOrNull()?.let { redactedLocalized(it) }

        val title = when {
            singleTask != null -> singleTask.title
            counts.conflictCount > 0 -> getString(R.string.background_tasks_notif_conflict_summary, counts.conflictCount)
            else -> getString(R.string.background_tasks_title)
        }

        val text = if (singleTask != null) {
            when (singleTask.status) {
                BackgroundTaskStatus.WAITING_CONFLICT -> getString(R.string.background_tasks_notif_conflict_title)
                BackgroundTaskStatus.PAUSING -> getString(R.string.background_tasks_status_pausing)
                BackgroundTaskStatus.PAUSED -> getString(R.string.background_tasks_status_paused)
                else -> {
                    val pct = singleTask.progressPercent
                    if (singleTask.indeterminate) {
                        singleTask.currentItemName.ifBlank { getString(R.string.background_tasks_status_running) }
                    } else {
                        "$pct% — ${singleTask.currentItemName.ifBlank { getString(R.string.background_tasks_status_running) }}"
                    }
                }
            }
        } else {
            buildList {
                if (counts.activeCount > 0) add(getString(R.string.background_tasks_notif_running_summary, counts.activeCount))
                if (counts.pausedCount > 0) add(getString(R.string.background_tasks_notif_paused_summary, counts.pausedCount))
                if (counts.conflictCount > 0) add(getString(R.string.background_tasks_notif_conflict_summary, counts.conflictCount))
            }.joinToString(" • ").ifBlank { getString(R.string.settings_background_tasks_subtitle_idle) }
        }

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_background_tasks)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(counts.totalOngoing > 0)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setContentIntent(buildOpenTasksPendingIntent(singleTask?.id, SUMMARY_NOTIFICATION_ID))

        if (singleTask != null && singleTask.status == BackgroundTaskStatus.RUNNING) {
            if (singleTask.indeterminate) {
                builder.setProgress(0, 0, true)
            } else {
                builder.setProgress(100, singleTask.progressPercent, false)
            }
        } else if (counts.activeCount > 0) {
            val activeTasks = ongoing.filter { it.status == BackgroundTaskStatus.RUNNING }
            if (activeTasks.isEmpty()) {
                builder.setProgress(0, 0, true)
            } else {
                val avg = activeTasks.map { it.progressPercent }.average().toInt().coerceIn(0, 100)
                val allIndeterminate = activeTasks.all { it.indeterminate }
                builder.setProgress(100, avg, allIndeterminate)
            }
        }

        if (counts.pausableActiveCount > 0) {
            builder.addAction(
                0,
                getString(R.string.background_tasks_pause_all),
                buildActionPendingIntent(BackgroundTaskActionReceiver.ACTION_PAUSE_ALL, null, 2001)
            )
        } else if (counts.pausedCount > 0) {
            builder.addAction(
                0,
                getString(R.string.background_tasks_resume_all),
                buildActionPendingIntent(BackgroundTaskActionReceiver.ACTION_RESUME_ALL, null, 2002)
            )
        }

        if (counts.totalOngoing > 0) {
            builder.addAction(
                0,
                getString(R.string.background_tasks_cancel_all),
                buildActionPendingIntent(BackgroundTaskActionReceiver.ACTION_CANCEL_ALL, null, 2003)
            )
        }

        return builder.build()
    }

    private fun buildOpenTasksPendingIntent(focusTaskId: String?, requestCode: Int): PendingIntent {
        val intent = Intent(this, BackgroundTasksActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            if (!focusTaskId.isNullOrBlank()) {
                data = Uri.parse("ufm://tasks/open/$focusTaskId")
                putExtra(BackgroundTasksActivity.EXTRA_FOCUS_TASK_ID, focusTaskId)
            }
        }
        return PendingIntent.getActivity(
            this,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun buildActionPendingIntent(action: String, taskId: String?, requestCode: Int): PendingIntent {
        val intent = Intent(this, BackgroundTaskActionReceiver::class.java).apply {
            this.action = action
            if (!taskId.isNullOrBlank()) {
                data = Uri.parse("ufm://tasks/action/$taskId/$action")
                putExtra(BackgroundTaskActionReceiver.EXTRA_TASK_ID, taskId)
            }
        }
        return PendingIntent.getBroadcast(
            this,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun conflictNotificationId(taskId: String): Int =
        CONFLICT_NOTIFICATION_BASE_ID + (taskId.hashCode() and 0x7FFF)

    private fun canPostNotifications(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    private fun scheduleStopIfIdle(delayMs: Long) {
        if (idleStopScheduled.compareAndSet(false, true)) {
            mainHandler.postDelayed(stopIfIdleRunnable, delayMs)
        }
    }

    private fun cancelIdleStop() {
        if (idleStopScheduled.getAndSet(false)) {
            mainHandler.removeCallbacks(stopIfIdleRunnable)
        }
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java) ?: return
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.background_tasks_notif_channel),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.background_tasks_notif_channel_desc)
                setShowBadge(false)
            }
            nm.createNotificationChannel(channel)
        }
    }

    private fun acquireLocks() {
        try {
            val pm = getSystemService(PowerManager::class.java)
            if (pm != null && wakeLock == null) {
                wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "UFM:BackgroundTaskWakeLock")
                    .apply {
                        setReferenceCounted(false)
                        acquire(WAKE_LOCK_TIMEOUT_MS)
                    }
            }
        } catch (_: Exception) {
        }
        try {
            val wm = applicationContext.getSystemService(WifiManager::class.java)
            if (wm != null && wifiLock == null) {
                val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                } else {
                    @Suppress("DEPRECATION")
                    WifiManager.WIFI_MODE_FULL_HIGH_PERF
                }
                wifiLock = wm.createWifiLock(mode, "UFM:BackgroundTaskWifiLock").apply {
                    setReferenceCounted(false)
                    acquire()
                }
            }
        } catch (_: Exception) {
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

    companion object {
        const val CHANNEL_ID = "ufm_background_tasks"
        const val SUMMARY_NOTIFICATION_ID = 9950
        const val TIMEOUT_NOTIFICATION_ID = 9951
        private const val CONFLICT_NOTIFICATION_BASE_ID = 9960
        private const val NOTIF_THROTTLE_MS = 400L
        private const val IDLE_STOP_DELAY_MS = 1000L
        private const val WAKE_LOCK_TIMEOUT_MS = 6L * 60L * 60L * 1000L // 6h cap matching Android 15 dataSync

        @Volatile
        var isRunning: Boolean = false
            private set

        fun startOrUpdate(context: Context) {
            val appCtx = context.applicationContext
            val intent = Intent(appCtx, BackgroundTaskService::class.java)
            try {
                if (BackgroundTaskRegistry.isAppInForeground) {
                    appCtx.startService(intent)
                } else {
                    ContextCompat.startForegroundService(appCtx, intent)
                }
            } catch (_: Exception) {
                // Swallow Android 12+ background start restrictions; tasks still run in-process.
            }
        }
    }
}
