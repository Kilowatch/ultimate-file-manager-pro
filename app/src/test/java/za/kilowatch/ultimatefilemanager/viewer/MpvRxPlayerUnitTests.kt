package za.kilowatch.ultimatefilemanager.viewer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import za.kilowatch.ultimatefilemanager.viewer.engine.PlaybackControlMath
import za.kilowatch.ultimatefilemanager.viewer.engine.ResumeBehavior
import za.kilowatch.ultimatefilemanager.viewer.history.PlaybackResumePolicy
import za.kilowatch.ultimatefilemanager.viewer.tools.PlayerButtonConfig
import za.kilowatch.ultimatefilemanager.viewer.tools.ShaderEntry
import za.kilowatch.ultimatefilemanager.viewer.tools.ShaderManifestCodec
import za.kilowatch.ultimatefilemanager.viewer.tools.SleepTimerEngine
import za.kilowatch.ultimatefilemanager.viewer.tools.SleepTimerMode

class MpvRxPlayerUnitTests {

    @Test
    fun resumePolicy_respectsThresholdAndBehavior() {
        // Below 5s -> start from beginning
        assertEquals(0L, PlaybackResumePolicy.computeResumePositionMs(3_000L, 120_000L, false, ResumeBehavior.ALWAYS))
        // Normal mid-video -> resume
        assertEquals(45_000L, PlaybackResumePolicy.computeResumePositionMs(45_000L, 120_000L, false, ResumeBehavior.ALWAYS))
        // >= 95% -> completed, start from beginning
        assertTrue(PlaybackResumePolicy.isCompleted(115_000L, 120_000L))
        assertEquals(0L, PlaybackResumePolicy.computeResumePositionMs(115_000L, 120_000L, false, ResumeBehavior.ALWAYS))
        // NEVER mode -> always 0
        assertEquals(0L, PlaybackResumePolicy.computeResumePositionMs(45_000L, 120_000L, false, ResumeBehavior.NEVER))
    }

    @Test
    fun buttonConfig_protectsEssentialActionsAndReorders() {
        val defaults = PlayerButtonConfig.defaultSlots(PlayerButtonConfig.PROFILE_PORTRAIT)
        // Attempting to hide ACTION_QUICK_MENU must keep it visible (lockout prevention)
        val afterHide = PlayerButtonConfig.toggleVisibility(defaults, PlayerButtonConfig.ACTION_QUICK_MENU, false)
        assertTrue(afterHide.first { it.actionId == PlayerButtonConfig.ACTION_QUICK_MENU }.visible)

        // Toggle non-protected action
        val toggled = PlayerButtonConfig.toggleVisibility(defaults, PlayerButtonConfig.ACTION_ASPECT, false)
        assertFalse(toggled.first { it.actionId == PlayerButtonConfig.ACTION_ASPECT }.visible)

        // Reorder
        val moved = PlayerButtonConfig.move(defaults, PlayerButtonConfig.ACTION_SCREEN_LOCK, -1)
        assertEquals(PlayerButtonConfig.ACTION_SCREEN_LOCK, moved[0].actionId)
    }

    @Test
    fun delayAndLoopMath_clampsAndNormalizes() {
        assertEquals(PlaybackControlMath.MAX_DELAY_MS, PlaybackControlMath.stepDelayMs(9_900L, 500L))
        assertEquals(PlaybackControlMath.MIN_DELAY_MS, PlaybackControlMath.stepDelayMs(-9_900L, -500L))
        assertEquals(150L, PlaybackControlMath.stepDelayMs(100L, 50L))

        // Swaps B < A cleanly
        val norm = PlaybackControlMath.normalizeAbLoop(30_000L, 10_000L)
        assertNotNull(norm)
        assertEquals(10_000L to 30_000L, norm)
        // Equal points -> invalid
        assertNull(PlaybackControlMath.normalizeAbLoop(10_000L, 10_000L))
    }

    @Test
    fun shaderManifestCodec_validatesAndPreventsTraversal() {
        assertTrue(ShaderManifestCodec.isSafeRelativeFileName("Anime4K_Restore.glsl"))
        assertFalse(ShaderManifestCodec.isSafeRelativeFileName("../evil.glsl"))
        assertFalse(ShaderManifestCodec.isSafeRelativeFileName("sub/evil.glsl"))
        assertFalse(ShaderManifestCodec.isSafeRelativeFileName("bad.sh"))

        assertTrue(ShaderManifestCodec.validateShaderBytes("//!HOOK MAIN\nvec4 hook() { return vec4(1.0); }".toByteArray()))
        assertFalse(ShaderManifestCodec.validateShaderBytes(byteArrayOf(0, 1, 2)))
        assertFalse(ShaderManifestCodec.validateShaderBytes(ByteArray(0)))

        val entries = listOf(
            ShaderEntry("1", "A", "a.glsl", enabled = true, order = 1),
            ShaderEntry("2", "B", "b.glsl", enabled = false, order = 0),
            ShaderEntry("3", "C", "c.glsl", enabled = true, order = 0)
        )
        val paths = ShaderManifestCodec.buildMpvShaderList(entries, "/data/files/mpv_shaders")
        assertEquals(listOf("/data/files/mpv_shaders/c.glsl", "/data/files/mpv_shaders/a.glsl"), paths)
    }

