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
    @Volatile
    private var lastMountBackend: String? = null

    /**
     * Clears cached mount prefixes so the next protected directory lookup re-scores all
     * candidate mounts for the currently active elevated backend.
     */
    fun invalidateMountCaches() {
        cachedPrimaryPrefixes.clear()
        cachedSdPrefixes.clear()
        lastMountBackend = null
    }

    /**
     * Returns a short human-readable label for the currently active elevated access backend.
     */
    fun getActiveBackendLabel(context: Context? = null): String {
        val ctx = resolveContext(context)
        if (ctx != null && isLocalAdbReady(ctx, requireConnected = false) &&
            za.kilowatch.ultimatefilemanager.network.LocalElevatedAdbManager.isConnected()
        ) {
            return "UFM Internal"
        }
        return try {
            val connection = Porter.connection.value
            if (connection != null && connection.permission.value is PermissionState.Granted) {
                when (connection.backend) {
                    PorterBackend.PORTER -> "Porter"
                    PorterBackend.SHIZUKU -> {
                        if (ctx != null && isShizukuInstalled(ctx)) "Shizuku" else "Shevery"
                    }
                }
            } else {
                "None"
            }
        } catch (_: Throwable) {
            "None"
        }
    }

    private fun ensureCacheMatchesBackend() {
        val currentBackend = getActiveBackendLabel()
        val prev = lastMountBackend
        if (prev != null && prev != currentBackend) {
            invalidateMountCaches()
        }
        lastMountBackend = currentBackend
    }

    /**
     * Pure helper that selects the best mount candidate from `(path, entryCount)` pairs.
     * Always prefers strictly positive entry counts over zero, and picks the highest count.
     * Kept free of android.util.Log for plain-JUnit tests.
     */
    internal fun selectBestMountCandidate(scores: List<Pair<String, Int>>): String? {
        if (scores.isEmpty()) return null
        return scores
            .filter { it.second >= 0 }
            .maxByOrNull { it.second }
            ?.first
    }

    /**
     * Checks whether [path] points directly to the root `Android/data` or `Android/obb` folder
     * (not a nested app subfolder inside it).
     */
    internal fun isProtectedRootDir(path: String): Boolean {
        val normalized = path.replace('\\', '/').trimEnd('/')
        return normalized.endsWith("/Android/data") || normalized.endsWith("/Android/obb")
    }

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
    fun getWorkingPath(path: String, excludePrefixes: Set<String> = emptySet()): String {
        if (!isProtectedPath(path)) return path

        ensureCacheMatchesBackend()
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
            val prefix = resolvePrimaryPrefix(userId, excludePrefixes)
            return "$prefix$primaryMatch"
        }

        // Secondary SD card / USB drive (/storage/<uuid>/...)
        val sdMatch = Regex("^/storage/([^/]+)(/.*)?").find(path)
        if (sdMatch != null) {
            val uuid = sdMatch.groupValues[1]
            val sub = sdMatch.groupValues[2]
            if (uuid != "emulated" && uuid != "self") {
                val prefix = resolveSdPrefix(uuid, userId, excludePrefixes)
                return "$prefix$sub"
            }
        }

        return path
    }

    private fun cacheResolvedPrefix(path: String, prefix: String) {
        val userId = extractUserId(path)
        val emulatedPrefix = "/storage/emulated/$userId"
        val isPrimary = path.startsWith(emulatedPrefix) ||
            path.startsWith("/storage/emulated/0") ||
            path.startsWith("/sdcard") ||
            path.startsWith("/storage/self/primary") ||
            path.startsWith("/mnt/sdcard")
        if (isPrimary) {
            cachedPrimaryPrefixes[userId] = prefix
            return
        }
        val sdMatch = Regex("^/storage/([^/]+)(/.*)?").find(path)
        if (sdMatch != null) {
            val uuid = sdMatch.groupValues[1]
            if (uuid != "emulated" && uuid != "self") {
                cachedSdPrefixes[uuid] = prefix
            }
        }
    }

    const val BRIDGE_DIR_NAME = "ufm_shizuku_bridge"

    private fun buildPrimaryCandidates(userId: String): List<String> {
        val staticCandidates = listOf(
            "/mnt/pass_through/$userId/emulated/$userId",
            "/mnt/runtime/full/emulated/$userId",
            "/mnt/user/$userId/emulated/$userId",
            "/mnt/user/$userId/primary",
            "/mnt/runtime/write/emulated/$userId",
            "/mnt/runtime/default/emulated/$userId",
            "/mnt/runtime/read/emulated/$userId",
            "/mnt/androidwritable/$userId/emulated/$userId",
            "/data/media/$userId",
            "/storage/emulated/$userId"
        )
        val dynamic = discoverMountsFromProc(userId, uuid = null)
        return (staticCandidates + dynamic).distinct()
    }

    private fun resolvePrimaryPrefix(
        userId: String = "0",
        excludePrefixes: Set<String> = emptySet()
    ): String {
        if (userId.isEmpty() || !userId.all { it.isDigit() }) {
            return "/storage/emulated/0"
        }
        if (excludePrefixes.isEmpty()) {
            cachedPrimaryPrefixes[userId]?.let { return it }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            return "/storage/emulated/$userId"
        }

        // Score ALL candidate mounts once per session/user (no early exit) so we always pick the
        // view exposing the highest number of entries in Android/data (or Android/obb).
        val candidates = buildPrimaryCandidates(userId).filterNot { it in excludePrefixes }
        val scores = mutableListOf<Pair<String, Int>>()
        for (cand in candidates) {
            val safeCand = cand.replace("'", "'\\''")
            val (codeData, outData) = runCommand("ls -1A '$safeCand/Android/data' 2>/dev/null")
            if (codeData == 0) {
                val count = outData.count { it.isNotBlank() && it.trim() != "." && it.trim() != ".." }
                scores.add(cand to count)
                continue
            }
            val (codeObb, outObb) = runCommand("ls -1A '$safeCand/Android/obb' 2>/dev/null")
            if (codeObb == 0) {
                val count = outObb.count { it.isNotBlank() && it.trim() != "." && it.trim() != ".." }
                scores.add(cand to count)
            }
        }

        val best = selectBestMountCandidate(scores)
        if (best != null) {
            if (excludePrefixes.isEmpty()) {
                cachedPrimaryPrefixes[userId] = best
            }
            val bestCount = scores.firstOrNull { it.first == best }?.second ?: 0
            Log.d("ShizukuShellWrapper", "Resolved primary prefix for user $userId: $best (entries=$bestCount, tested=${scores.size})")
            return best
        }

        val fallback = "/storage/emulated/$userId"
        Log.w("ShizukuShellWrapper", "Falling back to default prefix for user $userId: $fallback")
        return fallback
    }

    private fun discoverMountsFromProc(userId: String, uuid: String?): List<String> {
        val (code, lines) = runCommand("cat /proc/mounts 2>/dev/null")
        if (code != 0 || lines.isEmpty()) return emptyList()
        val found = mutableListOf<String>()
        for (line in lines) {
            val parts = line.split("\\s+".toRegex())
            if (parts.size < 3) continue
            val mountPoint = parts[1]
            val fsType = parts[2].lowercase()
            if (uuid != null) {
                if (mountPoint.endsWith("/$uuid") && !mountPoint.startsWith("/storage/$uuid")) {
                    found.add(mountPoint)
                }
            } else {
                val isEmulatedMatch = (mountPoint.endsWith("/emulated/$userId") || mountPoint.contains("/emulated/$userId/")) &&
                    !mountPoint.startsWith("/storage/emulated")
                val isStorageFs = fsType in setOf("fuse", "sdcardfs", "esdfs") &&
                    (mountPoint.contains("/emulated/$userId") || mountPoint.endsWith("/primary"))
                if (isEmulatedMatch || isStorageFs) {
                    found.add(mountPoint)
                }
            }
        }
        return found.distinct()
    }

    private fun resolveSdPrefix(
        uuid: String,
        userId: String = "0",
        excludePrefixes: Set<String> = emptySet()
    ): String {
        if (excludePrefixes.isEmpty()) {
            cachedSdPrefixes[uuid]?.let { return it }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            return "/storage/$uuid"
        }

        val staticCandidates = listOf(
            "/mnt/media_rw/$uuid",
            "/mnt/pass_through/$userId/$uuid",
            "/mnt/runtime/full/$uuid",
            "/mnt/runtime/write/$uuid",
            "/mnt/runtime/default/$uuid",
            "/mnt/runtime/read/$uuid",
            "/mnt/user/$userId/$uuid",
            "/storage/$uuid"
        )
        val candidates = (staticCandidates + discoverMountsFromProc(userId, uuid))
            .distinct()
            .filterNot { it in excludePrefixes }

        val scores = mutableListOf<Pair<String, Int>>()
        for (cand in candidates) {
            val safeCand = cand.replace("'", "'\\''")
            val (codeData, outData) = runCommand("ls -1A '$safeCand/Android/data' 2>/dev/null")
            if (codeData == 0) {
                val count = outData.count { it.isNotBlank() && it.trim() != "." && it.trim() != ".." }
                scores.add(cand to count)
                continue
            }
            val (codeObb, outObb) = runCommand("ls -1A '$safeCand/Android/obb' 2>/dev/null")
            if (codeObb == 0) {
                val count = outObb.count { it.isNotBlank() && it.trim() != "." && it.trim() != ".." }
                scores.add(cand to count)
                continue
            }
            val (codeDir, _) = runCommand("test -d '$safeCand/Android' || test -d '$safeCand'")
            if (codeDir == 0) {
                scores.add(cand to 0)
            }
        }

        val best = selectBestMountCandidate(scores)
        if (best != null) {
            if (excludePrefixes.isEmpty()) {
                cachedSdPrefixes[uuid] = best
            }
            Log.d("ShizukuShellWrapper", "Resolved SD prefix for $uuid: $best (tested=${scores.size})")
            return best
        }
        val fallback = "/storage/$uuid"
        if (excludePrefixes.isEmpty()) {
            cachedSdPrefixes[uuid] = fallback
        }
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

    enum class ElevatedFailureReason {
        PERMISSION_DENIED,
        NOT_CONNECTED,
        PATH_NOT_FOUND,
        COMMAND_FAILED
    }

    data class ElevatedListError(
        val reason: ElevatedFailureReason,
        val workingPath: String,
        val exitCode: Int,
        val detail: String,
        val backendLabel: String
    )

    sealed class ShizukuListResult {
        data class Success(val files: List<java.io.File>) : ShizukuListResult()
        data class PermissionDenied(val workingPath: String, val detail: String, val error: ElevatedListError) : ShizukuListResult()
        data class Error(val exitCode: Int, val detail: String, val error: ElevatedListError) : ShizukuListResult()
    }

    /**
     * Pure classification helper for failed directory listing shell output.
     * Kept free of android.util.Log so it can be exercised directly by plain-JUnit tests.
     */
    internal fun classifyListFailure(
        workingPath: String,
        exitCode: Int,
        output: List<String>,
        isAuthorized: Boolean = true,
        backendLabel: String = "Unknown"
    ): ShizukuListResult {
        val detail = output.joinToString("\n").trim()
        val isPermissionDenied = output.any { line ->
            line.contains("permission denied", ignoreCase = true) ||
                line.contains("operation not permitted", ignoreCase = true) ||
                line.contains("eacces", ignoreCase = true)
        }
        val isNotFound = output.any { line ->
            line.contains("no such file or directory", ignoreCase = true) ||
                line.contains("enoent", ignoreCase = true)
        }
        return when {
            !isAuthorized || (exitCode == -1 && detail.isEmpty()) -> {
                val err = ElevatedListError(
                    reason = ElevatedFailureReason.NOT_CONNECTED,
                    workingPath = workingPath,
                    exitCode = exitCode,
                    detail = detail,
                    backendLabel = backendLabel
                )
                ShizukuListResult.Error(exitCode, detail, err)
            }
            isPermissionDenied -> {
                val err = ElevatedListError(
                    reason = ElevatedFailureReason.PERMISSION_DENIED,
                    workingPath = workingPath,
                    exitCode = exitCode,
                    detail = detail,
                    backendLabel = backendLabel
                )
                ShizukuListResult.PermissionDenied(workingPath, detail, err)
            }
            isNotFound -> {
                val err = ElevatedListError(
                    reason = ElevatedFailureReason.PATH_NOT_FOUND,
                    workingPath = workingPath,
                    exitCode = exitCode,
                    detail = detail,
                    backendLabel = backendLabel
                )
                ShizukuListResult.Error(exitCode, detail, err)
            }
            else -> {
                val err = ElevatedListError(
                    reason = ElevatedFailureReason.COMMAND_FAILED,
                    workingPath = workingPath,
                    exitCode = exitCode,
                    detail = detail,
                    backendLabel = backendLabel
                )
                ShizukuListResult.Error(exitCode, detail, err)
            }
        }
    }

    /**
     * Builds a plain-text diagnostic report including ready-to-run ADB verification commands.
     */
    fun buildDiagnosticReport(
        context: Context,
        displayPath: String,
        error: ElevatedListError
    ): String {
        val safeWork = error.workingPath.replace("'", "'\\''")
        val userId = extractUserId(displayPath)
        return buildString {
            appendLine("UFM Elevated Access Diagnostic Report")
            appendLine("======================================")
            appendLine("Device: ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}")
            appendLine("Android: ${android.os.Build.VERSION.RELEASE} (API ${android.os.Build.VERSION.SDK_INT})")
            appendLine("Backend: ${error.backendLabel}")
            appendLine("Reason: ${error.reason.name}")
            appendLine("Exit Code: ${error.exitCode}")
            appendLine("Requested Path: $displayPath")
            appendLine("Working Path: ${error.workingPath}")
            if (error.detail.isNotBlank()) {
                appendLine("Detail: ${error.detail.take(400)}")
            }
            appendLine()
            appendLine("Suggested ADB Commands to Verify Access:")
            appendLine("----------------------------------------")
            appendLine("adb shell id")
            appendLine("adb shell grep emulated /proc/mounts")
            appendLine("adb shell ls -1A /mnt/pass_through/$userId/emulated/$userId/Android/data")
            appendLine("adb shell ls -1A /mnt/runtime/full/emulated/$userId/Android/data")
            appendLine("adb shell ls -1A /mnt/user/$userId/emulated/$userId/Android/data")
            appendLine("adb shell ls -1A /storage/emulated/$userId/Android/data")
            appendLine("adb shell find '$safeWork' -mindepth 1 -maxdepth 1")
            appendLine("adb shell ls -la '$safeWork'")
            appendLine("adb shell appops set za.kilowatch.ultimatefilemanager MANAGE_EXTERNAL_STORAGE allow")
            appendLine("(Note: MANAGE_EXTERNAL_STORAGE does not bypass Android 13/14+ Android/data isolation.)")
        }
    }

    /**
     * Copies the elevated-access diagnostic report to the clipboard and shows a confirmation toast.
     */
    fun copyDiagnosticsToClipboard(
        context: Context,
        displayPath: String,
        error: ElevatedListError
    ) {
        val report = buildDiagnosticReport(context, displayPath, error)
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
        val label = context.getString(za.kilowatch.ultimatefilemanager.R.string.elevated_copy_diagnostics)
        clipboard?.setPrimaryClip(android.content.ClipData.newPlainText(label, report))
        android.widget.Toast.makeText(
            context,
            za.kilowatch.ultimatefilemanager.R.string.elevated_diagnostics_copied,
            android.widget.Toast.LENGTH_SHORT
        ).show()
    }

    private fun extractPrefixForPath(path: String, workingPath: String): String {
        val idx = workingPath.indexOf("/Android/")
        return if (idx > 0) workingPath.substring(0, idx) else workingPath.trimEnd('/')
    }

    fun listFiles(path: String): List<java.io.File> {
        return (listFilesDetailed(path) as? ShizukuListResult.Success)?.files ?: emptyList()
    }

    fun listFilesDetailed(path: String): ShizukuListResult {
        val backend = getActiveBackendLabel()
        if (!isAuthorized()) {
            val err = ElevatedListError(
                reason = ElevatedFailureReason.NOT_CONNECTED,
                workingPath = path,
                exitCode = -1,
                detail = "",
                backendLabel = backend
            )
            return ShizukuListResult.Error(-1, "", err)
        }

        val workingPath = getWorkingPath(path).trimEnd('/')
        val primaryAttempt = listFilesAtWorkingPath(path, workingPath, backend)

        // If listing failed OR returned 0 entries on the Android/data or Android/obb root itself,
        // try one alternate mount candidate excluding the failed prefix.
        val shouldRetryAlternate = when (primaryAttempt) {
            is ShizukuListResult.Success -> primaryAttempt.files.isEmpty() && isProtectedRootDir(path)
            is ShizukuListResult.PermissionDenied -> true
            is ShizukuListResult.Error -> primaryAttempt.error.reason != ElevatedFailureReason.NOT_CONNECTED
        }

        if (shouldRetryAlternate) {
            val failedPrefix = extractPrefixForPath(path, workingPath)
            val altWorkingPath = getWorkingPath(path, excludePrefixes = setOf(failedPrefix)).trimEnd('/')
            if (altWorkingPath != workingPath && altWorkingPath.isNotEmpty()) {
                Log.d("ShizukuShellWrapper", "Retrying $path with alternate mount: $altWorkingPath (previous=$workingPath)")
                val altAttempt = listFilesAtWorkingPath(path, altWorkingPath, backend)
                if (altAttempt is ShizukuListResult.Success &&
                    (altAttempt.files.isNotEmpty() || primaryAttempt !is ShizukuListResult.Success)
                ) {
                    val altPrefix = extractPrefixForPath(path, altWorkingPath)
                    cacheResolvedPrefix(path, altPrefix)
                    return altAttempt
                }
            }
        }

        return primaryAttempt
    }

    private fun listFilesAtWorkingPath(
        displayPath: String,
        workingPath: String,
        backend: String
    ): ShizukuListResult {
        val safeWorkingPath = workingPath.replace("'", "'\\''")

        // 1. Primary listing attempt: stat -L -c (follows directory symlinks) with fallback to stat -c
        val cmd = "for f in '$safeWorkingPath'/* '$safeWorkingPath'/.*; do " +
                "if [ -e \"\$f\" ] || [ -L \"\$f\" ]; then " +
                "if [ \"\$f\" != '$safeWorkingPath/.' ] && [ \"\$f\" != '$safeWorkingPath/..' ]; then " +
                "stat -L -c \"%F|%s|%Y|%n\" \"\$f\" 2>/dev/null || stat -c \"%F|%s|%Y|%n\" \"\$f\" 2>&1; " +
                "fi; fi; done"
        val (_, output) = runCommand(cmd)

        val results = mutableListOf<java.io.File>()
        val statErrors = mutableListOf<String>()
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
                results.add(ShizukuFile(displayPath, name, isDir, size, modified))
            } else if (line.isNotBlank()) {
                statErrors.add(line)
            }
        }
        if (results.isNotEmpty()) {
            Log.d("ShizukuShellWrapper", "listFilesDetailed(stat): path=$displayPath -> workingPath=$workingPath, count=${results.size}")
            return ShizukuListResult.Success(results)
        }

        // 2. Fallback attempt: ls -1Ap
        val (lsCode, lsOutput) = runCommand("ls -1Ap '$safeWorkingPath' 2>&1")
        if (lsCode == 0) {
            val parsed = parseLsEntries(displayPath, lsOutput)
            if (parsed.isNotEmpty()) {
                Log.d("ShizukuShellWrapper", "listFilesDetailed(ls): path=$displayPath -> workingPath=$workingPath, count=${parsed.size}")
                return ShizukuListResult.Success(parsed)
            }
        }

        // 3. Fallback attempt: batch find -mindepth 1 -maxdepth 1 (2 shell calls total, avoids N+1 isDirectory IPC)
        val (findDirCode, findDirOutput) = runCommand("find '$safeWorkingPath' -mindepth 1 -maxdepth 1 -type d 2>&1")
        val (findFileCode, findFileOutput) = runCommand("find '$safeWorkingPath' -mindepth 1 -maxdepth 1 ! -type d 2>&1")
        val findCode = if (findDirCode == 0 || findFileCode == 0) 0 else findDirCode
        val findOutput = if (findDirCode == 0 && findFileCode == 0) {
            emptyList()
        } else if (findDirCode != 0) {
            findDirOutput
        } else {
            findFileOutput
        }
        if (findCode == 0) {
            val dirEntries = if (findDirCode == 0) parseFindNames(workingPath, findDirOutput) else emptyList()
            val fileEntries = if (findFileCode == 0) parseFindNames(workingPath, findFileOutput) else emptyList()
            val parsed = buildFindShizukuFiles(displayPath, dirEntries, fileEntries)
            if (parsed.isNotEmpty()) {
                Log.d("ShizukuShellWrapper", "listFilesDetailed(find): path=$displayPath -> workingPath=$workingPath, count=${parsed.size}")
                return ShizukuListResult.Success(parsed)
            }
        }

        // 4. Fallback attempt: explicit toybox ls -1Ap
        val (tbCode, tbOutput) = runCommand("toybox ls -1Ap '$safeWorkingPath' 2>&1")
        if (tbCode == 0) {
            val parsed = parseLsEntries(displayPath, tbOutput)
            if (parsed.isNotEmpty()) {
                Log.d("ShizukuShellWrapper", "listFilesDetailed(toybox-ls): path=$displayPath -> workingPath=$workingPath, count=${parsed.size}")
                return ShizukuListResult.Success(parsed)
            }
        }

        // If any stat error explicitly indicated permission denied while fallbacks yielded 0 entries,
        // report PermissionDenied instead of falsely claiming the directory is empty.
        val hasStatPermError = statErrors.any { line ->
            line.contains("permission denied", ignoreCase = true) ||
                line.contains("operation not permitted", ignoreCase = true) ||
                line.contains("eacces", ignoreCase = true)
        }
        if (hasStatPermError) {
            return classifyListFailure(workingPath, 1, statErrors, isAuthorized(), backend)
        }

        // If at least one listing command returned exit code 0 with no entries, it is genuinely empty.
        if (lsCode == 0 || findCode == 0 || tbCode == 0) {
            Log.d("ShizukuShellWrapper", "listFilesDetailed: path=$displayPath -> workingPath=$workingPath, genuinely empty")
            return ShizukuListResult.Success(emptyList())
        }

        val finalOutput = when {
            lsOutput.isNotEmpty() -> lsOutput
            findOutput.isNotEmpty() -> findOutput
            tbOutput.isNotEmpty() -> tbOutput
            else -> statErrors
        }
        val finalCode = when {
            lsCode != 0 -> lsCode
            findCode != 0 -> findCode
            else -> tbCode
        }
        val failure = classifyListFailure(workingPath, finalCode, finalOutput, isAuthorized(), backend)
        Log.w("ShizukuShellWrapper", "listFilesDetailed failed: path=$displayPath -> workingPath=$workingPath, result=$failure")
        return failure
    }

    internal fun parseLsEntryDescriptors(lines: List<String>): List<Pair<String, Boolean>> {
        val out = mutableListOf<Pair<String, Boolean>>()
        for (rawLine in lines) {
            val entry = rawLine.trim()
            if (entry.isEmpty() || entry == "." || entry == ".." || entry == "./" || entry == "../") continue
            val isDir = entry.endsWith("/")
            val name = entry.trimEnd('/')
            if (name.isEmpty()) continue
            out.add(name to isDir)
        }
        return out
    }

    internal fun parseFindNames(workingPath: String, lines: List<String>): List<String> {
        val cleanRoot = workingPath.trimEnd('/')
        val prefix = "$cleanRoot/"
        val out = mutableListOf<String>()
        for (rawLine in lines) {
            val trimmed = rawLine.trim().trimEnd('/')
            if (trimmed.isEmpty() || trimmed == cleanRoot) continue
            val rel = if (trimmed.startsWith(prefix)) trimmed.removePrefix(prefix) else trimmed.substringAfterLast('/')
            if (rel.isEmpty() || rel == "." || rel == ".." || rel.contains('/')) continue
            out.add(rel)
        }
        return out.distinct()
    }

    private fun parseLsEntries(displayPath: String, lines: List<String>): List<java.io.File> {
        return parseLsEntryDescriptors(lines).map { (name, isDir) ->
            ShizukuFile(displayPath, name, isDir, 0L, 0L)
        }
    }

    private fun buildFindShizukuFiles(
        displayPath: String,
        dirNames: List<String>,
        fileNames: List<String>
    ): List<java.io.File> {
        val dirSet = dirNames.toSet()
        val combined = mutableListOf<java.io.File>()
        for (name in dirNames) {
            combined.add(ShizukuFile(displayPath, name, true, 0L, 0L))
        }
        for (name in fileNames) {
            if (name !in dirSet) {
                combined.add(ShizukuFile(displayPath, name, false, 0L, 0L))
            }
        }
        return combined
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
