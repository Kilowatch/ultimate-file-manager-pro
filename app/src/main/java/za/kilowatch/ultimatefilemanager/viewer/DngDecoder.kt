package za.kilowatch.ultimatefilemanager.viewer

import android.content.Context
import android.net.Uri
import coil3.ImageLoader
import coil3.asImage
import coil3.decode.ContentMetadata
import coil3.decode.DecodeResult
import coil3.decode.Decoder
import coil3.fetch.SourceFetchResult
import coil3.request.Options
import coil3.size.pxOrElse
import okio.BufferedSource
import za.kilowatch.ultimatefilemanager.util.GoRoLog

/**
 * Zero-heap-copy Coil 3 [Decoder] for Adobe DNG (`.dng`) and all canonical camera RAW formats.
 *
 * - For `content://` (SAF / USB-OTG / external) URIs, decodes directly via [ContentMetadata.uri]
 *   and `ParcelFileDescriptor` without copying 50 MB files into Coil's disk cache.
 * - For local files, decodes directly from `fileOrNull()` (or `file()` fallback for other sources).
 */
class DngDecoder(
    private val context: Context,
    private val sourceResult: SourceFetchResult,
    private val options: Options,
) : Decoder {

    override suspend fun decode(): DecodeResult? {
        val reqW = options.size.width.pxOrElse { MAX_VIEWER_DIM }
        val reqH = options.size.height.pxOrElse { MAX_VIEWER_DIM }
        val targetMax = maxOf(reqW, reqH).coerceIn(128, MAX_VIEWER_DIM)

        // Zero-copy fast path for content:// URIs (SAF / USB-OTG / external "Open With")
        val contentMeta = sourceResult.source.metadata as? ContentMetadata
        val contentUri = contentMeta?.uri?.toString()?.let { Uri.parse(it) }
        val bmp = if (contentUri != null) {
            if (targetMax <= THUMB_THRESHOLD) {
                DngDecodeHelper.decodeForThumbnail(context, null, contentUri, targetMax)
            } else {
                DngDecodeHelper.decodeForViewer(context, null, contentUri, targetMax)
            }
        } else {
            val diskFile = try {
                sourceResult.source.fileOrNull()?.toFile() ?: sourceResult.source.file().toFile()
            } catch (t: Throwable) {
                GoRoLog.e("DngDecoder", "Failed to resolve disk file for RAW source", t)
                return null
            }
            if (!diskFile.exists() || diskFile.length() <= 0L) return null
            if (targetMax <= THUMB_THRESHOLD) {
                DngDecodeHelper.decodeForThumbnail(context, diskFile, null, targetMax)
            } else {
                DngDecodeHelper.decodeForViewer(context, diskFile, null, targetMax)
            }
        } ?: return null

        return DecodeResult(
            image = bmp.asImage(),
            isSampled = targetMax < MAX_VIEWER_DIM
        )
    }

    companion object {
        private const val MAX_VIEWER_DIM = 2048
        private const val THUMB_THRESHOLD = 512

        private val RAW_MIME_PREFIXES = setOf(
            "image/x-adobe-dng",
            "image/dng",
            "image/x-raw",
            "image/x-canon-cr2",
            "image/x-canon-cr3",
            "image/x-nikon-nef",
            "image/x-nikon-nrw",
            "image/x-sony-arw",
            "image/x-olympus-orf",
            "image/x-panasonic-rw2",
            "image/x-fuji-raf",
            "image/x-pentax-pef",
            "image/x-samsung-srw"
        )
    }

    class Factory : Decoder.Factory {
        override fun create(
            result: SourceFetchResult,
            options: Options,
            imageLoader: ImageLoader,
        ): Decoder? {
            val mime = result.mimeType?.lowercase()
            if (mime != null && mime in RAW_MIME_PREFIXES) {
                return DngDecoder(options.context, result, options)
            }

            // Check disk file extension if available without forcing a full copy
            val ext = result.source.fileOrNull()?.name?.substringAfterLast('.', "")?.lowercase()
            if (!ext.isNullOrEmpty() && ext in FileViewerRouter.RAW_EXTENSIONS) {
                return DngDecoder(options.context, result, options)
            }

            // Header peek: matches Adobe DNG (TIFF + Tag 0xC612 DNGVersion), rejecting plain TIFF
            if (isDngStream(result.source.source())) {
                return DngDecoder(options.context, result, options)
            }

            return null
        }

        private fun isDngStream(source: BufferedSource): Boolean {
            return try {
                val peek = source.peek()
                val header = ByteArray(8192)
                var total = 0
                while (total < header.size) {
                    val n = peek.read(header, total, header.size - total)
                    if (n <= 0) break
                    total += n
                }
                if (total < 16) return false
                val bytes = if (total == header.size) header else header.copyOf(total)
                RawTiffParser.isDngHeader(bytes)
            } catch (_: Throwable) {
                false
            }
        }
    }
}
