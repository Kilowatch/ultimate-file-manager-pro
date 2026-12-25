package za.kilowatch.ultimatefilemanager.tasks

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import za.kilowatch.ultimatefilemanager.download.DownloadTransferManager
import za.kilowatch.ultimatefilemanager.download.StoragePreflightValidator
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * Process-lifetime singleton registry coordinating all background tasks across
 * Copy, Move, Delete, Extract, Compress, Network transfers, HTTP/Torrent downloads,
 * and Vault encrypt/decrypt operations.
 *
 * Keeps session-scoped history in memory (no persistence across process restarts, per spec).
 * All per-entry mutations are atomic via [AtomicReference] and terminal states cannot be
 * resurrected back to RUNNING by late async callbacks.
 */
object BackgroundTaskRegistry {
    private const val PROGRESS_EMIT_INTERVAL_MS = 66L // ~15 fps cap (NFR-01)
    private const val DOWNLOAD_ID_PREFIX = "dl:"

    private class TaskEntry(
        initialState: BackgroundTaskState,
        val pauseGate: BackgroundTaskPauseGate? = null,
        val onCancel: (() -> Unit)? = null,
        val onPause: (() -> Unit)? = null,
        val onResume: (() -> Unit)? = null,
        val onRetry: (suspend () -> Unit)? = null,
        val conflictDeferred: AtomicReference<CompletableDeferred<BackgroundConflictDecision>?> = AtomicReference(null),
        val retryJob: AtomicReference<Job?> = AtomicReference(null)
    ) {
        val stateRef = AtomicReference(initialState)
        var state: BackgroundTaskState
            get() = stateRef.get()
            set(value) { stateRef.set(value) }
    }

    private val entries = ConcurrentHashMap<String, TaskEntry>()
    private val _tasks = MutableStateFlow<List<BackgroundTaskState>>(emptyList())
    val tasks: StateFlow<List<BackgroundTaskState>> = _tasks.asStateFlow()

    private val publishLock = Any()
    private val lastEmitMs = AtomicLong(0L)
    private val pendingEmit = AtomicBoolean(false)
    private val registryScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @Volatile
    private var appContext: Context? = null

    private val downloadBridgeAttached = AtomicBoolean(false)

    @Volatile
    private var vaultUnlockedProvider: () -> Boolean = { false }

    /**
     * Thread-safe process foreground flag updated from a main-thread LifecycleObserver
     * in UfmApplication so BackgroundTaskService.startOrUpdate never touches
     * ProcessLifecycleOwner off the main thread.
     */
    @Volatile
    var isAppInForeground: Boolean = false

    /**
     * Optional hook allowing tests to intercept service start/update side effects.
     */
    @Volatile
    internal var onServiceSync: ((TaskSummaryCounts) -> Unit)? = null

    fun setVaultUnlockedProvider(provider: () -> Boolean) {
        vaultUnlockedProvider = provider
    }

    fun isVaultUnlocked(): Boolean = try {
        vaultUnlockedProvider()
    } catch (_: Exception) {
        false
    }

    fun register(
        type: BackgroundTaskType,
        title: String,
        subtitle: String = "",
        destinationLabel: String = "",
        isVaultSensitive: Boolean = false,
        indeterminate: Boolean = false,
        totalItems: Int = 0,
        totalBytes: Long = 0L,
        supportsPause: Boolean = true,
        supportsResume: Boolean = true,
        pauseGate: BackgroundTaskPauseGate? = null,
        onPause: (() -> Unit)? = null,
        onResume: (() -> Unit)? = null,
        onCancel: (() -> Unit)? = null,
        onRetry: (suspend () -> Unit)? = null,
        customId: String? = null
    ): String {
        val now = System.currentTimeMillis()
        val id = customId ?: UUID.randomUUID().toString()
        val state = BackgroundTaskState(
            id = id,
            type = type,
            title = title,
            subtitle = subtitle,
            destinationLabel = destinationLabel,
            status = BackgroundTaskStatus.RUNNING,
            isVaultSensitive = isVaultSensitive,
            totalItems = totalItems.coerceAtLeast(0),
            totalBytes = totalBytes.coerceAtLeast(0L),
            indeterminate = BackgroundTaskProgressMath.isIndeterminate(totalBytes, totalItems, indeterminate),
            supportsPause = supportsPause,
            supportsResume = supportsResume,
            supportsRetry = onRetry != null,
            createdAtMs = now,
            updatedAtMs = now
        )
        entries[id] = TaskEntry(
            initialState = state,
            pauseGate = pauseGate,
            onCancel = onCancel,
            onPause = onPause,
            onResume = onResume,
            onRetry = onRetry
        )
        emitSnapshot(force = true)
        return id
    }

