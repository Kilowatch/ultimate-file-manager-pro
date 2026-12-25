package za.kilowatch.ultimatefilemanager.archive

import android.content.Context
import android.os.ParcelFileDescriptor
import android.os.StatFs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import rarclient.ExtractCallback
import rarclient.Rarclient
import za.kilowatch.ultimatefilemanager.storage.SafFile
import za.kilowatch.ultimatefilemanager.storage.SafTreeManager
import za.kilowatch.ultimatefilemanager.util.TransferConflictHelper
import za.kilowatch.ultimatefilemanager.tasks.BackgroundTaskPauseGate
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.UUID

/**
 * Native FOSS RAR1.5–RAR5 decompression bridge backed by `nwaples/rardecode/v2`
 * (BSD 2-Clause, compiled into the unified 16 KB-aligned `rclone.aar`).
 *
 * Pure parsing/naming helpers are free of `android.util.Log` for plain-JUnit testability.
 */
object RarArchiveEngine {

    private val PART_RAR_REGEX = Regex("^(.*)\\.part\\d+\\.rar$", RegexOption.IGNORE_CASE)
    private val LEGACY_R_VOL_REGEX = Regex("^(.*)\\.r\\d{2,3}$", RegexOption.IGNORE_CASE)
    private val STANDARD_RAR_REGEX = Regex("^(.*)\\.rar$", RegexOption.IGNORE_CASE)

    sealed class RarException(message: String, cause: Throwable? = null) : IOException(message, cause)
    class PasswordRequiredException(message: String, cause: Throwable? = null) : RarException(message, cause)
    class WrongPasswordException(message: String, cause: Throwable? = null) : RarException(message, cause)
    class MissingVolumeException(val volumeName: String, message: String, cause: Throwable? = null) : RarException(message, cause)
    class CorruptArchiveException(message: String, cause: Throwable? = null) : RarException(message, cause)
    class DiskFullException(message: String, cause: Throwable? = null) : RarException(message, cause)

    /**
     * Strips `.partN.rar`, `.rar`, or legacy `.rNN` volume suffixes to produce a clean archive base name.
     */
    fun parseBaseName(fileName: String): String {
        PART_RAR_REGEX.matchEntire(fileName)?.let { return it.groupValues[1] }
        LEGACY_R_VOL_REGEX.matchEntire(fileName)?.let { return it.groupValues[1] }
        STANDARD_RAR_REGEX.matchEntire(fileName)?.let { return it.groupValues[1] }
        return fileName.substringBeforeLast('.')
    }

    /**
     * Returns true if [fileName] is a RAR archive or multi-volume part (`.rar`, `.partN.rar`, `.r00`..`.r99`).
     */
    fun isRarVolumeFile(fileName: String): Boolean {
        return PART_RAR_REGEX.matches(fileName) ||
            LEGACY_R_VOL_REGEX.matches(fileName) ||
            STANDARD_RAR_REGEX.matches(fileName)
    }

    /**
     * Returns true if [fileName] explicitly indicates a multi-volume naming pattern (`.partN.rar` or `.rNN`).
     */
    fun isSplitNamingPattern(fileName: String): Boolean {
        return PART_RAR_REGEX.matches(fileName) || LEGACY_R_VOL_REGEX.matches(fileName)
    }

    /**
     * Finds sibling volume names in [parentNames] belonging to the same split RAR set as [primaryName].
     */
    fun findSiblingVolumes(parentNames: Collection<String>, primaryName: String): List<String> {
        val base = parseBaseName(primaryName)
        if (base.isEmpty()) return emptyList()
        return parentNames.filter { candidate ->
            isRarVolumeFile(candidate) && parseBaseName(candidate).equals(base, ignoreCase = true)
        }.sortedWith(compareBy({ !it.equals(primaryName, ignoreCase = true) }, { it.lowercase() }))
    }

