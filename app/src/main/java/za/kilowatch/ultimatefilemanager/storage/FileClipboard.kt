package za.kilowatch.ultimatefilemanager.storage

import java.io.File
import za.kilowatch.ultimatefilemanager.network.NetworkFile

/**
 * Singleton clipboard for file copy/move/extract operations.
 * Supports multiple clipboard slots with independent operations and mixed local + remote items.
 */
object FileClipboard {
    const val MAX_SLOTS = 10

    enum class Operation { COPY, MOVE, EXTRACT }

    sealed class ClipItem {
        abstract val name: String
        abstract val isDirectory: Boolean
        abstract val operation: Operation
        abstract val uniqueKey: String

        data class Local(
            val file: File,
            override val operation: Operation
        ) : ClipItem() {
            override val name: String get() = file.name
            override val isDirectory: Boolean get() = file.isDirectory
            override val uniqueKey: String get() = "local:${file.absolutePath}"
        }

        data class Remote(
            val file: NetworkFile,
            override val operation: Operation,
            val sourceShareId: String,
            val sourceRemotePath: String = ""
        ) : ClipItem() {
            override val name: String get() = file.name
            override val isDirectory: Boolean get() = file.isDirectory
            override val uniqueKey: String get() = "remote:$sourceShareId:${file.path}"
        }
    }

    data class Snapshot(val slots: List<Slot>)

    private val nextSlotIdGen = java.util.concurrent.atomic.AtomicLong(System.currentTimeMillis())

    private fun nextSlotId(): Long = nextSlotIdGen.incrementAndGet()

    data class Entry(val file: File, val operation: Operation)

    data class Slot(
        val id: Long,
        var label: String,
        val items: MutableList<ClipItem>
    ) {
        val localFiles: List<File> get() = items.filterIsInstance<ClipItem.Local>().map { it.file }
        val remoteEntries: List<ClipItem.Remote> get() = items.filterIsInstance<ClipItem.Remote>()
        val totalCount: Int get() = items.size
        val hasLocal: Boolean get() = items.any { it is ClipItem.Local }
        val hasRemote: Boolean get() = items.any { it is ClipItem.Remote }
        val isExtract: Boolean get() = items.any { it.operation == Operation.EXTRACT }
    }

    private val lock = Any()
    private val _slots: MutableList<Slot> = mutableListOf()
    val slots: List<Slot>
        get() = synchronized(lock) { _slots.map { Slot(it.id, it.label, it.items.toMutableList()) } }

    /** Listener notified whenever items or slots in FileClipboard change. */
    fun interface ClipboardChangeListener {
        fun onClipboardChanged()
    }

    private val listeners = java.util.concurrent.CopyOnWriteArrayList<ClipboardChangeListener>()

    fun addListener(listener: ClipboardChangeListener) {
        if (!listeners.contains(listener)) {
            listeners.add(listener)
        }
    }

    fun removeListener(listener: ClipboardChangeListener) {
        listeners.remove(listener)
    }

    /** Fast in-memory cache of local file paths -> operation */
    private val localClipMap = java.util.concurrent.ConcurrentHashMap<String, Operation>()
    /** Fast in-memory cache of "$shareId:$remotePath" -> operation */
    private val remoteClipMap = java.util.concurrent.ConcurrentHashMap<String, Operation>()

    private fun rebuildIndexAndNotify() {
        val newLocal = HashMap<String, Operation>()
        val newRemote = HashMap<String, Operation>()
        synchronized(lock) {
            for (slot in _slots) {
                for (item in slot.items) {
                    when (item) {
                        is ClipItem.Local -> newLocal[item.file.absolutePath] = item.operation
                        is ClipItem.Remote -> newRemote["${item.sourceShareId}:${item.file.path}"] = item.operation
                    }
                }
            }
        }
        localClipMap.clear()
        localClipMap.putAll(newLocal)
        remoteClipMap.clear()
        remoteClipMap.putAll(newRemote)
        val dispatched = try {
            val mainLooper = android.os.Looper.getMainLooper()
            if (mainLooper == null || android.os.Looper.myLooper() == mainLooper) {
                listeners.forEach { it.onClipboardChanged() }
            } else {
                android.os.Handler(mainLooper).post {
                    listeners.forEach { it.onClipboardChanged() }
                }
            }
            true
        } catch (_: Throwable) {
            false
        }
        if (!dispatched) {
            listeners.forEach { it.onClipboardChanged() }
        }
    }

