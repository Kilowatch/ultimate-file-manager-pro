package za.kilowatch.ultimatefilemanager.network

import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Unified per-pane / per-folder destination writability checker and session cache.
 *
 * - Never writes temporary probe files to remote servers.
 * - Immediately returns [WriteAccess.READ_ONLY_SETTING] when a [NetworkShare] is configured
 *   as read-only in UFM (including DLNA).
 * - For NFS shares with readOnly == false, queries passive NFS export/access status via
 *   [NfsShareClient.checkWritable] and caches per (shareId, path).
 * - For SMB / other Read-Write shares where server ACLs cannot be queried passively, starts
 *   as [WriteAccess.UNKNOWN] (leaving Paste enabled) and records [WriteAccess.READ_ONLY_SERVER]
 *   in the session cache if a write attempt fails with access-denied / read-only.
 */
object DestinationWritabilityChecker {

    enum class WriteAccess {
        WRITABLE,
        READ_ONLY_SETTING,
        READ_ONLY_SERVER,
        UNKNOWN;

        val isKnownReadOnly: Boolean
            get() = this == READ_ONLY_SETTING || this == READ_ONLY_SERVER
    }

    private val cache = ConcurrentHashMap<String, WriteAccess>()

    private fun normalizePath(remotePath: String): String {
        val trimmed = remotePath.trim().replace('\\', '/')
        return trimmed.trim('/')
    }

    private fun cacheKey(connectionId: String, remotePath: String): String {
        return "$connectionId::${normalizePath(remotePath)}"
    }

    /** Checks a local directory's OS write permission. */
    fun checkLocal(dir: File?): WriteAccess {
        if (dir == null) return WriteAccess.UNKNOWN
        if (!dir.exists()) return WriteAccess.UNKNOWN
        return if (dir.canWrite()) WriteAccess.WRITABLE else WriteAccess.READ_ONLY_SERVER
    }

    /** Fast non-blocking check using share configuration and session cache only. */
    fun peekNetwork(share: NetworkShare?, remotePath: String): WriteAccess {
        if (share == null) return WriteAccess.UNKNOWN
        if (share.readOnly || share.type == ShareType.DLNA) return WriteAccess.READ_ONLY_SETTING
        return cache[cacheKey(share.id, remotePath)] ?: WriteAccess.UNKNOWN
    }

    /**
     * Checks writability for a network/online share at [remotePath].
     * Safe to call from an IO coroutine. Caches passive NFS results per (shareId, path).
     */
    fun checkNetwork(share: NetworkShare?, remotePath: String, forceRefresh: Boolean = false): WriteAccess {
        if (share == null) return WriteAccess.UNKNOWN
        if (share.readOnly || share.type == ShareType.DLNA) return WriteAccess.READ_ONLY_SETTING

        val key = cacheKey(share.id, remotePath)
        if (forceRefresh) {
            cache.remove(key)
        } else {
            cache[key]?.let { return it }
        }

        if (share.type == ShareType.NFS) {
            val result = try {
                NfsShareClient.checkWritable(share, remotePath)
            } catch (_: Exception) {
                WriteAccess.UNKNOWN
            }
            if (result != WriteAccess.UNKNOWN) {
                cache[key] = result
            }
            return result
        }

        return WriteAccess.UNKNOWN
    }

    /** Records that the server rejected a write with read-only / permission denied. */
    fun markServerReadOnly(connectionId: String, remotePath: String) {
        if (connectionId.isBlank()) return
        cache[cacheKey(connectionId, remotePath)] = WriteAccess.READ_ONLY_SERVER
    }

    /** Records that a write succeeded, clearing any stale read-only cache entry. */
    fun markWritable(connectionId: String, remotePath: String) {
        if (connectionId.isBlank()) return
        cache[cacheKey(connectionId, remotePath)] = WriteAccess.WRITABLE
    }

    /** Invalidates cached writability for [connectionId] (all paths if [remotePath] is null). */
    fun invalidate(connectionId: String, remotePath: String? = null) {
        if (remotePath != null) {
            cache.remove(cacheKey(connectionId, remotePath))
        } else {
            val prefix = "$connectionId::"
            val keys = cache.keys.filter { it.startsWith(prefix) }
            keys.forEach { cache.remove(it) }
        }
    }

    /** Clears the entire session cache (used on reconnect/logout or tests). */
    fun clearAll() {
        cache.clear()
    }
}
