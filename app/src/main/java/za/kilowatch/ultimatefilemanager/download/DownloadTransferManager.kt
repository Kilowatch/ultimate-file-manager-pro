package za.kilowatch.ultimatefilemanager.download

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import org.libtorrent4j.Priority
import org.libtorrent4j.TorrentInfo
import org.libtorrent4j.swig.error_code
import org.libtorrent4j.swig.libtorrent
import za.kilowatch.ultimatefilemanager.download.db.DownloadDatabase
import za.kilowatch.ultimatefilemanager.download.db.DownloadEntity
import za.kilowatch.ultimatefilemanager.download.db.DownloadSegmentEntity
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import za.kilowatch.ultimatefilemanager.R

/**
 * Room-backed singleton orchestrator coordinating multi-segment HTTP/HTTPS downloads
 * and BitTorrent / Magnet transfers with concurrency caps, priority queues, live speed limiting,
 * automatic retries, power/network constraints, scheduling, and crash/reboot recovery.
 */
object DownloadTransferManager {

    private const val TAG = "DownloadTransferMgr"

    enum class TransferType { DIRECT_HTTP, TORRENT, MAGNET }

    enum class TransferState {
        QUEUED,
        SCHEDULED,
        DOWNLOADING,
        CHECKING,
        PAUSED,
        QUEUED_WIFI,
        QUEUED_CHARGING,
        QUEUED_BATTERY,
        QUEUED_ROAMING,
        COMPLETED,
        ERROR
    }

    enum class TransferPriority(val level: Int) {
        LOW(0),
        NORMAL(1),
        HIGH(2);

        companion object {
            fun fromLevel(level: Int): TransferPriority =
                entries.firstOrNull { it.level == level } ?: NORMAL
        }
    }

    data class HttpAddOptions(
        val targetFolder: File? = null,
        val customFileName: String? = null,
        val segmentCount: Int? = null,
        val speedLimitBytesPerSec: Long = 0L,
        val headers: DownloadCredentialStore.HttpRequestHeaders = DownloadCredentialStore.HttpRequestHeaders(),
        val expectedChecksum: String? = null,
        val expectedChecksumAlgo: String? = null,
        val addAsScheduled: Boolean = false,
        val priority: TransferPriority = TransferPriority.NORMAL,
        val skipAutoCategorize: Boolean = false,
        val duplicatePolicyOverride: DownloadPreferencesManager.DuplicatePolicy? = null
    )

    data class TransferItem(
        val id: String,
        var title: String,
        val type: TransferType,
        var totalBytes: Long = -1L,
        var downloadedBytes: Long = 0L,
        var progressPercent: Int = 0,
        var speedBytesPerSec: Long = 0L,
        var etaSeconds: Long = 0L,
        var connectedPeers: Int = 0,
        var totalPeers: Int = 0,
        var connectedSeeds: Int = 0,
        var state: TransferState = TransferState.QUEUED,
        var targetFolder: File,
        var sourceUriOrUrl: String,
        var errorMessage: String? = null,
        var category: String = DownloadCategoryMatcher.DownloadCategory.OTHER.name,
        var priority: TransferPriority = TransferPriority.NORMAL,
        var queueOrder: Long = 0L,
        var supportsRange: Boolean = false,
        var etag: String? = null,
        var lastModified: String? = null,
        var segmentCount: Int = DownloadPreferencesManager.DEFAULT_SEGMENTS,
        var activeConnections: Int = 0,
        var segments: List<SegmentSplitter.SegmentState> = emptyList(),
        var speedLimitBytesPerSec: Long = 0L,
        var encryptedHeadersJson: String? = null,
        var expectedChecksum: String? = null,
        var expectedChecksumAlgo: String? = null,
        var computedChecksum: String? = null,
        var retryCount: Int = 0,
        var isValidatorMismatch: Boolean = false,
        var lastHttpCode: Int = -1,
        var errorHistory: MutableList<String> = mutableListOf(),
        val createdAt: Long = System.currentTimeMillis(),
        var completedAt: Long? = null,
        var startTimeMillis: Long = System.currentTimeMillis(),
        var hasExplicitFileName: Boolean = false,
        var torrentFilePriorities: List<Int>? = null
    ) {
        fun isConstraintQueued(): Boolean =
            state == TransferState.QUEUED_WIFI ||
                state == TransferState.QUEUED_CHARGING ||
                state == TransferState.QUEUED_BATTERY ||
                state == TransferState.QUEUED_ROAMING

        fun isExpiredLinkError(): Boolean =
            state == TransferState.ERROR && (lastHttpCode == 401 || lastHttpCode == 403 || lastHttpCode == 410)
    }

