package za.kilowatch.ultimatefilemanager.sync.advanced

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicLong

/**
 * WorkManager safety-net worker for Instant Sync.
 *
 * Triggered either by a MediaStore `ContentUriTrigger` (API 24+) or a 15-minute periodic
 * catch-up schedule whenever at least one watchable instant-sync profile is enabled.
 * Ensures newly added files still synchronize even if an OEM battery manager terminates
 * [InstantSyncForegroundService].
 */
class InstantSyncFallbackWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        try {
            val hasProfiles = InstantSyncWatcher.hasWatchableInstantProfiles(applicationContext)
            if (!hasProfiles) {
                AdvancedSyncScheduler.cancelInstantFallback(applicationContext)
                return@withContext Result.success()
            }

            // Non-destructively restore any missing in-process observers without starting FGS
            // illegally from background WorkManager on API 31+ or tearing down healthy watchers.
            InstantSyncForegroundService.syncServiceState(applicationContext, allowStartFromBackground = false)

            val isUriTrigger = inputData.getBoolean(KEY_REARM_URI_TRIGGER, false)
            val now = System.currentTimeMillis()
            val shouldTrigger = if (isUriTrigger) {
                val prev = lastUriCatchUpMs.get()
                if (now - prev >= URI_TRIGGER_COOLDOWN_MS && lastUriCatchUpMs.compareAndSet(prev, now)) {
                    true
                } else {
                    false
                }
            } else {
                true
            }

            if (shouldTrigger) {
                InstantSyncWatcher.triggerCatchUpForEnabledProfiles(applicationContext)
            }

            if (isUriTrigger) {
                AdvancedSyncScheduler.armContentUriTrigger(applicationContext, fromWorker = true)
            }
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "InstantSyncFallbackWorker failed", e)
            Result.retry()
        }
    }

    companion object {
        private const val TAG = "InstantSyncFallback"
        const val KEY_REARM_URI_TRIGGER = "rearm_uri_trigger"
        private const val URI_TRIGGER_COOLDOWN_MS = 20_000L
        private val lastUriCatchUpMs = AtomicLong(0L)
    }
}
