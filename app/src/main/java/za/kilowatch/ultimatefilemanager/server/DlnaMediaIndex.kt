package za.kilowatch.ultimatefilemanager.server

import android.content.Context
import kotlinx.coroutines.CoroutineName
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.locks.ReentrantReadWriteLock
import kotlin.concurrent.read
import kotlin.concurrent.write
import kotlin.coroutines.coroutineContext

/**
 * Media file indexer for the DLNA Media Server.
 *
 * Scans configured shared folders via [UfmFileSystemBridge] and builds an
 * in-memory catalog of containers (directories) and media items keyed by
 * parent ID.  All public read methods are guarded by a [ReentrantReadWriteLock]
 * so the background scan can safely update the index while browse queries
 * arrive concurrently.
 *
 * ## Virtual container hierarchy
 *
 * ```
 * Root ("0")
 *  +-- Videos   ("videos")   — flat collection of all video files
 *  +-- Audio    ("audio")    — flat collection of all audio files
 *  +-- Images   ("images")   — flat collection of all image files
 *  +-- Browse Folders ("browse") — directory tree mirroring the shared folders
 * ```
 */
object DlnaMediaIndex {

    private const val TAG = "DlnaMediaIndex"

    /** Number of children returned per browse page. */
    private const val PAGE_SIZE = 200

    /** Maximum directory recursion depth (guard against symlink loops). */
    private const val MAX_RECURSION_DEPTH = 20

    /** Hard limit on the total number of indexed items (prevent OOM). */
    private const val MAX_TOTAL_ITEMS = 50_000

    // -----------------------------------------------------------------
    // Virtual container IDs
    // -----------------------------------------------------------------
    private const val ROOT_ID             = "0"
    private const val VIRTUAL_VIDEOS_ID   = "videos"
    private const val VIRTUAL_AUDIO_ID    = "audio"
    private const val VIRTUAL_IMAGES_ID   = "images"
    private const val VIRTUAL_BROWSE_ID   = "browse"

    /** IDs that are never removed during [rescan]. */
    private val VIRTUAL_IDS = setOf(
        ROOT_ID, VIRTUAL_VIDEOS_ID, VIRTUAL_AUDIO_ID,
        VIRTUAL_IMAGES_ID, VIRTUAL_BROWSE_ID
    )

    // -----------------------------------------------------------------
    // In-memory catalog
    // -----------------------------------------------------------------

    /** id -> container [MediaItem] (virtual containers + real directories). */
    private val containers = ConcurrentHashMap<String, MediaItem>()

    /** parentId -> ordered list of child [MediaItem]s. */
    private val items = ConcurrentHashMap<String, MutableList<MediaItem>>()

    /**
     * id -> [MediaItem] lookup index for O(1) retrieval in [getItem].
     * Every item written to [containers] or [items] is also indexed here.
     */
    private val itemIndex = ConcurrentHashMap<String, MediaItem>()

    /** Read/write lock for thread-safe index access. */
    private val lock = ReentrantReadWriteLock()

    // -----------------------------------------------------------------
    // Scan state
    // -----------------------------------------------------------------

    @Volatile
    private var appContext: Context? = null
    @Volatile
    private var sharedFolders: List<DlnaServerPrefs.SharedFolder> = emptyList()
    @Volatile
    private var scanJob: Job? = null
    private val scanScope = CoroutineScope(SupervisorJob() + Dispatchers.IO + CoroutineName("DlnaScan"))
    private val scanGeneration = AtomicLong(0L)

    /**
     * Latch counted down when the current scan completes.
     * External consumers (e.g. the ContentDirectory SOAP handler) can wait
     * on this latch to defer browse requests until the index is ready.
     */
    @Volatile
    private var scanLatch: CountDownLatch? = null

    data class ScanState(
        val isScanning: Boolean = false,
        val indexedMediaCount: Int = 0,
        val folderCount: Int = 0
    )

    /** Observable snapshot of the latest scan progress and item count. */
    @Volatile
    var scanState: ScanState = ScanState()
        private set

    /** Optional callback notified whenever [scanState] changes. */
    @Volatile
    var onScanStateChanged: ((ScanState) -> Unit)? = null

    /** Monotonically increasing ContentDirectory SystemUpdateID. */
    private val updateIdCounter = AtomicInteger(1)

