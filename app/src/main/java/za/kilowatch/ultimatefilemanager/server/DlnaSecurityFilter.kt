package za.kilowatch.ultimatefilemanager.server

import java.io.File
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.URI
import java.net.URLDecoder
import java.net.UnknownHostException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Central security enforcement layer for the DLNA feature.
 *
 * Thread-safe singleton that validates paths, URLs, rate-limits requests,
 * caps request sizes, and limits concurrent connections.
 */
object DlnaSecurityFilter {

    private const val TAG = "DlnaSecurityFilter"

    // ---- Request Size Caps ----

    private const val MAX_HTTP_HEADER_SIZE = 8192
    private const val MAX_HTTP_BODY_SIZE = 65536
    private const val MAX_URI_LENGTH = 2048

    // ---- Connection Limiter ----

    private const val MAX_CONCURRENT_CONNECTIONS = 20
    private val activeConnections = AtomicInteger(0)

    // ---- Rate Limiter ----

    private val tokenBuckets = ConcurrentHashMap<String, TokenBucketEntry>()

    private const val RATE_LIMITER_CLEANUP_MILLIS = 5 * 60 * 1000L // 5 minutes
    private const val RATE_LIMITER_SWEEP_INTERVAL_NANOS = 60_000_000_000L // 60 seconds
    private val lastCleanupNanos = AtomicLong(0L)

    @Volatile
    internal var clockNanos: () -> Long = System::nanoTime

    enum class EndpointType(val maxTokens: Int, val refillRate: Double) {
        SSDP(5, 10.0 / 60.0),           // 10 requests/min, burst of 5
        HTTP_BROWSE(60, 60.0 / 60.0),    // 60 requests/min
        HTTP_STREAM(120, 120.0 / 60.0)   // 120 requests/min
    }

    private class TokenBucketEntry(
        val bucket: TokenBucket,
        @Volatile var lastAccessMs: Long
    )

    private class TokenBucket(
        private val maxTokens: Int,
        private val refillRate: Double // tokens per second
    ) {
        private var currentTokens: Double = maxTokens.toDouble()
        private var lastRefillNanos: Long = clockNanos()

        @Synchronized
        fun tryConsume(): Boolean {
            refill()
            if (currentTokens >= 1.0) {
                currentTokens -= 1.0
                return true
            }
            return false
        }

        private fun refill() {
            val now = clockNanos()
            val elapsedNanos = now - lastRefillNanos
            if (elapsedNanos <= 0L) return
            val added = (elapsedNanos / 1_000_000_000.0) * refillRate
            if (added > 0.0) {
                currentTokens = minOf(maxTokens.toDouble(), currentTokens + added)
                lastRefillNanos = now
            }
        }
    }

    internal fun clearRateLimitsForTest() {
        tokenBuckets.clear()
        lastCleanupNanos.set(0L)
    }

    // =========================================================================
    // 1. Path Validation
    // =========================================================================

    private val ALLOWED_VIRTUAL_SCHEMES = setOf(
        "saf", "smb", "ftp", "sftp", "nfs", "tv",
        "gdrive", "onedrive", "dropbox", "s3", "idrive-e2", "webdav", "rclone"
    )

    internal data class PreparedAllowedRoots(
        val localCanonicalRoots: List<String>,
        val virtualRoots: List<VirtualUriParts>
    )

    internal fun prepareAllowedRoots(allowedRoots: List<String>): PreparedAllowedRoots {
        val localRoots = mutableListOf<String>()
        val virtualRoots = mutableListOf<VirtualUriParts>()
        for (root in allowedRoots) {
            if (root.isBlank()) continue
            val rootScheme = extractScheme(root)
            if (rootScheme == null || rootScheme == "file") {
                val localRoot = stripFileScheme(root)
                val canonicalRoot = try {
                    File(localRoot).canonicalPath
                } catch (e: Exception) {
                    DlnaLog.w(TAG, "validatePath: failed to resolve root path", e)
                    continue
                }
                localRoots.add(canonicalRoot)
            } else if (rootScheme in ALLOWED_VIRTUAL_SCHEMES) {
                parseVirtualUri(root)?.let { virtualRoots.add(it) }
            }
        }
        return PreparedAllowedRoots(localRoots, virtualRoots)
    }

