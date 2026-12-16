package za.kilowatch.ultimatefilemanager.viewer.engine

/**
 * Tracks consecutive playback failures to prevent unbounded auto-skip cascades
 * across a playlist when a network share or folder is unreachable.
 *
 * Pure Kotlin (no android.util.Log) so plain-JUnit tests exercise it directly.
 */
class ConsecutiveFailureTracker(
    val maxConsecutiveFailures: Int = DEFAULT_MAX_CONSECUTIVE_FAILURES
) {
    init {
        require(maxConsecutiveFailures > 0) {
            "maxConsecutiveFailures must be > 0, was $maxConsecutiveFailures"
        }
    }

    var consecutiveFailures: Int = 0
        private set

    /**
     * Records a track failure and returns `true` if auto-skip is still permitted
     * (`consecutiveFailures < maxConsecutiveFailures`), or `false` once the circuit
     * breaker threshold is reached (`consecutiveFailures >= maxConsecutiveFailures`).
     */
    fun recordFailure(): Boolean {
        consecutiveFailures++
        return consecutiveFailures < maxConsecutiveFailures
    }

    /**
     * Resets the failure counter after a track achieves active playback.
     */
    fun recordSuccess() {
        consecutiveFailures = 0
    }

    /**
     * Explicitly resets the failure counter (e.g., when user taps Retry or closes the dialog).
     */
    fun reset() {
        consecutiveFailures = 0
    }

    companion object {
        const val DEFAULT_MAX_CONSECUTIVE_FAILURES = 3
    }
}
