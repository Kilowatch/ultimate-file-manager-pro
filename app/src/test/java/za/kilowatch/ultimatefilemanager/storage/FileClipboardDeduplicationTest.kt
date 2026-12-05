package za.kilowatch.ultimatefilemanager.storage

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import za.kilowatch.ultimatefilemanager.network.NetworkFile
import java.io.File

class FileClipboardDeduplicationTest {

    @Before
    fun setUp() {
        FileClipboard.clear()
    }

    @After
    fun tearDown() {
        FileClipboard.clear()
    }

    @Test
    fun singleRemoteFile_countsAsOneAndDeduplicatesOnReinsert() {
        val remoteFile = NetworkFile(name = "movie.mkv", path = "/Movies/movie.mkv", isDirectory = false, size = 1024L, lastModified = 0L)
        FileClipboard.pushRemoteSlot(listOf(remoteFile), FileClipboard.Operation.COPY, shareId = "share1")
        assertEquals(1, FileClipboard.totalItemCount())

        // Re-inserting the same connection + path must NOT inflate count to 2
        FileClipboard.pushRemoteSlot(listOf(remoteFile), FileClipboard.Operation.COPY, shareId = "share1")
        assertEquals(1, FileClipboard.totalItemCount())
        assertEquals(1, FileClipboard.slots.size)
    }

    @Test
    fun samePathDifferentShares_countedAsTwoDistinctItems() {
        val f1 = NetworkFile(name = "readme.txt", path = "/readme.txt", isDirectory = false, size = 10L, lastModified = 0L)
        val f2 = NetworkFile(name = "readme.txt", path = "/readme.txt", isDirectory = false, size = 10L, lastModified = 0L)
        FileClipboard.pushRemoteSlot(listOf(f1), FileClipboard.Operation.COPY, shareId = "shareA")
        FileClipboard.pushRemoteSlot(listOf(f2), FileClipboard.Operation.COPY, shareId = "shareB")

        assertEquals(2, FileClipboard.totalItemCount())
        assertEquals(2, FileClipboard.slots.size)
    }

    @Test
    fun localAndRemoteSnapshotUndo_restoresExactState() {
        val local = File("/tmp/sample.txt")
        val remote = NetworkFile(name = "clip.mp4", path = "/clip.mp4", isDirectory = false, size = 500L, lastModified = 0L)
        FileClipboard.pushLocalSlot(listOf(local), FileClipboard.Operation.COPY, "/tmp")
        FileClipboard.pushRemoteSlot(listOf(remote), FileClipboard.Operation.MOVE, shareId = "nfs1")
        assertEquals(2, FileClipboard.totalItemCount())

        val snapshot = FileClipboard.snapshot()
        FileClipboard.clear()
        assertFalse(FileClipboard.hasItems())
        assertEquals(0, FileClipboard.totalItemCount())

        FileClipboard.restoreSnapshot(snapshot)
        assertTrue(FileClipboard.hasItems())
        assertEquals(2, FileClipboard.totalItemCount())
        assertEquals(FileClipboard.Operation.COPY, FileClipboard.getLocalOperation(local))
        assertEquals(FileClipboard.Operation.MOVE, FileClipboard.getRemoteOperation("nfs1", "/clip.mp4"))
    }

    @Test
    fun removeByRemoteFiles_removesTargetedEntryOnly() {
        val f1 = NetworkFile(name = "a.txt", path = "/a.txt", isDirectory = false, size = 1L, lastModified = 0L)
        val f2 = NetworkFile(name = "b.txt", path = "/b.txt", isDirectory = false, size = 2L, lastModified = 0L)
        FileClipboard.pushRemoteSlot(listOf(f1, f2), FileClipboard.Operation.COPY, shareId = "smb1")
        assertEquals(2, FileClipboard.totalItemCount())

        assertTrue(FileClipboard.removeByRemoteFiles("smb1", listOf("/a.txt")))
        assertEquals(1, FileClipboard.totalItemCount())
        assertEquals(null, FileClipboard.getRemoteOperation("smb1", "/a.txt"))
        assertEquals(FileClipboard.Operation.COPY, FileClipboard.getRemoteOperation("smb1", "/b.txt"))
    }
}
