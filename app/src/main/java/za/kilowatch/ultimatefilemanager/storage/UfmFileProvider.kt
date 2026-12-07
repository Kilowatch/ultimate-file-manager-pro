package za.kilowatch.ultimatefilemanager.storage

import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.util.Log
import androidx.core.content.FileProvider
import za.kilowatch.ultimatefilemanager.util.MimeTypeHelper
import java.io.File
import java.io.FileNotFoundException

/**
 * Custom [FileProvider] subclass that intercepts root-protected file requests.
 *
 * When external editors or viewers (such as QuickEdit Pro) request a ParcelFileDescriptor
 * for a root-partition file (e.g. `/data/adb/...`), [UfmFileProvider] serves a transparently
 * staged copy from app-private storage. An [ParcelFileDescriptor.OnCloseListener] is attached
 * to trigger automatic elevated write-back to the root filesystem whenever the external application
 * saves and closes the file descriptor.
 */
class UfmFileProvider : FileProvider() {

    companion object {
        private const val TAG = "UfmFileProvider"
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val ctx = context
        if (ctx == null) {
            return super.openFile(uri, mode) ?: throw FileNotFoundException("Provider context is null for $uri")
        }
        val uriPath = uri.path ?: ""

        // Case 1: Root path URI (content://.../root/data/adb/...)
        if (uriPath.startsWith("/root/")) {
            val originalPath = resolveSafeRootPath(ctx, uriPath)
                ?: throw SecurityException("Blocked unsafe /root/ URI path")
            if (RootStagingManager.isRootFile(ctx, originalPath)) {
                Log.d(TAG, "Intercepting openFile for root path: $originalPath (mode=$mode)")
                val stagedFile = RootStagingManager.getOrStageFile(ctx, originalPath)
                if (stagedFile != null) {
                    return openStagedDescriptor(ctx, stagedFile, originalPath, mode)
                }
            }
        }

        // Case 2: Staged file in cache path (content://.../cache/root_staging/...)
        if (uriPath.startsWith("/cache/root_staging/")) {
            val stagedFile = resolveContainedFile(ctx.cacheDir, uriPath.removePrefix("/cache/"))
            if (stagedFile == null || stagedFile.name == ProtectedFileStagingManager.META_FILE_NAME) {
                throw SecurityException("Access denied to staging metadata or invalid staging path")
            }
            val originalPath = RootStagingManager.getOriginalPathForStagedPath(stagedFile.absolutePath)
            if (originalPath != null && stagedFile.exists()) {
                Log.d(TAG, "Serving staged cache file: ${stagedFile.absolutePath} for root: $originalPath (mode=$mode)")
                return openStagedDescriptor(ctx, stagedFile, originalPath, mode)
            }
            throw FileNotFoundException("Staged root file not found")
        }

        // Case 2b: Unified protected staging cache file (content://.../cache/protected_staging/...)
        val protectedPrefix = "/cache/${ProtectedFileStagingManager.STAGING_DIR_NAME}/"
        if (uriPath.startsWith(protectedPrefix)) {
            val stagedFile = resolveContainedFile(ctx.cacheDir, uriPath.removePrefix("/cache/"))
            if (stagedFile == null || stagedFile.name == ProtectedFileStagingManager.META_FILE_NAME) {
                throw SecurityException("Access denied to staging metadata or invalid staging path")
            }
            val originalPath = ProtectedFileStagingManager.getOriginalPathForStagedPath(stagedFile.absolutePath)
            if (originalPath != null && stagedFile.exists()) {
                Log.d(TAG, "Serving protected staged cache file: ${stagedFile.absolutePath} for: $originalPath (mode=$mode)")
                return openProtectedStagedDescriptor(ctx, stagedFile, originalPath, mode)
            }
            throw FileNotFoundException("Staged protected file not found")
        }

        // Case 2c: Protected external Android/data or Android/obb URI (content://.../external/Android/data/...)
        val resolvedExternal = resolveFileFromUri(ctx, uriPath)
        var attemptedProtectedStaging = false
        if (resolvedExternal != null && ShizukuShellWrapper.isProtectedPath(resolvedExternal.absolutePath)) {
            attemptedProtectedStaging = true
            val resolved = ProtectedFileStagingManager.resolveAuthorizedBackend(ctx, resolvedExternal)
            if (resolved != null) {
                val (backend, safUri) = resolved
                val staged = ProtectedFileStagingManager.getOrStageBlocking(ctx, resolvedExternal.absolutePath, backend, safUri)
                if (staged != null && staged.exists()) {
                    Log.d(TAG, "Intercepting protected external URI for ${resolvedExternal.absolutePath} via $backend")
                    return openProtectedStagedDescriptor(ctx, staged, resolvedExternal.absolutePath, mode)
                }
            }
        }

        // Case 3: Standard FileProvider handling with graceful fallback for root EACCES errors
        return try {
            super.openFile(uri, mode) ?: throw FileNotFoundException("FileProvider returned null descriptor for $uri")
        } catch (e: Exception) {
            val isPermissionError = e is SecurityException ||
                    e is FileNotFoundException ||
                    (e.message?.contains("EACCES", ignoreCase = true) == true) ||
                    (e.message?.contains("Permission denied", ignoreCase = true) == true)

            if (isPermissionError && uriPath.startsWith("/root/")) {
                val originalPath = resolveSafeRootPath(ctx, uriPath)
                if (originalPath != null && RootShellWrapper.isAuthorized(ctx)) {
                    Log.w(TAG, "super.openFile failed with permission error; falling back to RootStagingManager for $originalPath")
                    val staged = RootStagingManager.getOrStageFile(ctx, originalPath)
                    if (staged != null) {
                        return openStagedDescriptor(ctx, staged, originalPath, mode)
                    }
                }
            }
            if (!attemptedProtectedStaging && isPermissionError && resolvedExternal != null &&
                ShizukuShellWrapper.isProtectedPath(resolvedExternal.absolutePath)
            ) {
                val resolved = ProtectedFileStagingManager.resolveAuthorizedBackend(ctx, resolvedExternal)
                if (resolved != null) {
                    val staged = ProtectedFileStagingManager.getOrStageBlocking(ctx, resolvedExternal.absolutePath, resolved.first, resolved.second)
                    if (staged != null && staged.exists()) {
                        return openProtectedStagedDescriptor(ctx, staged, resolvedExternal.absolutePath, mode)
                    }
                }
            }
            throw e
        }
    }

