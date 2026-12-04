package za.kilowatch.ultimatefilemanager.storage

import java.io.File

/**
 * Classifies why a root directory enumeration failed so callers can distinguish
 * a genuinely empty directory from an access, shell, or timeout failure.
 */
enum class RootFailureReason {
    NOT_AUTHORIZED,
    SHELL_UNAVAILABLE,
    PERMISSION_DENIED,
    COMMAND_FAILED,
    TIMEOUT
}

/**
 * Structured outcome of listing a root-protected directory.
 */
sealed class RootListResult {
    data class Success(val files: List<File>) : RootListResult()
    data class Failure(
        val reason: RootFailureReason,
        val exitCode: Int = -1,
        val detail: String = ""
    ) : RootListResult()
}

/**
 * Pure-Kotlin command builder and output parser for root directory listings.
 *
 * Intentionally free of Android framework / `android.util.Log` imports so it can
 * be exercised directly by plain-JUnit tests.
 */
object RootListingParser {

    // Toybox / ISO date format:
    //   drwxr-xr-x 2 root root 4096 2026-01-01 00:00 bin
    //   crw-rw-rw- 1 root root 1, 3 2026-01-01 00:00 null
    private val LS_ISO_REGEX = Regex(
        """^([\-dlcbps][rwxstST\-]{9}[.+@]?)\s+\d+\s+(\S+)\s+(\S+)\s+(?:(\d+)|\d+,\s*\d+)\s+\d{4}-\d{2}-\d{2}\s+\d{2}:\d{2}(?::\d{2}(?:\.\d+)?)?\s+(.+)$"""
    )

    // BusyBox / GNU classic date format:
    //   drwxr-xr-x 2 root root 4096 Jan  1 00:00 my folder
    //   drwxr-xr-x 2 root root 4096 Jan  1  2026 my folder
    //   crw-rw-rw- 1 root root 1, 3 Jan  1 00:00 null
    private val LS_CLASSIC_REGEX = Regex(
        """^([\-dlcbps][rwxstST\-]{9}[.+@]?)\s+\d+\s+(\S+)\s+(\S+)\s+(?:(\d+)|\d+,\s*\d+)\s+[A-Za-z]{3}\s+\d{1,2}\s+(?:\d{2}:\d{2}|\d{4})\s+(.+)$"""
    )

    fun normalizeRootPath(path: String): String {
        if (path.isEmpty() || path == "/") return "/"
        return path.trimEnd('/').ifEmpty { "/" }
    }

    fun escapeShellPath(path: String): String {
        return path.replace("'", "'\\''")
    }

    /**
     * Builds a POSIX shell command that enumerates every entry (including dotfiles)
     * in [path] with `stat`, falling back gracefully when `stat` lacks `%N` (BusyBox /
     * older Toybox) and resolving directory-symlink status via `[ -d "$f" ]`.
     */
    fun buildStatListCommand(path: String): String {
        val normPath = normalizeRootPath(path)
        val safePath = escapeShellPath(normPath)
        val globPrefix = if (normPath == "/") "" else "'$safePath'"
        val dotEntry = if (normPath == "/") "/." else "$safePath/."
        val dotDotEntry = if (normPath == "/") "/.." else "$safePath/.."

        return "for f in $globPrefix/* $globPrefix/.*; do " +
            "if [ -e \"\$f\" ] || [ -L \"\$f\" ]; then " +
            "if [ \"\$f\" != '$dotEntry' ] && [ \"\$f\" != '$dotDotEntry' ]; then " +
            "d=0; [ -d \"\$f\" ] && d=1; " +
            "o=\$(stat -c \"%F|%s|%Y|%A (%a)|%U:%G|%N\" \"\$f\" 2>/dev/null); " +
            "if [ -n \"\$o\" ]; then " +
            "printf '%s|%s\\n' \"\$d\" \"\$o\"; " +
            "else " +
            "o=\$(stat -c \"%F|%s|%Y|%A (%a)|%U:%G\" \"\$f\" 2>/dev/null); " +
            "if [ -n \"\$o\" ]; then " +
            "printf '%s|%s|%s\\n' \"\$d\" \"\$o\" \"\$f\"; " +
            "fi; " +
            "fi; " +
            "fi; " +
            "fi; " +
            "done"
    }

