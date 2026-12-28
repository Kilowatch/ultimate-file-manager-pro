package za.kilowatch.ultimatefilemanager.storage.recents

import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.Drawable
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.util.LruCache
import android.util.Size
import android.view.View
import android.widget.ImageView
import coil3.load
import coil3.request.Disposable
import coil3.request.allowHardware
import coil3.request.crossfade
import coil3.size.Precision
import coil3.size.Scale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.audio.AudioCoverHelper
import za.kilowatch.ultimatefilemanager.indexing.recents.RecentFileItem
import za.kilowatch.ultimatefilemanager.indexing.recents.RecentFileSource
import za.kilowatch.ultimatefilemanager.media.FFmpegThumbnailHelper
import za.kilowatch.ultimatefilemanager.settings.DefaultIconColorManager
import za.kilowatch.ultimatefilemanager.settings.IconCustomizationManager
import za.kilowatch.ultimatefilemanager.settings.LocalThumbnailCacheManager
import za.kilowatch.ultimatefilemanager.settings.ThumbnailPreferenceManager
import za.kilowatch.ultimatefilemanager.settings.VideoThumbnailTimePreferenceManager
import za.kilowatch.ultimatefilemanager.storage.SafFile
import za.kilowatch.ultimatefilemanager.util.ApkIconHelper
import za.kilowatch.ultimatefilemanager.viewer.FileViewerRouter
import za.kilowatch.ultimatefilemanager.viewer.history.PlaybackResumePolicy
import java.io.File
import java.lang.ref.WeakReference
import java.util.Locale

/**
 * Loads downsampled thumbnails asynchronously off the main thread for home page recent file rows.
 *
 * Uses a dedicated full-bleed `imgRecentThumb` (always 0dp padding, `CENTER_CROP`, measured at full
 * 44dp bounds via `View.INVISIBLE` while idle) separate from `imgRecentFallbackIcon` (centered 24dp)
 * so collapsing/expanding Modern Categorized cards under `TransitionManager` never leaves a stale
 * padding/scaleType matrix on thumbnails.
 */
object HomeRecentThumbnailLoader {

    private const val THUMB_SIZE_PX = 128
    private const val VIDEO_CACHE_MAX_KB = 4 * 1024 // 4 MB cap for small video frames

    private class ViewLoadHandle(
        var job: Job? = null,
        var disposable: Disposable? = null
    )

    private val videoFrameCache = object : LruCache<String, Bitmap>(VIDEO_CACHE_MAX_KB) {
        override fun sizeOf(key: String, value: Bitmap): Int = (value.allocationByteCount / 1024).coerceAtLeast(1)
    }

    /**
     * Clears the in-memory decoded video thumbnail cache (e.g. on memory trim or cache clear).
     */
    fun clearCache() {
        videoFrameCache.evictAll()
    }

    /**
     * Cancels any in-flight coroutine or Coil request currently attached to [imageView].
     */
    fun cancel(imageView: ImageView) {
        val handle = imageView.getTag(R.id.tag_home_recent_thumb_handle) as? ViewLoadHandle
        handle?.job?.cancel()
        handle?.disposable?.dispose()
        imageView.setTag(R.id.tag_home_recent_thumb_handle, null)
    }

