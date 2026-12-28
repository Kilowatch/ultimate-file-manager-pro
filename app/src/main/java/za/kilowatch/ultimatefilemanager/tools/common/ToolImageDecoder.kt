package za.kilowatch.ultimatefilemanager.tools.common

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.os.Build
import androidx.exifinterface.media.ExifInterface
import com.awxkee.jxlcoder.JxlCoder
import com.radzivon.bartoshyk.avif.coder.HeifCoder
import com.radzivon.bartoshyk.avif.coder.PreferredColorConfig
import za.kilowatch.ultimatefilemanager.storage.SafTreeManager
import za.kilowatch.ultimatefilemanager.util.GoRoLog
import za.kilowatch.ultimatefilemanager.viewer.DngDecodeHelper
import za.kilowatch.ultimatefilemanager.viewer.FileViewerRouter
import java.io.File
import java.nio.ByteBuffer

/**
 * Unified, OOM-safe, EXIF-aware image decoder for all Tools Hub image & PDF workflows.
 *
 * Supports:
 * - Standard formats via BitmapFactory (JPEG, PNG, WebP, BMP, GIF, etc.)
 * - RAW camera formats via [DngDecodeHelper]
 * - JPEG XL (.jxl) via [JxlCoder]
 * - HEIC / HEIF / AVIF via system [ImageDecoder] (when available) with [HeifCoder] fallback
 * - Full EXIF orientation (90°/180°/270° rotations AND horizontal/vertical mirror flips) via
 *   AndroidX [ExifInterface]
 * - Optional white-background alpha matting for opaque outputs (JPEG, PDF, QR scanning)
 */
object ToolImageDecoder {

    private const val TAG = "ToolImageDecoder"

    /** Extensions reliably decodable by [ToolImageDecoder]. */
    val DECODABLE_IMAGE_EXTENSIONS: Set<String> = setOf(
        "jpg", "jpeg", "png", "webp", "bmp", "gif",
        "heic", "heif", "avif", "jxl",
        "dng", "cr2", "cr3", "nef", "arw", "orf", "rw2", "pef", "raf", "srw"
    )

