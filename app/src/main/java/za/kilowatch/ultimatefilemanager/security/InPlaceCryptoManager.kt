package za.kilowatch.ultimatefilemanager.security

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import za.kilowatch.ultimatefilemanager.storage.SafFile
import za.kilowatch.ultimatefilemanager.storage.SafTreeManager
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.Locale
import java.util.concurrent.CancellationException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.crypto.AEADBadTagException

/**
 * Orchestrates high-throughput in-place encryption and decryption of files and folders
 * in Local & SAF storage.
 */
object InPlaceCryptoManager {

    private const val IO_BUFFER_SIZE = 256 * 1024 // 256 KB buffered I/O (32x fewer syscalls / SAF IPCs)

    private val PRE_COMPRESSED_EXTENSIONS = setOf(
        "jpg", "jpeg", "png", "webp", "heic", "heif", "gif", "avif", "jxl",
        "mp4", "mkv", "mov", "webm", "avi", "m4v", "ts", "3gp",
        "mp3", "aac", "m4a", "ogg", "opus", "flac", "wma",
        "zip", "rar", "7z", "gz", "tgz", "bz2", "xz", "zst", "lz4", "cab", "iso",
        "pdf", "apk", "aab", "jar", "docx", "xlsx", "pptx", "epub", "ufmenc"
    )

    enum class FolderEncryptMode {
        ZIP_AND_ENCRYPT,
        ENCRYPT_INDIVIDUALLY
    }

    data class CryptoBatchResult(
        val processedCount: Int,
        val skippedCount: Int,
        val cancelled: Boolean = false,
        val wrongPasskey: Boolean = false,
        val errorMessage: String? = null
    )

    data class TempDecryptResult(
        val tempFile: File? = null,
        val originalName: String? = null,
        val isZippedFolder: Boolean = false,
        val wrongPasskey: Boolean = false,
        val cancelled: Boolean = false,
        val errorMessage: String? = null
    )

    interface ProgressCallback {
        fun onProgress(itemIndex: Int, totalItems: Int, currentName: String, percent: Int)
        fun isCancelled(): Boolean
    }