    /**
     * Maps Go `rarclient` typed error prefixes into strongly-typed [RarException] or [CancellationException].
     */
    fun parseRarError(rawError: Throwable): Throwable {
        if (rawError is CancellationException || rawError is RarException) return rawError
        val msg = rawError.message.orEmpty()
        return when {
            msg.startsWith("ERR_CANCELLED:") -> CancellationException(msg.removePrefix("ERR_CANCELLED:").trim())
            msg.startsWith("ERR_PASSWORD_REQUIRED:") -> PasswordRequiredException(msg.removePrefix("ERR_PASSWORD_REQUIRED:").trim(), rawError)
            msg.startsWith("ERR_WRONG_PASSWORD:") -> WrongPasswordException(msg.removePrefix("ERR_WRONG_PASSWORD:").trim(), rawError)
            msg.startsWith("ERR_MISSING_VOLUME:") -> {
                val rest = msg.removePrefix("ERR_MISSING_VOLUME:")
                val colonIdx = rest.indexOf(':')
                val vol = if (colonIdx >= 0) rest.substring(0, colonIdx).trim() else ""
                val detail = if (colonIdx >= 0) rest.substring(colonIdx + 1).trim() else rest.trim()
                MissingVolumeException(vol, detail.ifEmpty { "Missing volume $vol" }, rawError)
            }
            msg.startsWith("ERR_DISK_FULL:") -> DiskFullException(msg.removePrefix("ERR_DISK_FULL:").trim(), rawError)
            msg.startsWith("ERR_CORRUPT:") -> CorruptArchiveException(msg.removePrefix("ERR_CORRUPT:").trim(), rawError)
            else -> rawError
        }
    }

    fun isPasswordRelatedError(error: Throwable?): Boolean {
        var cur: Throwable? = error
        while (cur != null) {
            if (cur is PasswordRequiredException || cur is WrongPasswordException) return true
            val msg = cur.message.orEmpty()
            if (msg.startsWith("ERR_PASSWORD_REQUIRED:") || msg.startsWith("ERR_WRONG_PASSWORD:")) return true
            cur = cur.cause
        }
        return false
    }

    /**
     * Converts a typed [RarException] into a localized user-friendly error message.
     */
    fun formatUserError(context: Context, error: Throwable?): String {
        var cur: Throwable? = error
        while (cur != null) {
            when (cur) {
                is MissingVolumeException -> {
                    return if (cur.volumeName.isNotEmpty()) {
                        context.getString(za.kilowatch.ultimatefilemanager.R.string.rar_error_missing_volume, cur.volumeName)
                    } else {
                        context.getString(za.kilowatch.ultimatefilemanager.R.string.rar_error_missing_volume_generic)
                    }
                }
                is WrongPasswordException -> return context.getString(za.kilowatch.ultimatefilemanager.R.string.rar_error_wrong_password)
                is DiskFullException -> return context.getString(za.kilowatch.ultimatefilemanager.R.string.rar_error_disk_full)
                is CorruptArchiveException -> return context.getString(za.kilowatch.ultimatefilemanager.R.string.rar_error_corrupt)
            }
            cur = cur.cause
        }
        return error?.message ?: context.getString(za.kilowatch.ultimatefilemanager.R.string.rar_error_corrupt)
    }

    fun cancelOperation(opId: String) {
        if (opId.isNotEmpty()) {
            Rarclient.cancelOperation(opId)
        }
    }

    /**
     * Lists entries in a RAR4/RAR5 archive (Local or SAF, single or multi-volume).
     */
    fun listEntries(
        context: Context?,
        archiveFile: File,
        password: String? = null
    ): List<ArchiveManager.ArchiveEntryInfo> {
        return withPreparedRarSource(context, archiveFile) { path, fd ->
            val rawJson = try {
                Rarclient.listEntries(path, fd, password ?: "")
            } catch (e: Exception) {
                throw parseRarError(e)
            }
            parseEntriesJson(rawJson)
        }
    }

