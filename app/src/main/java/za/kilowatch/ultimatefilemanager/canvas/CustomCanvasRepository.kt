package za.kilowatch.ultimatefilemanager.canvas

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

/**
 * Persistence and downscaled asset manager for the mobile-only Custom Canvas.
 * Stores JSON state in SharedPreferences("custom_canvas_prefs") and image assets in
 * context.filesDir/canvas_assets/ (integrated with SettingsBackupManager).
 */
object CustomCanvasRepository {

    const val PREFS_NAME = "custom_canvas_prefs"
    const val ASSETS_DIR_NAME = "canvas_assets"
    private const val KEY_CANVAS_STATE = "canvas_state_json"
    private const val KEY_PREVIOUS_SNAPSHOT = "canvas_previous_snapshot_json"

    const val MAX_WALLPAPER_EDGE_PX = 1920
    const val MAX_COVER_EDGE_PX = 1024
    const val MAX_ASSET_FILE_BYTES = 8 * 1024 * 1024 // 8 MB

    private const val TAG = "CustomCanvasRepo"

    @Volatile
    private var cachedState: CanvasState? = null

    fun assetsDir(context: Context): File {
        val dir = File(context.applicationContext.filesDir, ASSETS_DIR_NAME)
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    fun getAssetFile(context: Context, assetName: String?): File? {
        if (assetName.isNullOrBlank() || !isSafeAssetName(assetName)) return null
        val dir = assetsDir(context)
        val file = File(dir, assetName)
        return try {
            val canonicalDir = dir.canonicalPath + File.separator
            if (file.canonicalPath.startsWith(canonicalDir) && file.exists() && file.isFile) {
                file
            } else {
                null
            }
        } catch (_: java.io.IOException) {
            null
        } catch (_: SecurityException) {
            null
        }
    }

    fun hasSavedState(context: Context): Boolean {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return !prefs.getString(KEY_CANVAS_STATE, null).isNullOrBlank()
    }

    fun loadOrCreateDefault(context: Context): CanvasState = synchronized(this) {
        cachedState?.let { return it }
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_CANVAS_STATE, null)
        val loaded = if (!raw.isNullOrBlank()) {
            try {
                CanvasState.fromJson(JSONObject(raw))
            } catch (e: JSONException) {
                Log.w(TAG, "Corrupt canvas state JSON, rebuilding default", e)
                null
            }
        } else {
            null
        }
        val rawState = loaded ?: CanvasDefaults.buildStarterState(context).also {
            save(context, it)
        }
        // Seamless migration: upgrade any legacy starter_tile_<removableStorageId> to a full STORAGE_BAR card
        val migratedCards = rawState.cards.map { card ->
            if (card.type == CanvasCardType.MAIN_MENU_TILE && card.id.startsWith("starter_tile_")) {
                val matched = za.kilowatch.ultimatefilemanager.storage.StorageBrowserActivity
                    .buildAllKnownTiles(context)
                    .firstOrNull { it.id == card.tileId && it.isActualStorage && it.mountPath.isNotBlank() }
                if (matched != null) {
                    card.copy(
                        type = CanvasCardType.STORAGE_BAR,
                        storageId = matched.id,
                        storageMountPath = matched.mountPath,
                        spanX = maxOf(card.spanX, 4),
                        spanY = 1
                    )
                } else card
            } else card
        }
        val state = if (migratedCards != rawState.cards) {
            rawState.copy(cards = migratedCards).also { save(context, it) }
        } else {
            rawState
        }
        cachedState = state
        return state
    }

