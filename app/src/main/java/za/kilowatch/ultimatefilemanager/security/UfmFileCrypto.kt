package za.kilowatch.ultimatefilemanager.security

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.security.SecureRandom
import java.util.concurrent.CancellationException
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Pure-JVM streaming authenticated encryption engine for `.ufmenc` files.
 *
 * Binary format:
 * - Magic: `"UFMENC1\0"` (8 bytes)
 * - Flags: 1 byte (`FLAG_ZIPPED_FOLDER = 0x01`)
 * - Salt: 16 bytes
 * - Base Nonce: 12 bytes
 * - PBKDF2 Iterations: 4 bytes (big-endian Int)
 * - Original filename length: 2 bytes (unsigned short)
 * - Original filename: UTF-8 bytes
 * - Payload: sequence of `[1-byte isFinal][4-byte cipherLen][AES-256-GCM ciphertext + 16-byte tag]`
 *   with AAD = `headerBytes || chunkIndex (8B) || isFinal (1B)` and nonce = `baseNonce XOR chunkIndex`.
 */
object UfmFileCrypto {

    const val ENCRYPTED_EXTENSION = "ufmenc"
    const val ENCRYPTED_SUFFIX = ".ufmenc"
    const val FLAG_ZIPPED_FOLDER: Byte = 0x01

    private val MAGIC = byteArrayOf(
        'U'.code.toByte(), 'F'.code.toByte(), 'M'.code.toByte(), 'E'.code.toByte(),
        'N'.code.toByte(), 'C'.code.toByte(), '1'.code.toByte(), 0x00
    )

    private const val SALT_SIZE = 16
    private const val NONCE_SIZE = 12
    private const val TAG_BITS = 128
    private const val TAG_BYTES = 16
    private const val DEFAULT_ITERATIONS = 260_000
    private const val KEY_BITS = 256
    private const val CHUNK_SIZE = 64 * 1024
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val KDF_ALGORITHM = "PBKDF2WithHmacSHA256"

    data class UfmEncHeader(
        val flags: Byte,
        val salt: ByteArray,
        val baseNonce: ByteArray,
        val iterations: Int,
        val originalFileName: String,
        val headerBytes: ByteArray
    ) {
        val isZippedFolder: Boolean
            get() = (flags.toInt() and FLAG_ZIPPED_FOLDER.toInt()) != 0
    }

    fun isEncryptedFileName(name: String): Boolean {
        return name.endsWith(ENCRYPTED_SUFFIX, ignoreCase = true)
    }

