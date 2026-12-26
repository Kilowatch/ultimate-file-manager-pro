package za.kilowatch.ultimatefilemanager.tools.common

import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Environment
import android.os.StatFs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.network.DropboxShareClient
import za.kilowatch.ultimatefilemanager.network.FtpShareClient
import za.kilowatch.ultimatefilemanager.network.GoogleDriveShareClient
import za.kilowatch.ultimatefilemanager.network.NetworkShare
import za.kilowatch.ultimatefilemanager.network.NetworkShareRepository
import za.kilowatch.ultimatefilemanager.network.NfsShareClient
import za.kilowatch.ultimatefilemanager.network.OnedriveShareClient
import za.kilowatch.ultimatefilemanager.network.OnlineStorage
import za.kilowatch.ultimatefilemanager.network.OnlineStorageRepository
import za.kilowatch.ultimatefilemanager.network.RCloneShareClient
import za.kilowatch.ultimatefilemanager.network.S3ShareClient
import za.kilowatch.ultimatefilemanager.network.ShareType
import za.kilowatch.ultimatefilemanager.network.SmbShareClient
import za.kilowatch.ultimatefilemanager.network.SshShareClient
import za.kilowatch.ultimatefilemanager.network.TvShareClient
import za.kilowatch.ultimatefilemanager.network.WebDavShareClient
import za.kilowatch.ultimatefilemanager.network.PairingManager
import za.kilowatch.ultimatefilemanager.storage.SafTreeManager
import za.kilowatch.ultimatefilemanager.util.GoRoLog
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID

/**
 * Unified staging, free-space validation, collision-safe output naming, SAF/local write-back,
 * media scanner notification, and temp cleanup helper for all Tools Hub workflows.
 */
object ToolFileStagingHelper {

    private const val TAG = "ToolFileStagingHelper"

    data class StagedFile(
        val originalPath: String,
        val localFile: File,
        val isTempCopy: Boolean
    )

    data class PublishResult(
        val savedLocations: List<String>,
        val destinationLabel: String,
        val fellBackToLocal: Boolean = false,
        val remoteError: String? = null
    )

    fun createSessionTempDir(context: Context, prefix: String = "tool"): File {
        val dir = File(context.cacheDir, "ufm_tools/${prefix}_${UUID.randomUUID().toString().take(8)}")
        dir.mkdirs()
        return dir
    }

    fun cleanupDir(dir: File?) {
        if (dir == null || !dir.exists()) return
        try {
            dir.deleteRecursively()
        } catch (e: Exception) {
            GoRoLog.w(TAG, "Failed cleaning up temp dir ${dir.absolutePath}: ${e.message}")
        }
    }

