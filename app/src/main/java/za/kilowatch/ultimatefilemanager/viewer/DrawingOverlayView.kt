package za.kilowatch.ultimatefilemanager.viewer

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import kotlin.math.atan2
import kotlin.math.hypot

class DrawingOverlayView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null, defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private val density = resources.displayMetrics.density
    private val touchSlopPx = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    private val textHandleRadiusPx = 18f * density
    private val textHitPaddingPx = 12f * density

    private val drawPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.RED
        strokeWidth = 6f
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private val cropPaint = Paint().apply {
        color = Color.WHITE
        strokeWidth = 2f
        style = Paint.Style.STROKE
    }

    private val cropFillPaint = Paint().apply {
        color = 0x88000000.toInt()
        style = Paint.Style.FILL
    }

    private val cornerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FF0284C7")
        strokeWidth = 4f
        style = Paint.Style.STROKE
    }

    // Hoisted scratch objects for zero-allocation onDraw
    private val scratchTextPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val scratchFontMetrics = Paint.FontMetrics()
    private val scratchRect = RectF()
    private val chromeBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FFFBBF24")
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
        pathEffect = DashPathEffect(floatArrayOf(8f * density, 6f * density), 0f)
    }
    private val chromeIconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 2.4f * density
        strokeCap = Paint.Cap.ROUND
    }

    private var paths = mutableListOf<DrawPath>()
    private var currentPath: DrawPath? = null
    private var drawColor = Color.RED
    private var strokeWidth = 6f

    var isDrawingMode = false
    var isCropMode = false
    var isTextMode = false
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    // Image display rect in view coordinates (updated by ImageZoomGestureController)
    private val imageDisplayRect = RectF()

    // Text annotations (Feature 3 — immutable TextAnnotation instances)
    private val textAnnotations = mutableListOf<TextAnnotation>()
    private var nextTextId = 1L
    var selectedTextId: Long? = null
        private set

    var onRequestAddText: ((normX: Float, normY: Float) -> Unit)? = null
    var onRequestEditText: ((TextAnnotation) -> Unit)? = null
    var onTextSelectionChanged: ((TextAnnotation?) -> Unit)? = null

    private enum class TextDragMode { NONE, MOVE, HANDLE_TRANSFORM, PINCH_TRANSFORM }
    private var textDragMode = TextDragMode.NONE
    private var activeTextPointerId = MotionEvent.INVALID_POINTER_ID
    private var downX = 0f
    private var downY = 0f
    private var lastDragX = 0f
    private var lastDragY = 0f
    private var hasDraggedText = false
    private var consumedOnDown = false
    private var tappedAlreadySelected = false
    private var didTransform = false

    private var initialHandleDist = 1f
    private var initialHandleAngle = 0f
    private var initialFontFraction = 0.08f
    private var initialRotationDeg = 0f

    var cropRect = RectF(0.1f, 0.1f, 0.9f, 0.9f)
    private var draggingCorner: Int = -1
    private val cornerRadius = 24f
    private val dragThreshold = 36f

    private var viewWidth = 1f
    private var viewHeight = 1f

    fun setImageDisplayRect(rect: RectF) {
        if (rect.width() > 1f && rect.height() > 1f) {
            imageDisplayRect.set(rect)
            invalidate()
        }
    }

    fun getImageDisplayRectCopy(): RectF {
        return if (imageDisplayRect.width() > 1f && imageDisplayRect.height() > 1f) {
            RectF(imageDisplayRect)
        } else {
            RectF(0f, 0f, viewWidth.coerceAtLeast(1f), viewHeight.coerceAtLeast(1f))
        }
    }

    private fun resolveDrawImageRect(out: RectF) {
        if (imageDisplayRect.width() > 1f && imageDisplayRect.height() > 1f) {
            out.set(imageDisplayRect)
        } else {
            out.set(0f, 0f, viewWidth.coerceAtLeast(1f), viewHeight.coerceAtLeast(1f))
        }
    }

    fun setDrawColor(color: Int) {
        drawColor = color
    }

    fun clearDrawing() {
        paths.clear()
        currentPath = null
        textAnnotations.clear()
        selectedTextId = null
        imageDisplayRect.setEmpty()
        cropRect.set(0.1f, 0.1f, 0.9f, 0.9f)
        onTextSelectionChanged?.invoke(null)
        invalidate()
    }

    fun hasUnsavedEdits(): Boolean {
        return paths.isNotEmpty() || textAnnotations.isNotEmpty() || isCropMode
    }

    fun getTextAnnotationsCopy(): List<TextAnnotation> = textAnnotations.toList()

    fun getSelectedText(): TextAnnotation? =
        textAnnotations.firstOrNull { it.id == selectedTextId }

    fun addTextAnnotation(
        text: String,
        normX: Float = 0.5f,
        normY: Float = 0.5f,
        color: Int = Color.WHITE,
        fontSizeFraction: Float = 0.08f,
        fontFamily: TextFontFamily = TextFontFamily.SANS,
        isBold: Boolean = false,
        isItalic: Boolean = false
    ): TextAnnotation? {
        if (!TextAnnotationMath.isValidText(text)) return null
        val item = TextAnnotation(
            id = nextTextId++,
            text = text.trim(),
            normX = TextAnnotationMath.clampNorm(normX),
            normY = TextAnnotationMath.clampNorm(normY),
            fontSizeFraction = TextAnnotationMath.clampFontSizeFraction(fontSizeFraction),
            rotationDeg = 0f,
            color = color,
            fontFamily = fontFamily,
            isBold = isBold,
            isItalic = isItalic
        )
        textAnnotations.add(item)
        selectedTextId = item.id
        onTextSelectionChanged?.invoke(item)
        invalidate()
        return item
    }

    fun updateSelectedText(transform: (TextAnnotation) -> TextAnnotation) {
        val idx = textAnnotations.indexOfFirst { it.id == selectedTextId }
        if (idx < 0) return
        val raw = transform(textAnnotations[idx])
        val clamped = raw.copy(
            normX = TextAnnotationMath.clampNorm(raw.normX),
            normY = TextAnnotationMath.clampNorm(raw.normY),
            fontSizeFraction = TextAnnotationMath.clampFontSizeFraction(raw.fontSizeFraction)
        )
        textAnnotations[idx] = clamped
        onTextSelectionChanged?.invoke(clamped)
        invalidate()
    }

    private fun updateSelectedTextSilent(transform: (TextAnnotation) -> TextAnnotation) {
        val idx = textAnnotations.indexOfFirst { it.id == selectedTextId }
        if (idx < 0) return
        val raw = transform(textAnnotations[idx])
        textAnnotations[idx] = raw.copy(
            normX = TextAnnotationMath.clampNorm(raw.normX),
            normY = TextAnnotationMath.clampNorm(raw.normY),
            fontSizeFraction = TextAnnotationMath.clampFontSizeFraction(raw.fontSizeFraction)
        )
        invalidate()
    }

    fun deleteSelectedText(): Boolean {
        val id = selectedTextId ?: return false
        val removed = textAnnotations.removeAll { it.id == id }
        if (removed) {
            selectedTextId = textAnnotations.lastOrNull()?.id
            onTextSelectionChanged?.invoke(getSelectedText())
            invalidate()
        }
        return removed
    }

    fun nudgeSelectedText(dNormX: Float, dNormY: Float) {
        updateSelectedText { it.copy(normX = it.normX + dNormX, normY = it.normY + dNormY) }
    }

    fun resizeSelectedText(deltaFraction: Float) {
        updateSelectedText { it.copy(fontSizeFraction = it.fontSizeFraction + deltaFraction) }
    }

    fun rotateSelectedText(deltaDeg: Float) {
        updateSelectedText { it.copy(rotationDeg = (it.rotationDeg + deltaDeg) % 360f) }
    }

    fun getDrawingBitmap(): Bitmap? {
        if (paths.isEmpty()) return null
        val w = width.coerceAtLeast(1)
        val h = height.coerceAtLeast(1)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val p = Paint(drawPaint)
        for (path in paths) {
            p.color = path.color
            p.strokeWidth = path.strokeWidth
            canvas.drawPath(path.path, p)
        }
        return bmp
    }

    fun computeCropRect(): RectF? {
        if (!isCropMode) return null
        return RectF(
            cropRect.left * viewWidth,
            cropRect.top * viewHeight,
            cropRect.right * viewWidth,
            cropRect.bottom * viewHeight
        )
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        viewWidth = w.toFloat()
        viewHeight = h.toFloat()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isDrawingMode && !isCropMode && !isTextMode) return false
        parent?.requestDisallowInterceptTouchEvent(true)

        return when {
            isTextMode -> handleTextTouch(event)
            isCropMode -> handleCropTouch(event)
            else -> handleDrawTouch(event)
        }
    }

    private fun handleTextTouch(event: MotionEvent): Boolean {
        val rect = getImageDisplayRectCopy()
        val handleHitRadius = textHandleRadiusPx * 1.6f
        val minHalf = textHandleRadiusPx * 1.4f

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                activeTextPointerId = event.getPointerId(0)
                downX = event.x
                downY = event.y
                lastDragX = event.x
                lastDragY = event.y
                hasDraggedText = false
                consumedOnDown = false
                tappedAlreadySelected = false
                didTransform = false
                textDragMode = TextDragMode.NONE

                // 1. Check active selection handles — pick the closer handle when zones overlap
                val currentSel = getSelectedText()
                if (currentSel != null) {
                    val (cx, cy) = TextAnnotationMath.normToTarget(
                        currentSel.normX, currentSel.normY,
                        rect.left, rect.top, rect.width(), rect.height()
                    )
                    val (halfW, halfH) = TextAnnotationRenderer.measureHalfBounds(
                        currentSel, rect, minHalfH = minHalf,
                        scratchPaint = scratchTextPaint, scratchFm = scratchFontMetrics
                    )
                    val (delX, delY) = TextAnnotationMath.localToWorld(halfW, -halfH, cx, cy, currentSel.rotationDeg)
                    val (trX, trY) = TextAnnotationMath.localToWorld(halfW, halfH, cx, cy, currentSel.rotationDeg)
                    val delDist = TextAnnotationMath.distance(event.x, event.y, delX, delY)
                    val trDist = TextAnnotationMath.distance(event.x, event.y, trX, trY)

                    if (delDist <= handleHitRadius && delDist <= trDist) {
                        consumedOnDown = true
                        deleteSelectedText()
                        return true
                    }
                    if (trDist <= handleHitRadius) {
                        consumedOnDown = true
                        textDragMode = TextDragMode.HANDLE_TRANSFORM
                        initialHandleDist = TextAnnotationMath.distance(cx, cy, event.x, event.y).coerceAtLeast(10f)
                        initialHandleAngle = Math.toDegrees(atan2((event.y - cy).toDouble(), (event.x - cx).toDouble())).toFloat()
                        initialFontFraction = currentSel.fontSizeFraction
                        initialRotationDeg = currentSel.rotationDeg
                        return true
                    }
                }

                // 2. Hit-test existing text annotations (top-most first)
                val hit = textAnnotations.asReversed().firstOrNull { item ->
                    val (cx, cy) = TextAnnotationMath.normToTarget(
                        item.normX, item.normY,
                        rect.left, rect.top, rect.width(), rect.height()
                    )
                    val (halfW, halfH) = TextAnnotationRenderer.measureHalfBounds(
                        item, rect, minHalfH = minHalf,
                        scratchPaint = scratchTextPaint, scratchFm = scratchFontMetrics
                    )
                    TextAnnotationMath.hitTestRotatedBox(
                        event.x, event.y, cx, cy, halfW, halfH, item.rotationDeg, padding = textHitPaddingPx
                    )
                }

                if (hit != null) {
                    tappedAlreadySelected = (hit.id == selectedTextId)
                    selectedTextId = hit.id
                    textDragMode = TextDragMode.MOVE
                    onTextSelectionChanged?.invoke(hit)
                    invalidate()
                } else if (selectedTextId != null) {
                    // Deselect without immediately popping Add Text on UP
                    selectedTextId = null
                    onTextSelectionChanged?.invoke(null)
                    invalidate()
                    consumedOnDown = true
                }
                return true
            }

            MotionEvent.ACTION_POINTER_DOWN -> {
                val sel = getSelectedText()
                if (sel != null && event.pointerCount >= 2) {
                    textDragMode = TextDragMode.PINCH_TRANSFORM
                    val dx = event.getX(1) - event.getX(0)
                    val dy = event.getY(1) - event.getY(0)
                    initialHandleDist = hypot(dx.toDouble(), dy.toDouble()).toFloat().coerceAtLeast(10f)
                    initialHandleAngle = Math.toDegrees(atan2(dy.toDouble(), dx.toDouble())).toFloat()
                    initialFontFraction = sel.fontSizeFraction
                    initialRotationDeg = sel.rotationDeg
                    hasDraggedText = true
                }
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                val sel = getSelectedText() ?: return true
                when (textDragMode) {
                    TextDragMode.MOVE -> {
                        val pIdx = event.findPointerIndex(activeTextPointerId)
                        if (pIdx < 0) return true
                        val x = event.getX(pIdx)
                        val y = event.getY(pIdx)
                        val dx = x - lastDragX
                        val dy = y - lastDragY
                        if (TextAnnotationMath.distance(downX, downY, x, y) > touchSlopPx) {
                            hasDraggedText = true
                        }
                        if (hasDraggedText && rect.width() > 1f && rect.height() > 1f) {
                            updateSelectedTextSilent {
                                it.copy(
                                    normX = it.normX + dx / rect.width(),
                                    normY = it.normY + dy / rect.height()
                                )
                            }
                        }
                        lastDragX = x
                        lastDragY = y
                    }
                    TextDragMode.HANDLE_TRANSFORM -> {
                        val pIdx = event.findPointerIndex(activeTextPointerId)
                        if (pIdx < 0) return true
                        val x = event.getX(pIdx)
                        val y = event.getY(pIdx)
                        hasDraggedText = true
                        didTransform = true
                        val (cx, cy) = TextAnnotationMath.normToTarget(
                            sel.normX, sel.normY,
                            rect.left, rect.top, rect.width(), rect.height()
                        )
                        val dist = TextAnnotationMath.distance(cx, cy, x, y).coerceAtLeast(10f)
                        val angle = Math.toDegrees(atan2((y - cy).toDouble(), (x - cx).toDouble())).toFloat()
                        updateSelectedTextSilent {
                            it.copy(
                                fontSizeFraction = initialFontFraction * (dist / initialHandleDist),
                                rotationDeg = initialRotationDeg + (angle - initialHandleAngle)
                            )
                        }
                    }
                    TextDragMode.PINCH_TRANSFORM -> {
                        if (event.pointerCount >= 2) {
                            didTransform = true
                            val dx = event.getX(1) - event.getX(0)
                            val dy = event.getY(1) - event.getY(0)
                            val dist = hypot(dx.toDouble(), dy.toDouble()).toFloat().coerceAtLeast(10f)
                            val angle = Math.toDegrees(atan2(dy.toDouble(), dx.toDouble())).toFloat()
                            updateSelectedTextSilent {
                                it.copy(
                                    fontSizeFraction = initialFontFraction * (dist / initialHandleDist),
                                    rotationDeg = initialRotationDeg + (angle - initialHandleAngle)
                                )
                            }
                        }
                    }
                    TextDragMode.NONE -> Unit
                }
                return true
            }

            MotionEvent.ACTION_POINTER_UP -> {
                val pIdx = event.actionIndex
                val pId = event.getPointerId(pIdx)
                if (pId == activeTextPointerId) {
                    val newIdx = if (pIdx == 0) 1 else 0
                    if (newIdx < event.pointerCount) {
                        activeTextPointerId = event.getPointerId(newIdx)
                        lastDragX = event.getX(newIdx)
                        lastDragY = event.getY(newIdx)
                    }
                }
                if (textDragMode == TextDragMode.PINCH_TRANSFORM) {
                    textDragMode = TextDragMode.NONE
                    if (didTransform) {
                        onTextSelectionChanged?.invoke(getSelectedText())
                        didTransform = false
                    }
                }
                return true
            }

            MotionEvent.ACTION_UP -> {
                val sel = getSelectedText()
                if (didTransform) {
                    onTextSelectionChanged?.invoke(sel)
                } else if (!hasDraggedText && !consumedOnDown) {
                    if (sel != null && tappedAlreadySelected) {
                        onRequestEditText?.invoke(sel)
                    } else if (sel == null) {
                        val (nx, ny) = TextAnnotationMath.targetToNorm(
                            event.x, event.y,
                            rect.left, rect.top, rect.width(), rect.height()
                        )
                        onRequestAddText?.invoke(nx, ny)
                    }
                }
                activeTextPointerId = MotionEvent.INVALID_POINTER_ID
                textDragMode = TextDragMode.NONE
                didTransform = false
                consumedOnDown = false
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                activeTextPointerId = MotionEvent.INVALID_POINTER_ID
                textDragMode = TextDragMode.NONE
                didTransform = false
                consumedOnDown = false
                return true
            }
        }
        return true
    }

    private fun handleDrawTouch(event: MotionEvent): Boolean {
        val x = event.x
        val y = event.y

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                currentPath = DrawPath(android.graphics.Path(), drawColor, strokeWidth)
                currentPath?.path?.moveTo(x, y)
                paths.add(currentPath!!)
                invalidate()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                currentPath?.path?.lineTo(x, y)
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP -> {
                currentPath = null
                invalidate()
                return true
            }
        }
        return false
    }

    private fun handleCropTouch(event: MotionEvent): Boolean {
        val x = event.x
        val y = event.y
        scratchRect.set(
            cropRect.left * viewWidth,
            cropRect.top * viewHeight,
            cropRect.right * viewWidth,
            cropRect.bottom * viewHeight
        )

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                draggingCorner = getCornerAt(x, y, scratchRect)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (draggingCorner >= 0) {
                    val nx = (x / viewWidth).coerceIn(0f, 1f)
                    val ny = (y / viewHeight).coerceIn(0f, 1f)
                    when (draggingCorner) {
                        0 -> { cropRect.left = nx; cropRect.top = ny }
                        1 -> { cropRect.right = nx; cropRect.top = ny }
                        2 -> { cropRect.left = nx; cropRect.bottom = ny }
                        3 -> { cropRect.right = nx; cropRect.bottom = ny }
                    }
                    cropRect.sort()
                    invalidate()
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                draggingCorner = -1
                invalidate()
                return true
            }
        }
        return false
    }

    private fun getCornerAt(x: Float, y: Float, r: RectF): Int {
        val tSq = dragThreshold * dragThreshold
        if ((x - r.left) * (x - r.left) + (y - r.top) * (y - r.top) <= tSq) return 0
        if ((x - r.right) * (x - r.right) + (y - r.top) * (y - r.top) <= tSq) return 1
        if ((x - r.left) * (x - r.left) + (y - r.bottom) * (y - r.bottom) <= tSq) return 2
        if ((x - r.right) * (x - r.right) + (y - r.bottom) * (y - r.bottom) <= tSq) return 3
        return -1
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        for (path in paths) {
            drawPaint.color = path.color
            drawPaint.strokeWidth = path.strokeWidth
            canvas.drawPath(path.path, drawPaint)
        }
        if (textAnnotations.isNotEmpty()) {
            resolveDrawImageRect(scratchRect)
            TextAnnotationRenderer.renderAll(
                canvas = canvas,
                annotations = textAnnotations,
                targetRect = scratchRect,
                selectedId = if (isTextMode) selectedTextId else null,
                showSelectionChrome = isTextMode,
                handleRadiusPx = textHandleRadiusPx,
                scratchPaint = scratchTextPaint,
                scratchFm = scratchFontMetrics,
                chromeBorderPaint = chromeBorderPaint,
                chromeIconPaint = chromeIconPaint
            )
        }
        if (isCropMode) {
            val w = viewWidth
            val h = viewHeight
            scratchRect.set(
                cropRect.left * w, cropRect.top * h,
                cropRect.right * w, cropRect.bottom * h
            )
            canvas.drawRect(0f, 0f, w, scratchRect.top, cropFillPaint)
            canvas.drawRect(0f, scratchRect.bottom, w, h, cropFillPaint)
            canvas.drawRect(0f, scratchRect.top, scratchRect.left, scratchRect.bottom, cropFillPaint)
            canvas.drawRect(scratchRect.right, scratchRect.top, w, scratchRect.bottom, cropFillPaint)
            canvas.drawRect(scratchRect, cropPaint)
            canvas.drawCircle(scratchRect.left, scratchRect.top, cornerRadius, cornerPaint)
            canvas.drawCircle(scratchRect.right, scratchRect.top, cornerRadius, cornerPaint)
            canvas.drawCircle(scratchRect.left, scratchRect.bottom, cornerRadius, cornerPaint)
            canvas.drawCircle(scratchRect.right, scratchRect.bottom, cornerRadius, cornerPaint)
        }
    }

    private class DrawPath(
        val path: android.graphics.Path,
        val color: Int,
        val strokeWidth: Float
    )
}
