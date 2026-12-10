package za.kilowatch.ultimatefilemanager.sync.advanced

import android.content.Context
import android.os.Build
import android.os.FileObserver
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.workDataOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import za.kilowatch.ultimatefilemanager.UfmApplication
import java.io.File
import java.util.ArrayDeque
import java.util.concurrent.ConcurrentHashMap

/**
 * Manages recursive [FileObserver] trees for profiles with instant sync enabled.
 *
 * Watches local source folder(s) (and subdirectories when `profile.downloadSubfolders` is enabled)
 * for file create/close_write/modify/delete/move events, dynamically attaches watchers to newly
 * created or moved-in subdirectories, debounces bursts, and enqueues a constrained one-shot
 * [AdvancedSyncWorker] via WorkManager so triggers defer instead of dropping when battery is low
 * or Wi-Fi is unavailable.
 */
object InstantSyncWatcher {

    private const val TAG = "InstantSyncWatcher"
    private const val DEBOUNCE_MS = 5000L
    private const val MAX_SUBDIRS_PER_PROFILE = 256
    private const val WORKER_WRITE_SUPPRESS_MS = 3000L

    private val lock = Any()
    private val lifecycleLock = Any()
    // profileId -> (normalizedDirPath -> FileObserver)
    private val watchers = mutableMapOf<String, MutableMap<String, FileObserver>>()
    private val debounceHandlers = mutableMapOf<String, Handler>()
    private val debounceRunnables = mutableMapOf<String, Runnable>()

    /**
     * Profile ID -> set of normalized local directories being watched.
     * Kept in lockstep with [watchers] so [stopWatchingVolume] and [activeWatchesUnder]
     * can cleanly release every watch descriptor under an ejected volume.
     */
    private val watchPaths = mutableMapOf<String, MutableSet<String>>()

    /**
     * Profile IDs that received a file-system event while a sync was already running.
     * At most one pending re-trigger is stored per profile.
     */
    private val pendingTriggers = mutableSetOf<String>()

    /**
     * Short-lived TTL map of paths written by [AdvancedSyncWorker] to suppress self-trigger
     * ping-pong loops during two-way or local syncs without blocking external user files.
     */
    private val recentlyWrittenByWorker = ConcurrentHashMap<String, Long>()

    /** Unique WorkManager work name for one-shot instant sync of the given profile. */
    fun instantWorkName(profileId: String) = "instant_sync_$profileId"

    /**
     * Pure helper returning the local root directory URI(s) that should be watched for [profile].
     * Remote `download`-only profiles return an empty list (they rely on scheduled/interval runs).
     */
    fun getWatchedRootPaths(profile: AdvancedSyncProfile): List<String> {
        if (!profile.enabled || !profile.instantSyncEnabled) return emptyList()
        val isLocalToLocal = profile.destLocalUri.isNotBlank()
        val raw = if (isLocalToLocal) {
            when (profile.direction) {
                "download" -> listOf(profile.destLocalUri)
                "twoway" -> listOf(profile.localUri, profile.destLocalUri)
                else -> listOf(profile.localUri)
            }
        } else {
            when (profile.direction) {
                "download" -> emptyList()
                else -> listOf(profile.localUri)
            }
        }
        return raw.filter { it.isNotBlank() }.distinct()
    }

    /** Returns true if at least one enabled profile requires instant local folder monitoring. */
    fun hasWatchableInstantProfiles(context: Context): Boolean {
        return getWatchableProfileCount(context) > 0
    }

    /** Returns the number of enabled profiles requiring instant local folder monitoring. */
    fun getWatchableProfileCount(context: Context): Int {
        val repo = AdvancedSyncProfileRepository.getInstance(context)
        return repo.getAll().count { getWatchedRootPaths(it).isNotEmpty() }
    }

    /**
     * Record a local file path written by [AdvancedSyncWorker] so the resulting inotify event
     * does not trigger a redundant self-sync loop.
     */
    fun markWrittenByWorker(path: String) {
        if (path.isBlank()) return
        val now = System.currentTimeMillis()
        recentlyWrittenByWorker[normalizePath(path)] = now
        if (recentlyWrittenByWorker.size > 512) {
            val cutoff = now - WORKER_WRITE_SUPPRESS_MS
            recentlyWrittenByWorker.entries.removeIf { it.value < cutoff }
        }
    }