    /**
     * Parses lines emitted by [buildStatListCommand] (7-field `<dirFlag>|<type>|<size>|<mtime>|<perms>|<owner:group>|<name>`)
     * as well as legacy 6-field `stat` lines without the leading dirFlag.
     */
    fun parseStatOutput(path: String, lines: List<String>): List<RootFile> {
        val normPath = normalizeRootPath(path)
        val results = mutableListOf<RootFile>()

        for (line in lines) {
            if (line.isBlank()) continue

            val dirFlag: Boolean?
            val fType: String
            val size: Long
            val modified: Long
            val perms: String
            val ownerGroup: String
            val nameRaw: String

            val seven = line.split("|", limit = 7)
            if (seven.size == 7 && (seven[0] == "0" || seven[0] == "1")) {
                dirFlag = seven[0] == "1"
                fType = seven[1]
                size = seven[2].toLongOrNull() ?: 0L
                modified = (seven[3].toLongOrNull() ?: 0L) * 1000L
                perms = seven[4]
                ownerGroup = seven[5]
                nameRaw = seven[6]
            } else {
                val six = line.split("|", limit = 6)
                if (six.size < 6) continue
                dirFlag = null
                fType = six[0]
                size = six[1].toLongOrNull() ?: 0L
                modified = (six[2].toLongOrNull() ?: 0L) * 1000L
                perms = six[3]
                ownerGroup = six[4]
                nameRaw = six[5]
            }

            var fileName = nameRaw.trim().trim('\'', '`', '"')
            var isSymlink = fType.contains("link", ignoreCase = true)
            var symlinkTarget = ""

            if (fileName.contains(" -> ")) {
                val symParts = fileName.split(" -> ", limit = 2)
                fileName = symParts[0].trim().trim('\'', '`', '"')
                symlinkTarget = symParts[1].trim().trim('\'', '`', '"')
                isSymlink = true
            }

            fileName = fileName.substringAfterLast('/')
            if (fileName.isEmpty() || fileName == "." || fileName == "..") continue

            val isDir = dirFlag ?: fType.contains("directory", ignoreCase = true)

            results.add(
                RootFile(
                    parentPath = normPath,
                    docName = fileName,
                    isDir = isDir,
                    docLength = size,
                    docLastModified = modified,
                    posixPermissions = perms,
                    ownerGroup = ownerGroup,
                    isSymlink = isSymlink,
                    symlinkTarget = symlinkTarget
                )
            )
        }

        return results
    }

    /**
     * Parses `ls -la` output across Android Toybox (8-column ISO date),
     * BusyBox / GNU (9-column classic date), and `/dev` device-node lines.
     */
    fun parseLsOutput(
        path: String,
        lines: List<String>,
        nowMs: Long = System.currentTimeMillis()
    ): List<RootFile> {
        val normPath = normalizeRootPath(path)
        val results = mutableListOf<RootFile>()

        for (rawLine in lines) {
            val trimmed = rawLine.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("total ")) continue

            val match = LS_ISO_REGEX.matchEntire(trimmed)
                ?: LS_CLASSIC_REGEX.matchEntire(trimmed)
                ?: continue

            val perms = match.groupValues[1]
            val owner = match.groupValues[2]
            val group = match.groupValues[3]
            val size = match.groupValues[4].toLongOrNull() ?: 0L
            val rawEntry = match.groupValues[5]

            val isSymlink = perms.startsWith("l") || rawEntry.contains(" -> ")
            val isDir = perms.startsWith("d")

            val (name, target) = if (rawEntry.contains(" -> ")) {
                val s = rawEntry.split(" -> ", limit = 2)
                s[0].trim() to s[1].trim()
            } else {
                rawEntry.trim() to ""
            }

            val docName = name.substringAfterLast('/')
            if (docName.isEmpty() || docName == "." || docName == "..") continue

            results.add(
                RootFile(
                    parentPath = normPath,
                    docName = docName,
                    isDir = isDir,
                    docLength = size,
                    docLastModified = nowMs,
                    posixPermissions = perms,
                    ownerGroup = "$owner:$group",
                    isSymlink = isSymlink,
                    symlinkTarget = target
                )
            )
        }

        return results
    }
}
