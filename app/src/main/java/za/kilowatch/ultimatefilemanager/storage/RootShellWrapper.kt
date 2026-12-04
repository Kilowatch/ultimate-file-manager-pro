package za.kilowatch.ultimatefilemanager.storage

import android.content.Context
import android.os.Looper
import android.util.Log
import com.topjohnwu.superuser.Shell
import za.kilowatch.ultimatefilemanager.settings.RootPreferenceManager
import java.io.File
import java.io.InputStream
import java.io.OutputStream

/**
 * Superuser shell engine for root partition inspection, traversal, and I/O.
 * Backed by libsu ([Shell]) and elevated shell execution.
 */
object RootShellWrapper {

    private const val TAG = "RootShellWrapper"
    private const val SHELL_TIMEOUT_SECONDS = 15L

    private val shellLock = Any()

    @Volatile
    private var managedShell: Shell? = null

    @Volatile
    private var isMountMasterActive = true

    /**
     * Indicates whether the root shell was initialized with master/global mount namespace mode.
     */
    fun isMountMaster(): Boolean = isMountMasterActive

    /**
     * Acquires an active root shell instance with automatic mount-master → standard `su` fallback.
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

            // Attempt 1: Global mount namespace (--mount-master)
            val mountMasterShell = try {
                Shell.Builder.create()
                    .setFlags(Shell.FLAG_MOUNT_MASTER)
                    .setTimeout(SHELL_TIMEOUT_SECONDS)
                    .build()
            } catch (e: Exception) {
                Log.w(TAG, "Mount-master shell build threw exception, falling back to standard su", e)
                null
            }

            if (mountMasterShell != null && mountMasterShell.isAlive && mountMasterShell.isRoot) {
                managedShell = mountMasterShell
                isMountMasterActive = true
                return mountMasterShell
            } else if (mountMasterShell != null) {
                Log.w(
                    TAG,
                    "Mount-master shell unavailable (isRoot=${mountMasterShell.isRoot}, isAlive=${mountMasterShell.isAlive}); closing and falling back to standard su"
                )
                runCatching { mountMasterShell.close() }
            }

            // Attempt 2: Standard su without --mount-master
            val standardShell = try {
                Shell.Builder.create()
                    .setTimeout(SHELL_TIMEOUT_SECONDS)
                    .build()
            } catch (e: Exception) {
                Log.e(TAG, "Standard root shell acquisition failed", e)
                null
            }

            if (standardShell != null && standardShell.isAlive && standardShell.isRoot) {
                managedShell = standardShell
                isMountMasterActive = false
                return standardShell
            } else if (standardShell != null) {
                Log.w(
                    TAG,
                    "Standard shell returned non-root (isRoot=${standardShell.isRoot}, isAlive=${standardShell.isAlive}); closing without caching"
                )
                runCatching { standardShell.close() }
            }

            return null
        }
    }

    /**
     * Closes and clears any cached root shell instance.
     */
    fun closeShell() {
        synchronized(shellLock) {
            managedShell?.let { runCatching { it.close() } }
            managedShell = null
        }
        runCatching { Shell.getCachedShell()?.close() }
    }

