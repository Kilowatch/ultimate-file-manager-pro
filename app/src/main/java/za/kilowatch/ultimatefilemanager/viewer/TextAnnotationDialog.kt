package za.kilowatch.ultimatefilemanager.viewer

import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.LayoutInflater
import android.view.WindowManager
import android.widget.EditText
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.widget.doAfterTextChanged
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputLayout
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.util.DeviceUtils

/**
 * UFMStandard dialog for adding or editing a [TextAnnotation] string (Mobile & Android TV).
 */
object TextAnnotationDialog {

    fun show(
        activity: AppCompatActivity,
        initialText: String = "",
        isEdit: Boolean = false,
        onConfirmed: (String) -> Unit
    ) {
        if (activity.isFinishing || activity.isDestroyed) return
        val isTv = DeviceUtils.isTvDevice(activity)
        val layoutRes = if (isTv) R.layout.dialog_text_annotation_tv else R.layout.dialog_text_annotation
        val view = LayoutInflater.from(activity).inflate(layoutRes, null)

        view.findViewById<TextView>(R.id.txtDialogTitle)?.setText(
            if (isEdit) R.string.text_annot_dialog_edit_title else R.string.text_annot_dialog_add_title
        )
        val inputLayout = view.findViewById<TextInputLayout>(R.id.tilAnnotationText)
        val input = view.findViewById<EditText>(R.id.edtAnnotationText)
        input?.setText(initialText)
        input?.setSelection(initialText.length)
        input?.doAfterTextChanged { inputLayout?.error = null }

        val dialog = MaterialAlertDialogBuilder(activity, R.style.UFM_Dialog)
            .setView(view)
            .setCancelable(true)
            .create()

        view.findViewById<android.view.View>(R.id.btnConfirmText)?.setOnClickListener {
            val entered = input?.text?.toString()?.trim().orEmpty()
            if (!TextAnnotationMath.isValidText(entered)) {
                inputLayout?.error = activity.getString(R.string.text_annot_empty_error)
                return@setOnClickListener
            }
            dialog.dismiss()
            onConfirmed(entered)
        }
        view.findViewById<android.view.View>(R.id.btnCancelText)?.setOnClickListener {
            dialog.dismiss()
        }

        dialog.show()
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        input?.requestFocus()
    }
}
