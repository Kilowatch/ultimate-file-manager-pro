package za.kilowatch.ultimatefilemanager.storage

import android.content.Context
import android.net.Uri
import android.os.StatFs
import android.provider.DocumentsContract
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import za.kilowatch.ultimatefilemanager.network.LocalElevatedAdbManager
import za.kilowatch.ultimatefilemanager.settings.RootPreferenceManager
import za.kilowatch.ultimatefilemanager.util.MediaScannerNotifier
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.coroutineContext

/**
 * Unified staging, atomic save-back, external-editor sync-back, and TTL/LRU cleanup manager
 * across all protected storage backends (`UFM_BUILTIN`, `SHIZUKU`, `ROOT`, `SAF`).
 *
 * Cache layout: `context.cacheDir/protected_staging/<sha256(originalPath).take(16)>/<fileName>`
 * plus `.meta.json`. Excluded from `UfmApplication.purgeOldCacheFiles()`.
 *
 * All per-path operations are serialized by [pathMutexes] to prevent concurrent staging, save-back,
 * and cleanup races.
 */
object ProtectedFileStagingManager {

    private const val TAG = "ProtectedFileStaging"
    const val STAGING_DIR_NAME = "protected_staging"
    const val META_FILE_NAME = ".meta.json"
    private const val ACTIVE_COPY_GRACE_MS = 60_000L

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val pathMutexes = ConcurrentHashMap<String, Mutex>()

    private fun mutexFor(originalPath: String): Mutex =
        pathMutexes.computeIfAbsent(originalPath) { Mutex() }

    enum class ProtectedBackend {
        UFM_BUILTIN,
        SHIZUKU,
        ROOT,
        SAF
    }

    data class StagedMeta(
        val originalPath: String,
        val stagedPath: String,
        val backend: ProtectedBackend,
        val safUri: String?,
        val originalLastModified: Long,
        val originalSize: Long,
        var stagedInitialHash: String,
        var stagedInitialMtime: Long,
        var stagedInitialSize: Long,
        var isBuiltInViewer: Boolean
    ) {
        fun toJson(): JSONObject = JSONObject().apply {
            put("originalPath", originalPath)
            put("stagedPath", stagedPath)
            put("backend", backend.name)
            if (safUri != null) put("safUri", safUri)
            put("originalLastModified", originalLastModified)
            put("originalSize", originalSize)
            put("stagedInitialHash", stagedInitialHash)
            put("stagedInitialMtime", stagedInitialMtime)
            put("stagedInitialSize", stagedInitialSize)
            put("isBuiltInViewer", isBuiltInViewer)
        }

        companion object {
            fun fromJson(json: JSONObject): StagedMeta? {
                return try {
                    val backendName = json.optString("backend", ProtectedBackend.SHIZUKU.name)
                    val backend = try {
                        ProtectedBackend.valueOf(backendName)
                    } catch (_: Exception) {
                        ProtectedBackend.SHIZUKU
                    }
                    StagedMeta(
                        originalPath = json.getString("originalPath"),
                        stagedPath = json.getString("stagedPath"),
                        backend = backend,
                        safUri = json.optString("safUri", "").takeIf { it.isNotEmpty() },
                        originalLastModified = json.optLong("originalLastModified", 0L),
                        originalSize = json.optLong("originalSize", 0L),
                        stagedInitialHash = json.optString("stagedInitialHash", ""),
                        stagedInitialMtime = json.optLong("stagedInitialMtime", 0L),
                        stagedInitialSize = json.optLong("stagedInitialSize", 0L),
                        isBuiltInViewer = json.optBoolean("isBuiltInViewer", false)
                    )
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to parse .meta.json: ${e.message}")
                    null
                }
            }
        }
    }

    data class StagedFileHandle(
        val stagedFile: File,
        val originalPath: String,
        val backend: ProtectedBackend,
        val safUri: Uri?
    )

    class InsufficientStorageException(message: String) : IOException(message)

    private val activeByOriginal = ConcurrentHashMap<String, StagedMeta>()
    private val activeByStaged = ConcurrentHashMap<String, StagedMeta>()

