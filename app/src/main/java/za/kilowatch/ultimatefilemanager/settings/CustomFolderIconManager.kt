package za.kilowatch.ultimatefilemanager.settings

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.util.Log
import android.util.LruCache
import android.widget.ImageView
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.DrawableCompat
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import za.kilowatch.ultimatefilemanager.R
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import kotlin.math.min

/**
 * Display mode for per-folder custom icons.
 */
enum class FolderIconMode {
    REPLACE,
    OVERLAY_BOTTOM_RIGHT,
    CENTERED_CARD;

    companion object {
        fun fromName(raw: String?): FolderIconMode {
            if (raw.isNullOrBlank()) return CENTERED_CARD
            return entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: CENTERED_CARD
        }
    }
}

/**
 * Persisted mapping entry for a single folder.
 * [fileName] is relative to `context.filesDir/folder_icons/`.
 */
data class FolderIconEntry(
    val fileName: String,
    val mode: FolderIconMode
)

/**
 * Pure-Kotlin helpers for folder icon keys, extensions, and ICO directory parsing.
 * Kept free of Android framework/Log calls so plain JVM unit tests can exercise them directly.
 */
object FolderIconUtils {
    val SUPPORTED_EXTENSIONS: Set<String> = setOf("png", "jpg", "jpeg", "webp", "gif", "svg", "ico")
    const val MAX_ICO_BYTES = 16 * 1024 * 1024

    data class IcoEntry(
        val width: Int,
        val height: Int,
        val bitCount: Int,
        val size: Int,
        val offset: Int,
        val isPng: Boolean
    )

    fun normalizeFolderPath(path: String): String {
        val normalized = path.replace('\\', '/')
        val trimmed = normalized.trimEnd('/')
        return if (trimmed.isEmpty() && normalized.startsWith("/")) "/" else trimmed
    }

    fun localFolderKey(path: String): String = "local:${normalizeFolderPath(path)}"

    fun networkFolderKey(shareId: String, remotePath: String): String {
        val cleanShare = shareId.trim()
        val cleanPath = normalizeFolderPath(remotePath)
        return "net:$cleanShare:$cleanPath"
    }

    fun isNetworkFolderKey(folderKey: String): Boolean = folderKey.startsWith("net:")

    fun composedCacheKey(
        fileName: String,
        mode: FolderIconMode,
        isNetwork: Boolean,
        baseSignature: String,
        baseFolderTint: Int,
        sizePx: Int
    ): String = "$fileName|${mode.name}|$isNetwork|$baseSignature|$baseFolderTint|$sizePx"

    fun isSupportedExtension(ext: String): Boolean {
        return ext.lowercase().trimStart('.') in SUPPORTED_EXTENSIONS
    }

    fun isValidIconFileName(fileName: String): Boolean {
        if (fileName.isBlank()) return false
        if (fileName.contains('/') || fileName.contains('\\') || fileName.contains("..")) return false
        return fileName.endsWith(".png", ignoreCase = true)
    }

    fun readInt16Le(bytes: ByteArray, offset: Int): Int {
        if (offset < 0 || offset + 2 > bytes.size) return 0
        return (bytes[offset].toInt() and 0xFF) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 8)
    }

    fun readInt32Le(bytes: ByteArray, offset: Int): Int {
        if (offset < 0 || offset + 4 > bytes.size) return 0
        return (bytes[offset].toInt() and 0xFF) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 8) or
            ((bytes[offset + 2].toInt() and 0xFF) shl 16) or
            ((bytes[offset + 3].toInt() and 0xFF) shl 24)
    }

    /**
     * Parses the ICONDIR and ICONDIRENTRY table of an ICO byte array.
     * Returns an empty list for empty, truncated, or invalid ICO files.
     */
    fun parseIcoDirectory(bytes: ByteArray): List<IcoEntry> {
        if (bytes.size < 6 || bytes.size > MAX_ICO_BYTES) return emptyList()
        val reserved = readInt16Le(bytes, 0)
        val type = readInt16Le(bytes, 2)
        val count = readInt16Le(bytes, 4)
        if (reserved != 0 || type != 1 || count <= 0 || count > 255) return emptyList()

        val entries = mutableListOf<IcoEntry>()
        for (i in 0 until count) {
            val entryOffset = 6 + i * 16
            if (entryOffset + 16 > bytes.size) break

            val rawW = bytes[entryOffset].toInt() and 0xFF
            val rawH = bytes[entryOffset + 1].toInt() and 0xFF
            val bitCount = readInt16Le(bytes, entryOffset + 6)
            val size = readInt32Le(bytes, entryOffset + 8)
            val offset = readInt32Le(bytes, entryOffset + 12)
            if (size <= 0 || offset < 6 || offset.toLong() + size.toLong() > bytes.size.toLong()) {
                continue
            }

            val width = if (rawW == 0) 256 else rawW
            val height = if (rawH == 0) 256 else rawH
            val isPng = size >= 8 &&
                bytes[offset] == 0x89.toByte() &&
                bytes[offset + 1] == 0x50.toByte() &&
                bytes[offset + 2] == 0x4E.toByte() &&
                bytes[offset + 3] == 0x47.toByte() &&
                bytes[offset + 4] == 0x0D.toByte() &&
                bytes[offset + 5] == 0x0A.toByte() &&
                bytes[offset + 6] == 0x1A.toByte() &&
                bytes[offset + 7] == 0x0A.toByte()

            entries.add(IcoEntry(width, height, bitCount, size, offset, isPng))
        }
        return entries
    }

    /**
     * Sorts ICO entries best-first (prefers PNG frames, then largest pixel area, then highest bpp).
     */
    fun sortIcoEntriesBestFirst(entries: List<IcoEntry>): List<IcoEntry> {
        return entries.sortedWith(
            compareByDescending<IcoEntry> { if (it.isPng) 1 else 0 }
                .thenByDescending { it.width * it.height }
                .thenByDescending { it.bitCount }
        )
    }

    fun selectBestIcoEntry(entries: List<IcoEntry>): IcoEntry? {
        return sortIcoEntriesBestFirst(entries).firstOrNull()
    }
}

