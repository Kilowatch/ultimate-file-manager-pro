package za.kilowatch.ultimatefilemanager.storage

import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

/**
 * Classifies why a root directory enumeration failed so callers can distinguish
 * a genuinely empty directory from an access, shell, parse, or timeout failure.
 */
enum class RootFailureReason {
    ROOT_DISABLED,
    NOT_AUTHORIZED,
    SHELL_UNAVAILABLE,
    PERMISSION_DENIED,
    COMMAND_FAILED,
    PARSE_FAILED,
    TIMEOUT
}

/**
 * Pure-Kotlin diagnostic snapshot of the last root shell or listing operation.
 * Free of Android framework imports so it can be unit-tested in plain JUnit.
 */
data class RootDiagnostics(
    val path: String = "",
    val mountMasterActive: Boolean = false,
    val suPath: String = "",
    val reason: RootFailureReason? = null,
    val exitCode: Int = 0,
    val stderrSummary: String = "",
    val stdoutSample: String = ""
)

/**
 * Structured outcome of listing a root-protected directory.
 */
sealed class RootListResult {
    data class Success(val files: List<File>) : RootListResult()
    data class Failure(
        val reason: RootFailureReason,
        val exitCode: Int = -1,
        val detail: String = "",
        val diagnostics: RootDiagnostics? = null
    ) : RootListResult()
}

/**
 * Pure-Kotlin command builder and output parser for root directory listings.
 *
 * Intentionally free of Android framework / `android.util.Log` imports so it can
 * be exercised directly by plain-JUnit tests.
 */
object RootListingParser {

    private val ANSI_ESCAPE_REGEX = Regex("""\u001B\[[0-9;?]*[ -/]*[@-~]""")

    // Toybox / GNU ISO date format:
    //   drwxr-xr-x 2 root root 4096 2026-01-01 00:00 bin
    //   drwxr-xr-x 2 root root 4096 2026-01-01 00:00:12.123456789 bin
    //   crw-rw-rw- 1 root root 1, 3 2026-01-01 00:00 null
    //   drwxr-xr-x ? root root 4096 2026-01-01 00:00 selinux_partial
    private val LS_ISO_REGEX = Regex(
        """^([\-dlcbps][rwxstST\-?]{9}[.+@]?)\s+(?:\d+|\?)\s+(\S+)\s+(\S+)\s+(?:(\d+)|\d+,\s*\d+|\?)\s+(\d{4}-\d{2}-\d{2}\s+\d{2}:\d{2}(?::\d{2})?)(?:\.\d+)?(?:\s+[+-]\d{4})?\s+(.+)$"""
    )

    // BusyBox / GNU classic date format:
    //   drwxr-xr-x 2 root root 4096 Jan  1 00:00 my folder
    //   drwxr-xr-x 2 root root 4096 Jan  1  2026 my folder
    //   crw-rw-rw- 1 root root 1, 3 Jan  1 00:00 null
    private val LS_CLASSIC_REGEX = Regex(
        """^([\-dlcbps][rwxstST\-?]{9}[.+@]?)\s+(?:\d+|\?)\s+(\S+)\s+(\S+)\s+(?:(\d+)|\d+,\s*\d+|\?)\s+([A-Za-z]{3}\s+\d{1,2}\s+(?:\d{2}:\d{2}|\d{4}))\s+(.+)$"""
    )

    // Partial SELinux lstat denial format emitted by Toybox/GNU ls on Android 14-17:
    //   d????????? ? ? ? ? ? restricted_dir
    //   -????????? ? ? ? ? ? restricted_file
    //   ?????????? ? ? ? ? ? unknown_entry
    private val LS_PARTIAL_SELINUX_REGEX = Regex(
        """^([\-dlcbps?][rwxstST\-?]{9}[.+@]?)\s+\?\s+\?\s+\?\s+\?\s+\?\s+(.+)$"""
    )

    // Matches lines representing '.' or '..' entries in ls -la output
    private val LS_DOT_ENTRY_REGEX = Regex(""".*\s+(\.\.?)(?:\s+->\s+.*)?$""")

    fun normalizeRootPath(path: String): String {
        if (path.isEmpty() || path == "/") return "/"
        return path.trimEnd('/').ifEmpty { "/" }
    }

    fun escapeShellPath(path: String): String {
        return path.replace("'", "'\\''")
    }

    fun stripAnsi(line: String): String {
        return if (line.indexOf('\u001B') >= 0) ANSI_ESCAPE_REGEX.replace(line, "") else line
    }

