package za.kilowatch.ultimatefilemanager.settings

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import za.kilowatch.ultimatefilemanager.viewer.engine.MpvRendererMode
import za.kilowatch.ultimatefilemanager.viewer.engine.VideoEngineType

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PlayerPreferencesManagerTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        // Reset prefs
        context.getSharedPreferences("ufm_player_prefs", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test
    fun testGesturesEnabledDefault() {
        assertTrue("Gestures should be enabled by default", PlayerPreferencesManager.isGesturesEnabled(context))
    }

    @Test
    fun testSetGesturesEnabled() {
        PlayerPreferencesManager.setGesturesEnabled(context, false)
        assertFalse(PlayerPreferencesManager.isGesturesEnabled(context))

        PlayerPreferencesManager.setGesturesEnabled(context, true)
        assertTrue(PlayerPreferencesManager.isGesturesEnabled(context))
    }

    @Test
    fun testSkipLengthDefaults() {
        assertEquals(10, PlayerPreferencesManager.getSkipLengthSeconds(context))
        assertEquals(10_000L, PlayerPreferencesManager.getSkipLengthMs(context))
        assertTrue(PlayerPreferencesManager.isSkipEnabled(context))
    }

    @Test
    fun testButtonToastsEnabledDefault() {
        assertFalse("Button toasts should be disabled by default", PlayerPreferencesManager.isButtonToastsEnabled(context))
    }

    @Test
    fun testSetButtonToastsEnabled() {
        PlayerPreferencesManager.setButtonToastsEnabled(context, true)
        assertTrue(PlayerPreferencesManager.isButtonToastsEnabled(context))

        PlayerPreferencesManager.setButtonToastsEnabled(context, false)
        assertFalse(PlayerPreferencesManager.isButtonToastsEnabled(context))
    }

    @Test
    fun testSubtitleStyleDefaults() {
        assertEquals(PlayerPreferencesManager.SUBTITLE_MODE_CUSTOM, PlayerPreferencesManager.getSubtitleStyleMode(context))
        assertEquals(1.0f, PlayerPreferencesManager.getSubtitleCustomTextSize(context), 0.001f)
        assertEquals(PlayerPreferencesManager.DEFAULT_SUBTITLE_TEXT_COLOR, PlayerPreferencesManager.getSubtitleCustomTextColor(context))
        assertEquals(PlayerPreferencesManager.DEFAULT_SUBTITLE_BG_COLOR, PlayerPreferencesManager.getSubtitleCustomBgColor(context))
        assertEquals(PlayerPreferencesManager.DEFAULT_SUBTITLE_EDGE_TYPE, PlayerPreferencesManager.getSubtitleCustomEdgeType(context))
        assertEquals(PlayerPreferencesManager.DEFAULT_SUBTITLE_EDGE_COLOR, PlayerPreferencesManager.getSubtitleCustomEdgeColor(context))
        assertEquals(PlayerPreferencesManager.DEFAULT_SUBTITLE_BOTTOM_PADDING_DP_MOBILE, PlayerPreferencesManager.getSubtitleBottomPaddingDp(context, isTv = false))
        assertEquals(PlayerPreferencesManager.DEFAULT_SUBTITLE_BOTTOM_PADDING_DP_TV, PlayerPreferencesManager.getSubtitleBottomPaddingDp(context, isTv = true))
        assertFalse(PlayerPreferencesManager.isSubtitleApplyEmbeddedStyles(context))
    }

    @Test
    fun testSetSubtitleStylePreferences() {
        PlayerPreferencesManager.setSubtitleStyleMode(context, PlayerPreferencesManager.SUBTITLE_MODE_CUSTOM)
        assertEquals(PlayerPreferencesManager.SUBTITLE_MODE_CUSTOM, PlayerPreferencesManager.getSubtitleStyleMode(context))

        PlayerPreferencesManager.setSubtitleCustomTextSize(context, 1.4f)
        assertEquals(1.4f, PlayerPreferencesManager.getSubtitleCustomTextSize(context), 0.001f)

        // Clamping check: 0.5f to 2.0f
        PlayerPreferencesManager.setSubtitleCustomTextSize(context, 0.1f)
        assertEquals(0.5f, PlayerPreferencesManager.getSubtitleCustomTextSize(context), 0.001f)
        PlayerPreferencesManager.setSubtitleCustomTextSize(context, 3.5f)
        assertEquals(2.0f, PlayerPreferencesManager.getSubtitleCustomTextSize(context), 0.001f)

        PlayerPreferencesManager.setSubtitleCustomTextColor(context, 0xFF00E5FF.toInt())
        assertEquals(0xFF00E5FF.toInt(), PlayerPreferencesManager.getSubtitleCustomTextColor(context))

        PlayerPreferencesManager.setSubtitleCustomBgColor(context, 0x80000000.toInt())
        assertEquals(0x80000000.toInt(), PlayerPreferencesManager.getSubtitleCustomBgColor(context))

        PlayerPreferencesManager.setSubtitleCustomEdgeType(context, 2)
        assertEquals(2, PlayerPreferencesManager.getSubtitleCustomEdgeType(context))

        PlayerPreferencesManager.setSubtitleBottomPaddingDp(context, 32)
        assertEquals(32, PlayerPreferencesManager.getSubtitleBottomPaddingDp(context))

        PlayerPreferencesManager.setSubtitleApplyEmbeddedStyles(context, true)
        assertTrue(PlayerPreferencesManager.isSubtitleApplyEmbeddedStyles(context))
    }

    @Test
    fun testFormatSubtitleStyleSummary() {
        PlayerPreferencesManager.setSubtitleStyleMode(context, PlayerPreferencesManager.SUBTITLE_MODE_SYSTEM)
        val systemSummary = PlayerPreferencesManager.formatSubtitleStyleSummary(context)
        assertTrue(systemSummary.isNotEmpty())

        PlayerPreferencesManager.setSubtitleStyleMode(context, PlayerPreferencesManager.SUBTITLE_MODE_CUSTOM)
        PlayerPreferencesManager.setSubtitleCustomTextColor(context, PlayerPreferencesManager.DEFAULT_SUBTITLE_TEXT_COLOR)
        val customSummary = PlayerPreferencesManager.formatSubtitleStyleSummary(context)
        assertTrue(customSummary.contains("Yellow") || customSummary.isNotEmpty())
    }

    @Test
    fun testVideoEngineTypeDefaultsToStandard() {
        assertEquals(VideoEngineType.STANDARD, PlayerPreferencesManager.getVideoEngineType(context))
        assertEquals(VideoEngineType.AUTO, VideoEngineType.fromValue("auto"))
        assertEquals(VideoEngineType.MPV_PRO, VideoEngineType.fromValue("mpv_pro"))
        assertEquals(VideoEngineType.STANDARD, VideoEngineType.fromValue("standard"))
        assertEquals(VideoEngineType.AUTO, VideoEngineType.fromValue(null))
        assertEquals(VideoEngineType.AUTO, VideoEngineType.fromValue("unknown_engine"))
    }

    @Test
    fun testVideoEngineTypePersistenceAndDeviceSupportFlag() {
        assertFalse(PlayerPreferencesManager.isMpvPermanentlyUnsupported(context))
        PlayerPreferencesManager.setVideoEngineType(context, VideoEngineType.MPV_PRO)
        assertEquals(VideoEngineType.MPV_PRO, PlayerPreferencesManager.getVideoEngineType(context))

        // Marking unsupported clamps effective engine to STANDARD
        PlayerPreferencesManager.setMpvDeviceSupport(context, PlayerPreferencesManager.MPV_SUPPORT_UNSUPPORTED)
        assertTrue(PlayerPreferencesManager.isMpvPermanentlyUnsupported(context))
        assertEquals(VideoEngineType.STANDARD, PlayerPreferencesManager.getVideoEngineType(context))

        // Clearing back to UNKNOWN / SUPPORTED allows MPV_PRO again
        PlayerPreferencesManager.setMpvDeviceSupport(context, PlayerPreferencesManager.MPV_SUPPORT_SUPPORTED)
        assertFalse(PlayerPreferencesManager.isMpvPermanentlyUnsupported(context))
        PlayerPreferencesManager.setVideoEngineType(context, VideoEngineType.MPV_PRO)
        assertEquals(VideoEngineType.MPV_PRO, PlayerPreferencesManager.getVideoEngineType(context))
    }

    @Test
    fun testMpvV233UnsupportedFlagAutoHealsOnUpgrade() {
        val prefs = context.getSharedPreferences("ufm_player_prefs", Context.MODE_PRIVATE)
        prefs.edit()
            .putInt(PlayerPreferencesManager.KEY_MPV_DEVICE_SUPPORT, PlayerPreferencesManager.MPV_SUPPORT_UNSUPPORTED)
            .putBoolean(PlayerPreferencesManager.KEY_MPV_AUTO_DISABLED_ON_DEVICE, true)
            .remove(PlayerPreferencesManager.KEY_MPV_SUPPORT_VERSION)
            .commit()

        assertEquals(PlayerPreferencesManager.MPV_SUPPORT_UNKNOWN, PlayerPreferencesManager.getMpvDeviceSupport(context))
        assertFalse(PlayerPreferencesManager.isMpvPermanentlyUnsupported(context))
        assertEquals(
            PlayerPreferencesManager.CURRENT_MPV_SUPPORT_VERSION,
            prefs.getInt(PlayerPreferencesManager.KEY_MPV_SUPPORT_VERSION, 0)
        )
    }

    @Test
    fun testMpvRendererModeDefaultAndPersistence() {
        assertEquals(MpvRendererMode.AUTO, PlayerPreferencesManager.getMpvRendererMode(context))
        for (mode in MpvRendererMode.entries) {
            PlayerPreferencesManager.setMpvRendererMode(context, mode)
            assertEquals(mode, PlayerPreferencesManager.getMpvRendererMode(context))
            assertEquals(mode, MpvRendererMode.fromValue(mode.value))
        }
        assertEquals(MpvRendererMode.AUTO, MpvRendererMode.fromValue("unknown_renderer"))
    }

    @Test
    fun testMpvQualityProfileInterpolationAndPitchCorrection() {
        assertEquals(
            za.kilowatch.ultimatefilemanager.viewer.engine.MpvQualityProfile.BALANCED,
            PlayerPreferencesManager.getMpvQualityProfile(context)
        )
        PlayerPreferencesManager.setMpvQualityProfile(
            context,
            za.kilowatch.ultimatefilemanager.viewer.engine.MpvQualityProfile.HIGH
        )
        assertEquals(
            za.kilowatch.ultimatefilemanager.viewer.engine.MpvQualityProfile.HIGH,
            PlayerPreferencesManager.getMpvQualityProfile(context)
        )

        assertFalse(PlayerPreferencesManager.isMpvInterpolationEnabled(context))
        PlayerPreferencesManager.setMpvInterpolationEnabled(context, true)
        assertTrue(PlayerPreferencesManager.isMpvInterpolationEnabled(context))

        assertTrue(PlayerPreferencesManager.isAudioPitchCorrectionEnabled(context))
        PlayerPreferencesManager.setAudioPitchCorrectionEnabled(context, false)
        assertFalse(PlayerPreferencesManager.isAudioPitchCorrectionEnabled(context))
    }
}
