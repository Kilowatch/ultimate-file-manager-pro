package za.kilowatch.ultimatefilemanager.viewer

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.util.LruCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Lightweight cached page-0 thumbnail renderer for PDF preview cards.
 * Uses Android's built-in PdfRenderer off the main thread and closes all descriptors safely.
 */
object PdfThumbnailHelper {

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
            } catch (_: java.io.IOException) {
                bitmap?.recycle()
                null
            } catch (_: SecurityException) {
                bitmap?.recycle()
                null
            } catch (_: IllegalStateException) {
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

    fun clearCache() {
        memoryCache.evictAll()
    }
}
