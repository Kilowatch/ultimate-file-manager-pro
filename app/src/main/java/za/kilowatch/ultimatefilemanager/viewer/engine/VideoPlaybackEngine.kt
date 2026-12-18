package za.kilowatch.ultimatefilemanager.viewer.engine

import android.net.Uri
import android.view.SurfaceView
import za.kilowatch.ultimatefilemanager.network.NetworkShare

enum class VideoEngineType(val value: String) {
    AUTO("auto"),
    MPV_PRO("mpv_pro"),
    STANDARD("standard");

    companion object {
        fun fromValue(value: String?): VideoEngineType =
            entries.firstOrNull { it.value == value } ?: AUTO
    }
}

enum class DecoderMode(val value: String) {
    AUTO("auto"),
    HW("hw"),
    HW_PLUS("hw_plus"),
    SW("sw");

    companion object {
        fun fromValue(value: String?): DecoderMode =
            entries.firstOrNull { it.value == value } ?: AUTO
    }
}

enum class MpvRendererMode(val value: String) {
    AUTO("auto"),
    GPU_NEXT_VULKAN("gpu_next_vulkan"),
    GPU_NEXT_OPENGL("gpu_next_opengl"),
    GPU_OPENGL("gpu_opengl");

    companion object {
        fun fromValue(value: String?): MpvRendererMode =
            entries.firstOrNull { it.value == value } ?: AUTO
    }
}

enum class MpvQualityProfile(val value: String) {
    FAST("fast"),
    BALANCED("balanced"),
    HIGH("high");

    companion object {
        fun fromValue(value: String?): MpvQualityProfile =
            entries.firstOrNull { it.value == value } ?: BALANCED
    }
}

enum class Anime4kPreset(val value: String) {
    FAST("fast"),
    BALANCED("balanced"),
    HIGH("high")
}

enum class ResumeBehavior(val value: String) {
    ALWAYS("always"),
    ASK("ask"),
    NEVER("never");

    companion object {
        fun fromValue(value: String?): ResumeBehavior =
            entries.firstOrNull { it.value == value } ?: ALWAYS
    }
}

enum class AspectMode(val value: String) {
    FIT("fit"),
    FILL("fill"),
    STRETCH("stretch"),
    ORIGINAL("original"),
    RATIO_16_9("16_9"),
    RATIO_4_3("4_3"),
    RATIO_21_9("21_9");

    fun next(): AspectMode {
        val list = entries
        return list[(ordinal + 1) % list.size]
    }

    companion object {
        fun fromValue(value: String?): AspectMode =
            entries.firstOrNull { it.value == value } ?: FIT
    }
}

enum class HdrToneMappingMode(val value: String, val mpvValue: String) {
    AUTO("auto", "auto"),
    CLIP("clip", "clip"),
    REINHARD("reinhard", "reinhard"),
    HABLE("hable", "hable"),
    BT_2390("bt2390", "bt.2390");

    companion object {
        fun fromValue(value: String?): HdrToneMappingMode =
            entries.firstOrNull { it.value == value } ?: AUTO
    }
}

enum class EqPreset(val value: String, private val defaultBandsDb: IntArray) {
    FLAT("flat", intArrayOf(0, 0, 0, 0, 0)),
    BASS_BOOST("bass_boost", intArrayOf(6, 4, 0, 0, 1)),
    VOCAL("vocal", intArrayOf(-2, 1, 5, 4, 1)),
    CINEMA("cinema", intArrayOf(4, 2, 0, 3, 4)),
    NIGHT("night", intArrayOf(-4, 0, 4, 2, -2)),
    CUSTOM("custom", intArrayOf(0, 0, 0, 0, 0));

    fun bandsDbCopy(): IntArray = defaultBandsDb.copyOf()

    companion object {
        fun fromValue(value: String?): EqPreset =
            entries.firstOrNull { it.value == value } ?: FLAT
    }
}

data class ChapterInfo(
    val index: Int,
    val title: String,
    val startTimeMs: Long
)

data class PlayerTrackInfo(
    val id: Int,
    val label: String,
    val language: String? = null,
    val codec: String? = null,
    val isSelected: Boolean = false,
    val isExternal: Boolean = false
)

