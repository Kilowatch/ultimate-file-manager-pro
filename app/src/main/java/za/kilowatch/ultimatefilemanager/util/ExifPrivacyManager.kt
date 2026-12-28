package za.kilowatch.ultimatefilemanager.util

import android.content.Context
import androidx.exifinterface.media.ExifInterface
import za.kilowatch.ultimatefilemanager.storage.SafFile
import za.kilowatch.ultimatefilemanager.storage.SafTreeManager
import za.kilowatch.ultimatefilemanager.tools.common.ToolFileStagingHelper
import za.kilowatch.ultimatefilemanager.viewer.DngDecodeHelper
import java.io.File
import java.util.Locale

/**
 * Destination mode for batch EXIF metadata stripping.
 */
enum class ExifCleanDestinationMode {
    OVERWRITE_IN_PLACE,
    SAVE_COPY_SAME_DIR,
    SAVE_TO_CUSTOM_DIR
}

/**
 * Data holder representing parsed EXIF details for a photo.
 */
data class ExifMetadataDetails(
    val file: File,
    val hasGps: Boolean,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val altitude: Double? = null,
    val cameraMake: String? = null,
    val cameraModel: String? = null,
    val lensModel: String? = null,
    val focalLength: String? = null,
    val aperture: String? = null,
    val shutterSpeed: String? = null,
    val iso: String? = null,
    val flash: String? = null,
    val whiteBalance: String? = null,
    val dateTaken: String? = null,
    val dateDigitized: String? = null,
    val imageWidth: Int = 0,
    val imageHeight: Int = 0,
    val software: String? = null,
    val serialNumber: String? = null,
    val artist: String? = null,
    val copyright: String? = null,
    val userComment: String? = null,
    val orientation: Int = ExifInterface.ORIENTATION_NORMAL
) {
    val formattedCoordinates: String?
        get() = if (latitude != null && longitude != null) {
            String.format(Locale.US, "%.5f, %.5f", latitude, longitude)
        } else null

    val formattedDimensions: String
        get() = if (imageWidth > 0 && imageHeight > 0) {
            val mp = (imageWidth * imageHeight) / 1_000_000.0
            "${imageWidth} × ${imageHeight} (${String.format(Locale.US, "%.1f", mp)} MP)"
        } else {
            "—"
        }
}

/**
 * Configuration options for selective EXIF stripping.
 */
data class ExifPrivacyOptions(
    val stripGps: Boolean = true,
    val stripDevice: Boolean = true,
    val stripAuthor: Boolean = true,
    val stripDates: Boolean = false,
    val stripCameraSettings: Boolean = false
)

/**
 * Manager class for reading, inspecting, and scrubbing EXIF metadata.
 */
object ExifPrivacyManager {

    private val WRITABLE_EXIF_EXTENSIONS = setOf("jpg", "jpeg", "png", "webp")

    /**
     * Returns true iff AndroidX [ExifInterface.saveAttributes] supports writing EXIF in-place.
     * Adobe DNG, camera RAW, HEIC, AVIF, JXL, and BMP files are read-only for EXIF operations.
     */
    fun isWritableFormat(file: File): Boolean {
        return file.extension.lowercase() in WRITABLE_EXIF_EXTENSIONS
    }

    fun isRawFormat(file: File): Boolean {
        return DngDecodeHelper.isRawExtension(file.extension)
    }