    private fun isRecentlyWrittenByWorker(path: String): Boolean {
        val ts = recentlyWrittenByWorker[normalizePath(path)] ?: return false
        val age = System.currentTimeMillis() - ts
        if (age > WORKER_WRITE_SUPPRESS_MS) {
            recentlyWrittenByWorker.remove(normalizePath(path))
            return false
        }
        return true
    }

    /** Clean and normalize file path string. */
    fun normalizePath(rawPath: String): String {
        val clean = rawPath.removePrefix("file://").trimEnd('/')
        return try {
            File(clean).canonicalPath
        } catch (_: Exception) {
            clean
        }
    }

    /**
     * Start watching the source folder(s) (and subfolders if enabled) of the given profile.
     * If watchers already exist for this profile ID, they are replaced cleanly without leaking FDs.
     */
    fun startWatching(context: Context, profile: AdvancedSyncProfile) {
        synchronized(lifecycleLock) {
            stopWatching(profile.id)

            val rootUris = getWatchedRootPaths(profile)
            if (rootUris.isEmpty()) return

            val appCtx = context.applicationContext
            val profileWatchers = mutableMapOf<String, FileObserver>()
            val profilePaths = mutableSetOf<String>()

            for (rootUri in rootUris) {
                val localPath = normalizePath(rootUri)
                val rootDir = File(localPath)
                if (!rootDir.exists() || !rootDir.isDirectory) {
                    Log.w(TAG, "Cannot watch: $localPath does not exist or is not a directory")
                    continue
                }
                attachDirectoryTree(appCtx, profile, rootDir, profileWatchers, profilePaths)
            }

            if (profileWatchers.isEmpty()) return

            val handler = Handler(Looper.getMainLooper())
            val previousObservers: MutableMap<String, FileObserver>?
            synchronized(lock) {
                previousObservers = watchers.put(profile.id, profileWatchers)
                watchPaths[profile.id] = profilePaths
                debounceHandlers[profile.id] = handler
            }
            previousObservers?.values?.forEach { it.stopWatching() }

            Log.d(TAG, "Started watching ${profile.name} (${profileWatchers.size} dir(s), recursive=${profile.downloadSubfolders})")
        }
    }

    private fun attachDirectoryTree(
        appCtx: Context,
        profile: AdvancedSyncProfile,
        startDir: File,
        profileWatchers: MutableMap<String, FileObserver>,
        profilePaths: MutableSet<String>
    ) {
        val queue = ArrayDeque<File>()
        queue.add(startDir)

        while (queue.isNotEmpty() && profileWatchers.size < MAX_SUBDIRS_PER_PROFILE) {
            val current = queue.removeFirst()
            val norm = normalizePath(current.absolutePath)
            if (profileWatchers.containsKey(norm)) continue

            try {
                val observer = createObserver(appCtx, profile, current)
                observer.startWatching()
                profileWatchers[norm] = observer
                profilePaths.add(norm)
            } catch (e: Exception) {
                Log.w(TAG, "Failed to attach FileObserver to $norm", e)
                continue
            }

            if (profile.downloadSubfolders) {
                val children = current.listFiles() ?: continue
                for (child in children) {
                    if (child.isDirectory && !child.name.startsWith(".")) {
                        if (profileWatchers.size + queue.size >= MAX_SUBDIRS_PER_PROFILE) {
                            Log.w(TAG, "Reached max watched subdirs ($MAX_SUBDIRS_PER_PROFILE) for ${profile.name}")
                            break
                        }
                        queue.add(child)
                    }
                }
            }
        }
    }

