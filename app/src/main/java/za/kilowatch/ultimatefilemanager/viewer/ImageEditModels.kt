package za.kilowatch.ultimatefilemanager.viewer

/**
 * Pure-Kotlin normalized image-space models and rotation math for non-destructive
 * image editing layers (Draw strokes, Crop bounds, Text snapshots, Rotations).
 * Kept free of Android framework dependencies so plain-JUnit tests can exercise it directly.
 */
data class NormalizedPoint(
    val x: Float,
    val y: Float
)

data class NormalizedStroke(
    val points: List<NormalizedPoint>,
    val color: Int,
    val strokeWidthFraction: Float
)

data class NormalizedRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float
) {
    fun normalized(): NormalizedRect = NormalizedRect(
        left = minOf(left, right).coerceIn(0f, 1f),
        top = minOf(top, bottom).coerceIn(0f, 1f),
        right = maxOf(left, right).coerceIn(0f, 1f),
        bottom = maxOf(top, bottom).coerceIn(0f, 1f)
    )

    fun width(): Float = (right - left).coerceAtLeast(0f)
    fun height(): Float = (bottom - top).coerceAtLeast(0f)
}

sealed class CommittedEditOp {
    data class DrawSessionOp(val countAdded: Int) : CommittedEditOp()
    data class CropOp(val previousCrop: NormalizedRect?, val newCrop: NormalizedRect) : CommittedEditOp()
    data class TextSessionOp(
        val previousSnapshot: List<TextAnnotation>,
        val newSnapshot: List<TextAnnotation>
    ) : CommittedEditOp()
    data class RotateOp(val deltaDegrees: Float) : CommittedEditOp()
}

object ImageEditMath {

    /**
     * Rotates a normalized point `(x, y)` in `[0f..1f]` around `(0.5f, 0.5f)` by [deltaDegrees]
     * (supporting arbitrary multiples of 90 degrees cleanly).
     */
    fun rotateNormPoint(x: Float, y: Float, deltaDegrees: Float): NormalizedPoint {
        val norm = ((deltaDegrees % 360f) + 360f) % 360f
        return when {
            norm == 90f -> NormalizedPoint(1f - y, x)
            norm == 180f -> NormalizedPoint(1f - x, 1f - y)
            norm == 270f -> NormalizedPoint(y, 1f - x)
            norm == 0f -> NormalizedPoint(x, y)
            else -> {
                val rad = Math.toRadians(norm.toDouble())
                val cos = kotlin.math.cos(rad).toFloat()
                val sin = kotlin.math.sin(rad).toFloat()
                val dx = x - 0.5f
                val dy = y - 0.5f
                NormalizedPoint(
                    x = (0.5f + dx * cos - dy * sin).coerceIn(0f, 1f),
                    y = (0.5f + dx * sin + dy * cos).coerceIn(0f, 1f)
                )
            }
        }
    }

    /**
     * Rotates a [NormalizedRect] around `(0.5f, 0.5f)` by [deltaDegrees].
     */
    fun rotateNormRect(rect: NormalizedRect, deltaDegrees: Float): NormalizedRect {
        val p1 = rotateNormPoint(rect.left, rect.top, deltaDegrees)
        val p2 = rotateNormPoint(rect.right, rect.bottom, deltaDegrees)
        return NormalizedRect(
            left = minOf(p1.x, p2.x).coerceIn(0f, 1f),
            top = minOf(p1.y, p2.y).coerceIn(0f, 1f),
            right = maxOf(p1.x, p2.x).coerceIn(0f, 1f),
            bottom = maxOf(p1.y, p2.y).coerceIn(0f, 1f)
        )
    }
}
