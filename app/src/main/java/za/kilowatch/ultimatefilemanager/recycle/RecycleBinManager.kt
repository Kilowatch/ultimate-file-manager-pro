package za.kilowatch.ultimatefilemanager.recycle

import android.content.Context
import android.webkit.MimeTypeMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import za.kilowatch.ultimatefilemanager.network.NetworkShare
import za.kilowatch.ultimatefilemanager.network.ShareType
import za.kilowatch.ultimatefilemanager.network.toNetworkShare
import java.io.File

/**
 * Result of a batch Recycle Bin operation, tracking succeeded and failed entry IDs.
 */
data class BatchOperationResult(
    val succeededIds: List<Long>,
    val failedIds: List<Long>,
    val conflictIds: List<Long> = emptyList()
) {
    val succeededCount: Int get() = succeededIds.size
    val failedCount: Int get() = failedIds.size
    val conflictCount: Int get() = conflictIds.size
    val totalCount: Int get() = succeededIds.size + failedIds.size + conflictIds.size
}

/**
 * Outcome of restoring a single Recycle Bin entry.
 */
enum class RestoreItemResult {
    RESTORED,
    CONFLICT_EXISTS,
    FAILED
}

object RecycleBinManager {
    const val TRASH_FOLDER_NAME = FolderDeleteRuleResolver.TRASH_FOLDER_NAME

    private lateinit var dao: RecycleBinDao
    private lateinit var appContext: Context

    fun init(context: Context) {
        appContext = context.applicationContext
        try {
            dao = RecycleBinDatabase.getInstance(context.applicationContext).recycleBinDao()
        } catch (e: Exception) {
            android.util.Log.e("RecycleBinManager", "Failed to initialize RecycleBin DAO", e)
        }
    }

    private fun ensureInitialized(context: Context? = null) {
        if (!::appContext.isInitialized || !::dao.isInitialized) {
            val ctx = context?.applicationContext ?: try { za.kilowatch.ultimatefilemanager.UfmApplication.instance } catch (_: Exception) { null }
            if (ctx != null) {
                if (!::appContext.isInitialized) appContext = ctx
                if (!::dao.isInitialized) {
                    try {
                        dao = RecycleBinDatabase.getInstance(ctx).recycleBinDao()
                    } catch (_: Exception) {}
                }
            }
        }
    }

    val isEnabled: Boolean
        get() {
            ensureInitialized()
            return if (::appContext.isInitialized) RecycleBinSettingsManager.isEnabled(appContext) else false
        }

    // ── Local file trash ─────────────────────────────────────────────────────

    suspend fun moveToTrash(
        context: Context,
        file: File,
        storageType: String,
        storageId: String,
        storageLabel: String
    ): Boolean = moveToTrashWithId(context, file, storageType, storageId, storageLabel) != null

