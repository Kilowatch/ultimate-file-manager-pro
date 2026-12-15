package za.kilowatch.ultimatefilemanager.viewer

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.RectF
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.StatFs
import androidx.exifinterface.media.ExifInterface
import coil3.BitmapImage
import coil3.ImageLoader
import coil3.asDrawable
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.size.Size
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.storage.SafFile
import za.kilowatch.ultimatefilemanager.storage.SafTreeManager
import za.kilowatch.ultimatefilemanager.util.ExifPrivacyManager
import za.kilowatch.ultimatefilemanager.util.MediaScannerNotifier
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

enum class ImageSaveMode {
    SAVE_AS_COPY,
    REPLACE_ORIGINAL
}

/**
 * Pure-Kotlin save capability & non-conflicting copy filename logic (plain JUnit 4 testable;
 * zero `android.util.Log` or Android UI framework dependencies).
 */
object ImageSaveLogic {

    data class SaveCapability(
        val targetExtension: String,
        val isHeicSource: Boolean,
        val isHeicFallbackToJpg: Boolean,
        val isRawSource: Boolean,
        val isRemoteOrReadOnly: Boolean,
        val canReplaceOriginal: Boolean
    )

    fun evaluateSaveCapability(
        sourceExt: String,
        heicEncodingSupported: Boolean,
        isRemoteOrReadOnly: Boolean
    ): SaveCapability {
        val lower = sourceExt.lowercase()
        val isHeic = lower in HeicEncoderHelper.HEIC_EXTENSIONS
        val isRaw = DngDecodeHelper.isRawExtension(lower)
        val targetExt = if (lower.isEmpty()) "png" else DngDecodeHelper.writableOutputExtension(lower, heicEncodingSupported)
        val isHeicFallback = isHeic && !heicEncodingSupported

        val canReplace = !isRemoteOrReadOnly && !isRaw && !isHeicFallback
        return SaveCapability(
            targetExtension = targetExt,
            isHeicSource = isHeic,
            isHeicFallbackToJpg = isHeicFallback,
            isRawSource = isRaw,
            isRemoteOrReadOnly = isRemoteOrReadOnly,
            canReplaceOriginal = canReplace
        )
    }

    fun resolveNonConflictingCopyName(
        baseName: String,
        ext: String,
        exists: (candidateFileName: String) -> Boolean
    ): String {
        val cleanBase = baseName.ifBlank { "image" }
        val cleanExt = ext.lowercase().ifBlank { "jpg" }
        val first = "${cleanBase}_edited.$cleanExt"
        if (!exists(first)) return first
        var index = 2
        while (index < 10_000) {
            val candidate = "${cleanBase}_edited_${index}.$cleanExt"
            if (!exists(candidate)) return candidate
            index++
        }
        return "${cleanBase}_edited_${System.currentTimeMillis()}.$cleanExt"
    }
}

sealed class ImageSaveResult {
    data class Success(
        val savedPath: String,
        val savedFileName: String,
        val replacedOriginal: Boolean,
        val usedJpgFallback: Boolean
    ) : ImageSaveResult()

    data class HeicEncoderFailed(val message: String) : ImageSaveResult()
    data class Error(
        val message: String,
        val isLowStorage: Boolean = false,
        val isPermissionDenied: Boolean = false
    ) : ImageSaveResult()
}

/**
 * Immutable snapshot of [DrawingOverlayView] captured on the Main thread before IO work.
 */
private data class OverlaySnapshot(
    val strokes: List<NormalizedStroke>,
    val textAnnotations: List<TextAnnotation>,
    val cropRect: NormalizedRect?
)

/**
 * Full-resolution image edit compositor, EXIF copier, HEIC/standard encoder, and atomic Local/SAF
 * writer shared by [ImageViewerActivity] and [SlideShowActivity] (Feature 4 & Bug 2).
 */
object ImageSaveHelper {

