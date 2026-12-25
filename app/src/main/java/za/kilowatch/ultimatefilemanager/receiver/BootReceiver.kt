package za.kilowatch.ultimatefilemanager.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import za.kilowatch.ultimatefilemanager.sync.advanced.InstantSyncWatcher

/**
 * Re-registers [InstantSyncWatcher] observers whenever the device finishes booting
 * or when the application package is updated.
 *
 * The re-registration runs on a background thread: [InstantSyncWatcher.rewatchAll]
 * synchronously loads the advanced-sync profile JSON file and starts/stops native
 * `FileObserver`s per profile (which can exceed the 5 s main-thread window while
 * storage is still spinning up). [goAsync] keeps the process alive until the background
 * work finishes.
 */
class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action
        val isBootAction = Intent.ACTION_BOOT_COMPLETED == action ||
                Intent.ACTION_LOCKED_BOOT_COMPLETED == action ||
                Intent.ACTION_MY_PACKAGE_REPLACED == action ||
                "android.intent.action.QUICKBOOT_POWERON" == action ||
                "com.htc.intent.action.QUICKBOOT_POWERON" == action

        if (isBootAction) {
            Log.d("BootReceiver", "Boot/update intent received ($action), re-registering instant sync watchers")
            val pendingResult = goAsync()
            Thread {
                try {
                    try {
                        val appCtx = context.applicationContext
                        InstantSyncWatcher.rewatchAll(appCtx)
                        za.kilowatch.ultimatefilemanager.sync.advanced.InstantSyncForegroundService.syncServiceState(appCtx)
                        za.kilowatch.ultimatefilemanager.sync.advanced.AdvancedSyncScheduler.syncInstantFallback(appCtx)
                        // Re-verify periodic/scheduled Advanced Sync jobs after boot/update
                        val repo = za.kilowatch.ultimatefilemanager.sync.advanced.AdvancedSyncProfileRepository.getInstance(appCtx)
                        repo.getAll().filter { it.enabled && it.scheduleType != "manual" }.forEach { profile ->
                            za.kilowatch.ultimatefilemanager.sync.advanced.AdvancedSyncScheduler.scheduleSync(appCtx, profile)
                        }
                    } catch (e: Exception) {
                        Log.e("BootReceiver", "Failed to rewatch instant sync profiles on boot", e)
                    }
                    try {
                        za.kilowatch.ultimatefilemanager.settings.FavoriteBadgeWorker.syncSchedule(context.applicationContext)
                    } catch (e: Exception) {
                        Log.e("BootReceiver", "Failed to sync favorite badge worker on boot", e)
                    }
                } finally {
                    pendingResult.finish()
                }
            }.apply {
                name = "boot-receiver-init"
                isDaemon = true
                start()
            }
        }
    }
}