    suspend fun encryptSelection(
        context: Context,
        files: List<File>,
        folderMode: FolderEncryptMode,
        deleteOriginals: Boolean,
        passphrase: CharArray,
        progress: ProgressCallback? = null
    ): CryptoBatchResult = withContext(Dispatchers.IO) {
        val toEncrypt = files.filter { it.isDirectory || !UfmFileCrypto.isEncryptedFileName(it.name) }
        val skippedCount = files.size - toEncrypt.size
        if (toEncrypt.isEmpty()) {
            return@withContext CryptoBatchResult(0, skippedCount)
        }

        val workItems = mutableListOf<Pair<File, Boolean>>() // (source, isZippedFolder)
        for (item in toEncrypt) {
            if (item.isDirectory) {
                if (folderMode == FolderEncryptMode.ZIP_AND_ENCRYPT) {
                    workItems.add(item to true)
                } else {
                    collectFilesRecursively(context, item).forEach { child ->
                        if (!UfmFileCrypto.isEncryptedFileName(child.name)) {
                            workItems.add(child to false)
                        }
                    }
                }
            } else {
                workItems.add(item to false)
            }
        }
        if (workItems.isEmpty()) {
            return@withContext CryptoBatchResult(0, skippedCount)
        }

        val total = workItems.size
        val processed = AtomicInteger(0)
        val dynamicSkipped = AtomicInteger(0)
        val aborted = AtomicBoolean(false)
        val dirNameCache = ConcurrentHashMap<String, MutableSet<String>>()
        val parentJob = coroutineContext[Job]
        val cancelHandle = parentJob?.invokeOnCompletion { aborted.set(true) }
        val effectiveCancelled = { aborted.get() || !isActive || progress?.isCancelled() == true }

        // Derive PBKDF2-HMAC-SHA256 (260,000 iterations) ONCE for the batch.
        // Each file gets its own fresh random 96-bit baseNonce + authenticated header AAD.
        try {
            UfmFileCrypto.DerivedKeySession.create(passphrase).use { keySession ->
                try {
                    if (total == 1) {
                        val (source, isZippedFolder) = workItems[0]
                        if (effectiveCancelled()) {
                            return@withContext CryptoBatchResult(0, skippedCount, cancelled = true)
                        }
                        progress?.onProgress(1, 1, source.name, 0)
                        if (isZippedFolder) {
                            encryptFolderAsZip(
                                context = context,
                                folder = source,
                                deleteOriginal = deleteOriginals,
                                passphrase = passphrase,
                                keySession = keySession,
                                dirNameCache = dirNameCache,
                                onPercent = { pct -> progress?.onProgress(1, 1, source.name, pct) },
                                isCancelled = effectiveCancelled
                            )
                        } else {
                            encryptSingleFile(
                                context = context,
                                source = source,
                                deleteOriginal = deleteOriginals,
                                passphrase = passphrase,
                                keySession = keySession,
                                dirNameCache = dirNameCache,
                                onPercent = { pct -> progress?.onProgress(1, 1, source.name, pct) },
                                isCancelled = effectiveCancelled
                            )
                        }
                        processed.incrementAndGet()
                    } else {
                        val parallelism = Runtime.getRuntime().availableProcessors().coerceIn(2, 4)
                        val semaphore = Semaphore(parallelism)
                        coroutineScope {
                            workItems.map { (source, isZippedFolder) ->
                                async(Dispatchers.IO) {
                                    semaphore.withPermit {
                                        try {
                                            if (effectiveCancelled()) throw CancellationException("Cancelled")
                                            val startedIdx = (processed.get() + 1).coerceAtMost(total)
                                            progress?.onProgress(startedIdx, total, source.name, (processed.get() * 100) / total)

                                            if (isZippedFolder) {
                                                encryptFolderAsZip(
                                                    context = context,
                                                    folder = source,
                                                    deleteOriginal = deleteOriginals,
                                                    passphrase = passphrase,
                                                    keySession = keySession,
                                                    dirNameCache = dirNameCache,
                                                    onPercent = { subPct ->
                                                        val done = processed.get()
                                                        val batchPct = ((done * 100 + subPct) / total).coerceIn(0, 100)
                                                        progress?.onProgress((done + 1).coerceAtMost(total), total, source.name, batchPct)
                                                    },
                                                    isCancelled = effectiveCancelled
                                                )
                                            } else {
                                                encryptSingleFile(
                                                    context = context,
                                                    source = source,
                                                    deleteOriginal = deleteOriginals,
                                                    passphrase = passphrase,
                                                    keySession = keySession,
                                                    dirNameCache = dirNameCache,
                                                    onPercent = { subPct ->
                                                        val done = processed.get()
                                                        val batchPct = ((done * 100 + subPct) / total).coerceIn(0, 100)
                                                        progress?.onProgress((done + 1).coerceAtMost(total), total, source.name, batchPct)
                                                    },
                                                    isCancelled = effectiveCancelled
                                                )
                                            }
                                            val doneNow = processed.incrementAndGet()
                                            progress?.onProgress(doneNow, total, source.name, (doneNow * 100) / total)
                                        } catch (t: Throwable) {
                                            if (za.kilowatch.ultimatefilemanager.util.LocalFileErrorClassifier.isMissingFileError(t)) {
                                                dynamicSkipped.incrementAndGet()
                                                return@withPermit
                                            }
                                            aborted.set(true)
                                            throw t
                                        }
                                    }
                                }
                            }.awaitAll()
                        }
                    }
                    CryptoBatchResult(processed.get(), skippedCount + dynamicSkipped.get())
                } catch (_: CancellationException) {
                    aborted.set(true)
                    CryptoBatchResult(processed.get(), skippedCount + dynamicSkipped.get(), cancelled = true)
                } catch (e: Exception) {
                    aborted.set(true)
                    CryptoBatchResult(processed.get(), skippedCount + dynamicSkipped.get(), errorMessage = e.message ?: "Encryption failed")
                }
            }
        } finally {
            cancelHandle?.dispose()
        }
    }

