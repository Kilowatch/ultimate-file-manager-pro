package za.kilowatch.ultimatefilemanager.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import androidx.annotation.RequiresApi
import androidx.core.graphics.ColorUtils
import kotlin.math.abs

/**
 * Interactive liquid-glass lens pill overlay modeled after the Issue #72 reference video.
 *
 * - Appears on touch over the pressed item, expanding slightly with a crisp glass border.
 * - Glides smoothly across items as the user slides their finger horizontally, activating the
 *   item under the finger on release (or yielding cleanly to horizontal RecyclerView scrolling
 *   when the dock overflows).
 * - API 33+: Applies an AGSL [RuntimeShader] convex magnification & edge refraction lens over a
 *   GPU [RenderNode] capture of the bar's items.
 * - API 26-32 (or shader fallback): Renders a translucent frosted glass lens pill with bright
 *   specular highlight and rim border.
 */
class LiquidGlassLensOverlay @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private val density = resources.displayMetrics.density
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop

    var lensEnabled: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                if (!value) resetImmediately()
            }
        }

    var animationsEnabled: Boolean = false
        set(value) {
            field = value
            if (!value) resetImmediately()
        }

    var isLightTheme: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                shadersDirty = true
            }
        }

    private var itemsContainer: ViewGroup? = null
    private var parentBar: LiquidGlassBarView? = null

    // Touch & drag state
    private var downX = 0f
    private var downY = 0f
    private var initialChild: View? = null
    private var hoveredChild: View? = null
    private var isTracking = false
    private var isDraggingAcrossItems = false
    private var yieldedToScroll = false

    // Spring-interpolated lens geometry (in this overlay's coordinate space)
    private var currentCenterX = 0f
    private var targetCenterX = 0f
    private var currentWidth = 0f
    private var targetWidth = 0f
    private var currentAlpha = 0f
    private var targetAlpha = 0f
    private var currentScale = 0.92f
    private var targetScale = 1f
    private var animRunning = false

    private val lensRect = RectF()
    private val lensPath = Path()

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.5f * density
    }
    private var sheenShader: LinearGradient? = null
    private var borderShader: LinearGradient? = null
    private val sheenMatrix = Matrix()
    private val borderMatrix = Matrix()
    private var shadersDirty = true

    // API 33+ AGSL refraction lens
    private var contentNode: RenderNode? = null
    private var lensShader: RuntimeShader? = null
    private var shaderInitAttempted = false
    private var isCapturingContent = false

    private val frameTick = object : Runnable {
        override fun run() {
            if (!animRunning) return
            val lerp = 0.28f
            currentCenterX += (targetCenterX - currentCenterX) * lerp
            currentWidth += (targetWidth - currentWidth) * lerp
            currentAlpha += (targetAlpha - currentAlpha) * 0.25f
            currentScale += (targetScale - currentScale) * 0.26f

            val settled =
                abs(targetCenterX - currentCenterX) < 0.5f &&
                abs(targetWidth - currentWidth) < 0.5f &&
                abs(targetAlpha - currentAlpha) < 0.01f &&
                abs(targetScale - currentScale) < 0.005f

            if (settled) {
                currentCenterX = targetCenterX
                currentWidth = targetWidth
                currentAlpha = targetAlpha
                currentScale = targetScale
                animRunning = false
            } else {
                postOnAnimation(this)
            }
            invalidate()
        }
    }

    init {
        isClickable = false
        isFocusable = false
    }

    fun attach(bar: LiquidGlassBarView, container: ViewGroup) {
        parentBar = bar
        itemsContainer = container
        bar.touchObserver = { ev -> handleBarTouch(ev) }
    }

    fun detach() {
        parentBar?.touchObserver = null
        parentBar = null
        itemsContainer = null
        resetImmediately()
    }

    private fun resetImmediately() {
        animRunning = false
        removeCallbacks(frameTick)
        restoreChildScale(hoveredChild)
        hoveredChild = null
        initialChild = null
        isTracking = false
        isDraggingAcrossItems = false
        yieldedToScroll = false
        currentAlpha = 0f
        targetAlpha = 0f
        invalidate()
    }

    private fun handleBarTouch(ev: MotionEvent): Boolean {
        if (!lensEnabled || !animationsEnabled) return false
        val container = itemsContainer ?: return false
        if (container.childCount == 0) return false

        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = ev.x
                downY = ev.y
                yieldedToScroll = false
                isDraggingAcrossItems = false
                val hit = findChildAt(container, ev.x)
                initialChild = hit
                if (hit != null) {
                    isTracking = true
                    setHoveredChild(hit, snapPosition = true)
                    targetAlpha = 1f
                    targetScale = 1.07f
                    startAnimationLoop()
                }
                return false
            }

            MotionEvent.ACTION_MOVE -> {
                if (!isTracking || yieldedToScroll) return false
                val dx = abs(ev.x - downX)
                val dy = abs(ev.y - downY)

                // If the container can scroll horizontally (dock with many tiles), yield cleanly to scroll
                val canScrollH = container.canScrollHorizontally(-1) || container.canScrollHorizontally(1)
                if (canScrollH && dx > touchSlop) {
                    yieldedToScroll = true
                    fadeOutLens()
                    return false
                }

                // If finger dragged vertically far outside the bar, cancel cleanly
                if (ev.y < -28f * density || ev.y > height + 28f * density) {
                    fadeOutLens()
                    return isDraggingAcrossItems
                }

                if (!canScrollH && dx > touchSlop * 0.7f && dx > dy) {
                    if (!isDraggingAcrossItems) {
                        isDraggingAcrossItems = true
                        // Cancel press state on the initial child so only the final hovered item fires
                        val cancel = MotionEvent.obtain(ev).apply { action = MotionEvent.ACTION_CANCEL }
                        container.dispatchTouchEvent(cancel)
                        cancel.recycle()
                    }
                    val hit = findChildAt(container, ev.x)
                    if (hit != null) {
                        // Follow finger smoothly clamped inside container
                        val childCenter = childCenterXInOverlay(container, hit)
                        val clampedFingerX = ev.x.coerceIn(hit.width * 0.45f, (width - hit.width * 0.45f).coerceAtLeast(hit.width * 0.45f))
                        setHoveredChild(hit, snapPosition = false, overrideCenterX = childCenter * 0.35f + clampedFingerX * 0.65f)
                    }
                    return true
                }
                return false
            }

            MotionEvent.ACTION_UP -> {
                val targetToActivate = if (isDraggingAcrossItems && !yieldedToScroll) hoveredChild else null
                val wasDragging = isDraggingAcrossItems
                fadeOutLens()
                if (targetToActivate != null) {
                    targetToActivate.performClick()
                    return true
                }
                return wasDragging
            }

            MotionEvent.ACTION_CANCEL -> {
                fadeOutLens()
                return false
            }
        }
        return false
    }

    private fun setHoveredChild(child: View, snapPosition: Boolean, overrideCenterX: Float? = null) {
        val container = itemsContainer ?: return
        if (hoveredChild !== child) {
            restoreChildScale(hoveredChild)
            hoveredChild = child
            child.animate().cancel()
            child.animate().scaleX(1.05f).scaleY(1.05f).setDuration(130).start()
        }
        val center = overrideCenterX ?: childCenterXInOverlay(container, child)
        val desiredW = (child.width + 12f * density).coerceIn(56f * density, (width - 8f * density).coerceAtLeast(56f * density))
        targetCenterX = center
        targetWidth = desiredW
        if (snapPosition) {
            currentCenterX = center
            currentWidth = desiredW
        }
        startAnimationLoop()
    }

    private fun restoreChildScale(child: View?) {
        if (child == null) return
        child.animate().cancel()
        child.animate().scaleX(1f).scaleY(1f).setDuration(150).start()
    }

    private fun fadeOutLens() {
        restoreChildScale(hoveredChild)
        hoveredChild = null
        initialChild = null
        isTracking = false
        isDraggingAcrossItems = false
        targetAlpha = 0f
        targetScale = 0.94f
        startAnimationLoop()
    }

    private fun startAnimationLoop() {
        if (!animRunning) {
            animRunning = true
            postOnAnimation(frameTick)
        }
    }

    private fun findChildAt(container: ViewGroup, xInOverlay: Float): View? {
        val xInContainer = xInOverlay - container.left
        var closest: View? = null
        var bestDist = Float.MAX_VALUE
        for (i in 0 until container.childCount) {
            val c = container.getChildAt(i)
            if (c.visibility != VISIBLE) continue
            val left = c.left + c.translationX
            val right = c.right + c.translationX
            if (xInContainer in left..right) return c
            val center = (left + right) * 0.5f
            val dist = abs(xInContainer - center)
            if (dist < bestDist) {
                bestDist = dist
                closest = c
            }
        }
        return closest
    }

    private fun childCenterXInOverlay(container: ViewGroup, child: View): Float {
        return container.left + child.left + child.translationX + child.width * 0.5f
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(frameTick)
        animRunning = false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            contentNode?.discardDisplayList()
        }
        contentNode = null
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        if (isCapturingContent || currentAlpha <= 0.01f || width <= 0 || height <= 0) return

        val insetV = 3f * density
        val lensH = (height - insetV * 2f).coerceAtLeast(24f * density) * currentScale
        val lensW = (currentWidth * currentScale).coerceAtMost(width - 4f * density)
        val halfW = lensW * 0.5f
        val cx = currentCenterX.coerceIn(halfW + 2f * density, (width - halfW - 2f * density).coerceAtLeast(halfW))
        val cy = height * 0.5f
        val halfH = (lensH * 0.5f).coerceAtMost(height * 0.5f - 1f * density)

        lensRect.set(cx - halfW, cy - halfH, cx + halfW, cy + halfH)
        val radius = halfH

        // API 33+: real AGSL liquid-glass lens magnification & edge refraction
        val drewShader = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && canvas.isHardwareAccelerated) {
            drawAgslLens(canvas, lensRect, radius, currentAlpha)
        } else {
            false
        }

        // Draw crisp glass pill sheen & bright rim border (zero per-frame allocations)
        val a = currentAlpha.coerceIn(0f, 1f)
        if (shadersDirty || sheenShader == null || borderShader == null) {
            sheenShader = LinearGradient(
                0f, 0f, 0f, 1f,
                intArrayOf(
                    ColorUtils.setAlphaComponent(Color.WHITE, if (isLightTheme) 0x80 else 0x44),
                    0x00FFFFFF
                ),
                null,
                Shader.TileMode.CLAMP
            )
            borderShader = LinearGradient(
                0f, 0f, 0f, 1f,
                intArrayOf(
                    ColorUtils.setAlphaComponent(Color.WHITE, 0xD8),
                    ColorUtils.setAlphaComponent(Color.WHITE, 0x55),
                    ColorUtils.setAlphaComponent(Color.WHITE, 0xA8)
                ),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP
            )
            sheenPaint.shader = sheenShader
            borderPaint.shader = borderShader
            shadersDirty = false
        }

        if (!drewShader) {
            fillPaint.color = if (isLightTheme) {
                ColorUtils.setAlphaComponent(Color.WHITE, (0x66 * a).toInt())
            } else {
                ColorUtils.setAlphaComponent(Color.WHITE, (0x2A * a).toInt())
            }
            canvas.drawRoundRect(lensRect, radius, radius, fillPaint)
        }

        sheenMatrix.setScale(1f, (lensRect.height() * 0.55f).coerceAtLeast(1f))
        sheenMatrix.postTranslate(0f, lensRect.top)
        sheenShader?.setLocalMatrix(sheenMatrix)
        sheenPaint.alpha = (255 * a).toInt()
        canvas.drawRoundRect(lensRect, radius, radius, sheenPaint)

        borderMatrix.setScale(1f, lensRect.height().coerceAtLeast(1f))
        borderMatrix.postTranslate(0f, lensRect.top)
        borderShader?.setLocalMatrix(borderMatrix)
        borderPaint.alpha = (255 * a).toInt()
        canvas.drawRoundRect(lensRect, radius, radius, borderPaint)
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun drawAgslLens(canvas: Canvas, rect: RectF, radius: Float, alpha: Float): Boolean {
        val container = itemsContainer ?: return false
        if (!shaderInitAttempted) {
            shaderInitAttempted = true
            lensShader = try {
                RuntimeShader(AGSL_LIQUID_LENS)
            } catch (_: Exception) {
                null
            }
        }
        val shader = lensShader ?: return false

        val node = contentNode ?: RenderNode("LiquidGlassLensContent").also { contentNode = it }
        isCapturingContent = true
        try {
            node.setPosition(0, 0, width, height)
            val rc = node.beginRecording(width, height)
            try {
                rc.translate(container.left.toFloat(), container.top.toFloat())
                container.draw(rc)
            } finally {
                node.endRecording()
            }

            shader.setFloatUniform("lensRect", rect.left, rect.top, rect.right, rect.bottom)
            shader.setFloatUniform("lensRadius", radius)
            shader.setFloatUniform("strength", alpha)
            node.setRenderEffect(RenderEffect.createRuntimeShaderEffect(shader, "content"))

            val save = canvas.save()
            lensPath.reset()
            lensPath.addRoundRect(rect, radius, radius, Path.Direction.CW)
            canvas.clipPath(lensPath)
            canvas.drawRenderNode(node)
            canvas.restoreToCount(save)
            return true
        } catch (_: Exception) {
            return false
        } finally {
            isCapturingContent = false
        }
    }

    companion object {
        // Convex liquid-glass magnification + edge refraction shader (API 33+)
        private const val AGSL_LIQUID_LENS = """
            uniform shader content;
            uniform float4 lensRect;
            uniform float lensRadius;
            uniform float strength;

            half4 main(float2 fragCoord) {
                float2 center = (lensRect.xy + lensRect.zw) * 0.5;
                float2 halfSize = max((lensRect.zw - lensRect.xy) * 0.5, float2(1.0));
                float2 p = fragCoord - center;

                // Signed distance to rounded capsule
                float2 q = abs(p) - (halfSize - float2(lensRadius));
                float sd = length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - lensRadius;
                if (sd > 0.5) return half4(0.0);

                // Normalized radial factor (0 at center, 1 at rim)
                float2 normP = p / halfSize;
                float r2 = clamp(dot(normP, normP), 0.0, 1.0);

                // Subtle center magnification + stronger rim bend (liquid droplet refraction)
                float refractFactor = (0.08 + 0.18 * r2 * r2) * strength;
                float2 sampleCoord = center + p * (1.0 - refractFactor);

                // Slight chromatic dispersion near the glass rim
                float chroma = 2.2 * r2 * r2 * strength;
                half rCol = content.eval(sampleCoord + normP * chroma).r;
                half gCol = content.eval(sampleCoord).g;
                half bCol = content.eval(sampleCoord - normP * chroma).b;
                half aCol = content.eval(sampleCoord).a;

                half3 glassTint = half3(1.0, 1.0, 1.0);
                float edgeGlow = smoothstep(-lensRadius * 0.35, 0.0, sd) * 0.22 * strength;
                half3 outRgb = mix(half3(rCol, gCol, bCol), glassTint, 0.12 * strength) + glassTint * edgeGlow;
                return half4(clamp(outRgb, 0.0, 1.0), clamp(aCol + 0.16 * strength, 0.0, 1.0));
            }
        """
    }
}
