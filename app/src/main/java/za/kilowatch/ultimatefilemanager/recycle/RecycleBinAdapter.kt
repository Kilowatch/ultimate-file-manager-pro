package za.kilowatch.ultimatefilemanager.recycle

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import coil3.asImage
import coil3.load
import coil3.request.crossfade
import coil3.request.allowHardware
import coil3.size.Scale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.settings.IconCustomizationManager
import za.kilowatch.ultimatefilemanager.settings.IconTapEditModePreferenceManager
import za.kilowatch.ultimatefilemanager.util.ApkIconHelper
import za.kilowatch.ultimatefilemanager.util.FileTypeIconProvider
import java.io.File
import za.kilowatch.ultimatefilemanager.network.toNetworkShare
import java.text.SimpleDateFormat

import java.util.Date
import java.util.Locale

/**
 * Pure-Kotlin selection state tracker for Recycle Bin items, keeping multi-selection
 * transitions testable without Android framework dependencies.
 */
internal class RecycleBinSelectionState {
    private val selectedIds = mutableSetOf<Long>()
    var isSelectionMode: Boolean = false
        private set

    fun isSelected(id: Long): Boolean = selectedIds.contains(id)
    fun getSelectedIds(): Set<Long> = selectedIds.toSet()
    fun getSelectedCount(): Int = selectedIds.size

    fun enterSelectionMode(id: Long) {
        isSelectionMode = true
        selectedIds.add(id)
    }

    fun exitSelectionMode() {
        isSelectionMode = false
        selectedIds.clear()
    }

    fun toggleSelection(id: Long) {
        if (selectedIds.contains(id)) {
            selectedIds.remove(id)
            if (selectedIds.isEmpty()) {
                isSelectionMode = false
            }
        } else {
            selectedIds.add(id)
            isSelectionMode = true
        }
    }

    fun selectAll(allIds: Iterable<Long>) {
        selectedIds.addAll(allIds)
        isSelectionMode = selectedIds.isNotEmpty()
    }

    fun setSelectedIds(ids: Collection<Long>) {
        selectedIds.clear()
        selectedIds.addAll(ids)
        isSelectionMode = selectedIds.isNotEmpty()
    }

    fun pruneSelection(currentIds: Set<Long>): Boolean {
        if (selectedIds.isEmpty()) return false
        val before = selectedIds.size
        selectedIds.retainAll(currentIds)
        if (selectedIds.isEmpty()) {
            isSelectionMode = false
        }
        return selectedIds.size != before
    }
}

