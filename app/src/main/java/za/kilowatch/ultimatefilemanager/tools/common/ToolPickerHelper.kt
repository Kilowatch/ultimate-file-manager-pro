package za.kilowatch.ultimatefilemanager.tools.common

import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.network.NetworkBrowserActivity
import za.kilowatch.ultimatefilemanager.storage.FileBrowserActivity
import za.kilowatch.ultimatefilemanager.storage.StorageBrowserActivity

/**
 * Centralized intent builders, result extractors, and Save Location UI binding helpers
 * for UFM's internal file picker and folder picker across all Tools Hub activities.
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
        onChangeClicked: () -> Unit
    ) {
        activity.findViewById<TextView>(R.id.txtSaveLocation)?.text = destination.displayLabel
        activity.findViewById<View>(R.id.btnChangeSaveLocation)?.setOnClickListener {
            onChangeClicked()
        }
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
}
