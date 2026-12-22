package za.kilowatch.ultimatefilemanager.storage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TileAppearanceHelperTest {

    @Test
    fun resolveTitle_returnsDefaultWhenEnabledAndCustomBlank() {
        val config = TileColorConfig(showTitle = true, customTitle = "   ")
        assertEquals("Recycle Bin", TileAppearanceHelper.resolveTitle(config, "Recycle Bin"))
    }

    @Test
    fun resolveTitle_returnsTrimmedCustomWhenEnabled() {
        val config = TileColorConfig(showTitle = true, customTitle = "  Trash  ")
        assertEquals("Trash", TileAppearanceHelper.resolveTitle(config, "Recycle Bin"))
    }

    @Test
    fun resolveTitle_returnsNullWhenDisabledEvenWithCustomText() {
        val config = TileColorConfig(showTitle = false, customTitle = "Trash")
        assertNull(TileAppearanceHelper.resolveTitle(config, "Recycle Bin"))
    }

    @Test
    fun resolveSubtitle_returnsNullWhenDisabledOrBothEmpty() {
        assertNull(TileAppearanceHelper.resolveSubtitle(TileColorConfig(showSubtitle = false, customSubtitle = "Sub"), "Default"))
        assertNull(TileAppearanceHelper.resolveSubtitle(TileColorConfig(showSubtitle = true, customSubtitle = "  "), "  "))
    }

    @Test
    fun resolveSubtitle_returnsCustomOverrideWhenEnabled() {
        val config = TileColorConfig(showSubtitle = true, customSubtitle = "  My Custom Sub ")
        assertEquals("My Custom Sub", TileAppearanceHelper.resolveSubtitle(config, "Default"))
    }

    @Test
    fun mergeStyleOnly_copiesStyleAndPreservesTargetCustomText() {
        val target = TileColorConfig(
            customTitle = "Keep Title",
            customSubtitle = "Keep Subtitle",
            showTitle = true,
            showSubtitle = true
        )
        val source = TileColorConfig(
            ringColor = 0xFFFF0000.toInt(),
            iconColor = 0xFF00FF00.toInt(),
            iconBgColor = 0xFF0000FF.toInt(),
            tileBgColor = 0xFF112233.toInt(),
            labelColor = 0xFFFFFFFF.toInt(),
            showTitle = false,
            showSubtitle = false,
            customTitle = "Source Title",
            customSubtitle = "Source Subtitle",
            tileCornerRadiusDp = 28,
            iconCornerRadiusDp = 40
        )

        val merged = TileAppearanceHelper.mergeStyleOnly(target, source)
        assertEquals("Keep Title", merged.customTitle)
        assertEquals("Keep Subtitle", merged.customSubtitle)
        assertFalse(merged.showTitle)
        assertFalse(merged.showSubtitle)
        assertEquals(28, merged.tileCornerRadiusDp)
        assertEquals(40, merged.iconCornerRadiusDp)
        assertEquals(0xFFFF0000.toInt(), merged.ringColor)
        assertEquals(0xFF00FF00.toInt(), merged.iconColor)
        assertEquals(0xFF0000FF.toInt(), merged.iconBgColor)
        assertEquals(0xFF112233.toInt(), merged.tileBgColor)
        assertEquals(0xFFFFFFFF.toInt(), merged.labelColor)
    }

    @Test
    fun sanitizeRadius_clampsAndNormalizesNegativeValues() {
        assertEquals(TileAppearanceHelper.RADIUS_UNSET, TileAppearanceHelper.sanitizeRadius(-5, 40))
        assertEquals(TileAppearanceHelper.RADIUS_UNSET, TileAppearanceHelper.sanitizeRadius(-1, 40))
        assertEquals(0, TileAppearanceHelper.sanitizeRadius(0, 40))
        assertEquals(24, TileAppearanceHelper.sanitizeRadius(24, 40))
        assertEquals(40, TileAppearanceHelper.sanitizeRadius(99, 40))
        assertEquals(55, TileAppearanceHelper.sanitizeRadius(120, 55))
    }

    @Test
    fun tileColorConfig_isDefaultAndHasOnlyColorOverrides() {
        val defaultCfg = TileColorConfig()
        assertTrue(defaultCfg.isDefault)
        assertTrue(defaultCfg.hasOnlyColorOverrides)

        val colorOnly = TileColorConfig(ringColor = 0xFFFF0000.toInt())
        assertFalse(colorOnly.isDefault)
        assertTrue(colorOnly.hasOnlyColorOverrides)

        val radiusOnly = TileColorConfig(tileCornerRadiusDp = 12)
        assertFalse(radiusOnly.isDefault)
        assertFalse(radiusOnly.hasOnlyColorOverrides)

        val hiddenTitle = TileColorConfig(showTitle = false)
        assertFalse(hiddenTitle.isDefault)
        assertFalse(hiddenTitle.hasOnlyColorOverrides)
    }
}