    private val EXIF_TAGS_TO_PRESERVE = arrayOf(
        ExifInterface.TAG_DATETIME,
        ExifInterface.TAG_DATETIME_ORIGINAL,
        ExifInterface.TAG_DATETIME_DIGITIZED,
        ExifInterface.TAG_OFFSET_TIME,
        ExifInterface.TAG_OFFSET_TIME_ORIGINAL,
        ExifInterface.TAG_MAKE,
        ExifInterface.TAG_MODEL,
        ExifInterface.TAG_F_NUMBER,
        ExifInterface.TAG_EXPOSURE_TIME,
        ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY,
        ExifInterface.TAG_FOCAL_LENGTH,
        ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM,
        ExifInterface.TAG_FLASH,
        ExifInterface.TAG_WHITE_BALANCE,
        ExifInterface.TAG_GPS_LATITUDE,
        ExifInterface.TAG_GPS_LATITUDE_REF,
        ExifInterface.TAG_GPS_LONGITUDE,
        ExifInterface.TAG_GPS_LONGITUDE_REF,
        ExifInterface.TAG_GPS_ALTITUDE,
        ExifInterface.TAG_GPS_ALTITUDE_REF,
        ExifInterface.TAG_GPS_TIMESTAMP,
        ExifInterface.TAG_GPS_DATESTAMP,
        ExifInterface.TAG_ARTIST,
        ExifInterface.TAG_COPYRIGHT,
        ExifInterface.TAG_USER_COMMENT
    )

    fun isSourceReadOnlyOrRemote(context: Context, file: File, isNetwork: Boolean, contentUriOverride: Uri?): Boolean {
        if (isNetwork) return true
        if (contentUriOverride != null && !SafTreeManager.isSaf(context, file)) return true
        val isSaf = SafTreeManager.isSaf(context, file)
        if (isSaf) return false
        val parent = file.parentFile
        return !file.canWrite() && (parent == null || !parent.canWrite())
    }