    suspend fun decryptSelection(
        context: Context,
        files: List<File>,
        passphrase: CharArray,
        deleteEncryptedAfter: Boolean,
        progress: ProgressCallback? = null
    ): CryptoBatchResult = withContext(Dispatchers.IO) {
        val toDecrypt = files.filter { !it.isDirectory && UfmFileCrypto.isEncryptedFileName(it.name) && (isSaf(context, it) || it.exists()) }
        val skippedCount = files.size - toDecrypt.size
        if (toDecrypt.isEmpty()) {
            return@withContext CryptoBatchResult(0, skippedCount)
        }

        val total = toDecrypt.size
        val processed = AtomicInteger(0)
        val dynamicSkipped = AtomicInteger(0)
        val aborted = AtomicBoolean(false)
        val dirNameCache = ConcurrentHashMap<String, MutableSet<String>>()
        val parentJob = coroutineContext[Job]
        val cancelHandle = parentJob?.invokeOnCompletion { aborted.set(true) }
        val effectiveCancelled = { aborted.get() || !isActive || progress?.isCancelled() == true }

        try {
            UfmFileCrypto.DerivedKeyCache(passphrase).use { keyCache ->
                try {
                    if (total == 1) {
                        val encFile = toDecrypt[0]
                        if (effectiveCancelled()) {
                            return@withContext CryptoBatchResult(0, skippedCount, cancelled = true)
                        }
                        progress?.onProgress(1, 1, encFile.name, 0)
                        decryptSingleInPlace(
                            context = context,
                            encFile = encFile,
                            passphrase = passphrase,
                            keyCache = keyCache,
                            dirNameCache = dirNameCache,
                            deleteEncryptedAfter = deleteEncryptedAfter,
                            onPercent = { pct -> progress?.onProgress(1, 1, encFile.name, pct) },
                            isCancelled = effectiveCancelled
                        )
                        processed.incrementAndGet()
                    } else {
                        val parallelism = Runtime.getRuntime().availableProcessors().coerceIn(2, 4)
                        val semaphore = Semaphore(parallelism)
                        coroutineScope {
                            toDecrypt.map { encFile ->
                                async(Dispatchers.IO) {
                                    semaphore.withPermit {
                                        try {
                                            if (effectiveCancelled()) throw CancellationException("Cancelled")
                                            val startedIdx = (processed.get() + 1).coerceAtMost(total)
                                            progress?.onProgress(startedIdx, total, encFile.name, (processed.get() * 100) / total)
                                            decryptSingleInPlace(
                                                context = context,
                                                encFile = encFile,
                                                passphrase = passphrase,
                                                keyCache = keyCache,
                                                dirNameCache = dirNameCache,
                                                deleteEncryptedAfter = deleteEncryptedAfter,
                                                onPercent = { subPct ->
                                                    val done = processed.get()
                                                    val batchPct = ((done * 100 + subPct) / total).coerceIn(0, 100)
                                                    progress?.onProgress((done + 1).coerceAtMost(total), total, encFile.name, batchPct)
                                                },
                                                isCancelled = effectiveCancelled
                                            )
                                            val doneNow = processed.incrementAndGet()
                                            progress?.onProgress(doneNow, total, encFile.name, (doneNow * 100) / total)
                                        } catch (t: Throwable) {
                                            if (za.kilowatch.ultimatefilemanager.util.LocalFileErrorClassifier.isMissingFileError(t)) {
                                                dynamicSkipped.incrementAndGet()
                                                return@withPermit
                                            }
                                            aborted.set(true)
                                            throw t
                                        }
                                    }
                                }
                            }.awaitAll()
                        }
                    }
                    CryptoBatchResult(processed.get(), skippedCount + dynamicSkipped.get())
                } catch (_: CancellationException) {
                    aborted.set(true)
                    CryptoBatchResult(processed.get(), skippedCount + dynamicSkipped.get(), cancelled = true)
                } catch (_: AEADBadTagException) {
                    aborted.set(true)
                    CryptoBatchResult(processed.get(), skippedCount + dynamicSkipped.get(), wrongPasskey = true)
                } catch (e: Exception) {
                    aborted.set(true)
                    CryptoBatchResult(processed.get(), skippedCount + dynamicSkipped.get(), errorMessage = e.message ?: "Decryption failed")
                }
            }
        } finally {
            cancelHandle?.dispose()
        }
    }

    suspend fun decryptSingleToTemp(
        context: Context,
        encFile: File,
        passphrase: CharArray,
        onPercent: ((Int) -> Unit)? = null,
        isCancelled: (() -> Boolean)? = null
    ): TempDecryptResult = withContext(Dispatchers.IO) {
        val tempDir = File(context.cacheDir, "ufm_decrypted_open").apply { mkdirs() }
        pruneOldTempFiles(tempDir)
        var tempOut: File? = null
        try {
            val totalBytes = encFile.length().coerceAtLeast(1L)
            var originalName = "decrypted_file"
            var isZipped = false

            // Single open: read header once, then stream payload from the same BufferedInputStream.
            openInput(context, encFile).use { rawIn ->
                BufferedInputStream(rawIn, IO_BUFFER_SIZE).use { bis ->
                    val header = UfmFileCrypto.readHeader(bis)
                    originalName = sanitizeFileName(header.originalFileName, "decrypted_file")
                    isZipped = header.isZippedFolder
                    tempOut = File(tempDir, "${System.currentTimeMillis()}_$originalName")

                    BufferedOutputStream(FileOutputStream(tempOut), IO_BUFFER_SIZE).use { bos ->
                        UfmFileCrypto.decryptStream(
                            input = bis,
                            output = bos,
                            passphrase = passphrase,
                            totalBytes = totalBytes,
                            onProgress = { done, total ->
                                if (total > 0) onPercent?.invoke(((done * 100L) / total).toInt().coerceIn(0, 100))
                            },
                            isCancelled = isCancelled,
                            preReadHeader = header
                        )
                    }
                }
            }
            TempDecryptResult(
                tempFile = tempOut,
                originalName = originalName,
                isZippedFolder = isZipped
            )
        } catch (_: CancellationException) {
            tempOut?.delete()
            TempDecryptResult(cancelled = true)
        } catch (_: AEADBadTagException) {
            tempOut?.delete()
            TempDecryptResult(wrongPasskey = true)
        } catch (e: Exception) {
            tempOut?.delete()
            TempDecryptResult(errorMessage = e.message ?: "Decryption failed")
        }
    }

