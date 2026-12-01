package za.kilowatch.ultimatefilemanager.indexing

import android.os.Build
import android.os.FileObserver
import za.kilowatch.ultimatefilemanager.util.GoRoLog
import java.io.File

/**
 * Process-wide, ref-counted registry of [FileObserver]s shared by both
 * [za.kilowatch.ultimatefilemanager.indexing.recents.RecentsChangeWatcher] and
 * [IndexDirectoryChangeWatcher].
 *
 * Ref-counting ensures that a directory watched by multiple subscribers (e.g. Recents,
 * top-level index monitoring, and an open File Browser folder) shares a single underlying
 * inotify watch, and [releaseVolume] atomically stops every watch under an unmounting
 * removable volume so the eject pipeline never leaves busy inotify descriptors behind.
 *
 * Listeners receive `(dirPath: String, childName: String?)` on the FileObserver thread.
 * Keep listener bodies non-blocking (debounce/post to a background scope).
 */
internal typealias FsEventListener = (dirPath: String, childName: String?) -> Unit

internal object SharedFileObserverRegistry {

    private const val TAG = "SharedFsObserver"

    private val MASK = FileObserver.CREATE or FileObserver.MODIFY or
            FileObserver.MOVED_TO or FileObserver.MOVED_FROM or FileObserver.DELETE

    private class Entry(val observer: FileObserver) {
        val listeners = mutableListOf<FsEventListener>()
    }

    /** Absolute directory path -> shared observer and its subscribers. */
    private val entries = mutableMapOf<String, Entry>()

    /** Registers [listener] for [dir], creating and starting the observer on first use. */
    @Synchronized
    fun acquire(dir: File, listener: FsEventListener) {
        val key = dir.absolutePath

        entries[key]?.let { entry ->
            if (entry.listeners.none { it === listener }) entry.listeners.add(listener)
            return
        }

        if (!dir.exists() || !dir.canRead()) return

        try {
            val observer = createObserver(dir)
            observer.startWatching()
            entries[key] = Entry(observer).apply { listeners.add(listener) }
        } catch (e: Exception) {
            GoRoLog.w(TAG, "Failed to start FileObserver on $key: ${e.message}")
        }
    }

    /** Removes [listener] from a single [dirPath], stopping the observer if no subscribers remain. */
    @Synchronized
    fun releaseDir(dirPath: String, listener: FsEventListener) {
        val entry = entries[dirPath] ?: return
        entry.listeners.removeAll { it === listener }
        if (entry.listeners.isEmpty()) {
            try { entry.observer.stopWatching() } catch (_: Exception) { }
            entries.remove(dirPath)
        }
    }

    /** Removes [listener] everywhere; stops any observer left with no subscribers. */
    @Synchronized
    fun release(listener: FsEventListener) {
        val it = entries.iterator()
        while (it.hasNext()) {
            val entry = it.next().value
            entry.listeners.removeAll { it === listener }
            if (entry.listeners.isEmpty()) {
                try { entry.observer.stopWatching() } catch (_: Exception) { }
                it.remove()
            }
        }
    }

    /**
     * Force-stops every observer whose directory is [volumePath] itself or lies beneath it,
     * regardless of how many listeners it still has. Returns the number stopped.
     */
    @Synchronized
    fun releaseVolume(volumePath: String): Int {
        val root = volumePath.trimEnd('/')
        if (root.isEmpty()) return 0
        val prefix = "$root/"

        var stopped = 0
        val it = entries.iterator()
        while (it.hasNext()) {
            val entry = it.next()
            val key = entry.key
            if (key == root || key.startsWith(prefix)) {
                try { entry.value.observer.stopWatching() } catch (_: Exception) { }
                it.remove()
                stopped++
            }
        }
        return stopped
    }

    /** Absolute paths of every directory still registered at or beneath [volumePath]. */
    @Synchronized
    fun activeUnder(volumePath: String): List<String> {
        val root = volumePath.trimEnd('/')
        if (root.isEmpty()) return emptyList()
        val prefix = "$root/"
        return entries.keys.filter { it == root || it.startsWith(prefix) }
    }

    private fun createObserver(dir: File): FileObserver {
        val dirPath = dir.absolutePath
        val onFsEvent: (String?) -> Unit = { childName ->
            dispatch(dirPath, childName)
        }
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            object : FileObserver(dir, MASK) {
                override fun onEvent(event: Int, path: String?) = onFsEvent(path)
            }
        } else {
            @Suppress("DEPRECATION")
            object : FileObserver(dirPath, MASK) {
                override fun onEvent(event: Int, path: String?) = onFsEvent(path)
            }
        }
    }

    @Synchronized
    private fun dispatch(dirPath: String, childName: String?) {
        entries[dirPath]?.listeners?.toList()?.forEach { listener ->
            try {
                listener(dirPath, childName)
            } catch (e: Exception) {
                GoRoLog.w(TAG, "FileObserver listener failed for $dirPath: ${e.message}")
            }
        }
    }
}