    /**
     * Extracts all entries of a RAR4/RAR5 archive with live per-byte progress,
     * responsive mid-file cancellation, pause support, conflict resolution, and Zip Slip safety.
     */
    suspend fun extractAll(
        context: Context,
        archiveFile: File,
        destDir: File,
        password: String? = null,
        opId: String = UUID.randomUUID().toString(),
        pauseGate: BackgroundTaskPauseGate? = null,
        onArchiveProgress: ArchiveProgressListener? = null,
        onProgress: (Int) -> Unit = {},
        onConflict: (suspend (file: File, isFolder: Boolean, destSizeBytes: Long, applyToAllRef: BooleanArray) -> TransferConflictHelper.ConflictAction)? = null
    ) {
        val ctx = currentCoroutineContext()
        val job = ctx[kotlinx.coroutines.Job]
        val cancelHandle = job?.invokeOnCompletion { cause ->
            if (cause != null) {
                Rarclient.cancelOperation(opId)
            }
        }

        var applyToAllAction: TransferConflictHelper.ConflictAction? = null
        val startTime = System.currentTimeMillis()

        val callback = object : ExtractCallback {
            override fun onProgress(
                fileIndex: Long,
                totalFiles: Long,
                currentFile: String,
                entryBytes: Long,
                entryTotal: Long,
                totalBytesProcessed: Long,
                totalBytes: Long
            ) {
                if (pauseGate != null) {
                    try {
                        pauseGate.awaitIfPausedBlocking()
                    } catch (_: Throwable) {
                        Rarclient.cancelOperation(opId)
                        return
                    }
                }
                if (job?.isCancelled == true || Thread.currentThread().isInterrupted) {
                    Rarclient.cancelOperation(opId)
                    return
                }

                try {
                    val pct = if (totalBytes > 0L) {
                        ((totalBytesProcessed * 100L) / totalBytes).toInt().coerceIn(0, 100)
                    } else if (totalFiles > 0L) {
                        ((fileIndex * 100L) / totalFiles).toInt().coerceIn(0, 100)
                    } else {
                        0
                    }
                    val entryPct = if (entryTotal > 0L) {
                        ((entryBytes * 100L) / entryTotal).toInt().coerceIn(0, 100)
                    } else {
                        -1
                    }

                    val elapsed = System.currentTimeMillis() - startTime
                    val speed = if (elapsed > 300L) (totalBytesProcessed * 1000L) / elapsed else 0L
                    val eta = if (speed > 0L && totalBytes > totalBytesProcessed) {
                        ((totalBytes - totalBytesProcessed) * 1000L) / speed
                    } else {
                        0L
                    }

                    onArchiveProgress?.onProgress(
                        ArchiveProgress(
                            operation = ArchiveOperationType.EXTRACT,
                            archiveName = archiveFile.name,
                            currentFileName = currentFile,
                            fileIndex = fileIndex.toInt(),
                            totalFiles = totalFiles.toInt(),
                            bytesProcessed = totalBytesProcessed,
                            totalBytes = totalBytes,
                            percentage = pct,
                            speedBytesPerSec = speed,
                            estimatedRemainingMs = eta,
                            currentFilePercent = entryPct
                        )
                    )
                    onProgress(pct)
                } catch (_: Throwable) {
                    // Never allow an exception to cross the gomobile JNI boundary.
                }
            }

            override fun onConflict(destPath: String, isDir: Boolean, existingSize: Long): String {
                if (job?.isCancelled == true || Thread.currentThread().isInterrupted) {
                    Rarclient.cancelOperation(opId)
                    return "CANCEL"
                }
                return try {
                    val targetFile = File(destPath)
                    val action = applyToAllAction ?: if (onConflict != null) {
                        val applyToAllRef = booleanArrayOf(false)
                        val resolved = runBlocking(kotlinx.coroutines.Dispatchers.Default) {
                            val cancelListener = job?.invokeOnCompletion {
                                // Best-effort signal if parent job cancels while dialog is open.
                                Rarclient.cancelOperation(opId)
                            }
                            try {
                                onConflict.invoke(targetFile, isDir, existingSize, applyToAllRef)
                            } finally {
                                cancelListener?.dispose()
                            }
                        }
                        if (applyToAllRef[0]) {
                            applyToAllAction = resolved
                        }
                        resolved
                    } else {
                        TransferConflictHelper.ConflictAction.OVERWRITE
                    }

                    when (action) {
                        TransferConflictHelper.ConflictAction.OVERWRITE -> "OVERWRITE"
                        TransferConflictHelper.ConflictAction.SKIP -> "SKIP"
                        TransferConflictHelper.ConflictAction.CANCEL -> "CANCEL"
                        TransferConflictHelper.ConflictAction.KEEP_BOTH -> {
                            val parent = targetFile.parentFile ?: destDir
                            val unique = TransferConflictHelper.uniqueLocalFile(parent, targetFile.name)
                            "KEEP_BOTH:${unique.absolutePath}"
                        }
                    }
                } catch (_: Throwable) {
                    Rarclient.cancelOperation(opId)
                    "CANCEL"
                }
            }
        }

        try {
            ctx.ensureActive()
            withPreparedRarSource(context, archiveFile, isCancelled = { job?.isCancelled == true }) { path, fd ->
                try {
                    Rarclient.extractAll(opId, path, fd, destDir.absolutePath, password ?: "", callback)
                } catch (e: Exception) {
                    throw parseRarError(e)
                }
            }
        } finally {
            cancelHandle?.dispose()
        }
    }

