package za.kilowatch.ultimatefilemanager.download

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class DownloadChecksumVerifierTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun verify_computesAndMatchesSha256AndMd5() {
        val file = File(tempFolder.newFolder("hash"), "hello.txt")
        file.writeText("hello world")

        // Known standard digests for "hello world"
        val expectedSha256 = "b94d27b9934d3e08a52e52d7da7dabfac484efe37a5380ee9088f7ace2efcde9"
        val expectedMd5 = "5eb63bbbe01eeed093cb22bb8f5acdc3"

        val shaResult = DownloadChecksumVerifier.verify(
            file,
            DownloadChecksumVerifier.Algorithm.SHA256,
            expectedSha256
        )
        assertNotNull(shaResult)
        assertEquals(expectedSha256, shaResult!!.computedHash)
        assertTrue(shaResult.isMatch == true)

        val md5Mismatch = DownloadChecksumVerifier.verify(
            file,
            DownloadChecksumVerifier.Algorithm.MD5,
            "00000000000000000000000000000000"
        )
        assertNotNull(md5Mismatch)
        assertEquals(expectedMd5, md5Mismatch!!.computedHash)
        assertFalse(md5Mismatch.isMatch == true)
    }
}