    suspend fun moveToTrashWithId(
        context: Context,
        file: File,
        storageType: String,
        storageId: String,
        storageLabel: String
    ): Long? = withContext(Dispatchers.IO) {
        if (FolderDeleteRuleResolver.isInsideTrashFolder(file.absolutePath)) return@withContext null
        try {
            val trashDir = getTrashDir(file)
            if (!trashDir.exists()) trashDir.mkdirs()

            val uniqueName = uniqueTrashName(file.name)
            val trashFile = File(trashDir, uniqueName)
            val isSaf = file is za.kilowatch.ultimatefilemanager.storage.SafFile ||
                        za.kilowatch.ultimatefilemanager.storage.SafTreeManager.isSafPath(file.absolutePath) ||
                        za.kilowatch.ultimatefilemanager.storage.SafTreeManager.hasTreePermissionForPath(context, file.absolutePath)
            val isDir = if (isSaf) {
                (file as? za.kilowatch.ultimatefilemanager.storage.SafFile)?.isDirectory() == true ||
                za.kilowatch.ultimatefilemanager.storage.SafTreeManager.isDirectory(context, file.absolutePath)
            } else file.isDirectory

            val fileSize = if (isDir) 0L else if (isSaf) {
                za.kilowatch.ultimatefilemanager.storage.SafTreeManager.getFileSize(context, file.absolutePath).coerceAtLeast(0L)
            } else file.length()

            val ext = file.extension.lowercase()
            val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "*/*"
            val origPath = file.absolutePath
            val parentFolder = file.parent ?: ""
            val fileName = file.name

            val success = if (za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.canUseShizukuForPath(file.absolutePath)) {
                if (isDir) {
                    za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.move(file.absolutePath, trashFile.absolutePath) &&
                            za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.runCommand("chmod -R 777 '${trashFile.absolutePath.replace("'", "'\\''")}'").first == 0
                } else {
                    za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.copy(file.absolutePath, trashFile.absolutePath) &&
                            za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.delete(file.absolutePath)
                }
            } else if (isSaf) {
                if (isDir) {
                    trashFile.mkdirs()
                    val children = za.kilowatch.ultimatefilemanager.storage.SafTreeManager.walkSafTopDown(context, file.absolutePath)
                    var copyAllOk = true
                    for (child in children) {
                        val rel = child.absolutePath.removePrefix(file.absolutePath).trimStart('/')
                        if (rel.isEmpty()) continue
                        val destChild = File(trashFile, rel)
                        if (child.isDirectory) {
                            destChild.mkdirs()
                        } else {
                            destChild.parentFile?.mkdirs()
                            val inStream = za.kilowatch.ultimatefilemanager.storage.SafTreeManager.openInputStream(context, child.absolutePath)
                            if (inStream != null) {
                                inStream.use { input ->
                                    destChild.outputStream().use { output -> input.copyTo(output) }
                                }
                            } else {
                                copyAllOk = false
                            }
                        }
                    }
                    copyAllOk && za.kilowatch.ultimatefilemanager.storage.SafTreeManager.deleteRecursively(context, file.absolutePath)
                } else {
                    val inStream = za.kilowatch.ultimatefilemanager.storage.SafTreeManager.openInputStream(context, file.absolutePath)
                    if (inStream != null) {
                        var copyOk = false
                        try {
                            inStream.use { input ->
                                trashFile.outputStream().use { output ->
                                    input.copyTo(output)
                                    copyOk = true
                                }
                            }
                        } catch (_: Exception) {}
                        copyOk && za.kilowatch.ultimatefilemanager.storage.SafTreeManager.delete(context, file.absolutePath)
                    } else false
                }
            } else {
                if (isDir) {
                    file.renameTo(trashFile)
                } else {
                    file.copyTo(trashFile, overwrite = true)
                    file.delete()
                }
            }

            if (success) {
                try {
                    za.kilowatch.ultimatefilemanager.UfmApplication.indexingRepository.notifyPathDeleted(origPath, isDirectory = isDir)
                    za.kilowatch.ultimatefilemanager.indexing.recents.RecentsRepository.getInstance(context).removePath(origPath)
                    context.contentResolver.delete(
                        android.provider.MediaStore.Files.getContentUri("external"),
                        "${android.provider.MediaStore.MediaColumns.DATA} = ?",
                        arrayOf(origPath)
                    )
                } catch (_: Exception) {}
                val insertedId = dao.insert(RecycleBinEntity(
                    originalPath = origPath,
                    trashPath = trashFile.absolutePath,
                    fileName = fileName,
                    fileSize = fileSize,
                    mimeType = mime,
                    extension = ext,
                    dateDeleted = System.currentTimeMillis(),
                    storageType = storageType,
                    storageId = storageId,
                    storageLabel = storageLabel,
                    originalFolder = parentFolder,
                    isDirectory = isDir
                ))
                insertedId
            } else {
                null
            }
        } catch (e: Exception) {
            null
        }
    }

    // ── Network/cloud file trash ─────────────────────────────────────────────

    suspend fun moveNetworkToTrash(
        context: Context,
        share: NetworkShare,
        filePath: String,
        fileName: String,
        isDirectory: Boolean,
        fileSize: Long
    ): Boolean = moveNetworkToTrashWithId(context, share, filePath, fileName, isDirectory, fileSize) != null

    suspend fun moveNetworkToTrashWithId(
        context: Context,
        share: NetworkShare,
        filePath: String,
        fileName: String,
        isDirectory: Boolean,
        fileSize: Long
    ): Long? = withContext(Dispatchers.IO) {
        if (FolderDeleteRuleResolver.isInsideTrashFolder(filePath)) return@withContext null
        try {
            val trashFolder = TRASH_FOLDER_NAME
            val uniqueName = uniqueTrashName(fileName)
            val trashPath = "$trashFolder/$uniqueName"

            createNetworkDir(share, trashFolder)

            var actualTrashPath = trashPath
            var moved = try {
                renameNetwork(share, filePath, trashPath)
                true
            } catch (e: Exception) {
                false
            }

            if (!moved) {
                // Root-level mkdir/rename failed. Try same-directory .UFM_Recyclebin/
                val parentDir = filePath.substringBeforeLast("/", "")
                val localTrashPath = "$parentDir/$trashFolder/$uniqueName"
                createNetworkDir(share, "$parentDir/$trashFolder")
                try {
                    renameNetwork(share, filePath, localTrashPath)
                    actualTrashPath = localTrashPath
                    moved = true
                } catch (e2: Exception) {
                    // Last resort: copy+delete to root-level trash
                    copyToTrashNetwork(share, filePath, trashPath, fileSize)
                    deleteNetworkFile(share, filePath, isDirectory)
                    moved = true
                }
            }

            if (moved) {
                val ext = fileName.substringAfterLast('.', "").lowercase()
                val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "*/*"
                val insertedId = dao.insert(RecycleBinEntity(
                    originalPath = filePath,
                    trashPath = actualTrashPath,
                    fileName = fileName,
                    fileSize = if (isDirectory) 0L else fileSize,
                    mimeType = mime,
                    extension = ext,
                    dateDeleted = System.currentTimeMillis(),
                    storageType = share.type.name,
                    storageId = share.id,
                    storageLabel = share.name,
                    originalFolder = filePath.substringBeforeLast("/", ""),
                    isDirectory = isDirectory
                ))
                insertedId
            } else {
                null
            }
        } catch (e: Exception) {
            null
        }
    }