    fun isProtectedOrUnreadable(context: Context, file: File): Boolean {
        val path = file.absolutePath
        if (file is ShizukuFile || file is RootFile) return true
        if (ShizukuShellWrapper.isProtectedPath(path)) return true
        if (RootShellWrapper.isRootPath(path)) return true
        if (SafTreeManager.isSaf(context, file)) return true
        val canRead = try {
            file.exists() && file.canRead()
        } catch (_: Exception) {
            false
        }
        return !canRead
    }

    fun resolveAuthorizedBackend(context: Context, file: File): Pair<ProtectedBackend, Uri?>? {
        val path = file.absolutePath

        if (file is RootFile || RootShellWrapper.isRootPath(path)) {
            if (RootPreferenceManager.isRootEnabled(context) && RootShellWrapper.isAuthorized(context)) {
                return ProtectedBackend.ROOT to null
            }
            return null
        }

        if (file is ShizukuFile || ShizukuShellWrapper.isProtectedPath(path)) {
            if (ShizukuShellWrapper.isLocalAdbReady(context, requireConnected = false) &&
                (LocalElevatedAdbManager.isConnected() ||
                    (android.os.Looper.myLooper() != android.os.Looper.getMainLooper() &&
                        LocalElevatedAdbManager.ensureConnectedBlocking(context)))
            ) {
                return ProtectedBackend.UFM_BUILTIN to null
            }
            if (ShizukuShellWrapper.isAuthorized(context)) {
                return ProtectedBackend.SHIZUKU to null
            }
            val safUri = (file as? SafFile)?.documentUri
                ?: SafTreeManager.getDocumentUriForPath(context, path)
            if (safUri != null) {
                return ProtectedBackend.SAF to safUri
            }
            if (RootPreferenceManager.isRootEnabled(context) && RootShellWrapper.isAuthorized(context)) {
                return ProtectedBackend.ROOT to null
            }
            return null
        }

        if (file is SafFile || SafTreeManager.isSaf(context, file)) {
            val safUri = (file as? SafFile)?.documentUri
                ?: SafTreeManager.getDocumentUriForPath(context, path)
            if (safUri != null) {
                return ProtectedBackend.SAF to safUri
            }
        }

        if (RootPreferenceManager.isRootEnabled(context) && RootShellWrapper.isAuthorized(context)) {
            return ProtectedBackend.ROOT to null
        }

        return null
    }

    fun getOriginalFileSize(context: Context, originalPath: String, backend: ProtectedBackend, safUri: Uri?): Long {
        return when (backend) {
            ProtectedBackend.UFM_BUILTIN, ProtectedBackend.SHIZUKU ->
                ShizukuShellWrapper.getFileSize(originalPath)
            ProtectedBackend.ROOT ->
                RootShellWrapper.getFileSize(originalPath)
            ProtectedBackend.SAF -> {
                if (safUri != null) {
                    try {
                        context.contentResolver.openAssetFileDescriptor(safUri, "r")?.use { it.length }
                            ?.takeIf { it >= 0L } ?: 0L
                    } catch (_: Exception) {
                        0L
                    }
                } else 0L
            }
        }
    }

    private fun getSafLastModified(context: Context, safUri: Uri?): Long {
        if (safUri == null) return 0L
        return try {
            context.contentResolver.query(
                safUri,
                arrayOf(DocumentsContract.Document.COLUMN_LAST_MODIFIED),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getLong(0) else 0L
            } ?: 0L
        } catch (_: Exception) {
            0L
        }
    }

