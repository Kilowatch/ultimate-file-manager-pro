package za.kilowatch.ultimatefilemanager.storage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProtectedStagingPolicyTest {

    private val mb = 1024L * 1024L
    private val hour = 60L * 60L * 1000L

    @Test
    fun `hasSufficientSpace enforces fileSize plus 100 MB safety margin and guards overflow`() {
        assertTrue(ProtectedStagingPolicy.hasSufficientSpace(availableBytes = 150 * mb, fileSizeBytes = 50 * mb))
        assertFalse(ProtectedStagingPolicy.hasSufficientSpace(availableBytes = 149 * mb, fileSizeBytes = 50 * mb))
        assertTrue(ProtectedStagingPolicy.hasSufficientSpace(availableBytes = 100 * mb, fileSizeBytes = 0L))
        assertFalse(ProtectedStagingPolicy.hasSufficientSpace(availableBytes = 99 * mb, fileSizeBytes = 0L))
        assertFalse(ProtectedStagingPolicy.hasSufficientSpace(availableBytes = 500 * mb, fileSizeBytes = Long.MAX_VALUE))
        assertTrue(ProtectedStagingPolicy.hasSufficientSpace(availableBytes = 100 * mb, fileSizeBytes = -50L))
    }

    @Test
    fun `shouldShowProgressImmediately triggers strictly above 5 MB`() {
        assertFalse(ProtectedStagingPolicy.shouldShowProgressImmediately(5 * mb))
        assertTrue(ProtectedStagingPolicy.shouldShowProgressImmediately(5 * mb + 1))
    }

    @Test
    fun `selectEntriesToEvict removes TTL expired unmodified entries but respects exact boundary and modified entries`() {
        val now = 100 * hour
        val oldClean = ProtectedStagingPolicy.StagedEntry("old-clean", 10 * mb, now - 25 * hour, isModified = false)
        val exactBoundary = ProtectedStagingPolicy.StagedEntry("exact-24h", 10 * mb, now - 24 * hour, isModified = false)
        val oldDirty = ProtectedStagingPolicy.StagedEntry("old-dirty", 10 * mb, now - 30 * hour, isModified = true)
        val freshClean = ProtectedStagingPolicy.StagedEntry("fresh", 10 * mb, now - 2 * hour, isModified = false)

        val evicted = ProtectedStagingPolicy.selectEntriesToEvict(listOf(oldClean, exactBoundary, oldDirty, freshClean), now)
        assertEquals(listOf(oldClean), evicted)
    }

    @Test
    fun `selectEntriesToEvict enforces 250 MB LRU cap oldest-first without evicting modified entries`() {
        val now = 100 * hour
        val dirty = ProtectedStagingPolicy.StagedEntry("dirty", 100 * mb, now - 5 * hour, isModified = true)
        val oldest = ProtectedStagingPolicy.StagedEntry("oldest", 100 * mb, now - 4 * hour, isModified = false)
        val middle = ProtectedStagingPolicy.StagedEntry("middle", 100 * mb, now - 2 * hour, isModified = false)
        val newest = ProtectedStagingPolicy.StagedEntry("newest", 50 * mb, now - 1 * hour, isModified = false)

        val evicted = ProtectedStagingPolicy.selectEntriesToEvict(listOf(dirty, oldest, middle, newest), now)
        assertEquals(listOf(oldest), evicted)
    }

    @Test
    fun `selectEntriesToEvict handles empty list and all-modified cache exceeding cap`() {
        val now = 100 * hour
        assertTrue(ProtectedStagingPolicy.selectEntriesToEvict(emptyList(), now).isEmpty())

        val d1 = ProtectedStagingPolicy.StagedEntry("d1", 200 * mb, now - 10 * hour, isModified = true)
        val d2 = ProtectedStagingPolicy.StagedEntry("d2", 200 * mb, now - 5 * hour, isModified = true)
        assertTrue(ProtectedStagingPolicy.selectEntriesToEvict(listOf(d1, d2), now).isEmpty())
    }
}
