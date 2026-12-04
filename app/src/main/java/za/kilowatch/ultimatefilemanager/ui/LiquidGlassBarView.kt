package za.kilowatch.ultimatefilemanager.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.Shader
import android.os.Build
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.ViewTreeObserver
import android.widget.FrameLayout
import androidx.annotation.RequiresApi
import androidx.core.graphics.ColorUtils

/**
 * Hardware-accelerated frosted glass & live backdrop blur container for UFM's mobile floating bars
 * (Main Menu Bottom Floating Bar and Edit Mode Floating Quick Action Bar).
 *
 * - When [glassEnabled] is false: renders the exact original flat rounded-rectangle look with zero
 *   backdrop capture overhead.
 * - When [glassEnabled] is true:
 *   - API 31+: captures the parent/backdrop [ViewGroup] into a GPU [RenderNode] using a hardware
 *     RecordingCanvas (100% safe with hardware bitmaps, Coil thumbnails, and Lottie) and blurs it
 *     with [RenderEffect.createBlurEffect].
 *   - API 26-30: falls back to a rich multi-layer translucent frosted fill with specular top sheen
 *     and crisp glass rim.
 * - Supports [touchBlocked] so an auto-hidden bar never intercepts touches or triggers ghost taps.
 */
class LiquidGlassBarView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : FrameLayout(context, attrs, defStyleAttr) {

    private val density = resources.displayMetrics.density

