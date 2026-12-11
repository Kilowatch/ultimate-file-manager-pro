package za.kilowatch.ultimatefilemanager.security

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.CancellationException
import javax.crypto.AEADBadTagException
import kotlin.random.Random

class UfmFileCryptoTest {

    @Test
    fun roundTripEmptyFile() {
        val pass = "test1234".toCharArray()
        val encrypted = ByteArrayOutputStream()
        UfmFileCrypto.encryptStream(
            input = ByteArrayInputStream(ByteArray(0)),
            output = encrypted,
            passphrase = pass,
            originalFileName = "empty.txt",
            isZippedFolder = false
        )

        val decrypted = ByteArrayOutputStream()
        val header = UfmFileCrypto.decryptStream(
            input = ByteArrayInputStream(encrypted.toByteArray()),
            output = decrypted,
            passphrase = pass
        )

        assertEquals("empty.txt", header.originalFileName)
        assertFalse(header.isZippedFolder)
        assertEquals(0, decrypted.size())
    }

    @Test
    fun roundTripMultiChunkAndZippedFolderFlag() {
        val pass = "strongPass99".toCharArray()
        // 150 KB (> 2 chunks of 64 KB)
        val plainBytes = Random(42).nextBytes(150 * 1024 + 37)
        val encrypted = ByteArrayOutputStream()

        var lastProgress = 0L
        UfmFileCrypto.encryptStream(
            input = ByteArrayInputStream(plainBytes),
            output = encrypted,
            passphrase = pass,
            originalFileName = "Docs_Backup.zip",
            isZippedFolder = true,
            totalBytes = plainBytes.size.toLong(),
            onProgress = { processed, _ -> lastProgress = processed }
        )
        assertEquals(plainBytes.size.toLong(), lastProgress)

        val headerOnly = UfmFileCrypto.readHeader(ByteArrayInputStream(encrypted.toByteArray()))
        assertEquals("Docs_Backup.zip", headerOnly.originalFileName)
        assertTrue(headerOnly.isZippedFolder)

        val decrypted = ByteArrayOutputStream()
        val header = UfmFileCrypto.decryptStream(
            input = ByteArrayInputStream(encrypted.toByteArray()),
            output = decrypted,
            passphrase = pass
        )

        assertEquals("Docs_Backup.zip", header.originalFileName)
        assertTrue(header.isZippedFolder)
        assertArrayEquals(plainBytes, decrypted.toByteArray())
    }

    @Test
    fun wrongPassphraseThrowsAeadBadTag() {
        val encrypted = ByteArrayOutputStream()
        UfmFileCrypto.encryptStream(
            input = ByteArrayInputStream("sensitive data".toByteArray()),
            output = encrypted,
            passphrase = "correct-pass".toCharArray(),
            originalFileName = "secret.txt"
        )

        try {
            UfmFileCrypto.decryptStream(
                input = ByteArrayInputStream(encrypted.toByteArray()),
                output = ByteArrayOutputStream(),
                passphrase = "wrong-pass".toCharArray()
            )
            fail("Expected AEADBadTagException for wrong passphrase")
        } catch (_: AEADBadTagException) {
            // Expected
        }
    }

    @Test
    fun truncatedStreamThrowsAeadBadTag() {
        val plainBytes = Random(7).nextBytes(140 * 1024)
        val encrypted = ByteArrayOutputStream()
        UfmFileCrypto.encryptStream(
            input = ByteArrayInputStream(plainBytes),
            output = encrypted,
            passphrase = "pass1234".toCharArray(),
            originalFileName = "archive.bin"
        )

        val raw = encrypted.toByteArray()
        // Truncate the last 32 bytes (cuts off final chunk)
        val truncated = raw.copyOf(raw.size - 32)
        try {
            UfmFileCrypto.decryptStream(
                input = ByteArrayInputStream(truncated),
                output = ByteArrayOutputStream(),
                passphrase = "pass1234".toCharArray()
            )
            fail("Expected failure for truncated stream")
        } catch (_: AEADBadTagException) {
            // Expected
        } catch (_: IOException) {
            // Also acceptable if truncated mid-frame
        }
    }

    @Test
    fun tamperedCiphertextThrowsAeadBadTag() {
        val encrypted = ByteArrayOutputStream()
        UfmFileCrypto.encryptStream(
            input = ByteArrayInputStream("hello world".toByteArray()),
            output = encrypted,
            passphrase = "pass1234".toCharArray(),
            originalFileName = "hello.txt"
        )

        val raw = encrypted.toByteArray()
        raw[raw.size - 5] = (raw[raw.size - 5].toInt() xor 0xFF).toByte()
        try {
            UfmFileCrypto.decryptStream(
                input = ByteArrayInputStream(raw),
                output = ByteArrayOutputStream(),
                passphrase = "pass1234".toCharArray()
            )
            fail("Expected AEADBadTagException for tampered ciphertext")
        } catch (_: AEADBadTagException) {
            // Expected
        }
    }

    @Test
    fun cancellationAbortsEncryption() {
        val plainBytes = ByteArray(128 * 1024)
        var calls = 0
        try {
            UfmFileCrypto.encryptStream(
                input = ByteArrayInputStream(plainBytes),
                output = ByteArrayOutputStream(),
                passphrase = "pass1234".toCharArray(),
                originalFileName = "cancel.bin",
                isCancelled = { ++calls >= 2 }
            )
            fail("Expected CancellationException")
        } catch (_: CancellationException) {
            // Expected
        }
    }

    @Test
    fun isEncryptedFileNameChecksSuffixCaseInsensitively() {
        assertTrue(UfmFileCrypto.isEncryptedFileName("photo.jpg.ufmenc"))
        assertTrue(UfmFileCrypto.isEncryptedFileName("DOCS.ZIP.UFMENC"))
        assertFalse(UfmFileCrypto.isEncryptedFileName("photo.jpg"))
        assertFalse(UfmFileCrypto.isEncryptedFileName("ufmenc.txt"))
    }
}
