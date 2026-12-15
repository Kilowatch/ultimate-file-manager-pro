package za.kilowatch.ultimatefilemanager.viewer.engine

import java.util.Locale

/**
 * High-level playback failure categories surfaced to the user in plain language.
 */
enum class ErrorCategory {
    SOURCE_NETWORK,
    UNSUPPORTED_CODEC,
    CONTAINER_FORMAT,
    UNKNOWN
}

/**
 * Structured playback error information for error UI and diagnostic display.
 */
data class PlaybackErrorInfo(
    val category: ErrorCategory,
    val technicalDetail: String,
    val canRetrySoftware: Boolean = false
)

/**
 * Per-track fallback state preventing race conditions and infinite engine-switch loops.
 */
class TrackFallbackState(
    var mpvAttempted: Boolean = false,
    var mpvSwAttempted: Boolean = false,
    var standardFallbackAttempted: Boolean = false,
    var backgroundUpgradeInProgress: Boolean = false
) {
    fun reset() {
        mpvAttempted = false
        mpvSwAttempted = false
        standardFallbackAttempted = false
        backgroundUpgradeInProgress = false
    }
}

/**
 * Pure-Kotlin classifier for Media3 and MPV playback failures.
 * Deliberately avoids Android framework/Log dependencies so it runs in plain JUnit tests.
 */
object PlaybackErrorClassifier {

    private const val MEDIA3_IO_RANGE_START = 2000
    private const val MEDIA3_IO_RANGE_END = 2999
    private const val MEDIA3_PARSING_RANGE_START = 3000
    private const val MEDIA3_PARSING_RANGE_END = 3999
    private const val MEDIA3_DECODER_RANGE_START = 4000
    private const val MEDIA3_DECODER_RANGE_END = 4999

    fun classify(
        errorCode: Int,
        message: String?,
        canRetrySoftware: Boolean = false
    ): PlaybackErrorInfo {
        val raw = message?.trim().orEmpty()
        val lower = raw.lowercase(Locale.ROOT)

        // Check explicit Media3 errorCode ranges first so filenames containing codec tags
        // (e.g., "Movie.HEVC.AC3.mkv") do not override genuine IO/network or parsing errors.
        val category = when {
            errorCode in MEDIA3_IO_RANGE_START..MEDIA3_IO_RANGE_END ->
                ErrorCategory.SOURCE_NETWORK

            errorCode in MEDIA3_PARSING_RANGE_START..MEDIA3_PARSING_RANGE_END ->
                ErrorCategory.CONTAINER_FORMAT

            errorCode in MEDIA3_DECODER_RANGE_START..MEDIA3_DECODER_RANGE_END ->
                ErrorCategory.UNSUPPORTED_CODEC

            isSourceMessage(lower) ->
                ErrorCategory.SOURCE_NETWORK

            isContainerMessage(lower) ->
                ErrorCategory.CONTAINER_FORMAT

            isCodecMessage(lower) ->
                ErrorCategory.UNSUPPORTED_CODEC

            else -> ErrorCategory.UNKNOWN
        }

        val detail = if (raw.isNotEmpty()) raw else "Code $errorCode"
        return PlaybackErrorInfo(
            category = category,
            technicalDetail = detail,
            canRetrySoftware = canRetrySoftware
        )
    }

    private fun isCodecMessage(lower: String): Boolean {
        return lower.contains("decoder") ||
            lower.contains("codec") ||
            lower.contains("mediacodec") ||
            lower.contains("eac3") ||
            lower.contains("ac3") ||
            lower.contains("dts") ||
            lower.contains("truehd") ||
            lower.contains("hevc") ||
            lower.contains("av1") ||
            lower.contains("hwdec") ||
            lower.contains("no video/audio")
    }

    private fun isContainerMessage(lower: String): Boolean {
        return lower.contains("unrecognizedinputformat") ||
            lower.contains("none of the available extractors") ||
            lower.contains("matroska") ||
            lower.contains("ebml") ||
            lower.contains("malformed") ||
            lower.contains("container") ||
            lower.contains("demux")
    }

    private fun isSourceMessage(lower: String): Boolean {
        return lower.contains("source error") ||
            lower.contains("ioexception") ||
            lower.contains("timeout") ||
            lower.contains("timed out") ||
            lower.contains("connection") ||
            lower.contains("reset") ||
            lower.contains("eof") ||
            lower.contains("smb") ||
            lower.contains("http") ||
            lower.contains("unable to open") ||
            lower.contains("permission") ||
            lower.contains("network")
    }
}
