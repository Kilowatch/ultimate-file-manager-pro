package za.kilowatch.ultimatefilemanager.network

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test

class SmbShareClientPathTest {

    private val shareA = NetworkShare(
        type = ShareType.SMB,
        host = "192.168.1.10",
        port = 445,
        remotePath = "/A"
    )

    private val serverModeRoot = NetworkShare(
        type = ShareType.SMB,
        host = "192.168.1.10",
        port = 445,
        remotePath = "",
        isServerMode = true
    )

    @Test
    fun `splitSharePath preserves subfolder with exact same name as share`() {
        val (share, inner) = SmbShareClient.splitSharePath("/A", "A")
        assertEquals("A", share)
        assertEquals("A", inner)
    }

    @Test
    fun `splitSharePath preserves case-insensitive same-name subfolder`() {
        val (share, inner) = SmbShareClient.splitSharePath("/A", "a")
        assertEquals("A", share)
        assertEquals("a", inner)
    }

    @Test
    fun `splitSharePath preserves nested path starting with share name`() {
        val (share, inner) = SmbShareClient.splitSharePath("/A", "A/sub/A")
        assertEquals("A", share)
        assertEquals("A\\sub\\A", inner)
    }

    @Test
    fun `splitSharePath preserves subfolder matching base inner segment`() {
        val (share, inner) = SmbShareClient.splitSharePath("/A/Sub", "Sub")
        assertEquals("A", share)
        assertEquals("Sub\\Sub", inner)
    }

    @Test
    fun `splitSharePath extracts share name when basePath is empty (server mode root)`() {
        val (share1, inner1) = SmbShareClient.splitSharePath("", "/A/sub")
        assertEquals("A", share1)
        assertEquals("sub", inner1)

        val (share2, inner2) = SmbShareClient.splitSharePath("", "/A/A")
        assertEquals("A", share2)
        assertEquals("A", inner2)
    }

    @Test
    fun `splitSharePath returns empty inner path when subPath is blank`() {
        val (share, inner) = SmbShareClient.splitSharePath("/A", "")
        assertEquals("A", share)
        assertEquals("", inner)
    }

    @Test
    fun `splitSharePath handles Windows backslashes, whitespace-padded slashes, and multi-segment base`() {
        assertEquals("A" to "Sub\\a\\b", SmbShareClient.splitSharePath("\\A\\Sub\\", "\\a\\b\\"))
        assertEquals("A" to "sub", SmbShareClient.splitSharePath(" / ", "A/sub"))
        assertEquals("" to "", SmbShareClient.splitSharePath("///", "   "))
        assertEquals("A" to "Sub\\Deep", SmbShareClient.splitSharePath("/A/Sub/Deep", ""))
    }

    @Test
    fun `mkdir rejects blank shareName or empty innerPath before hitting native SMB`() {
        try {
            SmbShareClient.mkdir(shareA, "")
            fail("Expected IllegalArgumentException for empty innerPath")
        } catch (_: IllegalArgumentException) { /* expected */ }

        try {
            SmbShareClient.mkdir(serverModeRoot, "ShareOnly")
            fail("Expected IllegalArgumentException for server-mode root with no subfolder")
        } catch (_: IllegalArgumentException) { /* expected */ }

        try {
            SmbShareClient.mkdir(serverModeRoot, "")
            fail("Expected IllegalArgumentException for blank shareName")
        } catch (_: IllegalArgumentException) { /* expected */ }
    }

    @Test
    fun `deleteDir, deleteFile, and rename reject share root and cross-share rename`() = runBlocking {
        try {
            SmbShareClient.deleteDir(shareA, "")
            fail("Expected IllegalArgumentException refusing to delete share root")
        } catch (_: IllegalArgumentException) { /* expected */ }

        try {
            SmbShareClient.deleteFile(shareA, "")
            fail("Expected IllegalArgumentException refusing to delete share root")
        } catch (_: IllegalArgumentException) { /* expected */ }

        try {
            SmbShareClient.rename(serverModeRoot, "/ShareA/file.txt", "/ShareB/file.txt")
            fail("Expected IllegalArgumentException for cross-share rename")
        } catch (_: IllegalArgumentException) { /* expected */ }
    }
}
