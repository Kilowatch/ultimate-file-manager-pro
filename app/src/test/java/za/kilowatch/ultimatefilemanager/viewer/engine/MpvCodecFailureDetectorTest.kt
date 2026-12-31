package za.kilowatch.ultimatefilemanager.viewer.engine

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MpvCodecFailureDetectorTest {

    // ── Positive cases: unrecoverable video decoder errors ──

    @Test
    fun `detects SM-A346E hwaccel-only AV1 stub error`() {
        assertTrue(
            MpvCodecFailureDetector.isUnrecoverableVideoDecoderError(
                prefix = "ffmpeg/video",
                level = "error",
                text = "av1: Your platform doesn't support hardware accelerated AV1 decoding."
            )
        )
    }

    @Test
    fun `detects vd failed to initialize decoder for codec`() {
        assertTrue(
            MpvCodecFailureDetector.isUnrecoverableVideoDecoderError(
                prefix = "vd",
                level = "error",
                text = "Failed to initialize a decoder for codec 'vvc'."
            )
        )
    }

    @Test
    fun `detects no decoder for codec on fatal level`() {
        assertTrue(
            MpvCodecFailureDetector.isUnrecoverableVideoDecoderError(
                prefix = "vd",
                level = "fatal",
                text = "No decoder for codec 'vvc'."
            )
        )
    }

    @Test
    fun `detects could not find decoder for on lavc prefix`() {
        assertTrue(
            MpvCodecFailureDetector.isUnrecoverableVideoDecoderError(
                prefix = "lavc",
                level = "error",
                text = "Could not find decoder for codec 'av2'"
            )
        )
    }

    @Test
    fun `detects unsupported codec on cplayer and ffmpeg prefixes case-insensitively`() {
        assertTrue(
            MpvCodecFailureDetector.isUnrecoverableVideoDecoderError(
                prefix = "CPLAYER",
                level = "ERROR",
                text = "Unsupported codec in video stream"
            )
        )
        assertTrue(
            MpvCodecFailureDetector.isUnrecoverableVideoDecoderError(
                prefix = "ffmpeg",
                level = "FATAL",
                text = "Unsupported codec id 999"
            )
        )
    }

    @Test
    fun `detects loaded real video track with missing video codec`() {
        assertTrue(MpvCodecFailureDetector.isLoadedVideoTrackMissingDecoder(true, null))
        assertTrue(MpvCodecFailureDetector.isLoadedVideoTrackMissingDecoder(true, ""))
        assertTrue(MpvCodecFailureDetector.isLoadedVideoTrackMissingDecoder(true, "   "))
    }

    // ── Negative cases: recoverable HW failures, non-video prefixes, non-error levels ──

    @Test
    fun `ignores recoverable av1 mediacodec failure`() {
        assertFalse(
            MpvCodecFailureDetector.isUnrecoverableVideoDecoderError(
                prefix = "ffmpeg/video",
                level = "error",
                text = "av1_mediacodec: MediaCodec 0x0 failed to start"
            )
        )
    }

    @Test
    fun `ignores recoverable vp9 mediacodec profile failure`() {
        assertFalse(
            MpvCodecFailureDetector.isUnrecoverableVideoDecoderError(
                prefix = "ffmpeg/video",
                level = "error",
                text = "vp9_mediacodec: Unsupported or unknown profile"
            )
        )
        assertFalse(
            MpvCodecFailureDetector.isUnrecoverableVideoDecoderError(
                prefix = "vd",
                level = "error",
                text = "hevc_mediacodec: unsupported codec configuration"
            )
        )
    }

    @Test
    fun `ignores warn and info log levels`() {
        assertFalse(
            MpvCodecFailureDetector.isUnrecoverableVideoDecoderError(
                prefix = "ffmpeg/video",
                level = "warn",
                text = "av1: Your platform doesn't support hardware accelerated AV1 decoding."
            )
        )
        assertFalse(
            MpvCodecFailureDetector.isUnrecoverableVideoDecoderError(
                prefix = "vd",
                level = "info",
                text = "Failed to initialize a decoder for codec 'vvc'."
            )
        )
    }

    @Test
    fun `ignores non-video prefixes`() {
        val nonVideoPrefixes = listOf("ad", "ao", "sub", "sd", "ffmpeg/audio", "vo")
        for (prefix in nonVideoPrefixes) {
            assertFalse(
                "Expected prefix '$prefix' to be ignored",
                MpvCodecFailureDetector.isUnrecoverableVideoDecoderError(
                    prefix = prefix,
                    level = "error",
                    text = "Failed to initialize a decoder for codec 'eac3'."
                )
            )
        }
    }

    @Test
    fun `ignores audio-only tracks, disabled video track, and initialized video codecs`() {
        assertFalse(MpvCodecFailureDetector.isLoadedVideoTrackMissingDecoder(false, null))
        assertFalse(MpvCodecFailureDetector.isLoadedVideoTrackMissingDecoder(false, ""))
        assertFalse(MpvCodecFailureDetector.isLoadedVideoTrackMissingDecoder(true, null, videoTrackEnabled = false))
        assertFalse(MpvCodecFailureDetector.isLoadedVideoTrackMissingDecoder(true, "av1 (libdav1d)"))
    }
}
