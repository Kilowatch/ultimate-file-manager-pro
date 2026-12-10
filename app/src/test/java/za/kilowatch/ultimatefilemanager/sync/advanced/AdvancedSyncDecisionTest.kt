package za.kilowatch.ultimatefilemanager.sync.advanced

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AdvancedSyncDecisionTest {

    @Test
    fun normalizeRelativePath_stripsBaseAndNormalizesSeparators() {
        assertEquals(
            "2026/holiday/photo.jpg",
            AdvancedSyncWorker.normalizeRelativePath("/backup/photos", "/backup/photos/2026/holiday/photo.jpg", "photo.jpg")
        )
        assertEquals(
            "sub/doc.pdf",
            AdvancedSyncWorker.normalizeRelativePath("", "\\sub\\doc.pdf", "doc.pdf")
        )
        assertEquals(
            "root.txt",
            AdvancedSyncWorker.normalizeRelativePath("/backup", "/backup/root.txt", "root.txt")
        )
    }

    @Test
    fun needsOneWaySync_detectsNewModifiedSizeAndNewerMtime() {
        // Brand-new file
        assertTrue(AdvancedSyncWorker.needsOneWaySync(destExists = false, srcSize = 100L, destSize = null, srcMod = 1000L, destMod = 0L))
        // Destination exists but size unknown (null)
        assertTrue(AdvancedSyncWorker.needsOneWaySync(destExists = true, srcSize = 100L, destSize = null, srcMod = 1000L, destMod = 1000L))
        // Different size
        assertTrue(AdvancedSyncWorker.needsOneWaySync(destExists = true, srcSize = 200L, destSize = 100L, srcMod = 1000L, destMod = 1000L))
        // Same size, newer mtime
        assertTrue(AdvancedSyncWorker.needsOneWaySync(destExists = true, srcSize = 100L, destSize = 100L, srcMod = 5000L, destMod = 1000L))
        // Same size, older mtime -> no sync
        assertFalse(AdvancedSyncWorker.needsOneWaySync(destExists = true, srcSize = 100L, destSize = 100L, srcMod = 1000L, destMod = 5000L))
        // Identical
        assertFalse(AdvancedSyncWorker.needsOneWaySync(destExists = true, srcSize = 100L, destSize = 100L, srcMod = 1000L, destMod = 1000L))
    }

    @Test
    fun decideTwoWayAction_handlesNewFilesAndConflicts() {
        // New local file -> UPLOAD
        assertEquals(
            AdvancedSyncWorker.TwoWayAction.UPLOAD,
            AdvancedSyncWorker.decideTwoWayAction(true, false, 100L, 0L, 2000L, 0L)
        )
        // New remote file -> DOWNLOAD
        assertEquals(
            AdvancedSyncWorker.TwoWayAction.DOWNLOAD,
            AdvancedSyncWorker.decideTwoWayAction(false, true, 0L, 100L, 0L, 2000L)
        )
        // Neither side exists -> NONE
        assertEquals(
            AdvancedSyncWorker.TwoWayAction.NONE,
            AdvancedSyncWorker.decideTwoWayAction(false, false, 0L, 0L, 0L, 0L)
        )
        // Size mismatch with identical mtimes -> CONFLICT
        assertEquals(
            AdvancedSyncWorker.TwoWayAction.CONFLICT,
            AdvancedSyncWorker.decideTwoWayAction(true, true, 100L, 200L, 5_000L, 5_000L)
        )
        // Same size, newer local mtime beyond tolerance -> CONFLICT (resolved by conflictStrategy)
        assertEquals(
            AdvancedSyncWorker.TwoWayAction.CONFLICT,
            AdvancedSyncWorker.decideTwoWayAction(true, true, 100L, 100L, 10_000L, 2_000L)
        )
        // Same size, mtime within 2s tolerance -> NONE
        assertEquals(
            AdvancedSyncWorker.TwoWayAction.NONE,
            AdvancedSyncWorker.decideTwoWayAction(true, true, 100L, 100L, 5_000L, 4_000L)
        )
    }

    @Test
    fun resolveConflictStrategy_honorsAllStrategies() {
        assertEquals(
            AdvancedSyncWorker.TwoWayAction.UPLOAD,
            AdvancedSyncWorker.resolveConflictStrategy("newest", localMod = 9000L, remoteMod = 5000L)
        )
        assertEquals(
            AdvancedSyncWorker.TwoWayAction.DOWNLOAD,
            AdvancedSyncWorker.resolveConflictStrategy("newest", localMod = 3000L, remoteMod = 5000L)
        )
        assertEquals(
            AdvancedSyncWorker.TwoWayAction.UPLOAD,
            AdvancedSyncWorker.resolveConflictStrategy("keep_local", localMod = 1000L, remoteMod = 9000L)
        )
        assertEquals(
            AdvancedSyncWorker.TwoWayAction.DOWNLOAD,
            AdvancedSyncWorker.resolveConflictStrategy("keep_remote", localMod = 9000L, remoteMod = 1000L)
        )
        assertEquals(
            AdvancedSyncWorker.TwoWayAction.NONE,
            AdvancedSyncWorker.resolveConflictStrategy("skip", localMod = 9000L, remoteMod = 1000L)
        )
    }

    @Test
    fun passesAgeFilter_guardsUnknownZeroTimestamp() {
        val now = 1_700_000_000_000L
        // Unknown timestamp (0L) must NOT be blocked by minAgeMinutes or maxAgeMinutes
        assertTrue(AdvancedSyncWorker.passesAgeFilter(lastMod = 0L, nowMs = now, minAgeMinutes = 60L, maxAgeMinutes = 60L))
        // File 30 min old passes maxAge=60, fails minAge=60
        assertTrue(AdvancedSyncWorker.passesAgeFilter(lastMod = now - 30 * 60_000L, nowMs = now, minAgeMinutes = 0L, maxAgeMinutes = 60L))
        assertFalse(AdvancedSyncWorker.passesAgeFilter(lastMod = now - 30 * 60_000L, nowMs = now, minAgeMinutes = 60L, maxAgeMinutes = 0L))
        // File 120 min old fails maxAge=60, passes minAge=60
        assertFalse(AdvancedSyncWorker.passesAgeFilter(lastMod = now - 120 * 60_000L, nowMs = now, minAgeMinutes = 0L, maxAgeMinutes = 60L))
        assertTrue(AdvancedSyncWorker.passesAgeFilter(lastMod = now - 120 * 60_000L, nowMs = now, minAgeMinutes = 60L, maxAgeMinutes = 0L))
    }

    @Test
    fun getWatchedRootPaths_respectsDirectionAndLocalToLocal() {
        val base = AdvancedSyncProfile(
            name = "Test",
            localUri = "/storage/emulated/0/Source",
            localDisplayPath = "Source",
            networkShareId = "smb-1",
            remotePath = "/Backup",
            instantSyncEnabled = true,
            enabled = true
        )
        assertEquals(listOf("/storage/emulated/0/Source"), InstantSyncWatcher.getWatchedRootPaths(base.copy(direction = "upload")))
        assertEquals(listOf("/storage/emulated/0/Source"), InstantSyncWatcher.getWatchedRootPaths(base.copy(direction = "twoway")))
        assertTrue(InstantSyncWatcher.getWatchedRootPaths(base.copy(direction = "download")).isEmpty())

        val localToLocal = base.copy(destLocalUri = "/storage/emulated/0/Dest", networkShareId = "")
        assertEquals(listOf("/storage/emulated/0/Source"), InstantSyncWatcher.getWatchedRootPaths(localToLocal.copy(direction = "upload")))
        assertEquals(listOf("/storage/emulated/0/Dest"), InstantSyncWatcher.getWatchedRootPaths(localToLocal.copy(direction = "download")))
        assertEquals(
            listOf("/storage/emulated/0/Source", "/storage/emulated/0/Dest"),
            InstantSyncWatcher.getWatchedRootPaths(localToLocal.copy(direction = "twoway"))
        )
        assertTrue(InstantSyncWatcher.getWatchedRootPaths(localToLocal.copy(enabled = false)).isEmpty())
        assertTrue(InstantSyncWatcher.getWatchedRootPaths(localToLocal.copy(instantSyncEnabled = false)).isEmpty())
        // Duplicate localUri == destLocalUri deduplicates cleanly
        assertEquals(
            listOf("/storage/emulated/0/Source"),
            InstantSyncWatcher.getWatchedRootPaths(localToLocal.copy(direction = "twoway", destLocalUri = "/storage/emulated/0/Source"))
        )
    }
}
