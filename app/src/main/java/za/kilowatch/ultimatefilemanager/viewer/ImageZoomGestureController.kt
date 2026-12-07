package za.kilowatch.ultimatefilemanager.viewer

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.graphics.Matrix
import android.graphics.RectF
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.widget.ImageView
import androidx.interpolator.view.animation.FastOutSlowInInterpolator
import kotlin.math.abs

/**
 * Unified touch, pinch-zoom, smooth double-tap zoom, and TV D-pad pan/zoom/rotate controller
 * shared by [ImageViewerActivity] (UFM Viewer) and [SlideShowActivity] (UFM Slideshow).
 *
 * Key guarantees:
 * - At default zoom, single-finger drags NEVER pan or drift the image; `ViewPager2` receives
 *   horizontal swipes cleanly.
 * - When zoomed in, panning is strictly clamped to the image bounds, and swiping further past
 *   a horizontal edge releases parent interception so `ViewPager2` hands off to the next/prev page.
 * - Double-tapping smoothly animates (`220ms`) to zoomed-in around the tap point or back to fit
 *   while preserving [rotationDegrees].
 */
class ImageZoomGestureController(
    private val imageView: ImageView,
    private val isEditModeActive: () -> Boolean = { false },
    private val onSingleTap: (() -> Unit)? = null,
    private val onLongPress: (() -> Unit)? = null,
    private val onDisplayRectChanged: ((RectF) -> Unit)? = null,
    private val onZoomStateChanged: ((isZoomed: Boolean) -> Unit)? = null
) : View.OnTouchListener {

    private val matrix = Matrix()
    private val displayRect = RectF()
    private var transform = ImageZoomMath.ZoomTransform(1f, 1f, 0f, 0f, 0f)

    private var imageWidth = 0f
    private var imageHeight = 0f

    private var lastTouchX = 0f
    private var lastTouchY = 0f
    private var activePointerId = MotionEvent.INVALID_POINTER_ID
    private var zoomAnimator: ValueAnimator? = null

    val rotationDegrees: Float get() = transform.rotationDegrees
    val isZoomedIn: Boolean get() = !transform.isAtDefaultZoom
    val currentDisplayRect: RectF get() = RectF(displayRect)

    private val scaleDetector = ScaleGestureDetector(
        imageView.context,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScaleBegin(detector: ScaleGestureDetector): Boolean {
                if (isEditModeActive()) return false
                cancelAnimation()
                imageView.parent?.requestDisallowInterceptTouchEvent(true)
                return true
            }

            override fun onScale(detector: ScaleGestureDetector): Boolean {
                if (isEditModeActive() || imageWidth <= 0f || imageHeight <= 0f) return false
                transform = ImageZoomMath.applyScale(
                    current = transform,
                    scaleDelta = detector.scaleFactor,
                    focusX = detector.focusX,
                    focusY = detector.focusY,
                    viewWidth = imageView.width.toFloat(),
                    viewHeight = imageView.height.toFloat(),
                    imageWidth = imageWidth,
                    imageHeight = imageHeight
                )
                applyMatrix()
                onZoomStateChanged?.invoke(!transform.isAtDefaultZoom)
                return true
            }
        }
    )

    private val gestureDetector = GestureDetector(
        imageView.context,
        object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean = true

            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                if (isEditModeActive()) return false
                onSingleTap?.invoke()
                return true
            }

            override fun onLongPress(e: MotionEvent) {
                if (isEditModeActive()) return
                onLongPress?.invoke()
            }

            override fun onDoubleTap(e: MotionEvent): Boolean {
                if (isEditModeActive() || imageWidth <= 0f || imageHeight <= 0f) return false
                val target = ImageZoomMath.computeDoubleTapTarget(
                    current = transform,
                    tapX = e.x,
                    tapY = e.y,
                    viewWidth = imageView.width.toFloat(),
                    viewHeight = imageView.height.toFloat(),
                    imageWidth = imageWidth,
                    imageHeight = imageHeight
                )
                animateTo(target)
                return true
            }
        }
    )

    fun setImageDimensions(width: Int, height: Int) {
        if (width <= 0 || height <= 0) return
        imageWidth = width.toFloat()
        imageHeight = height.toFloat()
        fitImageToView()
    }

    fun fitImageToView() {
        cancelAnimation()
        if (imageWidth <= 0f || imageHeight <= 0f) return
        val vw = imageView.width.toFloat()
        val vh = imageView.height.toFloat()
        if (vw <= 0f || vh <= 0f) return

        transform = ImageZoomMath.computeFitTransform(
            viewWidth = vw,
            viewHeight = vh,
            imageWidth = imageWidth,
            imageHeight = imageHeight,
            rotationDegrees = transform.rotationDegrees
        )
        applyMatrix()
        onZoomStateChanged?.invoke(false)
    }

    fun reset() {
        cancelAnimation()
        transform = transform.copy(rotationDegrees = 0f)
        fitImageToView()
    }

    fun rotateBy(deltaDegrees: Float) {
        cancelAnimation()
        val nextRot = ((transform.rotationDegrees + deltaDegrees) % 360f + 360f) % 360f
        transform = transform.copy(rotationDegrees = nextRot)
        fitImageToView()
    }

    /**
     * TV / programmatic pan by `(dx, dy)` — clamped strictly to image edges.
     */
    fun panBy(dx: Float, dy: Float) {
        if (isEditModeActive() || imageWidth <= 0f || imageHeight <= 0f) return
        cancelAnimation()
        transform = ImageZoomMath.applyPan(
            current = transform,
            dx = dx,
            dy = dy,
            viewWidth = imageView.width.toFloat(),
            viewHeight = imageView.height.toFloat(),
            imageWidth = imageWidth,
            imageHeight = imageHeight
        )
        applyMatrix()
    }

    /**
     * TV / programmatic zoom around viewport center — clamped to `[fitScale, fitScale * MAX_ZOOM]`.
     */
    fun zoomBy(factor: Float) {
        if (isEditModeActive() || imageWidth <= 0f || imageHeight <= 0f) return
        cancelAnimation()
        val vw = imageView.width.toFloat()
        val vh = imageView.height.toFloat()
        if (vw <= 0f || vh <= 0f) return
        transform = ImageZoomMath.applyScale(
            current = transform,
            scaleDelta = factor,
            focusX = vw / 2f,
            focusY = vh / 2f,
            viewWidth = vw,
            viewHeight = vh,
            imageWidth = imageWidth,
            imageHeight = imageHeight
        )
        applyMatrix()
        onZoomStateChanged?.invoke(!transform.isAtDefaultZoom)
    }

    fun cancelAnimation() {
        zoomAnimator?.cancel()
        zoomAnimator = null
    }

    private fun animateTo(target: ImageZoomMath.ZoomTransform) {
        cancelAnimation()
        val start = transform
        var cancelled = false
        zoomAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 220L
            interpolator = FastOutSlowInInterpolator()
            addUpdateListener { anim ->
                val f = anim.animatedValue as Float
                transform = start.copy(
                    scale = start.scale + (target.scale - start.scale) * f,
                    translateX = start.translateX + (target.translateX - start.translateX) * f,
                    translateY = start.translateY + (target.translateY - start.translateY) * f
                )
                applyMatrix()
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationCancel(animation: android.animation.Animator) {
                    cancelled = true
                }

                override fun onAnimationEnd(animation: android.animation.Animator) {
                    if (zoomAnimator === animation) zoomAnimator = null
                    if (!cancelled) {
                        transform = target
                        applyMatrix()
                        onZoomStateChanged?.invoke(!transform.isAtDefaultZoom)
                    }
                }
            })
            start()
        }
    }

    private fun applyMatrix() {
        if (imageWidth <= 0f || imageHeight <= 0f) return
        matrix.reset()
        matrix.postRotate(transform.rotationDegrees, imageWidth / 2f, imageHeight / 2f)

        val rect = RectF(0f, 0f, imageWidth, imageHeight)
        matrix.mapRect(rect)
        matrix.postTranslate(-rect.left, -rect.top)
        matrix.postScale(transform.scale, transform.scale)
        matrix.postTranslate(transform.translateX, transform.translateY)

        imageView.imageMatrix = matrix

        val bounds = ImageZoomMath.computeDisplayBounds(transform, imageWidth, imageHeight)
        displayRect.set(bounds.left, bounds.top, bounds.right, bounds.bottom)
        onDisplayRectChanged?.invoke(RectF(displayRect))
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouch(v: View, event: MotionEvent): Boolean {
        if (isEditModeActive()) return false

        // Cancel any in-progress zoom animation BEFORE GestureDetector runs so a
        // double-tap's newly started animation is not immediately cancelled on ACTION_DOWN.
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            cancelAnimation()
        }

        scaleDetector.onTouchEvent(event)
        gestureDetector.onTouchEvent(event)

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                activePointerId = event.getPointerId(0)
                lastTouchX = event.x
                lastTouchY = event.y
                // Only block parent ViewPager2 interception if already zoomed in
                v.parent?.requestDisallowInterceptTouchEvent(!transform.isAtDefaultZoom)
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                // Multi-touch pinch starting: block ViewPager2 from stealing the gesture
                v.parent?.requestDisallowInterceptTouchEvent(true)
            }
            MotionEvent.ACTION_MOVE -> {
                val pointerIndex = event.findPointerIndex(activePointerId)
                if (pointerIndex < 0) return true
                val x = event.getX(pointerIndex)
                val y = event.getY(pointerIndex)

                if (scaleDetector.isInProgress) {
                    lastTouchX = x
                    lastTouchY = y
                    v.parent?.requestDisallowInterceptTouchEvent(true)
                } else if (transform.isAtDefaultZoom) {
                    // Locked at default zoom: NEVER pan/drift, let ViewPager2 handle horizontal swipe
                    lastTouchX = x
                    lastTouchY = y
                    v.parent?.requestDisallowInterceptTouchEvent(false)
                } else {
                    val dx = x - lastTouchX
                    val dy = y - lastTouchY
                    lastTouchX = x
                    lastTouchY = y

                    val isPredominantlyHorizontal = abs(dx) > abs(dy)
                    val canConsumeH = ImageZoomMath.canConsumeHorizontalPan(
                        current = transform,
                        dx = dx,
                        viewWidth = imageView.width.toFloat(),
                        imageWidth = imageWidth,
                        imageHeight = imageHeight
                    )

                    if (isPredominantlyHorizontal && !canConsumeH) {
                        // Zoomed in and already at horizontal edge: hand off to ViewPager2 paging
                        v.parent?.requestDisallowInterceptTouchEvent(false)
                    } else {
                        v.parent?.requestDisallowInterceptTouchEvent(true)
                        transform = ImageZoomMath.applyPan(
                            current = transform,
                            dx = dx,
                            dy = dy,
                            viewWidth = imageView.width.toFloat(),
                            viewHeight = imageView.height.toFloat(),
                            imageWidth = imageWidth,
                            imageHeight = imageHeight
                        )
                        applyMatrix()
                    }
                }
            }
            MotionEvent.ACTION_POINTER_UP -> {
                val pointerIndex = event.actionIndex
                val pointerId = event.getPointerId(pointerIndex)
                if (pointerId == activePointerId) {
                    val newIndex = if (pointerIndex == 0) 1 else 0
                    if (newIndex < event.pointerCount) {
                        activePointerId = event.getPointerId(newIndex)
                        lastTouchX = event.getX(newIndex)
                        lastTouchY = event.getY(newIndex)
                    }
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                activePointerId = MotionEvent.INVALID_POINTER_ID
                v.parent?.requestDisallowInterceptTouchEvent(false)
            }
        }
        return true
    }
}
