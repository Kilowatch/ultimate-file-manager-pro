package za.kilowatch.ultimatefilemanager.settings

import android.content.Context
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.viewer.engine.AspectMode
import za.kilowatch.ultimatefilemanager.viewer.engine.DecoderMode
import za.kilowatch.ultimatefilemanager.viewer.engine.EqPreset
import za.kilowatch.ultimatefilemanager.viewer.engine.HdrToneMappingMode
import za.kilowatch.ultimatefilemanager.viewer.engine.MpvNativeBridge
import za.kilowatch.ultimatefilemanager.viewer.engine.MpvQualityProfile
import za.kilowatch.ultimatefilemanager.viewer.engine.MpvRendererMode
import za.kilowatch.ultimatefilemanager.viewer.engine.PictureSettings
import za.kilowatch.ultimatefilemanager.viewer.engine.ResumeBehavior
import za.kilowatch.ultimatefilemanager.viewer.engine.VideoEngineType

enum class BackgroundVideoMode(val value: String) {
    PIP("pip"),
    AUDIO_ONLY("audio_only");

    companion object {
        fun fromValue(value: String): BackgroundVideoMode =
            entries.firstOrNull { it.value == value } ?: AUDIO_ONLY
    }
}

enum class RepeatMode(val value: String) {
    OFF("off"),
    ALL("all"),
    ONE("one");

    companion object {
        fun fromValue(value: String): RepeatMode =
            entries.firstOrNull { it.value == value } ?: OFF
    }
}

/**
 * Manages all UFM Media Player settings in a single SharedPreferences file.
 *
 * Prefs file: "ufm_player_prefs"
 */
object PlayerPreferencesManager {

    internal const val PREFS_NAME = "ufm_player_prefs"
    private const val KEY_BACKGROUND_VIDEO_MODE = "background_video_mode"
    private const val KEY_REPEAT_MODE = "player_repeat_mode"
    private const val KEY_MINI_PLAYER_ENABLED = "mini_player_enabled"
    private const val KEY_RESUME_AFTER_INTERRUPTION = "resume_after_interruption"
    private const val KEY_SKIP_LENGTH = "skip_length_seconds"
    private const val KEY_GESTURES_ENABLED = "player_gestures_enabled"
    private const val KEY_PLAYER_BUTTON_TOASTS = "player_button_toasts_enabled"
    private const val KEY_TV_PLAYER_FOCUS_HINTS = "tv_player_focus_hints_enabled"

    // ── Background Video Mode ───────────────────────────────────────

    fun getBackgroundVideoMode(context: Context): BackgroundVideoMode {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return BackgroundVideoMode.fromValue(
            prefs.getString(KEY_BACKGROUND_VIDEO_MODE, BackgroundVideoMode.PIP.value) ?: BackgroundVideoMode.PIP.value
        )
    }

