package za.kilowatch.ultimatefilemanager.tasks

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * Operation categories displayed in the unified Background Tasks view page.
 * Pure Kotlin (no Android framework imports) so plain-JUnit tests run cleanly.
 */
enum class BackgroundTaskType {
    COPY,
    MOVE,
    DELETE,
    EXTRACT,
    COMPRESS,
    NETWORK_UPLOAD,
    NETWORK_DOWNLOAD,
    NETWORK_COPY,
    NETWORK_MOVE,
    DOWNLOAD,
    VAULT_ENCRYPT,
    VAULT_DECRYPT
}

/**
 * Lifecycle states of a background task.
 */
enum class BackgroundTaskStatus {
    RUNNING,
    PAUSING,
    PAUSED,
    WAITING_CONFLICT,
    COMPLETED,
    FAILED,
    CANCELLED;

    val isTerminal: Boolean
        get() = this == COMPLETED || this == FAILED || this == CANCELLED

    val isActiveOrWaiting: Boolean
        get() = this == RUNNING || this == PAUSING || this == PAUSED || this == WAITING_CONFLICT
}

/**
 * Display groups shown in [BackgroundTasksActivity] (FR-05).
 */
enum class TaskGroup(val sortOrder: Int) {
    ATTENTION(0),
    ACTIVE(1),
    PAUSED(2),
    HISTORY(3)
}

/**
 * Pure conflict resolution choice (mirrors TransferConflictHelper.ConflictAction
 * without dragging Android dependencies into plain-JUnit tests).
 */
enum class TaskConflictAction {
    OVERWRITE,
    SKIP,
    KEEP_BOTH,
    CANCEL
}

data class BackgroundConflictInfo(
    val itemName: String,
    val isFolder: Boolean,
    val sourceSizeBytes: Long? = null,
    val destSizeBytes: Long? = null,
    val sourceModifiedMs: Long? = null,
    val destModifiedMs: Long? = null,
    val showApplyToAll: Boolean = true
)

data class BackgroundConflictDecision(
    val action: TaskConflictAction,
    val applyToAll: Boolean = false
)

data class TaskSummaryCounts(
    val conflictCount: Int = 0,
    val activeCount: Int = 0,
    val pausableActiveCount: Int = 0,
    val pausedCount: Int = 0,
    val historyCount: Int = 0
) {
    val totalOngoing: Int
        get() = conflictCount + activeCount + pausedCount
}

/**
 * Immutable snapshot of a single background task for UI and notification rendering.
 */
data class BackgroundTaskState(
    val id: String,
    val type: BackgroundTaskType,
    val title: String,
    val subtitle: String = "",
    val destinationLabel: String = "",
    val status: BackgroundTaskStatus = BackgroundTaskStatus.RUNNING,
    val isVaultSensitive: Boolean = false,
    val currentItemName: String = "",
    val itemsProcessed: Int = 0,
    val totalItems: Int = 0,
    val bytesProcessed: Long = 0L,
    val totalBytes: Long = 0L,
    val indeterminate: Boolean = false,
    val speedBytesPerSec: Long = 0L,
    val etaMs: Long = 0L,
    val errorMessage: String? = null,
    val conflictInfo: BackgroundConflictInfo? = null,
    val supportsPause: Boolean = true,
    val supportsResume: Boolean = true,
    val supportsRetry: Boolean = false,
    val createdAtMs: Long = 0L,
    val updatedAtMs: Long = 0L,
    val completedAtMs: Long? = null
) {
    val group: TaskGroup
        get() = when (status) {
            BackgroundTaskStatus.WAITING_CONFLICT -> TaskGroup.ATTENTION
            BackgroundTaskStatus.RUNNING,
            BackgroundTaskStatus.PAUSING -> TaskGroup.ACTIVE
            BackgroundTaskStatus.PAUSED -> TaskGroup.PAUSED
            BackgroundTaskStatus.COMPLETED,
            BackgroundTaskStatus.FAILED,
            BackgroundTaskStatus.CANCELLED -> TaskGroup.HISTORY
        }

    val progressPercent: Int
        get() = BackgroundTaskProgressMath.computePercent(
            bytesProcessed = bytesProcessed,
            totalBytes = totalBytes,
            itemsProcessed = itemsProcessed,
            totalItems = totalItems,
            status = status
        )
}

/**
 * Grouped RecyclerView adapter item.
 */
sealed class BackgroundTaskListItem {
    data class Header(val group: TaskGroup, val count: Int) : BackgroundTaskListItem()
    data class Task(val state: BackgroundTaskState) : BackgroundTaskListItem()
}

/**
 * Pure ordering/grouping helpers for the unified task list (FR-05).
 * Active/paused/attention cards sort by [createdAtMs] descending so progress
 * updates never cause cards to swap positions while the user is interacting with them.
 */
