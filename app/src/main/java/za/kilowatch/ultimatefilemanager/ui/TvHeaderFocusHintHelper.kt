package za.kilowatch.ultimatefilemanager.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.WindowManager
import android.widget.PopupWindow
import android.widget.TextView
import java.util.WeakHashMap
import za.kilowatch.ultimatefilemanager.R

/**
 * Displays a non-jumping, frosted-glass floating label pill anchored relative to any focused
 * icon-only button on Android TV. Automatically updates as focus moves between attached icons
 * and dismisses cleanly when focus leaves or the feature is disabled.
 */
class TvHeaderFocusHintHelper(
    private val context: Context,
    private val isEnabledProvider: () -> Boolean = { true }
) {

    enum class HintPlacement {
        BELOW,
        ABOVE,
        RIGHT
    }

    private data class HintConfig(
        val labelProvider: () -> CharSequence?,
        val placementProvider: (View) -> HintPlacement
    )

    private var popup: PopupWindow? = null
    private var hintTextView: TextView? = null
    private var currentAnchor: View? = null
    private val attachedConfigs = WeakHashMap<View, HintConfig>()

    fun attachAll(vararg views: View?) {
        views.filterNotNull().forEach { view ->
            attach(view) { view.contentDescription }
        }
    }

    fun attach(
        anchorView: View,
        placementProvider: (View) -> HintPlacement = { HintPlacement.BELOW },
        labelProvider: () -> CharSequence?
    ) {
        val config = HintConfig(labelProvider, placementProvider)
        if (attachedConfigs.containsKey(anchorView)) {
            attachedConfigs[anchorView] = config
            return
        }
        attachedConfigs[anchorView] = config
        val existingListener = anchorView.onFocusChangeListener
        anchorView.setOnFocusChangeListener { v, hasFocus ->
            existingListener?.onFocusChange(v, hasFocus)
            if (hasFocus) {
                if (!isEnabledProvider()) {
                    dismiss()
                    return@setOnFocusChangeListener
                }
                val currentConfig = attachedConfigs[v] ?: return@setOnFocusChangeListener
                val label = currentConfig.labelProvider()?.toString()?.trim()
                if (!label.isNullOrEmpty()) {
                    showFor(v, label, currentConfig.placementProvider(v))
                } else {
                    dismiss()
                }
            } else if (currentAnchor === v) {
                // Post dismiss so if focus moved directly to another attached icon,
                // showFor() on the new anchor takes over without flicker.
                v.post {
                    if (currentAnchor === v && !v.hasFocus()) {
                        dismiss()
                    }
                }
            }
        }
    }

    /**
     * Re-evaluates the label, placement, and enabled state for the currently focused anchor view.
     */
    fun refreshCurrent() {
        refreshForView(currentAnchor)
    }

    /**
     * Shows or refreshes the pill for the provided view if it is attached to this helper and focused.
     */
    fun refreshForView(view: View?) {
        val anchor = view ?: run {
            dismiss()
            return
        }
        if (!anchor.isAttachedToWindow || !anchor.hasFocus() || anchor.visibility != View.VISIBLE) {
            dismiss()
            return
        }
        if (!isEnabledProvider()) {
            dismiss()
            return
        }
        val config = attachedConfigs[anchor] ?: run {
            if (currentAnchor === anchor) dismiss()
            return
        }
        val label = config.labelProvider()?.toString()?.trim()
        if (!label.isNullOrEmpty()) {
            showFor(anchor, label, config.placementProvider(anchor))
        } else {
            dismiss()
        }
    }

    private fun showFor(anchor: View, label: String, placement: HintPlacement) {
        if (!isEnabledProvider()) {
            dismiss()
            return
        }
        if (!anchor.isAttachedToWindow || anchor.windowToken == null || anchor.visibility != View.VISIBLE) return
        val activity = findActivity(anchor.context)
        if (activity != null && (activity.isFinishing || activity.isDestroyed)) return
        if (anchor.width == 0 || anchor.height == 0) {
            anchor.post {
                if (anchor.hasFocus() && anchor.isAttachedToWindow && anchor.width > 0 && anchor.height > 0) {
                    refreshForView(anchor)
                }
            }
            return
        }

        val density = context.resources.displayMetrics.density
        val gapPx = (6 * density).toInt()
        val sideGapPx = (8 * density).toInt()
        val marginPx = (12 * density).toInt()
        val screenWidth = context.resources.displayMetrics.widthPixels
        val screenHeight = context.resources.displayMetrics.heightPixels
        val maxPopupWidth = (screenWidth - marginPx * 2).coerceAtLeast(1)

        val tv = hintTextView ?: (LayoutInflater.from(context)
            .inflate(R.layout.layout_tv_header_focus_hint, null) as TextView).also {
            hintTextView = it
        }
        tv.text = label
        tv.measure(
            View.MeasureSpec.makeMeasureSpec(maxPopupWidth, View.MeasureSpec.AT_MOST),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )

        val popupWidth = tv.measuredWidth.coerceAtMost(maxPopupWidth)
        val popupHeight = tv.measuredHeight

        val pw = popup ?: PopupWindow(
            tv,
            popupWidth,
            popupHeight,
            false
        ).apply {
            isFocusable = false
            isTouchable = false
            isOutsideTouchable = false
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            popup = this
        }
        // Always update explicit dimensions so reused PopupWindow never retains a previous button's width.
        pw.width = popupWidth
        pw.height = popupHeight

        val loc = IntArray(2)
        anchor.getLocationOnScreen(loc)

        val (idealLeft, idealTop) = when (placement) {
            HintPlacement.BELOW -> (loc[0] + (anchor.width - popupWidth) / 2) to (loc[1] + anchor.height + gapPx)
            HintPlacement.ABOVE -> (loc[0] + (anchor.width - popupWidth) / 2) to (loc[1] - popupHeight - gapPx)
            HintPlacement.RIGHT -> (loc[0] + anchor.width + sideGapPx) to (loc[1] + (anchor.height - popupHeight) / 2)
        }

        val maxLeft = (screenWidth - popupWidth - marginPx).coerceAtLeast(marginPx)
        val maxTop = (screenHeight - popupHeight - marginPx).coerceAtLeast(marginPx)
        val clampedLeft = idealLeft.coerceIn(marginPx, maxLeft)
        val clampedTop = idealTop.coerceIn(marginPx, maxTop)

        currentAnchor = anchor
        try {
            if (pw.isShowing) {
                pw.update(clampedLeft, clampedTop, popupWidth, popupHeight)
            } else {
                pw.showAtLocation(anchor.rootView, Gravity.NO_GRAVITY, clampedLeft, clampedTop)
            }
            tv.requestLayout()
        } catch (_: WindowManager.BadTokenException) {
            currentAnchor = null
        } catch (_: IllegalArgumentException) {
            currentAnchor = null
        }
    }

    fun dismiss() {
        currentAnchor = null
        try {
            if (popup?.isShowing == true) {
                popup?.dismiss()
            }
        } catch (_: IllegalArgumentException) {
            // Safe cleanup if window was already detached
        } catch (_: WindowManager.BadTokenException) {
            // Safe cleanup if window token is no longer valid
        }
    }

    /**
     * Dismisses any visible popup and clears cached references when the host Activity is destroyed.
     */
    fun release() {
        dismiss()
        attachedConfigs.clear()
        popup = null
        hintTextView = null
    }

    private fun findActivity(ctx: Context): Activity? {
        var c: Context? = ctx
        while (c is ContextWrapper) {
            if (c is Activity) return c
            c = c.baseContext
        }
        return null
    }
}
