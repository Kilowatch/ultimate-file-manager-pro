package za.kilowatch.ultimatefilemanager.canvas

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.core.view.ViewCompat
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.storage.StorageItem

/**
 * Custom scrolling bento-grid layout rendering cards packed by [CanvasGridLayoutEngine].
 *
 * View Mode: clean, handle-free dashboard.
 * Edit Mode:
 * - Faint dotted snap-grid overlay.
 * - Live animated drag-to-reorder (sibling cards smoothly slide into their preview slots).
 * - Real draggable corner resize handles (28dp touch target) with glowing dashed target preview
 *   and a "Resizing · W×H" mode indicator pill.
 * - Remove ("×") badge and tap-to-cycle W×H size pill on the selected card.
 */
class CustomCanvasView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : FrameLayout(context, attrs, defStyleAttr) {

    interface Listener {
        fun onCardClick(card: CanvasCard)
        fun onCardLongPress(card: CanvasCard)
        fun onEmptyAreaLongPress()
        fun onCardRemoved(card: CanvasCard)
        fun onCardResized(card: CanvasCard, newSize: CanvasCardSize)
        fun onCardMoved(cardId: String, targetCol: Int, targetRow: Int, columns: Int)
        fun onCardSelected(cardId: String?)
    }

    var listener: Listener? = null

    private var currentCards: List<CanvasCard> = emptyList()
    private var editMode: Boolean = false
    private var selectedCardId: String? = null
    private var lastColumns: Int = CanvasGridLayoutEngine.PHONE_COLUMNS
    private var lastPackResult: CanvasGridLayoutEngine.PackResult = CanvasGridLayoutEngine.PackResult(emptyList(), 4, 0)
    private var cellWidthPx: Int = 0
    private var cellHeightPx: Int = 0
    private val density: Float = resources.displayMetrics.density
    private val gapPx: Int = dp(12)

    private val cardViewsById = mutableMapOf<String, FrameLayout>()
    private val placedById = mutableMapOf<String, CanvasGridLayoutEngine.PlacedCard>()

