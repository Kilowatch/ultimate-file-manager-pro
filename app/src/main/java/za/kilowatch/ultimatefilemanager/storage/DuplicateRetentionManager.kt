package za.kilowatch.ultimatefilemanager.storage

import android.content.Context
import android.content.SharedPreferences

/**
 * Manages preferences and retention strategies for bulk duplicate file deletion.
 */
object DuplicateRetentionManager {

    const val PREFS_NAME = "prefs_duplicate_retention"

    private const val KEY_STRATEGY = "duplicate_retention_strategy"
    private const val KEY_REMEMBER = "duplicate_retention_remember"
    private const val KEY_DETECTION_METHOD = "duplicate_detection_method"
    private const val KEY_MIN_SIZE_BYTES = "duplicate_min_size_bytes"

    enum class DuplicateDetectionMethod(val key: String) {
        SIZE_AND_NAME("size_name"),
        CONTENT_HASH("content_hash"),
        PERCEPTUAL_SIMILARITY("perceptual_similarity");

        companion object {
            fun fromKey(key: String?): DuplicateDetectionMethod = when (key) {
                CONTENT_HASH.key -> CONTENT_HASH
                PERCEPTUAL_SIMILARITY.key -> PERCEPTUAL_SIMILARITY
                else -> SIZE_AND_NAME
            }
        }
    }

    const val MODE_ASK = "ask"
    const val MODE_OLDEST = "oldest"
    const val MODE_NEWEST = "newest"
    const val MODE_MOST_COMPLETE = "most_complete"

    enum class DuplicateRetentionPolicy(val key: String) {
        KEEP_OLDEST(MODE_OLDEST),
        KEEP_NEWEST(MODE_NEWEST),
        KEEP_MOST_COMPLETE(MODE_MOST_COMPLETE);

        companion object {
            fun fromKey(key: String?): DuplicateRetentionPolicy? = when (key) {
                MODE_OLDEST -> KEEP_OLDEST
                MODE_NEWEST -> KEEP_NEWEST
                MODE_MOST_COMPLETE -> KEEP_MOST_COMPLETE
                else -> null
            }
        }
    }

    private fun getPrefs(context: Context): SharedPreferences {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    /**
     * Returns the remembered retention policy if remember is true and a strategy is set,
     * or null if the user should be prompted ("Always Ask" mode).
     */
    fun getStrategy(context: Context): DuplicateRetentionPolicy? {
        val prefs = getPrefs(context)
        val remember = prefs.getBoolean(KEY_REMEMBER, false)
        if (!remember) return null
        val mode = prefs.getString(KEY_STRATEGY, MODE_ASK)
        return DuplicateRetentionPolicy.fromKey(mode)
    }

    /**
     * Returns the configured mode: [MODE_ASK], [MODE_OLDEST], [MODE_NEWEST], or [MODE_MOST_COMPLETE].
     */
    fun getPreferenceMode(context: Context): String {
        val prefs = getPrefs(context)
        val remember = prefs.getBoolean(KEY_REMEMBER, false)
        if (!remember) return MODE_ASK
        return prefs.getString(KEY_STRATEGY, MODE_ASK) ?: MODE_ASK
    }

    /**
     * Checks if the user explicitly opted to remember their choice.
     */
    fun isRemembered(context: Context): Boolean {
        return getPrefs(context).getBoolean(KEY_REMEMBER, false)
    }

    /**
     * Saves the chosen retention policy and remember flag from the in-dialog prompt.
     */
    fun saveStrategy(context: Context, policy: DuplicateRetentionPolicy, remember: Boolean) {
        getPrefs(context).edit()
            .putString(KEY_STRATEGY, policy.key)
            .putBoolean(KEY_REMEMBER, remember)
            .apply()
    }

    /**
     * Updates the mode directly from Settings: [MODE_OLDEST], [MODE_NEWEST], [MODE_MOST_COMPLETE], or [MODE_ASK].
     */
    fun setPreferenceMode(context: Context, mode: String) {
        val validMode = when (mode) {
            MODE_OLDEST, MODE_NEWEST, MODE_MOST_COMPLETE -> mode
            else -> MODE_ASK
        }
        val remember = validMode != MODE_ASK
        getPrefs(context).edit()
            .putString(KEY_STRATEGY, validMode)
            .putBoolean(KEY_REMEMBER, remember)
            .apply()
    }

    /**
     * Resets retention strategy back to default "Always Ask".
     */
    fun resetPreference(context: Context) {
        getPrefs(context).edit()
            .remove(KEY_STRATEGY)
            .putBoolean(KEY_REMEMBER, false)
            .apply()
    }

    fun getDetectionMethod(context: Context): DuplicateDetectionMethod {
        val key = getPrefs(context).getString(KEY_DETECTION_METHOD, DuplicateDetectionMethod.SIZE_AND_NAME.key)
        return DuplicateDetectionMethod.fromKey(key)
    }

    fun saveDetectionMethod(context: Context, method: DuplicateDetectionMethod) {
        getPrefs(context).edit()
            .putString(KEY_DETECTION_METHOD, method.key)
            .apply()
    }

    fun getMinSizeBytes(context: Context): Long {
        return getPrefs(context).getLong(KEY_MIN_SIZE_BYTES, 0L).coerceAtLeast(0L)
    }

    fun saveMinSizeBytes(context: Context, minSizeBytes: Long) {
        getPrefs(context).edit()
            .putLong(KEY_MIN_SIZE_BYTES, minSizeBytes.coerceAtLeast(0L))
            .apply()
    }
}
