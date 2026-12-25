package za.kilowatch.ultimatefilemanager.tools.model

import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Pure-Kotlin binary-search quality & downscale calculator for "Compress to Exact Size".
 * Decoupled from Android Bitmap via an encoder lambda so it can be thoroughly unit-tested.
 */
object TargetSizeCalculator {

    data class Result(
        val bytes: ByteArray,
        val qualityUsed: Int,
        val scaleFactor: Float,
        val metTarget: Boolean,
        val requiredDownscale: Boolean
    )

    /**
     * Finds the highest lossy quality in [minQuality..maxQuality] whose encoded size
     * is <= [targetBytes]. If even [minQuality] exceeds [targetBytes], optionally downscales
     * iteratively down to [minScale] until the target is satisfied.
     */
    fun compressToTargetBytes(
        targetBytes: Long,
        minQuality: Int = 5,
        maxQuality: Int = 95,
        allowDownscale: Boolean = true,
        minScale: Float = 0.15f,
        encode: (scale: Float, quality: Int) -> ByteArray
    ): Result {
        require(targetBytes > 0L) { "targetBytes must be positive" }

        var currentScale = 1.0f
        var requiredDownscale = false

        for (attempt in 0 until 6) {
            // Fast check at maxQuality first
            val maxBytes = encode(currentScale, maxQuality)
            if (maxBytes.size <= targetBytes) {
                return Result(
                    bytes = maxBytes,
                    qualityUsed = maxQuality,
                    scaleFactor = currentScale,
                    metTarget = true,
                    requiredDownscale = requiredDownscale
                )
            }

            // Check minQuality boundary
            val minBytes = encode(currentScale, minQuality)
            if (minBytes.size <= targetBytes) {
                // Binary search for highest quality <= targetBytes
                var low = minQuality
                var high = maxQuality - 1
                var bestBytes = minBytes
                var bestQuality = minQuality

                while (low <= high) {
                    val mid = (low + high) ushr 1
                    val candidate = encode(currentScale, mid)
                    if (candidate.size <= targetBytes) {
                        bestBytes = candidate
                        bestQuality = mid
                        low = mid + 1
                    } else {
                        high = mid - 1
                    }
                }
                return Result(
                    bytes = bestBytes,
                    qualityUsed = bestQuality,
                    scaleFactor = currentScale,
                    metTarget = true,
                    requiredDownscale = requiredDownscale
                )
            }

            // Even minQuality exceeded target
            if (!allowDownscale || currentScale <= minScale) {
                return Result(
                    bytes = minBytes,
                    qualityUsed = minQuality,
                    scaleFactor = currentScale,
                    metTarget = false,
                    requiredDownscale = requiredDownscale
                )
            }

            // Estimate next scale factor using sqrt(target / current) * 0.92 safety factor
            val ratio = sqrt(targetBytes.toDouble() / max(1, minBytes.size).toDouble()).toFloat() * 0.92f
            val nextScale = max(minScale, min(currentScale * 0.85f, currentScale * ratio))
            if (nextScale >= currentScale - 0.01f) {
                return Result(
                    bytes = minBytes,
                    qualityUsed = minQuality,
                    scaleFactor = currentScale,
                    metTarget = false,
                    requiredDownscale = requiredDownscale
                )
            }
            currentScale = nextScale
            requiredDownscale = true
        }

        val fallback = encode(currentScale, minQuality)
        return Result(
            bytes = fallback,
            qualityUsed = minQuality,
            scaleFactor = currentScale,
            metTarget = fallback.size <= targetBytes,
            requiredDownscale = requiredDownscale
        )
    }
}
