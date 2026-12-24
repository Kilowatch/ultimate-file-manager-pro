package za.kilowatch.ultimatefilemanager.network

import android.os.Looper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.apache.commons.net.ftp.FTP
import org.apache.commons.net.ftp.FTPClient
import org.apache.commons.net.ftp.FTPFile
import org.apache.commons.net.ftp.FTPReply
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import javax.net.ssl.SSLException

/**
 * Thin wrapper around Apache Commons Net FTPClient.
 * Uses passive mode (PASV) by default — works behind NAT and TV firewalls.
 * Connections are opened and closed per call.
 */
object FtpShareClient {

    private const val CONNECT_TIMEOUT_MS = 10_000
    private const val DATA_TIMEOUT_MS    = 0  // Infinite — large file transfers must not time out mid-stream

    // ── Read operations ───────────────────────────────────────────────────────

    fun listFiles(share: NetworkShare, remotePath: String): List<NetworkFile> {
        return withFtp(share) { ftp ->
            val path = joinPath(share.remotePath, remotePath)
            val files = listFilesRobust(ftp, path)
            files.filter { f ->
                val name = f.name
                name != null &&
                    name != "." &&
                    name != ".." &&
                    !name.contains('/') &&
                    !name.contains('\\') &&
                    name.none { it.code < 0x20 || it.code == 0x7F }
            }.map { f ->
                NetworkFile(
                    name         = f.name,
                    path         = joinPath(remotePath, f.name),
                    isDirectory  = f.isDirectory,
                    size         = f.size,
                    lastModified = f.timestamp?.timeInMillis ?: 0L
                )
            }
        }
    }

    /**
     * Lists directory entries cleanly without letting `LIST -a` mask primary TLS/data-channel errors:
     * 1. Prefer `MLSD` when the server advertises it via `FEAT`.
     * 2. Fall back to plain `LIST` (without `-a`), preserving any fatal TLS/data-channel error
     *    (`425`, `426`, `522`, `530`, `534`, `535`) so FileZilla Server's `550 invalid file name or path`
     *    for `LIST -a` never hides a `425` TLS session resumption error.
     * 3. Only probe `LIST -a` when plain `LIST` succeeded with 0 entries (to detect hidden dotfiles),
     *    ignoring any `LIST -a` error and returning the valid empty list.
     *
     * Never silently turns a failed reply into an empty list.
     */
    internal fun listFilesRobust(ftp: FTPClient, path: String): Array<FTPFile> {
        var primaryReplyCode = 0
        var primaryReplyString: String? = null

        val supportsMlsd = runCatching { ftp.hasFeature("MLSD") }.getOrDefault(false)
        if (supportsMlsd) {
            val mlsdResult = runCatching { ftp.mlistDir(path) }
            val mlsdEx = mlsdResult.exceptionOrNull()
            val code = ftp.replyCode
            val reply = ftp.replyString
            if (mlsdEx != null) {
                FtpTlsHelper.unwrapSpecialException(mlsdEx)?.let { throw it }
                if (mlsdEx is SSLException) throw mlsdEx
                if (isFatalDataChannelOrTlsError(code)) {
                    throw FtpTlsHelper.classifyFtpError(code, reply, mlsdEx)
                }
                if (FtpTlsHelper.isTlsSessionResumptionError(mlsdEx)) {
                    throw mlsdEx
                }
            }
            val mlsdFiles = mlsdResult.getOrNull()
            if (mlsdFiles != null && FTPReply.isPositiveCompletion(code)) {
                return mlsdFiles
            }
            if (isFatalDataChannelOrTlsError(code)) {
                throw FtpTlsHelper.classifyFtpError(code, reply)
            }
            if (code >= 400) {
                primaryReplyCode = code
                primaryReplyString = reply
            }
        }

        // Fallback 1: plain LIST (no -a flag)
        try {
            ftp.listHiddenFiles = false
            val plainFiles = ftp.listFiles(path)
            val plainCode = ftp.replyCode
            val plainReply = ftp.replyString
            if (plainFiles != null && FTPReply.isPositiveCompletion(plainCode)) {
                if (plainFiles.isNotEmpty()) return plainFiles
                // Optional probe for hidden dotfiles on Unix servers; ignore errors (e.g. FileZilla 550 for -a)
                ftp.listHiddenFiles = true
                val hiddenFiles = runCatching { ftp.listFiles(path) }.getOrNull()
                if (hiddenFiles != null && FTPReply.isPositiveCompletion(ftp.replyCode)) {
                    return hiddenFiles
                }
                return plainFiles
            }

            if (isFatalDataChannelOrTlsError(plainCode)) {
                throw FtpTlsHelper.classifyFtpError(plainCode, plainReply)
            }

            if (primaryReplyCode == 0 && plainCode >= 400) {
                primaryReplyCode = plainCode
                primaryReplyString = plainReply
            }

            // Fallback 2: LIST -a only when plain LIST failed with a non-fatal reply
            ftp.listHiddenFiles = true
            val hiddenFiles = ftp.listFiles(path)
            if (hiddenFiles != null && FTPReply.isPositiveCompletion(ftp.replyCode)) {
                return hiddenFiles
            }

            val finalCode = if (primaryReplyCode != 0) primaryReplyCode else ftp.replyCode
            val finalReply = if (primaryReplyCode != 0) primaryReplyString else ftp.replyString
            throw FtpTlsHelper.classifyFtpError(finalCode, finalReply)
        } finally {
            ftp.listHiddenFiles = false
        }
    }

