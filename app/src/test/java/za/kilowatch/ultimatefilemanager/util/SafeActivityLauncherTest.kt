package za.kilowatch.ultimatefilemanager.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SafeActivityLauncherTest {

    @Test
    fun launchSafely_whenResolvable_launchesAndReturnsTrue() {
        var launched = false
        var unavailableCalled = false

        val result = SafeActivityLauncher.launchSafely(
            canResolve = { true },
            launch = { launched = true },
            onUnavailable = { unavailableCalled = true }
        )

        assertTrue(result)
        assertTrue(launched)
        assertFalse(unavailableCalled)
    }

    @Test
    fun launchSafely_whenUnresolvable_skipsLaunchAndNotifiesUnavailable() {
        var launched = false
        var unavailableCalled = false
        var receivedError: Throwable? = IllegalStateException("sentinel")

        val result = SafeActivityLauncher.launchSafely(
            canResolve = { false },
            launch = { launched = true },
            onUnavailable = { err ->
                unavailableCalled = true
                receivedError = err
            }
        )

        assertFalse(result)
        assertFalse(launched)
        assertTrue(unavailableCalled)
        assertNull(receivedError)
    }

    @Test
    fun launchSafely_whenSecurityExceptionThrown_catchesAndNotifiesUnavailable() {
        var receivedError: Throwable? = null

        val result = SafeActivityLauncher.launchSafely(
            canResolve = { true },
            launch = { throw SecurityException("Permission Denial: not exported") },
            onUnavailable = { err -> receivedError = err }
        )

        assertFalse(result)
        assertTrue(receivedError is SecurityException)
        assertEquals("Permission Denial: not exported", receivedError?.message)
    }
}
