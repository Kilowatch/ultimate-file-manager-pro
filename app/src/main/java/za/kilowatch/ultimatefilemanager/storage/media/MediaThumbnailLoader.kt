package za.kilowatch.ultimatefilemanager.storage.media

import android.content.Context
import android.graphics.Bitmap
import android.util.LruCache
import android.widget.ImageView
import coil3.request.Disposable
import coil3.load
import coil3.request.crossfade
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.media.FFmpegThumbnailHelper
import za.kilowatch.ultimatefilemanager.audio.AudioCoverHelper
import za.kilowatch.ultimatefilemanager.storage.SortFilterSheet
import java.io.File

/**
 * Shared asynchronous thumbnail loader for Media Gallery adapters.
 * Reuses Coil 3, [FFmpegThumbnailHelper], and [AudioCoverHelper].
 */
internal object MediaThumbnailLoader {

    private val maxCacheBytes = 16 * 1024 * 1024 // 16 MB
    private val videoBitmapCache = object : LruCache<String, Bitmap>(maxCacheBytes) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    fun placeholderRes(filterType: SortFilterSheet.FilterType): Int = when (filterType) {
        SortFilterSheet.FilterType.VIDEOS -> R.drawable.ic_file_video
        SortFilterSheet.FilterType.AUDIO -> R.drawable.ic_audio
        else -> R.drawable.ic_file_image
    }

    fun load(
        context: Context,
        imageView: ImageView,
        path: String,
        filterType: SortFilterSheet.FilterType,
        scope: CoroutineScope,
        onDisposable: (Disposable?) -> Unit,
        onJob: (Job?) -> Unit
    ) {
        val placeholder = placeholderRes(filterType)
        imageView.tag = path
        if (path.isBlank()) {
            imageView.scaleType = ImageView.ScaleType.CENTER_INSIDE
            imageView.setImageResource(placeholder)
            return
        }

        when (filterType) {
            SortFilterSheet.FilterType.IMAGES -> {
                imageView.scaleType = ImageView.ScaleType.CENTER_CROP
                val file = File(path)
                val disposable = imageView.load(file) {
                    crossfade(true)
                }
                onDisposable(disposable)
            }

            SortFilterSheet.FilterType.VIDEOS -> {
                val cached = videoBitmapCache.get(path)
                if (cached != null) {
                    imageView.scaleType = ImageView.ScaleType.CENTER_CROP
                    imageView.setImageBitmap(cached)
                    return
                }
                imageView.scaleType = ImageView.ScaleType.CENTER_INSIDE
                imageView.setImageResource(placeholder)
                val job = scope.launch(Dispatchers.IO) {
                    val bmp = FFmpegThumbnailHelper.extractVideoFrame(path, 15, 256, 256)
                    if (bmp != null) {
                        videoBitmapCache.put(path, bmp)
                    }
                    withContext(Dispatchers.Main) {
                        if (imageView.tag == path && bmp != null) {
                            imageView.scaleType = ImageView.ScaleType.CENTER_CROP
                            imageView.setImageBitmap(bmp)
                        }
                    }
                }
                onJob(job)
            }

            SortFilterSheet.FilterType.AUDIO -> {
                val cached = AudioCoverHelper.getCachedArt(path)
                if (cached != null) {
                    imageView.scaleType = ImageView.ScaleType.CENTER_CROP
                    imageView.setImageBitmap(cached)
                    return
                }
                imageView.scaleType = ImageView.ScaleType.CENTER_INSIDE
                imageView.setImageResource(placeholder)
                val appContext = context.applicationContext
                val job = scope.launch(Dispatchers.IO) {
                    val bmp = AudioCoverHelper.extractCover(appContext, File(path))
                    withContext(Dispatchers.Main) {
                        if (imageView.tag == path && bmp != null) {
                            imageView.scaleType = ImageView.ScaleType.CENTER_CROP
                            imageView.setImageBitmap(bmp)
                        }
                    }
                }
                onJob(job)
            }

            else -> {
                imageView.scaleType = ImageView.ScaleType.CENTER_INSIDE
                imageView.setImageResource(placeholder)
            }
        }
    }
}