    /**
     * Stages a protected file into `cacheDir/protected_staging/<hash>/<name>` under a per-path mutex:
     * - Free storage check (`fileSize + 100 MB`)
     * - Never overwrites unsynced local edits (`!force && isModified(existing)`)
     * - Writes to `.tmp` and atomically renames before persisting `.meta.json`
     * - Cooperative cancellation & partial file cleanup
     */
    suspend fun stageFile(
        context: Context,
        originalPath: String,
        backend: ProtectedBackend,
        safUri: Uri? = null,
        isBuiltInViewer: Boolean = true,
        force: Boolean = false,
        onProgress: ((copiedBytes: Long, totalBytes: Long) -> Unit)? = null
    ): Result<StagedFileHandle> = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        mutexFor(originalPath).withLock {
            try {
                if (backend == ProtectedBackend.ROOT && RootShellWrapper.isRootPath(originalPath)) {
                    val rootSize = RootShellWrapper.getFileSize(originalPath)
                    checkFreeSpace(appCtx, rootSize)
                    val staged = RootStagingManager.stageFile(appCtx, originalPath, force)
                        ?: return@withLock Result.failure(IOException("Failed to stage root file"))
                    onProgress?.invoke(staged.length(), rootSize.coerceAtLeast(staged.length()))
                    return@withLock Result.success(
                        StagedFileHandle(staged, originalPath, ProtectedBackend.ROOT, null)
                    )
                }

                val totalSize = getOriginalFileSize(appCtx, originalPath, backend, safUri)
                checkFreeSpace(appCtx, totalSize)

                val hashKey = sha256Hex(originalPath).take(16)
                val stagingDir = File(appCtx.cacheDir, "$STAGING_DIR_NAME/$hashKey").apply { mkdirs() }
                val payloadDir = File(stagingDir, "payload").apply { mkdirs() }
                stagingDir.setLastModified(System.currentTimeMillis())
                val rawName = File(originalPath).name
                val fileName = if (rawName.isBlank() || rawName == "." || rawName == "..") {
                    "protected_file"
                } else {
                    rawName.replace('/', '_').replace('\\', '_')
                }
                val stagedFile = File(payloadDir, fileName)
                val tempStageFile = File(stagingDir, ".staging_${java.util.UUID.randomUUID()}.tmp")
                val metaFile = File(stagingDir, META_FILE_NAME)

                val origMtime = when (backend) {
                    ProtectedBackend.UFM_BUILTIN, ProtectedBackend.SHIZUKU ->
                        ShizukuShellWrapper.getLastModified(originalPath)
                    ProtectedBackend.ROOT ->
                        RootShellWrapper.getLastModified(originalPath)
                    ProtectedBackend.SAF ->
                        getSafLastModified(appCtx, safUri)
                }

                // Never overwrite unsynced local modifications; also reuse unmodified matching cache
                if (!force && stagedFile.exists() && metaFile.exists()) {
                    val existing = loadMeta(metaFile)
                    if (existing != null) {
                        val hasUnsyncedEdits = isModified(existing)
                        val isFreshMatch = origMtime > 0L &&
                            existing.originalLastModified == origMtime &&
                            existing.originalSize == totalSize
                        if (hasUnsyncedEdits || isFreshMatch) {
                            if (!isBuiltInViewer) {
                                existing.isBuiltInViewer = false
                                saveMeta(metaFile, existing)
                            }
                            activeByOriginal[originalPath] = existing
                            activeByStaged[stagedFile.absolutePath] = existing
                            stagingDir.setLastModified(System.currentTimeMillis())
                            onProgress?.invoke(stagedFile.length(), totalSize.coerceAtLeast(stagedFile.length()))
                            return@withLock Result.success(
                                StagedFileHandle(stagedFile, originalPath, backend, safUri)
                            )
                        }
                    }
                }

                val copiedOk = try {
                    when (backend) {
                        ProtectedBackend.UFM_BUILTIN, ProtectedBackend.SHIZUKU -> {
                            ShizukuShellWrapper.copyToLocalFile(
                                context = appCtx,
                                srcPath = originalPath,
                                destFile = tempStageFile,
                                expectedSize = if (totalSize > 0L) totalSize else -1L,
                                isCancelled = { !coroutineContext.isActive },
                                onProgress = { copied -> onProgress?.invoke(copied, totalSize) }
                            )
                        }
                        ProtectedBackend.ROOT -> {
                            try {
                                RootShellWrapper.openInputStream(originalPath).use { input ->
                                    tempStageFile.outputStream().use { out ->
                                        val buf = ByteArray(64 * 1024)
                                        var total = 0L
                                        var n: Int
                                        while (input.read(buf).also { n = it } != -1) {
                                            if (!coroutineContext.isActive) {
                                                throw CancellationException("Staging cancelled")
                                            }
                                            out.write(buf, 0, n)
                                            total += n
                                            onProgress?.invoke(total, totalSize)
                                        }
                                        out.flush()
                                    }
                                }
                                tempStageFile.exists()
                            } catch (ce: CancellationException) {
                                throw ce
                            } catch (e: Exception) {
                                Log.w(TAG, "Root copy failed for $originalPath: ${e.message}")
                                false
                            }
                        }
                        ProtectedBackend.SAF -> {
                            val uri = safUri ?: SafTreeManager.getDocumentUriForPath(appCtx, originalPath)
                            if (uri == null) {
                                false
                            } else {
                                try {
                                    appCtx.contentResolver.openInputStream(uri)?.use { input ->
                                        tempStageFile.outputStream().use { out ->
                                            val buf = ByteArray(64 * 1024)
                                            var total = 0L
                                            var n: Int
                                            while (input.read(buf).also { n = it } != -1) {
                                                if (!coroutineContext.isActive) {
                                                    throw CancellationException("Staging cancelled")
                                                }
                                                out.write(buf, 0, n)
                                                total += n
                                                onProgress?.invoke(total, totalSize)
                                            }
                                            out.flush()
                                        }
                                    } ?: return@withLock Result.failure(IOException("Unable to open SAF stream"))
                                    tempStageFile.exists()
                                } catch (ce: CancellationException) {
                                    throw ce
                                } catch (e: Exception) {
                                    Log.w(TAG, "SAF staging failed for $originalPath: ${e.message}")
                                    false
                                }
                            }
                        }
                    }
                } catch (ce: CancellationException) {
                    tempStageFile.delete()
                    throw ce
                }

                if (!coroutineContext.isActive || !copiedOk || !tempStageFile.exists()) {
                    tempStageFile.delete()
                    if (!coroutineContext.isActive) throw CancellationException("Staging cancelled")
                    return@withLock Result.failure(SecurityException("Permission denied or failed to read protected file"))
                }

                if (stagedFile.exists()) stagedFile.delete()
                if (!tempStageFile.renameTo(stagedFile)) {
                    tempStageFile.copyTo(stagedFile, overwrite = true)
                    tempStageFile.delete()
                }

                val initialHash = computeFileHash(stagedFile)
                val meta = StagedMeta(
                    originalPath = originalPath,
                    stagedPath = stagedFile.absolutePath,
                    backend = backend,
                    safUri = safUri?.toString(),
                    originalLastModified = origMtime,
                    originalSize = stagedFile.length(),
                    stagedInitialHash = initialHash,
                    stagedInitialMtime = stagedFile.lastModified(),
                    stagedInitialSize = stagedFile.length(),
                    isBuiltInViewer = isBuiltInViewer
                )
                saveMeta(metaFile, meta)
                activeByOriginal[originalPath] = meta
                activeByStaged[stagedFile.absolutePath] = meta
                stagingDir.setLastModified(System.currentTimeMillis())

                Result.success(StagedFileHandle(stagedFile, originalPath, backend, safUri))
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                Log.e(TAG, "stageFile failed for $originalPath: ${e.message}", e)
                Result.failure(e)
            }
        }
    }

    /**
     * Synchronous helper for [UfmFileProvider] when serving external apps on a Binder thread.
     */
    fun getOrStageBlocking(
        context: Context,
        originalPath: String,
        backend: ProtectedBackend,
        safUri: Uri? = null
    ): File? {
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
            Log.w(TAG, "getOrStageBlocking called on Main Thread for $originalPath; refusing to block")
            return activeByOriginal[originalPath]?.let { File(it.stagedPath).takeIf { f -> f.exists() } }
        }
        return try {
            kotlinx.coroutines.runBlocking {
                stageFile(
                    context = context.applicationContext,
                    originalPath = originalPath,
                    backend = backend,
                    safUri = safUri,
                    isBuiltInViewer = false
                ).getOrNull()?.stagedFile
            }
        } catch (e: Exception) {
            Log.e(TAG, "getOrStageBlocking failed for $originalPath: ${e.message}")
            null
        }
    }

    /**
     * Marks a staged entry as handed off to an external app so built-in viewer cleanup will not
     * prematurely delete it while the external app is reading/editing it.
     */
    fun markAsExternalApp(context: Context, stagedPath: String) {
        val appCtx = context.applicationContext
        scope.launch {
            val origPath = getOriginalPathForStagedPath(stagedPath) ?: return@launch
            mutexFor(origPath).withLock {
                val meta = resolveMetaForOriginal(appCtx, origPath) ?: return@withLock
                if (meta.isBuiltInViewer) {
                    meta.isBuiltInViewer = false
                    saveMeta(File(File(meta.stagedPath).parentFile, META_FILE_NAME), meta)
                }
            }
        }
    }

    /**
     * Atomically writes [sourceFile] back to [originalPath] using [backend], serialized under the
     * per-path mutex. Updates `.meta.json` baseline even after a process restart.
     */
    suspend fun saveBack(
        context: Context,
        originalPath: String,
        sourceFile: File,
        backend: ProtectedBackend,
        safUri: Uri? = null
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        mutexFor(originalPath).withLock {
            saveBackLocked(appCtx, originalPath, sourceFile, backend, safUri)
        }
    }

    private fun saveBackLocked(
        appCtx: Context,
        originalPath: String,
        sourceFile: File,
        backend: ProtectedBackend,
        safUri: Uri?
    ): Result<Unit> {
        if (!sourceFile.exists()) {
            return Result.failure(IOException("Source file missing"))
        }
        return try {
            val ok = when (backend) {
                ProtectedBackend.UFM_BUILTIN, ProtectedBackend.SHIZUKU -> {
                    if (!ShizukuShellWrapper.isAuthorized(appCtx)) {
                        return Result.failure(SecurityException("Elevated access is inactive or revoked"))
                    }
                    ShizukuShellWrapper.writeFromLocalFile(appCtx, sourceFile, originalPath)
                }
                ProtectedBackend.ROOT -> {
                    if (RootShellWrapper.isRootPath(originalPath) &&
                        RootStagingManager.getOriginalPathForStagedPath(sourceFile.absolutePath) != null
                    ) {
                        RootStagingManager.syncBackToRoot(appCtx, originalPath)
                    } else {
                        if (!RootShellWrapper.isAuthorized(appCtx)) {
                            return Result.failure(SecurityException("Root access is not authorized"))
                        }
                        val safeOrig = RootShellWrapper.escapeShellPath(originalPath)
                        val (_, modeOut) = RootShellWrapper.runCommand("stat -c \"%a\" '$safeOrig' 2>/dev/null")
                        val (_, ownerOut) = RootShellWrapper.runCommand("stat -c \"%u:%g\" '$safeOrig' 2>/dev/null")
                        val selinux = RootShellWrapper.getSelinuxContext(originalPath).orEmpty()
                        val tempDest = "${originalPath}.ufm_tmp_${System.currentTimeMillis()}"
                        val safeTemp = RootShellWrapper.escapeShellPath(tempDest)
                        try {
                            RootShellWrapper.openOutputStream(tempDest).use { out ->
                                sourceFile.inputStream().use { input -> input.copyTo(out, 64 * 1024) }
                                out.flush()
                            }
                            val (mvCode, _) = RootShellWrapper.runCommand("mv -f '$safeTemp' '$safeOrig'")
                            if (mvCode != 0) {
                                RootShellWrapper.delete(tempDest)
                                false
                            } else {
                                val modeRegex = Regex("^[0-7]{3,4}$")
                                val ownerRegex = Regex("^\\d+:\\d+$")
                                modeOut.firstOrNull()?.trim()?.takeIf { modeRegex.matches(it) }?.let {
                                    RootShellWrapper.runCommand("chmod $it '$safeOrig' 2>/dev/null")
                                }
                                ownerOut.firstOrNull()?.trim()?.takeIf { ownerRegex.matches(it) }?.let {
                                    RootShellWrapper.runCommand("chown $it '$safeOrig' 2>/dev/null")
                                }
                                if (selinux.isNotEmpty()) {
                                    RootShellWrapper.setSelinuxContext(originalPath, selinux)
                                }
                                true
                            }
                        } catch (e: Exception) {
                            RootShellWrapper.delete(tempDest)
                            false
                        }
                    }
                }
                ProtectedBackend.SAF -> {
                    val uri = safUri ?: SafTreeManager.getDocumentUriForPath(appCtx, originalPath)
                        ?: return Result.failure(SecurityException("SAF folder permission revoked"))
                    appCtx.contentResolver.openOutputStream(uri, "wt")?.use { out ->
                        sourceFile.inputStream().use { input -> input.copyTo(out, 64 * 1024) }
                        out.flush()
                    } ?: return Result.failure(IOException("Unable to open SAF output stream"))
                    true
                }
            }

            if (!ok) {
                return Result.failure(IOException("Write failed — file may be read-only or permission was revoked"))
            }

            // Always update persisted baseline (works even after process restart!)
            resolveMetaForOriginal(appCtx, originalPath)?.let { meta ->
                val stagedFile = File(meta.stagedPath)
                if (sourceFile.absolutePath != stagedFile.absolutePath && stagedFile.parentFile?.exists() == true) {
                    try {
                        sourceFile.copyTo(stagedFile, overwrite = true)
                    } catch (_: Exception) {}
                }
                val baselineFile = if (stagedFile.exists()) stagedFile else sourceFile
                meta.stagedInitialHash = computeFileHash(baselineFile)
                meta.stagedInitialMtime = baselineFile.lastModified()
                meta.stagedInitialSize = baselineFile.length()
                val metaFile = File(stagingDirForMeta(baselineFile), META_FILE_NAME)
                saveMeta(metaFile, meta)
            }
            MediaScannerNotifier.scanFiles(appCtx, listOf(originalPath))
            Result.success(Unit)
        } catch (e: Exception) {
            Log.e(TAG, "saveBack failed for $originalPath: ${e.message}", e)
            Result.failure(e)
        }
    }

    fun syncBackAsync(context: Context, originalPath: String, onResult: ((Boolean) -> Unit)? = null) {
        val appCtx = context.applicationContext
        scope.launch {
            val success = mutexFor(originalPath).withLock {
                val meta = resolveMetaForOriginal(appCtx, originalPath) ?: return@withLock false
                if (!isModified(meta)) return@withLock false
                saveBackLocked(
                    appCtx = appCtx,
                    originalPath = meta.originalPath,
                    sourceFile = File(meta.stagedPath),
                    backend = meta.backend,
                    safUri = meta.safUri?.let { Uri.parse(it) }
                ).isSuccess
            }
            if (onResult != null) {
                withContext(Dispatchers.Main) {
                    onResult(success)
                }
            }
        }
    }

    /**
     * Syncs all modified external-app staged files across `protected_staging` and `root_staging`,
     * then runs TTL (24h) + LRU (250 MB) cleanup on unmodified entries (plus legacy `root_staging`).
     */
    fun syncAllPendingAsync(context: Context, onComplete: ((Int) -> Unit)? = null) {
        val appCtx = context.applicationContext
        scope.launch {
            var synced = 0
            val stagingRoot = File(appCtx.cacheDir, STAGING_DIR_NAME)
            if (stagingRoot.exists() && stagingRoot.isDirectory) {
                stagingRoot.listFiles()?.forEach { dir ->
                    if (!dir.isDirectory) return@forEach
                    val meta = loadMeta(File(dir, META_FILE_NAME)) ?: return@forEach
                    mutexFor(meta.originalPath).withLock {
                        val freshMeta = loadMeta(File(dir, META_FILE_NAME)) ?: return@withLock
                        if (isModified(freshMeta)) {
                            val res = saveBackLocked(
                                appCtx = appCtx,
                                originalPath = freshMeta.originalPath,
                                sourceFile = File(freshMeta.stagedPath),
                                backend = freshMeta.backend,
                                safUri = freshMeta.safUri?.let { Uri.parse(it) }
                            )
                            if (res.isSuccess) synced++
                        }
                    }
                }
            }

            synced += RootStagingManager.syncAllPending(appCtx)
            RootStagingManager.cleanupOldStaging(appCtx)
            cleanupStaleStaging(appCtx)

            if (onComplete != null) {
                withContext(Dispatchers.Main) {
                    onComplete(synced)
                }
            }
        }
    }

    /**
     * Immediately cleans up the staged copy created for a built-in viewer once it finishes.
     * NEVER deletes a modified staged copy if final save-back fails.
     */
    fun cleanupBuiltInViewerFile(context: Context, originalPath: String?) {
        if (originalPath.isNullOrBlank()) return
        val appCtx = context.applicationContext
        scope.launch {
            mutexFor(originalPath).withLock {
                val meta = resolveMetaForOriginal(appCtx, originalPath) ?: return@withLock
                if (!meta.isBuiltInViewer) return@withLock
                if (isModified(meta)) {
                    val res = saveBackLocked(
                        appCtx = appCtx,
                        originalPath = meta.originalPath,
                        sourceFile = File(meta.stagedPath),
                        backend = meta.backend,
                        safUri = meta.safUri?.let { Uri.parse(it) }
                    )
                    if (res.isFailure) {
                        Log.w(TAG, "Preserving modified staged copy for $originalPath because final save-back failed")
                        return@withLock
                    }
                }
                val stagedFile = File(meta.stagedPath)
                val parentDir = stagingDirForMeta(stagedFile)
                activeByOriginal.remove(originalPath)
                activeByStaged.remove(meta.stagedPath)
                try {
                    parentDir?.deleteRecursively()
                } catch (e: Exception) {
                    Log.w(TAG, "Cleanup failed for $originalPath: ${e.message}")
                }
            }
        }
    }

    /**
     * Runs 24h TTL + 250 MB LRU eviction via [ProtectedStagingPolicy], skipping any modified entry
     * and any directory currently in the middle of an active staging copy.
     */
    suspend fun cleanupStaleStaging(context: Context) {
        val stagingRoot = File(context.cacheDir, STAGING_DIR_NAME)
        if (!stagingRoot.exists() || !stagingRoot.isDirectory) return
        val now = System.currentTimeMillis()
        val entries = mutableListOf<ProtectedStagingPolicy.StagedEntry>()
        val dirById = mutableMapOf<String, File>()

        stagingRoot.listFiles()?.forEach { dir ->
            if (!dir.isDirectory) return@forEach
            val meta = loadMeta(File(dir, META_FILE_NAME))
            if (meta == null) {
                // Skip directories modified recently (likely an active stageFile copy in progress)
                if (now - dir.lastModified() > ACTIVE_COPY_GRACE_MS) {
                    dir.deleteRecursively()
                }
                return@forEach
            }
            val stagedFile = File(meta.stagedPath)
            if (!stagedFile.exists()) {
                if (now - dir.lastModified() > ACTIVE_COPY_GRACE_MS) {
                    dir.deleteRecursively()
                }
                return@forEach
            }
            val id = dir.name
            dirById[id] = dir
            entries.add(
                ProtectedStagingPolicy.StagedEntry(
                    id = id,
                    sizeBytes = stagedFile.length(),
                    lastAccessMs = maxOf(dir.lastModified(), stagedFile.lastModified()),
                    isModified = isModified(meta)
                )
            )
        }

        val toEvict = ProtectedStagingPolicy.selectEntriesToEvict(entries, now)
        for (ev in toEvict) {
            val dir = dirById[ev.id] ?: continue
            val meta = loadMeta(File(dir, META_FILE_NAME)) ?: continue
            mutexFor(meta.originalPath).withLock {
                val fresh = loadMeta(File(dir, META_FILE_NAME))
                if (fresh != null && isModified(fresh)) return@withLock
                activeByOriginal.remove(meta.originalPath)
                activeByStaged.remove(meta.stagedPath)
                dir.deleteRecursively()
            }
        }

        // Sweep any orphaned UID-2000 bridge files in externalCacheDir older than 5 minutes
        sweepOrphanedBridgeFiles(context)
    }

    fun sweepOrphanedBridgeFiles(context: Context, maxAgeMs: Long = 5L * 60L * 1000L) {
        val bridgeRoot = File(context.externalCacheDir ?: return, ShizukuShellWrapper.BRIDGE_DIR_NAME)
        if (!bridgeRoot.exists() || !bridgeRoot.isDirectory) return
        val cutoff = System.currentTimeMillis() - maxAgeMs
        bridgeRoot.listFiles()?.forEach { f ->
            if (f.lastModified() < cutoff) {
                try {
                    if (f.isDirectory) f.deleteRecursively() else f.delete()
                } catch (_: Exception) {
                }
            }
        }
    }

    private fun stagingDirForMeta(stagedFile: File): File? {
        val parent = stagedFile.parentFile ?: return null
        return if (parent.name == "payload") parent.parentFile else parent
    }

    fun getOriginalPathForStagedPath(stagedPath: String): String? {
        activeByStaged[stagedPath]?.let { return it.originalPath }
        val stagedFile = File(stagedPath)
        if (stagedFile.name == META_FILE_NAME) return null
        val meta = loadMeta(File(stagingDirForMeta(stagedFile), META_FILE_NAME)) ?: return null
        if (meta.stagedPath != stagedFile.absolutePath) return null
        activeByOriginal[meta.originalPath] = meta
        activeByStaged[meta.stagedPath] = meta
        return meta.originalPath
    }

    fun getBackendForStagedPath(stagedPath: String): ProtectedBackend? {
        activeByStaged[stagedPath]?.let { return it.backend }
        val stagedFile = File(stagedPath)
        if (stagedFile.name == META_FILE_NAME) return null
        val meta = loadMeta(File(stagingDirForMeta(stagedFile), META_FILE_NAME)) ?: return null
        if (meta.stagedPath != stagedFile.absolutePath) return null
        activeByOriginal[meta.originalPath] = meta
        activeByStaged[meta.stagedPath] = meta
        return meta.backend
    }

    fun getStagedOrOriginalSize(context: Context, originalPath: String, backend: ProtectedBackend): Long {
        activeByOriginal[originalPath]?.let { meta ->
            val f = File(meta.stagedPath)
            if (f.exists()) return f.length()
        }
        return getOriginalFileSize(context, originalPath, backend, null)
    }

    private fun checkFreeSpace(context: Context, fileSizeBytes: Long) {
        val available = try {
            StatFs(context.cacheDir.absolutePath).availableBytes
        } catch (_: Exception) {
            Long.MAX_VALUE
        }
        if (!ProtectedStagingPolicy.hasSufficientSpace(available, fileSizeBytes)) {
            throw InsufficientStorageException(
                "Insufficient storage: available=$available, fileSize=$fileSizeBytes, margin=${ProtectedStagingPolicy.DEFAULT_SAFETY_MARGIN_BYTES}"
            )
        }
    }

    private fun resolveMetaForOriginal(context: Context, originalPath: String): StagedMeta? {
        activeByOriginal[originalPath]?.let { return it }
        val hashKey = sha256Hex(originalPath).take(16)
        val metaFile = File(context.cacheDir, "$STAGING_DIR_NAME/$hashKey/$META_FILE_NAME")
        return loadMeta(metaFile)?.also {
            activeByOriginal[it.originalPath] = it
            activeByStaged[it.stagedPath] = it
        }
    }

    private fun isModified(meta: StagedMeta): Boolean {
        val f = File(meta.stagedPath)
        if (!f.exists()) return false
        if (f.length() != meta.stagedInitialSize) return true
        if (f.lastModified() != meta.stagedInitialMtime) {
            return computeFileHash(f) != meta.stagedInitialHash
        }
        return false
    }

    private fun loadMeta(metaFile: File): StagedMeta? {
        if (!metaFile.exists()) return null
        return try {
            StagedMeta.fromJson(JSONObject(metaFile.readText(Charsets.UTF_8)))
        } catch (_: Exception) {
            null
        }
    }

    private fun saveMeta(metaFile: File, meta: StagedMeta) {
        try {
            metaFile.writeText(meta.toJson().toString(), Charsets.UTF_8)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to write .meta.json: ${e.message}")
        }
    }

    private fun sha256Hex(input: String): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }

    private fun computeFileHash(file: File): String {
        if (file.length() > 50L * 1024L * 1024L) {
            return "${file.length()}_${file.lastModified()}"
        }
        return try {
            val md = MessageDigest.getInstance("SHA-256")
            FileInputStream(file).use { fis ->
                val buf = ByteArray(16 * 1024)
                var n: Int
                while (fis.read(buf).also { n = it } != -1) {
                    md.update(buf, 0, n)
                }
            }
            md.digest().joinToString("") { "%02x".format(it) }
        } catch (_: Exception) {
            "${file.length()}_${file.lastModified()}"
        }
    }
}
