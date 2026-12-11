package za.kilowatch.ultimatefilemanager.security

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import za.kilowatch.ultimatefilemanager.archive.ArchiveManager
import za.kilowatch.ultimatefilemanager.storage.SafFile
import za.kilowatch.ultimatefilemanager.storage.SafTreeManager
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.CancellationException
import javax.crypto.AEADBadTagException

/**
 * Orchestrates in-place encryption and decryption of files and folders in Local & SAF storage.
 */
object InPlaceCryptoManager {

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

        // Expand individual-file folder mode into a flat list of files to encrypt
        val workItems = mutableListOf<Pair<File, Boolean>>() // (source, isZippedFolder)
        for (item in toEncrypt) {
            if (item.isDirectory) {
                if (folderMode == FolderEncryptMode.ZIP_AND_ENCRYPT) {
                    workItems.add(item to true)
                } else {
                    collectFilesRecursively(item).forEach { child ->
                        if (!UfmFileCrypto.isEncryptedFileName(child.name)) {
                            workItems.add(child to false)
                        }
                    }
                }
            } else {
                workItems.add(item to false)
            }
        }

        var processed = 0
        val total = workItems.size.coerceAtLeast(1)

        try {
            for ((index, pair) in workItems.withIndex()) {
                if (progress?.isCancelled() == true) {
                    return@withContext CryptoBatchResult(processed, skippedCount, cancelled = true)
                }
                val (source, isZippedFolder) = pair
                progress?.onProgress(index + 1, total, source.name, 0)

                if (isZippedFolder) {
                    encryptFolderAsZip(
                        context = context,
                        folder = source,
                        deleteOriginal = deleteOriginals,
                        passphrase = passphrase,
                        onPercent = { pct -> progress?.onProgress(index + 1, total, source.name, pct) },
                        isCancelled = { progress?.isCancelled() == true }
                    )
                } else {
                    encryptSingleFile(
                        context = context,
                        source = source,
                        deleteOriginal = deleteOriginals,
                        passphrase = passphrase,
                        onPercent = { pct -> progress?.onProgress(index + 1, total, source.name, pct) },
                        isCancelled = { progress?.isCancelled() == true }
                    )
                }
                processed++
            }
            CryptoBatchResult(processed, skippedCount)
        } catch (_: CancellationException) {
            CryptoBatchResult(processed, skippedCount, cancelled = true)
        } catch (e: Exception) {
            CryptoBatchResult(processed, skippedCount, errorMessage = e.message ?: "Encryption failed")
        }
    }

    suspend fun decryptSelection(
        context: Context,
        files: List<File>,
        passphrase: CharArray,
        deleteEncryptedAfter: Boolean,
        progress: ProgressCallback? = null
    ): CryptoBatchResult = withContext(Dispatchers.IO) {
        val toDecrypt = files.filter { !it.isDirectory && UfmFileCrypto.isEncryptedFileName(it.name) }
        val skippedCount = files.size - toDecrypt.size
        if (toDecrypt.isEmpty()) {
            return@withContext CryptoBatchResult(0, skippedCount)
        }

        var processed = 0
        val total = toDecrypt.size

        try {
            for ((index, encFile) in toDecrypt.withIndex()) {
                if (progress?.isCancelled() == true) {
                    return@withContext CryptoBatchResult(processed, skippedCount, cancelled = true)
                }
                progress?.onProgress(index + 1, total, encFile.name, 0)

                decryptSingleInPlace(
                    context = context,
                    encFile = encFile,
                    passphrase = passphrase,
                    deleteEncryptedAfter = deleteEncryptedAfter,
                    onPercent = { pct -> progress?.onProgress(index + 1, total, encFile.name, pct) },
                    isCancelled = { progress?.isCancelled() == true }
                )
                processed++
            }
            CryptoBatchResult(processed, skippedCount)
        } catch (_: CancellationException) {
            CryptoBatchResult(processed, skippedCount, cancelled = true)
        } catch (_: AEADBadTagException) {
            CryptoBatchResult(processed, skippedCount, wrongPasskey = true)
        } catch (e: Exception) {
            CryptoBatchResult(processed, skippedCount, errorMessage = e.message ?: "Decryption failed")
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
            val header = openInput(context, encFile).use { BufferedInputStream(it).use { bis -> UfmFileCrypto.readHeader(bis) } }
            val safeName = sanitizeFileName(header.originalFileName, "decrypted_file")
            tempOut = File(tempDir, "${System.currentTimeMillis()}_$safeName")
            val totalBytes = encFile.length().coerceAtLeast(1L)

            openInput(context, encFile).use { rawIn ->
                BufferedInputStream(rawIn).use { bis ->
                    BufferedOutputStream(FileOutputStream(tempOut)).use { bos ->
                        UfmFileCrypto.decryptStream(
                            input = bis,
                            output = bos,
                            passphrase = passphrase,
                            totalBytes = totalBytes,
                            onProgress = { done, total ->
                                if (total > 0) onPercent?.invoke(((done * 100) / total).toInt().coerceIn(0, 100))
                            },
                            isCancelled = isCancelled
                        )
                    }
                }
            }
            TempDecryptResult(
                tempFile = tempOut,
                originalName = safeName,
                isZippedFolder = header.isZippedFolder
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

    private suspend fun encryptFolderAsZip(
        context: Context,
        folder: File,
        deleteOriginal: Boolean,
        passphrase: CharArray,
        onPercent: (Int) -> Unit,
        isCancelled: () -> Boolean
    ) {
        val parentDir = folder.parentFile ?: throw IOException("Missing parent directory for ${folder.name}")
        val tempZip = File(context.cacheDir, "ufm_zip_${System.currentTimeMillis()}_${folder.name}.zip")
        try {
            val zipResult = ArchiveManager.compress(
                context = context,
                sourceFiles = listOf(folder),
                destFile = tempZip,
                format = ArchiveManager.Format.ZIP,
                onProgress = { pct -> onPercent((pct * 0.5f).toInt()) }
            )
            if (zipResult.isFailure) {
                throw zipResult.exceptionOrNull() ?: IOException("Failed to compress folder ${folder.name}")
            }
            if (isCancelled()) throw CancellationException("Cancelled")

            val destName = resolveNonCollidingName(context, parentDir, "${folder.name}.zip${UfmFileCrypto.ENCRYPTED_SUFFIX}")
            encryptFileToDestination(
                context = context,
                sourceFile = tempZip,
                destParent = parentDir,
                destFileName = destName,
                originalNameInHeader = "${folder.name}.zip",
                isZippedFolder = true,
                passphrase = passphrase,
                onPercent = { pct -> onPercent(50 + (pct * 0.5f).toInt()) },
                isCancelled = isCancelled
            )

            if (deleteOriginal) {
                deleteRecursively(context, folder)
            }
        } finally {
            tempZip.delete()
        }
    }

    private fun encryptSingleFile(
        context: Context,
        source: File,
        deleteOriginal: Boolean,
        passphrase: CharArray,
        onPercent: (Int) -> Unit,
        isCancelled: () -> Boolean
    ) {
        val parentDir = source.parentFile ?: throw IOException("Missing parent directory for ${source.name}")
        val destName = resolveNonCollidingName(context, parentDir, "${source.name}${UfmFileCrypto.ENCRYPTED_SUFFIX}")
        encryptFileToDestination(
            context = context,
            sourceFile = source,
            destParent = parentDir,
            destFileName = destName,
            originalNameInHeader = source.name,
            isZippedFolder = false,
            passphrase = passphrase,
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
                    BufferedInputStream(rawIn).use { bis ->
                        openOutput(context, destPath).use { rawOut ->
                            BufferedOutputStream(rawOut).use { bos ->
                                created = true
                                UfmFileCrypto.encryptStream(
                                    input = bis,
                                    output = bos,
                                    passphrase = passphrase,
                                    originalFileName = originalNameInHeader,
                                    isZippedFolder = isZippedFolder,
                                    totalBytes = totalBytes,
                                    onProgress = { done, total ->
                                        if (total > 0) onPercent(((done * 100) / total).toInt().coerceIn(0, 100))
                                    },
                                    isCancelled = isCancelled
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
                    BufferedInputStream(rawIn).use { bis ->
                        BufferedOutputStream(FileOutputStream(tmpFile)).use { bos ->
                            UfmFileCrypto.encryptStream(
                                input = bis,
                                output = bos,
                                passphrase = passphrase,
                                originalFileName = originalNameInHeader,
                                isZippedFolder = isZippedFolder,
                                totalBytes = totalBytes,
                                onProgress = { done, total ->
                                    if (total > 0) onPercent(((done * 100) / total).toInt().coerceIn(0, 100))
                                },
                                isCancelled = isCancelled
                            )
                        }
                    }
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

    private suspend fun decryptSingleInPlace(
        context: Context,
        encFile: File,
        passphrase: CharArray,
        deleteEncryptedAfter: Boolean,
        onPercent: (Int) -> Unit,
        isCancelled: () -> Boolean
    ) {
        val parentDir = encFile.parentFile ?: throw IOException("Missing parent directory for ${encFile.name}")
        val header = openInput(context, encFile).use { BufferedInputStream(it).use { bis -> UfmFileCrypto.readHeader(bis) } }
        val fallbackName = encFile.name.removeSuffix(UfmFileCrypto.ENCRYPTED_SUFFIX).ifEmpty { "decrypted_file" }
        val targetName = sanitizeFileName(header.originalFileName, fallbackName)
        val totalBytes = encFile.length().coerceAtLeast(1L)

        if (header.isZippedFolder) {
            val tempZip = File(context.cacheDir, "ufm_unzip_${System.currentTimeMillis()}_$targetName")
            try {
                openInput(context, encFile).use { rawIn ->
                    BufferedInputStream(rawIn).use { bis ->
                        BufferedOutputStream(FileOutputStream(tempZip)).use { bos ->
                            UfmFileCrypto.decryptStream(
                                input = bis,
                                output = bos,
                                passphrase = passphrase,
                                totalBytes = totalBytes,
                                onProgress = { done, total ->
                                    if (total > 0) onPercent(((done * 50) / total).toInt().coerceIn(0, 50))
                                },
                                isCancelled = isCancelled
                            )
                        }
                    }
                }
                val extractResult = ArchiveManager.extract(
                    context = context,
                    archiveFile = tempZip,
                    destDir = parentDir,
                    onProgress = { pct -> onPercent(50 + (pct * 0.5f).toInt()) }
                )
                if (extractResult.isFailure) {
                    throw extractResult.exceptionOrNull() ?: IOException("Failed to extract decrypted folder")
                }
            } finally {
                tempZip.delete()
            }
        } else {
            val finalName = resolveNonCollidingName(context, parentDir, targetName)
            val isDestSaf = isSaf(context, parentDir)
            if (isDestSaf) {
                val destPath = "${parentDir.absolutePath.trimEnd('/')}/$finalName"
                var created = false
                try {
                    openInput(context, encFile).use { rawIn ->
                        BufferedInputStream(rawIn).use { bis ->
                            openOutput(context, destPath).use { rawOut ->
                                BufferedOutputStream(rawOut).use { bos ->
                                    created = true
                                    UfmFileCrypto.decryptStream(
                                        input = bis,
                                        output = bos,
                                        passphrase = passphrase,
                                        totalBytes = totalBytes,
                                        onProgress = { done, total ->
                                            if (total > 0) onPercent(((done * 100) / total).toInt().coerceIn(0, 100))
                                        },
                                        isCancelled = isCancelled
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
                val finalFile = File(parentDir, finalName)
                val tmpFile = File(parentDir, ".$finalName.tmp")
                try {
                    openInput(context, encFile).use { rawIn ->
                        BufferedInputStream(rawIn).use { bis ->
                            BufferedOutputStream(FileOutputStream(tmpFile)).use { bos ->
                                UfmFileCrypto.decryptStream(
                                    input = bis,
                                    output = bos,
                                    passphrase = passphrase,
                                    totalBytes = totalBytes,
                                    onProgress = { done, total ->
                                        if (total > 0) onPercent(((done * 100) / total).toInt().coerceIn(0, 100))
                                    },
                                    isCancelled = isCancelled
                                )
                            }
                        }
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

        if (deleteEncryptedAfter) {
            deleteSingle(context, encFile)
        }
    }

    private fun collectFilesRecursively(dir: File): List<File> {
        val result = mutableListOf<File>()
        val children = dir.listFiles() ?: return result
        for (child in children) {
            if (child.isDirectory) {
                result.addAll(collectFilesRecursively(child))
            } else {
                result.add(child)
            }
        }
        return result
    }

    private fun resolveNonCollidingName(context: Context, parentDir: File, desiredName: String): String {
        val existingNames = if (isSaf(context, parentDir)) {
            parentDir.listFiles()?.map { it.name }?.toHashSet() ?: emptySet()
        } else {
            parentDir.list()?.toHashSet() ?: emptySet()
        }
        if (desiredName !in existingNames) return desiredName

        val dotIdx = desiredName.lastIndexOf('.')
        val base = if (dotIdx > 0) desiredName.substring(0, dotIdx) else desiredName
        val ext = if (dotIdx > 0) desiredName.substring(dotIdx) else ""
        var counter = 1
        while (true) {
            val candidate = "$base ($counter)$ext"
            if (candidate !in existingNames) return candidate
            counter++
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
