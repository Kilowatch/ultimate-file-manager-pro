package za.kilowatch.ultimatefilemanager.util

import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.nio.file.NoSuchFileException

class LocalFileErrorClassifierTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `direct FileNotFoundException is classified as missing file`() {
        val ex = FileNotFoundException(
            "/storage/emulated/0/Documents/Chats/PTT-20250421-WA0003.opus: open failed: ENOENT (No such file or directory)"
        )
        assertTrue(LocalFileErrorClassifier.isMissingFileError(ex))
    }

    @Test
    fun `nested NoSuchFileException or ENOENT cause is classified as missing file`() {
        val nioEx = IOException("wrapper", NoSuchFileException("/tmp/missing.opus"))
        assertTrue(LocalFileErrorClassifier.isMissingFileError(nioEx))

        val errnoLike = RuntimeException("read failed", IOException("open failed: ENOENT (No such file or directory)"))
        assertTrue(LocalFileErrorClassifier.isMissingFileError(errnoLike))
    }

    @Test
    fun `non-missing IO errors are not classified as missing file`() {
        assertFalse(LocalFileErrorClassifier.isMissingFileError(IOException("EACCES (Permission denied)")))
        assertFalse(LocalFileErrorClassifier.isMissingFileError(IOException("ENOSPC (No space left on device)")))
        assertFalse(LocalFileErrorClassifier.isMissingFileError(null))
    }

    @Test
    fun `CancellationException is never classified as missing file and is rethrown`() {
        val cancel = CancellationException("ENOENT cancellation should still cancel")
        assertFalse(LocalFileErrorClassifier.isMissingFileError(cancel))

        var rethrown = false
        try {
            LocalFileErrorClassifier.rethrowIfCancellation(cancel)
        } catch (_: CancellationException) {
            rethrown = true
        }
        assertTrue(rethrown)
    }

    @Test
    fun `openLocalInputStreamOrNull returns null for missing file and opens existing file`() {
        val missing = File(tempFolder.root, "PTT-20250421-WA0003.opus")
        assertNull(LocalFileErrorClassifier.openLocalInputStreamOrNull(missing))

        val existing = tempFolder.newFile("sample.opus").apply { writeText("opus-data") }
        val stream = LocalFileErrorClassifier.openLocalInputStreamOrNull(existing)
        assertNotNull(stream)
        stream!!.use { assertEquals("opus-data", it.bufferedReader().readText()) }
    }

    @Test
    fun `BatchSkipSummary reports allMissing and hasSkippedMissing accurately`() {
        val partial = BatchSkipSummary(succeededCount = 3, skippedMissingCount = 1, failedCount = 0)
        assertTrue(partial.hasSkippedMissing)
        assertFalse(partial.allMissing)

        val allGone = BatchSkipSummary(succeededCount = 0, skippedMissingCount = 2, failedCount = 0)
        assertTrue(allGone.hasSkippedMissing)
        assertTrue(allGone.allMissing)
    }
}