    private fun isFatalDataChannelOrTlsError(replyCode: Int): Boolean =
        replyCode == 421 || replyCode == 425 || replyCode == 426 ||
            replyCode == 522 || replyCode == 530 || replyCode == 534 || replyCode == 535

    /** Query the server for the size of a single remote file. Returns null if unavailable. */
    fun getFileSize(share: NetworkShare, remotePath: String): Long? {
        return try {
            withFtp(share) { ftp ->
                val path = joinPath(share.remotePath, remotePath)
                val file = runCatching { ftp.mlistFile(path) }.getOrNull()
                if (file != null && file.isFile) {
                    file.size
                } else {
                    val files = ftp.listFiles(path)
                    if (files != null && files.isNotEmpty() && files[0].isFile) {
                        files[0].size
                    } else {
                        null
                    }
                }
            }
        } catch (e: FtpCertUntrustedException) {
            throw e
        } catch (e: FtpTlsRequiredException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    suspend fun uploadStream(share: NetworkShare, remotePath: String, inputStream: InputStream, totalSize: Long) {
        val ftp = buildClientOnIo(share)
        try {
            val path = joinPath(share.remotePath, remotePath)
            ftp.setFileType(FTP.BINARY_FILE_TYPE)

            val out = ftp.storeFileStream(path)
                ?: throw FtpTlsHelper.classifyFtpError(ftp.replyCode, ftp.replyString)

            out.use {
                za.kilowatch.ultimatefilemanager.util.CopyHelper.copy(inputStream, it, totalSize)
            }

            if (!ftp.completePendingCommand()) {
                throw FtpTlsHelper.classifyFtpError(ftp.replyCode, ftp.replyString)
            }
        } finally {
            runCatching { ftp.logout() }
            runCatching { ftp.disconnect() }
        }
    }

    suspend fun openInputStream(share: NetworkShare, remotePath: String, startOffset: Long = 0): InputStream {
        val (pooled, raw) = openDedicatedWithTls12Fallback(share) { ftp ->
            val path = joinPath(share.remotePath, remotePath)
            ftp.setFileType(FTP.BINARY_FILE_TYPE)

            // Performance: Use REST command to jump directly to any byte offset
            if (startOffset > 0) {
                ftp.setRestartOffset(startOffset)
            }

            ftp.retrieveFileStream(path)
                ?: throw FtpTlsHelper.classifyFtpError(ftp.replyCode, ftp.replyString)
        }
        val ftp = pooled.client
        return object : InputStream() {
            override fun read(): Int = raw.read()
            override fun read(b: ByteArray, off: Int, len: Int) = raw.read(b, off, len)
            override fun close() {
                runCatching { raw.close() }
                runCatching { ftp.completePendingCommand() }
                pooled.release()
            }
        }
    }

    /**
     * Downloads a file in parallel segments using multiple FTP connections with REST offset.
     * Writes directly to [destFile] via [java.nio.channels.FileChannel].
     * Returns true if parallel download succeeded, or false if not applicable.
     */
    suspend fun downloadFileParallel(
        share: NetworkShare,
        remotePath: String,
        destFile: java.io.File,
        totalSize: Long,
        threads: Int,
        onProgress: ((bytesCopied: Long, totalBytes: Long) -> Unit)? = null,
        onConnectionReady: ((AutoCloseable) -> Unit)? = null
    ): Boolean = withContext(Dispatchers.IO) {
        if (threads <= 1 || totalSize < 5 * 1024 * 1024) return@withContext false

        val fullPath = joinPath(share.remotePath, remotePath)
        val raf = java.io.RandomAccessFile(destFile, "rw")
        val channel = raf.channel
        val totalBytesCopied = java.util.concurrent.atomic.AtomicLong(0L)

        try {
            raf.setLength(totalSize)
            val actualThreads = threads.coerceIn(2, 8)
            val segmentSize = (totalSize + actualThreads - 1) / actualThreads
            coroutineScope {
                val jobs = (0 until actualThreads).map { index ->
                    val startOffset = index * segmentSize
                    if (startOffset >= totalSize) return@map null
                    val endOffset = minOf((index + 1) * segmentSize - 1, totalSize - 1)
                    val expectedBytes = endOffset - startOffset + 1

                    async(Dispatchers.IO) {
                        val pooled = FtpSessionPool.borrow(share, dedicated = true)
                        val ftp = pooled.client
                        onConnectionReady?.invoke(pooled)

                        try {
                            ftp.setFileType(FTP.BINARY_FILE_TYPE)
                            if (startOffset > 0) {
                                ftp.setRestartOffset(startOffset)
                            }
                            val stream = ftp.retrieveFileStream(fullPath)
                                ?: throw FtpTlsHelper.classifyFtpError(ftp.replyCode, ftp.replyString)

                            val buffer = ByteArray(256 * 1024)
                            var segmentRemaining = expectedBytes
                            var currentWriteOffset = startOffset

                            stream.use { input ->
                                while (segmentRemaining > 0) {
                                    ensureActive()
                                    val toRead = minOf(buffer.size.toLong(), segmentRemaining).toInt()
                                    val read = input.read(buffer, 0, toRead)
                                    if (read < 0) break

                                    val byteBuffer = java.nio.ByteBuffer.wrap(buffer, 0, read)
                                    var writtenTotal = 0
                                    while (byteBuffer.hasRemaining()) {
                                        writtenTotal += channel.write(byteBuffer, currentWriteOffset + writtenTotal)
                                    }

                                    currentWriteOffset += read
                                    segmentRemaining -= read
                                    val currentTotal = totalBytesCopied.addAndGet(read.toLong())
                                    onProgress?.invoke(currentTotal, totalSize)
                                }
                            }

                            if (segmentRemaining > 0) {
                                throw java.io.IOException("Incomplete segment $index: remaining $segmentRemaining bytes")
                            }

                            runCatching { ftp.completePendingCommand() }
                            pooled.release()
                        } catch (e: Exception) {
                            pooled.invalidate()
                            throw e
                        }
                    }
                }.filterNotNull()

                jobs.awaitAll()
            }

            channel.force(true)
            true
        } finally {
            runCatching { channel.close() }
            runCatching { raf.close() }
        }
    }

    fun openRandomAccessFile(share: NetworkShare, remotePath: String): IRandomAccessFile {
        val fileSize = getFileSize(share, remotePath)
            ?: throw IOException("Could not determine remote file size for $remotePath")
        return object : IRandomAccessFile {
            override var size = fileSize

            private var currentFtp: FTPClient? = null
            private var currentStream: InputStream? = null
            private var currentPosition: Long = -1L

            override fun read(offset: Long, buffer: ByteArray, length: Int): Int {
                if (offset >= size) return -1

                var retries = 0
                while (retries < 2) {
                    try {
                        var stream = currentStream
                        if (stream == null || offset != currentPosition) {
                            closeInternal()
                            val ftp = buildClient(share)
                            val fullPath = joinPath(share.remotePath, remotePath)
                            ftp.setRestartOffset(offset)
                            val opened = ftp.retrieveFileStream(fullPath)
                            if (opened == null) {
                                val err = FtpTlsHelper.classifyFtpError(ftp.replyCode, ftp.replyString)
                                runCatching { ftp.disconnect() }
                                throw err
                            }
                            currentFtp = ftp
                            currentStream = opened
                            currentPosition = offset
                            stream = opened
                        }

                        var totalRead = 0
                        while (totalRead < length) {
                            val rd = stream.read(buffer, totalRead, length - totalRead)
                            if (rd < 0) break
                            if (rd == 0) continue
                            totalRead += rd
                        }
                        
                        if (totalRead > 0) {
                            currentPosition += totalRead
                            return totalRead
                        } else {
                            return -1 // EOF
                        }
                    } catch (e: FtpCertUntrustedException) {
                        closeInternal()
                        throw e
                    } catch (e: FtpTlsRequiredException) {
                        closeInternal()
                        throw e
                    } catch (e: Exception) {
                        closeInternal()
                        retries++
                        if (retries >= 2) throw e
                    }
                }
                return -1
            }

            override fun write(offset: Long, buffer: ByteArray, length: Int): Int {
                return 0 // Unsupported
            }

            private fun closeInternal() {
                val ftp = currentFtp
                val stream = currentStream
                currentStream = null
                currentFtp = null
                currentPosition = -1L
                
                // Disconnect first to aggressively kill the underlying sockets.
                // If we call stream.close() while the socket is active, Commons Net 
                // will attempt to download the ENTIRE rest of the file to "cleanly" finish!
                runCatching { ftp?.disconnect() }
                runCatching { stream?.close() }
            }

            override fun close() {
                closeInternal()
            }
        }
    }

    // ── Write operations ──────────────────────────────────────────────────────

    /**
     * Opens a write stream to a remote file. Creates or overwrites it.
     * Closing the returned OutputStream also closes the FTP connection.
     */
    suspend fun openOutputStream(share: NetworkShare, remotePath: String): OutputStream {
        val (pooled, raw) = openDedicatedWithTls12Fallback(share) { ftp ->
            val fullPath = joinPath(share.remotePath, remotePath)
            za.kilowatch.ultimatefilemanager.util.GoRoLog.d("FtpClient", "OPEN OUTPUT STREAM fullPath: $fullPath (share.remotePath: ${share.remotePath}, remotePath: $remotePath)")
            ftp.setFileType(FTP.BINARY_FILE_TYPE)
            ftp.storeFileStream(fullPath)
                ?: throw FtpTlsHelper.classifyFtpError(ftp.replyCode, ftp.replyString)
        }
        val ftp = pooled.client
        return object : OutputStream() {
            override fun write(b: Int) = raw.write(b)
            override fun write(b: ByteArray, off: Int, len: Int) = raw.write(b, off, len)
            override fun flush() = raw.flush()
            override fun close() {
                var completionError: IOException? = null
                runCatching { raw.close() }
                val ok = runCatching { ftp.completePendingCommand() }.getOrElse { false }
                if (!ok) {
                    completionError = FtpTlsHelper.classifyFtpError(ftp.replyCode, ftp.replyString)
                }
                pooled.release()
                if (completionError != null) throw completionError
            }
        }
    }

    fun mkdir(share: NetworkShare, remotePath: String) {
        withFtp(share) { ftp ->
            val fullPath = joinPath(share.remotePath, remotePath)
            za.kilowatch.ultimatefilemanager.util.GoRoLog.d("FtpClient", "MKDIR fullPath: $fullPath (share.remotePath: ${share.remotePath}, remotePath: $remotePath)")
            if (!ftp.makeDirectory(fullPath))
                throw FtpTlsHelper.classifyFtpError(ftp.replyCode, ftp.replyString)
        }
    }

    fun deleteFile(share: NetworkShare, remotePath: String) {
        withFtp(share) { ftp ->
            val path = joinPath(share.remotePath, remotePath)
            if (!ftp.deleteFile(path))
                throw FtpTlsHelper.classifyFtpError(ftp.replyCode, ftp.replyString)
        }
    }

    fun deleteDir(share: NetworkShare, remotePath: String) {
        withFtp(share) { ftp ->
            val path = joinPath(share.remotePath, remotePath)
            // FTP only supports removeDirectory for empty dirs; recursion handled by caller
            if (!ftp.removeDirectory(path))
                throw FtpTlsHelper.classifyFtpError(ftp.replyCode, ftp.replyString)
        }
    }

    fun rename(share: NetworkShare, fromPath: String, toPath: String) {
        withFtp(share) { ftp ->
            val from = joinPath(share.remotePath, fromPath)
            val to   = joinPath(share.remotePath, toPath)
            if (!ftp.rename(from, to))
                throw FtpTlsHelper.classifyFtpError(ftp.replyCode, ftp.replyString)
        }
    }

    // ── Test ──────────────────────────────────────────────────────────────────

    /**
     * Non-throwing connection test safe for background workers (`SyncWorker`, `AdvancedSyncWorker`).
     * Returns null on success, or a descriptive error string on failure.
     */
    fun testConnection(share: NetworkShare): String? {
        return try {
            testConnectionStrict(share)
        } catch (e: FtpCertUntrustedException) {
            e.message ?: "Server TLS certificate is not trusted"
        } catch (e: FtpTlsRequiredException) {
            e.message ?: "Server requires SSL/TLS"
        }
    }

    /**
     * Strict connection test used by interactive UI (`NetworkShareEditActivity`).
     * Rethrows [FtpCertUntrustedException] and [FtpTlsRequiredException] so the UI can
     * launch the TOFU certificate dialog or show tailored TLS guidance.
     */
    fun testConnectionStrict(share: NetworkShare): String? {
        return try {
            withFtp(share) { ftp ->
                val path = share.remotePath.replace('\\', '/').ifBlank { "/" }
                listFilesRobust(ftp, path)
                null
            }
        } catch (e: FtpCertUntrustedException) {
            throw e
        } catch (e: FtpTlsRequiredException) {
            throw e
        } catch (e: Exception) {
            val unwrapped = FtpTlsHelper.unwrapSpecialException(e)
            if (unwrapped != null) throw unwrapped
            e.message ?: e.javaClass.simpleName
        }
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    private fun <T> withFtp(share: NetworkShare, block: (FTPClient) -> T): T {
        val isTls = FtpTlsMode.fromStringStrict(share.ftpTlsMode) != FtpTlsMode.PLAIN
        var attemptedTls12Fallback = FtpSessionPool.isForceTls12(share)
        while (true) {
            val pooled = runBlocking(Dispatchers.IO) {
                FtpSessionPool.borrow(share)
            }
            try {
                val result = block(pooled.client)
                pooled.release()
                return result
            } catch (e: Exception) {
                pooled.invalidate()
                if (isTls && !attemptedTls12Fallback && FtpTlsHelper.isTlsSessionResumptionError(e)) {
                    attemptedTls12Fallback = true
                    FtpSessionPool.markForceTls12(share)
                    continue
                }
                throw e
            }
        }
    }

    private suspend fun <T> openDedicatedWithTls12Fallback(
        share: NetworkShare,
        open: (FTPClient) -> T
    ): Pair<FtpSessionPool.PooledFtpClient, T> {
        val isTls = FtpTlsMode.fromStringStrict(share.ftpTlsMode) != FtpTlsMode.PLAIN
        var attemptedTls12Fallback = FtpSessionPool.isForceTls12(share)
        while (true) {
            val pooled = FtpSessionPool.borrow(share, dedicated = true)
            try {
                val stream = open(pooled.client)
                return pooled to stream
            } catch (e: Exception) {
                pooled.invalidate()
                if (isTls && !attemptedTls12Fallback && FtpTlsHelper.isTlsSessionResumptionError(e)) {
                    attemptedTls12Fallback = true
                    FtpSessionPool.markForceTls12(share)
                    continue
                }
                throw e
            }
        }
    }

    /**
     * Suspends to the IO dispatcher so the blocking connect/login never runs on the
     * calling coroutine's thread (e.g. Dispatchers.Main). If the coroutine was cancelled
     * while the blocking connect was in flight, the connection failure is surfaced as a
     * normal cancellation (CancellationException) instead of a fatal non-cancellation
     * exception — a cancelled coroutine that throws a plain IOException crashes the app.
     */
    private suspend fun buildClientOnIo(share: NetworkShare): FTPClient = withContext(Dispatchers.IO) {
        try {
            buildClient(share)
        } catch (e: IOException) {
            coroutineContext.ensureActive()
            throw e
        }
    }

    private fun buildClient(share: NetworkShare): FTPClient {
        val forceTls12 = FtpSessionPool.isForceTls12(share)
        return try {
            if (isMainThread()) {
                runBlocking(Dispatchers.IO) {
                    FtpTlsHelper.createAndConnect(share, CONNECT_TIMEOUT_MS, DATA_TIMEOUT_MS, forceTls12)
                }
            } else {
                FtpTlsHelper.createAndConnect(share, CONNECT_TIMEOUT_MS, DATA_TIMEOUT_MS, forceTls12)
            }
        } catch (e: FtpCertUntrustedException) {
            throw e
        } catch (e: FtpTlsRequiredException) {
            throw e
        } catch (e: IOException) {
            val friendly = FtpTlsHelper.unwrapSpecialException(e)
                ?: if (e is FtpConnectionException) e else FtpConnectionException(share.host, share.effectivePort, e)
            if (isMainThread()) {
                throw CancellationException(friendly.message)
            }
            throw friendly
        }
    }

    private fun isMainThread(): Boolean =
        Looper.myLooper() == Looper.getMainLooper()

    private fun joinPath(base: String, sub: String): String {
        if (base.any { it == '\r' || it == '\n' || it == '\u0000' } ||
            sub.any { it == '\r' || it == '\n' || it == '\u0000' }
        ) {
            throw IOException("Invalid control character in FTP path")
        }
        if (sub.isBlank()) return base.ifBlank { "/" }
        val normalizedSegments = mutableListOf<String>()
        for (segment in sub.replace('\\', '/').split('/')) {
            when (segment) {
                "", "." -> continue
                ".." -> throw IOException("Invalid path traversal segment in FTP path")
                else -> normalizedSegments.add(segment)
            }
        }
        val cleanBase = base.trimEnd('/')
        if (normalizedSegments.isEmpty()) return cleanBase.ifBlank { "/" }
        return "$cleanBase/${normalizedSegments.joinToString("/")}"
    }
}

/**
 * Thrown when the FTP control connection cannot be established (unreachable host,
 * connect timeout, refused connection, unknown host, ...). Carries the target
 * host/port so error messages are actionable.
 */
class FtpConnectionException(host: String, port: Int, cause: Throwable?) :
    IOException("Failed to connect to FTP server $host:$port — ${cause?.message ?: "connection failed"}", cause)
