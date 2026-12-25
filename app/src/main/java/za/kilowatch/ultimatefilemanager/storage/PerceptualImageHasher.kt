package za.kilowatch.ultimatefilemanager.storage

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import za.kilowatch.ultimatefilemanager.indexing.FileIndex
import java.io.File
import java.io.FileInputStream
import java.io.InputStream

/**
 * Offline, zero-dependency perceptual image hasher using 64-bit difference hashing (dHash).
 *
 * Pure logic helpers ([hammingDistance], [similarityPercent], [isSupportedImage]) avoid Android
 * logging so they can be exercised directly by plain JVM unit tests.
 */
object PerceptualImageHasher {

    const val DEFAULT_MAX_HAMMING_DISTANCE = 8
    const val DEFAULT_SIMILARITY_PERCENT = 88
    private const val HASH_WIDTH = 9
    private const val HASH_HEIGHT = 8

    private val IMAGE_EXTENSIONS = setOf(
        "jpg", "jpeg", "png", "webp", "bmp", "heic", "heif", "gif"
    )

    fun isSupportedImage(file: FileIndex): Boolean {
        val effectiveName = file.filename.ifBlank {
            file.path.trimEnd('/', '\\')
                .substringAfterLast('/')
                .substringAfterLast('\\')
        }
        return isSupportedImage(effectiveName, file.mimeType)
    }

    fun isSupportedImage(filename: String, mimeType: String): Boolean {
        if (filename.equals(".nomedia", ignoreCase = true)) return false
        if (mimeType.startsWith("image/", ignoreCase = true)) return true
        val ext = filename.substringAfterLast('.', "").lowercase()
        return ext in IMAGE_EXTENSIONS
    }

    fun hammingDistance(h1: Long, h2: Long): Int {
        return java.lang.Long.bitCount(h1 xor h2)
    }

    fun similarityPercent(distance: Int): Int {
        val clamped = distance.coerceIn(0, 64)
        return ((64 - clamped) * 100) / 64
    }

    /**
     * Computes a 64-bit dHash for the image at [filePath], or returns null if the file
     * cannot be read or decoded as an image.
     */
    fun computeDHash(context: Context, filePath: String): Long? {
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            openStream(context, filePath)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, bounds)
            } ?: return null

            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

            val sampleSize = calculateInSampleSize(bounds.outWidth, bounds.outHeight, 128, 128)
            val decodeOpts = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }

            val decoded = openStream(context, filePath)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, decodeOpts)
            } ?: return null

            var scaled: Bitmap? = null
            try {
                scaled = if (decoded.width == HASH_WIDTH && decoded.height == HASH_HEIGHT) {
                    decoded
                } else {
                    Bitmap.createScaledBitmap(decoded, HASH_WIDTH, HASH_HEIGHT, true)
                }

                val pixels = IntArray(HASH_WIDTH * HASH_HEIGHT)
                scaled.getPixels(pixels, 0, HASH_WIDTH, 0, 0, HASH_WIDTH, HASH_HEIGHT)
                val luma = IntArray(HASH_WIDTH * HASH_HEIGHT) { idx ->
                    val pixel = pixels[idx]
                    val r = Color.red(pixel)
                    val g = Color.green(pixel)
                    val b = Color.blue(pixel)
                    (r * 299 + g * 587 + b * 114) / 1000
                }
                computeDHashFromLuma(luma)
            } finally {
                if (scaled != null && scaled !== decoded && !scaled.isRecycled) {
                    scaled.recycle()
                }
                if (!decoded.isRecycled) {
                    decoded.recycle()
                }
            }
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Computes a 64-bit dHash from a 9x8 row-major grayscale luminance array.
     */
    internal fun computeDHashFromLuma(luma9x8: IntArray): Long {
        if (luma9x8.size != HASH_WIDTH * HASH_HEIGHT) return 0L
        var hash = 0L
        var bit = 0
        for (y in 0 until HASH_HEIGHT) {
            val rowOffset = y * HASH_WIDTH
            for (x in 0 until HASH_WIDTH - 1) {
                if (luma9x8[rowOffset + x] > luma9x8[rowOffset + x + 1]) {
                    hash = hash or (1L shl bit)
                }
                bit++
            }
        }
        return hash
    }

    private fun calculateInSampleSize(width: Int, height: Int, reqWidth: Int, reqHeight: Int): Int {
        var inSampleSize = 1
        if (height > reqHeight || width > reqWidth) {
            val halfHeight = height / 2
            val halfWidth = width / 2
            while ((halfHeight / inSampleSize) >= reqHeight && (halfWidth / inSampleSize) >= reqWidth) {
                inSampleSize *= 2
            }
        }
        return inSampleSize
    }

    private fun openStream(context: Context, filePath: String): InputStream? {
        val isSaf = SafTreeManager.isSafPath(filePath) ||
            SafTreeManager.hasTreePermissionForPath(context, filePath)
        if (isSaf) {
            return SafTreeManager.openInputStream(context, filePath)
        }
        val f = File(filePath)
        return if (f.exists() && f.canRead()) FileInputStream(f) else null
    }
}
