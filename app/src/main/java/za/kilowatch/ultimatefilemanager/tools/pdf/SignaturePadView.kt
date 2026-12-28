package za.kilowatch.ultimatefilemanager.tools.pdf

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View

/**
 * Lightweight offline signature drawing canvas that exports a cropped transparent PNG Bitmap.
 */
class SignaturePadView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.BLACK
        style = Paint.Style.STROKE
        strokeWidth = 6f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private val paths = mutableListOf<Path>()
    private var currentPath: Path? = null

    fun hasSignature(): Boolean = paths.isNotEmpty()

    fun clear() {
        paths.clear()
        currentPath = null
        invalidate()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                val p = Path().apply {
                    moveTo(event.x, event.y)
                    lineTo(event.x + 0.5f, event.y + 0.5f)
                }
                currentPath = p
                paths.add(p)
                invalidate()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                currentPath?.lineTo(event.x, event.y)
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                currentPath = null
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        for (p in paths) {
            canvas.drawPath(p, strokePaint)
        }
    }

    fun exportBitmap(): Bitmap? {
        if (!hasSignature() || width <= 0 || height <= 0) return null
        val union = android.graphics.RectF()
        val tmp = android.graphics.RectF()
        var first = true
        for (p in paths) {
            p.computeBounds(tmp, true)
            if (first) {
                union.set(tmp)
                first = false
            } else {
                union.union(tmp)
            }
        }
        if (first) return null

        val pad = (strokePaint.strokeWidth * 2f).toInt().coerceAtLeast(12)
        val left = (union.left.toInt() - pad).coerceIn(0, width - 1)
        val top = (union.top.toInt() - pad).coerceIn(0, height - 1)
        val right = (union.right.toInt() + pad).coerceIn(left + 1, width)
        val bottom = (union.bottom.toInt() + pad).coerceIn(top + 1, height)
        val cropW = (right - left).coerceAtLeast(1)
        val cropH = (bottom - top).coerceAtLeast(1)

        val bmp = Bitmap.createBitmap(cropW, cropH, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(Color.TRANSPARENT)
        c.translate(-left.toFloat(), -top.toFloat())
        for (p in paths) {
            c.drawPath(p, strokePaint)
        }
        return bmp
    }
}