    /**
     * Binds a fallback file-type icon immediately on [fallbackIconView], then asynchronously loads
     * a preview thumbnail into [imageView] when [scope] is non-null, global thumbnails are enabled,
     * and the file type supports previews.
     */
    fun load(
        context: Context,
        imageView: ImageView,
        fallbackIconView: ImageView?,
        item: RecentFileItem,
        scope: CoroutineScope?
    ) {
        cancel(imageView)

        val ext = extractExtension(item.displayName)
        showFallbackIcon(context, imageView, fallbackIconView, ext)

        if (scope == null || !ThumbnailPreferenceManager.isEnabled(context)) return

        if (item.source != RecentFileSource.SAF &&
            PlaybackResumePolicy.isPrivateOrVaultPath(
                item.uriOrPath,
                context.filesDir.absolutePath,
                context.cacheDir.absolutePath
            )
        ) {
            return
        }

        val isImage = ext in FileViewerRouter.IMAGE_EXTENSIONS
        val isVideo = ext in FileViewerRouter.VIDEO_EXTENSIONS
        val isAudio = FileViewerRouter.isAudio(ext)
        val isApk = ApkIconHelper.isApkOrBundle(ext)
        val isDoc = FileViewerRouter.isDocumentThumbnailSupported(ext, item.displayName) &&
            ThumbnailPreferenceManager.isDocumentThumbnailsEnabled(context)

        if (!isImage && !isVideo && !isAudio && !isApk && !isDoc) return

        val handle = ViewLoadHandle()
        imageView.setTag(R.id.tag_home_recent_thumb_handle, handle)

        val appContext = context.applicationContext
        val fileObj = toFileRepresentation(item)
        val safUri = if (item.source == RecentFileSource.SAF) Uri.parse(item.uriOrPath) else null
        val thumbRef = WeakReference(imageView)
        val fallbackRef = WeakReference(fallbackIconView)

        when {
            isImage -> loadImagePreview(appContext, thumbRef, fallbackRef, handle, item, fileObj, safUri, ext, scope)
            isVideo -> loadVideoPreview(appContext, thumbRef, fallbackRef, handle, item, fileObj, safUri, ext, scope)
            isAudio -> loadAudioPreview(appContext, thumbRef, fallbackRef, handle, item, fileObj, ext, scope)
            isApk -> loadApkPreview(appContext, thumbRef, fallbackRef, handle, fileObj, ext, scope)
            isDoc -> loadDocumentPreview(appContext, thumbRef, fallbackRef, handle, fileObj, ext, scope)
        }
    }

    private fun extractExtension(displayName: String): String {
        val dot = displayName.lastIndexOf('.')
        return if (dot >= 0 && dot < displayName.lastIndex) {
            displayName.substring(dot + 1).lowercase(Locale.ROOT)
        } else {
            ""
        }
    }

    private fun toFileRepresentation(item: RecentFileItem): File {
        return if (item.source == RecentFileSource.SAF) {
            SafFile(
                parentPath = item.uriOrPath.substringBeforeLast('/'),
                docName = item.displayName,
                isDir = false,
                docLength = item.sizeBytes,
                docLastModified = item.lastModified,
                documentUri = Uri.parse(item.uriOrPath)
            )
        } else {
            RecentLocalFile(
                pathname = item.uriOrPath,
                isDir = false,
                fileLength = item.sizeBytes,
                fileLastModified = item.lastModified
            )
        }
    }

    private fun showFallbackIcon(
        context: Context,
        thumbView: ImageView,
        fallbackView: ImageView?,
        ext: String
    ) {
        val defaultTint = DefaultIconColorManager.getMobileIconTint(context)
        if (fallbackView != null) {
            thumbView.setImageDrawable(null)
            thumbView.visibility = View.INVISIBLE
            fallbackView.visibility = View.VISIBLE
            IconCustomizationManager.applyFileExtensionIcon(context, fallbackView, ext, defaultTint = defaultTint)
        } else {
            val padPx = (10f * context.resources.displayMetrics.density).toInt()
            thumbView.setPadding(padPx, padPx, padPx, padPx)
            thumbView.scaleType = ImageView.ScaleType.FIT_CENTER
            thumbView.visibility = View.VISIBLE
            IconCustomizationManager.applyFileExtensionIcon(context, thumbView, ext, defaultTint = defaultTint)
        }
    }

    private fun revealPhotoPreview(thumbView: ImageView, fallbackView: ImageView?) {
        thumbView.setPadding(0, 0, 0, 0)
        thumbView.imageTintList = null
        thumbView.scaleType = ImageView.ScaleType.CENTER_CROP
        thumbView.visibility = View.VISIBLE
        fallbackView?.visibility = View.GONE
    }

    private fun revealApkPreview(context: Context, thumbView: ImageView, fallbackView: ImageView?) {
        val padPx = (6f * context.resources.displayMetrics.density).toInt()
        thumbView.setPadding(padPx, padPx, padPx, padPx)
        thumbView.imageTintList = null
        thumbView.scaleType = ImageView.ScaleType.FIT_CENTER
        thumbView.visibility = View.VISIBLE
        fallbackView?.visibility = View.GONE
    }