    /**
     * Validates that [requestedPath] resolves within at least one of the
     * [allowedRoots] directories across local (`file://` / filesystem paths)
     * and virtual URI schemes (`saf://`, `smb://`, `ftp://`, `sftp://`,
     * `nfs://`, `tv://`, cloud/WebDAV).
     *
     * @return The validated canonical path / URI if valid, or `null` if path
     *         traversal or out-of-root access is detected.
     *         Never confirms file existence.
     */
    fun validatePath(requestedPath: String, allowedRoots: List<String>): String? {
        if (requestedPath.isBlank() || allowedRoots.isEmpty()) return null
        return validatePath(requestedPath, prepareAllowedRoots(allowedRoots))
    }

    internal fun validatePath(requestedPath: String, prepared: PreparedAllowedRoots): String? {
        if (requestedPath.isBlank()) return null
        if (prepared.localCanonicalRoots.isEmpty() && prepared.virtualRoots.isEmpty()) return null
        if (containsUnsafeTraversalEncoding(requestedPath)) {
            DlnaLog.w(TAG, "validatePath: blocked unsafe encoded traversal")
            return null
        }

        val reqScheme = extractScheme(requestedPath)
        if (reqScheme == null || reqScheme == "file") {
            val localReq = stripFileScheme(requestedPath)
            val canonicalRequested: String = try {
                File(localReq).canonicalPath
            } catch (e: Exception) {
                DlnaLog.w(TAG, "validatePath: failed to resolve requested local path", e)
                return null
            }

            for (canonicalRoot in prepared.localCanonicalRoots) {
                val rootPrefix = if (canonicalRoot.endsWith(File.separator)) {
                    canonicalRoot
                } else {
                    canonicalRoot + File.separator
                }

                if (canonicalRequested == canonicalRoot || canonicalRequested.startsWith(rootPrefix)) {
                    return canonicalRequested
                }
            }

            DlnaLog.w(TAG, "validatePath: local path outside allowed roots")
            return null
        }

        if (reqScheme !in ALLOWED_VIRTUAL_SCHEMES) {
            DlnaLog.w(TAG, "validatePath: unsupported URI scheme '$reqScheme'")
            return null
        }

        val parsedReq = parseVirtualUri(requestedPath) ?: return null

        for (parsedRoot in prepared.virtualRoots) {
            if (parsedRoot.scheme != reqScheme) continue
            if (parsedReq.authority != parsedRoot.authority) continue

            val withinRoot = when {
                parsedRoot.normalizedPath == "/" -> true
                parsedReq.normalizedPath == parsedRoot.normalizedPath -> true
                parsedReq.normalizedPath.startsWith("${parsedRoot.normalizedPath}/") -> true
                else -> false
            }
            if (withinRoot) {
                return requestedPath
            }
        }

        DlnaLog.w(TAG, "validatePath: virtual URI outside allowed roots ($reqScheme)")
        return null
    }

    internal data class VirtualUriParts(
        val scheme: String,
        val authority: String,
        val normalizedPath: String
    )

    private fun extractScheme(uri: String): String? {
        val idx = uri.indexOf("://")
        if (idx > 0) return uri.substring(0, idx).lowercase()
        if (uri.startsWith("file:/", ignoreCase = true)) return "file"
        return null
    }

    private fun stripFileScheme(uri: String): String {
        val lower = uri.lowercase()
        return when {
            lower.startsWith("file://localhost/") -> uri.substring("file://localhost".length)
            lower.startsWith("file://") -> uri.substring("file://".length)
            lower.startsWith("file:/") -> uri.substring("file:".length)
            else -> uri
        }
    }

    private fun containsUnsafeTraversalEncoding(value: String): Boolean {
        if (value.contains('\u0000')) return true
        val lower = value.lowercase()
        // Block double-encoding (%25), encoded null (%00), encoded separators (%2f / %5c), and encoded dots (%2e)
        if (lower.contains("%00") || lower.contains("%25") ||
            lower.contains("%2f") || lower.contains("%5c") ||
            lower.contains("%2e")
        ) {
            return true
        }
        return false
    }