    val systemUpdateId: Int
        get() = updateIdCounter.get()

    /** Monotonically increasing ID counter. */
    private val nextItemId = AtomicLong(1L)

    private fun publishScanState(scanning: Boolean, mediaCount: Int, folderCount: Int) {
        val state = ScanState(
            isScanning = scanning,
            indexedMediaCount = mediaCount,
            folderCount = folderCount
        )
        scanState = state
        try {
            onScanStateChanged?.invoke(state)
        } catch (e: Exception) {
            DlnaLog.w(TAG, "Error notifying scan state listener", e)
        }
    }

    // -----------------------------------------------------------------
    // MIME type mapping (extension -> MIME)
    // -----------------------------------------------------------------

    private val extensionMimeMap: Map<String, String> = mapOf(
        // Video
        "mp4"  to "video/mp4",
        "mkv"  to "video/x-matroska",
        "avi"  to "video/x-msvideo",
        "mov"  to "video/quicktime",
        "wmv"  to "video/x-ms-wmv",
        "flv"  to "video/x-flv",
        "webm" to "video/webm",
        "m4v"  to "video/mp4",
        "3gp"  to "video/3gpp",
        "ts"   to "video/mp2t",
        "mpg"  to "video/mpeg",
        "mpeg" to "video/mpeg",
        // Audio
        "mp3"  to "audio/mpeg",
        "flac" to "audio/flac",
        "wav"  to "audio/x-wav",
        "ogg"  to "audio/ogg",
        "m4a"  to "audio/mp4",
        "aac"  to "audio/aac",
        "wma"  to "audio/x-ms-wma",
        "opus" to "audio/opus",
        // Images
        "jpg"  to "image/jpeg",
        "jpeg" to "image/jpeg",
        "png"  to "image/png",
        "gif"  to "image/gif",
        "bmp"  to "image/bmp",
        "webp" to "image/webp",
        "heic" to "image/heic",
        "svg"  to "image/svg+xml",
        // Adobe DNG & Camera RAW
        "dng"  to "image/x-adobe-dng",
        "cr2"  to "image/x-canon-cr2",
        "cr3"  to "image/x-canon-cr3",
        "crw"  to "image/x-canon-crw",
        "nef"  to "image/x-nikon-nef",
        "nrw"  to "image/x-nikon-nrw",
        "arw"  to "image/x-sony-arw",
        "srf"  to "image/x-sony-srf",
        "sr2"  to "image/x-sony-sr2",
        "orf"  to "image/x-olympus-orf",
        "rw2"  to "image/x-panasonic-rw2",
        "raf"  to "image/x-fuji-raf",
        "pef"  to "image/x-pentax-pef",
        "ptx"  to "image/x-raw",
        "srw"  to "image/x-samsung-srw",
        "x3f"  to "image/x-sigma-x3f",
        "erf"  to "image/x-epson-erf",
        "kdc"  to "image/x-kodak-kdc",
        "dcr"  to "image/x-kodak-dcr",
        "k25"  to "image/x-kodak-k25",
        "mrw"  to "image/x-minolta-mrw",
        "mos"  to "image/x-raw",
        "mef"  to "image/x-raw",
        "3fr"  to "image/x-hasselblad-3fr",
        "rwl"  to "image/x-raw",
        "iiq"  to "image/x-raw",
        "raw"  to "image/x-raw"
    )

    // =================================================================
    // Initialization
    // =================================================================

    /**
     * Store the application context and shared folder list, then build the
     * five virtual containers (Root, Videos, Audio, Images, Browse Folders).
     *
     * Safe to call multiple times — the index is fully rebuilt every time.
     */
    fun initialize(context: Context, folders: List<DlnaServerPrefs.SharedFolder>) {
        appContext = context.applicationContext
        sharedFolders = folders
        buildVirtualContainers()
    }

