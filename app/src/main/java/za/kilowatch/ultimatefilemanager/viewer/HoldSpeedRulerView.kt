package za.kilowatch.ultimatefilemanager.viewer

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.util.TypedValue
import android.view.View
import android.view.animation.DecelerateInterpolator
import za.kilowatch.ultimatefilemanager.viewer.engine.PlaybackControlMath

/**
 * Horizontal stepped speed ruler displayed inside the hold-speed HUD pill.
 * Renders discrete 0.25x speed ticks from [baseSpeed] to [maxSpeed] with
 * an animated amber-gold progress fill, glowing thumb, and endpoint labels.
 */
class HoldSpeedRulerView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private var steps: List<Float> = PlaybackControlMath.buildHoldSpeedSteps(2.0f)
    private var labelIndices: IntArray = IntArray(0)
    private var labelTexts: Array<String> = emptyArray()
    private var selectedIndex: Int = 0
    private var animatedFraction: Float = 0f
    private var animator: ValueAnimator? = null
    private var isCompact: Boolean = false

    init {
        rebuildLabelCache()
    }

    private val trackRect = RectF()
    private val fillRect = RectF()

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(56, 255, 255, 255)
        style = Paint.Style.FILL
    }

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FBBF24")
        style = Paint.Style.FILL
    }

    private val tickInactivePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(140, 255, 255, 255)
        style = Paint.Style.FILL
    }

    private val tickActivePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FEF3C7")
        style = Paint.Style.FILL
    }

    private val thumbHaloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(85, 251, 191, 36)
        style = Paint.Style.FILL
    }

    private val thumbPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FBBF24")
        style = Paint.Style.FILL
    }

    private val thumbCorePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.FILL
    }

    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(185, 255, 255, 255)
        textAlign = Paint.Align.CENTER
        textSize = sp(10f)
    }

    private val activeLabelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FBBF24")
        textAlign = Paint.Align.CENTER
        textSize = sp(10f)
        isFakeBoldText = true
    }

    fun setCompactMode(compact: Boolean) {
        if (isCompact == compact) return
        isCompact = compact
        val labelSp = if (compact) 9f else 10f
        labelPaint.textSize = sp(labelSp)
        activeLabelPaint.textSize = sp(labelSp)
        requestLayout()
        invalidate()
    }

    fun configure(
        baseSpeed: Float,
        maxSpeed: Float = PlaybackControlMath.HOLD_SPEED_MAX,
        step: Float = PlaybackControlMath.HOLD_SPEED_STEP
    ) {
        steps = PlaybackControlMath.buildHoldSpeedSteps(baseSpeed, maxSpeed, step)
        rebuildLabelCache()
        selectedIndex = 0
        animator?.cancel()
        animator = null
        animatedFraction = 0f
        invalidate()
    }

    private fun rebuildLabelCache() {
        val count = steps.size
        labelIndices = when {
            count <= 0 -> IntArray(0)
            count == 1 -> intArrayOf(0)
            count <= 3 -> intArrayOf(0, count - 1)
            else -> intArrayOf(0, count / 2, count - 1)
        }
        labelTexts = Array(labelIndices.size) { i ->
            PlaybackControlMath.formatHoldSpeed(steps[labelIndices[i]])
        }
    }

    fun setSelectedSpeed(speed: Float, animate: Boolean = true) {
        if (steps.isEmpty()) return
        val newIndex = steps.indices.minByOrNull { kotlin.math.abs(steps[it] - speed) } ?: 0
        if (newIndex == selectedIndex && !animate) return
        selectedIndex = newIndex

        val targetFraction = if (steps.size <= 1) 0f else newIndex.toFloat() / (steps.size - 1)
        animator?.cancel()
        animator = null
        if (!animate) {
            animatedFraction = targetFraction
            invalidate()
            return
        }
        animator = ValueAnimator.ofFloat(animatedFraction, targetFraction).apply {
            duration = 100L
            interpolator = DecelerateInterpolator()
            addUpdateListener { anim ->
                this@HoldSpeedRulerView.animatedFraction = anim.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val desiredW = dp(if (isCompact) 168f else 224f).toInt()
        val desiredH = dp(if (isCompact) 28f else 32f).toInt()
        val w = resolveSize(desiredW, widthMeasureSpec)
        val h = resolveSize(desiredH, heightMeasureSpec)
        setMeasuredDimension(w, h)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (steps.isEmpty()) return

        val sidePad = dp(10f)
        val startX = sidePad
        val endX = (width - sidePad).coerceAtLeast(startX + 1f)
        val trackWidth = endX - startX
        val trackCenterY = dp(9f)
        val trackHeight = dp(4f)
        val trackRadius = trackHeight / 2f

        trackRect.set(startX, trackCenterY - trackRadius, endX, trackCenterY + trackRadius)
        canvas.drawRoundRect(trackRect, trackRadius, trackRadius, trackPaint)

        val thumbX = startX + (trackWidth * animatedFraction.coerceIn(0f, 1f))
        if (thumbX > startX) {
            fillRect.set(startX, trackCenterY - trackRadius, thumbX, trackCenterY + trackRadius)
            canvas.drawRoundRect(fillRect, trackRadius, trackRadius, fillPaint)
        }

        val count = steps.size
        val tickRadius = dp(1.75f)
        for (i in 0 until count) {
            val frac = if (count <= 1) 0f else i.toFloat() / (count - 1)
            val tx = startX + trackWidth * frac
            val passed = frac <= animatedFraction + 0.001f
            canvas.drawCircle(tx, trackCenterY, tickRadius, if (passed) tickActivePaint else tickInactivePaint)
        }

        // Glowing active thumb
        canvas.drawCircle(thumbX, trackCenterY, dp(7.5f), thumbHaloPaint)
        canvas.drawCircle(thumbX, trackCenterY, dp(4.5f), thumbPaint)
        canvas.drawCircle(thumbX, trackCenterY, dp(1.8f), thumbCorePaint)

        // Endpoint and midpoint labels (first, middle, last) — zero allocations in onDraw
        val labelY = trackCenterY + dp(17f)
        for (i in labelIndices.indices) {
            val idx = labelIndices[i]
            val frac = if (count <= 1) 0f else idx.toFloat() / (count - 1)
            val lx = startX + trackWidth * frac
            val paint = if (idx == selectedIndex) activeLabelPaint else labelPaint
            canvas.drawText(labelTexts[i], lx, labelY, paint)
        }
    }

    override fun onDetachedFromWindow() {
        animator?.cancel()
        animator = null
        super.onDetachedFromWindow()
    }

    private fun dp(value: Float): Float =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, resources.displayMetrics)

    private fun sp(value: Float): Float =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, value, resources.displayMetrics)
}
