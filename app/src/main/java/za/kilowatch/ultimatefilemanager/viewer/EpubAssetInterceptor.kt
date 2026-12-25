package za.kilowatch.ultimatefilemanager.viewer

import android.webkit.WebResourceResponse
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.util.Locale

/**
 * Virtual HTTPS origin asset resolver & theme CSS injector for [EpubViewerActivity].
 *
 * Serves extracted EPUB content from `https://appassets.androidplatform.net/epub/<encoded-path>`
 * so that:
 *  - Special characters in WebToEpub filenames (`#`, `?`, `%`, `+`, spaces, Unicode) never break URLs.
 *  - `.xhtml` / `.html` / `.htm` chapters are served as `text/html; charset=utf-8` (forgiving HTML5
 *    parser instead of Chromium's strict XML mode that renders blank screens on scraped web novels).
 *  - Reader theme & font CSS are injected server-side into `<head>` with zero JavaScript required.
 *  - All external network requests are blocked with HTTP 403.
 *  - Internal chapter/anchor links resolve cleanly to spine chapter indices.
 */
class EpubAssetInterceptor(
    private val rootDir: File,
    private val styleProvider: () -> ReaderStyle
) {
    private val canonicalRoot: File by lazy { rootDir.canonicalFile }

    data class ReaderStyle(
        val backgroundColor: String,
        val textColor: String,
        val linkColor: String,
        val fontSizePx: Int
    )

    data class InternalLinkTarget(
        val chapterIndex: Int,
        val fragment: String?
    )

    /** Pure-JVM asset resolution result (testable without mocking WebResourceResponse). */
    sealed class AssetResult {
        data object Blocked : AssetResult()
        data object NotFound : AssetResult()
        data class Html(val bytes: ByteArray) : AssetResult()
        data class LocalFile(val file: File, val mimeType: String, val encoding: String?) : AssetResult()
    }

    companion object {
        const val VIRTUAL_SCHEME = "https"
        const val VIRTUAL_HOST = "appassets.androidplatform.net"
        const val VIRTUAL_PREFIX = "/epub/"
        const val VIRTUAL_BASE_URL = "$VIRTUAL_SCHEME://$VIRTUAL_HOST$VIRTUAL_PREFIX"

        private const val MAX_HTML_INJECT_BYTES = 32L * 1024L * 1024L

        private val HEX_COLOR_REGEX = Regex("^#[0-9A-Fa-f]{3,8}$")
        private val HTML_COMMENT_REGEX = Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL)
        private val HEAD_CLOSE_REGEX = Regex("</head>", RegexOption.IGNORE_CASE)
        private val BODY_OPEN_REGEX = Regex("<body\\b[^>]*>", RegexOption.IGNORE_CASE)
        private val HTML_OPEN_REGEX = Regex("<html\\b[^>]*>", RegexOption.IGNORE_CASE)
        private val XML_DECL_REGEX = Regex("^\\s*<\\?xml[^>]*\\?>\\s*", RegexOption.IGNORE_CASE)
        private val SELF_CLOSING_TITLE_REGEX = Regex("<title\\b([^>]*)/>", RegexOption.IGNORE_CASE)
        private val SELF_CLOSING_SCRIPT_REGEX = Regex("<script\\b([^>]*)/>", RegexOption.IGNORE_CASE)

        private val SECURITY_HEADERS = mapOf(
            "Cache-Control" to "no-store",
            "Content-Security-Policy" to "default-src 'self' data: 'unsafe-inline'; script-src 'none'; object-src 'none'",
            "X-Content-Type-Options" to "nosniff"
        )

        private val HEX_CHARS = "0123456789ABCDEF".toCharArray()

        /**
         * Encodes a POSIX relative path (e.g. `OEBPS/Text/Ch #1 (50%).xhtml`) into a safe
         * virtual HTTPS URL under [VIRTUAL_BASE_URL].
         */
        fun buildChapterUrl(relativePath: String, fragment: String? = null): String {
            val encodedPath = relativePath
                .replace('\\', '/')
                .trimStart('/')
                .split('/')
                .filter { it.isNotEmpty() && it != "." }
                .joinToString("/") { encodePathSegment(it) }
            val frag = fragment?.takeIf { it.isNotBlank() }?.let { "#${encodePathSegment(it)}" }.orEmpty()
            return "$VIRTUAL_BASE_URL$encodedPath$frag"
        }

        /** RFC 3986 path-segment encoder: leaves unreserved chars intact, percent-encodes everything else. */
        fun encodePathSegment(segment: String): String {
            val bytes = segment.toByteArray(Charsets.UTF_8)
            val sb = StringBuilder(bytes.size * 2)
            for (b in bytes) {
                val code = b.toInt() and 0xFF
                val isUnreserved = (code in 'A'.code..'Z'.code) ||
                    (code in 'a'.code..'z'.code) ||
                    (code in '0'.code..'9'.code) ||
                    code == '-'.code || code == '.'.code || code == '_'.code || code == '~'.code
                if (isUnreserved) {
                    sb.append(code.toChar())
                } else {
                    sb.append('%')
                    sb.append(HEX_CHARS[(code ushr 4) and 0x0F])
                    sb.append(HEX_CHARS[code and 0x0F])
                }
            }
            return sb.toString()
        }

        /**
         * Decodes a virtual URL path (e.g. `/epub/OEBPS/Text/Ch%20%231.xhtml`) into a safe
         * POSIX relative path, or returns `null` if invalid or outside [VIRTUAL_PREFIX].
         */
        fun decodeVirtualPath(rawPath: String?): String? {
            if (rawPath == null || !rawPath.startsWith(VIRTUAL_PREFIX)) return null
            val remainder = rawPath.substring(VIRTUAL_PREFIX.length)
            if (remainder.isBlank()) return null
            val segments = remainder.split('/')
                .filter { it.isNotEmpty() }
                .map { EpubParser.decodeUriPath(it) }
                .filter { it != "." }
            if (segments.isEmpty()) return null
            if (segments.any { it == ".." || it.contains('/') || it.contains('\\') || it.contains('\u0000') }) {
                return null
            }
            return segments.joinToString("/")
        }

        /**
         * Returns the MIME type for an EPUB asset. All HTML/XHTML chapters return `text/html`
         * so Chromium uses its forgiving HTML5 parser instead of strict XML mode.
         */
        fun mimeTypeForPath(path: String): String {
            val lower = path.lowercase(Locale.ROOT)
            return when {
                lower.endsWith(".xhtml") || lower.endsWith(".html") || lower.endsWith(".htm") -> "text/html"
                lower.endsWith(".css") -> "text/css"
                lower.endsWith(".jpg") || lower.endsWith(".jpeg") -> "image/jpeg"
                lower.endsWith(".png") -> "image/png"
                lower.endsWith(".gif") -> "image/gif"
                lower.endsWith(".webp") -> "image/webp"
                lower.endsWith(".svg") -> "image/svg+xml"
                lower.endsWith(".woff2") -> "font/woff2"
                lower.endsWith(".woff") -> "font/woff"
                lower.endsWith(".ttf") -> "font/ttf"
                lower.endsWith(".otf") -> "font/otf"
                lower.endsWith(".xml") || lower.endsWith(".ncx") || lower.endsWith(".opf") -> "application/xml"
                else -> "application/octet-stream"
            }
        }

        private fun sanitizeHexColor(color: String, fallback: String): String =
            if (HEX_COLOR_REGEX.matches(color)) color else fallback

        /** Builds the reader theme & layout CSS override block. */
        fun buildStyleTag(style: ReaderStyle): String {
            val bg = sanitizeHexColor(style.backgroundColor, "#FFFFFF")
            val fg = sanitizeHexColor(style.textColor, "#1A1A2E")
            val link = sanitizeHexColor(style.linkColor, "#0369A1")
            val sizePx = style.fontSizePx.coerceIn(10, 48)

            val css = """
                html, body {
                    background-color: $bg !important;
                    color: $fg !important;
                    font-size: ${sizePx}px !important;
                    line-height: 1.65 !important;
                    padding: 16px 18px !important;
                    margin: 0 !important;
                    max-width: 100% !important;
                    width: auto !important;
                    height: auto !important;
                    min-height: 0 !important;
                    overflow-y: visible !important;
                    overflow-x: hidden !important;
                    word-wrap: break-word !important;
                    overflow-wrap: break-word !important;
                    box-sizing: border-box !important;
                }
                p, div, span, li, td, th, dd, dt, blockquote, section, article, main, header, footer {
                    color: $fg !important;
                    background-color: transparent !important;
                    font-size: inherit !important;
                    max-width: 100% !important;
                    box-sizing: border-box !important;
                }
                h1, h2, h3, h4, h5, h6, pre, code {
                    color: $fg !important;
                    background-color: transparent !important;
                    max-width: 100% !important;
                    box-sizing: border-box !important;
                }
                a, a * {
                    color: $link !important;
                }
                img, svg, picture, video, canvas {
                    max-width: 100% !important;
                    height: auto !important;
                }
                table {
                    max-width: 100% !important;
                    display: block !important;
                    overflow-x: auto !important;
                }
                pre {
                    white-space: pre-wrap !important;
                }
            """.trimIndent()
            return "<style id=\"ufm-epub-theme\">\n$css\n</style>"
        }

        /**
         * Injects [style] into an HTML/XHTML chapter document:
         * - Strips UTF-8 BOM and leading `<?xml ...?>` declarations.
         * - Expands XHTML self-closing `<title/>` and `<script .../>` tags so HTML5 parsing never
         *   swallows the document `<body>`.
         * - Injects `<style id="ufm-epub-theme">` outside HTML comments before `</head>`.
         */
        fun injectThemeCss(rawHtml: String, style: ReaderStyle): String {
            val noBom = if (rawHtml.startsWith("\uFEFF")) rawHtml.substring(1) else rawHtml
            var cleaned = XML_DECL_REGEX.replaceFirst(noBom, "")
            cleaned = SELF_CLOSING_TITLE_REGEX.replace(cleaned, "<title$1></title>")
            cleaned = SELF_CLOSING_SCRIPT_REGEX.replace(cleaned, "<script$1></script>")
            val styleTag = buildStyleTag(style)

            val commentRanges = HTML_COMMENT_REGEX.findAll(cleaned).map { it.range }.toList()
            fun MatchResult.isInsideComment(): Boolean =
                commentRanges.any { range.first in it }

            val headClose = HEAD_CLOSE_REGEX.findAll(cleaned).firstOrNull { !it.isInsideComment() }
            if (headClose != null) {
                return cleaned.substring(0, headClose.range.first) +
                    styleTag + "\n" +
                    cleaned.substring(headClose.range.first)
            }
            val bodyOpen = BODY_OPEN_REGEX.findAll(cleaned).firstOrNull { !it.isInsideComment() }
            if (bodyOpen != null) {
                val insertAt = bodyOpen.range.last + 1
                return cleaned.substring(0, insertAt) + "\n" + styleTag + cleaned.substring(insertAt)
            }
            val htmlOpen = HTML_OPEN_REGEX.findAll(cleaned).firstOrNull { !it.isInsideComment() }
            if (htmlOpen != null) {
                val insertAt = htmlOpen.range.last + 1
                return cleaned.substring(0, insertAt) + "\n<head>" + styleTag + "</head>" + cleaned.substring(insertAt)
            }
            return "$styleTag\n$cleaned"
        }

        /**
         * Resolves an internal virtual-origin URL to a chapter index + optional fragment anchor.
         * Returns `null` for external hosts or URLs that do not match any spine chapter.
         */
        fun resolveInternalLink(
            scheme: String?,
            host: String?,
            rawPath: String?,
            fragment: String?,
            chapters: List<EpubParser.EpubChapter>
        ): InternalLinkTarget? {
            if (!VIRTUAL_SCHEME.equals(scheme, ignoreCase = true)) return null
            if (!VIRTUAL_HOST.equals(host, ignoreCase = true)) return null
            val relPath = decodeVirtualPath(rawPath) ?: return null
            val exactIndex = chapters.indexOfFirst { it.relativePath == relPath }
            if (exactIndex >= 0) return InternalLinkTarget(exactIndex, fragment)
            val ciIndex = chapters.indexOfFirst { it.relativePath.equals(relPath, ignoreCase = true) }
            if (ciIndex >= 0) return InternalLinkTarget(ciIndex, fragment)
            return null
        }
    }

    /** Resolves a decoded relative path to a canonical file guaranteed to be inside [rootDir]. */
    fun resolveLocalFile(relativePath: String): File? {
        val candidate = File(canonicalRoot, relativePath).canonicalFile
        val prefix = canonicalRoot.path + File.separator
        if (!candidate.path.startsWith(prefix)) return null
        if (candidate.isFile) return candidate
        // Case-insensitive fallback for EPUBs with mismatched href casing
        var current = canonicalRoot
        for (segment in relativePath.split('/').filter { it.isNotEmpty() }) {
            val exact = File(current, segment)
            current = if (exact.exists()) {
                exact
            } else {
                current.listFiles()?.firstOrNull { it.name.equals(segment, ignoreCase = true) }
                    ?: return null
            }
        }
        val fallback = current.canonicalFile
        return if (fallback.path.startsWith(prefix) && fallback.isFile) fallback else null
    }

    /** Pure-JVM asset resolution (exercised directly by plain JUnit tests). */
    fun resolveAsset(scheme: String?, host: String?, rawPath: String?): AssetResult {
        if (!VIRTUAL_SCHEME.equals(scheme, ignoreCase = true) ||
            !VIRTUAL_HOST.equals(host, ignoreCase = true)
        ) {
            return AssetResult.Blocked
        }
        val relPath = decodeVirtualPath(rawPath) ?: return AssetResult.NotFound
        val file = resolveLocalFile(relPath) ?: return AssetResult.NotFound
        val mime = mimeTypeForPath(file.name)

        return if (mime == "text/html" && file.length() <= MAX_HTML_INJECT_BYTES) {
            try {
                val rawHtml = file.readText(Charsets.UTF_8)
                val styledHtml = injectThemeCss(rawHtml, styleProvider())
                AssetResult.Html(styledHtml.toByteArray(Charsets.UTF_8))
            } catch (_: IOException) {
                AssetResult.NotFound
            }
        } else {
            val encoding = if (mime.startsWith("text/") || mime == "image/svg+xml" || mime == "application/xml") {
                "utf-8"
            } else {
                null
            }
            AssetResult.LocalFile(file, mime, encoding)
        }
    }

    /**
     * Intercepts a WebView request. Local virtual-origin requests are served from [rootDir];
     * all external hosts/schemes are strictly blocked with HTTP 403.
     */
    fun intercept(scheme: String?, host: String?, rawPath: String?): WebResourceResponse {
        return when (val result = resolveAsset(scheme, host, rawPath)) {
            AssetResult.Blocked -> emptyResponse(403, "Blocked")
            AssetResult.NotFound -> emptyResponse(404, "Not Found")
            is AssetResult.Html -> WebResourceResponse(
                "text/html",
                "utf-8",
                200,
                "OK",
                SECURITY_HEADERS,
                ByteArrayInputStream(result.bytes)
            )
            is AssetResult.LocalFile -> {
                try {
                    WebResourceResponse(
                        result.mimeType,
                        result.encoding,
                        200,
                        "OK",
                        SECURITY_HEADERS,
                        FileInputStream(result.file)
                    )
                } catch (_: IOException) {
                    emptyResponse(404, "Not Found")
                }
            }
        }
    }

    private fun emptyResponse(statusCode: Int, reason: String): WebResourceResponse {
        return WebResourceResponse(
            "text/plain",
            "utf-8",
            statusCode,
            reason,
            SECURITY_HEADERS,
            ByteArrayInputStream(ByteArray(0))
        )
    }
}