    private fun openProtectedStagedDescriptor(
        context: android.content.Context,
        stagedFile: File,
        originalPath: String,
        mode: String
    ): ParcelFileDescriptor {
        val modeBits = ParcelFileDescriptor.parseMode(mode)
        // Only attach OnCloseListener when descriptor is opened with write access
        if (!mode.contains('w', ignoreCase = true)) {
            return ParcelFileDescriptor.open(stagedFile, modeBits)
        }
        val mainHandler = Handler(Looper.getMainLooper())
        val onCloseListener = ParcelFileDescriptor.OnCloseListener { ioException ->
            if (ioException == null) {
                Log.d(TAG, "External app closed protected descriptor for $originalPath; syncing back")
            } else {
                Log.w(TAG, "External app closed protected descriptor with error for $originalPath: ${ioException.message}")
            }
            ProtectedFileStagingManager.syncBackAsync(context, originalPath)
        }
        return ParcelFileDescriptor.open(stagedFile, modeBits, mainHandler, onCloseListener)
    }

    private fun openStagedDescriptor(
        context: android.content.Context,
        stagedFile: File,
        originalPath: String,
        mode: String
    ): ParcelFileDescriptor {
        val modeBits = ParcelFileDescriptor.parseMode(mode)
        val mainHandler = Handler(Looper.getMainLooper())

        val onCloseListener = ParcelFileDescriptor.OnCloseListener { ioException ->
            if (ioException == null) {
                Log.d(TAG, "External application closed descriptor for $originalPath; syncing back to root")
            } else {
                Log.w(TAG, "External application closed descriptor with error for $originalPath: ${ioException.message}")
            }
            // Trigger elevated write-back if the file was modified
            RootStagingManager.syncBackToRootAsync(context, originalPath)
        }

        return ParcelFileDescriptor.open(stagedFile, modeBits, mainHandler, onCloseListener)
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?
    ): Cursor {
        val ctx = context
        val uriPath = uri.path ?: ""

        val defaultCols = arrayOf(
            OpenableColumns.DISPLAY_NAME,
            OpenableColumns.SIZE,
            MediaStore.MediaColumns.DATA,
            MediaStore.MediaColumns._ID,
            "title"
        )
        val cols = projection ?: defaultCols

        val isRootPath = uriPath.startsWith("/root/")
        val isRootStaging = uriPath.startsWith("/cache/root_staging/")
        val isProtectedStaging = uriPath.startsWith("/cache/${ProtectedFileStagingManager.STAGING_DIR_NAME}/")

        var resolvedFile: File? = null
        var isRootFile = false
        var isProtectedStaged = false
        var originalPath: String? = null

        if (ctx != null && isRootPath) {
            val rootOriginal = resolveSafeRootPath(ctx, uriPath)
                ?: return MatrixCursor(cols, 0)
            if (RootStagingManager.isRootFile(ctx, rootOriginal)) {
                isRootFile = true
                originalPath = rootOriginal
                resolvedFile = File(rootOriginal)
            }
        } else if (ctx != null && isRootStaging) {
            val stagedFile = resolveContainedFile(ctx.cacheDir, uriPath.removePrefix("/cache/"))
            if (stagedFile == null || stagedFile.name == ProtectedFileStagingManager.META_FILE_NAME) {
                return MatrixCursor(cols, 0)
            }
            val rootOriginal = RootStagingManager.getOriginalPathForStagedPath(stagedFile.absolutePath)
            if (rootOriginal != null) {
                isRootFile = true
                originalPath = rootOriginal
                resolvedFile = stagedFile
            } else {
                return MatrixCursor(cols, 0)
            }
        } else if (ctx != null && isProtectedStaging) {
            val stagedFile = resolveContainedFile(ctx.cacheDir, uriPath.removePrefix("/cache/"))
            if (stagedFile == null || stagedFile.name == ProtectedFileStagingManager.META_FILE_NAME) {
                return MatrixCursor(cols, 0)
            }
            val orig = ProtectedFileStagingManager.getOriginalPathForStagedPath(stagedFile.absolutePath)
            if (orig != null) {
                isProtectedStaged = true
                originalPath = orig
                resolvedFile = stagedFile
            } else {
                return MatrixCursor(cols, 0)
            }
        }

        if (resolvedFile == null && ctx != null) {
            resolvedFile = resolveFileFromUri(ctx, uriPath)
        }

        if (resolvedFile != null && resolvedFile.name != ProtectedFileStagingManager.META_FILE_NAME) {
            val cursor = MatrixCursor(cols, 1)
            val row = cursor.newRow()

            val fileName = when {
                (isRootFile || isProtectedStaged) && originalPath != null -> File(originalPath).name
                else -> resolvedFile.name
            }
            val fileSize = when {
                isRootFile && originalPath != null && ctx != null ->
                    RootStagingManager.getStagedOrRootFileSize(ctx, originalPath)
                isProtectedStaged -> resolvedFile.length()
                ctx != null && ShizukuShellWrapper.isProtectedPath(resolvedFile.absolutePath) -> {
                    val backend = ProtectedFileStagingManager.resolveAuthorizedBackend(ctx, resolvedFile)?.first
                    if (backend != null) {
                        ProtectedFileStagingManager.getStagedOrOriginalSize(ctx, resolvedFile.absolutePath, backend)
                    } else {
                        resolvedFile.length()
                    }
                }
                else -> resolvedFile.length()
            }
            val filePath = when {
                (isRootFile || isProtectedStaged) && originalPath != null -> originalPath
                else -> resolvedFile.absolutePath
            }
            val title = fileName.substringBeforeLast('.').ifBlank { fileName }

            val id = (filePath.hashCode().toLong() and 0x7FFFFFFF) + 1L

            for (col in cols) {
                when (col) {
                    OpenableColumns.DISPLAY_NAME, "display_name", "_display_name", MediaStore.MediaColumns.DISPLAY_NAME ->
                        row.add(col, fileName)
                    OpenableColumns.SIZE, "size", "_size", MediaStore.MediaColumns.SIZE ->
                        row.add(col, fileSize)
                    "_data", "data", MediaStore.MediaColumns.DATA ->
                        row.add(col, filePath)
                    "_id", "id", MediaStore.MediaColumns._ID ->
                        row.add(col, id)
                    "title", MediaStore.MediaColumns.TITLE ->
                        row.add(col, title)
                    "mime_type", MediaStore.MediaColumns.MIME_TYPE ->
                        row.add(col, getType(uri))
                    "date_modified", MediaStore.MediaColumns.DATE_MODIFIED ->
                        row.add(col, resolvedFile.lastModified() / 1000L)
                    else ->
                        row.add(col, null)
                }
            }
            return cursor
        }

        return try {
            super.query(uri, projection, selection, selectionArgs, sortOrder)
        } catch (e: Exception) {
            Log.w(TAG, "super.query failed for $uri: ${e.message}")
            val cursor = MatrixCursor(cols, 1)
            val row = cursor.newRow()
            val fileName = File(uriPath).name.ifBlank { "media" }
            val title = fileName.substringBeforeLast('.').ifBlank { fileName }
            for (col in cols) {
                when (col) {
                    OpenableColumns.DISPLAY_NAME, "display_name", "_display_name", MediaStore.MediaColumns.DISPLAY_NAME ->
                        row.add(col, fileName)
                    OpenableColumns.SIZE, "size", "_size", MediaStore.MediaColumns.SIZE ->
                        row.add(col, 0L)
                    "_data", "data", MediaStore.MediaColumns.DATA ->
                        row.add(col, uriPath)
                    "_id", "id", MediaStore.MediaColumns._ID ->
                        row.add(col, 1L)
                    "title", MediaStore.MediaColumns.TITLE ->
                        row.add(col, title)
                    else ->
                        row.add(col, null)
                }
            }
            cursor
        }
    }

