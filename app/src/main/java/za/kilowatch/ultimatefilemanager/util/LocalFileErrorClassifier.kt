package za.kilowatch.ultimatefilemanager.util

import java.io.File
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.io.InputStream
import java.nio.file.NoSuchFileException
import kotlinx.coroutines.CancellationException

/**
 * Pure-Kotlin helper for classifying missing-file (ENOENT) errors and preserving coroutine
 * cancellation semantics across background local-file read workflows.
 *
 * Intentionally contains zero Android framework or `android.util.Log` imports so plain JUnit 4
 * unit tests can exercise it directly.
 */
object LocalFileErrorClassifier {

    private const val MAX_CAUSE_DEPTH = 10

    private val MISSING_FILE_MARKERS = listOf(
        "enoent",
        "no such file",
        "file not found",
        "does not exist",
        "nfs3err_noent",
        "status_object_name_not_found",
        "path not found"
    )

    /**
     * Rethrows [throwable] immediately if it (or any cause in its chain) is a
     * [CancellationException], preventing catch blocks from swallowing cooperative cancellation.
     */
    fun rethrowIfCancellation(throwable: Throwable) {
        var current: Throwable? = throwable
        var depth = 0
        while (current != null && depth < MAX_CAUSE_DEPTH) {
            if (current is CancellationException) {
                throw current
            }
            current = current.cause
            depth++
        }
    }

    /**
     * Returns `true` if [throwable] represents a missing/vanished file (`ENOENT` /
     * `FileNotFoundException` / `NoSuchFileException`). Always returns `false` for
     * [CancellationException].
     */
    fun isMissingFileError(throwable: Throwable?): Boolean {
        if (throwable == null) return false

        var current: Throwable? = throwable
        var depth = 0
        while (current != null && depth < MAX_CAUSE_DEPTH) {
            if (current is CancellationException) return false
            current = current.cause
            depth++
        }

        current = throwable
        depth = 0
        while (current != null && depth < MAX_CAUSE_DEPTH) {
            if (current is FileNotFoundException || current is NoSuchFileException) {
                return true
            }
            val msg = current.message?.lowercase()
            if (msg != null && MISSING_FILE_MARKERS.any { msg.contains(it) }) {
                return true
            }
            current = current.cause
            depth++
        }
        return false
    }

    /**
     * Opens a [FileInputStream] for [file], returning `null` if the file does not exist or
     * vanishes with a missing-file error (`ENOENT`). Other I/O errors propagate.
     */
    fun openLocalInputStreamOrNull(file: File): InputStream? {
        if (!file.exists() || !file.isFile) return null
        return try {
            FileInputStream(file)
        } catch (e: Exception) {
            rethrowIfCancellation(e)
            if (isMissingFileError(e)) null else throw e
        }
    }
}

/**
 * Lightweight summary for batch operations that skip vanished files instead of aborting.
 */
data class BatchSkipSummary(
    val succeededCount: Int = 0,
    val skippedMissingCount: Int = 0,
    val failedCount: Int = 0,
    val skippedNames: List<String> = emptyList()
) {
    val hasSkippedMissing: Boolean get() = skippedMissingCount > 0
    val allMissing: Boolean get() = succeededCount == 0 && failedCount == 0 && skippedMissingCount > 0
}