    private val GPS_ATTRIBUTES = arrayOf(
        ExifInterface.TAG_GPS_LATITUDE,
        ExifInterface.TAG_GPS_LATITUDE_REF,
        ExifInterface.TAG_GPS_LONGITUDE,
        ExifInterface.TAG_GPS_LONGITUDE_REF,
        ExifInterface.TAG_GPS_ALTITUDE,
        ExifInterface.TAG_GPS_ALTITUDE_REF,
        ExifInterface.TAG_GPS_TIMESTAMP,
        ExifInterface.TAG_GPS_DATESTAMP,
        ExifInterface.TAG_GPS_PROCESSING_METHOD,
        ExifInterface.TAG_GPS_AREA_INFORMATION,
        ExifInterface.TAG_GPS_DEST_LATITUDE,
        ExifInterface.TAG_GPS_DEST_LATITUDE_REF,
        ExifInterface.TAG_GPS_DEST_LONGITUDE,
        ExifInterface.TAG_GPS_DEST_LONGITUDE_REF,
        ExifInterface.TAG_GPS_DEST_BEARING,
        ExifInterface.TAG_GPS_DEST_BEARING_REF,
        ExifInterface.TAG_GPS_DEST_DISTANCE,
        ExifInterface.TAG_GPS_DEST_DISTANCE_REF,
        ExifInterface.TAG_GPS_SATELLITES,
        ExifInterface.TAG_GPS_STATUS,
        ExifInterface.TAG_GPS_MEASURE_MODE,
        ExifInterface.TAG_GPS_DOP,
        ExifInterface.TAG_GPS_DIFFERENTIAL,
        ExifInterface.TAG_GPS_H_POSITIONING_ERROR,
        ExifInterface.TAG_GPS_SPEED,
        ExifInterface.TAG_GPS_SPEED_REF,
        ExifInterface.TAG_GPS_TRACK,
        ExifInterface.TAG_GPS_TRACK_REF,
        ExifInterface.TAG_GPS_IMG_DIRECTION,
        ExifInterface.TAG_GPS_IMG_DIRECTION_REF,
        ExifInterface.TAG_GPS_MAP_DATUM,
        ExifInterface.TAG_GPS_VERSION_ID
    )

    private val DEVICE_ATTRIBUTES = arrayOf(
        ExifInterface.TAG_MAKE,
        ExifInterface.TAG_MODEL,
        ExifInterface.TAG_SOFTWARE,
        ExifInterface.TAG_BODY_SERIAL_NUMBER,
        ExifInterface.TAG_CAMERA_OWNER_NAME,
        ExifInterface.TAG_LENS_MAKE,
        ExifInterface.TAG_LENS_MODEL,
        ExifInterface.TAG_LENS_SERIAL_NUMBER,
        ExifInterface.TAG_LENS_SPECIFICATION,
        ExifInterface.TAG_DEVICE_SETTING_DESCRIPTION
    )

    private val AUTHOR_ATTRIBUTES = arrayOf(
        ExifInterface.TAG_ARTIST,
        ExifInterface.TAG_COPYRIGHT,
        ExifInterface.TAG_USER_COMMENT,
        ExifInterface.TAG_IMAGE_DESCRIPTION,
        "XPTitle",
        "XPComment",
        "XPAuthor",
        "XPKeywords",
        "XPSubject"
    )

    private val DATE_ATTRIBUTES = arrayOf(
        ExifInterface.TAG_DATETIME,
        ExifInterface.TAG_DATETIME_ORIGINAL,
        ExifInterface.TAG_DATETIME_DIGITIZED,
        ExifInterface.TAG_OFFSET_TIME,
        ExifInterface.TAG_OFFSET_TIME_ORIGINAL,
        ExifInterface.TAG_OFFSET_TIME_DIGITIZED,
        ExifInterface.TAG_SUBSEC_TIME,
        ExifInterface.TAG_SUBSEC_TIME_ORIGINAL,
        ExifInterface.TAG_SUBSEC_TIME_DIGITIZED
    )

    private val CAMERA_SETTINGS_ATTRIBUTES = arrayOf(
        ExifInterface.TAG_F_NUMBER,
        ExifInterface.TAG_EXPOSURE_TIME,
        ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY,
        ExifInterface.TAG_FOCAL_LENGTH,
        ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM,
        ExifInterface.TAG_FLASH,
        ExifInterface.TAG_WHITE_BALANCE,
        ExifInterface.TAG_METERING_MODE,
        ExifInterface.TAG_EXPOSURE_PROGRAM,
        ExifInterface.TAG_EXPOSURE_MODE,
        ExifInterface.TAG_SCENE_CAPTURE_TYPE,
        ExifInterface.TAG_LIGHT_SOURCE
    )

