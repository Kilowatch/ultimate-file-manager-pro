package za.kilowatch.ultimatefilemanager.network

import org.apache.commons.net.ftp.FTP
import org.apache.commons.net.ftp.FTPClient
import org.apache.commons.net.ftp.FTPReply
import org.apache.commons.net.ftp.FTPSClient
import java.io.IOException
import java.lang.reflect.Constructor
import java.lang.reflect.Field
import java.net.Socket
import java.security.KeyStore
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.text.SimpleDateFormat
import java.time.Duration
import java.util.Locale
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

/**
 * Encryption mode for FTP client connections.
 * Pure Kotlin (no android.util.Log) so it can be exercised directly by plain-JUnit tests.
 */
enum class FtpTlsMode {
    PLAIN,
    EXPLICIT,
    IMPLICIT;

    companion object {
        fun fromString(raw: String?): FtpTlsMode = when (raw?.trim()?.uppercase(Locale.ROOT)) {
            "EXPLICIT", "FTPES" -> EXPLICIT
            "IMPLICIT", "FTPS" -> IMPLICIT
            else -> PLAIN
        }

        /**
         * Strict parser that fails closed on unknown non-blank values rather than
         * silently downgrading to cleartext [PLAIN].
         */
        fun fromStringStrict(raw: String?): FtpTlsMode {
            if (raw.isNullOrBlank()) return PLAIN
            return when (raw.trim().uppercase(Locale.ROOT)) {
                "PLAIN", "FTP" -> PLAIN
                "EXPLICIT", "FTPES" -> EXPLICIT
                "IMPLICIT", "FTPS" -> IMPLICIT
                else -> throw IllegalArgumentException("Unsupported FTP TLS mode")
            }
        }
    }
}

/**
 * Certificate metadata surfaced to the user in the TOFU / mismatch warning dialog.
 */
data class FtpCertInfo(
    val subject: String,
    val issuer: String,
    val validFrom: String,
    val validTo: String,
    val sha256Fingerprint: String,
    val isMismatch: Boolean = false,
    val expectedFingerprint: String? = null
)

/**
 * Thrown when an FTPS/FTPES server presents an untrusted/self-signed certificate
 * or a certificate whose SHA-256 fingerprint differs from the previously pinned one.
 */
class FtpCertUntrustedException(
    val certInfo: FtpCertInfo,
    cause: Throwable? = null
) : IOException(
    if (certInfo.isMismatch) {
        "Server TLS certificate fingerprint changed"
    } else {
        "Server TLS certificate is not trusted"
    },
    cause
)

/**
 * Thrown when the FTP server refuses a plain connection or data channel and requires SSL/TLS.
 */
class FtpTlsRequiredException(
    val replyCode: Int,
    val replyText: String
) : IOException("Server requires SSL/TLS ($replyCode): $replyText")

/**
 * Internal CertificateException wrapper so [FtpTrustManager] can pass [FtpCertInfo]
 * through JSSE/Conscrypt's SSLHandshakeException chain.
 */
private class FtpCertUntrustedCertificateException(
    val certInfo: FtpCertInfo,
    cause: Throwable? = null
) : CertificateException(
    if (certInfo.isMismatch) "Certificate fingerprint mismatch" else "Untrusted certificate",
    cause
)

/**
 * Unified FTP / FTPES / FTPS factory, TOFU TrustManager, TLS session-reuse client,
 * and reply-code classifier shared by [FtpShareClient] and [FtpSessionPool].
 */
object FtpTlsHelper {

    private val ALLOWED_TLS_PROTOCOLS = setOf("TLSv1.3", "TLSv1.2")

    private val CONTROL_AND_BIDI_REGEX = Regex("[\\u0000-\\u001F\\u007F\\u202A-\\u202E\\u2066-\\u2069]")

    /** Sanitize untrusted display text (e.g. X.500 Subject/Issuer) against control/bidi spoofing. */
    fun sanitizeDisplayText(raw: String?, maxLen: Int = 300): String {
        if (raw.isNullOrBlank()) return "Unknown"
        return raw
            .replace(CONTROL_AND_BIDI_REGEX, " ")
            .replace(Regex("\\s{2,}"), " ")
            .trim()
            .take(maxLen)
    }

