package za.kilowatch.ultimatefilemanager.viewer.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackErrorClassifierTest {

    @Test
    fun `classifies source and network IO errors`() {
        val info = PlaybackErrorClassifier.classify(
            errorCode = 2001,
            message = "Source error: SMB connection reset",
            canRetrySoftware = true
        )
        assertEquals(ErrorCategory.SOURCE_NETWORK, info.category)
        assertTrue(info.canRetrySoftware)
    }

    @Test
    fun `classifies unsupported codec errors`() {
        val info = PlaybackErrorClassifier.classify(
            errorCode = 4001,
            message = "MediaCodecAudioRenderer error: Decoder init failed (audio/eac3)",
            canRetrySoftware = true
        )
        assertEquals(ErrorCategory.UNSUPPORTED_CODEC, info.category)
    }

    @Test
    fun `classifies container and matroska parsing errors`() {
        val info = PlaybackErrorClassifier.classify(
            errorCode = 3002,
            message = "UnrecognizedInputFormatException: None of the available extractors could read the stream",
            canRetrySoftware = false
        )
        assertEquals(ErrorCategory.CONTAINER_FORMAT, info.category)
        assertFalse(info.canRetrySoftware)
    }

    @Test
    fun `classifies unknown error when no pattern or range matches`() {
        val info = PlaybackErrorClassifier.classify(
            errorCode = 0,
            message = "Unexpected failure",
            canRetrySoftware = false
        )
        assertEquals(ErrorCategory.UNKNOWN, info.category)
        assertEquals("Unexpected failure", info.technicalDetail)
    }
}