    /**
     * Create the five virtual containers and wire them under root.
     * Called from [initialize] and also used during [rescan] to reset.
     */
    private fun buildVirtualContainers() {
        lock.write {
            containers.clear()
            items.clear()
            itemIndex.clear()
            nextItemId.set(1L)

            val root = MediaItem(
                id = ROOT_ID,
                parentId = "-1",
                title = "Root",
                uri = "",
                mimeType = "",
                size = 0,
                upnpClass = "object.container.storageFolder",
                isContainer = true
            )
            containers[ROOT_ID] = root
            itemIndex[ROOT_ID] = root

            val videos = MediaItem(
                id = VIRTUAL_VIDEOS_ID,
                parentId = ROOT_ID,
                title = "Videos",
                uri = "",
                mimeType = "",
                size = 0,
                upnpClass = "object.container.storageFolder",
                isContainer = true
            )
            containers[VIRTUAL_VIDEOS_ID] = videos
            itemIndex[VIRTUAL_VIDEOS_ID] = videos

            val audio = MediaItem(
                id = VIRTUAL_AUDIO_ID,
                parentId = ROOT_ID,
                title = "Audio",
                uri = "",
                mimeType = "",
                size = 0,
                upnpClass = "object.container.storageFolder",
                isContainer = true
            )
            containers[VIRTUAL_AUDIO_ID] = audio
            itemIndex[VIRTUAL_AUDIO_ID] = audio

            val images = MediaItem(
                id = VIRTUAL_IMAGES_ID,
                parentId = ROOT_ID,
                title = "Images",
                uri = "",
                mimeType = "",
                size = 0,
                upnpClass = "object.container.storageFolder",
                isContainer = true
            )
            containers[VIRTUAL_IMAGES_ID] = images
            itemIndex[VIRTUAL_IMAGES_ID] = images

            val browse = MediaItem(
                id = VIRTUAL_BROWSE_ID,
                parentId = ROOT_ID,
                title = "Browse Folders",
                uri = "",
                mimeType = "",
                size = 0,
                upnpClass = "object.container.storageFolder",
                isContainer = true
            )
            containers[VIRTUAL_BROWSE_ID] = browse
            itemIndex[VIRTUAL_BROWSE_ID] = browse

            items[ROOT_ID] = mutableListOf(videos, audio, images, browse)
            items[VIRTUAL_VIDEOS_ID] = mutableListOf()
            items[VIRTUAL_AUDIO_ID] = mutableListOf()
            items[VIRTUAL_IMAGES_ID] = mutableListOf()
            items[VIRTUAL_BROWSE_ID] = mutableListOf()
        }
    }

    // =================================================================
    // Background scan
    // =================================================================

