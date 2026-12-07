package za.kilowatch.ultimatefilemanager.viewer

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Curated built-in Android system font families for Text Annotation (Feature 3).
 * Zero external font assets or dependencies required.
 */
enum class TextFontFamily {
    SANS,
    SERIF,
    MONOSPACE,
    CONDENSED,
    CURSIVE
}

/**
 * Immutable text annotation positioned in normalized `[0f..1f]` coordinates relative to the
 * displayed image rectangle (`imageDisplayRect`), guaranteeing WYSIWYG parity between
 * on-screen preview and full-resolution bitmap export regardless of screen size.
 */
data class TextAnnotation(
    val id: Long,
    val text: String,
    val normX: Float = 0.5f,
    val normY: Float = 0.5f,
    /** Text height as a fraction of the image's shorter side (default 0.08 = 8%). */
    val fontSizeFraction: Float = 0.08f,
    val rotationDeg: Float = 0f,
    val color: Int = Color.WHITE,
    val fontFamily: TextFontFamily = TextFontFamily.SANS,
    val isBold: Boolean = false,
    val isItalic: Boolean = false
)

/**
 * Pure-Kotlin geometry and validation math for [TextAnnotation] (plain JUnit 4 testable;
 * zero `android.util.Log` or Android UI framework calls).
 */
object TextAnnotationMath {

    const val MIN_FONT_FRACTION = 0.025f
    const val MAX_FONT_FRACTION = 0.35f

    fun clampNorm(value: Float): Float = value.coerceIn(0.02f, 0.98f)

    fun clampFontSizeFraction(fraction: Float): Float =
        fraction.coerceIn(MIN_FONT_FRACTION, MAX_FONT_FRACTION)

    fun isValidText(raw: String?): Boolean = !raw.isNullOrBlank()

    fun normToTarget(
        normX: Float,
        normY: Float,
        rectLeft: Float,
        rectTop: Float,
        rectWidth: Float,
        rectHeight: Float
    ): Pair<Float, Float> {
        return (rectLeft + normX * rectWidth) to (rectTop + normY * rectHeight)
    }

    fun targetToNorm(
        x: Float,
        y: Float,
        rectLeft: Float,
        rectTop: Float,
        rectWidth: Float,
        rectHeight: Float
    ): Pair<Float, Float> {
        if (rectWidth <= 0f || rectHeight <= 0f) return 0.5f to 0.5f
        val nx = clampNorm((x - rectLeft) / rectWidth)
        val ny = clampNorm((y - rectTop) / rectHeight)
        return nx to ny
    }

    fun hitTestRotatedBox(
        px: Float,
        py: Float,
        centerX: Float,
        centerY: Float,
        halfW: Float,
        halfH: Float,
        rotationDeg: Float,
        padding: Float = 0f
    ): Boolean {
        val rad = Math.toRadians((-rotationDeg).toDouble())
        val dx = px - centerX
        val dy = py - centerY
        val localX = (dx * cos(rad) - dy * sin(rad)).toFloat()
        val localY = (dx * sin(rad) + dy * cos(rad)).toFloat()
        return localX >= -(halfW + padding) && localX <= (halfW + padding) &&
            localY >= -(halfH + padding) && localY <= (halfH + padding)
    }

    fun localToWorld(
        localX: Float,
        localY: Float,
        centerX: Float,
        centerY: Float,
        rotationDeg: Float
    ): Pair<Float, Float> {
        val rad = Math.toRadians(rotationDeg.toDouble())
        val wx = centerX + (localX * cos(rad) - localY * sin(rad)).toFloat()
        val wy = centerY + (localX * sin(rad) + localY * cos(rad)).toFloat()
        return wx to wy
    }

    fun distance(x1: Float, y1: Float, x2: Float, y2: Float): Float =
        hypot((x2 - x1).toDouble(), (y2 - y1).toDouble()).toFloat()
}

/**
 * Shared WYSIWYG [Canvas] renderer for [TextAnnotation] items — invoked both by
 * [DrawingOverlayView.onDraw] (on screen) and by [ImageSaveHelper] (full-resolution export).
 *
 * Uses cached [Typeface] instances and hoisted selection-chrome paints to minimize allocations.
 */
