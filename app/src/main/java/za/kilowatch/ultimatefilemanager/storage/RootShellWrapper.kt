package za.kilowatch.ultimatefilemanager.storage

import android.content.Context
import android.os.Looper
import android.util.Log
import com.topjohnwu.superuser.Shell
import za.kilowatch.ultimatefilemanager.settings.RootPreferenceManager
import java.io.ByteArrayOutputStream
import java.io.FilterInputStream
import java.io.FilterOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.TimeUnit

/**
 * Superuser shell engine for root partition inspection, traversal, and I/O.
 * Backed by libsu ([Shell]) and elevated shell execution.
 */
object RootShellWrapper {

    private const val TAG = "RootShellWrapper"
    private const val SHELL_TIMEOUT_SECONDS = 15L
    private const val STREAM_CLOSE_TIMEOUT_SECONDS = 30L

    private val SAFE_CHMOD_REGEX = Regex("""^[0-7]{3,4}$|^[ugoa]*[+\-=][rwxXst]+(,[ugoa]*[+\-=][rwxXst]+)*$""")
    private val SAFE_OWNER_REGEX = Regex("""^[A-Za-z0-9_.\-]+$""")
    private val SAFE_SELINUX_REGEX = Regex("""^[A-Za-z0-9_.\-:]+$""")

    private val KNOWN_SU_PATHS = listOf(
        "/system/bin/su",
        "/system/xbin/su",
        "/sbin/su",
        "/debug_ramdisk/su",
        "/vendor/bin/su",
        "/data/adb/ksu/bin/su",
        "/data/adb/ap/bin/su",
        "/su/bin/su"
    )

    data class CommandResult(
        val code: Int,
        val stdout: List<String>,
        val stderr: List<String>
    )

    private val shellLock = Any()

    @Volatile
    private var managedShell: Shell? = null

    @Volatile
    private var isMountMasterActive = true

    @Volatile
    private var resolvedSuPath: String = "su"

    @Volatile
    private var lastDiagnostics: RootDiagnostics = RootDiagnostics()

    /**
     * Indicates whether the root shell was initialized with master/global mount namespace mode.
     */
    fun isMountMaster(): Boolean = isMountMasterActive

    /**
     * Returns the resolved `su` binary path cached from the active root shell.
     */
    fun getResolvedSuPath(): String = resolvedSuPath

    /**
     * Returns the latest diagnostic snapshot for UI display and user bug reports.
     */
    fun getLastDiagnostics(): RootDiagnostics = lastDiagnostics

