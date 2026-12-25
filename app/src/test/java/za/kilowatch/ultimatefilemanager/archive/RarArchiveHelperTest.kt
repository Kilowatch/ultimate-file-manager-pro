package za.kilowatch.ultimatefilemanager.archive

import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RarArchiveHelperTest {

    @Test
    fun parseBaseNameStripsStandardAndMultiVolumeRarSuffixes() {
        assertEquals("movie", RarArchiveEngine.parseBaseName("movie.rar"))
        assertEquals("movie", RarArchiveEngine.parseBaseName("movie.part1.rar"))
        assertEquals("movie", RarArchiveEngine.parseBaseName("movie.part01.rar"))
        assertEquals("movie", RarArchiveEngine.parseBaseName("movie.PART001.RAR"))
        assertEquals("backup", RarArchiveEngine.parseBaseName("backup.r00"))
        assertEquals("backup", RarArchiveEngine.parseBaseName("backup.R99"))
        assertEquals("movie", ArchiveManager.getArchiveBaseName("movie.part1.rar"))
        assertEquals("backup", ArchiveManager.getArchiveBaseName("backup.r00"))
    }

    @Test
    fun isRarVolumeFileAndSplitNamingDetection() {
        assertTrue(RarArchiveEngine.isRarVolumeFile("archive.rar"))
        assertTrue(RarArchiveEngine.isRarVolumeFile("archive.part1.rar"))
        assertTrue(RarArchiveEngine.isRarVolumeFile("archive.r00"))
        assertTrue(ArchiveManager.isSupportedArchiveName("archive.part1.rar"))
        assertTrue(ArchiveManager.isSupportedArchiveName("archive.r00"))
        assertFalse(RarArchiveEngine.isRarVolumeFile("archive.zip"))
        assertFalse(RarArchiveEngine.isRarVolumeFile("readme.txt"))

        assertFalse(RarArchiveEngine.isSplitNamingPattern("archive.rar"))
        assertTrue(RarArchiveEngine.isSplitNamingPattern("archive.part1.rar"))
        assertTrue(RarArchiveEngine.isSplitNamingPattern("archive.r00"))
    }

    @Test
    fun findSiblingVolumesDiscoversMatchingPartsInOrder() {
        val dirFiles = listOf(
            "notes.txt",
            "game.part3.rar",
            "game.part1.rar",
            "game.part2.rar",
            "other.part1.rar"
        )
        val siblings = RarArchiveEngine.findSiblingVolumes(dirFiles, "game.part1.rar")
        assertEquals(listOf("game.part1.rar", "game.part2.rar", "game.part3.rar"), siblings)

        val legacyFiles = listOf("data.r01", "data.rar", "data.r00", "unrelated.r00")
        val legacySiblings = RarArchiveEngine.findSiblingVolumes(legacyFiles, "data.rar")
        assertEquals(listOf("data.rar", "data.r00", "data.r01"), legacySiblings)
    }

    @Test
    fun parseRarErrorMapsTypedGoErrorPrefixes() {
        val pwReq = RarArchiveEngine.parseRarError(Exception("ERR_PASSWORD_REQUIRED: rardecode: incorrect password"))
        assertTrue(pwReq is RarArchiveEngine.PasswordRequiredException)
        assertTrue(RarArchiveEngine.isPasswordRelatedError(pwReq))

        val wrongPw = RarArchiveEngine.parseRarError(Exception("ERR_WRONG_PASSWORD: rardecode: incorrect password"))
        assertTrue(wrongPw is RarArchiveEngine.WrongPasswordException)
        assertTrue(RarArchiveEngine.isPasswordRelatedError(wrongPw))

        val missing = RarArchiveEngine.parseRarError(Exception("ERR_MISSING_VOLUME:movie.part2.rar: open failed"))
        assertTrue(missing is RarArchiveEngine.MissingVolumeException)
        assertEquals("movie.part2.rar", (missing as RarArchiveEngine.MissingVolumeException).volumeName)
        assertFalse(RarArchiveEngine.isPasswordRelatedError(missing))

        val diskFull = RarArchiveEngine.parseRarError(Exception("ERR_DISK_FULL: no space left on device"))
        assertTrue(diskFull is RarArchiveEngine.DiskFullException)

        val corrupt = RarArchiveEngine.parseRarError(Exception("ERR_CORRUPT: RAR signature not found"))
        assertTrue(corrupt is RarArchiveEngine.CorruptArchiveException)

        val cancelled = RarArchiveEngine.parseRarError(Exception("ERR_CANCELLED: Extraction cancelled"))
        assertTrue(cancelled is CancellationException)
    }
}
