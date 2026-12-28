package za.kilowatch.ultimatefilemanager.viewer.swipecleaner

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.LayoutInflater
import android.widget.LinearLayout
import android.widget.TextView
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import za.kilowatch.ultimatefilemanager.R

/**
 * UFMStandard glass dialogs for Swipe Cleaner Mode:
 * 1. Detailed How-To Guide (explicitly stating normal viewer/slideshow controls are disabled)
 * 2. Pending-deletion exit guard dialog (Review / Discard / Cancel)
 */
object SwipeCleanerGuideDialog {

    fun showGuide(context: Context, onDismissed: (() -> Unit)? = null) {
        val view = LayoutInflater.from(context).inflate(R.layout.dialog_swipe_cleaner_guide, null)
        val dialog = MaterialAlertDialogBuilder(context, R.style.UFM_Dialog)
            .setView(view)
            .create()
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        view.findViewById<MaterialButton>(R.id.btnGuideGotIt).setOnClickListener {
            dialog.dismiss()
        }
        dialog.setOnDismissListener { onDismissed?.invoke() }
        dialog.show()
    }

    fun showPendingDeleteGuardDialog(
        context: Context,
        queuedCount: Int,
        onReview: () -> Unit,
        onDiscard: () -> Unit,
        onCancel: (() -> Unit)? = null
    ) {
        val dp = context.resources.displayMetrics.density
        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_dialog_glass)
            val pad = (22 * dp).toInt()
            setPadding(pad, pad, pad, pad)
        }

        val titleView = TextView(context).apply {
            text = context.getString(R.string.swipe_cleaner_exit_guard_title)
            setTextColor(context.getColor(R.color.mobile_text_primary))
            textSize = 18f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
        }
        val msgView = TextView(context).apply {
            text = context.getString(R.string.swipe_cleaner_exit_guard_msg, queuedCount)
            setTextColor(context.getColor(R.color.mobile_text_secondary))
            textSize = 14f
            setLineSpacing(0f, 1.3f)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = (8 * dp).toInt()
                bottomMargin = (20 * dp).toInt()
            }
        }

        val dialog = MaterialAlertDialogBuilder(context, R.style.UFM_Dialog)
            .setView(container)
            .create()
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        val btnReview = MaterialButton(context, null, com.google.android.material.R.attr.materialButtonStyle).apply {
            text = context.getString(R.string.swipe_cleaner_exit_guard_review, queuedCount)
            isAllCaps = false
            setTextColor(Color.WHITE)
            backgroundTintList = android.content.res.ColorStateList.valueOf(0xFFD32F2F.toInt())
            cornerRadius = (12 * dp).toInt()
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                (48 * dp).toInt()
            )
            setOnClickListener {
                dialog.dismiss()
                onReview()
            }
        }

        val btnDiscard = MaterialButton(context, null, android.R.attr.borderlessButtonStyle).apply {
            text = context.getString(R.string.swipe_cleaner_exit_guard_discard)
            isAllCaps = false
            setTextColor(context.getColor(R.color.mobile_text_primary))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                (44 * dp).toInt()
            ).apply {
                topMargin = (6 * dp).toInt()
            }
            setOnClickListener {
                dialog.dismiss()
                onDiscard()
            }
        }

        val btnCancel = MaterialButton(context, null, android.R.attr.borderlessButtonStyle).apply {
            text = context.getString(R.string.cancel)
            isAllCaps = false
            setTextColor(context.getColor(R.color.mobile_text_secondary))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                (44 * dp).toInt()
            )
            setOnClickListener {
                dialog.dismiss()
                onCancel?.invoke()
            }
        }

        container.addView(titleView)
        container.addView(msgView)
        container.addView(btnReview)
        container.addView(btnDiscard)
        container.addView(btnCancel)

        dialog.setOnCancelListener { onCancel?.invoke() }
        dialog.show()
    }
}
