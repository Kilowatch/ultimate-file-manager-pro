package za.kilowatch.ultimatefilemanager.viewer

import android.graphics.Bitmap
import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.Build
import androidx.heifwriter.HeifWriter
import java.io.File

/**
 * Platform HEIC/HEIF encoding capability probe and [HeifWriter] wrapper (Bug 2).
 *
 * Uses Android's built-in `MediaCodec` + `MediaMuxer` via official AndroidX `heifwriter:1.2.0`
 * on API 29+ (Android 10+) devices that expose a hardware or software HEIC/HEVC encoder.
 */
object HeicEncoderHelper {

    val HEIC_EXTENSIONS = setOf("heic", "heif", "hif")

    @Volatile
    private var cachedHeicSupport: Boolean? = null

    fun isHeicExtension(ext: String): Boolean = ext.lowercase() in HEIC_EXTENSIONS

    /**
     * Returns `true` when the device runs Android 10 (API 29)+ AND exposes a `MediaCodec`
     * encoder supporting `image/vnd.android.heic` or `video/hevc`.
     *
     * Result is memoized because device codec capabilities are static at runtime.
     */
    fun isHeicEncodingSupported(): Boolean {
        cachedHeicSupport?.let { return it }
        val supported = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            false
        } else {
            try {
                val codecList = MediaCodecList(MediaCodecList.REGULAR_CODECS)
                codecList.codecInfos.any { info ->
                    info.isEncoder && info.supportedTypes.any { type ->
                        type.equals(MediaFormat.MIMETYPE_IMAGE_ANDROID_HEIC, ignoreCase = true) ||
                            type.equals(MediaFormat.MIMETYPE_VIDEO_HEVC, ignoreCase = true)
                    }
                }
            } catch (_: Throwable) {
                false
            }
        }
        cachedHeicSupport = supported
        return supported
    }

    /**
     * Encodes [bitmap] to [outputFile] as HEIC using [HeifWriter], optionally embedding
     * [exifBytes] via `addExifData`.
     *
     * Throws on unsupported API levels or OEM encoder failures so callers can clean up the
     * partial temp file and offer the JPG fallback cleanly.
     */
    fun encodeHeic(
        bitmap: Bitmap,
        outputFile: File,
        quality: Int = 92,
        exifBytes: ByteArray? = null
    ) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            throw UnsupportedOperationException("HEIC encoding requires Android 10 (API 29)+")
        }
        val safeBitmap = if (bitmap.config == Bitmap.Config.ARGB_8888) {
            bitmap
        } else {
            bitmap.copy(Bitmap.Config.ARGB_8888, false)
                ?: throw OutOfMemoryError("Failed to copy bitmap for HEIC encoding")
        }
        var writer: HeifWriter? = null
        try {
            writer = HeifWriter.Builder(
                outputFile.absolutePath,
                safeBitmap.width,
                safeBitmap.height,
                HeifWriter.INPUT_MODE_BITMAP
            )
                .setQuality(quality.coerceIn(1, 100))
                .setMaxImages(1)
                .build()
            writer.start()
            writer.addBitmap(safeBitmap)
            if (exifBytes != null && exifBytes.isNotEmpty()) {
                try {
                    writer.addExifData(0, exifBytes, 0, exifBytes.size)
                } catch (_: Throwable) {
                    // Best-effort EXIF embedding
                }
            }
            writer.stop(10_000L)
        } finally {
            try {
                writer?.close()
            } catch (_: Throwable) {
                // Ignore close errors after stop failure
            }
            if (safeBitmap !== bitmap) {
                safeBitmap.recycle()
            }
        }
        if (!outputFile.exists() || outputFile.length() == 0L) {
            throw IllegalStateException("HEIC encoder produced an empty file")
        }
    }
}
