package za.kilowatch.ultimatefilemanager.viewer.engine

import java.util.Locale

/**
 * Pure-Kotlin classifier for unrecoverable libmpv video decoder failures.
 *
 * Intentionally free of Android framework / `android.util.Log` imports so it can be unit-tested
 * directly under plain JUnit without Robolectric or `isReturnDefaultValues`.
 */
object MpvCodecFailureDetector {

    private val VIDEO_DECODER_PREFIXES = setOf(
        "vd",
        "lavc",
        "ffmpeg/video",
        "ffmpeg",
        "cplayer"
    )

    /**
     * Returns `true` iff a libmpv log line represents a definitive, unrecoverable missing video
     * decoder (where no software decoder is compiled in and MPV's own SW fallback cannot recover).
     *
     * Explicitly ignores:
     * - Non-error/fatal log levels (`warn`, `info`, `v`, `debug`, etc.)
     * - Non-video prefixes (`ad`, `ao`, `sub`, `sd`, `ffmpeg/audio`, `vo`, etc.)
     * - Recoverable MediaCodec HW-only failures (where MPV should fall back to SW decoding)
     */
    fun isUnrecoverableVideoDecoderError(prefix: String, level: String, text: String): Boolean {
        val normalizedLevel = level.trim().lowercase(Locale.ROOT)
        if (normalizedLevel != "error" && normalizedLevel != "fatal") {
            return false
        }

        val normalizedPrefix = prefix.trim().lowercase(Locale.ROOT)
        if (normalizedPrefix !in VIDEO_DECODER_PREFIXES) {
            return false
        }

        val lower = text.trim().lowercase(Locale.ROOT)
        if (lower.isEmpty()) {
            return false
        }

        // Recoverable HW-only MediaCodec failures should let MPV's own SW fallback proceed.
        if (lower.contains("mediacodec")) {
            return false
        }

        return (lower.contains("doesn't support hardware accelerated") && lower.contains("decoding")) ||
            lower.contains("failed to initialize a decoder for codec") ||
            lower.contains("no decoder for codec") ||
            lower.contains("could not find decoder for") ||
            lower.contains("unsupported codec")
    }

    /**
     * Returns `true` iff a loaded file has at least one real (non-album-art, non-image) video
     * track, video output is enabled (`vid != "no"`), yet MPV failed to initialize any video
     * decoder (`video-codec` is null or blank).
     */
    fun isLoadedVideoTrackMissingDecoder(
        hasRealVideoTrack: Boolean,
        videoCodec: String?,
        videoTrackEnabled: Boolean = true
    ): Boolean {
        return hasRealVideoTrack && videoTrackEnabled && videoCodec.isNullOrBlank()
    }
}