    fun setBackgroundVideoMode(context: Context, mode: BackgroundVideoMode) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_BACKGROUND_VIDEO_MODE, mode.value)
            .apply()
    }

    /** Cycle to the next mode (PIP → AUDIO_ONLY → PIP). */
    fun cycleBackgroundVideoMode(context: Context): BackgroundVideoMode {
        val current = getBackgroundVideoMode(context)
        val next = when (current) {
            BackgroundVideoMode.PIP -> BackgroundVideoMode.AUDIO_ONLY
            BackgroundVideoMode.AUDIO_ONLY -> BackgroundVideoMode.PIP
        }
        setBackgroundVideoMode(context, next)
        return next
    }

    // ── Repeat Mode ─────────────────────────────────────────────────

    fun getRepeatMode(context: Context): RepeatMode {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return RepeatMode.fromValue(
            prefs.getString(KEY_REPEAT_MODE, RepeatMode.OFF.value) ?: RepeatMode.OFF.value
        )
    }

    fun setRepeatMode(context: Context, mode: RepeatMode) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_REPEAT_MODE, mode.value)
            .apply()
    }

    /** Cycle to the next mode (OFF → ALL → ONE → OFF). */
    fun cycleRepeatMode(context: Context): RepeatMode {
        val current = getRepeatMode(context)
        val next = when (current) {
            RepeatMode.OFF -> RepeatMode.ALL
            RepeatMode.ALL -> RepeatMode.ONE
            RepeatMode.ONE -> RepeatMode.OFF
        }
        setRepeatMode(context, next)
        return next
    }

    // ── Mini-Player ─────────────────────────────────────────────────

    fun isMiniPlayerEnabled(context: Context): Boolean {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_MINI_PLAYER_ENABLED, true)
    }

    fun setMiniPlayerEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_MINI_PLAYER_ENABLED, enabled)
            .apply()
    }

    // ── Resume After Interruption ───────────────────────────────────

    fun isResumeAfterInterruption(context: Context): Boolean {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_RESUME_AFTER_INTERRUPTION, true)
    }

    fun setResumeAfterInterruption(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_RESUME_AFTER_INTERRUPTION, enabled)
            .apply()
    }

    // ── Skip Length (forward/back seek) ─────────────────────────────

    /** Sentinel value for "Disable" — hides the forward/back skip controls. */
    const val SKIP_DISABLED = -1

    /** Default skip length in seconds (matches the previous hardcoded 10s). */
    const val DEFAULT_SKIP_SECONDS = 10

    /** Selectable skip durations in seconds (excluding Disable). */
    val SKIP_OPTIONS = intArrayOf(3, 5, 10, 20, 30)

    fun getSkipLengthSeconds(context: Context): Int {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getInt(KEY_SKIP_LENGTH, DEFAULT_SKIP_SECONDS)
    }

    fun isSkipEnabled(context: Context): Boolean =
        getSkipLengthSeconds(context) != SKIP_DISABLED

    fun setSkipLengthSeconds(context: Context, seconds: Int) {
        val value = if (seconds == SKIP_DISABLED || seconds in SKIP_OPTIONS) seconds else DEFAULT_SKIP_SECONDS
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putInt(KEY_SKIP_LENGTH, value)
            .apply()
    }

    /** Current skip length in milliseconds (0 when disabled). */
    fun getSkipLengthMs(context: Context): Long {
        val seconds = getSkipLengthSeconds(context)
        return if (seconds == SKIP_DISABLED) 0L else seconds * 1000L
    }

    /** Skip-length option labels for the settings dialog: "3s", "5s", …, "Disable". */
    fun skipOptionLabels(context: Context): Array<String> = arrayOf(
        context.getString(R.string.skip_length_option_3s),
        context.getString(R.string.skip_length_option_5s),
        context.getString(R.string.skip_length_option_10s),
        context.getString(R.string.skip_length_option_20s),
        context.getString(R.string.skip_length_option_30s),
        context.getString(R.string.skip_length_option_disable)
    )

    /** Human-readable label for the current setting, e.g. "10s" or "Disable". */
    fun formatSkipLabel(context: Context): String {
        val res = when (getSkipLengthSeconds(context)) {
            3 -> R.string.skip_length_option_3s
            5 -> R.string.skip_length_option_5s
            20 -> R.string.skip_length_option_20s
            30 -> R.string.skip_length_option_30s
            SKIP_DISABLED -> R.string.skip_length_option_disable
            else -> R.string.skip_length_option_10s
        }
        return context.getString(res)
    }

    // ── Gestures ────────────────────────────────────────────────────

    fun isGesturesEnabled(context: Context): Boolean {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_GESTURES_ENABLED, true)
    }

    fun setGesturesEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_GESTURES_ENABLED, enabled)
            .apply()
    }

    // ── Player Button Toasts ────────────────────────────────────────

    fun isButtonToastsEnabled(context: Context): Boolean {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_PLAYER_BUTTON_TOASTS, false)
    }

    fun setButtonToastsEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_PLAYER_BUTTON_TOASTS, enabled)
            .apply()
    }

    // ── TV Player Control Focus Labels ──────────────────────────────

    fun isTvFocusHintsEnabled(context: Context): Boolean {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_TV_PLAYER_FOCUS_HINTS, true)
    }

    fun setTvFocusHintsEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_TV_PLAYER_FOCUS_HINTS, enabled)
            .apply()
    }

    // ── Subtitle Styling ─────────────────────────────────────────────

    const val SUBTITLE_MODE_SYSTEM = 0
    const val SUBTITLE_MODE_CUSTOM = 1

    private const val KEY_SUBTITLE_STYLE_MODE = "subtitle_style_mode"
    internal const val KEY_SUBTITLE_CUSTOM_TEXT_SIZE = "subtitle_custom_text_size"
    private const val KEY_SUBTITLE_CUSTOM_TEXT_COLOR = "subtitle_custom_text_color"
    private const val KEY_SUBTITLE_CUSTOM_BG_COLOR = "subtitle_custom_bg_color"
    private const val KEY_SUBTITLE_CUSTOM_EDGE_TYPE = "subtitle_custom_edge_type"
    private const val KEY_SUBTITLE_CUSTOM_EDGE_COLOR = "subtitle_custom_edge_color"
    private const val KEY_SUBTITLE_CUSTOM_BOTTOM_PADDING_DP = "subtitle_custom_bottom_padding_dp"
    private const val KEY_SUBTITLE_APPLY_EMBEDDED_STYLES = "subtitle_apply_embedded_styles"

    const val DEFAULT_SUBTITLE_TEXT_COLOR = 0xFFFBBF24.toInt() // High-visibility amber/yellow
    const val DEFAULT_SUBTITLE_BG_COLOR = 0x00000000 // Fully transparent
    const val DEFAULT_SUBTITLE_EDGE_COLOR = 0xFF000000.toInt() // Solid black outline
    const val DEFAULT_SUBTITLE_EDGE_TYPE = 1 // CaptionStyleCompat.EDGE_TYPE_OUTLINE
    const val DEFAULT_SUBTITLE_TEXT_SIZE_SCALE = 1.0f
    const val DEFAULT_SUBTITLE_BOTTOM_PADDING_DP_MOBILE = 16
    const val DEFAULT_SUBTITLE_BOTTOM_PADDING_DP_TV = 28
    const val DEFAULT_SUBTITLE_APPLY_EMBEDDED_STYLES = false

    fun getSubtitleStyleMode(context: Context): Int {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getInt(KEY_SUBTITLE_STYLE_MODE, SUBTITLE_MODE_CUSTOM)
    }

    fun setSubtitleStyleMode(context: Context, mode: Int) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putInt(KEY_SUBTITLE_STYLE_MODE, mode)
            .apply()
    }

    fun getSubtitleCustomTextSize(context: Context): Float {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getFloatSafely(KEY_SUBTITLE_CUSTOM_TEXT_SIZE, DEFAULT_SUBTITLE_TEXT_SIZE_SCALE, 0.5f, 2.0f)
    }

    fun setSubtitleCustomTextSize(context: Context, scale: Float) {
        val clamped = scale.coerceIn(0.5f, 2.0f)
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putFloat(KEY_SUBTITLE_CUSTOM_TEXT_SIZE, clamped)
            .apply()
    }

    fun getSubtitleCustomTextColor(context: Context): Int {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getInt(KEY_SUBTITLE_CUSTOM_TEXT_COLOR, DEFAULT_SUBTITLE_TEXT_COLOR)
    }

    fun setSubtitleCustomTextColor(context: Context, color: Int) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putInt(KEY_SUBTITLE_CUSTOM_TEXT_COLOR, color)
            .apply()
    }

    fun getSubtitleCustomBgColor(context: Context): Int {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getInt(KEY_SUBTITLE_CUSTOM_BG_COLOR, DEFAULT_SUBTITLE_BG_COLOR)
    }

    fun setSubtitleCustomBgColor(context: Context, color: Int) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putInt(KEY_SUBTITLE_CUSTOM_BG_COLOR, color)
            .apply()
    }

    fun getSubtitleCustomEdgeType(context: Context): Int {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getInt(KEY_SUBTITLE_CUSTOM_EDGE_TYPE, DEFAULT_SUBTITLE_EDGE_TYPE)
    }

    fun setSubtitleCustomEdgeType(context: Context, edgeType: Int) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putInt(KEY_SUBTITLE_CUSTOM_EDGE_TYPE, edgeType)
            .apply()
    }

    fun getSubtitleCustomEdgeColor(context: Context): Int {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getInt(KEY_SUBTITLE_CUSTOM_EDGE_COLOR, DEFAULT_SUBTITLE_EDGE_COLOR)
    }

    fun setSubtitleCustomEdgeColor(context: Context, color: Int) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putInt(KEY_SUBTITLE_CUSTOM_EDGE_COLOR, color)
            .apply()
    }

    fun getSubtitleBottomPaddingDp(context: Context, isTv: Boolean = false): Int {
        val defaultDp = if (isTv) DEFAULT_SUBTITLE_BOTTOM_PADDING_DP_TV else DEFAULT_SUBTITLE_BOTTOM_PADDING_DP_MOBILE
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getInt(KEY_SUBTITLE_CUSTOM_BOTTOM_PADDING_DP, defaultDp)
    }

    fun setSubtitleBottomPaddingDp(context: Context, dp: Int) {
        val clamped = dp.coerceIn(0, 100)
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putInt(KEY_SUBTITLE_CUSTOM_BOTTOM_PADDING_DP, clamped)
            .apply()
    }

    fun isSubtitleApplyEmbeddedStyles(context: Context): Boolean {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_SUBTITLE_APPLY_EMBEDDED_STYLES, DEFAULT_SUBTITLE_APPLY_EMBEDDED_STYLES)
    }

    fun setSubtitleApplyEmbeddedStyles(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_SUBTITLE_APPLY_EMBEDDED_STYLES, enabled)
            .apply()
    }

    /** Formats a short summary label for Settings cards. */
    fun formatSubtitleStyleSummary(context: Context): String {
        return try {
            if (getSubtitleStyleMode(context) == SUBTITLE_MODE_SYSTEM) {
                context.getString(R.string.subtitle_style_summary_system)
            } else {
                val colorName = when (getSubtitleCustomTextColor(context)) {
                    DEFAULT_SUBTITLE_TEXT_COLOR -> context.getString(R.string.subtitle_style_color_yellow)
                    0xFFFFFFFF.toInt() -> context.getString(R.string.subtitle_style_color_white)
                    0xFF00E5FF.toInt() -> context.getString(R.string.subtitle_style_color_cyan)
                    0xFF76FF03.toInt() -> context.getString(R.string.subtitle_style_color_green)
                    0xFFFF4081.toInt() -> context.getString(R.string.subtitle_style_color_magenta)
                    0xFFFF9100.toInt() -> context.getString(R.string.subtitle_style_color_orange)
                    else -> context.getString(R.string.subtitle_style_color_yellow)
                }
                context.getString(R.string.subtitle_style_summary_custom, colorName)
            }
        } catch (e: Exception) {
            if (getSubtitleStyleMode(context) == SUBTITLE_MODE_SYSTEM) "System caption style"
            else "UFM custom style"
        }
    }

    // ── Dual-Engine & mpvRx Video Player Settings ────────────────────

    const val KEY_VIDEO_ENGINE_TYPE = "video_engine_type"
    private const val KEY_DECODER_MODE = "decoder_mode"
    private const val KEY_RESUME_BEHAVIOR = "resume_behavior"
    internal const val KEY_HOLD_SPEED_MULTIPLIER = "hold_speed_multiplier"
    private const val KEY_ASPECT_MODE = "default_aspect_mode"
    private const val KEY_VOLUME_BOOST_ENABLED = "volume_boost_enabled"
    private const val KEY_VOLUME_BOOST_PERCENT = "volume_boost_percent"
    private const val KEY_EQ_ENABLED = "eq_enabled"
    private const val KEY_EQ_PRESET = "eq_preset"
    private const val KEY_EQ_BAND_LEVELS = "eq_band_levels"
    private const val KEY_PIC_BRIGHTNESS = "picture_brightness"
    private const val KEY_PIC_CONTRAST = "picture_contrast"
    private const val KEY_PIC_SATURATION = "picture_saturation"
    private const val KEY_PIC_GAMMA = "picture_gamma"
    private const val KEY_PIC_HUE = "picture_hue"
    private const val KEY_HDR_TONE_MAPPING = "hdr_tone_mapping_mode"
    private const val KEY_DEBAND_ENABLED = "deband_enabled"
    private const val KEY_SCREENSHOT_INCLUDE_SUBTITLES = "screenshot_include_subtitles"
    private const val KEY_PLAYBACK_HISTORY_ENABLED = "playback_history_enabled"
    private const val KEY_BUTTONS_PORTRAIT = "player_buttons_portrait"
    private const val KEY_BUTTONS_LANDSCAPE = "player_buttons_landscape"
    private const val KEY_BUTTONS_TV = "player_buttons_tv"
    private const val KEY_SHADERS_MANIFEST = "mpv_shaders_manifest"
    const val KEY_MPV_AUTO_DISABLED_ON_DEVICE = "mpv_auto_disabled_on_device"
    const val KEY_MPV_DEVICE_SUPPORT = "mpv_device_support_v2"
    const val KEY_MPV_SUPPORT_VERSION = "mpv_support_version"
    const val KEY_MPV_SUPPORT_SDK_INT = "mpv_support_sdk_int"
    const val KEY_MPV_SUPPORT_APP_VERSION = "mpv_support_app_version"
    const val KEY_MPV_RENDERER_MODE = "mpv_renderer_mode"
    private const val KEY_MPV_OPENGL_FALLBACK_REQUIRED = "mpv_opengl_fallback_required"
    const val KEY_MPV_INTERPOLATION_ENABLED = "mpv_interpolation_enabled"
    const val KEY_MPV_QUALITY_PROFILE = "mpv_quality_profile"
    const val KEY_AUDIO_PITCH_CORRECTION = "mpv_audio_pitch_correction"
    private const val KEY_LYRICS_ENABLED = "player_lyrics_enabled"
    private const val KEY_LYRICS_TEXT_SIZE = "player_lyrics_text_size"
    private const val KEY_LYRICS_OFFSET_MS = "player_lyrics_offset_ms"
    private const val KEY_AUTO_SKIP_ON_ERROR = "auto_skip_on_error"

    const val MPV_SUPPORT_UNSUPPORTED = -1
    const val MPV_SUPPORT_UNKNOWN = 0
    const val MPV_SUPPORT_SUPPORTED = 1
    const val CURRENT_MPV_SUPPORT_VERSION = 3

    @Volatile
    private var mpvSessionFallback: Boolean = false

    @Volatile
    var lastMpvSessionFallbackReason: String? = null
        private set

    fun isMpvSessionFallbackActive(): Boolean = mpvSessionFallback

    fun setMpvSessionFallback(active: Boolean, reason: String? = null) {
        mpvSessionFallback = active
        lastMpvSessionFallbackReason = if (active) reason else null
    }

    const val LYRICS_SIZE_SMALL = 0
    const val LYRICS_SIZE_MEDIUM = 1
    const val LYRICS_SIZE_LARGE = 2

    val HOLD_SPEED_OPTIONS = floatArrayOf(1.5f, 2.0f, 2.5f, 3.0f)

    fun getMpvDeviceSupport(context: Context): Int {
        return getMpvDeviceSupport(
            context = context,
            currentSdkInt = android.os.Build.VERSION.SDK_INT,
            currentAppVersion = za.kilowatch.ultimatefilemanager.BuildConfig.VERSION_CODE
        )
    }

    internal fun getMpvDeviceSupport(
        context: Context,
        currentSdkInt: Int,
        currentAppVersion: Int
    ): Int {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getInt(KEY_MPV_DEVICE_SUPPORT, MPV_SUPPORT_UNKNOWN)
        val version = prefs.getInt(KEY_MPV_SUPPORT_VERSION, 1)
        val storedSdk = prefs.getInt(KEY_MPV_SUPPORT_SDK_INT, 0)
        val storedAppVer = prefs.getInt(KEY_MPV_SUPPORT_APP_VERSION, 0)
        val versionOutdated = version < CURRENT_MPV_SUPPORT_VERSION
        val sdkChanged = storedSdk > 0 && currentSdkInt > 0 && storedSdk != currentSdkInt
        val appUpdated = storedAppVer > 0 && currentAppVersion > 0 && storedAppVer != currentAppVersion
        // Auto-heal devices falsely locked out in older versions or after an OS / app update
        if (raw == MPV_SUPPORT_UNSUPPORTED && (versionOutdated || sdkChanged || appUpdated)) {
            val wasAutoDisabled = prefs.getBoolean(KEY_MPV_AUTO_DISABLED_ON_DEVICE, false)
            val editor = prefs.edit()
                .putInt(KEY_MPV_DEVICE_SUPPORT, MPV_SUPPORT_UNKNOWN)
                .putBoolean(KEY_MPV_AUTO_DISABLED_ON_DEVICE, false)
                .putInt(KEY_MPV_SUPPORT_VERSION, CURRENT_MPV_SUPPORT_VERSION)
                .putInt(KEY_MPV_SUPPORT_SDK_INT, currentSdkInt)
                .putInt(KEY_MPV_SUPPORT_APP_VERSION, currentAppVersion)
            if (wasAutoDisabled) {
                // Restore default MPV Pro selection when Standard was forced by auto-disable
                editor.remove(KEY_VIDEO_ENGINE_TYPE)
            }
            editor.apply()
            return MPV_SUPPORT_UNKNOWN
        }
        return raw
    }

    fun setMpvDeviceSupport(context: Context, supportState: Int) {
        setMpvDeviceSupport(
            context = context,
            supportState = supportState,
            currentSdkInt = android.os.Build.VERSION.SDK_INT,
            currentAppVersion = za.kilowatch.ultimatefilemanager.BuildConfig.VERSION_CODE
        )
    }

    internal fun setMpvDeviceSupport(
        context: Context,
        supportState: Int,
        currentSdkInt: Int,
        currentAppVersion: Int
    ) {
        require(
            supportState == MPV_SUPPORT_UNSUPPORTED ||
                supportState == MPV_SUPPORT_UNKNOWN ||
                supportState == MPV_SUPPORT_SUPPORTED
        ) { "Invalid MPV support state: $supportState" }
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val editor = prefs.edit()
            .putInt(KEY_MPV_DEVICE_SUPPORT, supportState)
            .putInt(KEY_MPV_SUPPORT_VERSION, CURRENT_MPV_SUPPORT_VERSION)
            .putInt(KEY_MPV_SUPPORT_SDK_INT, currentSdkInt)
            .putInt(KEY_MPV_SUPPORT_APP_VERSION, currentAppVersion)
        if (supportState == MPV_SUPPORT_UNSUPPORTED) {
            editor.putBoolean(KEY_MPV_AUTO_DISABLED_ON_DEVICE, true)
            editor.putString(KEY_VIDEO_ENGINE_TYPE, VideoEngineType.STANDARD.value)
        } else if (supportState == MPV_SUPPORT_SUPPORTED || supportState == MPV_SUPPORT_UNKNOWN) {
            editor.putBoolean(KEY_MPV_AUTO_DISABLED_ON_DEVICE, false)
            mpvSessionFallback = false
            lastMpvSessionFallbackReason = null
        }
        editor.apply()
    }

    /**
     * Clears any persisted or session-only MPV lockout so the user can re-probe MPV support.
     */
    fun resetMpvDeviceSupport(context: Context) {
        mpvSessionFallback = false
        lastMpvSessionFallbackReason = null
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putInt(KEY_MPV_DEVICE_SUPPORT, MPV_SUPPORT_UNKNOWN)
            .putBoolean(KEY_MPV_AUTO_DISABLED_ON_DEVICE, false)
            .putBoolean(KEY_MPV_OPENGL_FALLBACK_REQUIRED, false)
            .putInt(KEY_MPV_SUPPORT_VERSION, CURRENT_MPV_SUPPORT_VERSION)
            .putInt(KEY_MPV_SUPPORT_SDK_INT, android.os.Build.VERSION.SDK_INT)
            .putInt(KEY_MPV_SUPPORT_APP_VERSION, za.kilowatch.ultimatefilemanager.BuildConfig.VERSION_CODE)
            .apply()
    }

    fun isMpvPermanentlyUnsupported(context: Context): Boolean {
        return getMpvDeviceSupport(context) == MPV_SUPPORT_UNSUPPORTED
    }

    fun isMpvVerifiedSupported(context: Context): Boolean {
        return getMpvDeviceSupport(context) == MPV_SUPPORT_SUPPORTED
    }

    /**
     * Returns the user's persisted engine preference, ignoring transient session-only fallback.
     * Used by reconfiguration/onboarding UI so transient fallback does not overwrite saved MPV_PRO.
     */
    fun getPersistedVideoEngineType(context: Context): VideoEngineType {
        if (isMpvPermanentlyUnsupported(context)) {
            return VideoEngineType.STANDARD
        }
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_VIDEO_ENGINE_TYPE, null)
        return if (raw == VideoEngineType.STANDARD.value) {
            VideoEngineType.STANDARD
        } else {
            VideoEngineType.MPV_PRO
        }
    }

    /**
     * Returns the effective video engine for this device:
     * - [VideoEngineType.STANDARD] when MPV has been marked unsupported or session fallback is active.
     * - [VideoEngineType.STANDARD] when the user has explicitly selected Standard.
     * - [VideoEngineType.MPV_PRO] by default (unset or legacy `auto`) or when explicitly selected,
     *   provided MPV native libraries are available on this device.
     */
    fun getEffectiveVideoEngineType(context: Context): VideoEngineType {
        if (isMpvPermanentlyUnsupported(context) || mpvSessionFallback) {
            return VideoEngineType.STANDARD
        }
        return getEffectiveVideoEngineType(context, MpvNativeBridge.isAvailable())
    }

    internal fun getEffectiveVideoEngineType(context: Context, mpvAvailable: Boolean): VideoEngineType {
        if (isMpvPermanentlyUnsupported(context) || mpvSessionFallback) {
            return VideoEngineType.STANDARD
        }
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_VIDEO_ENGINE_TYPE, null)
        return when {
            raw == VideoEngineType.STANDARD.value -> VideoEngineType.STANDARD
            mpvAvailable -> VideoEngineType.MPV_PRO
            else -> VideoEngineType.STANDARD
        }
    }

    fun getVideoEngineType(context: Context): VideoEngineType {
        return getEffectiveVideoEngineType(context)
    }

    fun setVideoEngineType(context: Context, type: VideoEngineType) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val clamped = if (isMpvPermanentlyUnsupported(context) || type != VideoEngineType.MPV_PRO) {
            VideoEngineType.STANDARD
        } else {
            VideoEngineType.MPV_PRO
        }
        prefs.edit().putString(KEY_VIDEO_ENGINE_TYPE, clamped.value).apply()
    }

    fun isMpvAutoDisabledOnDevice(context: Context): Boolean {
        return isMpvPermanentlyUnsupported(context)
    }

    fun setMpvAutoDisabledOnDevice(context: Context, disabled: Boolean) {
        if (disabled) {
            setMpvDeviceSupport(context, MPV_SUPPORT_UNSUPPORTED)
        }
    }

    fun getDecoderMode(context: Context): DecoderMode {
        val v = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_DECODER_MODE, DecoderMode.AUTO.value)
        return DecoderMode.fromValue(v)
    }

    fun setDecoderMode(context: Context, mode: DecoderMode) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putString(KEY_DECODER_MODE, mode.value).apply()
    }

    fun getMpvRendererMode(context: Context): MpvRendererMode {
        val v = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_MPV_RENDERER_MODE, MpvRendererMode.AUTO.value)
        return MpvRendererMode.fromValue(v)
    }

    fun setMpvRendererMode(context: Context, mode: MpvRendererMode) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putString(KEY_MPV_RENDERER_MODE, mode.value).apply()
    }

    fun isMpvOpenGlFallbackRequired(context: Context): Boolean {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_MPV_OPENGL_FALLBACK_REQUIRED, false)
    }

    fun setMpvOpenGlFallbackRequired(context: Context, required: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_MPV_OPENGL_FALLBACK_REQUIRED, required).apply()
    }

    fun getRendererLabelRes(mode: MpvRendererMode): Int = when (mode) {
        MpvRendererMode.AUTO -> R.string.player_renderer_auto
        MpvRendererMode.GPU_NEXT_VULKAN -> R.string.player_renderer_gpu_next_vulkan
        MpvRendererMode.GPU_NEXT_OPENGL -> R.string.player_renderer_gpu_next_opengl
        MpvRendererMode.GPU_OPENGL -> R.string.player_renderer_gpu_opengl
    }

    fun isMpvInterpolationEnabled(context: Context): Boolean {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_MPV_INTERPOLATION_ENABLED, false)
    }

    fun setMpvInterpolationEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_MPV_INTERPOLATION_ENABLED, enabled).apply()
    }

    fun getMpvQualityProfile(context: Context): MpvQualityProfile {
        val v = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_MPV_QUALITY_PROFILE, MpvQualityProfile.BALANCED.value)
        return MpvQualityProfile.fromValue(v)
    }

    fun setMpvQualityProfile(context: Context, profile: MpvQualityProfile) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putString(KEY_MPV_QUALITY_PROFILE, profile.value).apply()
    }

    fun getQualityProfileLabelRes(profile: MpvQualityProfile): Int = when (profile) {
        MpvQualityProfile.FAST -> R.string.player_quality_fast
        MpvQualityProfile.BALANCED -> R.string.player_quality_balanced
        MpvQualityProfile.HIGH -> R.string.player_quality_high
    }

    fun isAudioPitchCorrectionEnabled(context: Context): Boolean {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_AUDIO_PITCH_CORRECTION, true)
    }

    fun setAudioPitchCorrectionEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_AUDIO_PITCH_CORRECTION, enabled).apply()
    }

    fun getResumeBehavior(context: Context): ResumeBehavior {
        val v = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_RESUME_BEHAVIOR, ResumeBehavior.ALWAYS.value)
        return ResumeBehavior.fromValue(v)
    }

    fun setResumeBehavior(context: Context, behavior: ResumeBehavior) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putString(KEY_RESUME_BEHAVIOR, behavior.value).apply()
    }

    fun getHoldSpeedMultiplier(context: Context): Float {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getFloatSafely(KEY_HOLD_SPEED_MULTIPLIER, 2.0f, 1.25f, 4.0f)
    }

    fun setHoldSpeedMultiplier(context: Context, multiplier: Float) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putFloat(KEY_HOLD_SPEED_MULTIPLIER, multiplier.coerceIn(1.25f, 4.0f)).apply()
    }

    fun getDefaultAspectMode(context: Context): AspectMode {
        val v = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_ASPECT_MODE, AspectMode.FIT.value)
        return AspectMode.fromValue(v)
    }

    fun setDefaultAspectMode(context: Context, mode: AspectMode) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putString(KEY_ASPECT_MODE, mode.value).apply()
    }

    fun isVolumeBoostEnabled(context: Context): Boolean {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_VOLUME_BOOST_ENABLED, false)
    }

    fun setVolumeBoostEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_VOLUME_BOOST_ENABLED, enabled).apply()
    }

    fun getVolumeBoostPercent(context: Context): Int {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getInt(KEY_VOLUME_BOOST_PERCENT, 100).coerceIn(100, 200)
    }

    fun setVolumeBoostPercent(context: Context, percent: Int) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putInt(KEY_VOLUME_BOOST_PERCENT, percent.coerceIn(100, 200)).apply()
    }

    fun isEqEnabled(context: Context): Boolean {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_EQ_ENABLED, false)
    }

    fun setEqEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_EQ_ENABLED, enabled).apply()
    }

    fun getEqPreset(context: Context): EqPreset {
        val v = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_EQ_PRESET, EqPreset.FLAT.value)
        return EqPreset.fromValue(v)
    }

    fun setEqPreset(context: Context, preset: EqPreset) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putString(KEY_EQ_PRESET, preset.value).apply()
    }

    fun getEqBandLevels(context: Context): IntArray {
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_EQ_BAND_LEVELS, "0,0,0,0,0") ?: "0,0,0,0,0"
        val parts = raw.split(",")
        return IntArray(5) { idx ->
            parts.getOrNull(idx)?.trim()?.toIntOrNull()?.coerceIn(-12, 12) ?: 0
        }
    }

    fun setEqBandLevels(context: Context, bandsDb: IntArray) {
        val csv = (0 until 5).joinToString(",") { idx ->
            (bandsDb.getOrNull(idx) ?: 0).coerceIn(-12, 12).toString()
        }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putString(KEY_EQ_BAND_LEVELS, csv).apply()
    }

    fun getPictureSettings(context: Context): PictureSettings {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return PictureSettings(
            brightness = prefs.getInt(KEY_PIC_BRIGHTNESS, 0).coerceIn(-100, 100),
            contrast = prefs.getInt(KEY_PIC_CONTRAST, 0).coerceIn(-100, 100),
            saturation = prefs.getInt(KEY_PIC_SATURATION, 0).coerceIn(-100, 100),
            gamma = prefs.getInt(KEY_PIC_GAMMA, 0).coerceIn(-100, 100),
            hue = prefs.getInt(KEY_PIC_HUE, 0).coerceIn(-100, 100)
        )
    }

    fun setPictureSettings(context: Context, settings: PictureSettings) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putInt(KEY_PIC_BRIGHTNESS, settings.brightness.coerceIn(-100, 100))
            .putInt(KEY_PIC_CONTRAST, settings.contrast.coerceIn(-100, 100))
            .putInt(KEY_PIC_SATURATION, settings.saturation.coerceIn(-100, 100))
            .putInt(KEY_PIC_GAMMA, settings.gamma.coerceIn(-100, 100))
            .putInt(KEY_PIC_HUE, settings.hue.coerceIn(-100, 100))
            .apply()
    }

    fun getHdrToneMappingMode(context: Context): HdrToneMappingMode {
        val v = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_HDR_TONE_MAPPING, HdrToneMappingMode.AUTO.value)
        return HdrToneMappingMode.fromValue(v)
    }

    fun setHdrToneMappingMode(context: Context, mode: HdrToneMappingMode) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putString(KEY_HDR_TONE_MAPPING, mode.value).apply()
    }

    fun isDebandEnabled(context: Context): Boolean {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_DEBAND_ENABLED, false)
    }

    fun setDebandEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_DEBAND_ENABLED, enabled).apply()
    }

    fun isScreenshotIncludeSubtitles(context: Context): Boolean {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_SCREENSHOT_INCLUDE_SUBTITLES, false)
    }

    fun setScreenshotIncludeSubtitles(context: Context, include: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_SCREENSHOT_INCLUDE_SUBTITLES, include).apply()
    }

    fun isPlaybackHistoryEnabled(context: Context): Boolean {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_PLAYBACK_HISTORY_ENABLED, true)
    }

    fun setPlaybackHistoryEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_PLAYBACK_HISTORY_ENABLED, enabled).apply()
    }

    fun getButtonConfigJson(context: Context, profile: String): String? {
        val key = when (profile) {
            "landscape" -> KEY_BUTTONS_LANDSCAPE
            "tv" -> KEY_BUTTONS_TV
            else -> KEY_BUTTONS_PORTRAIT
        }
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getString(key, null)
    }

    fun setButtonConfigJson(context: Context, profile: String, json: String?) {
        val key = when (profile) {
            "landscape" -> KEY_BUTTONS_LANDSCAPE
            "tv" -> KEY_BUTTONS_TV
            else -> KEY_BUTTONS_PORTRAIT
        }
        val editor = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
        if (json == null) editor.remove(key) else editor.putString(key, json)
        editor.apply()
    }

    fun getShadersManifestJson(context: Context): String? {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_SHADERS_MANIFEST, null)
    }

    fun setShadersManifestJson(context: Context, json: String) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putString(KEY_SHADERS_MANIFEST, json).apply()
    }

    fun isLyricsEnabled(context: Context): Boolean {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_LYRICS_ENABLED, false)
    }

    fun setLyricsEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_LYRICS_ENABLED, enabled).apply()
    }

    fun getLyricsTextSize(context: Context): Int {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getInt(KEY_LYRICS_TEXT_SIZE, LYRICS_SIZE_MEDIUM)
            .coerceIn(LYRICS_SIZE_SMALL, LYRICS_SIZE_LARGE)
    }

    fun setLyricsTextSize(context: Context, size: Int) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putInt(KEY_LYRICS_TEXT_SIZE, size.coerceIn(LYRICS_SIZE_SMALL, LYRICS_SIZE_LARGE)).apply()
    }

    fun getLyricsOffsetMs(context: Context): Long {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getLong(KEY_LYRICS_OFFSET_MS, 0L)
            .coerceIn(-10_000L, 10_000L)
    }

    fun setLyricsOffsetMs(context: Context, offsetMs: Long) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putLong(KEY_LYRICS_OFFSET_MS, offsetMs.coerceIn(-10_000L, 10_000L)).apply()
    }

    /** Whether unrecoverable playlist playback errors auto-skip (default false: pause and show error dialog). */
    fun isAutoSkipOnErrorEnabled(context: Context): Boolean {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_AUTO_SKIP_ON_ERROR, false)
    }

    fun setAutoSkipOnErrorEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_AUTO_SKIP_ON_ERROR, enabled).apply()
    }
}
