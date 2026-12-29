package za.kilowatch.ultimatefilemanager.viewer.engine

import android.view.Surface
import org.json.JSONArray
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Kotlin JNI bridge to `libmpv_jni.so` (`app/src/main/cpp/mpv_jni.cpp`).
 *
 * Gracefully detects missing native binaries (e.g. x86/x86_64 emulators or builds
 * without libmpv.so) via [isAvailable] so the player automatically falls back to
 * [StandardVideoEngine].
 */
object MpvNativeBridge {

    // MPV format constants matching <mpv/client.h>
    const val MPV_FORMAT_STRING = 1
    const val MPV_FORMAT_FLAG = 3
    const val MPV_FORMAT_INT64 = 4
    const val MPV_FORMAT_DOUBLE = 5

    // MPV event IDs matching <mpv/client.h>
    const val MPV_EVENT_END_FILE = 7
    const val MPV_EVENT_FILE_LOADED = 8
    const val MPV_EVENT_VIDEO_RECONFIG = 18
    const val MPV_EVENT_SEEK = 20
    const val MPV_EVENT_PLAYBACK_RESTART = 21
    const val MPV_EVENT_PROPERTY_CHANGE = 22

    enum class ProbeStatus {
        SUPPORTED,
        TRANSIENT_FAILURE,
        UNSUPPORTED_LINK_ERROR
    }

    data class ProbeResult(
        val status: ProbeStatus,
        val reason: String? = null
    )

    // MPV end-file reasons matching mpv_end_file_reason in <mpv/client.h>
    const val MPV_END_FILE_REASON_EOF = 0
    const val MPV_END_FILE_REASON_STOP = 2
    const val MPV_END_FILE_REASON_QUIT = 3
    const val MPV_END_FILE_REASON_ERROR = 4
    const val MPV_END_FILE_REASON_REDIRECT = 5

    interface EventListener {
        fun onEvent(eventId: Int) {}
        fun onEndFile(reason: Int, error: Int) {}
        fun onPropertyString(name: String, value: String?) {}
        fun onLog(prefix: String, level: String, text: String) {}
    }

    private val listeners = CopyOnWriteArrayList<EventListener>()

    @Volatile
    private var loaded: Boolean = false

    @Volatile
    private var loadAttempted: Boolean = false

    @Volatile
    var lastLoadError: String? = null
        private set

    @Volatile
    var lastLoadFailureWasLinkError: Boolean = false
        private set

    @Volatile
    var lastProbeError: String? = null
        private set

    private fun ensureLoaded(): Boolean {
        if (loaded) return true
        if (loadAttempted && lastLoadFailureWasLinkError) return false
        synchronized(this) {
            if (loaded) return true
            if (loadAttempted && lastLoadFailureWasLinkError) return false
            loaded = try {
                // Load shared FFmpeg 8.1.2 + libass + libmpv in dependency order
                val libs = arrayOf(
                    "avutil",
                    "swresample",
                    "swscale",
                    "avcodec",
                    "avformat",
                    "avfilter",
                    "ass",
                    "mpv",
                    "mpv_jni"
                )
                for (lib in libs) {
                    System.loadLibrary(lib)
                }
                lastLoadError = null
                lastLoadFailureWasLinkError = false
                loadAttempted = true
                true
            } catch (e: UnsatisfiedLinkError) {
                lastLoadError = e.message ?: e.toString()
                lastLoadFailureWasLinkError = true
                loadAttempted = true
                runCatching { android.util.Log.e("MpvNativeBridge", "MPV native link error: $lastLoadError", e) }
                false
            } catch (e: Throwable) {
                lastLoadError = e.message ?: e.toString()
                lastLoadFailureWasLinkError = false
                // Do not permanently latch loadAttempted on non-link errors so retry is possible
                loadAttempted = false
                runCatching { android.util.Log.e("MpvNativeBridge", "MPV transient load error: $lastLoadError", e) }
                false
            }
            return loaded
        }
    }

    /**
     * Clears cached load failure state so an explicit user "Re-test MPV" action can retry loading.
     */
    fun resetTransientLoadFailure() {
        synchronized(this) {
            if (!loaded) {
                loadAttempted = false
                lastLoadFailureWasLinkError = false
                lastLoadError = null
                lastProbeError = null
            }
        }
    }

    fun isAvailable(): Boolean = ensureLoaded()

