package za.kilowatch.ultimatefilemanager.security

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.SecureRandom
import java.util.concurrent.CancellationException
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Pure-JVM streaming authenticated encryption engine for `.ufmenc` files.
 *
 * Binary format (`UFMENC1\0`, unchanged for 100% backward compatibility):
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
    const val DEFAULT_CHUNK_SIZE = 1024 * 1024          // 1 MB write chunks (16x fewer GCM transitions)
    private const val MAX_DECRYPT_CHUNK_SIZE = 4 * 1024 * 1024 // Accepts legacy 64 KB & new 1 MB chunks
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val KDF_ALGORITHM = "PBKDF2WithHmacSHA256"
    private const val PROGRESS_BYTE_STEP = 256L * 1024L
    private const val PROGRESS_TIME_STEP_MS = 100L

    private val sharedRandom = SecureRandom()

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

    /**
     * Reusable PBKDF2-derived AES-256 key session for multi-file batch encryption.
     * Each file in the batch still generates its own fresh random 96-bit [baseNonce]
     * and authenticates its full [headerBytes] (including filename) in GCM AAD.
     * Always close in a `use {}` block to zero raw key bytes.
     */
    class DerivedKeySession private constructor(
        val salt: ByteArray,
        val iterations: Int,
        val secretKey: SecretKeySpec
    ) : AutoCloseable {
        @Volatile
        private var closed = false

        fun isClosed(): Boolean = closed

        override fun close() {
            closed = true
        }

        companion object {
            fun create(passphrase: CharArray, iterations: Int = DEFAULT_ITERATIONS): DerivedKeySession {
                require(passphrase.isNotEmpty()) { "Passphrase must not be empty" }
                val salt = ByteArray(SALT_SIZE).apply { sharedRandom.nextBytes(this) }
                val keyBytes = deriveKey(passphrase, salt, iterations)
                val spec = try {
                    SecretKeySpec(keyBytes, "AES")
                } finally {
                    keyBytes.fill(0)
                }
                return DerivedKeySession(salt, iterations, spec)
            }
        }
    }

    /**
     * Thread-safe `(salt, iterations) -> SecretKeySpec` cache for multi-file batch decryption.
     * Avoids redundant 260,000-iteration PBKDF2 derivations across files encrypted in the same batch.
     * Always close in a `use {}` block to zero the passphrase copy and release cached keys.
     */
    class DerivedKeyCache(passphrase: CharArray) : AutoCloseable {
        private val passphraseCopy: CharArray = passphrase.copyOf()
        private val secretKeys = ConcurrentHashMap<String, SecretKeySpec>()
        @Volatile
        private var closed = false

        fun getOrDerive(salt: ByteArray, iterations: Int): SecretKeySpec {
            check(!closed) { "DerivedKeyCache is closed" }
            val cacheKey = buildSaltCacheKey(salt, iterations)
            secretKeys[cacheKey]?.let { return it }
            return synchronized(this) {
                check(!closed) { "DerivedKeyCache is closed" }
                secretKeys[cacheKey]?.let { return@synchronized it }
                val keyBytes = deriveKey(passphraseCopy, salt, iterations)
                val spec = try {
                    SecretKeySpec(keyBytes, "AES")
                } finally {
                    keyBytes.fill(0)
                }
                secretKeys[cacheKey] = spec
                spec
            }
        }

        override fun close() {
            synchronized(this) {
                if (closed) return
                closed = true
                passphraseCopy.fill('\u0000')
                secretKeys.clear()
            }
        }

        private fun buildSaltCacheKey(salt: ByteArray, iterations: Int): String {
            val sb = StringBuilder(salt.size * 2 + 12)
            for (b in salt) {
                val v = b.toInt() and 0xFF
                sb.append(HEX_CHARS[v ushr 4])
                sb.append(HEX_CHARS[v and 0x0F])
            }
            sb.append(':')
            sb.append(iterations)
            return sb.toString()
        }

        companion object {
            private val HEX_CHARS = "0123456789abcdef".toCharArray()
        }
    }

    fun isEncryptedFileName(name: String): Boolean {
        return name.endsWith(ENCRYPTED_SUFFIX, ignoreCase = true)
    }

    /**
     * Encrypts [input] to [output] using [passphrase] (or an optional pre-derived [keySession]).
     */
    fun encryptStream(
        input: InputStream,
        output: OutputStream,
        passphrase: CharArray,
        originalFileName: String,
        isZippedFolder: Boolean = false,
        totalBytes: Long = -1L,
        onProgress: ((bytesProcessed: Long, totalBytes: Long) -> Unit)? = null,
        isCancelled: (() -> Boolean)? = null,
        keySession: DerivedKeySession? = null,
        chunkSize: Int = DEFAULT_CHUNK_SIZE
    ) {
        require(passphrase.isNotEmpty() || keySession != null) { "Passphrase must not be empty" }
        if (keySession != null) check(!keySession.isClosed()) { "DerivedKeySession is closed" }
        require(chunkSize in 1024..MAX_DECRYPT_CHUNK_SIZE) { "Invalid chunk size: $chunkSize" }
        val nameBytes = originalFileName.toByteArray(Charsets.UTF_8)
        require(nameBytes.size in 1..65535) { "Invalid original file name length" }

        val salt = keySession?.salt ?: ByteArray(SALT_SIZE).apply { sharedRandom.nextBytes(this) }
        val iterations = keySession?.iterations ?: DEFAULT_ITERATIONS
        val baseNonce = ByteArray(NONCE_SIZE).apply { sharedRandom.nextBytes(this) }
        val flags: Byte = if (isZippedFolder) FLAG_ZIPPED_FOLDER else 0x00

        val headerBytes = buildHeaderBytes(flags, salt, baseNonce, iterations, nameBytes)

        val ownedKeyBytes: ByteArray? = if (keySession == null) deriveKey(passphrase, salt, iterations) else null
        val secretKey = keySession?.secretKey ?: SecretKeySpec(ownedKeyBytes!!, "AES")

        val cipher = Cipher.getInstance(TRANSFORMATION)
        val aadBuffer = ByteArray(headerBytes.size + 9)
        System.arraycopy(headerBytes, 0, aadBuffer, 0, headerBytes.size)
        val nonceBuf = ByteArray(NONCE_SIZE)

        try {
            output.write(headerBytes)
            val dataOut = DataOutputStream(output)
            var readBuf = ByteArray(chunkSize)
            var nextBuf = ByteArray(chunkSize)
            val outBuf = ByteArray(chunkSize + TAG_BYTES)

            var currentLen = readFullyUpTo(input, readBuf)
            var chunkIndex = 0L
            var processed = 0L
            var lastReportedBytes = 0L
            var lastReportTimeMs = System.currentTimeMillis()

            while (true) {
                if (isCancelled?.invoke() == true) throw CancellationException("Encryption cancelled")

                val nextLen = if (currentLen == chunkSize) readFullyUpTo(input, nextBuf) else 0
                val isFinal: Byte = if (nextLen == 0) 1 else 0

                fillChunkNonce(baseNonce, chunkIndex, nonceBuf)
                cipher.init(Cipher.ENCRYPT_MODE, secretKey, GCMParameterSpec(TAG_BITS, nonceBuf))
                fillAad(aadBuffer, headerBytes.size, chunkIndex, isFinal)
                cipher.updateAAD(aadBuffer)

                val outLen = cipher.doFinal(readBuf, 0, currentLen, outBuf, 0)
                dataOut.writeByte(isFinal.toInt())
                dataOut.writeInt(outLen)
                dataOut.write(outBuf, 0, outLen)

                processed += currentLen
                if (onProgress != null) {
                    val now = System.currentTimeMillis()
                    if (isFinal.toInt() == 1 ||
                        processed - lastReportedBytes >= PROGRESS_BYTE_STEP ||
                        now - lastReportTimeMs >= PROGRESS_TIME_STEP_MS
                    ) {
                        lastReportedBytes = processed
                        lastReportTimeMs = now
                        onProgress.invoke(processed, totalBytes)
                    }
                }

                if (isFinal.toInt() == 1) break

                // Swap buffer references — zero memory copy.
                val tmp = readBuf
                readBuf = nextBuf
                nextBuf = tmp
                currentLen = nextLen
                chunkIndex++
            }
            dataOut.flush()
        } finally {
            ownedKeyBytes?.fill(0)
        }
    }

    /**
     * Streaming [OutputStream] that writes directly in the `UFMENC1\0` chunked AES-256-GCM format.
     * Ideal for single-pass `ZipOutputStream(UfmEncryptingOutputStream(...))` with zero temp files.
     * Call [finish] before closing on normal completion; closing without [finish] aborts cleanly
     * without emitting a misleading final authenticated chunk.
     */
    class UfmEncryptingOutputStream(
        private val rawOut: OutputStream,
        passphrase: CharArray,
        originalFileName: String,
        isZippedFolder: Boolean = false,
        private val totalBytes: Long = -1L,
        private val onProgress: ((bytesProcessed: Long, totalBytes: Long) -> Unit)? = null,
        private val isCancelled: (() -> Boolean)? = null,
        keySession: DerivedKeySession? = null,
        private val chunkSize: Int = DEFAULT_CHUNK_SIZE
    ) : OutputStream() {

        private val dataOut = DataOutputStream(rawOut)
        private val ownedKeyBytes: ByteArray?
        private val secretKey: SecretKeySpec
        private val baseNonce: ByteArray
        private val headerBytes: ByteArray
        private val cipher: Cipher
        private val aadBuffer: ByteArray
        private val nonceBuf = ByteArray(NONCE_SIZE)
        private val stageBuf = ByteArray(chunkSize)
        private val outBuf = ByteArray(chunkSize + TAG_BYTES)

        private var stagePos = 0
        private var chunkIndex = 0L
        private var processed = 0L
        private var lastReportedBytes = 0L
        private var lastReportTimeMs = System.currentTimeMillis()
        private var finished = false
        private var closed = false
        private val singleByte = ByteArray(1)

        init {
            require(passphrase.isNotEmpty() || keySession != null) { "Passphrase must not be empty" }
            if (keySession != null) check(!keySession.isClosed()) { "DerivedKeySession is closed" }
            require(chunkSize in 1024..MAX_DECRYPT_CHUNK_SIZE) { "Invalid chunk size: $chunkSize" }
            val nameBytes = originalFileName.toByteArray(Charsets.UTF_8)
            require(nameBytes.size in 1..65535) { "Invalid original file name length" }

            val salt = keySession?.salt ?: ByteArray(SALT_SIZE).apply { sharedRandom.nextBytes(this) }
            val iterations = keySession?.iterations ?: DEFAULT_ITERATIONS
            baseNonce = ByteArray(NONCE_SIZE).apply { sharedRandom.nextBytes(this) }
            val flags: Byte = if (isZippedFolder) FLAG_ZIPPED_FOLDER else 0x00

            headerBytes = buildHeaderBytes(flags, salt, baseNonce, iterations, nameBytes)
            ownedKeyBytes = if (keySession == null) deriveKey(passphrase, salt, iterations) else null
            secretKey = keySession?.secretKey ?: SecretKeySpec(ownedKeyBytes!!, "AES")
            cipher = Cipher.getInstance(TRANSFORMATION)
            aadBuffer = ByteArray(headerBytes.size + 9)
            System.arraycopy(headerBytes, 0, aadBuffer, 0, headerBytes.size)

            try {
                rawOut.write(headerBytes)
            } catch (t: Throwable) {
                ownedKeyBytes?.fill(0)
                throw t
            }
        }

        override fun write(b: Int) {
            singleByte[0] = b.toByte()
            write(singleByte, 0, 1)
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            if (closed || finished) throw IOException("Stream already finished or closed")
            if (off < 0 || len < 0 || off > b.size - len) {
                throw IndexOutOfBoundsException("off=$off, len=$len, size=${b.size}")
            }
            var srcOff = off
            var remaining = len
            while (remaining > 0) {
                if (isCancelled?.invoke() == true) throw CancellationException("Encryption cancelled")
                val space = chunkSize - stagePos
                val toCopy = minOf(space, remaining)
                System.arraycopy(b, srcOff, stageBuf, stagePos, toCopy)
                stagePos += toCopy
                srcOff += toCopy
                remaining -= toCopy

                // Flush a non-final chunk only when strictly more data will follow or buffer is full
                // and we have more bytes right now. If buffer is full and remaining == 0, keep it
                // staged until either more bytes arrive or finish() marks it isFinal = 1.
                if (stagePos == chunkSize && remaining > 0) {
                    emitChunk(isFinal = 0)
                }
            }
        }

        fun finish() {
            if (closed) throw IOException("Stream is closed")
            if (finished) return
            if (isCancelled?.invoke() == true) throw CancellationException("Encryption cancelled")
            emitChunk(isFinal = 1)
            dataOut.flush()
            finished = true
        }

        private fun emitChunk(isFinal: Byte) {
            fillChunkNonce(baseNonce, chunkIndex, nonceBuf)
            cipher.init(Cipher.ENCRYPT_MODE, secretKey, GCMParameterSpec(TAG_BITS, nonceBuf))
            fillAad(aadBuffer, headerBytes.size, chunkIndex, isFinal)
            cipher.updateAAD(aadBuffer)

            val outLen = cipher.doFinal(stageBuf, 0, stagePos, outBuf, 0)
            dataOut.writeByte(isFinal.toInt())
            dataOut.writeInt(outLen)
            dataOut.write(outBuf, 0, outLen)

            processed += stagePos
            stagePos = 0
            chunkIndex++

            if (onProgress != null) {
                val now = System.currentTimeMillis()
                if (isFinal.toInt() == 1 ||
                    processed - lastReportedBytes >= PROGRESS_BYTE_STEP ||
                    now - lastReportTimeMs >= PROGRESS_TIME_STEP_MS
                ) {
                    lastReportedBytes = processed
                    lastReportTimeMs = now
                    onProgress.invoke(processed, totalBytes)
                }
            }
        }

        override fun flush() {
            dataOut.flush()
        }

        override fun close() {
            if (closed) return
            closed = true
            try {
                rawOut.close()
            } finally {
                ownedKeyBytes?.fill(0)
            }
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

        val headerBytes = buildHeaderBytes(flags, salt, baseNonce, iterations, nameBytes)
        return UfmEncHeader(
            flags = flags,
            salt = salt,
            baseNonce = baseNonce,
            iterations = iterations,
            originalFileName = originalName,
            headerBytes = headerBytes
        )
    }

    /**
     * Decrypts [input] to [output] using [passphrase], verifying header + every chunk via GCM tags.
     * Pass [preReadHeader] if the caller has already consumed the header from [input] (avoids double open).
     * Pass [keyCache] in batch decryption to reuse PBKDF2 keys across files sharing the same salt.
     */
    fun decryptStream(
        input: InputStream,
        output: OutputStream,
        passphrase: CharArray,
        totalBytes: Long = -1L,
        onProgress: ((bytesProcessed: Long, totalBytes: Long) -> Unit)? = null,
        isCancelled: (() -> Boolean)? = null,
        preReadHeader: UfmEncHeader? = null,
        keyCache: DerivedKeyCache? = null
    ): UfmEncHeader {
        require(passphrase.isNotEmpty() || keyCache != null) { "Passphrase must not be empty" }
        val header = preReadHeader ?: readHeader(input)
        val ownedKeyBytes: ByteArray? = if (keyCache == null) deriveKey(passphrase, header.salt, header.iterations) else null
        val secretKey = keyCache?.getOrDerive(header.salt, header.iterations) ?: SecretKeySpec(ownedKeyBytes!!, "AES")

        val cipher = Cipher.getInstance(TRANSFORMATION)
        val aadBuffer = ByteArray(header.headerBytes.size + 9)
        System.arraycopy(header.headerBytes, 0, aadBuffer, 0, header.headerBytes.size)
        val nonceBuf = ByteArray(NONCE_SIZE)

        try {
            val din = DataInputStream(input)
            var chunkIndex = 0L
            var cipherBytesProcessed = header.headerBytes.size.toLong()
            var lastReportedBytes = 0L
            var lastReportTimeMs = System.currentTimeMillis()
            var sawFinal = false

            var cipherBuf = ByteArray(64 * 1024 + TAG_BYTES)
            var plainBuf = ByteArray(64 * 1024)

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
                if (cipherLen < TAG_BYTES || cipherLen > MAX_DECRYPT_CHUNK_SIZE + TAG_BYTES) {
                    throw IOException("Invalid encrypted chunk size: $cipherLen")
                }
                if (cipherBuf.size < cipherLen) {
                    cipherBuf = ByteArray(cipherLen)
                }
                val maxPlainLen = cipherLen - TAG_BYTES
                if (plainBuf.size < maxPlainLen) {
                    plainBuf = ByteArray(maxPlainLen)
                }
                din.readFully(cipherBuf, 0, cipherLen)

                fillChunkNonce(header.baseNonce, chunkIndex, nonceBuf)
                cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(TAG_BITS, nonceBuf))
                fillAad(aadBuffer, header.headerBytes.size, chunkIndex, isFinal)
                cipher.updateAAD(aadBuffer)

                val plainLen = cipher.doFinal(cipherBuf, 0, cipherLen, plainBuf, 0)
                if (plainLen > 0) {
                    output.write(plainBuf, 0, plainLen)
                }

                cipherBytesProcessed += 5L + cipherLen
                if (onProgress != null) {
                    val now = System.currentTimeMillis()
                    if (isFinal.toInt() == 1 ||
                        cipherBytesProcessed - lastReportedBytes >= PROGRESS_BYTE_STEP ||
                        now - lastReportTimeMs >= PROGRESS_TIME_STEP_MS
                    ) {
                        lastReportedBytes = cipherBytesProcessed
                        lastReportTimeMs = now
                        onProgress.invoke(cipherBytesProcessed, totalBytes)
                    }
                }

                if (isFinal.toInt() == 1) {
                    sawFinal = true
                }
                chunkIndex++
            }
            output.flush()
            return header
        } finally {
            ownedKeyBytes?.fill(0)
        }
    }

    /**
     * Streaming [InputStream] that decrypts and authenticates `.ufmenc` chunks on demand.
     * Ideal for single-pass `ZipInputStream(UfmDecryptingInputStream(...))` with zero temp files.
     */
    class UfmDecryptingInputStream(
        private val rawIn: InputStream,
        passphrase: CharArray,
        private val totalBytes: Long = -1L,
        private val onProgress: ((bytesProcessed: Long, totalBytes: Long) -> Unit)? = null,
        private val isCancelled: (() -> Boolean)? = null,
        preReadHeader: UfmEncHeader? = null,
        keyCache: DerivedKeyCache? = null
    ) : InputStream() {

        val header: UfmEncHeader = preReadHeader ?: readHeader(rawIn)
        private val din = DataInputStream(rawIn)
        private val ownedKeyBytes: ByteArray?
        private val secretKey: SecretKeySpec
        private val cipher = Cipher.getInstance(TRANSFORMATION)
        private val aadBuffer: ByteArray
        private val nonceBuf = ByteArray(NONCE_SIZE)

        private var cipherBuf = ByteArray(64 * 1024 + TAG_BYTES)
        private var plainBuf = ByteArray(64 * 1024)
        private var plainPos = 0
        private var plainLimit = 0
        private var chunkIndex = 0L
        private var sawFinal = false
        private var verifiedEof = false
        private var cipherBytesProcessed = header.headerBytes.size.toLong()
        private var lastReportedBytes = 0L
        private var lastReportTimeMs = System.currentTimeMillis()
        private var closed = false
        private val singleByte = ByteArray(1)

        init {
            require(passphrase.isNotEmpty() || keyCache != null) { "Passphrase must not be empty" }
            ownedKeyBytes = if (keyCache == null) deriveKey(passphrase, header.salt, header.iterations) else null
            secretKey = keyCache?.getOrDerive(header.salt, header.iterations) ?: SecretKeySpec(ownedKeyBytes!!, "AES")
            aadBuffer = ByteArray(header.headerBytes.size + 9)
            System.arraycopy(header.headerBytes, 0, aadBuffer, 0, header.headerBytes.size)
        }

        override fun read(): Int {
            val n = read(singleByte, 0, 1)
            return if (n == -1) -1 else (singleByte[0].toInt() and 0xFF)
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (closed) throw IOException("Stream closed")
            if (len == 0) return 0
            while (plainPos >= plainLimit) {
                if (verifiedEof) return -1
                if (!readNextChunk()) return -1
            }
            val avail = plainLimit - plainPos
            val toCopy = minOf(avail, len)
            System.arraycopy(plainBuf, plainPos, b, off, toCopy)
            plainPos += toCopy
            return toCopy
        }

        private fun readNextChunk(): Boolean {
            if (isCancelled?.invoke() == true) throw CancellationException("Decryption cancelled")

            val isFinalByte = din.read()
            if (isFinalByte == -1) {
                if (!sawFinal) {
                    throw AEADBadTagException("Encrypted file is truncated or incomplete")
                }
                verifiedEof = true
                return false
            }
            if (sawFinal) {
                throw AEADBadTagException("Unexpected trailing data after final encrypted chunk")
            }
            if (isFinalByte != 0 && isFinalByte != 1) {
                throw IOException("Corrupted chunk framing in encrypted file")
            }
            val isFinal = isFinalByte.toByte()

            val cipherLen = din.readInt()
            if (cipherLen < TAG_BYTES || cipherLen > MAX_DECRYPT_CHUNK_SIZE + TAG_BYTES) {
                throw IOException("Invalid encrypted chunk size: $cipherLen")
            }
            if (cipherBuf.size < cipherLen) {
                cipherBuf = ByteArray(cipherLen)
            }
            val maxPlainLen = cipherLen - TAG_BYTES
            if (plainBuf.size < maxPlainLen) {
                plainBuf = ByteArray(maxPlainLen)
            }
            din.readFully(cipherBuf, 0, cipherLen)

            fillChunkNonce(header.baseNonce, chunkIndex, nonceBuf)
            cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(TAG_BITS, nonceBuf))
            fillAad(aadBuffer, header.headerBytes.size, chunkIndex, isFinal)
            cipher.updateAAD(aadBuffer)

            plainLimit = cipher.doFinal(cipherBuf, 0, cipherLen, plainBuf, 0)
            plainPos = 0

            cipherBytesProcessed += 5L + cipherLen
            if (onProgress != null) {
                val now = System.currentTimeMillis()
                if (isFinal.toInt() == 1 ||
                    cipherBytesProcessed - lastReportedBytes >= PROGRESS_BYTE_STEP ||
                    now - lastReportTimeMs >= PROGRESS_TIME_STEP_MS
                ) {
                    lastReportedBytes = cipherBytesProcessed
                    lastReportTimeMs = now
                    onProgress.invoke(cipherBytesProcessed, totalBytes)
                }
            }

            if (isFinal.toInt() == 1) {
                sawFinal = true
            }
            chunkIndex++
            return true
        }

        override fun close() {
            if (closed) return
            closed = true
            try {
                rawIn.close()
            } finally {
                ownedKeyBytes?.fill(0)
            }
        }
    }

    private fun buildHeaderBytes(
        flags: Byte,
        salt: ByteArray,
        baseNonce: ByteArray,
        iterations: Int,
        nameBytes: ByteArray
    ): ByteArray {
        val headerOut = ByteArrayOutputStream(MAGIC.size + 1 + SALT_SIZE + NONCE_SIZE + 6 + nameBytes.size)
        DataOutputStream(headerOut).use { dos ->
            dos.write(MAGIC)
            dos.writeByte(flags.toInt())
            dos.write(salt)
            dos.write(baseNonce)
            dos.writeInt(iterations)
            dos.writeShort(nameBytes.size)
            dos.write(nameBytes)
        }
        return headerOut.toByteArray()
    }

    private fun deriveKey(passphrase: CharArray, salt: ByteArray, iterations: Int): ByteArray {
        val spec = PBEKeySpec(passphrase, salt, iterations, KEY_BITS)
        return try {
            SecretKeyFactory.getInstance(KDF_ALGORITHM).generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    private fun fillChunkNonce(baseNonce: ByteArray, chunkIndex: Long, outNonce: ByteArray) {
        System.arraycopy(baseNonce, 0, outNonce, 0, NONCE_SIZE)
        for (i in 0 until 8) {
            val shift = (7 - i) * 8
            val idxByte = ((chunkIndex ushr shift) and 0xFFL).toInt()
            outNonce[NONCE_SIZE - 8 + i] = (outNonce[NONCE_SIZE - 8 + i].toInt() xor idxByte).toByte()
        }
    }

    private fun fillAad(aadBuffer: ByteArray, headerLen: Int, chunkIndex: Long, isFinal: Byte) {
        for (i in 0 until 8) {
            val shift = (7 - i) * 8
            aadBuffer[headerLen + i] = ((chunkIndex ushr shift) and 0xFFL).toByte()
        }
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
