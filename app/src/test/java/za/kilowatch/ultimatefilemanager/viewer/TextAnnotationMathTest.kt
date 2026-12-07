package za.kilowatch.ultimatefilemanager.viewer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TextAnnotationMathTest {

    @Test
    fun normalizedMappingRoundTripsAcrossDifferentResolutions() {
        val (nx, ny) = TextAnnotationMath.targetToNorm(300f, 500f, 100f, 100f, 400f, 800f)
        assertEquals(0.5f, nx, 0.001f)
        assertEquals(0.5f, ny, 0.001f)

        // Baking onto a 4000x8000 full-res bitmap lands at the exact proportional center
        val (bx, by) = TextAnnotationMath.normToTarget(nx, ny, 0f, 0f, 4000f, 8000f)
        assertEquals(2000f, bx, 0.1f)
        assertEquals(4000f, by, 0.1f)
    }

    @Test
    fun rotatedHitTestRespectsRotationAngle() {
        // Horizontal box (halfW=100, halfH=20) rotated 90 deg becomes vertical (halfW=20, halfH=100)
        assertTrue(TextAnnotationMath.hitTestRotatedBox(500f, 580f, 500f, 500f, 100f, 20f, 90f))
        assertFalse(TextAnnotationMath.hitTestRotatedBox(580f, 500f, 500f, 500f, 100f, 20f, 90f))
    }

    @Test
    fun emptyOrBlankTextIsRejectedAndScaleIsClamped() {
        assertFalse(TextAnnotationMath.isValidText(null))
        assertFalse(TextAnnotationMath.isValidText(""))
        assertFalse(TextAnnotationMath.isValidText("   \n  "))
        assertTrue(TextAnnotationMath.isValidText("Hello"))

        assertEquals(TextAnnotationMath.MIN_FONT_FRACTION, TextAnnotationMath.clampFontSizeFraction(0.001f), 0.0001f)
        assertEquals(TextAnnotationMath.MAX_FONT_FRACTION, TextAnnotationMath.clampFontSizeFraction(5f), 0.0001f)
    }
}