    private fun attachChildTreeDynamically(appCtx: Context, profile: AdvancedSyncProfile, newDir: File) {
        if (!profile.downloadSubfolders || !newDir.exists() || !newDir.isDirectory) return
        val added = mutableMapOf<String, FileObserver>()

        val currentCount = synchronized(lock) { watchers[profile.id]?.size ?: 0 }
        if (currentCount >= MAX_SUBDIRS_PER_PROFILE) return

        val queue = ArrayDeque<File>()
        queue.add(newDir)
        while (queue.isNotEmpty() && currentCount + added.size < MAX_SUBDIRS_PER_PROFILE) {
            val dir = queue.removeFirst()
            val norm = normalizePath(dir.absolutePath)
            val alreadyWatched = synchronized(lock) { watchers[profile.id]?.containsKey(norm) == true }
            if (alreadyWatched || added.containsKey(norm)) continue
            try {
                val observer = createObserver(appCtx, profile, dir)
                observer.startWatching()
                added[norm] = observer
            } catch (e: Exception) {
                Log.w(TAG, "Failed to dynamically attach FileObserver to $norm", e)
                continue
            }
            dir.listFiles()?.forEach { sub ->
                if (sub.isDirectory && !sub.name.startsWith(".")) {
                    queue.add(sub)
                }
            }
        }

        if (added.isNotEmpty()) {
            val toStopOutsideLock = mutableListOf<FileObserver>()
            var actuallyAdded = 0
            synchronized(lock) {
                val map = watchers[profile.id]
                val paths = watchPaths[profile.id]
                if (map != null && paths != null) {
                    for ((norm, observer) in added) {
                        if (map.containsKey(norm) || map.size >= MAX_SUBDIRS_PER_PROFILE) {
                            toStopOutsideLock.add(observer)
                        } else {
                            map[norm] = observer
                            paths.add(norm)
                            actuallyAdded++
                        }
                    }
                } else {
                    toStopOutsideLock.addAll(added.values)
                }
            }
            toStopOutsideLock.forEach { it.stopWatching() }
            if (actuallyAdded > 0) {
                Log.d(TAG, "Dynamically attached $actuallyAdded subfolder watcher(s) for ${profile.name} under ${newDir.absolutePath}")
            }
        }
    }

    private fun detachSubtree(profileId: String, removedDirPath: String) {
        val norm = normalizePath(removedDirPath)
        val prefix = "$norm/"
        val toStop = mutableListOf<FileObserver>()
        synchronized(lock) {
            val map = watchers[profileId] ?: return
            val paths = watchPaths[profileId]
            val keys = map.keys.filter { it == norm || it.startsWith(prefix) }
            for (k in keys) {
                map.remove(k)?.let { toStop.add(it) }
                paths?.remove(k)
            }
        }
        toStop.forEach { it.stopWatching() }
    }

    const val ACTION_FOLDER_CHANGED = "za.kilowatch.ultimatefilemanager.ACTION_FOLDER_CHANGED"
    const val EXTRA_FOLDER_PATH = "folder_path"

    /**
     * Send a local broadcast so any active file browser screens auto-refresh if they are currently
     * displaying the modified folder.
     */
    fun notifyFolderChangedBroadcast(context: Context, path: String) {
        if (path.isBlank()) return
        val normPath = normalizePath(path)
        val intent = android.content.Intent(ACTION_FOLDER_CHANGED).apply {
            putExtra(EXTRA_FOLDER_PATH, normPath)
            setPackage(context.packageName)
        }
        context.sendBroadcast(intent)
    }

    /**
     * Directly notify [InstantSyncWatcher] that a local directory's contents were modified.
     * Use this after internal file operations (copy, move, paste, delete, rename) complete,
     * to guarantee instant sync triggers even if native inotify events are missed on scoped storage.
     */
    fun notifyDirectoryChanged(context: Context, path: String) {
        if (path.isBlank()) return
        val targetNorm = normalizePath(path)
        notifyFolderChangedBroadcast(context, targetNorm)

        val repo = AdvancedSyncProfileRepository.getInstance(context)
        val profiles = repo.getAll().filter { getWatchedRootPaths(it).isNotEmpty() }

        for (profile in profiles) {
            for (rootUri in getWatchedRootPaths(profile)) {
                val localNorm = normalizePath(rootUri)
                if (localNorm.isBlank()) continue
                val matchesRoot = targetNorm == localNorm
                val matchesSubfolder = profile.downloadSubfolders && targetNorm.startsWith("$localNorm/")
                if (matchesRoot || matchesSubfolder) {
                    val dir = File(localNorm)
                    if (dir.exists() && dir.isDirectory) {
                        if (matchesSubfolder) {
                            attachChildTreeDynamically(context.applicationContext, profile, File(targetNorm))
                        }
                        Log.d(TAG, "Direct notification received for ${profile.name} at $targetNorm")
                        onFileEvent(context.applicationContext, profile, dir)
                        break
                    }
                }
            }
        }
    }

