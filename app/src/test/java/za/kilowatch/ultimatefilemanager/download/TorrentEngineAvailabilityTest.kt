package za.kilowatch.ultimatefilemanager.download

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import za.kilowatch.ultimatefilemanager.download.TorrentEngineAvailability.AvailabilityState
import za.kilowatch.ultimatefilemanager.download.TorrentEngineAvailability.UnavailableReason

class TorrentEngineAvailabilityTest {

    @Before
    fun setUp() {
        TorrentEngineAvailability.resetForTesting(null)
    }

    @After
    fun tearDown() {
        TorrentEngineAvailability.resetForTesting(null)
    }

    @Test
    fun evaluate_api26_shortCircuitsWithoutCallingNativeLoader() {
        var loaderInvoked = false
        val state = TorrentEngineAvailability.evaluate(sdkInt = 26) {
            loaderInvoked = true
        }

        assertFalse("Native loader must not run on API 26", loaderInvoked)
        assertTrue(state is AvailabilityState.Unavailable)
        assertEquals(
            UnavailableReason.ANDROID_VERSION_TOO_OLD,
            (state as AvailabilityState.Unavailable).reason
        )
    }

    @Test
    fun evaluate_api27_shortCircuitsWithoutCallingNativeLoader() {
        var loaderInvoked = false
        val state = TorrentEngineAvailability.evaluate(sdkInt = 27) {
            loaderInvoked = true
        }

        assertFalse("Native loader must not run on API 27", loaderInvoked)
        assertEquals(
            UnavailableReason.ANDROID_VERSION_TOO_OLD,
            (state as AvailabilityState.Unavailable).reason
        )
    }

    @Test
    fun evaluate_api28_withWorkingNativeLoader_returnsAvailable() {
        var loaderInvoked = false
        val state = TorrentEngineAvailability.evaluate(sdkInt = 28) {
            loaderInvoked = true
        }

        assertTrue(loaderInvoked)
        assertEquals(AvailabilityState.Available, state)
    }

    @Test
    fun evaluate_api28_withUnsatisfiedLinkError_returnsNativeLoadFailed() {
        val state = TorrentEngineAvailability.evaluate(sdkInt = 28) {
            throw UnsatisfiedLinkError("dlopen failed: cannot locate symbol \"aligned_alloc\"")
        }

        assertTrue(state is AvailabilityState.Unavailable)
        val unavailable = state as AvailabilityState.Unavailable
        assertEquals(UnavailableReason.NATIVE_LOAD_FAILED, unavailable.reason)
        assertTrue(unavailable.detail?.contains("aligned_alloc") == true)
    }

    @Test
    fun evaluate_api34_withLinkageError_returnsNativeLoadFailed() {
        val state = TorrentEngineAvailability.evaluate(sdkInt = 34) {
            throw LinkageError("Look for your architecture binary instructions")
        }

        assertTrue(state is AvailabilityState.Unavailable)
        assertEquals(
            UnavailableReason.NATIVE_LOAD_FAILED,
            (state as AvailabilityState.Unavailable).reason
        )
    }

    @Test
    fun evaluate_api34_withExceptionInInitializerError_returnsNativeLoadFailed() {
        val state = TorrentEngineAvailability.evaluate(sdkInt = 34) {
            throw ExceptionInInitializerError(UnsatisfiedLinkError("missing so"))
        }

        assertTrue(state is AvailabilityState.Unavailable)
        assertEquals(
            UnavailableReason.NATIVE_LOAD_FAILED,
            (state as AvailabilityState.Unavailable).reason
        )
    }

    @Test
    fun markUnavailable_latchesNativeFailureAfterAvailable() {
        TorrentEngineAvailability.resetForTesting(AvailabilityState.Available)
        assertTrue(TorrentEngineAvailability.isAvailable())
        assertNull(TorrentEngineAvailability.unavailableReason())

        TorrentEngineAvailability.markUnavailable(
            UnavailableReason.NATIVE_LOAD_FAILED,
            "secondary JNI failure"
        )

        assertFalse(TorrentEngineAvailability.isAvailable())
        assertEquals(
            UnavailableReason.NATIVE_LOAD_FAILED,
            TorrentEngineAvailability.unavailableReason()
        )
    }

    @Test
    fun markUnavailable_preservesAndroidVersionTooOldReason() {
        TorrentEngineAvailability.resetForTesting(
            AvailabilityState.Unavailable(UnavailableReason.ANDROID_VERSION_TOO_OLD, "SDK 26 < 28")
        )

        TorrentEngineAvailability.markUnavailable(
            UnavailableReason.NATIVE_LOAD_FAILED,
            "should not overwrite OS version reason"
        )

        assertFalse(TorrentEngineAvailability.isAvailable())
        assertEquals(
            UnavailableReason.ANDROID_VERSION_TOO_OLD,
            TorrentEngineAvailability.unavailableReason()
        )
    }
}
