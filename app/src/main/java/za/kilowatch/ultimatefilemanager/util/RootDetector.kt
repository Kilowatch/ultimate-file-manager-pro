package za.kilowatch.ultimatefilemanager.util

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import za.kilowatch.ultimatefilemanager.R
import java.io.File

/**
 * Silent, passive root detection utility.
 *
 * Scans standard filesystem binary locations, PATH environment directories,
 * package managers, build tags, and filesystem markers without invoking 'su'
 * or triggering superuser permission dialogs.
 */
object RootDetector {

    enum class RootAccessState {
        NOT_ROOTED,
        ROOT_DETECTED_NOT_GRANTED,
        ROOTED_GRANTED
    }

    enum class RootType(val displayName: String) {
        NONE("None"),
        MAGISK("Magisk"),
        KERNEL_SU("KernelSU"),
        APATCH("APatch"),
        SUPERSU("SuperSU"),
        GENERIC_SU("su binary");

        fun getLocalizedName(context: Context): String {
            return when (this) {
                NONE -> context.getString(R.string.root_status_not_rooted)
                MAGISK -> context.getString(R.string.root_type_magisk)
                KERNEL_SU -> context.getString(R.string.root_type_kernelsu)
                APATCH -> context.getString(R.string.root_type_apatch)
                SUPERSU -> context.getString(R.string.root_type_supersu)
                GENERIC_SU -> context.getString(R.string.root_type_generic)
            }
        }
    }

    data class RootDetectionResult(
        val isRooted: Boolean,
        val rootType: RootType,
        val detectedBinaries: List<String>,
        val detectedPackages: List<String>,
        val hasTestKeys: Boolean
    ) {
        fun getSummary(context: Context): String {
            return if (isRooted) {
                context.getString(R.string.root_status_detected, rootType.getLocalizedName(context))
            } else {
                context.getString(R.string.root_status_not_rooted)
            }
        }

        fun getDetailedReport(context: Context): String {
            if (!isRooted) {
                return context.getString(R.string.root_details_none)
            }
            val sb = StringBuilder()
            if (detectedBinaries.isNotEmpty()) {
                sb.append(context.getString(R.string.root_details_binaries, detectedBinaries.joinToString(", ")))
            }
            if (detectedPackages.isNotEmpty()) {
                if (sb.isNotEmpty()) sb.append("\n\n")
                sb.append(context.getString(R.string.root_details_packages, detectedPackages.joinToString(", ")))
            }
            if (hasTestKeys) {
                if (sb.isNotEmpty()) sb.append("\n\n")
                sb.append(context.getString(R.string.root_details_test_keys))
            }
            return sb.toString()
        }
    }

    private val KNOWN_BINARY_PATHS = listOf(
        "/system/bin/su",
        "/system/xbin/su",
        "/sbin/su",
        "/debug_ramdisk/su",
        "/vendor/bin/su",
        "/odm/bin/su",
        "/product/bin/su",
        "/system/sd/xbin/su",
        "/system/bin/failsafe/su",
        "/data/local/xbin/su",
        "/data/local/bin/su",
        "/data/local/su",
        "/su/bin/su",
        "/apex/com.android.runtime/bin/su",
        "/system/bin/magisk",
        "/system/xbin/magisk",
        "/sbin/.magisk",
        "/dev/.magisk",
        "/data/adb/ksud",
        "/data/adb/ksu/bin/su",
        "/data/adb/ap/bin/su",
        "/data/adb/ap/bin/apd",
        "/data/adb/magisk/magisk",
        "/data/adb/magisk/magisk64",
        "/data/adb/magisk/magisk32",
        "/system/xbin/daemonsu"
    )

    private val KNOWN_ROOT_PACKAGES = mapOf(
        "com.topjohnwu.magisk" to RootType.MAGISK,
        "io.github.vvb2060.magisk" to RootType.MAGISK,
        "io.github.huskydg.magisk" to RootType.MAGISK,
        "me.weishu.kernelsu" to RootType.KERNEL_SU,
        "com.rifsxd.ksunext" to RootType.KERNEL_SU,
        "com.shirkneko.ksu.next" to RootType.KERNEL_SU,
        "com.sukisu.ultra" to RootType.KERNEL_SU,
        "me.bmax.apatch" to RootType.APATCH,
        "me.garfieldhan.apatch.next" to RootType.APATCH,
        "eu.chainfire.supersu" to RootType.SUPERSU,
        "com.noshufou.android.su" to RootType.GENERIC_SU,
        "com.koushikdutta.superuser" to RootType.GENERIC_SU,
        "com.kingroot.kinguser" to RootType.GENERIC_SU,
        "com.kingo.root" to RootType.GENERIC_SU
    )

    private val KNOWN_SU_APKS = listOf(
        "/system/app/Superuser.apk",
        "/system/app/SuperSU.apk",
        "/system/priv-app/Superuser.apk",
        "/system/priv-app/SuperSU.apk",
        "/system/app/Magisk.apk"
    )

    @Volatile
    private var cachedResult: RootDetectionResult? = null

