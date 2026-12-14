package za.kilowatch.ultimatefilemanager.viewer.tools

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerButtonConfigTest {

    @Test
    fun `defaultSlots contains ACTION_SETTINGS visible by default on all profiles`() {
        listOf(
            PlayerButtonConfig.PROFILE_PORTRAIT,
            PlayerButtonConfig.PROFILE_LANDSCAPE,
            PlayerButtonConfig.PROFILE_TV
        ).forEach { profile ->
            val slots = PlayerButtonConfig.defaultSlots(profile)
            val settingsSlot = slots.find { it.actionId == PlayerButtonConfig.ACTION_SETTINGS }
            assertTrue("Missing ACTION_SETTINGS on $profile", settingsSlot != null && settingsSlot.visible)
            assertFalse("Legacy ACTION_INFO should not be in $profile", slots.any { it.actionId == "info" })
        }
    }

    @Test
    fun `decode migrates legacy info slot to ACTION_SETTINGS preserving visibility and order`() {
        val legacyJson = """[{"id":"quick_menu","visible":true,"order":0},{"id":"info","visible":false,"order":1}]"""
        val decoded = PlayerButtonConfig.decode(legacyJson, PlayerButtonConfig.PROFILE_PORTRAIT)

        assertFalse(decoded.any { it.actionId == "info" })
        val settingsSlot = decoded.first { it.actionId == PlayerButtonConfig.ACTION_SETTINGS }
        assertFalse(settingsSlot.visible)
        assertEquals(1, settingsSlot.order)
    }

    @Test
    fun `decode ignores duplicate info when settings already present`() {
        val mixedJson = """[{"id":"quick_menu","visible":true,"order":0},{"id":"settings","visible":true,"order":1},{"id":"info","visible":false,"order":2}]"""
        val decoded = PlayerButtonConfig.decode(mixedJson, PlayerButtonConfig.PROFILE_TV)

        val settingsSlots = decoded.filter { it.actionId == PlayerButtonConfig.ACTION_SETTINGS }
        assertEquals(1, settingsSlots.size)
        assertTrue(settingsSlots.first().visible)
    }

    @Test
    fun `encode and decode round-trip preserves order and visibility`() {
        val original = PlayerButtonConfig.defaultSlots(PlayerButtonConfig.PROFILE_PORTRAIT)
        val toggled = PlayerButtonConfig.toggleVisibility(original, PlayerButtonConfig.ACTION_SETTINGS, visible = false)
        val moved = PlayerButtonConfig.move(toggled, PlayerButtonConfig.ACTION_SETTINGS, delta = -1)

        val roundTripped = PlayerButtonConfig.decode(
            PlayerButtonConfig.encode(moved),
            PlayerButtonConfig.PROFILE_PORTRAIT
        )
        assertEquals(moved.map { it.actionId to it.visible }, roundTripped.map { it.actionId to it.visible })
    }

    @Test
    fun `ACTION_QUICK_MENU cannot be hidden`() {
        val original = PlayerButtonConfig.defaultSlots(PlayerButtonConfig.PROFILE_TV)
        val toggled = PlayerButtonConfig.toggleVisibility(original, PlayerButtonConfig.ACTION_QUICK_MENU, visible = false)
        assertTrue(toggled.first { it.actionId == PlayerButtonConfig.ACTION_QUICK_MENU }.visible)
    }

    @Test
    fun `moveTo reorders forward backward and clamps out of bounds`() {
        val original = PlayerButtonConfig.defaultSlots(PlayerButtonConfig.PROFILE_PORTRAIT)
        val firstId = original[0].actionId
        val thirdId = original[2].actionId

        val movedForward = PlayerButtonConfig.moveTo(original, fromIndex = 0, toIndex = 2)
        assertEquals(thirdId, movedForward[1].actionId)
        assertEquals(firstId, movedForward[2].actionId)
        assertEquals(listOf(0, 1, 2), movedForward.take(3).map { it.order })

        val movedBackward = PlayerButtonConfig.moveTo(movedForward, fromIndex = 2, toIndex = -5)
        assertEquals(firstId, movedBackward[0].actionId)
        assertTrue(movedBackward.first { it.actionId == PlayerButtonConfig.ACTION_QUICK_MENU }.visible)

        val clampedEnd = PlayerButtonConfig.moveTo(original, fromIndex = 0, toIndex = 999)
        assertEquals(firstId, clampedEnd.last().actionId)

        val outOfBounds = PlayerButtonConfig.moveTo(original, fromIndex = -1, toIndex = 2)
        assertEquals(original.map { it.actionId }, outOfBounds.map { it.actionId })
    }

    @Test
    fun `decode handles null empty malformed and partial json safely`() {
        val defaults = PlayerButtonConfig.defaultSlots(PlayerButtonConfig.PROFILE_PORTRAIT)
        assertEquals(defaults, PlayerButtonConfig.decode(null, PlayerButtonConfig.PROFILE_PORTRAIT))
        assertEquals(defaults, PlayerButtonConfig.decode("", PlayerButtonConfig.PROFILE_PORTRAIT))
        assertEquals(defaults, PlayerButtonConfig.decode("not-json", PlayerButtonConfig.PROFILE_PORTRAIT))

        val partial = """[{"id":"repeat","visible":false,"order":0}]"""
        val decoded = PlayerButtonConfig.decode(partial, PlayerButtonConfig.PROFILE_PORTRAIT)
        assertFalse(decoded.first { it.actionId == PlayerButtonConfig.ACTION_REPEAT }.visible)
        assertEquals(defaults.size, decoded.size)
        assertTrue(decoded.first { it.actionId == PlayerButtonConfig.ACTION_QUICK_MENU }.visible)
    }

    @Test
    fun `enforceProtection forces quick menu visible and reindexes order`() {
        val broken = listOf(
            PlayerButtonSlot(PlayerButtonConfig.ACTION_REPEAT, visible = false, order = 10),
            PlayerButtonSlot(PlayerButtonConfig.ACTION_QUICK_MENU, visible = false, order = 5)
        )
        val enforced = PlayerButtonConfig.enforceProtection(broken)
        assertEquals(PlayerButtonConfig.ACTION_QUICK_MENU, enforced[0].actionId)
        assertTrue(enforced[0].visible)
        assertEquals(0, enforced[0].order)
        assertEquals(1, enforced[1].order)
    }

    @Test
    fun `ACTION_SETTINGS is first bottom-strip slot after fixed top-right actions`() {
        val portrait = PlayerButtonConfig.defaultSlots(PlayerButtonConfig.PROFILE_PORTRAIT)
        val landscape = PlayerButtonConfig.defaultSlots(PlayerButtonConfig.PROFILE_LANDSCAPE)
        val tv = PlayerButtonConfig.defaultSlots(PlayerButtonConfig.PROFILE_TV)

        assertEquals(PlayerButtonConfig.ACTION_SETTINGS, portrait[3].actionId)
        assertEquals(PlayerButtonConfig.ACTION_SETTINGS, landscape[3].actionId)
        assertEquals(PlayerButtonConfig.ACTION_SETTINGS, tv[1].actionId)
    }
}
