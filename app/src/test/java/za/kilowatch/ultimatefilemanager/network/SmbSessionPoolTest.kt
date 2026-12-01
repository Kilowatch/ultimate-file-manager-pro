package za.kilowatch.ultimatefilemanager.network

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class SmbSessionPoolTest {

    private lateinit var originalCloseAction: () -> Unit

    @Before
    fun setUp() {
        originalCloseAction = SmbSessionPool.closeAction
        // Reset state to inactive without invoking native JNI
        SmbSessionPool.closeAction = {}
        SmbSessionPool.closeAll()
    }

    @After
    fun tearDown() {
        SmbSessionPool.closeAction = {}
        SmbSessionPool.closeAll()
        SmbSessionPool.closeAction = originalCloseAction
    }

    @Test
    fun closeAll_isNoOpWhenNoSessionWasOpened() {
        val closeCalls = AtomicInteger(0)
        SmbSessionPool.closeAction = { closeCalls.incrementAndGet() }

        SmbSessionPool.closeAll()
        SmbSessionPool.closeAll()

        assertEquals(0, closeCalls.get())
    }

    @Test
    fun closeAll_invokesNativeCloseOnceAfterMarkUsedAndResets() {
        val closeCalls = AtomicInteger(0)
        SmbSessionPool.closeAction = { closeCalls.incrementAndGet() }

        SmbSessionPool.markUsed()
        SmbSessionPool.closeAll()
        assertEquals(1, closeCalls.get())

        // Second closeAll without another markUsed must be a no-op
        SmbSessionPool.closeAll()
        assertEquals(1, closeCalls.get())

        // Re-marking active allows the next closeAll to run
        SmbSessionPool.markUsed()
        SmbSessionPool.closeAll()
        assertEquals(2, closeCalls.get())
    }

    @Test
    fun closeAll_swallowsExceptionsFromCloseAction() {
        SmbSessionPool.closeAction = { throw RuntimeException("simulated teardown failure") }

        SmbSessionPool.markUsed()
        SmbSessionPool.closeAll()
    }
}
