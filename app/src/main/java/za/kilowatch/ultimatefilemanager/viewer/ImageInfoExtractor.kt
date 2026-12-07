package za.kilowatch.ultimatefilemanager.viewer

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import androidx.exifinterface.media.ExifInterface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import za.kilowatch.ultimatefilemanager.storage.SafFile
import za.kilowatch.ultimatefilemanager.storage.SafTreeManager
import java.io.File
import java.text.DateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Pure-Kotlin EXIF & metadata formatting helpers (plain JUnit 4 testable, no `android.util.Log`).
 */
object ImageInfoFormatter {

    /**
     * Returns `(width, height)` swapped when EXIF orientation represents a 90° or 270° rotation
     * (EXIF orientation tags 5, 6, 7, 8).
     */
    fun applyExifOrientationToDimensions(width: Int, height: Int, exifOrientation: Int): Pair<Int, Int> {
        if (width <= 0 || height <= 0) return width to height
        return when (exifOrientation) {
            5, 6, 7, 8 -> height to width
            else -> width to height
        }
    }

    /** Formats aperture F-number (e.g. `"1.8"` or `"18/10"`) as `"f/1.8"`. */
    fun formatAperture(raw: String?): String? {
        val value = parseDoubleOrRational(raw) ?: return null
        if (value <= 0.0) return null
        return if (value % 1.0 == 0.0) {
            String.format(Locale.US, "f/%.0f", value)
        } else {
            String.format(Locale.US, "f/%.1f", value)
        }
    }

    /**
     * Converts EXIF `TAG_APERTURE_VALUE` (APEX `Av`, where `N = 2^(Av / 2)`) into an f-number
     * string (e.g. `Av = 8.0` → `"f/16"`).
     */
    fun formatApertureFromApex(rawApex: String?): String? {
        val apex = parseDoubleOrRational(rawApex) ?: return null
        if (apex < 0.0) return null
        val fNumber = 2.0.pow(apex / 2.0)
        if (fNumber <= 0.0 || fNumber.isNaN() || fNumber.isInfinite()) return null
        return if (abs(fNumber - fNumber.roundToInt()) < 0.05) {
            String.format(Locale.US, "f/%d", fNumber.roundToInt())
        } else {
            String.format(Locale.US, "f/%.1f", fNumber)
        }
    }

    /** Formats exposure time in seconds (e.g. `"0.008"` → `"1/125 s"`, `"2.0"` → `"2 s"`). */
    fun formatShutterSpeed(raw: String?): String? {
        val seconds = parseDoubleOrRational(raw) ?: return null
        if (seconds <= 0.0) return null
        return if (seconds < 1.0) {
            val denom = (1.0 / seconds).roundToInt().coerceAtLeast(1)
            "1/$denom s"
        } else if (abs(seconds - seconds.roundToInt()) < 0.05) {
            "${seconds.roundToInt()} s"
        } else {
            String.format(Locale.US, "%.1f s", seconds)
        }
    }

    /** Formats ISO value (e.g. `"400"` → `"ISO 400"`). */
    fun formatIso(raw: String?): String? {
        val clean = raw?.trim()?.takeIf { it.isNotEmpty() && it != "0" } ?: return null
        return if (clean.startsWith("ISO", ignoreCase = true)) clean else "ISO $clean"
    }

    /** Formats focal length (e.g. `"24/1"` or `"4.25"` → `"24 mm"` or `"4.3 mm"`). */
    fun formatFocalLength(raw: String?): String? {
        val mm = parseDoubleOrRational(raw) ?: return null
        if (mm <= 0.0) return null
        return if (abs(mm - mm.roundToInt()) < 0.05) {
            "${mm.roundToInt()} mm"
        } else {
            String.format(Locale.US, "%.1f mm", mm)
        }
    }

    /** Formats GPS lat/lon pair as `"37.77490, -122.41940"`. */
    fun formatGps(lat: Double?, lon: Double?): String? {
        if (lat == null || lon == null) return null
        if (lat.isNaN() || lon.isNaN() || (lat == 0.0 && lon == 0.0)) return null
        return String.format(Locale.US, "%.5f, %.5f", lat, lon)
    }

    /** Combines camera make and model without duplicating the brand prefix. */
    fun formatCameraMakeModel(make: String?, model: String?): String? {
        val m1 = make?.trim().orEmpty()
        val m2 = model?.trim().orEmpty()
        if (m1.isEmpty() && m2.isEmpty()) return null
        if (m1.isEmpty()) return m2
        if (m2.isEmpty()) return m1
        return if (m2.startsWith(m1, ignoreCase = true)) m2 else "$m1 $m2"
    }