object BackgroundTaskOrdering {
    fun sortTasks(tasks: List<BackgroundTaskState>): List<BackgroundTaskState> {
        return tasks.sortedWith(
            compareBy<BackgroundTaskState> { it.group.sortOrder }
                .thenByDescending {
                    if (it.group == TaskGroup.HISTORY) it.completedAtMs ?: it.updatedAtMs
                    else it.createdAtMs
                }
                .thenBy { it.id }
        )
    }

    fun buildGroupedList(tasks: List<BackgroundTaskState>): List<BackgroundTaskListItem> {
        val sorted = sortTasks(tasks)
        val result = ArrayList<BackgroundTaskListItem>(sorted.size + 4)
        var currentGroup: TaskGroup? = null
        val counts = sorted.groupingBy { it.group }.eachCount()
        for (task in sorted) {
            val group = task.group
            if (group != currentGroup) {
                currentGroup = group
                result.add(BackgroundTaskListItem.Header(group, counts[group] ?: 0))
            }
            result.add(BackgroundTaskListItem.Task(task))
        }
        return result
    }

    fun summarize(tasks: List<BackgroundTaskState>): TaskSummaryCounts {
        var conflict = 0
        var active = 0
        var pausableActive = 0
        var paused = 0
        var history = 0
        for (t in tasks) {
            when (t.group) {
                TaskGroup.ATTENTION -> conflict++
                TaskGroup.ACTIVE -> {
                    active++
                    if (t.status == BackgroundTaskStatus.RUNNING && t.supportsPause) {
                        pausableActive++
                    }
                }
                TaskGroup.PAUSED -> paused++
                TaskGroup.HISTORY -> history++
            }
        }
        return TaskSummaryCounts(
            conflictCount = conflict,
            activeCount = active,
            pausableActiveCount = pausableActive,
            pausedCount = paused,
            historyCount = history
        )
    }
}

/**
 * Sanitizes progress metrics to satisfy NFR-03 (monotonic, clamped 0..100, non-negative ETA).
 */
object BackgroundTaskProgressMath {
    fun computePercent(
        bytesProcessed: Long,
        totalBytes: Long,
        itemsProcessed: Int,
        totalItems: Int,
        status: BackgroundTaskStatus
    ): Int {
        if (status == BackgroundTaskStatus.COMPLETED) return 100
        if (totalBytes > 0L) {
            return ((bytesProcessed.coerceAtLeast(0L) * 100L) / totalBytes)
                .toInt()
                .coerceIn(0, 100)
        }
        if (totalItems > 0) {
            return ((itemsProcessed.coerceAtLeast(0) * 100L) / totalItems)
                .toInt()
                .coerceIn(0, 100)
        }
        return 0
    }

    fun clampEtaMs(etaMs: Long): Long = if (etaMs > 0L) etaMs else 0L

    fun clampSpeed(speedBytesPerSec: Long): Long =
        if (speedBytesPerSec > 0L) speedBytesPerSec else 0L

    fun monotonicBytes(previous: Long, incoming: Long): Long =
        maxOf(previous.coerceAtLeast(0L), incoming.coerceAtLeast(0L))

    fun monotonicItems(previous: Int, incoming: Int): Int =
        maxOf(previous.coerceAtLeast(0), incoming.coerceAtLeast(0))

    fun isIndeterminate(totalBytes: Long, totalItems: Int, explicitIndeterminate: Boolean): Boolean {
        return explicitIndeterminate || (totalBytes <= 0L && totalItems <= 0)
    }
}

/**
 * Pure Vault redaction helper shared by notifications and locked UI surfaces.
 * Callers can pass localized strings for title/subtitle/error; defaults are pure-Kotlin
 * fallbacks for plain-JUnit tests.
 */
object BackgroundTaskRedactor {
    const val REDACTED_VAULT_TITLE = "Encrypted Vault Operation"
    const val REDACTED_VAULT_SUBTITLE = "Details hidden while Vault is locked"
    const val REDACTED_VAULT_ERROR = "Vault operation failed"
    const val REDACTED_VAULT_ITEM = "Encrypted item"

    fun redactIfNeeded(
        state: BackgroundTaskState,
        vaultUnlocked: Boolean,
        forNotification: Boolean,
        redactedTitle: String = REDACTED_VAULT_TITLE,
        redactedSubtitle: String = REDACTED_VAULT_SUBTITLE,
        redactedError: String = REDACTED_VAULT_ERROR,
        redactedItem: String = REDACTED_VAULT_ITEM
    ): BackgroundTaskState {
        if (!state.isVaultSensitive) return state
        if (!forNotification && vaultUnlocked) return state
        return state.copy(
            title = redactedTitle,
            subtitle = redactedSubtitle,
            destinationLabel = "",
            currentItemName = "",
            errorMessage = if (state.errorMessage != null) redactedError else null,
            conflictInfo = state.conflictInfo?.copy(
                itemName = redactedItem,
                sourceSizeBytes = null,
                destSizeBytes = null,
                sourceModifiedMs = null,
                destModifiedMs = null
            )
        )
    }
}

