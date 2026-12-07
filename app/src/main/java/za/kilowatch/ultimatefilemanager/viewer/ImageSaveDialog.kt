package za.kilowatch.ultimatefilemanager.viewer

import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.view.LayoutInflater
import android.view.View
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.util.DeviceUtils
import java.io.File

/**
 * UFMStandard dialogs for:
 * 1. Save Prompt ("Save as Copy", "Replace Original" + destructive confirmation, "Cancel")
 * 2. HEIC-unsupported JPG fallback warning (disables "Replace Original")
 * 3. Runtime HEIC encoder fallback prompt
 * 4. "Unsaved Changes" guard (Save / Discard / Cancel)
 */
object ImageSaveDialog {

    fun showSavePrompt(
        activity: AppCompatActivity,
        sourceFile: File,
        contentUriOverride: Uri?,
        isNetwork: Boolean,
        onSaveChosen: (mode: ImageSaveMode) -> Unit
    ) {
        // Offload disk, MediaCodecList, and SAF ContentResolver queries to Dispatchers.IO
        activity.lifecycleScope.launch {
            val (capability, copyName) = withContext(Dispatchers.IO) {
                val isRemoteOrReadOnly = ImageSaveHelper.isSourceReadOnlyOrRemote(
                    activity, sourceFile, isNetwork, contentUriOverride
                )
                val heicSupported = HeicEncoderHelper.isHeicEncodingSupported()
                val cap = ImageSaveLogic.evaluateSaveCapability(
                    sourceExt = sourceFile.extension,
                    heicEncodingSupported = heicSupported,
                    isRemoteOrReadOnly = isRemoteOrReadOnly
                )
                val preview = ImageSaveHelper.previewCopyFileName(
                    activity, sourceFile, cap.targetExtension, isRemoteOrReadOnly
                )
                cap to preview
            }
            if (activity.isFinishing || activity.isDestroyed) return@launch

            val isTv = DeviceUtils.isTvDevice(activity)
            val layoutRes = if (isTv) R.layout.dialog_image_save_prompt_tv else R.layout.dialog_image_save_prompt
            val view = LayoutInflater.from(activity).inflate(layoutRes, null)

            val txtWarning = view.findViewById<TextView>(R.id.txtSaveWarning)
            val txtCopyPreview = view.findViewById<TextView>(R.id.txtCopyPreview)
            val btnCopy = view.findViewById<MaterialButton>(R.id.btnSaveAsCopy)
            val btnReplace = view.findViewById<MaterialButton>(R.id.btnReplaceOriginal)
            val btnCancel = view.findViewById<MaterialButton>(R.id.btnCancelSave)

            txtCopyPreview.text = activity.getString(R.string.image_save_copy_preview, copyName)

            when {
                capability.isHeicFallbackToJpg -> {
                    txtWarning.text = activity.getString(R.string.image_save_heic_unsupported_warning)
                    txtWarning.visibility = View.VISIBLE
                    btnCopy.setText(R.string.image_save_as_jpg_copy)
                    btnReplace.visibility = View.GONE
                }
                capability.isRemoteOrReadOnly -> {
                    txtWarning.text = activity.getString(R.string.image_save_remote_readonly_notice)
                    txtWarning.visibility = View.VISIBLE
                    btnCopy.setText(R.string.image_save_as_local_copy)
                    btnReplace.visibility = View.GONE
                }
                capability.isRawSource -> {
                    btnCopy.setText(R.string.image_save_as_jpg_copy)
                    btnReplace.visibility = View.GONE
                }
                else -> {
                    btnCopy.setText(R.string.image_save_as_copy)
                    btnReplace.visibility = View.VISIBLE
                }
            }

            val dialog = MaterialAlertDialogBuilder(activity, R.style.UFM_Dialog)
                .setView(view)
                .setCancelable(true)
                .create()

            btnCopy.setOnClickListener {
                dialog.dismiss()
                onSaveChosen(ImageSaveMode.SAVE_AS_COPY)
            }

            btnReplace.setOnClickListener {
                dialog.dismiss()
                showReplaceConfirmation(activity, sourceFile.name) {
                    onSaveChosen(ImageSaveMode.REPLACE_ORIGINAL)
                }
            }

            btnCancel.setOnClickListener { dialog.dismiss() }

            dialog.show()
            dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            if (isTv) btnCopy.requestFocus()
        }
    }

