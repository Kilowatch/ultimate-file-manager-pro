package za.kilowatch.ultimatefilemanager.indexing

import android.content.Context
import android.os.Build
import android.os.Environment
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import za.kilowatch.ultimatefilemanager.UfmApplication
import za.kilowatch.ultimatefilemanager.storage.SafFile
import za.kilowatch.ultimatefilemanager.storage.SafLocationRepository
import za.kilowatch.ultimatefilemanager.util.DeviceUtils
import za.kilowatch.ultimatefilemanager.util.GoRoLog
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * Indexing Repository — public API facade for the entire indexing system.
 *
 * ## Indexing lifecycle (enforced here)
 *
 *  1. **First open** — [isStorageFullyIndexed] returns false → [indexingService.startFirstTimeIndex]
 *     is called.  When it finishes it marks the storage as fully indexed and saves [lastIndexedAt].
 *
 *  2. **Subsequent opens** — [isStorageFullyIndexed] returns true → only
 *     [incrementalIndexFromMediaStore] is run with the saved [lastIndexedAt] timestamp to reconcile
 *     any changes that occurred while the app was closed.
 *
 *  3. **While app is open** — [MediaStoreChangeObserver] is registered and calls back into
 *     [indexFile], [indexFolder], and [handleFileDeleted] for every real-time change.
 *
 * A full directory scan is **never** triggered after [isStorageFullyIndexed] returns true.
 */
