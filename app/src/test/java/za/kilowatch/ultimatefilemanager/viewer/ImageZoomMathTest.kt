package za.kilowatch.ultimatefilemanager.viewer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ImageZoomMathTest {

    @Test
    fun panAtDefaultZoomIsStrictlyLocked() {
        val fit = ImageZoomMath.computeFitTransform(1000f, 2000f, 4000f, 3000f)
        assertTrue(fit.isAtDefaultZoom)

        val afterPan = ImageZoomMath.applyPan(fit, 150f, -200f, 1000f, 2000f, 4000f, 3000f)
        assertEquals(fit.translateX, afterPan.translateX, 0.01f)
        assertEquals(fit.translateY, afterPan.translateY, 0.01f)
        assertFalse(ImageZoomMath.canConsumeHorizontalPan(fit, 50f, 1000f, 4000f, 3000f))
        assertFalse(ImageZoomMath.canConsumeHorizontalPan(fit, -50f, 1000f, 4000f, 3000f))
    }

    @Test
    fun zoomedPanClampsToEdgesAndHandsOffToPagerAtEdges() {
        val fit = ImageZoomMath.computeFitTransform(1000f, 1000f, 2000f, 2000f)
        val zoomed = ImageZoomMath.applyScale(fit, 2f, 500f, 500f, 1000f, 1000f, 2000f, 2000f)
        assertFalse(zoomed.isAtDefaultZoom)

        // Pan all the way to left edge (tx = 0)
        val atLeftEdge = ImageZoomMath.applyPan(zoomed, 5000f, 0f, 1000f, 1000f, 2000f, 2000f)
        assertEquals(0f, atLeftEdge.translateX, 0.01f)
        // Further drag right (dx > 0) must hand off to ViewPager2
        assertFalse(ImageZoomMath.canConsumeHorizontalPan(atLeftEdge, 25f, 1000f, 2000f, 2000f))
        // Dragging left (dx < 0) is still consumed
        assertTrue(ImageZoomMath.canConsumeHorizontalPan(atLeftEdge, -25f, 1000f, 2000f, 2000f))

        // Pan all the way to right edge (tx = viewW - scaledW = -1000)
        val atRightEdge = ImageZoomMath.applyPan(zoomed, -5000f, 0f, 1000f, 1000f, 2000f, 2000f)
        assertEquals(-1000f, atRightEdge.translateX, 0.01f)
        // Further drag left (dx < 0) must hand off to ViewPager2
        assertFalse(ImageZoomMath.canConsumeHorizontalPan(atRightEdge, -25f, 1000f, 2000f, 2000f))
    }

    @Test
    fun scaleNeverDropsBelowFitOrExceedsMax() {
        val fit = ImageZoomMath.computeFitTransform(1000f, 1000f, 2000f, 1000f)
        val shrunk = ImageZoomMath.applyScale(fit, 0.1f, 500f, 500f, 1000f, 1000f, 2000f, 1000f)
        assertEquals(fit.fitScale, shrunk.scale, 0.001f)
        assertEquals(fit.translateX, shrunk.translateX, 0.01f)
        assertEquals(fit.translateY, shrunk.translateY, 0.01f)

        val maxed = ImageZoomMath.applyScale(fit, 100f, 500f, 500f, 1000f, 1000f, 2000f, 1000f)
        assertEquals(fit.fitScale * ImageZoomMath.MAX_ZOOM_MULTIPLIER, maxed.scale, 0.001f)
    }

    @Test
    fun doubleTapZoomsCenteredOnTapAndResetsPreservingRotation() {
        val fitRotated = ImageZoomMath.computeFitTransform(1000f, 2000f, 4000f, 3000f, rotationDegrees = 90f)
        val zoomed = ImageZoomMath.computeDoubleTapTarget(fitRotated, 750f, 1000f, 1000f, 2000f, 4000f, 3000f)
        assertFalse(zoomed.isAtDefaultZoom)
        assertEquals(90f, zoomed.rotationDegrees, 0.01f)
        assertEquals(fitRotated.fitScale * ImageZoomMath.DOUBLE_TAP_MULTIPLIER, zoomed.scale, 0.001f)

        val reset = ImageZoomMath.computeDoubleTapTarget(zoomed, 500f, 1000f, 1000f, 2000f, 4000f, 3000f)
        assertTrue(reset.isAtDefaultZoom)
        assertEquals(90f, reset.rotationDegrees, 0.01f)
        assertEquals(fitRotated.translateX, reset.translateX, 0.01f)
        assertEquals(fitRotated.translateY, reset.translateY, 0.01f)
    }
}
