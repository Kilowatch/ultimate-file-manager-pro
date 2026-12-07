package za.kilowatch.ultimatefilemanager.download

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadSpeedLimiterTest {

    @Test
    fun unlimitedLimiter_doesNotBlock() {
        val limiter = DownloadSpeedLimiter(0L)
        val start = System.currentTimeMillis()
        repeat(10) { limiter.acquire(64 * 1024) }
        val elapsed = System.currentTimeMillis() - start
        assertTrue("Unlimited limiter should not sleep (took ${elapsed}ms)", elapsed < 200L)
    }

    @Test
    fun rateLimitedLimiter_throttlesAndAllowsLiveUpdate() {
        val limiter = DownloadSpeedLimiter(100_000L) // 100 KB/s (burst cap = 64 KB)
        assertEquals(100_000L, limiter.getLimitBytesPerSec())
        // Drain burst (64 KB) then acquire 30 KB -> should sleep ~250-350ms
        val start = System.currentTimeMillis()
        limiter.acquire(65_536)
        limiter.acquire(30_000)
        val elapsed = System.currentTimeMillis() - start
        assertTrue("Expected throttling >= 150ms, actual ${elapsed}ms", elapsed >= 150L)

        // Live update to unlimited
        limiter.setLimitBytesPerSec(0L)
        assertEquals(0L, limiter.getLimitBytesPerSec())
        val startUnlim = System.currentTimeMillis()
        limiter.acquire(100_000)
        assertTrue(System.currentTimeMillis() - startUnlim < 100L)
    }
}
