package za.kilowatch.ultimatefilemanager.tabs

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.util.AttributeSet
import android.util.TypedValue
import android.view.MotionEvent
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import za.kilowatch.ultimatefilemanager.R
import kotlin.math.abs
import kotlin.math.sin

/**
 * Full-screen in-activity spotlight overlay for the mobile Tab Gestures Guide.
 *
 * - Draws a dimmed scrim with a rounded-rectangle cutout using [Path.Op.DIFFERENCE]
 *   (hardware-accelerated, no software layer needed).
 * - Renders a pulsing highlight border and a looping animated gesture pointer cue.
 * - Selectively passes touch events through to underlying views when [MotionEvent.ACTION_DOWN]
 *   lands inside [passThroughRect], while absorbing stray taps on the dimmed backdrop.
 */
class TabGuideSpotlightView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private val density = resources.displayMetrics.density
    private val accentColor: Int = resolveColorPrimary(context)
    private val successColor: Int = Color.parseColor("#22C55E")

    private val scrimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#B8000000")
        style = Paint.Style.FILL
    }

    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = accentColor
        style = Paint.Style.STROKE
        strokeWidth = 2.5f * density
    }

    private val pulsePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ColorUtils.setAlphaComponent(accentColor, 110)
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
    }

    private val trailPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ColorUtils.setAlphaComponent(Color.WHITE, 210)
        style = Paint.Style.STROKE
        strokeWidth = 3f * density
        strokeCap = Paint.Cap.ROUND
    }

    private val pointerBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ColorUtils.setAlphaComponent(accentColor, 235)
        style = Paint.Style.FILL
    }

    private val fullPath = Path()
    private val holePath = Path()
    private val scrimPath = Path()

    private val cutoutRect = RectF()
    private val passThroughRect = RectF()
    private val pulseRect = RectF()
    private var cornerRadiusPx: Float = 12f * density
    private var gestureType: TabGuideGestureType = TabGuideGestureType.TAP
    private var hasTarget: Boolean = false
    private var isSuccessState: Boolean = false
    private var isPassingThrough: Boolean = false

    private var animProgress: Float = 0f
    private var animator: ValueAnimator? = null

    private val touchIcon: Drawable? = ContextCompat.getDrawable(context, R.drawable.ic_touch_app)?.mutate()?.apply {
        setTint(Color.WHITE)
    }

    fun setTarget(
        cutout: RectF,
        passThrough: RectF,
        cornerRadiusPx: Float = 12f * density,
        gestureType: TabGuideGestureType
    ) {
        this.cutoutRect.set(cutout)
        this.passThroughRect.set(passThrough)
        this.cornerRadiusPx = cornerRadiusPx
        this.gestureType = gestureType
        this.hasTarget = true
        this.isSuccessState = false
        this.borderPaint.color = accentColor

        visibility = VISIBLE
        startGestureAnimation()
        invalidate()
    }

    fun showSuccessFeedback() {
        isSuccessState = true
        borderPaint.color = successColor
        invalidate()
    }

    fun clear() {
        stopGestureAnimation()
        hasTarget = false
        isSuccessState = false
        isPassingThrough = false
        cutoutRect.setEmpty()
        passThroughRect.setEmpty()
        visibility = GONE
    }

    private fun startGestureAnimation() {
        stopGestureAnimation()
        if (!ValueAnimator.areAnimatorsEnabled()) {
            animProgress = 0.5f
            invalidate()
            return
        }
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = when (gestureType) {
                TabGuideGestureType.DOUBLE_TAP -> 1400L
                TabGuideGestureType.LONG_PRESS_DRAG -> 2000L
                else -> 1600L
            }
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.RESTART
            interpolator = AccelerateDecelerateInterpolator()
            addUpdateListener {
                animProgress = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    private fun stopGestureAnimation() {
        animator?.cancel()
        animator = null
    }

    override fun onDetachedFromWindow() {
        stopGestureAnimation()
        super.onDetachedFromWindow()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!hasTarget || visibility != VISIBLE) return false

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                isPassingThrough = passThroughRect.contains(event.x, event.y)
                return !isPassingThrough
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val handled = !isPassingThrough
                isPassingThrough = false
                return handled
            }
            else -> {
                return !isPassingThrough
            }
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (!hasTarget || width == 0 || height == 0) return

        // 1. Dimmed scrim with rounded-rectangle cutout
        fullPath.reset()
        fullPath.addRect(0f, 0f, width.toFloat(), height.toFloat(), Path.Direction.CW)

        holePath.reset()
        holePath.addRoundRect(cutoutRect, cornerRadiusPx, cornerRadiusPx, Path.Direction.CW)

        scrimPath.reset()
        scrimPath.op(fullPath, holePath, Path.Op.DIFFERENCE)
        canvas.drawPath(scrimPath, scrimPaint)

        // 2. Highlight border & subtle pulse ring
        canvas.drawRoundRect(cutoutRect, cornerRadiusPx, cornerRadiusPx, borderPaint)
        val pulseExpand = (sin(animProgress * Math.PI).toFloat().coerceAtLeast(0f)) * 5f * density
        pulseRect.set(
            cutoutRect.left - pulseExpand,
            cutoutRect.top - pulseExpand,
            cutoutRect.right + pulseExpand,
            cutoutRect.bottom + pulseExpand
        )
        pulsePaint.color = ColorUtils.setAlphaComponent(
            if (isSuccessState) successColor else accentColor,
            ((1f - abs(animProgress - 0.5f) * 2f) * 140).toInt().coerceIn(20, 160)
        )
        canvas.drawRoundRect(pulseRect, cornerRadiusPx + pulseExpand, cornerRadiusPx + pulseExpand, pulsePaint)

        // 3. Animated gesture pointer cue
        if (!isSuccessState) {
            drawGestureCue(canvas)
        }
    }

    private fun drawGestureCue(canvas: Canvas) {
        val cx = cutoutRect.centerX()
        val cy = cutoutRect.centerY()
        val badgeRadius = 15f * density

        when (gestureType) {
            TabGuideGestureType.TAP -> {
                val scale = 1f - 0.14f * sin(animProgress * Math.PI).toFloat()
                val rippleR = badgeRadius + animProgress * 14f * density
                pulsePaint.color = ColorUtils.setAlphaComponent(Color.WHITE, ((1f - animProgress) * 180).toInt())
                canvas.drawCircle(cx, cy, rippleR, pulsePaint)
                drawPointerBadge(canvas, cx, cy, badgeRadius * scale)
            }
            TabGuideGestureType.SWIPE_DOWN -> {
                val travel = 42f * density
                val startY = cutoutRect.bottom - 4f * density
                val curY = startY + travel * animProgress
                canvas.drawLine(cx, startY, cx, curY, trailPaint)
                drawPointerBadge(canvas, cx, curY, badgeRadius)
            }
            TabGuideGestureType.SWIPE_UP -> {
                val travel = 38f * density
                val startY = cutoutRect.bottom - 4f * density
                val curY = startY - travel * animProgress
                canvas.drawLine(cx, startY, cx, curY, trailPaint)
                drawPointerBadge(canvas, cx, curY, badgeRadius)
            }
            TabGuideGestureType.SWIPE_HORIZONTAL -> {
                val span = 52f * density
                val offset = sin(animProgress * 2.0 * Math.PI).toFloat() * span
                canvas.drawLine(cx - span * 0.65f, cy, cx + span * 0.65f, cy, trailPaint)
                drawPointerBadge(canvas, cx + offset, cy, badgeRadius)
            }
            TabGuideGestureType.LONG_PRESS_DRAG -> {
                val startX = cx - 24f * density
                val endX = cx + 28f * density
                val curX = if (animProgress < 0.35f) {
                    val holdP = animProgress / 0.35f
                    pulsePaint.color = ColorUtils.setAlphaComponent(Color.WHITE, ((1f - holdP) * 200).toInt())
                    canvas.drawCircle(startX, cy, badgeRadius + holdP * 14f * density, pulsePaint)
                    startX
                } else {
                    val dragP = (animProgress - 0.35f) / 0.65f
                    val x = startX + (endX - startX) * dragP
                    canvas.drawLine(startX, cy, x, cy, trailPaint)
                    x
                }
                drawPointerBadge(canvas, curX, cy, badgeRadius)
            }
            TabGuideGestureType.DOUBLE_TAP -> {
                // Two quick pulses at 0.2 and 0.55
                val p1 = ((animProgress - 0.1f) / 0.3f).coerceIn(0f, 1f)
                val p2 = ((animProgress - 0.45f) / 0.3f).coerceIn(0f, 1f)
                if (p1 in 0.01f..0.99f) {
                    pulsePaint.color = ColorUtils.setAlphaComponent(Color.WHITE, ((1f - p1) * 200).toInt())
                    canvas.drawCircle(cx, cy, badgeRadius + p1 * 15f * density, pulsePaint)
                }
                if (p2 in 0.01f..0.99f) {
                    pulsePaint.color = ColorUtils.setAlphaComponent(Color.WHITE, ((1f - p2) * 200).toInt())
                    canvas.drawCircle(cx, cy, badgeRadius + p2 * 15f * density, pulsePaint)
                }
                drawPointerBadge(canvas, cx, cy, badgeRadius)
            }
        }
    }

    private fun drawPointerBadge(canvas: Canvas, cx: Float, cy: Float, radius: Float) {
        canvas.drawCircle(cx, cy, radius, pointerBgPaint)
        touchIcon?.let { icon ->
            val half = (radius * 0.65f).toInt()
            icon.setBounds(
                (cx - half).toInt(),
                (cy - half).toInt(),
                (cx + half).toInt(),
                (cy + half).toInt()
            )
            icon.draw(canvas)
        }
    }

    private fun resolveColorPrimary(context: Context): Int {
        val tv = TypedValue()
        return if (context.theme.resolveAttribute(androidx.appcompat.R.attr.colorPrimary, tv, true)) {
            tv.data
        } else {
            Color.parseColor("#38BDF8")
        }
    }
}
