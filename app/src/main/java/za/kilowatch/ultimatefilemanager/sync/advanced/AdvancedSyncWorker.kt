package za.kilowatch.ultimatefilemanager.sync.advanced

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.network.FtpShareClient
import za.kilowatch.ultimatefilemanager.network.NetworkFile
import za.kilowatch.ultimatefilemanager.network.NetworkShare
import za.kilowatch.ultimatefilemanager.network.NetworkShareRepository
import za.kilowatch.ultimatefilemanager.network.NfsShareClient
import za.kilowatch.ultimatefilemanager.network.OnlineStorageProvider
import za.kilowatch.ultimatefilemanager.network.OnlineStorageRepository
import za.kilowatch.ultimatefilemanager.network.RCloneShareClient
import za.kilowatch.ultimatefilemanager.network.S3ShareClient
import za.kilowatch.ultimatefilemanager.network.ShareType
import za.kilowatch.ultimatefilemanager.network.toNetworkShare
import za.kilowatch.ultimatefilemanager.network.SmbShareClient
import za.kilowatch.ultimatefilemanager.network.SshShareClient
import za.kilowatch.ultimatefilemanager.network.WebDavShareClient
import za.kilowatch.ultimatefilemanager.util.CopyHelper
import za.kilowatch.ultimatefilemanager.storage.FileTagsManager
import za.kilowatch.ultimatefilemanager.sync.SyncRemotePathResolver
import za.kilowatch.ultimatefilemanager.sync.SyncStorageHelper
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.io.OutputStream
import org.json.JSONArray
import org.json.JSONObject