    fun getTask(taskId: String): BackgroundTaskState? = entries[taskId]?.state

    fun snapshot(): List<BackgroundTaskState> =
        BackgroundTaskOrdering.sortTasks(entries.values.map { it.state })

    fun summaryCounts(): TaskSummaryCounts =
        BackgroundTaskOrdering.summarize(entries.values.map { it.state })

    fun updateProgress(
        taskId: String,
        currentItemName: String? = null,
        itemsProcessed: Int? = null,
        totalItems: Int? = null,
        bytesProcessed: Long? = null,
        totalBytes: Long? = null,
        indeterminate: Boolean? = null,
        speedBytesPerSec: Long? = null,
        etaMs: Long? = null,
        subtitle: String? = null
    ) {
        val entry = entries[taskId] ?: return
        var changed = false
        entry.stateRef.updateAndGet { cur ->
            if (cur.status.isTerminal) return@updateAndGet cur
            changed = true

            val nextTotalBytes = totalBytes?.coerceAtLeast(0L) ?: cur.totalBytes
            val nextTotalItems = totalItems?.coerceAtLeast(0) ?: cur.totalItems
            val nextBytes = if (bytesProcessed != null) {
                if (nextTotalBytes > 0L) {
                    if (nextTotalBytes != cur.totalBytes) {
                        bytesProcessed.coerceIn(0L, nextTotalBytes)
                    } else {
                        BackgroundTaskProgressMath.monotonicBytes(cur.bytesProcessed, bytesProcessed)
                            .coerceAtMost(nextTotalBytes)
                    }
                } else {
                    bytesProcessed.coerceAtLeast(0L)
                }
            } else cur.bytesProcessed
            val nextItems = if (itemsProcessed != null) {
                if (nextTotalItems > 0) {
                    BackgroundTaskProgressMath.monotonicItems(cur.itemsProcessed, itemsProcessed)
                        .coerceAtMost(nextTotalItems)
                } else {
                    itemsProcessed.coerceAtLeast(0)
                }
            } else cur.itemsProcessed

            val nextIndeterminate = BackgroundTaskProgressMath.isIndeterminate(
                totalBytes = nextTotalBytes,
                totalItems = nextTotalItems,
                explicitIndeterminate = indeterminate ?: (nextTotalBytes <= 0L && nextTotalItems <= 0 && cur.indeterminate)
            )

            cur.copy(
                currentItemName = currentItemName ?: cur.currentItemName,
                subtitle = subtitle ?: cur.subtitle,
                itemsProcessed = nextItems,
                totalItems = nextTotalItems,
                bytesProcessed = nextBytes,
                totalBytes = nextTotalBytes,
                indeterminate = nextIndeterminate,
                speedBytesPerSec = speedBytesPerSec?.let { BackgroundTaskProgressMath.clampSpeed(it) }
                    ?: cur.speedBytesPerSec,
                etaMs = etaMs?.let { BackgroundTaskProgressMath.clampEtaMs(it) } ?: cur.etaMs,
                updatedAtMs = System.currentTimeMillis()
            )
        }
        if (changed) emitSnapshot(force = false)
    }

    fun markPausing(taskId: String) {
        val entry = entries[taskId] ?: return
        var changed = false
        entry.stateRef.updateAndGet { cur ->
            if (cur.status != BackgroundTaskStatus.RUNNING) return@updateAndGet cur
            changed = true
            cur.copy(status = BackgroundTaskStatus.PAUSING, updatedAtMs = System.currentTimeMillis())
        }
        if (changed) emitSnapshot(force = true)
    }

    fun markPaused(taskId: String) {
        val entry = entries[taskId] ?: return
        var changed = false
        entry.stateRef.updateAndGet { cur ->
            if (cur.status.isTerminal) return@updateAndGet cur
            changed = true
            cur.copy(
                status = BackgroundTaskStatus.PAUSED,
                speedBytesPerSec = 0L,
                etaMs = 0L,
                updatedAtMs = System.currentTimeMillis()
            )
        }
        if (changed) emitSnapshot(force = true)
    }