    private val gridDotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(72, 255, 255, 255)
        style = Paint.Style.FILL
    }
    private val gridLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(26, 255, 255, 255)
        strokeWidth = dp(1).toFloat()
        style = Paint.Style.STROKE
    }
    private val resizePreviewFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(40, 250, 204, 21)
        style = Paint.Style.FILL
    }
    private val resizePreviewStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FFFACC15")
        strokeWidth = dp(2).toFloat()
        style = Paint.Style.STROKE
        pathEffect = DashPathEffect(floatArrayOf(dp(6).toFloat(), dp(4).toFloat()), 0f)
    }
    private val resizePreviewRect = RectF()
    private var activeResizePreview = false

    private var dragCardId: String? = null
    private var dragStartRawX = 0f
    private var dragStartRawY = 0f
    private var lastPreviewCol = -1
    private var lastPreviewRow = -1

    private val slideInterpolator = DecelerateInterpolator()

    init {
        setWillNotDraw(false)
        clipChildren = false
        clipToPadding = false
        setOnLongClickListener {
            if (!editMode) {
                performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                listener?.onEmptyAreaLongPress()
                true
            } else {
                false
            }
        }
        setOnClickListener {
            if (editMode && selectedCardId != null) {
                selectedCardId = null
                post { listener?.onCardSelected(null) }
            }
        }
    }

    fun render(
        state: CanvasState,
        editMode: Boolean,
        selectedCardId: String?,
        knownTilesById: Map<String, StorageItem>,
        binder: CustomCanvasCardBinder,
        availableWidthPx: Int
    ) {
        this.currentCards = state.cards
        this.editMode = editMode
        this.selectedCardId = selectedCardId
        this.activeResizePreview = false

        val widthDp = (availableWidthPx / density).toInt().coerceAtLeast(320)
        val cols = CanvasGridLayoutEngine.computeColumnCount(widthDp)
        this.lastColumns = cols
        val pack = CanvasGridLayoutEngine.pack(state.cards, cols)
        this.lastPackResult = pack

        val totalGapW = gapPx * (cols - 1)
        cellWidthPx = ((availableWidthPx - totalGapW).coerceAtLeast(cols * 40)) / cols
        cellHeightPx = cellWidthPx.coerceIn(dp(78), dp(118))

        binder.cancelActiveLoads()
        binder.isEditMode = editMode
        binder.prepareRenderCache()
        cardViewsById.clear()
        placedById.clear()
        removeAllViews()

        for (placed in pack.placed) {
            val card = placed.card
            placedById[card.id] = placed

            val wrapper = FrameLayout(context).apply {
                clipChildren = false
                clipToPadding = false
            }

            val contentHost = CardContentHost(context, interceptAll = editMode)
            val cardView = binder.createAndBindCardView(contentHost, card, state.style, knownTilesById)
            contentHost.addView(cardView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
            wrapper.addView(contentHost, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

            val isSelected = editMode && card.id == selectedCardId
            if (editMode) {
                attachEditOverlay(wrapper, card, isSelected, placed)
                attachDragListener(wrapper, card, isSelected)
                ViewCompat.addAccessibilityAction(wrapper, context.getString(R.string.canvas_resize_card)) { _, _ ->
                    val allowed = card.type.allowedSizes()
                    val nextIdx = (allowed.indexOf(card.clampedSize()) + 1) % allowed.size
                    post { listener?.onCardResized(card, allowed[nextIdx]) }
                    true
                }
                ViewCompat.addAccessibilityAction(wrapper, context.getString(R.string.canvas_remove_card)) { _, _ ->
                    post { listener?.onCardRemoved(card) }
                    true
                }
            } else {
                wrapper.setOnClickListener { listener?.onCardClick(card) }
                wrapper.setOnLongClickListener {
                    performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                    listener?.onCardLongPress(card)
                    true
                }
            }

            val lp = LayoutParams(
                placed.spanX * cellWidthPx + (placed.spanX - 1) * gapPx,
                placed.spanY * cellHeightPx + (placed.spanY - 1) * gapPx
            ).apply {
                leftMargin = placed.col * (cellWidthPx + gapPx)
                topMargin = placed.row * (cellHeightPx + gapPx)
            }
            cardViewsById[card.id] = wrapper
            addView(wrapper, lp)
        }

        val totalHeight = if (pack.totalRows <= 0) {
            dp(240)
        } else {
            pack.totalRows * cellHeightPx + (pack.totalRows - 1) * gapPx + dp(36)
        }
        val existingLp = layoutParams
        if (existingLp != null) {
            if (existingLp.height != totalHeight) {
                existingLp.height = totalHeight
                requestLayout()
            }
        } else {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                totalHeight
            )
        }
        invalidate()
    }

    private fun attachEditOverlay(
        wrapper: FrameLayout,
        card: CanvasCard,
        isSelected: Boolean,
        placed: CanvasGridLayoutEngine.PlacedCard
    ) {
        val isLight = za.kilowatch.ultimatefilemanager.settings.ThemeHelper.isLightTheme(context)
        val accentColor = if (isLight) {
            za.kilowatch.ultimatefilemanager.util.ThemeColors.primary(context)
        } else {
            Color.parseColor("#FFFACC15")
        }
        val onAccentColor = if (isLight) Color.WHITE else Color.parseColor("#FF111827")

        if (isSelected) {
            val outline = View(context).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(20).toFloat()
                    setColor(Color.TRANSPARENT)
                    setStroke(dp(3), accentColor)
                }
                importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            wrapper.addView(outline, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

            // Top-right remove badge ("×") kept INSIDE wrapper bounds so touches always hit reliably
            val removeSize = dp(30)
            val btnRemove = ImageView(context).apply {
                setImageResource(R.drawable.ic_close)
                setColorFilter(Color.WHITE)
                padding(dp(6))
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(Color.parseColor("#EE1F2937"))
                    setStroke(dp(1), Color.parseColor("#AAFFFFFF"))
                }
                contentDescription = context.getString(R.string.canvas_remove_card)
                setOnClickListener { post { listener?.onCardRemoved(card) } }
            }
            wrapper.addView(
                btnRemove,
                LayoutParams(removeSize, removeSize, Gravity.TOP or Gravity.END).apply {
                    topMargin = dp(4)
                    marginEnd = dp(4)
                }
            )

            // Bottom-center size pill (also acts as live Resize Mode indicator), kept INSIDE bounds
            val pill = TextView(context).apply {
                text = context.getString(R.string.canvas_card_size_badge, placed.spanX, placed.spanY)
                setTextColor(onAccentColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                minHeight = dp(28)
                gravity = Gravity.CENTER
                setPadding(dp(12), dp(4), dp(12), dp(4))
                background = GradientDrawable().apply {
                    cornerRadius = dp(14).toFloat()
                    setColor(accentColor)
                }
                contentDescription = context.getString(R.string.canvas_resize_card)
                setOnClickListener {
                    val allowed = card.type.allowedSizes()
                    val nextIdx = (allowed.indexOf(card.clampedSize()) + 1) % allowed.size
                    post { listener?.onCardResized(card, allowed[nextIdx]) }
                }
            }
            wrapper.addView(
                pill,
                LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
                    bottomMargin = dp(4)
                }
            )

            // High-contrast draggable corner resize handles (36dp touch area, clearly visible on Light & Dark)
            val handleSize = dp(36)
            val dotSize = dp(18)
            val corners = listOf(
                Gravity.BOTTOM or Gravity.END,
                Gravity.BOTTOM or Gravity.START,
                Gravity.TOP or Gravity.START
            )
            outline.bringToFront()
            for (g in corners) {
                val handle = FrameLayout(context).apply {
                    contentDescription = context.getString(R.string.canvas_resize_card)
                    isClickable = true
                    isFocusable = true
                    val visualDot = View(context).apply {
                        background = GradientDrawable().apply {
                            shape = GradientDrawable.OVAL
                            setColor(accentColor)
                            setStroke(dp(2), Color.WHITE)
                        }
                        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
                    }
                    addView(visualDot, LayoutParams(dotSize, dotSize, Gravity.CENTER))
                }
                attachResizeHandleTouch(handle, card, placed, pill, g)
                wrapper.addView(
                    handle,
                    LayoutParams(handleSize, handleSize, g).apply {
                        if (g and Gravity.TOP != 0) topMargin = 0
                        if (g and Gravity.BOTTOM != 0) bottomMargin = 0
                        if (g and Gravity.START != 0) marginStart = 0
                        if (g and Gravity.END != 0) marginEnd = 0
                    }
                )
                handle.bringToFront()
            }
            btnRemove.bringToFront()
            pill.bringToFront()
        } else {
            wrapper.alpha = 0.90f
        }
    }

    private fun attachResizeHandleTouch(
        handle: View,
        card: CanvasCard,
        placed: CanvasGridLayoutEngine.PlacedCard,
        statusPill: TextView,
        gravity: Int
    ) {
        var startRawX = 0f
        var startRawY = 0f
        var previewSize = card.clampedSize()
        var dragging = false
        // MUST mask with RELATIVE_HORIZONTAL_GRAVITY_MASK because Gravity.START and Gravity.END
        // both share the RELATIVE_LAYOUT_DIRECTION bit (0x00800000)!
        val isLeftEdge = (gravity and Gravity.RELATIVE_HORIZONTAL_GRAVITY_MASK) == Gravity.START
        val isTopEdge = (gravity and Gravity.VERTICAL_GRAVITY_MASK) == Gravity.TOP

        handle.setOnTouchListener { _, event ->
            if (cellWidthPx <= 0 || cellHeightPx <= 0) return@setOnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startRawX = event.rawX
                    startRawY = event.rawY
                    previewSize = card.clampedSize()
                    dragging = false
                    parent?.requestDisallowInterceptTouchEvent(true)
                    performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    // Immediately show Resize Mode indicator
                    activeResizePreview = true
                    statusPill.text = context.getString(R.string.canvas_resizing_badge, previewSize.spanX, previewSize.spanY)
                    updateResizePreviewRect(placed.col, placed.row, previewSize.spanX, previewSize.spanY)
                    invalidate()
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val rawDx = event.rawX - startRawX
                    val rawDy = event.rawY - startRawY
                    if (kotlin.math.abs(rawDx) > dp(6) || kotlin.math.abs(rawDy) > dp(6)) {
                        dragging = true
                    }
                    val effDx = if (isLeftEdge) -rawDx else rawDx
                    val effDy = if (isTopEdge) -rawDy else rawDy
                    val colDelta = kotlin.math.round(effDx / (cellWidthPx + gapPx).toFloat()).toInt()
                    val rowDelta = kotlin.math.round(effDy / (cellHeightPx + gapPx).toFloat()).toInt()
                    val targetSpanX = (placed.spanX + colDelta).coerceIn(1, lastColumns)
                    val maxSpanY = card.type.allowedSizes().maxOfOrNull { it.spanY } ?: 2
                    val targetSpanY = (placed.spanY + rowDelta).coerceIn(1, maxSpanY)
                    val nextSize = card.type.clampSize(targetSpanX, targetSpanY)
                    if (nextSize != previewSize) {
                        previewSize = nextSize
                        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        statusPill.text = context.getString(R.string.canvas_resizing_badge, nextSize.spanX, nextSize.spanY)
                    }
                    updateResizePreviewRect(placed.col, placed.row, previewSize.spanX, previewSize.spanY)
                    invalidate()
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    parent?.requestDisallowInterceptTouchEvent(false)
                    activeResizePreview = false
                    invalidate()
                    if (event.actionMasked == MotionEvent.ACTION_UP) {
                        val finalSize = if (dragging && previewSize != card.clampedSize()) {
                            previewSize
                        } else if (!dragging) {
                            // Quick tap on handle cycles to next allowed size
                            val allowed = card.type.allowedSizes()
                            val nextIdx = (allowed.indexOf(card.clampedSize()) + 1) % allowed.size
                            allowed[nextIdx]
                        } else {
                            null
                        }
                        if (finalSize != null) {
                            post { listener?.onCardResized(card, finalSize) }
                        } else {
                            statusPill.text = context.getString(R.string.canvas_card_size_badge, placed.spanX, placed.spanY)
                        }
                    } else {
                        statusPill.text = context.getString(R.string.canvas_card_size_badge, placed.spanX, placed.spanY)
                    }
                    true
                }
                else -> false
            }
        }
    }

    private fun updateResizePreviewRect(col: Int, row: Int, spanX: Int, spanY: Int) {
        val effSpanX = spanX.coerceAtMost(lastColumns - col).coerceAtLeast(1)
        val left = (col * (cellWidthPx + gapPx)).toFloat()
        val top = (row * (cellHeightPx + gapPx)).toFloat()
        val right = left + effSpanX * cellWidthPx + (effSpanX - 1) * gapPx
        val bottom = top + spanY * cellHeightPx + (spanY - 1) * gapPx
        resizePreviewRect.set(left, top, right, bottom)
    }

    private fun attachDragListener(wrapper: FrameLayout, card: CanvasCard, isSelected: Boolean) {
        var moved = false
        wrapper.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    dragCardId = card.id
                    dragStartRawX = event.rawX
                    dragStartRawY = event.rawY
                    lastPreviewCol = -1
                    lastPreviewRow = -1
                    moved = false
                    if (isSelected) {
                        parent?.requestDisallowInterceptTouchEvent(true)
                    }
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - dragStartRawX
                    val dy = event.rawY - dragStartRawY
                    if (!moved && (kotlin.math.abs(dx) > dp(10) || kotlin.math.abs(dy) > dp(10))) {
                        moved = true
                        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                        v.elevation = dp(12).toFloat()
                        v.animate().scaleX(1.04f).scaleY(1.04f).setDuration(100).start()
                        parent?.requestDisallowInterceptTouchEvent(true)
                    }
                    if (moved) {
                        v.translationX = dx
                        v.translationY = dy
                        animateReorderPreview(card.id, v, dx, dy)
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    parent?.requestDisallowInterceptTouchEvent(false)
                    v.elevation = 0f
                    v.animate().scaleX(1f).scaleY(1f).setDuration(120).start()
                    val dx = v.translationX
                    val dy = v.translationY
                    if (event.actionMasked == MotionEvent.ACTION_UP && moved && dragCardId == card.id && cellWidthPx > 0 && cellHeightPx > 0) {
                        val lp = v.layoutParams as LayoutParams
                        val dropCenterX = lp.leftMargin + dx + v.width / 2f
                        val dropCenterY = lp.topMargin + dy + v.height / 2f
                        val targetCol = (dropCenterX / (cellWidthPx + gapPx)).toInt().coerceIn(0, lastColumns - 1)
                        val targetRow = (dropCenterY / (cellHeightPx + gapPx)).toInt().coerceAtLeast(0)
                        v.translationX = 0f
                        v.translationY = 0f
                        performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                        post { listener?.onCardMoved(card.id, targetCol, targetRow, lastColumns) }
                    } else {
                        resetSiblingTranslations()
                        v.animate().translationX(0f).translationY(0f).setDuration(140).setInterpolator(slideInterpolator).start()
                        if (event.actionMasked == MotionEvent.ACTION_UP && !moved) {
                            v.performClick()
                            post { listener?.onCardSelected(card.id) }
                        }
                    }
                    dragCardId = null
                    true
                }
                else -> false
            }
        }
    }

    private fun animateReorderPreview(draggedId: String, draggedView: View, dx: Float, dy: Float) {
        if (cellWidthPx <= 0 || cellHeightPx <= 0) return
        val lp = draggedView.layoutParams as LayoutParams
        val dropCenterX = lp.leftMargin + dx + draggedView.width / 2f
        val dropCenterY = lp.topMargin + dy + draggedView.height / 2f
        val targetCol = (dropCenterX / (cellWidthPx + gapPx)).toInt().coerceIn(0, lastColumns - 1)
        val targetRow = (dropCenterY / (cellHeightPx + gapPx)).toInt().coerceAtLeast(0)
        if (targetCol == lastPreviewCol && targetRow == lastPreviewRow) return
        lastPreviewCol = targetCol
        lastPreviewRow = targetRow
        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)

        val previewCards = CanvasGridLayoutEngine.reorderCards(currentCards, draggedId, targetCol, targetRow, lastColumns)
        val previewPack = CanvasGridLayoutEngine.pack(previewCards, lastColumns)
        for (p in previewPack.placed) {
            if (p.card.id == draggedId) continue
            val orig = placedById[p.card.id] ?: continue
            val child = cardViewsById[p.card.id] ?: continue
            val shiftX = ((p.col - orig.col) * (cellWidthPx + gapPx)).toFloat()
            val shiftY = ((p.row - orig.row) * (cellHeightPx + gapPx)).toFloat()
            child.animate()
                .translationX(shiftX)
                .translationY(shiftY)
                .setDuration(150)
                .setInterpolator(slideInterpolator)
                .start()
        }
    }

    private fun resetSiblingTranslations() {
        for ((id, view) in cardViewsById) {
            if (id != dragCardId) {
                view.animate().translationX(0f).translationY(0f).setDuration(140).setInterpolator(slideInterpolator).start()
            }
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (!editMode || cellWidthPx <= 0 || cellHeightPx <= 0) return

        val rowsToDraw = (lastPackResult.totalRows + 2).coerceAtLeast(6)
        val colStep = cellWidthPx + gapPx
        val rowStep = cellHeightPx + gapPx
        val r = dp(2).toFloat()

        for (c in 0..lastColumns) {
            val x = (c * colStep - gapPx / 2f).coerceIn(0f, width.toFloat())
            canvas.drawLine(x, 0f, x, height.toFloat(), gridLinePaint)
        }
        for (row in 0..rowsToDraw) {
            val y = (row * rowStep - gapPx / 2f).coerceIn(0f, height.toFloat())
            canvas.drawLine(0f, y, width.toFloat(), y, gridLinePaint)
            for (c in 0..lastColumns) {
                val x = (c * colStep - gapPx / 2f).coerceIn(0f, width.toFloat())
                canvas.drawCircle(x, y, r, gridDotPaint)
            }
        }

        if (activeResizePreview) {
            val radius = dp(20).toFloat()
            canvas.drawRoundRect(resizePreviewRect, radius, radius, resizePreviewFillPaint)
            canvas.drawRoundRect(resizePreviewRect, radius, radius, resizePreviewStrokePaint)
        }
    }

    private class CardContentHost(
        context: Context,
        private val interceptAll: Boolean
    ) : FrameLayout(context) {
        override fun onInterceptTouchEvent(ev: MotionEvent?): Boolean = interceptAll
    }

    private fun View.padding(px: Int) = setPadding(px, px, px, px)

    private fun dp(value: Int): Int = (value * density).toInt()
}
