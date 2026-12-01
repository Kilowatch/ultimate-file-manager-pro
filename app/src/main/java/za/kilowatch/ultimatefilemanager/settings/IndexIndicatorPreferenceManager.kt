package za.kilowatch.ultimatefilemanager.settings

import android.content.Context
import za.kilowatch.ultimatefilemanager.onboarding.PolicyAcceptanceManager

/**
 * Manages the user preference for displaying the lightning bolt index indicator badge
 * on files and folders in the file browser (Standalone, Tabbed, and Twin Window).
 *
 * Defaults & Backwards Compatibility:
 * - Fresh installs default to disabled (`false`).
 * - Existing installs upgrading from previous versions (where onboarding was already
 *   completed and `index_indicator_enabled` was never persisted) default to enabled (`true`)
 *   and persist `true` so prior UI behavior is preserved seamlessly.
 *
 * Pure resolution logic lives in [resolveDefault] with no `android.util.Log` calls so it can
 * be verified directly in plain-JUnit tests.
 */
object IndexIndicatorPreferenceManager {

    const val PREFS_NAME = "index_indicator_prefs"
    const val KEY_ENABLED = "index_indicator_enabled"

    @Volatile
    private var cachedEnabled: Boolean? = null

    /**
     * Pure default-resolution contract:
     * - If [hasStoredValue] is true, always return [storedValue].
     * - Otherwise, return `true` for upgrading users ([isOnboardingComplete] == true)
     *   and `false` for fresh installs ([isOnboardingComplete] == false).
     */
    internal fun resolveDefault(
        hasStoredValue: Boolean,
        storedValue: Boolean,
        isOnboardingComplete: Boolean
    ): Boolean {
        return if (hasStoredValue) storedValue else isOnboardingComplete
    }

    fun isEnabled(context: Context): Boolean {
        cachedEnabled?.let { return it }

        val appCtx = context.applicationContext
        val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val hasStored = prefs.contains(KEY_ENABLED)
        val storedValue = if (hasStored) prefs.getBoolean(KEY_ENABLED, false) else false
        val onboardingComplete = if (hasStored) false else PolicyAcceptanceManager.isOnboardingComplete(appCtx)

        val resolved = resolveDefault(
            hasStoredValue = hasStored,
            storedValue = storedValue,
            isOnboardingComplete = onboardingComplete
        )

        // Persist upgrade-default `true` once so it stays durable across future sessions
        if (!hasStored && resolved) {
            prefs.edit().putBoolean(KEY_ENABLED, true).apply()
        }

        cachedEnabled = resolved
        return resolved
    }

    fun setEnabled(context: Context, enabled: Boolean) {
        cachedEnabled = enabled
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_ENABLED, enabled)
            .apply()
    }

    /**
     * Clears the in-memory cache so the next [isEnabled] read reflects updated SharedPreferences
     * (e.g. after restoring a settings backup).
     */
    fun clearCache() {
        cachedEnabled = null
    }
}
