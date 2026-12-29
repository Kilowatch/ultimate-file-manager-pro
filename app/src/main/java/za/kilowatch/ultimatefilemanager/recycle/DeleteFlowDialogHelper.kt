package za.kilowatch.ultimatefilemanager.recycle

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.LayoutInflater
import android.view.View
import android.widget.CheckBox
import android.widget.TextView
import androidx.core.view.AccessibilityDelegateCompat
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.UfmApplication
import za.kilowatch.ultimatefilemanager.network.DropboxShareClient
import za.kilowatch.ultimatefilemanager.network.FtpShareClient
import za.kilowatch.ultimatefilemanager.network.GoogleDriveShareClient
import za.kilowatch.ultimatefilemanager.network.NetworkFile
import za.kilowatch.ultimatefilemanager.network.NetworkShare
import za.kilowatch.ultimatefilemanager.network.NfsShareClient
import za.kilowatch.ultimatefilemanager.network.OnedriveShareClient
import za.kilowatch.ultimatefilemanager.network.S3ShareClient
import za.kilowatch.ultimatefilemanager.network.ShareType
import za.kilowatch.ultimatefilemanager.network.SmbShareClient
import za.kilowatch.ultimatefilemanager.network.SshShareClient
import za.kilowatch.ultimatefilemanager.network.TvShareClient
import za.kilowatch.ultimatefilemanager.network.WebDavShareClient
import za.kilowatch.ultimatefilemanager.util.DeviceUtils
import za.kilowatch.ultimatefilemanager.util.TransferConflictHelper
import java.io.File

data class DeleteExecutionSummary(
    val movedToTrashCount: Int,
    val permanentlyDeletedCount: Int,
    val failedCount: Int,
    val movedTrashIds: List<Long> = emptyList()
)

/**
 * Shared UFMStandard dialog helpers for:
 * 1. Optional "Delete folder(s) & contents" vs. "Delete contents only" prompt (FR-14)
 * 2. Effective delete confirmation (All Recycle Bin / All Permanent Delete / Mixed-Rule split per FR-10 & FR-11)
 */
object DeleteFlowDialogHelper {

    /**
     * Builds the localized permanent-delete warning message for the given selection counts.
     */
    fun buildPermanentDeleteMessage(
        context: Context,
        totalCount: Int,
        folderCount: Int,
        fileCount: Int,
        singleItemName: String? = null
    ): String = when {
        totalCount == 1 && !singleItemName.isNullOrBlank() && folderCount == 1 ->
            context.getString(R.string.delete_message_single_folder, singleItemName)
        totalCount == 1 && !singleItemName.isNullOrBlank() ->
            context.getString(R.string.delete_message_single_item, singleItemName)
        folderCount > 0 && fileCount > 0 ->
            context.getString(R.string.delete_message_mixed, folderCount, fileCount)
        folderCount > 0 ->
            context.getString(R.string.delete_message_folders, folderCount)
        else ->
            context.getString(R.string.delete_message_files, fileCount.coerceAtLeast(totalCount))
    }

    /**
     * Updates title, message, and confirm button copy when toggling between
     * "Move to Bin" and one-time "Delete permanently" modes.
     */
    fun applyRecycleBinDialogCopy(
        context: Context,
        txtTitle: TextView?,
        txtDeleteMessage: TextView?,
        btnConfirm: TextView?,
        totalCount: Int,
        folderCount: Int,
        fileCount: Int,
        singleItemName: String?,
        forcePermanent: Boolean
    ) {
        if (forcePermanent) {
            txtTitle?.text = context.getString(R.string.delete_title)
            txtDeleteMessage?.text = buildPermanentDeleteMessage(
                context = context,
                totalCount = totalCount,
                folderCount = folderCount,
                fileCount = fileCount,
                singleItemName = singleItemName
            )
            btnConfirm?.text = context.getString(R.string.delete_confirm)
        } else {
            txtTitle?.text = context.getString(R.string.move_to_bin)
            txtDeleteMessage?.text = context.getString(R.string.recycle_bin_move_confirm, totalCount)
            btnConfirm?.text = context.getString(R.string.move_to_bin)
        }
    }