    /**
     * Stages a local path, SAF path, or content:// URI into a readable local File.
     */
    fun stageToLocalFile(context: Context, pathOrUri: String, tempDir: File): StagedFile? {
        return try {
            when {
                pathOrUri.startsWith("content://") -> {
                    val uri = Uri.parse(pathOrUri)
                    val displayName = resolveContentDisplayName(context, uri)
                        ?: "input_${System.currentTimeMillis()}"
                    val target = uniqueFile(tempDir, displayName)
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        FileOutputStream(target).use { output -> input.copyTo(output) }
                    } ?: return null
                    StagedFile(pathOrUri, target, isTempCopy = true)
                }
                SafTreeManager.isSaf(context, pathOrUri) -> {
                    val name = pathOrUri.substringAfterLast('/').ifBlank { "saf_input_${System.currentTimeMillis()}" }
                    val target = uniqueFile(tempDir, name)
                    SafTreeManager.openInputStream(context, pathOrUri)?.use { input ->
                        FileOutputStream(target).use { output -> input.copyTo(output) }
                    } ?: return null
                    StagedFile(pathOrUri, target, isTempCopy = true)
                }
                else -> {
                    val file = File(pathOrUri)
                    if (file.exists() && file.canRead() && file.length() > 0L) {
                        StagedFile(pathOrUri, file, isTempCopy = false)
                    } else {
                        null
                    }
                }
            }
        } catch (e: Exception) {
            GoRoLog.e(TAG, "Failed staging $pathOrUri", e)
            null
        }
    }

    fun displayNameForPath(context: Context, pathOrUri: String): String {
        if (pathOrUri.startsWith("content://")) {
            resolveContentDisplayName(context, Uri.parse(pathOrUri))?.takeIf { it.isNotBlank() }?.let {
                return it
            }
            val decoded = Uri.decode(pathOrUri)
            return decoded.substringAfterLast('/').substringAfterLast(':').ifBlank { "file" }
        }
        return File(pathOrUri).name.ifBlank { pathOrUri }
    }

    fun defaultOutputDirectory(context: Context, firstSourcePath: String? = null): File {
        if (!firstSourcePath.isNullOrBlank() &&
            !firstSourcePath.startsWith("content://") &&
            !SafTreeManager.isSaf(context, firstSourcePath)
        ) {
            val parent = File(firstSourcePath).parentFile
            val inAppCache = try {
                val cacheCanonical = context.cacheDir.canonicalPath
                val parentCanonical = parent?.canonicalPath ?: ""
                parentCanonical == cacheCanonical || parentCanonical.startsWith("$cacheCanonical${File.separator}")
            } catch (_: Exception) {
                firstSourcePath.startsWith(context.cacheDir.absolutePath)
            }
            if (!inAppCache && parent != null && parent.exists() && parent.canWrite()) {
                return parent
            }
        }
        val downloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        val ufmToolsDir = File(downloads, "UFM Tools")
        if (ufmToolsDir.exists() || ufmToolsDir.mkdirs()) {
            return ufmToolsDir
        }
        return context.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS) ?: context.filesDir
    }

    fun fallbackLocalDirectory(context: Context): File = defaultOutputDirectory(context, null)

    /**
     * Resolves a share ID across NetworkShareRepository, PairingManager (TV), and OnlineStorageRepository.
     */
    fun resolveShareById(context: Context, shareId: String): Pair<NetworkShare, OnlineStorage?>? {
        val fromRepo = NetworkShareRepository.getInstance(context).getById(shareId)
        if (fromRepo != null) return Pair(fromRepo, null)

        val pairedDev = PairingManager.getInstance(context).getPairedDevice(shareId)
        if (pairedDev != null) {
            val tvShare = NetworkShare(
                id = pairedDev.deviceId,
                name = pairedDev.name,
                type = ShareType.TV,
                host = pairedDev.lastIp,
                port = pairedDev.lastPort,
                readOnly = false
            )
            return Pair(tvShare, null)
        }

        val online = OnlineStorageRepository.getInstance(context).getById(shareId)
        if (online != null) {
            return Pair(online.toNetworkShare(), online)
        }
        return null
    }

    /**
     * Resolves the default Save Location using the confirmed priority:
     * 1. User's last-chosen Save Location (if still accessible / valid),
     * 2. Source file's parent directory (when local and writable),
     * 3. Fallback `Downloads/UFM Tools`.
     */
    fun resolveDefaultDestination(
        context: Context,
        firstSourcePath: String? = null
    ): ToolOutputDestination {
        val remembered = ToolPreferencesManager.getLastOutputDestination(context)
        if (remembered != null && isDestinationAccessible(context, remembered)) {
            return remembered
        }
        val dir = defaultOutputDirectory(context, firstSourcePath)
        return ToolOutputDestination.Local(dir.absolutePath, dir.absolutePath)
    }

    fun isDestinationAccessible(context: Context, dest: ToolOutputDestination): Boolean = when (dest) {
        is ToolOutputDestination.Local -> {
            if (SafTreeManager.isSaf(context, dest.dirPath)) {
                SafTreeManager.hasTreePermissionForPath(context, dest.dirPath)
            } else {
                val f = File(dest.dirPath)
                (f.exists() && f.isDirectory && f.canWrite()) ||
                    (!f.exists() && f.parentFile?.canWrite() == true)
            }
        }
        is ToolOutputDestination.Network -> {
            val share = resolveShareById(context, dest.shareId)?.first
            share != null && share.type != ShareType.DLNA && !share.readOnly
        }
    }

    /**
     * Returns a writable local working directory for a tool to produce its output files.
     * For direct local directories this is the destination directory itself; for SAF or
     * Network/Online destinations this is a temporary staging directory under [tempDir].
     */
    fun prepareWorkingOutputDir(
        context: Context,
        destination: ToolOutputDestination,
        tempDir: File
    ): File {
        if (destination is ToolOutputDestination.Local &&
            !SafTreeManager.isSaf(context, destination.dirPath)
        ) {
            val dir = File(destination.dirPath)
            if (dir.exists() || dir.mkdirs()) {
                if (dir.canWrite()) return dir
            }
        }
        return File(tempDir, "staged_out").apply { mkdirs() }
    }

    /**
     * Publishes one or more produced local output files to [destination].
     * - Local: ensures files live in [destination.dirPath] with collision-safe names and notifies MediaScanner.
     * - SAF: writes via [SafTreeManager.openOutputStream].
     * - Network / Online / rclone / Paired TV: uploads asynchronously; if upload fails, saves a fallback
     *   copy to `Downloads/UFM Tools` and sets [PublishResult.fellBackToLocal] = true so work is not lost.
     */
    suspend fun publishOutputFiles(
        context: Context,
        producedFiles: List<File>,
        destination: ToolOutputDestination,
        onProgress: ((completed: Int, total: Int) -> Unit)? = null
    ): PublishResult = withContext(Dispatchers.IO) {
        val validFiles = producedFiles.filter { it.exists() && it.isFile }
        if (validFiles.isEmpty()) {
            return@withContext PublishResult(emptyList(), destination.displayLabel)
        }

        when (destination) {
            is ToolOutputDestination.Local -> {
                if (SafTreeManager.isSaf(context, destination.dirPath)) {
                    val savedPaths = mutableListOf<String>()
                    val base = destination.dirPath.trimEnd('/')
                    val existingNames = runCatching {
                        SafTreeManager.listFiles(context, destination.dirPath).mapTo(HashSet()) { it.name }
                    }.getOrDefault(HashSet())
                    validFiles.forEachIndexed { idx, file ->
                        val uniqueName = ToolOutputDestination.uniqueFileName(file.name, existingNames)
                        existingNames.add(uniqueName)
                        val targetPath = "$base/$uniqueName"
                        val out = SafTreeManager.openOutputStream(context, targetPath)
                            ?: throw IOException("Cannot write to SAF destination: $targetPath")
                        out.use { output ->
                            FileInputStream(file).use { input -> input.copyTo(output) }
                        }
                        savedPaths.add(targetPath)
                        onProgress?.invoke(idx + 1, validFiles.size)
                    }
                    PublishResult(savedPaths, destination.displayLabel)
                } else {
                    val destDir = File(destination.dirPath).apply { if (!exists()) mkdirs() }
                    val finalFiles = mutableListOf<File>()
                    validFiles.forEachIndexed { idx, file ->
                        val alreadyInDest = try {
                            file.parentFile?.canonicalPath == destDir.canonicalPath
                        } catch (_: Exception) {
                            file.parentFile?.absolutePath == destDir.absolutePath
                        }
                        val target = if (alreadyInDest) {
                            file
                        } else {
                            val unique = uniqueFile(destDir, file.name)
                            if (!hasEnoughSpace(destDir, file.length())) {
                                throw IOException(context.getString(R.string.tool_error_low_storage))
                            }
                            FileInputStream(file).use { input ->
                                FileOutputStream(unique).use { output -> input.copyTo(output) }
                            }
                            unique
                        }
                        finalFiles.add(target)
                        onProgress?.invoke(idx + 1, validFiles.size)
                    }
                    notifyMediaScanner(context, finalFiles)
                    PublishResult(finalFiles.map { it.absolutePath }, destination.displayLabel)
                }
            }

            is ToolOutputDestination.Network -> {
                try {
                    val resolved = resolveShareById(context, destination.shareId)
                        ?: throw IOException("Network share not found: ${destination.shareId}")
                    val (baseShare, onlineStorage) = resolved
                    if (baseShare.type == ShareType.DLNA || baseShare.readOnly) {
                        throw UnsupportedOperationException(
                            context.getString(R.string.tool_upload_dlna_readonly)
                        )
                    }
                    if (onlineStorage != null && RCloneShareClient.isRCloneShare(baseShare)) {
                        RCloneShareClient.prepareForBrowse(onlineStorage)
                    }

                    val uploadedPaths = mutableListOf<String>()
                    validFiles.forEachIndexed { idx, file ->
                        val remoteFilePath = ToolOutputDestination.joinRemotePath(
                            destination.remotePath,
                            file.name
                        )
                        uploadSingleFileToNetwork(baseShare, remoteFilePath, file)
                        uploadedPaths.add("${destination.displayLabel.trimEnd('/')}/${file.name}")
                        onProgress?.invoke(idx + 1, validFiles.size)
                    }
                    PublishResult(uploadedPaths, destination.displayLabel)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    GoRoLog.e(TAG, "Remote upload failed, saving local fallback copy", e)
                    val fallbackDir = fallbackLocalDirectory(context)
                    val savedLocal = mutableListOf<File>()
                    validFiles.forEach { file ->
                        if (!hasEnoughSpace(fallbackDir, file.length())) {
                            throw IOException(context.getString(R.string.tool_error_low_storage))
                        }
                        val target = uniqueFile(fallbackDir, file.name)
                        FileInputStream(file).use { input ->
                            FileOutputStream(target).use { output -> input.copyTo(output) }
                        }
                        savedLocal.add(target)
                    }
                    notifyMediaScanner(context, savedLocal)
                    PublishResult(
                        savedLocations = savedLocal.map { it.absolutePath },
                        destinationLabel = fallbackDir.absolutePath,
                        fellBackToLocal = true,
                        remoteError = e.message ?: e.javaClass.simpleName
                    )
                }
            }
        }
    }

    private suspend fun uploadSingleFileToNetwork(
        baseShare: NetworkShare,
        fullRemotePath: String,
        localFile: File
    ) {
        var share = baseShare
        val effectivePath = if (share.isServerMode) {
            val split = ToolOutputDestination.splitSmbServerModePath(fullRemotePath)
            if (split == null || split.second.isEmpty()) {
                throw IOException("Select a folder inside an SMB share before saving")
            }
            share = share.copy(remotePath = split.first)
            split.second
        } else {
            fullRemotePath
        }

        if (share.type == ShareType.TV) {
            FileInputStream(localFile).use { input ->
                TvShareClient.uploadStream(share, effectivePath, input, localFile.length())
            }
            return
        }

        val outStream: OutputStream = when (share.type) {
            ShareType.SMB -> SmbShareClient.openOutputStream(share, effectivePath)
            ShareType.FTP -> FtpShareClient.openOutputStream(share, effectivePath)
            ShareType.AWS_S3, ShareType.IDRIVE_E2 -> S3ShareClient.openOutputStream(share, effectivePath)
            ShareType.WEBDAV -> WebDavShareClient.openOutputStream(share, effectivePath)
            ShareType.GOOGLE_DRIVE -> GoogleDriveShareClient.openOutputStream(share, effectivePath)
            ShareType.ONEDRIVE -> OnedriveShareClient.openOutputStream(share, effectivePath)
            ShareType.DROPBOX -> DropboxShareClient.openOutputStream(share, effectivePath)
            ShareType.SFTP, ShareType.SCP -> withContext(Dispatchers.IO) {
                SshShareClient.openOutputStream(share, effectivePath)
            }
            ShareType.NFS -> NfsShareClient.openOutputStream(share, effectivePath)
            ShareType.DLNA -> throw UnsupportedOperationException("DLNA is read-only")
            else -> throw IOException("Saving to ${share.type} is not supported")
        }

        outStream.use { output ->
            FileInputStream(localFile).use { input ->
                input.copyTo(output)
            }
        }
    }

    /**
     * Checks whether the destination filesystem has at least [requiredBytes] available.
     */
    fun hasEnoughSpace(targetDir: File, requiredBytes: Long): Boolean {
        return try {
            val probe = if (targetDir.exists()) targetDir else (targetDir.parentFile ?: targetDir)
            val stat = StatFs(probe.absolutePath)
            stat.availableBytes >= requiredBytes
        } catch (_: Exception) {
            true
        }
    }

    /**
     * Returns a non-colliding file in [dir] by auto-suffixing `_1`, `_2`, ... if needed.
     */
    fun uniqueFile(dir: File, desiredName: String): File {
        if (!dir.exists()) dir.mkdirs()
        val rawClean = desiredName.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim()
        val cleanName = if (rawClean.isEmpty() || rawClean == "." || rawClean == "..") "output" else rawClean
        var candidate = File(dir, cleanName)
        if (!candidate.exists()) return candidate

        val dotIdx = cleanName.lastIndexOf('.')
        val base = if (dotIdx > 0) cleanName.substring(0, dotIdx) else cleanName
        val ext = if (dotIdx > 0) cleanName.substring(dotIdx) else ""
        var counter = 1
        while (candidate.exists()) {
            candidate = File(dir, "${base}_$counter$ext")
            counter++
        }
        return candidate
    }

    /**
     * Renames multi-output files in [outDir] using [customPrefix] when provided
     * (e.g. "MyDoc" -> MyDoc_1.png, MyDoc_2.png). Returns original list when prefix is blank.
     */
    fun applyCustomPrefixToOutputs(
        outDir: File,
        outputs: List<File>,
        customPrefix: String?
    ): List<File> {
        val prefix = ToolOutputDestination.sanitizePrefix(customPrefix) ?: return outputs
        return outputs.mapIndexed { idx, file ->
            if (!file.exists()) return@mapIndexed file
            val ext = file.extension
            val desired = if (ext.isNotBlank()) "${prefix}_${idx + 1}.$ext" else "${prefix}_${idx + 1}"
            val target = uniqueFile(outDir, desired)
            if (file.renameTo(target)) target else file
        }
    }

    fun openInput(context: Context, path: String): InputStream? {
        return when {
            path.startsWith("content://") -> context.contentResolver.openInputStream(Uri.parse(path))
            SafTreeManager.isSaf(context, path) -> SafTreeManager.openInputStream(context, path)
            else -> try { File(path).inputStream() } catch (_: Exception) { null }
        }
    }

    fun openOutput(context: Context, path: String): OutputStream? {
        return when {
            SafTreeManager.isSaf(context, path) -> SafTreeManager.openOutputStream(context, path)
            else -> try { File(path).outputStream() } catch (_: Exception) { null }
        }
    }

    fun notifyMediaScanner(context: Context, files: List<File>) {
        val paths = files.filter { it.exists() }.map { it.absolutePath }.toTypedArray()
        if (paths.isNotEmpty()) {
            try {
                MediaScannerConnection.scanFile(context.applicationContext, paths, null, null)
            } catch (_: Exception) {
            }
        }
    }

    private fun resolveContentDisplayName(context: Context, uri: Uri): String? {
        return try {
            context.contentResolver.query(
                uri,
                arrayOf(android.provider.OpenableColumns.DISPLAY_NAME),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        } catch (_: Exception) {
            null
        }
    }
}