    /**
     * Lightweight one-time native capability probe (zero streams opened).
     * Verifies both library loading and isolated `mpv_create` + `mpv_initialize` (`vo=null`, `ao=null`).
     */
    fun probeDeviceSupport(): Boolean {
        return probeDeviceSupportDetailed().status == ProbeStatus.SUPPORTED
    }

    fun probeDeviceSupportDetailed(): ProbeResult {
        if (!ensureLoaded()) {
            val status = if (lastLoadFailureWasLinkError) {
                ProbeStatus.UNSUPPORTED_LINK_ERROR
            } else {
                ProbeStatus.TRANSIENT_FAILURE
            }
            val reason = lastLoadError ?: "Failed to load native libraries"
            lastProbeError = reason
            return ProbeResult(status, reason)
        }
        return try {
            val rc = nativeProbeInit()
            if (rc >= 0) {
                lastProbeError = null
                ProbeResult(ProbeStatus.SUPPORTED, null)
            } else {
                val reason = if (rc == -999) "mpv_create() returned null" else "mpv_initialize rc=$rc"
                lastProbeError = reason
                runCatching { android.util.Log.w("MpvNativeBridge", "MPV probe returned transient failure: $reason") }
                ProbeResult(ProbeStatus.TRANSIENT_FAILURE, reason)
            }
        } catch (e: UnsatisfiedLinkError) {
            synchronized(this) {
                loaded = false
                loadAttempted = true
                lastLoadError = e.message ?: e.toString()
                lastLoadFailureWasLinkError = true
                lastProbeError = lastLoadError
            }
            runCatching { android.util.Log.e("MpvNativeBridge", "MPV probe link error: $lastLoadError", e) }
            ProbeResult(ProbeStatus.UNSUPPORTED_LINK_ERROR, lastLoadError)
        } catch (e: Throwable) {
            val reason = e.message ?: e.toString()
            lastProbeError = reason
            runCatching { android.util.Log.e("MpvNativeBridge", "MPV probe error: $reason", e) }
            ProbeResult(ProbeStatus.TRANSIENT_FAILURE, reason)
        }
    }

    /**
     * Produces a concise, user-safe diagnostic label for Toasts (keeping raw dlopen/APK paths in Logcat).
     */
    fun sanitizeReasonForUi(reason: String?): String {
        if (reason.isNullOrBlank()) return "init error"
        if (reason.startsWith("mpv_initialize rc=") || reason.startsWith("mpv_create()")) {
            return reason
        }
        val lower = reason.lowercase(java.util.Locale.ROOT)
        return when {
            lower.contains("dlopen") || lower.contains(".so") || lower.contains("/data/") || lower.contains("not found") ->
                "native library error"
            reason.length > 48 -> reason.take(48).trimEnd() + "…"
            else -> reason
        }
    }

    fun addListener(listener: EventListener) {
        listeners.addIfAbsent(listener)
    }

    fun removeListener(listener: EventListener) {
        listeners.remove(listener)
    }

    fun clearListeners() {
        listeners.clear()
    }

    // ── Safe Kotlin wrappers ────────────────────────────────────────────

    fun create(): Boolean = ensureLoaded() && nativeCreate()
    fun init(): Int = if (ensureLoaded()) nativeInit() else -1
    fun attachSurface(surface: Surface) { if (ensureLoaded()) nativeAttachSurface(surface) }
    fun detachSurface() { if (ensureLoaded()) nativeDetachSurface() }
    fun command(vararg args: String): Int = if (ensureLoaded()) nativeCommand(arrayOf(*args)) else -1
    fun setOptionString(name: String, value: String): Int = if (ensureLoaded()) nativeSetOptionString(name, value) else -1
    fun setPropertyString(name: String, value: String): Int = if (ensureLoaded()) nativeSetPropertyString(name, value) else -1
    fun getPropertyString(name: String): String? = if (ensureLoaded()) nativeGetPropertyString(name) else null
    fun observeProperty(name: String, format: Int): Int = if (ensureLoaded()) nativeObserveProperty(name, format) else -1
    fun destroy() { if (ensureLoaded()) nativeDestroy() }

    // ── Native JNI methods ──────────────────────────────────────────────

    private external fun nativeProbeInit(): Int
    private external fun nativeCreate(): Boolean
    private external fun nativeInit(): Int
    private external fun nativeAttachSurface(surface: Surface)
    private external fun nativeDetachSurface()
    private external fun nativeCommand(args: Array<String>): Int
    private external fun nativeSetOptionString(name: String, value: String): Int
    private external fun nativeSetPropertyString(name: String, value: String): Int
    private external fun nativeGetPropertyString(name: String): String?
    private external fun nativeObserveProperty(name: String, format: Int): Int
    private external fun nativeDestroy()

