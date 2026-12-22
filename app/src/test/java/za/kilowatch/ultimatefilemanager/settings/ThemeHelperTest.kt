package za.kilowatch.ultimatefilemanager.settings

import androidx.appcompat.app.AppCompatDelegate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Plain-JUnit tests for [ThemeHelper]'s 15-theme registry and pure helpers.
 * Runs without Robolectric or Android runtime dependencies.
 */
class ThemeHelperTest {

    @Test
    fun allThemes_containsExactly15UniqueIds() {
        assertEquals(15, ThemeHelper.ALL_THEMES.size)
        val ids = ThemeHelper.ALL_THEMES.map { it.id }.toSet()
        assertEquals((0..14).toSet(), ids)
    }

    @Test
    fun allThemes_categoryCountsMatchSpec() {
        val byCategory = ThemeHelper.ALL_THEMES.groupingBy { it.category }.eachCount()
        assertEquals(1, byCategory[ThemeHelper.ThemeCategory.SYSTEM])
        assertEquals(4, byCategory[ThemeHelper.ThemeCategory.LIGHT])
        assertEquals(7, byCategory[ThemeHelper.ThemeCategory.DARK])
        assertEquals(3, byCategory[ThemeHelper.ThemeCategory.OLED])
    }

    @Test
    fun isOledId_trueStrictlyForThreeOledThemes() {
        val oledIds = ThemeHelper.ALL_THEMES.filter { ThemeHelper.isOledId(it.id) }.map { it.id }.toSet()
        assertEquals(
            setOf(
                ThemeHelper.THEME_AMOLED,
                ThemeHelper.THEME_OBSIDIAN_GOLD,
                ThemeHelper.THEME_CYBER_MINT
            ),
            oledIds
        )
        assertFalse(ThemeHelper.isOledId(ThemeHelper.THEME_DARK))
        assertFalse(ThemeHelper.isOledId(ThemeHelper.THEME_MIDNIGHT_OCEAN))
        assertFalse(ThemeHelper.isOledId(ThemeHelper.THEME_LIGHT))
    }

    @Test
    fun oledThemes_usePureBlackRootColor() {
        val oledThemes = ThemeHelper.ALL_THEMES.filter { it.isOled }
        assertEquals(3, oledThemes.size)
        for (def in oledThemes) {
            assertEquals("OLED theme ${def.id} must be #FF000000", 0xFF000000.toInt(), def.rootBgColorInt)
            assertEquals("OLED theme ${def.id} must not use a gradient drawable", 0, def.rootBgDrawableRes)
        }
    }

    @Test
    fun newNonOledThemes_defineGradientDrawableAndOverlays() {
        val newNonOled = ThemeHelper.ALL_THEMES.filter { it.id in 4..14 && !it.isOled }
        assertEquals(9, newNonOled.size)
        for (def in newNonOled) {
            assertTrue("Theme ${def.id} missing surfaceOverlayRes", def.surfaceOverlayRes != 0)
            assertTrue("Theme ${def.id} missing accentOverlayRes", def.accentOverlayRes != 0)
            assertTrue("Theme ${def.id} missing rootBgDrawableRes", def.rootBgDrawableRes != 0)
        }
    }

    @Test
    fun normalizeTheme_preservesValidIdsAndFallsBackToDark() {
        for (id in 0..14) {
            assertEquals(id, ThemeHelper.normalizeTheme(id))
        }
        assertEquals(ThemeHelper.THEME_DARK, ThemeHelper.normalizeTheme(-1))
        assertEquals(ThemeHelper.THEME_DARK, ThemeHelper.normalizeTheme(15))
        assertEquals(ThemeHelper.THEME_DARK, ThemeHelper.normalizeTheme(999))
    }

    @Test
    fun normalizeThemeForDevice_clampsMobileOnlyThemesOnTv() {
        for (id in 0..3) {
            assertEquals(id, ThemeHelper.normalizeThemeForDevice(id, isTv = true))
        }
        for (id in 4..14) {
            assertEquals(ThemeHelper.THEME_DARK, ThemeHelper.normalizeThemeForDevice(id, isTv = true))
            assertEquals(id, ThemeHelper.normalizeThemeForDevice(id, isTv = false))
        }
    }

    @Test
    fun getNightMode_matchesCategoryForAll15Themes() {
        assertEquals(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM, ThemeHelper.getNightMode(ThemeHelper.THEME_SYSTEM))

        val lightIds = listOf(
            ThemeHelper.THEME_LIGHT,
            ThemeHelper.THEME_SOFT_SAND,
            ThemeHelper.THEME_ARCTIC_FROST,
            ThemeHelper.THEME_SAGE_BOTANICAL
        )
        for (id in lightIds) {
            assertEquals("Expected MODE_NIGHT_NO for theme $id", AppCompatDelegate.MODE_NIGHT_NO, ThemeHelper.getNightMode(id))
        }

        val darkAndOledIds = (0..14).filter { it != ThemeHelper.THEME_SYSTEM && it !in lightIds }
        assertEquals(10, darkAndOledIds.size)
        for (id in darkAndOledIds) {
            assertEquals("Expected MODE_NIGHT_YES for theme $id", AppCompatDelegate.MODE_NIGHT_YES, ThemeHelper.getNightMode(id))
        }
    }
}
