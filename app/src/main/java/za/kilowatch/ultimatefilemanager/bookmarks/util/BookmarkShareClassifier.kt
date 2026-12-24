package za.kilowatch.ultimatefilemanager.bookmarks.util

import java.net.URI
import java.util.regex.Pattern

enum class BookmarkShareKind {
    WEB_LINK,
    MEDIA_FILES,
    TEXT_NOTE,
    EMPTY
}

data class ShareClassification(
    val kind: BookmarkShareKind,
    val url: String?,
    val hasFallbackPreviewUri: Boolean
)

/**
 * Pure-Kotlin classifier and URL validator for incoming Smart Bookmark share intents.
 * Kept free of Android framework dependencies so it runs cleanly under plain JUnit.
 */
object BookmarkShareClassifier {

    private const val ACTION_SEND_MULTIPLE = "android.intent.action.SEND_MULTIPLE"

    private val URL_PATTERN = Pattern.compile(
        "https?://[\\w\\d:#@%/;$()~_?\\+-=\\\\\\.&]+",
        Pattern.CASE_INSENSITIVE
    )

    private val BROWSER_PACKAGES = setOf(
        "com.android.chrome",
        "com.chrome.beta",
        "com.chrome.dev",
        "com.chrome.canary",
        "org.mozilla.firefox",
        "org.mozilla.firefox_beta",
        "org.mozilla.fenix",
        "org.mozilla.focus",
        "com.brave.browser",
        "com.microsoft.emmx",
        "com.sec.android.app.sbrowser",
        "com.opera.browser",
        "com.opera.mini.native",
        "com.opera.gx",
        "com.vivaldi.browser",
        "com.duckduckgo.mobile.android",
        "com.kiwibrowser.browser",
        "org.cromite.cromite"
    )

    fun extractUrlFromText(text: String?): String? {
        if (text.isNullOrBlank()) return null
        val trimmed = text.trim()
        if (trimmed.startsWith("http://", ignoreCase = true) || trimmed.startsWith("https://", ignoreCase = true)) {
            val rawCandidate = trimmed.split(Regex("\\s+")).firstOrNull() ?: return null
            val cleaned = trimTrailingPunctuation(rawCandidate)
            return cleaned.takeIf { isValidWebUrl(it) }
        }
        val matcher = URL_PATTERN.matcher(text)
        while (matcher.find()) {
            val raw = matcher.group(0) ?: continue
            val cleaned = trimTrailingPunctuation(raw)
            if (isValidWebUrl(cleaned)) return cleaned
        }
        return null
    }

    private fun trimTrailingPunctuation(url: String): String {
        var result = url
        while (result.isNotEmpty()) {
            val last = result.last()
            val shouldTrim = when (last) {
                '.', ',', ';', ':', '!', '?' -> true
                ')' -> result.count { it == ')' } > result.count { it == '(' }
                else -> false
            }
            if (!shouldTrim) break
            result = result.dropLast(1)
        }
        return result
    }

    fun isValidWebUrl(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        return try {
            val uri = URI(url.trim())
            val scheme = uri.scheme?.lowercase()
            (scheme == "http" || scheme == "https") && !uri.host.isNullOrBlank()
        } catch (_: Exception) {
            false
        }
    }

    fun isBrowserPackage(pkg: String?): Boolean {
        return !pkg.isNullOrBlank() && pkg in BROWSER_PACKAGES
    }

    fun classify(
        action: String?,
        mimeType: String?,
        extractedUrl: String?,
        plainText: String?,
        uriCount: Int
    ): ShareClassification {
        val validUrl = extractedUrl?.trim()?.takeIf { isValidWebUrl(it) }
        val normalizedMime = mimeType?.substringBefore(';')?.trim()?.lowercase().orEmpty()

        // 1. Multi-file shares always stay MEDIA_FILES even if accompanying text mentions a URL
        if (action == ACTION_SEND_MULTIPLE && uriCount > 0) {
            return ShareClassification(
                kind = BookmarkShareKind.MEDIA_FILES,
                url = validUrl,
                hasFallbackPreviewUri = false
            )
        }

        // 2. Valid web URL present
        if (validUrl != null) {
            if (uriCount <= 0) {
                return ShareClassification(
                    kind = BookmarkShareKind.WEB_LINK,
                    url = validUrl,
                    hasFallbackPreviewUri = false
                )
            }
            val isTextOrUnspecified = normalizedMime.isEmpty() || normalizedMime.startsWith("text/")
            val isWildcardSinglePreview = normalizedMime == "*/*" && uriCount == 1
            if (isTextOrUnspecified || isWildcardSinglePreview) {
                return ShareClassification(
                    kind = BookmarkShareKind.WEB_LINK,
                    url = validUrl,
                    hasFallbackPreviewUri = true
                )
            }
            // Explicit non-text MIME (image/*, video/*, audio/*, application/*) or multi-URI wildcard
            return ShareClassification(
                kind = BookmarkShareKind.MEDIA_FILES,
                url = validUrl,
                hasFallbackPreviewUri = false
            )
        }

        // 3. Pure media/file shares
        if (uriCount > 0) {
            return ShareClassification(
                kind = BookmarkShareKind.MEDIA_FILES,
                url = null,
                hasFallbackPreviewUri = false
            )
        }

        // 4. Plain text note
        if (!plainText.isNullOrBlank()) {
            return ShareClassification(
                kind = BookmarkShareKind.TEXT_NOTE,
                url = null,
                hasFallbackPreviewUri = false
            )
        }

        return ShareClassification(
            kind = BookmarkShareKind.EMPTY,
            url = null,
            hasFallbackPreviewUri = false
        )
    }
}
