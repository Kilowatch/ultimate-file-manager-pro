package za.kilowatch.ultimatefilemanager.download

import android.content.Context
import android.os.Environment
import java.io.File

/**
 * Manages user preferences for the Download Manager:
 * - Download destination directory
 * - Network policy (Wi-Fi only vs all networks)
 * - Legal & Non-Piracy acceptance state
 */
object DownloadPreferencesManager {

    const val PREFS_NAME = "ufm_download_prefs"

    private const val KEY_DOWNLOAD_DIR = "key_download_dir"
    private const val KEY_NETWORK_POLICY = "key_network_policy"
    private const val KEY_LEGAL_ACCEPTED_TIME = "key_legal_accepted_time"
    private const val KEY_HTTP_INTERCEPT_ENABLED = "key_http_intercept_enabled"
    private const val KEY_FALLBACK_BROWSER_PACKAGE = "key_fallback_browser_package"
    private const val KEY_DEFAULT_SEGMENTS = "key_default_segments"
    private const val KEY_MIN_SPLIT_SIZE_BYTES = "key_min_split_size_bytes"
    private const val KEY_MAX_CONCURRENT_DOWNLOADS = "key_max_concurrent_downloads"
    private const val KEY_GLOBAL_SPEED_LIMIT_BPS = "key_global_speed_limit_bps"
    private const val KEY_SPEED_LIMIT_ENABLED = "key_speed_limit_enabled"
    private const val KEY_AUTO_RETRY_COUNT = "key_auto_retry_count"
    private const val KEY_AUTO_CATEGORIZE_ENABLED = "key_auto_categorize_enabled"
    private const val KEY_CATEGORY_RULES_JSON = "key_category_rules_json"
    private const val KEY_DUPLICATE_POLICY = "key_duplicate_policy"
    private const val KEY_CLIPBOARD_CAPTURE_ENABLED = "key_clipboard_capture_enabled"
    private const val KEY_AUTO_RESUME_ON_OPEN = "key_auto_resume_on_open"
    private const val KEY_REQUIRE_CHARGING = "key_require_charging"
    private const val KEY_LOW_BATTERY_THRESHOLD = "key_low_battery_threshold"
    private const val KEY_PAUSE_ON_ROAMING = "key_pause_on_roaming"
    private const val KEY_DEFAULT_USER_AGENT_PRESET = "key_default_user_agent_preset"
    private const val KEY_CUSTOM_USER_AGENT = "key_custom_user_agent"

    const val DEFAULT_SEGMENTS = 8
    const val MIN_SEGMENTS = 1
    const val MAX_SEGMENTS = 16
    const val DEFAULT_MIN_SPLIT_SIZE_BYTES = 2L * 1024L * 1024L // 2 MB
    const val DEFAULT_MAX_CONCURRENT = 3
    const val MIN_CONCURRENT = 1
    const val MAX_CONCURRENT = 5
    const val DEFAULT_AUTO_RETRY_COUNT = 3
    const val MAX_AUTO_RETRY_COUNT = 10

    const val UA_DEFAULT = "UltimateFileManager/2.0"
    const val UA_MOBILE_BROWSER =
        "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
    const val UA_DESKTOP_BROWSER =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

    enum class NetworkPolicy {
        WIFI_ONLY,
        ALL_NETWORKS
    }

    enum class DuplicatePolicy {
        AUTO_RENAME,
        OVERWRITE,
        ASK
    }

    enum class UserAgentPreset {
        DEFAULT,
        MOBILE,
        DESKTOP,
        CUSTOM
    }

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /**
     * Returns the configured download target directory.
     * Defaults to the standard public Downloads folder (/storage/emulated/0/Download).
     */
    fun getDownloadDir(context: Context): File {
        val saved = prefs(context).getString(KEY_DOWNLOAD_DIR, null)
        if (!saved.isNullOrBlank()) {
            val file = File(saved)
            if (file.exists() && file.isDirectory && file.canWrite()) {
                return file
            }
        }

        val defaultDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        if (!defaultDir.exists()) {
            defaultDir.mkdirs()
        }
        return defaultDir
    }

    fun setDownloadDir(context: Context, path: String) {
        prefs(context).edit().putString(KEY_DOWNLOAD_DIR, path).apply()
    }

    /**
     * Gets the current network policy. Defaults to [NetworkPolicy.WIFI_ONLY].
     */
    fun getNetworkPolicy(context: Context): NetworkPolicy {
        val raw = prefs(context).getString(KEY_NETWORK_POLICY, NetworkPolicy.WIFI_ONLY.name)
        return try {
            NetworkPolicy.valueOf(raw ?: NetworkPolicy.WIFI_ONLY.name)
        } catch (_: Exception) {
            NetworkPolicy.WIFI_ONLY
        }
    }

    fun setNetworkPolicy(context: Context, policy: NetworkPolicy) {
        prefs(context).edit().putString(KEY_NETWORK_POLICY, policy.name).apply()
    }

