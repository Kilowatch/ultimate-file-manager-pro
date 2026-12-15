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

    private val committedStrokes = mutableListOf<NormalizedStroke>()
    private val sessionStrokes = mutableListOf<NormalizedStroke>()
    private var currentPoints: MutableList<NormalizedPoint>? = null
    private val scratchDrawPath = android.graphics.Path()
    private val scratchStrokePaint = Paint(drawPaint)
    private val scratchCropRect = RectF()
    private val scratchTouchRect = RectF()
    private var drawColor = Color.RED
    private var strokeWidthFraction = 0.012f
    private var activeDrawPointerId = MotionEvent.INVALID_POINTER_ID

    var onToolSessionStateChanged: (() -> Unit)? = null

    var isDrawingMode = false
    var isCropMode = false
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }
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

    private var preDragTextSnapshot: List<TextAnnotation>? = null
    private var preSessionTextSnapshot: List<TextAnnotation> = emptyList()
    private val textUndoStack = mutableListOf<List<TextAnnotation>>()

    private var committedCropRect: NormalizedRect? = null
    private var preSessionCropRect: NormalizedRect? = null
    private var preDragCropRect: NormalizedRect? = null
    private val cropUndoStack = mutableListOf<NormalizedRect>()
    private var cropRect = NormalizedRect(0.1f, 0.1f, 0.9f, 0.9f)
    private var draggingCorner: Int = -1
    private val cornerRadius = 10f * density
    private val dragThreshold = 28f * density

    private val committedCropMaskPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(235, 10, 10, 16)
        style = Paint.Style.FILL
    }
    private val committedCropBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(140, 255, 255, 255)
        style = Paint.Style.STROKE
        strokeWidth = 2f
    }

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

    fun getDrawColor(): Int = drawColor

    fun setStrokeWidthFraction(fraction: Float) {
        strokeWidthFraction = fraction.coerceIn(0.002f, 0.08f)
    }

    fun getStrokeWidthFraction(): Float = strokeWidthFraction

    fun clearDrawing() {
        committedStrokes.clear()
        sessionStrokes.clear()
        currentPoints = null
        textAnnotations.clear()
        textUndoStack.clear()
        preSessionTextSnapshot = emptyList()
        selectedTextId = null
        imageDisplayRect.setEmpty()
        committedCropRect = null
        preSessionCropRect = null
        preDragCropRect = null
        cropUndoStack.clear()
        cropRect = NormalizedRect(0.1f, 0.1f, 0.9f, 0.9f)
        onTextSelectionChanged?.invoke(null)
        onToolSessionStateChanged?.invoke()
        invalidate()
    }

    fun hasUnsavedEdits(): Boolean {
        return committedStrokes.isNotEmpty() ||
            sessionStrokes.isNotEmpty() ||
            textAnnotations.isNotEmpty() ||
            committedCropRect != null
    }

    // --- Draw Session API ---

    fun beginDrawSession() {
        sessionStrokes.clear()
        currentPoints = null
        onToolSessionStateChanged?.invoke()
    }

    fun undoDrawStroke(): Boolean {
        if (sessionStrokes.isEmpty()) return false
        sessionStrokes.removeAt(sessionStrokes.lastIndex)
        onToolSessionStateChanged?.invoke()
        invalidate()
        return true
    }

    fun canUndoDraw(): Boolean = sessionStrokes.isNotEmpty()

    fun hasUncommittedDrawChanges(): Boolean = sessionStrokes.isNotEmpty()

    fun commitDrawSession(): Int {
        val count = sessionStrokes.size
        if (count > 0) {
            committedStrokes.addAll(sessionStrokes)
            sessionStrokes.clear()
        }
        currentPoints = null
        onToolSessionStateChanged?.invoke()
        invalidate()
        return count
    }

    fun cancelDrawSession() {
        sessionStrokes.clear()
        currentPoints = null
        onToolSessionStateChanged?.invoke()
        invalidate()
    }

    fun popCommittedDrawStrokes(count: Int) {
        repeat(count.coerceAtMost(committedStrokes.size)) {
            committedStrokes.removeAt(committedStrokes.lastIndex)
        }
        onToolSessionStateChanged?.invoke()
        invalidate()
    }

    fun getAllStrokesCopy(): List<NormalizedStroke> =
        committedStrokes + sessionStrokes

    // --- Crop Session API ---

    fun beginCropSession() {
        preSessionCropRect = committedCropRect
        cropRect = committedCropRect ?: NormalizedRect(0.1f, 0.1f, 0.9f, 0.9f)
        cropUndoStack.clear()
        draggingCorner = -1
        onToolSessionStateChanged?.invoke()
        invalidate()
    }

    fun undoCropStep(): Boolean {
        if (cropUndoStack.isEmpty()) return false
        cropRect = cropUndoStack.removeAt(cropUndoStack.lastIndex)
        onToolSessionStateChanged?.invoke()
        invalidate()
        return true
    }

    fun canUndoCrop(): Boolean = cropUndoStack.isNotEmpty()

    fun hasUncommittedCropChanges(): Boolean = cropUndoStack.isNotEmpty() || draggingCorner >= 0

    fun commitCropSession(): Pair<NormalizedRect?, NormalizedRect>? {
        if (cropUndoStack.isEmpty()) return null
        val prev = preSessionCropRect
        val next = cropRect.normalized()
        committedCropRect = next
        cropUndoStack.clear()
        draggingCorner = -1
        onToolSessionStateChanged?.invoke()
        invalidate()
        return prev to next
    }

    fun cancelCropSession() {
        cropRect = preSessionCropRect ?: NormalizedRect(0.1f, 0.1f, 0.9f, 0.9f)
        cropUndoStack.clear()
        draggingCorner = -1
        onToolSessionStateChanged?.invoke()
        invalidate()
    }

    fun setCommittedCropRect(rect: NormalizedRect?) {
        committedCropRect = rect
        if (rect != null) {
            cropRect = rect
        }
        invalidate()
    }

    fun getCommittedCropRect(): NormalizedRect? = committedCropRect

    fun getEffectiveCropRect(): NormalizedRect? =
        if (isCropMode) cropRect.normalized() else committedCropRect

    // --- Text Session API ---

    fun beginTextSession() {
        preSessionTextSnapshot = textAnnotations.toList()
        textUndoStack.clear()
        onToolSessionStateChanged?.invoke()
    }

    private fun pushTextUndoSnapshot(snapshot: List<TextAnnotation>) {
        if (textUndoStack.size >= 50) {
            textUndoStack.removeAt(0)
        }
        textUndoStack.add(snapshot)
        onToolSessionStateChanged?.invoke()
    }

    fun undoTextStep(): Boolean {
        if (textUndoStack.isEmpty()) return false
        val prev = textUndoStack.removeAt(textUndoStack.lastIndex)
        textAnnotations.clear()
        textAnnotations.addAll(prev)
        if (textAnnotations.none { it.id == selectedTextId }) {
            selectedTextId = textAnnotations.lastOrNull()?.id
        }
        onTextSelectionChanged?.invoke(getSelectedText())
        onToolSessionStateChanged?.invoke()
        invalidate()
        return true
    }

    fun canUndoText(): Boolean = textUndoStack.isNotEmpty()

    fun hasUncommittedTextChanges(): Boolean = textAnnotations != preSessionTextSnapshot

    fun commitTextSession(): Pair<List<TextAnnotation>, List<TextAnnotation>>? {
        if (!hasUncommittedTextChanges()) return null
        val prev = preSessionTextSnapshot.toList()
        val next = textAnnotations.toList()
        textUndoStack.clear()
        preSessionTextSnapshot = next
        onToolSessionStateChanged?.invoke()
        return prev to next
    }

    fun cancelTextSession() {
        textAnnotations.clear()
        textAnnotations.addAll(preSessionTextSnapshot)
        textUndoStack.clear()
        if (textAnnotations.none { it.id == selectedTextId }) {
            selectedTextId = textAnnotations.lastOrNull()?.id
        }
        onTextSelectionChanged?.invoke(getSelectedText())
        onToolSessionStateChanged?.invoke()
        invalidate()
    }

    fun restoreTextAnnotations(snapshot: List<TextAnnotation>) {
        textAnnotations.clear()
        textAnnotations.addAll(snapshot)
        if (textAnnotations.none { it.id == selectedTextId }) {
            selectedTextId = textAnnotations.lastOrNull()?.id
        }
        onTextSelectionChanged?.invoke(getSelectedText())
        onToolSessionStateChanged?.invoke()
        invalidate()
    }

    // --- Rotation Sync ---

    fun rotateAllLayers(deltaDegrees: Float) {
        fun rotateStrokes(list: MutableList<NormalizedStroke>) {
            for (i in list.indices) {
                val s = list[i]
                list[i] = s.copy(
                    points = s.points.map { ImageEditMath.rotateNormPoint(it.x, it.y, deltaDegrees) }
                )
            }
        }
        fun rotateTextList(list: List<TextAnnotation>): List<TextAnnotation> =
            list.map { t ->
                val rp = ImageEditMath.rotateNormPoint(t.normX, t.normY, deltaDegrees)
                t.copy(
                    normX = rp.x,
                    normY = rp.y,
                    rotationDeg = (t.rotationDeg + deltaDegrees) % 360f
                )
            }

        rotateStrokes(committedStrokes)
        rotateStrokes(sessionStrokes)
        currentPoints?.let { pts ->
            for (i in pts.indices) {
                pts[i] = ImageEditMath.rotateNormPoint(pts[i].x, pts[i].y, deltaDegrees)
            }
        }
        val rotatedTexts = rotateTextList(textAnnotations)
        textAnnotations.clear()
        textAnnotations.addAll(rotatedTexts)
        preSessionTextSnapshot = rotateTextList(preSessionTextSnapshot)
        for (i in textUndoStack.indices) {
            textUndoStack[i] = rotateTextList(textUndoStack[i])
        }

        committedCropRect = committedCropRect?.let { ImageEditMath.rotateNormRect(it, deltaDegrees) }
        preSessionCropRect = preSessionCropRect?.let { ImageEditMath.rotateNormRect(it, deltaDegrees) }
        preDragCropRect = preDragCropRect?.let { ImageEditMath.rotateNormRect(it, deltaDegrees) }
        for (i in cropUndoStack.indices) {
            cropUndoStack[i] = ImageEditMath.rotateNormRect(cropUndoStack[i], deltaDegrees)
        }
        cropRect = ImageEditMath.rotateNormRect(cropRect, deltaDegrees)
        invalidate()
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
        if (isTextMode) pushTextUndoSnapshot(textAnnotations.toList())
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
        if (isTextMode) pushTextUndoSnapshot(textAnnotations.toList())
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
        val before = textAnnotations.toList()
        val removed = textAnnotations.removeAll { it.id == id }
        if (removed) {
            if (isTextMode) pushTextUndoSnapshot(before)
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
        val allStrokes = getAllStrokesCopy()
        if (allStrokes.isEmpty()) return null
        val w = width.coerceAtLeast(1)
        val h = height.coerceAtLeast(1)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        resolveDrawImageRect(scratchRect)
        renderStrokes(canvas, allStrokes, scratchRect)
        return bmp
    }

    private fun renderStrokes(canvas: Canvas, strokes: List<NormalizedStroke>, targetRect: RectF) {
        val minDim = minOf(targetRect.width(), targetRect.height()).coerceAtLeast(1f)
        val p = scratchStrokePaint
        for (stroke in strokes) {
            renderSinglePoints(canvas, stroke.points, stroke.color, stroke.strokeWidthFraction, targetRect, minDim, p)
        }
    }

    private fun renderSinglePoints(
        canvas: Canvas,
        points: List<NormalizedPoint>,
        color: Int,
        widthFraction: Float,
        targetRect: RectF,
        minDim: Float,
        p: Paint
    ) {
        if (points.isEmpty()) return
        p.color = color
        p.strokeWidth = (widthFraction * minDim).coerceAtLeast(2f)
        scratchDrawPath.reset()
        val first = points[0]
        scratchDrawPath.moveTo(
            targetRect.left + first.x * targetRect.width(),
            targetRect.top + first.y * targetRect.height()
        )
        if (points.size == 1) {
            scratchDrawPath.lineTo(
                targetRect.left + first.x * targetRect.width() + 0.1f,
                targetRect.top + first.y * targetRect.height() + 0.1f
            )
        } else {
            for (i in 1 until points.size) {
                val pt = points[i]
                scratchDrawPath.lineTo(
                    targetRect.left + pt.x * targetRect.width(),
                    targetRect.top + pt.y * targetRect.height()
                )
            }
        }
        canvas.drawPath(scratchDrawPath, p)
    }

    fun computeCropRect(): RectF? {
        val active = if (isCropMode) cropRect else committedCropRect ?: return null
        resolveDrawImageRect(scratchRect)
        return RectF(
            scratchRect.left + active.left * scratchRect.width(),
            scratchRect.top + active.top * scratchRect.height(),
            scratchRect.left + active.right * scratchRect.width(),
            scratchRect.top + active.bottom * scratchRect.height()
        )
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        viewWidth = w.toFloat()
        viewHeight = h.toFloat()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isDrawingMode && !isCropMode && !isTextMode) return false
        return when {
            isTextMode -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                handleTextTouch(event)
            }
            isCropMode -> handleCropTouch(event)
            else -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                handleDrawTouch(event)
            }
        }
    }

    private fun handleTextTouch(event: MotionEvent): Boolean {
        resolveDrawImageRect(scratchTouchRect)
        val rect = scratchTouchRect
        val handleHitRadius = textHandleRadiusPx * 1.6f
        val minHalf = textHandleRadiusPx * 1.4f

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                preDragTextSnapshot = textAnnotations.toList()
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
                val snap = preDragTextSnapshot
                if ((hasDraggedText || didTransform) && snap != null) {
                    if (snap != textAnnotations) {
                        pushTextUndoSnapshot(snap)
                    }
                }
                preDragTextSnapshot = null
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
                val snap = preDragTextSnapshot
                if (snap != null) {
                    textAnnotations.clear()
                    textAnnotations.addAll(snap)
                    onTextSelectionChanged?.invoke(getSelectedText())
                    invalidate()
                }
                preDragTextSnapshot = null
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
        resolveDrawImageRect(scratchTouchRect)
        val w = scratchTouchRect.width().coerceAtLeast(1f)
        val h = scratchTouchRect.height().coerceAtLeast(1f)

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                activeDrawPointerId = event.getPointerId(0)
                val nx = ((event.x - scratchTouchRect.left) / w).coerceIn(0f, 1f)
                val ny = ((event.y - scratchTouchRect.top) / h).coerceIn(0f, 1f)
                currentPoints = mutableListOf(NormalizedPoint(nx, ny))
                invalidate()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val pIdx = event.findPointerIndex(activeDrawPointerId)
                if (pIdx < 0) return true
                val nx = ((event.getX(pIdx) - scratchTouchRect.left) / w).coerceIn(0f, 1f)
                val ny = ((event.getY(pIdx) - scratchTouchRect.top) / h).coerceIn(0f, 1f)
                currentPoints?.add(NormalizedPoint(nx, ny))
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP -> {
                val pts = currentPoints
                currentPoints = null
                activeDrawPointerId = MotionEvent.INVALID_POINTER_ID
                if (pts != null && pts.isNotEmpty()) {
                    sessionStrokes.add(NormalizedStroke(pts.toList(), drawColor, strokeWidthFraction))
                    onToolSessionStateChanged?.invoke()
                }
                invalidate()
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                currentPoints = null
                activeDrawPointerId = MotionEvent.INVALID_POINTER_ID
                invalidate()
                return true
            }
        }
        return false
    }

    private fun handleCropTouch(event: MotionEvent): Boolean {
        resolveDrawImageRect(scratchTouchRect)
        val imgLeft = scratchTouchRect.left
        val imgTop = scratchTouchRect.top
        val imgW = scratchTouchRect.width().coerceAtLeast(1f)
        val imgH = scratchTouchRect.height().coerceAtLeast(1f)

        scratchCropRect.set(
            imgLeft + cropRect.left * imgW,
            imgTop + cropRect.top * imgH,
            imgLeft + cropRect.right * imgW,
            imgTop + cropRect.bottom * imgH
        )

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (event.pointerCount != 1) return false
                draggingCorner = getCornerAt(event.x, event.y, scratchCropRect)
                if (draggingCorner >= 0) {
                    preDragCropRect = cropRect
                    parent?.requestDisallowInterceptTouchEvent(true)
                    return true
                }
                return false
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                if (draggingCorner >= 0) {
                    cropRect = preDragCropRect ?: cropRect
                    preDragCropRect = null
                    draggingCorner = -1
                    parent?.requestDisallowInterceptTouchEvent(false)
                    invalidate()
                }
                return false
            }
            MotionEvent.ACTION_MOVE -> {
                if (draggingCorner < 0) return false
                val nx = ((event.x - imgLeft) / imgW).coerceIn(0f, 1f)
                val ny = ((event.y - imgTop) / imgH).coerceIn(0f, 1f)
                val minSpan = 0.05f
                var l = cropRect.left
                var t = cropRect.top
                var r = cropRect.right
                var b = cropRect.bottom
                when (draggingCorner) {
                    0 -> { l = nx.coerceAtMost(r - minSpan); t = ny.coerceAtMost(b - minSpan) }
                    1 -> { r = nx.coerceAtLeast(l + minSpan); t = ny.coerceAtMost(b - minSpan) }
                    2 -> { l = nx.coerceAtMost(r - minSpan); b = ny.coerceAtLeast(t + minSpan) }
                    3 -> { r = nx.coerceAtLeast(l + minSpan); b = ny.coerceAtLeast(t + minSpan) }
                }
                cropRect = NormalizedRect(l, t, r, b).normalized()
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP -> {
                if (draggingCorner < 0) return false
                val before = preDragCropRect
                preDragCropRect = null
                draggingCorner = -1
                parent?.requestDisallowInterceptTouchEvent(false)
                if (before != null && cropRect != before) {
                    if (cropUndoStack.size >= 50) cropUndoStack.removeAt(0)
                    cropUndoStack.add(before)
                    onToolSessionStateChanged?.invoke()
                }
                invalidate()
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                if (draggingCorner < 0) return false
                cropRect = preDragCropRect ?: cropRect
                preDragCropRect = null
                draggingCorner = -1
                parent?.requestDisallowInterceptTouchEvent(false)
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
        resolveDrawImageRect(scratchRect)

        // 1. Committed + session + in-progress Draw strokes (image-anchored, zero allocations)
        val minDim = minOf(scratchRect.width(), scratchRect.height()).coerceAtLeast(1f)
        if (committedStrokes.isNotEmpty()) {
            renderStrokes(canvas, committedStrokes, scratchRect)
        }
        if (sessionStrokes.isNotEmpty()) {
            renderStrokes(canvas, sessionStrokes, scratchRect)
        }
        val activePts = currentPoints
        if (activePts != null && activePts.isNotEmpty()) {
            renderSinglePoints(canvas, activePts, drawColor, strokeWidthFraction, scratchRect, minDim, scratchStrokePaint)
        }

        // 2. Text annotations (image-anchored)
        if (textAnnotations.isNotEmpty()) {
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

        // 3. Crop overlay (active handle mode vs committed non-destructive crop preview mask)
        val committedCrop = committedCropRect
        if (isCropMode) {
            val w = viewWidth
            val h = viewHeight
            scratchCropRect.set(
                scratchRect.left + cropRect.left * scratchRect.width(),
                scratchRect.top + cropRect.top * scratchRect.height(),
                scratchRect.left + cropRect.right * scratchRect.width(),
                scratchRect.top + cropRect.bottom * scratchRect.height()
            )
            canvas.drawRect(0f, 0f, w, scratchCropRect.top, cropFillPaint)
            canvas.drawRect(0f, scratchCropRect.bottom, w, h, cropFillPaint)
            canvas.drawRect(0f, scratchCropRect.top, scratchCropRect.left, scratchCropRect.bottom, cropFillPaint)
            canvas.drawRect(scratchCropRect.right, scratchCropRect.top, w, scratchCropRect.bottom, cropFillPaint)
            canvas.drawRect(scratchCropRect, cropPaint)
            canvas.drawCircle(scratchCropRect.left, scratchCropRect.top, cornerRadius, cornerPaint)
            canvas.drawCircle(scratchCropRect.right, scratchCropRect.top, cornerRadius, cornerPaint)
            canvas.drawCircle(scratchCropRect.left, scratchCropRect.bottom, cornerRadius, cornerPaint)
            canvas.drawCircle(scratchCropRect.right, scratchCropRect.bottom, cornerRadius, cornerPaint)
        } else if (committedCrop != null) {
            scratchCropRect.set(
                scratchRect.left + committedCrop.left * scratchRect.width(),
                scratchRect.top + committedCrop.top * scratchRect.height(),
                scratchRect.left + committedCrop.right * scratchRect.width(),
                scratchRect.top + committedCrop.bottom * scratchRect.height()
            )
            canvas.drawRect(scratchRect.left, scratchRect.top, scratchRect.right, scratchCropRect.top, committedCropMaskPaint)
            canvas.drawRect(scratchRect.left, scratchCropRect.bottom, scratchRect.right, scratchRect.bottom, committedCropMaskPaint)
            canvas.drawRect(scratchRect.left, scratchCropRect.top, scratchCropRect.left, scratchCropRect.bottom, committedCropMaskPaint)
            canvas.drawRect(scratchCropRect.right, scratchCropRect.top, scratchRect.right, scratchCropRect.bottom, committedCropMaskPaint)
            canvas.drawRect(scratchCropRect, committedCropBorderPaint)
        }
    }
}