/**
 * Manages per-folder custom icons stored inside UFM's private app storage.
 *
 * Persistence:
 * - SharedPreferences `custom_folder_icons_prefs` -> key `folder_icon_entries` (JSON object)
 * - Images: `context.filesDir/folder_icons/f_<sha256_prefix_12>.png` (max 256x256, PNG with alpha)
 * - Relative filenames keep Settings Backup/Restore fully device-independent.
 */
object CustomFolderIconManager {

    private const val TAG = "CustomFolderIconMgr"

    const val PREFS_NAME = "custom_folder_icons_prefs"
    const val KEY_ENTRIES = "folder_icon_entries"
    const val ICON_DIR = "folder_icons"

    private const val MAX_ICON_PX = 256
    private const val MAX_SOURCE_BYTES = 25L * 1024L * 1024L
    private const val DEFAULT_COMPOSE_PX = 128

    // Byte-sized LRU caches (KB) to avoid unbounded memory growth on high-res devices.
    private const val RAW_CACHE_KB = 4 * 1024      // 4 MB
    private const val COMPOSED_CACHE_KB = 6 * 1024 // 6 MB

    private val bgScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var cachedEntries: MutableMap<String, FolderIconEntry>? = null

    private val rawBitmapCache = object : LruCache<String, Bitmap>(RAW_CACHE_KB) {
        override fun sizeOf(key: String, value: Bitmap): Int {
            return (value.allocationByteCount / 1024).coerceAtLeast(1)
        }
    }

    private val composedCache = object : LruCache<String, Bitmap>(COMPOSED_CACHE_KB) {
        override fun sizeOf(key: String, value: Bitmap): Int {
            return (value.allocationByteCount / 1024).coerceAtLeast(1)
        }
    }

    private fun iconsDir(context: Context, createIfMissing: Boolean = false): File {
        val dir = File(context.applicationContext.filesDir, ICON_DIR)
        if (createIfMissing && !dir.exists()) {
            dir.mkdirs()
        }
        return dir
    }

