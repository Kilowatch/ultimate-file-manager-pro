package za.kilowatch.ultimatefilemanager.viewer

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import za.kilowatch.ultimatefilemanager.util.GoRoLog

/**
 * Safe JNI wrapper around vendored LibRaw 0.22.3 (`libraw.so` + `libraw_jni.so`).
 *
 * All native methods accept either a filesystem [path] OR a POSIX file descriptor [fd]
 * (e.g. from SAF `ParcelFileDescriptor.fd`) so multi-megabyte RAW/DNG files never need
 * to be copied into app cache.
 */
object DngNativeDecoder {

    private const val TAG = "DngNativeDecoder"

    @Volatile
    private var nativeLoaded: Boolean = false

    init {
        nativeLoaded = try {
            System.loadLibrary("raw")
            System.loadLibrary("raw_jni")
            true
        } catch (t: Throwable) {
            GoRoLog.w(TAG, "LibRaw native library unavailable: ${t.message}")
            false
        }
    }

    fun isAvailable(): Boolean = nativeLoaded

    /**
     * Decodes an embedded thumbnail via LibRaw (handles both JPEG and raw RGB bitmap thumbnails).
     */
    fun decodeThumbnail(path: String? = null, fd: Int = -1, maxDim: Int = 512): Bitmap? {
        if (!nativeLoaded) return null
        return try {
            // Fast path: JPEG thumbnail bytes decoded via Android's hardware/native BitmapFactory
            val jpegBytes = nativeExtractThumbJpeg(path, fd)
            if (jpegBytes != null && jpegBytes.isNotEmpty()) {
                val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(jpegBytes, 0, jpegBytes.size, opts)
                if (opts.outWidth > 0 && opts.outHeight > 0) {
                    val sampleOpts = BitmapFactory.Options().apply {
                        inSampleSize = computeInSampleSize(opts.outWidth, opts.outHeight, maxDim)
                    }
                    BitmapFactory.decodeByteArray(jpegBytes, 0, jpegBytes.size, sampleOpts)?.let { return it }
                }
            }
            // Fallback: uncompressed RGB bitmap thumbnail
            nativeDecodeThumbBitmap(path, fd, maxDim)
        } catch (t: Throwable) {
            GoRoLog.e(TAG, "decodeThumbnail failed", t)
            null
        }
    }

    /**
     * Full LibRaw demosaic (`use_camera_wb = 1`, `output_bps = 8`), downscaled to <= [maxDim].
     */
    fun decodeFull(path: String? = null, fd: Int = -1, maxDim: Int = 2048, halfSize: Boolean = false): Bitmap? {
        if (!nativeLoaded) return null
        return try {
            nativeDecodeFull(path, fd, maxDim, halfSize)
        } catch (t: Throwable) {
            GoRoLog.e(TAG, "decodeFull failed", t)
            null
        }
    }

    /**
     * Probes exact image dimensions without unpacking pixels.
     * Returns `(width, height)` respecting LibRaw's `iwidth x iheight` (display-oriented).
     */
    fun getDimensions(path: String? = null, fd: Int = -1): Pair<Int, Int>? {
        if (!nativeLoaded) return null
        return try {
            val dims = nativeGetDimensions(path, fd) ?: return null
            if (dims.size < 4) return null
            val iW = dims[2]
            val iH = dims[3]
            val rawW = dims[0]
            val rawH = dims[1]
            when {
                iW > 0 && iH > 0 -> iW to iH
                rawW > 0 && rawH > 0 -> rawW to rawH
                else -> null
            }
        } catch (t: Throwable) {
            GoRoLog.e(TAG, "getDimensions failed", t)
            null
        }
    }

    private fun computeInSampleSize(width: Int, height: Int, maxDim: Int): Int {
        var sample = 1
        if (maxDim > 0 && (width > maxDim || height > maxDim)) {
            val halfW = width / 2
            val halfH = height / 2
            while ((halfW / sample) >= maxDim || (halfH / sample) >= maxDim) {
                sample *= 2
            }
        }
        return sample
    }

    // ── JNI Native Declarations (kept by app/proguard-rules.pro) ──────────────
    private external fun nativeExtractThumbJpeg(path: String?, fd: Int): ByteArray?
    private external fun nativeDecodeThumbBitmap(path: String?, fd: Int, maxDim: Int): Bitmap?
    private external fun nativeDecodeFull(path: String?, fd: Int, maxDim: Int, halfSize: Boolean): Bitmap?
    private external fun nativeGetDimensions(path: String?, fd: Int): IntArray?
}