    /**
     * Builds a POSIX shell command that enumerates every entry (including dotfiles)
     * in [path] with `stat`, without relying on BusyBox-incompatible `%N`.
     *
     * Output format (8 pipe-delimited fields):
     * `<dirFlag>|<type>|<size>|<mtime>|<perms>|<owner:group>|<symlinkTarget>|<fullPath>`
     * Placing `<fullPath>` last preserves filenames containing `|`, quotes, or ` -> `.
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
            "t=''; [ -L \"\$f\" ] && t=\$(readlink \"\$f\" 2>/dev/null); " +
            "o=\$(stat -c \"%F|%s|%Y|%A (%a)|%U:%G\" \"\$f\" 2>/dev/null); " +
            "if [ -n \"\$o\" ]; then " +
            "printf '%s|%s|%s|%s\\n' \"\$d\" \"\$o\" \"\$t\" \"\$f\"; " +
            "fi; " +
            "fi; " +
            "fi; " +
            "done"
    }

    /**
     * Builds a single batched shell command to resolve which symlink paths in [paths]
     * point to directories (`[ -d "$p" ]`). Emits one line per directory symlink path.
     */
    fun buildDirSymlinkProbeCommand(paths: List<String>): String {
        if (paths.isEmpty()) return ""
        val quoted = paths.joinToString(" ") { "'${escapeShellPath(it)}'" }
        return "for p in $quoted; do [ -d \"\$p\" ] && printf '%s\\n' \"\$p\"; done"
    }

    /**
     * Parses lines emitted by [buildStatListCommand] (8-field format) as well as
     * legacy 7-field (`<dirFlag>|...|<name>`) and 6-field `stat` lines.
     */
    fun parseStatOutput(path: String, lines: List<String>): List<RootFile> {
        val normPath = normalizeRootPath(path)
        val results = mutableListOf<RootFile>()

        for (rawLine in lines) {
            val line = stripAnsi(rawLine)
            if (line.isBlank()) continue

            val dirFlag: Boolean?
            val fType: String
            val size: Long
            val modified: Long
            val perms: String
            val ownerGroup: String
            var symlinkTarget = ""
            val nameRaw: String
            val hasExplicitSymlinkField: Boolean

            val eight = line.split("|", limit = 8)
            val isEightFieldFormat = eight.size == 8 &&
                (eight[0] == "0" || eight[0] == "1") &&
                eight[2].toLongOrNull() != null &&
                eight[3].toLongOrNull() != null &&
                eight[7].startsWith("/") &&
                (eight[6].isEmpty() || eight[1].contains("link", ignoreCase = true))
            if (isEightFieldFormat) {
                dirFlag = eight[0] == "1"
                fType = eight[1]
                size = eight[2].toLongOrNull() ?: 0L
                modified = (eight[3].toLongOrNull() ?: 0L) * 1000L
                perms = eight[4]
                ownerGroup = eight[5]
                symlinkTarget = eight[6].trim()
                nameRaw = eight[7]
                hasExplicitSymlinkField = true
            } else {
                val seven = line.split("|", limit = 7)
                if (seven.size == 7 && (seven[0] == "0" || seven[0] == "1")) {
                    dirFlag = seven[0] == "1"
                    fType = seven[1]
                    size = seven[2].toLongOrNull() ?: 0L
                    modified = (seven[3].toLongOrNull() ?: 0L) * 1000L
                    perms = seven[4]
                    ownerGroup = seven[5]
                    nameRaw = seven[6]
                    hasExplicitSymlinkField = false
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
                    hasExplicitSymlinkField = false
                }
            }

            var fileName = nameRaw.trim()
            // Guard against BusyBox literal "%N" when legacy stat %N is unsupported
            if (fileName == "%N") continue

            var isSymlink = fType.contains("link", ignoreCase = true) || symlinkTarget.isNotEmpty()

            if (!hasExplicitSymlinkField) {
                if (isSymlink && fileName.contains(" -> ")) {
                    val symParts = fileName.split(" -> ", limit = 2)
                    fileName = unwrapPairedStatQuotes(symParts[0].trim())
                    symlinkTarget = unwrapPairedStatQuotes(symParts[1].trim())
                } else {
                    fileName = unwrapPairedStatQuotes(fileName)
                }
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
     * Unwraps paired quoting added by GNU/Toybox `stat -c %N` (e.g. `'foo'` or `` `foo' ``)
     * without stripping legitimate unmatched or internal quotes from filenames.
     */
    private fun unwrapPairedStatQuotes(raw: String): String {
        if (raw.length >= 2) {
            val first = raw.first()
            val last = raw.last()
            if ((first == '\'' && last == '\'') ||
                (first == '`' && last == '\'') ||
                (first == '"' && last == '"')
            ) {
                return raw.substring(1, raw.length - 1)
            }
        }
        return raw
    }