    /**
     * Stop watching the given profile. Safe to call even if not watching.
     * Also clears any pending re-trigger for this profile.
     */
    fun stopWatching(profileId: String) {
        val observerMap: MutableMap<String, FileObserver>?
        val handler: Handler?
        val runnable: Runnable?
        synchronized(lock) {
            pendingTriggers.remove(profileId)
            watchPaths.remove(profileId)
            observerMap = watchers.remove(profileId)
            handler = debounceHandlers.remove(profileId)
            runnable = debounceRunnables.remove(profileId)
            if (handler != null && runnable != null) {
                handler.removeCallbacks(runnable)
            }
        }
        observerMap?.values?.forEach { it.stopWatching() }
        if (observerMap != null && observerMap.isNotEmpty()) {
            Log.d(TAG, "Stopped watching profile $profileId (${observerMap.size} dir(s))")
        }
    }

    /**
     * Stop watching every profile whose watched directories lie at or beneath [volumePath],
     * and clear their pending re-triggers. Returns the number of profiles stopped.
     */
    fun stopWatchingVolume(volumePath: String): Int {
        val root = normalizePath(volumePath)
        if (root.isEmpty()) return 0
        val prefix = "$root/"

        val ids = synchronized(lock) {
            watchPaths.filterValues { paths ->
                paths.any { it == root || it.startsWith(prefix) }
            }.keys.toList()
        }
        ids.forEach { stopWatching(it) }
        if (ids.isNotEmpty()) {
            Log.d(TAG, "Stopped ${ids.size} instant-sync watcher(s) under $root")
        }
        return ids.size
    }

    /**
     * Directories still watched at or beneath [volumePath].
     */
    fun activeWatchesUnder(volumePath: String): List<String> {
        val root = normalizePath(volumePath)
        if (root.isEmpty()) return emptyList()
        val prefix = "$root/"
        return synchronized(lock) {
            watchPaths.values.flatten().filter { it == root || it.startsWith(prefix) }
        }
    }

    /**
     * Atomically stop all active watchers and clear all pending re-triggers.
     */
    fun stopAll() {
        val observersToStop = mutableListOf<FileObserver>()
        synchronized(lock) {
            for ((profileId, handler) in debounceHandlers) {
                debounceRunnables[profileId]?.let { handler.removeCallbacks(it) }
            }
            debounceRunnables.clear()
            debounceHandlers.clear()
            pendingTriggers.clear()
            watchPaths.clear()
            for (map in watchers.values) {
                observersToStop.addAll(map.values)
            }
            watchers.clear()
        }
        observersToStop.forEach { it.stopWatching() }
    }

    /**
     * Check if a profile is currently being watched.
     */
    fun isWatching(profileId: String): Boolean = synchronized(lock) {
        watchers[profileId]?.isNotEmpty() == true
    }