    fun markResumed(taskId: String) {
        val entry = entries[taskId] ?: return
        var changed = false
        var cancelConflict: CompletableDeferred<BackgroundConflictDecision>? = null
        entry.stateRef.updateAndGet { cur ->
            if (cur.status == BackgroundTaskStatus.PAUSED ||
                cur.status == BackgroundTaskStatus.PAUSING ||
                cur.status == BackgroundTaskStatus.WAITING_CONFLICT
            ) {
                changed = true
                if (cur.status == BackgroundTaskStatus.WAITING_CONFLICT) {
                    cancelConflict = entry.conflictDeferred.getAndSet(null)
                }
                cur.copy(
                    status = BackgroundTaskStatus.RUNNING,
                    conflictInfo = null,
                    updatedAtMs = System.currentTimeMillis()
                )
            } else cur
        }
        cancelConflict?.complete(BackgroundConflictDecision(TaskConflictAction.KEEP_BOTH, false))
        if (changed) emitSnapshot(force = true)
    }

    /**
     * Suspends ONLY the calling task in WAITING_CONFLICT until resolved via [resolveConflict]
     * or cancelled via [cancel]. Other concurrent tasks continue unaffected.
     */
    suspend fun awaitConflictResolution(
        taskId: String,
        info: BackgroundConflictInfo
    ): BackgroundConflictDecision {
        val entry = entries[taskId] ?: return BackgroundConflictDecision(TaskConflictAction.CANCEL, false)
        if (entry.state.status.isTerminal) {
            return BackgroundConflictDecision(TaskConflictAction.CANCEL, false)
        }
        val deferred = CompletableDeferred<BackgroundConflictDecision>()
        entry.conflictDeferred.getAndSet(deferred)?.complete(BackgroundConflictDecision(TaskConflictAction.CANCEL, false))

        entry.stateRef.updateAndGet { cur ->
            if (cur.status.isTerminal) return@updateAndGet cur
            cur.copy(
                status = BackgroundTaskStatus.WAITING_CONFLICT,
                conflictInfo = info,
                speedBytesPerSec = 0L,
                etaMs = 0L,
                updatedAtMs = System.currentTimeMillis()
            )
        }
        emitSnapshot(force = true)

        return try {
            val decision = deferred.await()
            entry.conflictDeferred.compareAndSet(deferred, null)
            entry.stateRef.updateAndGet { cur ->
                if (!cur.status.isTerminal && cur.status == BackgroundTaskStatus.WAITING_CONFLICT) {
                    cur.copy(
                        status = if (decision.action == TaskConflictAction.CANCEL) {
                            BackgroundTaskStatus.CANCELLED
                        } else {
                            BackgroundTaskStatus.RUNNING
                        },
                        conflictInfo = null,
                        updatedAtMs = System.currentTimeMillis()
                    )
                } else cur
            }
            emitSnapshot(force = true)
            decision
        } catch (e: CancellationException) {
            entry.conflictDeferred.compareAndSet(deferred, null)
            throw e
        }
    }

    fun resolveConflict(taskId: String, decision: BackgroundConflictDecision): Boolean {
        val entry = entries[taskId] ?: return false
        val deferred = entry.conflictDeferred.getAndSet(null) ?: return false
        val completed = deferred.complete(decision)
        if (decision.action == TaskConflictAction.CANCEL) {
            cancel(taskId)
        } else if (completed) {
            entry.stateRef.updateAndGet { cur ->
                if (cur.status == BackgroundTaskStatus.WAITING_CONFLICT) {
                    cur.copy(
                        status = BackgroundTaskStatus.RUNNING,
                        conflictInfo = null,
                        updatedAtMs = System.currentTimeMillis()
                    )
                } else cur
            }
            emitSnapshot(force = true)
        }
        return completed
    }

    fun markCompleted(taskId: String, subtitle: String? = null) {
        val entry = entries[taskId] ?: return
        val now = System.currentTimeMillis()
        var changed = false
        entry.conflictDeferred.getAndSet(null)?.cancel()
        entry.stateRef.updateAndGet { cur ->
            if (cur.status.isTerminal) return@updateAndGet cur
            changed = true
            cur.copy(
                status = BackgroundTaskStatus.COMPLETED,
                subtitle = subtitle ?: cur.subtitle,
                bytesProcessed = if (cur.totalBytes > 0L) cur.totalBytes else cur.bytesProcessed,
                itemsProcessed = if (cur.totalItems > 0) cur.totalItems else cur.itemsProcessed,
                indeterminate = false,
                speedBytesPerSec = 0L,
                etaMs = 0L,
                conflictInfo = null,
                errorMessage = null,
                updatedAtMs = now,
                completedAtMs = now
            )
        }
        if (changed) emitSnapshot(force = true)
    }