    /**
     * Performs passive root detection or returns the cached result.
     */
    fun detect(context: Context, forceRefresh: Boolean = false): RootDetectionResult {
        if (!forceRefresh) {
            cachedResult?.let { return it }
        }

        val detectedBinaries = mutableListOf<String>()
        val detectedPackages = mutableListOf<String>()
        var foundRootType = RootType.NONE

        // 1. Check known binary paths
        for (path in KNOWN_BINARY_PATHS) {
            try {
                val file = File(path)
                if (file.exists()) {
                    detectedBinaries.add(path)
                    when {
                        path.contains("ksu") -> if (foundRootType == RootType.NONE) foundRootType = RootType.KERNEL_SU
                        path.contains("/ap/") -> if (foundRootType == RootType.NONE) foundRootType = RootType.APATCH
                        path.contains("magisk") -> if (foundRootType == RootType.NONE) foundRootType = RootType.MAGISK
                        path.contains("daemonsu") -> if (foundRootType == RootType.NONE) foundRootType = RootType.SUPERSU
                    }
                }
            } catch (_: Exception) {
                // Silently ignore filesystem access restrictions
            }
        }

        // 2. Check PATH environment variable directories
        val pathEnv = System.getenv("PATH")
        if (!pathEnv.isNullOrEmpty()) {
            val dirs = pathEnv.split(":")
            val targets = listOf("su", "magisk", "ksud")
            for (dir in dirs) {
                for (target in targets) {
                    try {
                        val file = File(dir, target)
                        if (file.exists() && !detectedBinaries.contains(file.absolutePath)) {
                            detectedBinaries.add(file.absolutePath)
                            when (target) {
                                "ksud" -> if (foundRootType == RootType.NONE) foundRootType = RootType.KERNEL_SU
                                "magisk" -> if (foundRootType == RootType.NONE) foundRootType = RootType.MAGISK
                                "su" -> if (foundRootType == RootType.NONE) foundRootType = RootType.GENERIC_SU
                            }
                        }
                    } catch (_: Exception) {
                        // Silently ignore
                    }
                }
            }
        }

        // 3. Check known root manager packages
        val pm = context.packageManager
        for ((pkg, type) in KNOWN_ROOT_PACKAGES) {
            try {
                pm.getPackageInfo(pkg, 0)
                detectedPackages.add(pkg)
                if (foundRootType == RootType.NONE || foundRootType == RootType.GENERIC_SU) {
                    foundRootType = type
                }
            } catch (_: PackageManager.NameNotFoundException) {
                // Package not installed
            } catch (_: Exception) {
                // Ignore unexpected errors
            }
        }

        // 4. Check known Superuser APK filesystem presence
        for (apkPath in KNOWN_SU_APKS) {
            try {
                val file = File(apkPath)
                if (file.exists() && !detectedBinaries.contains(apkPath)) {
                    detectedBinaries.add(apkPath)
                }
            } catch (_: Exception) {
                // Ignore
            }
        }

        // 5. Passive /proc/self/mounts check for root mount markers (zero su calls)
        val mountRootType = try {
            val mountsFile = File("/proc/self/mounts")
            if (mountsFile.canRead()) {
                parseMountMarkers(mountsFile.readLines())
            } else {
                RootType.NONE
            }
        } catch (_: Exception) {
            RootType.NONE
        }
        if (mountRootType != RootType.NONE) {
            if (!detectedBinaries.contains("/proc/self/mounts (${mountRootType.displayName})")) {
                detectedBinaries.add("/proc/self/mounts (${mountRootType.displayName})")
            }
            if (foundRootType == RootType.NONE || foundRootType == RootType.GENERIC_SU) {
                foundRootType = mountRootType
            }
        }

        // 6. Check build tags (e.g. test-keys)
        val buildTags = Build.TAGS
        val hasTestKeys = buildTags != null && buildTags.contains("test-keys")

        val isRooted = detectedBinaries.isNotEmpty() || detectedPackages.isNotEmpty()

        if (isRooted && foundRootType == RootType.NONE) {
            foundRootType = RootType.GENERIC_SU
        }

        val result = RootDetectionResult(
            isRooted = isRooted,
            rootType = if (isRooted) foundRootType else RootType.NONE,
            detectedBinaries = detectedBinaries,
            detectedPackages = detectedPackages,
            hasTestKeys = hasTestKeys
        )

        cachedResult = result
        return result
    }

    /**
     * Fast helper checking if the device is rooted.
     */
    fun isRooted(context: Context): Boolean {
        return detect(context).isRooted
    }

    /**
     * Helper returning the detected root type.
     */
    fun getRootType(context: Context): RootType {
        return detect(context).rootType
    }

    private val WHITESPACE_REGEX = Regex("\\s+")

