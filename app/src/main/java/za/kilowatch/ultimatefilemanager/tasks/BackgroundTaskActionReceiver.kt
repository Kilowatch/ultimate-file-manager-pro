package za.kilowatch.ultimatefilemanager.tasks

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Handles quick action buttons from [BackgroundTaskService] notifications via explicit
 * broadcasts (avoiding Android 12+ background startForegroundService restrictions).
 */
class BackgroundTaskActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val taskId = intent.getStringExtra(EXTRA_TASK_ID)
        when (intent.action) {
            ACTION_PAUSE_TASK -> if (!taskId.isNullOrBlank()) BackgroundTaskRegistry.pause(taskId)
            ACTION_RESUME_TASK -> if (!taskId.isNullOrBlank()) BackgroundTaskRegistry.resume(taskId)
            ACTION_CANCEL_TASK -> if (!taskId.isNullOrBlank()) BackgroundTaskRegistry.cancel(taskId)
            ACTION_PAUSE_ALL -> BackgroundTaskRegistry.pauseAll()
            ACTION_RESUME_ALL -> BackgroundTaskRegistry.resumeAll()
            ACTION_CANCEL_ALL -> BackgroundTaskRegistry.cancelAll()
        }
    }

    companion object {
        const val EXTRA_TASK_ID = "extra_task_id"
        const val ACTION_PAUSE_TASK = "za.kilowatch.ufm.tasks.ACTION_PAUSE_TASK"
        const val ACTION_RESUME_TASK = "za.kilowatch.ufm.tasks.ACTION_RESUME_TASK"
        const val ACTION_CANCEL_TASK = "za.kilowatch.ufm.tasks.ACTION_CANCEL_TASK"
        const val ACTION_PAUSE_ALL = "za.kilowatch.ufm.tasks.ACTION_PAUSE_ALL"
        const val ACTION_RESUME_ALL = "za.kilowatch.ufm.tasks.ACTION_RESUME_ALL"
        const val ACTION_CANCEL_ALL = "za.kilowatch.ufm.tasks.ACTION_CANCEL_ALL"
    }
}