    fun markFailed(taskId: String, errorMessage: String?) {
        val entry = entries[taskId] ?: return
        val now = System.currentTimeMillis()
        var changed = false
        entry.conflictDeferred.getAndSet(null)?.cancel()
        entry.stateRef.updateAndGet { cur ->
            if (cur.status.isTerminal) return@updateAndGet cur
            changed = true
            cur.copy(
                status = BackgroundTaskStatus.FAILED,
                errorMessage = errorMessage ?: "Operation failed",
                speedBytesPerSec = 0L,
                etaMs = 0L,
                conflictInfo = null,
                supportsRetry = entry.onRetry != null,
                updatedAtMs = now,
                completedAtMs = now
            )
        }
        if (changed) emitSnapshot(force = true)
    }

    fun markCancelled(taskId: String, reason: String? = null) {
        val entry = entries[taskId] ?: return
        val now = System.currentTimeMillis()
        var changed = false
        entry.conflictDeferred.getAndSet(null)?.cancel()
        entry.stateRef.updateAndGet { cur ->
            if (cur.status.isTerminal) return@updateAndGet cur
            changed = true
            cur.copy(
                status = BackgroundTaskStatus.CANCELLED,
                errorMessage = reason,
                speedBytesPerSec = 0L,
                etaMs = 0L,
                conflictInfo = null,
                updatedAtMs = now,
                completedAtMs = now
            )
        }
        if (changed) emitSnapshot(force = true)
    }

    fun pause(taskId: String) {
        val entry = entries[taskId] ?: return
        var changed = false
        entry.stateRef.updateAndGet { cur ->
            if (!cur.supportsPause || cur.status != BackgroundTaskStatus.RUNNING) return@updateAndGet cur
            changed = true
            cur.copy(
                status = BackgroundTaskStatus.PAUSING,
                speedBytesPerSec = 0L,
                etaMs = 0L,
                updatedAtMs = System.currentTimeMillis()
            )
        }
        if (!changed) return
        emitSnapshot(force = true)

        entry.pauseGate?.requestPause()
        if (entry.onPause != null) {
            entry.onPause.invoke()
        } else if (entry.pauseGate == null) {
            markPaused(taskId)
        }
    }

    fun resume(taskId: String) {
        val entry = entries[taskId] ?: return
        var canResume = false
        val current = entry.state
        if (current.supportsResume &&
            (current.status == BackgroundTaskStatus.PAUSED || current.status == BackgroundTaskStatus.PAUSING)
        ) {
            canResume = true
        }
        if (!canResume) return

        entry.pauseGate?.resume()
        if (entry.onResume != null) {
            // Let external owners (e.g. DownloadTransferManager) publish their actual resulting state
            entry.onResume.invoke()
        } else {
            entry.stateRef.updateAndGet { cur ->
                if (cur.status == BackgroundTaskStatus.PAUSED || cur.status == BackgroundTaskStatus.PAUSING) {
                    cur.copy(status = BackgroundTaskStatus.RUNNING, updatedAtMs = System.currentTimeMillis())
                } else cur
            }
            emitSnapshot(force = true)
        }
    }

    fun cancel(taskId: String) {
        val entry = entries[taskId] ?: return
        if (entry.state.status.isTerminal) return

        entry.conflictDeferred.getAndSet(null)
            ?.complete(BackgroundConflictDecision(TaskConflictAction.CANCEL, false))

        entry.pauseGate?.requestCancel()
        entry.retryJob.getAndSet(null)?.cancel()
        markCancelled(taskId)
        entry.onCancel?.invoke()
    }

