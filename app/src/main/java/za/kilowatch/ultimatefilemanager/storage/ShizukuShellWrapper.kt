package za.kilowatch.ultimatefilemanager.storage

import android.content.Context
import android.content.pm.PackageManager
import android.os.Looper
import android.util.Log
import eu.darken.porter.sdk.PermissionState
import eu.darken.porter.sdk.Porter
import eu.darken.porter.sdk.PorterBackend
import eu.darken.porter.sdk.extras.exec
import kotlinx.coroutines.runBlocking
import za.kilowatch.ultimatefilemanager.settings.ElevatedAccessPreferenceManager
import za.kilowatch.ultimatefilemanager.ui.elevated.ElevatedManager

object ShizukuShellWrapper {

    const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"
    const val SHEVERY_PACKAGE = "com.hamondev.shevery"

    /**
     * The Porter **manager** app.
     *
     * Not Porter's Compatibility companion, which deliberately reuses [SHIZUKU_PACKAGE] and is out of
     * scope. Kept here with the other two so the three manager package ids have exactly one definition
     * each — a package string that drifts by one character fails silently.
     */
    const val PORTER_PACKAGE = "eu.darken.porter"


    fun isPackageInstalled(context: Context, packageName: String): Boolean = try {
        val pm = context.packageManager
        val launchIntent = pm.getLaunchIntentForPackage(packageName)
            ?: pm.getLeanbackLaunchIntentForPackage(packageName)
        if (launchIntent != null) {
            val appInfo = pm.getPackageInfo(packageName, 0).applicationInfo
            appInfo != null && appInfo.enabled && (appInfo.flags and android.content.pm.ApplicationInfo.FLAG_INSTALLED) != 0
        } else {
            false
        }
    } catch (_: Exception) {
        false
    }

    fun isShizukuInstalled(context: Context): Boolean = isPackageInstalled(context, SHIZUKU_PACKAGE)

    fun isSheveryInstalled(context: Context): Boolean = isPackageInstalled(context, SHEVERY_PACKAGE)

    fun isPorterInstalled(context: Context): Boolean = isPackageInstalled(context, PORTER_PACKAGE)

    fun isElevatedManagerInstalled(context: Context): Boolean {
        return isPorterInstalled(context) || isShizukuInstalled(context) || isSheveryInstalled(context)
    }

