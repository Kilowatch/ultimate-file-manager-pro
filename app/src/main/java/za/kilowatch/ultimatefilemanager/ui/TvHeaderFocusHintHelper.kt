package za.kilowatch.ultimatefilemanager.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.PopupWindow
import android.widget.TextView
import za.kilowatch.ultimatefilemanager.R

/**
 * Displays a non-jumping, frosted-glass floating label pill anchored directly below any focused
 * icon-only button in the normal Android TV top header. Automatically updates as focus moves
 * between attached header icons and dismisses cleanly when focus leaves the header.
 */
class TvHeaderFocusHintHelper(private val context: Context) {

    private var popup: PopupWindow? = null
    private var hintTextView: TextView? = null
    private var currentAnchor: View? = null

    fun attachAll(vararg views: View?) {
        views.filterNotNull().forEach { view ->
            attach(view) { view.contentDescription }
        }
    }

    fun attach(anchorView: View, labelProvider: () -> CharSequence?) {
        val existingListener = anchorView.onFocusChangeListener
        anchorView.setOnFocusChangeListener { v, hasFocus ->
            existingListener?.onFocusChange(v, hasFocus)
            if (hasFocus) {
                val label = labelProvider()?.toString()?.trim()
                if (!label.isNullOrEmpty()) {
                    showFor(v, label)
                } else {
                    dismiss()
                }
            } else if (currentAnchor === v) {
                // Post dismiss so if focus moved directly to another attached header icon,
                // showFor() on the new anchor takes over without flicker.
                v.post {
                    if (currentAnchor === v && !v.hasFocus()) {
                        dismiss()
                    }
                }
            }
        }
    }

    private fun showFor(anchor: View, label: String) {
        if (!anchor.isAttachedToWindow || anchor.windowToken == null) return
        val activity = findActivity(anchor.context)
        if (activity != null && (activity.isFinishing || activity.isDestroyed)) return

        val tv = hintTextView ?: (LayoutInflater.from(context)
            .inflate(R.layout.layout_tv_header_focus_hint, null) as TextView).also {
            hintTextView = it
        }
        tv.text = label
        tv.measure(
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )

        val pw = popup ?: PopupWindow(
            tv,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            false
        ).apply {
            isFocusable = false
            isTouchable = false
            isOutsideTouchable = false
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            popup = this
        }

        val density = context.resources.displayMetrics.density
        val yOff = (6 * density).toInt()
        val popupWidth = tv.measuredWidth
        val screenWidth = context.resources.displayMetrics.widthPixels
        val marginPx = (12 * density).toInt()

        val loc = IntArray(2)
        anchor.getLocationOnScreen(loc)
        val idealLeft = loc[0] + (anchor.width - popupWidth) / 2
        val clampedLeft = idealLeft.coerceIn(marginPx, (screenWidth - popupWidth - marginPx).coerceAtLeast(marginPx))
        val xOff = clampedLeft - loc[0]

        currentAnchor = anchor
        try {
            if (pw.isShowing) {
                pw.dismiss()
            }
            pw.showAsDropDown(anchor, xOff, yOff)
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

    private fun findActivity(ctx: Context): Activity? {
        var c: Context? = ctx
        while (c is ContextWrapper) {
            if (c is Activity) return c
            c = c.baseContext
        }
        return null
    }
}
