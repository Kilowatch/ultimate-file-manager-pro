package za.kilowatch.ultimatefilemanager.settings

import android.content.Context
import android.util.Log
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

/**
 * Battery-friendly periodic background worker that checks favorite folders opted into
 * background monitoring and posts grouped notifications when new files arrive (Issue #107).
 *
 * Guarantees zero idle background work (NFR-01): if no favorite has both `monitorNewFiles`
 * and `backgroundNotify` enabled, the unique work is cancelled immediately.
 */
class FavoriteBadgeWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        try {
            val hasBackgroundFavorites = hasAnyBackgroundMonitoredFavorite(applicationContext)
            if (!hasBackgroundFavorites) {
                cancel(applicationContext)
                return@withContext Result.success()
            }
            FavoriteBadgeManager.refreshAllMonitoredFolders(
                context = applicationContext,
                postNotifications = true
            )
            Result.success()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "FavoriteBadgeWorker failed (attempt $runAttemptCount): ${e.message}")
            if (runAttemptCount < 3) Result.retry() else Result.failure()
        }
    }

    companion object {
        private const val TAG = "FavoriteBadgeWorker"
        const val WORK_NAME = "favorite_folder_badge_monitor"

        fun hasAnyBackgroundMonitoredFavorite(context: Context): Boolean {
            return FavoritesManager.getFavorites(context).any { fav ->
                fav.monitorNewFiles &&
                    fav.backgroundNotify &&
                    FavoriteBadgeDiffEngine.isEligible(
                        fav.isFolder,
                        fav.isNetwork,
                        fav.isStorageTileFavorite
                    )
            }
        }

        /**
         * Synchronizes the periodic WorkManager job with the user's current favorite monitoring
         * configuration and chosen poll interval (`15`, `30`, or `60` minutes).
         */
        fun syncSchedule(context: Context) {
            val appCtx = context.applicationContext
            if (!hasAnyBackgroundMonitoredFavorite(appCtx)) {
                cancel(appCtx)
                return
            }
            val intervalMinutes = FavoritesManager.getBadgePollIntervalMinutes(appCtx)
                .toLong()
                .coerceAtLeast(15L)

            // Pre-create notification channel so it appears in Android / MIUI system settings immediately
            FavoriteBadgeNotifier.ensureChannel(appCtx)

            val constraints = Constraints.Builder().build()

            val request = PeriodicWorkRequestBuilder<FavoriteBadgeWorker>(
                intervalMinutes,
                TimeUnit.MINUTES
            )
                .setConstraints(constraints)
                .setInitialDelay(5L, TimeUnit.SECONDS)
                .build()

            WorkManager.getInstance(appCtx).enqueueUniquePeriodicWork(
                WORK_NAME,
                ExistingPeriodicWorkPolicy.UPDATE,
                request
            )
        }

        fun cancel(context: Context) {
            try {
                WorkManager.getInstance(context.applicationContext).cancelUniqueWork(WORK_NAME)
            } catch (e: Exception) {
                Log.w(TAG, "Failed to cancel FavoriteBadgeWorker: ${e.message}")
            }
        }
    }
}
