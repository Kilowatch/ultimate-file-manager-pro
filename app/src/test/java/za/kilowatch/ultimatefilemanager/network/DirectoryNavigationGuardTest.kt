package za.kilowatch.ultimatefilemanager.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DirectoryNavigationGuardTest {

    @Test
    fun failedNavigation_doesNotMutateCommittedPath() {
        val guard = DirectoryNavigationGuard("")
        val token = guard.beginNavigation("A")
        assertNotNull(token)
        assertEquals("", guard.committedPath)
        assertTrue(guard.isLoading)

        assertTrue(guard.rollbackFailure(token!!))
        assertEquals("", guard.committedPath)
        assertFalse(guard.isLoading)
    }

    @Test
    fun rapidDoubleTap_suppressesDuplicateInFlightNavigation() {
        val guard = DirectoryNavigationGuard("Movies")
        val firstToken = guard.beginNavigation("Movies/A")
        assertNotNull(firstToken)

        // Second tap while Movies/A is still loading must be suppressed
        val duplicateToken = guard.beginNavigation("Movies/A")
        assertNull(duplicateToken)

        // Commit succeeds once -> committedPath is Movies/A (never Movies/A/A)
        assertTrue(guard.commitSuccess(firstToken!!, "Movies/A"))
        assertEquals("Movies/A", guard.committedPath)
        assertFalse(guard.isLoading)
    }

    @Test
    fun navigatingToAlreadyCommittedFolder_isSuppressedUnlessForceReload() {
        val guard = DirectoryNavigationGuard("Movies/A")
        assertNull(guard.beginNavigation("Movies/A", forceReload = false))

        val reloadToken = guard.beginNavigation("Movies/A", forceReload = true)
        assertNotNull(reloadToken)
        assertTrue(guard.commitSuccess(reloadToken!!, "Movies/A"))
    }
}