class IndexingRepository(
    private val context: Context,
    private val database: UfmIndexingDatabase = UfmIndexingDatabase.getInstance(context),
    private val indexingService: FileIndexingService = FileIndexingService.getInstance(context),
    private val searchEngine: FileSearchEngine = FileSearchEngine.getInstance(context)
) {

    private val TAG = "IndexingRepository"
    private val dao = database.fileIndexDao()
    private val repoScope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    // Live change-event bus emitting affected parent folder paths for open File Browsers
    private val _indexChanges = MutableSharedFlow<Set<String>>(extraBufferCapacity = 32)
    val indexChanges: SharedFlow<Set<String>> = _indexChanges.asSharedFlow()

    // Per-folder debounce jobs for coalescing rapid bursts (extractions, bulk moves, FileObserver)
    private val folderDebounceJobs = ConcurrentHashMap<String, Job>()
    private val reconcilingStorages = ConcurrentHashMap.newKeySet<String>()
    private val lastForegroundReconcileMs = AtomicLong(0L)

    // Single global MediaStore observer (lazy — created on first use)
    private val mediaStoreChangeObserver by lazy { MediaStoreChangeObserver(context, this) }

    // Unmount-safe FileObserver watcher for top-level user directories + active browser folder
    private val directoryChangeWatcher by lazy {
        IndexDirectoryChangeWatcher(
            isStorageIndexed = { sid -> isStorageFullyIndexed(sid) && !hasUserDeclinedIndexing(sid) },
            enumerateIndexedVolumeRoots = {
                enumerateLocalVolumes()
                    .filter { (sid, path, _) -> !path.startsWith("saf://") && isStorageFullyIndexed(sid) && !hasUserDeclinedIndexing(sid) }
                    .map { it.second }
            },
            onFolderChanged = { folderPath ->
                notifyFolderChanged(folderPath, recursive = false)
            }
        )
    }

    internal fun emitFolderChanges(paths: Collection<String>) {
        val normalized = paths.mapNotNull { raw ->
            val trimmed = raw.trimEnd('/')
            trimmed.ifEmpty { null }
        }.toSet()
        if (normalized.isNotEmpty()) {
            _indexChanges.tryEmit(normalized)
        }
    }

    fun watchActiveFolder(folderPath: String): IndexDirectoryChangeWatcher.ActiveWatchHandle? =
        directoryChangeWatcher.watchActiveFolder(folderPath)

    fun unwatchActiveFolder(handle: IndexDirectoryChangeWatcher.ActiveWatchHandle?) =
        directoryChangeWatcher.unwatchActiveFolder(handle)

    /**
     * Reconciles all mounted, already-indexed local volumes incrementally (MediaStore delta +
     * new directories + deleted entries). Throttled by [RECONCILE_COOLDOWN_MS] unless [force] is true.
     * Safe to call on foreground resume and removable volume remount.
     */
    fun reconcileAllIndexedVolumes(force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!force) {
            val prev = lastForegroundReconcileMs.get()
            if (!shouldRunReconcile(nowMs = now, lastRunMs = prev, force = false)) return
            if (!lastForegroundReconcileMs.compareAndSet(prev, now)) return
        } else {
            lastForegroundReconcileMs.set(now)
        }

        repoScope.launch {
            val volumes = enumerateLocalVolumes()
            volumes.forEach { (storageId, storagePath, storageType) ->
                if (isStorageFullyIndexed(storageId) && !hasUserDeclinedIndexing(storageId)) {
                    reconcileOnStartup(storageId, storageType, storagePath)
                }
            }
            directoryChangeWatcher.refreshWatchedVolumes()
        }
    }

    /** Called when a removable storage volume is unmounted/ejected. */
    fun onVolumeUnmounted(volumePath: String) {
        if (volumePath.isBlank()) return
        SharedFileObserverRegistry.releaseVolume(volumePath)
        GoRoLog.d(TAG, "Released index FileObservers for unmounted volume: $volumePath")
    }

    /** Called when a removable storage volume is mounted/reattached. */
    fun onVolumeMounted(volumePath: String?) {
        GoRoLog.d(TAG, "Volume mounted ($volumePath) — triggering incremental reconcile for indexed volumes")
        reconcileAllIndexedVolumes(force = true)
    }

    // ============ INITIALIZATION ============

    /**
     * Boot the indexing system.
     *
     * For each storage we check whether it has ever been fully indexed:
     *  - NO  → trigger first-time full scan (async, shows progress)
     *  - YES → run a lightweight incremental reconciliation for offline changes, then return
     *
     * Then the [MediaStoreChangeObserver] is registered for live change detection, and the periodic
     * WorkManager job is (re-)scheduled.
     */
    fun initialize() {
        GoRoLog.i(TAG, "Initializing indexing system")

        // Discover every mounted local volume and reconcile each one individually
        val volumes = enumerateLocalVolumes()
        volumes.forEach { (storageId, storagePath, storageType) ->
            reconcileOnStartup(storageId, storageType, storagePath)
        }

        // Register the single global MediaStore observer — it already covers all volumes because
        // MediaStore.Files.getContentUri("external") is device-wide
        startMonitoring()

        // Schedule a periodic WorkManager job for each volume
        volumes.forEach { (storageId, storagePath, storageType) ->
            try {
                IndexingWorker.schedulePeriodicIndex(context, storageId, storageType, storagePath)
            } catch (e: Exception) {
                GoRoLog.w(TAG, "Failed to schedule periodic indexing for $storageId: ${e.message}")
            }
        }
    }

    /**
     * Enumerate all currently mounted local storage volumes.
     *
     * Returns a list of (storageId, storagePath, storageType) triples:
     *  - Internal primary storage is always "internal" → /storage/emulated/0
     *  - Removable volumes (SD card, USB OTG) are "sdcard_<UUID>" → /storage/<UUID>
     */
    private fun enumerateLocalVolumes(): List<Triple<String, String, String>> {
        val volumes = mutableListOf<Triple<String, String, String>>()

        val isRestricted = !DeviceUtils.isTvDevice(context) &&
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
                !Environment.isExternalStorageManager()

        if (isRestricted) {
            val locations = SafLocationRepository.getLocations(context)
            for (loc in locations) {
                val p = if (loc.isStandalone) "saf://${loc.id}" else loc.getDisplayPath()
                if (p.isNotEmpty()) {
                    volumes.add(Triple("saf_${loc.id}", p, "saf"))
                }
            }
            // Clear legacy whole-volume indexes that may have been created before switching to restricted mode
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            if (isStorageFullyIndexed("internal") || prefs.contains("${PREF_FULLY_INDEXED}internal")) {
                clearIndexForStorage("internal")
            }
            prefs.all.keys.filter { it.startsWith("${PREF_FULLY_INDEXED}sdcard_") }.forEach { key ->
                val sid = key.removePrefix(PREF_FULLY_INDEXED)
                clearIndexForStorage(sid)
            }
            return volumes
        }

        // Primary internal storage — always present
        volumes.add(Triple("internal", "/storage/emulated/0", "internal"))

        // Removable volumes (SD cards, USB OTG)
        try {
            context.getExternalFilesDirs(null).forEach { appDir ->
                if (appDir == null || !appDir.exists()) return@forEach

                // Derive the volume root by stripping the app-specific suffix (/Android/data/<pkg>/files)
                val volumeRoot = appDir.absolutePath.substringBefore("/Android/")
                if (volumeRoot == "/storage/emulated/0") return@forEach  // Already added above

                val volumeId = volumeRoot.removePrefix("/storage/").replace("/", "_")
                val storageId = "sdcard_$volumeId"
                volumes.add(Triple(storageId, volumeRoot, "sdcard"))
                GoRoLog.d(TAG, "Discovered external volume: $storageId at $volumeRoot")
            }
        } catch (e: Exception) {
            GoRoLog.w(TAG, "Failed to enumerate external volumes: ${e.message}")
        }

        return volumes
    }

    /**
     * Reconcile a single storage at startup:
     *  - First time → start the one-time full index asynchronously
     *  - Already indexed → run an incremental reconcile since the last run
     */
    private fun reconcileOnStartup(storageId: String, storageType: String, storagePath: String) {
        if (!isStorageFullyIndexed(storageId)) {
            GoRoLog.i(TAG, "Storage not yet indexed — skipping startup reconcile: $storageId")
            return
        }
        if (!reconcilingStorages.add(storageId)) {
            GoRoLog.d(TAG, "Reconcile already running for $storageId — skipping duplicate")
            return
        }
        // Incremental reconcile — catch anything that changed while the app was closed/backgrounded
        repoScope.launch {
            try {
                // ── DB-wipe detection ────────────────────────────────────────────────────
                // If SharedPrefs say "fully indexed" but the DB is empty, the database was
                // wiped (e.g. schema migration). Reset lastIndexedAt to 0 so the MediaStore
                // incremental scan behaves like a full scan and re-indexes everything.
                val dbCount = try { dao.getFileCountByStorage(storageId) } catch (_: Exception) { 1L }
                val lastIndexedAt = if (dbCount == 0L) {
                    GoRoLog.w(TAG, "DB empty but storage marked as fully indexed for $storageId — DB was wiped, resetting lastIndexedAt")
                    clearLastIndexedAt(storageId)
                    0L
                } else {
                    getLastIndexedAt(storageId)
                }
                GoRoLog.i(TAG, "Storage already indexed — reconciling since $lastIndexedAt for $storageId")

                var anyChanges = false

                try {
                    // 1. MediaStore incremental scan — picks up new/changed FILES
                    val mediaIndexed = indexingService.incrementalIndexFromMediaStore(storageId, lastIndexedAt, storageType, storagePath)
                    if (mediaIndexed > 0) anyChanges = true
                    GoRoLog.d(TAG, "Incremental media reconcile: $mediaIndexed entries for $storageId")
                } catch (e: Exception) {
                    GoRoLog.w(TAG, "Incremental media reconcile failed for $storageId: ${e.message}")
                }

                try {
                    // 2. Directory-only filesystem walk — picks up new FOLDERS (MediaStore ignores dirs)
                    val lastIndexedAt2 = getLastIndexedAt(storageId)
                    val dirsIndexed = indexingService.reconcileNewDirectoriesSince(storageId, storagePath, lastIndexedAt2, storageType)
                    if (dirsIndexed > 0) anyChanges = true
                    GoRoLog.d(TAG, "Incremental directory reconcile: $dirsIndexed new/changed dirs for $storageId")
                } catch (e: Exception) {
                    GoRoLog.w(TAG, "Incremental directory reconcile failed for $storageId: ${e.message}")
                }

                try {
                    // 3. Deletion reconcile — remove entries for files/folders deleted while closed
                    val deletedCount = indexingService.reconcileDeletedEntries(storageId, storagePath)
                    if (deletedCount > 0) anyChanges = true
                    GoRoLog.d(TAG, "Incremental deletion reconcile: $deletedCount entries removed for $storageId")
                } catch (e: Exception) {
                    GoRoLog.w(TAG, "Incremental deletion reconcile failed for $storageId: ${e.message}")
                }

                saveLastIndexedAt(storageId)
                if (anyChanges) {
                    // Signal volume root wildcard so any open folder under this storage refreshes
                    emitFolderChanges(listOf(storagePath))
                }
            } finally {
                reconcilingStorages.remove(storageId)
            }
        }
    }

    /**
     * Shutdown the indexing system (call from Application or lifecycle owner).
     */
    fun shutdown() {
        GoRoLog.i(TAG, "Shutting down indexing system")
        stopMonitoring()
        indexingService.cancelAllIndexing()
        indexingService.shutdown()
    }

    // ============ INDEXING STATUS ============

    /**
     * Returns true if this storage has ever completed a full initial scan.
     * Once true, a full scan will never be triggered again.
     */
    fun isStorageFullyIndexed(storageId: String): Boolean {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean("$PREF_FULLY_INDEXED$storageId", false)
    }

    /**
     * Returns true if all currently mounted local storage volumes are fully indexed.
     * Matches the exact volume resolution used by StorageIndexerActivity.
     */
    fun areAllLocalStoragesFullyIndexed(): Boolean {
        val sm = context.getSystemService(Context.STORAGE_SERVICE) as? android.os.storage.StorageManager ?: return false
        val mountedVolumes = sm.storageVolumes.filter {
            it.state == android.os.Environment.MEDIA_MOUNTED && (it.isPrimary || it.uuid != null)
        }
        if (mountedVolumes.isEmpty()) return false
        return mountedVolumes.all { volume ->
            val path = if (volume.isPrimary) "/storage/emulated/0" else "/storage/${volume.uuid}"
            val storageId = resolveStorageForPath(path).first
            isStorageFullyIndexed(storageId)
        }
    }



    /**
     * Mark a storage as fully indexed. Called internally by [FileIndexingService] after a
     * first-time full scan completes.
     */
    fun markStorageAsFullyIndexed(storageId: String) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean("$PREF_FULLY_INDEXED$storageId", true).apply()
        directoryChangeWatcher.refreshWatchedVolumes()
        GoRoLog.d(TAG, "Marked as fully indexed: $storageId")
    }

    /**
     * Clear the full-indexed status for a storage (e.g. after the user explicitly clears the index).
     * The next [initialize] call will trigger a new first-time full scan.
     */
    fun clearFullIndexingStatus(storageId: String) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().remove("$PREF_FULLY_INDEXED$storageId").apply()
        directoryChangeWatcher.refreshWatchedVolumes()
    }

    /**
     * Check if the indexing service is currently actively scanning or reconciling a storage.
     */
    fun isIndexing(storageId: String): Boolean =
        indexingService.isIndexing(storageId) || reconcilingStorages.contains(storageId)

    suspend fun reindexFolder(folderPath: String, storageId: String, storageType: String, recursive: Boolean): Int {
        if (hasUserDeclinedIndexing(storageId)) return 0
        return indexingService.reindexFolder(folderPath, storageId, storageType, recursive)
    }

    // ============ LIVE INDEXING & UNIFIED MUTATION API ============

    /**
     * Index or re-index a single file. Only runs if [storageId] is already indexed.
     */
    fun indexFile(file: File, storageId: String, storageType: String) {
        if (!isStorageFullyIndexed(storageId) || hasUserDeclinedIndexing(storageId)) return
        indexingService.indexFile(file, storageId, storageType)
        file.parent?.let { emitFolderChanges(listOf(it)) }
    }

    /**
     * Index all immediate children of a folder. Only runs if [storageId] is already indexed.
     */
    fun indexFolder(folderPath: String, storageId: String, storageType: String) {
        if (!isStorageFullyIndexed(storageId) || hasUserDeclinedIndexing(storageId)) return
        indexingService.indexFolder(folderPath, storageId, storageType)
        emitFolderChanges(listOf(folderPath))
    }

    /**
     * Hard-delete a single entry from the index.
     * Called by [MediaStoreChangeObserver] on deletion events.
     */
    fun handleFileDeleted(path: String, storageId: String) {
        if (!isStorageFullyIndexed(storageId) || hasUserDeclinedIndexing(storageId)) return
        repoScope.launch {
            try {
                dao.deleteByPath(path)
                File(path).parent?.let { emitFolderChanges(listOf(it)) }
                GoRoLog.d(TAG, "Hard-deleted from index: $path")
            } catch (e: Exception) {
                GoRoLog.e(TAG, "Error deleting $path from index: ${e.message}")
            }
        }
    }

    /**
     * Notify the index that a local file or directory was created or modified in-app.
     * No-op if the target storage is not indexed.
     */
    fun notifyFileCreatedOrModified(file: File) {
        val path = file.absolutePath
        if (path.endsWith(".ufm_tmp")) return
        val (storageId, storageType, _) = resolveStorageForPath(path)
        if (!isStorageFullyIndexed(storageId) || hasUserDeclinedIndexing(storageId)) return

        repoScope.launch {
            try {
                if (!file.exists()) return@launch
                if (file.isDirectory) {
                    indexingService.reindexFolder(path, storageId, storageType, recursive = true)
                    val parents = listOfNotNull(file.parent, path)
                    emitFolderChanges(parents)
                } else {
                    indexingService.indexFile(file, storageId, storageType)
                    file.parent?.let { emitFolderChanges(listOf(it)) }
                }
            } catch (e: Exception) {
                GoRoLog.w(TAG, "notifyFileCreatedOrModified failed for $path: ${e.message}")
            }
        }
    }

    /**
     * Notify the index that multiple local files/folders were created or modified in-app.
     * Coalesces by parent directory when many items are modified at once.
     */
    fun notifyFilesCreatedOrModified(files: Collection<File>) {
        if (files.isEmpty()) return
        if (files.size <= 10) {
            files.forEach { notifyFileCreatedOrModified(it) }
            return
        }
        val parentDirs = files.mapNotNull { it.parent }.toSet()
        parentDirs.forEach { dir -> notifyFolderChanged(dir, recursive = true) }
    }

    /**
     * Notify the index that a local file or directory was renamed from [oldPath] to [newFile].
     */
    fun notifyFileRenamed(oldPath: String, newFile: File) {
        notifyFileMoved(oldPath, newFile)
    }

    /**
     * Notify the index that a local file or directory was moved from [oldPath] to [newFile].
     * Handles cross-storage moves cleanly (removes from source index if source is indexed,
     * adds to destination index if destination is indexed).
     */
    fun notifyFileMoved(oldPath: String, newFile: File) {
        val (srcStorageId, _, _) = resolveStorageForPath(oldPath)
        val newPath = newFile.absolutePath
        val (dstStorageId, dstStorageType, _) = resolveStorageForPath(newPath)

        val srcIndexed = isStorageFullyIndexed(srcStorageId) && !hasUserDeclinedIndexing(srcStorageId)
        val dstIndexed = isStorageFullyIndexed(dstStorageId) && !hasUserDeclinedIndexing(dstStorageId)
        if (!srcIndexed && !dstIndexed) return

        repoScope.launch {
            val affectedParents = mutableSetOf<String>()
            try {
                if (srcIndexed) {
                    dao.deleteByPathPrefix(oldPath)
                    File(oldPath).parent?.let { affectedParents.add(it) }
                }
                if (dstIndexed && newFile.exists()) {
                    if (newFile.isDirectory) {
                        indexingService.reindexFolder(newPath, dstStorageId, dstStorageType, recursive = true)
                        affectedParents.add(newPath)
                    } else {
                        indexingService.indexFile(newFile, dstStorageId, dstStorageType)
                    }
                    newFile.parent?.let { affectedParents.add(it) }
                }
                if (affectedParents.isNotEmpty()) {
                    emitFolderChanges(affectedParents)
                }
            } catch (e: Exception) {
                GoRoLog.w(TAG, "notifyFileMoved failed ($oldPath -> $newPath): ${e.message}")
            }
        }
    }

    /**
     * Notify the index that a local file or directory at [path] was deleted.
     */
    fun notifyPathDeleted(path: String, isDirectory: Boolean = false) {
        val (storageId, _, _) = resolveStorageForPath(path)
        if (!isStorageFullyIndexed(storageId) || hasUserDeclinedIndexing(storageId)) return

        repoScope.launch {
            try {
                if (isDirectory) {
                    dao.deleteByPathPrefix(path)
                } else {
                    dao.deleteByPath(path)
                }
                File(path).parent?.let { emitFolderChanges(listOf(it)) }
            } catch (e: Exception) {
                GoRoLog.w(TAG, "notifyPathDeleted failed for $path: ${e.message}")
            }
        }
    }

    /**
     * Notify the index that multiple local paths (files or directories) were deleted.
     */
    fun notifyPathsDeleted(paths: Collection<String>) {
        if (paths.isEmpty()) return
        repoScope.launch {
            val affectedParents = mutableSetOf<String>()
            try {
                for (path in paths) {
                    val (storageId, _, _) = resolveStorageForPath(path)
                    if (!isStorageFullyIndexed(storageId) || hasUserDeclinedIndexing(storageId)) continue
                    dao.deleteByPathPrefix(path)
                    File(path).parent?.let { affectedParents.add(it) }
                }
                if (affectedParents.isNotEmpty()) {
                    emitFolderChanges(affectedParents)
                }
            } catch (e: Exception) {
                GoRoLog.w(TAG, "notifyPathsDeleted failed: ${e.message}")
            }
        }
    }

    /**
     * Coalesced, debounced folder synchronization (500ms per folder).
     * Ideal for bulk operations (archive extract, smart sort, FileObserver bursts).
     */
    fun notifyFolderChanged(folderPath: String, recursive: Boolean = false) {
        val normPath = folderPath.trimEnd('/')
        if (normPath.isEmpty() || normPath.startsWith("saf://")) return
        val (storageId, storageType, _) = resolveStorageForPath(normPath)
        if (!isStorageFullyIndexed(storageId) || hasUserDeclinedIndexing(storageId)) return

        val key = "$normPath|$recursive"
        folderDebounceJobs[key]?.cancel()
        folderDebounceJobs[key] = repoScope.launch {
            delay(FOLDER_DEBOUNCE_MS)
            folderDebounceJobs.remove(key)
            try {
                val dir = File(normPath)
                if (dir.exists() && dir.isDirectory) {
                    indexingService.reindexFolder(normPath, storageId, storageType, recursive = recursive)
                } else {
                    dao.deleteByPathPrefix(normPath)
                }
                val affected = listOfNotNull(normPath, dir.parent)
                emitFolderChanges(affected)
            } catch (e: Exception) {
                GoRoLog.w(TAG, "notifyFolderChanged failed for $normPath: ${e.message}")
            }
        }
    }

    /**
     * Hard-delete a single path from the index.
     * Called after a file is moved (cut+paste) to remove the stale source entry.
     */
    suspend fun deleteFromIndex(paths: Collection<String>) {
        if (paths.isEmpty()) return
        try {
            paths.chunked(500).forEach { chunk ->
                dao.deleteByPaths(chunk)
            }
            emitFolderChanges(paths.mapNotNull { File(it).parent })
        } catch (e: Exception) {
            GoRoLog.e(TAG, "deleteFromIndex batch failed: ${e.message}")
        }
    }

    /**
     * Hard-delete a single path from the index.
     * Called after a file is moved (cut+paste) to remove the stale source entry.
     */
    suspend fun deleteFromIndex(path: String) {
        try {
            dao.deleteByPath(path)
            File(path).parent?.let { emitFolderChanges(listOf(it)) }
        } catch (e: Exception) {
            GoRoLog.e(TAG, "deleteFromIndex failed for $path: ${e.message}")
        }
    }

    /**
     * Hard-delete all entries whose path starts with [folderPath].
     * Called after a directory is moved to remove the entire stale source tree.
     */
    suspend fun deleteTreeFromIndex(folderPath: String) {
        try {
            dao.deleteByPathPrefix(folderPath)
            val affected = listOfNotNull(folderPath, File(folderPath).parent)
            emitFolderChanges(affected)
        } catch (e: Exception) {
            GoRoLog.e(TAG, "deleteTreeFromIndex failed for $folderPath: ${e.message}")
        }
    }

    // ============ PROGRESS LISTENERS ============

    fun addProgressListener(listener: FileIndexingService.IndexingProgressListener) {
        indexingService.addProgressListener(listener)
    }

    fun removeProgressListener(listener: FileIndexingService.IndexingProgressListener) {
        indexingService.removeProgressListener(listener)
    }

    // ============ MONITORING ============

    private fun startMonitoring() {
        try {
            context.contentResolver.registerContentObserver(
                android.provider.MediaStore.Files.getContentUri("external"),
                true,
                mediaStoreChangeObserver
            )
            GoRoLog.d(TAG, "MediaStoreChangeObserver registered")
        } catch (e: Exception) {
            GoRoLog.e(TAG, "Failed to register MediaStoreChangeObserver: ${e.message}")
        }
        try {
            directoryChangeWatcher.start()
        } catch (e: Exception) {
            GoRoLog.e(TAG, "Failed to start IndexDirectoryChangeWatcher: ${e.message}")
        }
    }

    private fun stopMonitoring() {
        try {
            context.contentResolver.unregisterContentObserver(mediaStoreChangeObserver)
            GoRoLog.d(TAG, "MediaStoreChangeObserver unregistered")
        } catch (e: Exception) {
            GoRoLog.e(TAG, "Failed to unregister MediaStoreChangeObserver: ${e.message}")
        }
        try {
            directoryChangeWatcher.stop()
        } catch (e: Exception) {
            GoRoLog.e(TAG, "Failed to stop IndexDirectoryChangeWatcher: ${e.message}")
        }
    }

    // ============ SEARCH ============
    
    suspend fun searchSmart(
        query: String,
        storageId: String = "",
        folderScope: String? = null,
        limit: Int = 500,
        offset: Int = 0
    ): List<FileIndex> = searchEngine.searchSmart(query, storageId, folderScope, limit, offset)

    suspend fun search(query: String, storageId: String = "", limit: Int = 50): List<FileIndex> =
        searchEngine.searchByFilename(query, storageId, limit)

    suspend fun searchByExtension(extension: String, storageId: String = "", limit: Int = 100): List<FileIndex> =
        searchEngine.searchByExtension(extension, storageId, limit)

    suspend fun searchByMimeType(mimePattern: String, storageId: String = "", limit: Int = 100): List<FileIndex> =
        searchEngine.searchByMimeType(mimePattern, storageId, limit)

    suspend fun searchBySize(minSize: Long, maxSize: Long, storageId: String = "", limit: Int = 1000): List<FileIndex> =
        searchEngine.searchBySize(minSize, maxSize, storageId, limit)

    suspend fun getFolderContents(folderPath: String): List<FileIndex> =
        searchEngine.getFolderContents(folderPath)

    fun getFolderContentsFlow(folderPath: String): Flow<List<FileIndex>> =
        searchEngine.getFolderContentsFlow(folderPath)

    suspend fun getRecentlyModified(sinceMinutesAgo: Int = 60, storageId: String = "", limit: Int = 100): List<FileIndex> =
        searchEngine.getRecentlyModified(sinceMinutesAgo, storageId, limit)

    suspend fun getRecentlyIndexed(sinceMinutesAgo: Int = 60, storageId: String = "", limit: Int = 100): List<FileIndex> =
        searchEngine.getRecentlyIndexed(sinceMinutesAgo, storageId, limit)

    suspend fun getLargestFiles(storageId: String, limit: Int = 100): List<FileIndex> =
        searchEngine.getLargestFiles(storageId, limit)

    suspend fun getFile(path: String): FileIndex? =
        searchEngine.getFile(path)

    // ============ DUPLICATE DETECTION ============

    suspend fun findDuplicates(hash: String, size: Long): List<FileIndex> =
        searchEngine.findDuplicates(hash, size)

    // ============ STORAGE ANALYTICS ============

    suspend fun getStorageAnalytics(): StorageAnalytics? {
        return try {
            val stats = dao.getIndexStats()
            val usageByDevice = dao.getStorageUsageByDevice()
            if (stats != null) {
                StorageAnalytics(
                    totalFiles = stats.totalFiles,
                    totalSize = stats.totalSize,
                    deviceCount = stats.deviceCount,
                    usageByDevice = usageByDevice
                )
            } else null
        } catch (e: Exception) {
            GoRoLog.e(TAG, "Error getting storage analytics: ${e.message}")
            null
        }
    }

    suspend fun getStorageUsageByType(storageId: String): List<FileTypeUsage> =
        searchEngine.getStorageUsageByType(storageId)

    suspend fun getFileCount(storageId: String): Long =
        searchEngine.getFileCount(storageId)

    // ============ MAINTENANCE ============

    /**
     * Clear the index for a storage and reset its fully-indexed status.
     * The next [initialize] will trigger a fresh first-time scan.
     */
    fun clearIndexForStorage(storageId: String) {
        indexingService.clearIndexForStorage(storageId)
        clearFullIndexingStatus(storageId)
        clearLastIndexedAt(storageId)
    }

    /**
     * Clear all index data and all storage statuses.
     */
    fun clearAllIndex() {
        indexingService.clearAllIndex()
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val editor = prefs.edit()
        prefs.all.keys.forEach { key ->
            if (key.startsWith(PREF_FULLY_INDEXED) ||
                key.startsWith(PREF_LAST_INDEXED) ||
                key.startsWith(PREF_DECLINED)) {
                editor.remove(key)
            }
        }
        editor.apply()
    }

    /** Returns true if the user previously tapped "Not Now" for this storage. */
    fun hasUserDeclinedIndexing(storageId: String): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean("$PREF_DECLINED$storageId", false)

    /** Persist the user's "Not Now" choice so we don't ask again. */
    fun setUserDeclinedIndexing(storageId: String) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean("$PREF_DECLINED$storageId", true).apply()
    }

    /** Clear a previous "Not Now" choice when the user explicitly starts indexing/refreshing. */
    fun clearUserDeclinedIndexing(storageId: String) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().remove("$PREF_DECLINED$storageId").apply()
    }

    fun cancelAllIndexing() = indexingService.cancelAllIndexing()

    // ============ SHAREDPREFS HELPERS ============

    private fun getLastIndexedAt(storageId: String): Long {
        val ts = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getLong("$PREF_LAST_INDEXED$storageId", 0L)
        // If never saved, fall back to 7 days ago to avoid missing recent files
        return if (ts > 0L) ts else System.currentTimeMillis() - (7L * 24 * 60 * 60 * 1_000)
    }

    private fun clearLastIndexedAt(storageId: String) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().remove("$PREF_LAST_INDEXED$storageId").apply()
    }

    private fun saveLastIndexedAt(storageId: String) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putLong("$PREF_LAST_INDEXED$storageId", System.currentTimeMillis()).apply()
    }

    // ============ SINGLETON ============

    companion object {
        private const val PREFS_NAME         = "ufm_index_prefs"
        private const val PREF_FULLY_INDEXED = "fullyIndexed_"
        private const val PREF_LAST_INDEXED  = "lastIndexedAt_"
        private const val PREF_DECLINED      = "declinedIndexing_"
        private const val RECONCILE_COOLDOWN_MS = 15_000L
        private const val FOLDER_DEBOUNCE_MS    = 500L

        /** Pure cooldown check for foreground/mount reconciliation (unit-testable without Android Log). */
        internal fun shouldRunReconcile(
            nowMs: Long,
            lastRunMs: Long,
            force: Boolean,
            cooldownMs: Long = RECONCILE_COOLDOWN_MS
        ): Boolean = force || (nowMs - lastRunMs >= cooldownMs)

        @Volatile private var INSTANCE: IndexingRepository? = null

        fun getInstance(context: Context): IndexingRepository {
            return INSTANCE ?: synchronized(this) {
                IndexingRepository(context).also { INSTANCE = it }
            }
        }

        /**
         * Resolve the (storageId, storageType, volumeRoot) for any absolute local file path.
         *
         *  - /storage/emulated/0/...   → ("internal",       "internal", "/storage/emulated/0")
         *  - /storage/ABCD-1234/...    → ("sdcard_ABCD-1234","sdcard",  "/storage/ABCD-1234")
         *  - anything else             → ("internal",       "internal", "/storage/emulated/0")
         */
        fun resolveStorageForPath(path: String): Triple<String, String, String> {
            val norm = SafFile.cleanSafPath(path)
            if (norm.startsWith("saf://")) {
                val id = norm.removePrefix("saf://").substringBefore('/')
                return Triple("saf_$id", "saf", "saf://$id")
            }

            val app = try { UfmApplication.instance } catch (_: Exception) { null }
            if (app != null) {
                val isRestricted = !DeviceUtils.isTvDevice(app) &&
                        Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
                        !Environment.isExternalStorageManager()

                val locations = SafLocationRepository.getLocations(app)
                val matchingLoc = locations.filter { loc ->
                    val disp = SafFile.cleanSafPath(loc.getDisplayPath())
                    disp.isNotEmpty() && (norm == disp || norm.startsWith("$disp/"))
                }.maxByOrNull { it.getDisplayPath().length }

                if (matchingLoc != null && (isRestricted || matchingLoc.isStandalone)) {
                    val storageId = "saf_${matchingLoc.id}"
                    return Triple(storageId, "saf", matchingLoc.getDisplayPath())
                }
            }

            return when {
                norm.startsWith("/storage/emulated/0") ->
                    Triple("internal", "internal", "/storage/emulated/0")

                norm.startsWith("/storage/") -> {
                    val parts = norm.split("/")          // ["","storage","UUID",...]
                    val uuid = parts.getOrElse(2) { "" }
                    val root = "/storage/$uuid"
                    Triple("sdcard_$uuid", "sdcard", root)
                }

                else -> Triple("internal", "internal", "/storage/emulated/0")
            }
        }
    }
}

/**
 * Storage analytics summary.
 */
data class StorageAnalytics(
    val totalFiles: Long,
    val totalSize: Long,
    val deviceCount: Long,
    val usageByDevice: List<StorageUsage> = emptyList()
)
