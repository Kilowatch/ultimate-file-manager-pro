package za.kilowatch.ultimatefilemanager.viewer

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.system.Os
import androidx.exifinterface.media.ExifInterface
import com.awxkee.jxlcoder.JxlCoder
import kotlinx.coroutines.CancellationException
import za.kilowatch.ultimatefilemanager.media.FFmpegThumbnailHelper
import za.kilowatch.ultimatefilemanager.network.IRandomAccessFile
import za.kilowatch.ultimatefilemanager.util.GoRoLog
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer

/**
 * Unified 3-tier + fallback decoder for Adobe DNG and all 27 canonical camera RAW formats.
 *
 * - **Tier 1:** Pure-Kotlin TIFF/SubIFD embedded JPEG & JXL preview extractor ([RawTiffParser]).
 * - **Tier 2:** Android platform `ImageDecoder` (API 28+, software allocator) / `BitmapFactory`.
 * - **Tier 3:** Vendored native LibRaw 0.22.3 ([DngNativeDecoder]) — handles ProRAW, DNG 1.6/1.7,
 *   16-bit linear DNG, DNGs without embedded preview, and all camera RAWs (CR2/CR3/NEF/ARW/RAF/etc.).
 * - **Fallback:** Bundled [FFmpegThumbnailHelper] on local non-SAF files.
 */
object DngDecodeHelper {

    private const val TAG = "DngDecodeHelper"

