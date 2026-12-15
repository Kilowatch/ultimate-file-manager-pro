package za.kilowatch.ultimatefilemanager.storage

/**
 * Pure-Kotlin policy for Twin Window split ratio bounds and drag calculations.
 * Kept free of Android framework/Log dependencies so it can run under plain JUnit 4.
 */
object TwinWindowSplitPolicy {

    const val DEFAULT_RATIO = 0.5f
    const val MIN_RATIO = 0.10f
    const val MAX_RATIO = 0.90f
    private const val MAX_MIN_BOUND = 0.45f

    /**
     * Computes usable `[minRatio, maxRatio]` bounds so neither pane collapses below
     * `max(10%, minPaneSizePx)` when container dimensions are known.
     */
    fun computeBounds(containerSizePx: Int, minPaneSizePx: Int): Pair<Float, Float> {
        if (containerSizePx <= 0 || minPaneSizePx <= 0) {
            return MIN_RATIO to MAX_RATIO
        }
        val minByPx = minPaneSizePx.toFloat() / containerSizePx.toFloat()
        val effectiveMin = minByPx.coerceIn(MIN_RATIO, MAX_MIN_BOUND)
        val effectiveMax = 1f - effectiveMin
        return effectiveMin to effectiveMax
    }

    /**
     * Clamps [ratio] into `[minRatio, maxRatio]`, falling back to [DEFAULT_RATIO] if non-finite.
     */
    fun clampRatio(
        ratio: Float,
        minRatio: Float = MIN_RATIO,
        maxRatio: Float = MAX_RATIO
    ): Float {
        if (!ratio.isFinite()) return DEFAULT_RATIO
        val safeMin = if (minRatio.isFinite()) minRatio else MIN_RATIO
        val safeMax = if (maxRatio.isFinite()) maxRatio else MAX_RATIO
        val low = safeMin.coerceAtMost(safeMax)
        val high = safeMax.coerceAtLeast(safeMin)
        return ratio.coerceIn(low, high)
    }

    /**
     * Applies a drag delta in pixels to [startRatio] over [containerSizePx] and clamps the result.
     */
    fun applyDragDelta(
        startRatio: Float,
        deltaPx: Float,
        containerSizePx: Int,
        minRatio: Float = MIN_RATIO,
        maxRatio: Float = MAX_RATIO
    ): Float {
        if (containerSizePx <= 0 || !deltaPx.isFinite()) {
            return clampRatio(startRatio, minRatio, maxRatio)
        }
        val deltaRatio = deltaPx / containerSizePx.toFloat()
        return clampRatio(startRatio + deltaRatio, minRatio, maxRatio)
    }
}