    /**
     * Non-destructive reconciliation: attaches watchers for any enabled watchable profile
     * not currently being watched and stops watchers for profiles that are no longer watchable,
     * without tearing down healthy observers or cancelling active debounce timers.
     */
    fun ensureWatchingAll(context: Context) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            Thread {
                ensureWatchingAll(context.applicationContext)
            }.apply {
                name = "ufm-instantsync-ensure"
                isDaemon = true
                start()
            }
            return
        }
        synchronized(lifecycleLock) {
            val appCtx = context.applicationContext
            val repo = AdvancedSyncProfileRepository.getInstance(appCtx)
            val watchableProfiles = repo.getAll().filter { getWatchedRootPaths(it).isNotEmpty() }
            val watchableIds = watchableProfiles.map { it.id }.toSet()

            val staleIds = synchronized(lock) {
                watchers.keys.filter { it !in watchableIds }
            }
            staleIds.forEach { stopWatching(it) }

            for (profile in watchableProfiles) {
                if (!isWatching(profile.id)) {
                    startWatching(appCtx, profile)
                }
            }
        }
    }

    /**
     * Full re-registration of watchers for all profiles that have watchable instant sync enabled.
     * Call this on cold app start / BOOT_COMPLETED.
     */
    fun rewatchAll(context: Context) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            Thread {
                rewatchAll(context.applicationContext)
            }.apply {
                name = "ufm-instantsync-init"
                isDaemon = true
                start()
            }
            return
        }
        synchronized(lifecycleLock) {
            stopAll()
            val appCtx = context.applicationContext
            val repo = AdvancedSyncProfileRepository.getInstance(appCtx)
            repo.getAll().filter { getWatchedRootPaths(it).isNotEmpty() }.forEach { profile ->
                startWatching(appCtx, profile)
            }
        }
    }

    /**
     * Trigger a constrained catch-up sync for all enabled watchable instant-sync profiles.
     * Used by [InstantSyncFallbackWorker] when OEMs kill background observers.
     */
    fun triggerCatchUpForEnabledProfiles(context: Context) {
        val appCtx = context.applicationContext
        val repo = AdvancedSyncProfileRepository.getInstance(appCtx)
        val profiles = repo.getAll().filter { getWatchedRootPaths(it).isNotEmpty() }
        for (profile in profiles) {
            performTrigger(appCtx, profile)
        }
    }

    /**
     * Called by [AdvancedSyncWorker] when a sync run for [profileId] completes.
     */
    fun onSyncCompleted(context: Context, profileId: String) {
        val profile = AdvancedSyncProfileRepository.getInstance(context).getById(profileId)
        if (profile != null) {
            notifyFolderChangedBroadcast(context, profile.localUri)
            if (profile.destLocalUri.isNotBlank()) {
                notifyFolderChangedBroadcast(context, profile.destLocalUri)
            }
        }
        val hadPending = synchronized(lock) {
            pendingTriggers.remove(profileId)
        }
        if (hadPending) {
            Log.d(TAG, "Pending trigger fired for profile $profileId after sync completion")
            if (profile != null && getWatchedRootPaths(profile).isNotEmpty()) {
                performTrigger(context.applicationContext, profile)
            }
        }
    }

    // ── Private ────────────────────────────────────────────────────────────────

    private fun createObserver(
        context: Context, profile: AdvancedSyncProfile, dir: File
    ): FileObserver {
        val mask = FileObserver.CREATE or
            FileObserver.CLOSE_WRITE or
            FileObserver.MODIFY or
            FileObserver.DELETE or
            FileObserver.MOVED_FROM or
            FileObserver.MOVED_TO or
            FileObserver.DELETE_SELF or
            FileObserver.MOVE_SELF

        val handleEvent: (Int, String?) -> Unit = { event, path ->
            val eventType = event and FileObserver.ALL_EVENTS
            if ((eventType and (FileObserver.DELETE_SELF or FileObserver.MOVE_SELF)) != 0) {
                detachSubtree(profile.id, dir.absolutePath)
                onFileEvent(context, profile, dir)
            } else if (path != null) {
                val child = File(dir, path)
                if (!isRecentlyWrittenByWorker(child.absolutePath)) {
                    if ((eventType and (FileObserver.CREATE or FileObserver.MOVED_TO)) != 0 &&
                        profile.downloadSubfolders && child.isDirectory
                    ) {
                        attachChildTreeDynamically(context, profile, child)
                    } else if ((eventType and (FileObserver.DELETE or FileObserver.MOVED_FROM)) != 0) {
                        detachSubtree(profile.id, child.absolutePath)
                    }
                    onFileEvent(context, profile, dir)
                }
            }
        }

        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            object : FileObserver(dir, mask or 0x04000000) {
                override fun onEvent(event: Int, path: String?) = handleEvent(event, path)
            }
        } else {
            @Suppress("DEPRECATION")
            object : FileObserver(dir.absolutePath, mask) {
                override fun onEvent(event: Int, path: String?) = handleEvent(event, path)
            }
        }
    }

    private fun onFileEvent(context: Context, profile: AdvancedSyncProfile, dir: File) {
        synchronized(lock) {
            // If profile was stopped (e.g. volume ejected), do not schedule a new debounce
            if (!watchers.containsKey(profile.id)) return
            val handler = debounceHandlers[profile.id]
                ?: Handler(Looper.getMainLooper()).also { debounceHandlers[profile.id] = it }
            debounceRunnables[profile.id]?.let { handler.removeCallbacks(it) }

            val runnable = Runnable {
                try {
                    UfmApplication.applicationScope.launch(Dispatchers.IO) {
                        performTrigger(context, profile)
                    }
                } catch (_: Throwable) {
                    performTrigger(context, profile)
                }
            }
            debounceRunnables[profile.id] = runnable
            handler.postDelayed(runnable, DEBOUNCE_MS)
        }
    }

    private fun performTrigger(context: Context, profile: AdvancedSyncProfile) {
        val latest = AdvancedSyncProfileRepository.getInstance(context).getById(profile.id) ?: profile
        if (getWatchedRootPaths(latest).isEmpty()) {
            Log.d(TAG, "Skipping instant trigger for ${latest.name} — disabled or non-watchable direction")
            return
        }

        val instantName = instantWorkName(latest.id)
        val scheduledName = "advanced_sync_${latest.id}"

        val wm = WorkManager.getInstance(context)
        val instantStates = queryWorkStates(wm, instantName)
        val scheduledStates = queryWorkStates(wm, scheduledName)

        // Periodic work stays ENQUEUED continuously between intervals, so only treat
        // scheduled work as active when it is actually RUNNING.
        val isRunningNow = WorkInfo.State.RUNNING in instantStates || WorkInfo.State.RUNNING in scheduledStates
        if (isRunningNow) {
            synchronized(lock) {
                pendingTriggers.add(latest.id)
            }
            Log.d(TAG, "Pending trigger queued for ${latest.name} — sync already running")
            return
        }

        // If a one-shot instant sync is already ENQUEUED (e.g. waiting on Wi-Fi/battery constraints),
        // it has not started yet and will naturally pick up all newly added files when it runs.
        if (WorkInfo.State.ENQUEUED in instantStates) {
            Log.d(TAG, "Instant sync already enqueued for ${latest.name} — coalescing")
            return
        }

        // Defer via WorkManager Constraints instead of dropping triggers when battery is low
        // or Wi-Fi is temporarily unavailable.
        val networkType = when {
            latest.destLocalUri.isNotBlank() -> NetworkType.NOT_REQUIRED
            latest.wifiOnly -> NetworkType.UNMETERED
            else -> NetworkType.CONNECTED
        }
        val constraints = Constraints.Builder()
            .setRequiresBatteryNotLow(true)
            .setRequiredNetworkType(networkType)
            .build()

        val inputData = workDataOf("PROFILE_ID" to latest.id)
        val workRequest = OneTimeWorkRequestBuilder<AdvancedSyncWorker>()
            .setConstraints(constraints)
            .setInputData(inputData)
            .addTag("advanced_sync")
            .addTag(instantName)
            .build()

        wm.enqueueUniqueWork(
            instantName,
            ExistingWorkPolicy.REPLACE,
            workRequest
        )
        Log.d(TAG, "Instant sync enqueued for ${latest.name} (network=$networkType)")
    }

    private fun queryWorkStates(wm: WorkManager, uniqueWorkName: String): Set<WorkInfo.State> {
        val infos = try {
            wm.getWorkInfosForUniqueWork(uniqueWorkName).get()
        } catch (e: Exception) {
            Log.w(TAG, "Could not query work info for $uniqueWorkName", e)
            emptyList()
        }
        return infos.map { it.state }.toSet()
    }
}
