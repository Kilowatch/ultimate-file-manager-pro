package za.kilowatch.ultimatefilemanager.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import za.kilowatch.ultimatefilemanager.download.DownloadChecksumVerifier
import java.io.File
import java.io.FileNotFoundException

class MissingFileResilienceTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `TransferRetryPolicy classifies ENOENT and SMB or NFS missing markers as TERMINAL`() {
        val enoent = FileNotFoundException(
            "/storage/emulated/0/Documents/Chats/PTT-20250421-WA0003.opus: open failed: ENOENT (No such file or directory)"
        )
        assertEquals(TransferRetryPolicy.RetryClass.TERMINAL, TransferRetryPolicy.classify(enoent))
        assertEquals(
            TransferRetryPolicy.RetryClass.TERMINAL,
            TransferRetryPolicy.classify(RuntimeException("NFS3ERR_NOENT"))
        )
        assertEquals(
            TransferRetryPolicy.RetryClass.TERMINAL,
            TransferRetryPolicy.classify(RuntimeException("STATUS_OBJECT_NAME_NOT_FOUND"))
        )
    }

    @Test
    fun `TransferOutcomeTracker maps FileNotFoundException ENOENT to NOT_FOUND and continues batch`() {
        val tracker = TransferOutcomeTracker()
        tracker.recordSuccess()
        tracker.recordFailure(
            name = "PTT-20250421-WA0003.opus",
            throwable = FileNotFoundException("open failed: ENOENT (No such file or directory)")
        )
        tracker.recordSuccess()

        assertEquals(2, tracker.succeededCount)
        assertEquals(1, tracker.failedItems.size)
        assertEquals(TransferErrorCategory.NOT_FOUND, tracker.failedItems.first().category)
    }

    @Test
    fun `DownloadChecksumVerifier returns null instead of throwing on TOCTOU vanished file`() {
        // Simulate a file that passes exists() && isFile checks, then vanishes before FileInputStream opens it
        val vanishedToctouFile = object : File(tempFolder.root, "PTT-20250421-WA0003.opus") {
            override fun exists(): Boolean = true
            override fun isFile(): Boolean = true
            override fun length(): Long = 1024L
        }

        val hash = DownloadChecksumVerifier.computeHash(
            file = vanishedToctouFile,
            algorithm = DownloadChecksumVerifier.Algorithm.SHA256
        )
        assertNull("TOCTOU vanished file must return null instead of throwing FileNotFoundException", hash)
    }
}