    /**
     * Clear the existing index (preserving virtual containers) and launch a
     * coroutine on [Dispatchers.IO] that walks each shared folder via
     * [UfmFileSystemBridge.listFiles].
     *
     * ## Guardrails
     *  - Hidden files (names starting with `.`) are skipped.
     *  - Recursion depth is capped at [MAX_RECURSION_DEPTH].
     *  - Total indexed items is capped at [MAX_TOTAL_ITEMS].
     *
     * When the scan finishes the [scanLatch] is counted down so any pending
     * browse requests can proceed.
     */
    /**
     * If a background scan is currently running, wait up to [timeoutMs] ms
     * for it to complete so newly connected TVs do not receive an empty list.
     */
    fun awaitScanIfRunning(timeoutMs: Long = 5_000L) {
        val latch = scanLatch ?: return
        try {
            latch.await(timeoutMs, TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }

    fun rescan() {
        val ctx = appContext ?: run {
            DlnaLog.w(TAG, "rescan() called before initialize() — ignoring")
            return
        }
        val folders = sharedFolders
        val gen = scanGeneration.incrementAndGet()

        // Cancel any running scan; generation token ensures stale scan writes no-op
        scanJob?.cancel()
        scanJob = null

        if (folders.isEmpty()) {
            DlnaLog.d(TAG, "rescan() called with no shared folders — clearing index")
            lock.write {
                if (scanGeneration.get() == gen) {
                    clearNonVirtualLocked()
                }
            }
            scanLatch?.countDown()
            scanLatch = null
            updateIdCounter.incrementAndGet()
            publishScanState(scanning = false, mediaCount = 0, folderCount = 0)
            return
        }

        val latch = CountDownLatch(1)
        scanLatch = latch
        publishScanState(scanning = true, mediaCount = 0, folderCount = folders.size)

        scanJob = scanScope.launch {
            DlnaLog.d(TAG, "Rescan #$gen starting for ${folders.size} shared folder(s)")
            var totalItems = 0L
            val uniqueMediaCounter = AtomicInteger(0)

            try {
                lock.write {
                    if (scanGeneration.get() == gen) {
                        clearNonVirtualLocked()
                    }
                }

                for (folder in folders) {
                    if (scanGeneration.get() != gen || !coroutineContext.isActive) break
                    if (totalItems >= MAX_TOTAL_ITEMS) break

                    val normalizedUri = normalizeFolderUri(folder.uri)
                    val folderId = generateId()
                    val folderContainer = MediaItem(
                        id = folderId,
                        parentId = VIRTUAL_BROWSE_ID,
                        title = folder.label,
                        uri = normalizedUri,
                        mimeType = "",
                        size = 0,
                        upnpClass = "object.container.storageFolder",
                        isContainer = true
                    )
                    lock.write {
                        if (scanGeneration.get() == gen) {
                            containers[folderId] = folderContainer
                            itemIndex[folderId] = folderContainer
                            items.getOrPut(VIRTUAL_BROWSE_ID) { mutableListOf() }.add(folderContainer)
                            items[folderId] = mutableListOf()
                        }
                    }
                    totalItems++

                    val scanned = scanDirectory(
                        ctx = ctx,
                        dirUri = normalizedUri,
                        parentId = folderId,
                        depth = 0,
                        runningTotal = totalItems,
                        uniqueMediaCounter = uniqueMediaCounter,
                        generation = gen
                    )
                    totalItems += scanned
                }

                if (scanGeneration.get() == gen) {
                    DlnaLog.d(TAG, "Rescan #$gen completed — ${uniqueMediaCounter.get()} media files ($totalItems total entries) indexed")
                }
            } catch (e: Exception) {
                DlnaLog.w(TAG, "Rescan #$gen interrupted or failed", e)
            } finally {
                latch.countDown()
                if (scanGeneration.get() == gen) {
                    updateIdCounter.incrementAndGet()
                    if (scanLatch === latch) scanLatch = null
                    publishScanState(
                        scanning = false,
                        mediaCount = uniqueMediaCounter.get(),
                        folderCount = folders.size
                    )
                }
            }
        }
    }

    private fun clearNonVirtualLocked() {
        items[VIRTUAL_VIDEOS_ID]?.clear()
        items[VIRTUAL_AUDIO_ID]?.clear()
        items[VIRTUAL_IMAGES_ID]?.clear()
        items[VIRTUAL_BROWSE_ID]?.clear()

        containers.keys.filter { it !in VIRTUAL_IDS }.forEach { containers.remove(it) }
        items.keys.filter { it !in VIRTUAL_IDS }.forEach { items.remove(it) }
        itemIndex.keys.filter { it !in VIRTUAL_IDS }.forEach { itemIndex.remove(it) }

        nextItemId.set(100L)
    }

    private fun normalizeFolderUri(uri: String): String {
        val trimmed = uri.trim()
        return if (trimmed.startsWith("/")) "file://$trimmed" else trimmed
    }

    private suspend fun scanDirectory(
        ctx: Context,
        dirUri: String,
        parentId: String,
        depth: Int,
        runningTotal: Long,
        uniqueMediaCounter: AtomicInteger,
        generation: Long
    ): Long {
        if (scanGeneration.get() != generation || !coroutineContext.isActive) return 0L
        if (depth > MAX_RECURSION_DEPTH) {
            DlnaLog.w(TAG, "Max recursion depth ($MAX_RECURSION_DEPTH) reached at $dirUri")
            return 0L
        }
        if (runningTotal >= MAX_TOTAL_ITEMS) return 0L

        var added = 0L
        var localTotal = runningTotal

        try {
            val files = UfmFileSystemBridge.listFiles(ctx, dirUri)

            for (file in files) {
                if (scanGeneration.get() != generation || !coroutineContext.isActive) break
                if (localTotal >= MAX_TOTAL_ITEMS) break

                val name = file.name

                // Skip hidden files / directories
                if (name.startsWith('.')) continue

                if (file.isDirectory) {
                    // ── Directory → container item ───────────────────────────
                    val dirId = generateId()
                    val childUri = buildChildUri(dirUri, name)

                    val containerItem = MediaItem(
                        id = dirId,
                        parentId = parentId,
                        title = name,
                        uri = childUri,
                        mimeType = "",
                        size = 0,
                        upnpClass = "object.container.storageFolder",
                        isContainer = true
                    )

                    var wrote = false
                    lock.write {
                        if (scanGeneration.get() == generation) {
                            containers[dirId] = containerItem
                            itemIndex[dirId] = containerItem
                            items.getOrPut(parentId) { mutableListOf() }.add(containerItem)
                            items[dirId] = mutableListOf()
                            wrote = true
                        }
                    }
                    if (!wrote) break
                    localTotal++
                    added++

                    val subAdded = scanDirectory(ctx, childUri, dirId, depth + 1, localTotal, uniqueMediaCounter, generation)
                    localTotal += subAdded
                    added += subAdded

                } else {
                    // ── File → media item ────────────────────────────────────
                    val mime = getMimeType(name)
                    if (mime.isEmpty()) continue // unknown / unsupported type

                    val childUri = buildChildUri(dirUri, name)

                    val mediaItem = MediaItem(
                        id = generateId(),
                        parentId = parentId,
                        title = name,
                        uri = childUri,
                        mimeType = mime,
                        size = file.size,
                        upnpClass = getUpnpClass(mime, isContainer = false),
                        isContainer = false
                    )

                    var wrote = false
                    lock.write {
                        if (scanGeneration.get() == generation) {
                            itemIndex[mediaItem.id] = mediaItem
                            items.getOrPut(parentId) { mutableListOf() }.add(mediaItem)
                            wrote = true
                        }
                    }
                    if (!wrote) break
                    uniqueMediaCounter.incrementAndGet()
                    localTotal++
                    added++

                    // Duplicate into the appropriate virtual category container
                    val categoryId = categoryForMime(mime)
                    if (categoryId != null) {
                        val catItem = mediaItem.copy(
                            id = generateId(),
                            parentId = categoryId
                        )
                        lock.write {
                            if (scanGeneration.get() == generation) {
                                itemIndex[catItem.id] = catItem
                                items.getOrPut(categoryId) { mutableListOf() }.add(catItem)
                            }
                        }
                        localTotal++
                        added++
                    }
                }
            }
        } catch (e: Exception) {
            DlnaLog.w(TAG, "Error scanning directory: $dirUri", e)
        }

        return added
    }

    // =================================================================
    // Query methods – all guarded by the read lock
    // =================================================================

    fun getChildren(parentId: String, startIndex: Int = 0, count: Int = PAGE_SIZE): List<MediaItem> {
        lock.read {
            val children = items[parentId] ?: return emptyList()
            return children.drop(startIndex).take(count).map { enrichChildCountLocked(it) }
        }
    }

    fun getItem(id: String): MediaItem? {
        lock.read {
            val item = itemIndex[id] ?: return null
            return enrichChildCountLocked(item)
        }
    }

    fun getTotalMatches(parentId: String): Int {
        lock.read {
            return items[parentId]?.size ?: 0
        }
    }

    /**
     * Search indexed items under [containerId] matching [searchCriteria].
     *
     * Supports UPnP ContentDirectory:1 boolean expressions (`and`, `or`, parentheses):
     * - `*` or empty → all media items
     * - `upnp:class derivedfrom "..."` (with dot-boundary matching) / `upnp:class = "..."`
     * - `dc:title contains "..."` / `dc:title = "..."`
     */
    fun search(
        containerId: String,
        searchCriteria: String,
        startIndex: Int = 0,
        count: Int = PAGE_SIZE
    ): Pair<List<MediaItem>, Int> {
        val predicate = parseSearchPredicate(searchCriteria) ?: return Pair(emptyList(), 0)
        val trimmed = searchCriteria.trim()
        val includeContainers = trimmed.contains("object.container", ignoreCase = true)

        lock.read {
            val candidates = mutableListOf<MediaItem>()
            if (containerId == ROOT_ID) {
                if (includeContainers) {
                    containers.values.filter { it.id != ROOT_ID }.forEach {
                        candidates.add(enrichChildCountLocked(it))
                    }
                }
                // Virtual category containers hold every unique media file once
                listOf(VIRTUAL_VIDEOS_ID, VIRTUAL_AUDIO_ID, VIRTUAL_IMAGES_ID).forEach { catId ->
                    items[catId]?.forEach { if (!it.isContainer) candidates.add(it) }
                }
            } else {
                collectSubtreeLocked(containerId, includeContainers, candidates, HashSet())
            }

            val matched = candidates.filter(predicate)
            val page = matched.drop(startIndex).take(count)
            return Pair(page, matched.size)
        }
    }

    private fun parseSearchPredicate(criteria: String): ((MediaItem) -> Boolean)? {
        val trimmed = criteria.trim()
        if (trimmed.isEmpty() || trimmed == "*") return { !it.isContainer }

        val tokens = tokenizeSearchCriteria(trimmed) ?: return null
        val parser = SearchCriteriaParser(tokens)
        val expr = parser.parseOr() ?: return null
        return if (parser.isAtEnd()) expr else null
    }

    private sealed interface SearchToken {
        data class Word(val value: String) : SearchToken
        data class Quoted(val value: String) : SearchToken
        data object LParen : SearchToken
        data object RParen : SearchToken
    }

    private fun tokenizeSearchCriteria(input: String): List<SearchToken>? {
        val out = mutableListOf<SearchToken>()
        var i = 0
        while (i < input.length) {
            val ch = input[i]
            when {
                ch.isWhitespace() -> i++
                ch == '(' -> { out.add(SearchToken.LParen); i++ }
                ch == ')' -> { out.add(SearchToken.RParen); i++ }
                ch == '"' -> {
                    val sb = StringBuilder()
                    i++
                    var closed = false
                    while (i < input.length) {
                        val c = input[i]
                        if (c == '\\' && i + 1 < input.length) {
                            sb.append(input[i + 1])
                            i += 2
                        } else if (c == '"') {
                            closed = true
                            i++
                            break
                        } else {
                            sb.append(c)
                            i++
                        }
                    }
                    if (!closed) return null
                    out.add(SearchToken.Quoted(sb.toString()))
                }
                else -> {
                    val start = i
                    while (i < input.length && !input[i].isWhitespace() && input[i] != '(' && input[i] != ')' && input[i] != '"') {
                        i++
                    }
                    out.add(SearchToken.Word(input.substring(start, i)))
                }
            }
        }
        return out
    }

    private class SearchCriteriaParser(private val tokens: List<SearchToken>) {
        private var pos = 0

        fun isAtEnd(): Boolean = pos >= tokens.size

        fun parseOr(): ((MediaItem) -> Boolean)? {
            var left = parseAnd() ?: return null
            while (peekWord("or")) {
                pos++
                val right = parseAnd() ?: return null
                val prev = left
                left = { item -> prev(item) || right(item) }
            }
            return left
        }

        private fun parseAnd(): ((MediaItem) -> Boolean)? {
            var left = parsePrimary() ?: return null
            while (peekWord("and")) {
                pos++
                val right = parsePrimary() ?: return null
                val prev = left
                left = { item -> prev(item) && right(item) }
            }
            return left
        }

        private fun parsePrimary(): ((MediaItem) -> Boolean)? {
            if (pos >= tokens.size) return null
            val tok = tokens[pos]
            if (tok is SearchToken.LParen) {
                pos++
                val inner = parseOr() ?: return null
                if (pos >= tokens.size || tokens[pos] !is SearchToken.RParen) return null
                pos++
                return inner
            }
            if (tok !is SearchToken.Word) return null
            if (tok.value == "*") {
                pos++
                return { !it.isContainer }
            }
            val prop = tok.value.lowercase()
            if (pos + 2 >= tokens.size) return null
            val opTok = tokens[pos + 1] as? SearchToken.Word ?: return null
            val valTok = tokens[pos + 2] as? SearchToken.Quoted ?: return null
            val op = opTok.value.lowercase()
            val target = valTok.value
            pos += 3

            return when (prop) {
                "upnp:class" -> when (op) {
                    "=" -> { item -> item.upnpClass.equals(target, ignoreCase = true) }
                    "derivedfrom" -> { item ->
                        item.upnpClass.equals(target, ignoreCase = true) ||
                            item.upnpClass.startsWith("$target.", ignoreCase = true)
                    }
                    else -> null
                }
                "dc:title" -> when (op) {
                    "=" -> { item -> item.title.equals(target, ignoreCase = true) }
                    "contains" -> { item -> item.title.contains(target, ignoreCase = true) }
                    else -> null
                }
                else -> null
            }
        }

        private fun peekWord(expected: String): Boolean {
            if (pos >= tokens.size) return false
            val tok = tokens[pos] as? SearchToken.Word ?: return false
            return tok.value.equals(expected, ignoreCase = true)
        }
    }

    private fun collectSubtreeLocked(
        containerId: String,
        includeContainers: Boolean,
        out: MutableList<MediaItem>,
        visited: MutableSet<String>
    ) {
        if (!visited.add(containerId)) return
        val children = items[containerId] ?: return
        for (child in children) {
            if (child.isContainer) {
                if (includeContainers) out.add(enrichChildCountLocked(child))
                collectSubtreeLocked(child.id, includeContainers, out, visited)
            } else {
                out.add(child)
            }
        }
    }

    private fun enrichChildCountLocked(item: MediaItem): MediaItem {
        return if (item.isContainer) {
            item.copy(childCount = items[item.id]?.size ?: 0)
        } else {
            item
        }
    }

    /**
     * Populates the index directly for plain-JUnit unit testing without Android Context.
     */
    internal fun resetAndPopulateForTest(mediaFiles: List<MediaItem>, folderContainer: MediaItem? = null) {
        buildVirtualContainers()
        lock.write {
            if (folderContainer != null) {
                containers[folderContainer.id] = folderContainer
                itemIndex[folderContainer.id] = folderContainer
                items.getOrPut(VIRTUAL_BROWSE_ID) { mutableListOf() }.add(folderContainer)
                items[folderContainer.id] = mutableListOf()
            }
            for (file in mediaFiles) {
                itemIndex[file.id] = file
                items.getOrPut(file.parentId) { mutableListOf() }.add(file)
                val catId = categoryForMime(file.mimeType)
                if (catId != null && file.parentId != catId) {
                    val catItem = file.copy(id = "cat_${file.id}", parentId = catId)
                    itemIndex[catItem.id] = catItem
                    items.getOrPut(catId) { mutableListOf() }.add(catItem)
                }
            }
        }
        updateIdCounter.incrementAndGet()
    }

    // =================================================================
    // MIME / UPnP class mapping
    // =================================================================

    /**
     * Derive the MIME type from a file name by its extension.
     *
     * @return The MIME string (e.g. `"video/mp4"`) or an empty string if the
     *         extension is not recognised.
     */
    fun getMimeType(fileName: String): String {
        val ext = fileName.substringAfterLast('.', "").lowercase()
        return extensionMimeMap[ext] ?: ""
    }

    /**
     * Map a MIME type to the appropriate UPnP class string.
     *
     * | MIME prefix   | UPnP class                         |
     * |---------------|------------------------------------|
     * | `video/`      | `object.item.videoItem`            |
     * | `audio/`      | `object.item.audioItem.musicTrack` |
     * | `image/`      | `object.item.imageItem.photo`      |
     * | container     | `object.container.storageFolder`   |
     */
    fun getUpnpClass(mimeType: String, isContainer: Boolean): String {
        if (isContainer) return "object.container.storageFolder"
        return when {
            mimeType.startsWith("video/") -> "object.item.videoItem"
            mimeType.startsWith("audio/") -> "object.item.audioItem.musicTrack"
            mimeType.startsWith("image/") -> "object.item.imageItem.photo"
            else -> "object.item.videoItem"
        }
    }

    // =================================================================
    // Internal helpers
    // =================================================================

    private fun generateId(): String = "item${nextItemId.getAndIncrement()}"

    /**
     * Build a child URI by appending [childName] to [parentUri].
     *
     * Examples:
     * ```
     * buildChildUri("file:///sdcard/Movies", "subdir")
     *   → "file:///sdcard/Movies/subdir"
     *
     * buildChildUri("smb://shareId/movies/", "clip.mp4")
     *   → "smb://shareId/movies/clip.mp4"
     * ```
     */
    private fun buildChildUri(parentUri: String, childName: String): String {
        val cleanChild = childName.trimStart('/')
        return if (parentUri == "file:///") {
            "file:///$cleanChild"
        } else {
            "${parentUri.trimEnd('/')}/$cleanChild"
        }
    }

    /**
     * Return the virtual category container ID for a recognised MIME type, or
     * `null` if the type does not map to a category.
     */
    private fun categoryForMime(mimeType: String): String? {
        return when {
            mimeType.startsWith("video/") -> VIRTUAL_VIDEOS_ID
            mimeType.startsWith("audio/") -> VIRTUAL_AUDIO_ID
            mimeType.startsWith("image/") -> VIRTUAL_IMAGES_ID
            else -> null
        }
    }
}
