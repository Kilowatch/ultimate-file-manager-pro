package za.kilowatch.ultimatefilemanager.download

import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Pure-Kotlin HTTP/HTTPS transfer on-disk verifier and segment reconciler for Force Recheck.
 * Uses bounded streaming I/O (via [DownloadChecksumVerifier]) and zero Android framework imports
 * so it can be thoroughly exercised by plain JUnit 4 unit tests.
 */
object HttpTransferRechecker {

    const val DEFAULT_PART_SUFFIX = ".ufmpart"

    enum class ErrorReason {
        TARGET_FOLDER_UNAVAILABLE,
        INVALID_FILE_PATH,
        FINALIZE_FAILED,
        IO_ERROR
    }

    data class Request(
        val targetFolder: File,
        val fileName: String,
        val totalBytes: Long,
        val supportsRange: Boolean,
        val segments: List<SegmentSplitter.SegmentState>,
        val expectedChecksum: String? = null,
        val expectedChecksumAlgo: String? = null,
        val partSuffix: String = DEFAULT_PART_SUFFIX
    )

    sealed class RecheckOutcome {
        data class Completed(
            val file: File,
            val totalBytes: Long,
            val computedChecksum: String?
        ) : RecheckOutcome()

        data class NeedsResume(
            val segments: List<SegmentSplitter.SegmentState>,
            val downloadedBytes: Long,
            val progressPercent: Int,
            val resetProgress: Boolean
        ) : RecheckOutcome()

        data object Cancelled : RecheckOutcome()

        data class Error(
            val reason: ErrorReason,
            val detail: String
        ) : RecheckOutcome()
    }

    /**
     * Inspects on-disk target and partial files for an HTTP/HTTPS download, reconciles sparse
     * segment progress against actual file size, verifies any configured expected checksum via
     * streaming I/O, and returns the resulting [RecheckOutcome].
     */
    fun recheck(
        request: Request,
        cancelled: AtomicBoolean = AtomicBoolean(false),
        onProgress: ((percent: Int) -> Unit)? = null
    ): RecheckOutcome {
        return try {
            recheckInternal(request, cancelled, onProgress)
        } catch (e: Exception) {
            RecheckOutcome.Error(
                ErrorReason.IO_ERROR,
                e.message ?: "Unexpected I/O error during verification"
            )
        }
    }