object TextAnnotationRenderer {

    val PRESET_COLORS = intArrayOf(
        Color.WHITE,
        Color.BLACK,
        Color.parseColor("#FFFACC15"), // Yellow
        Color.parseColor("#FFEF4444"), // Red
        Color.parseColor("#FF3B82F6"), // Blue
        Color.parseColor("#FF22C55E"), // Green
        Color.parseColor("#FF06B6D4"), // Cyan
        Color.parseColor("#FFF97316")  // Orange
    )

    private val typefaceCache = ConcurrentHashMap<Int, Typeface>()

    private val deleteBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FFDC2626")
        style = Paint.Style.FILL
    }

    private val transformBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FF0284C7")
        style = Paint.Style.FILL
    }

    fun resolveTypeface(family: TextFontFamily, isBold: Boolean, isItalic: Boolean): Typeface {
        val style = when {
            isBold && isItalic -> Typeface.BOLD_ITALIC
            isBold -> Typeface.BOLD
            isItalic -> Typeface.ITALIC
            else -> Typeface.NORMAL
        }
        val key = family.ordinal * 4 + style
        return typefaceCache.getOrPut(key) {
            when (family) {
                TextFontFamily.SANS -> Typeface.create(Typeface.SANS_SERIF, style)
                TextFontFamily.SERIF -> Typeface.create(Typeface.SERIF, style)
                TextFontFamily.MONOSPACE -> Typeface.create(Typeface.MONOSPACE, style)
                TextFontFamily.CONDENSED -> Typeface.create("sans-serif-condensed", style)
                TextFontFamily.CURSIVE -> Typeface.create("cursive", style)
            }
        }
    }

    fun configureTextPaint(paint: Paint, annotation: TextAnnotation, targetRect: RectF) {
        val minDim = minOf(targetRect.width(), targetRect.height()).coerceAtLeast(1f)
        val textSizePx = (annotation.fontSizeFraction * minDim).coerceAtLeast(8f)
        paint.reset()
        paint.isAntiAlias = true
        paint.color = annotation.color
        paint.textSize = textSizePx
        paint.textAlign = Paint.Align.CENTER
        paint.typeface = resolveTypeface(annotation.fontFamily, annotation.isBold, annotation.isItalic)
        val shadowColor = if (Color.luminance(annotation.color) < 0.35f) {
            0x88FFFFFF.toInt()
        } else {
            0xAA000000.toInt()
        }
        paint.setShadowLayer(textSizePx * 0.08f, 0f, textSizePx * 0.04f, shadowColor)
    }

    fun measureHalfBounds(
        annotation: TextAnnotation,
        targetRect: RectF,
        minHalfH: Float = 0f,
        scratchPaint: Paint = Paint(Paint.ANTI_ALIAS_FLAG),
        scratchFm: Paint.FontMetrics = Paint.FontMetrics()
    ): Pair<Float, Float> {
        configureTextPaint(scratchPaint, annotation, targetRect)
        val lines = annotation.text.split("\n")
        var maxW = 0f
        for (line in lines) {
            maxW = maxOf(maxW, scratchPaint.measureText(line))
        }
        scratchPaint.getFontMetrics(scratchFm)
        val lineHeight = (scratchFm.descent - scratchFm.ascent).coerceAtLeast(scratchPaint.textSize)
        val totalH = lineHeight * lines.size.coerceAtLeast(1)
        val pad = scratchPaint.textSize * 0.3f
        val halfW = (maxW / 2f + pad).coerceAtLeast(minHalfH)
        val halfH = (totalH / 2f + pad).coerceAtLeast(minHalfH)
        return halfW to halfH
    }

    /**
     * Draws all [annotations] clipped strictly to [targetRect] (matching full-res bitmap export),
     * then draws unclipped selection chrome if [showSelectionChrome] is enabled.
     */
    fun renderAll(
        canvas: Canvas,
        annotations: List<TextAnnotation>,
        targetRect: RectF,
        selectedId: Long? = null,
        showSelectionChrome: Boolean = false,
        handleRadiusPx: Float = 26f,
        scratchPaint: Paint = Paint(Paint.ANTI_ALIAS_FLAG),
        scratchFm: Paint.FontMetrics = Paint.FontMetrics(),
        chromeBorderPaint: Paint? = null,
        chromeIconPaint: Paint? = null
    ) {
        if (targetRect.width() <= 0f || targetRect.height() <= 0f) return

        var selectedCenterX = 0f
        var selectedCenterY = 0f
        var selectedHalfW = 0f
        var selectedHalfH = 0f
        var selectedRotation = 0f
        var hasSelectedChrome = false

        // 1. Clipped text pass — WYSIWYG parity with full-res bitmap boundaries
        canvas.save()
        canvas.clipRect(targetRect)
        for (item in annotations) {
            if (!TextAnnotationMath.isValidText(item.text)) continue
            val (cx, cy) = TextAnnotationMath.normToTarget(
                item.normX, item.normY,
                targetRect.left, targetRect.top, targetRect.width(), targetRect.height()
            )
            configureTextPaint(scratchPaint, item, targetRect)
            val lines = item.text.split("\n")
            scratchPaint.getFontMetrics(scratchFm)
            val lineHeight = (scratchFm.descent - scratchFm.ascent).coerceAtLeast(scratchPaint.textSize)
            val totalH = lineHeight * lines.size
            val startBaselineY = -totalH / 2f - scratchFm.ascent

            canvas.save()
            canvas.translate(cx, cy)
            canvas.rotate(item.rotationDeg)
            var maxW = 0f
            val trackBounds = showSelectionChrome && item.id == selectedId
            for (i in lines.indices) {
                val line = lines[i]
                if (trackBounds) {
                    maxW = maxOf(maxW, scratchPaint.measureText(line))
                }
                canvas.drawText(line, 0f, startBaselineY + i * lineHeight, scratchPaint)
            }
            canvas.restore()

            if (trackBounds) {
                val pad = scratchPaint.textSize * 0.3f
                val minHalf = handleRadiusPx * 1.4f
                selectedCenterX = cx
                selectedCenterY = cy
                selectedHalfW = (maxW / 2f + pad).coerceAtLeast(minHalf)
                selectedHalfH = (totalH / 2f + pad).coerceAtLeast(minHalf)
                selectedRotation = item.rotationDeg
                hasSelectedChrome = true
            }
        }
        canvas.restore()

        // 2. Unclipped selection chrome pass so handles stay visible & grabbable near image edges
        if (hasSelectedChrome) {
            val strokeScale = (handleRadiusPx / 18f).coerceAtLeast(1f)
            val border = chromeBorderPaint ?: Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#FFFBBF24")
                style = Paint.Style.STROKE
                strokeWidth = 2f * strokeScale
                pathEffect = DashPathEffect(floatArrayOf(8f * strokeScale, 6f * strokeScale), 0f)
            }
            val icon = chromeIconPaint ?: Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                style = Paint.Style.STROKE
                strokeWidth = 2.4f * strokeScale
                strokeCap = Paint.Cap.ROUND
            }
            val cornerRad = 5f * strokeScale
            val d = handleRadiusPx * 0.38f

            canvas.save()
            canvas.translate(selectedCenterX, selectedCenterY)
            canvas.rotate(selectedRotation)
            canvas.drawRoundRect(-selectedHalfW, -selectedHalfH, selectedHalfW, selectedHalfH, cornerRad, cornerRad, border)

            // Top-right Delete handle (red circle with white ×)
            canvas.drawCircle(selectedHalfW, -selectedHalfH, handleRadiusPx, deleteBgPaint)
            canvas.drawLine(selectedHalfW - d, -selectedHalfH - d, selectedHalfW + d, -selectedHalfH + d, icon)
            canvas.drawLine(selectedHalfW + d, -selectedHalfH - d, selectedHalfW - d, -selectedHalfH + d, icon)

            // Bottom-right Resize/Rotate handle (accent circle)
            canvas.drawCircle(selectedHalfW, selectedHalfH, handleRadiusPx, transformBgPaint)
            canvas.drawLine(selectedHalfW - d, selectedHalfH - d, selectedHalfW + d, selectedHalfH + d, icon)
            canvas.drawCircle(selectedHalfW, selectedHalfH, d * 0.45f, icon)
            canvas.restore()
        }
    }
}