    private val WRITABLE_IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "webp", "jxl")
    val HEIC_EXTENSIONS: Set<String> get() = HeicEncoderHelper.HEIC_EXTENSIONS

    fun isRawExtension(ext: String): Boolean = ext.lowercase() in FileViewerRouter.RAW_EXTENSIONS

    fun isHeicExtension(ext: String): Boolean = HeicEncoderHelper.isHeicExtension(ext)

    /**
     * Maps read-only RAW/DNG extensions to `"jpg"` when saving cropped/drawn edits so we never
     * write PNG/JPEG bytes to a `.dng` or camera RAW filename.
     */
    fun writableOutputExtension(sourceExt: String): String =
        writableOutputExtension(sourceExt, heicSupported = false)

    /**
     * Resolves the output extension for an edited image, preserving `.heic`/`.heif` when
     * [heicSupported] is `true` and falling back to `"jpg"` otherwise.
     */
    fun writableOutputExtension(sourceExt: String, heicSupported: Boolean): String {
        val lower = sourceExt.lowercase()
        if (lower in WRITABLE_IMAGE_EXTENSIONS) return lower
        if (lower in HEIC_EXTENSIONS && heicSupported) return if (lower == "hif") "heic" else lower
        return "jpg"
    }

    /**
     * Human-readable format label for File Properties.
     */
    fun formatLabel(ext: String): String {
        val lower = ext.lowercase()
        return when (lower) {
            "dng" -> "Adobe DNG image (.dng)"
            "cr2", "cr3", "crw" -> "Canon RAW image (.$lower)"
            "nef", "nrw" -> "Nikon RAW image (.$lower)"
            "arw", "srf", "sr2" -> "Sony RAW image (.$lower)"
            "raf" -> "Fujifilm RAW image (.raf)"
            "orf" -> "Olympus RAW image (.orf)"
            "rw2" -> "Panasonic RAW image (.rw2)"
            "pef", "ptx" -> "Pentax RAW image (.$lower)"
            "srw" -> "Samsung RAW image (.srw)"
            "3fr" -> "Hasselblad RAW image (.3fr)"
            "rwl" -> "Leica RAW image (.rwl)"
            "iiq" -> "Phase One RAW image (.iiq)"
            "x3f" -> "Sigma RAW image (.x3f)"
            "erf" -> "Epson RAW image (.erf)"
            "kdc", "dcr", "k25" -> "Kodak RAW image (.$lower)"
            "mrw" -> "Minolta RAW image (.mrw)"
            "mos" -> "Leaf RAW image (.mos)"
            "mef" -> "Mamiya RAW image (.mef)"
            else -> "Camera RAW image (.$lower)"
        }
    }

    /**
     * Wraps a network [IRandomAccessFile] as a [RawTiffParser.SeekableSource] so SMB/SFTP/NFS/Cloud
     * shares can extract embedded TIFF/DNG previews via range reads without downloading full files.
     */
    fun fromIRandomAccessFile(raf: IRandomAccessFile): RawTiffParser.SeekableSource {
        return object : RawTiffParser.SeekableSource {
            override fun size(): Long = raf.size
            override fun readAt(offset: Long, buffer: ByteArray, length: Int): Int {
                return raf.read(offset, buffer, length)
            }
        }
    }

    private fun fromRandomAccessFile(raf: RandomAccessFile): RawTiffParser.SeekableSource {
        val len = raf.length()
        return object : RawTiffParser.SeekableSource {
            override fun size(): Long = len
            override fun readAt(offset: Long, buffer: ByteArray, length: Int): Int {
                if (offset < 0L || offset >= len) return -1
                raf.seek(offset)
                return raf.read(buffer, 0, minOf(length, buffer.size))
            }
        }
    }

    private fun fromParcelFileDescriptor(pfd: ParcelFileDescriptor): RawTiffParser.SeekableSource {
        val statSize = pfd.statSize.takeIf { it > 0L } ?: 0L
        val fd = pfd.fileDescriptor
        return object : RawTiffParser.SeekableSource {
            override fun size(): Long = statSize
            override fun readAt(offset: Long, buffer: ByteArray, length: Int): Int {
                if (offset < 0L || (statSize > 0L && offset >= statSize)) return -1
                return try {
                    Os.pread(fd, buffer, 0, minOf(length, buffer.size), offset)
                } catch (_: Throwable) {
                    -1
                }
            }
        }
    }

    /**
     * Tier 1: Extracts and decodes the best embedded JPEG or JPEG-XL SubIFD preview from a [SeekableSource].
     */
    fun extractEmbeddedPreview(seekable: RawTiffParser.SeekableSource, maxDim: Int = 512): Bitmap? {
        return try {
            val slice = RawTiffParser.findBestEmbeddedPreview(seekable) ?: return null
            val bytes = readSliceBytes(seekable, slice.offset, slice.length) ?: return null
            val rawBmp = if (slice.compression == RawTiffParser.COMPRESSION_JXL) {
                try {
                    JxlCoder.decodeSampled(bytes, maxDim, maxDim)
                } catch (t: Throwable) {
                    GoRoLog.w(TAG, "JxlCoder SubIFD preview decode failed: ${t.message}")
                    null
                }
            } else {
                decodeSampledByteArray(bytes, maxDim)
            } ?: return null

            val scaled = scaleDownIfNeeded(rawBmp, maxDim)
            applyExifOrientation(scaled, slice.orientation)
        } catch (t: Throwable) {
            GoRoLog.w(TAG, "extractEmbeddedPreview(seekable) failed: ${t.message}")
            null
        }
    }

    private inline fun <T> runDecodeStep(stepName: String, block: () -> T?): T? {
        return try {
            block()
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            GoRoLog.d(TAG, "$stepName failed: ${t.message}")
            null
        }
    }

    /**
     * Tier 1: Extracts embedded preview from a local [file] or SAF [uri], falling back to AndroidX [ExifInterface].
     */
    fun extractEmbeddedPreview(context: Context?, file: File?, uri: Uri?, maxDim: Int = 512): Bitmap? {
        val readableFile = file?.takeIf { it.exists() && it.canRead() }
        // 1a. Pure-Kotlin TIFF/SubIFD preview scan
        if (readableFile != null) {
            runDecodeStep("SubIFD preview (file)") {
                RandomAccessFile(readableFile, "r").use { raf ->
                    extractEmbeddedPreview(fromRandomAccessFile(raf), maxDim)
                }
            }?.let { return it }
        } else if (context != null && uri != null) {
            runDecodeStep("SubIFD preview (uri)") {
                context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                    if (pfd.statSize > 0L) {
                        extractEmbeddedPreview(fromParcelFileDescriptor(pfd), maxDim)
                    } else null
                }
            }?.let { return it }
        }

        // 1b. AndroidX ExifInterface IFD1 thumbnail fallback
        return extractExifThumbnail(context, readableFile, uri, maxDim)
    }

    /**
     * Full-resolution viewer decode (capped at [maxDim] = 2048px for TV RAM safety).
     * Order: Tier 2 (Platform) → Tier 3 (LibRaw full) → Tier 1 (Embedded preview) → Fallback (FFmpeg).
     */
    fun decodeForViewer(context: Context, file: File?, uri: Uri?, maxDim: Int = 2048): Bitmap? {
        val readableFile = file?.takeIf { it.exists() && it.canRead() }
        val ext = file?.extension?.lowercase() ?: uri?.lastPathSegment?.substringAfterLast('.', "")?.lowercase() ?: ""

        // Tier 2: Platform decoder (fastest for standard DNG 1.0-1.4; skip for non-DNG RAWs that ImageDecoder mis-renders as tiny thumbs)
        if (ext.isEmpty() || ext == "dng") {
            decodeWithPlatform(context, readableFile, uri, maxDim)?.let { bmp ->
                // Reject tiny fallback thumbnails if platform returned a low-res thumb for a huge DNG
                if (maxOf(bmp.width, bmp.height) >= 400) return bmp
                bmp.recycle()
            }
        }

        // Tier 3: Native LibRaw full demosaic (ProRAW, DNG 1.6/1.7, linear DNG, CR2/CR3/NEF/ARW/RAF/etc.)
        if (readableFile != null) {
            DngNativeDecoder.decodeFull(path = readableFile.absolutePath, maxDim = maxDim, halfSize = false)?.let { return it }
        } else if (uri != null) {
            runDecodeStep("LibRaw decodeFull (uri)") {
                context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                    DngNativeDecoder.decodeFull(fd = pfd.fd, maxDim = maxDim, halfSize = false)
                }
            }?.let { return it }
        }

        // Tier 1: High-res embedded SubIFD JPEG / JXL preview (handles JXL-DNG 1.6+ even if LibRaw lacks libjxl)
        extractEmbeddedPreview(context, readableFile, uri, maxDim)?.let { return it }

        // Last-resort: LibRaw thumbnail unpack (e.g. if full unpack failed on an exotic camera profile)
        if (readableFile != null) {
            DngNativeDecoder.decodeThumbnail(path = readableFile.absolutePath, maxDim = maxDim)?.let { return it }
        } else if (uri != null) {
            runDecodeStep("LibRaw decodeThumbnail (uri)") {
                context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                    DngNativeDecoder.decodeThumbnail(fd = pfd.fd, maxDim = maxDim)
                }
            }?.let { return it }
        }

        // Fallback: FFmpeg on local readable file
        if (readableFile != null) {
            runDecodeStep("FFmpeg fallback (viewer)") {
                FFmpegThumbnailHelper.extractVideoFrame(readableFile.absolutePath, 0, maxDim, maxDim)
            }?.let { return it }
        }

        return null
    }

    /**
     * Fast thumbnail decode (capped at [maxDim] = 512px).
     * Order: Tier 1 (Embedded SubIFD / EXIF preview) → Tier 3 (LibRaw thumb) → Tier 2 (Platform) → Tier 3 (LibRaw half_size) → Fallback (FFmpeg).
     */
    fun decodeForThumbnail(context: Context, file: File?, uri: Uri?, maxDim: Int = 512): Bitmap? {
        val readableFile = file?.takeIf { it.exists() && it.canRead() }

        // Tier 1: Fast SubIFD / EXIF preview (< 5 ms)
        extractEmbeddedPreview(context, readableFile, uri, maxDim)?.let { return it }

        // Tier 3a: LibRaw thumbnail unpack (fast for CR3/RAF/ORF/NEF/etc.)
        if (readableFile != null) {
            DngNativeDecoder.decodeThumbnail(path = readableFile.absolutePath, maxDim = maxDim)?.let { return it }
        } else if (uri != null) {
            runDecodeStep("LibRaw decodeThumbnail (uri)") {
                context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                    DngNativeDecoder.decodeThumbnail(fd = pfd.fd, maxDim = maxDim)
                }
            }?.let { return it }
        }

        // Tier 2: Platform ImageDecoder / BitmapFactory
        decodeWithPlatform(context, readableFile, uri, maxDim)?.let { return it }

        // Tier 3b: LibRaw half-size demosaic (for RAWs with no embedded preview)
        if (readableFile != null) {
            DngNativeDecoder.decodeFull(path = readableFile.absolutePath, maxDim = maxDim, halfSize = true)?.let { return it }
        } else if (uri != null) {
            runDecodeStep("LibRaw decodeFull half_size (uri)") {
                context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                    DngNativeDecoder.decodeFull(fd = pfd.fd, maxDim = maxDim, halfSize = true)
                }
            }?.let { return it }
        }

        // Fallback: FFmpeg on local file
        if (readableFile != null) {
            runDecodeStep("FFmpeg fallback (thumb)") {
                FFmpegThumbnailHelper.extractVideoFrame(readableFile.absolutePath, 0, maxDim, maxDim)
            }?.let { return it }
        }

        return null
    }

    /**
     * Reads accurate sensor dimensions `(width, height)` without decoding full pixels.
     * Priority: LibRaw header probe → AndroidX ExifInterface → RawTiffParser → BitmapFactory bounds.
     */
    fun readDimensions(context: Context?, file: File?, uri: Uri? = null): Pair<Int, Int>? {
        val readableFile = file?.takeIf { it.exists() && it.canRead() }

        // 1. Native LibRaw header probe (exact sensor/output dimensions, no pixel unpack)
        if (readableFile != null) {
            DngNativeDecoder.getDimensions(path = readableFile.absolutePath)?.let { return it }
        } else if (context != null && uri != null) {
            runDecodeStep("LibRaw getDimensions (uri)") {
                context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                    DngNativeDecoder.getDimensions(fd = pfd.fd)
                }
            }?.let { return it }
        }

        // 2. AndroidX ExifInterface
        runDecodeStep("ExifInterface dimensions") {
            val exif = when {
                readableFile != null -> ExifInterface(readableFile.absolutePath)
                context != null && uri != null -> context.contentResolver.openInputStream(uri)?.use { ExifInterface(it) }
                else -> null
            }
            if (exif != null) {
                val w = exif.getAttributeInt(ExifInterface.TAG_IMAGE_WIDTH, 0)
                    .takeIf { it > 0 } ?: exif.getAttributeInt(ExifInterface.TAG_PIXEL_X_DIMENSION, 0)
                val h = exif.getAttributeInt(ExifInterface.TAG_IMAGE_LENGTH, 0)
                    .takeIf { it > 0 } ?: exif.getAttributeInt(ExifInterface.TAG_PIXEL_Y_DIMENSION, 0)
                if (w > 0 && h > 0) w to h else null
            } else null
        }?.let { return it }

        // 3. Pure-Kotlin TIFF SubIFD dimension probe
        if (readableFile != null) {
            runDecodeStep("RawTiffParser dimensions (file)") {
                RandomAccessFile(readableFile, "r").use { raf ->
                    RawTiffParser.readTiffDimensions(fromRandomAccessFile(raf))
                }
            }?.let { return it }
        } else if (context != null && uri != null) {
            runDecodeStep("RawTiffParser dimensions (uri)") {
                context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                    if (pfd.statSize > 0L) {
                        RawTiffParser.readTiffDimensions(fromParcelFileDescriptor(pfd))
                    } else null
                }
            }?.let { return it }
        }

        // 4. BitmapFactory bounds fallback
        return runDecodeStep("BitmapFactory bounds") {
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            if (readableFile != null) {
                BitmapFactory.decodeFile(readableFile.absolutePath, opts)
            } else if (context != null && uri != null) {
                context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
            }
            if (opts.outWidth > 0 && opts.outHeight > 0) opts.outWidth to opts.outHeight else null
        }
    }

    private fun decodeWithPlatform(context: Context, file: File?, uri: Uri?, maxDim: Int): Bitmap? {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val source = when {
                    file != null -> ImageDecoder.createSource(file)
                    uri != null -> ImageDecoder.createSource(context.contentResolver, uri)
                    else -> return null
                }
                ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    val w = info.size.width
                    val h = info.size.height
                    if (maxDim > 0 && (w > maxDim || h > maxDim)) {
                        val scale = maxOf(w.toFloat() / maxDim, h.toFloat() / maxDim)
                        decoder.setTargetSize(
                            (w / scale).toInt().coerceAtLeast(1),
                            (h / scale).toInt().coerceAtLeast(1)
                        )
                    }
                }
            } else {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                when {
                    file != null -> BitmapFactory.decodeFile(file.absolutePath, bounds)
                    uri != null -> context.contentResolver.openInputStream(uri)?.use {
                        BitmapFactory.decodeStream(it, null, bounds)
                    }
                    else -> return null
                }
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
                val opts = BitmapFactory.Options().apply {
                    inSampleSize = computeInSampleSize(bounds.outWidth, bounds.outHeight, maxDim)
                }
                val bmp = when {
                    file != null -> BitmapFactory.decodeFile(file.absolutePath, opts)
                    uri != null -> context.contentResolver.openInputStream(uri)?.use {
                        BitmapFactory.decodeStream(it, null, opts)
                    }
                    else -> null
                } ?: return null
                scaleDownIfNeeded(bmp, maxDim)
            }
        } catch (t: Throwable) {
            GoRoLog.d(TAG, "Platform decode failed: ${t.message}")
            null
        }
    }

    private fun extractExifThumbnail(context: Context?, file: File?, uri: Uri?, maxDim: Int): Bitmap? {
        return try {
            val exif = when {
                file != null && file.exists() && file.canRead() -> ExifInterface(file.absolutePath)
                context != null && uri != null -> context.contentResolver.openInputStream(uri)?.use { ExifInterface(it) }
                else -> null
            } ?: return null

            val orientation = exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
            val rawBmp = exif.thumbnailBytes?.let { decodeSampledByteArray(it, maxDim) }
                ?: exif.thumbnailBitmap
                ?: return null
            val scaled = scaleDownIfNeeded(rawBmp, maxDim)
            applyExifOrientation(scaled, orientation)
        } catch (_: Throwable) {
            null
        }
    }

    private fun readSliceBytes(seekable: RawTiffParser.SeekableSource, offset: Long, length: Int): ByteArray? {
        if (length <= 0) return null
        val out = ByteArray(length)
        var total = 0
        while (total < length) {
            val n = if (total == 0) {
                seekable.readAt(offset, out, length)
            } else {
                val tmp = ByteArray(length - total)
                val r = seekable.readAt(offset + total, tmp, tmp.size)
                if (r > 0) System.arraycopy(tmp, 0, out, total, r)
                r
            }
            if (n <= 0) return null
            total += n
        }
        return out
    }

    private fun decodeSampledByteArray(bytes: ByteArray, maxDim: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val opts = BitmapFactory.Options().apply {
            inSampleSize = computeInSampleSize(bounds.outWidth, bounds.outHeight, maxDim)
        }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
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

    private fun scaleDownIfNeeded(bmp: Bitmap, maxDim: Int): Bitmap {
        if (maxDim <= 0 || (bmp.width <= maxDim && bmp.height <= maxDim)) return bmp
        val scale = maxOf(bmp.width.toFloat() / maxDim, bmp.height.toFloat() / maxDim)
        val w = (bmp.width / scale).toInt().coerceAtLeast(1)
        val h = (bmp.height / scale).toInt().coerceAtLeast(1)
        val scaled = Bitmap.createScaledBitmap(bmp, w, h, true)
        if (scaled !== bmp) bmp.recycle()
        return scaled
    }

    fun applyExifOrientation(bmp: Bitmap, orientation: Int): Bitmap {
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
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.setRotate(-90f)
            else -> return bmp
        }
        return try {
            val rotated = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, matrix, true)
            if (rotated !== bmp) bmp.recycle()
            rotated
        } catch (_: Throwable) {
            bmp
        }
    }
}