    fun getLocalFallbackDir(context: Context): File {
        val pics = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES)
        val dir = File(pics, "UFM Edited")
        if (!dir.exists()) dir.mkdirs()
        return if (dir.exists() && dir.canWrite()) dir else (context.getExternalFilesDir(Environment.DIRECTORY_PICTURES) ?: context.filesDir)
    }

    fun previewCopyFileName(
        context: Context,
        file: File,
        targetExt: String,
        isRemoteOrReadOnly: Boolean
    ): String {
        val isSaf = !isRemoteOrReadOnly && SafTreeManager.isSaf(context, file)
        val parentPath = file.parentFile?.absolutePath.orEmpty()
        val fallbackDir = if (isRemoteOrReadOnly) getLocalFallbackDir(context) else null
        return ImageSaveLogic.resolveNonConflictingCopyName(file.nameWithoutExtension, targetExt) { candidate ->
            when {
                isRemoteOrReadOnly -> File(fallbackDir, candidate).exists()
                isSaf -> SafTreeManager.exists(context, SafTreeManager.getSafChildPath(parentPath, candidate))
                else -> File(file.parentFile, candidate).exists()
            }
        }
    }

    suspend fun saveEditedImage(
        context: Context,
        coilLoader: ImageLoader,
        sourceFile: File,
        contentUriOverride: Uri?,
        isNetwork: Boolean,
        drawingOverlay: DrawingOverlayView,
        rotationDegrees: Float,
        saveMode: ImageSaveMode,
        forceJpg: Boolean = false
    ): ImageSaveResult {
        // Capture View / mutable overlay state on the Main thread before entering Dispatchers.IO
        val snapshot = withContext(Dispatchers.Main.immediate) {
            OverlaySnapshot(
                strokes = drawingOverlay.getAllStrokesCopy(),
                textAnnotations = drawingOverlay.getTextAnnotationsCopy(),
                cropRect = drawingOverlay.getEffectiveCropRect()
            )
        }

        return withContext(Dispatchers.IO) {
            val isRemoteOrReadOnly = isSourceReadOnlyOrRemote(context, sourceFile, isNetwork, contentUriOverride)
            val heicSupported = if (forceJpg) false else HeicEncoderHelper.isHeicEncodingSupported()
            val capability = ImageSaveLogic.evaluateSaveCapability(
                sourceExt = sourceFile.extension,
                heicEncodingSupported = heicSupported,
                isRemoteOrReadOnly = isRemoteOrReadOnly
            )
            val isNonJpgForcedToJpg = forceJpg && sourceFile.extension.lowercase() !in setOf("jpg", "jpeg")
            val effectiveMode = if (saveMode == ImageSaveMode.REPLACE_ORIGINAL && (!capability.canReplaceOriginal || isNonJpgForcedToJpg)) {
                ImageSaveMode.SAVE_AS_COPY
            } else {
                saveMode
            }
            val targetExt = if (forceJpg) "jpg" else capability.targetExtension

            var tempFile: File? = null
            var srcBmp: Bitmap? = null
            var ownsSrcBmp = false
            var rotatedBmp: Bitmap? = null
            var compositedBmp: Bitmap? = null
            var finalBmp: Bitmap? = null

            try {
                val isSaf = !isNetwork && SafTreeManager.isSaf(context, sourceFile)
                val dataToLoad: Any = when {
                    contentUriOverride != null -> contentUriOverride
                    isSaf -> (sourceFile as? SafFile)?.documentUri
                        ?: SafTreeManager.getDocumentUriForPath(context, sourceFile.absolutePath)
                        ?: sourceFile
                    else -> sourceFile
                }

                // Read source EXIF before modifying
                val sourceExif: ExifInterface? = try {
                    when {
                        contentUriOverride != null -> context.contentResolver.openInputStream(contentUriOverride)?.use { ExifInterface(it) }
                        isSaf -> SafTreeManager.openInputStream(context, sourceFile.absolutePath)?.use { ExifInterface(it) }
                        sourceFile.exists() -> ExifInterface(sourceFile.absolutePath)
                        else -> null
                    }
                } catch (_: Throwable) { null }

                // Decode original full-resolution bitmap (avoid downsampled cache hits and double allocation)
                val coilResult = coilLoader.execute(
                    ImageRequest.Builder(context)
                        .data(dataToLoad)
                        .size(Size.ORIGINAL)
                        .memoryCachePolicy(CachePolicy.DISABLED)
                        .allowHardware(false)
                        .build()
                )
                val loadedImage = coilResult.image
                if (loadedImage is BitmapImage) {
                    srcBmp = loadedImage.bitmap
                    ownsSrcBmp = true
                } else if (loadedImage != null) {
                    val drawable = loadedImage.asDrawable(context.resources)
                    val w = drawable.intrinsicWidth.coerceAtLeast(1)
                    val h = drawable.intrinsicHeight.coerceAtLeast(1)
                    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                    val c = Canvas(bmp)
                    drawable.setBounds(0, 0, c.width, c.height)
                    drawable.draw(c)
                    srcBmp = bmp
                    ownsSrcBmp = true
                }

                val decoded = srcBmp
                    ?: return@withContext ImageSaveResult.Error(context.getString(R.string.image_save_err_decode))

                // 1. Apply user rotation
                val normRot = ((rotationDegrees % 360f) + 360f) % 360f
                rotatedBmp = if (normRot != 0f) {
                    val m = Matrix().apply { postRotate(normRot) }
                    Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, m, true)
                } else {
                    decoded
                }
                if (rotatedBmp !== decoded && ownsSrcBmp) {
                    decoded.recycle()
                    srcBmp = null
                }

                // 2. Composite vector-normalized freehand strokes + WYSIWYG text annotations at full resolution
                val needsComposite = snapshot.strokes.isNotEmpty() || snapshot.textAnnotations.isNotEmpty()
                compositedBmp = if (needsComposite) {
                    val out = rotatedBmp.copy(Bitmap.Config.ARGB_8888, true)
                        ?: throw OutOfMemoryError(context.getString(R.string.image_save_err_oom))
                    val canvas = Canvas(out)
                    val fullRect = RectF(0f, 0f, out.width.toFloat(), out.height.toFloat())

                    if (snapshot.strokes.isNotEmpty()) {
                        val minDim = minOf(out.width, out.height).toFloat().coerceAtLeast(1f)
                        val strokePaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                            style = android.graphics.Paint.Style.STROKE
                            strokeCap = android.graphics.Paint.Cap.ROUND
                            strokeJoin = android.graphics.Paint.Join.ROUND
                        }
                        val path = android.graphics.Path()
                        for (stroke in snapshot.strokes) {
                            if (stroke.points.isEmpty()) continue
                            strokePaint.color = stroke.color
                            strokePaint.strokeWidth = (stroke.strokeWidthFraction * minDim).coerceAtLeast(2f)
                            path.reset()
                            val first = stroke.points[0]
                            path.moveTo(first.x * out.width, first.y * out.height)
                            if (stroke.points.size == 1) {
                                path.lineTo(first.x * out.width + 0.1f, first.y * out.height + 0.1f)
                            } else {
                                for (i in 1 until stroke.points.size) {
                                    val pt = stroke.points[i]
                                    path.lineTo(pt.x * out.width, pt.y * out.height)
                                }
                            }
                            canvas.drawPath(path, strokePaint)
                        }
                    }

                    if (snapshot.textAnnotations.isNotEmpty()) {
                        TextAnnotationRenderer.renderAll(
                            canvas = canvas,
                            annotations = snapshot.textAnnotations,
                            targetRect = fullRect,
                            selectedId = null,
                            showSelectionChrome = false
                        )
                    }
                    out
                } else {
                    rotatedBmp
                }
                if (compositedBmp !== rotatedBmp) {
                    rotatedBmp.recycle()
                    rotatedBmp = null
                }

                // 3. Apply normalized crop rect directly to full-res composited bitmap
                finalBmp = if (snapshot.cropRect != null) {
                    val c = snapshot.cropRect.normalized()
                    val left = (c.left * compositedBmp.width).toInt().coerceIn(0, compositedBmp.width - 1)
                    val top = (c.top * compositedBmp.height).toInt().coerceIn(0, compositedBmp.height - 1)
                    val right = (c.right * compositedBmp.width).toInt().coerceIn(left + 1, compositedBmp.width)
                    val bottom = (c.bottom * compositedBmp.height).toInt().coerceIn(top + 1, compositedBmp.height)
                    val rect = Rect(left, top, right, bottom)
                    Bitmap.createBitmap(compositedBmp, rect.left, rect.top, rect.width(), rect.height())
                } else {
                    compositedBmp
                }
                if (finalBmp !== compositedBmp) {
                    compositedBmp.recycle()
                    compositedBmp = null
                }

                val approxMinBytes = (finalBmp.width.toLong() * finalBmp.height.toLong() / 2L).coerceAtLeast(256 * 1024L)
                if (!hasEnoughSpace(context.cacheDir, approxMinBytes)) {
                    return@withContext ImageSaveResult.Error(
                        context.getString(R.string.image_save_low_storage),
                        isLowStorage = true
                    )
                }

                // 4. Encode into temporary file first
                tempFile = File(context.cacheDir, "ufm_edit_${System.currentTimeMillis()}.$targetExt")
                if (targetExt in HeicEncoderHelper.HEIC_EXTENSIONS) {
                    try {
                        HeicEncoderHelper.encodeHeic(finalBmp, tempFile, quality = 92)
                    } catch (e: Throwable) {
                        tempFile.delete()
                        return@withContext ImageSaveResult.HeicEncoderFailed(
                            e.message ?: context.getString(R.string.image_save_err_compress)
                        )
                    }
                } else {
                    FileOutputStream(tempFile).use { out ->
                        val ok = when (targetExt.lowercase()) {
                            "jpg", "jpeg" -> finalBmp.compress(Bitmap.CompressFormat.JPEG, 95, out)
                            "png" -> finalBmp.compress(Bitmap.CompressFormat.PNG, 100, out)
                            "webp" -> {
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                                    finalBmp.compress(Bitmap.CompressFormat.WEBP_LOSSY, 90, out)
                                } else {
                                    @Suppress("DEPRECATION")
                                    finalBmp.compress(Bitmap.CompressFormat.WEBP, 90, out)
                                }
                            }
                            "jxl" -> {
                                out.write(com.awxkee.jxlcoder.JxlCoder.encode(finalBmp))
                                true
                            }
                            else -> finalBmp.compress(Bitmap.CompressFormat.PNG, 100, out)
                        }
                        if (!ok) throw IOException(context.getString(R.string.image_save_err_compress))
                    }
                }

                // 5. Copy EXIF metadata when output format supports writable EXIF
                if (sourceExif != null && ExifPrivacyManager.isWritableFormat(tempFile)) {
                    copyExifMetadata(sourceExif, tempFile, finalBmp.width, finalBmp.height)
                }

                // 6. Write atomically to target destination (Local or SAF)
                val savedPath: String
                val savedFileName: String
                if (effectiveMode == ImageSaveMode.REPLACE_ORIGINAL) {
                    savedFileName = sourceFile.name
                    savedPath = sourceFile.absolutePath
                    if (isSaf) {
                        val docUri = (sourceFile as? SafFile)?.documentUri
                            ?: SafTreeManager.getDocumentUriForPath(context, sourceFile.absolutePath)
                            ?: return@withContext ImageSaveResult.Error(
                                context.getString(R.string.image_save_permission_denied),
                                isPermissionDenied = true
                            )
                        val outStream = try {
                            context.contentResolver.openOutputStream(docUri, "wt")
                        } catch (_: SecurityException) {
                            return@withContext ImageSaveResult.Error(
                                context.getString(R.string.image_save_permission_denied),
                                isPermissionDenied = true
                            )
                        } ?: return@withContext ImageSaveResult.Error(
                            context.getString(R.string.image_save_permission_denied),
                            isPermissionDenied = true
                        )
                        outStream.use { out -> FileInputStream(tempFile).use { it.copyTo(out) } }
                    } else {
                        val parentDir = sourceFile.parentFile ?: context.filesDir
                        if (!hasEnoughSpace(parentDir, tempFile.length())) {
                            return@withContext ImageSaveResult.Error(
                                context.getString(R.string.image_save_low_storage),
                                isLowStorage = true
                            )
                        }
                        writeLocalAtomically(tempFile, sourceFile)
                        MediaScannerNotifier.scanFile(context, sourceFile)
                    }
                } else {
                    savedFileName = previewCopyFileName(context, sourceFile, targetExt, isRemoteOrReadOnly)
                    if (isRemoteOrReadOnly) {
                        val destDir = getLocalFallbackDir(context)
                        val destFile = File(destDir, savedFileName)
                        if (!hasEnoughSpace(destDir, tempFile.length())) {
                            return@withContext ImageSaveResult.Error(
                                context.getString(R.string.image_save_low_storage),
                                isLowStorage = true
                            )
                        }
                        writeLocalAtomically(tempFile, destFile)
                        MediaScannerNotifier.scanFile(context, destFile)
                        savedPath = destFile.absolutePath
                    } else if (isSaf) {
                        val parentPath = sourceFile.parentFile?.absolutePath.orEmpty()
                        val childSafPath = SafTreeManager.getSafChildPath(parentPath, savedFileName)
                        val outStream = SafTreeManager.openOutputStream(context, childSafPath, "wt")
                            ?: return@withContext ImageSaveResult.Error(
                                context.getString(R.string.image_save_permission_denied),
                                isPermissionDenied = true
                            )
                        try {
                            outStream.use { out -> FileInputStream(tempFile).use { it.copyTo(out) } }
                        } catch (e: Throwable) {
                            // Clean up partial SAF copy on write failure
                            try { SafTreeManager.delete(context, childSafPath) } catch (_: Throwable) {}
                            throw e
                        }
                        savedPath = childSafPath
                    } else {
                        val parentDir = sourceFile.parentFile ?: context.filesDir
                        val destFile = File(parentDir, savedFileName)
                        if (!hasEnoughSpace(parentDir, tempFile.length())) {
                            return@withContext ImageSaveResult.Error(
                                context.getString(R.string.image_save_low_storage),
                                isLowStorage = true
                            )
                        }
                        writeLocalAtomically(tempFile, destFile)
                        MediaScannerNotifier.scanFile(context, destFile)
                        savedPath = destFile.absolutePath
                    }
                }

                ImageSaveResult.Success(
                    savedPath = savedPath,
                    savedFileName = savedFileName,
                    replacedOriginal = effectiveMode == ImageSaveMode.REPLACE_ORIGINAL,
                    usedJpgFallback = forceJpg || capability.isHeicFallbackToJpg || capability.isRawSource
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (oom: OutOfMemoryError) {
                ImageSaveResult.Error(context.getString(R.string.image_save_err_oom))
            } catch (sec: SecurityException) {
                ImageSaveResult.Error(
                    context.getString(R.string.image_save_permission_denied),
                    isPermissionDenied = true
                )
            } catch (io: IOException) {
                val lowSpace = io.message?.contains("ENOSPC", ignoreCase = true) == true ||
                    io.message?.contains("No space", ignoreCase = true) == true
                ImageSaveResult.Error(
                    if (lowSpace) context.getString(R.string.image_save_low_storage)
                    else context.getString(R.string.image_save_err_io),
                    isLowStorage = lowSpace
                )
            } catch (e: Exception) {
                ImageSaveResult.Error(e.message ?: context.getString(R.string.image_save_err_generic))
            } finally {
                if (finalBmp != null && !finalBmp.isRecycled) finalBmp.recycle()
                if (compositedBmp != null && !compositedBmp.isRecycled) compositedBmp.recycle()
                if (rotatedBmp != null && !rotatedBmp.isRecycled) rotatedBmp.recycle()
                if (srcBmp != null && ownsSrcBmp && !srcBmp.isRecycled) srcBmp.recycle()
                tempFile?.delete()
            }
        }
    }

    /**
     * Atomically writes [sourceTemp] to [destFile] by staging a sibling file in [destFile]'s
     * directory, syncing its file descriptor, and atomically replacing [destFile] via `Files.move`.
     * Cleans up the staged file on any error so the original [destFile] is never corrupted.
     */
    private fun writeLocalAtomically(sourceTemp: File, destFile: File) {
        val parent = destFile.parentFile ?: throw IOException("Missing destination directory")
        val staged = File(parent, ".ufm_stage_${System.currentTimeMillis()}_${destFile.name}")
        try {
            FileOutputStream(staged).use { out ->
                FileInputStream(sourceTemp).use { input ->
                    input.copyTo(out)
                }
                out.flush()
                try { out.fd.sync() } catch (_: Throwable) {}
            }
            try {
                Files.move(
                    staged.toPath(),
                    destFile.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE
                )
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(
                    staged.toPath(),
                    destFile.toPath(),
                    StandardCopyOption.REPLACE_EXISTING
                )
            }
        } catch (e: Throwable) {
            staged.delete()
            throw e
        }
    }

    private fun copyExifMetadata(source: ExifInterface, destFile: File, width: Int, height: Int) {
        try {
            val dest = ExifInterface(destFile.absolutePath)
            for (tag in EXIF_TAGS_TO_PRESERVE) {
                val value = source.getAttribute(tag)
                if (value != null) {
                    dest.setAttribute(tag, value)
                }
            }
            dest.setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL.toString())
            dest.setAttribute(ExifInterface.TAG_IMAGE_WIDTH, width.toString())
            dest.setAttribute(ExifInterface.TAG_IMAGE_LENGTH, height.toString())
            dest.saveAttributes()
        } catch (_: Throwable) {
            // Best-effort metadata preservation; never fail the image save itself
        }
    }

    private fun hasEnoughSpace(dir: File, neededBytes: Long): Boolean {
        return try {
            val stat = StatFs(dir.absolutePath)
            stat.availableBytes >= neededBytes + (2L * 1024L * 1024L)
        } catch (_: Throwable) {
            true
        }
    }
}
