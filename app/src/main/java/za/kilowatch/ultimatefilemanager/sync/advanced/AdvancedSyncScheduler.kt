package za.kilowatch.ultimatefilemanager.sync.advanced

import android.content.Context
import android.os.Build
import android.provider.MediaStore
import androidx.work.*
import java.util.Calendar
import java.util.concurrent.TimeUnit

object AdvancedSyncScheduler {

    private const val FALLBACK_PERIODIC_WORK = "instant_sync_fallback_periodic"
    private const val FALLBACK_URI_WORK = "instant_sync_fallback_uri"
    private const val FALLBACK_TAG = "instant_sync_fallback"

    fun scheduleSync(context: Context, profile: AdvancedSyncProfile) {
        val workName = "advanced_sync_${profile.id}"

        if (!profile.enabled || profile.scheduleType == "manual") {
            cancelScheduledWorkOnly(context, profile.id)
            return
        }

        val networkType = when {
            profile.destLocalUri.isNotBlank() -> NetworkType.NOT_REQUIRED
            profile.wifiOnly -> NetworkType.UNMETERED
            else -> NetworkType.CONNECTED
        }
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(networkType)
            .build()

        val inputData = workDataOf("PROFILE_ID" to profile.id)

        when (profile.scheduleType) {
            "scheduled" -> {
                val delayMinutes = computeInitialDelayMinutes(profile)
                val intervalMinutes = when (profile.scheduledPeriod) {
                    "weekly"  -> TimeUnit.DAYS.toMinutes(7)
                    "monthly" -> TimeUnit.DAYS.toMinutes(30)
                    else      -> TimeUnit.DAYS.toMinutes(1) // daily
                }

                val workRequest = PeriodicWorkRequestBuilder<AdvancedSyncWorker>(
                    intervalMinutes, TimeUnit.MINUTES
                )
                    .setInitialDelay(delayMinutes, TimeUnit.MINUTES)
                    .setConstraints(constraints)
                    .setInputData(inputData)
                    .addTag("advanced_sync")
                    .build()

                WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                    workName,
                    ExistingPeriodicWorkPolicy.UPDATE,
                    workRequest
                )
            }
            else -> {
                // interval sync (default) — WorkManager enforces a 15-minute minimum periodic interval
                val interval = profile.intervalMinutes.toLong().coerceAtLeast(15)

                val workRequest = PeriodicWorkRequestBuilder<AdvancedSyncWorker>(
                    interval, TimeUnit.MINUTES
                )
                    .setConstraints(constraints)
                    .setInputData(inputData)
                    .addTag("advanced_sync")
                    .build()

                WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                    workName,
                    ExistingPeriodicWorkPolicy.UPDATE,
                    workRequest
                )
            }
        }
    }

    /**
     * Arms or cancels WorkManager fallback monitoring (`ContentUriTrigger` + 15-min periodic
     * catch-up) depending on whether any watchable instant-sync profile is enabled.
     */
    fun syncInstantFallback(context: Context) {
        val appCtx = context.applicationContext
        if (InstantSyncWatcher.hasWatchableInstantProfiles(appCtx)) {
            armPeriodicFallback(appCtx)
            armContentUriTrigger(appCtx)
        } else {
            cancelInstantFallback(appCtx)
        }
    }

    private fun armPeriodicFallback(context: Context) {
        val constraints = Constraints.Builder()
            .setRequiresBatteryNotLow(true)
            .build()
        val request = PeriodicWorkRequestBuilder<InstantSyncFallbackWorker>(15, TimeUnit.MINUTES)
            .setConstraints(constraints)
            .addTag(FALLBACK_TAG)
            .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            FALLBACK_PERIODIC_WORK,
            ExistingPeriodicWorkPolicy.KEEP,
            request
        )
    }

    fun armContentUriTrigger(context: Context, fromWorker: Boolean = false) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return
        val constraints = Constraints.Builder()
            .addContentUriTrigger(MediaStore.Files.getContentUri("external"), true)
            .setTriggerContentUpdateDelay(5, TimeUnit.SECONDS)
            .setTriggerContentMaxDelay(30, TimeUnit.SECONDS)
            .setRequiresBatteryNotLow(true)
            .build()
        val request = OneTimeWorkRequestBuilder<InstantSyncFallbackWorker>()
            .setConstraints(constraints)
            .setInputData(workDataOf(InstantSyncFallbackWorker.KEY_REARM_URI_TRIGGER to true))
            .addTag(FALLBACK_TAG)
            .build()
        val policy = if (fromWorker) ExistingWorkPolicy.APPEND_OR_REPLACE else ExistingWorkPolicy.KEEP
        WorkManager.getInstance(context).enqueueUniqueWork(
            FALLBACK_URI_WORK,
            policy,
            request
        )
    }

    fun cancelInstantFallback(context: Context) {
        val wm = WorkManager.getInstance(context)
        wm.cancelUniqueWork(FALLBACK_PERIODIC_WORK)
        wm.cancelUniqueWork(FALLBACK_URI_WORK)
    }

    private fun computeInitialDelayMinutes(profile: AdvancedSyncProfile): Long {
        val now = Calendar.getInstance()
        val target = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, profile.scheduledHour)
            set(Calendar.MINUTE, profile.scheduledMinute)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }

        if (profile.scheduledPeriod == "weekly") {
            val calDay = ((profile.scheduledDayOfWeek % 7) + 1)
                .coerceIn(Calendar.SUNDAY, Calendar.SATURDAY)
            target.set(Calendar.DAY_OF_WEEK, calDay)
            if (target.before(now) || target == now) {
                target.add(Calendar.WEEK_OF_YEAR, 1)
            }
        } else if (profile.scheduledPeriod == "monthly") {
            target.set(Calendar.DAY_OF_MONTH, profile.scheduledDayOfMonth.coerceIn(1, 28))
            if (target.before(now) || target == now) {
                target.add(Calendar.MONTH, 1)
            }
        } else {
            // daily
            if (target.before(now) || target == now) {
                target.add(Calendar.DAY_OF_YEAR, 1)
            }
        }

        val delayMs = target.timeInMillis - now.timeInMillis
        return TimeUnit.MILLISECONDS.toMinutes(delayMs).coerceAtLeast(1)
    }

    private fun cancelScheduledWorkOnly(context: Context, profileId: String) {
        WorkManager.getInstance(context).cancelUniqueWork("advanced_sync_$profileId")
    }

    fun cancelSync(context: Context, profileId: String) {
        val wm = WorkManager.getInstance(context)
        wm.cancelUniqueWork("advanced_sync_$profileId")
        wm.cancelUniqueWork(InstantSyncWatcher.instantWorkName(profileId))
    }

    fun cancelAll(context: Context) {
        val wm = WorkManager.getInstance(context)
        wm.cancelAllWorkByTag("advanced_sync")
        wm.cancelAllWorkByTag(FALLBACK_TAG)
    }
}
