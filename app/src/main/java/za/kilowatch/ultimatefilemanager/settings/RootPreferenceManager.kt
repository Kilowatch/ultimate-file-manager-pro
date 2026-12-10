package za.kilowatch.ultimatefilemanager.settings

import android.content.Context
import android.os.Looper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import za.kilowatch.ultimatefilemanager.storage.RootShellWrapper
import za.kilowatch.ultimatefilemanager.util.DeviceUtils

/**
 * Manages root access preferences, shell authorization state, and lifecycle.
 *
 * SEC-POLICY:
 * 1. Root access features are strictly isolated to Mobile devices (!isTvDevice).
 * 2. Active su shell requests are never executed automatically at app startup;
 *    they only occur upon explicit user interaction (e.g. enabling root toggle in Settings).
 * 3. Preference flags are stored in private SharedPreferences (MODE_PRIVATE).
 */
object RootPreferenceManager {

    const val PREFS_NAME = "root_preferences"
    private const val KEY_ROOT_ENABLED = "root_access_enabled"
    private const val KEY_ROOT_LAST_GRANTED = "root_last_granted_time"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /**
     * Checks whether Root Access is enabled by the user.
     * Always returns false on TV devices.
     */
    fun isRootEnabled(context: Context): Boolean {
        if (DeviceUtils.isTvDevice(context)) return false
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getBoolean(KEY_ROOT_ENABLED, false)
    }

    /**
     * Updates the Root Access enabled state in private SharedPreferences.
     */
    fun setRootEnabled(context: Context, enabled: Boolean) {
        if (DeviceUtils.isTvDevice(context) && enabled) return
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_ROOT_ENABLED, enabled)
            .apply()

        if (!enabled) {
            closeShell()
        }
    }

    /**
     * Gets the timestamp when root access was last successfully granted.
     */
    fun getLastGrantedTime(context: Context): Long {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getLong(KEY_ROOT_LAST_GRANTED, 0L)
    }

    /**
     * Updates the timestamp of the last successful root grant.
     */
    fun setLastGrantedTime(context: Context, timestamp: Long) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putLong(KEY_ROOT_LAST_GRANTED, timestamp)
            .apply()
    }

    /**
     * Requests root access asynchronously via libsu.
     * Invokes [callback] on Dispatchers.Main with the result.
     */
    fun requestRootAccess(context: Context, callback: (granted: Boolean, message: String?) -> Unit) {
        val appContext = context.applicationContext
        if (DeviceUtils.isTvDevice(appContext)) {
            if (Looper.myLooper() == Looper.getMainLooper()) {
                callback(false, "Root access is not supported on TV devices.")
            } else {
                scope.launch(Dispatchers.Main) {
                    callback(false, "Root access is not supported on TV devices.")
                }
            }
            return
        }

        scope.launch {
            try {
                // Acquires root shell with automatic mount-master -> standard su fallback
                val shell = RootShellWrapper.getActiveShell(forceRefresh = true)
                val isRoot = shell != null && shell.isAlive && shell.isRoot

                if (isRoot) {
                    setLastGrantedTime(appContext, System.currentTimeMillis())
                    withContext(Dispatchers.Main) {
                        callback(true, null)
                    }
                } else {
                    withContext(Dispatchers.Main) {
                        callback(false, "Superuser permission was denied or unavailable.")
                    }
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    callback(false, e.localizedMessage ?: "Failed to establish root shell.")
                }
            }
        }
    }

    /**
     * Requests root access and automatically enables the Root Access setting upon grant.
     * Used by Root Storage error recovery and About screen's "Test / Request Root" action.
     */
    fun requestAndEnableRootAccess(context: Context, callback: (granted: Boolean, message: String?) -> Unit) {
        val appContext = context.applicationContext
        requestRootAccess(appContext) { granted, message ->
            if (granted) {
                setRootEnabled(appContext, true)
            }
            callback(granted, message)
        }
    }

    /**
     * Gracefully closes any cached active root shell.
     */
    fun closeShell() {
        RootShellWrapper.closeShell()
    }
}