    /**
     * Encrypts [input] to [output] using [passphrase] (caller owns and should zero [passphrase] when done).
     */
    fun encryptStream(
        input: InputStream,
        output: OutputStream,
        passphrase: CharArray,
        originalFileName: String,
        isZippedFolder: Boolean = false,
        totalBytes: Long = -1L,
        onProgress: ((bytesProcessed: Long, totalBytes: Long) -> Unit)? = null,
        isCancelled: (() -> Boolean)? = null
    ) {
        require(passphrase.isNotEmpty()) { "Passphrase must not be empty" }
        val nameBytes = originalFileName.toByteArray(Charsets.UTF_8)
        require(nameBytes.size in 1..65535) { "Invalid original file name length" }

        val random = SecureRandom()
        val salt = ByteArray(SALT_SIZE).apply { random.nextBytes(this) }
        val baseNonce = ByteArray(NONCE_SIZE).apply { random.nextBytes(this) }
        val flags: Byte = if (isZippedFolder) FLAG_ZIPPED_FOLDER else 0x00

        val headerOut = ByteArrayOutputStream(64 + nameBytes.size)
        DataOutputStream(headerOut).use { dos ->
            dos.write(MAGIC)
            dos.writeByte(flags.toInt())
            dos.write(salt)
            dos.write(baseNonce)
            dos.writeInt(DEFAULT_ITERATIONS)
            dos.writeShort(nameBytes.size)
            dos.write(nameBytes)
        }
        val headerBytes = headerOut.toByteArray()

        val keyBytes = deriveKey(passphrase, salt, DEFAULT_ITERATIONS)
        val secretKey = SecretKeySpec(keyBytes, "AES")
        val aadBuffer = ByteArray(headerBytes.size + 9)
        System.arraycopy(headerBytes, 0, aadBuffer, 0, headerBytes.size)

        try {
            output.write(headerBytes)
            val dataOut = DataOutputStream(output)
            val readBuf = ByteArray(CHUNK_SIZE)
            var nextBuf = ByteArray(CHUNK_SIZE)

            var currentLen = readFullyUpTo(input, readBuf)
            var chunkIndex = 0L
            var processed = 0L

            while (true) {
                if (isCancelled?.invoke() == true) throw CancellationException("Encryption cancelled")

                val nextLen = if (currentLen == CHUNK_SIZE) readFullyUpTo(input, nextBuf) else 0
                val isFinal: Byte = if (nextLen == 0) 1 else 0

                val cipher = Cipher.getInstance(TRANSFORMATION)
                val nonce = deriveChunkNonce(baseNonce, chunkIndex)
                cipher.init(Cipher.ENCRYPT_MODE, secretKey, GCMParameterSpec(TAG_BITS, nonce))
                fillAad(aadBuffer, headerBytes.size, chunkIndex, isFinal)
                cipher.updateAAD(aadBuffer)

                val encrypted = cipher.doFinal(readBuf, 0, currentLen)
                dataOut.writeByte(isFinal.toInt())
                dataOut.writeInt(encrypted.size)
                dataOut.write(encrypted)

                processed += currentLen
                onProgress?.invoke(processed, totalBytes)

                if (isFinal.toInt() == 1) break

                System.arraycopy(nextBuf, 0, readBuf, 0, nextLen)
                currentLen = nextLen
                chunkIndex++
            }
            dataOut.flush()
        } finally {
            keyBytes.fill(0)
        }
    }

    /**
     * Reads and validates the `.ufmenc` header from [input] without decrypting payload chunks.
     */
    fun readHeader(input: InputStream): UfmEncHeader {
        val din = DataInputStream(input)
        val magic = ByteArray(MAGIC.size)
        try {
            din.readFully(magic)
        } catch (e: EOFException) {
            throw IOException("Not a valid UFM encrypted file (truncated header)", e)
        }
        if (!magic.contentEquals(MAGIC)) {
            throw IOException("Not a valid UFM encrypted file")
        }

        val flags = din.readByte()
        val salt = ByteArray(SALT_SIZE).also { din.readFully(it) }
        val baseNonce = ByteArray(NONCE_SIZE).also { din.readFully(it) }
        val iterations = din.readInt()
        if (iterations !in 10_000..2_000_000) {
            throw IOException("Unsupported PBKDF2 iteration count: $iterations")
        }
        val nameLen = din.readUnsignedShort()
        if (nameLen == 0) {
            throw IOException("Missing original file name in header")
        }
        val nameBytes = ByteArray(nameLen).also { din.readFully(it) }
        val originalName = String(nameBytes, Charsets.UTF_8)

        val headerOut = ByteArrayOutputStream(MAGIC.size + 1 + SALT_SIZE + NONCE_SIZE + 6 + nameLen)
        DataOutputStream(headerOut).use { dos ->
            dos.write(magic)
            dos.writeByte(flags.toInt())
            dos.write(salt)
            dos.write(baseNonce)
            dos.writeInt(iterations)
            dos.writeShort(nameLen)
            dos.write(nameBytes)
        }
        return UfmEncHeader(
            flags = flags,
            salt = salt,
            baseNonce = baseNonce,
            iterations = iterations,
            originalFileName = originalName,
            headerBytes = headerOut.toByteArray()
        )
    }