    /**
     * Single-pass streaming folder encryption: writes `ZipOutputStream` directly into
     * `UfmFileCrypto.UfmEncryptingOutputStream` with zero temp `.zip` file in `cacheDir`.
     * Uses `Deflater.NO_COMPRESSION` (level 0) for already-compressed media/archives and
     * `Deflater.BEST_SPEED` (level 1) for compressible files.
     */
    private fun encryptFolderAsZip(
        context: Context,
        folder: File,
        deleteOriginal: Boolean,
        passphrase: CharArray,
        keySession: UfmFileCrypto.DerivedKeySession,
        dirNameCache: ConcurrentHashMap<String, MutableSet<String>>,
        onPercent: (Int) -> Unit,
        isCancelled: () -> Boolean
    ) {
        val parentDir = folder.parentFile ?: throw IOException("Missing parent directory for ${folder.name}")
        val destName = resolveNonCollidingName(context, parentDir, "${folder.name}.zip${UfmFileCrypto.ENCRYPTED_SUFFIX}", dirNameCache)
        val entries = collectFolderEntries(context, folder, folder.name)
        val totalBytes = entries.sumOf { if (it.file.isFile) it.file.length().coerceAtLeast(0L) else 0L }.coerceAtLeast(1L)

        val isDestSaf = isSaf(context, parentDir)
        val writeZipToStream: (OutputStream) -> Unit = { rawOut ->
            BufferedOutputStream(rawOut, IO_BUFFER_SIZE).use { bos ->
                val ufmOut = UfmFileCrypto.UfmEncryptingOutputStream(
                    rawOut = bos,
                    passphrase = passphrase,
                    originalFileName = "${folder.name}.zip",
                    isZippedFolder = true,
                    totalBytes = totalBytes,
                    onProgress = { done, total ->
                        if (total > 0) onPercent(((done * 100L) / total).toInt().coerceIn(0, 100))
                    },
                    isCancelled = isCancelled,
                    keySession = keySession
                )
                val zos = ZipOutputStream(ufmOut)
                try {
                    val copyBuf = ByteArray(IO_BUFFER_SIZE)
                    if (entries.isEmpty()) {
                        zos.putNextEntry(ZipEntry("${folder.name}/"))
                        zos.closeEntry()
                    } else {
                        for (item in entries) {
                            if (isCancelled()) throw CancellationException("Encryption cancelled")
                            if (item.file.isDirectory) {
                                val dirEntry = ZipEntry(if (item.entryPath.endsWith("/")) item.entryPath else "${item.entryPath}/")
                                zos.putNextEntry(dirEntry)
                                zos.closeEntry()
                            } else {
                                val ext = item.file.extension.lowercase(Locale.ROOT)
                                zos.setLevel(if (ext in PRE_COMPRESSED_EXTENSIONS) Deflater.NO_COMPRESSION else Deflater.BEST_SPEED)
                                val entry = ZipEntry(item.entryPath).apply {
                                    val mod = item.file.lastModified()
                                    if (mod > 0L) time = mod
                                }
                                val fileIn = try {
                                    openInput(context, item.file)
                                } catch (e: Exception) {
                                    za.kilowatch.ultimatefilemanager.util.LocalFileErrorClassifier.rethrowIfCancellation(e)
                                    if (za.kilowatch.ultimatefilemanager.util.LocalFileErrorClassifier.isMissingFileError(e)) {
                                        continue
                                    }
                                    throw e
                                }
                                fileIn.use { rawIn ->
                                    zos.putNextEntry(entry)
                                    BufferedInputStream(rawIn, IO_BUFFER_SIZE).use { bis ->
                                        while (true) {
                                            if (isCancelled()) throw CancellationException("Encryption cancelled")
                                            val n = bis.read(copyBuf)
                                            if (n == -1) break
                                            zos.write(copyBuf, 0, n)
                                        }
                                    }
                                    zos.closeEntry()
                                }
                            }
                        }
                    }
                    zos.finish()
                    ufmOut.finish()
                } finally {
                    runCatching { zos.close() }
                    runCatching { ufmOut.close() }
                }
            }
        }

        if (isDestSaf) {
            val destPath = "${parentDir.absolutePath.trimEnd('/')}/$destName"
            var created = false
            try {
                openOutput(context, destPath).use { rawOut ->
                    created = true
                    writeZipToStream(rawOut)
                }
            } catch (e: Exception) {
                if (created) SafTreeManager.delete(context, destPath)
                throw e
            }
        } else {
            val finalFile = File(parentDir, destName)
            val tmpFile = File(parentDir, ".$destName.tmp")
            try {
                FileOutputStream(tmpFile).use { rawOut ->
                    writeZipToStream(rawOut)
                }
                if (!tmpFile.renameTo(finalFile)) {
                    try {
                        tmpFile.copyTo(finalFile, overwrite = true)
                    } catch (e: Exception) {
                        finalFile.delete()
                        throw e
                    }
                    tmpFile.delete()
                }
            } catch (e: Exception) {
                tmpFile.delete()
                throw e
            }
        }

        if (deleteOriginal) {
            deleteRecursively(context, folder)
        }
    }