    /**
     * Extracts a single matching entry from a RAR4/RAR5 archive to [destFile].
     */
    suspend fun extractSingleEntry(
        context: Context?,
        archiveFile: File,
        entryPath: String,
        destFile: File,
        password: String? = null,
        opId: String = UUID.randomUUID().toString(),
        onProgress: ((Int) -> Unit)? = null
    ) {
        val ctx = currentCoroutineContext()
        val job = ctx[kotlinx.coroutines.Job]
        val cancelHandle = job?.invokeOnCompletion { cause ->
            if (cause != null) {
                Rarclient.cancelOperation(opId)
            }
        }

        val callback = if (onProgress != null) {
            object : ExtractCallback {
                override fun onProgress(
                    fileIndex: Long,
                    totalFiles: Long,
                    currentFile: String,
                    entryBytes: Long,
                    entryTotal: Long,
                    totalBytesProcessed: Long,
                    totalBytes: Long
                ) {
                    if (job?.isCancelled == true) {
                        Rarclient.cancelOperation(opId)
                        return
                    }
                    try {
                        val pct = if (entryTotal > 0L) ((entryBytes * 100L) / entryTotal).toInt().coerceIn(0, 100) else 0
                        onProgress.invoke(pct)
                    } catch (_: Throwable) {
                        // Never allow an exception to cross the gomobile JNI boundary.
                    }
                }

                override fun onConflict(destPath: String, isDir: Boolean, existingSize: Long): String = "OVERWRITE"
            }
        } else {
            null
        }

        try {
            ctx.ensureActive()
            withPreparedRarSource(context, archiveFile, isCancelled = { job?.isCancelled == true }) { path, fd ->
                try {
                    Rarclient.extractSingleEntry(
                        opId,
                        path,
                        fd,
                        entryPath,
                        destFile.absolutePath,
                        password ?: "",
                        callback
                    )
                } catch (e: Exception) {
                    throw parseRarError(e)
                }
            }
        } finally {
            cancelHandle?.dispose()
        }
    }