    /** Returns the staged operation (COPY / MOVE / EXTRACT) if [file] is in clipboard, or null. */
    fun getLocalOperation(file: File): Operation? = localClipMap[file.absolutePath]

    /** Returns the staged operation if network file is in clipboard, or null. */
    fun getRemoteOperation(shareId: String, path: String): Operation? = remoteClipMap["$shareId:$path"]

    /**
     * Checks if any staged clipboard item originated from [path] (or [shareId] if remote).
     * Used by tab pills and breadcrumbs to display indicator badges.
     */
    fun hasItemsFromPath(path: String, shareId: String? = null): Operation? {
        if (path.isEmpty()) return null
        if (shareId != null) {
            val prefix = if (path.endsWith("/")) path else "$path/"
            for (slot in _slots) {
                for (item in slot.items) {
                    if (item is ClipItem.Remote && item.sourceShareId == shareId) {
                        val itemPath = item.file.path
                        if (itemPath == path || itemPath.startsWith(prefix) || item.sourceRemotePath == path) {
                            return item.operation
                        }
                    }
                }
            }
        } else {
            val cleanPath = if (path.endsWith(File.separator)) path else path + File.separator
            for (slot in _slots) {
                for (item in slot.items) {
                    if (item is ClipItem.Local) {
                        val itemPath = item.file.absolutePath
                        if (itemPath == path || itemPath.startsWith(cleanPath) || item.file.parent == path) {
                            return item.operation
                        }
                    }
                }
            }
        }
        return null
    }

    /** Temporary directory for staged extraction files awaiting folder selection. */
    var activeTempExtractDir: File? = null
        private set

    // Backwards-compatibility aliases
    val entries: List<Entry> get() = _slots.flatMap { slot ->
        slot.items.filterIsInstance<ClipItem.Local>().map { Entry(it.file, it.operation) }
    }
    val files: List<File> get() = _slots.flatMap { it.localFiles }
    val operation: Operation get() = _slots.firstOrNull()?.items?.firstOrNull()?.operation ?: Operation.COPY

    /** Returns true if slot limit reached (10 slots) */
    val isFull: Boolean get() = synchronized(lock) { _slots.size >= MAX_SLOTS }

    /** Returns the most recently active slot */
    fun getRecentSlot(): Slot? = synchronized(lock) { _slots.lastOrNull() }

    private fun willHaveCapacityAfterRemovingLocked(keys: Set<String>): Boolean {
        if (_slots.size < MAX_SLOTS) return true
        // If removing [keys] empties at least one existing slot, capacity will be freed.
        return _slots.any { slot -> slot.items.all { it.uniqueKey in keys } }
    }

    private fun removeKeysAcrossSlotsLocked(keys: Set<String>) {
        if (keys.isEmpty()) return
        for (slot in _slots.toList()) {
            slot.items.removeAll { it.uniqueKey in keys }
            if (slot.items.isEmpty()) {
                _slots.remove(slot)
            }
        }
    }

    /**
     * Push a new slot for local files. Returns false if already at MAX_SLOTS.
     */
    fun pushLocalSlot(selectedFiles: List<File>, op: Operation, sourceDir: String = ""): Boolean {
        val deduped = selectedFiles.distinctBy { it.absolutePath }
        if (deduped.isEmpty()) return false
        val newKeys = deduped.map { "local:${it.absolutePath}" }.toSet()
        synchronized(lock) {
            if (!willHaveCapacityAfterRemovingLocked(newKeys)) return false
            removeKeysAcrossSlotsLocked(newKeys)
            if (op != Operation.EXTRACT) {
                clearTempDir()
            }
            val folderName = if (sourceDir.isNotEmpty()) {
                File(sourceDir).name.ifEmpty { sourceDir }
            } else {
                deduped.firstOrNull()?.parentFile?.name ?: "Files"
            }
            val opLabel = when (op) {
                Operation.COPY -> "COPY"
                Operation.MOVE -> "CUT"
                Operation.EXTRACT -> "EXTRACT"
            }
            val label = "$folderName · $opLabel"
            val items = deduped.map<File, ClipItem> { ClipItem.Local(it, op) }.toMutableList()
            val slot = Slot(nextSlotId(), label, items)
            _slots.add(slot)
        }
        rebuildIndexAndNotify()
        return true
    }