    private fun parseVirtualUri(uri: String): VirtualUriParts? {
        val idx = uri.indexOf("://")
        if (idx <= 0) return null
        val scheme = uri.substring(0, idx).lowercase()
        val rest = uri.substring(idx + 3)
        if (rest.contains('\\') || rest.contains('?') || rest.contains('#')) return null

        val authority: String
        val rawPath: String
        if (rest.startsWith("/")) {
            // 3-slash URI such as saf:///storage/emulated/0/Movies
            authority = ""
            rawPath = rest
        } else {
            val slashIdx = rest.indexOf('/')
            if (slashIdx < 0) {
                authority = rest
                rawPath = "/"
            } else {
                authority = rest.substring(0, slashIdx)
                rawPath = rest.substring(slashIdx)
            }
            if (authority.isEmpty() || authority == "." || authority == "..") return null
        }

        // Reject any '..' traversal segment (including URL-decoded)
        val rawSegments = rawPath.split('/')
        for (seg in rawSegments) {
            if (seg == "..") return null
            val decoded = try {
                URLDecoder.decode(seg.replace("+", "%2B"), "UTF-8")
            } catch (_: Exception) {
                return null
            }
            if (decoded == ".." || decoded.contains('/') || decoded.contains('\\') || decoded.contains('\u0000')) {
                return null
            }
        }

        val cleanSegments = rawSegments.filter { it.isNotEmpty() && it != "." }
        val normalizedPath = "/" + cleanSegments.joinToString("/")
        return VirtualUriParts(scheme, authority, normalizedPath)
    }

    // =========================================================================
    // 2. URL Validation
    // =========================================================================

    /**
     * Validates that [url] resolves to a permitted private/link-local IP range.
     *
     * Allowed:
     * - RFC 1918: 192.168.0.0/16, 10.0.0.0/8, 172.16.0.0/12
     * - Link-local: 169.254.0.0/16
     * - IPv6 link-local (fe80::/10) and ULA (fc00::/7)
     *
     * Blocked:
     * - Public IPs, localhost (127.0.0.0/8), 0.0.0.0, ::1, global unicast IPv6
     */
    fun validateUrl(url: String): Boolean {
        if (url.isBlank()) return false

        val parsed = try {
            URI(url)
        } catch (e: Exception) {
            DlnaLog.w(TAG, "validateUrl: failed to parse URL", e)
            return false
        }
        val scheme = parsed.scheme?.lowercase() ?: return false
        if (scheme != "http" && scheme != "https") {
            DlnaLog.w(TAG, "validateUrl: blocked unsupported scheme '$scheme'")
            return false
        }
        val host: String = parsed.host ?: return false

        if (host.isBlank()) return false

        val addresses: Array<InetAddress> = try {
            InetAddress.getAllByName(host)
        } catch (e: UnknownHostException) {
            DlnaLog.w(TAG, "validateUrl: DNS resolution failed for host '$host'", e)
            return false
        }

        if (addresses.isEmpty()) return false

        for (addr in addresses) {
            if (!isAddressAllowed(addr)) {
                DlnaLog.w(TAG, "validateUrl: blocked address ${addr.hostAddress} for host '$host'")
                return false
            }
        }

        return true
    }

    /**
     * Returns true if [addr] is in a permitted private/link-local range.
     */
    private fun isAddressAllowed(addr: InetAddress): Boolean {
        when (addr) {
            is Inet4Address -> {
                if (addr.isLoopbackAddress) return false
                val raw = addr.address
                if (raw.size != 4) return false
                val firstByte = raw[0].toInt() and 0xFF

                // 10.0.0.0/8
                if (firstByte == 10) return true
                // 192.168.0.0/16
                if (firstByte == 192 && (raw[1].toInt() and 0xFF) == 168) return true
                // 172.16.0.0/12
                if (firstByte == 172 && (raw[1].toInt() and 0xFF) in 16..31) return true
                // 169.254.0.0/16 (link-local)
                if (firstByte == 169 && (raw[1].toInt() and 0xFF) == 254) return true
                return false
            }
            is Inet6Address -> {
                if (addr.isLoopbackAddress) return false
                val raw = addr.address
                if (raw.size != 16) return false

                // fe80::/10 (link-local unicast)
                if ((raw[0].toInt() and 0xFF) == 0xFE && (raw[1].toInt() and 0xC0) == 0x80) {
                    return true
                }
                // fc00::/7 (Unique Local Address)
                if ((raw[0].toInt() and 0xFE) == 0xFC) {
                    return true
                }
                // Block global unicast (everything else for IPv6)
                return false
            }
            else -> return false
        }
    }