    fun isWifiOnly(context: Context): Boolean =
        getNetworkPolicy(context) == NetworkPolicy.WIFI_ONLY

    /**
     * Returns true if the user has completed the mandatory first-use Legal Gate.
     */
    fun isLegalAccepted(context: Context): Boolean {
        return prefs(context).getLong(KEY_LEGAL_ACCEPTED_TIME, 0L) > 0L
    }

    /**
     * Records acceptance timestamp for the Legal Gate.
     */
    fun setLegalAccepted(context: Context, accepted: Boolean = true) {
        val time = if (accepted) System.currentTimeMillis() else 0L
        prefs(context).edit().putLong(KEY_LEGAL_ACCEPTED_TIME, time).apply()
    }

    /**
     * Returns whether system-wide HTTP/HTTPS download interception is enabled.
     * Disabled by default on fresh installs and upgrades.
     */
    fun isHttpInterceptEnabled(context: Context): Boolean {
        return prefs(context).getBoolean(KEY_HTTP_INTERCEPT_ENABLED, false)
    }

    /**
     * Persists the HTTP/HTTPS download interception toggle state.
     */
    fun setHttpInterceptEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_HTTP_INTERCEPT_ENABLED, enabled).apply()
    }

    /**
     * Returns the user-selected fallback browser package for forwarding normal web pages
     * when UFM is acting as the Smart Link Router (Default Browser).
     */
    fun getFallbackBrowserPackage(context: Context): String? {
        return prefs(context).getString(KEY_FALLBACK_BROWSER_PACKAGE, null)?.takeIf { it.isNotBlank() }
    }

    fun setFallbackBrowserPackage(context: Context, packageName: String?) {
        val editor = prefs(context).edit()
        if (packageName.isNullOrBlank()) {
            editor.remove(KEY_FALLBACK_BROWSER_PACKAGE)
        } else {
            editor.putString(KEY_FALLBACK_BROWSER_PACKAGE, packageName)
        }
        editor.apply()
    }

    // ── Multi-Segment & Queue Engine ────────────────────────────────────────

    fun getDefaultSegments(context: Context): Int {
        return prefs(context).getInt(KEY_DEFAULT_SEGMENTS, DEFAULT_SEGMENTS)
            .coerceIn(MIN_SEGMENTS, MAX_SEGMENTS)
    }

    fun setDefaultSegments(context: Context, segments: Int) {
        prefs(context).edit()
            .putInt(KEY_DEFAULT_SEGMENTS, segments.coerceIn(MIN_SEGMENTS, MAX_SEGMENTS))
            .apply()
    }

    fun getMinSplitSizeBytes(context: Context): Long {
        return prefs(context).getLong(KEY_MIN_SPLIT_SIZE_BYTES, DEFAULT_MIN_SPLIT_SIZE_BYTES)
            .coerceAtLeast(256L * 1024L)
    }

    fun setMinSplitSizeBytes(context: Context, bytes: Long) {
        prefs(context).edit()
            .putLong(KEY_MIN_SPLIT_SIZE_BYTES, bytes.coerceAtLeast(256L * 1024L))
            .apply()
    }

    fun getMaxConcurrentDownloads(context: Context): Int {
        return prefs(context).getInt(KEY_MAX_CONCURRENT_DOWNLOADS, DEFAULT_MAX_CONCURRENT)
            .coerceIn(MIN_CONCURRENT, MAX_CONCURRENT)
    }

    fun setMaxConcurrentDownloads(context: Context, maxConcurrent: Int) {
        prefs(context).edit()
            .putInt(KEY_MAX_CONCURRENT_DOWNLOADS, maxConcurrent.coerceIn(MIN_CONCURRENT, MAX_CONCURRENT))
            .apply()
    }

    fun getAutoRetryCount(context: Context): Int {
        return prefs(context).getInt(KEY_AUTO_RETRY_COUNT, DEFAULT_AUTO_RETRY_COUNT)
            .coerceIn(0, MAX_AUTO_RETRY_COUNT)
    }

    fun setAutoRetryCount(context: Context, count: Int) {
        prefs(context).edit()
            .putInt(KEY_AUTO_RETRY_COUNT, count.coerceIn(0, MAX_AUTO_RETRY_COUNT))
            .apply()
    }

    // ── Speed Limiter ───────────────────────────────────────────────────────

    fun getGlobalSpeedLimitBps(context: Context): Long {
        return prefs(context).getLong(KEY_GLOBAL_SPEED_LIMIT_BPS, 0L).coerceAtLeast(0L)
    }

    fun setGlobalSpeedLimitBps(context: Context, bytesPerSec: Long) {
        prefs(context).edit()
            .putLong(KEY_GLOBAL_SPEED_LIMIT_BPS, bytesPerSec.coerceAtLeast(0L))
            .apply()
    }

    fun isSpeedLimitEnabled(context: Context): Boolean {
        return prefs(context).getBoolean(KEY_SPEED_LIMIT_ENABLED, false)
    }

    fun setSpeedLimitEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_SPEED_LIMIT_ENABLED, enabled).apply()
    }

    fun getEffectiveGlobalSpeedLimitBps(context: Context): Long {
        return if (isSpeedLimitEnabled(context)) getGlobalSpeedLimitBps(context) else 0L
    }

    // ── Categorization & Duplicates ─────────────────────────────────────────

    fun isAutoCategorizeEnabled(context: Context): Boolean {
        return prefs(context).getBoolean(KEY_AUTO_CATEGORIZE_ENABLED, false)
    }

    fun setAutoCategorizeEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_AUTO_CATEGORIZE_ENABLED, enabled).apply()
    }

    fun getCategoryRulesJson(context: Context): String? {
        return prefs(context).getString(KEY_CATEGORY_RULES_JSON, null)?.takeIf { it.isNotBlank() }
    }

    fun setCategoryRulesJson(context: Context, json: String?) {
        val editor = prefs(context).edit()
        if (json.isNullOrBlank()) {
            editor.remove(KEY_CATEGORY_RULES_JSON)
        } else {
            editor.putString(KEY_CATEGORY_RULES_JSON, json)
        }
        editor.apply()
    }

    fun getDuplicatePolicy(context: Context): DuplicatePolicy {
        val raw = prefs(context).getString(KEY_DUPLICATE_POLICY, DuplicatePolicy.AUTO_RENAME.name)
        return try {
            DuplicatePolicy.valueOf(raw ?: DuplicatePolicy.AUTO_RENAME.name)
        } catch (_: Exception) {
            DuplicatePolicy.AUTO_RENAME
        }
    }

    fun setDuplicatePolicy(context: Context, policy: DuplicatePolicy) {
        prefs(context).edit().putString(KEY_DUPLICATE_POLICY, policy.name).apply()
    }

    // ── Automation & Constraints ────────────────────────────────────────────

    fun isClipboardCaptureEnabled(context: Context): Boolean {
        return prefs(context).getBoolean(KEY_CLIPBOARD_CAPTURE_ENABLED, false)
    }

    fun setClipboardCaptureEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_CLIPBOARD_CAPTURE_ENABLED, enabled).apply()
    }

    fun isAutoResumeOnOpen(context: Context): Boolean {
        return prefs(context).getBoolean(KEY_AUTO_RESUME_ON_OPEN, false)
    }

    fun setAutoResumeOnOpen(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_AUTO_RESUME_ON_OPEN, enabled).apply()
    }

    fun isRequireCharging(context: Context): Boolean {
        return prefs(context).getBoolean(KEY_REQUIRE_CHARGING, false)
    }

    fun setRequireCharging(context: Context, required: Boolean) {
        prefs(context).edit().putBoolean(KEY_REQUIRE_CHARGING, required).apply()
    }

    fun getLowBatteryThreshold(context: Context): Int {
        return prefs(context).getInt(KEY_LOW_BATTERY_THRESHOLD, 0).coerceIn(0, 50)
    }

    fun setLowBatteryThreshold(context: Context, percent: Int) {
        prefs(context).edit().putInt(KEY_LOW_BATTERY_THRESHOLD, percent.coerceIn(0, 50)).apply()
    }

    fun isPauseOnRoaming(context: Context): Boolean {
        return prefs(context).getBoolean(KEY_PAUSE_ON_ROAMING, false)
    }

    fun setPauseOnRoaming(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_PAUSE_ON_ROAMING, enabled).apply()
    }

    // ── User-Agent Presets ──────────────────────────────────────────────────

    fun getUserAgentPreset(context: Context): UserAgentPreset {
        val raw = prefs(context).getString(KEY_DEFAULT_USER_AGENT_PRESET, UserAgentPreset.DEFAULT.name)
        return try {
            UserAgentPreset.valueOf(raw ?: UserAgentPreset.DEFAULT.name)
        } catch (_: Exception) {
            UserAgentPreset.DEFAULT
        }
    }

    fun setUserAgentPreset(context: Context, preset: UserAgentPreset) {
        prefs(context).edit().putString(KEY_DEFAULT_USER_AGENT_PRESET, preset.name).apply()
    }

    fun getCustomUserAgent(context: Context): String {
        return prefs(context).getString(KEY_CUSTOM_USER_AGENT, "") ?: ""
    }

    fun setCustomUserAgent(context: Context, userAgent: String) {
        prefs(context).edit().putString(KEY_CUSTOM_USER_AGENT, userAgent.trim()).apply()
    }

    fun resolveDefaultUserAgent(context: Context): String {
        return when (getUserAgentPreset(context)) {
            UserAgentPreset.DEFAULT -> UA_DEFAULT
            UserAgentPreset.MOBILE -> UA_MOBILE_BROWSER
            UserAgentPreset.DESKTOP -> UA_DESKTOP_BROWSER
            UserAgentPreset.CUSTOM -> getCustomUserAgent(context).ifBlank { UA_DEFAULT }
        }
    }
}