    private fun recheckInternal(
        request: Request,
        cancelled: AtomicBoolean,
        onProgress: ((percent: Int) -> Unit)?
    ): RecheckOutcome {
        if (cancelled.get() || Thread.currentThread().isInterrupted) {
            return RecheckOutcome.Cancelled
        }

        val fileName = request.fileName.trim()
        if (fileName.isEmpty() || fileName.contains('/') || fileName.contains('\\') || fileName == "." || fileName == "..") {
            return RecheckOutcome.Error(
                ErrorReason.INVALID_FILE_PATH,
                "Invalid download file name"
            )
        }

        val folder = request.targetFolder
        if (!folder.exists()) {
            folder.mkdirs()
        }
        if (!folder.exists() || !folder.isDirectory || !folder.canWrite()) {
            return RecheckOutcome.Error(
                ErrorReason.TARGET_FOLDER_UNAVAILABLE,
                "Target folder unavailable: ${folder.absolutePath}"
            )
        }

        val canonicalFolder = folder.canonicalFile
        val canonicalFolderPath = canonicalFolder.toPath()
        val targetFile = File(canonicalFolder, fileName)
        val partFile = File(canonicalFolder, "$fileName${request.partSuffix}")

        if (!targetFile.canonicalFile.toPath().startsWith(canonicalFolderPath) ||
            !partFile.canonicalFile.toPath().startsWith(canonicalFolderPath)
        ) {
            return RecheckOutcome.Error(
                ErrorReason.INVALID_FILE_PATH,
                "Resolved download path escapes target folder"
            )
        }

        // Case A: Final target file exists on disk
        if (targetFile.exists() && targetFile.isFile) {
            val actualLen = targetFile.length()
            val sizeValid = (request.totalBytes <= 0L && actualLen > 0L) ||
                (request.totalBytes > 0L && actualLen == request.totalBytes)

            if (!sizeValid) {
                targetFile.delete()
                // If no partial file exists either, reset immediately; otherwise fall through to Case B
                if (!partFile.exists()) {
                    onProgress?.invoke(100)
                    return RecheckOutcome.NeedsResume(
                        segments = emptyList(),
                        downloadedBytes = 0L,
                        progressPercent = 0,
                        resetProgress = true
                    )
                }
            } else {
                val checksumResult = verifyOptionalChecksum(
                    file = targetFile,
                    expectedChecksum = request.expectedChecksum,
                    expectedChecksumAlgo = request.expectedChecksumAlgo,
                    cancelled = cancelled,
                    onProgress = onProgress
                )
                if (cancelled.get() || Thread.currentThread().isInterrupted) {
                    return RecheckOutcome.Cancelled
                }
                if (checksumResult != null && checksumResult.isMatch == false) {
                    targetFile.delete()
                    if (!partFile.exists()) {
                        onProgress?.invoke(100)
                        return RecheckOutcome.NeedsResume(
                            segments = emptyList(),
                            downloadedBytes = 0L,
                            progressPercent = 0,
                            resetProgress = true
                        )
                    }
                } else {
                    onProgress?.invoke(100)
                    return RecheckOutcome.Completed(
                        file = targetFile,
                        totalBytes = actualLen,
                        computedChecksum = checksumResult?.computedHash
                    )
                }
            }
        }

        // Case B: Partial .ufmpart file exists on disk
        if (partFile.exists() && partFile.isFile) {
            if (!request.supportsRange || request.segments.isEmpty()) {
                partFile.delete()
                onProgress?.invoke(100)
                return RecheckOutcome.NeedsResume(
                    segments = emptyList(),
                    downloadedBytes = 0L,
                    progressPercent = 0,
                    resetProgress = true
                )
            }

            val partLen = partFile.length()
            if (request.totalBytes > 0L && partLen > request.totalBytes) {
                // Corrupt oversized partial file
                partFile.delete()
                onProgress?.invoke(100)
                return RecheckOutcome.NeedsResume(
                    segments = emptyList(),
                    downloadedBytes = 0L,
                    progressPercent = 0,
                    resetProgress = true
                )
            }

            val reconciled = ArrayList<SegmentSplitter.SegmentState>(request.segments.size)
            val totalSegs = request.segments.size

            for ((idx, seg) in request.segments.withIndex()) {
                if (cancelled.get() || Thread.currentThread().isInterrupted) {
                    return RecheckOutcome.Cancelled
                }

                val maxByRange = if (seg.endByte >= 0L) seg.totalBytes else Long.MAX_VALUE
                val maxByFile = (partLen - seg.startByte).coerceAtLeast(0L)
                val verifiedBytes = seg.downloadedBytes
                    .coerceAtLeast(0L)
                    .coerceAtMost(maxByRange)
                    .coerceAtMost(maxByFile)

                val newStatus = if (seg.endByte >= 0L && seg.totalBytes > 0L && verifiedBytes >= seg.totalBytes) {
                    SegmentSplitter.SegmentStatus.COMPLETED
                } else {
                    SegmentSplitter.SegmentStatus.PAUSED
                }

                reconciled.add(
                    SegmentSplitter.SegmentState(
                        index = seg.index,
                        startByte = seg.startByte,
                        endByte = seg.endByte,
                        downloadedBytes = verifiedBytes,
                        status = newStatus
                    )
                )

                val pct = (((idx + 1) * 50) / totalSegs).coerceIn(1, 50)
                onProgress?.invoke(pct)
            }

            // Crash-before-rename check: all segments completed and file matches totalBytes exactly
            val allCompleted = reconciled.isNotEmpty() &&
                reconciled.all { it.status == SegmentSplitter.SegmentStatus.COMPLETED }
            val coversFullFile = (request.totalBytes <= 0L && partLen > 0L) ||
                (request.totalBytes > 0L && partLen == request.totalBytes)

            if (allCompleted && coversFullFile) {
                val checksumResult = verifyOptionalChecksum(
                    file = partFile,
                    expectedChecksum = request.expectedChecksum,
                    expectedChecksumAlgo = request.expectedChecksumAlgo,
                    cancelled = cancelled,
                    onProgress = { hashPct ->
                        onProgress?.invoke((50 + (hashPct / 2)).coerceIn(50, 100))
                    }
                )
                if (cancelled.get() || Thread.currentThread().isInterrupted) {
                    return RecheckOutcome.Cancelled
                }
                if (checksumResult != null && checksumResult.isMatch == false) {
                    partFile.delete()
                    onProgress?.invoke(100)
                    return RecheckOutcome.NeedsResume(
                        segments = emptyList(),
                        downloadedBytes = 0L,
                        progressPercent = 0,
                        resetProgress = true
                    )
                }

                val promoted = promotePartToTarget(partFile, targetFile)
                if (!promoted) {
                    return RecheckOutcome.Error(
                        ErrorReason.FINALIZE_FAILED,
                        "Failed to rename ${partFile.name} to ${targetFile.name}"
                    )
                }
                onProgress?.invoke(100)
                return RecheckOutcome.Completed(
                    file = targetFile,
                    totalBytes = targetFile.length(),
                    computedChecksum = checksumResult?.computedHash
                )
            }

            val totalVerified = reconciled.sumOf { it.downloadedBytes }
            val progressPct = if (request.totalBytes > 0L) {
                ((totalVerified * 100L) / request.totalBytes).toInt().coerceIn(0, 100)
            } else {
                0
            }
            onProgress?.invoke(100)
            return RecheckOutcome.NeedsResume(
                segments = reconciled,
                downloadedBytes = totalVerified,
                progressPercent = progressPct,
                resetProgress = totalVerified == 0L
            )
        }

        // Case C: Neither targetFile nor partFile exists on disk
        onProgress?.invoke(100)
        return RecheckOutcome.NeedsResume(
            segments = emptyList(),
            downloadedBytes = 0L,
            progressPercent = 0,
            resetProgress = true
        )
    }

    private fun verifyOptionalChecksum(
        file: File,
        expectedChecksum: String?,
        expectedChecksumAlgo: String?,
        cancelled: AtomicBoolean,
        onProgress: ((percent: Int) -> Unit)?
    ): DownloadChecksumVerifier.VerificationResult? {
        val cleaned = expectedChecksum?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val algo = DownloadChecksumVerifier.Algorithm.fromNameOrNull(expectedChecksumAlgo)
            ?: DownloadChecksumVerifier.Algorithm.inferFromHash(cleaned)
            ?: return null
        return DownloadChecksumVerifier.verify(
            file = file,
            algorithm = algo,
            expectedHash = cleaned,
            cancelled = cancelled,
            onProgress = onProgress
        )
    }

    private fun promotePartToTarget(partFile: File, targetFile: File): Boolean {
        if (targetFile.exists()) {
            targetFile.delete()
        }
        if (partFile.renameTo(targetFile)) {
            return true
        }
        return try {
            partFile.copyTo(targetFile, overwrite = true)
            partFile.delete()
            true
        } catch (_: Exception) {
            if (targetFile.exists()) {
                targetFile.delete()
            }
            false
        }
    }
}
