package za.kilowatch.ultimatefilemanager.viewer

import org.junit.Assert.assertEquals
import org.junit.Test

class PlayerTitleResolverTest {

    @Test
    fun video_stripsFinalExtensionAndIgnoresMetadataTitle() {
        val result = PlayerTitleResolver.resolveTitle(
            path = "/storage/emulated/0/Movies/Inception.2010.1080p.mkv",
            isVideo = true,
            metadataTitle = "English"
        )
        assertEquals("Inception.2010.1080p", result)
    }

    @Test
    fun video_ignoresForcedSubtitleTagMetadata() {
        val result = PlayerTitleResolver.resolveTitle(
            path = "/sdcard/Videos/Anime Episode 01.mp4",
            isVideo = true,
            metadataTitle = "Forced"
        )
        assertEquals("Anime Episode 01", result)
    }

    @Test
    fun video_contentUriUsesDisplayNameWithoutExtension() {
        val result = PlayerTitleResolver.resolveTitle(
            path = "content://media/external/video/media/12345",
            displayName = "Holiday Clip.mp4",
            isVideo = true,
            metadataTitle = "English (SDH)"
        )
        assertEquals("Holiday Clip", result)
    }

    @Test
    fun video_networkUrlDecodesPercentAndStripsQuery() {
        val result = PlayerTitleResolver.resolveTitle(
            path = "https://nas.local/media/My%20Movie%20+%20Bonus.mkv?token=abc123#t=10",
            isVideo = true,
            metadataTitle = "Stream 1"
        )
        assertEquals("My Movie + Bonus", result)
    }

    @Test
    fun video_preservesDotfileAndNoExtension() {
        assertEquals(
            ".hidden",
            PlayerTitleResolver.resolveTitle(path = "/sdcard/.hidden", isVideo = true)
        )
        assertEquals(
            "ClipWithoutExt",
            PlayerTitleResolver.resolveTitle(path = "/sdcard/ClipWithoutExt", isVideo = true)
        )
    }

    @Test
    fun svgAndMjpeg_stripExtensionLikeVideo() {
        assertEquals(
            "LogoAnimation",
            PlayerTitleResolver.resolveTitle(path = "/sdcard/LogoAnimation.svg", isVideo = true)
        )
        assertEquals(
            "Dashcam01",
            PlayerTitleResolver.resolveTitle(path = "/sdcard/Dashcam01.mjpeg", isVideo = true)
        )
    }

    @Test
    fun audio_prefersNonBlankMetadataTitle() {
        val result = PlayerTitleResolver.resolveTitle(
            path = "/sdcard/Music/01_track.flac",
            isVideo = false,
            metadataTitle = "Time"
        )
        assertEquals("Time", result)
    }

    @Test
    fun audio_fallsBackToFilenameWithExtensionWhenMetadataMissing() {
        val result = PlayerTitleResolver.resolveTitle(
            path = "/sdcard/Music/01_track.mp3",
            isVideo = false,
            metadataTitle = "   "
        )
        assertEquals("01_track.mp3", result)
    }

    @Test
    fun blankPathAndDisplayName_returnsFallbackTitle() {
        assertEquals(
            "Media Title",
            PlayerTitleResolver.resolveTitle(path = "", displayName = null, isVideo = true)
        )
    }
}
