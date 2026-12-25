package za.kilowatch.ultimatefilemanager.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Plain-JUnit 4 unit tests for [FavoriteBadgeDiffEngine].
 * Verifies pure-Kotlin badge diffing, formatting, filtering, aggregation, and path normalization
 * without Robolectric or `android.util.Log`.
 */
class FavoriteBadgeDiffEngineTest {

    @Test
    fun `initial baseline when seenNames is null reports zero unseen`() {
        val current = setOf("msg_001.m4a", "msg_002.m4a")
        val result = FavoriteBadgeDiffEngine.computeDiff(seenNames = null, currentFileNames = current)

        assertTrue(result.wasInitialBaseline)
        assertEquals(0, result.unseenCount)
        assertTrue(result.unseenNames.isEmpty())
        assertEquals(current, result.updatedSeenNames)
    }

    @Test
    fun `adding new files reports exact unseen count and names`() {
        val seen = setOf("msg_001.m4a", "msg_002.m4a")
        val current = setOf("msg_001.m4a", "msg_002.m4a", "msg_003.m4a", "copied_old_mtime.wav")
        val result = FavoriteBadgeDiffEngine.computeDiff(seen, current)

        assertFalse(result.wasInitialBaseline)
        assertEquals(2, result.unseenCount)
        assertEquals(setOf("msg_003.m4a", "copied_old_mtime.wav"), result.unseenNames)
    }

    @Test
    fun `deleting an unseen file before viewing decrements and clears count`() {
        val seen = setOf("msg_001.m4a")
        val afterAdd = FavoriteBadgeDiffEngine.computeDiff(seen, setOf("msg_001.m4a", "msg_002.m4a", "msg_003.m4a"))
        assertEquals(2, afterAdd.unseenCount)

        val afterDeleteOne = FavoriteBadgeDiffEngine.computeDiff(afterAdd.updatedSeenNames, setOf("msg_001.m4a", "msg_003.m4a"))
        assertEquals(1, afterDeleteOne.unseenCount)

        val afterDeleteAll = FavoriteBadgeDiffEngine.computeDiff(afterDeleteOne.updatedSeenNames, setOf("msg_001.m4a"))
        assertEquals(0, afterDeleteAll.unseenCount)
    }

    @Test
    fun `formatBadgeCount formats zero, 1 to 99, and 99 plus`() {
        assertNull(FavoriteBadgeDiffEngine.formatBadgeCount(-5))
        assertNull(FavoriteBadgeDiffEngine.formatBadgeCount(0))
        assertEquals("1", FavoriteBadgeDiffEngine.formatBadgeCount(1))
        assertEquals("42", FavoriteBadgeDiffEngine.formatBadgeCount(42))
        assertEquals("99", FavoriteBadgeDiffEngine.formatBadgeCount(99))
        assertEquals("99+", FavoriteBadgeDiffEngine.formatBadgeCount(100))
        assertEquals("99+", FavoriteBadgeDiffEngine.formatBadgeCount(250))
    }

    @Test
    fun `isEligible accepts local and SAF folders only`() {
        assertTrue(FavoriteBadgeDiffEngine.isEligible(isFolder = true, isNetwork = false, isStorageTileFavorite = false))
        assertFalse(FavoriteBadgeDiffEngine.isEligible(isFolder = false, isNetwork = false, isStorageTileFavorite = false))
        assertFalse(FavoriteBadgeDiffEngine.isEligible(isFolder = true, isNetwork = true, isStorageTileFavorite = false))
        assertFalse(FavoriteBadgeDiffEngine.isEligible(isFolder = true, isNetwork = false, isStorageTileFavorite = true))
    }

    @Test
    fun `isTempFileName filters common in-progress download and pending files`() {
        assertTrue(FavoriteBadgeDiffEngine.isTempFileName("recording.tmp"))
        assertTrue(FavoriteBadgeDiffEngine.isTempFileName("FILE.PARTIAL"))
        assertTrue(FavoriteBadgeDiffEngine.isTempFileName("clip.crdownload"))
        assertTrue(FavoriteBadgeDiffEngine.isTempFileName(".pending-1766690000-msg.m4a"))
        assertTrue(FavoriteBadgeDiffEngine.isTempFileName("   "))
        assertFalse(FavoriteBadgeDiffEngine.isTempFileName("voicemail_001.m4a"))
        assertFalse(FavoriteBadgeDiffEngine.isTempFileName("notes.txt"))
    }

    @Test
    fun `aggregateCounts sums only positive child favorite counts`() {
        val counts = mapOf("fav1" to 3, "fav2" to 7, "fav3" to -1, "other" to 99)
        assertEquals(10, FavoriteBadgeDiffEngine.aggregateCounts(listOf("fav1", "fav2", "fav3", "missing"), counts))
        assertEquals(0, FavoriteBadgeDiffEngine.aggregateCounts(emptyList(), counts))
    }

    @Test
    fun `normalizePath handles trailing slashes, root, and File-collapsed saf paths`() {
        assertEquals("/", FavoriteBadgeDiffEngine.normalizePath("/"))
        assertEquals("/storage/emulated/0/JemRec", FavoriteBadgeDiffEngine.normalizePath("/storage/emulated/0/JemRec/"))
        assertEquals("saf://loc1/Voicemail", FavoriteBadgeDiffEngine.normalizePath("/saf://loc1/Voicemail/"))
        assertEquals("saf://loc1/Voicemail", FavoriteBadgeDiffEngine.normalizePath("/saf:/loc1/Voicemail/"))
        assertEquals("saf://loc1/Voicemail", FavoriteBadgeDiffEngine.normalizePath("saf:/loc1/Voicemail"))
        assertEquals("saf://", FavoriteBadgeDiffEngine.normalizePath("saf:///"))
        assertEquals("saf://", FavoriteBadgeDiffEngine.normalizePath("/saf:"))
    }

    @Test
    fun `coercePollIntervalMinutes accepts 15, 30, 60 and defaults otherwise`() {
        assertEquals(15, FavoriteBadgeDiffEngine.coercePollIntervalMinutes(15))
        assertEquals(30, FavoriteBadgeDiffEngine.coercePollIntervalMinutes(30))
        assertEquals(60, FavoriteBadgeDiffEngine.coercePollIntervalMinutes(60))
        assertEquals(15, FavoriteBadgeDiffEngine.coercePollIntervalMinutes(5))
        assertEquals(15, FavoriteBadgeDiffEngine.coercePollIntervalMinutes(0))
        assertEquals(15, FavoriteBadgeDiffEngine.coercePollIntervalMinutes(120))
    }
}