    // =========================================================================
    // 3. Rate Limiter (Token Bucket per source IP)
    // =========================================================================

    /**
     * Checks whether a request from [sourceIp] for [endpoint] is allowed
     * according to the token bucket rate limit.
     *
     * Thread-safe. Automatically cleans up stale entries.
     */
    fun allowRequest(sourceIp: String, endpoint: EndpointType): Boolean {
        if (sourceIp.isBlank()) return false

        val nowNanos = clockNanos()
        val nowMs = nowNanos / 1_000_000L
        val key = "$sourceIp:${endpoint.name}"
        val entry = tokenBuckets.computeIfAbsent(key) {
            TokenBucketEntry(TokenBucket(endpoint.maxTokens, endpoint.refillRate), nowMs)
        }

        entry.lastAccessMs = nowMs

        if (tokenBuckets.size > 100) {
            val lastSweep = lastCleanupNanos.get()
            if (nowNanos - lastSweep >= RATE_LIMITER_SWEEP_INTERVAL_NANOS &&
                lastCleanupNanos.compareAndSet(lastSweep, nowNanos)
            ) {
                cleanupStaleBuckets(nowMs)
            }
        }

        return entry.bucket.tryConsume()
    }

    /**
     * Removes bucket entries that have seen no activity for [RATE_LIMITER_CLEANUP_MILLIS].
     */
    private fun cleanupStaleBuckets(nowMs: Long = clockNanos() / 1_000_000L) {
        val cutoff = nowMs - RATE_LIMITER_CLEANUP_MILLIS
        tokenBuckets.entries.removeIf { it.value.lastAccessMs < cutoff }
    }

    // =========================================================================
    // 4. Request Size Caps
    // =========================================================================

    /**
     * Validates that [headers] and [body] do not exceed maximum size limits.
     *
     * @return `true` if all size checks pass, `false` if any limit is exceeded.
     */
    fun validateRequestSize(headers: Map<String, String>, body: ByteArray?): Boolean {
        if (headers.isNotEmpty()) {
            var totalHeaderSize = 0
            for ((key, value) in headers) {
                totalHeaderSize += key.length + value.length
                if (totalHeaderSize > MAX_HTTP_HEADER_SIZE) {
                    DlnaLog.w(TAG, "validateRequestSize: header size exceeded ($totalHeaderSize > $MAX_HTTP_HEADER_SIZE)")
                    return false
                }
            }
        }

        if (body != null && body.size > MAX_HTTP_BODY_SIZE) {
            DlnaLog.w(TAG, "validateRequestSize: body size exceeded (${body.size} > $MAX_HTTP_BODY_SIZE)")
            return false
        }

        return true
    }

    /**
     * Validates that a URI string does not exceed the maximum allowed length.
     */
    fun validateUriLength(uri: String): Boolean {
        if (uri.length > MAX_URI_LENGTH) {
            DlnaLog.w(TAG, "validateUriLength: URI too long (${uri.length} > $MAX_URI_LENGTH)")
            return false
        }
        return true
    }

    // =========================================================================
    // 5. Connection Limiter
    // =========================================================================

    /**
     * Attempts to acquire a connection slot.
     *
     * @return `true` if a slot was acquired, `false` if at maximum connections.
     */
    fun tryAcquireConnection(): Boolean {
        while (true) {
            val current = activeConnections.get()
            if (current >= MAX_CONCURRENT_CONNECTIONS) {
                DlnaLog.w(TAG, "tryAcquireConnection: at max connections ($MAX_CONCURRENT_CONNECTIONS)")
                return false
            }
            if (activeConnections.compareAndSet(current, current + 1)) {
                return true
            }
        }
    }

    /**
     * Releases a previously acquired connection slot.
     * The counter is floored at 0 to prevent underflow.
     */
    fun releaseConnection() {
        activeConnections.updateAndGet { current ->
            if (current > 0) current - 1 else 0
        }
    }

    /**
     * Returns the number of currently active connections.
     */
    fun activeConnectionCount(): Int = activeConnections.get()
}
