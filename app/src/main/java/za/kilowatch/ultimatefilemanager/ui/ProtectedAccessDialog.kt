package za.kilowatch.ultimatefilemanager.ui

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.view.LayoutInflater
import android.view.View
import android.widget.TextView
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.storage.RootShellWrapper
import za.kilowatch.ultimatefilemanager.storage.SafTreeManager
import za.kilowatch.ultimatefilemanager.ui.elevated.ElevatedAccessActivity
import za.kilowatch.ultimatefilemanager.util.DeviceUtils

/**
 * UFMStandard glassmorphic dialogs (Mobile + Android TV 3-state focus) for protected data folder
 * permission guidance and built-in editor save-back failure recovery.
 */
object ProtectedAccessDialog {

    fun showPermissionGuidance(
        activity: Activity,
        path: String,
        wasRevoked: Boolean = false,
        romRestricted: Boolean = false,
        onRequestSaf: (() -> Unit)? = null
    ): androidx.appcompat.app.AlertDialog? {
        if (activity.isFinishing || activity.isDestroyed) return null
        val isTv = DeviceUtils.isTvDevice(activity)
        val layoutRes = if (isTv) R.layout.dialog_protected_access_tv else R.layout.dialog_protected_access
        val view = LayoutInflater.from(activity).inflate(layoutRes, null)

        val isRootPath = RootShellWrapper.isRootPath(path)
        val txtMessage = view.findViewById<TextView>(R.id.txtMessage)
        val btnPrimary = view.findViewById<MaterialButton>(R.id.btnPrimaryAction)
        val btnSecondary = view.findViewById<MaterialButton>(R.id.btnSecondaryAction)
        val btnDismiss = view.findViewById<MaterialButton>(R.id.btnDismiss)

        // Avoid infinite SAF loop on Android 14+ where DocumentsUI blocks Android/data grants,
        // and omit SAF on ROMs (e.g. Android TV) that have no ACTION_OPEN_DOCUMENT_TREE handler.
        val canOfferSaf = onRequestSaf != null &&
            Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
            SafTreeManager.isDocumentTreePickerAvailable(activity)

        if (isRootPath || romRestricted) {
            txtMessage.setText(
                if (isRootPath) R.string.protected_access_dialog_desc_root
                else R.string.protected_access_dialog_desc_rom_restricted
            )
            btnPrimary.setText(R.string.protected_access_btn_root)
            btnSecondary.visibility = if (!isRootPath && canOfferSaf) View.VISIBLE else View.GONE
        } else {
            txtMessage.setText(
                if (wasRevoked) R.string.protected_access_dialog_desc_revoked
                else R.string.protected_access_dialog_desc_data
            )
            btnPrimary.setText(R.string.protected_access_btn_elevated)
            btnSecondary.visibility = if (canOfferSaf) View.VISIBLE else View.GONE
        }

        val dialog = MaterialAlertDialogBuilder(activity, R.style.UFM_Dialog)
            .setView(view)
            .setCancelable(true)
            .create()

        btnPrimary.setOnClickListener {
            dialog.dismiss()
            if (isRootPath || romRestricted) {
                try {
                    activity.startActivity(Intent(activity, za.kilowatch.ultimatefilemanager.settings.SettingsActivity::class.java))
                } catch (_: Exception) {
                }
            } else {
                activity.startActivity(Intent(activity, ElevatedAccessActivity::class.java))
            }
        }

        btnSecondary.setOnClickListener {
            dialog.dismiss()
            onRequestSaf?.invoke()
        }

        btnDismiss.setOnClickListener {
            dialog.dismiss()
        }

        dialog.show()
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        if (isTv) {
            btnPrimary.requestFocus()
        }
        return dialog
    }

    fun showSaveBackError(
        activity: Activity,
        reason: String,
        onRetry: () -> Unit,
        onReauthorize: () -> Unit,
        onSaveAs: () -> Unit
    ): androidx.appcompat.app.AlertDialog? {
        if (activity.isFinishing || activity.isDestroyed) return null
        val isTv = DeviceUtils.isTvDevice(activity)
        val layoutRes = if (isTv) R.layout.dialog_protected_save_error_tv else R.layout.dialog_protected_save_error
        val view = LayoutInflater.from(activity).inflate(layoutRes, null)

        val txtMessage = view.findViewById<TextView>(R.id.txtMessage)
        val btnRetry = view.findViewById<MaterialButton>(R.id.btnRetrySave)
        val btnReauth = view.findViewById<MaterialButton>(R.id.btnReauthorize)
        val btnSaveAs = view.findViewById<MaterialButton>(R.id.btnSaveAs)
        val btnCancel = view.findViewById<MaterialButton>(R.id.btnCancel)

        txtMessage.text = activity.getString(R.string.protected_save_error_desc, reason)

        val dialog = MaterialAlertDialogBuilder(activity, R.style.UFM_Dialog)
            .setView(view)
            .setCancelable(true)
            .create()

        btnRetry.setOnClickListener {
            dialog.dismiss()
            onRetry()
        }
        btnReauth.setOnClickListener {
            dialog.dismiss()
            onReauthorize()
        }
        btnSaveAs.setOnClickListener {
            dialog.dismiss()
            onSaveAs()
        }
        btnCancel.setOnClickListener {
            dialog.dismiss()
        }

        dialog.show()
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        if (isTv) {
            btnRetry.requestFocus()
        }
        return dialog
    }
}
