package za.kilowatch.ultimatefilemanager.tools.common

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.util.GoRoLog
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Reusable foreground WorkManager worker for long-running offline Tools Hub jobs.
 * Supports determinate progress (0..100%), cooperative cancellation, and guaranteed temp cleanup.
 */
class ToolOperationWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    fun interface ToolJob {
        fun execute(
            context: Context,
            onProgress: (Int) -> Unit,
            isCancelled: () -> Boolean
        ): ToolJobResult
    }

    data class ToolJobResult(
        val success: Boolean,
        val outputPaths: List<String> = emptyList(),
        val message: String? = null
    )

    companion object {
        private const val TAG = "ToolOperationWorker"
        const val CHANNEL_ID = "ufm_tools_ops_channel"
        const val KEY_JOB_ID = "job_id"
        const val KEY_TITLE = "title"
        const val KEY_PROGRESS = "progress"
        const val KEY_OUTPUT_PATHS = "output_paths"
        const val KEY_MESSAGE = "message"

        private val pendingJobs = ConcurrentHashMap<String, ToolJob>()
        private val cancelFlags = ConcurrentHashMap<String, AtomicBoolean>()

        fun enqueue(
            context: Context,
            title: String,
            job: ToolJob
        ): Pair<UUID, String> {
            val jobId = UUID.randomUUID().toString()
            pendingJobs[jobId] = job
            cancelFlags[jobId] = AtomicBoolean(false)

            val request = OneTimeWorkRequestBuilder<ToolOperationWorker>()
                .setInputData(
                    workDataOf(
                        KEY_JOB_ID to jobId,
                        KEY_TITLE to title
                    )
                )
                .addTag("ufm_tool_op")
                .build()

            WorkManager.getInstance(context.applicationContext).enqueue(request)
            return request.id to jobId
        }

        fun cancelJob(context: Context, workId: UUID, jobId: String) {
            cancelFlags[jobId]?.set(true)
            WorkManager.getInstance(context.applicationContext).cancelWorkById(workId)
        }
    }

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val jobId = inputData.getString(KEY_JOB_ID) ?: return@withContext Result.failure()
        val title = inputData.getString(KEY_TITLE) ?: applicationContext.getString(R.string.tool_processing)
        val job = pendingJobs.remove(jobId) ?: return@withContext Result.failure(
            workDataOf(KEY_MESSAGE to applicationContext.getString(R.string.tool_cancelled))
        )
        val cancelFlag = cancelFlags[jobId] ?: AtomicBoolean(false)
        val notificationId = (jobId.hashCode() and 0x7FFFFFFF) + 41000

        try {
            setForeground(createForegroundInfo(notificationId, title, 0))
            var lastReported = -1
            val result = job.execute(
                applicationContext,
                onProgress = { pct ->
                    val clamped = pct.coerceIn(0, 100)
                    if (clamped != lastReported) {
                        lastReported = clamped
                        setProgressAsync(workDataOf(KEY_PROGRESS to clamped))
                        updateNotification(notificationId, title, clamped)
                    }
                },
                isCancelled = { isStopped || cancelFlag.get() }
            )

            if (isStopped || cancelFlag.get()) {
                return@withContext Result.failure(
                    workDataOf(KEY_MESSAGE to applicationContext.getString(R.string.tool_cancelled))
                )
            }

            if (result.success) {
                ToolFileStagingHelper.notifyMediaScanner(
                    applicationContext,
                    result.outputPaths.map { File(it) }
                )
                Result.success(
                    workDataOf(
                        KEY_OUTPUT_PATHS to result.outputPaths.toTypedArray(),
                        KEY_MESSAGE to (result.message ?: "")
                    )
                )
            } else {
                Result.failure(
                    workDataOf(KEY_MESSAGE to (result.message ?: applicationContext.getString(R.string.tool_error_invalid_file)))
                )
            }
        } catch (e: Exception) {
            GoRoLog.e(TAG, "Tool operation $title failed", e)
            Result.failure(workDataOf(KEY_MESSAGE to (e.message ?: applicationContext.getString(R.string.tool_error_invalid_file))))
        } finally {
            cancelFlags.remove(jobId)
        }
    }

    private fun ensureChannel() {
        val nm = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            val ch = NotificationChannel(
                CHANNEL_ID,
                applicationContext.getString(R.string.tools_hub_title),
                NotificationManager.IMPORTANCE_LOW
            )
            nm.createNotificationChannel(ch)
        }
    }

    private fun createForegroundInfo(notificationId: Int, title: String, progress: Int): ForegroundInfo {
        ensureChannel()
        val notification = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_tools_hub)
            .setContentTitle(title)
            .setContentText(applicationContext.getString(R.string.tool_processing_pct, progress))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(100, progress, progress == 0)
            .build()

        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(notificationId, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(notificationId, notification)
        }
    }

    private fun updateNotification(notificationId: Int, title: String, progress: Int) {
        try {
            val nm = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val notification = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_tools_hub)
                .setContentTitle(title)
                .setContentText(applicationContext.getString(R.string.tool_processing_pct, progress))
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setProgress(100, progress, false)
                .build()
            nm.notify(notificationId, notification)
        } catch (_: Exception) {
        }
    }
}
