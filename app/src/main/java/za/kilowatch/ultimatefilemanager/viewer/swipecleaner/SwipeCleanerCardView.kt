package za.kilowatch.ultimatefilemanager.viewer.swipecleaner

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.drawable.GradientDrawable
import android.util.AttributeSet
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.animation.AccelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import za.kilowatch.ultimatefilemanager.R
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Interactive swipe-card container for Mobile Swipe Cleaner Mode (Issue #101).
 *
 * Gesture contract:
 * - Pinch-to-zoom & double-tap zoom remain active on photos!
 *   - While zoomed in ([currentScale] > 1.02f), single-finger drag pans the image safely
 *     without triggering Swipe Cleaner actions.
 *   - At default zoom ([currentScale] <= 1.02f):
 *     - Swipe Right -> Keep
 *     - Swipe Left  -> Mark for Deletion
 *     - Swipe Down  -> Skip to Next
 *     - Swipe Up    -> Go Back to Previous
 *     - Single Tap  -> Toggle auto-hiding controls
 */
class SwipeCleanerCardView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : FrameLayout(context, attrs, defStyleAttr) {

    interface GestureListener {
        fun onSwipeRightKeep()
        fun onSwipeLeftDelete()
        fun onSwipeDownSkip()
        fun onSwipeUpPrevious()
        fun onSingleTap()
    }

    var gestureListener: GestureListener? = null
    var zoomEnabled: Boolean = true

    val imageView: ImageView
    private val videoBadge: TextView
    private val stampKeep: LinearLayout
    private val stampDelete: LinearLayout
    private val stampSkip: LinearLayout
    private val stampPrevious: LinearLayout

    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    private val flingVelocityThreshold = 900f * resources.displayMetrics.density
    private var velocityTracker: VelocityTracker? = null

    private var downX = 0f
    private var downY = 0f
    private var lastPanX = 0f
    private var lastPanY = 0f
    private var isDraggingCard = false
    private var isPanningZoomed = false
    private var isAnimatingOut = false
    private var activePointerId = MotionEvent.INVALID_POINTER_ID

    // Zoom state on inner imageView (MATRIX when zoomed, FIT_CENTER at 1x)
    private var currentScale = 1f
    private var panX = 0f
    private var panY = 0f
    private val minScale = 1f
    private val maxScale = 5f
    private val doubleTapScale = 2.5f
    private val zoomMatrix = Matrix()
    private val baseMatrix = Matrix()
    private val matrixValues = FloatArray(9)
    private var zoomAnimator: ValueAnimator? = null

    private val scaleDetector = ScaleGestureDetector(
        context,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScaleBegin(detector: ScaleGestureDetector): Boolean {
                if (!zoomEnabled || isAnimatingOut) return false
                if (isDraggingCard) {
                    isDraggingCard = false
                    snapBackToCenter(animate = false)
                }
                ensureMatrixMode()
                return true
            }

            override fun onScale(detector: ScaleGestureDetector): Boolean {
                if (!zoomEnabled || isAnimatingOut) return false
                val prevScale = currentScale
                val targetScale = (prevScale * detector.scaleFactor).coerceIn(minScale, maxScale)
                val factor = targetScale / prevScale
                if (factor != 1f) {
                    currentScale = targetScale
                    zoomMatrix.postScale(factor, factor, detector.focusX, detector.focusY)
                    clampAndApplyZoomMatrix()
                }
                return true
            }

            override fun onScaleEnd(detector: ScaleGestureDetector) {
                if (currentScale <= 1.02f) {
                    resetZoom()
                }
            }
        }
    )

    private val tapDetector = GestureDetector(
        context,
        object : GestureDetector.SimpleOnGestureListener() {
            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                if (!isAnimatingOut && !isDraggingCard) {
                    gestureListener?.onSingleTap()
                    return true
                }
                return false
            }

            override fun onDoubleTap(e: MotionEvent): Boolean {
                if (!zoomEnabled || isAnimatingOut) return false
                if (isDraggingCard) {
                    isDraggingCard = false
                    snapBackToCenter(animate = false)
                }
                if (isZoomedIn()) {
                    animateZoomTo(1f, e.x, e.y)
                } else {
                    ensureMatrixMode()
                    animateZoomTo(doubleTapScale, e.x, e.y)
                }
                return true
            }
        }
    )

    init {
        clipChildren = false
        clipToPadding = false

        imageView = ImageView(context).apply {
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
            scaleType = ImageView.ScaleType.FIT_CENTER
            adjustViewBounds = false
        }
        addView(imageView)

        val dp = resources.displayMetrics.density
        videoBadge = TextView(context).apply {
            text = context.getString(R.string.swipe_cleaner_video_badge)
            setTextColor(Color.WHITE)
            textSize = 12f
            setPadding((12 * dp).toInt(), (6 * dp).toInt(), (12 * dp).toInt(), (6 * dp).toInt())
            background = GradientDrawable().apply {
                setColor(0xB3000000.toInt())
                cornerRadius = 14f * dp
                setStroke((1 * dp).toInt(), 0x66FFFFFF)
            }
            setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_play, 0, 0, 0)
            compoundDrawablePadding = (6 * dp).toInt()
            compoundDrawableTintList = android.content.res.ColorStateList.valueOf(Color.WHITE)
            visibility = View.GONE
            layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                gravity = Gravity.CENTER
            }
        }
        addView(videoBadge)

        // Colorblind-safe directional stamp overlays (distinct icon + text + high-contrast badge)
        stampKeep = createStamp(
            label = context.getString(R.string.swipe_cleaner_stamp_keep),
            iconRes = R.drawable.ic_check_circle,
            fillColor = 0xE02E7D32.toInt(),
            gravity = Gravity.TOP or Gravity.START
        )
        stampDelete = createStamp(
            label = context.getString(R.string.swipe_cleaner_stamp_delete),
            iconRes = R.drawable.ic_delete,
            fillColor = 0xE0C62828.toInt(),
            gravity = Gravity.TOP or Gravity.END
        )
        stampSkip = createStamp(
            label = context.getString(R.string.swipe_cleaner_stamp_skip),
            iconRes = R.drawable.ic_arrow_down,
            fillColor = 0xE0EF6C00.toInt(),
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
        )
        stampPrevious = createStamp(
            label = context.getString(R.string.swipe_cleaner_stamp_previous),
            iconRes = R.drawable.ic_undo,
            fillColor = 0xE01565C0.toInt(),
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
        )

        addView(stampKeep)
        addView(stampDelete)
        addView(stampSkip)
        addView(stampPrevious)
    }

    private fun createStamp(
        label: String,
        iconRes: Int,
        fillColor: Int,
        gravity: Int
    ): LinearLayout {
        val dp = resources.displayMetrics.density
        return LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            this.gravity = Gravity.CENTER_VERTICAL
            setPadding((14 * dp).toInt(), (8 * dp).toInt(), (16 * dp).toInt(), (8 * dp).toInt())
            background = GradientDrawable().apply {
                setColor(fillColor)
                cornerRadius = 14f * dp
                setStroke((2 * dp).toInt(), Color.WHITE)
            }
            alpha = 0f
            elevation = 8f * dp
            layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                this.gravity = gravity
                val marginH = (24 * dp).toInt()
                val marginV = (96 * dp).toInt()
                setMargins(marginH, marginV, marginH, marginV)
            }

            addView(ImageView(context).apply {
                layoutParams = LinearLayout.LayoutParams((20 * dp).toInt(), (20 * dp).toInt()).apply {
                    marginEnd = (8 * dp).toInt()
                }
                setImageDrawable(ContextCompat.getDrawable(context, iconRes))
                setColorFilter(Color.WHITE)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            })

            addView(TextView(context).apply {
                text = label
                setTextColor(Color.WHITE)
                textSize = 15f
                typeface = android.graphics.Typeface.DEFAULT_BOLD
                letterSpacing = 0.08f
            })
        }
    }

    fun setVideoIndicatorVisible(visible: Boolean) {
        videoBadge.visibility = if (visible) View.VISIBLE else View.GONE
    }

    fun isZoomedIn(): Boolean = currentScale > 1.02f

    fun resetZoom() {
        zoomAnimator?.cancel()
        currentScale = 1f
        panX = 0f
        panY = 0f
        zoomMatrix.reset()
        baseMatrix.reset()
        imageView.scaleType = ImageView.ScaleType.FIT_CENTER
        imageView.imageMatrix = Matrix()
    }

    fun resetCardInstant() {
        animate().cancel()
        isAnimatingOut = false
        isDraggingCard = false
        isPanningZoomed = false
        translationX = 0f
        translationY = 0f
        rotation = 0f
        alpha = 1f
        clearStamps()
        resetZoom()
    }

    fun bounceBack() {
        snapBackToCenter(animate = true)
    }

    fun animateSwipeRight(onEnd: () -> Unit) {
        if (isAnimatingOut) return
        resetZoom()
        stampKeep.alpha = 1f
        flyOut(targetX = width * 1.35f, targetY = 0f, targetRotation = 16f, onEnd = onEnd)
    }

    fun animateSwipeLeft(onEnd: () -> Unit) {
        if (isAnimatingOut) return
        resetZoom()
        stampDelete.alpha = 1f
        flyOut(targetX = -width * 1.35f, targetY = 0f, targetRotation = -16f, onEnd = onEnd)
    }

    fun animateSwipeDown(onEnd: () -> Unit) {
        if (isAnimatingOut) return
        resetZoom()
        stampSkip.alpha = 1f
        flyOut(targetX = 0f, targetY = height * 1.15f, targetRotation = 0f, onEnd = onEnd)
    }

    fun animateSwipeUpPrevious(onEnd: () -> Unit) {
        if (isAnimatingOut) return
        resetZoom()
        stampPrevious.alpha = 1f
        flyOut(targetX = 0f, targetY = -height * 0.45f, targetRotation = 0f, onEnd = onEnd)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (isAnimatingOut) return true

        scaleDetector.onTouchEvent(event)
        tapDetector.onTouchEvent(event)

        if (scaleDetector.isInProgress) {
            isDraggingCard = false
            isPanningZoomed = false
            recycleVelocityTracker()
            return true
        }

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                activePointerId = event.getPointerId(0)
                downX = event.x
                downY = event.y
                lastPanX = event.x
                lastPanY = event.y
                isDraggingCard = false
                isPanningZoomed = false
                recycleVelocityTracker()
                velocityTracker = VelocityTracker.obtain().apply { addMovement(event) }
                return true
            }

            MotionEvent.ACTION_POINTER_DOWN -> {
                // Multi-touch started -> cancel any card drag in favor of pinch-to-zoom
                if (isDraggingCard) {
                    isDraggingCard = false
                    snapBackToCenter(animate = true)
                }
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                if (event.pointerCount > 1) return true
                val pointerIndex = event.findPointerIndex(activePointerId)
                if (pointerIndex < 0) return true

                val x = event.getX(pointerIndex)
                val y = event.getY(pointerIndex)

                if (isZoomedIn()) {
                    // Pan zoomed photo safely without triggering swipe-cleaner gestures
                    val dx = x - lastPanX
                    val dy = y - lastPanY
                    if (!isPanningZoomed && (abs(x - downX) > touchSlop || abs(y - downY) > touchSlop)) {
                        isPanningZoomed = true
                    }
                    if (isPanningZoomed) {
                        zoomMatrix.postTranslate(dx, dy)
                        clampAndApplyZoomMatrix()
                    }
                    lastPanX = x
                    lastPanY = y
                    return true
                }

                velocityTracker?.addMovement(event)
                val dx = x - downX
                val dy = y - downY

                if (!isDraggingCard && (abs(dx) > touchSlop || abs(dy) > touchSlop)) {
                    isDraggingCard = true
                }

                if (isDraggingCard) {
                    translationX = dx
                    translationY = dy
                    val w = max(width.toFloat(), 1f)
                    rotation = (dx / w) * 14f
                    updateStamps(dx, dy)
                }
                return true
            }

            MotionEvent.ACTION_POINTER_UP -> {
                val pointerIndex = event.actionIndex
                val pointerId = event.getPointerId(pointerIndex)
                if (pointerId == activePointerId) {
                    val newIndex = if (pointerIndex == 0) 1 else 0
                    if (newIndex < event.pointerCount) {
                        activePointerId = event.getPointerId(newIndex)
                        lastPanX = event.getX(newIndex)
                        lastPanY = event.getY(newIndex)
                    }
                }
                return true
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (isDraggingCard && event.actionMasked == MotionEvent.ACTION_UP) {
                    velocityTracker?.computeCurrentVelocity(1000)
                    val vx = velocityTracker?.xVelocity ?: 0f
                    val vy = velocityTracker?.yVelocity ?: 0f
                    handleDragRelease(translationX, translationY, vx, vy)
                } else if (isDraggingCard) {
                    snapBackToCenter(animate = true)
                }
                isDraggingCard = false
                isPanningZoomed = false
                activePointerId = MotionEvent.INVALID_POINTER_ID
                recycleVelocityTracker()
                return true
            }
        }
        return true
    }

    private fun handleDragRelease(dx: Float, dy: Float, vx: Float, vy: Float) {
        val horizontalThreshold = max(width * 0.28f, 120f)
        val verticalThreshold = max(height * 0.18f, 120f)
        val absDx = abs(dx)
        val absDy = abs(dy)

        if (absDx >= absDy) {
            // Horizontal dominant: Right = Keep, Left = Delete
            if (dx > horizontalThreshold || (dx > touchSlop * 2 && vx > flingVelocityThreshold)) {
                animateSwipeRight { gestureListener?.onSwipeRightKeep() }
                return
            }
            if (dx < -horizontalThreshold || (dx < -touchSlop * 2 && vx < -flingVelocityThreshold)) {
                animateSwipeLeft { gestureListener?.onSwipeLeftDelete() }
                return
            }
        } else {
            // Vertical dominant: Down = Skip to Next, Up = Go Back to Previous
            if (dy > verticalThreshold || (dy > touchSlop * 2 && vy > flingVelocityThreshold)) {
                animateSwipeDown { gestureListener?.onSwipeDownSkip() }
                return
            }
            if (dy < -verticalThreshold || (dy < -touchSlop * 2 && vy < -flingVelocityThreshold)) {
                animateSwipeUpPrevious { gestureListener?.onSwipeUpPrevious() }
                return
            }
        }

        snapBackToCenter(animate = true)
    }

    private fun updateStamps(dx: Float, dy: Float) {
        val w = max(width * 0.28f, 1f)
        val h = max(height * 0.18f, 1f)
        val absDx = abs(dx)
        val absDy = abs(dy)

        if (absDx >= absDy) {
            stampKeep.alpha = if (dx > 0) min(1f, dx / w) else 0f
            stampDelete.alpha = if (dx < 0) min(1f, -dx / w) else 0f
            stampSkip.alpha = 0f
            stampPrevious.alpha = 0f
        } else {
            stampKeep.alpha = 0f
            stampDelete.alpha = 0f
            stampSkip.alpha = if (dy > 0) min(1f, dy / h) else 0f
            stampPrevious.alpha = if (dy < 0) min(1f, -dy / h) else 0f
        }
    }

    private fun clearStamps() {
        stampKeep.alpha = 0f
        stampDelete.alpha = 0f
        stampSkip.alpha = 0f
        stampPrevious.alpha = 0f
    }

    private fun snapBackToCenter(animate: Boolean) {
        clearStamps()
        if (!animate || !ValueAnimator.areAnimatorsEnabled()) {
            translationX = 0f
            translationY = 0f
            rotation = 0f
            alpha = 1f
            return
        }
        animate()
            .translationX(0f)
            .translationY(0f)
            .rotation(0f)
            .alpha(1f)
            .setDuration(220L)
            .setInterpolator(OvershootInterpolator(1.1f))
            .setListener(null)
            .start()
    }

    private fun flyOut(targetX: Float, targetY: Float, targetRotation: Float, onEnd: () -> Unit) {
        if (!ValueAnimator.areAnimatorsEnabled()) {
            clearStamps()
            onEnd()
            return
        }
        isAnimatingOut = true
        animate()
            .translationX(targetX)
            .translationY(targetY)
            .rotation(targetRotation)
            .alpha(0f)
            .setDuration(190L)
            .setInterpolator(AccelerateInterpolator())
            .setListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    animate().setListener(null)
                    isAnimatingOut = false
                    onEnd()
                }
            })
            .start()
    }

    private fun ensureMatrixMode() {
        if (imageView.scaleType == ImageView.ScaleType.MATRIX) return
        val drawable = imageView.drawable ?: return
        val vw = imageView.width.toFloat()
        val vh = imageView.height.toFloat()
        val dw = drawable.intrinsicWidth.toFloat()
        val dh = drawable.intrinsicHeight.toFloat()
        if (vw <= 0f || vh <= 0f || dw <= 0f || dh <= 0f) return

        val fitScale = min(vw / dw, vh / dh)
        val dx = (vw - dw * fitScale) / 2f
        val dy = (vh - dh * fitScale) / 2f

        baseMatrix.reset()
        baseMatrix.postScale(fitScale, fitScale)
        baseMatrix.postTranslate(dx, dy)

        zoomMatrix.set(baseMatrix)
        imageView.scaleType = ImageView.ScaleType.MATRIX
        imageView.imageMatrix = zoomMatrix
    }

    private fun clampAndApplyZoomMatrix() {
        val drawable = imageView.drawable ?: return
        val vw = imageView.width.toFloat()
        val vh = imageView.height.toFloat()
        val dw = drawable.intrinsicWidth.toFloat()
        val dh = drawable.intrinsicHeight.toFloat()
        if (vw <= 0f || vh <= 0f || dw <= 0f || dh <= 0f) return

        zoomMatrix.getValues(matrixValues)
        val scaleX = matrixValues[Matrix.MSCALE_X]
        val transX = matrixValues[Matrix.MTRANS_X]
        val transY = matrixValues[Matrix.MTRANS_Y]

        val contentW = dw * scaleX
        val contentH = dh * scaleX

        val clampedX = if (contentW <= vw) {
            (vw - contentW) / 2f
        } else {
            transX.coerceIn(vw - contentW, 0f)
        }
        val clampedY = if (contentH <= vh) {
            (vh - contentH) / 2f
        } else {
            transY.coerceIn(vh - contentH, 0f)
        }

        zoomMatrix.postTranslate(clampedX - transX, clampedY - transY)
        imageView.imageMatrix = zoomMatrix
    }

    private fun animateZoomTo(targetScale: Float, focusX: Float, focusY: Float) {
        zoomAnimator?.cancel()
        if (!ValueAnimator.areAnimatorsEnabled()) {
            if (targetScale <= 1.02f) {
                resetZoom()
            } else {
                val factor = targetScale / currentScale
                currentScale = targetScale
                zoomMatrix.postScale(factor, factor, focusX, focusY)
                clampAndApplyZoomMatrix()
            }
            return
        }

        val startScale = currentScale
        zoomAnimator = ValueAnimator.ofFloat(startScale, targetScale).apply {
            duration = 200L
            interpolator = DecelerateInterpolator()
            addUpdateListener { anim ->
                val next = anim.animatedValue as Float
                val factor = next / currentScale
                currentScale = next
                zoomMatrix.postScale(factor, factor, focusX, focusY)
                clampAndApplyZoomMatrix()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (targetScale <= 1.02f) {
                        resetZoom()
                    }
                }
            })
            start()
        }
    }

    private fun recycleVelocityTracker() {
        velocityTracker?.recycle()
        velocityTracker = null
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        zoomAnimator?.cancel()
        animate().cancel()
        recycleVelocityTracker()
    }
}