    /**
     * Parses `ls -la` output across Android Toybox (8-column ISO date),
     * BusyBox / GNU (9-column classic date), `/dev` device-node lines,
     * ANSI-colored output, and partial SELinux `?` rows.
     *
     * @param symlinkDirPaths Set of full paths (or entry names) known to be directory symlinks.
     */
    fun parseLsOutput(
        path: String,
        lines: List<String>,
        nowMs: Long = System.currentTimeMillis(),
        symlinkDirPaths: Set<String> = emptySet()
    ): List<RootFile> {
        val normPath = normalizeRootPath(path)
        val results = mutableListOf<RootFile>()

        for (rawLine in lines) {
            val trimmed = stripAnsi(rawLine).trim()
            if (trimmed.isEmpty() || trimmed.startsWith("total ")) continue

            val perms: String
            val owner: String
            val group: String
            val size: Long
            val modifiedMs: Long
            val rawEntry: String

            val isoMatch = LS_ISO_REGEX.matchEntire(trimmed)
            if (isoMatch != null) {
                perms = isoMatch.groupValues[1]
                owner = isoMatch.groupValues[2]
                group = isoMatch.groupValues[3]
                size = isoMatch.groupValues[4].toLongOrNull() ?: 0L
                modifiedMs = parseIsoTimestamp(isoMatch.groupValues[5]) ?: nowMs
                rawEntry = isoMatch.groupValues[6]
            } else {
                val classicMatch = LS_CLASSIC_REGEX.matchEntire(trimmed)
                if (classicMatch != null) {
                    perms = classicMatch.groupValues[1]
                    owner = classicMatch.groupValues[2]
                    group = classicMatch.groupValues[3]
                    size = classicMatch.groupValues[4].toLongOrNull() ?: 0L
                    modifiedMs = parseClassicTimestamp(classicMatch.groupValues[5], nowMs) ?: nowMs
                    rawEntry = classicMatch.groupValues[6]
                } else {
                    val partialMatch = LS_PARTIAL_SELINUX_REGEX.matchEntire(trimmed) ?: continue
                    perms = partialMatch.groupValues[1]
                    owner = "?"
                    group = "?"
                    size = 0L
                    modifiedMs = nowMs
                    rawEntry = partialMatch.groupValues[2]
                }
            }

            val isSymlink = perms.startsWith("l")
            val (name, target) = if (isSymlink && rawEntry.contains(" -> ")) {
                val s = rawEntry.split(" -> ", limit = 2)
                s[0].trim() to s[1].trim()
            } else {
                rawEntry.trim() to ""
            }

            val docName = name.substringAfterLast('/')
            if (docName.isEmpty() || docName == "." || docName == "..") continue

            val fullEntryPath = if (normPath == "/") "/$docName" else "$normPath/$docName"
            val isDir = perms.startsWith("d") ||
                (isSymlink && (symlinkDirPaths.contains(fullEntryPath) || symlinkDirPaths.contains(docName)))

            results.add(
                RootFile(
                    parentPath = normPath,
                    docName = docName,
                    isDir = isDir,
                    docLength = size,
                    docLastModified = modifiedMs,
                    posixPermissions = perms,
                    ownerGroup = "$owner:$group",
                    isSymlink = isSymlink,
                    symlinkTarget = target
                )
            )
        }

        return results
    }

    /**
     * Returns true when `ls -la` emitted non-trivial lines (excluding blank lines,
     * `total N`, `.`, and `..`) yet [parsedCount] is 0 — indicating a parser/format
     * mismatch rather than a genuinely empty directory.
     */
    fun hasUnparsedNonTrivialLines(lines: List<String>, parsedCount: Int): Boolean {
        if (parsedCount > 0) return false
        for (rawLine in lines) {
            val trimmed = stripAnsi(rawLine).trim()
            if (trimmed.isEmpty()) continue
            if (trimmed.startsWith("total ")) continue
            if (trimmed == "." || trimmed == "..") continue
            if (LS_DOT_ENTRY_REGEX.matches(trimmed)) continue
            return true
        }
        return false
    }

    private fun parseIsoTimestamp(dateStr: String): Long? {
        val pattern = if (dateStr.count { it == ':' } >= 2) {
            "yyyy-MM-dd HH:mm:ss"
        } else {
            "yyyy-MM-dd HH:mm"
        }
        return try {
            SimpleDateFormat(pattern, Locale.US).parse(dateStr)?.time
        } catch (_: Exception) {
            null
        }
    }

    private fun parseClassicTimestamp(dateStr: String, nowMs: Long): Long? {
        val normalized = dateStr.trim().replace(Regex("\\s+"), " ")
        return try {
            if (normalized.contains(":")) {
                val cal = Calendar.getInstance().apply { timeInMillis = nowMs }
                val year = cal.get(Calendar.YEAR)
                SimpleDateFormat("MMM d HH:mm yyyy", Locale.US).parse("$normalized $year")?.time
            } else {
                SimpleDateFormat("MMM d yyyy", Locale.US).parse(normalized)?.time
            }
        } catch (_: Exception) {
            null
        }
    }
}
