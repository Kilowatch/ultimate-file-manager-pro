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
        val createdWithForceTls12: Boolean,
        val lastUsedMs: Long = System.currentTimeMillis()
    )

    private val pool = ConcurrentHashMap<PoolKey, ConcurrentLinkedQueue<IdleEntry>>()

    /**
     * Shares that hit an FTP `425` TLS session resumption error on TLS 1.3 and fell back to TLS 1.2
     * for the remainder of this app session (cleared on [closeAll]).
     */
    private val forceTls12Keys = ConcurrentHashMap.newKeySet<PoolKey>()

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
            val staleProtocol = !entry.createdWithForceTls12 && forceTls12Keys.contains(key)
            if (!staleProtocol && isAlive(candidate)) {
                return PooledFtpClient(
                    client = candidate,
                    onRelease = { returnToPool(key, candidate, entry.createdWithForceTls12) },
                    onInvalidate = { closeClient(candidate) }
                )
            } else {
                closeClient(candidate)
            }
        }

        // No healthy idle client found: open a fresh one
        val createdWithForceTls12 = forceTls12Keys.contains(key)
        val fresh = createClientOnIo(share, createdWithForceTls12)
        return PooledFtpClient(
            client = fresh,
            onRelease = { returnToPool(key, fresh, createdWithForceTls12) },
            onInvalidate = { closeClient(fresh) }
        )
    }

    private fun returnToPool(key: PoolKey, client: FTPClient, createdWithForceTls12: Boolean) {
        if ((!createdWithForceTls12 && forceTls12Keys.contains(key)) || !isAlive(client)) {
            closeClient(client)
            return
        }
        val queue = pool.getOrPut(key) { ConcurrentLinkedQueue() }
        if (queue.size < MAX_IDLE_PER_SHARE) {
            queue.offer(IdleEntry(client, createdWithForceTls12, System.currentTimeMillis()))
        } else {
            closeClient(client)
        }
    }

    /** Returns true if [share] has fallen back to TLS 1.2 for this app session. */
    fun isForceTls12(share: NetworkShare): Boolean = forceTls12Keys.contains(poolKey(share))

    /**
     * Marks [share] to use TLS 1.2 for subsequent connections in this app session and closes
     * any idle pooled connections for that share so the next [borrow] opens a fresh TLS 1.2 session.
     */
    fun markForceTls12(share: NetworkShare) {
        val key = poolKey(share)
        forceTls12Keys.add(key)
        pool.remove(key)?.let { queue ->
            while (true) {
                val entry = queue.poll() ?: break
                closeClient(entry.client)
            }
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
        forceTls12Keys.clear()
    }

    internal fun poolKey(share: NetworkShare) = PoolKey(
        host = share.host.trim().lowercase(Locale.ROOT),
        port = share.effectivePort,
        username = share.username.trim(),
        passwordDigest = sha256String(share.password),
        ftpTlsMode = runCatching { FtpTlsMode.fromStringStrict(share.ftpTlsMode).name }
            .getOrElse { share.ftpTlsMode.trim().uppercase(Locale.ROOT) },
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

    private suspend fun createClientOnIo(
        share: NetworkShare,
        forceTls12: Boolean = isForceTls12(share)
    ): FTPClient = withContext(Dispatchers.IO) {
        try {
            FtpTlsHelper.createAndConnect(
                share = share,
                connectTimeoutMs = CONNECT_TIMEOUT_MS,
                dataTimeoutMs = DATA_TIMEOUT_MS,
                forceTls12 = forceTls12
            )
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