    private val transfers = CopyOnWriteArrayList<TransferItem>()
    private val listeners = CopyOnWriteArrayList<TransferUpdateListener>()
    private val pendingRetries = ConcurrentHashMap<String, Runnable>()
    private val activeRecheckCancellations = ConcurrentHashMap<String, AtomicBoolean>()
    private val lastTorrentPersist = ConcurrentHashMap<String, Pair<Long, Long>>()
    private val dbExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "ufm-download-db").apply { isDaemon = true }
    }
    private val recheckExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "ufm-download-recheck").apply { isDaemon = true }
    }
    private const val TORRENT_PERSIST_INTERVAL_MS = 2_000L
    private const val TORRENT_PERSIST_MIN_DELTA_BYTES = 1024L * 1024L
    private val gson = Gson()
    private val globalSpeedLimiter = DownloadSpeedLimiter(0L)

    private val initLock = Any()

    @Volatile
    private var appContext: Context? = null
    @Volatile
    private var isHydrated = false
    @Volatile
    private var torrentEngine: TorrentEngine? = null
    @Volatile
    private var httpEngine: HttpDownloadEngine? = null
    @Volatile
    private var constraintMonitor: DownloadConstraintMonitor? = null

    private val mainHandler = Handler(Looper.getMainLooper())

    interface TransferUpdateListener {
        fun onTransfersChanged()
        fun onTransferProgress(item: TransferItem)
        fun onPreflightFailed(item: TransferItem, result: StoragePreflightValidator.ValidationResult)
    }

    fun addListener(listener: TransferUpdateListener) {
        if (!listeners.contains(listener)) {
            listeners.add(listener)
        }
    }

    fun removeListener(listener: TransferUpdateListener) {
        listeners.remove(listener)
    }

    fun getAllTransfers(): List<TransferItem> =
        transfers.sortedWith(
            compareByDescending<TransferItem> { stateSortRank(it.state) }
                .thenByDescending { it.priority.level }
                .thenBy { it.queueOrder }
                .thenBy { it.createdAt }
        )

    fun getTransferById(id: String): TransferItem? = transfers.find { it.id == id }

    fun ensureInitialized(context: Context) {
        initEnginesIfNeeded(context)
    }

    private fun stateSortRank(state: TransferState): Int = when (state) {
        TransferState.DOWNLOADING,
        TransferState.CHECKING -> 5
        TransferState.QUEUED -> 4
        TransferState.QUEUED_WIFI,
        TransferState.QUEUED_CHARGING,
        TransferState.QUEUED_BATTERY,
        TransferState.QUEUED_ROAMING -> 3
        TransferState.SCHEDULED -> 2
        TransferState.PAUSED -> 1
        TransferState.ERROR -> 1
        TransferState.COMPLETED -> 0
    }

    private fun initEnginesIfNeeded(context: Context) {
        val appCtx = context.applicationContext
        appContext = appCtx

        // Sync global speed limiter from prefs
        val globalCap = DownloadPreferencesManager.getEffectiveGlobalSpeedLimitBps(appCtx)
        globalSpeedLimiter.setLimitBytesPerSec(globalCap)

        if (torrentEngine == null && TorrentEngineAvailability.isAvailable()) {
            synchronized(initLock) {
                if (torrentEngine == null && TorrentEngineAvailability.isAvailable()) {
                    try {
                        torrentEngine = TorrentEngine(appCtx).apply {
                            setDownloadSpeedLimit(globalCap)
                            listener = object : TorrentEngine.TorrentListener {
                                override fun onTorrentAdded(id: String, name: String, totalBytes: Long) {
                                    mainHandler.post {
                                        val item = transfers.find { it.id == id || it.sourceUriOrUrl.contains(id, ignoreCase = true) }
                                        if (item != null) {
                                            if (name.isNotBlank()) item.title = name
                                            if (totalBytes > 0) {
                                                item.totalBytes = totalBytes
                                                val preflight = StoragePreflightValidator.validate(appCtx, item.targetFolder, totalBytes)
                                                if (!preflight.isSuccessful) {
                                                    pauseTransfer(item.id)
                                                    notifyPreflightFailed(item, preflight)
                                                }
                                            }
                                            persistItemAsync(item)
                                            notifyTransfersChanged()
                                        }
                                    }
                                }

                                override fun onTorrentChecking(id: String, progressPercent: Int) {
                                    mainHandler.post {
                                        val item = transfers.find { it.id == id || it.sourceUriOrUrl.contains(id, ignoreCase = true) }
                                        if (item != null && (item.state == TransferState.CHECKING || item.state == TransferState.DOWNLOADING)) {
                                            val stateChanged = item.state != TransferState.CHECKING
                                            item.state = TransferState.CHECKING
                                            item.progressPercent = progressPercent.coerceIn(0, 100)
                                            item.speedBytesPerSec = 0L
                                            item.etaSeconds = 0L
                                            if (stateChanged) {
                                                persistItemAsync(item)
                                                notifyTransfersChanged()
                                            } else {
                                                notifyProgress(item)
                                            }
                                        }
                                    }
                                }

                                override fun onTorrentChecked(
                                    id: String,
                                    verifiedBytes: Long,
                                    totalBytes: Long,
                                    isComplete: Boolean
                                ) {
                                    mainHandler.post {
                                        val item = transfers.find { it.id == id || it.sourceUriOrUrl.contains(id, ignoreCase = true) }
                                        if (item != null) {
                                            if (totalBytes > 0L) {
                                                item.totalBytes = totalBytes
                                            }
                                            item.downloadedBytes = verifiedBytes.coerceAtLeast(0L)
                                            item.progressPercent = if (item.totalBytes > 0L) {
                                                ((item.downloadedBytes * 100L) / item.totalBytes).toInt().coerceIn(0, 100)
                                            } else if (isComplete) 100 else 0

                                            if (item.state != TransferState.PAUSED && !isComplete) {
                                                val blockReason = constraintMonitor?.evaluateCurrentBlockReason()
                                                if (blockReason != null) {
                                                    item.state = blockReason.toTransferState()
                                                    torrentEngine?.pause(item.id)
                                                } else {
                                                    item.state = TransferState.DOWNLOADING
                                                }
                                            }
                                            lastTorrentPersist[item.id] = System.currentTimeMillis() to item.downloadedBytes
                                            persistItemAsync(item)
                                            notifyTransfersChanged()
                                        }
                                    }
                                }

                                override fun onTorrentProgress(
                                    id: String,
                                    progressPercent: Int,
                                    downloadSpeedBytesPerSec: Long,
                                    etaSeconds: Long,
                                    downloadedBytes: Long,
                                    connectedPeers: Int,
                                    totalPeers: Int,
                                    connectedSeeds: Int
                                ) {
                                    mainHandler.post {
                                        val item = transfers.find { it.id == id || it.sourceUriOrUrl.contains(id, ignoreCase = true) }
                                        if (item != null && (item.state == TransferState.DOWNLOADING || item.state == TransferState.CHECKING)) {
                                            val transitioned = item.state == TransferState.CHECKING
                                            if (transitioned) {
                                                item.state = TransferState.DOWNLOADING
                                            }
                                            item.progressPercent = progressPercent
                                            item.speedBytesPerSec = downloadSpeedBytesPerSec
                                            item.etaSeconds = etaSeconds
                                            item.downloadedBytes = downloadedBytes
                                            item.connectedPeers = connectedPeers
                                            item.totalPeers = totalPeers
                                            item.connectedSeeds = connectedSeeds
                                            val now = System.currentTimeMillis()
                                            val last = lastTorrentPersist[item.id]
                                            if (transitioned ||
                                                last == null ||
                                                now - last.first >= TORRENT_PERSIST_INTERVAL_MS ||
                                                (downloadedBytes - last.second) >= TORRENT_PERSIST_MIN_DELTA_BYTES
                                            ) {
                                                lastTorrentPersist[item.id] = now to downloadedBytes
                                                persistItemAsync(item)
                                            }
                                            if (transitioned) {
                                                notifyTransfersChanged()
                                            } else {
                                                notifyProgress(item)
                                            }
                                        }
                                    }
                                }

                                override fun onTorrentFinished(id: String, saveDir: File, fileNames: List<String>) {
                                    mainHandler.post {
                                        lastTorrentPersist.remove(id)
                                        val item = transfers.find { it.id == id || it.sourceUriOrUrl.contains(id, ignoreCase = true) }
                                        if (item != null) {
                                            lastTorrentPersist.remove(item.id)
                                            item.state = TransferState.COMPLETED
                                            item.progressPercent = 100
                                            if (item.totalBytes > 0) item.downloadedBytes = item.totalBytes
                                            item.speedBytesPerSec = 0L
                                            item.etaSeconds = 0L
                                            item.completedAt = System.currentTimeMillis()
                                            persistItemAsync(item)
                                            notifyTransfersChanged()
                                            processQueue(appCtx)
                                            checkServiceState(appCtx)
                                        }
                                    }
                                }

                                override fun onTorrentError(id: String, error: String) {
                                    mainHandler.post {
                                        lastTorrentPersist.remove(id)
                                        val item = transfers.find { it.id == id || it.sourceUriOrUrl.contains(id, ignoreCase = true) }
                                        if (item != null) {
                                            lastTorrentPersist.remove(item.id)
                                            item.state = TransferState.ERROR
                                            item.errorMessage = error
                                            appendErrorHistory(item, error)
                                            persistItemAsync(item)
                                            notifyTransfersChanged()
                                            processQueue(appCtx)
                                            checkServiceState(appCtx)
                                        }
                                    }
                                }
                            }
                        }
                    } catch (e: LinkageError) {
                        TorrentEngineAvailability.markUnavailable(
                            TorrentEngineAvailability.UnavailableReason.NATIVE_LOAD_FAILED,
                            e.message
                        )
                        Log.w(TAG, "BitTorrent native library could not be loaded; disabling BitTorrent for this session", e)
                    } catch (e: RuntimeException) {
                        TorrentEngineAvailability.markUnavailable(
                            TorrentEngineAvailability.UnavailableReason.NATIVE_LOAD_FAILED,
                            e.message
                        )
                        Log.w(TAG, "BitTorrent engine failed to initialize; disabling BitTorrent for this session", e)
                    }
                }
            }
        }

        if (httpEngine == null) {
            httpEngine = HttpDownloadEngine(appCtx) { msg -> Log.d(TAG, msg) }.apply {
                listener = object : HttpDownloadEngine.HttpListener {
                    override fun onHttpProbed(
                        id: String,
                        fileName: String,
                        totalBytes: Long,
                        supportsRange: Boolean,
                        etag: String?,
                        lastModified: String?
                    ) {
                        mainHandler.post {
                            val item = transfers.find { it.id == id } ?: return@post
                            item.title = fileName
                            item.hasExplicitFileName = true
                            item.totalBytes = totalBytes
                            item.supportsRange = supportsRange
                            item.etag = etag
                            item.lastModified = lastModified
                            item.category = DownloadCategoryMatcher.resolveCategory(
                                fileName,
                                DownloadPreferencesManager.getCategoryRulesJson(appCtx)
                            )

                            if (totalBytes > 0L) {
                                val preflight = StoragePreflightValidator.validate(appCtx, item.targetFolder, totalBytes)
                                if (!preflight.isSuccessful) {
                                    pauseTransfer(item.id)
                                    notifyPreflightFailed(item, preflight)
                                    return@post
                                }
                            }
                            persistItemAsync(item)
                            notifyTransfersChanged()
                        }
                    }

                    override fun onHttpProgress(
                        id: String,
                        progressPercent: Int,
                        downloadSpeedBytesPerSec: Long,
                        etaSeconds: Long,
                        downloadedBytes: Long,
                        activeConnections: Int,
                        segments: List<SegmentSplitter.SegmentState>
                    ) {
                        mainHandler.post {
                            val item = transfers.find { it.id == id } ?: return@post
                            if (item.state == TransferState.DOWNLOADING) {
                                item.progressPercent = progressPercent
                                item.speedBytesPerSec = downloadSpeedBytesPerSec
                                item.etaSeconds = etaSeconds
                                item.downloadedBytes = downloadedBytes
                                item.activeConnections = activeConnections
                                item.segments = segments
                                notifyProgress(item)
                            }
                        }
                    }

                    override fun onHttpSegmentsCheckpoint(
                        id: String,
                        segments: List<SegmentSplitter.SegmentState>,
                        downloadedBytes: Long
                    ) {
                        mainHandler.post {
                            val item = transfers.find { it.id == id } ?: return@post
                            if (item.state == TransferState.CHECKING) return@post
                            item.segments = segments
                            item.downloadedBytes = downloadedBytes
                            if (item.totalBytes > 0L) {
                                item.progressPercent = ((downloadedBytes * 100L) / item.totalBytes).toInt().coerceIn(0, 100)
                            }
                            persistItemAndSegmentsAsync(item, segments)
                        }
                    }

                    override fun onHttpFinished(id: String, file: File) {
                        mainHandler.post {
                            val item = transfers.find { it.id == id } ?: return@post
                            if (item.state == TransferState.CHECKING) return@post
                            cancelPendingRetry(id)
                            item.title = file.name
                            item.state = TransferState.COMPLETED
                            item.progressPercent = 100
                            item.totalBytes = file.length()
                            item.downloadedBytes = file.length()
                            item.speedBytesPerSec = 0L
                            item.etaSeconds = 0L
                            item.activeConnections = 0
                            item.errorMessage = null
                            item.isValidatorMismatch = false
                            item.completedAt = System.currentTimeMillis()
                            persistItemAndSegmentsAsync(item, item.segments)
                            notifyTransfersChanged()
                            processQueue(appCtx)
                            checkServiceState(appCtx)
                        }
                    }

                    override fun onHttpError(
                        id: String,
                        error: String,
                        httpCode: Int,
                        isRetryable: Boolean,
                        isValidatorMismatch: Boolean
                    ) {
                        mainHandler.post {
                            val item = transfers.find { it.id == id } ?: return@post
                            if (item.state == TransferState.PAUSED || item.isConstraintQueued()) {
                                return@post
                            }
                            item.speedBytesPerSec = 0L
                            item.etaSeconds = 0L
                            item.activeConnections = 0
                            item.lastHttpCode = httpCode
                            item.isValidatorMismatch = isValidatorMismatch
                            appendErrorHistory(item, error)

                            val maxRetries = DownloadPreferencesManager.getAutoRetryCount(appCtx)
                            if (isRetryable && !isValidatorMismatch && item.retryCount < maxRetries) {
                                item.retryCount += 1
                                val delayMs = retryBackoffMs(item.retryCount)
                                item.state = TransferState.QUEUED
                                item.errorMessage = "Retrying (${item.retryCount}/$maxRetries)..."
                                persistItemAsync(item)
                                notifyTransfersChanged()
                                scheduleRetry(appCtx, item.id, delayMs)
                            } else {
                                item.state = TransferState.ERROR
                                item.errorMessage = error
                                persistItemAsync(item)
                                notifyTransfersChanged()
                                processQueue(appCtx)
                                checkServiceState(appCtx)
                            }
                        }
                    }
                }
            }
        }

        if (constraintMonitor == null) {
            constraintMonitor = DownloadConstraintMonitor(appCtx) { blockReason ->
                mainHandler.post {
                    handleConstraintChange(appCtx, blockReason)
                }
            }.also { it.start() }
        }

        if (!isHydrated) {
            isHydrated = true
            hydrateFromDatabaseAsync(appCtx)
        }
    }

    private fun hydrateFromDatabaseAsync(context: Context) {
        dbExecutor.execute {
            try {
                val dao = DownloadDatabase.getInstance(context).downloadDao()
                val entities = dao.getAllDownloadsSync()
                val hydrated = ArrayList<TransferItem>(entities.size)
                val autoResumeIds = mutableListOf<String>()
                val autoResumeOnOpen = DownloadPreferencesManager.isAutoResumeOnOpen(context)

                for (entity in entities) {
                    val segEntities = dao.getSegmentsForDownloadSync(entity.id)
                    val segments = segEntities.map { it.toSegmentState() }
                    var state = runCatching { TransferState.valueOf(entity.state) }.getOrDefault(TransferState.PAUSED)

                    // Interrupted transfers from a prior process cleanly become PAUSED (or auto-resume if enabled)
                    if (state == TransferState.DOWNLOADING || state == TransferState.CHECKING) {
                        state = TransferState.PAUSED
                        dao.updateStateSync(entity.id, state.name, entity.errorMessage)
                        if (autoResumeOnOpen &&
                            (entity.type == TransferType.DIRECT_HTTP.name || TorrentEngineAvailability.isAvailable())
                        ) {
                            autoResumeIds.add(entity.id)
                        }
                    }

                    val pct = if (entity.totalBytes > 0L) {
                        ((entity.downloadedBytes * 100L) / entity.totalBytes).toInt().coerceIn(0, 100)
                    } else if (state == TransferState.COMPLETED) 100 else 0

                    hydrated.add(
                        TransferItem(
                            id = entity.id,
                            title = entity.fileName.ifBlank { entity.title },
                            type = runCatching { TransferType.valueOf(entity.type) }.getOrDefault(TransferType.DIRECT_HTTP),
                            totalBytes = entity.totalBytes,
                            downloadedBytes = entity.downloadedBytes,
                            progressPercent = pct,
                            state = state,
                            targetFolder = File(entity.targetFolderPath),
                            sourceUriOrUrl = entity.url,
                            errorMessage = entity.errorMessage,
                            category = entity.category,
                            priority = TransferPriority.fromLevel(entity.priority),
                            queueOrder = entity.queueOrder,
                            supportsRange = entity.supportsRange,
                            etag = entity.etag,
                            lastModified = entity.lastModified,
                            segmentCount = entity.segmentCount,
                            segments = segments,
                            speedLimitBytesPerSec = entity.speedLimitBytesPerSec,
                            encryptedHeadersJson = entity.encryptedHeadersJson,
                            expectedChecksum = entity.expectedChecksum,
                            expectedChecksumAlgo = entity.expectedChecksumAlgo,
                            computedChecksum = entity.computedChecksum,
                            retryCount = entity.retryCount,
                            errorHistory = parseErrorHistory(entity.errorHistoryJson),
                            createdAt = entity.createdAt,
                            completedAt = entity.completedAt,
                            hasExplicitFileName = entity.downloadedBytes > 0L || entity.totalBytes > 0L,
                            torrentFilePriorities = parseTorrentPriorities(entity.torrentFilePriorities)
                        )
                    )
                }

                mainHandler.post {
                    val existingIds = transfers.map { it.id }.toSet()
                    for (item in hydrated) {
                        if (item.id !in existingIds) {
                            transfers.add(item)
                        }
                    }
                    notifyTransfersChanged()
                    if (autoResumeIds.isNotEmpty()) {
                        for (id in autoResumeIds) {
                            resumeTransfer(context, id)
                        }
                    }
                    processQueue(context)
                }
            } catch (e: Exception) {
                Log.w(TAG, "Failed to hydrate downloads from Room", e)
            }
        }
    }

    // ── Public HTTP & Batch Entry Points ────────────────────────────────────

    fun startHttpDownload(
        context: Context,
        url: String,
        targetFolder: File,
        customFileName: String? = null
    ): TransferItem? {
        return startHttpDownload(
            context = context,
            url = url,
            options = HttpAddOptions(
                targetFolder = targetFolder,
                customFileName = customFileName,
                skipAutoCategorize = true
            )
        )
    }

    fun startHttpDownload(
        context: Context,
        url: String,
        options: HttpAddOptions = HttpAddOptions()
    ): TransferItem? {
        initEnginesIfNeeded(context)
        val appCtx = context.applicationContext
        val id = UUID.randomUUID().toString()

        val rawFileName = SegmentSplitter.sanitizeFileName(options.customFileName)
            ?: HttpDownloadUrlExtractor.extractSafeFileName(url)

        val baseDir = options.targetFolder ?: DownloadPreferencesManager.getDownloadDir(appCtx)
        val autoCategorize = !options.skipAutoCategorize &&
            DownloadPreferencesManager.isAutoCategorizeEnabled(appCtx)
        val rulesJson = DownloadPreferencesManager.getCategoryRulesJson(appCtx)
        val resolvedFolder = DownloadCategoryMatcher.resolveTargetDirectory(
            baseDir = baseDir,
            fileName = rawFileName,
            autoCategorizeEnabled = autoCategorize,
            rulesJson = rulesJson
        )
        if (!resolvedFolder.exists()) {
            resolvedFolder.mkdirs()
        }

        val duplicatePolicy = options.duplicatePolicyOverride
            ?: DownloadPreferencesManager.getDuplicatePolicy(appCtx)
        val finalFileName = when (duplicatePolicy) {
            DownloadPreferencesManager.DuplicatePolicy.AUTO_RENAME ->
                DownloadCategoryMatcher.generateUniqueFileName(resolvedFolder, rawFileName)
            DownloadPreferencesManager.DuplicatePolicy.OVERWRITE -> {
                File(resolvedFolder, rawFileName).takeIf { it.exists() }?.delete()
                rawFileName
            }
            DownloadPreferencesManager.DuplicatePolicy.ASK -> rawFileName
        }

        val preflight = StoragePreflightValidator.validate(appCtx, resolvedFolder, 0L)
        val category = DownloadCategoryMatcher.resolveCategory(finalFileName, rulesJson)
        val segmentsCount = (options.segmentCount ?: DownloadPreferencesManager.getDefaultSegments(appCtx))
            .coerceIn(DownloadPreferencesManager.MIN_SEGMENTS, DownloadPreferencesManager.MAX_SEGMENTS)

        val encryptedHeaders = DownloadCredentialStore.encryptHeaders(options.headers)
        val nextOrder = (transfers.maxOfOrNull { it.queueOrder } ?: 0L) + 1L

        val initialState = if (options.addAsScheduled) {
            TransferState.SCHEDULED
        } else {
            val blockReason = constraintMonitor?.evaluateCurrentBlockReason()
            blockReason?.toTransferState() ?: TransferState.QUEUED
        }

        val item = TransferItem(
            id = id,
            title = finalFileName,
            type = TransferType.DIRECT_HTTP,
            targetFolder = resolvedFolder,
            sourceUriOrUrl = url,
            state = initialState,
            category = category,
            priority = options.priority,
            queueOrder = nextOrder,
            segmentCount = segmentsCount,
            speedLimitBytesPerSec = options.speedLimitBytesPerSec.coerceAtLeast(0L),
            encryptedHeadersJson = encryptedHeaders,
            expectedChecksum = options.expectedChecksum?.trim()?.takeIf { it.isNotEmpty() },
            expectedChecksumAlgo = options.expectedChecksumAlgo,
            hasExplicitFileName = !options.customFileName.isNullOrBlank()
        )

        if (!preflight.isSuccessful) {
            notifyPreflightFailed(item, preflight)
            return null
        }

        transfers.add(item)
        persistItemAsync(item)
        notifyTransfersChanged()
        processQueue(appCtx)
        return item
    }

    fun enqueueBatchDownloads(
        context: Context,
        urls: List<String>,
        targetFolder: File,
        addAsScheduled: Boolean = false,
        useAutoCategorize: Boolean = DownloadPreferencesManager.isAutoCategorizeEnabled(context)
    ): Int {
        initEnginesIfNeeded(context)
        var added = 0
        for (url in urls) {
            val item = startHttpDownload(
                context = context,
                url = url,
                options = HttpAddOptions(
                    targetFolder = targetFolder,
                    addAsScheduled = addAsScheduled,
                    skipAutoCategorize = !useAutoCategorize,
                    duplicatePolicyOverride = DownloadPreferencesManager.DuplicatePolicy.AUTO_RENAME
                )
            )
            if (item != null) added++
        }
        return added
    }

    fun hasActiveOrQueuedUrl(url: String): Boolean {
        return transfers.any {
            it.type == TransferType.DIRECT_HTTP &&
                it.sourceUriOrUrl == url &&
                it.state != TransferState.COMPLETED &&
                it.state != TransferState.ERROR
        }
    }

    // ── Torrent Entry Points (Preserved + Unified Queue) ────────────────────

    private fun isTorrentEngineReady(): Boolean =
        TorrentEngineAvailability.isAvailable() && torrentEngine != null

    private fun torrentUnavailableErrorMessage(context: Context): String {
        return when (TorrentEngineAvailability.unavailableReason()) {
            TorrentEngineAvailability.UnavailableReason.ANDROID_VERSION_TOO_OLD ->
                context.getString(za.kilowatch.ultimatefilemanager.R.string.download_torrent_unavailable_short)
            else ->
                context.getString(za.kilowatch.ultimatefilemanager.R.string.download_torrent_unavailable_subtitle)
        }
    }

    fun startTorrentDownload(context: Context, magnetUri: String, targetFolder: File): Boolean {
        initEnginesIfNeeded(context)
        if (!isTorrentEngineReady()) {
            Log.w(TAG, "Ignoring magnet download request: BitTorrent engine unavailable")
            return false
        }
        val appCtx = context.applicationContext
        val id = try {
            val ec = error_code()
            val params = libtorrent.parse_magnet_uri(magnetUri, ec)
            val infoHashes = params?.info_hashes
            if (ec.value() == 0 && infoHashes != null) {
                val sha1 = if (infoHashes.has_v1()) {
                    org.libtorrent4j.Sha1Hash(infoHashes.v1)
                } else {
                    org.libtorrent4j.Sha1Hash(infoHashes.get_best())
                }
                sha1.toHex()
            } else {
                UUID.randomUUID().toString()
            }
        } catch (e: LinkageError) {
            TorrentEngineAvailability.markUnavailable(
                TorrentEngineAvailability.UnavailableReason.NATIVE_LOAD_FAILED,
                e.message
            )
            Log.w(TAG, "BitTorrent JNI unavailable while parsing magnet URI", e)
            return false
        }

        val existing = transfers.find { it.id == id }
        if (existing != null) {
            if (existing.state == TransferState.PAUSED || existing.isConstraintQueued()) {
                resumeTransfer(appCtx, id)
            }
            return true
        }

        val displayTitle = extractDisplayNameFromMagnet(magnetUri) ?: "Magnet Transfer"
        val nextOrder = (transfers.maxOfOrNull { it.queueOrder } ?: 0L) + 1L
        val item = TransferItem(
            id = id,
            title = displayTitle,
            type = TransferType.MAGNET,
            targetFolder = targetFolder,
            sourceUriOrUrl = magnetUri,
            queueOrder = nextOrder
        )

        val preflight = StoragePreflightValidator.validate(appCtx, targetFolder, 0L)
        if (!preflight.isSuccessful) {
            notifyPreflightFailed(item, preflight)
            return true
        }

        val blockReason = constraintMonitor?.evaluateCurrentBlockReason()
        if (blockReason != null) {
            item.state = blockReason.toTransferState()
            transfers.add(item)
            persistItemAsync(item)
            notifyTransfersChanged()
            return true
        }

        item.state = TransferState.DOWNLOADING
        transfers.add(item)
        persistItemAsync(item)
        notifyTransfersChanged()

        try {
            torrentEngine?.downloadMagnet(magnetUri, targetFolder)
        } catch (e: LinkageError) {
            TorrentEngineAvailability.markUnavailable(
                TorrentEngineAvailability.UnavailableReason.NATIVE_LOAD_FAILED,
                e.message
            )
            item.state = TransferState.ERROR
            item.errorMessage = torrentUnavailableErrorMessage(appCtx)
            persistItemAsync(item)
            notifyTransfersChanged()
            Log.w(TAG, "BitTorrent JNI unavailable while starting magnet download", e)
            return false
        }
        startServiceIfNeeded(appCtx)
        return true
    }

    fun startTorrentFileDownload(
        context: Context,
        torrentFile: File,
        targetFolder: File,
        selectedFileIndices: Set<Int>? = null
    ): Boolean {
        initEnginesIfNeeded(context)
        if (!isTorrentEngineReady()) {
            Log.w(TAG, "Ignoring .torrent download request: BitTorrent engine unavailable")
            return false
        }
        val appCtx = context.applicationContext
        val info = try {
            TorrentInfo(torrentFile)
        } catch (e: LinkageError) {
            TorrentEngineAvailability.markUnavailable(
                TorrentEngineAvailability.UnavailableReason.NATIVE_LOAD_FAILED,
                e.message
            )
            Log.w(TAG, "BitTorrent JNI unavailable while reading .torrent metadata", e)
            return false
        } catch (e: Exception) {
            Log.w(TAG, "Failed to parse .torrent metadata", e)
            null
        }
        val id = info?.infoHash()?.toHex() ?: UUID.randomUUID().toString()
        val displayTitle = info?.name()?.takeIf { it.isNotBlank() } ?: torrentFile.nameWithoutExtension

        val totalFiles = info?.numFiles() ?: 0
        var effectiveTotalBytes = info?.totalSize() ?: 0L
        var filePriorities: Array<Priority>? = null

        if (info != null && selectedFileIndices != null && totalFiles > 0) {
            val fs = info.files()
            effectiveTotalBytes = 0L
            filePriorities = Array(totalFiles) { idx ->
                if (idx in selectedFileIndices) {
                    effectiveTotalBytes += fs.fileSize(idx)
                    Priority.DEFAULT
                } else {
                    Priority.IGNORE
                }
            }
        }

        val existing = transfers.find { it.id == id }
        if (existing != null) {
            if (existing.state == TransferState.PAUSED || existing.isConstraintQueued()) {
                resumeTransfer(appCtx, id)
            }
            return true
        }

        val persistedTorrentFile = persistTorrentMetadataFile(appCtx, id, torrentFile)
        val nextOrder = (transfers.maxOfOrNull { it.queueOrder } ?: 0L) + 1L
        val item = TransferItem(
            id = id,
            title = displayTitle,
            type = TransferType.TORRENT,
            totalBytes = effectiveTotalBytes,
            targetFolder = targetFolder,
            sourceUriOrUrl = persistedTorrentFile.absolutePath,
            queueOrder = nextOrder,
            torrentFilePriorities = filePriorities?.map { it.swig().toInt() }
        )

        val preflight = StoragePreflightValidator.validate(appCtx, targetFolder, effectiveTotalBytes)
        if (!preflight.isSuccessful) {
            notifyPreflightFailed(item, preflight)
            return true
        }

        val blockReason = constraintMonitor?.evaluateCurrentBlockReason()
        if (blockReason != null) {
            item.state = blockReason.toTransferState()
            transfers.add(item)
            persistItemAsync(item)
            notifyTransfersChanged()
            return true
        }

        item.state = TransferState.DOWNLOADING
        transfers.add(item)
        persistItemAsync(item)
        notifyTransfersChanged()

        try {
            torrentEngine?.downloadTorrentFile(persistedTorrentFile, targetFolder, filePriorities)
        } catch (e: LinkageError) {
            TorrentEngineAvailability.markUnavailable(
                TorrentEngineAvailability.UnavailableReason.NATIVE_LOAD_FAILED,
                e.message
            )
            item.state = TransferState.ERROR
            item.errorMessage = torrentUnavailableErrorMessage(appCtx)
            persistItemAsync(item)
            notifyTransfersChanged()
            Log.w(TAG, "BitTorrent JNI unavailable while starting .torrent download", e)
            return false
        }
        startServiceIfNeeded(appCtx)
        return true
    }

    fun fetchMagnetMetadata(
        context: Context,
        magnetUri: String,
        timeoutSeconds: Int = 20,
        onResult: (File?) -> Unit
    ) {
        initEnginesIfNeeded(context)
        val engine = torrentEngine
        if (!TorrentEngineAvailability.isAvailable() || engine == null) {
            onResult(null)
            return
        }
        engine.fetchMagnetMetadata(magnetUri, timeoutSeconds, onResult)
    }

    fun startTorrentFileDownload(context: Context, torrentUri: Uri, targetFolder: File): Boolean {
        initEnginesIfNeeded(context)
        if (!isTorrentEngineReady()) {
            Log.w(TAG, "Ignoring .torrent URI download request: BitTorrent engine unavailable")
            return false
        }
        val tempDir = File(context.filesDir, "torrents").apply { mkdirs() }
        val tempFile = File(tempDir, "temp_${System.currentTimeMillis()}.torrent")
        return try {
            context.contentResolver.openInputStream(torrentUri)?.use { input ->
                tempFile.outputStream().use { output ->
                    input.copyTo(output)
                }
            }
            if (tempFile.exists() && tempFile.length() > 0) {
                val started = startTorrentFileDownload(context, tempFile, targetFolder)
                // Persisted copy is written under <id>.torrent; remove the temporary staging file.
                tempFile.delete()
                started
            } else {
                tempFile.delete()
                false
            }
        } catch (e: Exception) {
            tempFile.delete()
            Log.e(TAG, "Failed to read .torrent from URI", e)
            false
        }
    }

    // ── Transfer Lifecycle Controls ─────────────────────────────────────────

    fun pauseTransfer(id: String, queueForWifi: Boolean = false) {
        val reason = if (queueForWifi) DownloadConstraintMonitor.BlockReason.WAITING_WIFI else null
        pauseTransferWithReason(id, reason)
    }

    private fun pauseTransferWithReason(id: String, reason: DownloadConstraintMonitor.BlockReason?) {
        val item = transfers.find { it.id == id } ?: return
        if (item.state == TransferState.COMPLETED) return
        cancelPendingRetry(id)
        activeRecheckCancellations.remove(id)?.set(true)

        item.state = reason?.toTransferState() ?: TransferState.PAUSED
        item.speedBytesPerSec = 0L
        item.etaSeconds = 0L
        item.activeConnections = 0

        if (item.type == TransferType.DIRECT_HTTP) {
            httpEngine?.pause(id)
        } else {
            torrentEngine?.pause(id)
        }
        persistItemAsync(item)
        notifyTransfersChanged()
        appContext?.let {
            if (reason == null) processQueue(it)
            checkServiceState(it)
        }
    }

    fun resumeTransfer(context: Context, id: String, resetOnValidatorMismatch: Boolean = false) {
        initEnginesIfNeeded(context)
        val appCtx = context.applicationContext
        val item = transfers.find { it.id == id } ?: return
        if (item.state == TransferState.COMPLETED ||
            item.state == TransferState.DOWNLOADING ||
            item.state == TransferState.CHECKING
        ) return

        cancelPendingRetry(id)
        item.errorMessage = null
        item.retryCount = 0
        if (resetOnValidatorMismatch) {
            item.isValidatorMismatch = false
            item.segments = emptyList()
            item.downloadedBytes = 0L
            item.progressPercent = 0
        }

        if (item.type != TransferType.DIRECT_HTTP && !isTorrentEngineReady()) {
            item.state = TransferState.ERROR
            item.errorMessage = torrentUnavailableErrorMessage(appCtx)
            persistItemAsync(item)
            notifyTransfersChanged()
            return
        }

        val blockReason = constraintMonitor?.evaluateCurrentBlockReason()
        if (blockReason != null) {
            item.state = blockReason.toTransferState()
            persistItemAsync(item)
            notifyTransfersChanged()
            return
        }

        if (item.type == TransferType.DIRECT_HTTP) {
            item.state = TransferState.QUEUED
            persistItemAsync(item)
            notifyTransfersChanged()
            processQueue(appCtx, forceResetId = if (resetOnValidatorMismatch) id else null)
        } else {
            resumeOrReattachTorrent(appCtx, item, isForceRecheck = false)
        }
    }

    /**
     * Verifies already-downloaded data on disk for either BitTorrent/Magnet or Direct HTTP/HTTPS
     * transfers, updates displayed progress accurately, and automatically resumes downloading
     * any missing or corrupted portions (or marks COMPLETED if 100% valid).
     */
    fun forceRecheckTransfer(context: Context, id: String) {
        initEnginesIfNeeded(context)
        val appCtx = context.applicationContext
        val item = transfers.find { it.id == id } ?: return
        if (item.state == TransferState.CHECKING || activeRecheckCancellations.containsKey(id)) {
            return
        }

        cancelPendingRetry(id)
        item.errorMessage = null
        item.speedBytesPerSec = 0L
        item.etaSeconds = 0L
        item.activeConnections = 0
        item.completedAt = null

        if (item.type != TransferType.DIRECT_HTTP) {
            if (!isTorrentEngineReady()) {
                item.state = TransferState.ERROR
                item.errorMessage = torrentUnavailableErrorMessage(appCtx)
                persistItemAsync(item)
                notifyTransfersChanged()
                return
            }
            resumeOrReattachTorrent(appCtx, item, isForceRecheck = true)
            return
        }

        // Direct HTTP/HTTPS Force Recheck
        if (item.state == TransferState.DOWNLOADING) {
            httpEngine?.pause(id)
        }

        val cancelToken = AtomicBoolean(false)
        if (activeRecheckCancellations.putIfAbsent(id, cancelToken) != null) {
            return
        }

        item.state = TransferState.CHECKING
        item.progressPercent = 0
        persistItemAsync(item)
        notifyTransfersChanged()
        startServiceIfNeeded(appCtx)

        val request = HttpTransferRechecker.Request(
            targetFolder = item.targetFolder,
            fileName = item.title,
            totalBytes = item.totalBytes,
            supportsRange = item.supportsRange,
            segments = item.segments.map { it.copy() },
            expectedChecksum = item.expectedChecksum,
            expectedChecksumAlgo = item.expectedChecksumAlgo,
            partSuffix = HttpDownloadEngine.PART_SUFFIX
        )

        recheckExecutor.execute {
            val outcome = try {
                HttpTransferRechecker.recheck(
                    request = request,
                    cancelled = cancelToken,
                    onProgress = { pct ->
                        mainHandler.post {
                            val current = transfers.find { it.id == id } ?: return@post
                            if (current.state == TransferState.CHECKING) {
                                current.progressPercent = pct.coerceIn(0, 100)
                                notifyProgress(current)
                            }
                        }
                    }
                )
            } catch (e: Exception) {
                HttpTransferRechecker.RecheckOutcome.Error(
                    HttpTransferRechecker.ErrorReason.IO_ERROR,
                    e.message ?: "Unexpected verification error"
                )
            }

            mainHandler.post {
                activeRecheckCancellations.remove(id, cancelToken)
                val current = transfers.find { it.id == id } ?: return@post
                if (current.state != TransferState.CHECKING) {
                    return@post
                }

                when (outcome) {
                    is HttpTransferRechecker.RecheckOutcome.Completed -> {
                        current.title = outcome.file.name
                        current.state = TransferState.COMPLETED
                        current.totalBytes = outcome.totalBytes
                        current.downloadedBytes = outcome.totalBytes
                        current.progressPercent = 100
                        current.speedBytesPerSec = 0L
                        current.etaSeconds = 0L
                        current.activeConnections = 0
                        current.errorMessage = null
                        current.isValidatorMismatch = false
                        if (!outcome.computedChecksum.isNullOrBlank()) {
                            current.computedChecksum = outcome.computedChecksum
                        }
                        current.completedAt = System.currentTimeMillis()
                        persistItemAndSegmentsAsync(current, current.segments)
                        notifyTransfersChanged()
                        processQueue(appCtx)
                        checkServiceState(appCtx)
                    }
                    is HttpTransferRechecker.RecheckOutcome.NeedsResume -> {
                        current.segments = outcome.segments
                        current.downloadedBytes = outcome.downloadedBytes
                        current.progressPercent = outcome.progressPercent
                        current.state = TransferState.PAUSED
                        persistItemAndSegmentsAsync(current, outcome.segments)
                        notifyTransfersChanged()
                        resumeTransfer(appCtx, id, resetOnValidatorMismatch = outcome.resetProgress)
                    }
                    is HttpTransferRechecker.RecheckOutcome.Cancelled -> {
                        current.state = TransferState.PAUSED
                        persistItemAsync(current)
                        notifyTransfersChanged()
                        checkServiceState(appCtx)
                    }
                    is HttpTransferRechecker.RecheckOutcome.Error -> {
                        val msg = when (outcome.reason) {
                            HttpTransferRechecker.ErrorReason.TARGET_FOLDER_UNAVAILABLE ->
                                appCtx.getString(R.string.download_error_target_folder_unavailable)
                            HttpTransferRechecker.ErrorReason.FINALIZE_FAILED ->
                                appCtx.getString(R.string.download_error_finalize_failed)
                            HttpTransferRechecker.ErrorReason.INVALID_FILE_PATH,
                            HttpTransferRechecker.ErrorReason.IO_ERROR ->
                                appCtx.getString(R.string.download_error_recheck_failed)
                        }
                        current.state = TransferState.ERROR
                        current.errorMessage = msg
                        appendErrorHistory(current, msg)
                        persistItemAsync(current)
                        notifyTransfersChanged()
                        checkServiceState(appCtx)
                    }
                }
            }
        }
    }

    private fun resumeOrReattachTorrent(
        appCtx: Context,
        item: TransferItem,
        isForceRecheck: Boolean
    ): Boolean {
        val engine = torrentEngine
        if (!isTorrentEngineReady() || engine == null) {
            item.state = TransferState.ERROR
            item.errorMessage = torrentUnavailableErrorMessage(appCtx)
            persistItemAsync(item)
            notifyTransfersChanged()
            return false
        }

        if (!item.targetFolder.exists()) {
            item.targetFolder.mkdirs()
        }
        if (!item.targetFolder.exists() || !item.targetFolder.isDirectory || !item.targetFolder.canWrite()) {
            val msg = appCtx.getString(R.string.download_error_target_folder_unavailable)
            item.state = TransferState.ERROR
            item.errorMessage = msg
            appendErrorHistory(item, msg)
            persistItemAsync(item)
            notifyTransfersChanged()
            return false
        }

        if (engine.hasActiveHandle(item.id)) {
            if (isForceRecheck) {
                item.state = TransferState.CHECKING
                item.progressPercent = 0
                persistItemAsync(item)
                notifyTransfersChanged()
                if (engine.forceRecheck(item.id)) {
                    startServiceIfNeeded(appCtx)
                    return true
                }
            } else {
                item.state = TransferState.DOWNLOADING
                persistItemAsync(item)
                if (engine.resume(item.id)) {
                    notifyTransfersChanged()
                    startServiceIfNeeded(appCtx)
                    return true
                }
            }
        }

        // No live handle in SessionManager (e.g. after OS/low-RAM kill or completed item) -> re-attach
        return try {
            if (item.type == TransferType.TORRENT) {
                val torrentFile = resolvePersistedTorrentFile(appCtx, item)
                if (torrentFile == null) {
                    val msg = appCtx.getString(R.string.download_error_torrent_metadata_missing)
                    item.state = TransferState.ERROR
                    item.errorMessage = msg
                    appendErrorHistory(item, msg)
                    persistItemAsync(item)
                    notifyTransfersChanged()
                    return false
                }
                val priorities = item.torrentFilePriorities
                    ?.map { Priority.fromSwig(it) }
                    ?.toTypedArray()
                item.state = if (isForceRecheck) TransferState.CHECKING else TransferState.DOWNLOADING
                if (isForceRecheck) item.progressPercent = 0
                persistItemAsync(item)
                notifyTransfersChanged()
                val reattachedId = engine.downloadTorrentFile(torrentFile, item.targetFolder, priorities)
                if (reattachedId == null) {
                    val msg = appCtx.getString(R.string.download_error_torrent_metadata_missing)
                    item.state = TransferState.ERROR
                    item.errorMessage = msg
                    appendErrorHistory(item, msg)
                    persistItemAsync(item)
                    notifyTransfersChanged()
                    return false
                }
                startServiceIfNeeded(appCtx)
                true
            } else {
                item.state = if (isForceRecheck) TransferState.CHECKING else TransferState.DOWNLOADING
                if (isForceRecheck) item.progressPercent = 0
                persistItemAsync(item)
                notifyTransfersChanged()
                val reattachedId = engine.downloadMagnet(item.sourceUriOrUrl, item.targetFolder)
                if (reattachedId == null) {
                    val msg = appCtx.getString(R.string.download_error_magnet_reattach_failed)
                    item.state = TransferState.ERROR
                    item.errorMessage = msg
                    appendErrorHistory(item, msg)
                    persistItemAsync(item)
                    notifyTransfersChanged()
                    return false
                }
                startServiceIfNeeded(appCtx)
                true
            }
        } catch (e: LinkageError) {
            TorrentEngineAvailability.markUnavailable(
                TorrentEngineAvailability.UnavailableReason.NATIVE_LOAD_FAILED,
                e.message
            )
            item.state = TransferState.ERROR
            item.errorMessage = torrentUnavailableErrorMessage(appCtx)
            persistItemAsync(item)
            notifyTransfersChanged()
            false
        }
    }

    /**
     * Immediately flushes current in-memory progress and segments of all active or checking
     * transfers to Room. Invoked from [DownloadService] on low-memory / trim-memory / task-removed
     * callbacks so progress survives an impending OS kill.
     */
    fun flushProgressToDatabase() {
        val ctx = appContext ?: return
        val snapshot = transfers.filter {
            it.state == TransferState.DOWNLOADING || it.state == TransferState.CHECKING
        }.map { item ->
            val entity = item.toEntity()
            val segEntities = if (item.type == TransferType.DIRECT_HTTP) {
                item.segments.map { seg ->
                    DownloadSegmentEntity(
                        downloadId = item.id,
                        segmentIndex = seg.index,
                        startByte = seg.startByte,
                        endByte = seg.endByte,
                        downloadedBytes = seg.downloadedBytes,
                        status = seg.status.name
                    )
                }
            } else emptyList()
            Triple(item.id, entity, segEntities)
        }
        if (snapshot.isEmpty()) return
        dbExecutor.execute {
            runCatching {
                val dao = DownloadDatabase.getInstance(ctx).downloadDao()
                for ((id, entity, segEntities) in snapshot) {
                    dao.upsertDownloadSync(entity)
                    if (segEntities.isNotEmpty()) {
                        dao.replaceSegmentsSync(id, segEntities)
                    }
                }
            }
        }
    }

    fun cancelTransfer(id: String, deleteFiles: Boolean = true) {
        val item = transfers.find { it.id == id } ?: return
        cancelPendingRetry(id)
        activeRecheckCancellations.remove(id)?.set(true)
        lastTorrentPersist.remove(id)
        if (item.type == TransferType.DIRECT_HTTP) {
            httpEngine?.cancel(id, deleteFiles)
        } else {
            torrentEngine?.cancel(id, deleteFiles)
            appContext?.let { deletePersistedTorrentFile(it, id) }
        }
        if (deleteFiles) {
            cleanupIncompleteFiles(item)
        }
        transfers.remove(item)
        deleteItemAsync(id)
        notifyTransfersChanged()
        appContext?.let {
            processQueue(it)
            checkServiceState(it)
        }
    }

    fun pauseAll() {
        for (item in transfers) {
            if (item.state == TransferState.DOWNLOADING ||
                item.state == TransferState.QUEUED ||
                item.state == TransferState.CHECKING
            ) {
                cancelPendingRetry(item.id)
                activeRecheckCancellations.remove(item.id)?.set(true)
                item.state = TransferState.PAUSED
                item.speedBytesPerSec = 0L
                item.etaSeconds = 0L
                item.activeConnections = 0
                if (item.type == TransferType.DIRECT_HTTP) {
                    httpEngine?.pause(item.id)
                } else {
                    torrentEngine?.pause(item.id)
                }
                persistItemAsync(item)
            }
        }
        notifyTransfersChanged()
        appContext?.let { checkServiceState(it) }
    }

    fun resumeAll(context: Context) {
        initEnginesIfNeeded(context)
        val appCtx = context.applicationContext
        val blockReason = constraintMonitor?.evaluateCurrentBlockReason()
        val torrentReady = isTorrentEngineReady()
        for (item in transfers) {
            if (item.state == TransferState.PAUSED || item.isConstraintQueued() || item.state == TransferState.SCHEDULED) {
                if (item.type != TransferType.DIRECT_HTTP && !torrentReady) {
                    continue
                }
                item.errorMessage = null
                item.retryCount = 0
                if (blockReason != null) {
                    item.state = blockReason.toTransferState()
                    persistItemAsync(item)
                } else if (item.type == TransferType.DIRECT_HTTP) {
                    item.state = TransferState.QUEUED
                    persistItemAsync(item)
                } else {
                    resumeOrReattachTorrent(appCtx, item, isForceRecheck = false)
                }
            }
        }
        notifyTransfersChanged()
        processQueue(appCtx)
    }

    fun retryAllFailed(context: Context) {
        initEnginesIfNeeded(context)
        val appCtx = context.applicationContext
        val torrentReady = isTorrentEngineReady()
        for (item in transfers) {
            if (item.state == TransferState.ERROR && !item.isExpiredLinkError()) {
                if (item.type != TransferType.DIRECT_HTTP && !torrentReady) {
                    continue
                }
                resumeTransfer(appCtx, item.id)
            }
        }
    }

    fun setPriority(id: String, priority: TransferPriority) {
        val item = transfers.find { it.id == id } ?: return
        item.priority = priority
        dbExecutor.execute {
            appContext?.let { DownloadDatabase.getInstance(it).downloadDao().updatePrioritySync(id, priority.level) }
        }
        notifyTransfersChanged()
        appContext?.let { processQueue(it) }
    }

    fun moveToTopOfQueue(id: String) {
        val item = transfers.find { it.id == id } ?: return
        val minOrder = (transfers.minOfOrNull { it.queueOrder } ?: 0L) - 1L
        item.queueOrder = minOrder
        dbExecutor.execute {
            appContext?.let { DownloadDatabase.getInstance(it).downloadDao().updateQueueOrderSync(id, minOrder) }
        }
        notifyTransfersChanged()
    }

    /**
     * Updates an expired/broken download URL (and optionally updated Cookie/Referer headers)
     * on a paused or failed HTTP transfer and resumes from existing partial bytes.
     */
    fun refreshDownloadUrl(
        context: Context,
        id: String,
        newUrl: String,
        updatedHeaders: DownloadCredentialStore.HttpRequestHeaders? = null,
        allowResetOnValidatorMismatch: Boolean = false
    ): Boolean {
        initEnginesIfNeeded(context)
        val item = transfers.find { it.id == id } ?: return false
        if (item.type != TransferType.DIRECT_HTTP) return false

        item.sourceUriOrUrl = newUrl.trim()
        if (updatedHeaders != null && !updatedHeaders.isEmpty()) {
            item.encryptedHeadersJson = DownloadCredentialStore.encryptHeaders(updatedHeaders)
        }
        item.errorMessage = null
        item.lastHttpCode = -1
        item.retryCount = 0
        if (allowResetOnValidatorMismatch) {
            item.isValidatorMismatch = false
        }
        persistItemAsync(item)
        resumeTransfer(context, id, resetOnValidatorMismatch = allowResetOnValidatorMismatch)
        return true
    }

    fun setGlobalSpeedLimit(context: Context, bytesPerSec: Long, enabled: Boolean) {
        val effective = if (enabled && bytesPerSec > 0L) bytesPerSec else 0L
        val effectiveEnabled = effective > 0L
        DownloadPreferencesManager.setGlobalSpeedLimitBps(context, effective)
        DownloadPreferencesManager.setSpeedLimitEnabled(context, effectiveEnabled)
        globalSpeedLimiter.setLimitBytesPerSec(effective)
        torrentEngine?.setDownloadSpeedLimit(effective)
        if (!effectiveEnabled) {
            // Also clear any per-download cap when user explicitly resets to Unlimited/Max
            for (item in transfers) {
                if (item.speedLimitBytesPerSec > 0L) {
                    item.speedLimitBytesPerSec = 0L
                    httpEngine?.updatePerDownloadSpeedLimit(item.id, 0L)
                    dbExecutor.execute {
                        appContext?.let {
                            DownloadDatabase.getInstance(it).downloadDao().updateSpeedLimitSync(item.id, 0L)
                        }
                    }
                }
            }
        }
        notifyTransfersChanged()
    }

    fun setItemSpeedLimit(id: String, bytesPerSec: Long) {
        val item = transfers.find { it.id == id } ?: return
        val clamped = bytesPerSec.coerceAtLeast(0L)
        item.speedLimitBytesPerSec = clamped
        httpEngine?.updatePerDownloadSpeedLimit(id, clamped)
        dbExecutor.execute {
            appContext?.let { DownloadDatabase.getInstance(it).downloadDao().updateSpeedLimitSync(id, clamped) }
        }
        notifyTransfersChanged()
    }

    fun updateComputedChecksum(id: String, checksum: String?) {
        val item = transfers.find { it.id == id } ?: return
        item.computedChecksum = checksum
        dbExecutor.execute {
            appContext?.let { DownloadDatabase.getInstance(it).downloadDao().updateComputedChecksumSync(id, checksum) }
        }
        notifyTransfersChanged()
    }

    fun reloadPreferences(context: Context) {
        initEnginesIfNeeded(context)
        val appCtx = context.applicationContext
        val effective = DownloadPreferencesManager.getEffectiveGlobalSpeedLimitBps(appCtx)
        globalSpeedLimiter.setLimitBytesPerSec(effective)
        torrentEngine?.setDownloadSpeedLimit(effective)
        constraintMonitor?.recheckNow()
        processQueue(appCtx)
    }

    // ── Scheduler Callbacks ─────────────────────────────────────────────────

    fun applyScheduleWindowStart(context: Context) {
        initEnginesIfNeeded(context)
        val appCtx = context.applicationContext
        mainHandler.post {
            val blockReason = constraintMonitor?.evaluateCurrentBlockReason()
            val torrentReady = isTorrentEngineReady()
            for (item in transfers) {
                if (item.state == TransferState.SCHEDULED || item.state == TransferState.PAUSED) {
                    if (item.type != TransferType.DIRECT_HTTP && !torrentReady) {
                        continue
                    }
                    if (blockReason != null) {
                        item.state = blockReason.toTransferState()
                        persistItemAsync(item)
                    } else if (item.type == TransferType.DIRECT_HTTP) {
                        item.state = TransferState.QUEUED
                        persistItemAsync(item)
                    } else {
                        resumeOrReattachTorrent(appCtx, item, isForceRecheck = false)
                    }
                }
            }
            notifyTransfersChanged()
            processQueue(appCtx)
        }
    }

    fun applyScheduleWindowStop(context: Context) {
        initEnginesIfNeeded(context)
        mainHandler.post {
            for (item in transfers) {
                if (item.state == TransferState.DOWNLOADING ||
                    item.state == TransferState.QUEUED ||
                    item.state == TransferState.CHECKING
                ) {
                    cancelPendingRetry(item.id)
                    activeRecheckCancellations.remove(item.id)?.set(true)
                    item.state = TransferState.SCHEDULED
                    item.speedBytesPerSec = 0L
                    item.etaSeconds = 0L
                    item.activeConnections = 0
                    if (item.type == TransferType.DIRECT_HTTP) {
                        httpEngine?.pause(item.id)
                    } else {
                        torrentEngine?.pause(item.id)
                    }
                    persistItemAsync(item)
                }
            }
            notifyTransfersChanged()
            checkServiceState(context.applicationContext)
        }
    }

    // ── Queue & Constraint Orchestration ────────────────────────────────────

    private fun processQueue(context: Context, forceResetId: String? = null) {
        val blockReason = constraintMonitor?.evaluateCurrentBlockReason()
        if (blockReason != null) {
            return
        }

        val maxConcurrent = DownloadPreferencesManager.getMaxConcurrentDownloads(context)
        var activeCount = transfers.count { it.state == TransferState.DOWNLOADING }
        if (activeCount >= maxConcurrent) return

        val queuedHttp = transfers
            .filter { it.type == TransferType.DIRECT_HTTP && it.state == TransferState.QUEUED && !pendingRetries.containsKey(it.id) }
            .sortedWith(compareByDescending<TransferItem> { it.priority.level }.thenBy { it.queueOrder }.thenBy { it.createdAt })

        for (item in queuedHttp) {
            if (activeCount >= maxConcurrent) break
            launchHttpItem(context, item, allowReset = (item.id == forceResetId))
            activeCount++
        }
    }

    private fun launchHttpItem(context: Context, item: TransferItem, allowReset: Boolean) {
        item.state = TransferState.DOWNLOADING
        item.errorMessage = null
        item.startTimeMillis = System.currentTimeMillis()
        persistItemAsync(item)
        notifyTransfersChanged()

        val headers = DownloadCredentialStore.decryptHeaders(item.encryptedHeadersJson)
        val defaultUa = DownloadPreferencesManager.resolveDefaultUserAgent(context)
        val minSplit = DownloadPreferencesManager.getMinSplitSizeBytes(context)

        val request = HttpDownloadEngine.HttpDownloadRequest(
            id = item.id,
            url = item.sourceUriOrUrl,
            destinationDir = item.targetFolder,
            customFileName = if (item.hasExplicitFileName) item.title else null,
            requestedSegments = item.segmentCount,
            minSplitSizeBytes = minSplit,
            headers = headers,
            defaultUserAgent = defaultUa,
            perDownloadSpeedLimitBps = item.speedLimitBytesPerSec,
            savedEtag = item.etag,
            savedLastModified = item.lastModified,
            existingTotalBytes = item.totalBytes,
            existingSupportsRange = item.supportsRange,
            existingSegments = item.segments,
            allowResetOnValidatorMismatch = allowReset
        )

        httpEngine?.startOrResumeDownload(request, globalSpeedLimiter)
        startServiceIfNeeded(context)
    }

    private fun handleConstraintChange(
        context: Context,
        blockReason: DownloadConstraintMonitor.BlockReason?
    ) {
        if (blockReason != null) {
            var changed = false
            val targetState = blockReason.toTransferState()
            for (item in transfers) {
                if (item.state == TransferState.DOWNLOADING) {
                    cancelPendingRetry(item.id)
                    item.state = targetState
                    item.speedBytesPerSec = 0L
                    item.etaSeconds = 0L
                    item.activeConnections = 0
                    if (item.type == TransferType.DIRECT_HTTP) {
                        httpEngine?.pause(item.id)
                    } else {
                        torrentEngine?.pause(item.id)
                    }
                    persistItemAsync(item)
                    changed = true
                }
            }
            if (changed) {
                notifyTransfersChanged()
                checkServiceState(context)
            }
        } else {
            var resumedAny = false
            val torrentReady = isTorrentEngineReady()
            for (item in transfers) {
                if (item.isConstraintQueued()) {
                    if (item.type == TransferType.DIRECT_HTTP) {
                        item.state = TransferState.QUEUED
                        persistItemAsync(item)
                        resumedAny = true
                    } else if (torrentReady) {
                        if (resumeOrReattachTorrent(context, item, isForceRecheck = false)) {
                            resumedAny = true
                        }
                    }
                }
            }
            if (resumedAny) {
                notifyTransfersChanged()
                processQueue(context)
            }
        }
    }

    private fun scheduleRetry(context: Context, id: String, delayMs: Long) {
        cancelPendingRetry(id)
        val runnable = Runnable {
            pendingRetries.remove(id)
            val item = transfers.find { it.id == id } ?: return@Runnable
            if (item.state == TransferState.QUEUED) {
                processQueue(context)
            }
        }
        pendingRetries[id] = runnable
        mainHandler.postDelayed(runnable, delayMs)
    }

    private fun cancelPendingRetry(id: String) {
        pendingRetries.remove(id)?.let { mainHandler.removeCallbacks(it) }
    }

    private fun retryBackoffMs(attempt: Int): Long = when (attempt) {
        1 -> 5_000L
        2 -> 15_000L
        3 -> 45_000L
        else -> 60_000L
    }

    private fun cleanupIncompleteFiles(item: TransferItem) {
        try {
            val baseCanonical = item.targetFolder.canonicalFile
            val candidates = listOf(
                File(baseCanonical, item.title),
                File(baseCanonical, "${item.title}${HttpDownloadEngine.PART_SUFFIX}"),
                File(baseCanonical, "${item.title}.part"),
                File(baseCanonical, ".${item.title}.parts")
            )
            for (file in candidates) {
                val canonical = file.canonicalFile
                if (!canonical.toPath().startsWith(baseCanonical.toPath())) continue
                if (canonical.exists()) {
                    if (canonical.isDirectory) canonical.deleteRecursively() else canonical.delete()
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to clean up incomplete files for ${item.title}", e)
        }
    }

    // ── Service Lifecycle & Timeout ─────────────────────────────────────────

    private fun startServiceIfNeeded(context: Context) {
        val hasActive = transfers.any {
            it.state == TransferState.DOWNLOADING || it.state == TransferState.CHECKING
        }
        if (!hasActive) return
        startDownloadService(context)
    }

    /**
     * Starts [DownloadService] using the same foreground-detection and fallback pattern
     * as TransferService: defaults to foreground if ProcessLifecycleOwner throws, tries
     * startService() first when foreground, and handles ForegroundServiceStartNotAllowedException
     * explicitly on Android 12+ (e.g., when triggered from DownloadScheduleWorker or
     * DownloadConstraintMonitor in the background).
     */
    private fun startDownloadService(context: Context) {
        val appCtx = context.applicationContext
        val serviceIntent = Intent(appCtx, DownloadService::class.java)
        val isInForeground = try {
            ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
        } catch (_: Exception) {
            true
        }
        try {
            if (isInForeground) {
                appCtx.startService(serviceIntent)
            } else {
                ContextCompat.startForegroundService(appCtx, serviceIntent)
            }
        } catch (e: Exception) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && e is android.app.ForegroundServiceStartNotAllowedException) {
                Log.w(TAG, "DownloadService startForegroundService not allowed in background: ${e.message}")
                return
            }
            if (isInForeground) {
                try {
                    ContextCompat.startForegroundService(appCtx, serviceIntent)
                } catch (fallbackEx: Exception) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                        fallbackEx is android.app.ForegroundServiceStartNotAllowedException
                    ) {
                        Log.w(TAG, "DownloadService fallback startForegroundService not allowed in background: ${fallbackEx.message}")
                    } else {
                        Log.w(TAG, "Unable to start DownloadService (fallback): ${fallbackEx.message}")
                    }
                }
            } else {
                Log.w(TAG, "Unable to start DownloadService: ${e.message}")
            }
        }
    }

    private fun checkServiceState(@Suppress("UNUSED_PARAMETER") context: Context) {
        // Intentional no-op: DownloadService observes TransferUpdateListener.onTransfersChanged()
        // and schedules its own delayed idle stop (scheduleStopIfIdle). Calling stopService()
        // directly here can race an in-flight startForegroundService() call and trigger
        // RemoteServiceException$ForegroundServiceDidNotStartInTimeException on Android 8–14.
    }

    fun onServiceTimeout() {
        mainHandler.post {
            for (item in transfers) {
                if (item.state == TransferState.DOWNLOADING || item.state == TransferState.CHECKING) {
                    activeRecheckCancellations.remove(item.id)?.set(true)
                    item.state = TransferState.PAUSED
                    item.speedBytesPerSec = 0L
                    item.etaSeconds = 0L
                    item.activeConnections = 0
                    item.errorMessage = "Paused: Android 6-hour execution limit reached"
                    if (item.type == TransferType.DIRECT_HTTP) {
                        httpEngine?.pause(item.id)
                    } else {
                        torrentEngine?.pause(item.id)
                    }
                    persistItemAsync(item)
                }
            }
            notifyTransfersChanged()
            appContext?.let { checkServiceState(it) }
        }
    }

    // ── Room Persistence Helpers ────────────────────────────────────────────

    private fun persistItemAsync(item: TransferItem) {
        val ctx = appContext ?: return
        val entity = item.toEntity()
        dbExecutor.execute {
            runCatching { DownloadDatabase.getInstance(ctx).downloadDao().upsertDownloadSync(entity) }
        }
    }

    private fun persistItemAndSegmentsAsync(
        item: TransferItem,
        segments: List<SegmentSplitter.SegmentState>
    ) {
        val ctx = appContext ?: return
        val entity = item.toEntity()
        val segEntities = segments.map { seg ->
            DownloadSegmentEntity(
                downloadId = item.id,
                segmentIndex = seg.index,
                startByte = seg.startByte,
                endByte = seg.endByte,
                downloadedBytes = seg.downloadedBytes,
                status = seg.status.name
            )
        }
        dbExecutor.execute {
            runCatching {
                val dao = DownloadDatabase.getInstance(ctx).downloadDao()
                dao.upsertDownloadSync(entity)
                dao.replaceSegmentsSync(item.id, segEntities)
            }
        }
    }

    private fun deleteItemAsync(id: String) {
        val ctx = appContext ?: return
        dbExecutor.execute {
            runCatching { DownloadDatabase.getInstance(ctx).downloadDao().deleteDownloadByIdSync(id) }
        }
    }

    private fun TransferItem.toEntity(): DownloadEntity = DownloadEntity(
        id = id,
        title = title,
        type = type.name,
        url = sourceUriOrUrl,
        targetFolderPath = targetFolder.absolutePath,
        fileName = title,
        category = category,
        state = state.name,
        priority = priority.level,
        queueOrder = queueOrder,
        totalBytes = totalBytes,
        downloadedBytes = downloadedBytes,
        supportsRange = supportsRange,
        etag = etag,
        lastModified = lastModified,
        segmentCount = segmentCount,
        speedLimitBytesPerSec = speedLimitBytesPerSec,
        encryptedHeadersJson = encryptedHeadersJson,
        expectedChecksum = expectedChecksum,
        expectedChecksumAlgo = expectedChecksumAlgo,
        computedChecksum = computedChecksum,
        retryCount = retryCount,
        errorMessage = errorMessage,
        errorHistoryJson = if (errorHistory.isEmpty()) null else gson.toJson(errorHistory),
        createdAt = createdAt,
        updatedAt = System.currentTimeMillis(),
        completedAt = completedAt,
        torrentFilePriorities = torrentFilePriorities?.joinToString(",")
    )

    private fun parseTorrentPriorities(raw: String?): List<Int>? {
        if (raw.isNullOrBlank()) return null
        return raw.split(",").mapNotNull { it.trim().toIntOrNull() }.takeIf { it.isNotEmpty() }
    }

    private fun safeTorrentMetadataFile(context: Context, id: String): File? {
        val safeId = id.replace(Regex("[^A-Za-z0-9._-]"), "_").trim('.')
        if (safeId.isEmpty()) return null
        val dir = File(context.filesDir, "torrents").apply { mkdirs() }.canonicalFile
        val candidate = File(dir, "$safeId.torrent").canonicalFile
        return if (candidate.toPath().startsWith(dir.toPath())) candidate else null
    }

    private fun persistTorrentMetadataFile(context: Context, id: String, sourceFile: File): File {
        val dest = safeTorrentMetadataFile(context, id) ?: return sourceFile
        val tmp = File(dest.parentFile, "${dest.name}.tmp")
        return try {
            if (sourceFile.canonicalFile != dest.canonicalFile && sourceFile.exists()) {
                sourceFile.copyTo(tmp, overwrite = true)
                if (dest.exists()) dest.delete()
                if (!tmp.renameTo(dest)) {
                    tmp.copyTo(dest, overwrite = true)
                    tmp.delete()
                }
            }
            if (dest.exists() && dest.length() > 0L) dest else sourceFile
        } catch (e: Exception) {
            runCatching { if (tmp.exists()) tmp.delete() }
            Log.w(TAG, "Failed to persist torrent metadata for $id; using source path", e)
            sourceFile
        }
    }

    private fun resolvePersistedTorrentFile(context: Context, item: TransferItem): File? {
        val direct = File(item.sourceUriOrUrl)
        if (direct.exists() && direct.isFile && direct.length() > 0L) {
            return direct
        }
        val persisted = safeTorrentMetadataFile(context, item.id)
        if (persisted != null && persisted.exists() && persisted.isFile && persisted.length() > 0L) {
            item.sourceUriOrUrl = persisted.absolutePath
            return persisted
        }
        return null
    }

    private fun deletePersistedTorrentFile(context: Context, id: String) {
        runCatching {
            val file = safeTorrentMetadataFile(context, id)
            if (file != null && file.exists()) file.delete()
        }
    }

    private fun DownloadSegmentEntity.toSegmentState(): SegmentSplitter.SegmentState =
        SegmentSplitter.SegmentState(
            index = segmentIndex,
            startByte = startByte,
            endByte = endByte,
            downloadedBytes = downloadedBytes,
            status = runCatching { SegmentSplitter.SegmentStatus.valueOf(status) }
                .getOrDefault(SegmentSplitter.SegmentStatus.PAUSED)
        )

    private fun DownloadConstraintMonitor.BlockReason.toTransferState(): TransferState = when (this) {
        DownloadConstraintMonitor.BlockReason.WAITING_WIFI -> TransferState.QUEUED_WIFI
        DownloadConstraintMonitor.BlockReason.WAITING_CHARGING -> TransferState.QUEUED_CHARGING
        DownloadConstraintMonitor.BlockReason.WAITING_BATTERY -> TransferState.QUEUED_BATTERY
        DownloadConstraintMonitor.BlockReason.WAITING_ROAMING -> TransferState.QUEUED_ROAMING
    }

    private fun appendErrorHistory(item: TransferItem, error: String) {
        val ts = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
        item.errorHistory.add(0, "[$ts] $error")
        while (item.errorHistory.size > 10) {
            item.errorHistory.removeAt(item.errorHistory.lastIndex)
        }
    }

    private fun parseErrorHistory(json: String?): MutableList<String> {
        if (json.isNullOrBlank()) return mutableListOf()
        return try {
            val type = object : TypeToken<MutableList<String>>() {}.type
            gson.fromJson(json, type) ?: mutableListOf()
        } catch (_: Exception) {
            mutableListOf()
        }
    }

    private fun extractDisplayNameFromMagnet(magnetUri: String): String? {
        return try {
            val uri = Uri.parse(magnetUri)
            uri.getQueryParameter("dn")?.takeIf { it.isNotBlank() }
        } catch (_: Exception) {
            null
        }
    }

    private fun notifyTransfersChanged() {
        for (l in listeners) l.onTransfersChanged()
    }

    private fun notifyProgress(item: TransferItem) {
        for (l in listeners) l.onTransferProgress(item)
    }

    private fun notifyPreflightFailed(
        item: TransferItem,
        result: StoragePreflightValidator.ValidationResult
    ) {
        for (l in listeners) l.onPreflightFailed(item, result)
    }
}