    // ── JNI callbacks invoked from mpv_jni.cpp (kept in proguard-rules.pro) ──

    @JvmStatic
    fun onMpvEvent(eventId: Int) {
        for (l in listeners) {
            runCatching { l.onEvent(eventId) }
        }
    }

    @JvmStatic
    fun onMpvEndFile(reason: Int, error: Int) {
        for (l in listeners) {
            runCatching { l.onEndFile(reason, error) }
        }
    }

    @JvmStatic
    fun onMpvPropertyString(name: String, value: String?) {
        for (l in listeners) {
            runCatching { l.onPropertyString(name, value) }
        }
    }

    @JvmStatic
    fun onMpvLog(prefix: String, level: String, text: String) {
        for (l in listeners) {
            runCatching { l.onLog(prefix, level, text) }
        }
    }

    // ── Pure-Kotlin JSON Parsers (plain-JUnit safe, no android.util.Log) ──

    /**
     * Returns true iff `track-list` JSON contains at least one non-album-art, non-image video track.
     * Used by the no-video watchdog so audio-only files and MP3s with cover art are never flagged.
     * Uses Gson so it works identically on Android runtime and plain-JUnit tests.
     */
    fun hasRealVideoTrack(trackListJson: String?): Boolean {
        if (trackListJson.isNullOrBlank()) return false
        return try {
            val element = com.google.gson.JsonParser.parseString(trackListJson)
            if (!element.isJsonArray) return false
            for (item in element.asJsonArray) {
                if (!item.isJsonObject) continue
                val obj = item.asJsonObject
                val type = obj.get("type")?.takeIf { it.isJsonPrimitive }?.asString ?: ""
                if (type != "video") continue
                val albumArt = obj.get("albumart")?.takeIf { it.isJsonPrimitive }?.asBoolean ?: false
                if (albumArt) continue
                val isImage = obj.get("image")?.takeIf { it.isJsonPrimitive }?.asBoolean ?: false
                if (isImage) continue
                return true
            }
            false
        } catch (_: Exception) {
            false
        }
    }

    fun parseChapterListJson(json: String?): List<ChapterInfo> {
        if (json.isNullOrBlank()) return emptyList()
        return try {
            val arr = JSONArray(json)
            val result = ArrayList<ChapterInfo>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val title = obj.optString("title", "").ifBlank { "Chapter ${i + 1}" }
                val timeSec = obj.optDouble("time", 0.0)
                val startMs = (timeSec * 1000.0).toLong().coerceAtLeast(0L)
                result.add(ChapterInfo(index = i, title = title, startTimeMs = startMs))
            }
            result
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun parseTrackListJson(json: String?): Pair<List<PlayerTrackInfo>, List<PlayerTrackInfo>> {
        if (json.isNullOrBlank()) return emptyList<PlayerTrackInfo>() to emptyList()
        val audioTracks = ArrayList<PlayerTrackInfo>()
        val subTracks = ArrayList<PlayerTrackInfo>()
        return try {
            val arr = JSONArray(json)
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val type = obj.optString("type", "")
                val id = obj.optInt("id", -1)
                if (id < 0) continue
                val title = obj.optString("title", "")
                val lang = obj.optString("lang", "")
                val codec = obj.optString("codec", "")
                val selected = obj.optBoolean("selected", false)
                val external = obj.optBoolean("external", false)
                val label = buildString {
                    if (title.isNotBlank()) append(title)
                    if (lang.isNotBlank()) {
                        if (isNotEmpty()) append(" • ")
                        append(lang.uppercase())
                    }
                    if (codec.isNotBlank()) {
                        if (isNotEmpty()) append(" (")
                        append(codec.uppercase())
                        if (contains("(")) append(")")
                    }
                    if (isEmpty()) append("Track $id")
                }
                val info = PlayerTrackInfo(
                    id = id,
                    label = label,
                    language = lang.ifBlank { null },
                    codec = codec.ifBlank { null },
                    isSelected = selected,
                    isExternal = external
                )
                when (type) {
                    "audio" -> audioTracks.add(info)
                    "sub" -> subTracks.add(info)
                }
            }
            audioTracks to subTracks
        } catch (_: Exception) {
            emptyList<PlayerTrackInfo>() to emptyList()
        }
    }
}
