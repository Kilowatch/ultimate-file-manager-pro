package za.kilowatch.ultimatefilemanager.download

import java.net.URI

/**
 * Pure-Kotlin HTTP/HTTPS URL extractor and validator for untrusted external intents
 * (browser link interceptions and system Share payloads).
 *
 * Intentionally free of Android framework imports so it runs in plain JVM JUnit tests.
 */
object HttpDownloadUrlExtractor {

    const val MAX_SHARED_TEXT_LENGTH = 8192
    const val MAX_URL_LENGTH = 4096

    private val HTTP_URL_REGEX = Regex(
        pattern = """https?://[^\s<>"'`]+""",
        option = RegexOption.IGNORE_CASE
    )

    private val TRAILING_PUNCTUATION = setOf('.', ',', ';', ':', '!', '?', ')', ']', '}', '"', '\'', '>')

    private val DOWNLOADABLE_EXTENSIONS = setOf(
        // Archives & compressed files
        "zip", "rar", "7z", "tar", "gz", "tgz", "bz2", "xz", "zst", "lz4", "cab",
        // Installers & packages
        "apk", "apks", "xapk", "obb", "exe", "msi", "dmg", "deb", "rpm", "ipa",
        // Documents
        "pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "epub", "csv",
        // Media
        "mp4", "mkv", "avi", "mov", "webm", "mp3", "flac", "wav", "ogg", "m4a",
        // Disk & binary images
        "iso", "img", "bin"
    )

    private val WEB_PAGE_MIME_TYPES = setOf(
        "text/html",
        "application/xhtml+xml",
        "text/plain"
    )

    /**
     * Extracts the first valid HTTP or HTTPS URL from [rawText], which may be either a direct
     * URL or a shared text snippet containing surrounding words.
     *
     * Returns `null` if [rawText] is blank, exceeds [MAX_SHARED_TEXT_LENGTH], or contains no
     * valid HTTP/HTTPS URL.
     */
    fun extractHttpUrl(rawText: String?): String? {
        if (rawText.isNullOrBlank() || rawText.length > MAX_SHARED_TEXT_LENGTH) {
            return null
        }

        val trimmed = rawText.trim()
        if (isValidHttpUrl(trimmed)) {
            return trimmed
        }

        for (match in HTTP_URL_REGEX.findAll(trimmed)) {
            val cleaned = stripTrailingPunctuation(match.value)
            if (isValidHttpUrl(cleaned)) {
                return cleaned
            }
        }

        return null
    }

    /**
     * Strictly validates that [url] is a single well-formed `http://` or `https://` URL
     * within [MAX_URL_LENGTH] and free of whitespace or control characters.
     */
    fun isValidHttpUrl(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        val trimmed = url.trim()
        if (trimmed.length > MAX_URL_LENGTH) return false

        // Reject whitespace and ASCII control characters
        for (ch in trimmed) {
            if (ch.code <= 0x20 || ch.code == 0x7F) return false
        }

        val lower = trimmed.lowercase()
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) {
            return false
        }

        return try {
            val uri = URI(trimmed)
            val scheme = uri.scheme?.lowercase()
            val host = uri.host
            (scheme == "http" || scheme == "https") && !host.isNullOrBlank()
        } catch (_: Exception) {
            false
        }
    }

    private fun stripTrailingPunctuation(candidate: String): String {
        var result = candidate
        while (result.isNotEmpty()) {
            val last = result.last()
            if (last !in TRAILING_PUNCTUATION) break
            // Preserve balanced closing parenthesis inside URLs like .../File_(1).zip
            if (last == ')' && result.count { it == '(' } >= result.count { it == ')' }) {
                break
            }
            result = result.dropLast(1)
        }
        return result
    }

    /**
     * Derives a safe local filename from an HTTP/HTTPS [url], stripping `#fragment` and
     * `?query`, rejecting `.` / `..` traversal segments, and removing path separators or
     * control characters. Falls back to `"download"` when no safe filename can be extracted.
     */
    fun extractSafeFileName(url: String): String {
        val path = try {
            URI(url.trim()).path
        } catch (_: Exception) {
            null
        } ?: url.substringBefore("#").substringBefore("?")

        val rawSegment = path
            .substringAfterLast("/")
            .substringAfterLast("\\")
            .trim()

        val sanitized = buildString(rawSegment.length) {
            for (ch in rawSegment) {
                if (ch.code <= 0x1F || ch.code == 0x7F || ch == '/' || ch == '\\') {
                    continue
                }
                append(ch)
            }
        }.trim()

        if (sanitized.isBlank() || sanitized == "." || sanitized == ".." || sanitized.all { it == '.' }) {
            return "download"
        }

        return if (sanitized.length > 200) sanitized.take(200) else sanitized
    }

    /**
     * Determines whether an HTTP/HTTPS [url] (with optional [mimeType]) represents a downloadable
     * file that should be intercepted into UFM's Download Manager, versus a normal web page that
     * should be forwarded transparently to the user's fallback browser.
     */
    fun isDownloadableUrl(url: String?, mimeType: String? = null): Boolean {
        if (!isValidHttpUrl(url)) return false
        val trimmed = url!!.trim()

        // 1. Explicit non-HTML MIME type (e.g. from a browser handing off a download)
        val cleanMime = mimeType?.substringBefore(";")?.trim()?.lowercase()
        if (!cleanMime.isNullOrBlank() && cleanMime != "*/*" && cleanMime !in WEB_PAGE_MIME_TYPES) {
            return true
        }

        val uri = try {
            URI(trimmed)
        } catch (_: Exception) {
            return false
        }

        // 2. Downloadable file extension in the URL path
        val path = uri.path.orEmpty()
        if (hasDownloadableExtension(path)) {
            return true
        }

        // 3. Explicit download query hints (e.g. ?export=download, ?download=1, ?file=app.apk)
        val rawQuery = uri.rawQuery.orEmpty()
        if (rawQuery.isNotBlank()) {
            for (pair in rawQuery.split("&")) {
                val eqIdx = pair.indexOf('=')
                if (eqIdx <= 0) continue
                val key = pair.substring(0, eqIdx).lowercase()
                val value = pair.substring(eqIdx + 1)
                if ((key == "export" && value.equals("download", ignoreCase = true)) ||
                    (key == "download" && (value == "1" || value.equals("true", ignoreCase = true)))
                ) {
                    return true
                }
                if (hasDownloadableExtension(value)) {
                    return true
                }
            }
        }

        return false
    }

    private fun hasDownloadableExtension(segmentOrPath: String): Boolean {
        if (segmentOrPath.isBlank()) return false
        val lastSegment = segmentOrPath
            .substringBefore("#")
            .substringBefore("?")
            .substringAfterLast("/")
            .substringAfterLast("%2F")
            .substringAfterLast("%2f")
        val dotIdx = lastSegment.lastIndexOf('.')
        if (dotIdx <= 0 || dotIdx == lastSegment.lastIndex) return false
        val ext = lastSegment.substring(dotIdx + 1).lowercase()
        return ext in DOWNLOADABLE_EXTENSIONS
    }
}
