package za.kilowatch.ultimatefilemanager.network

import org.apache.commons.net.ftp.FTP
import org.apache.commons.net.ftp.FTPClient
import org.apache.commons.net.ftp.FTPReply
import org.apache.commons.net.ftp.FTPSClient
import org.conscrypt.Conscrypt
import org.conscrypt.SSLClientSessionCache
import java.io.IOException
import java.net.Socket
import java.security.KeyStore
import java.security.MessageDigest
import java.security.Provider
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.text.SimpleDateFormat
import java.time.Duration
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLPeerUnverifiedException
import javax.net.ssl.SSLSession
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
    private val TLS12_ONLY_PROTOCOLS = setOf("TLSv1.2")

    private val conscryptProvider: Provider? by lazy {
        runCatching {
            if (Conscrypt.isAvailable()) Conscrypt.newProvider() else null
        }.getOrNull()
    }

    /**
     * Per-connection Conscrypt [SSLClientSessionCache] keyed by lowercased host name (ignoring port),
     * with a single-connection fallback so PASV data sockets opened by resolved IP address still
     * resume the control socket's TLS session even when `share.host` is a DNS hostname.
     *
     * Must only be attached to a dedicated per-connection [SSLContext] (never shared across hosts).
     */
    internal class HostOnlySessionCache(
        private val fallbackToConnectionSession: Boolean = true
    ) : SSLClientSessionCache {
        private val sessionsByHost = ConcurrentHashMap<String, ByteArray>()

        @Volatile
        private var lastSession: ByteArray? = null

        override fun getSessionData(host: String?, port: Int): ByteArray? {
            if (host.isNullOrBlank()) return null
            val direct = sessionsByHost[host.trim().lowercase(Locale.ROOT)]
            if (direct != null) return direct.copyOf()
            return if (fallbackToConnectionSession) lastSession?.copyOf() else null
        }

        override fun putSessionData(session: SSLSession?, sessionData: ByteArray?) {
            val host = session?.peerHost?.trim()?.lowercase(Locale.ROOT)
            if (host.isNullOrEmpty() || sessionData == null || sessionData.isEmpty()) return
            val copy = sessionData.copyOf()
            sessionsByHost[host] = copy
            lastSession = copy
        }
    }

    /**
     * Returns true when [throwable] (or its cause chain) indicates an FTP `425` data-connection
     * TLS session resumption rejection (e.g. RebexTinyFtpServer or FileZilla Server).
     */
    fun isTlsSessionResumptionError(throwable: Throwable?): Boolean {
        var cur: Throwable? = throwable
        var depth = 0
        while (cur != null && depth < 16) {
            val msg = cur.message?.lowercase(Locale.ROOT).orEmpty()
            if (msg.contains("425") &&
                (msg.contains("session") || msg.contains("resum") || msg.contains("tls") || msg.contains("ssl") || msg.contains("secure"))
            ) {
                return true
            }
            cur = cur.cause
            depth++
        }
        return false
    }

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
        dataTimeoutMs: Int,
        forceTls12: Boolean = false
    ): FTPClient {
        val mode = FtpTlsMode.fromStringStrict(share.ftpTlsMode)
        val useStrictHostnameVerification = mode != FtpTlsMode.PLAIN &&
            !share.allowInsecureTls &&
            share.hostKeyFingerprint.isNullOrBlank()
        val allowedProtocols = if (forceTls12) TLS12_ONLY_PROTOCOLS else ALLOWED_TLS_PROTOCOLS
        var sslContext: SSLContext? = null
        val ftp: FTPClient = when (mode) {
            FtpTlsMode.PLAIN -> FTPClient()
            FtpTlsMode.EXPLICIT -> {
                val ctx = buildSslContext(share)
                sslContext = ctx
                UfmFtpsClient(
                    isImplicit = false,
                    sslContext = ctx,
                    controlHost = share.host.trim(),
                    verifyHostname = useStrictHostnameVerification,
                    allowedProtocols = allowedProtocols
                )
            }
            FtpTlsMode.IMPLICIT -> {
                val ctx = buildSslContext(share)
                sslContext = ctx
                UfmFtpsClient(
                    isImplicit = true,
                    sslContext = ctx,
                    controlHost = share.host.trim(),
                    verifyHostname = useStrictHostnameVerification,
                    allowedProtocols = allowedProtocols
                )
            }
        }

        // Must be set BEFORE connect() so Commons Net constructs control reader/writer with UTF-8
        // (avoids ISO-8859-1 mojibake for diacritics without sending plaintext FEAT before AUTH TLS).
        ftp.controlEncoding = "UTF-8"
        ftp.connectTimeout = connectTimeoutMs
        ftp.setDataTimeout(Duration.ofMillis(dataTimeoutMs.toLong()))
        ftp.setBufferSize(1024 * 1024)
        ftp.setControlKeepAliveTimeout(Duration.ofSeconds(30))

        try {
            if (ftp is UfmFtpsClient) {
                val supported = sslContext?.supportedSSLParameters?.protocols
                ftp.enabledProtocols = filterAllowedProtocols(supported, allowedProtocols)
                // Enable endpoint checking BEFORE handshake (Commons Net sets
                // SSLParameters.endpointIdentificationAlgorithm = "HTTPS" pre-handshake).
                ftp.isEndpointCheckingEnabled = useStrictHostnameVerification
            }

            ftp.connect(share.host, share.effectivePort)
            if (!FTPReply.isPositiveCompletion(ftp.replyCode)) {
                throw classifyFtpError(ftp.replyCode, ftp.replyString)
            }

            val ok = if (share.username.isBlank()) {
                ftp.login("anonymous", "UFM@android")
            } else {
                ftp.login(share.username, share.password)
            }
            if (!ok) {
                throw classifyFtpError(ftp.replyCode, ftp.replyString)
            }

            // Best-effort UTF-8 activation on servers that require explicit OPTS UTF8 ON.
            // Ignore non-2xx replies (modern servers like FileZilla 1.x already default to UTF-8).
            runCatching { ftp.sendCommand("OPTS", "UTF8 ON") }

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
        val provider = conscryptProvider
        val ctx = if (provider != null) {
            SSLContext.getInstance("TLS", provider)
        } else {
            SSLContext.getInstance("TLS")
        }
        ctx.init(null, arrayOf(FtpTrustManager(share)), null)
        if (provider != null) {
            Conscrypt.setClientSessionCache(ctx, HostOnlySessionCache())
        }
        return ctx
    }

    private fun filterAllowedProtocols(
        protocols: Array<String>?,
        allowedProtocols: Set<String> = ALLOWED_TLS_PROTOCOLS
    ): Array<String> {
        val filtered = protocols?.filter { it in allowedProtocols }.orEmpty()
        return if (filtered.isNotEmpty()) filtered.toTypedArray() else allowedProtocols.toTypedArray()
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
            subject = sanitizeDisplayText(cert.subjectX500Principal?.name),
            issuer = sanitizeDisplayText(cert.issuerX500Principal?.name),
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
     * FTPSClient subclass tailored for Android (bundled Conscrypt/BoringSSL) and strict servers
     * like FileZilla Server and RebexTinyFtpServer:
     * - Restricts enabled protocols to [allowedProtocols] (TLSv1.2 / TLSv1.3, or TLSv1.2-only on fallback).
     * - Enables HTTPS endpoint identification (hostname verification) when using system CA trust,
     *   including DNS-hostname verification when PASV opens the data socket by resolved IP address.
     * - Relies on [HostOnlySessionCache] attached to [SSLContext] via Conscrypt public API so
     *   passive data sockets resume the control channel's TLS session without hidden-API reflection.
     */
    private class UfmFtpsClient(
        isImplicit: Boolean,
        sslContext: SSLContext,
        private val controlHost: String,
        private val verifyHostname: Boolean,
        private val allowedProtocols: Set<String>
    ) : FTPSClient(isImplicit, sslContext) {

        private fun isLiteralIp(host: String): Boolean {
            if (host.contains(':')) return true // IPv6 literal
            val parts = host.split('.')
            return parts.size == 4 && parts.all { p -> p.toIntOrNull()?.let { it in 0..255 } == true }
        }

        @Throws(IOException::class)
        override fun _prepareDataSocket_(socket: Socket?) {
            super._prepareDataSocket_(socket)
            if (socket !is SSLSocket) return

            val allowed = socket.supportedProtocols.filter { it in allowedProtocols }
            if (allowed.isNotEmpty()) {
                socket.enabledProtocols = allowed.toTypedArray()
            }

            val peerIp = socket.inetAddress?.hostAddress
            val isDnsHostOnIpDataSocket = controlHost.isNotEmpty() &&
                !isLiteralIp(controlHost) &&
                !controlHost.equals(peerIp, ignoreCase = true)

            val params = socket.sslParameters
            if (isDnsHostOnIpDataSocket) {
                runCatching { params.serverNames = listOf(SNIHostName(controlHost)) }
                // Commons Net opens PASV data sockets by IP; verify against controlHost below
                // so DNS-SAN certificates are validated against the domain rather than the raw IP.
                params.endpointIdentificationAlgorithm = null
            } else if (verifyHostname) {
                params.endpointIdentificationAlgorithm = "HTTPS"
            }
            socket.sslParameters = params

            if (verifyHostname && isDnsHostOnIpDataSocket) {
                socket.startHandshake()
                val ok = HttpsURLConnection.getDefaultHostnameVerifier()
                    .verify(controlHost, socket.session)
                if (!ok) {
                    throw SSLPeerUnverifiedException(
                        "Data channel hostname verification failed for $controlHost"
                    )
                }
            }
        }
    }
}