class RecycleBinAdapter(
    private val isTv: Boolean,
    private val onItemClick: (RecycleBinEntity) -> Unit,
    private val onSelectionChanged: () -> Unit
) : ListAdapter<RecycleBinEntity, RecycleBinAdapter.ViewHolder>(DiffCallback()) {

    private companion object {
        const val PAYLOAD_SELECTION = "selection"
    }

    private val adapterScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val dateFormatter = ThreadLocal.withInitial {
        SimpleDateFormat("MMM dd, yyyy", Locale.getDefault())
    }

    private val selectionState = RecycleBinSelectionState()

    fun cancelJobs() {
        adapterScope.cancel()
    }

    fun isSelectionMode() = selectionState.isSelectionMode
    fun getSelectedIds(): Set<Long> = selectionState.getSelectedIds()
    fun getSelectedCount() = selectionState.getSelectedCount()

    private fun notifySelectionVisuals() {
        if (itemCount > 0) {
            notifyItemRangeChanged(0, itemCount, PAYLOAD_SELECTION)
        }
        onSelectionChanged()
    }

    fun enterSelectionMode(id: Long) {
        selectionState.enterSelectionMode(id)
        notifySelectionVisuals()
    }

    fun exitSelectionMode() {
        selectionState.exitSelectionMode()
        notifySelectionVisuals()
    }

    fun toggleSelection(id: Long) {
        selectionState.toggleSelection(id)
        notifySelectionVisuals()
    }

    fun selectAll() {
        val allIds = (0 until itemCount).mapNotNull { getItem(it)?.id }
        selectionState.selectAll(allIds)
        notifySelectionVisuals()
    }

    /**
     * Replaces the active selection with [ids] (e.g. retaining only failed items after a
     * partial batch operation) and updates selection mode and row visuals accordingly.
     */
    fun setSelectedIds(ids: Collection<Long>) {
        selectionState.setSelectedIds(ids)
        notifySelectionVisuals()
    }

    /**
     * Drops any selected IDs that are no longer present in [current] (e.g. an entry was
     * auto-deleted or restored elsewhere while the app was backgrounded). Called before
     * [submitList] so the selection bar count reflects only still-existing entries.
     */
    fun pruneSelection(current: List<RecycleBinEntity>) {
        val currentIds = current.mapTo(HashSet()) { it.id }
        if (selectionState.pruneSelection(currentIds)) {
            notifySelectionVisuals()
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val layout = if (isTv) R.layout.item_recycle_bin_tv else R.layout.item_recycle_bin
        val view = LayoutInflater.from(parent.context).inflate(layout, parent, false)
        return ViewHolder(view)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int, payloads: MutableList<Any>) {
        if (payloads.contains(PAYLOAD_SELECTION)) {
            holder.bindSelectionState(getItem(position))
        } else {
            super.onBindViewHolder(holder, position, payloads)
        }
    }

    override fun onViewRecycled(holder: ViewHolder) {
        holder.cancelPendingJob()
        super.onViewRecycled(holder)
    }

    inner class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        private val imgFileIcon: ImageView = view.findViewById(R.id.imgFileIcon)
        private val iconContainer: View = view.findViewById(R.id.iconContainer) ?: imgFileIcon
        private val txtFileName: TextView = view.findViewById(R.id.txtFileName)
        private val txtFileInfo: TextView = view.findViewById(R.id.txtFileInfo)
        private val txtDateDeleted: TextView = view.findViewById(R.id.txtDateDeleted)
        private val checkSelect: CheckBox? = view.findViewById(R.id.checkSelect)
        private var apkJob: Job? = null
        private var coilDisposable: coil3.request.Disposable? = null

        fun cancelPendingJob() {
            apkJob?.cancel()
            apkJob = null
            coilDisposable?.dispose()
            coilDisposable = null
        }

        fun bindSelectionState(entity: RecycleBinEntity) {
            val inSelectionMode = selectionState.isSelectionMode
            val isSelected = inSelectionMode && selectionState.isSelected(entity.id)
            itemView.isSelected = isSelected
            checkSelect?.isClickable = false
            checkSelect?.isFocusable = false
            if (inSelectionMode) {
                checkSelect?.visibility = View.VISIBLE
                checkSelect?.isChecked = isSelected
            } else {
                checkSelect?.visibility = View.GONE
                checkSelect?.isChecked = false
            }
        }

        fun bind(entity: RecycleBinEntity) {
            cancelPendingJob()
            txtFileInfo.tag = entity.id
            imgFileIcon.tag = null
            txtFileName.text = za.kilowatch.ultimatefilemanager.settings.FileNameDisplayHelper.formatDisplayName(
                entity.fileName,
                isDirectory = entity.isDirectory,
                showExtensions = za.kilowatch.ultimatefilemanager.settings.ScrollingTextPreferenceManager.isShowFileExtensions(itemView.context)
            )

            val isLocal = entity.trashPath.startsWith("/")
            val sourceTag = if (isLocal) entity.storageLabel else "${entity.storageType} · ${entity.storageLabel}"
            txtFileInfo.text = if (entity.isDirectory) {
                sourceTag
            } else if (entity.fileSize > 0) {
                android.text.format.Formatter.formatFileSize(itemView.context, entity.fileSize) + " · $sourceTag"
            } else {
                sourceTag
            }

            val now = System.currentTimeMillis()
            val diff = now - entity.dateDeleted
            val timeAgo = when {
                diff < 60_000 -> "Just now"
                diff < 3_600_000 -> "${diff / 60_000}m ago"
                diff < 86_400_000 -> "${diff / 3_600_000}h ago"
                diff < 604_800_000 -> "${diff / 86_400_000}d ago"
                else -> {
                    dateFormatter.get()!!.format(Date(entity.dateDeleted))
                }
            }

            val autoDays = za.kilowatch.ultimatefilemanager.recycle.RecycleBinSettingsManager.getAutoDeleteDays(itemView.context)
            if (autoDays > 0) {
                val expiresMs = entity.dateDeleted + (autoDays * 86400000L)
                val remainingMs = expiresMs - now
                val remainingDays = (remainingMs / 86400000L).toInt()
                val expiryText = when {
                    remainingDays > 1 -> itemView.context.getString(R.string.recycle_bin_expires_in, remainingDays)
                    remainingDays == 1 -> itemView.context.getString(R.string.recycle_bin_expires_in, 1)
                    remainingDays == 0 -> itemView.context.getString(R.string.recycle_bin_expires_today)
                    else -> itemView.context.getString(R.string.recycle_bin_expired)
                }
                txtDateDeleted.text = "$timeAgo · $expiryText"
            } else {
                txtDateDeleted.text = timeAgo
            }

            val ext = entity.extension.lowercase()
            val iconRes = FileTypeIconProvider.iconForExtension(itemView.context, ext)

            if (entity.isDirectory) {
                imgFileIcon.scaleType = ImageView.ScaleType.FIT_CENTER
                IconCustomizationManager.applyFolderIcon(itemView.context, imgFileIcon, isNetwork = !isLocal)
                apkJob = adapterScope.launch(Dispatchers.IO) {
                    try {
                        if (isLocal) {
                            val dir = File(entity.trashPath)
                            if (dir.isDirectory) {
                                val files = dir.listFiles() ?: emptyArray()
                                val fileCount = files.count { it.isFile }
                                val folderCount = files.count { it.isDirectory }
                                val totalSize = files.sumOf { if (it.isFile) it.length() else 0L }
                                val info = buildInfoString(fileCount, folderCount, totalSize, itemView.context)
                                if (info.isNotEmpty()) {
                                    withContext(Dispatchers.Main) {
                                        if (txtFileInfo.tag == entity.id) {
                                            txtFileInfo.text = "$info · $sourceTag"
                                        }
                                    }
                                }
                            }
                        } else {
                            // Network directory: try to list remote files
                            val share = resolveShareFromRepo(entity.storageId, entity.storageType)
                            if (share != null) {
                                val netFiles = when (share.type) {
                                    za.kilowatch.ultimatefilemanager.network.ShareType.SMB -> za.kilowatch.ultimatefilemanager.network.SmbShareClient.listFiles(share, entity.trashPath)
                                    za.kilowatch.ultimatefilemanager.network.ShareType.FTP -> za.kilowatch.ultimatefilemanager.network.FtpShareClient.listFiles(share, entity.trashPath)
                                    za.kilowatch.ultimatefilemanager.network.ShareType.SFTP, za.kilowatch.ultimatefilemanager.network.ShareType.SCP -> za.kilowatch.ultimatefilemanager.network.SshShareClient.listFiles(share, entity.trashPath)
                                    za.kilowatch.ultimatefilemanager.network.ShareType.NFS -> za.kilowatch.ultimatefilemanager.network.NfsShareClient.listFiles(share, entity.trashPath)
                                    za.kilowatch.ultimatefilemanager.network.ShareType.TV -> za.kilowatch.ultimatefilemanager.network.TvShareClient.listFiles(share, entity.trashPath)
                                    za.kilowatch.ultimatefilemanager.network.ShareType.ONEDRIVE -> za.kilowatch.ultimatefilemanager.network.OnedriveShareClient.listFiles(share, entity.trashPath)
                                    za.kilowatch.ultimatefilemanager.network.ShareType.GOOGLE_DRIVE -> za.kilowatch.ultimatefilemanager.network.GoogleDriveShareClient.listFiles(share, entity.trashPath)
                                    za.kilowatch.ultimatefilemanager.network.ShareType.DROPBOX -> za.kilowatch.ultimatefilemanager.network.DropboxShareClient.listFiles(share, entity.trashPath)
                                    za.kilowatch.ultimatefilemanager.network.ShareType.AWS_S3, za.kilowatch.ultimatefilemanager.network.ShareType.IDRIVE_E2 -> za.kilowatch.ultimatefilemanager.network.S3ShareClient.listFiles(share, entity.trashPath)
                                    za.kilowatch.ultimatefilemanager.network.ShareType.WEBDAV -> za.kilowatch.ultimatefilemanager.network.WebDavShareClient.listFiles(share, entity.trashPath)
                                    za.kilowatch.ultimatefilemanager.network.ShareType.DLNA -> za.kilowatch.ultimatefilemanager.network.DlnaShareClient.listFiles(share, entity.trashPath)
                                }
                                val fileCount = netFiles.count { !it.isDirectory }
                                val folderCount = netFiles.count { it.isDirectory }
                                val totalSize = netFiles.sumOf { it.size }
                                val info = buildInfoString(fileCount, folderCount, totalSize, itemView.context)
                                if (info.isNotEmpty()) {
                                    withContext(Dispatchers.Main) {
                                        if (txtFileInfo.tag == entity.id) {
                                            txtFileInfo.text = "$info · $sourceTag"
                                        }
                                    }
                                }
                            }
                        }
                    } catch (_: Exception) {}
                }
            } else if (isLocal) {
                val file = File(entity.trashPath)
                if (file.exists()) {
                    val placeholderImage = androidx.core.content.ContextCompat.getDrawable(
                        itemView.context, R.drawable.ic_photo_video
                    )?.asImage()

                    val isImage = ext in za.kilowatch.ultimatefilemanager.viewer.FileViewerRouter.IMAGE_EXTENSIONS
                    val isApk = ApkIconHelper.isApkOrBundle(ext)
                    val isVideo = ext in za.kilowatch.ultimatefilemanager.viewer.FileViewerRouter.VIDEO_EXTENSIONS
                    val isDoc = za.kilowatch.ultimatefilemanager.viewer.FileViewerRouter.isDocumentThumbnailSupported(ext, entity.fileName) &&
                        za.kilowatch.ultimatefilemanager.settings.ThumbnailPreferenceManager.isDocumentThumbnailsActive(itemView.context)

                    when {
                        isImage -> {
                            imgFileIcon.imageTintList = null
                            imgFileIcon.scaleType = ImageView.ScaleType.CENTER_CROP
                            coilDisposable = imgFileIcon.load(file) {
                                crossfade(200)
                                allowHardware(false)
                                scale(Scale.FILL)
                                placeholder(placeholderImage)
                                error(placeholderImage)
                            }
                        }
                        isApk -> {
                            imgFileIcon.imageTintList = null
                            imgFileIcon.scaleType = ImageView.ScaleType.CENTER_INSIDE
                            imgFileIcon.tag = file.absolutePath
                            imgFileIcon.setImageResource(FileTypeIconProvider.iconForFile(itemView.context, file))
                            apkJob = adapterScope.launch(Dispatchers.IO) {
                                val drawable = resolveApkIcon(file)
                                withContext(Dispatchers.Main) {
                                    if (imgFileIcon.tag == file.absolutePath && drawable != null) {
                                        imgFileIcon.scaleType = ImageView.ScaleType.CENTER_INSIDE
                                        coilDisposable = imgFileIcon.load(drawable) {
                                            crossfade(150)
                                            allowHardware(false)
                                        }
                                    }
                                }
                            }
                        }
                        isVideo -> {
                            imgFileIcon.imageTintList = null
                            imgFileIcon.scaleType = ImageView.ScaleType.CENTER_CROP
                            imgFileIcon.setImageResource(iconRes)
                        }
                        isDoc -> {
                            imgFileIcon.scaleType = ImageView.ScaleType.FIT_CENTER
                            IconCustomizationManager.applyFileExtensionIcon(itemView.context, imgFileIcon, ext)
                            imgFileIcon.tag = file.absolutePath
                            apkJob = adapterScope.launch(Dispatchers.IO) {
                                val localPath = za.kilowatch.ultimatefilemanager.settings.LocalThumbnailCacheManager
                                    .getInstance(itemView.context)
                                    .getThumbnail(file)
                                if (localPath != null && File(localPath).exists()) {
                                    withContext(Dispatchers.Main) {
                                        if (imgFileIcon.tag == file.absolutePath) {
                                            imgFileIcon.imageTintList = null
                                            imgFileIcon.scaleType = ImageView.ScaleType.CENTER_CROP
                                            coilDisposable = imgFileIcon.load(File(localPath)) {
                                                crossfade(200)
                                                allowHardware(false)
                                                scale(Scale.FILL)
                                                listener(
                                                    onError = { _, _ ->
                                                        if (imgFileIcon.tag == file.absolutePath) {
                                                            imgFileIcon.scaleType = ImageView.ScaleType.FIT_CENTER
                                                            IconCustomizationManager.applyFileExtensionIcon(itemView.context, imgFileIcon, ext)
                                                        }
                                                    }
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        else -> {
                            imgFileIcon.scaleType = ImageView.ScaleType.FIT_CENTER
                            IconCustomizationManager.applyFileExtensionIcon(itemView.context, imgFileIcon, ext)
                        }
                    }
                } else {
                    imgFileIcon.scaleType = ImageView.ScaleType.FIT_CENTER
                    IconCustomizationManager.applyFileExtensionIcon(itemView.context, imgFileIcon, ext)
                }
            } else {
                val isDoc = za.kilowatch.ultimatefilemanager.viewer.FileViewerRouter.isDocumentThumbnailSupported(ext, entity.fileName) &&
                    za.kilowatch.ultimatefilemanager.settings.NetworkThumbnailPreferenceManager.isDocumentThumbnailsActive(itemView.context)
                val isMedia = ext in za.kilowatch.ultimatefilemanager.viewer.FileViewerRouter.IMAGE_EXTENSIONS ||
                    ext in za.kilowatch.ultimatefilemanager.viewer.FileViewerRouter.VIDEO_EXTENSIONS ||
                    ext in ApkIconHelper.PACKAGE_EXTENSIONS ||
                    isDoc
                if (isMedia) {
                    if (isDoc) {
                        imgFileIcon.scaleType = ImageView.ScaleType.FIT_CENTER
                        IconCustomizationManager.applyFileExtensionIcon(itemView.context, imgFileIcon, ext)
                    } else {
                        imgFileIcon.imageTintList = null
                        imgFileIcon.scaleType = ImageView.ScaleType.CENTER_CROP
                        imgFileIcon.setImageResource(R.drawable.ic_photo_video)
                    }
                    val tag = entity.id.toString()
                    imgFileIcon.tag = tag
                    apkJob = adapterScope.launch(Dispatchers.IO) {
                        try {
                            val share = resolveShareFromRepo(entity.storageId, entity.storageType)
                            if (share != null) {
                                val netFile = za.kilowatch.ultimatefilemanager.network.NetworkFile(
                                    name = entity.fileName,
                                    path = entity.trashPath,
                                    isDirectory = entity.isDirectory,
                                    size = entity.fileSize
                                )
                                val cacheManager = za.kilowatch.ultimatefilemanager.settings.NetworkThumbnailCacheManager(itemView.context)
                                val localPath = cacheManager.getThumbnail(share, netFile)
                                if (localPath != null) {
                                    withContext(Dispatchers.Main) {
                                        if (imgFileIcon.tag == tag) {
                                            imgFileIcon.imageTintList = null
                                            imgFileIcon.scaleType = ImageView.ScaleType.CENTER_CROP
                                            val ph = if (isDoc) null else androidx.core.content.ContextCompat.getDrawable(
                                                itemView.context, R.drawable.ic_photo_video
                                            )?.asImage()
                                            coilDisposable = imgFileIcon.load(File(localPath)) {
                                                crossfade(200)
                                                allowHardware(false)
                                                scale(Scale.FILL)
                                                if (ph != null) {
                                                    placeholder(ph)
                                                    error(ph)
                                                }
                                                if (isDoc) {
                                                    listener(
                                                        onError = { _, _ ->
                                                            if (imgFileIcon.tag == tag) {
                                                                imgFileIcon.scaleType = ImageView.ScaleType.FIT_CENTER
                                                                IconCustomizationManager.applyFileExtensionIcon(itemView.context, imgFileIcon, ext)
                                                            }
                                                        }
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        } catch (_: Exception) {}
                    }
                } else {
                    imgFileIcon.scaleType = ImageView.ScaleType.FIT_CENTER
                    IconCustomizationManager.applyFileExtensionIcon(itemView.context, imgFileIcon, ext)
                }
            }

            bindSelectionState(entity)

            // Icon tap to enter edit/selection mode (Mobile only)
            if (!isTv && IconTapEditModePreferenceManager.isEnabled(itemView.context)) {
                iconContainer.setOnClickListener {
                    if (!selectionState.isSelectionMode) {
                        enterSelectionMode(entity.id)
                    } else {
                        toggleSelection(entity.id)
                    }
                }
            } else {
                iconContainer.setOnClickListener(null)
                iconContainer.isClickable = false
            }

            itemView.setOnClickListener {
                if (selectionState.isSelectionMode) {
                    toggleSelection(entity.id)
                } else {
                    onItemClick(entity)
                }
            }

            itemView.setOnLongClickListener {
                if (!selectionState.isSelectionMode) {
                    enterSelectionMode(entity.id)
                }
                true
            }
        }

        private suspend fun openNetworkStream(share: za.kilowatch.ultimatefilemanager.network.NetworkShare, path: String): java.io.InputStream? {
            return try {
                when (share.type) {
                    za.kilowatch.ultimatefilemanager.network.ShareType.SMB ->
                        za.kilowatch.ultimatefilemanager.network.SmbShareClient.openInputStream(share, path)
                    za.kilowatch.ultimatefilemanager.network.ShareType.FTP ->
                        za.kilowatch.ultimatefilemanager.network.FtpShareClient.openInputStream(share, path)
                    za.kilowatch.ultimatefilemanager.network.ShareType.SFTP, za.kilowatch.ultimatefilemanager.network.ShareType.SCP ->
                        za.kilowatch.ultimatefilemanager.network.SshShareClient.openInputStream(share, path)
                    za.kilowatch.ultimatefilemanager.network.ShareType.NFS ->
                        za.kilowatch.ultimatefilemanager.network.NfsShareClient.openInputStream(share, path)
                    za.kilowatch.ultimatefilemanager.network.ShareType.TV ->
                        za.kilowatch.ultimatefilemanager.network.TvShareClient.openInputStream(share, path)
                    za.kilowatch.ultimatefilemanager.network.ShareType.ONEDRIVE ->
                        za.kilowatch.ultimatefilemanager.network.OnedriveShareClient.openInputStream(share, path).first
                    za.kilowatch.ultimatefilemanager.network.ShareType.GOOGLE_DRIVE ->
                        za.kilowatch.ultimatefilemanager.network.GoogleDriveShareClient.openInputStream(share, path).first
                    za.kilowatch.ultimatefilemanager.network.ShareType.DROPBOX ->
                        za.kilowatch.ultimatefilemanager.network.DropboxShareClient.openInputStream(share, path).first
                    za.kilowatch.ultimatefilemanager.network.ShareType.AWS_S3, za.kilowatch.ultimatefilemanager.network.ShareType.IDRIVE_E2 ->
                        za.kilowatch.ultimatefilemanager.network.S3ShareClient.openInputStream(share, path).first
                    za.kilowatch.ultimatefilemanager.network.ShareType.WEBDAV ->
                        za.kilowatch.ultimatefilemanager.network.WebDavShareClient.openInputStream(share, path).first
                    za.kilowatch.ultimatefilemanager.network.ShareType.DLNA ->
                        za.kilowatch.ultimatefilemanager.network.DlnaShareClient.openInputStream(share, path)
                }
            } catch (_: Exception) { null }
        }

        private suspend fun resolveShareFromRepo(storageId: String, storageType: String): za.kilowatch.ultimatefilemanager.network.NetworkShare? {
            return try {
                val ctx = itemView.context
                val fromRepo = za.kilowatch.ultimatefilemanager.network.NetworkShareRepository.getInstance(ctx).getById(storageId)
                if (fromRepo != null) return fromRepo
                val fromOnline = za.kilowatch.ultimatefilemanager.network.OnlineStorageRepository.getInstance(ctx).getById(storageId)
                if (fromOnline != null) {
                    return fromOnline.toNetworkShare()
                }
                val device = za.kilowatch.ultimatefilemanager.network.PairingManager.getInstance(ctx).getPairedDevice(storageId)
                if (device != null) return za.kilowatch.ultimatefilemanager.network.NetworkShare(id = device.deviceId, name = device.name, type = za.kilowatch.ultimatefilemanager.network.ShareType.TV, host = device.lastIp, port = device.lastPort, readOnly = false)
                null
            } catch (e: Exception) { null }
        }

        private suspend fun resolveApkIcon(file: File): android.graphics.drawable.Drawable? =
            withContext(Dispatchers.IO) {
                ApkIconHelper.resolveIcon(itemView.context, file)
            }
    }

    private fun buildInfoString(fileCount: Int, folderCount: Int, totalSize: Long, ctx: android.content.Context): String {
        return buildString {
            if (fileCount > 0) append("$fileCount file(s)")
            if (folderCount > 0) append("${if (fileCount > 0) ", " else ""}$folderCount folder(s)")
            if (totalSize > 0) append(" · ${android.text.format.Formatter.formatFileSize(ctx, totalSize)}")
        }
    }

    class DiffCallback : DiffUtil.ItemCallback<RecycleBinEntity>() {
        override fun areItemsTheSame(old: RecycleBinEntity, new: RecycleBinEntity) = old.id == new.id
        override fun areContentsTheSame(old: RecycleBinEntity, new: RecycleBinEntity) = old == new
    }
}
