package za.kilowatch.ultimatefilemanager.util

import android.util.Log
import kotlinx.coroutines.delay

/**
 * Utility for zero-byte file detection, auto-retry on copy, and
 * pre-deletion safety checks during cut/move operations.
 *
 * All functions are designed to be called from suspend contexts
 * (coroutines) and use non-throwing failure signalling (return values
 * rather than exceptions) so the caller controls error handling.
 */
object FileTransferGuard {

    const val MAX_RETRIES = 3
    const val RETRY_DELAY_MS = 1000L
    const val TAG = "FileTransferGuard"

    /**
     * Performs a file copy with exact byte-length verification and auto-retry.
     *
     * After each invocation of [doCopy] the [verifyDestSize] lambda is called.
     * When [sourceSize] > 0, requires `destSize == sourceSize` (or accepts unknown
     * `-1L` only when [allowUnknownDestSize] is `true`, e.g. cloud providers whose
     * metadata propagation is delayed). Retries up to [MAX_RETRIES] additional times
     * with [RETRY_DELAY_MS] between attempts.
     *
     * Edge case: if [sourceSize] is ≤ 0 (the source file itself is empty),
     * no retry is performed — the copy runs once and succeeds immediately.
     */
    suspend fun guardedCopy(
        sourceName: String,
        sourceSize: Long,
        verifyDestSize: suspend () -> Long,
        allowUnknownDestSize: Boolean = false,
        doCopy: suspend () -> Unit
    ): Boolean {
        // Edge case: source is also 0 bytes → skip retry, accept empty file as-is
        if (sourceSize <= 0) {
            doCopy()
            return true
        }

        var attempt = 0
        val maxAttempts = MAX_RETRIES + 1
        while (true) {
            attempt++
            doCopy()
            val destSize = try {
                verifyDestSize()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "verifyDestSize threw for '$sourceName' (attempt $attempt/$maxAttempts): ${e.message}")
                -1L
            }

            if (destSize == sourceSize) return true   // Exact byte-count match
            if (allowUnknownDestSize && destSize < 0L) return true // Cloud provider size unavailable

            Log.w(TAG, "Incomplete/size-mismatch copy detected for '$sourceName' " +
                       "(attempt $attempt/$maxAttempts, destSize=$destSize, expected=$sourceSize)")

            if (attempt >= maxAttempts) {
                Log.e(TAG, "All $MAX_RETRIES retries exhausted for '$sourceName' " +
                           "(destSize=$destSize, expected=$sourceSize)")
                return false  // All retries exhausted
            }

            delay(RETRY_DELAY_MS)
        }
    }

    /**
     * Verifies it is safe to delete the source file in a move/cut operation.
     *
     * The source file MUST NOT be deleted if the destination is 0 bytes or truncated
     * relative to [sourceSize] — doing so would permanently lose the file's data.
     *
     * The only exception is when the source file itself is also 0 bytes: deleting
     * an empty source file does not lose any data.
     *
     * @param destSize   Size of the destination file in bytes.
     * @param sourceSize Size of the source file in bytes (default -1 = unknown).
     * @param sourceName Human-readable name for logging.
     * @return `true` if the source can be safely deleted (exact size match when sourceSize > 0,
     *         dest > 0 when sourceSize is unknown, or both empty).
     *         `false` if deletion should be blocked.
     */
    fun requireSourceSafeToDelete(
        destSize: Long,
        sourceSize: Long = -1L,
        sourceName: String = ""
    ): Boolean {
        if (sourceSize > 0L) {
            if (destSize == sourceSize) return true
            Log.e(TAG, "BLOCKED deletion of source '$sourceName' — destination size mismatch " +
                        "(destSize=$destSize, sourceSize=$sourceSize)")
            return false
        }
        if (destSize > 0L) return true
        if (sourceSize == 0L && destSize == 0L) {
            // Source file is empty too — deleting it doesn't lose data
            Log.w(TAG, "Source '$sourceName' is also 0 bytes, allowing deletion")
            return true
        }
        Log.e(TAG, "BLOCKED deletion of source '$sourceName' — destination is invalid/0 bytes " +
                    "(destSize=$destSize, sourceSize=$sourceSize)")
        return false
    }
}