    /**
     * Push a new slot for network files. Returns false if already at MAX_SLOTS.
     */
    fun pushRemoteSlot(
        items: List<NetworkFile>,
        op: Operation,
        shareId: String,
        sourceRemotePath: String = "",
        customLabel: String = ""
    ): Boolean {
        val deduped = items.distinctBy { it.path }
        if (deduped.isEmpty()) return false
        val newKeys = deduped.map { "remote:$shareId:${it.path}" }.toSet()
        synchronized(lock) {
            if (!willHaveCapacityAfterRemovingLocked(newKeys)) return false
            removeKeysAcrossSlotsLocked(newKeys)
            val folderName = when {
                customLabel.isNotEmpty() -> customLabel
                sourceRemotePath.isNotEmpty() -> sourceRemotePath.trimEnd('/').substringAfterLast('/').ifEmpty { "Network" }
                else -> deduped.firstOrNull()?.name ?: "Network"
            }
            val opLabel = when (op) {
                Operation.COPY -> "COPY"
                Operation.MOVE -> "CUT"
                Operation.EXTRACT -> "EXTRACT"
            }
            val label = "$folderName · $opLabel"
            val clipItems = deduped.map<NetworkFile, ClipItem> { ClipItem.Remote(it, op, shareId, sourceRemotePath) }.toMutableList()
            val slot = Slot(nextSlotId(), label, clipItems)
            _slots.add(slot)
        }
        rebuildIndexAndNotify()
        return true
    }

    /**
     * Appends local files to an existing slot, deduplicating across all slots by uniqueKey.
     */
    fun addLocalToSlot(slotId: Long, selectedFiles: List<File>, op: Operation) {
        val deduped = selectedFiles.distinctBy { it.absolutePath }
        if (deduped.isEmpty()) return
        val newKeys = deduped.map { "local:${it.absolutePath}" }.toSet()
        var pushedInstead = false
        synchronized(lock) {
            for (other in _slots.toList()) {
                if (other.id != slotId) {
                    other.items.removeAll { it.uniqueKey in newKeys }
                    if (other.items.isEmpty()) _slots.remove(other)
                }
            }
            val slot = _slots.find { it.id == slotId }
            if (slot == null) {
                pushedInstead = true
            } else {
                slot.items.removeAll { it.uniqueKey in newKeys }
                deduped.forEach { slot.items.add(ClipItem.Local(it, op)) }
                if (slot.hasLocal && slot.hasRemote) {
                    slot.label = "Combined (${slot.totalCount} items)"
                }
            }
        }
        if (pushedInstead) {
            pushLocalSlot(deduped, op)
            return
        }
        rebuildIndexAndNotify()
    }

    /**
     * Appends remote files to an existing slot, deduplicating across all slots by uniqueKey.
     */
    fun addRemoteToSlot(
        slotId: Long,
        selectedFiles: List<NetworkFile>,
        op: Operation,
        shareId: String,
        sourceRemotePath: String = ""
    ) {
        val deduped = selectedFiles.distinctBy { it.path }
        if (deduped.isEmpty()) return
        val newKeys = deduped.map { "remote:$shareId:${it.path}" }.toSet()
        var pushedInstead = false
        synchronized(lock) {
            for (other in _slots.toList()) {
                if (other.id != slotId) {
                    other.items.removeAll { it.uniqueKey in newKeys }
                    if (other.items.isEmpty()) _slots.remove(other)
                }
            }
            val slot = _slots.find { it.id == slotId }
            if (slot == null) {
                pushedInstead = true
            } else {
                slot.items.removeAll { it.uniqueKey in newKeys }
                deduped.forEach { slot.items.add(ClipItem.Remote(it, op, shareId, sourceRemotePath)) }
                if (slot.hasLocal && slot.hasRemote) {
                    slot.label = "Combined (${slot.totalCount} items)"
                }
            }
        }
        if (pushedInstead) {
            pushRemoteSlot(deduped, op, shareId, sourceRemotePath)
            return
        }
        rebuildIndexAndNotify()
    }

    /**
     * Removes a specific slot by id.
     */
    fun removeSlot(slotId: Long) {
        synchronized(lock) {
            _slots.removeAll { it.id == slotId }
            if (_slots.isEmpty()) {
                clearTempDir()
            }
        }
        rebuildIndexAndNotify()
    }

