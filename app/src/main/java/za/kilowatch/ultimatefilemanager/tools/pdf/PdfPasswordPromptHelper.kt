package za.kilowatch.ultimatefilemanager.tools.pdf

import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.util.DeviceUtils
import java.io.File
import kotlin.coroutines.resume

/**
 * Shared UFMStandard encrypted-PDF password prompt helper for all PDF tools.
 *
 * Returns:
 * - `""` if [file] is not password-protected (opens with empty password),
 * - verified non-empty password string if the user entered the correct password,
 * - `null` if the user cancelled or the activity is finishing.
 */
object PdfPasswordPromptHelper {

    suspend fun resolvePasswordIfNeeded(
        activity: AppCompatActivity,
        file: File
    ): String? {
        val needsPassword = withContext(Dispatchers.IO) {
            PDFBoxResourceLoader.init(activity.applicationContext)
            try {
                PDDocument.load(file).use { false }
            } catch (_: InvalidPasswordException) {
                true
            } catch (_: Exception) {
                false
            }
        }
        if (!needsPassword) return ""

        var errorMsg: String? = null
        while (true) {
            if (activity.isFinishing || activity.isDestroyed) return null
            val entered = showPasswordDialog(activity, file.name, errorMsg) ?: return null
            val valid = withContext(Dispatchers.IO) {
                try {
                    PDDocument.load(file, entered).use { true }
                } catch (_: InvalidPasswordException) {
                    false
                } catch (_: Exception) {
                    false
                }
            }
            if (valid) return entered
            errorMsg = activity.getString(R.string.tool_password_wrong)
        }
    }

    private suspend fun showPasswordDialog(
        activity: AppCompatActivity,
        fileName: String,
        errorMessage: String?
    ): String? = withContext(Dispatchers.Main) {
        if (activity.isFinishing || activity.isDestroyed) return@withContext null
        suspendCancellableCoroutine { cont ->
            val isTv = DeviceUtils.isTvDevice(activity)
            val layoutRes = if (isTv) R.layout.dialog_pdf_password_tv else R.layout.dialog_pdf_password
            val view = LayoutInflater.from(activity).inflate(layoutRes, null)
            val tilPwd = view.findViewById<TextInputLayout>(R.id.tilPdfPwd)
            val edtPwd = view.findViewById<TextInputEditText>(R.id.edtPdfPwd)
            val btnConfirm = view.findViewById<android.view.View>(R.id.btnPdfPwdConfirm)
            val btnCancel = view.findViewById<android.view.View>(R.id.btnPdfPwdCancel)

            tilPwd.error = errorMessage
            view.findViewById<android.widget.TextView>(R.id.txtPdfPwdSubtitle)?.text =
                "${activity.getString(R.string.pdf_password_dialog_subtitle)}\n($fileName)"

            val dialog = MaterialAlertDialogBuilder(activity, R.style.UFM_Dialog)
                .setView(view)
                .setCancelable(true)
                .create()

            var resumed = false
            fun finishWith(value: String?) {
                if (!resumed && cont.isActive) {
                    resumed = true
                    cont.resume(value)
                }
            }

            btnConfirm.setOnClickListener {
                val pwd = edtPwd.text?.toString() ?: ""
                if (pwd.isEmpty()) {
                    tilPwd.error = activity.getString(R.string.tool_password_prompt_hint)
                    return@setOnClickListener
                }
                finishWith(pwd)
                dialog.dismiss()
            }
            btnCancel.setOnClickListener {
                finishWith(null)
                dialog.dismiss()
            }
            dialog.setOnCancelListener { finishWith(null) }
            dialog.setOnDismissListener { finishWith(null) }

            cont.invokeOnCancellation {
                activity.runOnUiThread {
                    if (dialog.isShowing) dialog.dismiss()
                }
            }

            dialog.show()
            dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            if (isTv) {
                val widthPx = (650 * activity.resources.displayMetrics.density).toInt()
                dialog.window?.setLayout(widthPx, ViewGroup.LayoutParams.WRAP_CONTENT)
                edtPwd.requestFocus()
            }
        }
    }
}