    fun retry(taskId: String) {
        val entry = entries[taskId] ?: return
        val retryFn = entry.onRetry ?: return
        var started = false
        val now = System.currentTimeMillis()
        entry.stateRef.updateAndGet { cur ->
            if (cur.status != BackgroundTaskStatus.FAILED) return@updateAndGet cur
            started = true
            cur.copy(
                status = BackgroundTaskStatus.RUNNING,
                errorMessage = null,
                updatedAtMs = now,
                completedAtMs = null
            )
        }
        if (!started) return
        emitSnapshot(force = true)
        val job = registryScope.launch {
            try {
                retryFn.invoke()
                // If retry returned cleanly without explicitly changing status, mark completed
                val after = entry.state.status
                if (after == BackgroundTaskStatus.RUNNING) {
                    markCompleted(taskId)
                }
            } catch (_: CancellationException) {
                markCancelled(taskId)
            } catch (e: Exception) {
                markFailed(taskId, e.message ?: "Retry failed")
            }
        }
        entry.retryJob.set(job)
    }

    fun dismiss(taskId: String) {
        val entry = entries[taskId] ?: return
        if (!entry.state.status.isTerminal) return
        entries.remove(taskId)
        emitSnapshot(force = true)
    }

    fun pauseAll() {
        entries.values
            .filter { it.state.status == BackgroundTaskStatus.RUNNING && it.state.supportsPause }
            .forEach { pause(it.state.id) }
    }

    fun resumeAll() {
        entries.values
            .filter {
                (it.state.status == BackgroundTaskStatus.PAUSED ||
                    it.state.status == BackgroundTaskStatus.PAUSING) &&
                    it.state.supportsResume
            }
            .forEach { resume(it.state.id) }
    }

    fun cancelAll() {
        entries.values
            .filter { it.state.status.isActiveOrWaiting }
            .forEach { cancel(it.state.id) }
    }

    fun clearHistory() {
        val iterator = entries.entries.iterator()
        var removed = false
        while (iterator.hasNext()) {
            val e = iterator.next()
            if (e.value.state.status.isTerminal) {
                iterator.remove()
                removed = true
            }
        }
        if (removed) {
            emitSnapshot(force = true)
        }
    }

    /**
     * For tests only: clears all entries.
     */
    internal fun clearAllForTest() {
        entries.clear()
        _tasks.value = emptyList()
        lastEmitMs.set(0L)
        pendingEmit.set(false)
    }

    fun redactedForNotification(state: BackgroundTaskState): BackgroundTaskState =
        BackgroundTaskRedactor.redactIfNeeded(
            state = state,
            vaultUnlocked = isVaultUnlocked(),
            forNotification = true
        )

    fun redactedForDisplay(state: BackgroundTaskState): BackgroundTaskState =
        BackgroundTaskRedactor.redactIfNeeded(
            state = state,
            vaultUnlocked = isVaultUnlocked(),
            forNotification = false
        )

    /**
     * Attaches the DownloadTransferManager listener so HTTP/Torrent/Magnet downloads
     * appear transparently inside the unified Background Tasks view page.
     */
    fun attachDownloadBridge(context: Context) {
        appContext = context.applicationContext
        if (!downloadBridgeAttached.compareAndSet(false, true)) return
        val ctx = context.applicationContext
        DownloadTransferManager.addListener(object : DownloadTransferManager.TransferUpdateListener {
            override fun onTransfersChanged() {
                syncDownloads(ctx)
            }

            override fun onTransferProgress(item: DownloadTransferManager.TransferItem) {
                upsertDownloadItem(ctx, item, forceEmit = false)
            }

            override fun onPreflightFailed(
                item: DownloadTransferManager.TransferItem,
                result: StoragePreflightValidator.ValidationResult
            ) {
                upsertDownloadItem(ctx, item, forceEmit = true)
            }
        })
        syncDownloads(ctx)
    }

    private fun syncDownloads(context: Context) {
        val items = try {
            DownloadTransferManager.getAllTransfers()
        } catch (_: Exception) {
            emptyList()
        }
        val activeIds = HashSet<String>(items.size)
        for (item in items) {
            val taskId = DOWNLOAD_ID_PREFIX + item.id
            activeIds.add(taskId)
            upsertDownloadItem(context, item, forceEmit = true)
        }
        // Keep cancelled download entries in session history; drop only stale non-cancelled entries
        val it = entries.entries.iterator()
        var removed = false
        while (it.hasNext()) {
            val e = it.next()
            if (e.key.startsWith(DOWNLOAD_ID_PREFIX) &&
                e.key !in activeIds &&
                e.value.state.status != BackgroundTaskStatus.CANCELLED
            ) {
                it.remove()
                removed = true
            }
        }
        if (removed) {
            emitSnapshot(force = true)
        }
    }