    /** Sanitize an FTP server reply string for display/logging without control chars or ANSI escapes. */
    fun sanitizeReply(reply: String?): String {
        if (reply.isNullOrBlank()) return "no reply"
        return reply
            .replace(CONTROL_AND_BIDI_REGEX, " ")
            .replace(Regex("\\s{2,}"), " ")
            .trim()
            .take(300)
    }

    /**
     * Classify an FTP reply code / message into a structured exception.
     * Maps `534` (Policy requires SSL), `522` (data connection requires TLS/PROT),
     * and `530`/`500` TLS-required messages to [FtpTlsRequiredException].
     */
    fun classifyFtpError(
        replyCode: Int,
        replyString: String?,
        cause: Throwable? = null
    ): IOException {
        val clean = sanitizeReply(replyString)
        val lower = clean.lowercase(Locale.ROOT)
        val isTlsRequired = replyCode == 534 ||
            replyCode == 522 ||
            ((replyCode == 530 || replyCode == 500 || replyCode == 503 || replyCode == 421) &&
                (lower.contains("ssl") || lower.contains("tls") || lower.contains("encrypt") || lower.contains("secure")))
        if (isTlsRequired) {
            return FtpTlsRequiredException(replyCode, clean)
        }
        return IOException("FTP error ($replyCode): $clean", cause)
    }

    /**
     * Walk the exception cause chain to recover [FtpCertUntrustedException] or
     * [FtpTlsRequiredException] wrapped inside JSSE `SSLHandshakeException`.
     */
    fun unwrapSpecialException(throwable: Throwable): IOException? {
        var cur: Throwable? = throwable
        var depth = 0
        while (cur != null && depth < 16) {
            when (cur) {
                is FtpCertUntrustedException -> return cur
                is FtpTlsRequiredException -> return cur
                is FtpCertUntrustedCertificateException -> return FtpCertUntrustedException(cur.certInfo, cur)
            }
            cur = cur.cause
            depth++
        }
        return null
    }

