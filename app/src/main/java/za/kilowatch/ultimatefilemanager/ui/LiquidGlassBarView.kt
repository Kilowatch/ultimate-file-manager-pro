package za.kilowatch.ultimatefilemanager.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.view.ViewOutlineProvider
import androidx.core.graphics.ColorUtils
import eightbitlab.com.blurview.BlurTarget
import eightbitlab.com.blurview.BlurView
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.settings.UiStylePrefs
import za.kilowatch.ultimatefilemanager.settings.UiStylePreset
import za.kilowatch.ultimatefilemanager.util.ThemeColors

/**
 * Real-time frosted glass & backdrop blur container built on Dimezis [BlurView] (v4.0.0).
 *
 * - When [glassEnabled] is false: disables BlurView completely and draws the exact original flat
 *   rounded card look with zero blur overhead.
 * - When [glassEnabled] is true: enables real-time BlurView backdrop blur across API 26–37
 *   (RenderEffect on API 31+, OpenGL on API 29–30, RenderScript on API 26–28), layers a subtle
 *   top specular light sheen and crisp glass rim border on top, and clips cleanly to pill corners.
 * - Supports [touchBlocked] so an auto-hidden bar never intercepts touches or triggers ghost taps.
 */
class LiquidGlassBarView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : BlurView(context, attrs, defStyleAttr) {

    private val density = resources.displayMetrics.density

    private val rectF = RectF()
    private val strokeRectF = RectF()

    private val flatBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val fallbackGlassPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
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

    private var isBlurTargetBound = false
    private var cachedUiStyle: UiStylePreset = UiStylePrefs.getEffectiveStyle(context)
    private var cachedBlurPermitted: Boolean = computeBlurPermitted(cachedUiStyle)

    /** Optional touch observer (used by [LiquidGlassLensOverlay] for drag-to-glide lens). */
    var touchObserver: ((MotionEvent) -> Boolean)? = null