    /**
     * Decrypts [input] to [output] using [passphrase], verifying header + every chunk via GCM tags.
     * Fails fast on chunk 0 if [passphrase] is incorrect.
     */
    fun decryptStream(
        input: InputStream,
        output: OutputStream,
        passphrase: CharArray,
        totalBytes: Long = -1L,
        onProgress: ((bytesProcessed: Long, totalBytes: Long) -> Unit)? = null,
        isCancelled: (() -> Boolean)? = null
    ): UfmEncHeader {
        require(passphrase.isNotEmpty()) { "Passphrase must not be empty" }
        val header = readHeader(input)
        val keyBytes = deriveKey(passphrase, header.salt, header.iterations)
        val secretKey = SecretKeySpec(keyBytes, "AES")
        val aadBuffer = ByteArray(header.headerBytes.size + 9)
        System.arraycopy(header.headerBytes, 0, aadBuffer, 0, header.headerBytes.size)

        try {
            val din = DataInputStream(input)
            var chunkIndex = 0L
            var processed = 0L
            var sawFinal = false

            while (true) {
                if (isCancelled?.invoke() == true) throw CancellationException("Decryption cancelled")

                val isFinalByte = din.read()
                if (isFinalByte == -1) {
                    if (!sawFinal) {
                        throw AEADBadTagException("Encrypted file is truncated or incomplete")
                    }
                    break
                }
                if (sawFinal) {
                    throw AEADBadTagException("Unexpected trailing data after final encrypted chunk")
                }
                if (isFinalByte != 0 && isFinalByte != 1) {
                    throw IOException("Corrupted chunk framing in encrypted file")
                }
                val isFinal = isFinalByte.toByte()

                val cipherLen = din.readInt()
                if (cipherLen < TAG_BYTES || cipherLen > CHUNK_SIZE + TAG_BYTES) {
                    throw IOException("Invalid encrypted chunk size: $cipherLen")
                }
                val cipherBytes = ByteArray(cipherLen)
                din.readFully(cipherBytes)

                val cipher = Cipher.getInstance(TRANSFORMATION)
                val nonce = deriveChunkNonce(header.baseNonce, chunkIndex)
                cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(TAG_BITS, nonce))
                fillAad(aadBuffer, header.headerBytes.size, chunkIndex, isFinal)
                cipher.updateAAD(aadBuffer)

                val plain = cipher.doFinal(cipherBytes)
                output.write(plain)

                processed += plain.size
                onProgress?.invoke(processed, totalBytes)

                if (isFinal.toInt() == 1) {
                    sawFinal = true
                }
                chunkIndex++
            }
            output.flush()
            return header
        } finally {
            keyBytes.fill(0)
        }
    }

    private fun deriveKey(passphrase: CharArray, salt: ByteArray, iterations: Int): ByteArray {
        val spec = PBEKeySpec(passphrase, salt, iterations, KEY_BITS)
        return try {
            SecretKeyFactory.getInstance(KDF_ALGORITHM).generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    private fun deriveChunkNonce(baseNonce: ByteArray, chunkIndex: Long): ByteArray {
        val nonce = baseNonce.copyOf()
        val idxBytes = ByteBuffer.allocate(8).putLong(chunkIndex).array()
        for (i in 0 until 8) {
            nonce[NONCE_SIZE - 8 + i] = (nonce[NONCE_SIZE - 8 + i].toInt() xor idxBytes[i].toInt()).toByte()
        }
        return nonce
    }

    private fun fillAad(aadBuffer: ByteArray, headerLen: Int, chunkIndex: Long, isFinal: Byte) {
        val idxBytes = ByteBuffer.allocate(8).putLong(chunkIndex).array()
        System.arraycopy(idxBytes, 0, aadBuffer, headerLen, 8)
        aadBuffer[headerLen + 8] = isFinal
    }

    private fun readFullyUpTo(input: InputStream, buffer: ByteArray): Int {
        var offset = 0
        while (offset < buffer.size) {
            val read = input.read(buffer, offset, buffer.size - offset)
            if (read == -1) break
            offset += read
        }
        return offset
    }
}