data class PictureSettings(
    val brightness: Int = 0,   // -100..100
    val contrast: Int = 0,     // -100..100
    val saturation: Int = 0,   // -100..100
    val gamma: Int = 0,        // -100..100
    val hue: Int = 0           // -100..100
) {
    fun isDefault(): Boolean =
        brightness == 0 && contrast == 0 && saturation == 0 && gamma == 0 && hue == 0
}

data class MediaSourceRequest(
    val title: String,
    val localPathOrUri: String,
    val networkShare: NetworkShare? = null,
    val remotePath: String? = null,
    val fileSize: Long = -1L,
    val startPositionMs: Long = 0L
)

/**
 * Pure-Kotlin helper math for audio/subtitle delay sync and A-B loop boundaries
 * (plain-JUnit safe, zero android.util.Log).
 */
object PlaybackControlMath {
    const val MIN_DELAY_MS = -10_000L
    const val MAX_DELAY_MS = 10_000L
    const val DELAY_STEP_FINE_MS = 50L
    const val DELAY_STEP_COARSE_MS = 500L

    fun clampDelayMs(delayMs: Long): Long = delayMs.coerceIn(MIN_DELAY_MS, MAX_DELAY_MS)

    fun stepDelayMs(currentMs: Long, deltaMs: Long): Long = clampDelayMs(currentMs + deltaMs)

    /**
     * Normalizes an A-B loop pair so start <= end. Returns null if either is negative or equal.
     */
    fun normalizeAbLoop(pointAMs: Long, pointBMs: Long): Pair<Long, Long>? {
        if (pointAMs < 0L || pointBMs < 0L || pointAMs == pointBMs) return null
        return if (pointAMs < pointBMs) pointAMs to pointBMs else pointBMs to pointAMs
    }

    fun clampZoom(zoom: Float): Float = zoom.coerceIn(1.0f, 4.0f)

    fun clampSpeed(speed: Float): Float = speed.coerceIn(0.25f, 4.0f)

    fun clampVolumeBoostPercent(percent: Int): Int = percent.coerceIn(100, 200)

    const val HOLD_SPEED_STEP = 0.25f
    const val HOLD_SPEED_MAX = 4.0f

    fun buildHoldSpeedSteps(
        baseSpeed: Float,
        maxSpeed: Float = HOLD_SPEED_MAX,
        step: Float = HOLD_SPEED_STEP
    ): List<Float> {
        val safeStep = if (step.isFinite() && step >= 0.01f) step else HOLD_SPEED_STEP
        val rawMax = if (maxSpeed.isFinite()) maxSpeed else HOLD_SPEED_MAX
        val clampedMax = kotlin.math.round(rawMax.coerceAtLeast(1.0f) * 100f) / 100f
        val rawBase = if (baseSpeed.isFinite()) baseSpeed else 1.0f
        val clampedBase = kotlin.math.round(rawBase.coerceIn(1.0f, clampedMax) * 100f) / 100f
        if (clampedBase >= clampedMax) return listOf(clampedMax)

        val steps = mutableListOf<Float>()
        var current = clampedBase
        while (current < clampedMax - 0.001f) {
            steps.add(current)
            current = kotlin.math.round((current + safeStep) * 100f) / 100f
        }
        steps.add(clampedMax)
        return steps
    }

    fun computeHoldSpeedForDrag(
        baseSpeed: Float,
        deltaX: Float,
        stepDistancePx: Float,
        availableRightPx: Float,
        maxSpeed: Float = HOLD_SPEED_MAX,
        step: Float = HOLD_SPEED_STEP
    ): Float {
        val safeStep = if (step.isFinite() && step >= 0.01f) step else HOLD_SPEED_STEP
        val rawMax = if (maxSpeed.isFinite()) maxSpeed else HOLD_SPEED_MAX
        val clampedMax = kotlin.math.round(rawMax.coerceAtLeast(1.0f) * 100f) / 100f
        val rawBase = if (baseSpeed.isFinite()) baseSpeed else 1.0f
        val clampedBase = kotlin.math.round(rawBase.coerceIn(1.0f, clampedMax) * 100f) / 100f
        if (clampedBase >= clampedMax) return clampedMax
        if (deltaX <= 0f || stepDistancePx <= 0f || !deltaX.isFinite() || !stepDistancePx.isFinite()) {
            return clampedBase
        }

        val numTransitions = kotlin.math.ceil(((clampedMax - clampedBase - 0.001f) / safeStep).toDouble())
            .toInt()
            .coerceAtLeast(1)
        val nominalTotalPx = numTransitions * stepDistancePx
        val effectiveStepPx = if (availableRightPx.isFinite() && availableRightPx > 0f && availableRightPx < nominalTotalPx) {
            (availableRightPx / numTransitions).coerceAtLeast(1f)
        } else {
            stepDistancePx
        }
        val stepIndex = (deltaX / effectiveStepPx).toInt().coerceIn(0, numTransitions)
        return if (stepIndex == numTransitions) {
            clampedMax
        } else {
            kotlin.math.round((clampedBase + stepIndex * safeStep) * 100f) / 100f
        }
    }

