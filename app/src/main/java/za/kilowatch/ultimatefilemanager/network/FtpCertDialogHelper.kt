package za.kilowatch.ultimatefilemanager.network

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.LayoutInflater
import android.view.View
import android.widget.TextView
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.util.DeviceUtils

/**
 * Shared glass dialog for reviewing and trusting untrusted/self-signed or changed
 * FTPS/FTPES server certificates. Safe to invoke from Activities and Fragments
 * (zero Activity casts).
 */
object FtpCertDialogHelper {

    fun show(
        context: Context,
        certInfo: FtpCertInfo,
        onTrust: (fingerprint: String) -> Unit,
        onCancel: () -> Unit = {}
    ) {
        val isTv = DeviceUtils.isTvDevice(context)
        val layoutRes = if (isTv) R.layout.dialog_ftp_cert_tv else R.layout.dialog_ftp_cert
        val view = LayoutInflater.from(context).inflate(layoutRes, null)

        val txtTitle = view.findViewById<TextView>(R.id.txtTitle)
        val txtMismatchWarning = view.findViewById<TextView>(R.id.txtMismatchWarning)
        val txtMessage = view.findViewById<TextView>(R.id.txtMessage)
        val txtSubject = view.findViewById<TextView>(R.id.txtCertSubject)
        val txtIssuer = view.findViewById<TextView>(R.id.txtCertIssuer)
        val txtValidity = view.findViewById<TextView>(R.id.txtCertValidity)
        val lblExpected = view.findViewById<TextView>(R.id.lblExpectedFingerprint)
        val txtExpected = view.findViewById<TextView>(R.id.txtExpectedFingerprint)
        val txtFingerprint = view.findViewById<TextView>(R.id.txtCertFingerprint)
        val btnTrust = view.findViewById<MaterialButton>(R.id.btnTrust)
        val btnCancel = view.findViewById<MaterialButton>(R.id.btnCancel)

        if (certInfo.isMismatch) {
            txtTitle.setText(R.string.ftp_cert_dialog_mismatch_title)
            txtMismatchWarning.visibility = View.VISIBLE
            txtMessage.visibility = View.GONE
            if (!certInfo.expectedFingerprint.isNullOrBlank()) {
                lblExpected.visibility = View.VISIBLE
                txtExpected.visibility = View.VISIBLE
                txtExpected.text = formatFingerprint(certInfo.expectedFingerprint)
            } else {
                lblExpected.visibility = View.GONE
                txtExpected.visibility = View.GONE
            }
        } else {
            txtTitle.setText(R.string.ftp_cert_dialog_title)
            txtMismatchWarning.visibility = View.GONE
            txtMessage.visibility = View.VISIBLE
            lblExpected.visibility = View.GONE
            txtExpected.visibility = View.GONE
        }

        txtSubject.text = FtpTlsHelper.sanitizeDisplayText(certInfo.subject)
        txtIssuer.text = FtpTlsHelper.sanitizeDisplayText(certInfo.issuer)
        txtValidity.text = "${FtpTlsHelper.sanitizeDisplayText(certInfo.validFrom, 40)}  →  ${FtpTlsHelper.sanitizeDisplayText(certInfo.validTo, 40)}"
        txtFingerprint.text = formatFingerprint(certInfo.sha256Fingerprint)
        btnTrust.filterTouchesWhenObscured = true

        var handled = false
        val dialog = MaterialAlertDialogBuilder(context, R.style.UFM_Dialog)
            .setView(view)
            .setCancelable(true)
            .setOnCancelListener {
                if (!handled) {
                    handled = true
                    onCancel()
                }
            }
            .create()

        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        btnTrust.setOnClickListener {
            if (!handled) {
                handled = true
                dialog.dismiss()
                onTrust(certInfo.sha256Fingerprint)
            }
        }
        btnCancel.setOnClickListener {
            if (!handled) {
                handled = true
                dialog.dismiss()
                onCancel()
            }
        }

        if (context is android.app.Activity && (context.isFinishing || context.isDestroyed)) return
        dialog.show()
        if (isTv) {
            btnCancel.post { btnCancel.requestFocus() }
        }
    }

    private fun formatFingerprint(hex: String): String =
        hex.trim().removePrefix("SHA256:").removePrefix("sha256:").replace(":", "").uppercase().chunked(2).joinToString(":")
}