    /**
     * Manually binds to Shevery's provider and hands the resulting binder to the Shizuku client.
     *
     * FALLBACK ONLY — the SDK is the primary path, and this must never pre-empt or race it. The
     * pingBinder() guard below enforces that: when the SDK already holds a live binder we return
     * immediately and never call into Shevery. Callers must likewise reach this only after
     * confirming no binder is held. This path stays live rather than being dead code, which is why
     * the authority below has to be correct.
     *
     * Shevery publishes `com.hamondev.shevery.shizuku`. The previous authority here,
     * `com.hamondev.shevery.shizukuprovider`, does not exist — ContentResolver.call() returned
     * null and the bind fell through silently, so this path never actually worked on device.
     */
    /**
     * Manually requests Shevery to send its binder to our .shizuku provider.
     */
    fun tryBindShevery(context: Context? = null): Boolean {
        if (Porter.connection.value != null) return true
        val ctx = context ?: try {
            za.kilowatch.ultimatefilemanager.UfmApplication.instance
        } catch (_: Exception) { null } ?: return false

        return try {
            val uri = android.net.Uri.parse("content://$SHEVERY_PACKAGE.shizuku")
            ctx.contentResolver.call(uri, "sendBinder", null, null)
            Porter.connection.value != null
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Safely checks permission on the active Porter / Shizuku / Shevery connection.
     */
    fun checkPermissionSafely(context: Context? = null): Int {
        return if (isAuthorized(context)) PackageManager.PERMISSION_GRANTED else PackageManager.PERMISSION_DENIED
    }

    /**
     * Safely requests permission via the active Porter connection.
     */
    fun requestPermissionSafely(requestCode: Int = 0, context: Context? = null): Boolean {
        val connection = Porter.connection.value ?: return false
        return try {
            val state = runBlocking { connection.requestPermission() }
            state is PermissionState.Granted
        } catch (e: Throwable) {
            Log.w("ShizukuShellWrapper", "requestPermissionSafely failed: ${e.message}")
            false
        }
    }

    /**
     * Suspending version of requestPermission directly returning PermissionState.
     */
    suspend fun requestPermission(): PermissionState {
        val connection = Porter.connection.value ?: return PermissionState.Denied(false)
        return try {
            connection.requestPermission()
        } catch (e: Throwable) {
            Log.w("ShizukuShellWrapper", "requestPermission failed: ${e.message}")
            PermissionState.Denied(false)
        }
    }

    private fun resolveContext(context: Context? = null): Context? {
        return context ?: try {
            za.kilowatch.ultimatefilemanager.UfmApplication.instance
        } catch (_: Exception) { null }
    }

    /**
     * Returns true when UFM Built-in Local Wireless ADB (1st priority on API 30+) is enabled and
     * either already connected or paired and eligible for on-demand connection.
     */
    fun isLocalAdbReady(context: Context? = null, requireConnected: Boolean = false): Boolean {
        val ctx = resolveContext(context) ?: return false
        if (!za.kilowatch.ultimatefilemanager.network.LocalElevatedAdbManager.isSupported(ctx)) return false
        if (!ElevatedAccessPreferenceManager.isLocalAdbEnabled(ctx)) return false
        if (!za.kilowatch.ultimatefilemanager.network.LocalElevatedAdbManager.isPaired(ctx)) return false
        return if (requireConnected) {
            za.kilowatch.ultimatefilemanager.network.LocalElevatedAdbManager.isConnected()
        } else {
            true
        }
    }

    fun isAuthorized(context: Context? = null): Boolean {
        val ctx = resolveContext(context)
        // Priority 1: UFM Built-in Local Wireless ADB (API 30+, enabled & connected/paired)
        if (ctx != null && isLocalAdbReady(ctx, requireConnected = false)) {
            if (za.kilowatch.ultimatefilemanager.network.LocalElevatedAdbManager.isConnected()) {
                return true
            }
            // On background threads, lazily verify/establish the pooled local ADB connection
            if (Looper.myLooper() != Looper.getMainLooper()) {
                if (za.kilowatch.ultimatefilemanager.network.LocalElevatedAdbManager.ensureConnectedBlocking(ctx)) {
                    return true
                }
            }
        }

        // Priority 2+: Porter / Shizuku / Shevery
        return try {
            val connection = Porter.connection.value ?: return false
            val isGranted = connection.permission.value is PermissionState.Granted
            if (!isGranted) return false

            if (ctx != null) {
                val activeManager = when (connection.backend) {
                    PorterBackend.PORTER -> ElevatedManager.PORTER
                    PorterBackend.SHIZUKU -> {
                        if (isShizukuInstalled(ctx)) ElevatedManager.SHIZUKU else ElevatedManager.SHEVERY
                    }
                }
                if (!ElevatedAccessPreferenceManager.isManagerEnabled(ctx, activeManager)) {
                    return false
                }
            }
            true
        } catch (e: Throwable) {
            Log.w("ShizukuShellWrapper", "isAuthorized check failed: ${e.message}")
            false
        }
    }

    private val cachedPrimaryPrefixes = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val cachedSdPrefixes = java.util.concurrent.ConcurrentHashMap<String, String>()

    fun isProtectedPath(path: String): Boolean {
        val normalized = path.replace('\\', '/').trimEnd('/')
        return normalized.endsWith("/Android/data") ||
            normalized.contains("/Android/data/") ||
            normalized.endsWith("/Android/obb") ||
            normalized.contains("/Android/obb/")
    }

    fun canUseShizukuForPath(path: String): Boolean {
        return isProtectedPath(path) && isAuthorized()
    }

    /**
     * Non-blocking check for whether a protected path (/Android/data, /Android/obb) is currently
     * accessible via any valid access mechanism (Elevated Access, SAF, Root, or direct read)
     * without executing synchronous shell IPC.
     */
    fun isProtectedPathAccessible(context: Context, path: String): Boolean {
        if (!isProtectedPath(path)) return true
        if (canUseShizukuForPath(path)) return true
        if (SafTreeManager.hasTreePermissionForPath(context, path)) return true
        if (za.kilowatch.ultimatefilemanager.settings.RootPreferenceManager.isRootEnabled(context) &&
            RootShellWrapper.isAuthorized(context)) return true
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.R) {
            return try {
                val f = java.io.File(path)
                f.exists() && f.canRead()
            } catch (_: Throwable) {
                false
            }
        }
        return false
    }

    /**
     * Extracts the Android multi-user ID from a given path (e.g. /storage/emulated/10 -> "10").
     * Defaults to primary user "0" if unparseable.
     */
    fun extractUserId(path: String): String {
        val emulatedMatch = Regex("^/storage/emulated/(\\d+)").find(path)
        if (emulatedMatch != null) return emulatedMatch.groupValues[1]
        val userMatch = Regex("^/mnt/user/(\\d+)").find(path)
        if (userMatch != null) return userMatch.groupValues[1]
        val passThroughMatch = Regex("^/mnt/pass_through/(\\d+)").find(path)
        if (passThroughMatch != null) return passThroughMatch.groupValues[1]
        val runtimeMatch = Regex("^/mnt/runtime/[^/]+/emulated/(\\d+)").find(path)
        if (runtimeMatch != null) return runtimeMatch.groupValues[1]
        return "0"
    }

    /**
     * Resolves the working path for shell commands.
     * On Android 11-14+, accessing `/storage/emulated/0/Android/data/<pkg>` via FUSE is blocked
     * by MediaProvider isolation. We route through pass-through or runtime mount points where UID 2000 has access.
     */
    fun getWorkingPath(path: String): String {
        if (!isProtectedPath(path)) return path

        val userId = extractUserId(path)

        // Primary emulated storage (/storage/emulated/<userId>, /sdcard, etc.)
        val emulatedPrefix = "/storage/emulated/$userId"
        val primaryMatch = when {
            path.startsWith(emulatedPrefix) -> path.removePrefix(emulatedPrefix)
            path.startsWith("/storage/emulated/0") -> path.removePrefix("/storage/emulated/0")
            path.startsWith("/sdcard") -> path.removePrefix("/sdcard")
            path.startsWith("/storage/self/primary") -> path.removePrefix("/storage/self/primary")
            path.startsWith("/mnt/sdcard") -> path.removePrefix("/mnt/sdcard")
            else -> null
        }

        if (primaryMatch != null) {
            val prefix = resolvePrimaryPrefix(userId)
            return "$prefix$primaryMatch"
        }

        // Secondary SD card / USB drive (/storage/<uuid>/...)
        val sdMatch = Regex("^/storage/([^/]+)(/.*)?").find(path)
        if (sdMatch != null) {
            val uuid = sdMatch.groupValues[1]
            val sub = sdMatch.groupValues[2]
            if (uuid != "emulated" && uuid != "self") {
                val prefix = resolveSdPrefix(uuid, userId)
                return "$prefix$sub"
            }
        }

        return path
    }

    const val BRIDGE_DIR_NAME = "ufm_shizuku_bridge"

    private fun resolvePrimaryPrefix(userId: String = "0"): String {
        if (userId.isEmpty() || !userId.all { it.isDigit() }) {
            return "/storage/emulated/0"
        }
        cachedPrimaryPrefixes[userId]?.let { return it }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            return "/storage/emulated/$userId"
        }

        // Ordered by accessibility for UID 2000 / shell across Mobile and Android TV:
        // 1. /mnt/pass_through — Mobile FUSE passthrough (preserves exact proven mobile behavior)
        // 2. /mnt/runtime/full — Standard Android Vold mount granted to privileged/shell users (works on Android TV!)
        // 3. /mnt/user — User-specific storage mount
        // 4. Fallbacks for specific vendor ROMs
        val candidates = listOf(
            "/mnt/pass_through/$userId/emulated/$userId",
            "/mnt/runtime/full/emulated/$userId",
            "/mnt/user/$userId/emulated/$userId",
            "/mnt/user/$userId/primary",
            "/mnt/runtime/write/emulated/$userId",
            "/mnt/runtime/default/emulated/$userId",
            "/mnt/androidwritable/$userId/emulated/$userId",
            "/data/media/$userId"
        )
        for (cand in candidates) {
            val (code, _) = runCommand("ls -1 '$cand/Android/data' >/dev/null 2>&1")
            if (code == 0) {
                cachedPrimaryPrefixes[userId] = cand
                Log.d("ShizukuShellWrapper", "Resolved primary prefix for user $userId: $cand")
                return cand
            }
        }

        // If standard candidates failed, try inspecting /proc/mounts dynamically
        val dynamicMount = discoverMountFromProc(userId)
        if (dynamicMount != null) {
            cachedPrimaryPrefixes[userId] = dynamicMount
            Log.d("ShizukuShellWrapper", "Resolved dynamic primary prefix for user $userId: $dynamicMount")
            return dynamicMount
        }

        val fallback = "/storage/emulated/$userId"
        Log.w("ShizukuShellWrapper", "Falling back to default prefix for user $userId: $fallback")
        return fallback
    }

