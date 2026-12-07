package za.kilowatch.ultimatefilemanager.download

import java.util.concurrent.atomic.AtomicBoolean

/**
 * Thread-safe token-bucket rate limiter for download bandwidth throttling.
 * Pure Kotlin (zero Android imports) so it runs directly in plain JUnit tests.
 *
 * Calling [setLimitBytesPerSec] takes effect immediately on the next [acquire] call
 * without restarting active transfers. A limit of 0 (or negative) means unlimited.
 */
class DownloadSpeedLimiter(
    initialLimitBytesPerSec: Long = 0L,
    private val nanoTimeProvider: () -> Long = { System.nanoTime() }
) {
    private val lock = Any()

    @Volatile
    private var limitBytesPerSec: Long = initialLimitBytesPerSec.coerceAtLeast(0L)

    private var availableTokens: Double = initialLimitBytesPerSec.coerceAtLeast(0L).toDouble()
    private var lastRefillNanos: Long = nanoTimeProvider()

    fun getLimitBytesPerSec(): Long = limitBytesPerSec

    fun setLimitBytesPerSec(bytesPerSec: Long) {
        val clamped = bytesPerSec.coerceAtLeast(0L)
        synchronized(lock) {
            limitBytesPerSec = clamped
            lastRefillNanos = nanoTimeProvider()
            availableTokens = clamped.toDouble().coerceAtMost(maxBurstBytes(clamped))
            (lock as Object).notifyAll()
        }
    }

    /**
     * Blocks until [bytes] tokens are available (or until [cancelled] becomes true or thread is interrupted).
     */
    fun acquire(bytes: Int, cancelled: AtomicBoolean? = null) {
        if (bytes <= 0) return
        if (limitBytesPerSec <= 0L) return

        var remaining = bytes.toDouble()
        while (remaining > 0.0) {
            if (cancelled?.get() == true || Thread.currentThread().isInterrupted) return

            synchronized(lock) {
                val limit = limitBytesPerSec
                if (limit <= 0L) return

                val now = nanoTimeProvider()
                val elapsedSec = ((now - lastRefillNanos).coerceAtLeast(0L)) / 1_000_000_000.0
                if (elapsedSec > 0.0) {
                    val burstCap = maxBurstBytes(limit)
                    availableTokens = (availableTokens + elapsedSec * limit).coerceAtMost(burstCap)
                    lastRefillNanos = now
                }

                if (availableTokens >= remaining) {
                    availableTokens -= remaining
                    return
                } else if (availableTokens > 0.0) {
                    remaining -= availableTokens
                    availableTokens = 0.0
                }

                val waitSec = remaining / limit.toDouble()
                val sleepMs = (waitSec * 1000.0).toLong().coerceIn(1L, 250L)
                try {
                    (lock as Object).wait(sleepMs)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    return
                }
            }
        }
    }

    private fun maxBurstBytes(limitBps: Long): Double {
        // Allow up to 0.5s burst (at least 64 KB) for smooth streaming without stalling
        return maxOf(limitBps * 0.5, 65536.0)
    }

    companion object {
        /**
         * Acquires tokens from both an optional [globalLimiter] and an optional [perItemLimiter].
         */
        fun acquireBoth(
            bytes: Int,
            globalLimiter: DownloadSpeedLimiter?,
            perItemLimiter: DownloadSpeedLimiter?,
            cancelled: AtomicBoolean? = null
        ) {
            if (bytes <= 0) return
            perItemLimiter?.acquire(bytes, cancelled)
            if (cancelled?.get() == true) return
            globalLimiter?.acquire(bytes, cancelled)
        }
    }
}