    /** Compute lowercase colon-free SHA-256 hex fingerprint (matching LanHttpsClient). */
    fun sha256Hex(cert: X509Certificate): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(cert.encoded)
        return buildString(digest.size * 2) {
            for (b in digest) {
                append(((b.toInt() shr 4) and 0x0F).toString(16))
                append((b.toInt() and 0x0F).toString(16))
            }
        }
    }

    /**
     * Create, connect, authenticate, and configure an [FTPClient] or [UfmFtpsClient]
     * according to [share]'s [NetworkShare.ftpTlsMode], [NetworkShare.allowInsecureTls],
     * and [NetworkShare.hostKeyFingerprint].
     */
    fun createAndConnect(
        share: NetworkShare,
        connectTimeoutMs: Int,
        dataTimeoutMs: Int
    ): FTPClient {
        val mode = FtpTlsMode.fromStringStrict(share.ftpTlsMode)
        val useStrictHostnameVerification = mode != FtpTlsMode.PLAIN &&
            !share.allowInsecureTls &&
            share.hostKeyFingerprint.isNullOrBlank()
        val ftp: FTPClient = when (mode) {
            FtpTlsMode.PLAIN -> FTPClient()
            FtpTlsMode.EXPLICIT -> UfmFtpsClient(
                isImplicit = false,
                sslContext = buildSslContext(share),
                verifyHostname = useStrictHostnameVerification
            )
            FtpTlsMode.IMPLICIT -> UfmFtpsClient(
                isImplicit = true,
                sslContext = buildSslContext(share),
                verifyHostname = useStrictHostnameVerification
            )
        }

        ftp.connectTimeout = connectTimeoutMs
        ftp.setDataTimeout(Duration.ofMillis(dataTimeoutMs.toLong()))
        ftp.setBufferSize(1024 * 1024)
        ftp.setControlKeepAliveTimeout(Duration.ofSeconds(30))

        try {
            if (ftp is UfmFtpsClient) {
                ftp.enabledProtocols = filterAllowedProtocols(ftp.enabledProtocols)
                // Enable endpoint checking BEFORE handshake (Commons Net sets
                // SSLParameters.endpointIdentificationAlgorithm = "HTTPS" pre-handshake).
                ftp.isEndpointCheckingEnabled = useStrictHostnameVerification
            }

            ftp.connect(share.host, share.effectivePort)

            val ok = if (share.username.isBlank()) {
                ftp.login("anonymous", "UFM@android")
            } else {
                ftp.login(share.username, share.password)
            }
            if (!ok) {
                throw classifyFtpError(ftp.replyCode, ftp.replyString)
            }

            if (ftp is UfmFtpsClient) {
                ftp.execPBSZ(0)
                if (!FTPReply.isPositiveCompletion(ftp.replyCode)) {
                    throw classifyFtpError(ftp.replyCode, ftp.replyString)
                }
                ftp.execPROT("P")
                if (!FTPReply.isPositiveCompletion(ftp.replyCode)) {
                    throw classifyFtpError(ftp.replyCode, ftp.replyString)
                }
            }

            ftp.enterLocalPassiveMode()
            ftp.setFileType(FTP.BINARY_FILE_TYPE)
            return ftp
        } catch (e: Exception) {
            runCatching { ftp.disconnect() }
            val unwrapped = unwrapSpecialException(e)
            if (unwrapped != null) throw unwrapped
            if (e is FtpConnectionException) throw e
            throw FtpConnectionException(share.host, share.effectivePort, e)
        }
    }

    private fun buildSslContext(share: NetworkShare): SSLContext {
        val ctx = SSLContext.getInstance("TLS")
        ctx.init(null, arrayOf(FtpTrustManager(share)), null)
        return ctx
    }

    private fun filterAllowedProtocols(protocols: Array<String>?): Array<String> {
        val filtered = protocols?.filter { it in ALLOWED_TLS_PROTOCOLS }.orEmpty()
        return if (filtered.isNotEmpty()) filtered.toTypedArray() else arrayOf("TLSv1.3", "TLSv1.2")
    }

    private fun defaultSystemTrustManager(): X509TrustManager? {
        return runCatching {
            val tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
            tmf.init(null as KeyStore?)
            tmf.trustManagers.filterIsInstance<X509TrustManager>().firstOrNull()
        }.getOrNull()
    }

    private fun certInfoFrom(
        cert: X509Certificate,
        fingerprint: String,
        isMismatch: Boolean = false,
        expectedFingerprint: String? = null
    ): FtpCertInfo {
        val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        return FtpCertInfo(
            subject = cert.subjectX500Principal?.name ?: "Unknown",
            issuer = cert.issuerX500Principal?.name ?: "Unknown",
            validFrom = fmt.format(cert.notBefore),
            validTo = fmt.format(cert.notAfter),
            sha256Fingerprint = fingerprint,
            isMismatch = isMismatch,
            expectedFingerprint = expectedFingerprint
        )
    }

    private class FtpTrustManager(private val share: NetworkShare) : X509TrustManager {
        private val systemTm: X509TrustManager? = defaultSystemTrustManager()

        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {
            systemTm?.checkClientTrusted(chain, authType)
        }

        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
            if (chain.isNullOrEmpty()) {
                throw CertificateException("Empty server certificate chain")
            }

            val leaf = chain[0]
            val actualFp = sha256Hex(leaf)
            val expectedFp = share.hostKeyFingerprint?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() }

            // 1. If the user explicitly pinned a certificate fingerprint for this share,
            //    enforce the pin FIRST so no unrelated CA cert can bypass it.
            if (expectedFp != null) {
                val matches = MessageDigest.isEqual(
                    expectedFp.toByteArray(Charsets.UTF_8),
                    actualFp.toByteArray(Charsets.UTF_8)
                )
                if (matches) return
                throw FtpCertUntrustedCertificateException(
                    certInfoFrom(leaf, actualFp, isMismatch = true, expectedFingerprint = expectedFp)
                )
            }

            // 2. Otherwise prefer platform CA validation (with pre-handshake hostname verification).
            val systemError = try {
                systemTm?.checkServerTrusted(chain, authType)
                if (systemTm != null) return
                null
            } catch (e: CertificateException) {
                e
            }

            // 3. Per-connection opt-in bypass (off by default).
            if (share.allowInsecureTls) return

            throw FtpCertUntrustedCertificateException(
                certInfoFrom(leaf, actualFp, isMismatch = false),
                systemError
            )
        }

        override fun getAcceptedIssuers(): Array<X509Certificate> =
            systemTm?.acceptedIssuers ?: emptyArray()
    }

    /**
     * FTPSClient subclass tailored for Android (Conscrypt/OpenSSL) and strict servers
     * like FileZilla Server:
     * - Restricts enabled protocols to TLSv1.2 / TLSv1.3.
     * - Enables HTTPS endpoint identification (hostname verification) when using system CA trust.
     * - Reuses the control channel's SSLSession on the data socket when supported
     *   (prevents FileZilla's `425 TLS session of data connection not resumed`).
     */
    private class UfmFtpsClient(
        isImplicit: Boolean,
        sslContext: SSLContext,
        private val verifyHostname: Boolean
    ) : FTPSClient(isImplicit, sslContext) {

        private fun configureSslSocket(sslSock: SSLSocket) {
            val allowed = sslSock.supportedProtocols.filter { it in ALLOWED_TLS_PROTOCOLS }
            if (allowed.isNotEmpty()) {
                sslSock.enabledProtocols = allowed.toTypedArray()
            }
            if (verifyHostname) {
                val params = sslSock.sslParameters
                params.endpointIdentificationAlgorithm = "HTTPS"
                sslSock.sslParameters = params
            }
        }

        override fun sslNegotiation() {
            super.sslNegotiation()
            val sslSock = _socket_ as? SSLSocket ?: return
            configureSslSocket(sslSock)
        }

        @Throws(IOException::class)
        override fun _prepareDataSocket_(socket: Socket?) {
            super._prepareDataSocket_(socket)
            if (socket !is SSLSocket) return
            configureSslSocket(socket)

            val controlSession = (_socket_ as? SSLSocket)?.session ?: return
            if (!controlSession.isValid) return
            val sessionContext = controlSession.sessionContext ?: return

            runCatching {
                val host = controlSession.peerHost ?: socket.inetAddress?.hostAddress ?: return@runCatching
                val port = socket.port
                val cached = resolveSessionCache(sessionContext.javaClass)
                if (cached.conscryptField != null && cached.conscryptKeyCtor != null) {
                    val map = cached.conscryptField.get(sessionContext)
                    val key = cached.conscryptKeyCtor.newInstance(host, port)
                    val putMethod = map.javaClass.getMethod("put", Any::class.java, Any::class.java)
                    putMethod.invoke(map, key, controlSession)
                } else if (cached.jdkCacheField != null) {
                    val cache = cached.jdkCacheField.get(sessionContext)
                    val putMethod = cache.javaClass.getMethod("put", Any::class.java, Any::class.java)
                    putMethod.invoke(cache, "$host:$port".lowercase(Locale.ROOT), controlSession)
                    putMethod.invoke(cache, host.lowercase(Locale.ROOT), controlSession)
                }
            }
        }

        private class SessionCacheReflection(
            val conscryptField: Field?,
            val conscryptKeyCtor: Constructor<*>?,
            val jdkCacheField: Field?
        )

        companion object {
            @Volatile
            private var cachedReflection: SessionCacheReflection? = null

            private fun resolveSessionCache(contextClass: Class<*>): SessionCacheReflection {
                cachedReflection?.let { return it }
                synchronized(this) {
                    cachedReflection?.let { return it }
                    val conscryptField = runCatching {
                        generateSequence<Class<*>>(contextClass) { it.superclass }
                            .mapNotNull { cls ->
                                runCatching { cls.getDeclaredField("sessionsByHostAndPort") }.getOrNull()
                            }
                            .firstOrNull()
                            ?.apply { isAccessible = true }
                    }.getOrNull()
                    val conscryptKeyCtor = if (conscryptField != null) {
                        runCatching {
                            Class.forName("com.android.org.conscrypt.ClientSessionContext\$HostAndPort")
                                .getDeclaredConstructor(String::class.java, Int::class.javaPrimitiveType)
                                .apply { isAccessible = true }
                        }.getOrNull()
                    } else null
                    val jdkCacheField = if (conscryptField == null) {
                        runCatching {
                            contextClass.getDeclaredField("sessionHostPortCache").apply { isAccessible = true }
                        }.getOrNull()
                    } else null
                    return SessionCacheReflection(conscryptField, conscryptKeyCtor, jdkCacheField).also {
                        cachedReflection = it
                    }
                }
            }
        }
    }
}