    private val clipPath = Path()
    private val rectF = RectF()
    private val strokeRectF = RectF()

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val bottomShadePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f * density
    }

    private var flatBgColor: Int = Color.parseColor("#FF142640")
    private var flatStrokeColor: Int = Color.parseColor("#FF344B68")
    private var flatCornerRadiusPx: Float = 20f * density
    private var flatElevationPx: Float = 0f

    private var glassTintColor: Int = Color.parseColor("#FF142640")
    private var glassStrokeColor: Int = Color.parseColor("#FF344B68")
    private var screenFallbackBgColor: Int = Color.BLACK
    private var isLightTheme: Boolean = false

    private var customBackdropSource: ViewGroup? = null
    private var backdropNode: RenderNode? = null
    private var isCapturingBackdrop = false
    private var preDrawAttached = false
    private val myLoc = IntArray(2)
    private val rootLoc = IntArray(2)

    var glassEnabled: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                applyModeVisuals()
                if (width > 0 && height > 0) {
                    rebuildGeometry(width, height)
                    rebuildGradients(width, height)
                }
                syncPreDrawListener()
                invalidateOutline()
                invalidate()
            }
        }

    var pillMode: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                rebuildGeometry(width, height)
                invalidateOutline()
                invalidate()
            }
        }

    /** Blocks all touch events and pauses backdrop capture while auto-hidden off-screen. */
    var touchBlocked: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                syncPreDrawListener()
            }
        }

    private val preDrawListener = ViewTreeObserver.OnPreDrawListener {
        if (shouldCaptureBackdrop()) {
            captureBackdropNode()
        }
        true
    }

    init {
        setWillNotDraw(false)
        clipToOutline = true
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                if (view.width <= 0 || view.height <= 0) return
                outline.setRoundRect(0, 0, view.width, view.height, currentCornerRadius())
            }
        }
    }

    fun configureFlatStyle(
        bgColor: Int,
        strokeColor: Int,
        cornerRadiusDp: Float,
        elevationDp: Float
    ) {
        flatBgColor = bgColor
        flatStrokeColor = strokeColor
        flatCornerRadiusPx = cornerRadiusDp * density
        flatElevationPx = elevationDp * density
        if (!glassEnabled) {
            applyModeVisuals()
            rebuildGeometry(width, height)
            invalidateOutline()
            invalidate()
        }
    }

    fun configureGlassStyle(
        baseTintColor: Int,
        baseStrokeColor: Int,
        screenBgColor: Int,
        lightTheme: Boolean
    ) {
        glassTintColor = baseTintColor
        glassStrokeColor = baseStrokeColor
        screenFallbackBgColor = screenBgColor
        isLightTheme = lightTheme
        if (glassEnabled) {
            applyModeVisuals()
            rebuildGradients(width, height)
            invalidate()
        }
    }

    fun setBackdropSource(source: ViewGroup?) {
        customBackdropSource = source
        if (shouldCaptureBackdrop()) {
            captureBackdropNode()
            invalidate()
        }
    }

    private fun currentCornerRadius(): Float {
        return if (glassEnabled && pillMode && height > 0) {
            height / 2f
        } else if (glassEnabled && pillMode) {
            28f * density
        } else {
            flatCornerRadiusPx
        }
    }

    private fun applyModeVisuals() {
        if (glassEnabled) {
            val hasLiveBlur = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
            val tintAlpha = when {
                hasLiveBlur && isLightTheme -> 0x9E   // Bright frosted glass over live blur
                hasLiveBlur -> 0x82                   // Rich dark glass over live blur
                isLightTheme -> 0xE6                  // API 26-30 frosted light fallback
                else -> 0xDA                          // API 26-30 frosted dark fallback
            }
            bgPaint.color = ColorUtils.setAlphaComponent(glassTintColor, tintAlpha)
            strokePaint.strokeWidth = 1.25f * density
            elevation = if (hasLiveBlur) 8f * density else 6f * density
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                outlineSpotShadowColor = if (isLightTheme) 0x33000000 else 0x88000000.toInt()
                outlineAmbientShadowColor = if (isLightTheme) 0x1A000000 else 0x44000000
            }
        } else {
            bgPaint.color = flatBgColor
            strokePaint.shader = null
            strokePaint.color = flatStrokeColor
            strokePaint.strokeWidth = 1f * density
            elevation = flatElevationPx
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        rebuildGeometry(w, h)
        rebuildGradients(w, h)
        invalidateOutline()
        if (shouldCaptureBackdrop()) {
            captureBackdropNode()
        }
    }

    private fun rebuildGeometry(w: Int, h: Int) {
        if (w <= 0 || h <= 0) return
        val r = currentCornerRadius()
        rectF.set(0f, 0f, w.toFloat(), h.toFloat())
        val halfStroke = strokePaint.strokeWidth / 2f
        strokeRectF.set(halfStroke, halfStroke, w - halfStroke, h - halfStroke)
        clipPath.reset()
        clipPath.addRoundRect(rectF, r, r, Path.Direction.CW)
    }

    private fun rebuildGradients(w: Int, h: Int) {
        if (w <= 0 || h <= 0 || !glassEnabled) return
        val topSheenStart = if (isLightTheme) 0x70FFFFFF else 0x30FFFFFF
        sheenPaint.shader = LinearGradient(
            0f, 0f, 0f, h * 0.52f,
            intArrayOf(topSheenStart, 0x00FFFFFF),
            floatArrayOf(0f, 1f),
            Shader.TileMode.CLAMP
        )
        val bottomShadeEnd = if (isLightTheme) 0x12000000 else 0x28000000
        bottomShadePaint.shader = LinearGradient(
            0f, h * 0.62f, 0f, h.toFloat(),
            intArrayOf(0x00000000, bottomShadeEnd),
            floatArrayOf(0f, 1f),
            Shader.TileMode.CLAMP
        )
        val rimTop = if (isLightTheme) {
            ColorUtils.setAlphaComponent(Color.WHITE, 0xE0)
        } else {
            ColorUtils.setAlphaComponent(ColorUtils.blendARGB(glassStrokeColor, Color.WHITE, 0.55f), 0xB8)
        }
        val rimBottom = if (isLightTheme) {
            ColorUtils.setAlphaComponent(glassStrokeColor, 0x55)
        } else {
            ColorUtils.setAlphaComponent(glassStrokeColor, 0x66)
        }
        strokePaint.shader = LinearGradient(
            0f, 0f, 0f, h.toFloat(),
            intArrayOf(rimTop, rimBottom),
            null,
            Shader.TileMode.CLAMP
        )
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        applyModeVisuals()
        syncPreDrawListener()
    }

    override fun onDetachedFromWindow() {
        detachPreDrawListener()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            backdropNode?.discardDisplayList()
        }
        backdropNode = null
        super.onDetachedFromWindow()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        syncPreDrawListener()
    }

    private fun shouldCaptureBackdrop(): Boolean {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            isAttachedToWindow &&
            glassEnabled &&
            !touchBlocked &&
            isShown &&
            width > 0 &&
            height > 0
    }

    private fun syncPreDrawListener() {
        val want = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            isAttachedToWindow &&
            glassEnabled &&
            !touchBlocked &&
            visibility == VISIBLE
        if (want && !preDrawAttached) {
            viewTreeObserver.addOnPreDrawListener(preDrawListener)
            preDrawAttached = true
        } else if (!want && preDrawAttached) {
            detachPreDrawListener()
        }
    }

    private fun detachPreDrawListener() {
        if (preDrawAttached) {
            if (viewTreeObserver.isAlive) {
                viewTreeObserver.removeOnPreDrawListener(preDrawListener)
            }
            preDrawAttached = false
        }
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private fun captureBackdropNode() {
        val backdropRoot = customBackdropSource ?: (parent as? ViewGroup) ?: return
        if (isCapturingBackdrop || width <= 0 || height <= 0) return

        val hadList = backdropNode?.hasDisplayList() == true
        val node = backdropNode ?: RenderNode("LiquidGlassBackdrop").also {
            val blurPx = 18f * density
            it.setRenderEffect(RenderEffect.createBlurEffect(blurPx, blurPx, Shader.TileMode.CLAMP))
            backdropNode = it
        }

        getLocationInWindow(myLoc)
        backdropRoot.getLocationInWindow(rootLoc)

        isCapturingBackdrop = true
        try {
            node.setPosition(0, 0, width, height)
            val recordingCanvas = node.beginRecording(width, height)
            try {
                recordingCanvas.drawColor(screenFallbackBgColor)
                recordingCanvas.translate(
                    (rootLoc[0] - myLoc[0]).toFloat(),
                    (rootLoc[1] - myLoc[1]).toFloat()
                )
                backdropRoot.draw(recordingCanvas)
            } finally {
                node.endRecording()
            }
            if (!hadList && node.hasDisplayList()) {
                invalidate()
            }
        } catch (_: Exception) {
            // Safely fall back to translucent frosted fill if recording ever fails
            node.discardDisplayList()
        } finally {
            isCapturingBackdrop = false
        }
    }

    /** Optional touch observer (used by [LiquidGlassLensOverlay] for drag-to-glide lens). */
    var touchObserver: ((MotionEvent) -> Boolean)? = null

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (touchBlocked) return false
        val consumedByOverlay = touchObserver?.invoke(ev) == true
        if (consumedByOverlay) return true
        return super.dispatchTouchEvent(ev)
    }

    override fun draw(canvas: Canvas) {
        if (isCapturingBackdrop) return
        super.draw(canvas)
    }

    override fun dispatchDraw(canvas: Canvas) {
        if (isCapturingBackdrop) return
        val w = width
        val h = height
        if (w <= 0 || h <= 0) {
            super.dispatchDraw(canvas)
            return
        }

        val r = currentCornerRadius()
        val saveCount = canvas.save()
        canvas.clipPath(clipPath)

        // 1. Live GPU-blurred backdrop (API 31+, hardware canvas)
        if (glassEnabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && canvas.isHardwareAccelerated) {
            val node = backdropNode
            if (node != null && node.hasDisplayList()) {
                canvas.drawRenderNode(node)
            }
        }

        // 2. Translucent glass tint (or flat opaque fill when glassEnabled == false)
        canvas.drawRoundRect(rectF, r, r, bgPaint)

        // 3. Top specular highlight sheen + subtle bottom depth shade (glass mode only)
        if (glassEnabled) {
            canvas.drawRoundRect(rectF, r, r, sheenPaint)
            canvas.drawRoundRect(rectF, r, r, bottomShadePaint)
        }

        // 4. Child content (tiles / action buttons + LiquidGlassLensOverlay)
        super.dispatchDraw(canvas)

        // 5. Crisp glass rim border (or 1dp flat border)
        val strokeR = (r - strokePaint.strokeWidth / 2f).coerceAtLeast(0f)
        canvas.drawRoundRect(strokeRectF, strokeR, strokeR, strokePaint)

        canvas.restoreToCount(saveCount)
    }
}
