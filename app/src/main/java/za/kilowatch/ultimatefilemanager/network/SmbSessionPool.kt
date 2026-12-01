package za.kilowatch.ultimatefilemanager.network

import androidx.annotation.VisibleForTesting
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Singleton SMB session manager.
 *
 * Multiplexed connection pooling, keepalive Echo, and idle eviction are managed
 * natively in the Go SMB client runtime. [closeAll] closes all active Go connections
 * and file handles when the app goes to background or network connectivity changes.
 *
 * Guarded by [hasActiveSession] so that cold-startup network callbacks and
 * `TRIM_MEMORY_COMPLETE` never eagerly load `libgojni.so` when no SMB session has
 * been opened in this process.
 */
object SmbSessionPool {

    private val hasActiveSession = AtomicBoolean(false)

    @Volatile
    @VisibleForTesting
    internal var closeAction: () -> Unit = { smbclient.Smbclient.smbCloseAll() }

    fun markUsed() {
        hasActiveSession.set(true)
    }

    fun closeAll() {
        if (!hasActiveSession.getAndSet(false)) return
        runCatching {
            closeAction()
        }
    }
}
