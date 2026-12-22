package za.kilowatch.ultimatefilemanager.viewer

import android.app.WallpaperManager
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.EditText
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.UfmApplication
import za.kilowatch.ultimatefilemanager.checksum.ChecksumDialogFragment
import za.kilowatch.ultimatefilemanager.checksum.LocalFileSource
import za.kilowatch.ultimatefilemanager.indexing.IndexingRepository
import za.kilowatch.ultimatefilemanager.recycle.DeleteFlowDialogHelper
import za.kilowatch.ultimatefilemanager.recycle.FolderDeleteRulesManager
import za.kilowatch.ultimatefilemanager.recycle.RecycleBinManager
import za.kilowatch.ultimatefilemanager.settings.ColorblindPalette
import za.kilowatch.ultimatefilemanager.settings.HiddenFilesManager
import za.kilowatch.ultimatefilemanager.settings.PinnedFilesManager
import za.kilowatch.ultimatefilemanager.settings.ProtectedFilesManager
import za.kilowatch.ultimatefilemanager.settings.ToolbarIconsPreferenceManager
import za.kilowatch.ultimatefilemanager.storage.FileClipboard
import za.kilowatch.ultimatefilemanager.storage.FileToolsBottomSheet
import za.kilowatch.ultimatefilemanager.storage.SafFile
import za.kilowatch.ultimatefilemanager.storage.SafTreeManager
import za.kilowatch.ultimatefilemanager.ui.TvActionCategory
import za.kilowatch.ultimatefilemanager.ui.TvDrawerSection
import za.kilowatch.ultimatefilemanager.ui.TvSelectionAction
import za.kilowatch.ultimatefilemanager.ui.TvSelectionActionDrawer
import za.kilowatch.ultimatefilemanager.ui.TvSelectionActionPartitioner
import za.kilowatch.ultimatefilemanager.util.DeviceUtils
import za.kilowatch.ultimatefilemanager.util.MediaScannerNotifier
import za.kilowatch.ultimatefilemanager.util.WallpaperHelper
import java.io.File

/**
 * Unified single-file action & full Tools menu helper shared by [ImageViewerActivity]
 * and [SlideShowActivity] (Feature 5).
 */
object ViewerFileActionsHelper {

    data class Callbacks(
        val onConvertToPdf: (() -> Unit)? = null,
        val onTransfer: (() -> Unit)? = null,
        val onRename: (() -> Unit)? = null,
        val onDelete: (() -> Unit)? = null,
        val onFileRenamed: ((newFile: File) -> Unit)? = null,
        val onFileDeleted: (() -> Unit)? = null,
        val onDismissReturnFocus: (() -> Unit)? = null
    )

    /**
     * Applies Android TV 3-state focus styling (`selector_tv_button` + `tv_button_text_selector`
     * + `ColorblindPalette` icon tint) to overflow popup menu rows so D-pad focus is clearly visible.
     */
    fun applyTvPopupMenuStyling(activity: AppCompatActivity, popupRoot: View, isTv: Boolean) {
        if (!isTv) return
        val group = popupRoot as? ViewGroup ?: return
        val textSelector = ContextCompat.getColorStateList(activity, R.color.tv_button_text_selector)
        val iconNormal = ContextCompat.getColor(activity, R.color.tv_icon_tint)
        val iconFocused = ColorblindPalette.focusFillText(activity)

        for (i in 0 until group.childCount) {
            val row = group.getChildAt(i) as? ViewGroup ?: continue
            if (!row.isFocusable) continue
            row.setBackgroundResource(R.drawable.selector_tv_button)
            var rowIcon: ImageView? = null
            for (j in 0 until row.childCount) {
                when (val child = row.getChildAt(j)) {
                    is TextView -> child.setTextColor(textSelector)
                    is ImageView -> {
                        rowIcon = child
                        child.setColorFilter(iconNormal)
                    }
                }
            }
            val iconRef = rowIcon
            row.setOnFocusChangeListener { _, hasFocus ->
                iconRef?.setColorFilter(if (hasFocus) iconFocused else iconNormal)
            }
        }
    }