    /**
     * Removes a specific item from a slot.
     */
    fun removeItem(slotId: Long, item: ClipItem) {
        synchronized(lock) {
            val slot = _slots.find { it.id == slotId } ?: return
            slot.items.remove(item)
            if (slot.items.isEmpty()) {
                _slots.removeAll { it.id == slotId }
                if (_slots.isEmpty()) clearTempDir()
            }
        }
        rebuildIndexAndNotify()
    }

    /** Legacy single-slot set - clears and pushes 1 local slot */
    fun set(selectedFiles: List<File>, op: Operation) {
        clear()
        pushLocalSlot(selectedFiles, op)
    }

    /** Legacy add - adds to most recent slot or pushes new */
    fun add(selectedFiles: List<File>, op: Operation) {
        val recent = getRecentSlot()
        if (recent != null) {
            addLocalToSlot(recent.id, selectedFiles, op)
        } else {
            pushLocalSlot(selectedFiles, op)
        }
    }

    /** Sets clipboard for archive extraction */
    fun setExtract(extractedFiles: List<File>, tempDir: File) {
        synchronized(lock) {
            _slots.clear()
            clearTempDir()
            activeTempExtractDir = tempDir
            val items = extractedFiles.map<File, ClipItem> { ClipItem.Local(it, Operation.EXTRACT) }.toMutableList()
            val slot = Slot(nextSlotId(), "Extract (${extractedFiles.size} items)", items)
            _slots.add(slot)
        }
        rebuildIndexAndNotify()
    }

    fun clearTempDir() {
        activeTempExtractDir?.let { dir ->
            try {
                if (dir.exists()) dir.deleteRecursively()
            } catch (_: Exception) {}
        }
        activeTempExtractDir = null
    }

    fun remove(file: File) {
        for (slot in _slots.toList()) {
            slot.items.removeAll { it is ClipItem.Local && it.file.absolutePath == file.absolutePath }
            if (slot.items.isEmpty()) {
                _slots.remove(slot)
            }
        }
        if (_slots.isEmpty()) {
            clearTempDir()
        }
        rebuildIndexAndNotify()
    }

    fun removeNetwork(file: NetworkFile) {
        for (slot in _slots.toList()) {
            slot.items.removeAll { it is ClipItem.Remote && it.file.path == file.path }
            if (slot.items.isEmpty()) {
                _slots.remove(slot)
            }
        }
        if (_slots.isEmpty()) {
            clearTempDir()
        }
        rebuildIndexAndNotify()
    }

    fun snapshot(): Snapshot = synchronized(lock) {
        Snapshot(_slots.map { Slot(it.id, it.label, it.items.toMutableList()) })
    }

    fun restoreSnapshot(snapshot: Snapshot) {
        synchronized(lock) {
            _slots.clear()
            snapshot.slots.forEach { slot ->
                _slots.add(Slot(slot.id, slot.label, slot.items.toMutableList()))
            }
        }
        rebuildIndexAndNotify()
    }

    fun removeByLocalFiles(files: List<File>): Boolean {
        val keys = files.map { "local:${it.absolutePath}" }.toSet()
        val changed = synchronized(lock) {
            val before = _slots.sumOf { it.items.size }
            removeKeysAcrossSlotsLocked(keys)
            if (_slots.isEmpty()) clearTempDir()
            _slots.sumOf { it.items.size } != before
        }
        if (changed) rebuildIndexAndNotify()
        return changed
    }

    fun removeByRemoteFiles(shareId: String, paths: List<String>): Boolean {
        val keys = paths.map { "remote:$shareId:$it" }.toSet()
        val changed = synchronized(lock) {
            val before = _slots.sumOf { it.items.size }
            removeKeysAcrossSlotsLocked(keys)
            if (_slots.isEmpty()) clearTempDir()
            _slots.sumOf { it.items.size } != before
        }
        if (changed) rebuildIndexAndNotify()
        return changed
    }

    fun hasRemoteItems(): Boolean = synchronized(lock) { _slots.any { it.hasRemote } }

    val remoteEntries: List<ClipItem.Remote>
        get() = synchronized(lock) { _slots.flatMap { it.remoteEntries } }

    fun hasItems(): Boolean = synchronized(lock) { _slots.any { it.items.isNotEmpty() } }

    fun totalItemCount(): Int = synchronized(lock) { _slots.sumOf { it.items.size } }

    fun clear() {
        synchronized(lock) {
            _slots.clear()
            clearTempDir()
        }
        rebuildIndexAndNotify()
    }
}
