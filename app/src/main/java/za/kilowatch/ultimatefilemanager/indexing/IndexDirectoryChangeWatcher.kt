package za.kilowatch.ultimatefilemanager.indexing

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import za.kilowatch.ultimatefilemanager.util.GoRoLog
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Live local filesystem watcher for the storage index.
 *
 * Supplements [MediaStoreChangeObserver] by catching external changes to non-media files
 * (APKs, ZIPs, PDFs, documents, dotfiles) and directory creates/renames/deletes on
 * already-indexed local volumes.
 *
 * Uses [SharedFileObserverRegistry] so every watch shares the process-wide ref-counted
 * inotify pool and is atomically torn down when a removable volume is unmounted/ejected.
 *
 * Watched directories:
 *  1. Volume roots and top-level user directories (excluding `Android/`) on already-indexed volumes.
 *  2. Any currently open folder registered via [watchActiveFolder] by FileBrowserActivity /
 *     FileBrowserFragment (Standalone, Tabbed, Twin Window).
 */
class IndexDirectoryChangeWatcher(
    private val isStorageIndexed: (storageId: String) -> Boolean,
    private val enumerateIndexedVolumeRoots: () -> List<String>,
    private val onFolderChanged: (folderPath: String) -> Unit
) {
    companion object {
        private const val TAG = "IndexDirWatcher"
        private const val DEBOUNCE_MS = 500L
    }

    /** Opaque handle returned by [watchActiveFolder] and passed to [unwatchActiveFolder]. */
    class ActiveWatchHandle internal constructor(
        internal val dirPath: String,
        internal val listener: FsEventListener
    )

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val debounceJobs = ConcurrentHashMap<String, Job>()

    @Volatile
    private var started = false

    private val staticListener: FsEventListener = { dirPath, childName ->
        handleFsEvent(dirPath, childName)
    }

    fun start() {
        started = true
        refreshWatchedVolumes()
    }

    fun stop() {
        started = false
        SharedFileObserverRegistry.release(staticListener)
        debounceJobs.values.forEach { it.cancel() }
        debounceJobs.clear()
    }

    /**
     * Re-evaluates all currently mounted, already-indexed local volumes and updates static
     * top-level directory watches. Call after a storage completes indexing or a volume mounts.
     */
    fun refreshWatchedVolumes() {
        if (!started) return
        SharedFileObserverRegistry.release(staticListener)

        val volumeRoots = enumerateIndexedVolumeRoots()
        for (rootPath in volumeRoots) {
            val rootDir = File(rootPath)
            if (!rootDir.exists() || !rootDir.canRead()) continue
            SharedFileObserverRegistry.acquire(rootDir, staticListener)

            val children = try {
                rootDir.listFiles()
            } catch (_: Exception) {
                null
            } ?: continue

            for (child in children) {
                if (child.isDirectory && !child.name.equals("Android", ignoreCase = true)) {
                    SharedFileObserverRegistry.acquire(child, staticListener)
                }
            }
        }
        GoRoLog.d(TAG, "Refreshed static index directory watches for ${volumeRoots.size} indexed volume(s)")
    }

    /**
     * Dynamically watches [folderPath] while a File Browser is displaying it, if the folder
     * resides on an already-indexed local storage. Returns a handle to pass to [unwatchActiveFolder].
     */
    fun watchActiveFolder(folderPath: String): ActiveWatchHandle? {
        if (folderPath.isBlank() || folderPath.startsWith("saf://")) return null
        val (storageId, _, _) = IndexingRepository.resolveStorageForPath(folderPath)
        if (!isStorageIndexed(storageId)) return null

        val dir = File(folderPath)
        if (!dir.exists() || !dir.isDirectory || !dir.canRead()) return null

        val listener: FsEventListener = { dirPath, childName ->
            handleFsEvent(dirPath, childName)
        }
        SharedFileObserverRegistry.acquire(dir, listener)
        return ActiveWatchHandle(dir.absolutePath, listener)
    }

    fun unwatchActiveFolder(handle: ActiveWatchHandle?) {
        if (handle == null) return
        SharedFileObserverRegistry.releaseDir(handle.dirPath, handle.listener)
    }

    private fun handleFsEvent(dirPath: String, childName: String?) {
        if (childName != null && childName.endsWith(".ufm_tmp")) return

        val (storageId, _, _) = IndexingRepository.resolveStorageForPath(dirPath)
        if (!isStorageIndexed(storageId)) return

        debounceJobs[dirPath]?.cancel()
        debounceJobs[dirPath] = scope.launch {
            delay(DEBOUNCE_MS)
            debounceJobs.remove(dirPath)
            try {
                onFolderChanged(dirPath)
            } catch (e: Exception) {
                GoRoLog.w(TAG, "Debounced folder sync failed for $dirPath: ${e.message}")
            }
        }
    }
}
