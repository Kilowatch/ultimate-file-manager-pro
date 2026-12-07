package za.kilowatch.ultimatefilemanager.download

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View

/**
 * Custom progress view visualizing parallel HTTP download segments (IDM-style).
 * Draws each byte-range segment proportionally across the bar width with subtle dividers
 * and status-colored fills (active/completed green, paused amber, error red).
 */
class SegmentedProgressView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private var sortedValidSegments: List<SegmentSplitter.SegmentState> = emptyList()
    private var totalBytes: Long = -1L
    private var fallbackPercent: Int = 0

    private val density = resources.displayMetrics.density
    private val cornerRadius = 4f * density
    private val dividerWidth = 1.5f * density

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x33FFFFFF
        style = Paint.Style.FILL
    }
    private val activePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF00E676.toInt()
        style = Paint.Style.FILL
    }
    private val completedPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF00C853.toInt()
        style = Paint.Style.FILL
    }
    private val pausedPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFB300.toInt()
        style = Paint.Style.FILL
    }
    private val errorPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFF5252.toInt()
        style = Paint.Style.FILL
    }
    private val dividerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xCC121620.toInt()
        style = Paint.Style.FILL
    }

    private val rect = RectF()

    fun setProgressState(
        segments: List<SegmentSplitter.SegmentState>,
        totalBytes: Long,
        fallbackPercent: Int
    ) {
        this.sortedValidSegments = segments
            .filter { it.endByte >= it.startByte && it.totalBytes > 0L }
            .sortedBy { it.startByte }
        this.totalBytes = totalBytes
        this.fallbackPercent = fallbackPercent.coerceIn(0, 100)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        // Background track
        rect.set(0f, 0f, w, h)
        canvas.drawRoundRect(rect, cornerRadius, cornerRadius, trackPaint)

        val sorted = sortedValidSegments
        if (sorted.isEmpty() || totalBytes <= 0L) {
            val fillW = w * (fallbackPercent / 100f)
            if (fillW > 0f) {
                rect.set(0f, 0f, fillW, h)
                canvas.drawRoundRect(rect, cornerRadius, cornerRadius, activePaint)
            }
            return
        }

        val total = totalBytes.toFloat()

        for (seg in sorted) {
            val left = (seg.startByte.toFloat() / total) * w
            val segWidth = (seg.totalBytes.toFloat() / total) * w
            val filledW = segWidth * seg.progressFraction
            if (filledW > 0.5f) {
                val paint = when (seg.status) {
                    SegmentSplitter.SegmentStatus.COMPLETED -> completedPaint
                    SegmentSplitter.SegmentStatus.ACTIVE -> activePaint
                    SegmentSplitter.SegmentStatus.PAUSED -> pausedPaint
                    SegmentSplitter.SegmentStatus.ERROR -> errorPaint
                    SegmentSplitter.SegmentStatus.PENDING -> activePaint
                }
                rect.set(left, 0f, (left + filledW).coerceAtMost(w), h)
                canvas.drawRoundRect(rect, cornerRadius / 2f, cornerRadius / 2f, paint)
            }
        }

        // Draw subtle dividers between segments
        if (sorted.size > 1) {
            for (i in 1 until sorted.size) {
                val x = (sorted[i].startByte.toFloat() / total) * w
                canvas.drawRect(x - dividerWidth / 2f, 0f, x + dividerWidth / 2f, h, dividerPaint)
            }
        }
    }
}