    /**
     * Prepares either a direct local file path (`fd = -1`), a zero-copy SAF detached fd (`fd >= 0`)
     * for single-volume SAF RARs, or a space-checked staged directory for multi-volume SAF RARs.
     */
    private fun <T> withPreparedRarSource(
        context: Context?,
        archiveFile: File,
        isCancelled: () -> Boolean = { false },
        block: (path: String, fd: Long) -> T
    ): T {
        val isSaf = context != null && (
            archiveFile is SafFile ||
                SafTreeManager.isSafPath(archiveFile.absolutePath) ||
                (!archiveFile.canRead() && SafTreeManager.hasTreePermissionForPath(context, archiveFile.absolutePath))
            )

        if (!isSaf || context == null) {
            return block(archiveFile.absolutePath, -1L)
        }

        // Discover sibling volumes via SafTreeManager (SafFile does not override File.listFiles()).
        // Check siblings for ALL .rar/.partN.rar/.rNN files so legacy archive.rar + archive.r00 sets are detected.
        val parentPath = archiveFile.absolutePath.substringBeforeLast('/', "")
        val parentSafFiles = if (parentPath.isNotEmpty()) {
            SafTreeManager.listFiles(context, parentPath)
        } else {
            emptyList()
        }
        val siblingNames = if (parentSafFiles.isNotEmpty()) {
            findSiblingVolumes(parentSafFiles.map { it.name }, archiveFile.name)
        } else {
            emptyList()
        }

        if (siblingNames.size <= 1) {
            // Single-volume SAF RAR: open directly via ParcelFileDescriptor (zero multi-GB copy to cacheDir!).
            val docUri = SafTreeManager.getDocumentUriForPath(context, archiveFile.absolutePath)
            if (docUri != null) {
                val pfd = try {
                    context.contentResolver.openFileDescriptor(docUri, "r")
                } catch (_: Exception) {
                    null
                }
                if (pfd != null) {
                    val detachedFd = pfd.detachFd().toLong()
                    return try {
                        // Go's rarclient closes the detached fd via os.NewFile(...).Close().
                        block(archiveFile.name, detachedFd)
                    } catch (e: LinkageError) {
                        // Native library failed to load before Go took ownership of detachedFd.
                        runCatching { ParcelFileDescriptor.adoptFd(detachedFd.toInt()).close() }
                        throw e
                    }
                }
            }
        }

        // Multi-volume SAF RAR (or fallback if provider refused openFileDescriptor):
        // verify free space in cacheDir before staging sibling volumes.
        val stageDir = File(context.cacheDir, "rar_stage_${System.currentTimeMillis()}").apply { mkdirs() }
        try {
            val filesToStage: List<File> = if (siblingNames.size > 1) {
                val parentByName = parentSafFiles.associateBy { it.name }
                siblingNames.mapNotNull { parentByName[it] }
            } else {
                listOf(archiveFile)
            }

            val requiredBytes = filesToStage.sumOf { it.length().coerceAtLeast(0L) }
            val availableBytes = try {
                StatFs(context.cacheDir.absolutePath).availableBytes
            } catch (_: Exception) {
                Long.MAX_VALUE
            }
            if (requiredBytes > 0L && availableBytes < requiredBytes + 16L * 1024L * 1024L) {
                throw DiskFullException("Insufficient cache storage to stage multi-volume RAR archive")
            }

            val buf = ByteArray(256 * 1024)
            var primaryStaged = File(stageDir, archiveFile.name)
            for (vol in filesToStage) {
                if (isCancelled()) throw CancellationException("Extraction cancelled")
                val dst = File(stageDir, vol.name)
                SafTreeManager.openInputStream(context, vol.absolutePath)?.use { rawIn ->
                    BufferedInputStream(rawIn, buf.size).use { bis ->
                        BufferedOutputStream(FileOutputStream(dst), buf.size).use { bos ->
                            while (true) {
                                if (isCancelled()) throw CancellationException("Extraction cancelled")
                                val n = bis.read(buf)
                                if (n == -1) break
                                bos.write(buf, 0, n)
                            }
                        }
                    }
                } ?: throw IOException("Cannot read SAF volume: ${vol.name}")
                if (vol.name.equals(archiveFile.name, ignoreCase = true)) {
                    primaryStaged = dst
                }
            }
            return block(primaryStaged.absolutePath, -1L)
        } finally {
            stageDir.deleteRecursively()
        }
    }

    private fun parseEntriesJson(rawJson: String): List<ArchiveManager.ArchiveEntryInfo> {
        val arr = JSONArray(rawJson)
        val result = ArrayList<ArchiveManager.ArchiveEntryInfo>(arr.length())
        for (i in 0 until arr.length()) {
            val obj = arr.getJSONObject(i)
            result.add(
                ArchiveManager.ArchiveEntryInfo(
                    name = obj.optString("name", ""),
                    isDirectory = obj.optBoolean("isDir", false),
                    uncompressedSize = obj.optLong("size", 0L),
                    lastModified = obj.optLong("mtimeMs", 0L),
                    isEncrypted = obj.optBoolean("isEncrypted", false)
                )
            )
        }
        return result
    }
}
