package za.kilowatch.ultimatefilemanager.tools.common

/**
 * Pure-Kotlin representation of a tool's output destination (Local/SAF directory or
 * Network/Online/Paired-TV share folder). Kept free of Android framework and android.util.Log
 * dependencies so it can be exercised directly by plain-JUnit tests.
 */
sealed class ToolOutputDestination {
    abstract val displayLabel: String

    data class Local(
        val dirPath: String,
        override val displayLabel: String = dirPath
    ) : ToolOutputDestination()

    data class Network(
        val shareId: String,
        val remotePath: String,
        override val displayLabel: String
    ) : ToolOutputDestination()

    /**
     * Serializes this destination to a compact, versioned tab-delimited string so it can be
     * persisted in SharedPreferences without depending on org.json stubs in plain JUnit tests.
     */
    fun serialize(): String = when (this) {
        is Local -> "L\t${escape(dirPath)}\t${escape(displayLabel)}"
        is Network -> "N\t${escape(shareId)}\t${escape(remotePath)}\t${escape(displayLabel)}"
    }

    companion object {
        fun deserialize(raw: String?): ToolOutputDestination? {
            if (raw.isNullOrBlank()) return null
            val parts = raw.split('\t')
            return when (parts.firstOrNull()) {
                "L" -> {
                    val dirPath = parts.getOrNull(1)?.let(::unescape)?.takeIf { it.isNotBlank() } ?: return null
                    val label = parts.getOrNull(2)?.let(::unescape)?.takeIf { it.isNotBlank() } ?: dirPath
                    Local(dirPath = dirPath, displayLabel = label)
                }
                "N" -> {
                    val shareId = parts.getOrNull(1)?.let(::unescape)?.takeIf { it.isNotBlank() } ?: return null
                    val remotePath = parts.getOrNull(2)?.let(::unescape) ?: ""
                    val label = parts.getOrNull(3)?.let(::unescape)?.takeIf { it.isNotBlank() }
                        ?: remotePath.ifBlank { "/" }
                    Network(shareId = shareId, remotePath = remotePath, displayLabel = label)
                }
                else -> null
            }
        }

        /**
         * For SMB server-mode shares, splits the leading share name segment from [remotePath].
         * E.g. "/Media/Photos/2026" -> Pair("/Media", "Photos/2026"), "/Media" -> Pair("/Media", "").
         */
        fun splitSmbServerModePath(remotePath: String): Pair<String, String>? {
            val trimmed = remotePath.trim().trimStart('/')
            if (trimmed.isEmpty()) return null
            val slashIdx = trimmed.indexOf('/')
            return if (slashIdx < 0) {
                Pair("/$trimmed", "")
            } else {
                val shareName = trimmed.substring(0, slashIdx)
                val remainder = trimmed.substring(slashIdx + 1).trimStart('/')
                Pair("/$shareName", remainder)
            }
        }

        /**
         * Safely joins a remote directory path and a filename without stripping a root slash into ""
         * and rejecting path traversal segments ("." and "..").
         */
        fun joinRemotePath(baseDir: String, fileName: String): String {
            val cleanName = sanitizeFileName(fileName)
            val safeSegments = baseDir.trim()
                .split('/', '\\')
                .filter { it.isNotEmpty() && it != "." && it != ".." }
            return if (safeSegments.isEmpty()) {
                "/$cleanName"
            } else {
                "/${safeSegments.joinToString("/")}/$cleanName"
            }
        }

        /**
         * Generates a non-colliding filename against [existingNames] (case-insensitive) by
         * appending `_1`, `_2`, ... before the file extension.
         */
        fun uniqueFileName(desiredName: String, existingNames: Set<String>): String {
            val cleanName = sanitizeFileName(desiredName)
            val lowerSet = existingNames.map { it.lowercase() }.toSet()
            if (cleanName.lowercase() !in lowerSet) return cleanName

            val dotIdx = cleanName.lastIndexOf('.')
            val base = if (dotIdx > 0) cleanName.substring(0, dotIdx) else cleanName
            val ext = if (dotIdx > 0) cleanName.substring(dotIdx) else ""
            var counter = 1
            while (true) {
                val candidate = clampUtf8Length("${base}_$counter", ext)
                if (candidate.lowercase() !in lowerSet) return candidate
                counter++
            }
        }

        /**
         * Sanitizes a filename: removes invalid filesystem & ASCII control chars, trims trailing
         * dots/spaces (invalid on FAT32/exFAT/SMB), and clamps UTF-8 length to <= 255 bytes.
         */
        fun sanitizeFileName(rawName: String): String {
            val cleaned = rawName
                .replace(Regex("[\\u0000-\\u001F\\u007F\\\\/:*?\"<>|]"), "_")
                .trim()
                .trimEnd('.', ' ')
            if (cleaned.isEmpty() || cleaned == "." || cleaned == "..") return "output"
            val dotIdx = cleaned.lastIndexOf('.')
            return if (dotIdx > 0) {
                clampUtf8Length(cleaned.substring(0, dotIdx), cleaned.substring(dotIdx))
            } else {
                clampUtf8Length(cleaned, "")
            }
        }

        private fun clampUtf8Length(base: String, extWithDot: String, maxBytes: Int = 255): String {
            val full = base + extWithDot
            if (full.toByteArray(Charsets.UTF_8).size <= maxBytes) return full
            val extBytes = extWithDot.toByteArray(Charsets.UTF_8).size
            val budget = (maxBytes - extBytes).coerceAtLeast(1)
            val sb = StringBuilder()
            var used = 0
            for (ch in base) {
                val b = ch.toString().toByteArray(Charsets.UTF_8).size
                if (used + b > budget) break
                sb.append(ch)
                used += b
            }
            val safeBase = sb.toString().trimEnd('.', ' ').ifEmpty { "output" }
            return safeBase + extWithDot
        }

        /**
         * Builds a safe filename from an optional user-supplied [customInput] and [defaultBaseName],
         * appending [extension] (without duplicating it if the user already typed it).
         */
        fun buildCustomFileName(
            customInput: String?,
            defaultBaseName: String,
            extension: String
        ): String {
            val cleanExt = extension.trim().trimStart('.')
                .replace(Regex("[\\u0000-\\u001F\\u007F\\\\/:*?\"<>|]"), "")
            val sanitizedCustom = sanitizeBaseName(customInput, cleanExt)
            val base = sanitizedCustom ?: sanitizeBaseName(defaultBaseName, cleanExt) ?: "output"
            return if (cleanExt.isEmpty()) clampUtf8Length(base, "") else clampUtf8Length(base, ".$cleanExt")
        }

        /**
         * Sanitizes an optional user-supplied prefix for multi-file outputs. Returns null if blank.
         */
        fun sanitizePrefix(customPrefix: String?): String? = sanitizeBaseName(customPrefix, "")

        private fun sanitizeBaseName(raw: String?, extensionToStrip: String): String? {
            if (raw.isNullOrBlank()) return null
            var cleaned = raw.trim()
                .replace(Regex("[\\u0000-\\u001F\\u007F\\\\/:*?\"<>|]"), "_")
                .trim()
                .trimEnd('.', ' ')
            if (extensionToStrip.isNotEmpty() &&
                cleaned.endsWith(".$extensionToStrip", ignoreCase = true)
            ) {
                cleaned = cleaned.dropLast(extensionToStrip.length + 1).trim().trimEnd('.', ' ')
            }
            if (cleaned.isEmpty() || cleaned == "." || cleaned == "..") return null
            return cleaned
        }

        private fun escape(s: String): String =
            s.replace("\\", "\\\\").replace("\t", "\\t").replace("\n", "\\n")

        private fun unescape(s: String): String {
            val sb = StringBuilder(s.length)
            var i = 0
            while (i < s.length) {
                val c = s[i]
                if (c == '\\' && i + 1 < s.length) {
                    when (s[i + 1]) {
                        '\\' -> { sb.append('\\'); i += 2 }
                        't' -> { sb.append('\t'); i += 2 }
                        'n' -> { sb.append('\n'); i += 2 }
                        else -> { sb.append(c); i++ }
                    }
                } else {
                    sb.append(c)
                    i++
                }
            }
            return sb.toString()
        }
    }
}