/**
 * Thread-safe cooperative pause/resume/cancel gate for long-running background operations.
 * All flag + deferred transitions are guarded by [lock] so [onPausedStateChanged] callbacks
 * are strictly paired and never race with [resume] or [requestCancel].
 */
class BackgroundTaskPauseGate {
    private val lock = Object()
    private var pauseRequested = false
    private var paused = false
    private var cancelled = false
    private var resumeSignal: CompletableDeferred<Unit>? = null

    val isPauseRequested: Boolean
        get() = synchronized(lock) { pauseRequested }

    val isPaused: Boolean
        get() = synchronized(lock) { paused }

    val isCancelled: Boolean
        get() = synchronized(lock) { cancelled }

    /**
     * Request pausing at the next safe checkpoint.
     * Returns false if the task is already cancelled.
     */
    fun requestPause(): Boolean = synchronized(lock) {
        if (cancelled) return@synchronized false
        pauseRequested = true
        if (resumeSignal == null) {
            resumeSignal = CompletableDeferred()
        }
        true
    }

    /**
     * Resume a paused or pausing task.
     */
    fun resume() {
        val signal = synchronized(lock) {
            pauseRequested = false
            paused = false
            lock.notifyAll()
            resumeSignal.also { resumeSignal = null }
        }
        signal?.complete(Unit)
    }

    /**
     * Cancel the task immediately, waking any coroutine parked inside [checkPoint]
     * or any IO thread parked inside [awaitIfPausedBlocking].
     */
    fun requestCancel() {
        val signal = synchronized(lock) {
            cancelled = true
            pauseRequested = false
            paused = false
            lock.notifyAll()
            resumeSignal.also { resumeSignal = null }
        }
        signal?.completeExceptionally(CancellationException("Task cancelled"))
    }

    /**
     * Blocking pause checkpoint for tight IO stream copy loops (e.g. SMB -> local
     * `onProgress` callbacks) that cannot suspend directly. Fast-path returns
     * immediately when neither paused nor cancelled.
     */
    fun awaitIfPausedBlocking(onPausedStateChanged: ((Boolean) -> Unit)? = null) {
        while (true) {
            var notifyPaused = false
            var shouldWait = false
            synchronized(lock) {
                if (cancelled) throw CancellationException("Task cancelled")
                if (!pauseRequested) return
                shouldWait = true
                if (!paused) {
                    paused = true
                    notifyPaused = true
                }
            }
            if (notifyPaused) {
                onPausedStateChanged?.invoke(true)
            }
            if (shouldWait) {
                try {
                    synchronized(lock) {
                        while (pauseRequested && !cancelled) {
                            lock.wait()
                        }
                    }
                } catch (e: InterruptedException) {
                    Thread.currentThread().interrupt()
                    throw CancellationException("Task interrupted while paused")
                } finally {
                    val notifyResumed = synchronized(lock) {
                        val stillResumed = !cancelled && !pauseRequested
                        if (stillResumed) {
                            paused = false
                        }
                        stillResumed && notifyPaused
                    }
                    if (notifyResumed) {
                        onPausedStateChanged?.invoke(false)
                    }
                }
            }
        }
    }

    /**
     * Cooperative checkpoint called between items (or safe buffer boundaries).
     * Throws [CancellationException] if cancelled; suspends cleanly while paused.
     */
    suspend fun checkPoint(onPausedStateChanged: ((Boolean) -> Unit)? = null) {
        currentCoroutineContext().ensureActive()

        while (true) {
            var notifyPaused = false
            val signal = synchronized(lock) {
                if (cancelled) throw CancellationException("Task cancelled")
                if (!pauseRequested) return@synchronized null
                val existing = resumeSignal ?: CompletableDeferred<Unit>().also { resumeSignal = it }
                if (!paused) {
                    paused = true
                    notifyPaused = true
                }
                existing
            } ?: return

            if (notifyPaused) {
                onPausedStateChanged?.invoke(true)
            }

            try {
                signal.await()
            } finally {
                val notifyResumed = synchronized(lock) {
                    val stillPaused = !cancelled && !pauseRequested
                    if (stillPaused) {
                        paused = false
                    }
                    stillPaused && notifyPaused
                }
                if (notifyResumed) {
                    onPausedStateChanged?.invoke(false)
                }
            }

            synchronized(lock) {
                if (cancelled) throw CancellationException("Task cancelled")
            }
            currentCoroutineContext().ensureActive()
        }
    }
}
