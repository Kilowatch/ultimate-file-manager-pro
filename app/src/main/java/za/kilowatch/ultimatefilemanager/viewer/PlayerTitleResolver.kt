package za.kilowatch.ultimatefilemanager.viewer

import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets

/**
 * Pure-Kotlin title resolver for the UFM Media Player top toolbar.
 *
 * - For video, SVG, and MJPEG items (`isVideo == true`), embedded stream/track metadata titles
 *   (e.g. subtitle language tags) are ignored and the clean display/file name without its final
 *   extension is returned.
 * - For audio items (`isVideo == false`), non-blank embedded metadata titles are preferred,
 *   falling back to the audio file name (with extension).
 */
object PlayerTitleResolver {

    const val DEFAULT_FALLBACK_TITLE = "Media Title"

    fun resolveTitle(
        path: String,
        displayName: String? = null,
        isVideo: Boolean,
        metadataTitle: String? = null,
        fallbackTitle: String = DEFAULT_FALLBACK_TITLE
    ): String {
        if (!isVideo) {
            val meta = metadataTitle?.trim()
            if (!meta.isNullOrEmpty()) {
                return meta
            }
            val audioName = extractRawName(path, displayName)
            return audioName.ifEmpty { fallbackTitle }
        }

        val rawVideoName = extractRawName(path, displayName)
        if (rawVideoName.isEmpty()) {
            return fallbackTitle
        }
        val stripped = stripExtension(rawVideoName).trim()
        return stripped.ifEmpty { fallbackTitle }
    }

    internal fun extractRawName(path: String, displayName: String?): String {
        val explicit = displayName?.trim()?.takeIf { it.isNotEmpty() }
        if (explicit != null) {
            return decodePercentEncoded(explicit)
        }
        if (path.isBlank()) return ""
        val withoutQueryOrFragment = path
            .substringBefore('#')
            .substringBefore('?')
            .trimEnd('/')
        if (withoutQueryOrFragment.isEmpty()) return ""
        val segment = withoutQueryOrFragment.substringAfterLast('/')
        return decodePercentEncoded(segment).trim()
    }

    internal fun stripExtension(name: String): String {
        val lastDot = name.lastIndexOf('.')
        // Preserve dotfiles like ".hidden" (lastDot == 0) and names without an extension (lastDot < 0).
        return if (lastDot > 0) name.substring(0, lastDot) else name
    }

    /**
     * Decodes RFC 3986 `%XX` UTF-8 byte sequences while preserving literal `+` characters.
     * Malformed `%` sequences are left intact.
     */
    internal fun decodePercentEncoded(input: String): String {
        if ('%' !in input) return input
        val result = StringBuilder(input.length)
        val byteBuffer = ByteArrayOutputStream()
        var i = 0
        while (i < input.length) {
            val ch = input[i]
            if (ch == '%' && i + 2 < input.length) {
                val hi = hexDigit(input[i + 1])
                val lo = hexDigit(input[i + 2])
                if (hi >= 0 && lo >= 0) {
                    byteBuffer.write((hi shl 4) or lo)
                    i += 3
                    continue
                }
            }
            if (byteBuffer.size() > 0) {
                result.append(byteBuffer.toString(StandardCharsets.UTF_8.name()))
                byteBuffer.reset()
            }
            result.append(ch)
            i++
        }
        if (byteBuffer.size() > 0) {
            result.append(byteBuffer.toString(StandardCharsets.UTF_8.name()))
        }
        return result.toString()
    }

    private fun hexDigit(c: Char): Int = when (c) {
        in '0'..'9' -> c - '0'
        in 'a'..'f' -> c - 'a' + 10
        in 'A'..'F' -> c - 'A' + 10
        else -> -1
    }
}