    private fun showReplaceConfirmation(
        activity: AppCompatActivity,
        fileName: String,
        onConfirmed: () -> Unit
    ) {
        if (activity.isFinishing || activity.isDestroyed) return
        val isTv = DeviceUtils.isTvDevice(activity)
        val layoutRes = if (isTv) R.layout.dialog_image_save_prompt_tv else R.layout.dialog_image_save_prompt
        val view = LayoutInflater.from(activity).inflate(layoutRes, null)

        view.findViewById<TextView>(R.id.txtSaveTitle).setText(R.string.image_save_replace_confirm_title)
        view.findViewById<TextView>(R.id.txtSaveSubtitle).text =
            activity.getString(R.string.image_save_replace_confirm_message, fileName)
        view.findViewById<View>(R.id.txtSaveWarning).visibility = View.GONE
        view.findViewById<View>(R.id.txtCopyPreview).visibility = View.GONE

        val btnPrimary = view.findViewById<MaterialButton>(R.id.btnSaveAsCopy)
        val btnReplace = view.findViewById<MaterialButton>(R.id.btnReplaceOriginal)
        val btnCancel = view.findViewById<MaterialButton>(R.id.btnCancelSave)

        btnPrimary.visibility = View.GONE
        btnReplace.visibility = View.VISIBLE
        btnReplace.setText(R.string.image_save_replace_confirm_btn)

        val dialog = MaterialAlertDialogBuilder(activity, R.style.UFM_Dialog)
            .setView(view)
            .setCancelable(true)
            .create()

        btnReplace.setOnClickListener {
            dialog.dismiss()
            onConfirmed()
        }
        btnCancel.setOnClickListener { dialog.dismiss() }

        dialog.show()
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        if (isTv) btnCancel.requestFocus()
    }

    fun showHeicRuntimeFallbackPrompt(
        activity: AppCompatActivity,
        onSaveAsJpgCopy: () -> Unit
    ) {
        if (activity.isFinishing || activity.isDestroyed) return
        val isTv = DeviceUtils.isTvDevice(activity)
        val layoutRes = if (isTv) R.layout.dialog_image_save_prompt_tv else R.layout.dialog_image_save_prompt
        val view = LayoutInflater.from(activity).inflate(layoutRes, null)

        view.findViewById<TextView>(R.id.txtSaveTitle).setText(R.string.image_save_prompt_title)
        view.findViewById<TextView>(R.id.txtSaveSubtitle).visibility = View.GONE
        val txtWarning = view.findViewById<TextView>(R.id.txtSaveWarning)
        txtWarning.text = activity.getString(R.string.image_save_heic_runtime_fallback)
        txtWarning.visibility = View.VISIBLE
        view.findViewById<View>(R.id.txtCopyPreview).visibility = View.GONE

        val btnCopy = view.findViewById<MaterialButton>(R.id.btnSaveAsCopy)
        val btnReplace = view.findViewById<MaterialButton>(R.id.btnReplaceOriginal)
        val btnCancel = view.findViewById<MaterialButton>(R.id.btnCancelSave)

        btnCopy.setText(R.string.image_save_as_jpg_copy)
        btnReplace.visibility = View.GONE

        val dialog = MaterialAlertDialogBuilder(activity, R.style.UFM_Dialog)
            .setView(view)
            .setCancelable(true)
            .create()

        btnCopy.setOnClickListener {
            dialog.dismiss()
            onSaveAsJpgCopy()
        }
        btnCancel.setOnClickListener { dialog.dismiss() }

        dialog.show()
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        if (isTv) btnCopy.requestFocus()
    }

    fun showUnsavedChangesDialog(
        activity: AppCompatActivity,
        onSave: () -> Unit,
        onDiscard: () -> Unit
    ) {
        if (activity.isFinishing || activity.isDestroyed) return
        val isTv = DeviceUtils.isTvDevice(activity)
        val layoutRes = if (isTv) R.layout.dialog_image_save_prompt_tv else R.layout.dialog_image_save_prompt
        val view = LayoutInflater.from(activity).inflate(layoutRes, null)

        view.findViewById<TextView>(R.id.txtSaveTitle).setText(R.string.image_unsaved_title)
        view.findViewById<TextView>(R.id.txtSaveSubtitle).setText(R.string.image_unsaved_message)
        view.findViewById<View>(R.id.txtSaveWarning).visibility = View.GONE
        view.findViewById<View>(R.id.txtCopyPreview).visibility = View.GONE

        val btnSave = view.findViewById<MaterialButton>(R.id.btnSaveAsCopy)
        val btnDiscard = view.findViewById<MaterialButton>(R.id.btnReplaceOriginal)
        val btnCancel = view.findViewById<MaterialButton>(R.id.btnCancelSave)

        btnSave.setText(R.string.image_unsaved_save)
        btnDiscard.setText(R.string.image_unsaved_discard)
        btnDiscard.visibility = View.VISIBLE

        val dialog = MaterialAlertDialogBuilder(activity, R.style.UFM_Dialog)
            .setView(view)
            .setCancelable(true)
            .create()

        btnSave.setOnClickListener {
            dialog.dismiss()
            onSave()
        }
        btnDiscard.setOnClickListener {
            dialog.dismiss()
            onDiscard()
        }
        btnCancel.setOnClickListener { dialog.dismiss() }

        dialog.show()
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        if (isTv) btnSave.requestFocus()
    }
}
