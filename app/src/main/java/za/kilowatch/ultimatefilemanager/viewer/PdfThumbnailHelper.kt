package za.kilowatch.ultimatefilemanager.viewer

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.util.LruCache
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Lightweight page-0 thumbnail renderer for PDF preview cards and file browser thumbnails.
 * Uses Android's built-in PdfRenderer off the main thread and closes all descriptors safely.
 */
object PdfThumbnailHelper {

    private const val PAGE_BORDER_COLOR = 0x22000000

    private val memoryCache = object : LruCache<String, Bitmap>(8 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    suspend fun loadFirstPageThumbnail(filePath: String, maxWidthPx: Int = 420): Bitmap? =
        withContext(Dispatchers.IO) {
            val file = File(filePath)
            if (!file.exists() || !file.isFile || !file.canRead()) return@withContext null
            val cacheKey = "${file.absolutePath}:${file.lastModified()}:$maxWidthPx"
            memoryCache.get(cacheKey)?.let { if (!it.isRecycled) return@withContext it }

            var pfd: ParcelFileDescriptor? = null
            var renderer: PdfRenderer? = null
            var page: PdfRenderer.Page? = null
            var bitmap: Bitmap? = null
            try {
                pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
                renderer = PdfRenderer(pfd)
                if (renderer.pageCount <= 0) return@withContext null
                page = renderer.openPage(0)
                val targetW = maxWidthPx.coerceIn(120, 640)
                val ratio = page.height.toFloat() / page.width.coerceAtLeast(1).toFloat()
                val targetH = (targetW * ratio).toInt().coerceIn(120, 840)

                val created = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
                bitmap = created
                val canvas = Canvas(created)
                canvas.drawColor(Color.WHITE)
                page.render(created, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                memoryCache.put(cacheKey, created)
                created
            } catch (ce: CancellationException) {
                bitmap?.recycle()
                throw ce
            } catch (_: java.io.IOException) {
                bitmap?.recycle()
                null
            } catch (_: SecurityException) {
                bitmap?.recycle()
                null
            } catch (_: IllegalStateException) {
                bitmap?.recycle()
                null
            } catch (_: OutOfMemoryError) {
                bitmap?.recycle()
                null
            } catch (_: Exception) {
                bitmap?.recycle()
                null
            } finally {
                try {
                    page?.close()
                } catch (_: Exception) {
                }
                try {
                    renderer?.close()
                } catch (_: Exception) {
                }
                try {
                    pfd?.close()
                } catch (_: Exception) {
                }
            }
        }

    /**
     * Uncached page-0 renderer for file-browser thumbnails from a local [File].
     * Preserves aspect ratio within [maxSizePx] on a crisp white page with a subtle 1px border.
     */
    suspend fun renderFirstPageBitmap(file: File, maxSizePx: Int = 512): Bitmap? =
        withContext(Dispatchers.IO) {
            if (!file.exists() || !file.isFile || !file.canRead()) return@withContext null
            val pfd = try {
                ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
            } catch (_: Exception) {
                return@withContext null
            }
            renderFirstPageFromPfd(pfd, maxSizePx)
        }

    /**
     * Uncached page-0 renderer for file-browser thumbnails from a SAF content [Uri].
     * Preserves aspect ratio within [maxSizePx] on a crisp white page with a subtle 1px border.
     */
    suspend fun renderFirstPageBitmap(context: Context, uri: Uri, maxSizePx: Int = 512): Bitmap? =
        withContext(Dispatchers.IO) {
            val pfd = try {
                context.contentResolver.openFileDescriptor(uri, "r")
            } catch (_: Exception) {
                null
            } ?: return@withContext null
            renderFirstPageFromPfd(pfd, maxSizePx)
        }

    private fun renderFirstPageFromPfd(pfd: ParcelFileDescriptor, maxSizePx: Int): Bitmap? {
        var renderer: PdfRenderer? = null
        var page: PdfRenderer.Page? = null
        var bitmap: Bitmap? = null
        return try {
            renderer = PdfRenderer(pfd)
            if (renderer.pageCount <= 0) return null
            page = renderer.openPage(0)

            val maxDim = maxSizePx.coerceIn(96, 1024)
            val pageW = page.width.coerceAtLeast(1)
            val pageH = page.height.coerceAtLeast(1)
            val targetW: Int
            val targetH: Int
            if (pageW >= pageH) {
                targetW = maxDim
                targetH = ((pageH.toFloat() / pageW.toFloat()) * maxDim).toInt().coerceIn(64, maxDim)
            } else {
                targetH = maxDim
                targetW = ((pageW.toFloat() / pageH.toFloat()) * maxDim).toInt().coerceIn(64, maxDim)
            }

            val created = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
            bitmap = created
            val canvas = Canvas(created)
            canvas.drawColor(Color.WHITE)
            page.render(created, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)

            val borderPaint = Paint().apply {
                color = PAGE_BORDER_COLOR
                style = Paint.Style.STROKE
                strokeWidth = 1f
            }
            canvas.drawRect(0.5f, 0.5f, targetW - 0.5f, targetH - 0.5f, borderPaint)
            created
        } catch (_: java.io.IOException) {
            bitmap?.recycle()
            null
        } catch (_: SecurityException) {
            bitmap?.recycle()
            null
        } catch (_: IllegalStateException) {
            bitmap?.recycle()
            null
        } catch (_: OutOfMemoryError) {
            bitmap?.recycle()
            null
        } catch (_: Exception) {
            bitmap?.recycle()
            null
        } finally {
            try {
                page?.close()
            } catch (_: Exception) {
            }
            try {
                renderer?.close()
            } catch (_: Exception) {
            }
            try {
                pfd.close()
            } catch (_: Exception) {
            }
        }
    }

    fun clearCache() {
        memoryCache.evictAll()
    }
}