class AdvancedSyncWorker(appContext: Context, params: WorkerParameters) :
    CoroutineWorker(appContext, params) {

    enum class TwoWayAction { UPLOAD, DOWNLOAD, CONFLICT, NONE }

    companion object {
        const val TAG = "AdvancedSyncWorker"
        const val CHANNEL_ID = "advanced_sync_channel"
        const val NOTIFICATION_ID_BASE = 2000
        /** Maximum number of automatic retries before WorkManager stops retrying this run. */
        const val MAX_RETRIES = 3
        private const val MTIME_TOLERANCE_MS = 2000L

        /** Pure helper: strips [baseRemotePath] prefix from [fullPath] and normalizes separators. */
        fun normalizeRelativePath(baseRemotePath: String, fullPath: String, fallbackName: String): String {
            val cleanBase = baseRemotePath.trim().replace('\\', '/').trim('/')
            val cleanFull = fullPath.trim().replace('\\', '/').trim('/')
            val rel = if (cleanBase.isNotEmpty() && cleanFull.startsWith("$cleanBase/")) {
                cleanFull.removePrefix("$cleanBase/")
            } else {
                cleanFull
            }
            return rel.trim('/').ifEmpty { fallbackName }
        }

        /** Pure helper: decides if a one-way sync needs to copy/upload/download a file. */
        fun needsOneWaySync(
            destExists: Boolean,
            srcSize: Long,
            destSize: Long?,
            srcMod: Long,
            destMod: Long
        ): Boolean {
            return !destExists ||
                destSize == null ||
                destSize != srcSize ||
                (srcMod > destMod && srcMod > 0L)
        }

        /** Pure helper: decides two-way action before applying conflict strategy. */
        fun decideTwoWayAction(
            localExists: Boolean,
            remoteExists: Boolean,
            localSize: Long,
            remoteSize: Long,
            localMod: Long,
            remoteMod: Long,
            mtimeToleranceMs: Long = MTIME_TOLERANCE_MS
        ): TwoWayAction {
            if (localExists && !remoteExists) return TwoWayAction.UPLOAD
            if (!localExists && remoteExists) return TwoWayAction.DOWNLOAD
            if (!localExists) return TwoWayAction.NONE
            if (localSize != remoteSize) return TwoWayAction.CONFLICT
            val diff = kotlin.math.abs(localMod - remoteMod)
            if ((localMod > 0L || remoteMod > 0L) && diff > mtimeToleranceMs) {
                return TwoWayAction.CONFLICT
            }
            return TwoWayAction.NONE
        }

        /** Pure helper: resolves a two-way conflict according to [conflictStrategy]. */
        fun resolveConflictStrategy(
            conflictStrategy: String,
            localMod: Long,
            remoteMod: Long
        ): TwoWayAction {
            return when (conflictStrategy) {
                "newest" -> if (localMod >= remoteMod) TwoWayAction.UPLOAD else TwoWayAction.DOWNLOAD
                "keep_local" -> TwoWayAction.UPLOAD
                "keep_remote" -> TwoWayAction.DOWNLOAD
                else -> TwoWayAction.NONE
            }
        }

        /** Pure helper: checks min/max age filters while guarding unknown (<= 0L) timestamps. */
        fun passesAgeFilter(
            lastMod: Long,
            nowMs: Long,
            minAgeMinutes: Long,
            maxAgeMinutes: Long
        ): Boolean {
            if (lastMod <= 0L) return true
            val age = nowMs - lastMod
            if (minAgeMinutes > 0L && age < minAgeMinutes * 60_000L) return false
            if (maxAgeMinutes > 0L && age > maxAgeMinutes * 60_000L) return false
            return true
        }
    }

    override suspend fun doWork(): Result {
        val profileId = inputData.getString("PROFILE_ID") ?: return Result.failure()
        val repo = AdvancedSyncProfileRepository.getInstance(applicationContext)
        val profile = repo.getById(profileId) ?: return Result.failure()

        if (!profile.enabled) return Result.success()

        val notificationId = NOTIFICATION_ID_BASE + profile.id.hashCode().rem(1000).let { if (it < 0) -it else it }

        if (profile.notificationsEnabled) {
            setupNotificationChannel()
            try {
                setForeground(getForegroundInfo())
            } catch (e: Exception) {
                Log.w(TAG, "Could not set foreground info for worker", e)
            }
        }

        Log.d(TAG, "Starting sync for profile '${profile.name}' (id=${profile.id}, dir=${profile.direction}, dest=${profile.networkShareId})")

        try {
            // ── Local destination path ──────────────────────────────────────────
            if (profile.destLocalUri.isNotEmpty()) {
                Log.d(TAG, "Using local destination: ${profile.destLocalUri}")
                val localValid = SyncStorageHelper.isValidDirectory(applicationContext, profile.localUri)
                if (!localValid) {
                    if (profile.notificationsEnabled) {
                        showErrorNotification(
                            applicationContext.getString(R.string.cannot_read_local_folder_for_profilename, profile.name),
                            profile.id.hashCode() + 10
                        )
                    }
                    return Result.failure()
                }

                var destValid = SyncStorageHelper.isValidDirectory(applicationContext, profile.destLocalUri)
                if (!destValid) {
                    SyncStorageHelper.createFolder(applicationContext, profile.destLocalUri)
                    destValid = SyncStorageHelper.isValidDirectory(applicationContext, profile.destLocalUri)
                }
                if (!destValid) {
                    Log.w(TAG, "Cannot access destination directory: ${profile.destLocalUri}")
                    if (profile.notificationsEnabled) {
                        showErrorNotification(
                            applicationContext.getString(R.string.cannot_read_local_folder_for_profilename, profile.name),
                            profile.id.hashCode() + 10
                        )
                    }
                    return Result.failure()
                }
                val localDir = SyncStorageHelper.resolveChildFile(applicationContext, profile.localUri, "")
                val destDir = SyncStorageHelper.resolveChildFile(applicationContext, profile.destLocalUri, "")
                try {
                    when (profile.direction) {
                        "upload" -> doLocalUpload(profile, localDir, destDir, notificationId)
                        "download" -> doLocalDownload(profile, localDir, destDir, notificationId)
                        "twoway" -> doLocalTwoway(profile, localDir, destDir, notificationId)
                        else -> Log.w(TAG, "Unknown direction: ${profile.direction}")
                    }
                } catch (e: Exception) {
                    if (e is kotlinx.coroutines.CancellationException) throw e
                    Log.e(TAG, "Local sync failed", e)
                    if (profile.notificationsEnabled) {
                        showErrorNotification(
                            applicationContext.getString(R.string.local_sync_failed_for_profilename, profile.name),
                            profile.id.hashCode() + 10
                        )
                    }
                    return Result.failure()
                }
                if (profile.notificationsEnabled) {
                    val nm = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                    nm.cancel(notificationId)
                }
                return Result.success()
            }

            // Resolve share — try network shares first, then online storages
            var share = NetworkShareRepository.getInstance(applicationContext).getById(profile.networkShareId)
            Log.d(TAG, "Share lookup: networkShareRepo returned ${share?.let { "${it.name} (${it.type})" } ?: "null"}")

            if (share == null) {
                // Check if this is an online storage
                val foundOnline = OnlineStorageRepository.getInstance(applicationContext).getById(profile.networkShareId)
                Log.d(TAG, "Online storage lookup: ${foundOnline?.let { "${it.displayName} (${it.provider})" } ?: "null"}")
                if (foundOnline != null) {
                    share = foundOnline.toNetworkShare()
                }
            }

            if (share == null) {
                // The repository may not have loaded yet (process restart / Direct Boot /
                // transient I/O error in load()). Retry silently — do NOT notify the user,
                // because this is almost always a transient state, not a real misconfiguration.
                Log.w(TAG, "Share not found for profile '${profile.name}' (attempt ${runAttemptCount + 1}/$MAX_RETRIES) — retrying")
                return if (runAttemptCount < MAX_RETRIES) Result.retry() else Result.success()
            }

            // Resolve effective share and true remote sub-path using SyncRemotePathResolver.
            // Isolates SMB server-mode dynamic share splitting from non-SMB protocols (WebDAV, SFTP, FTP, etc.).
            val (effectiveShare, syncRemotePath) = SyncRemotePathResolver.resolve(share, profile.remotePath)

            if (effectiveShare.remotePath.isEmpty() && effectiveShare.type == ShareType.SMB) {
                Log.w(TAG, "No SMB share path specified for profile '${profile.name}'")
                if (profile.notificationsEnabled) {
                    showErrorNotification(
                        applicationContext.getString(R.string.network_share_not_found_for_profilename, profile.name),
                        profile.id.hashCode() + 10
                    )
                }
                return Result.failure()
            }
            Log.d(TAG, "Resolved share: '${effectiveShare.name}' type=${effectiveShare.type} host=${effectiveShare.host} remotePath=${effectiveShare.remotePath}")

            // Test connection — skip test for online storage types (they handle auth differently)
            // RCLONE shares also skip the test — they use rclone RC, not direct HTTP.
            val connError = when {
                RCloneShareClient.isRCloneShare(effectiveShare) -> null
                else -> when (effectiveShare.type) {
                    ShareType.SMB    -> SmbShareClient.testConnection(effectiveShare)
                    ShareType.NFS    -> NfsShareClient.testConnection(effectiveShare)
                    ShareType.SFTP, ShareType.SCP -> SshShareClient.testConnection(applicationContext, effectiveShare)
                    ShareType.WEBDAV -> if (WebDavShareClient.testConnection(effectiveShare)) null else "WebDAV connection failed"
                    ShareType.DLNA   -> "DLNA does not support sync"
                    ShareType.FTP    -> FtpShareClient.testConnection(effectiveShare)
                    else             -> null // OneDrive, Google Drive, Dropbox, S3
                }
            }

            if (connError != null) {
                if (profile.notificationsEnabled) {
                    showErrorNotification(
                        applicationContext.getString(R.string.connection_lost_sync_paused_for_profilename, profile.name),
                        profile.id.hashCode() + 10
                    )
                }
                return Result.success()
            }

            // Resolve local folder
            val localValid = SyncStorageHelper.isValidDirectory(applicationContext, profile.localUri)
            if (!localValid) {
                if (profile.notificationsEnabled) {
                    showErrorNotification(
                        applicationContext.getString(R.string.cannot_read_local_folder_for_profilename, profile.name),
                        profile.id.hashCode() + 10
                    )
                }
                return Result.failure()
            }
            val localDir = SyncStorageHelper.resolveChildFile(applicationContext, profile.localUri, "")

            Log.d(TAG, "Connection test passed. Starting ${profile.direction} sync for '${profile.name}'")
            when (profile.direction) {
                "upload" -> doUpload(effectiveShare, profile, localDir, notificationId, syncRemotePath)
                "download" -> doDownload(effectiveShare, profile, localDir, notificationId, syncRemotePath)
                "twoway" -> doTwoway(effectiveShare, profile, localDir, notificationId, syncRemotePath)
                else -> Log.w(TAG, "Unknown direction: ${profile.direction}")
            }

            return Result.success()

        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            Log.e(TAG, "Sync failed", e)
            return Result.failure()
        } finally {
            if (profile.notificationsEnabled) {
                val nm = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                nm.cancel(notificationId)
                nm.cancel(notificationId + 1)
            }
            if (profile.instantSyncEnabled) {
                InstantSyncWatcher.onSyncCompleted(applicationContext, profile.id)
            }
        }
    }

    // ── Upload: local → remote ─────────────────────────────────────────────────

    private suspend fun doUpload(
        share: NetworkShare, profile: AdvancedSyncProfile, localDir: File, notificationId: Int,
        remotePath: String
    ) {
        val remoteFiles = if (profile.downloadSubfolders) {
            listRemoteFilesRecursive(share, remotePath, autoCreate = true)
        } else {
            listRemoteFiles(share, remotePath, autoCreate = true)
        }
        Log.d(TAG, "doUpload: ${remoteFiles.size} remote files, remotePath='$remotePath', recursive=${profile.downloadSubfolders}")
        val remoteByRel = remoteFiles.filter { !it.isDirectory }.associateBy { rf ->
            if (profile.downloadSubfolders) normalizeRelativePath(remotePath, rf.path, rf.name) else rf.name
        }

        val allLocalPairs = listLocalFilesRecursive(localDir, profile.downloadSubfolders)
        val localPairs = allLocalPairs
            .filter { (f, _) -> passesFilters(f.name, profile, f.absolutePath) }
            .filter { (f, _) -> passesSizeAgeFilters(f, profile) }
        Log.d(TAG, "doUpload: ${localPairs.size} files after filter in '${localDir.path}'")
        val filesToUpload = mutableListOf<Pair<File, String>>()

        for ((localFile, relPath) in localPairs) {
            val remoteFile = remoteByRel[relPath]
            val remoteSize = if (remoteFile != null) resolveRemoteSize(share, remoteFile.size, relPath, remotePath) else null
            val remoteTimestamp = remoteFile?.lastModified ?: 0L
            val localSize = SyncStorageHelper.getFileSize(applicationContext, localFile)
            val localMod = SyncStorageHelper.getLastModified(applicationContext, localFile)

            if (needsOneWaySync(remoteFile != null, localSize, remoteSize, localMod, remoteTimestamp)) {
                filesToUpload.add(localFile to relPath)
            }
        }

        if (filesToUpload.isEmpty()) {
            Log.d(TAG, "doUpload: No files to upload (local dir contents: ${allLocalPairs.size} files)")
        } else {
            uploadFiles(share, profile, filesToUpload, notificationId, remotePath)
        }

        // Sync deletions (upload direction): only delete remote files that UFM previously
        // uploaded AND no longer exist in the local source folder.
        if (profile.syncDeletions && profile.syncedFileHashes.isNotBlank()) {
            val previousHashes = try {
                org.json.JSONArray(profile.syncedFileHashes).let { arr ->
                    (0 until arr.length()).map { arr.getString(it) }.toSet()
                }
            } catch (e: Exception) { emptySet() }
            if (previousHashes.isNotEmpty()) {
                val currentLocalRels = allLocalPairs.map { it.second }.toSet()
                for ((relPath, remoteFile) in remoteByRel) {
                    val wasTracked = sha256(relPath) in previousHashes ||
                        (!relPath.contains('/') && sha256(remoteFile.name) in previousHashes)
                    if (wasTracked && relPath !in currentLocalRels) {
                        try {
                            deleteRemoteFileByType(share, SyncRemotePathResolver.buildRemoteFilePath(remotePath, relPath))
                            Log.d(TAG, "Upload deletion: removed '$relPath' from remote")
                        } catch (e: Exception) {
                            if (e is kotlinx.coroutines.CancellationException) throw e
                            Log.e(TAG, "Failed to delete remote '$relPath'", e)
                        }
                    }
                }
            }
        }

        val currentLocalHashes = allLocalPairs.map { sha256(it.second) }.toSet()
        profile.syncedFileHashes = org.json.JSONArray(currentLocalHashes.toList()).toString()
        val repo = AdvancedSyncProfileRepository.getInstance(applicationContext)
        repo.save(profile)
    }

    // ── Download: remote → local ───────────────────────────────────────────────

    private suspend fun doDownload(
        share: NetworkShare, profile: AdvancedSyncProfile, localDir: File, notificationId: Int,
        remotePath: String
    ) {
        val allRemoteFiles = try {
            if (profile.downloadSubfolders) {
                listRemoteFilesRecursive(share, remotePath, autoCreate = false)
            } else {
                listRemoteFiles(share, remotePath, autoCreate = false)
            }
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            Log.e(TAG, "Failed to access remote path '$remotePath' for profile '${profile.name}' — aborting download sync safely", e)
            if (profile.notificationsEnabled) {
                showErrorNotification(
                    applicationContext.getString(R.string.failed_to_access_remote_path_for_profilename, profile.name),
                    profile.id.hashCode() + 10
                )
            }
            return
        }
        val remoteFiles = allRemoteFiles
            .filter { !it.isDirectory }
            .filter { passesFilters(it.name, profile, it.path) }
            .filter { passesSizeAgeFilters(it, profile) }
        val localPairs = listLocalFilesRecursive(localDir, profile.downloadSubfolders)

        val filesToDownload = mutableListOf<NetworkFile>()

        for (remoteFile in remoteFiles) {
            val relPath = if (profile.downloadSubfolders) {
                normalizeRelativePath(remotePath, remoteFile.path, remoteFile.name)
            } else {
                remoteFile.name
            }
            val localFile = SyncStorageHelper.resolveChildFile(applicationContext, localDir.absolutePath, relPath)
            val localExists = SyncStorageHelper.exists(applicationContext, localFile.absolutePath)
            val localSize = if (localExists) SyncStorageHelper.getFileSize(applicationContext, localFile) else null
            val localMod = if (localExists) SyncStorageHelper.getLastModified(applicationContext, localFile) else 0L
            val resolvedRemoteSize = resolveRemoteSize(share, remoteFile.size, relPath, remotePath) ?: remoteFile.size

            if (needsOneWaySync(localExists, resolvedRemoteSize, localSize, remoteFile.lastModified, localMod)) {
                filesToDownload.add(remoteFile)
            }
        }

        if (filesToDownload.isEmpty()) {
            Log.d(TAG, "doDownload: No files to download")
        } else {
            downloadFiles(share, profile, localDir, filesToDownload, notificationId, remotePath)
        }

        // Sync deletions (download direction): only delete local files that UFM previously
        // downloaded AND no longer exist on the remote.
        if (profile.syncDeletions && profile.syncedFileHashes.isNotBlank()) {
            val previousHashes = try {
                org.json.JSONArray(profile.syncedFileHashes).let { arr ->
                    (0 until arr.length()).map { arr.getString(it) }.toSet()
                }
            } catch (e: Exception) { emptySet() }
            if (previousHashes.isNotEmpty()) {
                // Compare against ALL remote files (unfiltered) so files aging out of filters are never deleted locally
                val allRemoteRels = allRemoteFiles.filter { !it.isDirectory }.map { rf ->
                    if (profile.downloadSubfolders) normalizeRelativePath(remotePath, rf.path, rf.name) else rf.name
                }.toSet()
                for ((localFile, relPath) in localPairs) {
                    val wasTracked = sha256(relPath) in previousHashes ||
                        (!relPath.contains('/') && sha256(localFile.name) in previousHashes)
                    if (wasTracked && relPath !in allRemoteRels) {
                        if (SyncStorageHelper.delete(applicationContext, localFile)) {
                            Log.d(TAG, "Download deletion: removed '$relPath' from local")
                            notifyLocalFileDeleted(localFile)
                        }
                    }
                }
            }
        }

        val currentRemoteHashes = remoteFiles.map { rf ->
            val relPath = if (profile.downloadSubfolders) normalizeRelativePath(remotePath, rf.path, rf.name) else rf.name
            sha256(relPath)
        }.toSet()
        profile.syncedFileHashes = org.json.JSONArray(currentRemoteHashes.toList()).toString()
        val repo = AdvancedSyncProfileRepository.getInstance(applicationContext)
        repo.save(profile)
    }

    // ── Two-way: upload + download with conflict resolution ────────────────────

    private suspend fun doTwoway(
        share: NetworkShare, profile: AdvancedSyncProfile, localDir: File, notificationId: Int,
        remotePath: String
    ) {
        val rawRemoteFiles = if (profile.downloadSubfolders) {
            listRemoteFilesRecursive(share, remotePath, autoCreate = true)
        } else {
            listRemoteFiles(share, remotePath, autoCreate = true)
        }
        val remoteFiles = rawRemoteFiles
            .filter { !it.isDirectory }
            .filter { passesFilters(it.name, profile, it.path) }
            .filter { passesSizeAgeFilters(it, profile) }
        val remoteByRel = remoteFiles.associateBy { rf ->
            if (profile.downloadSubfolders) normalizeRelativePath(remotePath, rf.path, rf.name) else rf.name
        }

        val localPairs = listLocalFilesRecursive(localDir, profile.downloadSubfolders)
            .filter { (f, _) -> passesFilters(f.name, profile, f.absolutePath) }
            .filter { (f, _) -> passesSizeAgeFilters(f, profile) }
        val localByRel = localPairs.associate { (f, rel) -> rel to f }

        val toUpload = mutableListOf<Pair<File, String>>()
        val toDownload = mutableListOf<NetworkFile>()
        val conflicts = mutableListOf<Triple<File, NetworkFile, String>>()
        val conflictLog = JSONArray()

        for ((localFile, relPath) in localPairs) {
            val remoteFile = remoteByRel[relPath]
            val localSize = SyncStorageHelper.getFileSize(applicationContext, localFile)
            val localMod = SyncStorageHelper.getLastModified(applicationContext, localFile)
            val remoteSize = if (remoteFile != null) resolveRemoteSize(share, remoteFile.size, relPath, remotePath) ?: remoteFile.size else 0L
            val remoteMod = remoteFile?.lastModified ?: 0L

            when (decideTwoWayAction(true, remoteFile != null, localSize, remoteSize, localMod, remoteMod)) {
                TwoWayAction.UPLOAD -> toUpload.add(localFile to relPath)
                TwoWayAction.DOWNLOAD -> remoteFile?.let { toDownload.add(it) }
                TwoWayAction.CONFLICT -> if (remoteFile != null) conflicts.add(Triple(localFile, remoteFile, relPath))
                TwoWayAction.NONE -> {}
            }
        }

        // Files only on remote → download to local
        for ((relPath, remoteFile) in remoteByRel) {
            if (relPath !in localByRel) toDownload.add(remoteFile)
        }

        // Resolve conflicts honoring profile.conflictStrategy
        for ((localFile, remoteFile, relPath) in conflicts) {
            val localMod = SyncStorageHelper.getLastModified(applicationContext, localFile)
            when (resolveConflictStrategy(profile.conflictStrategy, localMod, remoteFile.lastModified)) {
                TwoWayAction.UPLOAD -> {
                    toUpload.add(localFile to relPath)
                    logConflict(conflictLog, relPath, "${profile.conflictStrategy} -> upload")
                }
                TwoWayAction.DOWNLOAD -> {
                    toDownload.add(remoteFile)
                    logConflict(conflictLog, relPath, "${profile.conflictStrategy} -> download")
                }
                else -> logConflict(conflictLog, relPath, "skipped")
            }
        }

        // Execute transfers
        if (toUpload.isNotEmpty()) uploadFiles(share, profile, toUpload, notificationId, remotePath)
        if (toDownload.isNotEmpty()) downloadFiles(share, profile, localDir, toDownload, notificationId + 1, remotePath)
        if (conflictLog.length() > 0) profile.conflictLogJson = conflictLog.toString(2)

        profile.lastSyncTime = System.currentTimeMillis()
        profile.lastSyncFileCount = toUpload.size + toDownload.size
        AdvancedSyncProfileRepository.getInstance(applicationContext).save(profile)
    }

    private fun listLocalOrSafFiles(dir: File): List<File> {
        return SyncStorageHelper.listFiles(applicationContext, dir.absolutePath)
    }

    private fun listLocalFilesRecursive(rootDir: File, includeSubfolders: Boolean): List<Pair<File, String>> {
        val result = mutableListOf<Pair<File, String>>()
        val visitedDirs = HashSet<String>()
        val queue = ArrayDeque<Pair<File, String>>()
        val rootCanonical = try { rootDir.canonicalPath } catch (_: Exception) { rootDir.absolutePath }
        visitedDirs.add(rootCanonical)
        queue.add(rootDir to "")
        while (queue.isNotEmpty()) {
            val (dir, prefix) = queue.removeFirst()
            val children = listLocalOrSafFiles(dir)
            for (child in children) {
                val rel = if (prefix.isEmpty()) child.name else "$prefix/${child.name}"
                if (child.isDirectory) {
                    if (includeSubfolders) {
                        val canon = try { child.canonicalPath } catch (_: Exception) { child.absolutePath }
                        if (visitedDirs.add(canon)) {
                            queue.add(child to rel)
                        }
                    }
                } else {
                    result.add(child to rel)
                }
            }
        }
        return result
    }

    private fun ensureLocalParentDirs(rootDir: File, relativePath: String) {
        if (!relativePath.contains('/')) return
        val segments = relativePath.substringBeforeLast('/').split('/').filter { it.isNotEmpty() }
        var acc = ""
        for (seg in segments) {
            acc = if (acc.isEmpty()) seg else "$acc/$seg"
            val dir = SyncStorageHelper.resolveChildFile(applicationContext, rootDir.absolutePath, acc)
            if (!SyncStorageHelper.isValidDirectory(applicationContext, dir.absolutePath)) {
                SyncStorageHelper.createFolder(applicationContext, dir.absolutePath)
            }
        }
    }

    private suspend fun ensureRemoteParentDirs(
        share: NetworkShare,
        baseRemotePath: String,
        relativePath: String,
        createdDirs: MutableSet<String>
    ) {
        if (!relativePath.contains('/')) return
        val segments = relativePath.substringBeforeLast('/').split('/').filter { it.isNotEmpty() }
        var acc = ""
        for (seg in segments) {
            acc = if (acc.isEmpty()) seg else "$acc/$seg"
            if (createdDirs.add(acc)) {
                try {
                    mkdirByType(share, SyncRemotePathResolver.buildRemoteFilePath(baseRemotePath, acc))
                } catch (e: Exception) {
                    if (e is kotlinx.coroutines.CancellationException) throw e
                    Log.d(TAG, "ensureRemoteParentDirs('$acc') note: ${e.message}")
                }
            }
        }
    }

    private suspend fun doLocalUpload(
        profile: AdvancedSyncProfile, srcDir: File, destDir: File, notificationId: Int
    ) {
        val rawDestPairs = listLocalFilesRecursive(destDir, profile.downloadSubfolders)
        val destByRel = rawDestPairs.associate { (f, rel) -> rel to f }
        val destSizes = destByRel.mapValues { SyncStorageHelper.getFileSize(applicationContext, it.value) }
        val destTimestamps = destByRel.mapValues { SyncStorageHelper.getLastModified(applicationContext, it.value) }

        val rawSrcPairs = listLocalFilesRecursive(srcDir, profile.downloadSubfolders)
        val srcPairs = rawSrcPairs
            .filter { (f, _) -> passesFilters(f.name, profile, f.absolutePath) }
            .filter { (f, _) -> passesSizeAgeFilters(f, profile) }
        Log.d(TAG, "doLocalUpload: ${srcPairs.size} files after filter in '${srcDir.path}', recursive=${profile.downloadSubfolders}")

        val filesToCopy = srcPairs.filter { (file, relPath) ->
            val destFile = destByRel[relPath]
            val srcLength = SyncStorageHelper.getFileSize(applicationContext, file)
            val destLength = destSizes[relPath]
            val srcMod = SyncStorageHelper.getLastModified(applicationContext, file)
            val destMod = destTimestamps[relPath] ?: 0L
            needsOneWaySync(destFile != null, srcLength, destLength, srcMod, destMod)
        }

        var syncedCount = 0
        var skippedMissingCount = 0
        val copiedFiles = mutableListOf<File>()

        for ((index, pair) in filesToCopy.withIndex()) {
            val (file, relPath) = pair
            if (profile.notificationsEnabled) {
                notifyProgress(profile.name, index + 1, filesToCopy.size, notificationId)
            }
            try {
                ensureLocalParentDirs(destDir, relPath)
                val destFile = SyncStorageHelper.resolveChildFile(applicationContext, destDir.absolutePath, relPath)
                InstantSyncWatcher.markWrittenByWorker(destFile.absolutePath)
                za.kilowatch.ultimatefilemanager.util.TransferConflictHelper.copyLocalToLocalAtomic(
                    src = file,
                    dest = destFile,
                    action = za.kilowatch.ultimatefilemanager.util.TransferConflictHelper.ConflictAction.OVERWRITE
                )
                syncedCount++
                copiedFiles.add(file)
            } catch (e: Exception) {
                za.kilowatch.ultimatefilemanager.util.LocalFileErrorClassifier.rethrowIfCancellation(e)
                if (za.kilowatch.ultimatefilemanager.util.LocalFileErrorClassifier.isMissingFileError(e)) {
                    skippedMissingCount++
                    Log.w(TAG, "Skipping vanished local file '$relPath': ${e.message}")
                } else {
                    Log.e(TAG, "Failed to copy '$relPath' locally", e)
                }
            }
        }
        if (profile.notificationsEnabled && skippedMissingCount > 0) {
            notifySkippedMissingSummary(profile.name, syncedCount, skippedMissingCount, notificationId)
        }

        // Move files: delete source after successful copy
        if (profile.moveFiles) {
            for (file in copiedFiles) {
                SyncStorageHelper.delete(applicationContext, file)
                Log.d(TAG, "Moved (deleted source): ${file.name}")
                notifyLocalFileDeleted(file)
            }
        }

        // Sync deletions
        if (profile.syncDeletions && profile.syncedFileHashes.isNotBlank()) {
            val previousHashes = try {
                org.json.JSONArray(profile.syncedFileHashes).let { arr ->
                    (0 until arr.length()).map { arr.getString(it) }.toSet()
                }
            } catch (e: Exception) { emptySet() }
            if (previousHashes.isNotEmpty()) {
                val currentSrcRels = rawSrcPairs.map { it.second }.toSet()
                for ((destFile, relPath) in rawDestPairs) {
                    val wasTracked = sha256(relPath) in previousHashes ||
                        (!relPath.contains('/') && sha256(destFile.name) in previousHashes)
                    if (wasTracked && relPath !in currentSrcRels) {
                        SyncStorageHelper.delete(applicationContext, destFile)
                        Log.d(TAG, "Local deletion: removed '$relPath' from destination")
                        notifyLocalFileDeleted(destFile)
                    }
                }
            }
        }

        val currentHashes = rawSrcPairs.map { sha256(it.second) }.toSet()
        profile.syncedFileHashes = org.json.JSONArray(currentHashes.toList()).toString()
        profile.lastSyncTime = System.currentTimeMillis()
        profile.lastSyncFileCount = syncedCount
        AdvancedSyncProfileRepository.getInstance(applicationContext).save(profile)
    }

    private suspend fun doLocalDownload(
        profile: AdvancedSyncProfile, srcDir: File, destDir: File, notificationId: Int
    ) {
        // For local download direction, source = destDir and destination = srcDir.
        // Pass profile directly without mutating direction so saved profile retains "download".
        doLocalUpload(profile, destDir, srcDir, notificationId)
    }

    private suspend fun doLocalTwoway(
        profile: AdvancedSyncProfile, srcDir: File, destDir: File, notificationId: Int
    ) {
        val rawDestPairs = listLocalFilesRecursive(destDir, profile.downloadSubfolders)
            .filter { (f, _) -> passesFilters(f.name, profile, f.absolutePath) }
            .filter { (f, _) -> passesSizeAgeFilters(f, profile) }
        val destByRel = rawDestPairs.associate { (f, rel) -> rel to f }
        val destSizes = destByRel.mapValues { SyncStorageHelper.getFileSize(applicationContext, it.value) }
        val destTimestamps = destByRel.mapValues { SyncStorageHelper.getLastModified(applicationContext, it.value) }

        val srcPairs = listLocalFilesRecursive(srcDir, profile.downloadSubfolders)
            .filter { (f, _) -> passesFilters(f.name, profile, f.absolutePath) }
            .filter { (f, _) -> passesSizeAgeFilters(f, profile) }
        val srcByRel = srcPairs.associate { (f, rel) -> rel to f }

        val toUpload = mutableListOf<Pair<File, String>>()
        val toDownloadFiles = mutableListOf<Pair<File, String>>()
        val conflicts = mutableListOf<Triple<File, File, String>>()
        val conflictLog = JSONArray()

        for ((srcFile, relPath) in srcPairs) {
            val destFile = destByRel[relPath]
            val destSize = destSizes[relPath] ?: 0L
            val destTime = destTimestamps[relPath] ?: 0L
            val srcSize = SyncStorageHelper.getFileSize(applicationContext, srcFile)
            val srcMod = SyncStorageHelper.getLastModified(applicationContext, srcFile)

            when (decideTwoWayAction(true, destFile != null, srcSize, destSize, srcMod, destTime)) {
                TwoWayAction.UPLOAD -> toUpload.add(srcFile to relPath)
                TwoWayAction.DOWNLOAD -> destFile?.let { toDownloadFiles.add(it to relPath) }
                TwoWayAction.CONFLICT -> if (destFile != null) conflicts.add(Triple(srcFile, destFile, relPath))
                TwoWayAction.NONE -> {}
            }
        }

        // Files only on destination → download to source
        for ((destFile, relPath) in rawDestPairs) {
            if (relPath !in srcByRel) toDownloadFiles.add(destFile to relPath)
        }

        // Resolve conflicts honoring profile.conflictStrategy
        for ((srcFile, destFile, relPath) in conflicts) {
            val srcMod = SyncStorageHelper.getLastModified(applicationContext, srcFile)
            val destMod = SyncStorageHelper.getLastModified(applicationContext, destFile)
            when (resolveConflictStrategy(profile.conflictStrategy, srcMod, destMod)) {
                TwoWayAction.UPLOAD -> {
                    toUpload.add(srcFile to relPath)
                    logConflict(conflictLog, relPath, "${profile.conflictStrategy} -> upload")
                }
                TwoWayAction.DOWNLOAD -> {
                    toDownloadFiles.add(destFile to relPath)
                    logConflict(conflictLog, relPath, "${profile.conflictStrategy} -> download")
                }
                else -> logConflict(conflictLog, relPath, "skipped")
            }
        }

        // Execute uploads (source → dest)
        var syncedCount = 0
        var skippedMissingCount = 0
        if (toUpload.isNotEmpty()) {
            for ((index, pair) in toUpload.withIndex()) {
                val (file, relPath) = pair
                if (profile.notificationsEnabled) {
                    notifyProgress(profile.name, index + 1, toUpload.size, notificationId)
                }
                try {
                    ensureLocalParentDirs(destDir, relPath)
                    val destFile = SyncStorageHelper.resolveChildFile(applicationContext, destDir.absolutePath, relPath)
                    InstantSyncWatcher.markWrittenByWorker(destFile.absolutePath)
                    za.kilowatch.ultimatefilemanager.util.TransferConflictHelper.copyLocalToLocalAtomic(
                        src = file,
                        dest = destFile,
                        action = za.kilowatch.ultimatefilemanager.util.TransferConflictHelper.ConflictAction.OVERWRITE
                    )
                    syncedCount++
                } catch (e: Exception) {
                    za.kilowatch.ultimatefilemanager.util.LocalFileErrorClassifier.rethrowIfCancellation(e)
                    if (za.kilowatch.ultimatefilemanager.util.LocalFileErrorClassifier.isMissingFileError(e)) {
                        skippedMissingCount++
                        Log.w(TAG, "Skipping vanished local file '$relPath' (twoway): ${e.message}")
                    } else {
                        Log.e(TAG, "Failed to copy '$relPath' locally (twoway)", e)
                    }
                }
            }
        }

        // Execute downloads (dest → source)
        if (toDownloadFiles.isNotEmpty()) {
            for ((index, pair) in toDownloadFiles.withIndex()) {
                val (file, relPath) = pair
                if (profile.notificationsEnabled) {
                    notifyProgress(profile.name, index + 1, toDownloadFiles.size, notificationId + 1)
                }
                try {
                    ensureLocalParentDirs(srcDir, relPath)
                    val targetSrcFile = SyncStorageHelper.resolveChildFile(applicationContext, srcDir.absolutePath, relPath)
                    InstantSyncWatcher.markWrittenByWorker(targetSrcFile.absolutePath)
                    za.kilowatch.ultimatefilemanager.util.TransferConflictHelper.copyLocalToLocalAtomic(
                        src = file,
                        dest = targetSrcFile,
                        action = za.kilowatch.ultimatefilemanager.util.TransferConflictHelper.ConflictAction.OVERWRITE
                    )
                    syncedCount++
                } catch (e: Exception) {
                    za.kilowatch.ultimatefilemanager.util.LocalFileErrorClassifier.rethrowIfCancellation(e)
                    if (za.kilowatch.ultimatefilemanager.util.LocalFileErrorClassifier.isMissingFileError(e)) {
                        skippedMissingCount++
                        Log.w(TAG, "Skipping vanished local file '$relPath' to source (twoway): ${e.message}")
                    } else {
                        Log.e(TAG, "Failed to copy '$relPath' to source (twoway)", e)
                    }
                }
            }
        }

        if (conflictLog.length() > 0) profile.conflictLogJson = conflictLog.toString(2)
        profile.lastSyncTime = System.currentTimeMillis()
        profile.lastSyncFileCount = syncedCount
        AdvancedSyncProfileRepository.getInstance(applicationContext).save(profile)
        if (profile.notificationsEnabled && skippedMissingCount > 0) {
            notifySkippedMissingSummary(profile.name, syncedCount, skippedMissingCount, notificationId)
        }
    }

    private fun notifySkippedMissingSummary(profileName: String, syncedCount: Int, skippedMissingCount: Int, notificationId: Int) {
        val notification = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setContentTitle(profileName)
            .setContentText(applicationContext.getString(R.string.sync_completed_skipped_missing, syncedCount, skippedMissingCount))
            .setSmallIcon(R.drawable.ic_network)
            .setOngoing(false)
            .setAutoCancel(true)
            .build()
        val nm = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(notificationId, notification)
    }

    /** Show a progress notification during sync. */
    private fun notifyProgress(profileName: String, index: Int, total: Int, notificationId: Int) {
        val notification = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setContentTitle(applicationContext.getString(R.string.advanced_sync_title))
            .setContentText(
                applicationContext.getString(
                    R.string.syncing_profilename_index_1filestouploadsize,
                    profileName, index, total
                )
            )
            .setSmallIcon(R.drawable.ic_sync_advanced)
            .setProgress(total, index, false)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
        val nm = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(notificationId, notification)
    }

    // ── Helpers ────────────────────────────────────────────────────────────────

    private fun logConflict(log: JSONArray, fileName: String, resolution: String) {
        log.put(JSONObject().apply {
            put("file", fileName)
            put("resolution", resolution)
            put("timestamp", System.currentTimeMillis())
        })
    }

    private suspend fun listRemoteFiles(
        share: NetworkShare,
        remotePath: String,
        autoCreate: Boolean = true
    ): List<NetworkFile> {
        var files: List<NetworkFile>? = null
        try {
            files = listFilesByType(share, remotePath)
        } catch (e: Exception) {
            if (!autoCreate) {
                Log.w(TAG, "Failed to list remote files for '$remotePath' (autoCreate=false)", e)
                throw e
            }
            Log.w(TAG, "Failed to list remote files, attempting to create directory", e)
        }

        if (files == null) {
            if (!autoCreate) {
                throw java.io.FileNotFoundException("Remote path not found: '$remotePath'")
            }
            try {
                mkdirByType(share, remotePath)
                files = listFilesByType(share, remotePath)
            } catch (e: Exception) {
                Log.e(TAG, "Failed to create or access remote path", e)
                throw e
            }
        }

        return files ?: emptyList()
    }

    private suspend fun listFilesByType(share: NetworkShare, remotePath: String): List<NetworkFile> {
        // RCLONE: use RCloneShareClient directly
        if (RCloneShareClient.isRCloneShare(share)) {
            return RCloneShareClient.listFiles(share, remotePath)
        }
        // Try direct client first, fall back to reflection-based online storage clients
        val directResult = try {
            when (share.type) {
                ShareType.SMB -> SmbShareClient.listFiles(share, remotePath)
                ShareType.NFS -> NfsShareClient.listFiles(share, remotePath)
                ShareType.SFTP, ShareType.SCP -> SshShareClient.listFiles(share, remotePath)
                ShareType.WEBDAV -> WebDavShareClient.listFiles(share, remotePath)
                ShareType.AWS_S3, ShareType.IDRIVE_E2 -> S3ShareClient.listFiles(share, remotePath)
                ShareType.DLNA -> throw UnsupportedOperationException("DLNA does not support sync")
                else -> null // Try reflection
            }
        } catch (e: Exception) {
            Log.w(TAG, "Direct listFiles failed for ${share.type}, trying reflection", e)
            null
        }
        if (directResult != null) return directResult
        // Fallback: use reflection for online storage clients
        val refResult = OnlineSyncHelper.tryListFiles(share, remotePath)
        if (refResult != null) return refResult
        // For non-FTP protocols, don't fall back to FTP
        return when (share.type) {
            ShareType.SFTP, ShareType.SCP, ShareType.WEBDAV, ShareType.AWS_S3, ShareType.IDRIVE_E2 ->
                throw java.io.IOException("Failed to list remote files (${share.type})")
            else -> FtpShareClient.listFiles(share, remotePath)
        }
    }

    private suspend fun mkdirByType(share: NetworkShare, remotePath: String) {
        // RCLONE: use RCloneShareClient directly
        if (RCloneShareClient.isRCloneShare(share)) {
            RCloneShareClient.mkdir(share, remotePath)
            return
        }
        val directSuccess = try {
            when (share.type) {
                ShareType.SMB -> { SmbShareClient.mkdir(share, remotePath); true }
                ShareType.FTP -> { FtpShareClient.mkdir(share, remotePath); true }
                ShareType.NFS -> { NfsShareClient.mkdir(share, remotePath); true }
                ShareType.SFTP, ShareType.SCP -> { SshShareClient.mkdir(share, remotePath); true }
                ShareType.WEBDAV -> { WebDavShareClient.mkdir(share, remotePath); true }
                ShareType.AWS_S3, ShareType.IDRIVE_E2 -> { S3ShareClient.mkdir(share, remotePath); true }
                ShareType.DLNA -> throw UnsupportedOperationException("DLNA does not support sync")
                else -> false // Try reflection
            }
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            Log.w(TAG, "Direct mkdir failed for ${share.type}, trying reflection", e)
            false
        }
        if (!directSuccess) {
            OnlineSyncHelper.tryMkdir(share, remotePath)
        }
    }

    private suspend fun resolveRemoteSize(
        share: NetworkShare, cachedSize: Long?, fileName: String, remotePath: String
    ): Long? {
        var size = cachedSize
        val fullPath = SyncRemotePathResolver.buildRemoteFilePath(remotePath, fileName)
        if (size == SmbShareClient.SIZE_UNKNOWN_SENTINEL && share.type == ShareType.SMB) {
            try {
                val candidate = SmbShareClient.getFileSize(share, fullPath)
                if (candidate != null) size = candidate
            } catch (e: Exception) {
                Log.w(TAG, "Lazy size query failed for $fileName", e)
            }
        }
        // For S3, WebDAV sizes are returned correctly by listFiles, no special handling needed.
        // SFTP/SCP sizes are also returned correctly by listFiles.
        return size
    }

    private suspend fun uploadFiles(
        share: NetworkShare, profile: AdvancedSyncProfile, files: List<Pair<File, String>>, notificationId: Int,
        remotePath: String
    ) {
        var syncedCount = 0
        var skippedMissingCount = 0
        val uploadedFiles = mutableListOf<Pair<File, String>>()
        val createdRemoteDirs = mutableSetOf<String>()

        for ((index, pair) in files.withIndex()) {
            val (file, relPath) = pair
            val name = file.name
            if (profile.notificationsEnabled) {
                val notification = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
                    .setContentTitle(applicationContext.getString(R.string.advanced_sync_title))
                    .setContentText(
                        applicationContext.getString(
                            R.string.syncing_profilename_index_1filestouploadsize,
                            profile.name, index + 1, files.size
                        )
                    )
                    .setSmallIcon(R.drawable.ic_sync_advanced)
                    .setOngoing(true)
                    .build()
                val nm = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                nm.notify(notificationId, notification)
            }

            try {
                ensureRemoteParentDirs(share, remotePath, relPath, createdRemoteDirs)
                val sourceSize = SyncStorageHelper.getFileSize(applicationContext, file)
                val remoteFilePath = SyncRemotePathResolver.buildRemoteFilePath(remotePath, relPath)
                val success = za.kilowatch.ultimatefilemanager.util.FileTransferGuard.guardedCopy(
                    sourceName = name,
                    sourceSize = sourceSize,
                    verifyDestSize = { za.kilowatch.ultimatefilemanager.util.TransferConflictHelper.getRemoteFileSize(share, remoteFilePath) },
                    doCopy = {
                        SyncStorageHelper.openInputStream(applicationContext, file).use { input ->
                            openOutputStreamForType(share, remoteFilePath).use { output ->
                                CopyHelper.copy(input, output, sourceSize)
                            }
                        }
                    }
                )
                if (success) {
                    syncedCount++
                    uploadedFiles.add(file to relPath)
                } else {
                    Log.e(TAG, "Upload failed after retries for $relPath")
                }
            } catch (e: Exception) {
                za.kilowatch.ultimatefilemanager.util.LocalFileErrorClassifier.rethrowIfCancellation(e)
                if (za.kilowatch.ultimatefilemanager.util.LocalFileErrorClassifier.isMissingFileError(e)) {
                    skippedMissingCount++
                    Log.w(TAG, "Skipping vanished local file during remote upload: $relPath (${e.message})")
                } else {
                    Log.e(TAG, "Failed to upload file $relPath", e)
                }
            }
        }

        Log.d(TAG, "Upload complete: $syncedCount/${files.size} files synced ($skippedMissingCount skipped missing) for '${profile.name}'")
        if (profile.notificationsEnabled && skippedMissingCount > 0) {
            notifySkippedMissingSummary(profile.name, syncedCount, skippedMissingCount, notificationId)
        }
        if (profile.moveFiles && profile.direction != "twoway" && uploadedFiles.isNotEmpty()) {
            for ((file, relPath) in uploadedFiles) {
                val sourceSize = SyncStorageHelper.getFileSize(applicationContext, file)
                val remoteSize = za.kilowatch.ultimatefilemanager.util.TransferConflictHelper.getRemoteFileSize(
                    share, SyncRemotePathResolver.buildRemoteFilePath(remotePath, relPath)
                )
                val isSafeToDelete = if (remoteSize <= 0L && sourceSize > 0L) {
                    false
                } else {
                    za.kilowatch.ultimatefilemanager.util.FileTransferGuard.requireSourceSafeToDelete(
                        remoteSize, sourceSize, file.name
                    )
                }
                if (isSafeToDelete) {
                    SyncStorageHelper.delete(applicationContext, file)
                    Log.d(TAG, "Moved (deleted source): $relPath")
                    notifyLocalFileDeleted(file)
                }
            }
        }
        profile.lastSyncTime = System.currentTimeMillis()
        profile.lastSyncFileCount = syncedCount
    }


    private suspend fun openOutputStreamForType(share: NetworkShare, remotePath: String): OutputStream {
        // RCLONE: use RCloneShareClient directly (temp file + copyfile upload)
        if (RCloneShareClient.isRCloneShare(share)) {
            return RCloneShareClient.openOutputStream(share, remotePath)
        }
        val directResult = try {
            when (share.type) {
                ShareType.SMB -> SmbShareClient.openOutputStream(share, remotePath)
                ShareType.NFS -> NfsShareClient.openOutputStream(share, remotePath)
                ShareType.SFTP, ShareType.SCP -> SshShareClient.openOutputStream(share, remotePath)
                ShareType.WEBDAV -> WebDavShareClient.openOutputStream(share, remotePath)
                ShareType.AWS_S3, ShareType.IDRIVE_E2 -> S3ShareClient.openOutputStream(share, remotePath)
                ShareType.DLNA -> throw UnsupportedOperationException("DLNA does not support sync")
                else -> null
            }
        } catch (e: Exception) {
            Log.w(TAG, "Direct openOutputStream failed for ${share.type}", e)
            null
        }
        if (directResult != null) return directResult
        val refResult = OnlineSyncHelper.tryOpenOutputStream(share, remotePath)
        if (refResult != null) return refResult
        return when (share.type) {
            ShareType.SFTP, ShareType.SCP, ShareType.WEBDAV, ShareType.AWS_S3, ShareType.IDRIVE_E2 ->
                throw java.io.IOException("Failed to open remote file for writing (${share.type})")
            else -> FtpShareClient.openOutputStream(share, remotePath)
        }
    }

    private suspend fun downloadFiles(
        share: NetworkShare, profile: AdvancedSyncProfile, localDir: File,
        files: List<NetworkFile>, notificationId: Int,
        remotePath: String
    ) {
        var syncedCount = 0
        val downloadedFiles = mutableListOf<NetworkFile>()
        for ((index, remoteFile) in files.withIndex()) {
            val name = remoteFile.name
            if (profile.notificationsEnabled) {
                val notification = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
                    .setContentTitle(applicationContext.getString(R.string.advanced_sync_title))
                    .setContentText(
                        applicationContext.getString(
                            R.string.syncing_profilename_index_1filestouploadsize,
                            profile.name, index + 1, files.size
                        )
                    )
                    .setSmallIcon(R.drawable.ic_sync_advanced)
                    .setOngoing(true)
                    .build()
                val nm = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                nm.notify(notificationId, notification)
            }

            try {
                // Determine the remote file path and local destination
                val remoteFilePath = if (remoteFile.path.isNotEmpty() && remoteFile.path != remoteFile.name)
                    remoteFile.path else SyncRemotePathResolver.buildRemoteFilePath(remotePath, name)
                // Preserve subdirectory structure when downloadSubfolders is enabled
                val relativePath = if (profile.downloadSubfolders) {
                    normalizeRelativePath(remotePath, remoteFile.path, name)
                } else {
                    name
                }
                ensureLocalParentDirs(localDir, relativePath)
                val localFile = SyncStorageHelper.resolveChildFile(applicationContext, localDir.absolutePath, relativePath)
                val targetPath = localFile.absolutePath
                InstantSyncWatcher.markWrittenByWorker(targetPath)

                val success = za.kilowatch.ultimatefilemanager.util.FileTransferGuard.guardedCopy(
                    sourceName = name,
                    sourceSize = remoteFile.size,
                    verifyDestSize = {
                        SyncStorageHelper.getFileSize(applicationContext, targetPath)
                    },
                    doCopy = {
                        openInputStreamForType(share, remoteFilePath).use { input ->
                            SyncStorageHelper.openOutputStream(applicationContext, targetPath).use { output ->
                                CopyHelper.copy(input, output, remoteFile.size)
                            }
                        }
                    }
                )
                if (success) {
                    // Preserve remote modification timestamp
                    if (remoteFile.lastModified > 0L) {
                        try {
                            localFile.setLastModified(remoteFile.lastModified)
                        } catch (_: Exception) {}
                    }
                    syncedCount++
                    downloadedFiles.add(remoteFile)
                } else {
                    Log.e(TAG, "Download failed after retries for $name")
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                Log.e(TAG, "Failed to download file $name", e)
            }
        }

        // Move files (cut): delete only remote source files confirmed downloaded (never in twoway)
        if (profile.moveFiles && profile.direction != "twoway" && downloadedFiles.isNotEmpty()) {
            for (remoteFile in downloadedFiles) {
                val rfPath = if (remoteFile.path.isNotEmpty() && remoteFile.path != remoteFile.name)
                    remoteFile.path else SyncRemotePathResolver.buildRemoteFilePath(remotePath, remoteFile.name)
                // Recompute local file path matching the download loop logic
                val rName = remoteFile.name
                val relativePath = if (profile.downloadSubfolders) {
                    normalizeRelativePath(remotePath, remoteFile.path, rName)
                } else {
                    rName
                }
                val localFile = SyncStorageHelper.resolveChildFile(applicationContext, localDir.absolutePath, relativePath)
                // Zero-byte guard: only delete remote source if local file has data
                val localSize = SyncStorageHelper.getFileSize(applicationContext, localFile.absolutePath)
                val isSafeToDelete = if (localSize <= 0L && remoteFile.size > 0L) {
                    false
                } else if (localSize <= 0L && remoteFile.size == 0L) {
                    SyncStorageHelper.exists(applicationContext, localFile.absolutePath)
                } else {
                    za.kilowatch.ultimatefilemanager.util.FileTransferGuard.requireSourceSafeToDelete(
                        localSize, remoteFile.size, remoteFile.name
                    )
                }
                if (isSafeToDelete) {
                    try {
                        deleteRemoteFileByType(share, rfPath)
                        Log.d(TAG, "Moved (deleted remote): ${remoteFile.name}")
                    } catch (e: Exception) {
                        Log.e(TAG, "Failed to delete remote '${remoteFile.name}' after download", e)
                    }
                }
            }
        }

        profile.lastSyncTime = System.currentTimeMillis()
        profile.lastSyncFileCount = syncedCount
    }

    private suspend fun deleteRemoteFileByType(share: NetworkShare, remotePath: String) {
        // RCLONE: use RCloneShareClient directly
        if (RCloneShareClient.isRCloneShare(share)) {
            RCloneShareClient.deleteFile(share, remotePath)
            return
        }
        val directSuccess = try {
            when (share.type) {
                ShareType.SMB -> { SmbShareClient.deleteFile(share, remotePath); true }
                ShareType.FTP -> { FtpShareClient.deleteFile(share, remotePath); true }
                ShareType.NFS -> { NfsShareClient.deleteFile(share, remotePath); true }
                ShareType.SFTP, ShareType.SCP -> { SshShareClient.delete(share, remotePath, false); true }
                ShareType.WEBDAV -> { WebDavShareClient.deleteFile(share, remotePath); true }
                ShareType.AWS_S3, ShareType.IDRIVE_E2 -> { S3ShareClient.deleteFile(share, remotePath); true }
                ShareType.DLNA -> throw UnsupportedOperationException("DLNA does not support sync")
                else -> false
            }
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            Log.w(TAG, "Direct deleteFile failed for ${share.type}, trying reflection", e)
            false
        }
        if (!directSuccess) {
            OnlineSyncHelper.tryDeleteFile(share, remotePath)
        }
    }

    private suspend fun openInputStreamForType(share: NetworkShare, remotePath: String): InputStream {
        // RCLONE: use RCloneShareClient directly (downloads to temp file)
        if (RCloneShareClient.isRCloneShare(share)) {
            return RCloneShareClient.openInputStream(share, remotePath).first
        }
        val directResult = try {
            when (share.type) {
                ShareType.SMB -> SmbShareClient.openInputStream(share, remotePath)
                ShareType.NFS -> NfsShareClient.openInputStream(share, remotePath)
                ShareType.SFTP, ShareType.SCP -> SshShareClient.openInputStream(share, remotePath)
                ShareType.WEBDAV -> WebDavShareClient.openInputStream(share, remotePath).first
                ShareType.AWS_S3, ShareType.IDRIVE_E2 -> S3ShareClient.openInputStream(share, remotePath).first
                ShareType.DLNA -> throw UnsupportedOperationException("DLNA does not support sync")
                else -> null
            }
        } catch (e: Exception) {
            Log.w(TAG, "Direct openInputStream failed for ${share.type}", e)
            null
        }
        if (directResult != null) return directResult
        // Only fall back to reflection for online storages, not for SFTP/SCP/etc.
        val reflectionResult = OnlineSyncHelper.tryOpenInputStream(share, remotePath)
        if (reflectionResult != null) return reflectionResult
        // Final fallback for traditional network protocols
        return when (share.type) {
            ShareType.SFTP, ShareType.SCP, ShareType.WEBDAV, ShareType.AWS_S3, ShareType.IDRIVE_E2 ->
                throw java.io.IOException("Failed to open remote file (${share.type})")
            else -> FtpShareClient.openInputStream(share, remotePath)
        }
    }

    // ── Notifications ──────────────────────────────────────────────────────────

    private fun setupNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val name = "Advanced Sync"
            val descriptionText = applicationContext.getString(R.string.background_file_synchronization)
            val importance = NotificationManager.IMPORTANCE_LOW
            val channel = NotificationChannel(CHANNEL_ID, name, importance).apply {
                description = descriptionText
            }
            val nm = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(channel)
        }
    }

    override suspend fun getForegroundInfo(): ForegroundInfo {
        val repo = AdvancedSyncProfileRepository.getInstance(applicationContext)
        val profileId = inputData.getString("PROFILE_ID") ?: ""
        val profile = repo.getById(profileId)
        val title = profile?.name ?: "Unknown"
        val notificationId = NOTIFICATION_ID_BASE + (profile?.id ?: profileId).hashCode().rem(1000).let { if (it < 0) -it else it }
        return createForegroundInfo(
            applicationContext.getString(R.string.syncing_title, title), notificationId
        )
    }

    private fun createForegroundInfo(content: String, notificationId: Int): ForegroundInfo {
        val notification = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setContentTitle(applicationContext.getString(R.string.advanced_sync_title))
            .setContentText(content)
            .setSmallIcon(R.drawable.ic_sync_advanced)
            .setOngoing(true)
            .build()

        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ForegroundInfo(notificationId, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(notificationId, notification)
        }
    }

    private fun showErrorNotification(message: String, notificationId: Int) {
        setupNotificationChannel()
        val notification = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setContentTitle(applicationContext.getString(R.string.advanced_sync_title))
            .setContentText(message)
            .setSmallIcon(R.drawable.ic_sync_advanced)
            .setAutoCancel(true)
            .build()

        val nm = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(notificationId, notification)
    }

    /** Recursively list all files in subfolders for the download direction. */
    private suspend fun listRemoteFilesRecursive(
        share: NetworkShare,
        remotePath: String,
        autoCreate: Boolean = true
    ): List<NetworkFile> {
        val all = mutableListOf<NetworkFile>()
        val queue = ArrayDeque<String>()
        queue.add(remotePath)
        var isRoot = true
        while (queue.isNotEmpty()) {
            val dir = queue.removeFirst()
            val files = if (isRoot) {
                isRoot = false
                listRemoteFiles(share, dir, autoCreate = autoCreate)
            } else {
                // Propagate errors so doDownload aborts safely before syncDeletions
                listRemoteFiles(share, dir, autoCreate = false)
            }
            for (f in files) {
                if (f.isDirectory) {
                    val subPath = if (dir.isEmpty()) f.name else "$dir/${f.name}"
                    queue.add(subPath)
                } else {
                    all.add(f.copy(path = if (dir.isEmpty()) f.name else "$dir/${f.name}"))
                }
            }
        }
        return all
    }

    /** Check if a file passes the extension and name filters for the given profile. */
    private fun passesFilters(fileName: String, profile: AdvancedSyncProfile, filePath: String? = null): Boolean {
        val lower = fileName.lowercase()
        // Extension filter
        if (profile.extensionMode != "all" && profile.extensionFilters.isNotBlank()) {
            val exts = profile.extensionFilters.split(",").map { it.trim().lowercase().removePrefix(".") }.filter { it.isNotEmpty() }
            val fileExt = lower.substringAfterLast('.', "")
            val matchesExt = fileExt.isNotEmpty() && exts.any { fileExt == it || fileExt.contains(it) }
            if (profile.extensionMode == "only" && !matchesExt) return false
            if (profile.extensionMode == "skip" && matchesExt) return false
        }
        // Name include pattern filter (runs first: include → exclude)
        if (profile.includePatterns.isNotBlank()) {
            val patterns = profile.includePatterns.split(",").map { it.trim().lowercase() }.filter { it.isNotEmpty() }
            if (patterns.none { lower.contains(it) }) return false
        }
        // Name exclude pattern filter
        if (profile.excludePatterns.isNotBlank()) {
            val patterns = profile.excludePatterns.split(",").map { it.trim().lowercase() }.filter { it.isNotEmpty() }
            if (patterns.any { lower.contains(it) }) return false
        }
        // Tag filtering logic
        val hasTagsAvailable = FileTagsManager.getAllCreatedTags(applicationContext).isNotEmpty()
        if (hasTagsAvailable && filePath != null) {
            val fileTags = FileTagsManager.getTags(applicationContext, filePath)

            // Check include tags
            val showInclude = profile.extensionMode == "all" || profile.extensionMode == "only"
            if (showInclude && profile.includeTags.isNotBlank()) {
                val incTags = profile.includeTags.split(",").map { it.trim() }.filter { it.isNotEmpty() }
                if (incTags.isNotEmpty() && !fileTags.any { it in incTags }) {
                    return false
                }
            }

            // Check exclude tags
            val showExclude = profile.extensionMode == "all" || profile.extensionMode == "skip"
            if (showExclude && profile.excludeTags.isNotBlank()) {
                val excTags = profile.excludeTags.split(",").map { it.trim() }.filter { it.isNotEmpty() }
                if (excTags.isNotEmpty() && fileTags.any { it in excTags }) {
                    return false
                }
            }
        }
        return true
    }

    /** Check if a file passes the size and age filters for the given profile. File must be [file] for size checks. */
    private fun passesSizeAgeFilters(file: File, profile: AdvancedSyncProfile): Boolean {
        val size = SyncStorageHelper.getFileSize(applicationContext, file)
        if (profile.minSizeBytes > 0L && size < profile.minSizeBytes) return false
        if (profile.maxSizeBytes > 0L && size > profile.maxSizeBytes) return false
        val lastMod = SyncStorageHelper.getLastModified(applicationContext, file)
        return passesAgeFilter(lastMod, System.currentTimeMillis(), profile.minAgeMinutes, profile.maxAgeMinutes)
    }

    /** Check size/age filters for a remote file using its size and lastModified. */
    private fun passesSizeAgeFilters(remoteFile: NetworkFile, profile: AdvancedSyncProfile): Boolean {
        val knownSize = remoteFile.size >= 0L && remoteFile.size != SmbShareClient.SIZE_UNKNOWN_SENTINEL
        if (knownSize) {
            if (profile.minSizeBytes > 0L && remoteFile.size < profile.minSizeBytes) return false
            if (profile.maxSizeBytes > 0L && remoteFile.size > profile.maxSizeBytes) return false
        }
        return passesAgeFilter(remoteFile.lastModified, System.currentTimeMillis(), profile.minAgeMinutes, profile.maxAgeMinutes)
    }

    /** SHA-256 hash of a string, for tracking synced files without storing plain-text names. */
    private fun sha256(input: String): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        return digest.digest(input.toByteArray()).joinToString("") { "%02x".format(it) }
    }

    /** Notify MediaScanner and IndexingRepository when a local file is deleted by sync. */
    private fun notifyLocalFileDeleted(file: File) {
        val path = file.absolutePath
        za.kilowatch.ultimatefilemanager.util.MediaScannerNotifier.scanFile(applicationContext, path)
        val (storageId, _) = za.kilowatch.ultimatefilemanager.indexing.IndexingRepository.resolveStorageForPath(path)
        if (storageId.isNotEmpty()) {
            za.kilowatch.ultimatefilemanager.indexing.IndexingRepository.getInstance(applicationContext)
                .handleFileDeleted(path, storageId)
        }
        InstantSyncWatcher.notifyFolderChangedBroadcast(applicationContext, file.parent ?: "")
    }
}