    private fun encryptSingleFile(
        context: Context,
        source: File,
        deleteOriginal: Boolean,
        passphrase: CharArray,
        keySession: UfmFileCrypto.DerivedKeySession,
        dirNameCache: ConcurrentHashMap<String, MutableSet<String>>,
        onPercent: (Int) -> Unit,
        isCancelled: () -> Boolean
    ) {
        val parentDir = source.parentFile ?: throw IOException("Missing parent directory for ${source.name}")
        val destName = resolveNonCollidingName(context, parentDir, "${source.name}${UfmFileCrypto.ENCRYPTED_SUFFIX}", dirNameCache)
        encryptFileToDestination(
            context = context,
            sourceFile = source,
            destParent = parentDir,
            destFileName = destName,
            originalNameInHeader = source.name,
            isZippedFolder = false,
            passphrase = passphrase,
            keySession = keySession,
            onPercent = onPercent,
            isCancelled = isCancelled
        )
        if (deleteOriginal) {
            deleteSingle(context, source)
        }
    }

    private fun encryptFileToDestination(
        context: Context,
        sourceFile: File,
        destParent: File,
        destFileName: String,
        originalNameInHeader: String,
        isZippedFolder: Boolean,
        passphrase: CharArray,
        keySession: UfmFileCrypto.DerivedKeySession,
        onPercent: (Int) -> Unit,
        isCancelled: () -> Boolean
    ) {
        val totalBytes = sourceFile.length().coerceAtLeast(1L)
        val isDestSaf = isSaf(context, destParent)

        if (isDestSaf) {
            val destPath = "${destParent.absolutePath.trimEnd('/')}/$destFileName"
            var created = false
            try {
                openInput(context, sourceFile).use { rawIn ->
                    BufferedInputStream(rawIn, IO_BUFFER_SIZE).use { bis ->
                        openOutput(context, destPath).use { rawOut ->
                            BufferedOutputStream(rawOut, IO_BUFFER_SIZE).use { bos ->
                                created = true
                                UfmFileCrypto.encryptStream(
                                    input = bis,
                                    output = bos,
                                    passphrase = passphrase,
                                    originalFileName = originalNameInHeader,
                                    isZippedFolder = isZippedFolder,
                                    totalBytes = totalBytes,
                                    onProgress = { done, total ->
                                        if (total > 0) onPercent(((done * 100L) / total).toInt().coerceIn(0, 100))
                                    },
                                    isCancelled = isCancelled,
                                    keySession = keySession
                                )
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                if (created) SafTreeManager.delete(context, destPath)
                throw e
            }
        } else {
            val finalFile = File(destParent, destFileName)
            val tmpFile = File(destParent, ".$destFileName.tmp")
            try {
                openInput(context, sourceFile).use { rawIn ->
                    BufferedInputStream(rawIn, IO_BUFFER_SIZE).use { bis ->
                        BufferedOutputStream(FileOutputStream(tmpFile), IO_BUFFER_SIZE).use { bos ->
                            UfmFileCrypto.encryptStream(
                                input = bis,
                                output = bos,
                                passphrase = passphrase,
                                originalFileName = originalNameInHeader,
                                isZippedFolder = isZippedFolder,
                                totalBytes = totalBytes,
                                onProgress = { done, total ->
                                    if (total > 0) onPercent(((done * 100L) / total).toInt().coerceIn(0, 100))
                                },
                                isCancelled = isCancelled,
                                keySession = keySession
                            )
                        }
                    }
                }
                if (!tmpFile.renameTo(finalFile)) {
                    try {
                        tmpFile.copyTo(finalFile, overwrite = true)
                    } catch (e: Exception) {
                        finalFile.delete()
                        throw e
                    }
                    tmpFile.delete()
                }
            } catch (e: Exception) {
                tmpFile.delete()
                throw e
            }
        }
    }

    private fun decryptSingleInPlace(
        context: Context,
        encFile: File,
        passphrase: CharArray,
        keyCache: UfmFileCrypto.DerivedKeyCache,
        dirNameCache: ConcurrentHashMap<String, MutableSet<String>>,
        deleteEncryptedAfter: Boolean,
        onPercent: (Int) -> Unit,
        isCancelled: () -> Boolean
    ) {
        val parentDir = encFile.parentFile ?: throw IOException("Missing parent directory for ${encFile.name}")
        val fallbackName = encFile.name.removeSuffix(UfmFileCrypto.ENCRYPTED_SUFFIX).ifEmpty { "decrypted_file" }
        val totalBytes = encFile.length().coerceAtLeast(1L)
        val isDestSaf = isSaf(context, parentDir)

        // Single open: read header once and continue streaming from the exact same stream.
        openInput(context, encFile).use { rawIn ->
            BufferedInputStream(rawIn, IO_BUFFER_SIZE).use { bis ->
                val header = UfmFileCrypto.readHeader(bis)
                val targetName = sanitizeFileName(header.originalFileName, fallbackName)

                if (header.isZippedFolder) {
                    // Single-pass streaming decrypt -> ZipInputStream directly to a non-colliding folder in parentDir (zero temp .zip).
                    val rootFolderDesired = targetName.removeSuffix(".zip").ifEmpty { "decrypted_folder" }
                    val safeRootFolder = resolveNonCollidingName(context, parentDir, rootFolderDesired, dirNameCache)
                    UfmFileCrypto.UfmDecryptingInputStream(
                        rawIn = bis,
                        passphrase = passphrase,
                        totalBytes = totalBytes,
                        onProgress = { done, total ->
                            if (total > 0) onPercent(((done * 100L) / total).toInt().coerceIn(0, 100))
                        },
                        isCancelled = isCancelled,
                        preReadHeader = header,
                        keyCache = keyCache
                    ).use { ufmIn ->
                        extractZipStreamToDir(context, ufmIn, parentDir, safeRootFolder, isDestSaf, isCancelled)
                    }
                } else {
                    val finalName = resolveNonCollidingName(context, parentDir, targetName, dirNameCache)
                    if (isDestSaf) {
                        val destPath = "${parentDir.absolutePath.trimEnd('/')}/$finalName"
                        var created = false
                        try {
                            openOutput(context, destPath).use { rawOut ->
                                BufferedOutputStream(rawOut, IO_BUFFER_SIZE).use { bos ->
                                    created = true
                                    UfmFileCrypto.decryptStream(
                                        input = bis,
                                        output = bos,
                                        passphrase = passphrase,
                                        totalBytes = totalBytes,
                                        onProgress = { done, total ->
                                            if (total > 0) onPercent(((done * 100L) / total).toInt().coerceIn(0, 100))
                                        },
                                        isCancelled = isCancelled,
                                        preReadHeader = header,
                                        keyCache = keyCache
                                    )
                                }
                            }
                        } catch (e: Exception) {
                            if (created) SafTreeManager.delete(context, destPath)
                            throw e
                        }
                    } else {
                        val finalFile = File(parentDir, finalName)
                        val tmpFile = File(parentDir, ".$finalName.tmp")
                        try {
                            BufferedOutputStream(FileOutputStream(tmpFile), IO_BUFFER_SIZE).use { bos ->
                                UfmFileCrypto.decryptStream(
                                    input = bis,
                                    output = bos,
                                    passphrase = passphrase,
                                    totalBytes = totalBytes,
                                    onProgress = { done, total ->
                                        if (total > 0) onPercent(((done * 100L) / total).toInt().coerceIn(0, 100))
                                    },
                                    isCancelled = isCancelled,
                                    preReadHeader = header,
                                    keyCache = keyCache
                                )
                            }
                            if (!tmpFile.renameTo(finalFile)) {
                                tmpFile.copyTo(finalFile, overwrite = true)
                                tmpFile.delete()
                            }
                        } catch (e: Exception) {
                            tmpFile.delete()
                            throw e
                        }
                    }
                }
            }
        }

        if (deleteEncryptedAfter) {
            deleteSingle(context, encFile)
        }
    }

    private fun extractZipStreamToDir(
        context: Context,
        ufmIn: UfmFileCrypto.UfmDecryptingInputStream,
        destDir: File,
        safeRootFolder: String,
        isDestSaf: Boolean,
        isCancelled: () -> Boolean
    ) {
        val canonicalDest = destDir.canonicalPath
        val copyBuf = ByteArray(IO_BUFFER_SIZE)
        val createdFiles = mutableListOf<File>()
        val createdDirs = mutableListOf<File>()
        val createdSafPaths = mutableListOf<String>()

        // Non-closing wrapper so ZipInputStream.close() releases native Inflater WITHOUT closing ufmIn,
        // allowing us to drain ufmIn to EOF and verify the final GCM chunk + no trailing bytes.
        val nonClosingUfmIn = object : FilterInputStream(ufmIn) {
            override fun close() {
                // Intentionally keep ufmIn open until drained by caller's use {} block.
            }
        }

        try {
            ZipInputStream(nonClosingUfmIn).use { zis ->
                var entry: ZipEntry? = zis.nextEntry
                while (entry != null) {
                    if (isCancelled()) throw CancellationException("Decryption cancelled")
                    val rawNorm = entry.name.replace('\\', '/').trimStart('/')
                    val segments = rawNorm.split('/').filter { it.isNotEmpty() }
                    val validSegments = segments.isNotEmpty() &&
                        segments.none { it == ".." || it == "." || '\u0000' in it }
                    if (validSegments) {
                        // Remap the top-level folder segment to safeRootFolder so pre-existing folders are never overwritten.
                        val remapped = if (segments.size > 1) {
                            "$safeRootFolder/${segments.drop(1).joinToString("/")}"
                        } else if (entry.isDirectory) {
                            safeRootFolder
                        } else {
                            "$safeRootFolder/${segments[0]}"
                        }
                        val outFile = File(destDir, remapped)
                        val canonicalOut = outFile.canonicalPath
                        val safe = canonicalOut.startsWith(canonicalDest + File.separator) || canonicalOut == canonicalDest
                        if (safe) {
                            if (entry.isDirectory) {
                                if (isDestSaf) {
                                    val dirSafPath = "${destDir.absolutePath.trimEnd('/')}/$remapped"
                                    SafTreeManager.createFolder(context, dirSafPath)
                                    createdSafPaths.add(dirSafPath)
                                } else {
                                    if (outFile.mkdirs()) createdDirs.add(outFile)
                                }
                            } else {
                                if (isDestSaf) {
                                    val safPath = "${destDir.absolutePath.trimEnd('/')}/$remapped"
                                    val parentSaf = safPath.substringBeforeLast('/', "")
                                    if (parentSaf.isNotEmpty()) SafTreeManager.createFolder(context, parentSaf)
                                    openOutput(context, safPath).use { rawOut ->
                                        createdSafPaths.add(safPath)
                                        BufferedOutputStream(rawOut, IO_BUFFER_SIZE).use { bos ->
                                            while (true) {
                                                if (isCancelled()) throw CancellationException("Decryption cancelled")
                                                val n = zis.read(copyBuf)
                                                if (n == -1) break
                                                bos.write(copyBuf, 0, n)
                                            }
                                        }
                                    }
                                } else {
                                    outFile.parentFile?.let { p -> if (p.mkdirs()) createdDirs.add(p) }
                                    val tmpFile = File(outFile.parentFile, ".${outFile.name}.tmp")
                                    try {
                                        BufferedOutputStream(FileOutputStream(tmpFile), IO_BUFFER_SIZE).use { bos ->
                                            while (true) {
                                                if (isCancelled()) throw CancellationException("Decryption cancelled")
                                                val n = zis.read(copyBuf)
                                                if (n == -1) break
                                                bos.write(copyBuf, 0, n)
                                            }
                                        }
                                        if (!tmpFile.renameTo(outFile)) {
                                            try {
                                                tmpFile.copyTo(outFile, overwrite = true)
                                            } catch (e: Exception) {
                                                outFile.delete()
                                                throw e
                                            }
                                            tmpFile.delete()
                                        }
                                        createdFiles.add(outFile)
                                    } catch (e: Exception) {
                                        tmpFile.delete()
                                        throw e
                                    }
                                }
                            }
                        }
                    }
                    zis.closeEntry()
                    entry = zis.nextEntry
                }
            }
            // Drain any remaining bytes on ufmIn (ZIP central directory) so final GCM chunk & trailing-data check execute.
            val drainBuf = ByteArray(1024)
            while (ufmIn.read(drainBuf) != -1) {
                if (isCancelled()) throw CancellationException("Decryption cancelled")
            }
        } catch (e: Exception) {
            // Clean up partially extracted files and folders on cancellation or authentication failure.
            createdFiles.forEach { runCatching { it.delete() } }
            createdDirs.asReversed().forEach { runCatching { it.deleteRecursively() } }
            runCatching { File(destDir, safeRootFolder).takeIf { !isDestSaf && it.exists() }?.deleteRecursively() }
            createdSafPaths.asReversed().forEach { runCatching { SafTreeManager.delete(context, it) } }
            throw e
        }
    }

    private data class FolderEntry(val file: File, val entryPath: String)

    private fun listDirChildren(context: Context, dir: File): List<File> {
        return if (isSaf(context, dir)) {
            SafTreeManager.listFiles(context, dir.absolutePath)
        } else {
            dir.listFiles()?.toList().orEmpty()
        }
    }

    private fun collectFolderEntries(context: Context, dir: File, prefix: String): List<FolderEntry> {
        val result = mutableListOf<FolderEntry>()
        val children = listDirChildren(context, dir)
        if (children.isEmpty()) {
            result.add(FolderEntry(dir, "$prefix/"))
            return result
        }
        for (child in children) {
            val childPath = "$prefix/${child.name}"
            if (child.isDirectory) {
                result.addAll(collectFolderEntries(context, child, childPath))
            } else {
                result.add(FolderEntry(child, childPath))
            }
        }
        return result
    }

    private fun collectFilesRecursively(context: Context, dir: File): List<File> {
        val result = mutableListOf<File>()
        val children = listDirChildren(context, dir)
        for (child in children) {
            if (child.isDirectory) {
                result.addAll(collectFilesRecursively(context, child))
            } else {
                result.add(child)
            }
        }
        return result
    }

    private fun resolveNonCollidingName(
        context: Context,
        parentDir: File,
        desiredName: String,
        dirNameCache: ConcurrentHashMap<String, MutableSet<String>>
    ): String {
        val cacheKey = parentDir.absolutePath
        val nameSet = dirNameCache.computeIfAbsent(cacheKey) {
            listDirChildren(context, parentDir)
                .map { it.name.lowercase(Locale.ROOT) }
                .toMutableSet()
        }
        synchronized(nameSet) {
            val desiredLower = desiredName.lowercase(Locale.ROOT)
            if (desiredLower !in nameSet) {
                nameSet.add(desiredLower)
                return desiredName
            }
            val dotIdx = desiredName.lastIndexOf('.')
            val base = if (dotIdx > 0) desiredName.substring(0, dotIdx) else desiredName
            val ext = if (dotIdx > 0) desiredName.substring(dotIdx) else ""
            var counter = 1
            while (true) {
                val candidate = "$base ($counter)$ext"
                val candLower = candidate.lowercase(Locale.ROOT)
                if (candLower !in nameSet) {
                    nameSet.add(candLower)
                    return candidate
                }
                counter++
            }
        }
    }

    private fun isSaf(context: Context, file: File): Boolean {
        return file is SafFile ||
            SafTreeManager.isSafPath(file.absolutePath) ||
            SafTreeManager.hasTreePermissionForPath(context, file.absolutePath)
    }

    private fun openInput(context: Context, file: File): InputStream {
        return if (isSaf(context, file)) {
            SafTreeManager.openInputStream(context, file.absolutePath)
                ?: throw IOException("Cannot open SAF input stream for ${file.name}")
        } else {
            FileInputStream(file)
        }
    }

    private fun openOutput(context: Context, safPath: String): OutputStream {
        return SafTreeManager.openOutputStream(context, safPath, "wt")
            ?: throw IOException("Cannot open SAF output stream for $safPath")
    }

    private fun deleteSingle(context: Context, file: File) {
        if (isSaf(context, file)) {
            SafTreeManager.delete(context, file.absolutePath)
        } else {
            file.delete()
        }
    }

    private fun deleteRecursively(context: Context, dir: File) {
        if (isSaf(context, dir)) {
            SafTreeManager.deleteRecursively(context, dir.absolutePath)
        } else {
            dir.deleteRecursively()
        }
    }

    private fun sanitizeFileName(raw: String, fallback: String): String {
        val base = raw.substringAfterLast('/').substringAfterLast('\\').trim()
        if (base.isEmpty() || base == "." || base == "..") {
            return fallback
        }
        return base
    }

    private fun pruneOldTempFiles(tempDir: File) {
        val cutoff = System.currentTimeMillis() - 24L * 60L * 60L * 1000L
        tempDir.listFiles()?.forEach { f ->
            if (f.isFile && f.lastModified() < cutoff) {
                f.delete()
            }
        }
    }
}