    private fun loadEntriesLocked(context: Context): MutableMap<String, FolderIconEntry> {
        cachedEntries?.let { return it }
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_ENTRIES, null)
        val map = mutableMapOf<String, FolderIconEntry>()
        if (!raw.isNullOrBlank()) {
            try {
                val obj = JSONObject(raw)
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val entryObj = obj.optJSONObject(key) ?: continue
                    val fileName = entryObj.optString("file", "")
                    if (!FolderIconUtils.isValidIconFileName(fileName)) continue
                    val mode = FolderIconMode.fromName(entryObj.optString("mode", ""))
                    map[key] = FolderIconEntry(fileName, mode)
                }
            } catch (e: Exception) {
                Log.w(TAG, "Failed to parse folder icon entries JSON; resetting map", e)
            }
        }
        cachedEntries = map
        return map
    }

    private fun persistEntriesLocked(context: Context, map: Map<String, FolderIconEntry>) {
        val obj = JSONObject()
        for ((key, entry) in map) {
            obj.put(
                key,
                JSONObject()
                    .put("file", entry.fileName)
                    .put("mode", entry.mode.name)
            )
        }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_ENTRIES, obj.toString())
            .apply()
    }

    fun getEntry(context: Context, folderKey: String): FolderIconEntry? {
        synchronized(this) {
            return loadEntriesLocked(context)[folderKey]
        }
    }

    fun hasAnyCustomIcon(context: Context, folderKeys: Collection<String>): Boolean {
        if (folderKeys.isEmpty()) return false
        synchronized(this) {
            val map = loadEntriesLocked(context)
            return folderKeys.any { map.containsKey(it) }
        }
    }

    fun allHaveCustomIcon(context: Context, folderKeys: Collection<String>): Boolean {
        if (folderKeys.isEmpty()) return false
        synchronized(this) {
            val map = loadEntriesLocked(context)
            return folderKeys.all { map.containsKey(it) }
        }
    }

    fun clearCache() {
        synchronized(this) {
            cachedEntries = null
            rawBitmapCache.evictAll()
            composedCache.evictAll()
        }
        IconCustomizationManager.bumpIconVersion()
    }

    fun clearComposedCache() {
        composedCache.evictAll()
    }

    /**
     * Returns the cached raw bitmap without performing any disk I/O.
     */
    fun getCachedStoredBitmap(entry: FolderIconEntry): Bitmap? {
        if (!FolderIconUtils.isValidIconFileName(entry.fileName)) return null
        return rawBitmapCache.get(entry.fileName)?.takeUnless { it.isRecycled }
    }

    /**
     * Loads the stored raw custom bitmap for [entry] from private storage (bounded & cached).
     * Call from a background thread when cache miss is possible.
     */
    fun loadStoredBitmap(context: Context, entry: FolderIconEntry): Bitmap? {
        getCachedStoredBitmap(entry)?.let { return it }
        if (!FolderIconUtils.isValidIconFileName(entry.fileName)) return null
        val file = File(iconsDir(context), entry.fileName)
        if (!file.exists()) return null
        return try {
            val bm = decodeRasterFile(file, MAX_ICON_PX)
            if (bm != null) rawBitmapCache.put(entry.fileName, bm)
            bm
        } catch (e: Exception) {
            Log.w(TAG, "Failed to load stored folder icon ${entry.fileName}", e)
            null
        }
    }

    /**
     * Safely decodes a user-selected source image file (PNG, JPG, WebP, GIF first frame, SVG, ICO)
     * on [Dispatchers.IO], bounded to [maxSizePx]. Returns `null` for empty, corrupt, or unsupported files.
     */
    suspend fun decodeSourceBitmap(
        context: Context,
        sourcePath: String,
        maxSizePx: Int = MAX_ICON_PX
    ): Bitmap? = withContext(Dispatchers.IO) {
        val file = File(sourcePath)
        if (!file.exists() || !file.isFile || file.length() <= 0L || file.length() > MAX_SOURCE_BYTES) {
            return@withContext null
        }
        val ext = file.extension.lowercase()
        if (!FolderIconUtils.isSupportedExtension(ext)) return@withContext null

        val decoded: Bitmap? = when (ext) {
            "ico" -> decodeIcoFile(file, maxSizePx) ?: decodeRasterFile(file, maxSizePx)
            "svg" -> decodeViaCoil(context, file, maxSizePx)
            else -> decodeRasterFile(file, maxSizePx) ?: decodeViaCoil(context, file, maxSizePx)
        }
        decoded?.let { scaleDownIfNeeded(it, maxSizePx, recycleSource = true) }
    }

    private suspend fun decodeViaCoil(context: Context, file: File, maxSizePx: Int): Bitmap? {
        return try {
            val loader = SingletonImageLoader.get(context.applicationContext)
            val request = ImageRequest.Builder(context.applicationContext)
                .data(file)
                .size(maxSizePx)
                .allowHardware(false)
                .build()
            val result = loader.execute(request)
            if (result is SuccessResult) {
                val bm = result.image.toBitmap()
                if (bm.width > 0 && bm.height > 0) bm else null
            } else {
                null
            }
        } catch (e: Exception) {
            Log.w(TAG, "Coil failed to decode folder icon ${file.name}", e)
            null
        }
    }

    private fun computeSampleSize(width: Int, height: Int, maxSizePx: Int): Int {
        var sample = 1
        while (width / sample > maxSizePx * 2 || height / sample > maxSizePx * 2) {
            sample *= 2
        }
        return sample
    }

    private fun decodeRasterFile(file: File, maxSizePx: Int): Bitmap? {
        return try {
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, opts)
            if (opts.outWidth <= 0 || opts.outHeight <= 0) return null
            opts.inSampleSize = computeSampleSize(opts.outWidth, opts.outHeight, maxSizePx)
            opts.inJustDecodeBounds = false
            opts.inPreferredConfig = Bitmap.Config.ARGB_8888
            BitmapFactory.decodeFile(file.absolutePath, opts)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to decode raster folder icon ${file.name}", e)
            null
        }
    }

    private fun decodeIcoFile(file: File, maxSizePx: Int): Bitmap? {
        if (file.length() > FolderIconUtils.MAX_ICO_BYTES) return null
        return try {
            val bytes = file.readBytes()
            val entries = FolderIconUtils.sortIcoEntriesBestFirst(FolderIconUtils.parseIcoDirectory(bytes))
            for (entry in entries) {
                val decoded = if (entry.isPng) {
                    decodePngBytes(bytes, entry.offset, entry.size, maxSizePx)
                } else {
                    decodeIcoDibFrame(bytes, entry.offset, entry.size)
                }
                if (decoded != null) return decoded
            }
            null
        } catch (e: Exception) {
            Log.w(TAG, "Failed to decode ICO folder icon ${file.name}", e)
            null
        }
    }

    private fun decodePngBytes(bytes: ByteArray, offset: Int, length: Int, maxSizePx: Int): Bitmap? {
        return try {
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, offset, length, opts)
            if (opts.outWidth <= 0 || opts.outHeight <= 0) return null
            opts.inSampleSize = computeSampleSize(opts.outWidth, opts.outHeight, maxSizePx)
            opts.inJustDecodeBounds = false
            opts.inPreferredConfig = Bitmap.Config.ARGB_8888
            BitmapFactory.decodeByteArray(bytes, offset, length, opts)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to decode embedded PNG frame in ICO", e)
            null
        }
    }

    /**
     * Decodes uncompressed 24-bit or 32-bit DIB (BITMAPINFOHEADER) ICO frames.
     */
    private fun decodeIcoDibFrame(bytes: ByteArray, frameOffset: Int, frameLength: Int): Bitmap? {
        if (frameLength < 40 || frameOffset < 0 || frameOffset + frameLength > bytes.size) return null
        val headerSize = FolderIconUtils.readInt32Le(bytes, frameOffset)
        if (headerSize < 40 || headerSize > frameLength) return null
        val width = FolderIconUtils.readInt32Le(bytes, frameOffset + 4)
        val rawHeight = FolderIconUtils.readInt32Le(bytes, frameOffset + 8)
        // ICO DIB height stores XOR + AND masks combined and must be a positive even value.
        if (rawHeight <= 0 || rawHeight % 2 != 0) return null
        val height = rawHeight / 2
        val bitCount = FolderIconUtils.readInt16Le(bytes, frameOffset + 14)
        val compression = FolderIconUtils.readInt32Le(bytes, frameOffset + 16)
        if (width <= 0 || width > 512 || height <= 0 || height > 512) return null
        if (compression != 0 || (bitCount != 24 && bitCount != 32)) return null

        val bytesPerPixel = bitCount / 8
        val xorRowBytes = ((width * bitCount + 31) / 32) * 4
        val xorOffset = frameOffset + headerSize
        val xorSize = xorRowBytes * height
        if (xorOffset + xorSize > frameOffset + frameLength) return null

        val andRowBytes = ((width + 31) / 32) * 4
        val andOffset = xorOffset + xorSize
        val hasAndMask = andOffset + andRowBytes * height <= frameOffset + frameLength

        val pixels = IntArray(width * height)
        var anyNonZeroAlpha = false
        for (row in 0 until height) {
            val srcY = height - 1 - row // bottom-up DIB
            val rowStart = xorOffset + srcY * xorRowBytes
            for (col in 0 until width) {
                val p = rowStart + col * bytesPerPixel
                val b = bytes[p].toInt() and 0xFF
                val g = bytes[p + 1].toInt() and 0xFF
                val r = bytes[p + 2].toInt() and 0xFF
                val a = if (bitCount == 32) {
                    val rawA = bytes[p + 3].toInt() and 0xFF
                    if (rawA != 0) anyNonZeroAlpha = true
                    rawA
                } else {
                    255
                }
                pixels[row * width + col] = Color.argb(a, r, g, b)
            }
        }
        if ((bitCount == 24 || !anyNonZeroAlpha) && hasAndMask) {
            for (row in 0 until height) {
                val srcY = height - 1 - row
                val maskRowStart = andOffset + srcY * andRowBytes
                for (col in 0 until width) {
                    val maskByte = bytes[maskRowStart + (col / 8)].toInt() and 0xFF
                    val bit = (maskByte shr (7 - (col % 8))) and 1
                    val px = pixels[row * width + col]
                    pixels[row * width + col] = if (bit == 1) {
                        Color.TRANSPARENT
                    } else {
                        Color.argb(255, Color.red(px), Color.green(px), Color.blue(px))
                    }
                }
            }
        }
        return Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
    }

    private fun scaleDownIfNeeded(source: Bitmap, maxSizePx: Int, recycleSource: Boolean = false): Bitmap {
        val maxDim = maxOf(source.width, source.height)
        if (maxDim <= maxSizePx) return source
        val scale = maxSizePx.toFloat() / maxDim.toFloat()
        val targetW = (source.width * scale).toInt().coerceAtLeast(1)
        val targetH = (source.height * scale).toInt().coerceAtLeast(1)
        val scaled = Bitmap.createScaledBitmap(source, targetW, targetH, true)
        if (recycleSource && scaled !== source && !source.isRecycled) {
            source.recycle()
        }
        return scaled
    }

    /**
     * Saves [sourceBitmap] as a deduplicated PNG in private storage and assigns it to all [folderKeys].
     * Runs disk I/O and PNG compression on [Dispatchers.IO].
     */
    suspend fun saveAndApply(
        context: Context,
        folderKeys: Collection<String>,
        sourceBitmap: Bitmap,
        mode: FolderIconMode
    ): Boolean = withContext(Dispatchers.IO) {
        if (folderKeys.isEmpty()) return@withContext false
        val appCtx = context.applicationContext
        val bounded = scaleDownIfNeeded(sourceBitmap, MAX_ICON_PX)
        val baos = ByteArrayOutputStream()
        if (!bounded.compress(Bitmap.CompressFormat.PNG, 100, baos)) {
            Log.w(TAG, "PNG compression returned false for custom folder icon")
            return@withContext false
        }
        val bytes = baos.toByteArray()
        val fileName = "f_${sha256Prefix12(bytes)}.png"
        val dir = iconsDir(appCtx, createIfMissing = true)
        val finalFile = File(dir, fileName)

        if (!finalFile.exists()) {
            val tmpFile = File(dir, ".tmp_${System.nanoTime()}.png")
            try {
                FileOutputStream(tmpFile).use { out ->
                    out.write(bytes)
                    out.flush()
                }
                if (!tmpFile.renameTo(finalFile)) {
                    // Fallback copy if rename fails across storage edge cases
                    tmpFile.copyTo(finalFile, overwrite = true)
                }
                if (!finalFile.exists() || finalFile.length() == 0L) {
                    Log.w(TAG, "Failed to persist custom folder icon file $fileName")
                    return@withContext false
                }
            } catch (e: Exception) {
                Log.w(TAG, "Error writing custom folder icon $fileName", e)
                return@withContext false
            } finally {
                if (tmpFile.exists()) tmpFile.delete()
            }
        }

        val referencedSnapshot: Set<String>
        synchronized(this@CustomFolderIconManager) {
            val map = loadEntriesLocked(appCtx)
            val entry = FolderIconEntry(fileName, mode)
            for (key in folderKeys) {
                map[key] = entry
            }
            persistEntriesLocked(appCtx, map)
            rawBitmapCache.put(fileName, bounded)
            composedCache.evictAll()
            referencedSnapshot = map.values.mapTo(mutableSetOf()) { it.fileName }
        }
        IconCustomizationManager.bumpIconVersion()
        cleanupOrphanedFiles(appCtx, referencedSnapshot)
        true
    }

    /**
     * Updates the display mode for already-customized folders in [folderKeys] without re-picking an image.
     */
    fun updateMode(
        context: Context,
        folderKeys: Collection<String>,
        mode: FolderIconMode
    ): Int {
        if (folderKeys.isEmpty()) return 0
        val updatedCount: Int
        synchronized(this) {
            val map = loadEntriesLocked(context)
            var updated = 0
            for (key in folderKeys) {
                val existing = map[key] ?: continue
                map[key] = existing.copy(mode = mode)
                updated++
            }
            if (updated > 0) {
                persistEntriesLocked(context, map)
                composedCache.evictAll()
            }
            updatedCount = updated
        }
        if (updatedCount > 0) {
            IconCustomizationManager.bumpIconVersion()
        }
        return updatedCount
    }

    /**
     * Removes custom icon mappings for [folderKeys] and deletes any unreferenced PNG files on [Dispatchers.IO].
     */
    suspend fun resetFolders(context: Context, folderKeys: Collection<String>) = withContext(Dispatchers.IO) {
        if (folderKeys.isEmpty()) return@withContext
        val appCtx = context.applicationContext
        val referencedSnapshot: Set<String>?
        synchronized(this@CustomFolderIconManager) {
            val map = loadEntriesLocked(appCtx)
            var changed = false
            for (key in folderKeys) {
                if (map.remove(key) != null) changed = true
            }
            if (changed) {
                persistEntriesLocked(appCtx, map)
                composedCache.evictAll()
                referencedSnapshot = map.values.mapTo(mutableSetOf()) { it.fileName }
            } else {
                referencedSnapshot = null
            }
        }
        if (referencedSnapshot != null) {
            IconCustomizationManager.bumpIconVersion()
            cleanupOrphanedFiles(appCtx, referencedSnapshot)
        }
    }

    private fun cleanupOrphanedFiles(context: Context, referenced: Set<String>) {
        val dir = iconsDir(context)
        if (!dir.exists() || !dir.isDirectory) return
        dir.listFiles { f -> f.isFile && f.extension.equals("png", ignoreCase = true) }?.forEach { file ->
            if (file.name !in referenced && !file.name.startsWith(".tmp_")) {
                rawBitmapCache.remove(file.name)
                file.delete()
            }
        }
    }

    private fun sha256Prefix12(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        val sb = StringBuilder(12)
        for (i in 0 until 6) {
            sb.append("%02x".format(digest[i]))
        }
        return sb.toString()
    }

    /**
     * Composes the final folder icon bitmap for the given [mode], [baseFolderTint], and [isNetwork].
     */
    fun composeBitmap(
        context: Context,
        customBitmap: Bitmap,
        mode: FolderIconMode,
        baseFolderTint: Int,
        sizePx: Int = DEFAULT_COMPOSE_PX,
        isNetwork: Boolean = false
    ): Bitmap {
        val baseIcon = if (mode == FolderIconMode.REPLACE) {
            null
        } else {
            IconCustomizationManager.resolveFolderBaseIcon(context, isNetwork)
        }
        return composeBitmapWithBase(context, customBitmap, mode, baseFolderTint, sizePx, baseIcon)
    }

    private fun composeBitmapWithBase(
        context: Context,
        customBitmap: Bitmap,
        mode: FolderIconMode,
        baseFolderTint: Int,
        sizePx: Int,
        baseIcon: FolderBaseIcon?
    ): Bitmap {
        val output = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

        when (mode) {
            FolderIconMode.REPLACE -> {
                drawBitmapFitCenter(canvas, customBitmap, RectF(0f, 0f, sizePx.toFloat(), sizePx.toFloat()), paint)
            }

            FolderIconMode.OVERLAY_BOTTOM_RIGHT -> {
                drawStandardFolder(context, canvas, baseFolderTint, sizePx, baseIcon, paint)
                val badgeSize = sizePx * 0.48f
                val badgeLeft = sizePx - badgeSize - sizePx * 0.02f
                val badgeTop = sizePx - badgeSize - sizePx * 0.04f
                val badgeRect = RectF(badgeLeft, badgeTop, badgeLeft + badgeSize, badgeTop + badgeSize)
                val corner = badgeSize * 0.22f

                val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.argb(110, 0, 0, 0)
                }
                val shadowRect = RectF(badgeRect).apply { offset(0f, sizePx * 0.015f) }
                canvas.drawRoundRect(shadowRect, corner, corner, shadowPaint)

                val backingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.argb(235, 255, 255, 255)
                }
                canvas.drawRoundRect(badgeRect, corner, corner, backingPaint)

                val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    strokeWidth = (sizePx * 0.018f).coerceAtLeast(1f)
                    color = Color.argb(90, 0, 0, 0)
                }
                canvas.drawRoundRect(badgeRect, corner, corner, strokePaint)

                val inset = badgeSize * 0.12f
                val innerRect = RectF(
                    badgeRect.left + inset,
                    badgeRect.top + inset,
                    badgeRect.right - inset,
                    badgeRect.bottom - inset
                )
                drawBitmapFitCenter(canvas, customBitmap, innerRect, paint)
            }

            FolderIconMode.CENTERED_CARD -> {
                drawStandardFolder(context, canvas, baseFolderTint, sizePx, baseIcon, paint)

                // Match images/a.jpeg: centered white front card with an offset, softer backing card
                // peeking out behind its top-right corner on the folder body.
                val bodyCenterY = sizePx * 0.56f
                val cardSize = sizePx * 0.39f
                val cardRadius = (sizePx * 0.025f).coerceAtLeast(1.5f)
                val offsetX = sizePx * 0.075f
                val offsetY = -sizePx * 0.065f

                val frontLeft = (sizePx - cardSize) / 2f - sizePx * 0.025f
                val frontTop = bodyCenterY - cardSize / 2f + sizePx * 0.02f
                val backRect = RectF(
                    frontLeft + offsetX,
                    frontTop + offsetY,
                    frontLeft + offsetX + cardSize,
                    frontTop + offsetY + cardSize
                )
                val backPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.argb(185, 230, 240, 255)
                }
                val cardStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    strokeWidth = (sizePx * 0.012f).coerceAtLeast(1f)
                    color = Color.argb(75, 40, 55, 80)
                }
                canvas.drawRoundRect(backRect, cardRadius, cardRadius, backPaint)
                canvas.drawRoundRect(backRect, cardRadius, cardRadius, cardStroke)

                val frontRect = RectF(frontLeft, frontTop, frontLeft + cardSize, frontTop + cardSize)
                val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.argb(65, 0, 0, 0)
                }
                val shadowRect = RectF(frontRect).apply { offset(0f, sizePx * 0.014f) }
                canvas.drawRoundRect(shadowRect, cardRadius, cardRadius, shadowPaint)

                val frontPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.WHITE
                }
                canvas.drawRoundRect(frontRect, cardRadius, cardRadius, frontPaint)
                canvas.drawRoundRect(frontRect, cardRadius, cardRadius, cardStroke)

                val pad = cardSize * 0.11f
                val innerRect = RectF(
                    frontRect.left + pad,
                    frontRect.top + pad,
                    frontRect.right - pad,
                    frontRect.bottom - pad
                )
                drawBitmapFitCenter(canvas, customBitmap, innerRect, paint)
            }
        }
        return output
    }

    private fun drawStandardFolder(
        context: Context,
        canvas: Canvas,
        tintColor: Int,
        sizePx: Int,
        baseIcon: FolderBaseIcon?,
        paint: Paint
    ) {
        when (val base = baseIcon ?: FolderBaseIcon.BuiltinDrawable(R.drawable.ic_folder, true, "default")) {
            is FolderBaseIcon.CustomBitmap -> {
                // Keep full-color custom folder bitmaps (e.g. yellow 3D folder) untinted.
                drawBitmapFitCenter(canvas, base.bitmap, RectF(0f, 0f, sizePx.toFloat(), sizePx.toFloat()), paint)
            }
            is FolderBaseIcon.BuiltinDrawable -> {
                val raw: Drawable? = ContextCompat.getDrawable(context, base.resId)?.mutate()
                if (raw == null) return
                val wrapped = DrawableCompat.wrap(raw)
                if (base.shouldTint) {
                    DrawableCompat.setTint(wrapped, tintColor)
                    DrawableCompat.setTintMode(wrapped, PorterDuff.Mode.SRC_IN)
                }
                wrapped.setBounds(0, 0, sizePx, sizePx)
                wrapped.draw(canvas)
            }
        }
    }

    private fun drawBitmapFitCenter(canvas: Canvas, bitmap: Bitmap, target: RectF, paint: Paint) {
        if (bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) return
        val scale = min(target.width() / bitmap.width.toFloat(), target.height() / bitmap.height.toFloat())
        val drawW = bitmap.width * scale
        val drawH = bitmap.height * scale
        val left = target.left + (target.width() - drawW) / 2f
        val top = target.top + (target.height() - drawH) / 2f
        val src = Rect(0, 0, bitmap.width, bitmap.height)
        val dst = RectF(left, top, left + drawW, top + drawH)
        canvas.drawBitmap(bitmap, src, dst, paint)
    }

    private fun getCachedComposedBitmap(
        context: Context,
        entry: FolderIconEntry,
        baseFolderTint: Int,
        sizePx: Int = DEFAULT_COMPOSE_PX,
        isNetwork: Boolean = false
    ): Bitmap? {
        val baseSig = if (entry.mode == FolderIconMode.REPLACE) {
            "replace"
        } else {
            IconCustomizationManager.getFolderIconCacheSignature(context, isNetwork)
        }
        val cacheKey = FolderIconUtils.composedCacheKey(
            fileName = entry.fileName,
            mode = entry.mode,
            isNetwork = isNetwork,
            baseSignature = baseSig,
            baseFolderTint = baseFolderTint,
            sizePx = sizePx
        )
        return composedCache.get(cacheKey)?.takeUnless { it.isRecycled }
    }

    /**
     * Gets or builds a composed bitmap for [entry], [baseFolderTint], and [isNetwork]
     * (must run on background thread on cache miss).
     */
    fun getComposedBitmap(
        context: Context,
        entry: FolderIconEntry,
        baseFolderTint: Int,
        sizePx: Int = DEFAULT_COMPOSE_PX,
        isNetwork: Boolean = false
    ): Bitmap? {
        getCachedComposedBitmap(context, entry, baseFolderTint, sizePx, isNetwork)?.let { return it }
        val versionBefore = IconCustomizationManager.currentIconVersion()
        val raw = loadStoredBitmap(context, entry) ?: return null
        val baseIcon = if (entry.mode == FolderIconMode.REPLACE) {
            null
        } else {
            IconCustomizationManager.resolveFolderBaseIcon(context, isNetwork)
        }
        val composed = composeBitmapWithBase(context, raw, entry.mode, baseFolderTint, sizePx, baseIcon)
        val actualSig = baseIcon?.signature ?: "replace"
        val cacheKey = FolderIconUtils.composedCacheKey(
            fileName = entry.fileName,
            mode = entry.mode,
            isNetwork = isNetwork,
            baseSignature = actualSig,
            baseFolderTint = baseFolderTint,
            sizePx = sizePx
        )
        // Guard against TOCTOU race: only cache if global/custom icons did not change mid-composition.
        if (IconCustomizationManager.currentIconVersion() == versionBefore) {
            composedCache.put(cacheKey, composed)
        }
        return composed
    }

    /**
     * Applies a custom folder icon to [imageView] if [folderKey] has one.
     * On cache hit, binds synchronously. On cache miss, displays [fallbackApply] immediately and
     * decodes/composes asynchronously on [Dispatchers.IO] without blocking RecyclerView scroll.
     *
     * Returns `true` if a custom folder icon mapping exists for [folderKey], `false` otherwise.
     */
    fun applyToImageView(
        context: Context,
        imageView: ImageView,
        folderKey: String,
        baseFolderTint: Int,
        fallbackApply: () -> Unit
    ): Boolean {
        val entry = getEntry(context, folderKey)
        if (entry == null) {
            imageView.setTag(R.id.tag_custom_folder_icon, false)
            imageView.setTag(R.id.tag_custom_folder_key, null)
            imageView.setTag(R.id.tag_custom_folder_tint, null)
            fallbackApply()
            return false
        }

        val isNetwork = FolderIconUtils.isNetworkFolderKey(folderKey)
        val requestVersion = IconCustomizationManager.currentIconVersion()
        imageView.setTag(R.id.tag_custom_folder_icon, true)
        imageView.setTag(R.id.tag_custom_folder_key, folderKey)
        imageView.setTag(R.id.tag_custom_folder_tint, baseFolderTint)

        val cached = getCachedComposedBitmap(context, entry, baseFolderTint, isNetwork = isNetwork)
        if (cached != null) {
            imageView.imageTintList = null
            imageView.scaleType = ImageView.ScaleType.FIT_CENTER
            imageView.setImageBitmap(cached)
            return true
        }

        // Cache miss: show fallback immediately and load/compose off the main thread.
        fallbackApply()
        val appCtx = context.applicationContext
        bgScope.launch {
            val composed = getComposedBitmap(appCtx, entry, baseFolderTint, isNetwork = isNetwork) ?: return@launch
            withContext(Dispatchers.Main) {
                if (IconCustomizationManager.currentIconVersion() == requestVersion &&
                    imageView.getTag(R.id.tag_custom_folder_key) == folderKey &&
                    imageView.getTag(R.id.tag_custom_folder_tint) == baseFolderTint
                ) {
                    imageView.imageTintList = null
                    imageView.scaleType = ImageView.ScaleType.FIT_CENTER
                    imageView.setImageBitmap(composed)
                }
            }
        }
        return true
    }

    /**
     * Re-applies the custom folder icon on TV focus changes so the base folder silhouette
     * uses [focusTint] (dark on yellow focus) for tintable vectors while keeping full-color
     * custom folder bitmaps and custom badge images crisp and untinted.
     * For [FolderIconMode.REPLACE], leaves the icon completely untinted.
     */
    fun applyTvFocusState(
        context: Context,
        imageView: ImageView,
        folderKey: String,
        isFocused: Boolean,
        normalTint: Int,
        focusTint: Int
    ) {
        val entry = getEntry(context, folderKey) ?: return
        if (entry.mode == FolderIconMode.REPLACE) {
            imageView.imageTintList = null
            return
        }
        val isNetwork = FolderIconUtils.isNetworkFolderKey(folderKey)
        val requestVersion = IconCustomizationManager.currentIconVersion()
        val tint = if (isFocused) focusTint else normalTint
        imageView.setTag(R.id.tag_custom_folder_tint, tint)
        val cached = getCachedComposedBitmap(context, entry, tint, isNetwork = isNetwork)
        if (cached != null) {
            imageView.imageTintList = null
            imageView.setImageBitmap(cached)
            return
        }
        val appCtx = context.applicationContext
        bgScope.launch {
            val composed = getComposedBitmap(appCtx, entry, tint, isNetwork = isNetwork) ?: return@launch
            withContext(Dispatchers.Main) {
                if (IconCustomizationManager.currentIconVersion() == requestVersion &&
                    imageView.getTag(R.id.tag_custom_folder_key) == folderKey &&
                    imageView.getTag(R.id.tag_custom_folder_tint) == tint
                ) {
                    imageView.imageTintList = null
                    imageView.setImageBitmap(composed)
                }
            }
        }
    }
}
