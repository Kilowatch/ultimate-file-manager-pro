package za.kilowatch.ultimatefilemanager.download

import android.app.role.RoleManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Log

/**
 * Coordinates the persisted HTTP/HTTPS download interception preference, fallback browser
 * selection, Default Browser role status, and the manifest `<activity-alias>`
 * (`HttpDownloadInterceptAlias`) via [PackageManager].
 *
 * Because Android resolves enabled `<activity-alias>` intent filters statically,
 * downloads are intercepted even when UFM is completely closed with zero background overhead.
 */
object HttpDownloadInterceptManager {

    private const val TAG = "HttpDownloadIntercept"

    const val ALIAS_CLASS_NAME =
        "za.kilowatch.ultimatefilemanager.download.HttpDownloadInterceptAlias"

    data class BrowserInfo(
        val packageName: String,
        val label: String
    )

    fun isEnabled(context: Context): Boolean {
        return DownloadPreferencesManager.isHttpInterceptEnabled(context.applicationContext)
    }

    fun setEnabled(context: Context, enabled: Boolean) {
        val appContext = context.applicationContext
        DownloadPreferencesManager.setHttpInterceptEnabled(appContext, enabled)
        applyComponentState(appContext, enabled)
    }

    /**
     * Reconciles the Android [PackageManager] enabled state of [ALIAS_CLASS_NAME]
     * with the persisted preference (e.g., after Settings Backup restore or app startup).
     */
    fun syncComponentState(context: Context) {
        val appContext = context.applicationContext
        applyComponentState(appContext, isEnabled(appContext))
    }

    /**
     * Returns all installed web browsers on the device excluding UFM itself, sorted by label.
     */
    fun getInstalledBrowsers(context: Context): List<BrowserInfo> {
        val appContext = context.applicationContext
        val pm = appContext.packageManager
        val probeIntent = Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com")).apply {
            addCategory(Intent.CATEGORY_BROWSABLE)
        }

        val flags = PackageManager.MATCH_ALL
        val resolved = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.queryIntentActivities(probeIntent, PackageManager.ResolveInfoFlags.of(flags.toLong()))
            } else {
                @Suppress("DEPRECATION")
                pm.queryIntentActivities(probeIntent, flags)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to query installed browsers", e)
            emptyList()
        }

        val seen = LinkedHashSet<String>()
        val browsers = mutableListOf<BrowserInfo>()
        for (info in resolved) {
            val pkg = info.activityInfo?.packageName ?: continue
            if (pkg == appContext.packageName || pkg == "android" || pkg == "com.android.fallback") continue
            if (!seen.add(pkg)) continue
            val label = try {
                info.loadLabel(pm)?.toString()?.takeIf { it.isNotBlank() } ?: pkg
            } catch (_: Exception) {
                pkg
            }
            browsers.add(BrowserInfo(packageName = pkg, label = label))
        }

        return browsers.sortedBy { it.label.lowercase() }
    }

    /**
     * Returns the current system default browser package name if it is not UFM itself.
     */
    fun getSystemDefaultBrowserPackage(context: Context): String? {
        val appContext = context.applicationContext
        val pm = appContext.packageManager
        val probeIntent = Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com")).apply {
            addCategory(Intent.CATEGORY_BROWSABLE)
        }
        val resolveInfo = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.resolveActivity(
                    probeIntent,
                    PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong())
                )
            } else {
                @Suppress("DEPRECATION")
                pm.resolveActivity(probeIntent, PackageManager.MATCH_DEFAULT_ONLY)
            }
        } catch (_: Exception) {
            null
        }
        val pkg = resolveInfo?.activityInfo?.packageName ?: return null
        if (pkg == appContext.packageName || pkg == "android") return null
        return pkg
    }

    /**
     * Resolves the best fallback browser for forwarding normal web pages:
     * 1. User's saved fallback browser (if still installed)
     * 2. Current system default browser (if not UFM)
     * 3. First installed non-UFM browser
     */
    fun resolveFallbackBrowser(context: Context): BrowserInfo? {
        val appContext = context.applicationContext
        val installed = getInstalledBrowsers(appContext)
        if (installed.isEmpty()) return null

        val savedPkg = DownloadPreferencesManager.getFallbackBrowserPackage(appContext)
        if (!savedPkg.isNullOrBlank()) {
            installed.firstOrNull { it.packageName == savedPkg }?.let { return it }
        }

        val sysDefault = getSystemDefaultBrowserPackage(appContext)
        if (!sysDefault.isNullOrBlank()) {
            installed.firstOrNull { it.packageName == sysDefault }?.let { return it }
        }

        return installed.first()
    }

    fun setFallbackBrowserPackage(context: Context, packageName: String?) {
        DownloadPreferencesManager.setFallbackBrowserPackage(context.applicationContext, packageName)
    }

    /**
     * Returns `true` if UFM currently holds the system Default Browser role.
     */
    fun isDefaultBrowser(context: Context): Boolean {
        val appContext = context.applicationContext
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val roleManager = appContext.getSystemService(RoleManager::class.java)
            if (roleManager != null && roleManager.isRoleAvailable(RoleManager.ROLE_BROWSER)) {
                return roleManager.isRoleHeld(RoleManager.ROLE_BROWSER)
            }
        }
        val pm = appContext.packageManager
        val probeIntent = Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com")).apply {
            addCategory(Intent.CATEGORY_BROWSABLE)
        }
        val resolvedPkg = try {
            @Suppress("DEPRECATION")
            pm.resolveActivity(probeIntent, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName
        } catch (_: Exception) {
            null
        }
        return resolvedPkg == appContext.packageName
    }

    /**
     * Creates an Intent to prompt the user to set UFM as the Default Browser
     * (one-tap [RoleManager.ROLE_BROWSER] dialog on Android 10+, or Default Apps settings fallback).
     */
    fun createRequestDefaultBrowserIntent(context: Context): Intent {
        val appContext = context.applicationContext
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val roleManager = appContext.getSystemService(RoleManager::class.java)
            if (roleManager != null &&
                roleManager.isRoleAvailable(RoleManager.ROLE_BROWSER) &&
                !roleManager.isRoleHeld(RoleManager.ROLE_BROWSER)
            ) {
                return roleManager.createRequestRoleIntent(RoleManager.ROLE_BROWSER)
            }
        }
        return Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS)
    }

    private fun applyComponentState(context: Context, enabled: Boolean) {
        val desiredState = if (enabled) {
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        } else {
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        }

        val componentName = ComponentName(context, ALIAS_CLASS_NAME)
        val pm = context.packageManager

        try {
            val currentState = pm.getComponentEnabledSetting(componentName)
            if (currentState != desiredState) {
                pm.setComponentEnabledSetting(
                    componentName,
                    desiredState,
                    PackageManager.DONT_KILL_APP
                )
            }
        } catch (e: IllegalArgumentException) {
            Log.w(TAG, "Failed to update alias component state (missing manifest alias?)", e)
        } catch (e: SecurityException) {
            Log.w(TAG, "SecurityException updating alias component state", e)
        }
    }
}