    /**
     * Shares a local or SAF file using Android's `ACTION_SEND` chooser.
     */
    fun shareFile(activity: AppCompatActivity, file: File, contentUriOverride: Uri? = null) {
        try {
            val isSaf = SafTreeManager.isSaf(activity, file)
            val uri: Uri = if (contentUriOverride != null) {
                contentUriOverride
            } else if (isSaf) {
                (file as? SafFile)?.documentUri
                    ?: SafTreeManager.getDocumentUriForPath(activity, file.absolutePath)
                    ?: run {
                        Toast.makeText(activity, R.string.viewer_share_error, Toast.LENGTH_SHORT).show()
                        return
                    }
            } else {
                FileProvider.getUriForFile(activity, "${activity.packageName}.fileprovider", file)
            }

            val mime = android.webkit.MimeTypeMap.getSingleton()
                .getMimeTypeFromExtension(file.extension.lowercase()) ?: "image/*"

            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = mime
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            activity.startActivity(
                Intent.createChooser(shareIntent, activity.getString(R.string.action_share))
            )
        } catch (_: Exception) {
            Toast.makeText(activity, R.string.viewer_share_error, Toast.LENGTH_SHORT).show()
        }
    }

    fun showFullTools(
        activity: AppCompatActivity,
        file: File,
        isNetwork: Boolean = false,
        contentUriOverride: Uri? = null,
        callbacks: Callbacks
    ) {
        val isTv = DeviceUtils.isTvDevice(activity)
        activity.lifecycleScope.launch {
            val isHidden = if (!isNetwork) {
                withContext(Dispatchers.IO) { HiddenFilesManager.isHidden(file.absolutePath) }
            } else false
            if (activity.isFinishing || activity.isDestroyed) return@launch

            val actions = buildSingleFileToolActions(
                activity = activity,
                file = file,
                isTv = isTv,
                isNetwork = isNetwork,
                isHidden = isHidden,
                contentUriOverride = contentUriOverride,
                callbacks = callbacks
            )
            if (actions.isEmpty()) return@launch

            if (isTv) {
                val buckets = LinkedHashMap<TvActionCategory, MutableList<TvSelectionAction>>().apply {
                    TvActionCategory.entries.forEach { put(it, mutableListOf()) }
                }
                for (item in actions) {
                    val category = TvSelectionActionPartitioner.categoryForActionId(item.id)
                    buckets[category]?.add(
                        TvSelectionAction(
                            id = item.id,
                            label = item.label,
                            defaultIconRes = item.defaultIconRes,
                            customIconId = item.customIconId,
                            category = category,
                            isDanger = item.id == TvSelectionActionPartitioner.ID_DELETE,
                            action = item.action
                        )
                    )
                }
                val sections = buckets.entries
                    .filter { it.value.isNotEmpty() }
                    .map { TvDrawerSection(it.key, it.value) }

                TvSelectionActionDrawer(
                    context = activity,
                    subtitle = file.name,
                    sections = sections,
                    onDismissReturnFocus = { callbacks.onDismissReturnFocus?.invoke() }
                ).show()
            } else {
                FileToolsBottomSheet.newInstance(
                    actions = actions,
                    title = activity.getString(R.string.viewer_menu_tools),
                    subtitle = file.name
                ).show(activity.supportFragmentManager, FileToolsBottomSheet.TAG)
            }
        }
    }

