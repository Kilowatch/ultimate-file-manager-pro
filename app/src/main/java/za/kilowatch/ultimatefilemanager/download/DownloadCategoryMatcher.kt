package za.kilowatch.ultimatefilemanager.download

import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import java.io.File

/**
 * Pure-Kotlin file-type category resolver and customizable extension-to-subfolder rule manager.
 * Zero Android imports so it runs directly in plain JUnit tests.
 */
object DownloadCategoryMatcher {

    enum class DownloadCategory(val defaultFolderName: String) {
        COMPRESSED("Compressed"),
        DOCUMENTS("Documents"),
        MUSIC("Music"),
        PROGRAMS("Programs"),
        VIDEOS("Videos"),
        IMAGES("Images"),
        OTHER("Other")
    }

    data class CategoryRule(
        val category: String,
        val folderName: String,
        val extensions: List<String>
    )

    private val gson = Gson()

    fun defaultRules(): List<CategoryRule> = listOf(
        CategoryRule(
            category = DownloadCategory.COMPRESSED.name,
            folderName = DownloadCategory.COMPRESSED.defaultFolderName,
            extensions = listOf("zip", "rar", "7z", "tar", "gz", "bz2", "xz", "zst", "lz4", "tgz", "cab")
        ),
        CategoryRule(
            category = DownloadCategory.DOCUMENTS.name,
            folderName = DownloadCategory.DOCUMENTS.defaultFolderName,
            extensions = listOf("pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "rtf", "odt", "ods", "csv", "epub", "mobi", "md")
        ),
        CategoryRule(
            category = DownloadCategory.MUSIC.name,
            folderName = DownloadCategory.MUSIC.defaultFolderName,
            extensions = listOf("mp3", "flac", "wav", "aac", "ogg", "opus", "m4a", "wma", "aiff", "alac")
        ),
        CategoryRule(
            category = DownloadCategory.PROGRAMS.name,
            folderName = DownloadCategory.PROGRAMS.defaultFolderName,
            extensions = listOf("apk", "apks", "apkm", "xapk", "aab", "exe", "msi", "dmg", "deb", "rpm", "appimage", "iso", "img", "bin")
        ),
        CategoryRule(
            category = DownloadCategory.VIDEOS.name,
            folderName = DownloadCategory.VIDEOS.defaultFolderName,
            extensions = listOf("mp4", "mkv", "avi", "mov", "wmv", "flv", "webm", "m4v", "ts", "m2ts", "3gp")
        ),
        CategoryRule(
            category = DownloadCategory.IMAGES.name,
            folderName = DownloadCategory.IMAGES.defaultFolderName,
            extensions = listOf("jpg", "jpeg", "png", "gif", "webp", "bmp", "svg", "heic", "heif", "avif", "tiff", "raw", "dng")
        ),
        CategoryRule(
            category = DownloadCategory.OTHER.name,
            folderName = DownloadCategory.OTHER.defaultFolderName,
            extensions = emptyList()
        )
    )

    fun parseRules(json: String?): List<CategoryRule> {
        if (json.isNullOrBlank()) return defaultRules()
        return try {
            val type = object : TypeToken<List<CategoryRule>>() {}.type
            val parsed: List<CategoryRule>? = gson.fromJson(json, type)
            if (parsed.isNullOrEmpty()) defaultRules() else parsed.map { rule ->
                rule.copy(
                    folderName = sanitizeFolderName(rule.folderName, rule.category),
                    extensions = rule.extensions
                        .map { it.trim().trimStart('.').lowercase() }
                        .filter { it.isNotEmpty() }
                        .distinct()
                )
            }
        } catch (_: Exception) {
            defaultRules()
        }
    }

    fun serializeRules(rules: List<CategoryRule>): String {
        return gson.toJson(rules)
    }

    /**
     * Resolves the matching [CategoryRule] for a given filename.
     * Falls back to the `OTHER` rule if no extension matches.
     */
    fun matchRule(fileName: String, rulesJson: String? = null): CategoryRule {
        val rules = parseRules(rulesJson)
        val ext = extractExtension(fileName)
        if (ext.isNotEmpty()) {
            rules.firstOrNull { rule ->
                rule.category != DownloadCategory.OTHER.name &&
                    rule.extensions.any { it.equals(ext, ignoreCase = true) }
            }?.let { return it }
        }
        return rules.firstOrNull { it.category == DownloadCategory.OTHER.name }
            ?: CategoryRule(DownloadCategory.OTHER.name, DownloadCategory.OTHER.defaultFolderName, emptyList())
    }

    /**
     * Resolves the category enum name (e.g., `"VIDEOS"`, `"COMPRESSED"`, `"OTHER"`).
     */
    fun resolveCategory(fileName: String, rulesJson: String? = null): String {
        return matchRule(fileName, rulesJson).category
    }

    /**
     * Resolves the target directory: when [autoCategorizeEnabled] is true, appends the matched
     * sanitized category subfolder under [baseDir] and ensures it stays inside [baseDir].
     */
    fun resolveTargetDirectory(
        baseDir: File,
        fileName: String,
        autoCategorizeEnabled: Boolean,
        rulesJson: String? = null
    ): File {
        if (!autoCategorizeEnabled) return baseDir
        val rule = matchRule(fileName, rulesJson)
        val safeSub = sanitizeFolderName(rule.folderName, DownloadCategory.OTHER.defaultFolderName)
        val candidate = File(baseDir, safeSub).canonicalFile
        val baseCanonical = baseDir.canonicalFile
        if (!candidate.toPath().startsWith(baseCanonical.toPath())) {
            return baseDir
        }
        return candidate
    }

    /**
     * Resolves duplicate filenames according to [DownloadPreferencesManager.DuplicatePolicy.AUTO_RENAME]:
     * produces `name (1).ext`, `name (2).ext`, etc.
     */
    fun generateUniqueFileName(targetDir: File, desiredFileName: String): String {
        val candidate = File(targetDir, desiredFileName)
        val partialCandidate = File(targetDir, "$desiredFileName.ufmpart")
        if (!candidate.exists() && !partialCandidate.exists()) {
            return desiredFileName
        }

        val dotIndex = desiredFileName.lastIndexOf('.')
        val hasExt = dotIndex > 0 && dotIndex < desiredFileName.length - 1
        val base = if (hasExt) desiredFileName.substring(0, dotIndex) else desiredFileName
        val ext = if (hasExt) desiredFileName.substring(dotIndex) else ""

        for (i in 1..9999) {
            val renamed = "$base ($i)$ext"
            if (!File(targetDir, renamed).exists() && !File(targetDir, "$renamed.ufmpart").exists()) {
                return renamed
            }
        }
        return "${base}_${System.currentTimeMillis()}$ext"
    }

    private fun extractExtension(fileName: String): String {
        val name = fileName.substringAfterLast('/').substringAfterLast('\\')
        val dot = name.lastIndexOf('.')
        if (dot <= 0 || dot >= name.length - 1) return ""
        return name.substring(dot + 1).lowercase()
    }

    private fun sanitizeFolderName(raw: String, fallback: String): String {
        val cleaned = raw.replace("/", "")
            .replace("\\", "")
            .replace("..", "")
            .trim()
        return if (cleaned.isBlank()) fallback else cleaned
    }
}
