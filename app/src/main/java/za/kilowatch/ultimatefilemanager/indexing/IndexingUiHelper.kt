package za.kilowatch.ultimatefilemanager.indexing

import android.app.Activity
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.LayoutInflater
import android.widget.TextView
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder

import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.settings.ColorblindPalette
import za.kilowatch.ultimatefilemanager.util.DeviceUtils

/**
 * Shared UI helper for indexing dialogs.
 * Used by StorageBrowserActivity and future SearchActivity integration.
 */
object IndexingUiHelper {

    fun showIndexingOfferDialog(
        activity: Activity,
        storageLabel: String,
        storageId: String,
        onIndexNow: () -> Unit,
        onNotNow: () -> Unit
    ) {
        val isTv = DeviceUtils.isTvDevice(activity)
        val layoutRes = if (isTv) R.layout.dialog_indexing_offer_tv else R.layout.dialog_indexing_offer
        val dialogView = LayoutInflater.from(activity).inflate(layoutRes, null)
        val txtStorage = dialogView.findViewById<TextView>(R.id.txtStorageLabel)
        txtStorage.text = storageLabel

        val btnIndexNow = dialogView.findViewById<android.view.View>(R.id.btnIndexNow)
        val btnNotNow = dialogView.findViewById<android.view.View>(R.id.btnNotNow)

        val dialog = MaterialAlertDialogBuilder(activity, R.style.UFM_Dialog)
            .setView(dialogView)
            .create()

        btnIndexNow.setOnClickListener {
            dialog.dismiss()
            onIndexNow()
        }

        btnNotNow.setOnClickListener {
            dialog.dismiss()
            IndexingRepository.getInstance(activity).setUserDeclinedIndexing(storageId)
            showIndexingReminderDialog(activity, onNotNow)
        }

        dialog.show()
        dialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))
        if (isTv) btnIndexNow.requestFocus()
    }

    fun showIndexingProgressDialog(
        activity: Activity,
        storageLabel: String,
        storageId: String,
        storagePath: String,
        storageType: String,
        onComplete: () -> Unit,
        onCancel: () -> Unit
    ) {
        val isTv = DeviceUtils.isTvDevice(activity)
        val dialogView = LayoutInflater.from(activity).inflate(
            if (isTv) R.layout.dialog_indexing_progress_tv else R.layout.dialog_indexing_progress,
            null
        )

        val dialog = MaterialAlertDialogBuilder(activity, R.style.UFM_Dialog)
            .setView(dialogView)
            .setCancelable(false)
            .create()

        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        val txtProgressStats = dialogView.findViewById<TextView>(R.id.txtProgressStats)
        val btnRunBackground = dialogView.findViewById<MaterialButton>(R.id.btnRunBackground)
        val btnCancel = dialogView.findViewById<MaterialButton>(R.id.btnCancel)

        val indexingManager = IndexingManager.getInstance(activity)

        btnCancel.setOnClickListener {
            indexingManager.stopIndexing()
            dialog.dismiss()
            onCancel()
        }

        btnRunBackground.setOnClickListener {
            dialog.dismiss()
            onComplete()
        }

        dialog.show()
        if (isTv) btnCancel.requestFocus()

        indexingManager.startBackgroundIndexing(
            storageId = storageId,
            storagePath = storagePath,
            storageType = storageType,
            onProgress = { current, _ ->
                activity.runOnUiThread {
                    if (!activity.isFinishing && !activity.isDestroyed && dialog.isShowing) {
                        txtProgressStats.text = "Indexed $current Files"
                    }
                }
            },
            onComplete = {
                activity.runOnUiThread {
                    if (!activity.isFinishing && !activity.isDestroyed && dialog.isShowing) {
                        dialog.dismiss()
                        onComplete()
                    }
                }
            },
            onError = { e ->
                activity.runOnUiThread {
                    if (!activity.isFinishing && !activity.isDestroyed && dialog.isShowing) {
                        txtProgressStats.text = "Error: ${e.message}"
                        // Two different reds (the TV red is #FF5252, status_error
                        // resolves to ufm_denied), so they keep their own levers.
                        val errColor = if (isTv) ColorblindPalette.tvErrorRed(activity)
                                       else ColorblindPalette.denied(activity)
                        txtProgressStats.setTextColor(errColor)
                        btnRunBackground.setText(R.string.continue_anyway)
                    }
                }
            }
        )
    }

    fun showDeletionProgressDialog(
        activity: Activity,
        folderName: String,
        isIndexing: Boolean = true
    ): androidx.appcompat.app.AlertDialog {
        val isTv = DeviceUtils.isTvDevice(activity)
        val dialogView = LayoutInflater.from(activity).inflate(
            if (isTv) R.layout.dialog_deletion_progress_tv else R.layout.dialog_deletion_progress,
            null
        )

        val txtDescription = dialogView.findViewById<TextView>(R.id.txtDescription)
        if (folderName.isNotEmpty()) {
            if (isIndexing) {
                txtDescription.text = activity.getString(R.string.deleting_folder_progress, folderName)
            } else {
                txtDescription.text = activity.getString(R.string.deleting_folder_only_progress, folderName)
            }
        } else {
            if (isIndexing) {
                txtDescription.setText(R.string.cleaning_up_index)
            } else {
                txtDescription.setText(R.string.deleting_items_progress)
            }
        }

        val dialog = MaterialAlertDialogBuilder(activity, R.style.UFM_Dialog)
            .setView(dialogView)
            .setCancelable(false)
            .create()

        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        dialog.show()
        return dialog
    }

    fun showIndexingReminderDialog(activity: Activity, onDismiss: () -> Unit) {
        val isTv = DeviceUtils.isTvDevice(activity)
        val layoutRes = if (isTv) R.layout.dialog_indexing_reminder_tv else R.layout.dialog_indexing_reminder
        val dialogView = LayoutInflater.from(activity).inflate(layoutRes, null)
        val btnOk = dialogView.findViewById<android.view.View>(R.id.btnOk)

        val dialog = MaterialAlertDialogBuilder(activity, R.style.UFM_Dialog)
            .setView(dialogView)
            .setOnCancelListener { onDismiss() }
            .create()

        btnOk.setOnClickListener {
            dialog.dismiss()
            onDismiss()
        }

        dialog.show()
        dialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))
        if (isTv) btnOk.requestFocus()
    }
}