    fun formatHoldSpeed(multiplier: Float): String {
        val hundredths = kotlin.math.round(multiplier * 100f).toInt()
        return when {
            hundredths % 100 == 0 -> "${hundredths / 100}x"
            hundredths % 10 == 0 -> String.format(java.util.Locale.US, "%.1fx", hundredths / 100f)
            else -> String.format(java.util.Locale.US, "%.2fx", hundredths / 100f)
        }
    }
}

interface VideoPlaybackEngine {

    interface Callback {
        fun onReady(durationMs: Long) {}
        fun onPositionChanged(positionMs: Long, durationMs: Long) {}
        fun onPlayingChanged(isPlaying: Boolean) {}
        fun onBufferingChanged(isBuffering: Boolean) {}
        fun onVideoSizeChanged(width: Int, height: Int) {}
        fun onTracksUpdated(audioTracks: List<PlayerTrackInfo>, subTracks: List<PlayerTrackInfo>) {}
        fun onChaptersUpdated(chapters: List<ChapterInfo>) {}
        fun onPlaybackEnded() {}
        fun onError(message: String) {}
        fun onSoftwareDecodeFallback(reason: String) {}
        fun onEngineFallbackRequired(reason: String) {}
        fun onShaderError(shaderMessage: String) {}
    }

    val engineType: VideoEngineType
    val supportsDualSubtitles: Boolean
    val supportsHdrToneMapping: Boolean
    val supportsDebanding: Boolean
    val supportsShaders: Boolean
    val supportsPictureAdjustments: Boolean
    val supportsAudioDelay: Boolean

    fun initialize(callback: Callback): Boolean
    fun attachSurface(surfaceView: SurfaceView)
    fun detachSurface()
    fun loadMedia(request: MediaSourceRequest)

    fun play()
    fun pause()
    fun togglePlayPause()
    fun isPlaying(): Boolean
    fun seekTo(positionMs: Long)
    fun getCurrentPositionMs(): Long
    fun getDurationMs(): Long
    fun setPlaybackSpeed(speed: Float)
    fun getPlaybackSpeed(): Float

    fun setDecoderMode(mode: DecoderMode)
    fun selectAudioTrack(trackId: Int)
    fun selectSubtitleTrack(trackId: Int?)
    fun selectSecondarySubtitleTrack(trackId: Int?)
    fun addExternalSubtitle(pathOrUri: String, isUri: Boolean = false)
    fun addExternalAudio(pathOrUri: String, isUri: Boolean = false)

    fun setAudioDelayMs(delayMs: Long)
    fun setSubtitleDelayMs(delayMs: Long)
    fun getAudioDelayMs(): Long
    fun getSubtitleDelayMs(): Long

    fun getChapters(): List<ChapterInfo>
    fun jumpToChapter(index: Int)

    fun setAspectMode(mode: AspectMode)
    fun setZoomAndPan(zoom: Float, panX: Float, panY: Float)
    fun stepFrameForward()
    fun stepFrameBackward()

    fun setAbLoop(pointAMs: Long?, pointBMs: Long?)
    fun captureScreenshot(includeSubtitles: Boolean, onResult: (Uri?) -> Unit)

    fun applyPictureSettings(settings: PictureSettings)
    fun setHdrToneMapping(mode: HdrToneMappingMode)
    fun setDebandEnabled(enabled: Boolean)
    fun setInterpolationEnabled(enabled: Boolean) {}
    fun setQualityProfile(profile: MpvQualityProfile) {}
    fun setAudioPitchCorrectionEnabled(enabled: Boolean) {}
    fun applyShaders(shaderPaths: List<String>)

    fun setVolumeBoostPercent(percent: Int)
    fun applyEqualizer(enabled: Boolean, bandsDb: IntArray)

    fun release()
}
