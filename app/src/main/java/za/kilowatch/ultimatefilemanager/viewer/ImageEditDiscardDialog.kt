package za.kilowatch.ultimatefilemanager.viewer

import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.LayoutInflater
import android.view.View
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.util.DeviceUtils

/**
 * UFMStandard confirmation dialog shown when cancelling or pressing Back inside an active
 * image editing tool (Draw, Crop, Text) with uncommitted session changes.
 */
object ImageEditDiscardDialog {

    fun show(
        activity: AppCompatActivity,
        onDiscard: () -> Unit
    ) {
        val isTv = DeviceUtils.isTvDevice(activity)
        val layoutRes = if (isTv) R.layout.dialog_discard_tool_edits_tv else R.layout.dialog_discard_tool_edits
        val view = LayoutInflater.from(activity).inflate(layoutRes, null)

        val dialog = MaterialAlertDialogBuilder(activity, R.style.UFM_Dialog)
            .setView(view)
            .create()

        val btnDiscard = view.findViewById<View>(R.id.btnDiscardConfirm)
        val btnKeep = view.findViewById<View>(R.id.btnDiscardCancel)

        btnDiscard?.setOnClickListener {
            dialog.dismiss()
            onDiscard()
        }
        btnKeep?.setOnClickListener {
            dialog.dismiss()
        }

        if (activity.isFinishing || activity.isDestroyed) return
        dialog.show()
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        if (isTv) {
            btnKeep?.requestFocus()
        }
    }
}