    /**
     * Pure-Kotlin parser for `/proc/self/mounts` lines detecting explicit root-framework
     * mount artifacts (Magisk, KernelSU, APatch) without false positives on stock Android mounts.
     */
    fun parseMountMarkers(lines: List<String>): RootType {
        var foundGeneric = false
        for (rawLine in lines) {
            val line = rawLine.lowercase()
            if (line.isBlank()) continue
            val tokens = line.split(WHITESPACE_REGEX)
            if (tokens.size < 3) continue
            val source = tokens[0]
            val mountPoint = tokens[1]
            val options = if (tokens.size >= 4) tokens[3] else ""

            if (source == "magisk" ||
                mountPoint.contains("/.magisk") ||
                mountPoint.startsWith("/sbin/.magisk") ||
                mountPoint.startsWith("/dev/.magisk") ||
                options.contains("/data/adb/magisk")
            ) {
                return RootType.MAGISK
            }
            if (source == "ksu" ||
                source == "kernelsu" ||
                mountPoint.contains("/data/adb/ksu") ||
                options.contains("/data/adb/ksu")
            ) {
                return RootType.KERNEL_SU
            }
            if (source == "apatch" ||
                mountPoint.contains("/data/adb/ap") ||
                options.contains("/data/adb/ap")
            ) {
                return RootType.APATCH
            }
            if (mountPoint.startsWith("/data/adb/modules") || options.contains("/data/adb/modules")) {
                foundGeneric = true
            }
        }
        return if (foundGeneric) RootType.GENERIC_SU else RootType.NONE
    }

    /**
     * Pure state resolver for unit testing and passive UI rendering.
     */
    fun resolveAccessState(
        isDetected: Boolean,
        isRootEnabled: Boolean,
        isShellActive: Boolean,
        lastGrantedTime: Long
    ): RootAccessState {
        if (isRootEnabled && (isShellActive || lastGrantedTime > 0L)) {
            return RootAccessState.ROOTED_GRANTED
        }
        if (isDetected || lastGrantedTime > 0L) {
            return RootAccessState.ROOT_DETECTED_NOT_GRANTED
        }
        return RootAccessState.NOT_ROOTED
    }

    /**
     * Strictly passive 3-state root status check (zero `su` calls).
     */
    fun getAccessState(context: Context, forceRefresh: Boolean = false): RootAccessState {
        val result = detect(context, forceRefresh = forceRefresh)
        val isEnabled = za.kilowatch.ultimatefilemanager.settings.RootPreferenceManager.isRootEnabled(context)
        val isActive = za.kilowatch.ultimatefilemanager.storage.RootShellWrapper.isShellActive()
        val lastGranted = za.kilowatch.ultimatefilemanager.settings.RootPreferenceManager.getLastGrantedTime(context)
        return resolveAccessState(result.isRooted, isEnabled, isActive, lastGranted)
    }

    /**
     * Builds a concise, copyable technical diagnostic report for About and Root Storage error views.
     */
    fun buildDiagnosticReport(
        context: Context,
        failure: za.kilowatch.ultimatefilemanager.storage.RootListResult.Failure? = null
    ): String {
        val detection = detect(context)
        val accessState = getAccessState(context)
        val diag = failure?.diagnostics ?: za.kilowatch.ultimatefilemanager.storage.RootShellWrapper.getLastDiagnostics()
        val versionName = try {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "unknown"
        } catch (_: Exception) {
            "unknown"
        }
        val sb = StringBuilder()
        sb.append("Device: ${Build.MANUFACTURER} ${Build.MODEL} (Android ${Build.VERSION.RELEASE}, API ${Build.VERSION.SDK_INT})\n")
        sb.append("App: UFM $versionName\n")
        sb.append("Access State: ${accessState.name}\n")
        sb.append("Detected Type: ${detection.rootType.displayName}\n")
        sb.append("Root Toggle Enabled: ${za.kilowatch.ultimatefilemanager.settings.RootPreferenceManager.isRootEnabled(context)}\n")
        sb.append("Active Shell: ${za.kilowatch.ultimatefilemanager.storage.RootShellWrapper.isShellActive()} (mountMaster=${diag.mountMasterActive}, su=${diag.suPath.ifBlank { "unknown" }})\n")
        if (detection.detectedBinaries.isNotEmpty()) {
            sb.append("Binaries: ${detection.detectedBinaries.joinToString(", ")}\n")
        }
        if (detection.detectedPackages.isNotEmpty()) {
            sb.append("Packages: ${detection.detectedPackages.joinToString(", ")}\n")
        }
        val reason = failure?.reason ?: diag.reason
        if (reason != null) {
            sb.append("Failure Reason: ${reason.name} (exit=${failure?.exitCode ?: diag.exitCode})\n")
        }
        if (diag.path.isNotEmpty()) {
            sb.append("Path: ${diag.path}\n")
        }
        val errDetail = failure?.detail?.ifBlank { diag.stderrSummary } ?: diag.stderrSummary
        if (errDetail.isNotBlank()) {
            sb.append("Error: $errDetail\n")
        }
        if (diag.stdoutSample.isNotBlank()) {
            sb.append("Sample Output: ${diag.stdoutSample}\n")
        }
        return sb.toString().trimEnd()
    }

    /**
     * Invalidate cache for testing or manual refresh.
     */
    fun clearCache() {
        cachedResult = null
    }
}
