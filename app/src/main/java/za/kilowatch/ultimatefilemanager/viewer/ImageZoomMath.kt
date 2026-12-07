package za.kilowatch.ultimatefilemanager.viewer

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Pure-Kotlin geometry and clamping math for image viewing (Bug 1 & Feature 1).
 *
 * Intentionally free of Android framework / `android.util.Log` dependencies so it can be
 * exercised directly by plain JUnit 4 unit tests.
 */
object ImageZoomMath {

    const val MAX_ZOOM_MULTIPLIER = 6f
    const val DOUBLE_TAP_MULTIPLIER = 2.5f
    const val DEFAULT_ZOOM_EPSILON = 1.01f
    const val EDGE_EPSILON_PX = 2f

    data class ZoomTransform(
        val scale: Float,
        val fitScale: Float,
        val translateX: Float,
        val translateY: Float,
        val rotationDegrees: Float = 0f
    ) {
        val isAtDefaultZoom: Boolean
            get() = scale <= fitScale * DEFAULT_ZOOM_EPSILON
    }

    data class BoundsRect(
        val left: Float,
        val top: Float,
        val right: Float,
        val bottom: Float
    ) {
        val width: Float get() = right - left
        val height: Float get() = bottom - top
    }

    /**
     * Returns effective (width, height) of the image after applying [rotationDegrees].
     */
    fun effectiveDimensions(
        imageWidth: Float,
        imageHeight: Float,
        rotationDegrees: Float
    ): Pair<Float, Float> {
        val normalized = ((rotationDegrees % 360f) + 360f) % 360f
        val isSwapped = (normalized / 90f).roundToInt() % 2 != 0
        return if (isSwapped) imageHeight to imageWidth else imageWidth to imageHeight
    }

    /**
     * Computes the default fit-to-view [ZoomTransform] (centered, zero drift).
     */
    fun computeFitTransform(
        viewWidth: Float,
        viewHeight: Float,
        imageWidth: Float,
        imageHeight: Float,
        rotationDegrees: Float = 0f
    ): ZoomTransform {
        if (viewWidth <= 0f || viewHeight <= 0f || imageWidth <= 0f || imageHeight <= 0f) {
            return ZoomTransform(1f, 1f, 0f, 0f, rotationDegrees)
        }
        val (w, h) = effectiveDimensions(imageWidth, imageHeight, rotationDegrees)
        val fitScale = minOf(viewWidth / w, viewHeight / h)
        val tx = (viewWidth - w * fitScale) / 2f
        val ty = (viewHeight - h * fitScale) / 2f
        return ZoomTransform(
            scale = fitScale,
            fitScale = fitScale,
            translateX = tx,
            translateY = ty,
            rotationDegrees = rotationDegrees
        )
    }

    /**
     * Clamps [scale] strictly to `[fitScale, fitScale * MAX_ZOOM_MULTIPLIER]`.
     */
    fun clampScale(scale: Float, fitScale: Float): Float {
        if (fitScale <= 0f) return 1f
        return scale.coerceIn(fitScale, fitScale * MAX_ZOOM_MULTIPLIER)
    }

    /**
     * Clamps `(translateX, translateY)` so the image can never drift outside the viewport:
     * - When scaled content fits within the viewport on an axis, it is strictly centered.
     * - When scaled content exceeds the viewport on an axis, translation is clamped to
     *   `[viewSize - scaledContent, 0f]`.
     */
    fun clampTranslation(
        translateX: Float,
        translateY: Float,
        scale: Float,
        viewWidth: Float,
        viewHeight: Float,
        imageWidth: Float,
        imageHeight: Float,
        rotationDegrees: Float = 0f
    ): Pair<Float, Float> {
        if (viewWidth <= 0f || viewHeight <= 0f || imageWidth <= 0f || imageHeight <= 0f) {
            return 0f to 0f
        }
        val (w, h) = effectiveDimensions(imageWidth, imageHeight, rotationDegrees)
        val scaledW = w * scale
        val scaledH = h * scale

        val clampedX = if (scaledW <= viewWidth + 0.5f) {
            (viewWidth - scaledW) / 2f
        } else {
            translateX.coerceIn(viewWidth - scaledW, 0f)
        }

        val clampedY = if (scaledH <= viewHeight + 0.5f) {
            (viewHeight - scaledH) / 2f
        } else {
            translateY.coerceIn(viewHeight - scaledH, 0f)
        }

        return clampedX to clampedY
    }