    fun formatFileSize(bytes: Long?): String? {
        if (bytes == null || bytes < 0L) return null
        return when {
            bytes < 1024L -> "$bytes B"
            bytes < 1024L * 1024L -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
            bytes < 1024L * 1024L * 1024L -> String.format(Locale.US, "%.2f MB", bytes / (1024.0 * 1024.0))
            else -> String.format(Locale.US, "%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0))
        }
    }

    internal fun parseDoubleOrRational(raw: String?): Double? {
        val s = raw?.trim() ?: return null
        if (s.isEmpty()) return null
        val slash = s.indexOf('/')
        if (slash > 0 && slash < s.lastIndex) {
            val num = s.substring(0, slash).trim().toDoubleOrNull() ?: return null
            val den = s.substring(slash + 1).trim().toDoubleOrNull() ?: return null
            if (den == 0.0) return null
            return num / den
        }
        return s.toDoubleOrNull()
    }
}

data class ImageMetadataInfo(
    val fileName: String,
    val displayPath: String?,
    val resolution: String?,
    val fileSize: String?,
    val dateTaken: String?,
    val dateModified: String?,
    val cameraMakeModel: String?,
    val aperture: String?,
    val shutterSpeed: String?,
    val iso: String?,
    val focalLength: String?,
    val gpsDisplay: String?,
    val gpsLat: Double?,
    val gpsLon: Double?,
    val canOpenExifTools: Boolean
) {
    val hasAnyExif: Boolean
        get() = listOf(
            cameraMakeModel, aperture, shutterSpeed, iso, focalLength, gpsDisplay
        ).any { !it.isNullOrBlank() }
}

/**
 * Extracts file and EXIF metadata off the main thread for [ImageInfoDialog] (Feature 2).
 */
object ImageInfoExtractor {

    suspend fun extract(
        context: Context,
        file: File,
        contentUriOverride: Uri? = null,
        isNetwork: Boolean = false,
        displayPathOverride: String? = null,
        fallbackWidth: Int = 0,
        fallbackHeight: Int = 0
    ): ImageMetadataInfo = withContext(Dispatchers.IO) {
        val isSaf = !isNetwork && SafTreeManager.isSaf(context, file)
        val resolvedUri: Uri? = contentUriOverride ?: if (isSaf) {
            (file as? SafFile)?.documentUri
                ?: SafTreeManager.getDocumentUriForPath(context, file.absolutePath)
        } else null

        var exif: ExifInterface? = null
        try {
            exif = when {
                resolvedUri != null -> context.contentResolver.openInputStream(resolvedUri)?.use { ExifInterface(it) }
                isSaf -> SafTreeManager.openInputStream(context, file.absolutePath)?.use { ExifInterface(it) }
                file.exists() && file.canRead() -> ExifInterface(file.absolutePath)
                else -> null
            }
        } catch (_: Throwable) {
            exif = null
        }

        val orientation = exif?.getAttributeInt(
            ExifInterface.TAG_ORIENTATION,
            ExifInterface.ORIENTATION_NORMAL
        ) ?: ExifInterface.ORIENTATION_NORMAL

        // Determine dimensions accurately; only swap EXIF orientation for un-oriented sources
        var rawW = 0
        var rawH = 0
        var needsOrientationSwap = false

        if (DngDecodeHelper.isRawExtension(file.extension)) {
            val dims = try {
                DngDecodeHelper.readDimensions(context, if (resolvedUri == null) file else null, resolvedUri)
            } catch (_: Throwable) { null }
            if (dims != null) {
                rawW = dims.first
                rawH = dims.second
                needsOrientationSwap = false // LibRaw iwidth/iheight already oriented
            }
        }
        if (rawW <= 0 || rawH <= 0) {
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            try {
                when {
                    resolvedUri != null -> context.contentResolver.openInputStream(resolvedUri)?.use {
                        BitmapFactory.decodeStream(it, null, opts)
                    }
                    isSaf -> SafTreeManager.openInputStream(context, file.absolutePath)?.use {
                        BitmapFactory.decodeStream(it, null, opts)
                    }
                    file.exists() -> BitmapFactory.decodeFile(file.absolutePath, opts)
                }
            } catch (_: Throwable) { }
            if (opts.outWidth > 0 && opts.outHeight > 0) {
                rawW = opts.outWidth
                rawH = opts.outHeight
                needsOrientationSwap = true
            }
        }
        if ((rawW <= 0 || rawH <= 0) && exif != null) {
            val ew = exif.getAttributeInt(ExifInterface.TAG_IMAGE_WIDTH, 0)
            val eh = exif.getAttributeInt(ExifInterface.TAG_IMAGE_LENGTH, 0)
            if (ew > 0 && eh > 0) {
                rawW = ew
                rawH = eh
                needsOrientationSwap = true
            }
        }
        if (rawW <= 0 || rawH <= 0) {
            rawW = fallbackWidth
            rawH = fallbackHeight
            needsOrientationSwap = false // Viewer decoded drawable already oriented
        }

        val (finalW, finalH) = if (needsOrientationSwap) {
            ImageInfoFormatter.applyExifOrientationToDimensions(rawW, rawH, orientation)
        } else {
            rawW to rawH
        }
        val resolutionStr = if (finalW > 0 && finalH > 0) "$finalW \u00d7 $finalH" else null

        val sizeBytes: Long? = try {
            when {
                isSaf -> SafTreeManager.getFileSize(context, file.absolutePath).takeIf { it > 0L }
                contentUriOverride != null -> queryContentUriSize(context, contentUriOverride)
                file.exists() -> file.length().takeIf { it >= 0L }
                else -> null
            }
        } catch (_: Throwable) { null }

        val dateModifiedMs: Long? = try {
            val lm = file.lastModified()
            if (lm > 0L) lm else null
        } catch (_: Throwable) { null }

        val dateModifiedStr = dateModifiedMs?.let {
            DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(it))
        }