    /**
     * Strictly non-blocking check of whether UFM currently holds an alive, authorized root shell.
     * Safe to call on the main thread and never triggers a `su` prompt.
     */
    fun isShellActive(): Boolean {
        return try {
            managedShell?.let { it.isAlive && it.isRoot } == true
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Acquires an active root shell instance with automatic mount-master -> standard `su` fallback.
     *
     * Uses isolated [Shell.Builder.build] instances so a non-root fallback shell from libsu's
     * global singleton never poisons subsequent root requests. Non-root or dead shells are
     * immediately closed and never cached.
     */
    fun getActiveShell(forceRefresh: Boolean = false): Shell? {
        if (!forceRefresh) {
            managedShell?.let { existing ->
                if (existing.isAlive && existing.isRoot) {
                    return existing
                }
            }
        }

        synchronized(shellLock) {
            if (!forceRefresh) {
                managedShell?.let { existing ->
                    if (existing.isAlive && existing.isRoot) {
                        return existing
                    }
                }
            }

            managedShell?.let { stale ->
                runCatching { stale.close() }
                managedShell = null
            }

            var mountMasterError = ""

            // Attempt 1: Global mount namespace (--mount-master)
            val mountMasterShell = try {
                Shell.Builder.create()
                    .setFlags(Shell.FLAG_MOUNT_MASTER)
                    .setTimeout(SHELL_TIMEOUT_SECONDS)
                    .build()
            } catch (e: Exception) {
                mountMasterError = e.message.orEmpty()
                Log.w(TAG, "Mount-master shell build threw exception, falling back to standard su", e)
                null
            }

            if (mountMasterShell != null && mountMasterShell.isAlive && mountMasterShell.isRoot) {
                managedShell = mountMasterShell
                isMountMasterActive = true
                resolveSuBinaryPath(mountMasterShell)
                lastDiagnostics = RootDiagnostics(
                    mountMasterActive = true,
                    suPath = resolvedSuPath,
                    exitCode = 0
                )
                return mountMasterShell
            } else if (mountMasterShell != null) {
                Log.w(
                    TAG,
                    "Mount-master shell unavailable (isRoot=${mountMasterShell.isRoot}, isAlive=${mountMasterShell.isAlive}); closing and falling back to standard su"
                )
                runCatching { mountMasterShell.close() }
            }

            // Attempt 2: Standard su without --mount-master
            var standardError = ""
            val standardShell = try {
                Shell.Builder.create()
                    .setTimeout(SHELL_TIMEOUT_SECONDS)
                    .build()
            } catch (e: Exception) {
                standardError = e.message.orEmpty()
                Log.e(TAG, "Standard root shell acquisition failed", e)
                null
            }

            if (standardShell != null && standardShell.isAlive && standardShell.isRoot) {
                managedShell = standardShell
                isMountMasterActive = false
                resolveSuBinaryPath(standardShell)
                lastDiagnostics = RootDiagnostics(
                    mountMasterActive = false,
                    suPath = resolvedSuPath,
                    exitCode = 0
                )
                return standardShell
            } else if (standardShell != null) {
                Log.w(
                    TAG,
                    "Standard shell returned non-root (isRoot=${standardShell.isRoot}, isAlive=${standardShell.isAlive}); closing without caching"
                )
                runCatching { standardShell.close() }
            }

            val errSummary = listOf(mountMasterError, standardError)
                .filter { it.isNotBlank() }
                .joinToString("; ")
                .ifBlank { "su returned non-root or permission denied" }
            lastDiagnostics = RootDiagnostics(
                mountMasterActive = false,
                suPath = resolvedSuPath,
                reason = RootFailureReason.SHELL_UNAVAILABLE,
                exitCode = -1,
                stderrSummary = errSummary
            )
            return null
        }
    }

    private fun resolveSuBinaryPath(shell: Shell) {
        try {
            val res = runCommandDetailed(shell, "command -v su 2>/dev/null || which su 2>/dev/null")
            val candidate = res.stdout.firstOrNull()?.trim().orEmpty()
            if (candidate.startsWith("/")) {
                resolvedSuPath = candidate
                return
            }
            for (path in KNOWN_SU_PATHS) {
                if (File(path).exists()) {
                    resolvedSuPath = path
                    return
                }
            }
            resolvedSuPath = "su"
        } catch (_: Exception) {
            resolvedSuPath = "su"
        }
    }

    /**
     * Closes and clears any cached root shell instance.
     * Safe to invoke from any thread; dispatches blocking close off the main thread to avoid ANRs.
     */
    fun closeShell() {
        val closeAction = {
            synchronized(shellLock) {
                managedShell?.let { runCatching { it.close() } }
                managedShell = null
            }
            runCatching { Shell.getCachedShell()?.close() }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            Thread({ closeAction() }, "ufm-root-close").apply { isDaemon = true }.start()
        } else {
            closeAction()
        }
    }

    /**
     * Checks whether superuser shell is authorized and active.
     * - Guaranteed non-blocking on the main thread (never spawns or acquires su locks on UI thread).
     * - When [context] is null, checks cached active shell only and never spawns `su` passively
     *   (respecting SEC-POLICY #2).
     */
    fun isAuthorized(context: Context? = null): Boolean {
        if (context == null) {
            return isShellActive()
        }
        if (!RootPreferenceManager.isRootEnabled(context)) {
            return false
        }
        return try {
            if (Looper.myLooper() == Looper.getMainLooper()) {
                isShellActive() ||
                    Shell.isAppGrantedRoot() == true ||
                    Shell.getCachedShell()?.isRoot == true
            } else {
                isShellActive() || getActiveShell()?.isRoot == true
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun matchesPathPrefix(path: String, prefix: String): Boolean {
        val cleanPrefix = prefix.trimEnd('/')
        return path == cleanPrefix || path.startsWith("$cleanPrefix/")
    }

    /**
     * Checks whether [path] is within the root system filesystem hierarchy.
     */
    fun isRootPath(path: String): Boolean {
        if (path.isEmpty()) return false
        if (path.startsWith("saf://") || path.startsWith("smb://") || path.startsWith("sftp://") ||
            path.startsWith("ftp://") || path.startsWith("nfs://") || path.startsWith("content://") ||
            path.startsWith("http://") || path.startsWith("https://")
        ) {
            return false
        }
        if (matchesPathPrefix(path, "/storage") ||
            matchesPathPrefix(path, "/sdcard") ||
            matchesPathPrefix(path, "/mnt/user") ||
            matchesPathPrefix(path, "/mnt/runtime") ||
            matchesPathPrefix(path, "/mnt/expand") ||
            matchesPathPrefix(path, "/mnt/sdcard")
        ) {
            return false
        }
        // Exclude UFM's own internal cache & files directories (e.g. root_staging, protected_staging)
        val app = try {
            za.kilowatch.ultimatefilemanager.UfmApplication.instance
        } catch (_: Throwable) {
            null
        }
        if (app != null) {
            try {
                val cachePath = app.cacheDir?.absolutePath
                if (!cachePath.isNullOrEmpty() && matchesPathPrefix(path, cachePath)) {
                    return false
                }
                val filesPath = app.filesDir?.absolutePath
                if (!filesPath.isNullOrEmpty() && matchesPathPrefix(path, filesPath)) {
                    return false
                }
            } catch (_: Throwable) {
            }
        }
        return path == "/" || path.startsWith("/")
    }

    fun escapeShellPath(path: String): String {
        return RootListingParser.escapeShellPath(path)
    }

    /**
     * Executes [cmd] on [shell] capturing stdout and stderr into separate lists
     * so error diagnostics never pollute structured stdout.
     */
    fun runCommandDetailed(shell: Shell, cmd: String): CommandResult {
        return try {
            val out = ArrayList<String>()
            val err = ArrayList<String>()
            val result = shell.newJob().add(cmd).to(out, err).exec()
            CommandResult(result.code, out, err)
        } catch (e: Exception) {
            Log.e(TAG, "Error executing root cmd: $cmd", e)
            CommandResult(-1, emptyList(), listOf(e.message ?: "Shell execution exception"))
        }
    }

    fun runCommand(cmd: String): Pair<Int, List<String>> {
        val shell = getActiveShell()
        if (shell == null || !shell.isAlive || !shell.isRoot) {
            return Pair(-1, emptyList())
        }
        val res = runCommandDetailed(shell, cmd)
        return Pair(res.code, res.stdout)
    }

    /**
     * Checks if a file or directory exists in root filesystem.
     */
    fun exists(path: String): Boolean {
        return try {
            val safePath = escapeShellPath(path)
            val (code, _) = runCommand("test -e '$safePath' || test -L '$safePath'")
            code == 0
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Gets file size in bytes for a root path.
     */
    fun getFileSize(path: String): Long {
        return try {
            val safePath = escapeShellPath(path)
            val (code, out) = runCommand("stat -c \"%s\" '$safePath' 2>/dev/null")
            if (code == 0 && out.isNotEmpty()) out.first().trim().toLongOrNull() ?: 0L else 0L
        } catch (_: Exception) {
            0L
        }
    }

    /**
     * Gets last modified timestamp in ms for a root path.
     */
    fun getLastModified(path: String): Long {
        return try {
            val safePath = escapeShellPath(path)
            val (code, out) = runCommand("stat -c \"%Y\" '$safePath' 2>/dev/null")
            if (code == 0 && out.isNotEmpty()) (out.first().trim().toLongOrNull() ?: 0L) * 1000L else 0L
        } catch (_: Exception) {
            0L
        }
    }

    private fun recordFailure(
        path: String,
        reason: RootFailureReason,
        exitCode: Int,
        stderr: List<String> = emptyList(),
        stdoutSample: List<String> = emptyList(),
        fallbackDetail: String = ""
    ): RootListResult.Failure {
        val errText = stderr.filter { it.isNotBlank() }.take(3).joinToString(" | ").take(240)
        val outSample = stdoutSample.filter { it.isNotBlank() }.take(3).joinToString(" | ").take(240)
        val detail = errText.ifBlank { fallbackDetail }
        val diag = RootDiagnostics(
            path = path,
            mountMasterActive = isMountMasterActive,
            suPath = resolvedSuPath,
            reason = reason,
            exitCode = exitCode,
            stderrSummary = errText,
            stdoutSample = outSample
        )
        lastDiagnostics = diag
        return RootListResult.Failure(
            reason = reason,
            exitCode = exitCode,
            detail = detail,
            diagnostics = diag
        )
    }

    /**
     * Lists children of [path] as [RootFile] objects with detailed POSIX metadata,
     * distinguishing a genuinely empty directory ([RootListResult.Success] with empty list)
     * from a root shell, permission, parse, or timeout failure ([RootListResult.Failure]).
     */
    fun listFilesDetailed(path: String): RootListResult {
        val normPath = RootListingParser.normalizeRootPath(path)
        val safePath = escapeShellPath(normPath)

        val shell = getActiveShell()
        if (shell == null || !shell.isAlive || !shell.isRoot) {
            return recordFailure(
                path = normPath,
                reason = RootFailureReason.SHELL_UNAVAILABLE,
                exitCode = -1,
                stderr = listOf(lastDiagnostics.stderrSummary),
                fallbackDetail = "Root shell unavailable or superuser permission not granted"
            )
        }

        // Verify target directory exists and is accessible before enumerating
        val dirRes = runCommandDetailed(shell, "test -d '$safePath'")
        if (dirRes.code != 0) {
            if (!shell.isAlive) {
                closeShell()
                return recordFailure(
                    path = normPath,
                    reason = RootFailureReason.TIMEOUT,
                    exitCode = dirRes.code,
                    stderr = dirRes.stderr,
                    fallbackDetail = "Root shell disconnected or timed out"
                )
            }
            val combined = dirRes.stderr + dirRes.stdout
            val denied = combined.any { it.contains("Permission denied", ignoreCase = true) }
            return recordFailure(
                path = normPath,
                reason = if (denied) RootFailureReason.PERMISSION_DENIED else RootFailureReason.COMMAND_FAILED,
                exitCode = dirRes.code,
                stderr = dirRes.stderr,
                fallbackDetail = combined.firstOrNull().orEmpty()
            )
        }

        // Tier 1 (Primary): POSIX stat loop without BusyBox %N dependency.
        // Tolerate non-zero exit codes whenever valid entries were emitted (partial SELinux denials).
        val statCmd = RootListingParser.buildStatListCommand(normPath)
        val statRes = runCommandDetailed(shell, statCmd)
        if (statRes.stdout.isNotEmpty()) {
            val parsedStat = RootListingParser.parseStatOutput(normPath, statRes.stdout)
            if (parsedStat.isNotEmpty()) {
                lastDiagnostics = RootDiagnostics(
                    path = normPath,
                    mountMasterActive = isMountMasterActive,
                    suPath = resolvedSuPath,
                    exitCode = statRes.code,
                    stderrSummary = statRes.stderr.take(2).joinToString(" | ").take(200)
                )
                return RootListResult.Success(parsedStat)
            }
        }

        // Tier 2 (Fallback): `LC_ALL=C command ls -la` with trailing slash so directory symlinks
        // like /etc, /bin, /vendor enumerate their target directory contents.
        val lsTarget = if (normPath == "/") "/" else "$safePath/"
        val lsRes = runCommandDetailed(shell, "LC_ALL=C command ls -la '$lsTarget'")
        val initialParsed = RootListingParser.parseLsOutput(normPath, lsRes.stdout)

        if (initialParsed.isNotEmpty()) {
            // Batch-resolve symlink-to-directory targets so /etc, /bin, /vendor open as folders
            val symlinkPaths = initialParsed
                .filter { it.isSymlink && !it.isDirectory }
                .map { it.absolutePath }
            val finalParsed = if (symlinkPaths.isNotEmpty()) {
                val probeCmd = RootListingParser.buildDirSymlinkProbeCommand(symlinkPaths)
                val probeRes = runCommandDetailed(shell, probeCmd)
                val dirSymlinkSet = probeRes.stdout.map { it.trim() }.filter { it.isNotEmpty() }.toSet()
                if (dirSymlinkSet.isNotEmpty()) {
                    RootListingParser.parseLsOutput(
                        path = normPath,
                        lines = lsRes.stdout,
                        symlinkDirPaths = dirSymlinkSet
                    )
                } else {
                    initialParsed
                }
            } else {
                initialParsed
            }
            lastDiagnostics = RootDiagnostics(
                path = normPath,
                mountMasterActive = isMountMasterActive,
                suPath = resolvedSuPath,
                exitCode = lsRes.code,
                stderrSummary = lsRes.stderr.take(2).joinToString(" | ").take(200)
            )
            return RootListResult.Success(finalParsed)
        }

        // Zero parsed entries: determine whether this was a shell failure, parse failure, or genuine empty dir
        if (!shell.isAlive) {
            closeShell()
            return recordFailure(
                path = normPath,
                reason = RootFailureReason.TIMEOUT,
                exitCode = lsRes.code,
                stderr = lsRes.stderr,
                fallbackDetail = "Root shell disconnected or timed out during ls"
            )
        }

        if (lsRes.code != 0) {
            val combined = lsRes.stderr + lsRes.stdout
            val denied = combined.any { it.contains("Permission denied", ignoreCase = true) }
            return recordFailure(
                path = normPath,
                reason = if (denied) RootFailureReason.PERMISSION_DENIED else RootFailureReason.COMMAND_FAILED,
                exitCode = lsRes.code,
                stderr = lsRes.stderr,
                stdoutSample = lsRes.stdout,
                fallbackDetail = combined.firstOrNull().orEmpty()
            )
        }

        if (RootListingParser.hasUnparsedNonTrivialLines(lsRes.stdout, 0)) {
            Log.w(
                TAG,
                "Root ls -la returned ${lsRes.stdout.size} lines for $normPath but 0 parsed; sample=${lsRes.stdout.take(3)}"
            )
            return recordFailure(
                path = normPath,
                reason = RootFailureReason.PARSE_FAILED,
                exitCode = lsRes.code,
                stderr = lsRes.stderr,
                stdoutSample = lsRes.stdout,
                fallbackDetail = "Directory listing output could not be parsed"
            )
        }

        lastDiagnostics = RootDiagnostics(
            path = normPath,
            mountMasterActive = isMountMasterActive,
            suPath = resolvedSuPath,
            exitCode = 0
        )
        return RootListResult.Success(emptyList())
    }

    /**
     * Lists children of [path] as [RootFile] objects with detailed POSIX metadata.
     * Prefer [listFilesDetailed] when callers need to distinguish empty folders from errors.
     */
    fun listFiles(path: String): List<File> {
        return when (val result = listFilesDetailed(path)) {
            is RootListResult.Success -> result.files
            is RootListResult.Failure -> emptyList()
        }
    }

    /**
     * Fast directory child name listing using `ls -1a` without the heavy POSIX stat loop.
     * Returns null if the directory cannot be listed or is inaccessible.
     */
    fun list(path: String): List<String>? {
        val normPath = RootListingParser.normalizeRootPath(path)
        val safePath = escapeShellPath(normPath)
        val lsTarget = if (normPath == "/") "/" else "$safePath/"
        val (code, output) = runCommand("LC_ALL=C command ls -1a '$lsTarget' 2>/dev/null")
        if (code != 0 && output.isEmpty()) return null
        return output.map { it.trim() }.filter { it.isNotEmpty() && it != "." && it != ".." }
    }

    /**
     * Creates a directory in root filesystem.
     */
    fun mkdir(path: String): Boolean {
        remount(path, rw = true)
        val safePath = escapeShellPath(path)
        val (code, _) = runCommand("mkdir -p '$safePath'")
        return code == 0
    }

    /**
     * Creates an empty file in root filesystem.
     */
    fun createFile(path: String): Boolean {
        remount(path, rw = true)
        val safePath = escapeShellPath(path)
        val (code, _) = runCommand("touch '$safePath'")
        return code == 0
    }

    /**
     * Deletes a file or directory recursively from root filesystem.
     */
    fun delete(path: String): Boolean {
        remount(path, rw = true)
        val safePath = escapeShellPath(path)
        val (code, _) = runCommand("rm -rf '$safePath'")
        return code == 0
    }

    /**
     * Copies files or directories in root partitions.
     */
    fun copy(src: String, dest: String): Boolean {
        return try {
            remount(dest, rw = true)
            val safeSrc = escapeShellPath(src)
            val safeDest = escapeShellPath(dest)
            val (code, _) = runCommand("cp -rf '$safeSrc' '$safeDest'")
            code == 0
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Moves / renames files or directories in root partitions.
     */
    fun move(src: String, dest: String): Boolean {
        return try {
            remount(dest, rw = true)
            remount(src, rw = true)
            val safeSrc = escapeShellPath(src)
            val safeDest = escapeShellPath(dest)
            val (code, _) = runCommand("mv '$safeSrc' '$safeDest'")
            code == 0
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Changes POSIX permissions (e.g. "0644" or "0755") on a root path.
     */
    fun chmod(path: String, mode: String): Boolean {
        val cleanMode = mode.trim()
        if (!SAFE_CHMOD_REGEX.matches(cleanMode)) {
            Log.w(TAG, "Rejected invalid chmod mode: $cleanMode")
            return false
        }
        remount(path, rw = true)
        val safePath = escapeShellPath(path)
        val (code, _) = runCommand("chmod '$cleanMode' '$safePath'")
        return code == 0
    }

    /**
     * Changes owner and group on a root path.
     */
    fun chown(path: String, owner: String, group: String): Boolean {
        val cleanOwner = owner.trim()
        val cleanGroup = group.trim()
        if (!SAFE_OWNER_REGEX.matches(cleanOwner) || !SAFE_OWNER_REGEX.matches(cleanGroup)) {
            Log.w(TAG, "Rejected invalid chown spec: $cleanOwner:$cleanGroup")
            return false
        }
        remount(path, rw = true)
        val safePath = escapeShellPath(path)
        val (code, _) = runCommand("chown '$cleanOwner:$cleanGroup' '$safePath'")
        return code == 0
    }

    /**
     * Remounts a partition as read-write (rw) or read-only (ro).
     * Skips unnecessary remounts on `/data` and `/cache` when requesting `rw`.
     */
    fun remount(path: String, rw: Boolean): Boolean {
        val normPath = RootListingParser.normalizeRootPath(path)
        if (rw && (matchesPathPrefix(normPath, "/data") || matchesPathPrefix(normPath, "/cache"))) {
            return true
        }
        val mode = if (rw) "rw" else "ro"
        val safePath = escapeShellPath(normPath)
        val (code, _) = runCommand(
            "tp='$safePath'; [ ! -e \"\$tp\" ] && tp=\$(dirname \"\$tp\"); " +
                "mp=\$(df \"\$tp\" 2>/dev/null | tail -n 1 | awk '{print \$NF}'); " +
                "if [ -n \"\$mp\" ] && [ -d \"\$mp\" ]; then mount -o $mode,remount \"\$mp\" 2>/dev/null; else " +
                "mount -o $mode,remount \"\$tp\" 2>/dev/null || mount -o $mode,remount / 2>/dev/null || mount -o $mode,remount /system 2>/dev/null; fi"
        )
        return code == 0
    }

    /**
     * Retrieves POSIX permissions string (e.g., "-rw-r--r--" or "rwxr-xr-x (0755)")
     */
    fun getPosixPermissions(path: String): String? {
        val safePath = escapeShellPath(path)
        val (code, out) = runCommand("stat -c \"%A (%a)\" '$safePath' 2>/dev/null || ls -ld '$safePath' 2>/dev/null")
        if (code == 0 && out.isNotEmpty()) {
            val line = out.first().trim()
            return if (line.isNotEmpty()) line else null
        }
        return null
    }

    /**
     * Retrieves owner and group (e.g. "root : root" or "system : system")
     */
    fun getOwnerGroup(path: String): String? {
        val safePath = escapeShellPath(path)
        val (code, out) = runCommand("stat -c \"%U : %G\" '$safePath' 2>/dev/null")
        if (code == 0 && out.isNotEmpty()) {
            val line = out.first().trim()
            return if (line.isNotEmpty()) line else null
        }
        return null
    }

    /**
     * Retrieves SELinux security context (e.g. "u:object_r:system_file:s0")
     */
    fun getSelinuxContext(path: String): String? {
        val safePath = escapeShellPath(path)
        val (code, out) = runCommand("stat -c \"%C\" '$safePath' 2>/dev/null || ls -Zd '$safePath' 2>/dev/null")
        if (code == 0 && out.isNotEmpty()) {
            val line = out.first().trim()
            if (line.isNotEmpty() && line != "?") {
                return line.split(" ").firstOrNull { it.contains(":") } ?: line
            }
        }
        return null
    }

    /**
     * Sets SELinux security context (e.g. "u:object_r:system_file:s0") on a root path.
     */
    fun setSelinuxContext(path: String, context: String): Boolean {
        val cleanContext = context.trim()
        if (cleanContext.isEmpty() || !SAFE_SELINUX_REGEX.matches(cleanContext)) {
            Log.w(TAG, "Rejected invalid SELinux context: $cleanContext")
            return false
        }
        remount(path, rw = true)
        val safePath = escapeShellPath(path)
        val safeContext = escapeShellPath(cleanContext)
        val (code, _) = runCommand("chcon -- '$safeContext' '$safePath' 2>/dev/null")
        return code == 0
    }

    private fun startSuProcess(shellCmd: String): Process {
        val suBin = resolvedSuPath.ifBlank { "su" }
        val args = if (isMountMasterActive) {
            arrayOf(suBin, "--mount-master", "-c", shellCmd)
        } else {
            arrayOf(suBin, "-c", shellCmd)
        }
        return try {
            ProcessBuilder(*args).start()
        } catch (e: Exception) {
            isMountMasterActive = false
            ProcessBuilder(suBin, "-c", shellCmd).start()
        }
    }

    private fun spawnStderrDrainer(process: Process): Pair<ByteArrayOutputStream, Thread> {
        val errBuf = ByteArrayOutputStream()
        val t = Thread({
            try {
                process.errorStream.use { es ->
                    val buf = ByteArray(1024)
                    var read: Int
                    var total = 0
                    while (es.read(buf).also { read = it } != -1) {
                        if (total < 4096) {
                            errBuf.write(buf, 0, minOf(read, 4096 - total))
                            total += read
                        }
                    }
                }
            } catch (_: Exception) {
            }
        }, "ufm-root-stderr")
        t.isDaemon = true
        t.start()
        return errBuf to t
    }

    /**
     * Opens an [InputStream] to read a root-protected file.
     * Drains stderr, verifies process exit code on close, and cleans up the process.
     */
    fun openInputStream(path: String): InputStream {
        if (getActiveShell() == null) {
            throw IOException("Root access is not available or not authorized")
        }
        val safePath = escapeShellPath(path)
        val process = startSuProcess("cat '$safePath'")
        runCatching { process.outputStream.close() }
        val (errBuf, errThread) = spawnStderrDrainer(process)
        return object : FilterInputStream(process.inputStream) {
            private var closed = false
            private var eofReached = false

            override fun read(): Int {
                val b = super.read()
                if (b == -1) eofReached = true
                return b
            }

            override fun read(b: ByteArray, off: Int, len: Int): Int {
                val n = super.read(b, off, len)
                if (n == -1) eofReached = true
                return n
            }

            override fun close() {
                if (closed) return
                closed = true
                try {
                    super.close()
                } finally {
                    val finished = runCatching {
                        process.waitFor(STREAM_CLOSE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                    }.getOrDefault(false)
                    if (!finished) {
                        runCatching { process.destroyForcibly() }
                        runCatching { errThread.join(1000) }
                    } else {
                        runCatching { errThread.join(1000) }
                        val code = runCatching { process.exitValue() }.getOrDefault(-1)
                        // Ignore SIGPIPE (141) when caller legitimately closed stream before EOF
                        val isBenignEarlyClose = !eofReached && code == 141
                        if (code != 0 && !isBenignEarlyClose) {
                            val errMsg = errBuf.toString("UTF-8").trim()
                            throw IOException("Root read failed (exit=$code) for $path: $errMsg")
                        }
                    }
                }
            }
        }
    }

    /**
     * Opens an [OutputStream] to write to a root-protected file.
     * Waits for process exit on close and throws [IOException] on non-zero exit (e.g. EROFS)
     * so callers never race with `mv` or assume success on failed writes.
     */
    fun openOutputStream(path: String): OutputStream {
        if (getActiveShell() == null) {
            throw IOException("Root access is not available or not authorized")
        }
        remount(path, rw = true)
        val safePath = escapeShellPath(path)
        val process = startSuProcess("cat > '$safePath'")
        runCatching { process.inputStream.close() }
        val (errBuf, errThread) = spawnStderrDrainer(process)
        return object : FilterOutputStream(process.outputStream) {
            private var closed = false
            override fun write(b: ByteArray, off: Int, len: Int) {
                out.write(b, off, len)
            }
            override fun close() {
                if (closed) return
                closed = true
                try {
                    runCatching { out.flush() }
                    super.close()
                } finally {
                    val finished = runCatching {
                        process.waitFor(STREAM_CLOSE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                    }.getOrDefault(false)
                    if (!finished) {
                        runCatching { process.destroyForcibly() }
                        runCatching { errThread.join(1000) }
                        throw IOException("Root write timed out for $path")
                    }
                    runCatching { errThread.join(1000) }
                    val code = runCatching { process.exitValue() }.getOrDefault(-1)
                    if (code != 0) {
                        val errMsg = errBuf.toString("UTF-8").trim()
                        throw IOException("Root write failed (exit=$code) for $path: $errMsg")
                    }
                }
            }
        }
    }

    /**
     * Reads entire text content from a root file.
     */
    fun readText(path: String): String {
        return try {
            openInputStream(path).bufferedReader(Charsets.UTF_8).use { it.readText() }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to read root text from $path", e)
            ""
        }
    }

    /**
     * Writes text content to a root file with automatic remount.
     */
    fun writeText(path: String, text: String): Boolean {
        return try {
            openOutputStream(path).bufferedWriter(Charsets.UTF_8).use {
                it.write(text)
                it.flush()
            }
            true
        } catch (e: Exception) {
            Log.e(TAG, "Failed to write root text to $path", e)
            false
        }
    }
}
