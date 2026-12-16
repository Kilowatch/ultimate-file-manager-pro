package za.kilowatch.ultimatefilemanager.network

import org.junit.Assert.assertEquals
import org.junit.Test

class SmbPathResolverTest {

    private val serverModeSmb = NetworkShare(
        id = "smb-root",
        name = "NAS",
        type = ShareType.SMB,
        host = "192.168.10.57",
        port = 445,
        remotePath = "",
        isServerMode = true
    )

    private val shareModeSmb = NetworkShare(
        id = "smb-share",
        name = "Videos",
        type = ShareType.SMB,
        host = "192.168.10.57",
        port = 445,
        remotePath = "/Videos",
        isServerMode = false
    )

    private val ftpShare = NetworkShare(
        id = "ftp-1",
        name = "FTP",
        type = ShareType.FTP,
        host = "192.168.10.57",
        port = 21,
        remotePath = "/pub"
    )

    @Test
    fun serverModeExtractsShareFromFilePathWhenNoOverride() {
        val resolved = SmbPathResolver.resolve(serverModeSmb, null, "/Media/MM/MM (12).mp4")
        assertEquals("/Media", resolved.share.remotePath)
        assertEquals("MM/MM (12).mp4", resolved.filePath)
    }

    @Test
    fun serverModeUsesShareRootOverrideAndStripsOnce() {
        val resolved = SmbPathResolver.resolve(serverModeSmb, "/Media", "/Media/MM/MM (12).mp4")
        assertEquals("/Media", resolved.share.remotePath)
        assertEquals("MM/MM (12).mp4", resolved.filePath)
    }

    @Test
    fun serverModeHandlesRootSlashOverrideWithoutBreakingExtraction() {
        val resolved = SmbPathResolver.resolve(serverModeSmb, "/", "/Media/MM/MM (12).mp4")
        assertEquals("/Media", resolved.share.remotePath)
        assertEquals("MM/MM (12).mp4", resolved.filePath)
    }

    @Test
    fun serverModeNormalizesWindowsBackslashesAndCaseInsensitivePrefix() {
        val resolved = SmbPathResolver.resolve(serverModeSmb, "\\media", "\\MEDIA\\MM\\clip.mp4")
        assertEquals("/media", resolved.share.remotePath)
        assertEquals("MM/clip.mp4", resolved.filePath)
    }

    @Test
    fun serverModeDoesNotDoubleStripAlreadyRelativeFilePath() {
        val preResolvedShare = serverModeSmb.copy(remotePath = "/Media")
        val resolved = SmbPathResolver.resolve(preResolvedShare, null, "MM/MM (12).mp4")
        assertEquals("/Media", resolved.share.remotePath)
        assertEquals("MM/MM (12).mp4", resolved.filePath)
    }

    @Test
    fun serverModeParentDirectoryResolvesSubfolderAndRootCleanly() {
        val sub = SmbPathResolver.resolveParentDirectory(serverModeSmb, "/Media", "/Media/MM/MM (12).mp4")
        assertEquals("/Media", sub.share.remotePath)
        assertEquals("MM", sub.filePath)

        val root = SmbPathResolver.resolveParentDirectory(serverModeSmb, "/Media", "/Media/root_video.mp4")
        assertEquals("/Media", root.share.remotePath)
        assertEquals("", root.filePath)
    }

    @Test
    fun shareModeSmbStripsOptionalSharePrefix() {
        val resolved = SmbPathResolver.resolve(shareModeSmb, null, "/Videos/Action/movie.mkv")
        assertEquals("/Videos", resolved.share.remotePath)
        assertEquals("Action/movie.mkv", resolved.filePath)
    }

    @Test
    fun ftpSharePassesPathThroughUnchanged() {
        val resolved = SmbPathResolver.resolve(ftpShare, "/pub", "/pub/movies/clip.mp4")
        assertEquals("/pub", resolved.share.remotePath)
        assertEquals("/pub/movies/clip.mp4", resolved.filePath)
    }
}
