package za.kilowatch.ultimatefilemanager.viewer

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.util.AttributeSet
import androidx.appcompat.widget.AppCompatSeekBar

/**
 * Enhanced [AppCompatSeekBar] that renders embedded video chapter tick markers
 * and an active A-B loop highlight range directly on the seek track while
 * preserving standard touch and Android TV D-pad seeking.
 */
class EnhancedPlayerSeekBar @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = androidx.appcompat.R.attr.seekBarStyle
) : AppCompatSeekBar(context, attrs, defStyleAttr) {

    private var chapterPositionsMs: List<Long> = emptyList()
    private var totalDurationMs: Long = 0L
    private var abLoopStartMs: Long? = null
    private var abLoopEndMs: Long? = null

    private val density = context.resources.displayMetrics.density

    private val chapterPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xE6FFFFFF.toInt()
        strokeWidth = 2f * density
        style = Paint.Style.STROKE
    }

    private val abRangePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xCC38BDF8.toInt()
        style = Paint.Style.FILL
    }

    private val abMarkerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFBBF24.toInt()
        strokeWidth = 2.5f * density
        style = Paint.Style.STROKE
    }

    fun setDurationMs(durationMs: Long) {
        val safe = durationMs.coerceAtLeast(0L)
        if (safe != totalDurationMs) {
            totalDurationMs = safe
            invalidate()
        }
    }

    fun setChapterMarkers(positionsMs: List<Long>, durationMs: Long) {
        this.chapterPositionsMs = positionsMs
        if (durationMs > 0L) this.totalDurationMs = durationMs
        invalidate()
    }

    fun setAbLoopMarkers(startMs: Long?, endMs: Long?, durationMs: Long) {
        this.abLoopStartMs = startMs
        this.abLoopEndMs = endMs
        if (durationMs > 0L) this.totalDurationMs = durationMs
        invalidate()
    }

    fun clearOverlays() {
        chapterPositionsMs = emptyList()
        abLoopStartMs = null
        abLoopEndMs = null
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val dur = if (totalDurationMs > 0L) totalDurationMs else max.toLong()
        if (dur > 0L && (abLoopStartMs != null || chapterPositionsMs.isNotEmpty())) {
            val trackLeft = paddingLeft.toFloat()
            val trackRight = (width - paddingRight).toFloat()
            val trackWidth = (trackRight - trackLeft).coerceAtLeast(1f)
            val centerY = height / 2f
            val isRtl = layoutDirection == LAYOUT_DIRECTION_RTL

            fun xForMs(ms: Long): Float {
                val frac = (ms.toFloat() / dur).coerceIn(0f, 1f)
                return if (isRtl) trackRight - frac * trackWidth else trackLeft + frac * trackWidth
            }

            // 1. Draw A-B loop range highlight beneath thumb
            val aMs = abLoopStartMs
            val bMs = abLoopEndMs
            if (aMs != null && bMs != null && bMs > aMs) {
                val x1 = xForMs(aMs)
                val x2 = xForMs(bMs)
                val leftX = minOf(x1, x2)
                val rightX = maxOf(x1, x2)
                val halfH = 3f * density
                canvas.drawRoundRect(leftX, centerY - halfH, rightX, centerY + halfH, halfH, halfH, abRangePaint)
                val tickH = 7f * density
                canvas.drawLine(leftX, centerY - tickH, leftX, centerY + tickH, abMarkerPaint)
                canvas.drawLine(rightX, centerY - tickH, rightX, centerY + tickH, abMarkerPaint)
            } else if (aMs != null) {
                val x = xForMs(aMs)
                val tickH = 7f * density
                canvas.drawLine(x, centerY - tickH, x, centerY + tickH, abMarkerPaint)
            }

            // 2. Draw chapter tick markers beneath thumb
            if (chapterPositionsMs.isNotEmpty()) {
                val tickHalfH = 5f * density
                for (posMs in chapterPositionsMs) {
                    if (posMs <= 0L || posMs >= dur) continue
                    val x = xForMs(posMs)
                    canvas.drawLine(x, centerY - tickHalfH, x, centerY + tickHalfH, chapterPaint)
                }
            }
        }
        super.onDraw(canvas)
    }
}