    /**
     * Decodes [pathOrUri] into an upright software ARGB_8888 [Bitmap] bounded to [maxDim] on its
     * longest edge. Returns `null` if unreadable or on [OutOfMemoryError].
     */
    fun decodeBounded(
        context: Context,
        pathOrUri: String,
        maxDim: Int = 2048,
        matteWhiteForOpaque: Boolean = false
    ): Bitmap? {
        return try {
            val ext = pathOrUri.substringAfterLast('.', "").lowercase()
            val isRaw = ext in FileViewerRouter.RAW_EXTENSIONS

            val raw: Bitmap = when {
                isRaw -> {
                    val isSaf = SafTreeManager.isSaf(context, pathOrUri)
                    val safUri = if (isSaf) SafTreeManager.getDocumentUriForPath(context, pathOrUri) else null
                    DngDecodeHelper.decodeForViewer(
                        context,
                        if (isSaf) null else File(pathOrUri),
                        safUri,
                        maxDim
                    ) ?: return null
                }
                ext == "jxl" -> {
                    val bytes = ToolFileStagingHelper.openInput(context, pathOrUri)?.use { it.readBytes() }
                        ?: return null
                    if (bytes.isEmpty()) return null
                    JxlCoder.decodeSampled(bytes, maxDim, maxDim)
                }
                ext == "avif" || ext == "heic" || ext == "heif" -> {
                    decodeHeifOrAvif(context, pathOrUri, maxDim) ?: return null
                }
                else -> {
                    decodeWithBitmapFactory(context, pathOrUri, maxDim) ?: return null
                }
            }

            // ImageDecoder / HeifCoder / DngDecodeHelper already apply orientation; BitmapFactory does not.
            val needsExifTransform = !isRaw && ext != "jxl" && ext != "avif" && ext != "heic" && ext != "heif"
            val oriented = if (needsExifTransform) {
                applyExifOrientation(context, pathOrUri, raw)
            } else {
                raw
            }

            // Ensure software ARGB_8888 config so pixel reads & Canvas ops never crash on HARDWARE bitmaps
            val softwareBmp = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
                oriented.config == Bitmap.Config.HARDWARE
            ) {
                oriented.copy(Bitmap.Config.ARGB_8888, false)?.also { oriented.recycle() } ?: run {
                    oriented.recycle()
                    return null
                }
            } else {
                oriented
            }

            if (matteWhiteForOpaque && softwareBmp.hasAlpha()) {
                matteOnWhite(softwareBmp).also { softwareBmp.recycle() }
            } else {
                softwareBmp
            }
        } catch (oom: OutOfMemoryError) {
            GoRoLog.e(TAG, "OOM decoding $pathOrUri at maxDim=$maxDim", oom)
            if (maxDim > 1024) {
                decodeBounded(context, pathOrUri, maxDim / 2, matteWhiteForOpaque)
            } else {
                null
            }
        } catch (t: Throwable) {
            GoRoLog.e(TAG, "Failed decoding $pathOrUri: ${t.message}", t)
            null
        }
    }

    /**
     * Composites [src] onto an opaque white background so transparent pixels never turn black
     * when encoded to JPEG or scanned by RGBLuminanceSource.
     */
    fun matteOnWhite(src: Bitmap): Bitmap {
        val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(Color.WHITE)
        canvas.drawBitmap(src, 0f, 0f, null)
        return out
    }

    /**
     * Reads upright (EXIF-adjusted) image dimensions without decoding full pixel buffers.
     */
    fun decodeDimensions(context: Context, pathOrUri: String): Pair<Int, Int>? {
        return try {
            val ext = pathOrUri.substringAfterLast('.', "").lowercase()
            if (ext == "avif" || ext == "heic" || ext == "heif") {
                val bytes = ToolFileStagingHelper.openInput(context, pathOrUri)?.use { it.readBytes() }
                if (bytes != null && bytes.isNotEmpty()) {
                    val sz = runCatching { HeifCoder().getSize(bytes) }.getOrNull()
                    if (sz != null && sz.width > 0 && sz.height > 0) {
                        return Pair(sz.width, sz.height)
                    }
                }
            }
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            ToolFileStagingHelper.openInput(context, pathOrUri)?.use {
                BitmapFactory.decodeStream(it, null, opts)
            }
            val w = opts.outWidth
            val h = opts.outHeight
            if (w <= 0 || h <= 0) return null
            val orient = readExifOrientation(context, pathOrUri)
            val swapped = orient == ExifInterface.ORIENTATION_ROTATE_90 ||
                orient == ExifInterface.ORIENTATION_ROTATE_270 ||
                orient == ExifInterface.ORIENTATION_TRANSPOSE ||
                orient == ExifInterface.ORIENTATION_TRANSVERSE
            if (swapped) Pair(h, w) else Pair(w, h)
        } catch (_: Throwable) {
            null
        }
    }

    private fun decodeWithBitmapFactory(context: Context, pathOrUri: String, maxDim: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        ToolFileStagingHelper.openInput(context, pathOrUri)?.use {
            BitmapFactory.decodeStream(it, null, bounds)
        }
        val rawW = bounds.outWidth
        val rawH = bounds.outHeight
        if (rawW <= 0 || rawH <= 0) return null

        var sample = 1
        while (rawW / sample > maxDim || rawH / sample > maxDim) {
            sample *= 2
        }
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return ToolFileStagingHelper.openInput(context, pathOrUri)?.use {
            BitmapFactory.decodeStream(it, null, opts)
        }
    }

    private fun decodeHeifOrAvif(context: Context, pathOrUri: String, maxDim: Int): Bitmap? {
        val bytes = ToolFileStagingHelper.openInput(context, pathOrUri)?.use { it.readBytes() }
            ?: return null
        if (bytes.isEmpty()) return null

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            try {
                val source = ImageDecoder.createSource(ByteBuffer.wrap(bytes))
                return ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    val w = info.size.width
                    val h = info.size.height
                    if (w > maxDim || h > maxDim) {
                        val scale = maxOf(w.toFloat() / maxDim, h.toFloat() / maxDim)
                        decoder.setTargetSize(
                            (w / scale).toInt().coerceAtLeast(1),
                            (h / scale).toInt().coerceAtLeast(1)
                        )
                    }
                }
            } catch (_: Throwable) {
                // Fall through to HeifCoder
            }
        }

        return try {
            val coder = HeifCoder()
            val sz = runCatching { coder.getSize(bytes) }.getOrNull()
            if (sz != null && (sz.width > maxDim || sz.height > maxDim)) {
                val scale = maxOf(sz.width.toFloat() / maxDim, sz.height.toFloat() / maxDim)
                coder.decodeSampled(
                    bytes,
                    (sz.width / scale).toInt().coerceAtLeast(1),
                    (sz.height / scale).toInt().coerceAtLeast(1),
                    PreferredColorConfig.RGBA_8888
                )
            } else {
                coder.decode(bytes, PreferredColorConfig.RGBA_8888)
            }
        } catch (_: Throwable) {
            decodeWithBitmapFactory(context, pathOrUri, maxDim)
        }
    }

    private fun readExifOrientation(context: Context, pathOrUri: String): Int {
        return try {
            ToolFileStagingHelper.openInput(context, pathOrUri)?.use { stream ->
                ExifInterface(stream).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL
                )
            } ?: ExifInterface.ORIENTATION_NORMAL
        } catch (_: Throwable) {
            ExifInterface.ORIENTATION_NORMAL
        }
    }

    private fun applyExifOrientation(context: Context, pathOrUri: String, src: Bitmap): Bitmap {
        val orientation = readExifOrientation(context, pathOrUri)
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.setScale(-1f, 1f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.setRotate(180f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> {
                matrix.setRotate(180f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.setRotate(90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.setRotate(90f)
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.setRotate(-90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.setRotate(270f)
            else -> return src
        }
        return try {
            val rotated = Bitmap.createBitmap(src, 0, 0, src.width, src.height, matrix, true)
            if (rotated != src) src.recycle()
            rotated
        } catch (_: Throwable) {
            src
        }
    }
}