    private fun isStillBound(imageView: ImageView, handle: ViewLoadHandle): Boolean {
        return imageView.getTag(R.id.tag_home_recent_thumb_handle) === handle
    }

    private suspend fun fetchCachedThumbPath(appContext: Context, fileObj: File): String? {
        return try {
            LocalThumbnailCacheManager.getInstance(appContext).getThumbnail(fileObj)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    private fun loadImagePreview(
        appContext: Context,
        thumbRef: WeakReference<ImageView>,
        fallbackRef: WeakReference<ImageView?>,
        handle: ViewLoadHandle,
        item: RecentFileItem,
        fileObj: File,
        safUri: Uri?,
        ext: String,
        scope: CoroutineScope
    ) {
        handle.job = scope.launch(Dispatchers.IO) {
            val cachedThumbPath = fetchCachedThumbPath(appContext, fileObj)
            currentCoroutineContext().ensureActive()
            val target: Any = when {
                cachedThumbPath != null && File(cachedThumbPath).exists() -> File(cachedThumbPath)
                safUri != null -> safUri
                else -> File(item.uriOrPath)
            }
            withContext(Dispatchers.Main) {
                val view = thumbRef.get() ?: return@withContext
                if (!isStillBound(view, handle)) return@withContext
                view.setPadding(0, 0, 0, 0)
                view.imageTintList = null
                view.scaleType = ImageView.ScaleType.CENTER_CROP
                handle.disposable = view.load(target) {
                    size(THUMB_SIZE_PX, THUMB_SIZE_PX)
                    precision(Precision.INEXACT)
                    scale(Scale.FILL)
                    crossfade(false)
                    allowHardware(true)
                    listener(
                        onSuccess = { _, _ ->
                            if (isStillBound(view, handle)) {
                                revealPhotoPreview(view, fallbackRef.get())
                            }
                        },
                        onError = { _, _ ->
                            if (isStillBound(view, handle)) {
                                showFallbackIcon(view.context, view, fallbackRef.get(), ext)
                            }
                        }
                    )
                }
            }
        }
    }

    private fun loadVideoPreview(
        appContext: Context,
        thumbRef: WeakReference<ImageView>,
        fallbackRef: WeakReference<ImageView?>,
        handle: ViewLoadHandle,
        item: RecentFileItem,
        fileObj: File,
        safUri: Uri?,
        ext: String,
        scope: CoroutineScope
    ) {
        val cacheKey = "${item.uriOrPath}_${item.lastModified}"
        val cachedBmp = videoFrameCache.get(cacheKey)
        if (cachedBmp != null && !cachedBmp.isRecycled) {
            val view = thumbRef.get() ?: return
            revealPhotoPreview(view, fallbackRef.get())
            view.setImageBitmap(cachedBmp)
            return
        }

        handle.job = scope.launch(Dispatchers.IO) {
            val cachedThumbPath = fetchCachedThumbPath(appContext, fileObj)
            currentCoroutineContext().ensureActive()
            if (cachedThumbPath != null && File(cachedThumbPath).exists()) {
                withContext(Dispatchers.Main) {
                    val view = thumbRef.get() ?: return@withContext
                    if (!isStillBound(view, handle)) return@withContext
                    if (fallbackRef.get() != null) {
                        view.setPadding(0, 0, 0, 0)
                        view.imageTintList = null
                        view.scaleType = ImageView.ScaleType.CENTER_CROP
                    }
                    handle.disposable = view.load(File(cachedThumbPath)) {
                        size(THUMB_SIZE_PX, THUMB_SIZE_PX)
                        precision(Precision.INEXACT)
                        scale(Scale.FILL)
                        crossfade(false)
                        allowHardware(true)
                        listener(
                            onSuccess = { _, _ ->
                                if (isStillBound(view, handle)) {
                                    revealPhotoPreview(view, fallbackRef.get())
                                }
                            },
                            onError = { _, _ ->
                                if (isStillBound(view, handle)) {
                                    showFallbackIcon(view.context, view, fallbackRef.get(), ext)
                                }
                            }
                        )
                    }
                }
                return@launch
            }

            currentCoroutineContext().ensureActive()
            val bitmap = extractVideoBitmap(appContext, item, safUri)?.let { downscaleIfNeeded(it) }
            if (bitmap != null && !bitmap.isRecycled) {
                videoFrameCache.put(cacheKey, bitmap)
                withContext(Dispatchers.Main) {
                    val view = thumbRef.get() ?: return@withContext
                    if (isStillBound(view, handle) && !bitmap.isRecycled) {
                        revealPhotoPreview(view, fallbackRef.get())
                        view.setImageBitmap(bitmap)
                    }
                }
            }
        }
    }

    private fun downscaleIfNeeded(bitmap: Bitmap): Bitmap {
        val maxDim = maxOf(bitmap.width, bitmap.height)
        if (maxDim <= THUMB_SIZE_PX || bitmap.width <= 0 || bitmap.height <= 0) {
            return bitmap
        }
        val ratio = THUMB_SIZE_PX.toFloat() / maxDim.toFloat()
        val dstW = (bitmap.width * ratio).toInt().coerceAtLeast(1)
        val dstH = (bitmap.height * ratio).toInt().coerceAtLeast(1)
        val scaled = Bitmap.createScaledBitmap(bitmap, dstW, dstH, true)
        if (scaled !== bitmap) {
            bitmap.recycle()
        }
        return scaled
    }

    private fun extractVideoBitmap(appContext: Context, item: RecentFileItem, safUri: Uri?): Bitmap? {
        return try {
            if (safUri != null) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    try {
                        return appContext.contentResolver.loadThumbnail(
                            safUri,
                            Size(THUMB_SIZE_PX, THUMB_SIZE_PX),
                            null
                        )
                    } catch (_: Exception) {
                        // Fall through to MediaMetadataRetriever
                    }
                }
                val retriever = MediaMetadataRetriever()
                try {
                    retriever.setDataSource(appContext, safUri)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                        retriever.getScaledFrameAtTime(
                            -1L,
                            MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                            THUMB_SIZE_PX,
                            THUMB_SIZE_PX
                        )
                    } else {
                        retriever.getFrameAtTime(-1L)
                    }
                } finally {
                    try { retriever.release() } catch (_: Exception) {}
                }
            } else {
                val pct = VideoThumbnailTimePreferenceManager.getPercent(appContext)
                FFmpegThumbnailHelper.extractVideoFrame(item.uriOrPath, pct, THUMB_SIZE_PX, THUMB_SIZE_PX)
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun loadAudioPreview(
        appContext: Context,
        thumbRef: WeakReference<ImageView>,
        fallbackRef: WeakReference<ImageView?>,
        handle: ViewLoadHandle,
        item: RecentFileItem,
        fileObj: File,
        ext: String,
        scope: CoroutineScope
    ) {
        val cached = AudioCoverHelper.getCachedArt(item.uriOrPath)
        if (cached != null && !cached.isRecycled) {
            val view = thumbRef.get() ?: return
            revealPhotoPreview(view, fallbackRef.get())
            view.setImageBitmap(cached)
            return
        }
        if (AudioCoverHelper.isKnownNoArt(item.uriOrPath)) return

        handle.job = scope.launch(Dispatchers.IO) {
            val cachedThumbPath = fetchCachedThumbPath(appContext, fileObj)
            currentCoroutineContext().ensureActive()
            if (cachedThumbPath != null && File(cachedThumbPath).exists()) {
                withContext(Dispatchers.Main) {
                    val view = thumbRef.get() ?: return@withContext
                    if (!isStillBound(view, handle)) return@withContext
                    if (fallbackRef.get() != null) {
                        view.setPadding(0, 0, 0, 0)
                        view.imageTintList = null
                        view.scaleType = ImageView.ScaleType.CENTER_CROP
                    }
                    handle.disposable = view.load(File(cachedThumbPath)) {
                        size(THUMB_SIZE_PX, THUMB_SIZE_PX)
                        precision(Precision.INEXACT)
                        scale(Scale.FILL)
                        crossfade(false)
                        allowHardware(true)
                        listener(
                            onSuccess = { _, _ ->
                                if (isStillBound(view, handle)) {
                                    revealPhotoPreview(view, fallbackRef.get())
                                }
                            },
                            onError = { _, _ ->
                                if (isStillBound(view, handle)) {
                                    showFallbackIcon(view.context, view, fallbackRef.get(), ext)
                                }
                            }
                        )
                    }
                }
                return@launch
            }

            currentCoroutineContext().ensureActive()
            val bmp = try {
                AudioCoverHelper.extractCover(appContext, fileObj, THUMB_SIZE_PX)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            if (bmp != null && !bmp.isRecycled) {
                withContext(Dispatchers.Main) {
                    val view = thumbRef.get() ?: return@withContext
                    if (isStillBound(view, handle) && !bmp.isRecycled) {
                        revealPhotoPreview(view, fallbackRef.get())
                        view.setImageBitmap(bmp)
                    }
                }
            }
        }
    }

    private fun loadApkPreview(
        appContext: Context,
        thumbRef: WeakReference<ImageView>,
        fallbackRef: WeakReference<ImageView?>,
        handle: ViewLoadHandle,
        fileObj: File,
        ext: String,
        scope: CoroutineScope
    ) {
        handle.job = scope.launch(Dispatchers.IO) {
            val cachedThumbPath = fetchCachedThumbPath(appContext, fileObj)
            currentCoroutineContext().ensureActive()
            if (cachedThumbPath != null && File(cachedThumbPath).exists()) {
                withContext(Dispatchers.Main) {
                    val view = thumbRef.get() ?: return@withContext
                    if (!isStillBound(view, handle)) return@withContext
                    val padPx = (6f * view.context.resources.displayMetrics.density).toInt()
                    view.setPadding(padPx, padPx, padPx, padPx)
                    view.imageTintList = null
                    view.scaleType = ImageView.ScaleType.FIT_CENTER
                    handle.disposable = view.load(File(cachedThumbPath)) {
                        size(THUMB_SIZE_PX, THUMB_SIZE_PX)
                        crossfade(false)
                        allowHardware(true)
                        listener(
                            onSuccess = { _, _ ->
                                if (isStillBound(view, handle)) {
                                    revealApkPreview(view.context, view, fallbackRef.get())
                                }
                            },
                            onError = { _, _ ->
                                if (isStillBound(view, handle)) {
                                    showFallbackIcon(view.context, view, fallbackRef.get(), ext)
                                }
                            }
                        )
                    }
                }
                return@launch
            }

            currentCoroutineContext().ensureActive()
            val drawable: Drawable? = try {
                ApkIconHelper.resolveIcon(appContext, fileObj)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            if (drawable != null) {
                withContext(Dispatchers.Main) {
                    val view = thumbRef.get() ?: return@withContext
                    if (isStillBound(view, handle)) {
                        revealApkPreview(view.context, view, fallbackRef.get())
                        view.setImageDrawable(drawable)
                    }
                }
            }
        }
    }

    private fun loadDocumentPreview(
        appContext: Context,
        thumbRef: WeakReference<ImageView>,
        fallbackRef: WeakReference<ImageView?>,
        handle: ViewLoadHandle,
        fileObj: File,
        ext: String,
        scope: CoroutineScope
    ) {
        handle.job = scope.launch(Dispatchers.IO) {
            val cachedThumbPath = fetchCachedThumbPath(appContext, fileObj)
            currentCoroutineContext().ensureActive()
            if (cachedThumbPath != null && File(cachedThumbPath).exists()) {
                withContext(Dispatchers.Main) {
                    val view = thumbRef.get() ?: return@withContext
                    if (!isStillBound(view, handle)) return@withContext
                    if (fallbackRef.get() != null) {
                        view.setPadding(0, 0, 0, 0)
                        view.imageTintList = null
                        view.scaleType = ImageView.ScaleType.CENTER_CROP
                    }
                    handle.disposable = view.load(File(cachedThumbPath)) {
                        size(THUMB_SIZE_PX, THUMB_SIZE_PX)
                        precision(Precision.INEXACT)
                        scale(Scale.FILL)
                        crossfade(false)
                        allowHardware(true)
                        listener(
                            onSuccess = { _, _ ->
                                if (isStillBound(view, handle)) {
                                    revealPhotoPreview(view, fallbackRef.get())
                                }
                            },
                            onError = { _, _ ->
                                if (isStillBound(view, handle)) {
                                    showFallbackIcon(view.context, view, fallbackRef.get(), ext)
                                }
                            }
                        )
                    }
                }
            }
        }
    }
}
