package za.kilowatch.ultimatefilemanager.tools.common

import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Environment
import android.os.StatFs
import za.kilowatch.ultimatefilemanager.storage.SafTreeManager
import za.kilowatch.ultimatefilemanager.util.GoRoLog
import java.io.File
import java.io.FileOutputStream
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

    fun defaultOutputDirectory(context: Context, firstSourcePath: String? = null): File {
        if (!firstSourcePath.isNullOrBlank() &&
            !firstSourcePath.startsWith("content://") &&
            !SafTreeManager.isSaf(context, firstSourcePath)
        ) {
            val parent = File(firstSourcePath).parentFile
            if (parent != null && parent.exists() && parent.canWrite()) {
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
        val cleanName = desiredName.replace(Regex("[\\\\/:*?\"<>|]"), "_").ifBlank { "output" }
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