    /**
     * Checks whether superuser shell is authorized and active.
     * Guaranteed non-blocking on the main thread (never spawns or acquires su locks on UI thread).
     */
    fun isAuthorized(context: Context? = null): Boolean {
        if (context != null && !RootPreferenceManager.isRootEnabled(context)) {
            return false
        }
        return try {
            if (Looper.myLooper() == Looper.getMainLooper()) {
                managedShell?.let { it.isAlive && it.isRoot } == true ||
                    Shell.isAppGrantedRoot() == true ||
                    Shell.getCachedShell()?.isRoot == true
            } else {
                managedShell?.let { it.isAlive && it.isRoot } == true ||
                    getActiveShell()?.isRoot == true
            }
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Checks whether [path] is within the root system filesystem hierarchy.
     */
    fun isRootPath(path: String): Boolean {
        if (path.isEmpty()) return false
        if (path.startsWith("saf://") || path.startsWith("smb://") || path.startsWith("sftp://") ||
            path.startsWith("ftp://") || path.startsWith("nfs://") || path.startsWith("content://") ||
            path.startsWith("http://") || path.startsWith("https://")) {
            return false
        }
        if (path.startsWith("/storage/") || path.startsWith("/sdcard") || path.startsWith("/mnt/media_rw") ||
            path.startsWith("/mnt/user/") || path.startsWith("/mnt/runtime/") || path.startsWith("/mnt/expand/") ||
            path.startsWith("/mnt/sdcard")) {
            return false
        }
        // Exclude transient internal staging cache for root file viewing/editing
        val app = try { za.kilowatch.ultimatefilemanager.UfmApplication.instance } catch (_: Throwable) { null }
        if (app != null) {
            try {
                val stagingDir = File(app.cacheDir, "root_staging").absolutePath
                if (path.startsWith(stagingDir)) {
                    return false
                }
            } catch (_: Throwable) {}
        }
        return path == "/" || path.startsWith("/")
    }

    fun escapeShellPath(path: String): String {
        return RootListingParser.escapeShellPath(path)
    }

    private fun runCommandOnShell(shell: Shell, cmd: String): Pair<Int, List<String>> {
        return try {
            val result = shell.newJob().add(cmd).exec()
            Pair(result.code, result.out)
        } catch (e: Exception) {
            Log.e(TAG, "Error executing root cmd: $cmd", e)
            Pair(-1, emptyList())
        }
    }

    fun runCommand(cmd: String): Pair<Int, List<String>> {
        val shell = getActiveShell()
        if (shell == null || !shell.isAlive || !shell.isRoot) {
            return Pair(-1, emptyList())
        }
        return runCommandOnShell(shell, cmd)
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

    /**
     * Lists children of [path] as [RootFile] objects with detailed POSIX metadata,
     * distinguishing a genuinely empty directory ([RootListResult.Success] with empty list)
     * from a root shell, permission, or timeout failure ([RootListResult.Failure]).
     */
    fun listFilesDetailed(path: String): RootListResult {
        val normPath = RootListingParser.normalizeRootPath(path)
        val safePath = escapeShellPath(normPath)

        val shell = getActiveShell()
        if (shell == null || !shell.isAlive || !shell.isRoot) {
            return RootListResult.Failure(
                reason = RootFailureReason.SHELL_UNAVAILABLE,
                exitCode = -1,
                detail = "Root shell unavailable or superuser permission not granted"
            )
        }

        // Verify target directory exists and is accessible before enumerating
        val (dirCode, dirOut) = runCommandOnShell(shell, "test -d '$safePath'")
        if (dirCode != 0) {
            if (!shell.isAlive) {
                closeShell()
                return RootListResult.Failure(
                    reason = RootFailureReason.TIMEOUT,
                    exitCode = dirCode,
                    detail = "Root shell disconnected or timed out"
                )
            }
            val denied = dirOut.any { it.contains("Permission denied", ignoreCase = true) }
            return RootListResult.Failure(
                reason = if (denied) RootFailureReason.PERMISSION_DENIED else RootFailureReason.COMMAND_FAILED,
                exitCode = dirCode,
                detail = dirOut.firstOrNull().orEmpty()
            )
        }

        // Primary enumeration: POSIX stat loop (with %N fallback & directory-symlink detection)
        val statCmd = RootListingParser.buildStatListCommand(normPath)
        val (statCode, statOut) = runCommandOnShell(shell, statCmd)
        if (statCode == 0 && statOut.isNotEmpty()) {
            val parsedStat = RootListingParser.parseStatOutput(normPath, statOut)
            if (parsedStat.isNotEmpty()) {
                return RootListResult.Success(parsedStat)
            }
        }

        // Fallback enumeration: ls -la (supports Toybox 8-column ISO & BusyBox 9-column)
        val (lsCode, lsOut) = runCommandOnShell(shell, "ls -la '$safePath'")
        if (lsCode != 0) {
            if (!shell.isAlive) {
                closeShell()
                return RootListResult.Failure(
                    reason = RootFailureReason.TIMEOUT,
                    exitCode = lsCode,
                    detail = "Root shell disconnected or timed out during ls"
                )
            }
            val denied = lsOut.any { it.contains("Permission denied", ignoreCase = true) }
            return RootListResult.Failure(
                reason = if (denied) RootFailureReason.PERMISSION_DENIED else RootFailureReason.COMMAND_FAILED,
                exitCode = lsCode,
                detail = lsOut.firstOrNull().orEmpty()
            )
        }

        val parsedLs = RootListingParser.parseLsOutput(normPath, lsOut)
        return RootListResult.Success(parsedLs)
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
        val normPath = if (path.endsWith("/") && path.length > 1) path.trimEnd('/') else path
        val safePath = escapeShellPath(normPath)
        val (code, output) = runCommand("ls -1a '$safePath' 2>/dev/null")
        if (code != 0) return null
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
        remount(path, rw = true)
        val safePath = escapeShellPath(path)
        val (code, _) = runCommand("chmod $mode '$safePath'")
        return code == 0
    }

    /**
     * Changes owner and group on a root path.
     */
    fun chown(path: String, owner: String, group: String): Boolean {
        remount(path, rw = true)
        val safePath = escapeShellPath(path)
        val (code, _) = runCommand("chown $owner:$group '$safePath'")
        return code == 0
    }

    /**
     * Remounts a partition as read-write (rw) or read-only (ro).
     */
    fun remount(path: String, rw: Boolean): Boolean {
        val mode = if (rw) "rw" else "ro"
        val safePath = escapeShellPath(path)
        val (code, _) = runCommand("mount -o $mode,remount '$safePath' 2>/dev/null || mount -o $mode,remount / 2>/dev/null || mount -o $mode,remount /system 2>/dev/null")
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
        if (context.isEmpty()) return false
        remount(path, rw = true)
        val safePath = escapeShellPath(path)
        val safeContext = escapeShellPath(context)
        val (code, _) = runCommand("chcon '$safeContext' '$safePath' 2>/dev/null")
        return code == 0
    }

    /**
     * Opens an [InputStream] to read a root-protected file.
     */
    fun openInputStream(path: String): InputStream {
        // Ensure shell & isMountMasterActive have been probed before spawning su
        if (getActiveShell() == null) {
            throw java.io.IOException("Root access is not available or not authorized")
        }
        val safePath = escapeShellPath(path)
        val suArgs = if (isMountMasterActive) {
            arrayOf("su", "--mount-master", "-c", "cat '$safePath'")
        } else {
            arrayOf("su", "-c", "cat '$safePath'")
        }
        val process = try {
            ProcessBuilder(*suArgs).start()
        } catch (e: Exception) {
            isMountMasterActive = false
            ProcessBuilder("su", "-c", "cat '$safePath'").start()
        }
        return process.inputStream
    }

    /**
     * Opens an [OutputStream] to write to a root-protected file.
     */
    fun openOutputStream(path: String): OutputStream {
        // Ensure shell & isMountMasterActive have been probed before spawning su
        if (getActiveShell() == null) {
            throw java.io.IOException("Root access is not available or not authorized")
        }
        remount(path, rw = true)
        val safePath = escapeShellPath(path)
        val suArgs = if (isMountMasterActive) {
            arrayOf("su", "--mount-master", "-c", "cat > '$safePath'")
        } else {
            arrayOf("su", "-c", "cat > '$safePath'")
        }
        val process = try {
            ProcessBuilder(*suArgs).start()
        } catch (e: Exception) {
            isMountMasterActive = false
            ProcessBuilder("su", "-c", "cat > '$safePath'").start()
        }
        return process.outputStream
    }

    /**
     * Reads entire text content from a root file.
     */
    fun readText(path: String): String {
        val safePath = escapeShellPath(path)
        val (code, out) = runCommand("cat '$safePath'")
        return if (code == 0) out.joinToString("\n") else ""
    }

    /**
     * Writes text content to a root file with automatic remount.
     */
    fun writeText(path: String, text: String): Boolean {
        return try {
            remount(path, rw = true)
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
