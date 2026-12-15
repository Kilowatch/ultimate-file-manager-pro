package za.kilowatch.ultimatefilemanager.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import za.kilowatch.ultimatefilemanager.settings.FavoritesManager.FavoriteDestination
import za.kilowatch.ultimatefilemanager.settings.FavoritesManager.FavoriteItem

class FavoriteItemTest {

    @Test
    fun `destination mapping round-trips on mobile`() {
        val base = FavoriteItem(
            id = "1",
            path = "/storage/emulated/0/Apps",
            label = "Apps",
            isFolder = true,
            isNetwork = false
        )

        val none = base.withDestination(FavoriteDestination.NONE, isTv = false)
        assertFalse(none.showOnMainMenu)
        assertFalse(none.isPinnedMobile)
        assertEquals(FavoriteDestination.NONE, none.getDestination(isTv = false))

        val mainMenu = base.withDestination(FavoriteDestination.MAIN_MENU, isTv = false)
        assertTrue(mainMenu.showOnMainMenu)
        assertFalse(mainMenu.isPinnedMobile)
        assertEquals(FavoriteDestination.MAIN_MENU, mainMenu.getDestination(isTv = false))

        val deviceHome = base.withDestination(FavoriteDestination.DEVICE_HOME, isTv = false)
        assertFalse(deviceHome.showOnMainMenu)
        assertTrue(deviceHome.isPinnedMobile)
        assertEquals(FavoriteDestination.DEVICE_HOME, deviceHome.getDestination(isTv = false))

        val both = base.withDestination(FavoriteDestination.BOTH, isTv = false)
        assertTrue(both.showOnMainMenu)
        assertTrue(both.isPinnedMobile)
        assertEquals(FavoriteDestination.BOTH, both.getDestination(isTv = false))
    }

    @Test
    fun `destination mapping round-trips on tv`() {
        val base = FavoriteItem(
            id = "2",
            path = "/storage/emulated/0/Movies",
            label = "Movies",
            isFolder = true,
            isNetwork = false,
            tvProgramUri = "content://tv/program/1"
        )

        val mainMenu = base.withDestination(FavoriteDestination.MAIN_MENU, isTv = true)
        assertTrue(mainMenu.showOnMainMenu)
        assertFalse(mainMenu.isPinnedTv)
        assertNull(mainMenu.tvProgramUri)
        assertEquals(FavoriteDestination.MAIN_MENU, mainMenu.getDestination(isTv = true))

        val deviceHome = base.withDestination(FavoriteDestination.DEVICE_HOME, isTv = true)
        assertFalse(deviceHome.showOnMainMenu)
        assertTrue(deviceHome.isPinnedTv)
        assertFalse(deviceHome.isPinnedMobile)
        assertEquals("content://tv/program/1", deviceHome.tvProgramUri)
        assertEquals(FavoriteDestination.DEVICE_HOME, deviceHome.getDestination(isTv = true))

        val both = base.withDestination(FavoriteDestination.BOTH, isTv = true)
        assertTrue(both.showOnMainMenu)
        assertTrue(both.isPinnedTv)
        assertEquals(FavoriteDestination.BOTH, both.getDestination(isTv = true))
    }

    @Test
    fun `explicit showOnMainMenu false is preserved`() {
        assertFalse(
            FavoriteItem.resolveShowOnMainMenu(
                hasShowOnMainMenuKey = true,
                explicitShowOnMainMenu = false,
                isStorageTileFavorite = false
            )
        )
    }

    @Test
    fun `legacy favorites without showOnMainMenu default normal favorites to true`() {
        assertTrue(
            FavoriteItem.resolveShowOnMainMenu(
                hasShowOnMainMenuKey = false,
                explicitShowOnMainMenu = false,
                isStorageTileFavorite = false
            )
        )
    }

    @Test
    fun `legacy storage tile favorites without showOnMainMenu remain false`() {
        assertFalse(
            FavoriteItem.resolveShowOnMainMenu(
                hasShowOnMainMenuKey = false,
                explicitShowOnMainMenu = false,
                isStorageTileFavorite = true
            )
        )
    }
}
