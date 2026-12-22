package za.kilowatch.ultimatefilemanager.network

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.apache.commons.net.ftp.FTPClient
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Singleton FTP connection pool — mirrors the design of [SshSessionPool].
 *
 * Keeps authenticated [FTPClient] connections alive per share credential key so
 * sequential and concurrent operations (list -> transfer -> delete ...) reuse
 * existing FTP connections instead of performing a fresh TCP connect + login on every call.
 *
 * ## Pool key
 * `host:port:username:password:ftpTlsMode:allowInsecureTls:hostKeyFingerprint`
 *
 * ## Dedicated connections
 * [borrow] with `dedicated = true` creates a fresh [FTPClient] that is never returned
 * to the pool and is closed when [PooledFtpClient.release] is called.
 *
 * ## Idle eviction
 * A background daemon thread closes connections that have been idle for >= [IDLE_TIMEOUT_MS].
 */
object FtpSessionPool {

    private const val CONNECT_TIMEOUT_MS = 10_000
    private const val DATA_TIMEOUT_MS    = 0
    private const val IDLE_TIMEOUT_MS    = 60_000L // 1 minute idle timeout
    private const val MAX_IDLE_PER_SHARE = 8

    internal data class PoolKey(
        val host: String,
        val port: Int,
        val username: String,
        val passwordDigest: String,
        val ftpTlsMode: String,
        val allowInsecureTls: Boolean,
        val hostKeyFingerprint: String?
    ) {
        override fun toString(): String =
            "PoolKey(host=$host, port=$port, username=$username, passwordDigest=<redacted>, ftpTlsMode=$ftpTlsMode, allowInsecureTls=$allowInsecureTls, hasPin=${!hostKeyFingerprint.isNullOrBlank()})"
    }

    private class IdleEntry(
        val client: FTPClient,
        val lastUsedMs: Long = System.currentTimeMillis()
    )

    private val pool = ConcurrentHashMap<PoolKey, ConcurrentLinkedQueue<IdleEntry>>()

    private val evictor = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "ftp-pool-evictor").also { it.isDaemon = true }
    }

    init {
        evictor.scheduleAtFixedRate(::evictIdle, 30, 30, TimeUnit.SECONDS)
    }

    /**
     * Borrow an authenticated [PooledFtpClient] for [share].
     *
     * @param share The network share to connect to.
     * @param dedicated If true, the returned client is never pooled and is
     *   disconnected when [PooledFtpClient.release] is called.
     */
    suspend fun borrow(share: NetworkShare, dedicated: Boolean = false): PooledFtpClient {
        if (dedicated) {
            val fresh = createClientOnIo(share)
            return PooledFtpClient(
                client = fresh,
                onRelease = { closeClient(fresh) },
                onInvalidate = { closeClient(fresh) }
            )
        }

        val key = poolKey(share)
        val queue = pool.getOrPut(key) { ConcurrentLinkedQueue() }

        // Try borrowing a healthy existing client from the pool
        while (true) {
            val entry = queue.poll() ?: break
            val candidate = entry.client
            if (isAlive(candidate)) {
                return PooledFtpClient(
                    client = candidate,
                    onRelease = { returnToPool(key, candidate) },
                    onInvalidate = { closeClient(candidate) }
                )
            } else {
                closeClient(candidate)
            }
        }

        // No healthy idle client found: open a fresh one
        val fresh = createClientOnIo(share)
        return PooledFtpClient(
            client = fresh,
            onRelease = { returnToPool(key, fresh) },
            onInvalidate = { closeClient(fresh) }
        )
    }

    private fun returnToPool(key: PoolKey, client: FTPClient) {
        if (!isAlive(client)) {
            closeClient(client)
            return
        }
        val queue = pool.getOrPut(key) { ConcurrentLinkedQueue() }
        if (queue.size < MAX_IDLE_PER_SHARE) {
            queue.offer(IdleEntry(client, System.currentTimeMillis()))
        } else {
            closeClient(client)
        }
    }

    /** Close every pooled connection. Call on memory trim or app backgrounding. */
    fun closeAll() {
        pool.values.forEach { queue ->
            while (true) {
                val entry = queue.poll() ?: break
                closeClient(entry.client)
            }
        }
        pool.clear()
    }

    internal fun poolKey(share: NetworkShare) = PoolKey(
        host = share.host.trim().lowercase(Locale.ROOT),
        port = share.effectivePort,
        username = share.username.trim(),
        passwordDigest = sha256String(share.password),
        ftpTlsMode = FtpTlsMode.fromString(share.ftpTlsMode).name,
        allowInsecureTls = share.allowInsecureTls,
        hostKeyFingerprint = share.hostKeyFingerprint?.trim()?.lowercase(Locale.ROOT)
    )

    private fun sha256String(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        return buildString(digest.size * 2) {
            for (b in digest) {
                append(((b.toInt() shr 4) and 0x0F).toString(16))
                append((b.toInt() and 0x0F).toString(16))
            }
        }
    }

    private fun isAlive(ftp: FTPClient): Boolean = try {
        ftp.isConnected && ftp.isAvailable && ftp.sendNoOp()
    } catch (_: Exception) {
        false
    }

    private fun closeClient(ftp: FTPClient?) {
        runCatching { ftp?.logout() }
        runCatching { ftp?.disconnect() }
    }

    private fun evictIdle() {
        val now = System.currentTimeMillis()
        val mapIterator = pool.entries.iterator()
        while (mapIterator.hasNext()) {
            val (_, queue) = mapIterator.next()
            val iterator = queue.iterator()
            while (iterator.hasNext()) {
                val entry = iterator.next()
                if (now - entry.lastUsedMs >= IDLE_TIMEOUT_MS) {
                    iterator.remove()
                    closeClient(entry.client)
                }
            }
            if (queue.isEmpty()) {
                mapIterator.remove()
            }
        }
    }

    private suspend fun createClientOnIo(share: NetworkShare): FTPClient = withContext(Dispatchers.IO) {
        try {
            FtpTlsHelper.createAndConnect(share, CONNECT_TIMEOUT_MS, DATA_TIMEOUT_MS)
        } catch (e: FtpCertUntrustedException) {
            throw e
        } catch (e: FtpTlsRequiredException) {
            throw e
        } catch (e: FtpConnectionException) {
            throw e
        } catch (e: Exception) {
            throw FtpTlsHelper.unwrapSpecialException(e) ?: FtpConnectionException(share.host, share.effectivePort, e)
        }
    }

    // ── Public types ──────────────────────────────────────────────────────────

    /**
     * A borrowed, authenticated FTP connection from the pool (or a dedicated one).
     */
    class PooledFtpClient(
        val client: FTPClient,
        private val onRelease: () -> Unit,
        private val onInvalidate: () -> Unit
    ) : AutoCloseable {
        fun release() = onRelease()
        fun invalidate() = onInvalidate()
        override fun close() = release()
    }
}
