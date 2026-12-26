package za.kilowatch.ultimatefilemanager.tools.common

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.LayoutInflater
import android.view.View
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.network.NetworkBrowserActivity
import za.kilowatch.ultimatefilemanager.storage.FileBrowserActivity
import za.kilowatch.ultimatefilemanager.storage.StorageBrowserActivity
import za.kilowatch.ultimatefilemanager.util.DeviceUtils
import java.io.File

/**
 * Centralized intent builders, result extractors, Save Location / custom output filename
 * helpers, and UFMStandard completion dialog for all Tools Hub activities.
 */
object ToolPickerHelper {

    fun buildFilePickerIntent(
        context: Context,
        extensions: Set<String>,
        multiSelect: Boolean = false,
        maxCount: Int = 0
    ): Intent = Intent(context, StorageBrowserActivity::class.java).apply {
        putExtra(FileBrowserActivity.EXTRA_PICKER_MODE, true)
        if (extensions.isNotEmpty()) {
            putExtra(FileBrowserActivity.EXTRA_PICKER_EXTENSIONS, extensions.joinToString(","))
        }
        if (multiSelect) {
            putExtra(FileBrowserActivity.EXTRA_PICKER_MULTI_SELECT, true)
            if (maxCount > 0) {
                putExtra(FileBrowserActivity.EXTRA_PICKER_MAX_COUNT, maxCount)
            }
        }
    }

    fun extractPickedPaths(data: Intent?): List<String> {
        if (data == null) return emptyList()
        val multi = data.getStringArrayListExtra(FileBrowserActivity.RESULT_SELECTED_PATHS)
        if (!multi.isNullOrEmpty()) return multi.filter { it.isNotBlank() }
        val single = data.getStringExtra(FileBrowserActivity.RESULT_SELECTED_PATH)
            ?: data.getStringExtra(FileBrowserActivity.RESULT_SELECTED_LOCAL_PATH)
        return if (!single.isNullOrBlank()) listOf(single) else emptyList()
    }

    fun buildFolderPickerIntent(context: Context): Intent =
        Intent(context, StorageBrowserActivity::class.java).apply {
            putExtra(FileBrowserActivity.EXTRA_TOOL_DEST_PICKER, true)
        }

    fun extractOutputDestination(context: Context, data: Intent?): ToolOutputDestination? {
        if (data == null) return null
        val shareId = data.getStringExtra(NetworkBrowserActivity.RESULT_SELECTED_SHARE_ID)
            ?: data.getStringExtra(NetworkBrowserActivity.RESULT_SELECTED_COMPRESS_SHARE_ID)
        val netPath = data.getStringExtra(NetworkBrowserActivity.RESULT_SELECTED_NET_PATH)
            ?: data.getStringExtra(NetworkBrowserActivity.RESULT_SELECTED_COMPRESS_NET_PATH)
        if (!shareId.isNullOrBlank()) {
            val resolved = ToolFileStagingHelper.resolveShareById(context, shareId)
            val shareName = resolved?.first?.name ?: shareId
            val cleanNet = (netPath ?: "").trimStart('/')
            val label = if (cleanNet.isEmpty()) "$shareName:/" else "$shareName:/$cleanNet"
            return ToolOutputDestination.Network(
                shareId = shareId,
                remotePath = netPath ?: "",
                displayLabel = label
            )
        }

        val localPath = data.getStringExtra(FileBrowserActivity.RESULT_SELECTED_LOCAL_PATH)
            ?: data.getStringExtra(FileBrowserActivity.RESULT_SELECTED_PATH)
        if (!localPath.isNullOrBlank()) {
            return ToolOutputDestination.Local(dirPath = localPath, displayLabel = localPath)
        }
        return null
    }

    fun bindSaveLocationCard(
        activity: AppCompatActivity,
        destination: ToolOutputDestination,
        isPrefixMode: Boolean = false,
        onChangeClicked: () -> Unit
    ) {
        activity.findViewById<TextView>(R.id.txtSaveLocation)?.text = destination.displayLabel
        activity.findViewById<View>(R.id.btnChangeSaveLocation)?.setOnClickListener {
            onChangeClicked()
        }
        configureOutputNameField(activity, isPrefixMode)
    }

    fun configureOutputNameField(activity: AppCompatActivity, isPrefixMode: Boolean) {
        activity.findViewById<TextInputLayout>(R.id.tilOutputName)?.hint = activity.getString(
            if (isPrefixMode) R.string.tool_output_prefix_hint else R.string.tool_output_name_hint
        )
    }

