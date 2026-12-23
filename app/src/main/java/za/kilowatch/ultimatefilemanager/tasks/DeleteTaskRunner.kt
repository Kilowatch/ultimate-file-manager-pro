package za.kilowatch.ultimatefilemanager.tasks

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import za.kilowatch.ultimatefilemanager.UfmApplication
import java.util.concurrent.atomic.AtomicReference

/**
 * Shared runner for long-running Delete operations executed on [UfmApplication.applicationScope]
 * so deletions survive Activity navigation and report into [BackgroundTaskRegistry].
 */
object DeleteTaskRunner {
    data class Handle(val taskId: String, val job: Job)

    fun launch(
        title: String,
        subtitle: String = "",
        destinationLabel: String = "",
        totalItems: Int = 0,
        block: suspend (taskId: String, pauseGate: BackgroundTaskPauseGate) -> Unit
    ): Handle {
        val pauseGate = BackgroundTaskPauseGate()
        val jobRef = AtomicReference<Job?>(null)
        val taskId = BackgroundTaskRegistry.register(
            type = BackgroundTaskType.DELETE,
            title = title,
            subtitle = subtitle,
            destinationLabel = destinationLabel,
            totalItems = totalItems,
            supportsPause = true,
            supportsResume = true,
            pauseGate = pauseGate,
            onCancel = { jobRef.get()?.cancel() }
        )
        val job = UfmApplication.applicationScope.launch(start = CoroutineStart.LAZY) {
            try {
                block(taskId, pauseGate)
                if (pauseGate.isCancelled) {
                    BackgroundTaskRegistry.markCancelled(taskId)
                } else {
                    BackgroundTaskRegistry.markCompleted(taskId)
                }
            } catch (_: CancellationException) {
                pauseGate.requestCancel()
                BackgroundTaskRegistry.markCancelled(taskId)
            } catch (e: Throwable) {
                BackgroundTaskRegistry.markFailed(taskId, e.message ?: "Delete failed")
            }
        }
        jobRef.set(job)
        job.start()
        return Handle(taskId, job)
    }
}
