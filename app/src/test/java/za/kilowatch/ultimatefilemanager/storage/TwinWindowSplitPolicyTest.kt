package za.kilowatch.ultimatefilemanager.storage

import org.junit.Assert.assertEquals
import org.junit.Test

class TwinWindowSplitPolicyTest {

    @Test
    fun `computeBounds falls back to default bounds when container or minPane size is invalid`() {
        assertEquals(0.10f to 0.90f, TwinWindowSplitPolicy.computeBounds(0, 100))
        assertEquals(0.10f to 0.90f, TwinWindowSplitPolicy.computeBounds(-500, 100))
        assertEquals(0.10f to 0.90f, TwinWindowSplitPolicy.computeBounds(1000, 0))
        assertEquals(0.10f to 0.90f, TwinWindowSplitPolicy.computeBounds(1000, -50))
    }

    @Test
    fun `computeBounds uses 10 percent floor when minPaneSizePx is smaller than 10 percent`() {
        assertEquals(0.10f to 0.90f, TwinWindowSplitPolicy.computeBounds(1000, 50))
    }

    @Test
    fun `computeBounds respects minimum pane pixel size when larger than 10 percent`() {
        val (minRatio, maxRatio) = TwinWindowSplitPolicy.computeBounds(
            containerSizePx = 1000,
            minPaneSizePx = 200
        )
        assertEquals(0.20f, minRatio, 0.0001f)
        assertEquals(0.80f, maxRatio, 0.0001f)
    }

    @Test
    fun `computeBounds caps minimum bound at 45 percent for very small containers`() {
        val (minRatio, maxRatio) = TwinWindowSplitPolicy.computeBounds(
            containerSizePx = 100,
            minPaneSizePx = 80
        )
        assertEquals(0.45f, minRatio, 0.0001f)
        assertEquals(0.55f, maxRatio, 0.0001f)
    }

    @Test
    fun `clampRatio clamps out of range, swapped, and non-finite values`() {
        assertEquals(0.10f, TwinWindowSplitPolicy.clampRatio(0.10f), 0.0001f)
        assertEquals(0.90f, TwinWindowSplitPolicy.clampRatio(0.90f), 0.0001f)
        assertEquals(0.10f, TwinWindowSplitPolicy.clampRatio(0.0f), 0.0001f)
        assertEquals(0.90f, TwinWindowSplitPolicy.clampRatio(1.2f), 0.0001f)
        assertEquals(0.63f, TwinWindowSplitPolicy.clampRatio(0.63f), 0.0001f)
        assertEquals(0.50f, TwinWindowSplitPolicy.clampRatio(Float.NaN), 0.0001f)
        assertEquals(0.50f, TwinWindowSplitPolicy.clampRatio(Float.POSITIVE_INFINITY), 0.0001f)
        assertEquals(0.50f, TwinWindowSplitPolicy.clampRatio(Float.NEGATIVE_INFINITY), 0.0001f)
        assertEquals(0.30f, TwinWindowSplitPolicy.clampRatio(0.10f, minRatio = 0.70f, maxRatio = 0.30f), 0.0001f)
        assertEquals(0.50f, TwinWindowSplitPolicy.clampRatio(0.50f, minRatio = Float.NaN, maxRatio = Float.POSITIVE_INFINITY), 0.0001f)
    }

    @Test
    fun `applyDragDelta adjusts ratio proportionally and clamps to bounds`() {
        val expanded = TwinWindowSplitPolicy.applyDragDelta(
            startRatio = 0.50f,
            deltaPx = 250f,
            containerSizePx = 1000,
            minRatio = 0.15f,
            maxRatio = 0.85f
        )
        assertEquals(0.75f, expanded, 0.0001f)

        val unchanged = TwinWindowSplitPolicy.applyDragDelta(
            startRatio = 0.50f,
            deltaPx = 0f,
            containerSizePx = 1000,
            minRatio = 0.15f,
            maxRatio = 0.85f
        )
        assertEquals(0.50f, unchanged, 0.0001f)

        val clampedMax = TwinWindowSplitPolicy.applyDragDelta(
            startRatio = 0.50f,
            deltaPx = 600f,
            containerSizePx = 1000,
            minRatio = 0.15f,
            maxRatio = 0.85f
        )
        assertEquals(0.85f, clampedMax, 0.0001f)

        val clampedMin = TwinWindowSplitPolicy.applyDragDelta(
            startRatio = 0.50f,
            deltaPx = -600f,
            containerSizePx = 1000,
            minRatio = 0.15f,
            maxRatio = 0.85f
        )
        assertEquals(0.15f, clampedMin, 0.0001f)

        assertEquals(0.50f, TwinWindowSplitPolicy.applyDragDelta(0.50f, 100f, 0), 0.0001f)
        assertEquals(0.50f, TwinWindowSplitPolicy.applyDragDelta(0.50f, Float.NaN, 1000), 0.0001f)
        assertEquals(0.50f, TwinWindowSplitPolicy.applyDragDelta(Float.NaN, 100f, 1000), 0.0001f)
    }
}
