package za.kilowatch.ultimatefilemanager.download

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import za.kilowatch.ultimatefilemanager.download.db.DownloadDatabase
import za.kilowatch.ultimatefilemanager.download.db.DownloadScheduleEntity
import java.util.Calendar
import java.util.concurrent.TimeUnit

/**
 * Android-15-safe WorkManager worker that triggers scheduled Download Manager start and stop windows.
 * Uses unique one-shot chains computed to the exact next start/stop wall-clock boundary.
 */
class DownloadScheduleWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val action = inputData.getString(KEY_ACTION) ?: return@withContext Result.success()
        val dao = DownloadDatabase.getInstance(applicationContext).downloadDao()
        val schedule = dao.getScheduleSync()

        if (schedule == null || !schedule.enabled) {
            return@withContext Result.success()
        }

        try {
            when (action) {
                ACTION_START_WINDOW -> {
                    Log.i(TAG, "Schedule START window triggered")
                    DownloadTransferManager.applyScheduleWindowStart(applicationContext)
                    if (schedule.recurrence == RECURRENCE_ONCE && !schedule.stopEnabled) {
                        dao.upsertScheduleSync(schedule.copy(enabled = false))
                    } else if (schedule.recurrence != RECURRENCE_ONCE) {
                        enqueueNextStart(applicationContext, schedule)
                    }
                }
                ACTION_STOP_WINDOW -> {
                    Log.i(TAG, "Schedule STOP window triggered")
                    DownloadTransferManager.applyScheduleWindowStop(applicationContext)
                    if (schedule.recurrence == RECURRENCE_ONCE) {
                        dao.upsertScheduleSync(schedule.copy(enabled = false))
                    } else {
                        enqueueNextStop(applicationContext, schedule)
                    }
                }
            }
            Result.success()
        } catch (e: Exception) {
            Log.w(TAG, "Schedule worker error for action=$action", e)
            Result.retry()
        }
    }

    companion object {
        private const val TAG = "DownloadScheduleWorker"
        const val WORK_NAME_START = "ufm_download_schedule_start"
        const val WORK_NAME_STOP = "ufm_download_schedule_stop"
        const val KEY_ACTION = "key_schedule_action"
        const val ACTION_START_WINDOW = "action_start_window"
        const val ACTION_STOP_WINDOW = "action_stop_window"

        const val RECURRENCE_ONCE = "ONCE"
        const val RECURRENCE_DAILY = "DAILY"
        const val RECURRENCE_WEEKLY = "WEEKLY"

        fun scheduleFromDb(context: Context) {
            val appCtx = context.applicationContext
            val schedule = DownloadDatabase.getInstance(appCtx).downloadDao().getScheduleSync()
            if (schedule == null || !schedule.enabled) {
                cancelAll(appCtx)
                return
            }
            enqueueNextStart(appCtx, schedule)
            if (schedule.stopEnabled) {
                enqueueNextStop(appCtx, schedule)
            } else {
                WorkManager.getInstance(appCtx).cancelUniqueWork(WORK_NAME_STOP)
            }
        }

        fun cancelAll(context: Context) {
            val wm = WorkManager.getInstance(context.applicationContext)
            wm.cancelUniqueWork(WORK_NAME_START)
            wm.cancelUniqueWork(WORK_NAME_STOP)
        }

        private fun enqueueNextStart(context: Context, schedule: DownloadScheduleEntity) {
            val delayMs = computeNextTriggerDelayMs(
                hour = schedule.startHour,
                minute = schedule.startMinute,
                recurrence = schedule.recurrence,
                daysMask = schedule.daysMask
            )
            if (delayMs < 0L) return
            val request = OneTimeWorkRequestBuilder<DownloadScheduleWorker>()
                .setInitialDelay(delayMs, TimeUnit.MILLISECONDS)
                .setInputData(workDataOf(KEY_ACTION to ACTION_START_WINDOW))
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(
                WORK_NAME_START,
                ExistingWorkPolicy.REPLACE,
                request
            )
        }

        private fun enqueueNextStop(context: Context, schedule: DownloadScheduleEntity) {
            val delayMs = computeNextTriggerDelayMs(
                hour = schedule.stopHour,
                minute = schedule.stopMinute,
                recurrence = schedule.recurrence,
                daysMask = schedule.daysMask
            )
            if (delayMs < 0L) return
            val request = OneTimeWorkRequestBuilder<DownloadScheduleWorker>()
                .setInitialDelay(delayMs, TimeUnit.MILLISECONDS)
                .setInputData(workDataOf(KEY_ACTION to ACTION_STOP_WINDOW))
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(
                WORK_NAME_STOP,
                ExistingWorkPolicy.REPLACE,
                request
            )
        }

        /**
         * Computes milliseconds from [nowMillis] until the next matching (hour, minute) boundary.
         * Bitmask convention: Mon=1 (bit 0), Tue=2 (bit 1), ..., Sun=64 (bit 6).
         */
        fun computeNextTriggerDelayMs(
            hour: Int,
            minute: Int,
            recurrence: String,
            daysMask: Int,
            nowMillis: Long = System.currentTimeMillis()
        ): Long {
            val cal = Calendar.getInstance().apply {
                timeInMillis = nowMillis
                set(Calendar.HOUR_OF_DAY, hour.coerceIn(0, 23))
                set(Calendar.MINUTE, minute.coerceIn(0, 59))
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }

            if (cal.timeInMillis <= nowMillis + 1000L) {
                cal.add(Calendar.DAY_OF_YEAR, 1)
            }

            if (recurrence == RECURRENCE_WEEKLY) {
                val effectiveMask = if (daysMask and 0x7F == 0) 0x7F else (daysMask and 0x7F)
                for (offset in 0 until 8) {
                    val bit = calendarDayToBit(cal.get(Calendar.DAY_OF_WEEK))
                    if ((effectiveMask and bit) != 0) {
                        return (cal.timeInMillis - nowMillis).coerceAtLeast(1000L)
                    }
                    cal.add(Calendar.DAY_OF_YEAR, 1)
                }
                return -1L
            }

            return (cal.timeInMillis - nowMillis).coerceAtLeast(1000L)
        }

        private fun calendarDayToBit(calDay: Int): Int = when (calDay) {
            Calendar.MONDAY -> 1 shl 0
            Calendar.TUESDAY -> 1 shl 1
            Calendar.WEDNESDAY -> 1 shl 2
            Calendar.THURSDAY -> 1 shl 3
            Calendar.FRIDAY -> 1 shl 4
            Calendar.SATURDAY -> 1 shl 5
            Calendar.SUNDAY -> 1 shl 6
            else -> 1 shl 0
        }
    }
}
