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
     * Cleans up any temporary files downloaded by NetworkBrowserActivity's unified picker
     * (`cacheDir/unified_picker`) that belong to [paths] (or all stale unified_picker files older
     * than 30 minutes).
     */
    fun cleanupUnifiedPickerFiles(context: Context, paths: Collection<String> = emptyList()) {
        val pickerDir = File(context.cacheDir, "unified_picker")
        if (!pickerDir.exists()) return
        val pickerCanonical = runCatching { pickerDir.canonicalPath }.getOrDefault(pickerDir.absolutePath)
        for (p in paths) {
            if (p.startsWith("content://")) continue
            val f = File(p)
            val canon = runCatching { f.canonicalPath }.getOrDefault(f.absolutePath)
            if (canon.startsWith("$pickerCanonical${File.separator}") && f.exists()) {
                runCatching { f.delete() }
            }
        }
        val cutoff = System.currentTimeMillis() - 30L * 60L * 1000L
        pickerDir.listFiles()?.forEach { child ->
            if (child.isFile && child.lastModified() < cutoff) {
                runCatching { child.delete() }
            }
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
                    if (file.exists() && file.canRead() && file.isFile) {
                        val pickerDir = File(context.cacheDir, "unified_picker")
                        val isFromUnifiedPicker = runCatching {
                            file.canonicalPath.startsWith("${pickerDir.canonicalPath}${File.separator}")
                        }.getOrDefault(false)
                        StagedFile(pathOrUri, file, isTempCopy = isFromUnifiedPicker)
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
        if ((ufmToolsDir.exists() || ufmToolsDir.mkdirs()) && ufmToolsDir.canWrite()) {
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
        val validFiles = producedFiles.filter { it.exists() && it.isFile && it.length() > 0L }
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
                        val inputStream = za.kilowatch.ultimatefilemanager.util.LocalFileErrorClassifier.openLocalInputStreamOrNull(file)
                        if (inputStream == null) {
                            GoRoLog.w(TAG, "Skipping vanished tool output during SAF publish: ${file.name}")
                            return@forEachIndexed
                        }
                        val uniqueName = ToolOutputDestination.uniqueFileName(file.name, existingNames)
                        existingNames.add(uniqueName)
                        val targetPath = "$base/$uniqueName"
                        inputStream.use { input ->
                            val out = SafTreeManager.openOutputStream(context, targetPath)
                                ?: throw IOException(context.getString(R.string.tool_error_write_failed))
                            out.use { output -> input.copyTo(output) }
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
                            val inputStream = za.kilowatch.ultimatefilemanager.util.LocalFileErrorClassifier.openLocalInputStreamOrNull(file)
                            if (inputStream == null) {
                                GoRoLog.w(TAG, "Skipping vanished tool output during local publish: ${file.name}")
                                return@forEachIndexed
                            }
                            try {
                                inputStream.use { input ->
                                    FileOutputStream(unique).use { output -> input.copyTo(output) }
                                }
                            } catch (t: Throwable) {
                                runCatching { unique.delete() }
                                throw t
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
                        ?: throw IOException(context.getString(R.string.tool_error_network_share_missing))
                    val (baseShare, onlineStorage) = resolved
                    if (baseShare.type == ShareType.DLNA || baseShare.readOnly) {
                        throw UnsupportedOperationException(
                            context.getString(R.string.tool_upload_dlna_readonly)
                        )
                    }
                    if (onlineStorage != null && RCloneShareClient.isRCloneShare(baseShare)) {
                        RCloneShareClient.prepareForBrowse(onlineStorage)
                    }

                    // Best-effort collision check so remote uploads never silently overwrite existing files
                    val existingRemoteNames = listRemoteFileNames(baseShare, destination.remotePath)

                    val uploadedPaths = mutableListOf<String>()
                    validFiles.forEachIndexed { idx, file ->
                        val uniqueName = ToolOutputDestination.uniqueFileName(file.name, existingRemoteNames)
                        existingRemoteNames.add(uniqueName)
                        val remoteFilePath = ToolOutputDestination.joinRemotePath(
                            destination.remotePath,
                            uniqueName
                        )
                        uploadSingleFileToNetwork(context, baseShare, remoteFilePath, file)
                        uploadedPaths.add("${destination.displayLabel.trimEnd('/')}/$uniqueName")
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
                        val inputStream = za.kilowatch.ultimatefilemanager.util.LocalFileErrorClassifier.openLocalInputStreamOrNull(file)
                        if (inputStream == null) {
                            GoRoLog.w(TAG, "Skipping vanished tool output during local fallback: ${file.name}")
                            return@forEach
                        }
                        if (!hasEnoughSpace(fallbackDir, file.length())) {
                            runCatching { inputStream.close() }
                            throw IOException(context.getString(R.string.tool_error_low_storage))
                        }
                        val target = uniqueFile(fallbackDir, file.name)
                        try {
                            inputStream.use { input ->
                                FileOutputStream(target).use { output -> input.copyTo(output) }
                            }
                        } catch (t: Throwable) {
                            runCatching { target.delete() }
                            throw t
                        }
                        savedLocal.add(target)
                    }
                    notifyMediaScanner(context, savedLocal)
                    PublishResult(
                        savedLocations = savedLocal.map { it.absolutePath },
                        destinationLabel = fallbackDir.absolutePath,
                        fellBackToLocal = true,
                        remoteError = e.message ?: context.getString(R.string.tool_error_upload_failed)
                    )
                }
            }
        }
    }

    private suspend fun listRemoteFileNames(
        baseShare: NetworkShare,
        remoteDir: String
    ): MutableSet<String> {
        return try {
            var share = baseShare
            val effectiveDir = if (share.isServerMode) {
                val split = ToolOutputDestination.splitSmbServerModePath(remoteDir) ?: return HashSet()
                share = share.copy(remotePath = split.first)
                split.second
            } else {
                remoteDir
            }
            val files = when (share.type) {
                ShareType.SMB -> SmbShareClient.listFiles(share, effectiveDir)
                ShareType.FTP -> FtpShareClient.listFiles(share, effectiveDir)
                ShareType.AWS_S3, ShareType.IDRIVE_E2 -> S3ShareClient.listFiles(share, effectiveDir)
                ShareType.WEBDAV -> WebDavShareClient.listFiles(share, effectiveDir)
                ShareType.GOOGLE_DRIVE -> GoogleDriveShareClient.listFiles(share, effectiveDir)
                ShareType.ONEDRIVE -> OnedriveShareClient.listFiles(share, effectiveDir)
                ShareType.DROPBOX -> DropboxShareClient.listFiles(share, effectiveDir)
                ShareType.SFTP, ShareType.SCP -> SshShareClient.listFiles(share, effectiveDir)
                ShareType.NFS -> NfsShareClient.listFiles(share, effectiveDir)
                ShareType.TV -> TvShareClient.listFiles(share, effectiveDir)
                else -> if (RCloneShareClient.isRCloneShare(share)) {
                    RCloneShareClient.listFiles(share, effectiveDir)
                } else emptyList()
            }
            files.mapTo(HashSet()) { it.name }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            HashSet()
        }
    }

    private suspend fun uploadSingleFileToNetwork(
        context: Context,
        baseShare: NetworkShare,
        fullRemotePath: String,
        localFile: File
    ) {
        var share = baseShare
        val effectivePath = if (share.isServerMode) {
            val split = ToolOutputDestination.splitSmbServerModePath(fullRemotePath)
            if (split == null || split.second.isEmpty()) {
                throw IOException(context.getString(R.string.tool_error_upload_failed))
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

        if (RCloneShareClient.isRCloneShare(share)) {
            RCloneShareClient.openOutputStream(share, effectivePath).use { output ->
                FileInputStream(localFile).use { input -> input.copyTo(output) }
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
            ShareType.DLNA -> throw UnsupportedOperationException(
                context.getString(R.string.tool_upload_dlna_readonly)
            )
            else -> throw IOException(context.getString(R.string.tool_error_upload_failed))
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
        val cleanName = ToolOutputDestination.sanitizeFileName(desiredName)
        var candidate = File(dir, cleanName)
        if (!candidate.exists()) return candidate

        val dotIdx = cleanName.lastIndexOf('.')
        val base = if (dotIdx > 0) cleanName.substring(0, dotIdx) else cleanName
        val ext = if (dotIdx > 0) cleanName.substring(dotIdx) else ""
        var counter = 1
        while (candidate.exists()) {
            candidate = File(dir, ToolOutputDestination.sanitizeFileName("${base}_$counter$ext"))
            counter++
        }
        return candidate
    }

    /**
     * Renames multi-output files in [outDir] using [customPrefix] when provided
     * (e.g. "MyDoc" -> MyDoc_1.png, MyDoc_2.png). Returns original list when prefix is blank.
     * Falls back to copy + delete when [File.renameTo] fails across mount points.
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
            if (file.renameTo(target)) {
                target
            } else {
                try {
                    FileInputStream(file).use { input ->
                        FileOutputStream(target).use { output -> input.copyTo(output) }
                    }
                    runCatching { file.delete() }
                    target
                } catch (_: Exception) {
                    runCatching { target.delete() }
                    file
                }
            }
        }
    }

    fun openInput(context: Context, path: String): InputStream? {
        return try {
            when {
                path.startsWith("content://") -> context.contentResolver.openInputStream(Uri.parse(path))
                SafTreeManager.isSaf(context, path) -> SafTreeManager.openInputStream(context, path)
                else -> za.kilowatch.ultimatefilemanager.util.LocalFileErrorClassifier.openLocalInputStreamOrNull(File(path))
            }
        } catch (_: Exception) {
            null
        }
    }

    fun openOutput(context: Context, path: String): OutputStream? {
        return when {
            SafTreeManager.isSaf(context, path) -> SafTreeManager.openOutputStream(context, path)
            else -> try { File(path).outputStream() } catch (_: Exception) { null }
        }
    }

    fun notifyMediaScanner(context: Context, files: List<File>) {
        val existing = files.filter { it.exists() }
        val paths = existing.map { it.absolutePath }.toTypedArray()
        if (paths.isNotEmpty()) {
            try {
                MediaScannerConnection.scanFile(context.applicationContext, paths, null, null)
            } catch (_: Exception) {
            }
            for (f in existing) {
                try {
                    za.kilowatch.ultimatefilemanager.UfmApplication.indexingRepository
                        .notifyFileCreatedOrModified(f)
                } catch (_: Exception) {
                }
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
