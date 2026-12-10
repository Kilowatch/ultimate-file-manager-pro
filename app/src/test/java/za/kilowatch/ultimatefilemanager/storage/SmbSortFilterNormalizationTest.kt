package za.kilowatch.ultimatefilemanager.storage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SmbSortFilterNormalizationTest {

    @Test
    fun normalizeNetworkPath_handlesSlashesBackslashesAndWhitespace() {
        assertEquals("", SortFilterPreferenceManager.normalizeNetworkPath(""))
        assertEquals("", SortFilterPreferenceManager.normalizeNetworkPath("/"))
        assertEquals("", SortFilterPreferenceManager.normalizeNetworkPath("///"))
        assertEquals("ShareA/Movies", SortFilterPreferenceManager.normalizeNetworkPath("/ShareA/Movies/"))
        assertEquals("ShareA/Movies", SortFilterPreferenceManager.normalizeNetworkPath("  \\ShareA\\\\Movies\\  "))
        assertEquals("ShareA/Movies/2026", SortFilterPreferenceManager.normalizeNetworkPath("//ShareA///Movies//2026/"))
    }

    @Test
    fun folderKey_normalizesEquivalentSmbPathsToIdenticalKeys() {
        val k1 = SortFilterPreferenceManager.folderKey("smb-1", "ShareA/Movies")
        val k2 = SortFilterPreferenceManager.folderKey("smb-1", "/ShareA/Movies/")
        val k3 = SortFilterPreferenceManager.folderKey("smb-1", "\\ShareA\\Movies\\")
        val k4 = SortFilterPreferenceManager.folderKey("smb-1", "//ShareA//Movies")
        assertEquals(k1, k2)
        assertEquals(k1, k3)
        assertEquals(k1, k4)

        val rootEmpty = SortFilterPreferenceManager.folderKey("smb-1", "")
        val rootSlash = SortFilterPreferenceManager.folderKey("smb-1", "/")
        assertEquals(rootEmpty, rootSlash)
    }

    @Test
    fun folderKey_doesNotCollideAcrossSharesOrSubpaths() {
        val shareAMovies = SortFilterPreferenceManager.folderKey("smb-1", "ShareA/Movies")
        val rootMovies = SortFilterPreferenceManager.folderKey("smb-1", "Movies")
        assertNotEquals(shareAMovies, rootMovies)
    }

    @Test
    fun parentPathsForNetworkPath_walksFromClosestParentToRoot() {
        assertEquals(
            listOf("ShareA/Projects", "ShareA", ""),
            SortFilterPreferenceManager.parentPathsForNetworkPath("/ShareA/Projects/Src/")
        )
        assertEquals(
            listOf(""),
            SortFilterPreferenceManager.parentPathsForNetworkPath("ShareA")
        )
        assertTrue(SortFilterPreferenceManager.parentPathsForNetworkPath("").isEmpty())
        assertTrue(SortFilterPreferenceManager.parentPathsForNetworkPath("/").isEmpty())
    }

    @Test
    fun formatNetworkDisplayPath_avoidsTrailingColonAtRoot() {
        assertEquals("NAS/", SortFilterPreferenceManager.formatNetworkDisplayPath("NAS", ""))
        assertEquals("NAS/", SortFilterPreferenceManager.formatNetworkDisplayPath("NAS", "/"))
        assertEquals("NAS/ShareA/Movies", SortFilterPreferenceManager.formatNetworkDisplayPath("NAS", "/ShareA/Movies/"))
    }
}