    private val XMP_GPS_ELEMENT_REGEX = Regex(
        """<(?:[a-zA-Z0-9_]+:)?(?:GPS[a-zA-Z0-9_]*|Location[a-zA-Z0-9_]*|City|State|Country|CountryCode|Sublocation)\b[^>]*>.*?</(?:[a-zA-Z0-9_]+:)?(?:GPS[a-zA-Z0-9_]*|Location[a-zA-Z0-9_]*|City|State|Country|CountryCode|Sublocation)>""",
        setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)
    )

    private val XMP_GPS_ATTR_REGEX = Regex(
        """\s+(?:[a-zA-Z0-9_]+:)?(?:GPS[a-zA-Z0-9_]*|Location[a-zA-Z0-9_]*|City|State|Country|CountryCode|Sublocation)\s*=\s*"[^"]*"""",
        RegexOption.IGNORE_CASE
    )

    /**
     * Scrubs GPS/location elements and attributes from XMP metadata without discarding unrelated XMP tags.
     */
    private fun scrubGpsFromXmp(exif: ExifInterface) {
        val rawXmp = exif.getAttribute(ExifInterface.TAG_XMP) ?: return
        val cleaned = rawXmp
            .replace(XMP_GPS_ELEMENT_REGEX, "")
            .replace(XMP_GPS_ATTR_REGEX, "")
        if (cleaned != rawXmp) {
            exif.setAttribute(ExifInterface.TAG_XMP, cleaned.ifBlank { null })
        }
    }

    /**
     * Read complete EXIF metadata details from a photo file.
     */
    fun readFullDetails(context: Context? = null, file: File): ExifMetadataDetails {
        return try {
            val isSaf = context != null && (file is SafFile || SafTreeManager.isSaf(context, file.absolutePath))

            val exif = if (isSaf && context != null) {
                SafTreeManager.openInputStream(context, file.absolutePath)?.use { inStream ->
                    ExifInterface(inStream)
                } ?: ExifInterface(file.absolutePath)
            } else {
                ExifInterface(file.absolutePath)
            }

            val latLong = exif.latLong
            val hasGps = latLong != null
            val lat = latLong?.get(0)
            val lng = latLong?.get(1)
            val alt = exif.getAltitude(0.0).takeIf { hasGps && it != 0.0 }

            val make = exif.getAttribute(ExifInterface.TAG_MAKE)?.trim()
            val model = exif.getAttribute(ExifInterface.TAG_MODEL)?.trim()
            val lens = exif.getAttribute(ExifInterface.TAG_LENS_MODEL)?.trim()

            val focal = exif.getAttributeDouble(ExifInterface.TAG_FOCAL_LENGTH, 0.0).takeIf { it > 0 }?.let { "${it}mm" }
            val fNum = exif.getAttributeDouble(ExifInterface.TAG_F_NUMBER, 0.0).takeIf { it > 0 }?.let { "f/$it" }
            val expTime = exif.getAttributeDouble(ExifInterface.TAG_EXPOSURE_TIME, 0.0).takeIf { it > 0 }?.let { formatShutter(it) }
            val iso = exif.getAttribute(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY)

            val flash = formatFlash(exif.getAttributeInt(ExifInterface.TAG_FLASH, -1))
            val wb = formatWhiteBalance(exif.getAttributeInt(ExifInterface.TAG_WHITE_BALANCE, -1))

            val dateTaken = exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)
                ?: exif.getAttribute(ExifInterface.TAG_DATETIME)
            val dateDigitized = exif.getAttribute(ExifInterface.TAG_DATETIME_DIGITIZED)

            var width = exif.getAttributeInt(ExifInterface.TAG_IMAGE_WIDTH, 0)
            var height = exif.getAttributeInt(ExifInterface.TAG_IMAGE_LENGTH, 0)
            val orientation = exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)

            if (width == 0 || height == 0) {
                val opts = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                if (isSaf && context != null) {
                    SafTreeManager.openInputStream(context, file.absolutePath)?.use { inStream ->
                        android.graphics.BitmapFactory.decodeStream(inStream, null, opts)
                    }
                } else {
                    android.graphics.BitmapFactory.decodeFile(file.absolutePath, opts)
                }
                width = opts.outWidth
                height = opts.outHeight
            }

            val software = exif.getAttribute(ExifInterface.TAG_SOFTWARE)?.trim()
            val serial = exif.getAttribute(ExifInterface.TAG_BODY_SERIAL_NUMBER)?.trim()
            val artist = exif.getAttribute(ExifInterface.TAG_ARTIST)?.trim()
            val copyright = exif.getAttribute(ExifInterface.TAG_COPYRIGHT)?.trim()
            val comment = exif.getAttribute(ExifInterface.TAG_USER_COMMENT)?.trim()

            ExifMetadataDetails(
                file = file,
                hasGps = hasGps,
                latitude = lat,
                longitude = lng,
                altitude = alt,
                cameraMake = make,
                cameraModel = model,
                lensModel = lens,
                focalLength = focal,
                aperture = fNum,
                shutterSpeed = expTime,
                iso = iso,
                flash = flash,
                whiteBalance = wb,
                dateTaken = dateTaken,
                dateDigitized = dateDigitized,
                imageWidth = width,
                imageHeight = height,
                software = software,
                serialNumber = serial,
                artist = artist,
                copyright = copyright,
                userComment = comment,
                orientation = orientation
            )
        } catch (e: Exception) {
            ExifMetadataDetails(file = file, hasGps = false)
        }
    }

    /**
     * Remove GPS geotags only from a single file in-place (including GPS entries in XMP).
     */
    fun removeGpsOnly(context: Context? = null, file: File): Boolean {
        if (!isWritableFormat(file)) return false
        val isSaf = context != null && (file is SafFile || SafTreeManager.isSaf(context, file.absolutePath))

        if (isSaf && context != null) {
            var tempFile: File? = null
            return try {
                tempFile = File(context.cacheDir, "exif_gps_${System.currentTimeMillis()}_${file.name}")
                SafTreeManager.openInputStream(context, file.absolutePath)?.use { input ->
                    tempFile.outputStream().use { output -> input.copyTo(output) }
                } ?: return false

                val exif = ExifInterface(tempFile.absolutePath)
                for (attr in GPS_ATTRIBUTES) {
                    exif.setAttribute(attr, null)
                }
                scrubGpsFromXmp(exif)
                exif.saveAttributes()

                val outStream = SafTreeManager.openOutputStream(context, file.absolutePath)
                    ?: return false
                outStream.use { out ->
                    tempFile.inputStream().use { inp -> inp.copyTo(out) }
                }
                true
            } catch (_: Exception) {
                false
            } finally {
                tempFile?.delete()
            }
        }

        return try {
            val exif = ExifInterface(file.absolutePath)
            for (attr in GPS_ATTRIBUTES) {
                exif.setAttribute(attr, null)
            }
            scrubGpsFromXmp(exif)
            exif.saveAttributes()
            if (context != null) {
                ToolFileStagingHelper.notifyMediaScanner(context, listOf(file))
            }
            true
        } catch (e: Exception) {
            false
        }
    }

    private fun applyStripOptions(exif: ExifInterface, options: ExifPrivacyOptions) {
        val currentOrientation = exif.getAttribute(ExifInterface.TAG_ORIENTATION)

        if (options.stripGps) {
            for (attr in GPS_ATTRIBUTES) exif.setAttribute(attr, null)
        }
        if (options.stripDevice) {
            for (attr in DEVICE_ATTRIBUTES) exif.setAttribute(attr, null)
        }
        if (options.stripAuthor) {
            for (attr in AUTHOR_ATTRIBUTES) exif.setAttribute(attr, null)
        }
        if (options.stripDates) {
            for (attr in DATE_ATTRIBUTES) exif.setAttribute(attr, null)
        }
        if (options.stripCameraSettings) {
            for (attr in CAMERA_SETTINGS_ATTRIBUTES) exif.setAttribute(attr, null)
        }

        // Handle XMP privacy: full wipe clears TAG_XMP completely; GPS-only scrubs GPS/location XML elements
        if (options.stripGps && options.stripDevice && options.stripAuthor) {
            exif.setAttribute(ExifInterface.TAG_XMP, null)
        } else if (options.stripGps) {
            scrubGpsFromXmp(exif)
        }

        // Always preserve display orientation tag so the photo does not rotate
        if (currentOrientation != null) {
            exif.setAttribute(ExifInterface.TAG_ORIENTATION, currentOrientation)
        }
    }

    /**
     * Strip metadata from source file according to privacy options.
     * Can write in-place if destination equals source, or create a cleaned copy.
     */
    fun stripMetadata(context: Context? = null, sourceFile: File, destinationFile: File, options: ExifPrivacyOptions): Boolean {
        if (!isWritableFormat(sourceFile)) return false
        val isSrcSaf = context != null && (sourceFile is SafFile || SafTreeManager.isSaf(context, sourceFile.absolutePath))
        val isDestSaf = context != null && (destinationFile is SafFile || SafTreeManager.isSaf(context, destinationFile.absolutePath))

        if ((isSrcSaf || isDestSaf) && context != null) {
            var tempFile: File? = null
            return try {
                tempFile = File(context.cacheDir, "exif_strip_${System.currentTimeMillis()}_${sourceFile.name}")
                if (isSrcSaf) {
                    SafTreeManager.openInputStream(context, sourceFile.absolutePath)?.use { input ->
                        tempFile.outputStream().use { output -> input.copyTo(output) }
                    } ?: return false
                } else {
                    sourceFile.copyTo(tempFile, overwrite = true)
                }

                val exif = ExifInterface(tempFile.absolutePath)
                applyStripOptions(exif, options)
                exif.saveAttributes()

                if (isDestSaf) {
                    if (SafTreeManager.exists(context, destinationFile.absolutePath)) {
                        if (sourceFile.absolutePath != destinationFile.absolutePath) {
                            SafTreeManager.delete(context, destinationFile.absolutePath)
                            SafTreeManager.createFile(context, destinationFile.parent ?: "", destinationFile.name)
                        }
                    } else {
                        SafTreeManager.createFile(context, destinationFile.parent ?: "", destinationFile.name)
                    }
                    val outStream = SafTreeManager.openOutputStream(context, destinationFile.absolutePath)
                        ?: return false
                    outStream.use { out ->
                        tempFile.inputStream().use { inp -> inp.copyTo(out) }
                    }
                } else {
                    tempFile.copyTo(destinationFile, overwrite = true)
                    ToolFileStagingHelper.notifyMediaScanner(context, listOf(destinationFile))
                }
                true
            } catch (_: Exception) {
                false
            } finally {
                tempFile?.delete()
            }
        }

        return try {
            val target = if (sourceFile.absolutePath == destinationFile.absolutePath) {
                sourceFile
            } else {
                sourceFile.copyTo(destinationFile, overwrite = true)
            }

            val exif = ExifInterface(target.absolutePath)
            applyStripOptions(exif, options)
            exif.saveAttributes()
            if (context != null) {
                ToolFileStagingHelper.notifyMediaScanner(context, listOf(target))
            }
            true
        } catch (e: Exception) {
            false
        }
    }

    /**
     * Batch clean a list of files with explicit [ExifCleanDestinationMode] and progress reporting.
     */
    fun batchStripMetadata(
        context: Context? = null,
        files: List<File>,
        options: ExifPrivacyOptions,
        outputDir: File?,
        mode: ExifCleanDestinationMode = if (outputDir != null) {
            ExifCleanDestinationMode.SAVE_TO_CUSTOM_DIR
        } else {
            ExifCleanDestinationMode.OVERWRITE_IN_PLACE
        },
        onProgress: (Int, Int) -> Unit
    ): Pair<Int, List<String>> {
        var successCount = 0
        val errors = mutableListOf<String>()

        if (mode == ExifCleanDestinationMode.SAVE_TO_CUSTOM_DIR && outputDir == null) {
            return Pair(0, listOf("No destination folder selected"))
        }

        files.forEachIndexed { index, file ->
            onProgress(index + 1, files.size)
            if (!isWritableFormat(file)) {
                return@forEachIndexed
            }
            try {
                val destFile: File = when (mode) {
                    ExifCleanDestinationMode.OVERWRITE_IN_PLACE -> file
                    ExifCleanDestinationMode.SAVE_COPY_SAME_DIR -> {
                        val ext = file.extension
                        val desiredName = if (ext.isNotEmpty()) {
                            "${file.nameWithoutExtension}_cleaned.$ext"
                        } else {
                            "${file.nameWithoutExtension}_cleaned"
                        }
                        val isSrcSaf = context != null && (file is SafFile || SafTreeManager.isSaf(context, file.absolutePath))
                        if (isSrcSaf && context != null) {
                            val parentPath = file.parent ?: file.absolutePath.substringBeforeLast('/')
                            var candidateName = desiredName
                            var counter = 1
                            while (SafTreeManager.exists(context, SafTreeManager.getSafChildPath(parentPath, candidateName))) {
                                candidateName = if (ext.isNotEmpty()) {
                                    "${file.nameWithoutExtension}_cleaned_$counter.$ext"
                                } else {
                                    "${file.nameWithoutExtension}_cleaned_$counter"
                                }
                                counter++
                            }
                            SafFile(SafTreeManager.getSafChildPath(parentPath, candidateName))
                        } else {
                            val parentDir = file.parentFile
                                ?: (if (context != null) ToolFileStagingHelper.fallbackLocalDirectory(context) else File("."))
                            ToolFileStagingHelper.uniqueFile(parentDir, desiredName)
                        }
                    }
                    ExifCleanDestinationMode.SAVE_TO_CUSTOM_DIR -> {
                        val targetDir = outputDir!!
                        val isDestSaf = context != null && (targetDir is SafFile || SafTreeManager.isSaf(context, targetDir.absolutePath))
                        if (isDestSaf && context != null) {
                            val ext = file.extension
                            var candidateName = file.name
                            var counter = 1
                            while (SafTreeManager.exists(context, SafTreeManager.getSafChildPath(targetDir.absolutePath, candidateName))) {
                                candidateName = if (ext.isNotEmpty()) {
                                    "${file.nameWithoutExtension}_$counter.$ext"
                                } else {
                                    "${file.nameWithoutExtension}_$counter"
                                }
                                counter++
                            }
                            SafFile(SafTreeManager.getSafChildPath(targetDir.absolutePath, candidateName))
                        } else {
                            ToolFileStagingHelper.uniqueFile(targetDir, file.name)
                        }
                    }
                }

                if (stripMetadata(context, file, destFile, options)) {
                    successCount++
                } else {
                    errors.add(file.name)
                }
            } catch (e: Exception) {
                errors.add("${file.name}: ${e.message}")
            }
        }

        return Pair(successCount, errors)
    }

    private fun formatShutter(seconds: Double): String {
        return if (seconds >= 1.0) {
            String.format(Locale.US, "%.1fs", seconds)
        } else if (seconds > 0) {
            val fraction = (1.0 / seconds).toInt()
            "1/${fraction}s"
        } else {
            "—"
        }
    }

    private fun formatFlash(flashCode: Int): String? {
        if (flashCode < 0) return null
        return if ((flashCode and 1) != 0) "Fired" else "Off"
    }

    private fun formatWhiteBalance(wbCode: Int): String? {
        return when (wbCode) {
            ExifInterface.WHITE_BALANCE_AUTO.toInt() -> "Auto"
            ExifInterface.WHITE_BALANCE_MANUAL.toInt() -> "Manual"
            else -> null
        }
    }
}
