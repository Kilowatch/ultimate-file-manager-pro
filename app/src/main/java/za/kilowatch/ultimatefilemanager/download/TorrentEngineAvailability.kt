package za.kilowatch.ultimatefilemanager.download

import android.os.Build

/**
 * Single source of truth for whether the native libtorrent4j BitTorrent engine
 * can be loaded and used on the current device.
 *
 * libtorrent4j 2.1.0-39's native library (`libtorrent4j.so`) references Bionic's
 * `aligned_alloc`, which was introduced in Android 9 (API 28). On Android 8.0–8.1
 * (API 26–27) — or any device where `dlopen` fails — calling into `libtorrent4j`
 * throws `UnsatisfiedLinkError` / `LinkageError`.
 *
 * Pure evaluation logic lives in [evaluate] without Android framework calls so
 * plain JUnit tests can exercise it directly.
 */
object TorrentEngineAvailability {

    /** Android 9 (Pie) — first API level with Bionic `aligned_alloc`. */
    const val MIN_SUPPORTED_SDK: Int = 28

    enum class UnavailableReason {
        ANDROID_VERSION_TOO_OLD,
        NATIVE_LOAD_FAILED
    }

    sealed class AvailabilityState {
        data object Available : AvailabilityState()
        data class Unavailable(
            val reason: UnavailableReason,
            val detail: String? = null
        ) : AvailabilityState()
    }

    private val lock = Any()

    @Volatile
    private var cachedState: AvailabilityState? = null

    /**
     * Pure, unit-testable availability evaluation.
     * Short-circuits when [sdkInt] < [MIN_SUPPORTED_SDK] without invoking [nativeLoader].
     */
    fun evaluate(sdkInt: Int, nativeLoader: () -> Unit): AvailabilityState {
        if (sdkInt < MIN_SUPPORTED_SDK) {
            return AvailabilityState.Unavailable(
                reason = UnavailableReason.ANDROID_VERSION_TOO_OLD,
                detail = "SDK $sdkInt < $MIN_SUPPORTED_SDK"
            )
        }
        return try {
            nativeLoader()
            AvailabilityState.Available
        } catch (e: LinkageError) {
            AvailabilityState.Unavailable(
                reason = UnavailableReason.NATIVE_LOAD_FAILED,
                detail = e.message
            )
        } catch (e: RuntimeException) {
            AvailabilityState.Unavailable(
                reason = UnavailableReason.NATIVE_LOAD_FAILED,
                detail = e.message
            )
        }
    }

    /**
     * Checks and caches BitTorrent availability for the lifetime of the process.
     */
    fun check(): AvailabilityState {
        cachedState?.let { return it }
        return synchronized(lock) {
            cachedState?.let { return@synchronized it }
            val result = evaluate(Build.VERSION.SDK_INT) {
                System.loadLibrary("torrent4j")
            }
            cachedState = result
            result
        }
    }

    fun isAvailable(): Boolean = check() is AvailabilityState.Available

    fun unavailableReason(): UnavailableReason? =
        (check() as? AvailabilityState.Unavailable)?.reason

    /**
     * Latches the engine as unavailable if a secondary `LinkageError` or initialization
     * failure occurs when constructing `TorrentEngine` / `SessionManager`.
     */
    fun markUnavailable(reason: UnavailableReason, detail: String? = null) {
        synchronized(lock) {
            val current = cachedState as? AvailabilityState.Unavailable
            if (current?.reason == UnavailableReason.ANDROID_VERSION_TOO_OLD) {
                return
            }
            cachedState = AvailabilityState.Unavailable(reason, detail)
        }
    }

    internal fun resetForTesting(overrideState: AvailabilityState? = null) {
        synchronized(lock) {
            cachedState = overrideState
        }
    }
}