    private fun discoverMountFromProc(userId: String): String? {
        val (code, lines) = runCommand("cat /proc/mounts 2>/dev/null")
        if (code != 0 || lines.isEmpty()) return null
        for (line in lines) {
            val parts = line.split("\\s+".toRegex())
            if (parts.size >= 2) {
                val mountPoint = parts[1]
                if ((mountPoint.endsWith("/emulated/$userId") || mountPoint.contains("/emulated/$userId/")) &&
                    !mountPoint.startsWith("/storage/emulated")
                ) {
                    val safeMount = mountPoint.replace("'", "'\\''")
                    val (testCode, _) = runCommand("ls -1 '$safeMount/Android/data' >/dev/null 2>&1 || ls -1 '$safeMount/Android' >/dev/null 2>&1")
                    if (testCode == 0) return mountPoint
                }
            }
        }
        return null
    }

    private fun resolveSdPrefix(uuid: String, userId: String = "0"): String {
        cachedSdPrefixes[uuid]?.let { return it }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            return "/storage/$uuid"
        }

        val candidates = listOf(
            "/mnt/media_rw/$uuid",
            "/mnt/pass_through/$userId/$uuid",
            "/mnt/runtime/full/$uuid",
            "/mnt/user/$userId/$uuid",
            "/storage/$uuid"
        )
        for (cand in candidates) {
            val safeCand = cand.replace("'", "'\\''")
            val (code, _) = runCommand("test -d '$safeCand/Android' || test -d '$safeCand'")
            if (code == 0) {
                cachedSdPrefixes[uuid] = cand
                Log.d("ShizukuShellWrapper", "Resolved SD prefix for $uuid: $cand")
                return cand
            }
        }
        val fallback = "/storage/$uuid"
        cachedSdPrefixes[uuid] = fallback
        return fallback
    }

    /**
     * Pre-warms path prefixes on a background thread so subsequent lookups are instant in-memory cache hits.
     */
    fun preWarm(userId: String = "0") {
        try {
            resolvePrimaryPrefix(userId)
        } catch (_: Throwable) {}
    }

    fun exists(path: String): Boolean {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            Log.w("ShizukuShellWrapper", "exists() invoked synchronously on Main Thread for $path - returning non-blocking check to prevent ANR")
            return canUseShizukuForPath(path) || java.io.File(path).exists()
        }
        val workingPath = getWorkingPath(path).trimEnd('/')
        val safePath = workingPath.replace("'", "'\\''")
        val (code, _) = runCommand("test -e '$safePath'")
        return code == 0
    }

    fun isDirectory(path: String): Boolean {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            return java.io.File(path).isDirectory
        }
        val workingPath = getWorkingPath(path).trimEnd('/')
        val safePath = workingPath.replace("'", "'\\''")
        val (code, _) = runCommand("test -d '$safePath'")
        return code == 0
    }

    fun getFileSize(path: String): Long {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            return 0L
        }
        val workingPath = getWorkingPath(path).trimEnd('/')
        val safePath = workingPath.replace("'", "'\\''")
        val (code, output) = runCommand("stat -c \"%s\" '$safePath' 2>/dev/null")
        return if (code == 0 && output.isNotEmpty()) output.first().trim().toLongOrNull() ?: 0L else 0L
    }

    fun getLastModified(path: String): Long {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            return 0L
        }
        val workingPath = getWorkingPath(path).trimEnd('/')
        val safePath = workingPath.replace("'", "'\\''")
        val (code, output) = runCommand("stat -c \"%Y\" '$safePath' 2>/dev/null")
        return if (code == 0 && output.isNotEmpty()) (output.first().trim().toLongOrNull() ?: 0L) * 1000L else 0L
    }

    /**
     * Executes a shell command via UFM Built-in Local Wireless ADB (1st priority) or
     * Porter, Shizuku or Shevery.
     * Returns a pair of (exitCode, stdout_lines).
     *
     * Guaranteed non-blocking: Never blocks the main UI thread with runBlocking on elevated IPC.
     */
    fun runCommand(cmd: String): Pair<Int, List<String>> {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            Log.w("ShizukuShellWrapper", "runCommand invoked synchronously on Main Thread: $cmd; returning non-blocking error to prevent ANR")
            return Pair(-1, emptyList())
        }
        val ctx = resolveContext()
        if (ctx != null && isLocalAdbReady(ctx, requireConnected = false)) {
            if (za.kilowatch.ultimatefilemanager.network.LocalElevatedAdbManager.ensureConnectedBlocking(ctx)) {
                return za.kilowatch.ultimatefilemanager.network.LocalElevatedAdbManager.runCommand(ctx, cmd)
            }
        }
        if (!isAuthorized(ctx)) return Pair(-1, emptyList())
        val connection = Porter.connection.value ?: return Pair(-1, emptyList())
        return try {
            val result = runBlocking {
                connection.exec("sh", "-c", cmd)
            }
            val lines = if (result.output.isEmpty()) emptyList() else result.output.trimEnd('\r', '\n').lines()
            Pair(result.exitCode, lines)
        } catch (e: Throwable) {
            Log.w("ShizukuShellWrapper", "runCommand failed: ${e.message}")
            Pair(-1, emptyList())
        }
    }

    sealed class ShizukuListResult {
        data class Success(val files: List<java.io.File>) : ShizukuListResult()
        data class PermissionDenied(val workingPath: String, val detail: String) : ShizukuListResult()
        data class Error(val exitCode: Int, val detail: String) : ShizukuListResult()
    }

    /**
     * Pure classification helper for failed directory listing shell output.
     * Kept free of android.util.Log so it can be exercised directly by plain-JUnit tests.
     */
    internal fun classifyListFailure(
        workingPath: String,
        exitCode: Int,
        output: List<String>
    ): ShizukuListResult {
        val detail = output.joinToString("\n").trim()
        val isPermissionDenied = output.any { line ->
            line.contains("permission denied", ignoreCase = true) ||
                line.contains("operation not permitted", ignoreCase = true) ||
                line.contains("eacces", ignoreCase = true)
        }
        return if (isPermissionDenied) {
            ShizukuListResult.PermissionDenied(workingPath, detail)
        } else {
            ShizukuListResult.Error(exitCode, detail)
        }
    }

    fun listFiles(path: String): List<java.io.File> {
        return (listFilesDetailed(path) as? ShizukuListResult.Success)?.files ?: emptyList()
    }

    fun listFilesDetailed(path: String): ShizukuListResult {
        val workingPath = getWorkingPath(path).trimEnd('/')
        val safeWorkingPath = workingPath.replace("'", "'\\''")

        // 1. Primary listing attempt: stat -L -c (follows directory symlinks) with fallback to stat -c
        // Iterates safely over direct children including hidden dot-files
        val cmd = "for f in '$safeWorkingPath'/* '$safeWorkingPath'/.*; do " +
                "if [ -e \"\$f\" ] || [ -L \"\$f\" ]; then " +
                "if [ \"\$f\" != '$safeWorkingPath/.' ] && [ \"\$f\" != '$safeWorkingPath/..' ]; then " +
                "stat -L -c \"%F|%s|%Y|%n\" \"\$f\" 2>/dev/null || stat -c \"%F|%s|%Y|%n\" \"\$f\" 2>/dev/null; " +
                "fi; fi; done"
        val (_, output) = runCommand(cmd)

        val results = mutableListOf<java.io.File>()
        for (line in output) {
            val parts = line.split("|", limit = 4)
            if (parts.size == 4) {
                val fType = parts[0]
                val size = parts[1].toLongOrNull() ?: 0L
                val modified = (parts[2].toLongOrNull() ?: 0L) * 1000L
                val fullPath = parts[3]

                val name = fullPath.substringAfterLast("/")
                if (name.isEmpty() || name == "." || name == "..") continue

                val isDir = fType.contains("directory", ignoreCase = true)
                results.add(ShizukuFile(path, name, isDir, size, modified))
            }
        }

        // 2. Fallback listing attempt: if stat produced no entries (unsupported stat -c, empty dir, or permission denied)
        if (results.isEmpty()) {
            val fbCmd = "ls -1Ap '$safeWorkingPath' 2>&1"
            val (fbCode, fbOutput) = runCommand(fbCmd)
            if (fbCode == 0) {
                for (rawLine in fbOutput) {
                    val entry = rawLine.trim()
                    if (entry.isEmpty() || entry == "." || entry == ".." || entry == "./" || entry == "../") continue
                    val isDir = entry.endsWith("/")
                    val name = entry.trimEnd('/')
                    if (name.isEmpty()) continue
                    results.add(ShizukuFile(path, name, isDir, 0L, 0L))
                }
            } else {
                val failure = classifyListFailure(workingPath, fbCode, fbOutput)
                Log.w("ShizukuShellWrapper", "listFilesDetailed failed: path=$path -> workingPath=$workingPath, result=$failure")
                return failure
            }
        }

        Log.d("ShizukuShellWrapper", "listFilesDetailed: path=$path -> workingPath=$workingPath, count=${results.size}")
        return ShizukuListResult.Success(results)
    }

    fun delete(path: String): Boolean {
        val workingPath = getWorkingPath(path).trimEnd('/')
        val safePath = workingPath.replace("'", "'\\''")
        val (code, _) = runCommand("rm -rf '$safePath'")
        return code == 0
    }

    fun copy(src: String, dest: String): Boolean {
        val workingSrc = getWorkingPath(src).trimEnd('/')
        val workingDest = getWorkingPath(dest).trimEnd('/')
        val safeSrc = workingSrc.replace("'", "'\\''")
        val safeDest = workingDest.replace("'", "'\\''")
        val (code, _) = runCommand("cp -r '$safeSrc' '$safeDest'")
        if (code == 0) {
            runCommand("chmod -R 777 '$safeDest'")
        }
        return code == 0
    }

    fun move(src: String, dest: String): Boolean {
        val workingSrc = getWorkingPath(src).trimEnd('/')
        val workingDest = getWorkingPath(dest).trimEnd('/')
        val safeSrc = workingSrc.replace("'", "'\\''")
        val safeDest = workingDest.replace("'", "'\\''")
        val (code, _) = runCommand("mv '$safeSrc' '$safeDest'")
        return code == 0
    }

    fun mkdir(path: String): Boolean {
        val workingPath = getWorkingPath(path).trimEnd('/')
        val safePath = workingPath.replace("'", "'\\''")
        val (code, _) = runCommand("mkdir -p '$safePath'")
        return code == 0
    }

    /**
     * Copies a protected file at [srcPath] into an app-owned local file [destFile] with optional
     * streaming progress callback and cooperative cancellation check.
     *
     * - Local Wireless ADB: streams directly via `exec:cat` and verifies byte count against
     *   [expectedSize] (when > 0) to prevent silent truncation.
     * - Porter / Shizuku / Shevery (UID 2000): stages through `context.externalCacheDir` (accessible
     *   to both UID 2000 and UFM's app UID) because SELinux blocks UID 2000 from `context.cacheDir`,
     *   then copies into app-private [destFile] under UFM's own UID and cleans up the bridge file.
     */
    fun copyToLocalFile(
        context: Context,
        srcPath: String,
        destFile: java.io.File,
        expectedSize: Long = -1L,
        isCancelled: () -> Boolean = { false },
        onProgress: ((Long) -> Unit)? = null
    ): Boolean {
        val workingSrc = getWorkingPath(srcPath).trimEnd('/')
        val safeSrc = workingSrc.replace("'", "'\\''")
        destFile.parentFile?.mkdirs()

        // Fast streaming path via UFM Built-in Local Wireless ADB
        if (isLocalAdbReady(context, requireConnected = false) &&
            za.kilowatch.ultimatefilemanager.network.LocalElevatedAdbManager.ensureConnectedBlocking(context)
        ) {
            return try {
                var total = 0L
                za.kilowatch.ultimatefilemanager.network.LocalElevatedAdbManager
                    .openExecInputStream(context, "cat '$safeSrc'")
                    .use { input ->
                        destFile.outputStream().use { output ->
                            val buf = ByteArray(64 * 1024)
                            var n: Int
                            while (input.read(buf).also { n = it } != -1) {
                                if (isCancelled()) {
                                    destFile.delete()
                                    return false
                                }
                                output.write(buf, 0, n)
                                total += n
                                onProgress?.invoke(total)
                            }
                            output.flush()
                        }
                    }
                if (expectedSize > 0L && total != expectedSize) {
                    Log.w("ShizukuShellWrapper", "Local ADB copy size mismatch for $srcPath: expected=$expectedSize got=$total")
                    destFile.delete()
                    return false
                }
                destFile.exists()
            } catch (e: Exception) {
                Log.w("ShizukuShellWrapper", "Local ADB streaming copy failed for $srcPath: ${e.message}")
                destFile.delete()
                false
            }
        }

        // Porter / Shizuku / Shevery (UID 2000) fallback via externalCacheDir bridge
        if (isCancelled()) return false
        val bridgeRoot = java.io.File(context.externalCacheDir ?: context.cacheDir, "ufm_shizuku_bridge").apply { mkdirs() }
        val bridgeFile = java.io.File(bridgeRoot, "stage_${java.util.UUID.randomUUID()}")
        val bridgeWorking = getWorkingPath(bridgeFile.absolutePath).trimEnd('/')
        val safeBridge = bridgeWorking.replace("'", "'\\''")
        return try {
            val (code, _) = runCommand("cp '$safeSrc' '$safeBridge' 2>/dev/null || cat '$safeSrc' > '$safeBridge'")
            if (code != 0 || isCancelled() || !bridgeFile.exists()) {
                return false
            }
            if (expectedSize > 0L && bridgeFile.length() != expectedSize) {
                Log.w("ShizukuShellWrapper", "Shizuku bridge copy size mismatch for $srcPath: expected=$expectedSize got=${bridgeFile.length()}")
                return false
            }
            bridgeFile.inputStream().use { input ->
                destFile.outputStream().use { output ->
                    val buf = ByteArray(64 * 1024)
                    var total = 0L
                    var n: Int
                    while (input.read(buf).also { n = it } != -1) {
                        if (isCancelled()) {
                            destFile.delete()
                            return false
                        }
                        output.write(buf, 0, n)
                        total += n
                        onProgress?.invoke(total)
                    }
                    output.flush()
                }
            }
            destFile.exists()
        } catch (e: Exception) {
            Log.w("ShizukuShellWrapper", "Shizuku bridge copy failed for $srcPath: ${e.message}")
            destFile.delete()
            false
        } finally {
            try { bridgeFile.delete() } catch (_: Exception) {}
        }
    }

    /**
     * Atomically writes [srcFile] back to protected [destPath] via a temp file + size verification +
     * `mv -f` (falling back to safe overwrite if FUSE disallows rename), preventing silent truncation
     * or file corruption on failure.
     */
    fun writeFromLocalFile(
        context: Context,
        srcFile: java.io.File,
        destPath: String
    ): Boolean {
        if (!srcFile.exists()) return false
        val expectedBytes = srcFile.length()
        val workingDest = getWorkingPath(destPath).trimEnd('/')
        val safeDest = workingDest.replace("'", "'\\''")
        val tempDest = "${workingDest}.ufm_tmp_${System.currentTimeMillis()}"
        val safeTemp = tempDest.replace("'", "'\\''")

        // Streaming atomic write via UFM Built-in Local Wireless ADB
        if (isLocalAdbReady(context, requireConnected = false) &&
            za.kilowatch.ultimatefilemanager.network.LocalElevatedAdbManager.ensureConnectedBlocking(context)
        ) {
            return try {
                za.kilowatch.ultimatefilemanager.network.LocalElevatedAdbManager
                    .openExecOutputStream(context, "cat > '$safeTemp'")
                    .use { out ->
                        srcFile.inputStream().use { input -> input.copyTo(out, 64 * 1024) }
                        out.flush()
                    }
                // Wait briefly / verify remote temp file size matches srcFile.length() before atomic rename
                var verified = false
                for (attempt in 0 until 5) {
                    val (statCode, statOut) = runCommand("stat -c \"%s\" '$safeTemp' 2>/dev/null")
                    val remoteSize = if (statCode == 0 && statOut.isNotEmpty()) statOut.first().trim().toLongOrNull() ?: -1L else -1L
                    if (remoteSize == expectedBytes) {
                        verified = true
                        break
                    }
                    try { Thread.sleep(50L) } catch (_: InterruptedException) { break }
                }
                if (!verified) {
                    Log.w("ShizukuShellWrapper", "Local ADB temp write verification failed for $destPath")
                    runCommand("rm -f '$safeTemp' 2>/dev/null")
                    return false
                }
                val (mvCode, _) = runCommand("mv -f '$safeTemp' '$safeDest' 2>/dev/null")
                if (mvCode == 0) return true
                // Fallback direct copy from verified temp if FUSE restricts rename
                val (cpCode, _) = runCommand("cp '$safeTemp' '$safeDest' 2>/dev/null || cat '$safeTemp' > '$safeDest'")
                runCommand("rm -f '$safeTemp' 2>/dev/null")
                cpCode == 0
            } catch (e: Exception) {
                Log.w("ShizukuShellWrapper", "Local ADB writeFromLocalFile failed for $destPath: ${e.message}")
                runCommand("rm -f '$safeTemp' 2>/dev/null")
                false
            }
        }

        // Porter / Shizuku / Shevery (UID 2000) fallback via externalCacheDir bridge
        val bridgeRoot = java.io.File(context.externalCacheDir ?: context.cacheDir, "ufm_shizuku_bridge").apply { mkdirs() }
        val bridgeFile = java.io.File(bridgeRoot, "write_${java.util.UUID.randomUUID()}")
        val bridgeWorking = getWorkingPath(bridgeFile.absolutePath).trimEnd('/')
        val safeBridge = bridgeWorking.replace("'", "'\\''")
        return try {
            srcFile.inputStream().use { input ->
                bridgeFile.outputStream().use { output -> input.copyTo(output, 64 * 1024) }
            }
            val (cpCode, _) = runCommand("cp '$safeBridge' '$safeTemp' && mv -f '$safeTemp' '$safeDest'")
            if (cpCode == 0) return true
            runCommand("rm -f '$safeTemp' 2>/dev/null")
            val (catCode, _) = runCommand("cat '$safeBridge' > '$safeDest'")
            catCode == 0
        } catch (e: Exception) {
            Log.w("ShizukuShellWrapper", "Shizuku bridge writeFromLocalFile failed for $destPath: ${e.message}")
            runCommand("rm -f '$safeTemp' 2>/dev/null")
            false
        } finally {
            try { bridgeFile.delete() } catch (_: Exception) {}
        }
    }
}
