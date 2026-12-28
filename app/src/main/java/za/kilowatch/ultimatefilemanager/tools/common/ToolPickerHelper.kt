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
        activity.findViewById<TextInputLayout>(R.id.tilOutputName)?.let { til ->
            til.hint = activity.getString(
                if (isPrefixMode) R.string.tool_output_prefix_hint else R.string.tool_output_name_hint
            )
            if (DeviceUtils.isTvDevice(activity)) {
                activity.findViewById<TextInputEditText>(R.id.edtOutputName)?.setOnFocusChangeListener { _, hasFocus ->
                    til.boxStrokeColor = if (hasFocus) {
                        za.kilowatch.ultimatefilemanager.settings.ColorblindPalette.focusFill(activity)
                    } else {
                        activity.getColor(R.color.tv_glass_border)
                    }
                }
            }
        }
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
                result.remoteError ?: context.getString(R.string.tool_error_upload_failed),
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
     * Open File, Open Folder, Back, or outside tap invokes [onReset] so the tool starts fresh.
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
        val btnOpenFile = dialogView.findViewById<View?>(R.id.btnCompleteOpenFile)
        val btnOpenFolder = dialogView.findViewById<View>(R.id.btnCompleteOpenFolder)
        val btnDone = dialogView.findViewById<View>(R.id.btnCompleteDone)

        if (result.fellBackToLocal) {
            txtTitle.setText(R.string.tool_complete_fallback_title)
            txtWarning.visibility = View.VISIBLE
            txtWarning.text = activity.getString(
                R.string.tool_upload_fallback_saved,
                result.remoteError ?: activity.getString(R.string.tool_error_upload_failed),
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
            txtFileValue.text = if (extra > 0) {
                "$preview\n${activity.getString(R.string.tool_more_files_count, extra)}"
            } else {
                preview
            }
        }

        txtLocationValue.text = result.destinationLabel

        val singleLocalFile: File? = if (result.savedLocations.size == 1 &&
            (result.fellBackToLocal || destination is ToolOutputDestination.Local)
        ) {
            val candidatePath = result.savedLocations.first()
            if (!candidatePath.startsWith("content://") &&
                !za.kilowatch.ultimatefilemanager.storage.SafTreeManager.isSaf(activity, candidatePath)
            ) {
                File(candidatePath).takeIf { it.exists() && it.isFile }
            } else null
        } else null

        val localDirToOpen: String? = when {
            result.fellBackToLocal -> result.destinationLabel
            destination is ToolOutputDestination.Local -> destination.dirPath
            else -> null
        }
        val networkDestToOpen: ToolOutputDestination.Network? =
            if (!result.fellBackToLocal && destination is ToolOutputDestination.Network) destination else null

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

        if (btnOpenFile != null && singleLocalFile != null) {
            btnOpenFile.visibility = View.VISIBLE
            btnOpenFile.setOnClickListener {
                dialog.dismiss()
                invokeResetOnce()
                za.kilowatch.ultimatefilemanager.viewer.FileViewerRouter.openFile(activity, singleLocalFile)
            }
        } else {
            btnOpenFile?.visibility = View.GONE
        }

        if (!localDirToOpen.isNullOrBlank()) {
            btnOpenFolder.visibility = View.VISIBLE
            btnOpenFolder.setOnClickListener {
                dialog.dismiss()
                invokeResetOnce()
                val (sid, stype, volumeRoot) =
                    za.kilowatch.ultimatefilemanager.indexing.IndexingRepository.resolveStorageForPath(localDirToOpen)
                val openIntent = Intent(activity, FileBrowserActivity::class.java).apply {
                    putExtra(FileBrowserActivity.EXTRA_MOUNT_PATH, volumeRoot.ifBlank { localDirToOpen })
                    putExtra(FileBrowserActivity.EXTRA_INITIAL_PATH, localDirToOpen)
                    if (singleLocalFile != null) {
                        putExtra(FileBrowserActivity.EXTRA_FOCUS_PATH, singleLocalFile.absolutePath)
                    }
                    putExtra(FileBrowserActivity.EXTRA_STORAGE_ID, sid)
                    putExtra(FileBrowserActivity.EXTRA_STORAGE_TYPE, stype)
                    putExtra(
                        FileBrowserActivity.EXTRA_STORAGE_LABEL,
                        File(volumeRoot.ifBlank { localDirToOpen }).name.ifBlank { localDirToOpen }
                    )
                }
                activity.startActivity(openIntent)
            }
        } else if (networkDestToOpen != null) {
            btnOpenFolder.visibility = View.VISIBLE
            btnOpenFolder.setOnClickListener {
                dialog.dismiss()
                invokeResetOnce()
                val resolved = ToolFileStagingHelper.resolveShareById(activity, networkDestToOpen.shareId)
                val openIntent = Intent(activity, NetworkBrowserActivity::class.java).apply {
                    putExtra(NetworkBrowserActivity.EXTRA_SHARE_ID, networkDestToOpen.shareId)
                    putExtra(NetworkBrowserActivity.EXTRA_INITIAL_PATH, networkDestToOpen.remotePath)
                    putExtra(
                        NetworkBrowserActivity.EXTRA_STORAGE_LABEL,
                        resolved?.first?.name ?: networkDestToOpen.displayLabel
                    )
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
            val widthPx = (650 * activity.resources.displayMetrics.density).toInt()
            dialog.window?.setLayout(widthPx, android.view.ViewGroup.LayoutParams.WRAP_CONTENT)
            val firstFocus = when {
                btnOpenFile != null && btnOpenFile.visibility == View.VISIBLE -> btnOpenFile
                btnOpenFolder.visibility == View.VISIBLE -> btnOpenFolder
                else -> btnDone
            }
            firstFocus.requestFocus()
        }
    }
}