    fun readCustomOutputName(activity: AppCompatActivity): String? {
        return activity.findViewById<TextInputEditText>(R.id.edtOutputName)
            ?.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }
    }

    fun clearOutputName(activity: AppCompatActivity) {
        activity.findViewById<TextInputEditText>(R.id.edtOutputName)?.setText("")
    }

    fun updateSaveLocationLabel(activity: AppCompatActivity, destination: ToolOutputDestination) {
        activity.findViewById<TextView>(R.id.txtSaveLocation)?.text = destination.displayLabel
    }

    fun formatPublishMessage(
        context: Context,
        result: ToolFileStagingHelper.PublishResult
    ): String {
        if (result.fellBackToLocal) {
            return context.getString(
                R.string.tool_upload_fallback_saved,
                result.remoteError ?: "error",
                result.destinationLabel
            )
        }
        return if (result.savedLocations.size <= 1) {
            context.getString(
                R.string.tool_success_saved,
                result.savedLocations.firstOrNull() ?: result.destinationLabel
            )
        } else {
            context.getString(
                R.string.tool_success_count,
                result.savedLocations.size,
                result.destinationLabel
            )
        }
    }

    /**
     * Displays a UFMStandard glass completion dialog (Mobile & Android TV 3-state compliant)
     * showing the output file name(s) and saved location. Dismissing the dialog via Done,
     * Open Folder, Back, or outside tap invokes [onReset] so the tool starts fresh.
     */
    fun showCompletionDialog(
        activity: AppCompatActivity,
        result: ToolFileStagingHelper.PublishResult,
        destination: ToolOutputDestination,
        onReset: () -> Unit
    ) {
        if (activity.isFinishing || activity.isDestroyed) return

        val isTv = DeviceUtils.isTvDevice(activity)
        val layoutRes = if (isTv) R.layout.dialog_tool_complete_tv else R.layout.dialog_tool_complete
        val dialogView = LayoutInflater.from(activity).inflate(layoutRes, null)

        val txtTitle = dialogView.findViewById<TextView>(R.id.txtCompleteTitle)
        val txtWarning = dialogView.findViewById<TextView>(R.id.txtCompleteWarning)
        val txtFileLabel = dialogView.findViewById<TextView>(R.id.txtCompleteFileLabel)
        val txtFileValue = dialogView.findViewById<TextView>(R.id.txtCompleteFileValue)
        val txtLocationValue = dialogView.findViewById<TextView>(R.id.txtCompleteLocationValue)
        val btnOpenFolder = dialogView.findViewById<View>(R.id.btnCompleteOpenFolder)
        val btnDone = dialogView.findViewById<View>(R.id.btnCompleteDone)

        if (result.fellBackToLocal) {
            txtTitle.setText(R.string.tool_complete_fallback_title)
            txtWarning.visibility = View.VISIBLE
            txtWarning.text = activity.getString(
                R.string.tool_upload_fallback_saved,
                result.remoteError ?: "error",
                result.destinationLabel
            )
        } else {
            txtTitle.setText(R.string.tool_complete_title)
            txtWarning.visibility = View.GONE
        }

        val names = result.savedLocations.map { path ->
            path.substringAfterLast('/').ifBlank { File(path).name.ifBlank { path } }
        }
        if (names.size <= 1) {
            txtFileLabel.setText(R.string.tool_complete_file_label)
            txtFileValue.text = names.firstOrNull() ?: result.destinationLabel
        } else {
            txtFileLabel.text = activity.getString(R.string.tool_complete_files_label, names.size)
            val preview = names.take(4).joinToString("\n") { "• $it" }
            val extra = names.size - 4
            txtFileValue.text = if (extra > 0) "$preview\n• +$extra more" else preview
        }

        txtLocationValue.text = result.destinationLabel

        val localDirToOpen: String? = when {
            result.fellBackToLocal -> result.destinationLabel
            destination is ToolOutputDestination.Local -> destination.dirPath
            else -> null
        }

        val dialog = MaterialAlertDialogBuilder(activity, R.style.UFM_Dialog)
            .setView(dialogView)
            .setCancelable(true)
            .create()

        var resetInvoked = false
        fun invokeResetOnce() {
            if (!resetInvoked) {
                resetInvoked = true
                onReset()
            }
        }

        if (!localDirToOpen.isNullOrBlank()) {
            btnOpenFolder.visibility = View.VISIBLE
            btnOpenFolder.setOnClickListener {
                dialog.dismiss()
                invokeResetOnce()
                val folderName = File(localDirToOpen).name.ifBlank { localDirToOpen }
                val openIntent = Intent(activity, FileBrowserActivity::class.java).apply {
                    putExtra(FileBrowserActivity.EXTRA_MOUNT_PATH, localDirToOpen)
                    putExtra(FileBrowserActivity.EXTRA_INITIAL_PATH, localDirToOpen)
                    putExtra(FileBrowserActivity.EXTRA_STORAGE_LABEL, folderName)
                }
                activity.startActivity(openIntent)
            }
        } else {
            btnOpenFolder.visibility = View.GONE
        }

        btnDone.setOnClickListener {
            dialog.dismiss()
        }

        dialog.setOnDismissListener {
            invokeResetOnce()
        }

        dialog.show()
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        if (isTv) {
            (if (btnOpenFolder.visibility == View.VISIBLE) btnOpenFolder else btnDone).requestFocus()
        }
    }
}
