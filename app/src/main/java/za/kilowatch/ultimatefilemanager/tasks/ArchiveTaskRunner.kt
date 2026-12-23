package za.kilowatch.ultimatefilemanager.tasks

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import za.kilowatch.ultimatefilemanager.UfmApplication
import java.util.concurrent.atomic.AtomicReference

/**
 * Shared runner for Archive Compress / Extract / Add operations executed on
 * [UfmApplication.applicationScope] so they survive Activity backgrounding/detachment
 * and report into [BackgroundTaskRegistry].
 */
object ArchiveTaskRunner {
    data class Handle(val taskId: String, val job: Job)

    fun launch(
        type: BackgroundTaskType,
        title: String,
        destinationLabel: String = "",
        totalItems: Int = 0,
        totalBytes: Long = 0L,
        onCleanup: (() -> Unit)? = null,
        block: suspend (taskId: String, pauseGate: BackgroundTaskPauseGate) -> Result<Unit>
    ): Handle {
        val pauseGate = BackgroundTaskPauseGate()
        val jobRef = AtomicReference<Job?>(null)
        val taskId = BackgroundTaskRegistry.register(
            type = type,
            title = title,
            destinationLabel = destinationLabel,
            totalItems = totalItems,
            totalBytes = totalBytes,
            supportsPause = true,
            supportsResume = true,
            pauseGate = pauseGate,
            onCancel = { jobRef.get()?.cancel() }
        )
        val job = UfmApplication.applicationScope.launch(start = CoroutineStart.LAZY) {
            try {
                val result = block(taskId, pauseGate)
                if (result.isSuccess) {
                    BackgroundTaskRegistry.markCompleted(taskId)
                } else {
                    val err = result.exceptionOrNull()
                    onCleanup?.invoke()
                    if (err is CancellationException || pauseGate.isCancelled) {
                        BackgroundTaskRegistry.markCancelled(taskId)
                    } else {
                        BackgroundTaskRegistry.markFailed(taskId, err?.message ?: "Archive operation failed")
                    }
                }
            } catch (_: CancellationException) {
                pauseGate.requestCancel()
                onCleanup?.invoke()
                BackgroundTaskRegistry.markCancelled(taskId)
            } catch (e: Throwable) {
                onCleanup?.invoke()
                BackgroundTaskRegistry.markFailed(taskId, e.message ?: "Archive operation failed")
            }
        }
        jobRef.set(job)
        job.start()
        return Handle(taskId, job)
    }
}