    fun save(context: Context, state: CanvasState) {
        val normalized = state.copy(cards = CanvasGridLayoutEngine.reindex(state.cards))
        cachedState = normalized
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_CANVAS_STATE, normalized.toJson().toString())
            .apply()
    }

    fun invalidateCache() {
        cachedState = null
    }

    fun savePreviousSnapshot(context: Context, state: CanvasState) {
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_PREVIOUS_SNAPSHOT, state.toJson().toString())
            .apply()
    }

    fun consumePreviousSnapshot(context: Context): CanvasState? {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_PREVIOUS_SNAPSHOT, null) ?: return null
        prefs.edit().remove(KEY_PREVIOUS_SNAPSHOT).apply()
        return try {
            CanvasState.fromJson(JSONObject(raw))
        } catch (_: JSONException) {
            null
        }
    }

    /**
     * Copies and downscales an image from [uri] into filesDir/canvas_assets/ off the main thread.
     * Returns the safe asset filename on success, or null on failure.
     */
    suspend fun saveAssetFromUri(
        context: Context,
        uri: Uri,
        prefix: String,
        maxEdgePx: Int
    ): String? = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        val bytes = decodeAndCompress(appCtx, uri, maxEdgePx) ?: return@withContext null
        saveAssetBytes(appCtx, bytes, prefix, "webp")
    }

    /**
     * Safely writes validated raw image bytes into filesDir/canvas_assets/ atomically.
     */
    suspend fun saveAssetBytes(
        context: Context,
        bytes: ByteArray,
        prefix: String,
        extension: String = "webp"
    ): String? = withContext(Dispatchers.IO) {
        if (bytes.isEmpty() || bytes.size > MAX_ASSET_FILE_BYTES) return@withContext null
        val safePrefix = prefix.filter { it.isLetterOrDigit() || it == '_' || it == '-' }.take(24).ifBlank { "asset" }
        val safeExt = when (extension.lowercase()) {
            "png", "jpg", "jpeg", "webp" -> extension.lowercase()
            else -> "webp"
        }
        val fileName = "${safePrefix}_${UUID.randomUUID().toString().take(8)}.$safeExt"
        val dir = assetsDir(context)
        val dest = File(dir, fileName)
        val tmp = File(dir, "$fileName.tmp")
        try {
            FileOutputStream(tmp).use { it.write(bytes) }
            if (dest.exists()) dest.delete()
            if (!tmp.renameTo(dest)) {
                tmp.copyTo(dest, overwrite = true)
                tmp.delete()
            }
            fileName
        } catch (e: Exception) {
            Log.w(TAG, "Failed saving canvas asset", e)
            tmp.delete()
            null
        }
    }

    suspend fun readAssetBytes(context: Context, assetName: String?): ByteArray? =
        withContext(Dispatchers.IO) {
            val file = getAssetFile(context, assetName) ?: return@withContext null
            if (file.length() > MAX_ASSET_FILE_BYTES) return@withContext null
            try {
                file.readBytes()
            } catch (_: java.io.IOException) {
                null
            } catch (_: SecurityException) {
                null
            }
        }

    /**
     * Removes unreferenced asset files from filesDir/canvas_assets/ to avoid disk bloat.
     * Pass [states] containing current state AND any Undo/Redo states so Undo never breaks.
     */
    suspend fun cleanupUnusedAssets(context: Context, states: List<CanvasState>) = withContext(Dispatchers.IO) {
        val referenced = mutableSetOf<String>()
        for (st in states) {
            st.wallpaper.assetFileName?.let { referenced.add(it) }
            for (card in st.cards) {
                card.override?.coverAssetName?.let { referenced.add(it) }
            }
        }
        val dir = assetsDir(context)
        val files = dir.listFiles() ?: return@withContext
        for (file in files) {
            if (file.isFile && !file.name.endsWith(".tmp") && file.name !in referenced) {
                file.delete()
            }
        }
    }

    private fun openStream(context: Context, uri: Uri): java.io.InputStream? {
        return if (uri.scheme == "file" && !uri.path.isNullOrBlank()) {
            val f = File(uri.path!!)
            if (f.exists() && f.isFile) java.io.FileInputStream(f) else null
        } else {
            context.contentResolver.openInputStream(uri)
        }
    }

    private fun decodeAndCompress(context: Context, uri: Uri, maxEdgePx: Int): ByteArray? {
        if (maxEdgePx <= 0) return null
        return try {
            val decoded: Bitmap? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                try {
                    val src = if (uri.scheme == "file" && !uri.path.isNullOrBlank()) {
                        android.graphics.ImageDecoder.createSource(File(uri.path!!))
                    } else {
                        android.graphics.ImageDecoder.createSource(context.contentResolver, uri)
                    }
                    android.graphics.ImageDecoder.decodeBitmap(src) { decoder, info, _ ->
                        decoder.allocator = android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE
                        val maxDim = maxOf(info.size.width, info.size.height)
                        if (maxDim > maxEdgePx) {
                            val ratio = maxEdgePx.toFloat() / maxDim.toFloat()
                            decoder.setTargetSize(
                                (info.size.width * ratio).toInt().coerceAtLeast(1),
                                (info.size.height * ratio).toInt().coerceAtLeast(1)
                            )
                        }
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "ImageDecoder failed, falling back to BitmapFactory", e)
                    decodeWithBitmapFactory(context, uri, maxEdgePx)
                }
            } else {
                decodeWithBitmapFactory(context, uri, maxEdgePx)
            }

            if (decoded == null) return null

            val out = ByteArrayOutputStream()
            var scaled: Bitmap? = null
            try {
                val maxDim = maxOf(decoded.width, decoded.height)
                scaled = if (maxDim > maxEdgePx) {
                    val ratio = maxEdgePx.toFloat() / maxDim.toFloat()
                    val nw = (decoded.width * ratio).toInt().coerceAtLeast(1)
                    val nh = (decoded.height * ratio).toInt().coerceAtLeast(1)
                    Bitmap.createScaledBitmap(decoded, nw, nh, true)
                } else {
                    decoded
                }
                val webpFormat = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    Bitmap.CompressFormat.WEBP_LOSSY
                } else {
                    @Suppress("DEPRECATION")
                    Bitmap.CompressFormat.WEBP
                }
                if (!scaled.compress(webpFormat, 84, out)) {
                    out.reset()
                    if (!scaled.compress(Bitmap.CompressFormat.JPEG, 88, out)) return null
                }
            } finally {
                if (scaled != null && scaled !== decoded) scaled.recycle()
                decoded.recycle()
            }
            out.toByteArray()
        } catch (e: java.io.IOException) {
            Log.w(TAG, "Failed decoding image from URI", e)
            null
        } catch (e: SecurityException) {
            Log.w(TAG, "Permission denied decoding image from URI", e)
            null
        } catch (e: IllegalArgumentException) {
            Log.w(TAG, "Invalid image argument decoding URI", e)
            null
        }
    }

    private fun decodeWithBitmapFactory(context: Context, uri: Uri, maxEdgePx: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        openStream(context, uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, bounds)
        } ?: return null
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        var sampleSize = 1
        val w = bounds.outWidth
        val h = bounds.outHeight
        while (maxOf(w, h) / sampleSize > maxEdgePx * 2) {
            sampleSize *= 2
        }

        val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
        return openStream(context, uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, decodeOpts)
        }
    }
}