    private fun upsertDownloadItem(
        context: Context,
        item: DownloadTransferManager.TransferItem,
        forceEmit: Boolean
    ) {
        val taskId = DOWNLOAD_ID_PREFIX + item.id
        val status = when (item.state) {
            DownloadTransferManager.TransferState.DOWNLOADING,
            DownloadTransferManager.TransferState.CHECKING,
            DownloadTransferManager.TransferState.QUEUED -> BackgroundTaskStatus.RUNNING
            DownloadTransferManager.TransferState.PAUSED,
            DownloadTransferManager.TransferState.SCHEDULED,
            DownloadTransferManager.TransferState.QUEUED_WIFI,
            DownloadTransferManager.TransferState.QUEUED_CHARGING,
            DownloadTransferManager.TransferState.QUEUED_BATTERY,
            DownloadTransferManager.TransferState.QUEUED_ROAMING -> BackgroundTaskStatus.PAUSED
            DownloadTransferManager.TransferState.COMPLETED -> BackgroundTaskStatus.COMPLETED
            DownloadTransferManager.TransferState.ERROR -> BackgroundTaskStatus.FAILED
        }
        val existing = entries[taskId]
        val now = System.currentTimeMillis()
        val destPath = item.targetFolder.absolutePath
        val displayTitle = item.title.ifBlank { item.sourceUriOrUrl }
        val state = BackgroundTaskState(
            id = taskId,
            type = BackgroundTaskType.DOWNLOAD,
            title = displayTitle,
            subtitle = destPath,
            destinationLabel = destPath,
            status = status,
            isVaultSensitive = false,
            currentItemName = displayTitle,
            bytesProcessed = item.downloadedBytes.coerceAtLeast(0L),
            totalBytes = item.totalBytes.coerceAtLeast(0L),
            indeterminate = item.totalBytes <= 0L && status == BackgroundTaskStatus.RUNNING,
            speedBytesPerSec = item.speedBytesPerSec.coerceAtLeast(0L),
            etaMs = BackgroundTaskProgressMath.clampEtaMs(item.etaSeconds * 1000L),
            errorMessage = item.errorMessage,
            supportsPause = true,
            supportsResume = true,
            supportsRetry = status == BackgroundTaskStatus.FAILED,
            createdAtMs = existing?.state?.createdAtMs ?: item.createdAt,
            updatedAtMs = now,
            completedAtMs = if (status.isTerminal) (existing?.state?.completedAtMs ?: now) else null
        )
        val rawId = item.id
        var statusChanged = true
        if (existing == null) {
            entries[taskId] = TaskEntry(
                initialState = state,
                onPause = { DownloadTransferManager.pauseTransfer(rawId) },
                onResume = { DownloadTransferManager.resumeTransfer(context, rawId) },
                onCancel = { DownloadTransferManager.cancelTransfer(rawId) },
                onRetry = { DownloadTransferManager.resumeTransfer(context, rawId) }
            )
        } else {
            statusChanged = existing.state.status != status
            existing.stateRef.set(state)
        }
        emitSnapshot(force = forceEmit || statusChanged)
    }

    private fun emitSnapshot(force: Boolean) {
        val now = System.currentTimeMillis()
        val elapsed = now - lastEmitMs.get()
        if (force || elapsed >= PROGRESS_EMIT_INTERVAL_MS) {
            lastEmitMs.set(now)
            pendingEmit.set(false)
            publishNow()
        } else if (pendingEmit.compareAndSet(false, true)) {
            registryScope.launch {
                delay(PROGRESS_EMIT_INTERVAL_MS - elapsed.coerceAtLeast(0L))
                if (pendingEmit.getAndSet(false)) {
                    lastEmitMs.set(System.currentTimeMillis())
                    publishNow()
                }
            }
        }
    }

    private fun publishNow() {
        val counts: TaskSummaryCounts
        synchronized(publishLock) {
            val sorted = BackgroundTaskOrdering.sortTasks(entries.values.map { it.state })
            _tasks.value = sorted
            counts = BackgroundTaskOrdering.summarize(sorted)
        }
        val hook = onServiceSync
        if (hook != null) {
            hook.invoke(counts)
        } else {
            val ctx = appContext
            // Only call startOrUpdate when the service isn't already running; once running,
            // BackgroundTaskService observes `tasks` directly via collectLatest.
            if (ctx != null && counts.totalOngoing > 0 && !BackgroundTaskService.isRunning) {
                BackgroundTaskService.startOrUpdate(ctx)
            }
        }
    }
}