    private fun resolveContainedFile(root: File, relativePath: String): File? {
        return try {
            val rootCanonical = root.canonicalFile
            val candidate = File(rootCanonical, relativePath).canonicalFile
            val rootPrefix = rootCanonical.path.trimEnd(File.separatorChar) + File.separator
            if (candidate.path == rootCanonical.path || candidate.path.startsWith(rootPrefix)) {
                candidate
            } else {
                Log.w(TAG, "Rejected path traversal URI outside ${rootCanonical.path}")
                null
            }
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Validates and canonicalizes a `/root/...` URI path, rejecting `..` path segments and
     * blocking any target that resolves into UFM's own private application data directory.
     */
    private fun resolveSafeRootPath(context: android.content.Context, uriPath: String): String? {
        return try {
            val raw = uriPath.removePrefix("/root")
            if (raw.isEmpty() || raw.split('/').any { it == ".." }) return null
            val canonical = File(raw).canonicalFile.path
            val appDataDir = File(context.applicationInfo.dataDir).canonicalFile.path.trimEnd(File.separatorChar)
            if (canonical == appDataDir || canonical.startsWith("$appDataDir${File.separator}")) {
                Log.w(TAG, "Blocked /root/ URI targeting app-private data directory")
                return null
            }
            canonical
        } catch (_: Exception) {
            null
        }
    }

    private fun resolveFileFromUri(context: android.content.Context, uriPath: String): File? {
        return try {
            when {
                uriPath.startsWith("/external/") -> {
                    resolveContainedFile(Environment.getExternalStorageDirectory(), uriPath.removePrefix("/external/"))
                }
                uriPath.startsWith("/root/") -> {
                    resolveSafeRootPath(context, uriPath)?.let { File(it) }
                }
                uriPath.startsWith("/cache/") -> {
                    resolveContainedFile(context.cacheDir, uriPath.removePrefix("/cache/"))
                }
                uriPath.startsWith("/files/") -> {
                    resolveContainedFile(context.filesDir, uriPath.removePrefix("/files/"))
                }
                else -> null
            }
        } catch (_: Exception) {
            null
        }
    }

    override fun getType(uri: Uri): String? {
        try {
            val superType = super.getType(uri)
            if (!superType.isNullOrEmpty() && superType != "application/octet-stream") {
                return superType
            }
        } catch (_: Exception) {}

        val path = uri.path ?: return "application/octet-stream"
        val name = File(path).name
        val ext = name.substringAfterLast('.', "").lowercase()
        return MimeTypeHelper.getOrFallback(ext)
    }
}