    @Test
    fun sleepTimerEngine_tracksCountdownAndEndOfMedia() {
        var now = 1_000L
        val engine = SleepTimerEngine { now }
        engine.startCountdown(60_000L)
        assertEquals(SleepTimerMode.COUNTDOWN, engine.currentState().mode)
        assertFalse(engine.isExpired())

        now += 30_000L
        assertEquals(30_000L, engine.currentState().remainingMs)
        assertEquals("00:30", SleepTimerEngine.formatRemaining(30_000L))

        now += 30_000L
        assertTrue(engine.isExpired())

        engine.startEndOfMedia()
        assertTrue(engine.shouldTriggerOnMediaEnded())
        engine.cancel()
        assertFalse(engine.currentState().isActive)
    }

    @Test
    fun shaderSanitize_eliminatesTraversalAndDots() {
        val cleaned = ShaderManifestCodec.sanitizeFileName("../my..shader.glsl")
        assertTrue(ShaderManifestCodec.isSafeRelativeFileName(cleaned))
        assertFalse(cleaned.contains(".."))
    }

    @Test
    fun resumePolicy_buildsDistinctLocalAndNetworkKeys() {
        val localKey = PlaybackResumePolicy.buildMediaKey("/storage/a.mkv", null, null)
        val netKey = PlaybackResumePolicy.buildMediaKey("/a.mkv", "share-1", "Movies/a.mkv")
        assertEquals("local::/storage/a.mkv", localKey)
        assertEquals("net::share-1::Movies/a.mkv", netKey)
    }

    @Test
    fun sleepTimer_extendAndHoursFormat() {
        var now = 0L
        val engine = SleepTimerEngine { now }
        engine.startCountdown(3_600_000L) // 1h
        engine.extend(65_000L)            // +1m 5s
        assertEquals("1:01:05", SleepTimerEngine.formatRemaining(engine.currentState().remainingMs))
    }

    @Test
    fun eqPreset_bandsDbCopyDoesNotMutateEnum() {
        val copy = za.kilowatch.ultimatefilemanager.viewer.engine.EqPreset.BASS_BOOST.bandsDbCopy()
        copy[0] = -12
        assertEquals(6, za.kilowatch.ultimatefilemanager.viewer.engine.EqPreset.BASS_BOOST.bandsDbCopy()[0])
    }

    @Test
    fun vaultPathGuard_blocksVaultAndCacheFromHistory() {
        val filesDir = "/data/user/0/za.kilowatch.ultimatefilemanager/files"
        val cacheDir = "/data/user/0/za.kilowatch.ultimatefilemanager/cache"
        assertTrue(PlaybackResumePolicy.isPrivateOrVaultPath("$filesDir/vault_mirror/123/secret.mp4", filesDir, cacheDir))
        assertTrue(PlaybackResumePolicy.isPrivateOrVaultPath("$filesDir/vault/enc.mp4", filesDir, cacheDir))
        assertTrue(PlaybackResumePolicy.isPrivateOrVaultPath("$cacheDir/external_open/tmp.mp4", filesDir, cacheDir))
        assertFalse(PlaybackResumePolicy.isPrivateOrVaultPath("/storage/emulated/0/Movies/film.mkv", filesDir, cacheDir))
    }

    @Test
    fun shaderSafeName_rejectsDelimiterInjection() {
        assertFalse(ShaderManifestCodec.isSafeRelativeFileName("a:b.glsl"))
        assertFalse(ShaderManifestCodec.isSafeRelativeFileName("a;b.glsl"))
        assertFalse(ShaderManifestCodec.isSafeRelativeFileName("~~/shader.glsl"))
        assertTrue(ShaderManifestCodec.isSafeRelativeFileName("Anime4K_Restore_CNN_M.glsl"))
    }

    @Test
    fun videoEngineType_defaultsToAutoAndParsesAllValues() {
        assertEquals(
            za.kilowatch.ultimatefilemanager.viewer.engine.VideoEngineType.AUTO,
            za.kilowatch.ultimatefilemanager.viewer.engine.VideoEngineType.fromValue(null)
        )
        assertEquals(
            za.kilowatch.ultimatefilemanager.viewer.engine.VideoEngineType.AUTO,
            za.kilowatch.ultimatefilemanager.viewer.engine.VideoEngineType.fromValue("unknown")
        )
        assertEquals(
            za.kilowatch.ultimatefilemanager.viewer.engine.VideoEngineType.AUTO,
            za.kilowatch.ultimatefilemanager.viewer.engine.VideoEngineType.fromValue("auto")
        )
        assertEquals(
            za.kilowatch.ultimatefilemanager.viewer.engine.VideoEngineType.STANDARD,
            za.kilowatch.ultimatefilemanager.viewer.engine.VideoEngineType.fromValue("standard")
        )
        assertEquals(
            za.kilowatch.ultimatefilemanager.viewer.engine.VideoEngineType.MPV_PRO,
            za.kilowatch.ultimatefilemanager.viewer.engine.VideoEngineType.fromValue("mpv_pro")
        )
    }
}