    /**
     * Applies a pinch-scale factor around `(focusX, focusY)` and clamps both scale and translation.
     */
    fun applyScale(
        current: ZoomTransform,
        scaleDelta: Float,
        focusX: Float,
        focusY: Float,
        viewWidth: Float,
        viewHeight: Float,
        imageWidth: Float,
        imageHeight: Float
    ): ZoomTransform {
        val newScale = clampScale(current.scale * scaleDelta, current.fitScale)
        val ratio = if (current.scale > 0f) newScale / current.scale else 1f
        val rawTx = focusX - (focusX - current.translateX) * ratio
        val rawTy = focusY - (focusY - current.translateY) * ratio
        val (tx, ty) = clampTranslation(
            rawTx, rawTy, newScale, viewWidth, viewHeight, imageWidth, imageHeight, current.rotationDegrees
        )
        return current.copy(scale = newScale, translateX = tx, translateY = ty)
    }

    /**
     * Applies a pan delta `(dx, dy)` ONLY when zoomed in beyond default fit; locked at default zoom.
     */
    fun applyPan(
        current: ZoomTransform,
        dx: Float,
        dy: Float,
        viewWidth: Float,
        viewHeight: Float,
        imageWidth: Float,
        imageHeight: Float
    ): ZoomTransform {
        if (current.isAtDefaultZoom) {
            return computeFitTransform(viewWidth, viewHeight, imageWidth, imageHeight, current.rotationDegrees)
        }
        val (tx, ty) = clampTranslation(
            current.translateX + dx,
            current.translateY + dy,
            current.scale,
            viewWidth,
            viewHeight,
            imageWidth,
            imageHeight,
            current.rotationDegrees
        )
        return current.copy(translateX = tx, translateY = ty)
    }

    /**
     * Returns `true` if a horizontal drag of [dx] can still pan the zoomed image, or `false` if
     * the image is at default zoom or already pinned to the horizontal edge in that direction
     * (signaling `ViewPager2` should intercept and page).
     */
    fun canConsumeHorizontalPan(
        current: ZoomTransform,
        dx: Float,
        viewWidth: Float,
        imageWidth: Float,
        imageHeight: Float
    ): Boolean {
        if (current.isAtDefaultZoom) return false
        val (w, _) = effectiveDimensions(imageWidth, imageHeight, current.rotationDegrees)
        val scaledW = w * current.scale
        if (scaledW <= viewWidth + EDGE_EPSILON_PX) return false

        val minTx = viewWidth - scaledW
        val maxTx = 0f

        if (abs(dx) < 0.01f) return true
        return if (dx > 0f) {
            // Dragging right (revealing left side): only consume if not already at left edge
            current.translateX < maxTx - EDGE_EPSILON_PX
        } else {
            // Dragging left (revealing right side): only consume if not already at right edge
            current.translateX > minTx + EDGE_EPSILON_PX
        }
    }

    /**
     * Computes the target [ZoomTransform] for a double-tap at `(tapX, tapY)`:
     * - If currently zoomed in → returns fit transform (preserving [ZoomTransform.rotationDegrees]).
     * - If currently at default fit → zooms to `fitScale * DOUBLE_TAP_MULTIPLIER` centered on `(tapX, tapY)`, clamped.
     */
    fun computeDoubleTapTarget(
        current: ZoomTransform,
        tapX: Float,
        tapY: Float,
        viewWidth: Float,
        viewHeight: Float,
        imageWidth: Float,
        imageHeight: Float
    ): ZoomTransform {
        if (!current.isAtDefaultZoom) {
            return computeFitTransform(viewWidth, viewHeight, imageWidth, imageHeight, current.rotationDegrees)
        }
        val targetScale = clampScale(current.fitScale * DOUBLE_TAP_MULTIPLIER, current.fitScale)
        val ratio = if (current.scale > 0f) targetScale / current.scale else targetScale
        val rawTx = tapX - (tapX - current.translateX) * ratio
        val rawTy = tapY - (tapY - current.translateY) * ratio
        val (tx, ty) = clampTranslation(
            rawTx, rawTy, targetScale, viewWidth, viewHeight, imageWidth, imageHeight, current.rotationDegrees
        )
        return current.copy(scale = targetScale, translateX = tx, translateY = ty)
    }

    /**
     * Computes the displayed image rectangle in view coordinates for overlay alignment (e.g. Text/Draw/Crop).
     */
    fun computeDisplayBounds(
        current: ZoomTransform,
        imageWidth: Float,
        imageHeight: Float
    ): BoundsRect {
        val (w, h) = effectiveDimensions(imageWidth, imageHeight, current.rotationDegrees)
        val scaledW = w * current.scale
        val scaledH = h * current.scale
        return BoundsRect(
            left = current.translateX,
            top = current.translateY,
            right = current.translateX + scaledW,
            bottom = current.translateY + scaledH
        )
    }
}