    /**
     * Shows and binds the optional one-time "Delete permanently" toggle row inside
     * `dialog_file_delete_confirm(_tv)`. Always resets to unchecked on every open.
     * On TV, syncs `rowDeletePermanent.isSelected` so `@drawable/selector_tv_button`
     * renders the selected unfocused accent border without moving D-pad focus, and
     * exposes checkable semantics for TalkBack.
     *
     * @return lambda returning the current `forcePermanent` state.
     */
    fun bindPermanentDeleteToggle(
        dialogView: View,
        isTv: Boolean,
        onToggle: (forcePermanent: Boolean) -> Unit
    ): () -> Boolean {
        val row = dialogView.findViewById<View>(R.id.rowDeletePermanent)
        val checkbox = dialogView.findViewById<android.widget.CompoundButton>(R.id.cbDeletePermanent)
        var forcePermanent = false

        row?.visibility = View.VISIBLE
        row?.isSelected = false
        checkbox?.setOnCheckedChangeListener(null)
        checkbox?.isChecked = false

        if (isTv && row != null) {
            ViewCompat.setAccessibilityDelegate(row, object : AccessibilityDelegateCompat() {
                override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfoCompat) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    info.className = android.widget.Switch::class.java.name
                    info.isCheckable = true
                    info.isChecked = forcePermanent
                }
            })
            row.setOnClickListener {
                forcePermanent = !forcePermanent
                checkbox?.isChecked = forcePermanent
                row.isSelected = forcePermanent
                onToggle(forcePermanent)
            }
        } else {
            checkbox?.setOnCheckedChangeListener { _, isChecked ->
                forcePermanent = isChecked
                onToggle(forcePermanent)
            }
            row?.setOnClickListener(null)
        }

        return { forcePermanent }
    }

    /**
     * Shows the standard confirmation dialog configured for [classification].
     * [folderCount] and [fileCount] are used when all items are permanently deleted
     * or when the user toggles the one-time "Delete permanently" checkbox in Recycle Bin mode.
     */
    fun <T> showDeleteConfirmDialog(
        context: Context,
        classification: DeleteBatchClassification<T>,
        folderCount: Int,
        fileCount: Int,
        onConfirm: (forcePermanent: Boolean) -> Unit,
        singleItemName: String? = null
    ) {
        val isTv = DeviceUtils.isTvDevice(context)
        val layoutRes = if (isTv) R.layout.dialog_file_delete_confirm_tv else R.layout.dialog_file_delete_confirm
        val dialogView = LayoutInflater.from(context).inflate(layoutRes, null)

        val dialog = MaterialAlertDialogBuilder(context, R.style.UFM_Dialog)
            .setView(dialogView)
            .create()

        val txtTitle = dialogView.findViewById<TextView>(R.id.txtTitle)
        val txtDeleteMessage = dialogView.findViewById<TextView>(R.id.txtDeleteMessage)
        val btnDeleteConfirm = dialogView.findViewById<MaterialButton>(R.id.btnDeleteConfirm)
        val btnCancel = dialogView.findViewById<View>(R.id.btnCancel)
        val rowDeletePermanent = dialogView.findViewById<View>(R.id.rowDeletePermanent)

        val totalCount = classification.recycleBinItems.size + classification.permanentDeleteItems.size
        var isForcePermanent: () -> Boolean = { false }

        fun applyRecycleBinState(forcePermanent: Boolean) {
            applyRecycleBinDialogCopy(
                context = context,
                txtTitle = txtTitle,
                txtDeleteMessage = txtDeleteMessage,
                btnConfirm = btnDeleteConfirm,
                totalCount = totalCount,
                folderCount = folderCount,
                fileCount = fileCount,
                singleItemName = singleItemName,
                forcePermanent = forcePermanent
            )
        }

        when {
            classification.isMixed -> {
                rowDeletePermanent?.visibility = View.GONE
                txtTitle?.text = context.getString(R.string.delete_mixed_title)
                txtDeleteMessage?.text = context.getString(
                    R.string.delete_mixed_message,
                    classification.recycleBinItems.size,
                    classification.permanentDeleteItems.size
                )
                btnDeleteConfirm?.text = context.getString(R.string.delete_mixed_confirm)
            }
            classification.isAllRecycleBin -> {
                applyRecycleBinState(forcePermanent = false)
                isForcePermanent = bindPermanentDeleteToggle(dialogView, isTv) { checked ->
                    applyRecycleBinState(forcePermanent = checked)
                }
            }
            else -> {
                rowDeletePermanent?.visibility = View.GONE
                txtTitle?.text = context.getString(R.string.delete_title)
                txtDeleteMessage?.text = buildPermanentDeleteMessage(
                    context = context,
                    totalCount = totalCount,
                    folderCount = folderCount,
                    fileCount = fileCount,
                    singleItemName = singleItemName
                )
                btnDeleteConfirm?.text = context.getString(R.string.delete_confirm)
            }
        }

        btnDeleteConfirm?.setOnClickListener {
            val forcePermanent = isForcePermanent()
            dialog.dismiss()
            onConfirm(forcePermanent)
        }

        btnCancel?.setOnClickListener {
            dialog.dismiss()
        }

        dialog.show()
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        if (isTv && classification.isAllPermanentDelete) {
            btnCancel?.post { btnCancel.requestFocus() }
        }
    }

    /**
     * Shows the optional "Delete folder(s) & contents" vs. "Delete contents only" choice dialog (FR-14).
     */
    fun <T> showFolderOrContentsChoiceDialog(
        context: Context,
        singleFolderName: String?,
        folderCount: Int,
        folderClassification: DeleteBatchClassification<T>,
        contentsClassification: DeleteBatchClassification<T>,
        onDeleteFolders: () -> Unit,
        onDeleteContentsOnly: () -> Unit
    ) {
        val isTv = DeviceUtils.isTvDevice(context)
        val layoutRes = if (isTv) R.layout.dialog_delete_folder_choice_tv else R.layout.dialog_delete_folder_choice
        val view = LayoutInflater.from(context).inflate(layoutRes, null)

        val txtSubtitle = view.findViewById<TextView>(R.id.txtSubtitle)
        val txtDeleteFolderDesc = view.findViewById<TextView>(R.id.txtDeleteFolderDesc)
        val txtDeleteContentsDesc = view.findViewById<TextView>(R.id.txtDeleteContentsDesc)
        val cardDeleteFolder = view.findViewById<View>(R.id.cardDeleteFolder)
        val cardDeleteContents = view.findViewById<View>(R.id.cardDeleteContents)
        val btnCancel = view.findViewById<View>(R.id.btnCancel)

        txtSubtitle.text = if (folderCount == 1 && !singleFolderName.isNullOrBlank()) {
            context.getString(R.string.delete_folder_choice_subtitle_single, singleFolderName)
        } else {
            context.getString(R.string.delete_folder_choice_subtitle_multi, folderCount)
        }

        txtDeleteFolderDesc.text = when {
            folderClassification.isMixed -> context.getString(
                R.string.delete_folder_choice_folder_desc_mixed,
                folderClassification.recycleBinItems.size,
                folderClassification.permanentDeleteItems.size
            )
            folderClassification.isAllRecycleBin ->
                context.getString(R.string.delete_folder_choice_folder_desc_recycle)
            else ->
                context.getString(R.string.delete_folder_choice_folder_desc_permanent)
        }

        txtDeleteContentsDesc.text = when {
            contentsClassification.isMixed -> context.getString(
                R.string.delete_folder_choice_contents_desc_mixed,
                contentsClassification.recycleBinItems.size,
                contentsClassification.permanentDeleteItems.size
            )
            contentsClassification.isAllRecycleBin ->
                context.getString(R.string.delete_folder_choice_contents_desc_recycle)
            else ->
                context.getString(R.string.delete_folder_choice_contents_desc_permanent)
        }

        val dialog = MaterialAlertDialogBuilder(context, R.style.UFM_Dialog)
            .setView(view)
            .create()

        cardDeleteFolder.setOnClickListener {
            dialog.dismiss()
            onDeleteFolders()
        }

        cardDeleteContents.setOnClickListener {
            dialog.dismiss()
            onDeleteContentsOnly()
        }

        btnCancel.setOnClickListener {
            dialog.dismiss()
        }

        dialog.show()
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        if (isTv && folderClassification.isAllPermanentDelete && contentsClassification.isAllPermanentDelete) {
            btnCancel.post { btnCancel.requestFocus() }
        }
    }

    /**
     * Lists immediate children of a local, SAF, Shizuku, or Root folder for "Delete contents only".
     */
    suspend fun listLocalFolderChildren(context: Context, folders: List<File>): List<File> =
        withContext(Dispatchers.IO) {
            val children = mutableListOf<File>()
            for (folder in folders) {
                val path = folder.absolutePath
                val isRoot = folder is za.kilowatch.ultimatefilemanager.storage.RootFile ||
                    za.kilowatch.ultimatefilemanager.storage.RootShellWrapper.isRootPath(path)
                val isSaf = folder is za.kilowatch.ultimatefilemanager.storage.SafFile ||
                    za.kilowatch.ultimatefilemanager.storage.SafTreeManager.isSafPath(path) ||
                    za.kilowatch.ultimatefilemanager.storage.SafTreeManager.hasTreePermissionForPath(context, path)
                val listed: List<File> = when {
                    isRoot -> za.kilowatch.ultimatefilemanager.storage.RootShellWrapper.listFiles(path)
                    za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.canUseShizukuForPath(path) ->
                        za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.listFiles(path)
                    isSaf -> za.kilowatch.ultimatefilemanager.storage.SafTreeManager.listFiles(context, path)
                    else -> folder.listFiles()?.toList().orEmpty()
                }
                children.addAll(listed)
            }
            children
        }

    /**
     * Lists immediate children of network/cloud folders for "Delete contents only".
     */
    suspend fun listNetworkFolderChildren(share: NetworkShare, folders: List<NetworkFile>): List<NetworkFile> =
        withContext(Dispatchers.IO) {
            val children = mutableListOf<NetworkFile>()
            for (folder in folders) {
                val listed = try {
                    when (share.type) {
                        ShareType.SMB -> SmbShareClient.listFiles(share, folder.path)
                        ShareType.FTP -> FtpShareClient.listFiles(share, folder.path)
                        ShareType.TV -> TvShareClient.listFiles(share, folder.path)
                        ShareType.SFTP, ShareType.SCP -> SshShareClient.listFiles(share, folder.path)
                        ShareType.ONEDRIVE -> OnedriveShareClient.listFiles(share, folder.path)
                        ShareType.GOOGLE_DRIVE -> GoogleDriveShareClient.listFiles(share, folder.path)
                        ShareType.DROPBOX -> DropboxShareClient.listFiles(share, folder.path)
                        ShareType.AWS_S3, ShareType.IDRIVE_E2 -> S3ShareClient.listFiles(share, folder.path)
                        ShareType.WEBDAV -> WebDavShareClient.listFiles(share, folder.path)
                        ShareType.NFS -> NfsShareClient.listFiles(share, folder.path)
                        ShareType.DLNA -> emptyList()
                    }
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    emptyList()
                }
                children.addAll(listed)
            }
            children
        }

    /**
     * Executes per-item local/SAF/Shizuku/Root deletion honoring Per-Folder Deletion Rules
     * and automatically removes rules attached to deleted folders.
     */
    suspend fun deleteLocalItemsWithRules(
        context: Context,
        items: List<File>,
        forcePermanent: Boolean = false,
        pauseGate: za.kilowatch.ultimatefilemanager.tasks.BackgroundTaskPauseGate? = null,
        onProgress: ((done: Int, total: Int, currentName: String) -> Unit)? = null
    ): DeleteExecutionSummary = withContext(Dispatchers.IO) {
        val trashItems: List<File>
        val permanentItems: List<File>
        if (forcePermanent) {
            trashItems = emptyList()
            permanentItems = items
        } else {
            val classification = FolderDeleteRulesManager.classifyLocalItems(context, items) { it.absolutePath }
            val (rootTrashBypass, classifiedTrashItems) = classification.recycleBinItems.partition {
                it is za.kilowatch.ultimatefilemanager.storage.RootFile ||
                    za.kilowatch.ultimatefilemanager.storage.RootShellWrapper.isRootPath(it.absolutePath)
            }
            trashItems = classifiedTrashItems
            permanentItems = classification.permanentDeleteItems + rootTrashBypass
        }
        var movedCount = 0
        var deletedCount = 0
        var failCount = 0
        val movedTrashIds = mutableListOf<Long>()
        val totalItems = trashItems.size + permanentItems.size
        var doneCount = 0
        val localGate = pauseGate ?: za.kilowatch.ultimatefilemanager.tasks.BackgroundTaskPauseGate()
        val autoTaskId = if (pauseGate == null && totalItems > 0) {
            za.kilowatch.ultimatefilemanager.tasks.BackgroundTaskRegistry.register(
                type = za.kilowatch.ultimatefilemanager.tasks.BackgroundTaskType.DELETE,
                title = items.firstOrNull()?.name?.let { if (items.size > 1) "$it (+${items.size - 1})" else it } ?: "Delete",
                totalItems = totalItems,
                supportsPause = true,
                supportsResume = true,
                pauseGate = localGate
            )
        } else null

        try {
        for (file in trashItems) {
            localGate.checkPoint { paused ->
                autoTaskId?.let { tid ->
                    if (paused) za.kilowatch.ultimatefilemanager.tasks.BackgroundTaskRegistry.markPaused(tid)
                    else za.kilowatch.ultimatefilemanager.tasks.BackgroundTaskRegistry.markResumed(tid)
                }
            }
            val wasDir = file.isDirectory
            val (storageId, storageType, _) = za.kilowatch.ultimatefilemanager.indexing.IndexingRepository.resolveStorageForPath(file.absolutePath)
            val trashId = RecycleBinManager.moveToTrashWithId(context, file, storageType, storageId, storageId)
            if (trashId != null) {
                try { UfmApplication.indexingRepository.deleteTreeFromIndex(file.absolutePath) } catch (_: Exception) {}
                if (wasDir) {
                    FolderDeleteRulesManager.onFolderDeleted(context, FolderDeleteRuleResolver.SCOPE_LOCAL, file.absolutePath)
                }
                movedTrashIds.add(trashId)
                movedCount++
            } else {
                failCount++
            }
            doneCount++
            onProgress?.invoke(doneCount, totalItems, file.name)
            autoTaskId?.let { tid ->
                za.kilowatch.ultimatefilemanager.tasks.BackgroundTaskRegistry.updateProgress(
                    taskId = tid,
                    currentItemName = file.name,
                    itemsProcessed = doneCount,
                    totalItems = totalItems
                )
            }
        }

        for (file in permanentItems) {
            localGate.checkPoint { paused ->
                autoTaskId?.let { tid ->
                    if (paused) za.kilowatch.ultimatefilemanager.tasks.BackgroundTaskRegistry.markPaused(tid)
                    else za.kilowatch.ultimatefilemanager.tasks.BackgroundTaskRegistry.markResumed(tid)
                }
            }
            val wasDir = file.isDirectory
            val insideTrash = FolderDeleteRuleResolver.isInsideTrashFolder(file.absolutePath)
            val isSaf = file is za.kilowatch.ultimatefilemanager.storage.SafFile ||
                za.kilowatch.ultimatefilemanager.storage.SafTreeManager.isSafPath(file.absolutePath) ||
                za.kilowatch.ultimatefilemanager.storage.SafTreeManager.hasTreePermissionForPath(context, file.absolutePath)
            val isRoot = file is za.kilowatch.ultimatefilemanager.storage.RootFile ||
                za.kilowatch.ultimatefilemanager.storage.RootShellWrapper.isRootPath(file.absolutePath)
            val canUseShizuku = za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.canUseShizukuForPath(file.absolutePath)
            val alreadyMissingInsideTrash = insideTrash && !isRoot && !canUseShizuku && !isSaf && !file.exists()
            val success = if (alreadyMissingInsideTrash) {
                true
            } else try {
                when {
                    isRoot -> za.kilowatch.ultimatefilemanager.storage.RootShellWrapper.delete(file.absolutePath)
                    canUseShizuku -> za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.delete(file.absolutePath)
                    isSaf -> za.kilowatch.ultimatefilemanager.storage.SafTreeManager.deleteRecursively(context, file.absolutePath)
                    wasDir -> file.deleteRecursively()
                    else -> file.delete()
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                false
            }
            if (success) {
                try { UfmApplication.indexingRepository.deleteTreeFromIndex(file.absolutePath) } catch (_: Exception) {}
                if (insideTrash) {
                    val (storageId, _, _) = za.kilowatch.ultimatefilemanager.indexing.IndexingRepository
                        .resolveStorageForPath(file.absolutePath)
                    RecycleBinManager.removeEntriesForDeletedTrashPath(
                        trashPath = file.absolutePath,
                        isDirectory = wasDir || alreadyMissingInsideTrash,
                        storageId = storageId.ifBlank { null }
                    )
                }
                if (wasDir) {
                    FolderDeleteRulesManager.onFolderDeleted(context, FolderDeleteRuleResolver.SCOPE_LOCAL, file.absolutePath)
                }
                deletedCount++
            } else {
                failCount++
            }
            doneCount++
            onProgress?.invoke(doneCount, totalItems, file.name)
            autoTaskId?.let { tid ->
                za.kilowatch.ultimatefilemanager.tasks.BackgroundTaskRegistry.updateProgress(
                    taskId = tid,
                    currentItemName = file.name,
                    itemsProcessed = doneCount,
                    totalItems = totalItems
                )
            }
        }
        autoTaskId?.let { tid ->
            if (failCount > 0) {
                za.kilowatch.ultimatefilemanager.tasks.BackgroundTaskRegistry.markFailed(tid, "$failCount failed")
            } else {
                za.kilowatch.ultimatefilemanager.tasks.BackgroundTaskRegistry.markCompleted(tid)
            }
        }
        } catch (e: CancellationException) {
            autoTaskId?.let { za.kilowatch.ultimatefilemanager.tasks.BackgroundTaskRegistry.markCancelled(it) }
            throw e
        } catch (e: Exception) {
            autoTaskId?.let { za.kilowatch.ultimatefilemanager.tasks.BackgroundTaskRegistry.markFailed(it, e.message) }
            throw e
        }

        DeleteExecutionSummary(movedCount, deletedCount, failCount, movedTrashIds)
    }

    /**
     * Executes per-item network/cloud deletion honoring Per-Folder Deletion Rules
     * and automatically removes rules attached to deleted folders.
     */
    suspend fun deleteNetworkItemsWithRules(
        context: Context,
        share: NetworkShare,
        items: List<NetworkFile>,
        forcePermanent: Boolean = false,
        pauseGate: za.kilowatch.ultimatefilemanager.tasks.BackgroundTaskPauseGate? = null,
        onProgress: ((done: Int, total: Int, currentName: String) -> Unit)? = null
    ): DeleteExecutionSummary = withContext(Dispatchers.IO) {
        val trashItems: List<NetworkFile>
        val permanentItems: List<NetworkFile>
        if (forcePermanent) {
            trashItems = emptyList()
            permanentItems = items
        } else {
            val classification = FolderDeleteRulesManager.classifyNetworkItems(context, share.id, items) { it.path }
            trashItems = classification.recycleBinItems
            permanentItems = classification.permanentDeleteItems
        }
        val scopeKey = FolderDeleteRuleResolver.networkScopeKey(share.id)
        var movedCount = 0
        var deletedCount = 0
        var failCount = 0
        val movedTrashIds = mutableListOf<Long>()
        val totalItems = trashItems.size + permanentItems.size
        var doneCount = 0
        val netGate = pauseGate ?: za.kilowatch.ultimatefilemanager.tasks.BackgroundTaskPauseGate()
        val autoNetTaskId = if (pauseGate == null && totalItems > 0) {
            za.kilowatch.ultimatefilemanager.tasks.BackgroundTaskRegistry.register(
                type = za.kilowatch.ultimatefilemanager.tasks.BackgroundTaskType.DELETE,
                title = items.firstOrNull()?.name?.let { if (items.size > 1) "$it (+${items.size - 1})" else it } ?: "Delete",
                destinationLabel = share.name,
                totalItems = totalItems,
                supportsPause = true,
                supportsResume = true,
                pauseGate = netGate
            )
        } else null

        try {
        for (f in trashItems) {
            netGate.checkPoint { paused ->
                autoNetTaskId?.let { tid ->
                    if (paused) za.kilowatch.ultimatefilemanager.tasks.BackgroundTaskRegistry.markPaused(tid)
                    else za.kilowatch.ultimatefilemanager.tasks.BackgroundTaskRegistry.markResumed(tid)
                }
            }
            try {
                val trashId = RecycleBinManager.moveNetworkToTrashWithId(
                    context, share, f.path, f.name, f.isDirectory, f.size
                )
                if (trashId != null) {
                    if (f.isDirectory) {
                        FolderDeleteRulesManager.onFolderDeleted(context, scopeKey, f.path)
                    }
                    movedTrashIds.add(trashId)
                    movedCount++
                } else {
                    failCount++
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                failCount++
            }
            doneCount++
            onProgress?.invoke(doneCount, totalItems, f.name)
            autoNetTaskId?.let { tid ->
                za.kilowatch.ultimatefilemanager.tasks.BackgroundTaskRegistry.updateProgress(
                    taskId = tid,
                    currentItemName = f.name,
                    itemsProcessed = doneCount,
                    totalItems = totalItems
                )
            }
        }

        for (f in permanentItems) {
            netGate.checkPoint { paused ->
                autoNetTaskId?.let { tid ->
                    if (paused) za.kilowatch.ultimatefilemanager.tasks.BackgroundTaskRegistry.markPaused(tid)
                    else za.kilowatch.ultimatefilemanager.tasks.BackgroundTaskRegistry.markResumed(tid)
                }
            }
            try {
                if (f.isDirectory) {
                    TransferConflictHelper.deleteNetworkDirRecursively(share, f.path)
                } else {
                    when (share.type) {
                        ShareType.SMB -> SmbShareClient.deleteFile(share, f.path)
                        ShareType.FTP -> FtpShareClient.deleteFile(share, f.path)
                        ShareType.TV -> TvShareClient.deleteFile(share, f.path)
                        ShareType.SFTP, ShareType.SCP -> SshShareClient.delete(share, f.path, false)
                        ShareType.ONEDRIVE -> OnedriveShareClient.deleteFile(share, f.path)
                        ShareType.GOOGLE_DRIVE -> GoogleDriveShareClient.deleteFile(share, f.path)
                        ShareType.DROPBOX -> DropboxShareClient.deleteFile(share, f.path)
                        ShareType.AWS_S3, ShareType.IDRIVE_E2 -> S3ShareClient.deleteFile(share, f.path)
                        ShareType.WEBDAV -> WebDavShareClient.deleteFile(share, f.path)
                        ShareType.NFS -> NfsShareClient.deleteFile(share, f.path)
                        ShareType.DLNA -> throw UnsupportedOperationException("DLNA is read-only")
                    }
                }
                if (FolderDeleteRuleResolver.isInsideTrashFolder(f.path)) {
                    RecycleBinManager.removeEntriesForDeletedTrashPath(
                        trashPath = f.path,
                        isDirectory = f.isDirectory,
                        storageId = share.id
                    )
                }
                if (f.isDirectory) {
                    FolderDeleteRulesManager.onFolderDeleted(context, scopeKey, f.path)
                }
                deletedCount++
            } catch (e: Exception) {
                if (e is CancellationException) {
                    autoNetTaskId?.let { za.kilowatch.ultimatefilemanager.tasks.BackgroundTaskRegistry.markCancelled(it) }
                    throw e
                }
                failCount++
            }
            doneCount++
            onProgress?.invoke(doneCount, totalItems, f.name)
            autoNetTaskId?.let { tid ->
                za.kilowatch.ultimatefilemanager.tasks.BackgroundTaskRegistry.updateProgress(
                    taskId = tid,
                    currentItemName = f.name,
                    itemsProcessed = doneCount,
                    totalItems = totalItems
                )
            }
        }
        autoNetTaskId?.let { tid ->
            if (failCount > 0) {
                za.kilowatch.ultimatefilemanager.tasks.BackgroundTaskRegistry.markFailed(tid, "$failCount failed")
            } else {
                za.kilowatch.ultimatefilemanager.tasks.BackgroundTaskRegistry.markCompleted(tid)
            }
        }
        } catch (e: CancellationException) {
            autoNetTaskId?.let { za.kilowatch.ultimatefilemanager.tasks.BackgroundTaskRegistry.markCancelled(it) }
            throw e
        } catch (e: Exception) {
            autoNetTaskId?.let { za.kilowatch.ultimatefilemanager.tasks.BackgroundTaskRegistry.markFailed(it, e.message) }
            throw e
        }

        DeleteExecutionSummary(movedCount, deletedCount, failCount, movedTrashIds)
    }

    fun formatSummaryMessage(context: Context, summary: DeleteExecutionSummary): String {
        return when {
            summary.failedCount > 0 ->
                context.getString(R.string.delete_completed_with_errors_failcount_failed, summary.failedCount)
            summary.movedToTrashCount > 0 && summary.permanentlyDeletedCount > 0 ->
                context.getString(R.string.delete_mixed_result, summary.movedToTrashCount, summary.permanentlyDeletedCount)
            summary.movedToTrashCount > 0 ->
                context.getString(R.string.recycle_bin_move_success, summary.movedToTrashCount)
            else ->
                context.getString(R.string.delete_success, summary.permanentlyDeletedCount)
        }
    }
}
