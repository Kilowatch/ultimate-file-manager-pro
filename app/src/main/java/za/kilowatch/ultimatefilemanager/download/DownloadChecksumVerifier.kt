package za.kilowatch.ultimatefilemanager.download

import java.io.File
import java.io.FileInputStream
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Streaming, cancellable MD5 and SHA-256 checksum calculator and verifier.
 * Pure Kotlin (zero Android imports) for plain JUnit testability.
 */
object DownloadChecksumVerifier {

    enum class Algorithm(val jcaName: String, val expectedHexLength: Int) {
        MD5("MD5", 32),
        SHA256("SHA-256", 64);

        companion object {
            fun fromNameOrNull(name: String?): Algorithm? {
                if (name.isNullOrBlank()) return null
                return when (name.trim().uppercase().replace("-", "")) {
                    "MD5" -> MD5
                    "SHA256" -> SHA256
                    else -> null
                }
            }

            fun inferFromHash(expectedHex: String?): Algorithm? {
                val cleaned = expectedHex?.trim()?.replace(" ", "") ?: return null
                return when (cleaned.length) {
                    32 -> MD5
                    64 -> SHA256
                    else -> null
                }
            }
        }
    }

    data class VerificationResult(
        val algorithm: Algorithm,
        val computedHash: String,
        val expectedHash: String?,
        val isMatch: Boolean?
    )

    /**
     * Streams [file] in 64 KB chunks and returns the lowercase hex digest,
     * or `null` if cancelled or the file does not exist / cannot be read.
     */
    fun computeHash(
        file: File,
        algorithm: Algorithm,
        cancelled: AtomicBoolean? = null,
        onProgress: ((percent: Int) -> Unit)? = null
    ): String? {
        if (!file.exists() || !file.isFile) return null
        val totalBytes = file.length().coerceAtLeast(1L)
        val digest = MessageDigest.getInstance(algorithm.jcaName)
        val buffer = ByteArray(64 * 1024)
        var processed = 0L
        var lastPercent = -1

        return try {
            FileInputStream(file).use { input ->
                var read: Int
                while (input.read(buffer).also { read = it } != -1) {
                    if (cancelled?.get() == true || Thread.currentThread().isInterrupted) {
                        return null
                    }
                    digest.update(buffer, 0, read)
                    processed += read
                    val pct = ((processed * 100L) / totalBytes).toInt().coerceIn(0, 100)
                    if (pct != lastPercent) {
                        lastPercent = pct
                        onProgress?.invoke(pct)
                    }
                }
            }

            val hex = digest.digest().joinToString("") { "%02x".format(it) }
            onProgress?.invoke(100)
            hex
        } catch (_: java.io.IOException) {
            null
        }
    }

    /**
     * Computes the file hash and compares it in constant time against [expectedHash] (if provided).
     */
    fun verify(
        file: File,
        algorithm: Algorithm,
        expectedHash: String?,
        cancelled: AtomicBoolean? = null,
        onProgress: ((percent: Int) -> Unit)? = null
    ): VerificationResult? {
        val computed = computeHash(file, algorithm, cancelled, onProgress) ?: return null
        val normalizedExpected = expectedHash?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        val isMatch = normalizedExpected?.let {
            MessageDigest.isEqual(
                computed.toByteArray(Charsets.UTF_8),
                it.toByteArray(Charsets.UTF_8)
            )
        }
        return VerificationResult(
            algorithm = algorithm,
            computedHash = computed,
            expectedHash = normalizedExpected,
            isMatch = isMatch
        )
    }
}