    // ── Restore ──────────────────────────────────────────────────────────────

    suspend fun restore(entity: RecycleBinEntity, skipExisting: Boolean = false): Boolean =
        restoreDetailed(entity, skipExisting) == RestoreItemResult.RESTORED

    suspend fun restoreDetailed(
        entity: RecycleBinEntity,
        skipExisting: Boolean = false
    ): RestoreItemResult = withContext(Dispatchers.IO) {
        ensureInitialized()
        try {
            if (entity.trashPath.startsWith("/")) {
                restoreLocal(entity, skipExisting)
            } else {
                restoreNetwork(entity, skipExisting)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            RestoreItemResult.FAILED
        }
    }

    private suspend fun restoreLocal(entity: RecycleBinEntity, skipExisting: Boolean): RestoreItemResult {
        val trashFile = File(entity.trashPath)
        if (!trashFile.exists()) {
            dao.delete(entity.id)
            return RestoreItemResult.FAILED
        }
        val isSafDest = za.kilowatch.ultimatefilemanager.storage.SafTreeManager.isSafPath(entity.originalPath) ||
                        za.kilowatch.ultimatefilemanager.storage.SafTreeManager.hasTreePermissionForPath(appContext, entity.originalPath)
        if (skipExisting) {
            val alreadyExists = if (isSafDest) {
                za.kilowatch.ultimatefilemanager.storage.SafTreeManager.exists(appContext, entity.originalPath)
            } else {
                File(entity.originalPath).exists()
            }
            if (alreadyExists) {
                return RestoreItemResult.CONFLICT_EXISTS
            }
        }
        val conflictAction = if (skipExisting) {
            za.kilowatch.ultimatefilemanager.util.TransferConflictHelper.ConflictAction.SKIP
        } else {
            za.kilowatch.ultimatefilemanager.util.TransferConflictHelper.ConflictAction.OVERWRITE
        }
        val success = try {
            if (isSafDest) {
                if (entity.isDirectory) {
                    var allCreated = za.kilowatch.ultimatefilemanager.storage.SafTreeManager.createFolder(appContext, entity.originalPath)
                    for (subFile in trashFile.walkTopDown()) {
                        val rel = subFile.relativeTo(trashFile).path
                        if (rel.isEmpty()) continue
                        val targetSafPath = za.kilowatch.ultimatefilemanager.storage.SafTreeManager.getSafChildPath(entity.originalPath, rel)
                        if (subFile.isDirectory) {
                            if (!za.kilowatch.ultimatefilemanager.storage.SafTreeManager.createFolder(appContext, targetSafPath)) {
                                allCreated = false
                            }
                        } else {
                            val targetSafFile = za.kilowatch.ultimatefilemanager.storage.SafFile(targetSafPath)
                            za.kilowatch.ultimatefilemanager.util.TransferConflictHelper.copyLocalToLocalAtomic(
                                subFile, targetSafFile, conflictAction
                            )
                        }
                    }
                    if (allCreated) {
                        trashFile.deleteRecursively()
                    }
                    allCreated
                } else {
                    val targetSafFile = za.kilowatch.ultimatefilemanager.storage.SafFile(entity.originalPath)
                    za.kilowatch.ultimatefilemanager.util.TransferConflictHelper.copyLocalToLocalAtomic(
                        trashFile, targetSafFile, conflictAction
                    )
                    if (!trashFile.delete()) {
                        android.util.Log.w("RecycleBinManager", "Restored SAF file but could not remove trash copy: ${trashFile.absolutePath}")
                    }
                    true
                }
            } else if (za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.canUseShizukuForPath(entity.originalPath)) {
                val originalFile = File(entity.originalPath)
                originalFile.parentFile?.mkdirs()
                if (entity.isDirectory) {
                    val moved = za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.move(trashFile.absolutePath, entity.originalPath)
                    if (!moved && skipExisting && originalFile.exists()) {
                        return RestoreItemResult.CONFLICT_EXISTS
                    }
                    moved
                } else {
                    val copied = za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.copy(trashFile.absolutePath, entity.originalPath)
                    if (copied) {
                        if (!za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.delete(trashFile.absolutePath)) {
                            android.util.Log.w("RecycleBinManager", "Restored Shizuku file but could not remove trash copy: ${trashFile.absolutePath}")
                        }
                    }
                    copied
                }
            } else {
                val originalFile = File(entity.originalPath)
                originalFile.parentFile?.mkdirs()
                if (entity.isDirectory) {
                    val renamed = trashFile.renameTo(originalFile)
                    if (!renamed && skipExisting && originalFile.exists()) {
                        return RestoreItemResult.CONFLICT_EXISTS
                    }
                    renamed
                } else {
                    // Prefer atomic same-volume rename to avoid copying large files back and forth.
                    if (trashFile.renameTo(originalFile)) {
                        true
                    } else if (skipExisting && originalFile.exists()) {
                        return RestoreItemResult.CONFLICT_EXISTS
                    } else {
                        trashFile.copyTo(originalFile, overwrite = !skipExisting)
                        if (!trashFile.delete()) {
                            android.util.Log.w("RecycleBinManager", "Restored file but could not remove trash copy: ${trashFile.absolutePath}")
                        }
                        true
                    }
                }
            }
        } catch (_: kotlin.io.FileAlreadyExistsException) {
            if (skipExisting) return RestoreItemResult.CONFLICT_EXISTS
            false
        }
        if (success) {
            dao.delete(entity.id)
            try {
                za.kilowatch.ultimatefilemanager.UfmApplication.indexingRepository.notifyFileCreatedOrModified(File(entity.originalPath))
            } catch (_: Exception) {}
        }
        return if (success) RestoreItemResult.RESTORED else RestoreItemResult.FAILED
    }

    private suspend fun restoreNetwork(entity: RecycleBinEntity, skipExisting: Boolean): RestoreItemResult {
        val share = resolveShareFromRepo(entity.storageId, entity.storageType) ?: return RestoreItemResult.FAILED
        if (skipExisting) {
            val parentDir = entity.originalPath.substringBeforeLast("/", "")
            val targetName = entity.originalPath.substringAfterLast("/", entity.fileName)
            val existing = try {
                listNetworkFiles(share, parentDir).any { it.name == targetName }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                false
            }
            if (existing) {
                return RestoreItemResult.CONFLICT_EXISTS
            }
        }
        return try {
            renameNetwork(share, entity.trashPath, entity.originalPath)
            dao.delete(entity.id)
            RestoreItemResult.RESTORED
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            // If rename fails, try copy+delete as fallback
            try {
                copyToTrashNetwork(share, entity.trashPath, entity.originalPath, entity.fileSize)
                deleteNetworkFile(share, entity.trashPath, entity.isDirectory)
                dao.delete(entity.id)
                RestoreItemResult.RESTORED
            } catch (e2: Exception) {
                if (e2 is CancellationException) throw e2
                RestoreItemResult.FAILED
            }
        }
    }

    private suspend fun listNetworkFiles(share: NetworkShare, path: String): List<za.kilowatch.ultimatefilemanager.network.NetworkFile> {
        return when (share.type) {
            ShareType.SMB -> za.kilowatch.ultimatefilemanager.network.SmbShareClient.listFiles(share, path)
            ShareType.FTP -> za.kilowatch.ultimatefilemanager.network.FtpShareClient.listFiles(share, path)
            ShareType.SFTP, ShareType.SCP -> za.kilowatch.ultimatefilemanager.network.SshShareClient.listFiles(share, path)
            ShareType.NFS -> za.kilowatch.ultimatefilemanager.network.NfsShareClient.listFiles(share, path)
            ShareType.TV -> za.kilowatch.ultimatefilemanager.network.TvShareClient.listFiles(share, path)
            ShareType.ONEDRIVE -> za.kilowatch.ultimatefilemanager.network.OnedriveShareClient.listFiles(share, path)
            ShareType.GOOGLE_DRIVE -> za.kilowatch.ultimatefilemanager.network.GoogleDriveShareClient.listFiles(share, path)
            ShareType.DROPBOX -> za.kilowatch.ultimatefilemanager.network.DropboxShareClient.listFiles(share, path)
            ShareType.AWS_S3, ShareType.IDRIVE_E2 -> za.kilowatch.ultimatefilemanager.network.S3ShareClient.listFiles(share, path)
            ShareType.WEBDAV -> za.kilowatch.ultimatefilemanager.network.WebDavShareClient.listFiles(share, path)
            ShareType.DLNA -> emptyList()
        }
    }

    // ── Permanent delete ─────────────────────────────────────────────────────

    suspend fun permanentDelete(entity: RecycleBinEntity): Boolean = withContext(Dispatchers.IO) {
        ensureInitialized()
        try {
            if (entity.trashPath.startsWith("/")) {
                permanentDeleteLocal(entity)
            } else {
                permanentDeleteNetwork(entity)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
    }

    private suspend fun permanentDeleteLocal(entity: RecycleBinEntity): Boolean {
        val trashFile = File(entity.trashPath)
        if (trashFile.exists()) {
            val deleted = if (entity.isDirectory) trashFile.deleteRecursively() else trashFile.delete()
            if (deleted) dao.delete(entity.id)
            return deleted
        }
        dao.delete(entity.id)
        return true
    }

    private suspend fun permanentDeleteNetwork(entity: RecycleBinEntity): Boolean {
        val share = resolveShareFromRepo(entity.storageId, entity.storageType) ?: return false
        try {
            deleteNetworkFile(share, entity.trashPath, entity.isDirectory)
            dao.delete(entity.id)
            return true
        } catch (e: Exception) {
            return false
        }
    }

    /**
     * Removes any recycle bin DB entries whose stored trashPath matches [trashPath]
     * (or lies beneath it when [isDirectory] is true). Matches both normalized
     * leading-slash paths and relative network paths without a leading slash.
     * When [storageId] is provided, restricts deletion to that storage/share so
     * identically named relative network paths on other shares are untouched.
     */
    suspend fun removeEntriesForDeletedTrashPath(
        trashPath: String,
        isDirectory: Boolean,
        storageId: String? = null
    ) = withContext(Dispatchers.IO) {
        ensureInitialized()
        if (!::dao.isInitialized) return@withContext
        try {
            val normalized = FolderDeleteRuleResolver.normalizePath(trashPath)
            val candidates = linkedSetOf(normalized)
            val withoutLeadingSlash = normalized.removePrefix("/")
            if (withoutLeadingSlash.isNotEmpty()) {
                candidates.add(withoutLeadingSlash)
            }
            for (candidate in candidates) {
                if (isDirectory) {
                    val escapedPrefix = "${FolderDeleteRuleResolver.escapeSqlLikePattern(candidate)}/%"
                    if (storageId != null) {
                        dao.deleteByTrashPathOrPrefixForStorage(storageId, candidate, escapedPrefix)
                    } else {
                        dao.deleteByTrashPathOrPrefix(candidate, escapedPrefix)
                    }
                } else {
                    if (storageId != null) {
                        dao.deleteByTrashPathForStorage(storageId, candidate)
                    } else {
                        dao.deleteByTrashPath(candidate)
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            android.util.Log.w("RecycleBinManager", "Failed to remove DB entry for deleted trash path: $trashPath", e)
        }
    }

    // ── Bulk operations ──────────────────────────────────────────────────────

    suspend fun emptyTrash(): Int = withContext(Dispatchers.IO) {
        try {
            val entries = getAllEntries()
            var count = 0
            for (entry in entries) {
                if (permanentDelete(entry)) count++
            }
            dao.deleteAll()
            count
        } catch (e: Exception) {
            0
        }
    }

    private suspend fun executeBatchByIds(
        ids: List<Long>,
        action: suspend (RecycleBinEntity) -> Boolean
    ): BatchOperationResult = withContext(Dispatchers.IO) {
        ensureInitialized()
        val succeeded = mutableListOf<Long>()
        val failed = mutableListOf<Long>()
        for (id in ids) {
            val entry = try {
                getById(id)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            if (entry == null) {
                // Entry was already removed concurrently; do not re-select a non-existent ID.
                continue
            }
            val ok = try {
                action(entry)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                false
            }
            if (ok) {
                succeeded.add(id)
            } else {
                failed.add(id)
            }
        }
        BatchOperationResult(succeededIds = succeeded, failedIds = failed)
    }

    suspend fun permanentDeleteByIdsDetailed(ids: List<Long>): BatchOperationResult =
        executeBatchByIds(ids) { permanentDelete(it) }

    suspend fun restoreByIdsDetailed(
        ids: List<Long>,
        skipExisting: Boolean = false
    ): BatchOperationResult = withContext(Dispatchers.IO) {
        ensureInitialized()
        val succeeded = mutableListOf<Long>()
        val failed = mutableListOf<Long>()
        val conflicts = mutableListOf<Long>()
        for (id in ids) {
            val entry = try {
                getById(id)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            if (entry == null) {
                continue
            }
            val result = try {
                restoreDetailed(entry, skipExisting)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                RestoreItemResult.FAILED
            }
            when (result) {
                RestoreItemResult.RESTORED -> succeeded.add(id)
                RestoreItemResult.CONFLICT_EXISTS -> conflicts.add(id)
                RestoreItemResult.FAILED -> failed.add(id)
            }
        }
        BatchOperationResult(succeededIds = succeeded, failedIds = failed, conflictIds = conflicts)
    }

    suspend fun permanentDeleteByIds(ids: List<Long>): Int =
        permanentDeleteByIdsDetailed(ids).succeededCount

    suspend fun restoreByIds(ids: List<Long>): Int =
        restoreByIdsDetailed(ids).succeededCount

    suspend fun validateEntries(): Int = withContext(Dispatchers.IO) {
        try {
            val entries = getAllEntries()
            var removed = 0
            for (entry in entries) {
                if (entry.trashPath.startsWith("/")) {
                    val trashFile = File(entry.trashPath)
                    if (!trashFile.exists()) {
                        dao.delete(entry.id)
                        removed++
                    }
                }
            }
            removed
        } catch (e: Exception) {
            0
        }
    }

    suspend fun isShareOnline(entity: RecycleBinEntity): Boolean = withContext(Dispatchers.IO) {
        if (entity.trashPath.startsWith("/")) return@withContext true
        try {
            val share = resolveShareFromRepo(entity.storageId, entity.storageType) ?: return@withContext false
            isNetworkShareReachable(share)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
    }

    fun getAllFlow(limit: Int = 500) = dao.getAllFlow(limit)

    suspend fun getAllEntries(pageSize: Int = 250): List<RecycleBinEntity> = withContext(Dispatchers.IO) {
        try {
            val all = mutableListOf<RecycleBinEntity>()
            var offset = 0
            while (true) {
                val chunk = dao.getPaged(limit = pageSize, offset = offset)
                all.addAll(chunk)
                if (chunk.size < pageSize) break
                offset += chunk.size
            }
            all
        } catch (e: Exception) {
            android.util.Log.e("RecycleBinManager", "Failed to load chunked recycle bin entries, falling back to limited query", e)
            try {
                dao.getAll(500)
            } catch (_: Exception) {
                emptyList()
            }
        }
    }

    suspend fun getCount(): Int = withContext(Dispatchers.IO) {
        try { dao.getCount() } catch (_: Exception) { 0 }
    }

    suspend fun getTotalFileSize(): Long = withContext(Dispatchers.IO) {
        try { dao.getTotalFileSize() } catch (_: Exception) { 0L }
    }

    suspend fun getFileCount(): Int = withContext(Dispatchers.IO) {
        try { dao.getFileCount() } catch (_: Exception) { 0 }
    }

    suspend fun getFolderCount(): Int = withContext(Dispatchers.IO) {
        try { dao.getFolderCount() } catch (_: Exception) { 0 }
    }

    suspend fun getDirectoryEntries(): List<RecycleBinEntity> = withContext(Dispatchers.IO) {
        try { dao.getDirectoryEntries() } catch (_: Exception) { emptyList() }
    }

    suspend fun getById(id: Long): RecycleBinEntity? = withContext(Dispatchers.IO) {
        dao.getById(id)
    }

    // ── Helpers ──────────────────────────────────────────────────────────────

    private suspend fun createNetworkDir(share: NetworkShare, dirPath: String) {
        try {
            when (share.type) {
                ShareType.SMB -> za.kilowatch.ultimatefilemanager.network.SmbShareClient.mkdir(share, dirPath)
                ShareType.FTP -> za.kilowatch.ultimatefilemanager.network.FtpShareClient.mkdir(share, dirPath)
                ShareType.SFTP, ShareType.SCP -> za.kilowatch.ultimatefilemanager.network.SshShareClient.mkdir(share, dirPath)
                ShareType.NFS -> za.kilowatch.ultimatefilemanager.network.NfsShareClient.mkdir(share, dirPath)
                ShareType.TV  -> za.kilowatch.ultimatefilemanager.network.TvShareClient.mkdir(share, dirPath)
                ShareType.WEBDAV -> za.kilowatch.ultimatefilemanager.network.WebDavShareClient.mkdir(share, dirPath)
                ShareType.ONEDRIVE -> za.kilowatch.ultimatefilemanager.network.OnedriveShareClient.mkdir(share, dirPath)
                ShareType.GOOGLE_DRIVE -> za.kilowatch.ultimatefilemanager.network.GoogleDriveShareClient.mkdir(share, dirPath)
                ShareType.DROPBOX -> za.kilowatch.ultimatefilemanager.network.DropboxShareClient.mkdir(share, dirPath)
                ShareType.AWS_S3, ShareType.IDRIVE_E2 -> za.kilowatch.ultimatefilemanager.network.S3ShareClient.mkdir(share, dirPath)
                ShareType.DLNA -> za.kilowatch.ultimatefilemanager.network.DlnaShareClient.mkdir(share, dirPath)
            }
        } catch (_: Exception) {}
    }

    private suspend fun copyToTrashNetwork(share: NetworkShare, fromPath: String, toPath: String, fileSize: Long = -1L) {
        val input = openNetworkStream(share, fromPath)
        input?.use { stream ->
            when (share.type) {
                ShareType.SMB -> za.kilowatch.ultimatefilemanager.network.SmbShareClient.openOutputStream(share, toPath).use { out -> stream.copyTo(out) }
                ShareType.FTP -> za.kilowatch.ultimatefilemanager.network.FtpShareClient.openOutputStream(share, toPath).use { out -> stream.copyTo(out) }
                ShareType.SFTP, ShareType.SCP -> za.kilowatch.ultimatefilemanager.network.SshShareClient.openOutputStream(share, toPath).use { out -> stream.copyTo(out) }
                ShareType.NFS -> za.kilowatch.ultimatefilemanager.network.NfsShareClient.openOutputStream(share, toPath).use { out -> stream.copyTo(out) }
                ShareType.TV -> za.kilowatch.ultimatefilemanager.network.TvShareClient.uploadStream(share, toPath, stream, fileSize)
                ShareType.ONEDRIVE -> za.kilowatch.ultimatefilemanager.network.OnedriveShareClient.uploadStream(share, toPath, stream, fileSize)
                ShareType.GOOGLE_DRIVE -> za.kilowatch.ultimatefilemanager.network.GoogleDriveShareClient.uploadStream(share, toPath, stream, fileSize)
                ShareType.DROPBOX -> za.kilowatch.ultimatefilemanager.network.DropboxShareClient.uploadStream(share, toPath, stream, fileSize) {}
                ShareType.AWS_S3, ShareType.IDRIVE_E2 -> za.kilowatch.ultimatefilemanager.network.S3ShareClient.uploadStream(share, toPath, stream, fileSize) {}
                ShareType.WEBDAV -> za.kilowatch.ultimatefilemanager.network.WebDavShareClient.uploadStream(share, toPath, stream, fileSize) {}
                ShareType.DLNA -> za.kilowatch.ultimatefilemanager.network.DlnaShareClient.openOutputStream(share, toPath).use { out -> stream.copyTo(out) }
            }
        }
    }

    private suspend fun openNetworkStream(share: NetworkShare, path: String): java.io.InputStream? {
        return try {
            when (share.type) {
                ShareType.SMB -> za.kilowatch.ultimatefilemanager.network.SmbShareClient.openInputStream(share, path)
                ShareType.FTP -> za.kilowatch.ultimatefilemanager.network.FtpShareClient.openInputStream(share, path)
                ShareType.SFTP, ShareType.SCP -> za.kilowatch.ultimatefilemanager.network.SshShareClient.openInputStream(share, path)
                ShareType.NFS -> za.kilowatch.ultimatefilemanager.network.NfsShareClient.openInputStream(share, path)
                ShareType.TV -> za.kilowatch.ultimatefilemanager.network.TvShareClient.openInputStream(share, path)
                ShareType.ONEDRIVE -> za.kilowatch.ultimatefilemanager.network.OnedriveShareClient.openInputStream(share, path).first
                ShareType.GOOGLE_DRIVE -> za.kilowatch.ultimatefilemanager.network.GoogleDriveShareClient.openInputStream(share, path).first
                ShareType.DROPBOX -> za.kilowatch.ultimatefilemanager.network.DropboxShareClient.openInputStream(share, path).first
                ShareType.AWS_S3, ShareType.IDRIVE_E2 -> za.kilowatch.ultimatefilemanager.network.S3ShareClient.openInputStream(share, path).first
                ShareType.WEBDAV -> za.kilowatch.ultimatefilemanager.network.WebDavShareClient.openInputStream(share, path).first
                ShareType.DLNA -> za.kilowatch.ultimatefilemanager.network.DlnaShareClient.openInputStream(share, path)
            }
        } catch (_: Exception) { null }
    }

    private suspend fun renameNetwork(share: NetworkShare, from: String, to: String) {
        when (share.type) {
            ShareType.SMB -> za.kilowatch.ultimatefilemanager.network.SmbShareClient.rename(share, from, to)
            ShareType.FTP -> za.kilowatch.ultimatefilemanager.network.FtpShareClient.rename(share, from, to)
            ShareType.TV  -> za.kilowatch.ultimatefilemanager.network.TvShareClient.rename(share, from, to)
            ShareType.SFTP, ShareType.SCP -> za.kilowatch.ultimatefilemanager.network.SshShareClient.rename(share, from, to)
            ShareType.NFS -> za.kilowatch.ultimatefilemanager.network.NfsShareClient.rename(share, from, to)
            ShareType.ONEDRIVE -> za.kilowatch.ultimatefilemanager.network.OnedriveShareClient.rename(share, from, to)
            ShareType.GOOGLE_DRIVE -> za.kilowatch.ultimatefilemanager.network.GoogleDriveShareClient.rename(share, from, to)
            ShareType.DROPBOX -> za.kilowatch.ultimatefilemanager.network.DropboxShareClient.rename(share, from, to)
            ShareType.AWS_S3, ShareType.IDRIVE_E2 -> za.kilowatch.ultimatefilemanager.network.S3ShareClient.rename(share, from, to)
            ShareType.WEBDAV -> za.kilowatch.ultimatefilemanager.network.WebDavShareClient.rename(share, from, to)
            ShareType.DLNA -> za.kilowatch.ultimatefilemanager.network.DlnaShareClient.rename(share, from, to)
        }
    }

    private suspend fun deleteNetworkFile(share: NetworkShare, path: String, isDirectory: Boolean) {
        if (isDirectory) {
            when (share.type) {
                ShareType.SMB -> za.kilowatch.ultimatefilemanager.network.SmbShareClient.deleteDir(share, path)
                ShareType.FTP -> za.kilowatch.ultimatefilemanager.network.FtpShareClient.deleteDir(share, path)
                ShareType.TV  -> za.kilowatch.ultimatefilemanager.network.TvShareClient.deleteDir(share, path)
                ShareType.NFS -> za.kilowatch.ultimatefilemanager.network.NfsShareClient.deleteDir(share, path)
                ShareType.WEBDAV -> za.kilowatch.ultimatefilemanager.network.WebDavShareClient.deleteDir(share, path)
                ShareType.DLNA -> za.kilowatch.ultimatefilemanager.network.DlnaShareClient.deleteDir(share, path)
                else -> za.kilowatch.ultimatefilemanager.network.SmbShareClient.deleteFile(share, path)
            }
        } else {
            when (share.type) {
                ShareType.SMB -> za.kilowatch.ultimatefilemanager.network.SmbShareClient.deleteFile(share, path)
                ShareType.FTP -> za.kilowatch.ultimatefilemanager.network.FtpShareClient.deleteFile(share, path)
                ShareType.TV  -> za.kilowatch.ultimatefilemanager.network.TvShareClient.deleteFile(share, path)
                ShareType.SFTP, ShareType.SCP -> za.kilowatch.ultimatefilemanager.network.SshShareClient.delete(share, path, false)
                ShareType.ONEDRIVE -> za.kilowatch.ultimatefilemanager.network.OnedriveShareClient.deleteFile(share, path)
                ShareType.GOOGLE_DRIVE -> za.kilowatch.ultimatefilemanager.network.GoogleDriveShareClient.deleteFile(share, path)
                ShareType.DROPBOX -> za.kilowatch.ultimatefilemanager.network.DropboxShareClient.deleteFile(share, path)
                ShareType.AWS_S3, ShareType.IDRIVE_E2 -> za.kilowatch.ultimatefilemanager.network.S3ShareClient.deleteFile(share, path)
                ShareType.NFS -> za.kilowatch.ultimatefilemanager.network.NfsShareClient.deleteFile(share, path)
                ShareType.WEBDAV -> za.kilowatch.ultimatefilemanager.network.WebDavShareClient.deleteFile(share, path)
                ShareType.DLNA -> za.kilowatch.ultimatefilemanager.network.DlnaShareClient.deleteFile(share, path)
            }
        }
    }

    private suspend fun resolveShareFromRepo(storageId: String, storageType: String): NetworkShare? {
        return try {
            // Check NetworkShareRepository (SMB, FTP, SFTP, SCP, WebDAV)
            val fromRepo = za.kilowatch.ultimatefilemanager.network.NetworkShareRepository.getInstance(appContext).getById(storageId)
            if (fromRepo != null) {
                if (fromRepo.isServerMode) {
                    android.util.Log.w("RecycleBin", "Server-mode SMB shares not supported in recycle bin")
                    return null
                }
                return fromRepo
            }

            // Check OnlineStorageRepository (S3, OneDrive, Google Drive, Dropbox, WebDAV)
            val onlineRepo = za.kilowatch.ultimatefilemanager.network.OnlineStorageRepository.getInstance(appContext)
            val fromOnline = onlineRepo.getById(storageId)
            if (fromOnline != null) {
                return fromOnline.toNetworkShare()
            }

            // Check PairingManager (TV)
            val device = za.kilowatch.ultimatefilemanager.network.PairingManager.getInstance(appContext).getPairedDevice(storageId)
            if (device != null) {
                return NetworkShare(
                    id = device.deviceId,
                    name = device.name,
                    type = ShareType.TV,
                    host = device.lastIp,
                    port = device.lastPort,
                    readOnly = false
                )
            }

            null
        } catch (e: Exception) {
            null
        }
    }

    private suspend fun isNetworkShareReachable(share: NetworkShare): Boolean {
        return try {
            when (share.type) {
                ShareType.SMB -> { za.kilowatch.ultimatefilemanager.network.SmbShareClient.listFiles(share, ""); true }
                ShareType.FTP -> { za.kilowatch.ultimatefilemanager.network.FtpShareClient.listFiles(share, ""); true }
                ShareType.SFTP, ShareType.SCP -> { za.kilowatch.ultimatefilemanager.network.SshShareClient.listFiles(share, ""); true }
                ShareType.NFS -> { za.kilowatch.ultimatefilemanager.network.NfsShareClient.listFiles(share, ""); true }
                ShareType.TV -> { za.kilowatch.ultimatefilemanager.network.TvShareClient.listFiles(share, ""); true }
                ShareType.ONEDRIVE -> { za.kilowatch.ultimatefilemanager.network.OnedriveShareClient.listFiles(share, ""); true }
                ShareType.GOOGLE_DRIVE -> { za.kilowatch.ultimatefilemanager.network.GoogleDriveShareClient.listFiles(share, ""); true }
                ShareType.DROPBOX -> { za.kilowatch.ultimatefilemanager.network.DropboxShareClient.listFiles(share, ""); true }
                ShareType.AWS_S3, ShareType.IDRIVE_E2 -> { za.kilowatch.ultimatefilemanager.network.S3ShareClient.listFiles(share, ""); true }
                ShareType.WEBDAV -> { za.kilowatch.ultimatefilemanager.network.WebDavShareClient.listFiles(share, ""); true }
                ShareType.DLNA -> { za.kilowatch.ultimatefilemanager.network.DlnaShareClient.listFiles(share, ""); true }
            }
        } catch (e: Exception) {
            false
        }
    }

    private fun getTrashDir(file: File): File {
        val path = file.absolutePath
        val volumeRoot = when {
            path.startsWith("/storage/emulated/") -> {
                // Internal storage: /storage/emulated/0
                val idx = path.indexOf('/', "/storage/emulated/".length)
                if (idx > 0) path.substring(0, idx) else "/storage/emulated/0"
            }
            path.startsWith("/storage/") -> {
                // External SD/USB: /storage/<UUID>
                val idx = path.indexOf('/', "/storage/".length)
                if (idx > 0) path.substring(0, idx) else path
            }
            path.startsWith("/mnt/media_rw/") -> {
                // USB OTG on some devices
                val idx = path.indexOf('/', "/mnt/media_rw/".length)
                if (idx > 0) path.substring(0, idx) else path
            }
            else -> {
                // Fallback: use external storage directory
                android.os.Environment.getExternalStorageDirectory().absolutePath
            }
        }
        return File(volumeRoot, TRASH_FOLDER_NAME)
    }

    private fun uniqueTrashName(fileName: String): String {
        val baseName = fileName.substringBeforeLast('.')
        val ext = fileName.substringAfterLast('.', "")
        val timestamp = System.currentTimeMillis()
        return if (ext.isNotEmpty() && ext != fileName) {
            "${baseName}_$timestamp.$ext"
        } else {
            "${fileName}_$timestamp"
        }
    }
}