        val dateTakenRaw = exif?.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)
            ?: exif?.getAttribute(ExifInterface.TAG_DATETIME_DIGITIZED)
            ?: exif?.getAttribute(ExifInterface.TAG_DATETIME)

        val make = exif?.getAttribute(ExifInterface.TAG_MAKE)
        val model = exif?.getAttribute(ExifInterface.TAG_MODEL)
        val aperture = ImageInfoFormatter.formatAperture(exif?.getAttribute(ExifInterface.TAG_F_NUMBER))
            ?: ImageInfoFormatter.formatApertureFromApex(exif?.getAttribute(ExifInterface.TAG_APERTURE_VALUE))
        val shutter = ImageInfoFormatter.formatShutterSpeed(
            exif?.getAttribute(ExifInterface.TAG_EXPOSURE_TIME)
        )
        val iso = ImageInfoFormatter.formatIso(
            exif?.getAttribute(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY)
                ?: exif?.getAttribute(ExifInterface.TAG_ISO_SPEED)
        )
        val focal = ImageInfoFormatter.formatFocalLength(
            exif?.getAttribute(ExifInterface.TAG_FOCAL_LENGTH)
        )

        val latLong = try { exif?.latLong } catch (_: Throwable) { null }
        val gpsLat = latLong?.getOrNull(0)
        val gpsLon = latLong?.getOrNull(1)
        val gpsDisplay = ImageInfoFormatter.formatGps(gpsLat, gpsLon)

        val canOpenExifTools = !isNetwork &&
            (file.exists() || isSaf) &&
            file.extension.lowercase() in FileViewerRouter.IMAGE_EXTENSIONS

        ImageMetadataInfo(
            fileName = file.name.ifBlank { displayPathOverride?.substringAfterLast('/') ?: "image" },
            displayPath = displayPathOverride ?: file.absolutePath.takeIf { it.isNotBlank() },
            resolution = resolutionStr,
            fileSize = ImageInfoFormatter.formatFileSize(sizeBytes),
            dateTaken = dateTakenRaw?.trim()?.takeIf { it.isNotEmpty() },
            dateModified = dateModifiedStr,
            cameraMakeModel = ImageInfoFormatter.formatCameraMakeModel(make, model),
            aperture = aperture,
            shutterSpeed = shutter,
            iso = iso,
            focalLength = focal,
            gpsDisplay = gpsDisplay,
            gpsLat = gpsLat,
            gpsLon = gpsLon,
            canOpenExifTools = canOpenExifTools
        )
    }

    private fun queryContentUriSize(context: Context, uri: Uri): Long? {
        return try {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
                val idx = c.getColumnIndex(OpenableColumns.SIZE)
                if (idx >= 0 && c.moveToFirst() && !c.isNull(idx)) c.getLong(idx).takeIf { it >= 0L } else null
            }
        } catch (_: Throwable) {
            null
        }
    }
}