    var glassEnabled: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                applyModeVisuals()
                if (width > 0 && height > 0) {
                    rebuildGeometry(width, height)
                    rebuildGradients(width, height)
                }
                invalidateOutline()
                invalidate()
            }
        }

    var pillMode: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                if (width > 0 && height > 0) {
                    rebuildGeometry(width, height)
                }
                invalidateOutline()
                invalidate()
            }
        }

    /** Blocks all touch events and pauses BlurView auto-updates while auto-hidden off-screen. */
    var touchBlocked: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                if (isBlurTargetBound && effectiveGlassEnabled() && isBlurPermitted()) {
                    setBlurAutoUpdate(!value)
                }
            }
        }

    private fun computeBlurPermitted(style: UiStylePreset): Boolean = when (style) {
        UiStylePreset.MATERIAL_DESIGN -> false
        UiStylePreset.GLASSMORPHISM -> UiStylePrefs.isGlassBlurAllowed(context)
        UiStylePreset.DEFAULT -> true
    }

    private fun refreshUiStyleCache() {
        val style = UiStylePrefs.getEffectiveStyle(context)
        cachedUiStyle = style
        cachedBlurPermitted = computeBlurPermitted(style)
    }

    private fun effectiveGlassEnabled(): Boolean = when (cachedUiStyle) {
        UiStylePreset.MATERIAL_DESIGN -> false
        UiStylePreset.GLASSMORPHISM -> true
        UiStylePreset.DEFAULT -> glassEnabled
    }

    private fun isBlurPermitted(): Boolean = cachedBlurPermitted

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        refreshUiStyleCache()
        applyModeVisuals()
        if (width > 0 && height > 0) {
            rebuildGeometry(width, height)
            rebuildGradients(width, height)
        }
    }

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        if (hasWindowFocus) {
            val prevBlur = cachedBlurPermitted
            val prevStyle = cachedUiStyle
            refreshUiStyleCache()
            if (prevBlur != cachedBlurPermitted || prevStyle != cachedUiStyle) {
                applyModeVisuals()
                invalidate()
            }
        }
    }

    init {
        setWillNotDraw(false)
        clipToOutline = true
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                if (view.width <= 0 || view.height <= 0) return
                outline.alpha = 1f
                outline.setRoundRect(0, 0, view.width, view.height, currentCornerRadius())
            }
        }
        setBlurEnabled(false)
        setBlurAutoUpdate(false)
    }

    /**
     * Binds this bar to a [BlurTarget] wrapping the scrolling content behind it.
     * Must NOT contain this [LiquidGlassBarView] inside [target].
     */
    fun setupBlurTarget(target: BlurTarget?, frameClearDrawable: Drawable? = null) {
        if (target == null) return
        val clearBg = frameClearDrawable ?: ColorDrawable(screenFallbackBgColor)
        setupWith(target)
            .setFrameClearDrawable(clearBg)
            .setBlurRadius(20f)
        isBlurTargetBound = true
        applyModeVisuals()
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
        if (!effectiveGlassEnabled()) {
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
        if (effectiveGlassEnabled()) {
            applyModeVisuals()
            rebuildGradients(width, height)
            invalidate()
        } else {
            applyShadowColors()
        }
    }

    companion object {
        const val GLASS_ELEVATION_DP = 8f
        private const val SPOT_SHADOW_LIGHT = 0x33000000
        private const val AMBIENT_SHADOW_LIGHT = 0x1A000000
        private const val SPOT_SHADOW_DARK = 0x88000000.toInt()
        private const val AMBIENT_SHADOW_DARK = 0x44000000
    }

    private fun applyShadowColors() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            outlineSpotShadowColor = if (isLightTheme) SPOT_SHADOW_LIGHT else SPOT_SHADOW_DARK
            outlineAmbientShadowColor = if (isLightTheme) AMBIENT_SHADOW_LIGHT else AMBIENT_SHADOW_DARK
        }
    }

    private fun currentCornerRadius(): Float {
        val useGlass = effectiveGlassEnabled()
        return if (useGlass && pillMode && height > 0) {
            height / 2f
        } else if (useGlass && pillMode) {
            28f * density
        } else {
            flatCornerRadiusPx
        }
    }

    private fun applyModeVisuals() {
        refreshUiStyleCache()
        val uiStyle = cachedUiStyle
        val useGlass = effectiveGlassEnabled()
        if (useGlass) {
            val allowBlur = isBlurTargetBound && isBlurPermitted()
            val tintAlpha = when {
                allowBlur && isLightTheme -> 0x99
                allowBlur -> 0x7A
                isLightTheme -> 0xE2
                else -> 0xD4
            }
            val effectiveTint = if (uiStyle == UiStylePreset.GLASSMORPHISM) {
                ThemeColors.resolveAttr(context, R.attr.ufmFloatingBarSurface, glassTintColor)
            } else {
                glassTintColor
            }
            val overlayColor = ColorUtils.setAlphaComponent(effectiveTint, tintAlpha)
            fallbackGlassPaint.color = overlayColor
            if (allowBlur) {
                setOverlayColor(overlayColor)
                setBlurEnabled(true)
                setBlurAutoUpdate(!touchBlocked)
            } else {
                setBlurEnabled(false)
                setBlurAutoUpdate(false)
            }
            strokePaint.strokeWidth = 1.25f * density
            elevation = GLASS_ELEVATION_DP * density
            applyShadowColors()
        } else {
            setBlurEnabled(false)
            setBlurAutoUpdate(false)
            if (uiStyle == UiStylePreset.MATERIAL_DESIGN) {
                flatBgPaint.color = ThemeColors.resolveAttr(context, R.attr.ufmFloatingBarSurface, flatBgColor)
                strokePaint.color = ThemeColors.resolveAttr(context, R.attr.ufmSurfaceStroke, flatStrokeColor)
            } else {
                flatBgPaint.color = flatBgColor
                strokePaint.color = flatStrokeColor
            }
            strokePaint.shader = null
            strokePaint.strokeWidth = 1f * density
            elevation = flatElevationPx
            applyShadowColors()
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        rebuildGeometry(w, h)
        rebuildGradients(w, h)
        invalidateOutline()
    }

    private fun rebuildGeometry(w: Int, h: Int) {
        if (w <= 0 || h <= 0) return
        rectF.set(0f, 0f, w.toFloat(), h.toFloat())
        val halfStroke = strokePaint.strokeWidth / 2f
        strokeRectF.set(halfStroke, halfStroke, w - halfStroke, h - halfStroke)
    }

    private fun rebuildGradients(w: Int, h: Int) {
        if (w <= 0 || h <= 0 || !effectiveGlassEnabled()) return
        val topSheenStart = if (isLightTheme) 0x72FFFFFF else 0x36FFFFFF
        sheenPaint.shader = LinearGradient(
            0f, 0f, 0f, h * 0.52f,
            intArrayOf(topSheenStart, 0x00FFFFFF),
            floatArrayOf(0f, 1f),
            Shader.TileMode.CLAMP
        )
        val bottomShadeEnd = if (isLightTheme) 0x12000000 else 0x26000000
        bottomShadePaint.shader = LinearGradient(
            0f, h * 0.62f, 0f, h.toFloat(),
            intArrayOf(0x00000000, bottomShadeEnd),
            floatArrayOf(0f, 1f),
            Shader.TileMode.CLAMP
        )
        val rimTop = if (isLightTheme) {
            ColorUtils.setAlphaComponent(Color.WHITE, 0xE6)
        } else {
            ColorUtils.setAlphaComponent(ColorUtils.blendARGB(glassStrokeColor, Color.WHITE, 0.58f), 0xC4)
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

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (touchBlocked) return false
        val consumedByOverlay = touchObserver?.invoke(ev) == true
        if (consumedByOverlay) return true
        return super.dispatchTouchEvent(ev)
    }

    override fun draw(canvas: Canvas) {
        val useGlass = effectiveGlassEnabled()
        if (useGlass && isBlurTargetBound && isBlurPermitted()) {
            // Let Dimezis BlurView draw the live blurred backdrop + overlay tint + children
            super.draw(canvas)
        } else {
            // Flat mode OR glass mode without active blur: draw background directly, then children
            val r = currentCornerRadius()
            if (width > 0 && height > 0) {
                canvas.drawRoundRect(rectF, r, r, if (useGlass) fallbackGlassPaint else flatBgPaint)
            }
            super.draw(canvas)
        }
    }

    override fun dispatchDraw(canvas: Canvas) {
        val r = currentCornerRadius()
        if (effectiveGlassEnabled() && width > 0 && height > 0) {
            // Specular top sheen & subtle bottom depth over the blurred backdrop, behind children
            canvas.drawRoundRect(rectF, r, r, sheenPaint)
            canvas.drawRoundRect(rectF, r, r, bottomShadePaint)
        }

        super.dispatchDraw(canvas)

        if (width > 0 && height > 0) {
            val strokeR = (r - strokePaint.strokeWidth / 2f).coerceAtLeast(0f)
            canvas.drawRoundRect(strokeRectF, strokeR, strokeR, strokePaint)
        }
    }
}
