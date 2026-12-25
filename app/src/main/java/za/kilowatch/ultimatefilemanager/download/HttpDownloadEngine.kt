package za.kilowatch.ultimatefilemanager.download

import android.content.Context
import android.media.MediaScannerConnection
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * Multi-segment parallel HTTP/HTTPS download engine featuring:
 * - Server capability probing (`Content-Disposition`, `Accept-Ranges`, `ETag`, `Last-Modified`)
 * - Configurable 1–16 parallel worker connections with dynamic work-stealing ([SegmentSplitter])
 * - Transparent single-stream fallback when byte ranges or Content-Length are unavailable
 * - Partial file isolation (`<file>.ufmpart`) with atomic rename on completion
 * - Live global & per-download token-bucket throttling ([DownloadSpeedLimiter])
 * - Cross-origin redirect credential stripping ([DownloadCredentialStore])
 * - Graceful HTTP 429/503 worker scale-down and ETag/416 resume safety validation
 *
 * Accepts a nullable [context] and avoids `android.util.Log` so it is directly testable
 * in pure JVM JUnit tests against a local loopback HTTP server.
 */
class HttpDownloadEngine(
    private val context: Context?,
    private val logger: ((String) -> Unit)? = null
) {

    data class HttpDownloadRequest(
        val id: String,
        val url: String,
        val destinationDir: File,
        val customFileName: String? = null,
        val requestedSegments: Int = DownloadPreferencesManager.DEFAULT_SEGMENTS,
        val minSplitSizeBytes: Long = DownloadPreferencesManager.DEFAULT_MIN_SPLIT_SIZE_BYTES,
        val headers: DownloadCredentialStore.HttpRequestHeaders = DownloadCredentialStore.HttpRequestHeaders(),
        val defaultUserAgent: String = DownloadPreferencesManager.UA_DEFAULT,
        val perDownloadSpeedLimitBps: Long = 0L,
        val savedEtag: String? = null,
        val savedLastModified: String? = null,
        val existingTotalBytes: Long = -1L,
        val existingSupportsRange: Boolean = false,
        val existingSegments: List<SegmentSplitter.SegmentState> = emptyList(),
        val allowResetOnValidatorMismatch: Boolean = false
    )

    data class ProbeResult(
        val finalUrl: String,
        val fileName: String?,
        val totalBytes: Long,
        val supportsRange: Boolean,
        val etag: String?,
        val lastModified: String?,
        val httpCode: Int
    )

    interface HttpListener {
        fun onHttpProbed(
            id: String,
            fileName: String,
            totalBytes: Long,
            supportsRange: Boolean,
            etag: String?,
            lastModified: String?
        )

        fun onHttpProgress(
            id: String,
            progressPercent: Int,
            downloadSpeedBytesPerSec: Long,
            etaSeconds: Long,
            downloadedBytes: Long,
            activeConnections: Int,
            segments: List<SegmentSplitter.SegmentState>
        )

        fun onHttpSegmentsCheckpoint(
            id: String,
            segments: List<SegmentSplitter.SegmentState>,
            downloadedBytes: Long
        )

        fun onHttpFinished(id: String, file: File)

        fun onHttpError(
            id: String,
            error: String,
            httpCode: Int = -1,
            isRetryable: Boolean = true,
            isValidatorMismatch: Boolean = false
        )
    }

    var listener: HttpListener? = null

    private val activeTasks = ConcurrentHashMap<String, ActiveTask>()

    private class ActiveTask(
        val request: HttpDownloadRequest,
        val perDownloadLimiter: DownloadSpeedLimiter,
        val globalLimiter: DownloadSpeedLimiter?,
        val isPaused: AtomicBoolean = AtomicBoolean(false),
        val isCancelled: AtomicBoolean = AtomicBoolean(false),
        val stopFlag: AtomicBoolean = AtomicBoolean(false),
        val deleteOnCancel: AtomicBoolean = AtomicBoolean(false),
        val activeConnections: AtomicInteger = AtomicInteger(0),
        val bytesSinceLastTick: AtomicLong = AtomicLong(0L),
        val openConnections: MutableSet<HttpURLConnection> = ConcurrentHashMap.newKeySet(),
        val coordinatorLock: Any = Any(),
        val segments: MutableList<SegmentSplitter.SegmentState> = mutableListOf(),
        @Volatile var targetFile: File = File(request.destinationDir, "download"),
        @Volatile var partFile: File = File(request.destinationDir, "download.ufmpart"),
        @Volatile var totalBytes: Long = request.existingTotalBytes,
        @Volatile var supportsRange: Boolean = request.existingSupportsRange,
        @Volatile var coordinatorThread: Thread? = null
    ) {
        fun shouldStop(): Boolean = isPaused.get() || isCancelled.get()

        fun disconnectAll() {
            for (conn in openConnections) {
                try {
                    conn.disconnect()
                } catch (_: Exception) {
                }
            }
            openConnections.clear()
        }

        fun snapshotSegments(): List<SegmentSplitter.SegmentState> {
            synchronized(coordinatorLock) {
                return segments.map { it.copy() }
            }
        }

        fun totalDownloaded(): Long {
            synchronized(coordinatorLock) {
                return segments.sumOf { it.downloadedBytes }
            }
        }
    }

    fun startOrResumeDownload(
        request: HttpDownloadRequest,
        globalLimiter: DownloadSpeedLimiter? = null
    ) {
        // If already running, ignore duplicate start
        if (activeTasks.containsKey(request.id)) return

        val perItemLimiter = DownloadSpeedLimiter(request.perDownloadSpeedLimitBps)
        val task = ActiveTask(
            request = request,
            perDownloadLimiter = perItemLimiter,
            globalLimiter = globalLimiter
        )
        activeTasks[request.id] = task

        val thread = Thread({
            runCoordinator(task)
        }, "HttpCoordinator-${request.id.take(8)}")
        task.coordinatorThread = thread
        thread.start()
    }

    fun updatePerDownloadSpeedLimit(id: String, bytesPerSec: Long) {
        activeTasks[id]?.perDownloadLimiter?.setLimitBytesPerSec(bytesPerSec)
    }

    fun pause(id: String) {
        val task = activeTasks[id] ?: return
        task.isPaused.set(true)
        task.stopFlag.set(true)
        task.disconnectAll()
    }

    fun cancel(id: String, deleteFile: Boolean = true) {
        val task = activeTasks[id]
        if (task != null) {
            task.deleteOnCancel.set(deleteFile)
            task.isCancelled.set(true)
            task.stopFlag.set(true)
            task.disconnectAll()
        }
    }

    fun isRunning(id: String): Boolean = activeTasks.containsKey(id)

    /**
     * Probes the remote server using HEAD (falling back to GET `Range: bytes=0-0` if HEAD is
     * unsupported or omits length/range headers).
     */
    fun probeUrl(
        urlString: String,
        headers: DownloadCredentialStore.HttpRequestHeaders = DownloadCredentialStore.HttpRequestHeaders(),
        defaultUserAgent: String = DownloadPreferencesManager.UA_DEFAULT
    ): ProbeResult {
        // 1. Try HEAD first
        val headConn = openConnectionWithRedirects(
            initialUrl = urlString,
            method = "HEAD",
            rangeHeader = null,
            headers = headers,
            defaultUserAgent = defaultUserAgent
        )
        try {
            val code = headConn.connection.responseCode
            val contentLength = headConn.connection.contentLengthLong
            val acceptRanges = headConn.connection.getHeaderField("Accept-Ranges")
            val etag = headConn.connection.getHeaderField("ETag")
            val lastModified = headConn.connection.getHeaderField("Last-Modified")
            val cdName = SegmentSplitter.parseContentDispositionFileName(
                headConn.connection.getHeaderField("Content-Disposition")
            )
            val headSupportsRange = acceptRanges?.equals("bytes", ignoreCase = true) == true

            if (code in 200..299 && (contentLength > 0L || headSupportsRange)) {
                return ProbeResult(
                    finalUrl = headConn.finalUrl,
                    fileName = cdName,
                    totalBytes = contentLength,
                    supportsRange = headSupportsRange && contentLength > 0L,
                    etag = etag,
                    lastModified = lastModified,
                    httpCode = code
                )
            }

            if (code == 401 || code == 403 || code == 404 || code == 410) {
                return ProbeResult(
                    finalUrl = headConn.finalUrl,
                    fileName = cdName,
                    totalBytes = -1L,
                    supportsRange = false,
                    etag = etag,
                    lastModified = lastModified,
                    httpCode = code
                )
            }
        } finally {
            headConn.connection.disconnect()
        }

        // 2. Fallback: GET with Range: bytes=0-0
        val rangeConn = openConnectionWithRedirects(
            initialUrl = urlString,
            method = "GET",
            rangeHeader = "bytes=0-0",
            headers = headers,
            defaultUserAgent = defaultUserAgent
        )
        try {
            val code = rangeConn.connection.responseCode
            val etag = rangeConn.connection.getHeaderField("ETag")
            val lastModified = rangeConn.connection.getHeaderField("Last-Modified")
            val cdName = SegmentSplitter.parseContentDispositionFileName(
                rangeConn.connection.getHeaderField("Content-Disposition")
            )
            val contentRange = rangeConn.connection.getHeaderField("Content-Range")
            val parsedTotalFromRange = parseTotalFromContentRange(contentRange)

            return when (code) {
                HttpURLConnection.HTTP_PARTIAL -> ProbeResult(
                    finalUrl = rangeConn.finalUrl,
                    fileName = cdName,
                    totalBytes = parsedTotalFromRange ?: rangeConn.connection.contentLengthLong,
                    supportsRange = (parsedTotalFromRange ?: -1L) > 0L,
                    etag = etag,
                    lastModified = lastModified,
                    httpCode = code
                )
                HttpURLConnection.HTTP_OK -> ProbeResult(
                    finalUrl = rangeConn.finalUrl,
                    fileName = cdName,
                    totalBytes = rangeConn.connection.contentLengthLong,
                    supportsRange = false,
                    etag = etag,
                    lastModified = lastModified,
                    httpCode = code
                )
                else -> ProbeResult(
                    finalUrl = rangeConn.finalUrl,
                    fileName = cdName,
                    totalBytes = -1L,
                    supportsRange = false,
                    etag = etag,
                    lastModified = lastModified,
                    httpCode = code
                )
            }
        } finally {
            rangeConn.connection.disconnect()
        }
    }

    private fun runCoordinator(task: ActiveTask) {
        val req = task.request
        try {
            val probe = probeUrl(req.url, req.headers, req.defaultUserAgent)
            if (task.shouldStop()) {
                handleStopped(task)
                return
            }

            if (probe.httpCode == 401 || probe.httpCode == 403 || probe.httpCode == 404 || probe.httpCode == 410) {
                listener?.onHttpError(
                    id = req.id,
                    error = "HTTP ${probe.httpCode}",
                    httpCode = probe.httpCode,
                    isRetryable = false,
                    isValidatorMismatch = false
                )
                return
            }
            if (probe.httpCode !in 200..299 && probe.httpCode != 416) {
                listener?.onHttpError(
                    id = req.id,
                    error = "HTTP ${probe.httpCode}",
                    httpCode = probe.httpCode,
                    isRetryable = probe.httpCode >= 500 || probe.httpCode == 429,
                    isValidatorMismatch = false
                )
                return
            }

            // Resolve safe destination filename
            val resolvedName = SegmentSplitter.sanitizeFileName(req.customFileName)
                ?: probe.fileName
                ?: HttpDownloadUrlExtractor.extractSafeFileName(probe.finalUrl)

            if (!req.destinationDir.exists()) {
                req.destinationDir.mkdirs()
            }
            val destCanonical = req.destinationDir.canonicalFile
            val targetFile = File(destCanonical, resolvedName).canonicalFile
            val partFile = File(destCanonical, "$resolvedName$PART_SUFFIX").canonicalFile

            if (!targetFile.toPath().startsWith(destCanonical.toPath()) ||
                !partFile.toPath().startsWith(destCanonical.toPath())
            ) {
                listener?.onHttpError(
                    id = req.id,
                    error = "Security violation: destination directory escape prevented",
                    isRetryable = false
                )
                return
            }

            task.targetFile = targetFile
            task.partFile = partFile
            task.totalBytes = probe.totalBytes
            task.supportsRange = probe.supportsRange

            // Check resume compatibility if we have existing partial progress
            val hasPriorProgress = req.existingSegments.any { it.downloadedBytes > 0L } && partFile.exists()
            if (hasPriorProgress) {
                val validatorOk = SegmentSplitter.isResumeValidatorCompatible(
                    savedEtag = req.savedEtag,
                    savedLastModified = req.savedLastModified,
                    serverEtag = probe.etag,
                    serverLastModified = probe.lastModified
                )
                val sizeMismatch = req.existingTotalBytes > 0L &&
                    probe.totalBytes > 0L &&
                    req.existingTotalBytes != probe.totalBytes

                if ((!validatorOk || sizeMismatch) && !req.allowResetOnValidatorMismatch) {
                    listener?.onHttpError(
                        id = req.id,
                        error = "Remote file changed on server since transfer started",
                        httpCode = probe.httpCode,
                        isRetryable = false,
                        isValidatorMismatch = true
                    )
                    return
                }
            }

            listener?.onHttpProbed(
                id = req.id,
                fileName = resolvedName,
                totalBytes = probe.totalBytes,
                supportsRange = probe.supportsRange,
                etag = probe.etag,
                lastModified = probe.lastModified
            )

            // Initialize or restore segments
            val initialSegments = if (hasPriorProgress && probe.supportsRange && !req.allowResetOnValidatorMismatch) {
                req.existingSegments.map { seg ->
                    val restoredStatus = if (seg.status == SegmentSplitter.SegmentStatus.COMPLETED) {
                        SegmentSplitter.SegmentStatus.COMPLETED
                    } else {
                        SegmentSplitter.SegmentStatus.PENDING
                    }
                    seg.copy(status = restoredStatus)
                }
            } else {
                if (partFile.exists()) partFile.delete()
                SegmentSplitter.computeInitialSegments(
                    totalBytes = probe.totalBytes,
                    requestedSegments = req.requestedSegments,
                    minSplitSizeBytes = req.minSplitSizeBytes,
                    supportsRange = probe.supportsRange
                )
            }

            synchronized(task.coordinatorLock) {
                task.segments.clear()
                task.segments.addAll(initialSegments)
            }
            listener?.onHttpSegmentsCheckpoint(req.id, task.snapshotSegments(), task.totalDownloaded())

            // Pre-create .ufmpart file
            RandomAccessFile(partFile, "rw").use { raf ->
                if (probe.totalBytes > 0L && !hasPriorProgress) {
                    // Touch file without forcing huge zero-fill blocking on slow flash
                    raf.seek(0L)
                }
            }

            // Launch worker threads
            val pendingCount = initialSegments.count { it.status != SegmentSplitter.SegmentStatus.COMPLETED }
            val workerCount = if (probe.supportsRange && probe.totalBytes > 0L) {
                minOf(req.requestedSegments.coerceIn(1, DownloadPreferencesManager.MAX_SEGMENTS), maxOf(1, pendingCount))
            } else {
                1
            }

            val fatalError = AtomicReference<WorkerFailure?>(null)
            val fallbackSingleStream = AtomicBoolean(false)
            val latch = CountDownLatch(workerCount)

            // Progress ticker thread
            val tickerRunning = AtomicBoolean(true)
            val tickerThread = Thread({
                var lastTickMs = System.currentTimeMillis()
                var lastCheckpointMs = lastTickMs
                while (tickerRunning.get() && !task.shouldStop()) {
                    try {
                        Thread.sleep(PROGRESS_TICK_MS)
                    } catch (_: InterruptedException) {
                        break
                    }
                    if (!tickerRunning.get() || task.shouldStop()) break
                    val now = System.currentTimeMillis()
                    val dt = (now - lastTickMs).coerceAtLeast(1L)
                    val deltaBytes = task.bytesSinceLastTick.getAndSet(0L)
                    val speedBps = (deltaBytes * 1000L) / dt
                    val downloaded = task.totalDownloaded()
                    val total = task.totalBytes
                    val pct = if (total > 0L) ((downloaded * 100L) / total).toInt().coerceIn(0, 100) else 0
                    val eta = if (total > 0L && speedBps > 0L) ((total - downloaded).coerceAtLeast(0L)) / speedBps else 0L
                    val snapshot = task.snapshotSegments()

                    listener?.onHttpProgress(
                        id = req.id,
                        progressPercent = pct,
                        downloadSpeedBytesPerSec = speedBps,
                        etaSeconds = eta,
                        downloadedBytes = downloaded,
                        activeConnections = task.activeConnections.get(),
                        segments = snapshot
                    )

                    if (now - lastCheckpointMs >= CHECKPOINT_INTERVAL_MS) {
                        lastCheckpointMs = now
                        listener?.onHttpSegmentsCheckpoint(req.id, snapshot, downloaded)
                    }
                    lastTickMs = now
                }
            }, "HttpTicker-${req.id.take(8)}")
            tickerThread.start()

            for (w in 0 until workerCount) {
                Thread({
                    try {
                        runWorker(task, probe.finalUrl, fatalError, fallbackSingleStream)
                    } finally {
                        latch.countDown()
                    }
                }, "HttpWorker-${req.id.take(8)}-$w").start()
            }

            latch.await()
            tickerRunning.set(false)
            tickerThread.interrupt()

            // Handle single-stream fallback if server ignored Range header and returned 200 OK
            if (fallbackSingleStream.get() && !task.shouldStop() && fatalError.get() == null) {
                runSingleStreamFallback(task, probe.finalUrl, fatalError)
            }

            if (task.shouldStop()) {
                handleStopped(task)
                return
            }

            val failure = fatalError.get()
            if (failure != null) {
                listener?.onHttpSegmentsCheckpoint(req.id, task.snapshotSegments(), task.totalDownloaded())
                listener?.onHttpError(
                    id = req.id,
                    error = failure.message,
                    httpCode = failure.httpCode,
                    isRetryable = failure.isRetryable,
                    isValidatorMismatch = failure.isValidatorMismatch
                )
                return
            }

            // Verify all segments completed
            val allCompleted = synchronized(task.coordinatorLock) {
                task.segments.isNotEmpty() && task.segments.all { it.status == SegmentSplitter.SegmentStatus.COMPLETED }
            }
            if (!allCompleted) {
                listener?.onHttpSegmentsCheckpoint(req.id, task.snapshotSegments(), task.totalDownloaded())
                listener?.onHttpError(
                    id = req.id,
                    error = "Download incomplete",
                    isRetryable = true
                )
                return
            }

            // Atomic finalize: rename .ufmpart -> targetFile
            if (targetFile.exists()) {
                targetFile.delete()
            }
            val renamed = partFile.renameTo(targetFile)
            if (!renamed) {
                // Fallback copy + delete if rename fails across mount boundary
                partFile.copyTo(targetFile, overwrite = true)
                partFile.delete()
            }

            val finalSnapshot = task.snapshotSegments()
            listener?.onHttpSegmentsCheckpoint(req.id, finalSnapshot, targetFile.length())

            if (context != null) {
                try {
                    MediaScannerConnection.scanFile(
                        context.applicationContext,
                        arrayOf(targetFile.absolutePath),
                        null,
                        null
                    )
                } catch (_: Exception) {
                }
            }

            listener?.onHttpFinished(req.id, targetFile)
        } catch (e: Exception) {
            if (task.shouldStop()) {
                handleStopped(task)
            } else {
                logger?.invoke("Coordinator error for ${req.id}: ${e.message}")
                listener?.onHttpSegmentsCheckpoint(req.id, task.snapshotSegments(), task.totalDownloaded())
                listener?.onHttpError(
                    id = req.id,
                    error = e.message ?: "Network error",
                    isRetryable = e is IOException
                )
            }
        } finally {
            task.disconnectAll()
            activeTasks.remove(req.id)
        }
    }

    private fun runWorker(
        task: ActiveTask,
        downloadUrl: String,
        fatalError: AtomicReference<WorkerFailure?>,
        fallbackSingleStream: AtomicBoolean
    ) {
        val req = task.request
        while (!task.shouldStop() && fatalError.get() == null && !fallbackSingleStream.get()) {
            val segment = claimNextOrStealSegment(task) ?: break
            var conn: HttpURLConnection? = null
            var raf: RandomAccessFile? = null
            task.activeConnections.incrementAndGet()
            try {
                val rangeHeader = if (task.supportsRange && segment.endByte >= 0L) {
                    "bytes=${segment.currentOffset}-${segment.endByte}"
                } else {
                    null
                }

                val opened = openConnectionWithRedirects(
                    initialUrl = downloadUrl,
                    method = "GET",
                    rangeHeader = rangeHeader,
                    headers = req.headers,
                    defaultUserAgent = req.defaultUserAgent,
                    initialCrossOrigin = !DownloadCredentialStore.isSameOrigin(req.url, downloadUrl)
                )
                conn = opened.connection
                task.openConnections.add(conn)

                val code = conn.responseCode
                when {
                    code == 401 || code == 403 || code == 404 || code == 410 -> {
                        markSegmentStatus(task, segment, SegmentSplitter.SegmentStatus.PAUSED)
                        fatalError.compareAndSet(
                            null,
                            WorkerFailure("HTTP $code", code, isRetryable = false, isValidatorMismatch = false)
                        )
                        task.disconnectAll()
                        return
                    }
                    code == 416 -> {
                        markSegmentStatus(task, segment, SegmentSplitter.SegmentStatus.ERROR)
                        fatalError.compareAndSet(
                            null,
                            WorkerFailure("HTTP 416: Range not satisfiable", 416, isRetryable = false, isValidatorMismatch = true)
                        )
                        task.disconnectAll()
                        return
                    }
                    code == 429 || code == 503 -> {
                        // Graceful worker scale-down if other workers are still running
                        markSegmentStatus(task, segment, SegmentSplitter.SegmentStatus.PENDING)
                        if (task.activeConnections.get() > 1) {
                            return
                        }
                        fatalError.compareAndSet(
                            null,
                            WorkerFailure("HTTP $code: Server busy", code, isRetryable = true, isValidatorMismatch = false)
                        )
                        return
                    }
                    rangeHeader != null && code == HttpURLConnection.HTTP_OK -> {
                        // Server ignored Range header; fall back cleanly to single-stream download
                        markSegmentStatus(task, segment, SegmentSplitter.SegmentStatus.PENDING)
                        fallbackSingleStream.set(true)
                        task.disconnectAll()
                        return
                    }
                    code != HttpURLConnection.HTTP_PARTIAL && code != HttpURLConnection.HTTP_OK -> {
                        markSegmentStatus(task, segment, SegmentSplitter.SegmentStatus.ERROR)
                        fatalError.compareAndSet(
                            null,
                            WorkerFailure("HTTP $code", code, isRetryable = code >= 500, isValidatorMismatch = false)
                        )
                        return
                    }
                }

                raf = RandomAccessFile(task.partFile, "rw")
                raf.seek(segment.currentOffset)

                val input = conn.inputStream
                val buffer = ByteArray(BUFFER_SIZE)
                var read: Int

                while (!task.shouldStop() && fatalError.get() == null && !fallbackSingleStream.get()) {
                    // Check how many bytes remain in our (possibly work-stolen) segment
                    val maxToWrite: Long = synchronized(task.coordinatorLock) {
                        if (segment.endByte < 0L) Long.MAX_VALUE else (segment.endByte - segment.currentOffset + 1L)
                    }
                    if (maxToWrite <= 0L) {
                        break
                    }

                    val toRead = minOf(buffer.size.toLong(), maxToWrite).toInt()
                    read = input.read(buffer, 0, toRead)
                    if (read == -1) break

                    DownloadSpeedLimiter.acquireBoth(
                        bytes = read,
                        globalLimiter = task.globalLimiter,
                        perItemLimiter = task.perDownloadLimiter,
                        cancelled = task.stopFlag
                    )
                    if (task.shouldStop()) break

                    // Re-check endByte under lock in case work-stealing shrank it during read/sleep
                    val allowedWrite: Int = synchronized(task.coordinatorLock) {
                        if (segment.endByte < 0L) {
                            read
                        } else {
                            val rem = (segment.endByte - segment.currentOffset + 1L).coerceAtLeast(0L)
                            minOf(read.toLong(), rem).toInt()
                        }
                    }

                    if (allowedWrite > 0) {
                        raf.write(buffer, 0, allowedWrite)
                        synchronized(task.coordinatorLock) {
                            segment.downloadedBytes += allowedWrite
                        }
                        task.bytesSinceLastTick.addAndGet(allowedWrite.toLong())
                    }

                    val finishedRange = synchronized(task.coordinatorLock) {
                        segment.endByte >= 0L && segment.currentOffset > segment.endByte
                    }
                    if (finishedRange) break
                }

                if (task.shouldStop()) {
                    markSegmentStatus(task, segment, SegmentSplitter.SegmentStatus.PAUSED)
                    return
                }

                if (fallbackSingleStream.get()) {
                    return
                }

                val isComplete = synchronized(task.coordinatorLock) {
                    if (segment.endByte < 0L) {
                        true // Unknown-length stream reached EOF
                    } else {
                        segment.currentOffset > segment.endByte
                    }
                }

                if (isComplete) {
                    markSegmentStatus(task, segment, SegmentSplitter.SegmentStatus.COMPLETED)
                } else {
                    // Premature EOF before segment endByte
                    markSegmentStatus(task, segment, SegmentSplitter.SegmentStatus.ERROR)
                    fatalError.compareAndSet(
                        null,
                        WorkerFailure("Connection closed prematurely", -1, isRetryable = true, isValidatorMismatch = false)
                    )
                    return
                }
            } catch (e: Exception) {
                if (task.shouldStop() || fallbackSingleStream.get()) {
                    markSegmentStatus(task, segment, SegmentSplitter.SegmentStatus.PAUSED)
                    return
                }
                markSegmentStatus(task, segment, SegmentSplitter.SegmentStatus.ERROR)
                val isSpaceError = e.message?.contains("ENOSPC", ignoreCase = true) == true ||
                    e.message?.contains("No space left", ignoreCase = true) == true
                fatalError.compareAndSet(
                    null,
                    WorkerFailure(
                        message = if (isSpaceError) "Insufficient storage space" else (e.message ?: "Network error"),
                        httpCode = -1,
                        isRetryable = !isSpaceError,
                        isValidatorMismatch = false
                    )
                )
                return
            } finally {
                task.activeConnections.decrementAndGet()
                try {
                    raf?.close()
                } catch (_: Exception) {
                }
                if (conn != null) {
                    task.openConnections.remove(conn)
                    try {
                        conn.disconnect()
                    } catch (_: Exception) {
                    }
                }
            }
        }
    }

    private fun runSingleStreamFallback(
        task: ActiveTask,
        downloadUrl: String,
        fatalError: AtomicReference<WorkerFailure?>
    ) {
        val req = task.request
        task.supportsRange = false
        if (task.partFile.exists()) task.partFile.delete()

        val singleSegment = SegmentSplitter.SegmentState(
            index = 0,
            startByte = 0L,
            endByte = if (task.totalBytes > 0L) task.totalBytes - 1L else -1L,
            downloadedBytes = 0L,
            status = SegmentSplitter.SegmentStatus.ACTIVE
        )
        synchronized(task.coordinatorLock) {
            task.segments.clear()
            task.segments.add(singleSegment)
        }

        var conn: HttpURLConnection? = null
        var raf: RandomAccessFile? = null
        task.activeConnections.incrementAndGet()
        try {
            val opened = openConnectionWithRedirects(
                initialUrl = downloadUrl,
                method = "GET",
                rangeHeader = null,
                headers = req.headers,
                defaultUserAgent = req.defaultUserAgent,
                initialCrossOrigin = !DownloadCredentialStore.isSameOrigin(req.url, downloadUrl)
            )
            conn = opened.connection
            task.openConnections.add(conn)

            val code = conn.responseCode
            if (code != HttpURLConnection.HTTP_OK) {
                fatalError.set(WorkerFailure("HTTP $code", code, isRetryable = code >= 500, isValidatorMismatch = false))
                return
            }

            val len = conn.contentLengthLong
            if (len > 0L) {
                task.totalBytes = len
                synchronized(task.coordinatorLock) {
                    singleSegment.endByte = len - 1L
                }
            }

            raf = RandomAccessFile(task.partFile, "rw")
            val input = conn.inputStream
            val buffer = ByteArray(BUFFER_SIZE)
            var read: Int
            var lastTickMs = System.currentTimeMillis()
            var lastCheckpointMs = lastTickMs
            var bytesInWindow = 0L

            while (input.read(buffer).also { read = it } != -1) {
                if (task.shouldStop()) {
                    markSegmentStatus(task, singleSegment, SegmentSplitter.SegmentStatus.PAUSED)
                    return
                }
                DownloadSpeedLimiter.acquireBoth(read, task.globalLimiter, task.perDownloadLimiter, task.stopFlag)
                if (task.shouldStop()) {
                    markSegmentStatus(task, singleSegment, SegmentSplitter.SegmentStatus.PAUSED)
                    return
                }
                raf.write(buffer, 0, read)
                synchronized(task.coordinatorLock) {
                    singleSegment.downloadedBytes += read
                }
                bytesInWindow += read
                val now = System.currentTimeMillis()
                if (now - lastTickMs >= PROGRESS_TICK_MS) {
                    val speed = (bytesInWindow * 1000L) / (now - lastTickMs).coerceAtLeast(1L)
                    val downloaded = singleSegment.downloadedBytes
                    val total = task.totalBytes
                    val pct = if (total > 0L) ((downloaded * 100L) / total).toInt().coerceIn(0, 100) else 0
                    val eta = if (total > 0L && speed > 0L) ((total - downloaded).coerceAtLeast(0L)) / speed else 0L
                    listener?.onHttpProgress(req.id, pct, speed, eta, downloaded, 1, task.snapshotSegments())
                    lastTickMs = now
                    bytesInWindow = 0L
                }
                if (now - lastCheckpointMs >= CHECKPOINT_INTERVAL_MS) {
                    lastCheckpointMs = now
                    listener?.onHttpSegmentsCheckpoint(req.id, task.snapshotSegments(), singleSegment.downloadedBytes)
                }
            }

            markSegmentStatus(task, singleSegment, SegmentSplitter.SegmentStatus.COMPLETED)
        } catch (e: Exception) {
            if (!task.shouldStop()) {
                markSegmentStatus(task, singleSegment, SegmentSplitter.SegmentStatus.ERROR)
                fatalError.set(WorkerFailure(e.message ?: "Network error", -1, isRetryable = true, isValidatorMismatch = false))
            }
        } finally {
            task.activeConnections.decrementAndGet()
            try {
                raf?.close()
            } catch (_: Exception) {
            }
            if (conn != null) {
                task.openConnections.remove(conn)
                try {
                    conn.disconnect()
                } catch (_: Exception) {
                }
            }
        }
    }

    private fun claimNextOrStealSegment(task: ActiveTask): SegmentSplitter.SegmentState? {
        synchronized(task.coordinatorLock) {
            val pending = task.segments.firstOrNull { it.status == SegmentSplitter.SegmentStatus.PENDING }
            if (pending != null) {
                pending.status = SegmentSplitter.SegmentStatus.ACTIVE
                return pending
            }
            if (!task.supportsRange) return null
            val stolen = SegmentSplitter.stealLargestSegment(task.segments, task.request.minSplitSizeBytes)
            if (stolen != null) {
                stolen.status = SegmentSplitter.SegmentStatus.ACTIVE
                return stolen
            }
            return null
        }
    }

    private fun markSegmentStatus(
        task: ActiveTask,
        segment: SegmentSplitter.SegmentState,
        status: SegmentSplitter.SegmentStatus
    ) {
        synchronized(task.coordinatorLock) {
            segment.status = status
        }
    }

    private fun handleStopped(task: ActiveTask) {
        if (task.isCancelled.get()) {
            if (task.deleteOnCancel.get()) {
                try {
                    if (task.partFile.exists()) task.partFile.delete()
                } catch (_: Exception) {
                }
            }
        } else if (task.isPaused.get()) {
            synchronized(task.coordinatorLock) {
                for (seg in task.segments) {
                    if (seg.status == SegmentSplitter.SegmentStatus.ACTIVE) {
                        seg.status = SegmentSplitter.SegmentStatus.PAUSED
                    }
                }
            }
            listener?.onHttpSegmentsCheckpoint(task.request.id, task.snapshotSegments(), task.totalDownloaded())
        }
    }

    private data class OpenedConnection(
        val connection: HttpURLConnection,
        val finalUrl: String
    )

    private fun openConnectionWithRedirects(
        initialUrl: String,
        method: String,
        rangeHeader: String?,
        headers: DownloadCredentialStore.HttpRequestHeaders,
        defaultUserAgent: String,
        initialCrossOrigin: Boolean = false
    ): OpenedConnection {
        var currentUrl = initialUrl
        var redirects = 0
        var isCrossOrigin = initialCrossOrigin

        while (redirects <= MAX_REDIRECTS) {
            val url = URL(currentUrl)
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = method
                instanceFollowRedirects = false // Handle manually so we can strip creds on cross-origin
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
            }

            val effectiveHeaders = DownloadCredentialStore.buildEffectiveHeaders(
                headers = headers,
                defaultUserAgent = defaultUserAgent,
                isCrossOriginRedirect = isCrossOrigin
            )
            for ((key, value) in effectiveHeaders) {
                conn.setRequestProperty(key, value)
            }
            if (rangeHeader != null) {
                conn.setRequestProperty("Range", rangeHeader)
            }
            // Prevent transparent gzip inflation from breaking byte-range offsets
            conn.setRequestProperty("Accept-Encoding", "identity")

            conn.connect()
            val code = conn.responseCode
            if (code == HttpURLConnection.HTTP_MOVED_PERM ||
                code == HttpURLConnection.HTTP_MOVED_TEMP ||
                code == HttpURLConnection.HTTP_SEE_OTHER ||
                code == 307 || code == 308
            ) {
                val location = conn.getHeaderField("Location")
                conn.disconnect()
                if (location.isNullOrBlank()) {
                    throw IOException("Redirect ($code) missing Location header")
                }
                val nextUrl = if (location.startsWith("http://", true) || location.startsWith("https://", true)) {
                    location
                } else {
                    URL(url, location).toString()
                }
                if (!HttpDownloadUrlExtractor.isValidHttpUrl(nextUrl)) {
                    throw IOException("Blocked redirect to unsupported URL scheme")
                }
                if (!DownloadCredentialStore.isSameOrigin(initialUrl, nextUrl)) {
                    isCrossOrigin = true
                }
                currentUrl = nextUrl
                redirects++
                continue
            }

            return OpenedConnection(conn, currentUrl)
        }

        throw IOException("Too many HTTP redirects (>$MAX_REDIRECTS)")
    }

    private fun parseTotalFromContentRange(contentRange: String?): Long? {
        if (contentRange.isNullOrBlank()) return null
        val slash = contentRange.lastIndexOf('/')
        if (slash < 0 || slash >= contentRange.length - 1) return null
        val totalPart = contentRange.substring(slash + 1).trim()
        if (totalPart == "*") return null
        return totalPart.toLongOrNull()?.takeIf { it > 0L }
    }

    private data class WorkerFailure(
        val message: String,
        val httpCode: Int,
        val isRetryable: Boolean,
        val isValidatorMismatch: Boolean
    )

    companion object {
        const val PART_SUFFIX = ".ufmpart"
        private const val MAX_REDIRECTS = 5
        private const val CONNECT_TIMEOUT_MS = 25_000
        private const val READ_TIMEOUT_MS = 45_000
        private const val BUFFER_SIZE = 32 * 1024
        private const val PROGRESS_TICK_MS = 450L
        private const val CHECKPOINT_INTERVAL_MS = 1_500L
    }
}
