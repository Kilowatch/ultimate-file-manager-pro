package za.kilowatch.ultimatefilemanager.viewer

import android.content.Context
import org.json.JSONObject
import za.kilowatch.ultimatefilemanager.settings.FontSizeHelper
import java.io.File
import java.security.MessageDigest

/**
 * Persists EPUB reader display settings (Font Size, Reading Theme) and per-book reading
 * positions (chapter index + scroll ratio) in `epub_reader_prefs`.
 *
 * Registered in [za.kilowatch.ultimatefilemanager.settings.SettingsBackupManager].
 */
object EpubPreferencesManager {

    const val PREFS_NAME = "epub_reader_prefs"

    private const val KEY_FONT_SIZE = "font_size"
    private const val KEY_READING_THEME = "reading_theme"
    private const val KEY_POSITIONS = "reading_positions"
    private const val MAX_SAVED_BOOKS = 200
    private val HEX_LOWER = "0123456789abcdef".toCharArray()

    enum class FontSize(val id: Int, val px: Int) {
        SMALL(0, 14),
        NORMAL(1, 17),
        LARGE(2, 21),
        XLARGE(3, 26);

        companion object {
            fun fromId(id: Int): FontSize = entries.firstOrNull { it.id == id } ?: NORMAL
        }
    }

    enum class ReadingTheme(val id: Int) {
        SYSTEM(0),
        LIGHT(1),
        SEPIA(2),
        DARK(3);

        companion object {
            fun fromId(id: Int): ReadingTheme = entries.firstOrNull { it.id == id } ?: SYSTEM
        }
    }

    data class ReadingPosition(
        val chapterIndex: Int,
        val scrollRatio: Float
    )

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun getFontSize(context: Context): FontSize {
        val p = prefs(context)
        if (!p.contains(KEY_FONT_SIZE)) {
            return when (FontSizeHelper.getSavedSize(context)) {
                FontSizeHelper.FONT_SMALL -> FontSize.SMALL
                FontSizeHelper.FONT_LARGE -> FontSize.LARGE
                else -> FontSize.NORMAL
            }
        }
        return FontSize.fromId(p.getInt(KEY_FONT_SIZE, FontSize.NORMAL.id))
    }

    fun setFontSize(context: Context, size: FontSize) {
        prefs(context).edit().putInt(KEY_FONT_SIZE, size.id).apply()
    }

    fun getReadingTheme(context: Context): ReadingTheme {
        val id = prefs(context).getInt(KEY_READING_THEME, ReadingTheme.SYSTEM.id)
        return ReadingTheme.fromId(id)
    }

    fun setReadingTheme(context: Context, theme: ReadingTheme) {
        prefs(context).edit().putInt(KEY_READING_THEME, theme.id).apply()
    }

    /**
     * Builds a stable identifier for a book across Local, SAF, and Network/Cloud cached opens.
     * Network/Cloud files are cached as `ufm_open_<name>`, so we strip that prefix and pair with
     * file size for stable matching across sessions.
     */
    fun buildBookKey(filePath: String, contentUri: String?, fileSize: Long): String {
        val file = File(filePath)
        val rawId = when {
            file.name.startsWith("ufm_open_") -> {
                val cleanName = file.name.removePrefix("ufm_open_")
                "net:$cleanName:$fileSize"
            }
            !contentUri.isNullOrBlank() -> "uri:$contentUri"
            else -> "path:${file.absolutePath}"
        }
        return sha256Hex(rawId).take(24)
    }

    fun getPosition(context: Context, bookKey: String): ReadingPosition? {
        val jsonStr = prefs(context).getString(KEY_POSITIONS, null) ?: return null
        return try {
            val root = JSONObject(jsonStr)
            val entry = root.optJSONObject(bookKey) ?: return null
            val chapter = entry.optInt("c", 0).coerceAtLeast(0)
            val rawRatio = entry.optDouble("r", 0.0).toFloat()
            val ratio = if (rawRatio.isFinite()) rawRatio.coerceIn(0f, 1f) else 0f
            ReadingPosition(chapter, ratio)
        } catch (_: Exception) {
            null
        }
    }

    @Synchronized
    fun savePosition(context: Context, bookKey: String, chapterIndex: Int, scrollRatio: Float) {
        val p = prefs(context)
        val root = try {
            val existing = p.getString(KEY_POSITIONS, null)
            if (existing.isNullOrBlank()) JSONObject() else JSONObject(existing)
        } catch (_: Exception) {
            JSONObject()
        }

        val safeRatio = if (scrollRatio.isFinite()) scrollRatio.coerceIn(0f, 1f) else 0f
        val entry = JSONObject().apply {
            put("c", chapterIndex.coerceAtLeast(0))
            put("r", safeRatio.toDouble())
            put("t", System.currentTimeMillis())
        }
        root.put(bookKey, entry)

        // Trim oldest entries if we exceed MAX_SAVED_BOOKS
        if (root.length() > MAX_SAVED_BOOKS) {
            val keyed = mutableListOf<Pair<String, Long>>()
            val iter = root.keys()
            while (iter.hasNext()) {
                val k = iter.next()
                val ts = root.optJSONObject(k)?.optLong("t", 0L) ?: 0L
                keyed.add(k to ts)
            }
            keyed.sortBy { it.second }
            val toRemove = keyed.size - MAX_SAVED_BOOKS
            for (i in 0 until toRemove) {
                root.remove(keyed[i].first)
            }
        }

        p.edit().putString(KEY_POSITIONS, root.toString()).apply()
    }

    private fun sha256Hex(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        val chars = CharArray(digest.size * 2)
        for (i in digest.indices) {
            val v = digest[i].toInt() and 0xFF
            chars[i * 2] = HEX_LOWER[v ushr 4]
            chars[i * 2 + 1] = HEX_LOWER[v and 0x0F]
        }
        return String(chars)
    }
}
