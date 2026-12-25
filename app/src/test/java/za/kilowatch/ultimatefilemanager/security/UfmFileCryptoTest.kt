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
        val plainBytes = ByteArray(2 * UfmFileCrypto.DEFAULT_CHUNK_SIZE + 1024)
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

    @Test
    fun legacy64KbChunkFileDecryptsCleanly() {
        val plainBytes = ByteArray(150 * 1024) { (it * 17 + 3).toByte() }
        val encrypted = ByteArrayOutputStream()
        UfmFileCrypto.encryptStream(
            input = ByteArrayInputStream(plainBytes),
            output = encrypted,
            passphrase = "legacy-pass".toCharArray(),
            originalFileName = "legacy64k.bin",
            chunkSize = 64 * 1024
        )
        val decrypted = ByteArrayOutputStream()
        val header = UfmFileCrypto.decryptStream(
            input = ByteArrayInputStream(encrypted.toByteArray()),
            output = decrypted,
            passphrase = "legacy-pass".toCharArray()
        )
        assertEquals("legacy64k.bin", header.originalFileName)
        assertArrayEquals(plainBytes, decrypted.toByteArray())
    }

    @Test
    fun multiMegabyte1MbChunksAndPreReadHeaderRoundTrip() {
        val plainBytes = ByteArray(2 * 1024 * 1024 + 123_456) { (it * 29 + 11).toByte() }
        val encrypted = ByteArrayOutputStream()
        UfmFileCrypto.encryptStream(
            input = ByteArrayInputStream(plainBytes),
            output = encrypted,
            passphrase = "fast-1mb-pass".toCharArray(),
            originalFileName = "big_video.mp4"
        )
        val bis = ByteArrayInputStream(encrypted.toByteArray())
        val preHeader = UfmFileCrypto.readHeader(bis)
        assertEquals("big_video.mp4", preHeader.originalFileName)

        val decrypted = ByteArrayOutputStream()
        UfmFileCrypto.decryptStream(
            input = bis,
            output = decrypted,
            passphrase = "fast-1mb-pass".toCharArray(),
            preReadHeader = preHeader
        )
        assertArrayEquals(plainBytes, decrypted.toByteArray())
    }

    @Test
    fun batchDerivedKeySessionAndCacheRoundTripAndCloseGuard() {
        val pass = "batch-secret-99".toCharArray()
        val files = listOf(
            "a.txt" to "Alpha content".toByteArray(),
            "b.bin" to ByteArray(70_000) { (it % 251).toByte() },
            "c.empty" to ByteArray(0)
        )
        val encryptedBlobs = mutableListOf<ByteArray>()

        val session = UfmFileCrypto.DerivedKeySession.create(pass)
        session.use { s ->
            for ((name, data) in files) {
                val out = ByteArrayOutputStream()
                UfmFileCrypto.encryptStream(
                    input = ByteArrayInputStream(data),
                    output = out,
                    passphrase = pass,
                    originalFileName = name,
                    keySession = s
                )
                encryptedBlobs.add(out.toByteArray())
            }
        }
        assertTrue(session.isClosed())
        try {
            UfmFileCrypto.encryptStream(
                input = ByteArrayInputStream(ByteArray(4)),
                output = ByteArrayOutputStream(),
                passphrase = pass,
                originalFileName = "closed.bin",
                keySession = session
            )
            fail("Expected IllegalStateException for closed DerivedKeySession")
        } catch (_: IllegalStateException) {
            // Expected
        }

        val cache = UfmFileCrypto.DerivedKeyCache(pass)
        cache.use { c ->
            files.forEachIndexed { idx, (name, expected) ->
                val out = ByteArrayOutputStream()
                val hdr = UfmFileCrypto.decryptStream(
                    input = ByteArrayInputStream(encryptedBlobs[idx]),
                    output = out,
                    passphrase = pass,
                    keyCache = c
                )
                assertEquals(name, hdr.originalFileName)
                assertArrayEquals(expected, out.toByteArray())
            }
        }
        try {
            cache.getOrDerive(ByteArray(16), 260_000)
            fail("Expected IllegalStateException for closed DerivedKeyCache")
        } catch (_: IllegalStateException) {
            // Expected
        }
    }

    @Test
    fun streamingZipEncryptAndDecryptStreamsRoundTrip() {
        val pass = "zip-stream-pass".toCharArray()
        val encrypted = ByteArrayOutputStream()
        val payloadA = "Hello streaming zip!".toByteArray()
        val payloadB = ByteArray(1_200_000) { (it * 7).toByte() }

        val ufmOut = UfmFileCrypto.UfmEncryptingOutputStream(
            rawOut = encrypted,
            passphrase = pass,
            originalFileName = "MyFolder.zip",
            isZippedFolder = true
        )
        java.util.zip.ZipOutputStream(ufmOut).use { zos ->
            zos.putNextEntry(java.util.zip.ZipEntry("MyFolder/hello.txt"))
            zos.write(payloadA)
            zos.closeEntry()
            zos.putNextEntry(java.util.zip.ZipEntry("MyFolder/large.bin"))
            zos.write(payloadB)
            zos.closeEntry()
            zos.finish()
            ufmOut.finish()
        }

        val extracted = mutableMapOf<String, ByteArray>()
        UfmFileCrypto.UfmDecryptingInputStream(
            rawIn = ByteArrayInputStream(encrypted.toByteArray()),
            passphrase = pass
        ).use { ufmIn ->
            assertTrue(ufmIn.header.isZippedFolder)
            val nonClosing = object : java.io.FilterInputStream(ufmIn) {
                override fun close() {}
            }
            java.util.zip.ZipInputStream(nonClosing).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    extracted[entry.name] = zis.readBytes()
                    zis.closeEntry()
                    entry = zis.nextEntry
                }
            }
            // Drain remaining bytes to verify final GCM tag and EOF cleanly.
            val drain = ByteArray(1024)
            while (ufmIn.read(drain) != -1) {}
        }

        assertArrayEquals(payloadA, extracted["MyFolder/hello.txt"])
        assertArrayEquals(payloadB, extracted["MyFolder/large.bin"])
    }
}