    fun buildSingleFileToolActions(
        activity: AppCompatActivity,
        file: File,
        isTv: Boolean,
        isNetwork: Boolean,
        isHidden: Boolean = false,
        contentUriOverride: Uri? = null,
        callbacks: Callbacks
    ): List<FileToolsBottomSheet.ActionItem> {
        val list = mutableListOf<FileToolsBottomSheet.ActionItem>()
        val pm = ToolbarIconsPreferenceManager
        val isImage = file.extension.lowercase() in FileViewerRouter.IMAGE_EXTENSIONS
        val isGif = file.extension.equals("gif", ignoreCase = true)

        // 1. Copy / Move
        if (!isNetwork && pm.isIconEnabled(activity, pm.KEY_COPY)) {
            list.add(
                FileToolsBottomSheet.ActionItem(
                    "copy",
                    activity.getString(R.string.action_copy),
                    R.drawable.ic_copy,
                    "toolbar_copy"
                ) {
                    if (callbacks.onTransfer != null) {
                        callbacks.onTransfer.invoke()
                    } else {
                        FileClipboard.set(listOf(file), FileClipboard.Operation.COPY)
                        Toast.makeText(activity, R.string.action_copy, Toast.LENGTH_SHORT).show()
                    }
                }
            )
        }
        if (!isNetwork && pm.isIconEnabled(activity, pm.KEY_MOVE)) {
            list.add(
                FileToolsBottomSheet.ActionItem(
                    "move",
                    activity.getString(R.string.action_move),
                    R.drawable.ic_move,
                    "toolbar_move"
                ) {
                    if (callbacks.onTransfer != null) {
                        callbacks.onTransfer.invoke()
                    } else {
                        FileClipboard.set(listOf(file), FileClipboard.Operation.MOVE)
                        Toast.makeText(activity, R.string.action_move, Toast.LENGTH_SHORT).show()
                    }
                }
            )
        }

        // 2. Rename (only on local/SAF or when network rename callback is provided)
        if ((!isNetwork || callbacks.onRename != null) && pm.isIconEnabled(activity, pm.KEY_RENAME)) {
            list.add(
                FileToolsBottomSheet.ActionItem(
                    "rename",
                    activity.getString(R.string.action_rename),
                    R.drawable.ic_rename,
                    "toolbar_rename"
                ) {
                    if (callbacks.onRename != null) {
                        callbacks.onRename.invoke()
                    } else {
                        showLocalRenameDialog(activity, file, isTv, callbacks.onDismissReturnFocus) { newFile ->
                            callbacks.onFileRenamed?.invoke(newFile)
                        }
                    }
                }
            )
        }

        // 3. Delete (only on local/SAF or when network delete callback is provided)
        if ((!isNetwork || callbacks.onDelete != null) && pm.isIconEnabled(activity, pm.KEY_DELETE)) {
            list.add(
                FileToolsBottomSheet.ActionItem(
                    "delete",
                    activity.getString(R.string.action_delete),
                    R.drawable.ic_delete,
                    "toolbar_delete"
                ) {
                    if (callbacks.onDelete != null) {
                        callbacks.onDelete.invoke()
                    } else {
                        showLocalDeleteDialog(activity, file, isTv, callbacks.onDismissReturnFocus) {
                            callbacks.onFileDeleted?.invoke()
                        }
                    }
                }
            )
        }

        // 4. Share
        if (!isNetwork && pm.isIconEnabled(activity, pm.KEY_SHARE)) {
            list.add(
                FileToolsBottomSheet.ActionItem(
                    "share",
                    activity.getString(R.string.action_share),
                    R.drawable.ic_share,
                    "toolbar_share"
                ) {
                    shareFile(activity, file, contentUriOverride)
                }
            )
        }

        // 5. Open With & Open As
        if (!isNetwork && pm.isIconEnabled(activity, pm.KEY_OPEN_WITH)) {
            list.add(
                FileToolsBottomSheet.ActionItem(
                    "open_with",
                    activity.getString(R.string.toolbar_open_with),
                    R.drawable.ic_apps,
                    "toolbar_open_with"
                ) {
                    FileViewerRouter.showOpenWithDialog(activity, file, isNetwork = false)
                }
            )
        }
        if (!isNetwork && pm.isIconEnabled(activity, pm.KEY_OPEN_AS)) {
            list.add(
                FileToolsBottomSheet.ActionItem(
                    "open_as",
                    activity.getString(R.string.toolbar_open_as),
                    R.drawable.ic_apps,
                    "toolbar_open_as"
                ) {
                    OpenAsBottomSheet.newInstance(file.absolutePath, file.name, false)
                        .show(activity.supportFragmentManager, OpenAsBottomSheet.TAG)
                }
            )
        }

        // 6. Convert to PDF
        if (!isNetwork && isImage && !isGif && callbacks.onConvertToPdf != null) {
            list.add(
                FileToolsBottomSheet.ActionItem(
                    "convert_pdf",
                    activity.getString(R.string.pdf_convert_title),
                    R.drawable.ic_file_pdf,
                    "toolbar_convert_pdf"
                ) {
                    callbacks.onConvertToPdf.invoke()
                }
            )
        }

        // 7. Compress Image
        if (!isNetwork && isImage && pm.isIconEnabled(activity, pm.KEY_IMAGE_COMPRESS)) {
            list.add(
                FileToolsBottomSheet.ActionItem(
                    "image_compress",
                    activity.getString(R.string.action_compress_image),
                    R.drawable.ic_compress_image,
                    "toolbar_image_compress"
                ) {
                    activity.startActivity(
                        Intent(activity, ImageCompressActivity::class.java).apply {
                            putStringArrayListExtra(
                                ImageCompressActivity.EXTRA_FILE_PATHS,
                                arrayListOf(file.absolutePath)
                            )
                        }
                    )
                }
            )
        }

        // 8. EXIF Tools (Mobile only)
        if (!isNetwork && isImage && !isTv && pm.isIconEnabled(activity, pm.KEY_EXIF_TOOLS)) {
            list.add(
                FileToolsBottomSheet.ActionItem(
                    "exif_tools",
                    activity.getString(R.string.action_exif_cleaner_renamer),
                    R.drawable.ic_exif_cleaner,
                    "toolbar_exif_cleaner"
                ) {
                    activity.startActivity(
                        Intent(activity, ExifToolsActivity::class.java).apply {
                            putStringArrayListExtra(
                                ExifToolsActivity.EXTRA_FILE_PATHS,
                                arrayListOf(file.absolutePath)
                            )
                        }
                    )
                }
            )
        }

        // 9. Set Home / Lock Wallpaper (Mobile only)
        if (!isNetwork && isImage && !isTv) {
            if (pm.isIconEnabled(activity, pm.KEY_SET_HOME_WALLPAPER)) {
                list.add(
                    FileToolsBottomSheet.ActionItem(
                        "set_home_wallpaper",
                        activity.getString(R.string.action_set_home_wallpaper),
                        R.drawable.ic_wallpaper_home,
                        "toolbar_set_home_wallpaper"
                    ) {
                        WallpaperHelper.showConfirmDialog(activity, file.name, WallpaperManager.FLAG_SYSTEM) {
                            activity.lifecycleScope.launch(Dispatchers.IO) {
                                val ok = WallpaperHelper.setWallpaper(activity, file, WallpaperManager.FLAG_SYSTEM)
                                withContext(Dispatchers.Main) {
                                    if (activity.isFinishing || activity.isDestroyed) return@withContext
                                    val msg = if (ok) R.string.toast_wallpaper_set_home_success else R.string.toast_wallpaper_set_failed
                                    Toast.makeText(activity, msg, Toast.LENGTH_SHORT).show()
                                }
                            }
                        }
                    }
                )
            }
            if (pm.isIconEnabled(activity, pm.KEY_SET_LOCK_WALLPAPER)) {
                list.add(
                    FileToolsBottomSheet.ActionItem(
                        "set_lock_wallpaper",
                        activity.getString(R.string.action_set_lock_wallpaper),
                        R.drawable.ic_wallpaper_lock,
                        "toolbar_set_lock_wallpaper"
                    ) {
                        WallpaperHelper.showConfirmDialog(activity, file.name, WallpaperManager.FLAG_LOCK) {
                            activity.lifecycleScope.launch(Dispatchers.IO) {
                                val ok = WallpaperHelper.setWallpaper(activity, file, WallpaperManager.FLAG_LOCK)
                                withContext(Dispatchers.Main) {
                                    if (activity.isFinishing || activity.isDestroyed) return@withContext
                                    val msg = if (ok) R.string.toast_wallpaper_set_lock_success else R.string.toast_wallpaper_set_failed
                                    Toast.makeText(activity, msg, Toast.LENGTH_SHORT).show()
                                }
                            }
                        }
                    }
                )
            }
        }

        // 10. Privacy toggles (Hide/Unhide, Protect/Unprotect, Pin/Unpin)
        if (!isNetwork) {
            if (!isHidden && pm.isIconEnabled(activity, pm.KEY_HIDE)) {
                list.add(
                    FileToolsBottomSheet.ActionItem("hide", activity.getString(R.string.hide), R.drawable.ic_eye_off, "toolbar_hide") {
                        activity.lifecycleScope.launch(Dispatchers.IO) {
                            HiddenFilesManager.hide(file.absolutePath)
                            withContext(Dispatchers.Main) {
                                if (activity.isFinishing || activity.isDestroyed) return@withContext
                                Toast.makeText(activity, activity.getString(R.string.toast_hidden_success, 1), Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                )
            } else if (isHidden && pm.isIconEnabled(activity, pm.KEY_UNHIDE)) {
                list.add(
                    FileToolsBottomSheet.ActionItem("unhide", activity.getString(R.string.unhide), R.drawable.ic_eye, "toolbar_unhide") {
                        activity.lifecycleScope.launch(Dispatchers.IO) {
                            HiddenFilesManager.unhide(file.absolutePath)
                            withContext(Dispatchers.Main) {
                                if (activity.isFinishing || activity.isDestroyed) return@withContext
                                Toast.makeText(activity, activity.getString(R.string.toast_unhidden_success, 1), Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                )
            }

            val isProtected = ProtectedFilesManager.isProtected(activity, file.absolutePath)
            if (!isProtected && pm.isIconEnabled(activity, pm.KEY_PROTECT)) {
                list.add(
                    FileToolsBottomSheet.ActionItem("protect", activity.getString(R.string.protect), R.drawable.ic_shield_protected, "toolbar_protect") {
                        activity.lifecycleScope.launch(Dispatchers.IO) {
                            ProtectedFilesManager.setProtected(activity, file.absolutePath, protected = true)
                            withContext(Dispatchers.Main) {
                                if (activity.isFinishing || activity.isDestroyed) return@withContext
                                Toast.makeText(activity, activity.getString(R.string.toast_protected_success, 1), Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                )
            } else if (isProtected && pm.isIconEnabled(activity, pm.KEY_UNPROTECT)) {
                list.add(
                    FileToolsBottomSheet.ActionItem("unprotect", activity.getString(R.string.unprotect), R.drawable.ic_shield_unprotected, "toolbar_unprotect") {
                        activity.lifecycleScope.launch(Dispatchers.IO) {
                            ProtectedFilesManager.setProtected(activity, file.absolutePath, protected = false)
                            withContext(Dispatchers.Main) {
                                if (activity.isFinishing || activity.isDestroyed) return@withContext
                                Toast.makeText(activity, activity.getString(R.string.toast_unprotected_success, 1), Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                )
            }

            val isPinned = PinnedFilesManager.isPinned(activity, file.absolutePath)
            if (!isPinned && pm.isIconEnabled(activity, pm.KEY_PIN)) {
                list.add(
                    FileToolsBottomSheet.ActionItem("pin", activity.getString(R.string.pin), R.drawable.ic_paperclip, "toolbar_pin") {
                        activity.lifecycleScope.launch(Dispatchers.IO) {
                            PinnedFilesManager.setPinned(activity, file.absolutePath, pinned = true)
                            withContext(Dispatchers.Main) {
                                if (activity.isFinishing || activity.isDestroyed) return@withContext
                                Toast.makeText(activity, activity.getString(R.string.toast_pinned_success, 1), Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                )
            } else if (isPinned && pm.isIconEnabled(activity, pm.KEY_UNPIN)) {
                list.add(
                    FileToolsBottomSheet.ActionItem("unpin", activity.getString(R.string.unpin), R.drawable.ic_paperclip_off, "toolbar_unpin") {
                        activity.lifecycleScope.launch(Dispatchers.IO) {
                            PinnedFilesManager.setPinned(activity, file.absolutePath, pinned = false)
                            withContext(Dispatchers.Main) {
                                if (activity.isFinishing || activity.isDestroyed) return@withContext
                                Toast.makeText(activity, activity.getString(R.string.toast_unpinned_success, 1), Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                )
            }
        }

        if (!isNetwork) {
            if (pm.isIconEnabled(activity, pm.KEY_CHECKSUM)) {
                list.add(
                    FileToolsBottomSheet.ActionItem(
                        "checksum",
                        activity.getString(R.string.action_checksum),
                        R.drawable.ic_checksum,
                        "toolbar_checksum"
                    ) {
                        val sources = listOf(LocalFileSource(file))
                        ChecksumDialogFragment.newInstance(sources)
                            .show(activity.supportFragmentManager, ChecksumDialogFragment.TAG)
                    }
                )
            }
        }

        return list
    }

    private fun isValidFileName(name: String): Boolean {
        if (name.isEmpty() || name == "." || name == "..") return false
        if (name.contains('/') || name.contains('\\') || name.contains('\u0000')) return false
        return true
    }

    fun showLocalRenameDialog(
        activity: AppCompatActivity,
        file: File,
        isTv: Boolean,
        onDismissReturnFocus: (() -> Unit)? = null,
        onRenamed: (File) -> Unit
    ) {
        if (activity.isFinishing || activity.isDestroyed) return
        val layoutRes = if (isTv) R.layout.dialog_file_rename_tv else R.layout.dialog_file_rename
        val view = LayoutInflater.from(activity).inflate(layoutRes, null)
        val input = view.findViewById<EditText>(R.id.editFileName)
        view.findViewById<TextView>(R.id.txtOriginalName)?.text = file.name
        input?.setText(file.name)
        val dotIdx = file.name.lastIndexOf('.')
        if (dotIdx > 0) input?.setSelection(0, dotIdx) else input?.selectAll()

        val dialog = MaterialAlertDialogBuilder(activity, R.style.UFM_Dialog)
            .setView(view)
            .create()

        dialog.setOnDismissListener { onDismissReturnFocus?.invoke() }
        view.findViewById<View>(R.id.btnCancel)?.setOnClickListener { dialog.dismiss() }
        view.findViewById<View>(R.id.btnSaveRename)?.setOnClickListener {
            val newName = input?.text?.toString()?.trim().orEmpty()
            if (newName == file.name) {
                dialog.dismiss()
                return@setOnClickListener
            }
            if (!isValidFileName(newName)) {
                Toast.makeText(activity, R.string.rename_invalid_filename, Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            dialog.dismiss()
            activity.lifecycleScope.launch(Dispatchers.IO) {
                val oldPath = file.absolutePath
                val isSaf = SafTreeManager.isSaf(activity, file)
                val newFile: File? = if (isSaf) {
                    val ok = SafTreeManager.rename(activity, oldPath, newName)
                    if (ok) {
                        val parent = file.parentFile?.absolutePath.orEmpty()
                        val newPath = SafTreeManager.getSafChildPath(parent, newName)
                        SafFile(
                            pathname = newPath,
                            isDir = false,
                            docLength = file.length(),
                            docLastModified = file.lastModified(),
                            documentUri = SafTreeManager.getDocumentUriForPath(activity, newPath)
                        )
                    } else null
                } else {
                    val target = File(file.parentFile, newName)
                    if (!target.exists() && file.renameTo(target)) {
                        MediaScannerNotifier.scanFile(activity, file)
                        MediaScannerNotifier.scanFile(activity, target)
                        target
                    } else null
                }
                if (newFile != null) {
                    try {
                        UfmApplication.indexingRepository.deleteTreeFromIndex(oldPath)
                    } catch (_: Throwable) {}
                }
                withContext(Dispatchers.Main) {
                    if (activity.isFinishing || activity.isDestroyed) return@withContext
                    if (newFile != null) {
                        Toast.makeText(activity, R.string.rename_success, Toast.LENGTH_SHORT).show()
                        onRenamed(newFile)
                    } else {
                        Toast.makeText(activity, R.string.rename_error, Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
        dialog.show()
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        input?.requestFocus()
    }

    fun showLocalDeleteDialog(
        activity: AppCompatActivity,
        file: File,
        isTv: Boolean,
        onDismissReturnFocus: (() -> Unit)? = null,
        onDeleted: () -> Unit
    ) {
        if (activity.isFinishing || activity.isDestroyed) return
        if (ProtectedFilesManager.isOrContainsProtected(activity, file.absolutePath)) {
            ProtectedFilesManager.showProtectedDeleteDialog(activity, isTv)
            return
        }
        val recycleEnabled = FolderDeleteRulesManager.resolveForLocalItem(activity, file).shouldMoveToRecycleBin

        val layoutRes = if (isTv) R.layout.dialog_file_delete_confirm_tv else R.layout.dialog_file_delete_confirm
        val view = LayoutInflater.from(activity).inflate(layoutRes, null)
        val txtTitle = view.findViewById<TextView>(R.id.txtTitle)
        val txtDeleteMessage = view.findViewById<TextView>(R.id.txtDeleteMessage)
        val btnDeleteConfirm = view.findViewById<View>(R.id.btnDeleteConfirm)

        var isForcePermanent: () -> Boolean = { false }
        if (recycleEnabled) {
            DeleteFlowDialogHelper.applyRecycleBinDialogCopy(
                context = activity,
                txtTitle = txtTitle,
                txtDeleteMessage = txtDeleteMessage,
                btnConfirm = btnDeleteConfirm as? TextView,
                totalCount = 1,
                folderCount = 0,
                fileCount = 1,
                singleItemName = file.name,
                forcePermanent = false
            )
            isForcePermanent = DeleteFlowDialogHelper.bindPermanentDeleteToggle(view, isTv) { checked ->
                DeleteFlowDialogHelper.applyRecycleBinDialogCopy(
                    context = activity,
                    txtTitle = txtTitle,
                    txtDeleteMessage = txtDeleteMessage,
                    btnConfirm = btnDeleteConfirm as? TextView,
                    totalCount = 1,
                    folderCount = 0,
                    fileCount = 1,
                    singleItemName = file.name,
                    forcePermanent = checked
                )
            }
        } else {
            txtTitle?.text = activity.getString(R.string.delete_title)
            txtDeleteMessage?.text = activity.getString(R.string.delete_single_confirm, file.name)
            (btnDeleteConfirm as? TextView)?.text = activity.getString(R.string.delete_confirm)
        }

        val dialog = MaterialAlertDialogBuilder(activity, R.style.UFM_Dialog)
            .setView(view)
            .create()

        dialog.setOnDismissListener { onDismissReturnFocus?.invoke() }
        view.findViewById<View>(R.id.btnCancel)?.setOnClickListener { dialog.dismiss() }
        btnDeleteConfirm?.setOnClickListener {
            val shouldRecycle = recycleEnabled && !isForcePermanent()
            dialog.dismiss()
            activity.lifecycleScope.launch(Dispatchers.IO) {
                val isSaf = SafTreeManager.isSaf(activity, file)
                val deleted = if (shouldRecycle) {
                    val (storageId, storageType, _) = IndexingRepository.resolveStorageForPath(file.absolutePath)
                    RecycleBinManager.moveToTrash(activity, file, storageType, storageId, storageId)
                } else if (isSaf) {
                    SafTreeManager.delete(activity, file.absolutePath)
                } else {
                    val ok = file.delete()
                    if (ok) MediaScannerNotifier.scanFile(activity, file)
                    ok
                }
                if (deleted) {
                    UfmApplication.indexingRepository.deleteTreeFromIndex(file.absolutePath)
                }
                withContext(Dispatchers.Main) {
                    if (activity.isFinishing || activity.isDestroyed) return@withContext
                    if (deleted) {
                        val msg = if (shouldRecycle) {
                            activity.getString(R.string.item_moved_to_recycle_bin, file.name)
                        } else {
                            activity.getString(R.string.delete_success, 1)
                        }
                        Toast.makeText(activity, msg, Toast.LENGTH_SHORT).show()
                        onDeleted()
                    } else {
                        Toast.makeText(activity, R.string.delete_error, Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
        dialog.show()
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
    }
}
