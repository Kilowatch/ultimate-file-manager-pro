package za.kilowatch.ultimatefilemanager.network

import android.app.UiModeManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.util.Log
import android.os.Bundle
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.webkit.MimeTypeMap
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import za.kilowatch.ultimatefilemanager.ui.setAccessibleTooltip
import android.widget.TextView
import android.widget.CheckBox
import android.widget.Toast
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.floatingactionbutton.ExtendedFloatingActionButton
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.settings.ColorblindPalette
import za.kilowatch.ultimatefilemanager.storage.VaultActivity
import za.kilowatch.ultimatefilemanager.storage.FileBrowserActivity
import za.kilowatch.ultimatefilemanager.storage.ViewModeManager
import za.kilowatch.ultimatefilemanager.storage.FilePropertiesBottomSheet
import za.kilowatch.ultimatefilemanager.storage.FileTagsManager
import za.kilowatch.ultimatefilemanager.viewer.FileViewerRouter
import za.kilowatch.ultimatefilemanager.viewer.MediaIntentHelper
import za.kilowatch.ultimatefilemanager.viewer.OpenAsBottomSheet
import za.kilowatch.ultimatefilemanager.storage.BatchRenameItem
import za.kilowatch.ultimatefilemanager.storage.BatchRenameDialogFragment
import za.kilowatch.ultimatefilemanager.storage.BatchRenameTvActivity
import za.kilowatch.ultimatefilemanager.storage.FileToolsBottomSheet
import za.kilowatch.ultimatefilemanager.storage.DocumentProviderRepository
import za.kilowatch.ultimatefilemanager.storage.MountedDocumentProvider
import za.kilowatch.ultimatefilemanager.storage.OtherStorageActivity
import za.kilowatch.ultimatefilemanager.storage.SafFileTransferManager
import za.kilowatch.ultimatefilemanager.storage.DocumentProviderExportHelper
import za.kilowatch.ultimatefilemanager.util.DeviceUtils
import za.kilowatch.ultimatefilemanager.util.DialogInputHelper
import za.kilowatch.ultimatefilemanager.util.NaturalSort
import za.kilowatch.ultimatefilemanager.util.TransferProgressDialogHelper
import za.kilowatch.ultimatefilemanager.util.FolderScrollState
import za.kilowatch.ultimatefilemanager.util.GoRoLog
import za.kilowatch.ultimatefilemanager.ui.PremiumShareActivity
import za.kilowatch.ultimatefilemanager.settings.DefaultIconColorManager
import za.kilowatch.ultimatefilemanager.ui.PremiumShareTvActivity
import java.io.File
import java.io.FileOutputStream
import za.kilowatch.ultimatefilemanager.settings.FontSizeHelper
import za.kilowatch.ultimatefilemanager.settings.LocaleHelper
import za.kilowatch.ultimatefilemanager.settings.HiddenFilesManager
import za.kilowatch.ultimatefilemanager.archive.ArchiveOptionsDialog
import za.kilowatch.ultimatefilemanager.archive.ArchiveManager
import za.kilowatch.ultimatefilemanager.remote.RemoteTransportPrefs
import za.kilowatch.ultimatefilemanager.util.KeyboardShortcutHandler
import za.kilowatch.ultimatefilemanager.util.TransferSummaryText
import za.kilowatch.ultimatefilemanager.ui.KeyboardShortcutDialog
import kotlin.coroutines.cancellation.CancellationException

class NetworkBrowserActivity : AppCompatActivity() {

    private val navGuard = DirectoryNavigationGuard("")
    private var currentWriteAccess: DestinationWritabilityChecker.WriteAccess = DestinationWritabilityChecker.WriteAccess.UNKNOWN

    companion object {
        const val EXTRA_SHARE_ID = "extra_share_id"
        const val EXTRA_STORAGE_LABEL = "extra_storage_label"
        const val EXTRA_PAIRED_DEVICE_ID = "extra_paired_device_id"
        /** Set when launching from a network favorite to start at a specific directory */
        const val EXTRA_INITIAL_PATH = "extra_initial_path"
        /** Set when launching from a network favorite file to open it automatically */
        const val EXTRA_OPEN_FILE_PATH = "extra_open_file_path"
        const val EXTRA_OPEN_FILE_NAME = "extra_open_file_name"
        /** When true: hides clipboard/selection UI and shows 'Use This Folder' FAB for Folder Sync setup */
        const val EXTRA_SYNC_FOLDER_PICKER = "extra_sync_folder_picker"
        /** When true: shows 'Use This Folder' FAB for Advanced Sync destination selection */
        const val EXTRA_ADVANCED_SYNC_FOLDER_PICKER = "extra_advanced_sync_folder_picker"
        /** When true: shows 'Use This Folder' FAB for Compress destination selection */
        const val EXTRA_COMPRESS_DEST_PICKER = "extra_compress_dest_picker"
        /** Returned in the result intent when the user confirms a sync folder path */
        const val RESULT_SELECTED_SYNC_PATH = "result_selected_sync_path"
        /** Returned when the user picks a network folder as compress destination */
        const val RESULT_SELECTED_COMPRESS_SHARE_ID = "result_compress_share_id"
        const val RESULT_SELECTED_COMPRESS_NET_PATH  = "result_compress_net_path"
        const val EXTRA_REMOTE_PATH = "extra_remote_path"
        private const val DOWNLOAD_MANAGER_PATH = "__download_manager__"
        private const val SIDELOAD_APK_PATH = "__sideload_apk__"
        private const val SIDELOAD_XAPK_PATH = "__sideload_xapk__"
        const val SCREENSHOT_PATH = "__screenshot__"
        const val RECORD_SCREEN_PATH = "__record_screen__"
        private const val USE_REMOTE_PATH = "__use_remote__"
        private const val TRANSFER_SETTINGS_PATH = "__transfer_settings__"
        
        /** When true, use this activity to pick a location (URI, etc) for server/vault */
        const val EXTRA_LOCATION_PICKER = "extra_location_picker"
        const val RESULT_URI = "result_uri"
        const val RESULT_LABEL = "result_label"
        const val RESULT_TYPE = "result_type"
        const val RESULT_META_ID = "result_meta_id"
        /** When true this activity is acting as a destination-folder picker for Quick Transfer */
        const val EXTRA_QUICK_TRANSFER_PICKER = "extra_quick_transfer_picker"
        /** "COPY" or "MOVE" â€” passed alongside EXTRA_QUICK_TRANSFER_PICKER */
        const val EXTRA_QUICK_TRANSFER_OP = "extra_quick_transfer_op"
        /** When true, the user is picking a folder for Smart Sort */
        const val EXTRA_SMART_SORT_PICKER = "extra_smart_sort_picker"
        const val EXTRA_SMART_SORT_CATEGORY_PICKER = "extra_smart_sort_category_picker"
        const val RESULT_SELECTED_SMART_SORT_PATH = "result_smart_sort_path"
        const val RESULT_SELECTED_SMART_SORT_SHARE_ID = "result_smart_sort_share_id"

        /** When true, the user is picking a destination folder for Share Receive */
        const val EXTRA_SHARE_DEST_PICKER = "extra_share_dest_picker"
        /** Result key: share ID returned when user confirms a Share Receive network destination */
        const val RESULT_SELECTED_SHARE_ID = "result_selected_share_id"
        /** Result key: network path returned when user confirms a Share Receive network destination */
        const val RESULT_SELECTED_NET_PATH = "result_selected_net_path"
        /** Result key: share ID returned when user confirms a Quick Transfer network destination */
        const val RESULT_SELECTED_QT_SHARE_ID = "result_qt_share_id"
        /** Result key: network path returned when user confirms a Quick Transfer network destination */
        const val RESULT_SELECTED_QT_NET_PATH = "result_qt_net_path"
    }

    private val isTv: Boolean
        get() = za.kilowatch.ultimatefilemanager.util.DeviceUtils.isTvDevice(this)

    private lateinit var share: NetworkShare
    private var originalRemotePath: String = ""
    private lateinit var currentPath: String
    private var loadJob: kotlinx.coroutines.Job? = null
    // Tracks the in-flight applyData() computation so a newer listing/search can
    // cancel a stale one instead of letting it overwrite the screen.
    private var applyDataJob: kotlinx.coroutines.Job? = null
    
    // UI Elements
    private lateinit var txtTitle: TextView
    private var layoutBreadcrumbsScroll: android.widget.HorizontalScrollView? = null
    private var layoutBreadcrumbs: android.widget.LinearLayout? = null
    private lateinit var txtSubtitle: TextView
    private lateinit var btnBack: ImageView
    private lateinit var btnRefresh: ImageView
    private lateinit var btnCreateNew: ImageView
    private var btnViewToggle: ImageView? = null
    private var btnChecksum: ImageView? = null
    private var btnSort: ImageView? = null
    private lateinit var recyclerFiles: RecyclerView
    private lateinit var layoutEmpty: View
    private lateinit var progressBar: ProgressBar

    // Selection UI
    private lateinit var layoutSelectionBar: LinearLayout
    private lateinit var txtSelectionCount: TextView
    private lateinit var btnCloseSelection: ImageView
    private lateinit var btnSelectAll: View
    private lateinit var btnDelete: View
    private lateinit var btnCopy: View
    private lateinit var btnMove: View
    private lateinit var btnRename: View
    private var btnShare: ImageView? = null
    private var btnFavorite: ImageView? = null
    private var btnCopyEncrypt: ImageView? = null
    private var btnMoveEncrypt: ImageView? = null
    private var btnProtect: ImageView? = null
    private var btnUnprotect: ImageView? = null
    private var btnCompress: android.view.View? = null
    private var btnExtract: android.view.View? = null
    private var btnImageCompress: android.view.View? = null
    private var tvHeaderLayout: View? = null
    private var layoutPrimaryActions: View? = null
    private var btnMoreActions: com.google.android.material.button.MaterialButton? = null
    private var tvActionDrawer: za.kilowatch.ultimatefilemanager.ui.TvSelectionActionDrawer? = null
    private var tvHeaderFocusHintHelper: za.kilowatch.ultimatefilemanager.ui.TvHeaderFocusHintHelper? = null
    private var latestTvPartition: za.kilowatch.ultimatefilemanager.ui.TvPartitionedActions? = null
    private var btnOptionsToggle: ImageView? = null
    private var layoutOptionsRow: LinearLayout? = null
    private var isOptionsVisible = false
    private lateinit var btnSearchToggle: ImageView
    private lateinit var layoutSearchRow: LinearLayout
    private lateinit var edtSearch: EditText
    private lateinit var btnSearchClear: ImageView
    private var isSearchVisible = false
    private var searchJob: kotlinx.coroutines.Job? = null
    private lateinit var fabPaste: ExtendedFloatingActionButton
    private var fabProperties: ExtendedFloatingActionButton? = null
    private var fabTools: ExtendedFloatingActionButton? = null
    private var floatingQuickBar: za.kilowatch.ultimatefilemanager.ui.FloatingQuickActionBar? = null
    private var lastLoadedPath: String? = null
    private lateinit var keyboardShortcutHandler: KeyboardShortcutHandler

    // TV-only: inline clipboard panel (avoids BottomSheetDialog clipping on TV)
    private var tvClipboardPanel: View? = null
    private var tvClipboardTitle: TextView? = null
    
    private var initialRootPath: String? = null
    
    private var pendingFolderIconKeys: List<String> = emptyList()
    private var pendingFolderIconLabel: String = ""

    private val folderIconImagePickerLauncher = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            val pickedPath = result.data?.getStringExtra(FileBrowserActivity.RESULT_SELECTED_PATH)
                ?: result.data?.getStringExtra(FileBrowserActivity.RESULT_SELECTED_LOCAL_PATH)
            val keys = pendingFolderIconKeys
            val label = pendingFolderIconLabel
            if (!pickedPath.isNullOrBlank() && keys.isNotEmpty()) {
                openChangeFolderIconDialogForKeys(keys, label, pickedPath)
            }
        }
    }

    private var isPickerMode = false
    private var isPickerMultiSelect = false
    private var pickerMaxCount = 0
    private var isMultiDownloading = false
    private val multiPickedFiles = LinkedHashMap<String, Pair<NetworkShare, NetworkFile>>()
    private var pickerExtensions: Set<String> = emptySet()
    private var isToolDestPicker = false
    private var isSyncFolderPickerMode = false
    private var isAdvancedSyncFolderPickerMode = false
    private var isCompressDestPickerMode = false
    private var isLocationPickerMode = false
    private var isQuickTransferPickerMode = false
    private var quickTransferIsMove = false
    private var isShareDestPickerMode = false
    private var isScannerFolderPicker = false
    private var isViewerDestPicker = false
    private var isAutoBackupFolderPicker = false
    private var isImageCompressDestPickerMode = false
    private var isGifCreatorDestPickerMode = false
    private var isSafCopyDestPickerMode = false
    private var isSmartSortPickerMode = false
    private var isSmartSortCategoryPickerMode = false
    private var currentFiles: List<NetworkFile> = emptyList()
    private var isTransferring = false
    private var standardShareTempDir: File? = null
    private var stagedExportTempDir: File? = null
    private var pendingExportLocalFile: File? = null
    private var pendingExportProvider: MountedDocumentProvider? = null
    private var browserGuideController: za.kilowatch.ultimatefilemanager.guide.BrowserGuideController? = null

    private val safCreateDocForExportLauncher = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val localFile = pendingExportLocalFile
        val prov = pendingExportProvider
        pendingExportLocalFile = null
        pendingExportProvider = null

        if (result.resultCode == RESULT_OK && result.data != null) {
            val targetUri = result.data?.data
            if (targetUri != null && localFile != null && prov != null) {
                SafFileTransferManager.exportLocalFileToSaf(this, localFile, targetUri, prov.displayName)
            } else if (localFile != null) {
                DocumentProviderExportHelper.cleanupTempFile(this, localFile)
            }
        } else {
            if (localFile != null) {
                DocumentProviderExportHelper.cleanupTempFile(this, localFile)
            }
        }
    }
    private lateinit var cacheManager: za.kilowatch.ultimatefilemanager.settings.NetworkThumbnailCacheManager
    
    private val batchRenameTvLauncher = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            val oldPaths = result.data?.getStringArrayListExtra(za.kilowatch.ultimatefilemanager.storage.BatchRenameTvActivity.EXTRA_RENAMED_OLD_PATHS) ?: emptyList()
            val newPaths = result.data?.getStringArrayListExtra(za.kilowatch.ultimatefilemanager.storage.BatchRenameTvActivity.EXTRA_RENAMED_NEW_PATHS) ?: emptyList()
            val renamedMap = oldPaths.zip(newPaths).toMap()
            onBatchRenameCompleted(renamedMap)
        }
    }

    private val localNetworkPermissionLauncher = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        if (isGranted) {
            showLocalNetworkBanner(false)
            loadDirectory()
        } else {
            showLocalNetworkBanner(true)
            Toast.makeText(this, R.string.toast_local_network_permission_required, Toast.LENGTH_SHORT).show()
        }
    }

    private fun showLocalNetworkBanner(visible: Boolean) {
        val banner = findViewById<View>(R.id.cardLocalNetBanner) ?: return
        banner.visibility = if (visible) View.VISIBLE else View.GONE
        findViewById<View>(R.id.btnBannerGrant)?.setOnClickListener {
            LocalNetworkPermissionManager.checkOrRequest(this, localNetworkPermissionLauncher, onGranted = {
                showLocalNetworkBanner(false)
                loadDirectory()
            }, onDenied = {
                showLocalNetworkBanner(true)
            })
        }
    }
    
    // Sort & filter state
    private var sortMode = za.kilowatch.ultimatefilemanager.storage.SortFilterSheet.SortMode.NAME
    private var sortOrder = za.kilowatch.ultimatefilemanager.storage.SortFilterSheet.SortOrder.ASC
    private var filterType = za.kilowatch.ultimatefilemanager.storage.SortFilterSheet.FilterType.ALL
    private var currentDateFilter = za.kilowatch.ultimatefilemanager.storage.SortFilterSheet.DateFilter.ANY
    private var currentSizeFilter = za.kilowatch.ultimatefilemanager.storage.SortFilterSheet.SizeFilter.ANY
    private var isSearchActive = false
    private var activeTagsFilter: Set<String> = emptySet()

    private var folderSpecificShowHidden: Boolean? = null
    private var folderSpecificShowExtensions: Boolean? = null
    private var folderSpecificGroupByDate: Boolean? = null
    private var lastShowFileExtensions: Boolean? = null

    private val extensionVisibilityListener: () -> Unit = {
        runOnUiThread {
            if (::fileAdapter.isInitialized) {
                fileAdapter.notifyDataSetChanged()
            }
        }
    }

    private fun effectiveShowHidden(): Boolean {
        return folderSpecificShowHidden
            ?: za.kilowatch.ultimatefilemanager.settings.HiddenFilesManager.isShowHiddenFilesEnabled
    }

    private fun effectiveGroupByDate(): Boolean {
        return folderSpecificGroupByDate
            ?: za.kilowatch.ultimatefilemanager.settings.DateGroupPreferenceManager.isEnabled(this)
    }

    private fun applyLoadedSortState(
        state: za.kilowatch.ultimatefilemanager.storage.SortFilterPreferenceManager.SortFilterState,
        hasFolderOverride: Boolean,
        viewModeToApply: ViewModeManager.ViewMode
    ) {
        sortMode = state.sortMode
        sortOrder = state.sortOrder
        filterType = state.filterType
        currentDateFilter = state.dateFilter
        currentSizeFilter = state.sizeFilter
        activeTagsFilter = state.activeTags
        folderSpecificShowHidden = if (hasFolderOverride) state.showHidden else null
        folderSpecificShowExtensions = if (hasFolderOverride) state.showExtensions else null
        folderSpecificGroupByDate = if (hasFolderOverride) state.groupByDate else null
        if (fileAdapter.showExtensionsOverride != folderSpecificShowExtensions) {
            fileAdapter.showExtensionsOverride = folderSpecificShowExtensions
            fileAdapter.notifyDataSetChanged()
        }
        val groupByDateNow = effectiveGroupByDate()
        if (fileAdapter.isGroupedByDate != groupByDateNow) {
            fileAdapter.isGroupedByDate = groupByDateNow
            syncDateGroupDecoration()
        }
        updateSortBadge(hasFolderOverride)
        val currentSpan = (recyclerFiles.layoutManager as? androidx.recyclerview.widget.GridLayoutManager)?.spanCount
        val targetSpan = if (ViewModeManager.isGrid(viewModeToApply)) ViewModeManager.spanCount(this, viewModeToApply) else 1
        if (fileAdapter.viewMode != viewModeToApply || (ViewModeManager.isGrid(viewModeToApply) && currentSpan != targetSpan)) {
            applyViewMode(viewModeToApply)
        }
    }

    private fun syncDateGroupDecoration() {
        if (!::recyclerFiles.isInitialized || !::fileAdapter.isInitialized) return
        for (i in recyclerFiles.itemDecorationCount - 1 downTo 0) {
            val dec = recyclerFiles.getItemDecorationAt(i)
            if (dec is za.kilowatch.ultimatefilemanager.storage.DateGroupStickyHeaderDecoration) {
                recyclerFiles.removeItemDecoration(dec)
            }
        }
        if (fileAdapter.isGroupedByDate) {
            recyclerFiles.addItemDecoration(
                za.kilowatch.ultimatefilemanager.storage.DateGroupStickyHeaderDecoration(fileAdapter, 3)
            )
        }
    }
    
    private lateinit var fileAdapter: NetworkFileAdapter
    private var lastMetadataSnapshot: Int = -1
    private var lastSeenIconVersion: Long = -1L

    // Pending compress-destination params (set before launching StorageBrowserActivity)
    private var pendingCompressSourceFiles: List<NetworkFile>? = null
    private var pendingCompressFileName: String? = null
    private var pendingCompressFormat: ArchiveManager.Format? = null
    private var pendingCompressPassword: String? = null

    private val localFolderPickerLauncher = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            val data = result.data ?: return@registerForActivityResult
            // Local destination?
            val localPath = data.getStringExtra(FileBrowserActivity.RESULT_SELECTED_LOCAL_PATH)
            if (localPath != null) {
                val destDir = File(localPath)
                val src  = pendingCompressSourceFiles ?: return@registerForActivityResult
                val name = pendingCompressFileName   ?: return@registerForActivityResult
                val fmt  = pendingCompressFormat     ?: return@registerForActivityResult
                performNetworkCompression(src, CompressDest.Local(destDir), name, fmt, pendingCompressPassword)
                clearPendingCompress()
                return@registerForActivityResult
            }
            // Network destination?
            val shareId  = data.getStringExtra(RESULT_SELECTED_COMPRESS_SHARE_ID)
            val netPath  = data.getStringExtra(RESULT_SELECTED_COMPRESS_NET_PATH)
            if (shareId != null && netPath != null) {
                val destShare = resolveShareById(shareId)
                if (destShare != null) {
                    val src  = pendingCompressSourceFiles ?: return@registerForActivityResult
                    val name = pendingCompressFileName   ?: return@registerForActivityResult
                    val fmt  = pendingCompressFormat     ?: return@registerForActivityResult
                    performNetworkCompression(src, CompressDest.Network(destShare, netPath), name, fmt, pendingCompressPassword)
                }
                clearPendingCompress()
            }
        } else {
            clearPendingCompress()
        }
    }

    private var pendingQuickTransferFiles: List<NetworkFile>? = null
    private var pendingQuickTransferIsMove: Boolean = false

    private val quickTransferLauncher = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()
    ) { result ->
        pendingQuickTransferFiles = null
        if (result.resultCode != RESULT_OK) {
            za.kilowatch.ultimatefilemanager.storage.FileClipboard.clear()
            updatePasteFab()
            return@registerForActivityResult
        }
        
        val successCount = result.data?.getIntExtra("QT_SUCCESS_COUNT", -1) ?: -1
        val failCount = result.data?.getIntExtra("QT_FAIL_COUNT", -1) ?: -1
        // 0, not -1, is the right default for the two newer extras: a result that predates them
        // simply had nothing excluded, whereas the -1 guards above are sentinels meaning "this
        // result carries no counts at all" and must not be blurred into a real zero.
        val skippedCount = result.data?.getIntExtra("QT_SKIPPED_COUNT", 0) ?: 0
        val message = result.data?.getStringExtra("QT_MESSAGE")

        // Destination: transfer was already executed inside the destination Activity.
        // Clipboard was cleared there too. Nothing more to do here.
        updatePasteFab()
        loadDirectory()

        if (successCount >= 0 && failCount >= 0) {
            showPremiumSnackbar(
                TransferSummaryText.pasteResult(
                    context = this,
                    successCount = successCount,
                    failCount = failCount,
                    skippedCount = skippedCount,
                    message = message,
                    // Quick Transfer has no extract route — it is a paste to a picked folder.
                    isExtract = false
                )
            )
        }
    }

    private fun launchQuickTransferPicker(files: List<NetworkFile>, isMove: Boolean) {
        pendingQuickTransferFiles = files
        pendingQuickTransferIsMove = isMove
        
        // Populate clipboard *now* so that the destination activity can read it directly
        val effectiveRemotePath = when {
            share.type == ShareType.SMB && share.isServerMode && currentPath.isNotEmpty() -> "/${currentPath.trimStart('/').substringBefore('/')}"
            share.remotePath.isNotBlank() -> share.remotePath
            currentPath.isNotBlank() -> currentPath
            else -> ""
        }
        za.kilowatch.ultimatefilemanager.storage.FileClipboard.clear()
        za.kilowatch.ultimatefilemanager.storage.FileClipboard.pushRemoteSlot(
            files,
            if (isMove) za.kilowatch.ultimatefilemanager.storage.FileClipboard.Operation.MOVE else za.kilowatch.ultimatefilemanager.storage.FileClipboard.Operation.COPY,
            share.id,
            effectiveRemotePath
        )
        
        val intent = Intent(this, za.kilowatch.ultimatefilemanager.storage.StorageBrowserActivity::class.java).apply {
            putExtra(FileBrowserActivity.EXTRA_QUICK_TRANSFER_PICKER, true)
            putExtra(FileBrowserActivity.EXTRA_QUICK_TRANSFER_OP, if (isMove) "MOVE" else "COPY")
        }
        quickTransferLauncher.launch(intent)
    }

    fun handleNetworkCopyOrCut(selected: List<NetworkFile>, isMove: Boolean) {
        if (selected.isEmpty()) return
        if (za.kilowatch.ultimatefilemanager.settings.QuickTransferPreferenceManager.isEnabled(this)) {
            launchQuickTransferPicker(selected, isMove = isMove)
            return
        }

        val op = if (isMove) za.kilowatch.ultimatefilemanager.storage.FileClipboard.Operation.MOVE else za.kilowatch.ultimatefilemanager.storage.FileClipboard.Operation.COPY
        val recentSlot = za.kilowatch.ultimatefilemanager.storage.FileClipboard.getRecentSlot()

        if (recentSlot == null) {
            za.kilowatch.ultimatefilemanager.storage.FileClipboard.pushRemoteSlot(selected, op, share.id, share.remotePath, share.name)
            fileAdapter.exitSelectionMode()
            showPremiumSnackbar(getString(if (isMove) R.string.clipboard_cut else R.string.clipboard_copied, selected.size))
            updatePasteFab()
        } else {
            fileAdapter.exitSelectionMode()
            val layoutRes = if (isTv) R.layout.dialog_clipboard_add_or_new_tv else R.layout.dialog_clipboard_add_or_new
            val itemLayoutRes = if (isTv) R.layout.item_clipboard_slot_choice_tv else R.layout.item_clipboard_slot_choice
            val dialogView = layoutInflater.inflate(layoutRes, null)
            val txtSubtitle = dialogView.findViewById<android.widget.TextView>(R.id.txtAddOrNewSubtitle)
            val recyclerSlots = dialogView.findViewById<androidx.recyclerview.widget.RecyclerView>(R.id.recyclerExistingSlots)
            val btnNewSlot = dialogView.findViewById<com.google.android.material.button.MaterialButton>(R.id.btnNewSlot)
            val btnCancel = dialogView.findViewById<com.google.android.material.button.MaterialButton>(R.id.btnCancelAddOrNew)

            txtSubtitle.text = getString(R.string.clipboard_slots_title, za.kilowatch.ultimatefilemanager.storage.FileClipboard.slots.size, za.kilowatch.ultimatefilemanager.storage.FileClipboard.totalItemCount())

            val dialog: android.app.Dialog = if (isTv) {
                com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
                    .setView(dialogView)
                    .create()
            } else {
                com.google.android.material.bottomsheet.BottomSheetDialog(this).apply {
                    setContentView(dialogView)
                }
            }

            recyclerSlots.layoutManager = androidx.recyclerview.widget.LinearLayoutManager(this)
            class SlotChoiceViewHolder(val v: View) : androidx.recyclerview.widget.RecyclerView.ViewHolder(v) {
                val txtLabel: android.widget.TextView = v.findViewById(R.id.txtSlotLabel)
                val txtSummary: android.widget.TextView = v.findViewById(R.id.txtSlotSummary)
                val card: View = v.findViewById(R.id.cardSlotChoice)
            }

            val slotsList = za.kilowatch.ultimatefilemanager.storage.FileClipboard.slots
            recyclerSlots.adapter = object : androidx.recyclerview.widget.RecyclerView.Adapter<SlotChoiceViewHolder>() {
                override fun onCreateViewHolder(parent: android.view.ViewGroup, viewType: Int): SlotChoiceViewHolder {
                    val view = layoutInflater.inflate(itemLayoutRes, parent, false)
                    return SlotChoiceViewHolder(view)
                }

                override fun getItemCount(): Int = slotsList.size

                override fun onBindViewHolder(holder: SlotChoiceViewHolder, position: Int) {
                    val slot = slotsList.getOrNull(position) ?: return
                    holder.txtLabel.text = slot.label
                    val fileSummary = slot.items.take(3).joinToString(", ") { it.name }
                    holder.txtSummary.text = "${slot.totalCount} item(s) • $fileSummary"

                    if (isTv) {
                        // `this` here is the anonymous adapter, not the Activity.
                        val ctx = holder.card.context
                        val yellowCsl = android.content.res.ColorStateList.valueOf(ColorblindPalette.focusFill(ctx))
                        val glassCsl = android.content.res.ColorStateList.valueOf(0x26FFFFFF.toInt())
                        val yellowText = ColorblindPalette.focusFillText(ctx)
                        val whiteText = ctx.getColor(R.color.tv_text_primary)
                        holder.card.isFocusable = true
                        holder.card.isFocusableInTouchMode = true
                        holder.card.setOnFocusChangeListener { _, hasFocus ->
                            holder.card.backgroundTintList = if (hasFocus) yellowCsl else glassCsl
                            holder.txtLabel.setTextColor(if (hasFocus) yellowText else whiteText)
                        }
                    }

                    holder.card.setOnClickListener {
                        dialog.dismiss()
                        za.kilowatch.ultimatefilemanager.storage.FileClipboard.addRemoteToSlot(slot.id, selected, op, share.id, share.remotePath)
                        showPremiumSnackbar(getString(if (isMove) R.string.clipboard_cut else R.string.clipboard_copied, selected.size))
                        updatePasteFab()
                    }
                }
            }

            btnNewSlot.setOnClickListener {
                dialog.dismiss()
                if (za.kilowatch.ultimatefilemanager.storage.FileClipboard.isFull) {
                    Toast.makeText(this, R.string.clipboard_full_paste_first, Toast.LENGTH_SHORT).show()
                } else {
                    za.kilowatch.ultimatefilemanager.storage.FileClipboard.pushRemoteSlot(selected, op, share.id, share.remotePath, share.name)
                    if (za.kilowatch.ultimatefilemanager.storage.FileClipboard.slots.size == 9) {
                        Toast.makeText(this, R.string.clipboard_warning_one_slot_left, Toast.LENGTH_SHORT).show()
                    }
                    showPremiumSnackbar(getString(R.string.clipboard_slot_created, selected.size, za.kilowatch.ultimatefilemanager.storage.FileClipboard.slots.size))
                    updatePasteFab()
                }
            }

            btnCancel.setOnClickListener {
                dialog.dismiss()
            }

            if (isTv) {
                dialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))
            }
            dialog.show()
        }
    }

    private fun clearPendingCompress() {
        pendingCompressSourceFiles = null
        pendingCompressFileName    = null
        pendingCompressFormat      = null
        pendingCompressPassword    = null
    }

    private fun resolveShareById(id: String): NetworkShare? {
        if (id == share.id) return share
        val fromRepo = NetworkShareRepository.getInstance(this).getById(id)
        if (fromRepo != null) return fromRepo
        val dev = PairingManager.getInstance(this).getPairedDevice(id)
        if (dev != null) return NetworkShare(
            id = dev.deviceId, name = dev.name,
            type = ShareType.TV, host = dev.lastIp, port = dev.lastPort, readOnly = false
        )
        return null
    }

    // Sideload picker result handler
    private var pendingSideloadType: String? = null // "apk" or "xapk"
    private val sideloadPickerLauncher = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            val selectedPath = result.data?.getStringExtra(FileBrowserActivity.RESULT_SELECTED_PATH)
            if (selectedPath != null) {
                val type = pendingSideloadType ?: return@registerForActivityResult
                performSideloadInstall(File(selectedPath), type)
            }
        }
        pendingSideloadType = null
    }

    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(LocaleHelper.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        za.kilowatch.ultimatefilemanager.settings.ThemeHelper.applyTheme(this)
        super.onCreate(savedInstanceState)
        savedInstanceState?.getBundle("KEY_FOLDER_SCROLL_STATES")?.let { bundle ->
            folderScrollStates.putAll(FolderScrollState.fromBundle(bundle))
        }
        savedInstanceState?.getStringArrayList("KEY_PENDING_FOLDER_ICON_KEYS")?.let {
            pendingFolderIconKeys = it
        }
        savedInstanceState?.getString("KEY_PENDING_FOLDER_ICON_LABEL")?.let {
            pendingFolderIconLabel = it
        }
        enableEdgeToEdge()

        lifecycleScope.launch(Dispatchers.IO) {
            DocumentProviderExportHelper.pruneStaleExportTempFiles(this@NetworkBrowserActivity)
        }

        // Picker mode
        isPickerMode = intent.getBooleanExtra(FileBrowserActivity.EXTRA_PICKER_MODE, false)
        isPickerMultiSelect = intent.getBooleanExtra(FileBrowserActivity.EXTRA_PICKER_MULTI_SELECT, false)
        pickerMaxCount = intent.getIntExtra(FileBrowserActivity.EXTRA_PICKER_MAX_COUNT, 0)
        isToolDestPicker = intent.getBooleanExtra(FileBrowserActivity.EXTRA_TOOL_DEST_PICKER, false)
        val extString = intent.getStringExtra(FileBrowserActivity.EXTRA_PICKER_EXTENSIONS) ?: ""
        pickerExtensions = extString.split(",").map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toSet()
        isSyncFolderPickerMode = intent.getBooleanExtra(EXTRA_SYNC_FOLDER_PICKER, false)
        isAdvancedSyncFolderPickerMode = intent.getBooleanExtra(EXTRA_ADVANCED_SYNC_FOLDER_PICKER, false)
        android.util.Log.d("AdvSyncDest", "Flags: isAdvSyncPicker=$isAdvancedSyncFolderPickerMode, isSyncPicker=$isSyncFolderPickerMode, isPicker=$isPickerMode, isQuickTransfer=$isQuickTransferPickerMode, isCompress=$isCompressDestPickerMode, isShareDest=$isShareDestPickerMode, isLoc=$isLocationPickerMode")
        isCompressDestPickerMode = intent.getBooleanExtra(EXTRA_COMPRESS_DEST_PICKER, false)
        isLocationPickerMode = intent.getBooleanExtra(EXTRA_LOCATION_PICKER, false)
        isQuickTransferPickerMode = intent.getBooleanExtra(EXTRA_QUICK_TRANSFER_PICKER, false)
        quickTransferIsMove = intent.getStringExtra(EXTRA_QUICK_TRANSFER_OP)?.equals("MOVE", ignoreCase = true) == true
        isShareDestPickerMode = intent.getBooleanExtra(EXTRA_SHARE_DEST_PICKER, false)
        isScannerFolderPicker = intent.getBooleanExtra(FileBrowserActivity.EXTRA_SCANNER_FOLDER_PICKER, false)
        isViewerDestPicker = intent.getBooleanExtra(FileBrowserActivity.EXTRA_VIEWER_DEST_PICKER, false)
        isAutoBackupFolderPicker = intent.getBooleanExtra(FileBrowserActivity.EXTRA_AUTO_BACKUP_FOLDER_PICKER, false)
        isImageCompressDestPickerMode = intent.getBooleanExtra(FileBrowserActivity.EXTRA_IMAGE_COMPRESS_DEST_PICKER, false)
        isGifCreatorDestPickerMode = intent.getBooleanExtra(FileBrowserActivity.EXTRA_GIF_CREATOR_DEST_PICKER, false)
        isSafCopyDestPickerMode = intent.getBooleanExtra(FileBrowserActivity.EXTRA_SAF_COPY_DEST_PICKER, false)
        isSmartSortPickerMode = intent.getBooleanExtra(EXTRA_SMART_SORT_PICKER, false)
        isSmartSortCategoryPickerMode = intent.getBooleanExtra(EXTRA_SMART_SORT_CATEGORY_PICKER, false)
        cacheManager = za.kilowatch.ultimatefilemanager.settings.NetworkThumbnailCacheManager(this)
        
        val layoutRes = if (isTv) R.layout.activity_network_browser_tv else R.layout.activity_network_browser
        setContentView(layoutRes)
        
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main)) { v, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(
                systemBars.left, systemBars.top,
                systemBars.right, systemBars.bottom
            )
            insets
        }

        val pairedDeviceId = intent.getStringExtra(EXTRA_PAIRED_DEVICE_ID)
        val device = if (pairedDeviceId != null) PairingManager.getInstance(this).getPairedDevice(pairedDeviceId) else null
        
        if (device != null) {
            share = NetworkShare(
                id = device.deviceId,
                name = device.name,
                type = ShareType.TV,
                host = device.lastIp,
                port = device.lastPort,
                readOnly = false
            )
        } else {
            fun redirectToStorageBrowserUnavailable() {
                if (isTaskRoot) {
                    startActivity(Intent(this, za.kilowatch.ultimatefilemanager.storage.StorageBrowserActivity::class.java).apply {
                        putExtra(za.kilowatch.ultimatefilemanager.storage.LastLocationManager.EXTRA_STORAGE_UNAVAILABLE_REDIRECT, true)
                        if (za.kilowatch.ultimatefilemanager.storage.LastLocationManager.isFromFavoriteShortcut(this@NetworkBrowserActivity.intent)) {
                            putExtra(za.kilowatch.ultimatefilemanager.storage.LastLocationManager.EXTRA_FROM_FAVORITE_SHORTCUT, true)
                        }
                    })
                }
            }

            val shareId = intent.getStringExtra(EXTRA_SHARE_ID) ?: run {
                redirectToStorageBrowserUnavailable()
                finish()
                return
            }
            
            val isOnlineStorage = intent.getBooleanExtra("isOnlineStorage", false)
            if (isOnlineStorage) {
                val foundShare = OnlineStorageRepository.getInstance(this).getById(shareId)
                if (foundShare != null) {
                    share = foundShare.toNetworkShare()
                } else {
                    val fallbackShare = NetworkShareRepository.getInstance(this).getById(shareId)
                    if (fallbackShare != null) {
                        share = fallbackShare
                    } else {
                        redirectToStorageBrowserUnavailable()
                        finish()
                        return
                    }
                }
            } else {
                val foundShare = NetworkShareRepository.getInstance(this).getById(shareId)
                if (foundShare != null) {
                    share = foundShare
                } else {
                    val fallbackShare = OnlineStorageRepository.getInstance(this).getById(shareId)
                    if (fallbackShare != null) {
                        share = fallbackShare.toNetworkShare()
                    } else {
                        redirectToStorageBrowserUnavailable()
                        finish()
                        return
                    }
                }
            }
        }
        originalRemotePath = share.remotePath
        
        val initPath = intent.getStringExtra(EXTRA_INITIAL_PATH) ?: ""
        currentPath = if (share.type != ShareType.TV) initPath.trimStart('/') else initPath
        initialRootPath = currentPath.ifEmpty { null }
        
        // Restore sort preferences
        val prefs = getSharedPreferences("ufm_prefs", MODE_PRIVATE)
        sortMode = za.kilowatch.ultimatefilemanager.storage.SortFilterSheet.SortMode.entries.getOrElse(
            prefs.getInt("sort_mode", 0)
        ) { za.kilowatch.ultimatefilemanager.storage.SortFilterSheet.SortMode.NAME }
        sortOrder = za.kilowatch.ultimatefilemanager.storage.SortFilterSheet.SortOrder.entries.getOrElse(
            prefs.getInt("sort_order", 0)
        ) { za.kilowatch.ultimatefilemanager.storage.SortFilterSheet.SortOrder.ASC }
        
        setupViews()
        browserGuideController?.restoreInstanceState(savedInstanceState)
        
        val openFilePath = intent.getStringExtra(EXTRA_OPEN_FILE_PATH)
        val openFileName = intent.getStringExtra(EXTRA_OPEN_FILE_NAME)
        if (openFilePath != null && openFileName != null) {
            val fileToOpen = NetworkFile(
                name = openFileName,
                path = openFilePath,
                isDirectory = false
            )
            intent.removeExtra(EXTRA_OPEN_FILE_PATH)
            intent.removeExtra(EXTRA_OPEN_FILE_NAME)
            findViewById<View>(R.id.main).post {
                openNetworkFile(fileToOpen)
            }
        }
        
        if (::share.isInitialized && !LocalNetworkPermissionManager.isLoopbackAddress(share.host) && !LocalNetworkPermissionManager.hasPermission(this)) {
            LocalNetworkPermissionManager.checkOrRequest(this, localNetworkPermissionLauncher, onGranted = {
                showLocalNetworkBanner(false)
                loadDirectory()
            }, onDenied = {
                showLocalNetworkBanner(true)
                progressBar.visibility = View.GONE
                layoutEmpty.visibility = View.VISIBLE
            })
        } else {
            loadDirectory()
        }
    }

    private val updateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val pairedDeviceId = intent?.getStringExtra(EXTRA_PAIRED_DEVICE_ID) ?: this@NetworkBrowserActivity.intent.getStringExtra(EXTRA_PAIRED_DEVICE_ID)
            if (pairedDeviceId != null) {
                val device = PairingManager.getInstance(this@NetworkBrowserActivity).getPairedDevice(pairedDeviceId)
                if (device == null || !device.isConnected) {
                    Snackbar.make(findViewById(R.id.main), getString(R.string.device_disconnected), Snackbar.LENGTH_SHORT).show()
                    finish()
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        za.kilowatch.ultimatefilemanager.settings.ScrollingTextPreferenceManager.registerExtensionVisibilityListener(extensionVisibilityListener)
        val filter = IntentFilter("za.kilowatch.ufm.PAIRING_UPDATED")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(updateReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(updateReceiver, filter)
        }
    }

    override fun onStop() {
        super.onStop()
        za.kilowatch.ultimatefilemanager.settings.ScrollingTextPreferenceManager.unregisterExtensionVisibilityListener(extensionVisibilityListener)
        unregisterReceiver(updateReceiver)
    }

    override fun onPause() {
        super.onPause()
        tvHeaderFocusHintHelper?.dismiss()
        tvActionDrawer?.dismissSilently()
        recordCurrentLocation()
    }

    fun recordCurrentLocation() {
        val isAnyPicker = isPickerMode || isAdvancedSyncFolderPickerMode || isSyncFolderPickerMode ||
                isQuickTransferPickerMode || isCompressDestPickerMode || isShareDestPickerMode ||
                isLocationPickerMode || isToolDestPicker || isScannerFolderPicker ||
                isViewerDestPicker || isAutoBackupFolderPicker || isImageCompressDestPickerMode

        val isFavoriteShortcut = za.kilowatch.ultimatefilemanager.storage.LastLocationManager.isFromFavoriteShortcut(intent)

        if (!isAnyPicker && !isFavoriteShortcut && ::share.isInitialized) {
            val isOnline = intent.getBooleanExtra("isOnlineStorage", false)
            val pairedId = intent.getStringExtra(EXTRA_PAIRED_DEVICE_ID)
            val label = intent.getStringExtra(EXTRA_STORAGE_LABEL) ?: share.name
            za.kilowatch.ultimatefilemanager.storage.LastLocationManager.recordNetworkBrowser(
                context = this,
                shareId = share.id,
                currentPath = currentPath,
                storageLabel = label,
                isOnlineStorage = isOnline,
                pairedDeviceId = pairedId
            )
        }
    }

    override fun onResume() {
        super.onResume()
        if (::fileAdapter.isInitialized) {
            val currentMetadataSnapshot = za.kilowatch.ultimatefilemanager.settings.ListMetadataPreferenceManager.snapshot(this)
            if (lastMetadataSnapshot != -1 && lastMetadataSnapshot != currentMetadataSnapshot) {
                fileAdapter.notifyDataSetChanged()
            }
            lastMetadataSnapshot = currentMetadataSnapshot
            val currentIconVersion = za.kilowatch.ultimatefilemanager.settings.IconCustomizationManager.currentIconVersion()
            if (lastSeenIconVersion != -1L && lastSeenIconVersion != currentIconVersion) {
                fileAdapter.notifyDataSetChanged()
            }
            lastSeenIconVersion = currentIconVersion
        }
        if (::share.isInitialized) {
            val updated = NetworkShareRepository.getInstance(this).getById(share.id)
            if (updated != null && updated.readOnly != share.readOnly) {
                share = if (share.isServerMode) updated.copy(remotePath = share.remotePath) else updated
                if (::fileAdapter.isInitialized) fileAdapter.share = share
                DestinationWritabilityChecker.invalidate(share.id)
                currentWriteAccess = DestinationWritabilityChecker.peekNetwork(share, currentPath)
                updatePasteFab()
            }
        }
        if (::share.isInitialized && !LocalNetworkPermissionManager.isLoopbackAddress(share.host)) {
            val banner = findViewById<View>(R.id.cardLocalNetBanner)
            val wasShowingBanner = banner?.visibility == View.VISIBLE
            if (LocalNetworkPermissionManager.hasPermission(this)) {
                if (wasShowingBanner) {
                    showLocalNetworkBanner(false)
                    loadDirectory()
                }
            } else {
                showLocalNetworkBanner(true)
            }
        }
        if (::fileAdapter.isInitialized) {
            fileAdapter.refreshFavorites(this)
            val currentShowExtensions = za.kilowatch.ultimatefilemanager.settings.ScrollingTextPreferenceManager.isShowFileExtensions(this)
            if (lastShowFileExtensions != null && lastShowFileExtensions != currentShowExtensions) {
                fileAdapter.notifyDataSetChanged()
            }
            lastShowFileExtensions = currentShowExtensions
        }
        applyLeftHandedFabSettings()
        // Returning from the external player finishes the stream keep-alive (service lifetime
        // is owned by TransferManager; mirrors the old "stop service if not transferring").
        if (!isTransferring) {
            za.kilowatch.ultimatefilemanager.util.TransferManager.endStream()
        }
        if (isTransferring) return  // Don't interfere with active transfers — TransferManager owns the service
        updatePasteFab()
        applyToolbarIconVisibility()
        if (!isTv) {
            findViewById<View>(R.id.headerLayout)?.post {
                browserGuideController?.maybeStartOrRestore()
            }
        }
        if (::fileAdapter.isInitialized && ::share.isInitialized) {
            val resumePath = currentPath
            val resumeShareId = share.id
            val prevEffectiveHidden = effectiveShowHidden()
            val prevGroupedByDate = fileAdapter.isGroupedByDate
            lifecycleScope.launch(Dispatchers.IO) {
                val loadedState = za.kilowatch.ultimatefilemanager.storage.SortFilterPreferenceManager.loadForPath(this@NetworkBrowserActivity, resumePath, resumeShareId)
                    ?: za.kilowatch.ultimatefilemanager.storage.SortFilterPreferenceManager.loadGlobal(this@NetworkBrowserActivity)
                val hasOverride = za.kilowatch.ultimatefilemanager.storage.SortFilterPreferenceManager.hasFolderOverride(this@NetworkBrowserActivity, resumePath, resumeShareId)
                val savedMode = loadedState.viewMode ?: ViewModeManager.load(this@NetworkBrowserActivity)
                withContext(Dispatchers.Main) {
                    if (currentPath != resumePath) return@withContext
                    val nextEffectiveHidden = if (hasOverride) loadedState.showHidden else za.kilowatch.ultimatefilemanager.settings.HiddenFilesManager.isShowHiddenFilesEnabled
                    val nextGroupedByDate = if (hasOverride) loadedState.groupByDate else za.kilowatch.ultimatefilemanager.settings.DateGroupPreferenceManager.isEnabled(this@NetworkBrowserActivity)
                    val changed = sortMode != loadedState.sortMode ||
                        sortOrder != loadedState.sortOrder ||
                        filterType != loadedState.filterType ||
                        currentDateFilter != loadedState.dateFilter ||
                        currentSizeFilter != loadedState.sizeFilter ||
                        activeTagsFilter != loadedState.activeTags ||
                        prevEffectiveHidden != nextEffectiveHidden ||
                        prevGroupedByDate != nextGroupedByDate ||
                        folderSpecificShowExtensions != (if (hasOverride) loadedState.showExtensions else null)
                    applyLoadedSortState(loadedState, hasOverride, savedMode)
                    if (changed && currentFiles.isNotEmpty()) {
                        if (isSearchActive && !edtSearch.text.isNullOrEmpty()) {
                            performSearch(edtSearch.text.toString().trim())
                        } else {
                            applyData()
                        }
                    } else {
                        fileAdapter.notifyDataSetChanged()
                    }
                }
            }
        }
        
        // Clean up standard share temp dir if returning from standard share
        standardShareTempDir?.let { tempDir ->
            lifecycleScope.launch(Dispatchers.IO) {
                try {
                    tempDir.deleteRecursively()
                    android.util.Log.d("NetworkBrowserActivity", "Cleaned up standard share temp: ${tempDir.absolutePath}")
                } catch (_: Exception) {}
            }
            standardShareTempDir = null
        }

        // Clean up staged export temp dir if returning from external provider app share
        stagedExportTempDir?.let { tempDir ->
            lifecycleScope.launch(Dispatchers.IO) {
                try {
                    tempDir.deleteRecursively()
                } catch (_: Exception) {}
            }
            stagedExportTempDir = null
        }
        
        // If browsing a paired TV/Phone, check if it's still connected
        val pairedDeviceId = intent.getStringExtra(EXTRA_PAIRED_DEVICE_ID)
        if (pairedDeviceId != null) {
            val device = PairingManager.getInstance(this).getPairedDevice(pairedDeviceId)
            if (device == null || !device.isConnected) {
                Snackbar.make(findViewById(R.id.main), getString(R.string.device_disconnected), Snackbar.LENGTH_SHORT).show()
                finish()
            }
        }
    }

    private fun updateFabPositions() {
        if (!::fabPaste.isInitialized) return
        val isLeftHanded = za.kilowatch.ultimatefilemanager.settings.LeftHandedFabPreferenceManager.isLeftHanded(this)
        val isToolsVisible = fabTools?.visibility == View.VISIBLE
        val isSelectionMode = if (::fileAdapter.isInitialized) fileAdapter.isSelectionMode else false
        val density = resources.displayMetrics.density
        val baseMargin = (16 * density).toInt()
        val selectionLeftMargin = (56 * density).toInt()

        fabTools?.let { tools ->
            val lp = tools.layoutParams as? androidx.constraintlayout.widget.ConstraintLayout.LayoutParams ?: return@let
            lp.bottomToBottom = androidx.constraintlayout.widget.ConstraintLayout.LayoutParams.PARENT_ID
            lp.bottomToTop = androidx.constraintlayout.widget.ConstraintLayout.LayoutParams.UNSET
            if (isLeftHanded) {
                lp.startToStart = androidx.constraintlayout.widget.ConstraintLayout.LayoutParams.PARENT_ID
                lp.endToEnd = androidx.constraintlayout.widget.ConstraintLayout.LayoutParams.UNSET
                lp.marginStart = if (isSelectionMode) selectionLeftMargin else baseMargin
                lp.marginEnd = baseMargin
            } else {
                lp.endToEnd = androidx.constraintlayout.widget.ConstraintLayout.LayoutParams.PARENT_ID
                lp.startToStart = androidx.constraintlayout.widget.ConstraintLayout.LayoutParams.UNSET
                lp.marginStart = baseMargin
                lp.marginEnd = baseMargin
            }
            tools.layoutParams = lp
        }

        val isQuickBarVisible = floatingQuickBar?.visibility == View.VISIBLE

        val pasteLp = fabPaste.layoutParams as? androidx.constraintlayout.widget.ConstraintLayout.LayoutParams
        if (pasteLp != null) {
            if (isToolsVisible) {
                pasteLp.bottomToTop = R.id.fabTools
                pasteLp.bottomToBottom = androidx.constraintlayout.widget.ConstraintLayout.LayoutParams.UNSET
            } else if (isQuickBarVisible) {
                pasteLp.bottomToTop = R.id.floatingQuickBar
                pasteLp.bottomToBottom = androidx.constraintlayout.widget.ConstraintLayout.LayoutParams.UNSET
            } else {
                pasteLp.bottomToBottom = androidx.constraintlayout.widget.ConstraintLayout.LayoutParams.PARENT_ID
                pasteLp.bottomToTop = androidx.constraintlayout.widget.ConstraintLayout.LayoutParams.UNSET
            }
            if (isLeftHanded) {
                pasteLp.startToStart = androidx.constraintlayout.widget.ConstraintLayout.LayoutParams.PARENT_ID
                pasteLp.endToEnd = androidx.constraintlayout.widget.ConstraintLayout.LayoutParams.UNSET
                pasteLp.marginStart = if (isSelectionMode) selectionLeftMargin else baseMargin
                pasteLp.marginEnd = baseMargin
            } else {
                pasteLp.endToEnd = androidx.constraintlayout.widget.ConstraintLayout.LayoutParams.PARENT_ID
                pasteLp.startToStart = androidx.constraintlayout.widget.ConstraintLayout.LayoutParams.UNSET
                pasteLp.marginStart = baseMargin
                pasteLp.marginEnd = baseMargin
            }
            fabPaste.layoutParams = pasteLp
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        browserGuideController?.saveInstanceState(outState)
        saveCurrentFolderScroll()
        outState.putBundle("KEY_FOLDER_SCROLL_STATES", FolderScrollState.toBundle(folderScrollStates))
        if (pendingFolderIconKeys.isNotEmpty()) {
            outState.putStringArrayList("KEY_PENDING_FOLDER_ICON_KEYS", ArrayList(pendingFolderIconKeys))
            outState.putString("KEY_PENDING_FOLDER_ICON_LABEL", pendingFolderIconLabel)
        }
    }

    private fun applyLeftHandedFabSettings() {
        updateFabPositions()
    }

    override fun onDestroy() {
        browserGuideController?.dismiss(markSeen = false)
        super.onDestroy()
        stagedExportTempDir?.let { tempDir ->
            try { tempDir.deleteRecursively() } catch (_: Exception) {}
            stagedExportTempDir = null
        }
        // Clean up temporary downloaded files
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                cacheDir.listFiles()?.forEach { file ->
                    if (file.isDirectory && (file.name.startsWith("share_temp_") || file.name.startsWith("upload_other_"))) {
                        file.deleteRecursively()
                        android.util.Log.d("NetworkBrowserActivity", "Cleaned up temporary directory: ${file.absolutePath}")
                    }
                }
            } catch (e: Exception) {
                android.util.Log.e("NetworkBrowserActivity", "Error cleaning up temporary files", e)
            }
        }
    }

    private fun applyToolbarIconVisibility() {
        if (!::btnCopy.isInitialized) return
        val pm = za.kilowatch.ultimatefilemanager.settings.ToolbarIconsPreferenceManager
        btnCopy.visibility = if (pm.isIconEnabled(this, pm.KEY_COPY)) View.VISIBLE else View.GONE
        btnMove.visibility = if (pm.isIconEnabled(this, pm.KEY_MOVE)) View.VISIBLE else View.GONE
        btnRename.visibility = if (pm.isIconEnabled(this, pm.KEY_RENAME)) View.VISIBLE else View.GONE
        btnShare?.visibility = if (pm.isIconEnabled(this, pm.KEY_SHARE)) View.VISIBLE else View.GONE
        btnCopyEncrypt?.visibility = if (pm.isIconEnabled(this, pm.KEY_COPY_ENCRYPT)) View.VISIBLE else View.GONE
        btnMoveEncrypt?.visibility = if (pm.isIconEnabled(this, pm.KEY_MOVE_ENCRYPT)) View.VISIBLE else View.GONE
        btnFavorite?.visibility = if (pm.isIconEnabled(this, pm.KEY_FAVORITE)) View.VISIBLE else View.GONE
        btnProtect?.visibility = if (pm.isIconEnabled(this, pm.KEY_PROTECT)) View.VISIBLE else View.GONE
        btnUnprotect?.visibility = if (pm.isIconEnabled(this, pm.KEY_UNPROTECT)) View.VISIBLE else View.GONE
        btnCompress?.visibility = if (pm.isIconEnabled(this, pm.KEY_COMPRESS)) View.VISIBLE else View.GONE
        btnImageCompress?.visibility = View.GONE
        btnSelectAll.visibility = if (pm.isIconEnabled(this, pm.KEY_SELECT_ALL)) View.VISIBLE else View.GONE
        btnDelete.visibility = if (pm.isIconEnabled(this, pm.KEY_DELETE)) View.VISIBLE else View.GONE
        findViewById<View>(R.id.btnCreateNew)?.visibility = if (pm.isIconEnabled(this, pm.KEY_CREATE_NEW)) View.VISIBLE else View.GONE
    }

    private fun setupViews() {
        txtTitle = findViewById(R.id.txtTitle)
        txtSubtitle = findViewById(R.id.txtSubtitle)
        btnBack = findViewById(R.id.btnBack)
        btnRefresh = findViewById(R.id.btnRefresh)
        btnCreateNew = findViewById(R.id.btnCreateNew)
        btnViewToggle = findViewById(R.id.btnViewToggle)
        recyclerFiles = findViewById(R.id.recyclerFiles)
        layoutEmpty = findViewById(R.id.layoutEmpty)
        progressBar = findViewById(R.id.progressBar)
        layoutBreadcrumbsScroll = findViewById(R.id.layoutBreadcrumbsScroll)
        layoutBreadcrumbs = findViewById(R.id.layoutBreadcrumbs)

        layoutSelectionBar = findViewById(R.id.layoutSelectionBar)
        tvHeaderLayout = findViewById(R.id.headerLayout)
        layoutPrimaryActions = findViewById(R.id.layoutPrimaryActions)
        btnMoreActions = findViewById(R.id.btnMoreActions)
        txtSelectionCount = findViewById(R.id.txtSelectionCount)
        btnCloseSelection = findViewById(R.id.btnCloseSelection)
        btnSelectAll = findViewById(R.id.btnSelectAll)
        btnDelete = findViewById(R.id.btnDelete)
        btnCopy = findViewById(R.id.btnCopy)
        btnMove = findViewById(R.id.btnMove)
        btnRename = findViewById(R.id.btnRename)
        btnShare = findViewById(R.id.btnShare)
        btnFavorite = findViewById(R.id.btnFavorite)
        btnCopyEncrypt = findViewById(R.id.btnCopyEncrypt)
        btnMoveEncrypt = findViewById(R.id.btnMoveEncrypt)
        btnProtect = findViewById(R.id.btnProtect)
        btnUnprotect = findViewById(R.id.btnUnprotect)
        btnCompress = findViewById(R.id.btnCompress)
        btnExtract = findViewById(R.id.btnExtract)
        btnImageCompress = findViewById(R.id.btnImageCompress)
        btnChecksum = findViewById(R.id.btnChecksum)
        fabPaste = findViewById(R.id.fabPaste)
        fabTools = findViewById(R.id.fabTools)
        floatingQuickBar = findViewById(R.id.floatingQuickBar)
        floatingQuickBar?.attachToScrollable(recyclerFiles)
        floatingQuickBar?.setOnActionClickListener { actionId ->
            handleQuickActionClick(actionId)
        }
        
        btnSearchToggle = findViewById(R.id.btnSearchToggle)
        btnSearchToggle.setImageResource(R.drawable.ic_search)
        if (isTv) {
            btnSearchToggle.imageTintList = android.content.res.ColorStateList.valueOf(ColorblindPalette.denied(this)) // Initial state: red on TV
        }
        layoutSearchRow = findViewById(R.id.layoutSearchRow)
        edtSearch = findViewById(R.id.edtSearch)
        btnSearchClear = findViewById(R.id.btnSearchClear)

        val storageLabel = intent.getStringExtra(EXTRA_STORAGE_LABEL) ?: share.name
        txtTitle.text = storageLabel

        val badgeStorage = findViewById<TextView>(R.id.badgeStorageType)
        if (badgeStorage != null && !isTv) {
            badgeStorage.visibility = View.VISIBLE
            badgeStorage.text = when (share.type) {
                ShareType.SMB -> "SMB"
                ShareType.SFTP -> "SFTP"
                ShareType.FTP -> "FTP"
                ShareType.NFS -> "NFS"
                ShareType.GOOGLE_DRIVE -> "GDRIVE"
                ShareType.ONEDRIVE -> "ONEDRIVE"
                ShareType.DROPBOX -> "DROPBOX"
                ShareType.AWS_S3 -> "S3"
                ShareType.WEBDAV -> "WEBDAV"
                ShareType.DLNA -> "DLNA"
                ShareType.SCP -> "SCP"
                ShareType.IDRIVE_E2 -> "E2"
                ShareType.TV -> "TV"
            }
        }
        
        if (share.readOnly) {
            btnCreateNew.visibility = View.GONE
            btnDelete.visibility = View.GONE
            btnRename.visibility = View.GONE
            btnMove.visibility = View.GONE
            btnMoveEncrypt?.visibility = View.GONE
        }
        
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (browserGuideController?.onBackPressed() == true) {
                    return
                }
                if (isTransferring) {
                    showPremiumSnackbar(getString(R.string.please_wait_for_the_transfer_to_finish_or_press_cancel_on_the_dialog))
                    return
                }
                navigateBack()
            }
        })
        
        btnBack.setOnClickListener { navigateBack() }
        btnRefresh.setOnClickListener {
            if (browserGuideController?.interceptTopBarClick(za.kilowatch.ultimatefilemanager.guide.BrowserGuideStep.REFRESH_OR_INDEX) == true) {
                return@setOnClickListener
            }
            loadDirectory()
        }
        findViewById<View>(R.id.btnRetryConnection)?.setOnClickListener {
            if (::share.isInitialized && share.type == ShareType.TV) {
                progressBar.visibility = View.VISIBLE
                layoutEmpty.visibility = View.GONE
                lifecycleScope.launch(Dispatchers.IO) {
                    val pm = PairingManager.getInstance(this@NetworkBrowserActivity)
                    val device = pm.getPairedDevice(share.id)
                    val rediscovered = if (device != null) {
                        val (online, updated) = pm.pingOrRediscoverDevice(device, 2000L)
                        if (updated.isConnected != online) {
                            pm.updateConnectionStatus(updated.deviceId, online)
                        }
                        if (online) updated else null
                    } else null
                    withContext(Dispatchers.Main) {
                        if (!isFinishing && !isDestroyed) {
                            if (rediscovered != null && (rediscovered.lastIp != share.host || rediscovered.lastPort != share.port)) {
                                share = share.copy(host = rediscovered.lastIp, port = rediscovered.lastPort)
                            }
                            loadDirectory()
                        }
                    }
                }
            } else {
                loadDirectory()
            }
        }
        findViewById<View>(R.id.btnReturnMainMenu)?.setOnClickListener {
            za.kilowatch.ultimatefilemanager.storage.LastLocationManager.recordStorageBrowser(this)
            val mainIntent = Intent(this, za.kilowatch.ultimatefilemanager.storage.StorageBrowserActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            }
            startActivity(mainIntent)
            finish()
        }
        
        btnOptionsToggle = findViewById(R.id.btnOptionsToggle)
        layoutOptionsRow = findViewById(R.id.layoutOptionsRow)
        
        val prefs = getSharedPreferences("ufm_prefs", MODE_PRIVATE)
        isOptionsVisible = prefs.getBoolean("toolbar_options_visible", false)

        if (isTv) {
            btnOptionsToggle?.visibility = View.GONE
            layoutOptionsRow?.visibility = View.GONE
        } else {
            btnOptionsToggle?.setOnClickListener { v ->
                if (browserGuideController?.interceptTopBarClick(za.kilowatch.ultimatefilemanager.guide.BrowserGuideStep.MORE) == true) {
                    return@setOnClickListener
                }
                showMobileNetworkOptionsPopupMenu(v)
            }
        }
        
        btnSearchToggle.setOnClickListener {
            if (browserGuideController?.interceptTopBarClick(za.kilowatch.ultimatefilemanager.guide.BrowserGuideStep.SEARCH) == true) {
                return@setOnClickListener
            }
            toggleSearch()
        }

        // Twin Window: launch with current network share as top pane
        if (!isTv) {
            findViewById<android.widget.ImageView>(R.id.btnTwinWindow)?.setOnClickListener {
                // In server-mode SMB, share.remotePath holds the active share name (e.g. "/Share")
                // and currentPath is the full UI path (e.g. "Share/Camera"). NetworkBrowserFragment
                // needs the path with the share name as the first segment. Reconstruct it from
                // share.remotePath + stripSharePrefix(currentPath) — same logic as the exit fix.
                val twinInitialPath = if (share.isServerMode) {
                    val shareName = share.remotePath.trimStart('/')
                    val subPath   = stripSharePrefix(currentPath.trimStart('/'))
                    if (shareName.isEmpty()) subPath
                    else if (subPath.isEmpty()) shareName
                    else "$shareName/$subPath"
                } else {
                    currentPath
                }
                android.util.Log.d("TPath", "Open twin window (mobile): share.id=${share.id} share.name=${share.name} serverMode=${share.isServerMode} remotePath='${share.remotePath}' currentPath='$currentPath' twinInitialPath='$twinInitialPath'")
                val intent = Intent(this, za.kilowatch.ultimatefilemanager.storage.TwinWindowActivity::class.java).apply {
                    putExtra(za.kilowatch.ultimatefilemanager.storage.TwinWindowActivity.EXTRA_TOP_SHARE_ID, share.id)
                    putExtra(za.kilowatch.ultimatefilemanager.storage.TwinWindowActivity.EXTRA_TOP_SHARE_PATH, twinInitialPath)
                }
                startActivity(intent)
            }
        }

        btnSearchClear.setOnClickListener {
            edtSearch.setText("")
        }

        edtSearch.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) {
                val query = s?.toString()?.trim() ?: ""
                btnSearchClear.visibility = if (query.isNotEmpty()) View.VISIBLE else View.GONE
                
                searchJob?.cancel()
                searchJob = lifecycleScope.launch {
                    delay(500)
                    performSearch(query)
                }
            }
        })
        
        edtSearch.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH) {
                val query = edtSearch.text.toString().trim()
                performSearch(query)
                true
            } else false
        }
        
        btnCreateNew.setOnClickListener {
            if (browserGuideController?.interceptTopBarClick(za.kilowatch.ultimatefilemanager.guide.BrowserGuideStep.CREATE_NEW) == true) {
                return@setOnClickListener
            }
            showCreateNewMenu()
        }

        if (!isTv) {
            btnViewToggle?.setOnClickListener {
                if (browserGuideController?.interceptTopBarClick(za.kilowatch.ultimatefilemanager.guide.BrowserGuideStep.VIEW_MODE) == true) {
                    return@setOnClickListener
                }
                ViewModeManager.showSelectionDialog(this, fileAdapter.viewMode) { selectedMode ->
                    val targetPath = currentPath
                    val targetShareId = share.id
                    val shareLabel = if (share.name.isNotEmpty()) share.name else share.host
                    val folderKey = za.kilowatch.ultimatefilemanager.storage.SortFilterPreferenceManager.folderKey(targetShareId, targetPath)
                    lifecycleScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                        val hasAnyOverride = za.kilowatch.ultimatefilemanager.storage.SortFilterPreferenceManager.hasFolderOverride(this@NetworkBrowserActivity, targetPath, targetShareId)
                        if (hasAnyOverride) {
                            val hasExact = za.kilowatch.ultimatefilemanager.storage.SortFilterPreferenceManager.hasExactFolderOverride(this@NetworkBrowserActivity, targetPath, targetShareId)
                            val state = za.kilowatch.ultimatefilemanager.storage.SortFilterPreferenceManager.loadForPath(this@NetworkBrowserActivity, targetPath, targetShareId)
                            if (state != null) {
                                za.kilowatch.ultimatefilemanager.storage.SortFilterPreferenceManager.saveFolderSpecific(
                                    this@NetworkBrowserActivity, folderKey,
                                    za.kilowatch.ultimatefilemanager.storage.SortFilterPreferenceManager.formatNetworkDisplayPath(shareLabel, targetPath),
                                    state.copy(viewMode = selectedMode, isRecursive = if (hasExact) state.isRecursive else false),
                                    isNetwork = true
                                )
                                za.kilowatch.ultimatefilemanager.storage.SortFilterPreferenceManager.pruneLegacyNetworkKeys(this@NetworkBrowserActivity, targetShareId, targetPath)
                            }
                        } else {
                            ViewModeManager.save(this@NetworkBrowserActivity, selectedMode)
                        }
                    }
                    applyViewMode(selectedMode)
                }
            }
        }

        btnSort = findViewById(R.id.btnSort)
        btnSort?.setOnClickListener {
            if (browserGuideController?.interceptTopBarClick(za.kilowatch.ultimatefilemanager.guide.BrowserGuideStep.SORT) == true) {
                return@setOnClickListener
            }
            showSortFilterSheet()
        }

        if (!isTv) {
            setupMobileBrowserGuide()
        }

        fileAdapter = NetworkFileAdapter(
            isTv = isTv,
            initialShare = share,
            context = this,
            onItemClick = { file ->
                // Toggle items are handled by their Switch; ignore row taps
                if (file.isToggle) return@NetworkFileAdapter
                // Intercept sentinel items
                when (file.path) {
                    SCREENSHOT_PATH -> {
                        performTvScreenshot()
                        return@NetworkFileAdapter
                    }
                    RECORD_SCREEN_PATH -> {
                        performTvRecordScreen()
                        return@NetworkFileAdapter
                    }
                    SIDELOAD_APK_PATH -> {
                        launchFilePicker("apk")
                        return@NetworkFileAdapter
                    }
                    SIDELOAD_XAPK_PATH -> {
                        launchFilePicker("xapk,apks,apkm")
                        return@NetworkFileAdapter
                    }
                    TRANSFER_SETTINGS_PATH -> {
                        val pairedDeviceId = intent.getStringExtra(EXTRA_PAIRED_DEVICE_ID) ?: ""
                        val intent = Intent(this@NetworkBrowserActivity, TransferSettingsActivity::class.java).apply {
                            putExtra(EXTRA_PAIRED_DEVICE_ID, pairedDeviceId)
                            putExtra(TransferSettingsActivity.EXTRA_SHARE_HOST, share.host)
                            putExtra(TransferSettingsActivity.EXTRA_SHARE_PORT, share.port)
                        }
                        startActivity(intent)
                        return@NetworkFileAdapter
                    }
                    DOWNLOAD_MANAGER_PATH -> {
                        val pairedDeviceId = intent.getStringExtra(EXTRA_PAIRED_DEVICE_ID) ?: ""
                        val intent = Intent(this@NetworkBrowserActivity, za.kilowatch.ultimatefilemanager.download.RemoteDownloadManagerActivity::class.java).apply {
                            putExtra(EXTRA_PAIRED_DEVICE_ID, pairedDeviceId)
                            putExtra(za.kilowatch.ultimatefilemanager.download.RemoteDownloadManagerActivity.EXTRA_SHARE_HOST, share.host)
                            putExtra(za.kilowatch.ultimatefilemanager.download.RemoteDownloadManagerActivity.EXTRA_SHARE_PORT, share.port)
                            putExtra(za.kilowatch.ultimatefilemanager.download.RemoteDownloadManagerActivity.EXTRA_DEVICE_NAME, share.name)
                        }
                        startActivity(intent)
                        return@NetworkFileAdapter
                    }
                }

                if (file.isDirectory) {
                    if (share.type == ShareType.TV && initialRootPath == null) {
                        initialRootPath = file.path // Cache the first mount point we ever click
                    }
                    saveCurrentFolderScroll(targetChildPath = file.path)
                    val nextPath = if (share.type == ShareType.TV || share.type == ShareType.DLNA || share.type == ShareType.SFTP || share.type == ShareType.SCP) file.path else if (currentPath.isEmpty()) file.name else "$currentPath/${file.name}"
                    folderScrollStates.remove(nextPath)
                    loadDirectory(targetPath = nextPath, forceReload = false)
                } else if (isPickerMode && isPickerMultiSelect) {
                    val key = "${share.remotePath}|${file.path}"
                    if (multiPickedFiles.containsKey(key)) {
                        multiPickedFiles.remove(key)
                    } else if (pickerMaxCount > 0 && multiPickedFiles.size >= pickerMaxCount) {
                        Toast.makeText(
                            this,
                            getString(R.string.tool_picker_max_limit, pickerMaxCount),
                            Toast.LENGTH_SHORT
                        ).show()
                    } else {
                        multiPickedFiles[key] = Pair(share.copy(), file)
                    }
                    val currentSharePicked = multiPickedFiles.values
                        .filter { it.first.remotePath == share.remotePath }
                        .mapTo(HashSet()) { it.second.path }
                    fileAdapter.syncPickerSelection(currentSharePicked)
                    updateMultiPickerFab()
                } else if (isPickerMode) {
                    downloadAndReturnFile(file)
                } else {
                    openNetworkFile(file)
                }
            },
            onSelectionChanged = { count ->
                if (!isPickerMode) {
                    updateSelectionBar(count)
                }
            },
            onToggleChanged = { file, isChecked ->
                val deviceId = intent.getStringExtra(EXTRA_PAIRED_DEVICE_ID) ?: ""
                handleUseRemoteToggle(deviceId, isChecked)
            }
        )

        recyclerFiles.adapter = fileAdapter
        fileAdapter.isPickerMode = isPickerMode
        fileAdapter.isGroupedByDate = za.kilowatch.ultimatefilemanager.settings.DateGroupPreferenceManager.isEnabled(this)

        if (!isTv) {
        keyboardShortcutHandler = KeyboardShortcutHandler(this, object : KeyboardShortcutHandler.KeyboardActionListener {
            override fun onMoveDown() {
                val currentPos = fileAdapter.findPosition(fileAdapter.focusedPath)
                val nextPos = if (currentPos == -1) 0 else (currentPos + 1).coerceAtMost(fileAdapter.itemCount - 1)
                val item = fileAdapter.getItemAt(nextPos) as? za.kilowatch.ultimatefilemanager.storage.ListItem.NetworkEntry
                if (item != null) {
                    fileAdapter.focusedPath = item.file.path
                    recyclerFiles.scrollToPosition(nextPos)
                }
            }

            override fun onMoveUp() {
                val currentPos = fileAdapter.findPosition(fileAdapter.focusedPath)
                val prevPos = if (currentPos == -1) 0 else (currentPos - 1).coerceAtLeast(0)
                val item = fileAdapter.getItemAt(prevPos) as? za.kilowatch.ultimatefilemanager.storage.ListItem.NetworkEntry
                if (item != null) {
                    fileAdapter.focusedPath = item.file.path
                    recyclerFiles.scrollToPosition(prevPos)
                }
            }

            override fun onOpen() {
                val path = fileAdapter.focusedPath
                if (path != null) {
                    val file = currentFiles.firstOrNull { it.path == path }
                    if (file != null) {
                        if (file.isDirectory) {
                            if (share.type == ShareType.TV && initialRootPath == null) {
                                initialRootPath = file.path
                            }
                            saveCurrentFolderScroll(targetChildPath = file.path)
                            val nextPath = if (share.type == ShareType.TV || share.type == ShareType.DLNA || share.type == ShareType.SFTP || share.type == ShareType.SCP) file.path else if (currentPath.isEmpty()) file.name else "$currentPath/${file.name}"
                            folderScrollStates.remove(nextPath)
                            loadDirectory(targetPath = nextPath, forceReload = false)
                        } else {
                            openNetworkFile(file)
                        }
                    }
                }
            }

            override fun onParentDir() {
                if (currentPath.isNotEmpty()) {
                    navigateBack()
                } else {
                    finish()
                }
            }

            override fun onJumpTop() {
                if (fileAdapter.itemCount > 0) {
                    val item = fileAdapter.getItemAt(0) as? za.kilowatch.ultimatefilemanager.storage.ListItem.NetworkEntry
                    if (item != null) {
                        fileAdapter.focusedPath = item.file.path
                        recyclerFiles.scrollToPosition(0)
                    }
                }
            }

            override fun onJumpBottom() {
                if (fileAdapter.itemCount > 0) {
                    val lastIdx = fileAdapter.itemCount - 1
                    val item = fileAdapter.getItemAt(lastIdx) as? za.kilowatch.ultimatefilemanager.storage.ListItem.NetworkEntry
                    if (item != null) {
                        fileAdapter.focusedPath = item.file.path
                        recyclerFiles.scrollToPosition(lastIdx)
                    }
                }
            }

            override fun onToggleSelect() {
                val path = fileAdapter.focusedPath
                if (path != null) {
                    val pos = fileAdapter.findPosition(path)
                    if (pos != -1) fileAdapter.enterSelectionModeAt(pos)
                }
            }

            override fun onSelectAll() {
                if (fileAdapter.isAllSelected()) fileAdapter.deselectAll() else fileAdapter.selectAll()
            }

            override fun onCopy() {
                val selected = fileAdapter.getSelectedFiles()
                if (selected.isNotEmpty()) {
                    handleNetworkCopyOrCut(selected, isMove = false)
                }
            }

            override fun onCut() {
                val selected = fileAdapter.getSelectedFiles()
                if (selected.isNotEmpty()) {
                    handleNetworkCopyOrCut(selected, isMove = true)
                }
            }

            override fun onPaste() {
                if (za.kilowatch.ultimatefilemanager.storage.FileClipboard.hasItems()) {
                    fabPaste.performClick()
                }
            }

            override fun onDelete() {
                findViewById<View?>(R.id.btnDelete)?.performClick()
            }

            override fun onRename() {
                findViewById<View?>(R.id.btnRename)?.performClick()
            }

            override fun onNewFolder() {
                if (!share.readOnly) {
                    findViewById<View?>(R.id.btnCreateNew)?.performClick()
                }
            }

            override fun onSearch() {
                btnSearchToggle.performClick()
            }

            override fun onToggleHidden() {
                if (folderSpecificShowHidden != null) {
                    val nextHidden = !effectiveShowHidden()
                    folderSpecificShowHidden = nextHidden
                    val targetPath = currentPath
                    val targetShareId = share.id
                    val shareLabel = if (share.name.isNotEmpty()) share.name else share.host
                    lifecycleScope.launch(Dispatchers.IO) {
                        val existing = za.kilowatch.ultimatefilemanager.storage.SortFilterPreferenceManager.loadForPath(this@NetworkBrowserActivity, targetPath, targetShareId)
                        if (existing != null) {
                            val hasExact = za.kilowatch.ultimatefilemanager.storage.SortFilterPreferenceManager.hasExactFolderOverride(this@NetworkBrowserActivity, targetPath, targetShareId)
                            val key = za.kilowatch.ultimatefilemanager.storage.SortFilterPreferenceManager.folderKey(targetShareId, targetPath)
                            za.kilowatch.ultimatefilemanager.storage.SortFilterPreferenceManager.saveFolderSpecific(
                                this@NetworkBrowserActivity,
                                key,
                                za.kilowatch.ultimatefilemanager.storage.SortFilterPreferenceManager.formatNetworkDisplayPath(shareLabel, targetPath),
                                existing.copy(showHidden = nextHidden, isRecursive = if (hasExact) existing.isRecursive else false),
                                isNetwork = true
                            )
                            za.kilowatch.ultimatefilemanager.storage.SortFilterPreferenceManager.pruneLegacyNetworkKeys(this@NetworkBrowserActivity, targetShareId, targetPath)
                        }
                    }
                } else {
                    za.kilowatch.ultimatefilemanager.settings.HiddenFilesManager.isShowHiddenFilesEnabled =
                        !za.kilowatch.ultimatefilemanager.settings.HiddenFilesManager.isShowHiddenFilesEnabled
                }
                if (isSearchActive && !edtSearch.text.isNullOrEmpty()) {
                    performSearch(edtSearch.text.toString().trim())
                } else {
                    applyData()
                }
            }

            override fun onRefresh() {
                loadDirectory()
            }

            override fun onCheatsheet() {
                KeyboardShortcutDialog.show(this@NetworkBrowserActivity)
            }

            override fun onEscape() {
                if (fileAdapter.isSelectionMode) {
                    fileAdapter.exitSelectionMode()
                } else {
                    finish()
                }
            }
        })
        }

        // Load and apply initial view mode
        val initialMode = ViewModeManager.load(this)
        applyViewMode(initialMode)

        // Quick Transfer picker mode: show "Copy Here" / "Move Here" FAB
        if (isQuickTransferPickerMode) {
            layoutSelectionBar.visibility = View.GONE
            showUseFolderFab()
            return
        }

        // Hide editing controls in picker mode
        if (isPickerMode) {
            layoutSelectionBar.visibility = View.GONE
            fabPaste.visibility = View.GONE
            findViewById<android.widget.ImageView>(R.id.btnCreateNew)?.visibility = View.GONE
            findViewById<android.widget.ImageView>(R.id.btnViewToggle)?.visibility = View.GONE
            findViewById<android.widget.ImageView>(R.id.btnSort)?.visibility = View.GONE
            return
        }

        // Share Receive picker mode: show "Save Here" FAB
        if (isShareDestPickerMode) {
            layoutSelectionBar.visibility = View.GONE
            showUseFolderFab()
            return
        }

        // Scanner / Tool Dest folder picker mode: show "Use This Folder" FAB
        if (isScannerFolderPicker || isToolDestPicker) {
            layoutSelectionBar.visibility = View.GONE
            showUseFolderFab()
            return
        }

        // Viewer destination picker mode: show "Select as Destination" FAB
        if (isViewerDestPicker) {
            layoutSelectionBar.visibility = View.GONE
            showUseFolderFab()
            return
        }

        // Auto Backup folder picker mode: show "Select as Backup Location" FAB
        if (isAutoBackupFolderPicker) {
            layoutSelectionBar.visibility = View.GONE
            showUseFolderFab()
            return
        }

        // Image Compress folder picker mode: show "Use This Folder" FAB
        if (isImageCompressDestPickerMode) {
            layoutSelectionBar.visibility = View.GONE
            showUseFolderFab()
            return
        }

        // GIF Creator folder picker mode: show "Use This Folder" FAB
        if (isGifCreatorDestPickerMode) {
            layoutSelectionBar.visibility = View.GONE
            showUseFolderFab()
            return
        }

        // SAF Copy destination folder picker mode: show "Use This Folder" FAB
        if (isSafCopyDestPickerMode) {
            layoutSelectionBar.visibility = View.GONE
            showUseFolderFab()
            return
        }

        // Smart Sort picker mode: show "Smart Sort Here" FAB
        if (isSmartSortPickerMode) {
            layoutSelectionBar.visibility = View.GONE
            fabPaste.visibility = View.GONE
            showUseFolderFab()
            return
        }

        // Selection Actions
        btnCloseSelection.setOnClickListener { fileAdapter.exitSelectionMode() }
        btnSelectAll.setOnClickListener {
            if (fileAdapter.isAllSelected()) fileAdapter.deselectAll() else fileAdapter.selectAll()
        }
        btnDelete.setOnClickListener { showDeleteConfirmation() }
        btnRename.setOnClickListener {
            val selected = fileAdapter.getSelectedFiles()
            if (selected.isEmpty()) return@setOnClickListener
            if (selected.size == 1) {
                showRenameDialog(selected.first())
            } else if (!isTv) {
                val items = selected.map { BatchRenameItem.fromNetworkFile(it, share) }
                val dialog = BatchRenameDialogFragment.newInstance(items)
                dialog.setOnCompleteListener { _, _, renamedMap ->
                    onBatchRenameCompleted(renamedMap)
                }
                dialog.show(supportFragmentManager, BatchRenameDialogFragment.TAG)
            }
        }
        btnMoreActions?.setOnClickListener {
            toggleTvMoreDrawer()
        }
        btnCopy.setOnClickListener {
            val selected = fileAdapter.getSelectedFiles()
            handleNetworkCopyOrCut(selected, isMove = false)
        }
        btnMove.setOnClickListener {
            val selected = fileAdapter.getSelectedFiles()
            handleNetworkCopyOrCut(selected, isMove = true)
        }

        btnShare?.setOnClickListener {
            val selected = fileAdapter.getSelectedFiles().filter { !it.isDirectory }
            if (selected.isEmpty()) {
                showPremiumSnackbar(getString(R.string.select_files_not_folders_to_share))
                return@setOnClickListener
            }
            shareNetworkFiles(selected)
        }
        
        btnFavorite?.setOnClickListener {
            val selected = fileAdapter.getSelectedFiles()
            if (selected.size == 1) {
                showFavoriteDialog(selected.first())
            }
        }

        btnCopyEncrypt?.setOnClickListener {
            val selected = fileAdapter.getSelectedFiles().filter { !it.isDirectory }
            if (selected.isEmpty()) {
                showPremiumSnackbar(getString(R.string.select_files_not_folders_to_encrypt))
                return@setOnClickListener
            }
            showNetworkVaultPicker(selected, isMove = false)
        }
        btnMoveEncrypt?.setOnClickListener {
            val selected = fileAdapter.getSelectedFiles().filter { !it.isDirectory }
            if (selected.isEmpty()) {
                showPremiumSnackbar("Select files (not folders) to encrypt")
                return@setOnClickListener
            }
            showNetworkVaultPicker(selected, isMove = true)
        }

        btnProtect?.setOnClickListener {
            val selected = fileAdapter.getSelectedFiles()
            if (selected.isNotEmpty()) {
                lifecycleScope.launch(Dispatchers.IO) {
                    for (file in selected) {
                        za.kilowatch.ultimatefilemanager.settings.ProtectedFilesManager.setProtected(this@NetworkBrowserActivity, file.path, share.id, protected = true)
                    }
                    withContext(Dispatchers.Main) {
                        fileAdapter.deselectAll()
                        loadDirectory()
                        showPremiumSnackbar(getString(R.string.toast_protected_success, selected.size))
                    }
                }
            }
        }

        btnUnprotect?.setOnClickListener {
            val selected = fileAdapter.getSelectedFiles()
            if (selected.isNotEmpty()) {
                lifecycleScope.launch(Dispatchers.IO) {
                    for (file in selected) {
                        za.kilowatch.ultimatefilemanager.settings.ProtectedFilesManager.setProtected(this@NetworkBrowserActivity, file.path, share.id, protected = false)
                    }
                    withContext(Dispatchers.Main) {
                        fileAdapter.deselectAll()
                        loadDirectory()
                        showPremiumSnackbar(getString(R.string.toast_unprotected_success, selected.size))
                    }
                }
            }
        }

        btnCompress?.setOnClickListener {
            val selected = fileAdapter.getSelectedFiles()
            if (selected.isNotEmpty()) {
                showArchiveOptions(selected)
            }
        }

        btnExtract?.setOnClickListener {
            val selected = fileAdapter.getSelectedFiles().filter {
                ArchiveManager.isSupportedArchiveExtension(it.name.substringAfterLast('.'))
            }
            if (selected.isNotEmpty()) {
                performNetworkExtractHere(selected)
            }
        }

        btnImageCompress?.setOnClickListener {
            val selected = fileAdapter.getSelectedFiles().filter {
                it.name.substringAfterLast('.').lowercase() in za.kilowatch.ultimatefilemanager.viewer.FileViewerRouter.IMAGE_EXTENSIONS
            }
            if (selected.isNotEmpty()) {
                downloadNetworkImagesAndCompress(selected)
            }
        }

        fabPaste.setOnClickListener {
            val access = DestinationWritabilityChecker.peekNetwork(share, currentPath).let {
                if (it == DestinationWritabilityChecker.WriteAccess.UNKNOWN) currentWriteAccess else it
            }
            if (access.isKnownReadOnly) {
                za.kilowatch.ultimatefilemanager.ui.ReadOnlyDialogHelper.showReadOnlyDialog(this, share, access)
            } else {
                showClipboardSheet()
            }
        }

        fabProperties?.setOnClickListener {
            val selected = fileAdapter.getSelectedFiles()
            if (selected.isNotEmpty()) {
                val sheet = FilePropertiesBottomSheet.newInstanceForNetworkFiles(selected, currentPath)
                sheet.show(supportFragmentManager, FilePropertiesBottomSheet.TAG)
            }
        }

        btnChecksum?.setOnClickListener {
            val selected = fileAdapter.getSelectedFiles().filter { !it.isDirectory }
            if (selected.isNotEmpty()) {
                fileAdapter.exitSelectionMode()
                val sources = selected.map { za.kilowatch.ultimatefilemanager.checksum.NetworkFileSource(share, it) }
                za.kilowatch.ultimatefilemanager.checksum.ChecksumDialogFragment.newInstance(sources)
                    .show(supportFragmentManager, za.kilowatch.ultimatefilemanager.checksum.ChecksumDialogFragment.TAG)
            }
        }

        fabTools?.setOnClickListener {
            val selected = fileAdapter.getSelectedFiles()
            if (selected.isEmpty()) return@setOnClickListener
            val pm = za.kilowatch.ultimatefilemanager.settings.ToolbarIconsPreferenceManager
            val displayList = pm.filterItemsForBottomSheet(this, buildSelectionToolActions(forTv = false))
            if (displayList.isNotEmpty()) {
                val title = getString(R.string.action_tools)
                val subtitle = getString(R.string.selection_count, selected.size)
                val sheet = FileToolsBottomSheet.newInstance(displayList, title, subtitle)
                sheet.show(supportFragmentManager, FileToolsBottomSheet.TAG)
            }
        }


        // Wire TV inline clipboard panel buttons
        if (isTv) {
            tvClipboardPanel = findViewById(R.id.layoutTvClipboardPanel)
            tvClipboardTitle = findViewById(R.id.txtTvClipboardTitle)

            val yellowBg   = android.content.res.ColorStateList.valueOf(ColorblindPalette.focusFill(this))
            val whiteBg    = android.content.res.ColorStateList.valueOf(getColor(R.color.tv_text_primary))
            val glassBg    = android.content.res.ColorStateList.valueOf(getColor(R.color.tv_glass_white_10))
            val yellowText = ColorblindPalette.focusFillText(this)
            val blackText  = getColor(android.R.color.black)
            val redText    = ColorblindPalette.denied(this)

            val btnPasteHere = findViewById<com.google.android.material.button.MaterialButton>(R.id.btnTvPasteHere)
            val btnClearAll  = findViewById<com.google.android.material.button.MaterialButton>(R.id.btnTvClearClipboard)

            btnPasteHere?.setOnClickListener {
                val access = DestinationWritabilityChecker.peekNetwork(share, currentPath).let {
                    if (it == DestinationWritabilityChecker.WriteAccess.UNKNOWN) currentWriteAccess else it
                }
                if (access.isKnownReadOnly) {
                    za.kilowatch.ultimatefilemanager.ui.ReadOnlyDialogHelper.showReadOnlyDialog(this, share, access)
                } else {
                    showClipboardSheet()
                }
            }
            btnPasteHere?.setOnFocusChangeListener { _, hasFocus ->
                // Default: yellow bg + black text. Focused: white bg + black text (inverted highlight)
                btnPasteHere.backgroundTintList = if (hasFocus) whiteBg else yellowBg
                btnPasteHere.setTextColor(blackText)
                btnPasteHere.iconTint = android.content.res.ColorStateList.valueOf(blackText)
            }

            btnClearAll?.setOnClickListener {
                za.kilowatch.ultimatefilemanager.storage.FileClipboard.clear()
                updatePasteFab()
            }
            btnClearAll?.setOnFocusChangeListener { _, hasFocus ->
                // Default: glass bg + red text. Focused: yellow bg + black text
                btnClearAll.backgroundTintList = if (hasFocus) yellowBg else glassBg
                btnClearAll.setTextColor(if (hasFocus) blackText else redText)
            }
        }

        if (isTv) {
            // Setup TV focus states for header & action bar
            val iconTintFocused = android.content.res.ColorStateList.valueOf(ColorblindPalette.focusFillText(this))
            val iconTintDefault = android.content.res.ColorStateList.valueOf(getColor(R.color.tv_text_primary))
            
            val tvButtons = mutableListOf(btnBack, btnCreateNew, btnRefresh, btnCloseSelection)
            btnViewToggle?.let { tvButtons.add(it) }
            findViewById<ImageView>(R.id.btnTwinWindow)?.let { tvButtons.add(it) }

            tvButtons.forEach { btn ->
                btn.imageTintList = iconTintDefault
                btn.setOnFocusChangeListener { _, hasFocus ->
                    btn.imageTintList = if (hasFocus) iconTintFocused else iconTintDefault
                }
            }

            btnSort?.let { sortBtn ->
                sortBtn.imageTintList = iconTintDefault
                sortBtn.setOnFocusChangeListener { _, hasFocus ->
                    if (hasFocus) {
                        sortBtn.imageTintList = iconTintFocused
                    } else {
                        val hasOverride = za.kilowatch.ultimatefilemanager.storage.SortFilterPreferenceManager.hasFolderOverride(this, currentPath, share.id)
                        sortBtn.imageTintList = android.content.res.ColorStateList.valueOf(
                            if (hasOverride) ColorblindPalette.focusFill(this) else getColor(R.color.tv_text_primary)
                        )
                    }
                }
            }
            
            // View mode toggle for TV
            btnViewToggle?.setOnClickListener {
                ViewModeManager.showSelectionDialog(this, fileAdapter.viewMode) { selectedMode ->
                    val targetPath = currentPath
                    val targetShareId = share.id
                    val shareLabel = if (share.name.isNotEmpty()) share.name else share.host
                    val folderKey = za.kilowatch.ultimatefilemanager.storage.SortFilterPreferenceManager.folderKey(targetShareId, targetPath)
                    lifecycleScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                        val hasAnyOverride = za.kilowatch.ultimatefilemanager.storage.SortFilterPreferenceManager.hasFolderOverride(this@NetworkBrowserActivity, targetPath, targetShareId)
                        if (hasAnyOverride) {
                            val hasExact = za.kilowatch.ultimatefilemanager.storage.SortFilterPreferenceManager.hasExactFolderOverride(this@NetworkBrowserActivity, targetPath, targetShareId)
                            val state = za.kilowatch.ultimatefilemanager.storage.SortFilterPreferenceManager.loadForPath(this@NetworkBrowserActivity, targetPath, targetShareId)
                            if (state != null) {
                                za.kilowatch.ultimatefilemanager.storage.SortFilterPreferenceManager.saveFolderSpecific(
                                    this@NetworkBrowserActivity, folderKey,
                                    za.kilowatch.ultimatefilemanager.storage.SortFilterPreferenceManager.formatNetworkDisplayPath(shareLabel, targetPath),
                                    state.copy(viewMode = selectedMode, isRecursive = if (hasExact) state.isRecursive else false),
                                    isNetwork = true
                                )
                                za.kilowatch.ultimatefilemanager.storage.SortFilterPreferenceManager.pruneLegacyNetworkKeys(this@NetworkBrowserActivity, targetShareId, targetPath)
                            }
                        } else {
                            ViewModeManager.save(this@NetworkBrowserActivity, selectedMode)
                        }
                    }
                    applyViewMode(selectedMode)
                }
            }

            // Search toggle for TV
            btnSearchToggle.imageTintList = iconTintDefault
            btnSearchToggle.setOnClickListener { toggleSearch() }
            btnSearchToggle.setOnFocusChangeListener { _, hasFocus ->
                btnSearchToggle.imageTintList = if (hasFocus) iconTintFocused else iconTintDefault
            }

            // Twin Window: launch with current network share as top pane (TV)
            val btnTwinWindowTv = findViewById<android.widget.ImageView>(R.id.btnTwinWindow)
            btnTwinWindowTv?.imageTintList = iconTintDefault
            btnTwinWindowTv?.setOnClickListener {
                // Same server-mode path reconstruction as the mobile button above.
                val twinInitialPath = if (share.isServerMode) {
                    val shareName = share.remotePath.trimStart('/')
                    val subPath   = stripSharePrefix(currentPath.trimStart('/'))
                    if (shareName.isEmpty()) subPath
                    else if (subPath.isEmpty()) shareName
                    else "$shareName/$subPath"
                } else {
                    currentPath
                }
                android.util.Log.d("TPath", "Open twin window (TV): share.id=${share.id} share.name=${share.name} serverMode=${share.isServerMode} remotePath='${share.remotePath}' currentPath='$currentPath' twinInitialPath='$twinInitialPath'")
                val intent = Intent(this, za.kilowatch.ultimatefilemanager.storage.TwinWindowActivity::class.java).apply {
                    putExtra(za.kilowatch.ultimatefilemanager.storage.TwinWindowActivity.EXTRA_TOP_SHARE_ID, share.id)
                    putExtra(za.kilowatch.ultimatefilemanager.storage.TwinWindowActivity.EXTRA_TOP_SHARE_PATH, twinInitialPath)
                }
                startActivity(intent)
            }

            // Attach floating focus hint pills LAST so every header icon's existing
            // focus tint listener is wrapped rather than overwritten.
            tvHeaderFocusHintHelper = za.kilowatch.ultimatefilemanager.ui.TvHeaderFocusHintHelper(this).apply {
                attachAll(
                    btnBack,
                    btnSort,
                    btnViewToggle,
                    btnCreateNew,
                    btnRefresh,
                    btnSearchToggle,
                    btnSearchClear,
                    btnTwinWindowTv,
                    btnCloseSelection
                )
            }
        }
    }

    private fun toggleSearch() {
        isSearchVisible = !isSearchVisible
        layoutSearchRow.visibility = if (isSearchVisible) View.VISIBLE else View.GONE
        btnSearchToggle.setImageResource(R.drawable.ic_search)
        if (isTv) {
            btnSearchToggle.imageTintList = android.content.res.ColorStateList.valueOf(
                if (isSearchVisible) ColorblindPalette.statusSuccess(this) else ColorblindPalette.denied(this)
            )
        }
        
        if (isSearchVisible) {
            edtSearch.requestFocus()
            val imm = getSystemService(android.content.Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager
            imm.showSoftInput(edtSearch, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
        } else {
            edtSearch.setText("")
            val imm = getSystemService(android.content.Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager
            imm.hideSoftInputFromWindow(edtSearch.windowToken, 0)
            performSearch("") // Reset filter
        }
    }

    private fun onBatchRenameCompleted(renamedMap: Map<String, String> = emptyMap()) {
        fileAdapter.exitSelectionMode()
        if (isSearchActive) {
            if (renamedMap.isNotEmpty()) {
                currentFiles = currentFiles.map { nf ->
                    val newPath = renamedMap[nf.path]
                    if (newPath != null) {
                        val newName = newPath.substringAfterLast('/')
                        nf.copy(name = newName, path = newPath)
                    } else nf
                }
            }
            val query = edtSearch.text?.toString()?.trim().orEmpty()
            if (query.isNotEmpty()) {
                performSearch(query)
            }
        } else {
            loadDirectory()
        }
    }

    private fun performSearch(query: String) {
        if (query.isEmpty()) {
            isSearchActive = false
            applyData()
            return
        }

        isSearchActive = true
        // Cancel any in-flight async applyData() so its full listing cannot overwrite
        // the filtered search result when it completes.
        applyDataJob?.cancel()
        val showHidden = effectiveShowHidden()
        val queryMatching = currentFiles.filter { it.name.contains(query, ignoreCase = true) }
        val processed = computeDisplayFiles(
            snapshot = queryMatching,
            showHidden = showHidden,
            filterTypeNow = filterType,
            dateFilterNow = currentDateFilter,
            sizeFilterNow = currentSizeFilter,
            activeTagsNow = activeTagsFilter,
            sortModeNow = sortMode,
            sortOrderNow = sortOrder,
            shareNow = share,
            isTvRoot = share.type == ShareType.TV && currentPath.isEmpty() && !isTv
        )
        fileAdapter.submitList(processed, showHidden = showHidden)
        updateEmptyState(processed.isEmpty())
    }

    private fun updateEmptyState(isEmpty: Boolean) {
        layoutEmpty.visibility = if (isEmpty) View.VISIBLE else View.GONE
        recyclerFiles.visibility = if (isEmpty) View.GONE else View.VISIBLE
        if (isEmpty) {
            findViewById<View>(R.id.imgEmptyIcon)?.visibility = View.VISIBLE
            findViewById<TextView>(R.id.txtEmptyState)?.apply {
                text = getString(R.string.file_empty_folder)
                visibility = View.VISIBLE
            }
            findViewById<View>(R.id.cardScopeErrorGuide)?.visibility = View.GONE
            findViewById<View>(R.id.layoutEmptyActions)?.visibility = View.GONE
        }
    }

    /**
     * In sync/compress folder picker mode: re-uses the fabPaste button as a "Use This Folder" action.
     */
    private fun showUseFolderFab() {
        if (isPickerMode && isPickerMultiSelect) {
            updateMultiPickerFab()
            updateFabPositions()
            return
        }
        if (((share.type == ShareType.SMB && share.isServerMode) || share.type == ShareType.TV) && currentPath.isEmpty()) {
            fabPaste.visibility = View.GONE
            updateFabPositions()
            return
        }

        if (isCompressDestPickerMode) {
            fabPaste.setText(R.string.use_this_folder)
            fabPaste.setIconResource(R.drawable.ic_compress)
            fabPaste.visibility = View.VISIBLE
            fabPaste.setOnClickListener { showConfirmCompressNetworkFolderDialog() }
        } else if (isSyncFolderPickerMode) {
            fabPaste.setText(R.string.use_this_folder)
            fabPaste.setIconResource(R.drawable.ic_sync)
            fabPaste.visibility = View.VISIBLE
            fabPaste.setOnClickListener { showConfirmSyncPathDialog() }
        } else if (isAdvancedSyncFolderPickerMode) {
            android.util.Log.d("AdvSyncDest", "showUseFolderFab: Setting FAB for advanced sync")
            fabPaste.setText(R.string.use_this_folder)
            fabPaste.setIconResource(R.drawable.ic_sync_advanced)
            fabPaste.visibility = View.VISIBLE
            fabPaste.setOnClickListener { showConfirmAdvancedSyncPathDialog() }
        } else if (isLocationPickerMode) {
            fabPaste.setText(R.string.use_this_folder)
            fabPaste.setIconResource(R.drawable.ic_folder)
            fabPaste.visibility = View.VISIBLE
            fabPaste.setOnClickListener { showConfirmLocationPickerNetworkFolderDialog() }
        } else if (isQuickTransferPickerMode) {
            fabPaste.setText(if (quickTransferIsMove) R.string.quick_transfer_move_here else R.string.quick_transfer_copy_here)
            fabPaste.setIconResource(if (quickTransferIsMove) R.drawable.ic_move else R.drawable.ic_copy)
            fabPaste.visibility = View.VISIBLE
            fabPaste.setOnClickListener { showConfirmQuickTransferNetworkDialog() }
        } else if (isShareDestPickerMode) {
            fabPaste.setText(R.string.use_this_folder)
            fabPaste.setIconResource(R.drawable.ic_folder)
            fabPaste.visibility = View.VISIBLE
            fabPaste.setOnClickListener { showConfirmShareDestNetworkDialog() }
        } else if (isScannerFolderPicker) {
            fabPaste.setText(R.string.scanner_use_this_folder)
            fabPaste.setIconResource(R.drawable.ic_scanner)
            fabPaste.visibility = View.VISIBLE
            fabPaste.setOnClickListener { showConfirmScannerNetworkFolderDialog() }
        } else if (isToolDestPicker) {
            if (share.type == ShareType.DLNA || share.readOnly) {
                fabPaste.visibility = View.GONE
            } else {
                fabPaste.setText(R.string.tool_dest_picker_fab)
                fabPaste.setIconResource(R.drawable.ic_folder)
                fabPaste.visibility = View.VISIBLE
                fabPaste.setOnClickListener { showConfirmToolDestNetworkFolderDialog() }
            }
        } else if (isPickerMode && isPickerMultiSelect) {
            updateMultiPickerFab()
        } else if (isViewerDestPicker) {
            fabPaste.setText(R.string.viewer_picker_fab_text)
            fabPaste.setIconResource(R.drawable.ic_folder)
            fabPaste.visibility = View.VISIBLE
            fabPaste.setOnClickListener { showConfirmViewerDestNetworkDialog() }
        } else if (isAutoBackupFolderPicker) {
            fabPaste.setText(R.string.auto_backup_select_folder)
            fabPaste.setIconResource(R.drawable.ic_cloud)
            fabPaste.visibility = View.VISIBLE
            fabPaste.setOnClickListener { showConfirmAutoBackupNetworkFolderDialog() }
        } else if (isImageCompressDestPickerMode) {
            fabPaste.setText(R.string.use_this_folder_image)
            fabPaste.setIconResource(R.drawable.ic_compress_image)
            fabPaste.visibility = View.VISIBLE
            fabPaste.setOnClickListener { showConfirmImageCompressNetworkFolderDialog() }
        } else if (isGifCreatorDestPickerMode) {
            fabPaste.setText(R.string.use_this_folder)
            fabPaste.setIconResource(R.drawable.ic_gif)
            fabPaste.visibility = View.VISIBLE
            fabPaste.setOnClickListener { showConfirmGifCreatorNetworkFolderDialog() }
        } else if (isSafCopyDestPickerMode) {
            fabPaste.setText(R.string.use_this_folder)
            fabPaste.setIconResource(R.drawable.ic_folder)
            fabPaste.visibility = View.VISIBLE
            fabPaste.setOnClickListener { showConfirmSafCopyDestNetworkFolderDialog() }
        } else if (isSmartSortCategoryPickerMode) {
            fabPaste.setText(R.string.use_this_folder)
            fabPaste.setIconResource(R.drawable.ic_folder)
            fabPaste.visibility = View.VISIBLE
            fabPaste.setOnClickListener { confirmSmartSortFolder() }
        } else if (isSmartSortPickerMode) {
            fabPaste.setText(R.string.smart_sort_here)
            fabPaste.setIconResource(R.drawable.ic_sort)
            fabPaste.visibility = View.VISIBLE
            fabPaste.setOnClickListener { confirmSmartSortFolder() }
        }
        updateFabPositions()
    }

    private fun showFolderConfirmDialog(
        heroIconRes: Int,
        title: CharSequence,
        subtitle: CharSequence,
        folderName: String,
        path: String,
        description: CharSequence?,
        actionText: CharSequence,
        actionIconRes: Int = R.drawable.ic_check_circle,
        onConfirm: () -> Unit
    ) {
        val dialogView = layoutInflater.inflate((if (za.kilowatch.ultimatefilemanager.util.DeviceUtils.isTvDevice(this)) R.layout.dialog_folder_confirm_tv else R.layout.dialog_folder_confirm), null)
        val imgHero = dialogView.findViewById<ImageView>(R.id.imgPickerConfirmHero)
        val txtTitle = dialogView.findViewById<TextView>(R.id.txtPickerConfirmTitle)
        val txtSubtitle = dialogView.findViewById<TextView>(R.id.txtPickerConfirmSubtitle)
        val imgCardIcon = dialogView.findViewById<ImageView>(R.id.imgPickerConfirmCardIcon)
        val txtFolderName = dialogView.findViewById<TextView>(R.id.txtPickerConfirmFolderName)
        val txtPath = dialogView.findViewById<TextView>(R.id.txtPickerConfirmPath)
        val txtDesc = dialogView.findViewById<TextView>(R.id.txtPickerConfirmDesc)
        val btnAction = dialogView.findViewById<com.google.android.material.button.MaterialButton>(R.id.btnPickerConfirmAction)
        val btnCancel = dialogView.findViewById<View>(R.id.btnPickerConfirmCancel)

        imgHero?.setImageResource(heroIconRes)
        imgCardIcon?.setImageResource(heroIconRes)
        txtTitle?.text = title
        txtSubtitle?.text = subtitle
        txtFolderName?.text = folderName
        txtPath?.text = path

        if (description != null) {
            txtDesc?.text = description
            txtDesc?.visibility = View.VISIBLE
        } else {
            txtDesc?.visibility = View.GONE
        }

        btnAction?.text = actionText
        btnAction?.setIconResource(actionIconRes)

        val dialog = MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(dialogView)
            .create()
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        btnAction?.setOnClickListener {
            dialog.dismiss()
            onConfirm()
        }
        btnCancel?.setOnClickListener {
            dialog.dismiss()
        }

        dialog.show()
    }

    private fun showConfirmQuickTransferNetworkDialog() {
        val displayPath = "${share.name}/${if (currentPath.isEmpty()) "" else currentPath}"
        val folderName = if (currentPath.isNotEmpty()) currentPath.substringAfterLast('/') else share.name
        val fileCount = za.kilowatch.ultimatefilemanager.storage.FileClipboard.totalItemCount()
        val msgRes = if (quickTransferIsMove) R.string.quick_transfer_move_confirm else R.string.quick_transfer_copy_confirm
        val posRes = if (quickTransferIsMove) R.string.quick_transfer_move_here else R.string.quick_transfer_copy_here
        val iconRes = if (quickTransferIsMove) R.drawable.ic_move else R.drawable.ic_copy

        showFolderConfirmDialog(
            heroIconRes = iconRes,
            title = getString(if (quickTransferIsMove) R.string.action_move_to else R.string.action_copy_to),
            subtitle = getString(if (quickTransferIsMove) R.string.quick_transfer_move_here else R.string.quick_transfer_copy_here),
            folderName = folderName,
            path = displayPath,
            description = getString(msgRes, fileCount),
            actionText = getString(posRes),
            actionIconRes = iconRes
        ) {
            performPaste()
        }
    }

    private fun showConfirmShareDestNetworkDialog() {
        val displayPath = "${share.name}/${if (currentPath.isEmpty()) "" else currentPath}"
        val folderName = if (currentPath.isNotEmpty()) currentPath.substringAfterLast('/') else share.name
        showFolderConfirmDialog(
            heroIconRes = R.drawable.ic_folder,
            title = getString(R.string.use_this_folder),
            subtitle = "Save Incoming Files",
            folderName = folderName,
            path = displayPath,
            description = getString(R.string.share_receive_confirm, displayPath),
            actionText = getString(R.string.use_this_folder),
            actionIconRes = R.drawable.ic_folder
        ) {
            val result = Intent().apply {
                putExtra(RESULT_SELECTED_SHARE_ID, share.id)
                putExtra(RESULT_SELECTED_NET_PATH, currentPath)
            }
            setResult(RESULT_OK, result)
            finish()
        }
    }

    private fun showConfirmCompressNetworkFolderDialog() {
        val displayPath = "${share.name}/${if (currentPath.isEmpty()) "" else currentPath}"
        val folderName = if (currentPath.isNotEmpty()) currentPath.substringAfterLast('/') else share.name
        showFolderConfirmDialog(
            heroIconRes = R.drawable.ic_compress,
            title = getString(R.string.compress_here),
            subtitle = "Save archive to network storage",
            folderName = folderName,
            path = displayPath,
            description = getString(R.string.save_archive_to_path, displayPath),
            actionText = getString(R.string.use_this_folder),
            actionIconRes = R.drawable.ic_compress
        ) {
            val result = Intent().apply {
                putExtra(RESULT_SELECTED_COMPRESS_SHARE_ID, share.id)
                putExtra(RESULT_SELECTED_COMPRESS_NET_PATH, currentPath)
            }
            setResult(RESULT_OK, result)
            finish()
        }
    }

    private fun showConfirmLocationPickerNetworkFolderDialog() {
        val displayPath = "${share.name}/${if (currentPath.isEmpty()) "" else currentPath}"
        val folderName = if (currentPath.isNotEmpty()) currentPath.substringAfterLast('/') else share.name
        showFolderConfirmDialog(
            heroIconRes = R.drawable.ic_folder,
            title = getString(R.string.select_folder),
            subtitle = "Set Default Network Location",
            folderName = folderName,
            path = displayPath,
            description = getString(R.string.use_network_folder_as_default_location, displayPath),
            actionText = getString(R.string.use_this_folder),
            actionIconRes = R.drawable.ic_folder
        ) {
            val type = when (share.type) {
                ShareType.SMB              -> "SMB"
                ShareType.FTP              -> "FTP"
                ShareType.SFTP, ShareType.SCP -> "SFTP"
                ShareType.TV               -> "TV"
                ShareType.GOOGLE_DRIVE     -> "GOOGLE_DRIVE"
                ShareType.DROPBOX          -> "DROPBOX"
                ShareType.ONEDRIVE         -> "ONEDRIVE"
                ShareType.AWS_S3           -> "AWS S3"
                ShareType.IDRIVE_E2        -> "S3 Storage"
                ShareType.WEBDAV           -> "WebDAV"
                ShareType.DLNA             -> "DLNA"
                ShareType.NFS              -> "NFS"
            }
            val scheme = when (share.type) {
                ShareType.SMB              -> "smb"
                ShareType.FTP              -> "ftp"
                ShareType.SFTP, ShareType.SCP -> "sftp"
                ShareType.TV               -> "tv"
                ShareType.GOOGLE_DRIVE     -> "gdrive"
                ShareType.DROPBOX          -> "dropbox"
                ShareType.ONEDRIVE         -> "onedrive"
                ShareType.AWS_S3           -> "s3"
                ShareType.IDRIVE_E2        -> "idrive-e2"
                ShareType.WEBDAV           -> "webdav"
                ShareType.DLNA             -> "dlna"
                ShareType.NFS              -> "nfs"
            }

            val result = Intent().apply {
                putExtra(RESULT_URI, "$scheme://${share.id}/$currentPath")
                putExtra(RESULT_LABEL, displayPath)
                putExtra(RESULT_TYPE, type)
                putExtra(RESULT_META_ID, share.id)
            }
            setResult(RESULT_OK, result)
            finish()
        }
    }

    private fun showConfirmSafCopyDestNetworkFolderDialog() {
        val displayPath = "${share.name}/${if (currentPath.isEmpty()) "" else currentPath}"
        val folderName = if (currentPath.isNotEmpty()) currentPath.substringAfterLast('/') else share.name
        showFolderConfirmDialog(
            heroIconRes = R.drawable.ic_folder,
            title = getString(R.string.select_folder),
            subtitle = getString(R.string.use_this_folder),
            folderName = folderName,
            path = displayPath,
            description = getString(R.string.use_network_folder_as_default_location, displayPath),
            actionText = getString(R.string.use_this_folder),
            actionIconRes = R.drawable.ic_folder
        ) {
            val scheme = when (share.type) {
                ShareType.SMB              -> "smb"
                ShareType.FTP              -> "ftp"
                ShareType.SFTP, ShareType.SCP -> "sftp"
                ShareType.TV               -> "tv"
                ShareType.GOOGLE_DRIVE     -> "gdrive"
                ShareType.DROPBOX          -> "dropbox"
                ShareType.ONEDRIVE         -> "onedrive"
                ShareType.AWS_S3           -> "s3"
                ShareType.IDRIVE_E2        -> "idrive-e2"
                ShareType.WEBDAV           -> "webdav"
                ShareType.DLNA             -> "dlna"
                ShareType.NFS              -> "nfs"
            }
            val uriString = "$scheme://${share.id}/$currentPath"
            val result = Intent().apply {
                putExtra(RESULT_URI, uriString)
                putExtra(FileBrowserActivity.RESULT_SELECTED_LOCAL_PATH, uriString)
                putExtra(RESULT_LABEL, displayPath)
            }
            setResult(RESULT_OK, result)
            finish()
        }
    }

    private fun confirmSmartSortFolder() {
        val result = Intent().apply {
            putExtra(RESULT_SELECTED_SMART_SORT_PATH, currentPath)
            putExtra(RESULT_SELECTED_SMART_SORT_SHARE_ID, share.id)
        }
        setResult(RESULT_OK, result)
        finish()
    }

    private fun showConfirmToolDestNetworkFolderDialog() {
        val displayPath = "${share.name}/${if (currentPath.isEmpty()) "" else currentPath}"
        val folderName = if (currentPath.isNotEmpty()) currentPath.substringAfterLast('/') else share.name
        showFolderConfirmDialog(
            heroIconRes = R.drawable.ic_tools_hub,
            title = getString(R.string.tool_dest_picker_confirm_title),
            subtitle = getString(R.string.tools_hub_title),
            folderName = folderName,
            path = displayPath,
            description = getString(R.string.tool_dest_picker_confirm_message, displayPath),
            actionText = getString(R.string.tool_dest_picker_confirm_btn),
            actionIconRes = R.drawable.ic_check
        ) {
            val result = Intent().apply {
                putExtra(RESULT_SELECTED_SHARE_ID, share.id)
                putExtra(RESULT_SELECTED_NET_PATH, currentPath)
            }
            setResult(RESULT_OK, result)
            finish()
        }
    }

    private fun updateMultiPickerFab() {
        val count = multiPickedFiles.size
        if (count > 0) {
            fabPaste.text = getString(R.string.tool_picker_confirm_files, count)
            fabPaste.setIconResource(R.drawable.ic_check)
            fabPaste.isEnabled = !isMultiDownloading
            fabPaste.visibility = View.VISIBLE
            fabPaste.setOnClickListener {
                if (!isMultiDownloading) {
                    downloadAndReturnFiles(multiPickedFiles.values.toList())
                }
            }
        } else {
            fabPaste.visibility = View.GONE
        }
    }

    private fun showConfirmScannerNetworkFolderDialog() {
        val displayPath = "${share.name}/${if (currentPath.isEmpty()) "" else currentPath}"
        val folderName = if (currentPath.isNotEmpty()) currentPath.substringAfterLast('/') else share.name
        showFolderConfirmDialog(
            heroIconRes = R.drawable.ic_scanner,
            title = getString(R.string.scanner_use_this_folder),
            subtitle = "Document Scanner Network Destination",
            folderName = folderName,
            path = displayPath,
            description = getString(R.string.scanner_folder_picker_title),
            actionText = getString(R.string.scanner_use_this_folder),
            actionIconRes = R.drawable.ic_scanner
        ) {
            val result = Intent().apply {
                putExtra(RESULT_SELECTED_SHARE_ID, share.id)
                putExtra(RESULT_SELECTED_NET_PATH, currentPath)
            }
            setResult(RESULT_OK, result)
            finish()
        }
    }

    private fun showConfirmViewerDestNetworkDialog() {
        val displayPath = "${share.name}/${if (currentPath.isEmpty()) "" else currentPath}"
        val folderName = if (currentPath.isNotEmpty()) currentPath.substringAfterLast('/') else share.name
        showFolderConfirmDialog(
            heroIconRes = R.drawable.ic_folder,
            title = getString(R.string.viewer_picker_confirm_title),
            subtitle = getString(R.string.viewer_picker_confirm_subtitle),
            folderName = folderName,
            path = displayPath,
            description = getString(R.string.viewer_picker_confirm_desc),
            actionText = getString(R.string.viewer_picker_fab_text),
            actionIconRes = R.drawable.ic_check_circle
        ) {
            val result = Intent().apply {
                putExtra(RESULT_SELECTED_SHARE_ID, share.id)
                putExtra(RESULT_SELECTED_NET_PATH, currentPath)
            }
            setResult(RESULT_OK, result)
            finish()
        }
    }

    private fun showConfirmAutoBackupNetworkFolderDialog() {
        val displayPath = "${share.name}/${if (currentPath.isEmpty()) "" else currentPath}"
        val folderName = if (currentPath.isNotEmpty()) currentPath.substringAfterLast('/') else share.name
        showFolderConfirmDialog(
            heroIconRes = R.drawable.ic_cloud,
            title = getString(R.string.auto_backup_location_confirm_title),
            subtitle = "Automatic Backup Network Destination",
            folderName = folderName,
            path = displayPath,
            description = getString(R.string.auto_backup_location_confirm_message),
            actionText = getString(R.string.auto_backup_select_folder),
            actionIconRes = R.drawable.ic_cloud
        ) {
            val result = Intent().apply {
                putExtra(RESULT_SELECTED_SHARE_ID, share.id)
                putExtra(RESULT_SELECTED_NET_PATH, currentPath)
            }
            setResult(RESULT_OK, result)
            finish()
        }
    }

    private fun showConfirmImageCompressNetworkFolderDialog() {
        val displayPath = "${share.name}/${if (currentPath.isEmpty()) "" else currentPath}"
        val folderName = if (currentPath.isNotEmpty()) currentPath.substringAfterLast('/') else share.name
        showFolderConfirmDialog(
            heroIconRes = R.drawable.ic_compress_image,
            title = getString(R.string.compress_here),
            subtitle = "Save compressed images to network storage",
            folderName = folderName,
            path = displayPath,
            description = getString(R.string.save_archive_to_path, displayPath),
            actionText = getString(R.string.use_this_folder_image),
            actionIconRes = R.drawable.ic_compress_image
        ) {
            val result = Intent().apply {
                putExtra(RESULT_SELECTED_COMPRESS_SHARE_ID, share.id)
                putExtra(RESULT_SELECTED_COMPRESS_NET_PATH, currentPath)
            }
            setResult(RESULT_OK, result)
            finish()
        }
    }

    private fun showConfirmGifCreatorNetworkFolderDialog() {
        val displayPath = "${share.name}/${if (currentPath.isEmpty()) "" else currentPath}"
        val folderName = if (currentPath.isNotEmpty()) currentPath.substringAfterLast('/') else share.name
        showFolderConfirmDialog(
            heroIconRes = R.drawable.ic_gif,
            title = getString(R.string.gif_creator_title),
            subtitle = "Save created GIF to network storage",
            folderName = folderName,
            path = displayPath,
            description = getString(R.string.save_archive_to_path, displayPath),
            actionText = getString(R.string.use_this_folder),
            actionIconRes = R.drawable.ic_gif
        ) {
            val result = Intent().apply {
                putExtra(RESULT_SELECTED_SHARE_ID, share.id.toString())
                putExtra(NetworkBrowserActivity.RESULT_SELECTED_SHARE_ID, share.id)
                putExtra(RESULT_SELECTED_NET_PATH, currentPath)
            }
            setResult(RESULT_OK, result)
            finish()
        }
    }

    private fun showConfirmSyncPathDialog() {
        val displayPath = "${share.name}/${if (currentPath.isEmpty()) "" else currentPath}"
        val folderName = if (currentPath.isNotEmpty()) currentPath.substringAfterLast('/') else share.name
        showFolderConfirmDialog(
            heroIconRes = R.drawable.ic_sync,
            title = getString(R.string.confirm_sync_folder),
            subtitle = "Network Sync Destination",
            folderName = folderName,
            path = displayPath,
            description = getString(R.string.folder_sync_will_back_up_to_this_location_on_the_network_share),
            actionText = getString(R.string.btn_continue),
            actionIconRes = R.drawable.ic_sync
        ) {
            val result = Intent().apply {
                putExtra(RESULT_SELECTED_SYNC_PATH, currentPath)
                putExtra(RESULT_SELECTED_SHARE_ID, share.id)
            }
            setResult(RESULT_OK, result)
            finish()
        }
    }

    private fun showConfirmAdvancedSyncPathDialog() {
        val displayPath = "${share.name}/${if (currentPath.isEmpty()) "" else currentPath}"
        val folderName = if (currentPath.isNotEmpty()) currentPath.substringAfterLast('/') else share.name
        showFolderConfirmDialog(
            heroIconRes = R.drawable.ic_sync_advanced,
            title = getString(R.string.confirm_sync_folder),
            subtitle = "Advanced Sync Network Destination",
            folderName = folderName,
            path = displayPath,
            description = getString(R.string.folder_sync_will_back_up_to_this_location_on_the_network_share),
            actionText = getString(R.string.btn_continue),
            actionIconRes = R.drawable.ic_sync_advanced
        ) {
            val result = Intent().apply {
                putExtra(RESULT_SELECTED_SYNC_PATH, currentPath)
                putExtra(RESULT_SELECTED_SHARE_ID, share.id)
            }
            setResult(RESULT_OK, result)
            finish()
        }
    }

    fun showFavoriteDialog(file: NetworkFile) {
        val effectivePath = za.kilowatch.ultimatefilemanager.settings.FavoritesManager.normalizeSmbServerFavoritePath(
            share = share,
            currentPath = currentPath,
            filePath = file.path
        )

        za.kilowatch.ultimatefilemanager.shortcuts.FavoriteDialogHelper.showAddFavoriteDialog(
            context = this,
            activity = this,
            originalName = file.name,
            path = effectivePath,
            isFolder = file.isDirectory,
            isNetwork = true,
            shareId = share.id,
            showSoftInputOnShow = true,
            onValidationError = { msg -> showPremiumSnackbar(msg) },
            onSaved = {
                fileAdapter.refreshFavorites(this)
                fileAdapter.notifyItemRangeChanged(0, fileAdapter.itemCount)
                fileAdapter.exitSelectionMode()
                showPremiumSnackbar(getString(R.string.favorite_added))
            }
        )
    }

    private fun navigateBack() {
        if (fileAdapter.isSelectionMode && !(isPickerMode && isPickerMultiSelect)) {
            fileAdapter.exitSelectionMode()
            return
        }
        if (currentPath.isNotEmpty()) {
            val nextPath = if (share.type == ShareType.TV) {
                // TV shares use absolute paths (e.g., /storage/emulated/0/Download)
                if (currentPath == initialRootPath) {
                    "" // We hit the volume root, bail back to Drive Selection
                } else {
                    val file = java.io.File(currentPath)
                    val parent = file.parent
                    // Fallback boundary check
                    if (parent == null || parent == "/") "" else parent
                }
            } else {
                // SMB/FTP use relative prefix appending
                val lastSlash = currentPath.lastIndexOf('/')
                if (lastSlash > 0) currentPath.substring(0, lastSlash) else ""
            }
            loadDirectory(targetPath = nextPath, forceReload = false)
        } else {
            if (isTaskRoot) {
                val intent = Intent(this, za.kilowatch.ultimatefilemanager.storage.StorageBrowserActivity::class.java)
                startActivity(intent)
            }
            finish()
        }
    }
    
    private fun updateSubtitle() {
        val hostOrUser = if (share.username.isNotEmpty() && (share.type == ShareType.GOOGLE_DRIVE || share.type == ShareType.ONEDRIVE || share.type == ShareType.DROPBOX)) {
            share.username
        } else if (share.host.isNotEmpty()) {
            share.host
        } else {
            ""
        }
        val pathPart = when {
            share.type == ShareType.SMB && share.isServerMode && currentPath.isEmpty() ->
                getString(R.string.network_folder_shared_folders)
            currentPath.isEmpty() -> "/"
            else -> "/$currentPath"
        }
        txtSubtitle.text = if (hostOrUser.isNotEmpty()) "$hostOrUser · $pathPart" else pathPart
    }

    private fun showMobileNetworkOptionsPopupMenu(anchor: View) {
        val popupView = layoutInflater.inflate(R.layout.popup_header_options_menu, null)
        val popupWidth = (215 * resources.displayMetrics.density).toInt()
        val popupWindow = android.widget.PopupWindow(
            popupView,
            popupWidth,
            android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
            true
        ).apply {
            elevation = 16f * resources.displayMetrics.density
            isOutsideTouchable = true
            isFocusable = true
            setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))
            animationStyle = android.R.style.Animation_Dialog
        }

        popupView.findViewById<View>(R.id.menuItemNewTab)?.setOnClickListener {
            popupWindow.dismiss()
            val intent = Intent(this, za.kilowatch.ultimatefilemanager.tabs.TabbedBrowserActivity::class.java).apply {
                putExtra(za.kilowatch.ultimatefilemanager.tabs.TabbedBrowserActivity.EXTRA_INITIAL_PATH, currentPath)
                putExtra(za.kilowatch.ultimatefilemanager.tabs.TabbedBrowserActivity.EXTRA_INITIAL_SHARE_ID, share.id)
                putExtra(za.kilowatch.ultimatefilemanager.tabs.TabbedBrowserActivity.EXTRA_INITIAL_LABEL, share.name.ifEmpty { share.host })
                val isCloud = share.type == ShareType.GOOGLE_DRIVE || share.type == ShareType.ONEDRIVE || share.type == ShareType.DROPBOX
                putExtra(za.kilowatch.ultimatefilemanager.tabs.TabbedBrowserActivity.EXTRA_INITIAL_STORAGE_TYPE,
                    if (isCloud) za.kilowatch.ultimatefilemanager.tabs.StorageType.CLOUD.name else za.kilowatch.ultimatefilemanager.tabs.StorageType.NETWORK.name)
                putExtra(za.kilowatch.ultimatefilemanager.tabs.TabbedBrowserActivity.EXTRA_OPEN_NEW_TAB_DIALOG, true)
            }
            startActivity(intent)
            finish()
        }

        popupView.findViewById<View>(R.id.menuItemTwinWindow)?.setOnClickListener {
            popupWindow.dismiss()
            val twinInitialPath = if (share.isServerMode) {
                val shareName = share.remotePath.trimStart('/')
                val subPath   = stripSharePrefix(currentPath.trimStart('/'))
                if (shareName.isEmpty()) subPath
                else if (subPath.isEmpty()) shareName
                else "$shareName/$subPath"
            } else {
                currentPath
            }
            val intent = Intent(this, za.kilowatch.ultimatefilemanager.storage.TwinWindowActivity::class.java).apply {
                putExtra(za.kilowatch.ultimatefilemanager.storage.TwinWindowActivity.EXTRA_TOP_SHARE_ID, share.id)
                putExtra(za.kilowatch.ultimatefilemanager.storage.TwinWindowActivity.EXTRA_TOP_SHARE_PATH, twinInitialPath)
            }
            startActivity(intent)
        }

        popupView.findViewById<View>(R.id.menuItemCopyFolderPath)?.setOnClickListener {
            popupWindow.dismiss()
            copyCurrentNetworkFolderPathToClipboard()
        }

        val itemQuickGuide = popupView.findViewById<View>(R.id.menuItemQuickGuide)
        if (!isTv && browserGuideController != null) {
            itemQuickGuide?.visibility = View.VISIBLE
            itemQuickGuide?.setOnClickListener {
                popupWindow.dismiss()
                browserGuideController?.startReplay()
            }
        } else {
            itemQuickGuide?.visibility = View.GONE
        }

        popupView.findViewById<View>(R.id.menuItemSettings)?.setOnClickListener {
            popupWindow.dismiss()
            startActivity(Intent(this, za.kilowatch.ultimatefilemanager.settings.SettingsActivity::class.java))
        }

        val xOffset = -(popupWidth - anchor.width)
        popupWindow.showAsDropDown(anchor, xOffset, (4 * resources.displayMetrics.density).toInt())
    }

    private fun setupMobileBrowserGuide() {
        if (isTv) return
        val spotlight = findViewById<za.kilowatch.ultimatefilemanager.tabs.TabGuideSpotlightView>(R.id.browserGuideSpotlight) ?: return
        val menuOverlay = findViewById<android.widget.FrameLayout>(R.id.guideMenuOverlayContainer) ?: return

        browserGuideController = za.kilowatch.ultimatefilemanager.guide.BrowserGuideController(
            activity = this,
            spotlightView = spotlight,
            menuOverlayContainer = menuOverlay,
            host = object : za.kilowatch.ultimatefilemanager.guide.BrowserGuideController.BrowserGuideHost {
                override val guideContext = za.kilowatch.ultimatefilemanager.guide.BrowserGuideContext.NETWORK_OR_CLOUD

                override fun isEligibleForAutoStart(): Boolean {
                    if (isTv) return false
                    val isAnyPicker = isPickerMode || isSyncFolderPickerMode || isAdvancedSyncFolderPickerMode ||
                        isCompressDestPickerMode || isLocationPickerMode || isQuickTransferPickerMode ||
                        isShareDestPickerMode || isScannerFolderPicker || isToolDestPicker || isViewerDestPicker ||
                        isAutoBackupFolderPicker || isImageCompressDestPickerMode || isGifCreatorDestPickerMode ||
                        isSafCopyDestPickerMode || isSmartSortPickerMode || isSmartSortCategoryPickerMode
                    if (isAnyPicker) return false
                    if (::fileAdapter.isInitialized && fileAdapter.isSelectionMode) return false
                    if (findViewById<View>(R.id.cardLocalNetBanner)?.visibility == View.VISIBLE) return false
                    if (findViewById<View>(R.id.cardScopeErrorGuide)?.visibility == View.VISIBLE) return false
                    val normalHeader = findViewById<View>(R.id.layoutHeaderNormal)
                    if (normalHeader == null || normalHeader.visibility != View.VISIBLE) return false
                    return true
                }

                override fun resolveTopBarTarget(step: za.kilowatch.ultimatefilemanager.guide.BrowserGuideStep): View? {
                    return when (step) {
                        za.kilowatch.ultimatefilemanager.guide.BrowserGuideStep.SEARCH -> findViewById(R.id.btnSearchToggle)
                        za.kilowatch.ultimatefilemanager.guide.BrowserGuideStep.VIEW_MODE -> findViewById(R.id.btnViewToggle)
                        za.kilowatch.ultimatefilemanager.guide.BrowserGuideStep.SORT -> findViewById(R.id.btnSort)
                        za.kilowatch.ultimatefilemanager.guide.BrowserGuideStep.CREATE_NEW -> findViewById(R.id.btnCreateNew)
                        za.kilowatch.ultimatefilemanager.guide.BrowserGuideStep.REFRESH_OR_INDEX -> findViewById(R.id.btnRefresh)
                        za.kilowatch.ultimatefilemanager.guide.BrowserGuideStep.MORE -> findViewById(R.id.btnOptionsToggle)
                        else -> null
                    }
                }

                override fun isFlatViewVisible(): Boolean = false

                override fun isSafelyRemoveVisible(): Boolean = false
            }
        )
    }

    private fun copyCurrentNetworkFolderPathToClipboard() {
        val cleanCur = currentPath.trim('/')
        val fullPath = when (share.type) {
            ShareType.SMB -> {
                if (share.isServerMode) {
                    if (cleanCur.isEmpty()) "smb://${share.host}/" else "smb://${share.host}/$cleanCur"
                } else {
                    val prefix = share.remotePath.trim('/')
                    val combined = when {
                        prefix.isEmpty() -> cleanCur
                        cleanCur.isEmpty() -> prefix
                        else -> "$prefix/$cleanCur"
                    }
                    if (combined.isEmpty()) "smb://${share.host}/" else "smb://${share.host}/$combined"
                }
            }
            ShareType.FTP -> {
                val host = if (share.port > 0 && share.port != 21) "${share.host}:${share.port}" else share.host
                val prefix = share.remotePath.trim('/')
                val combined = when {
                    prefix.isEmpty() -> cleanCur
                    cleanCur.isEmpty() -> prefix
                    else -> "$prefix/$cleanCur"
                }
                "ftp://$host/$combined"
            }
            ShareType.SFTP -> {
                val host = if (share.port > 0 && share.port != 22) "${share.host}:${share.port}" else share.host
                val prefix = share.remotePath.trim('/')
                val combined = when {
                    prefix.isEmpty() -> cleanCur
                    cleanCur.isEmpty() -> prefix
                    else -> "$prefix/$cleanCur"
                }
                "sftp://$host/$combined"
            }
            ShareType.SCP -> {
                val host = if (share.port > 0 && share.port != 22) "${share.host}:${share.port}" else share.host
                val prefix = share.remotePath.trim('/')
                val combined = when {
                    prefix.isEmpty() -> cleanCur
                    cleanCur.isEmpty() -> prefix
                    else -> "$prefix/$cleanCur"
                }
                "scp://$host/$combined"
            }
            ShareType.NFS -> {
                val prefix = share.remotePath.trim('/')
                val combined = when {
                    prefix.isEmpty() -> cleanCur
                    cleanCur.isEmpty() -> prefix
                    else -> "$prefix/$cleanCur"
                }
                "nfs://${share.host}/$combined"
            }
            ShareType.WEBDAV -> {
                val rawHost = share.host.removePrefix("http://").removePrefix("https://")
                val scheme = if (share.host.startsWith("http://")) "http" else "https"
                if (cleanCur.isEmpty()) "$scheme://$rawHost" else "$scheme://${rawHost.trimEnd('/')}/$cleanCur"
            }
            ShareType.TV -> {
                if (share.host.isNotEmpty()) {
                    if (cleanCur.isEmpty()) "tv://${share.host}/" else "tv://${share.host}/$cleanCur"
                } else {
                    val storageName = if (share.name.isNotEmpty()) share.name else "TV"
                    if (cleanCur.isEmpty()) "$storageName/" else "$storageName/$cleanCur"
                }
            }
            ShareType.GOOGLE_DRIVE,
            ShareType.ONEDRIVE,
            ShareType.DROPBOX,
            ShareType.AWS_S3,
            ShareType.IDRIVE_E2,
            ShareType.DLNA -> {
                val storageName = when {
                    share.name.isNotEmpty() -> share.name
                    share.type == ShareType.GOOGLE_DRIVE -> "Google Drive"
                    share.type == ShareType.ONEDRIVE -> "OneDrive"
                    share.type == ShareType.DROPBOX -> "Dropbox"
                    share.type == ShareType.AWS_S3 -> "S3"
                    share.type == ShareType.IDRIVE_E2 -> "IDrive E2"
                    share.type == ShareType.DLNA -> "DLNA"
                    else -> "Cloud"
                }
                if (cleanCur.isEmpty()) "$storageName/" else "$storageName/$cleanCur"
            }
        }

        val clipboard = getSystemService(android.content.Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
        if (clipboard != null) {
            val clip = android.content.ClipData.newPlainText("Folder Path", fullPath)
            clipboard.setPrimaryClip(clip)
            showPremiumSnackbar(getString(R.string.folder_path_copied))
        }
    }

    private fun handleQuickActionClick(actionId: String) {
        val selected = fileAdapter.getSelectedFiles()
        val count = selected.size
        val pm = za.kilowatch.ultimatefilemanager.settings.ToolbarIconsPreferenceManager

        when (actionId) {
            pm.ACTION_DELETE -> {
                if (!share.readOnly) showDeleteConfirmation()
            }
            pm.ACTION_COPY -> handleNetworkCopyOrCut(selected, isMove = false)
            pm.ACTION_MOVE -> handleNetworkCopyOrCut(selected, isMove = true)
            pm.ACTION_RENAME -> {
                if (selected.size == 1) {
                    showRenameDialog(selected.first())
                } else if (selected.size > 1) {
                    val items = selected.map { za.kilowatch.ultimatefilemanager.storage.BatchRenameItem.fromNetworkFile(it, share) }
                    if (DeviceUtils.isTvDevice(this)) {
                        val intent = Intent(this, za.kilowatch.ultimatefilemanager.storage.BatchRenameTvActivity::class.java).apply {
                            putParcelableArrayListExtra("items", ArrayList(items))
                        }
                        batchRenameTvLauncher.launch(intent)
                    } else {
                        val dialog = za.kilowatch.ultimatefilemanager.storage.BatchRenameDialogFragment.newInstance(items)
                        dialog.setOnCompleteListener { _, _, renamedMap -> onBatchRenameCompleted(renamedMap) }
                        dialog.show(supportFragmentManager, za.kilowatch.ultimatefilemanager.storage.BatchRenameDialogFragment.TAG)
                    }
                }
            }
            pm.ACTION_UPLOAD_OTHER_STORAGE -> {
                fileAdapter.exitSelectionMode()
                uploadNetworkFilesToOtherStorage(selected)
            }
            pm.ACTION_SHARE -> {
                val shareable = selected.filter { !it.isDirectory }
                if (shareable.isNotEmpty()) shareNetworkFiles(shareable)
            }
            pm.ACTION_OPEN_WITH -> {
                if (selected.size == 1 && !selected.first().isDirectory) {
                    cacheNetworkFile(selected.first()) { localFile ->
                        FileViewerRouter.showOpenWithDialog(this, localFile, isNetwork = true)
                    }
                }
            }
            pm.ACTION_OPEN_AS -> {
                if (selected.size == 1 && !selected.first().isDirectory) {
                    cacheNetworkFile(selected.first()) { localFile ->
                        OpenAsBottomSheet.newInstance(localFile.absolutePath, selected.first().name, true)
                            .show(supportFragmentManager, OpenAsBottomSheet.TAG)
                    }
                }
            }
            pm.ACTION_EXTRACT_SUBTITLES -> {
                if (selected.size == 1 && !selected.first().isDirectory) {
                    extractSubtitlesFromNetworkVideo(selected.first())
                }
            }
            pm.ACTION_EXTRACT_AUDIO -> {
                if (selected.size == 1 && !selected.first().isDirectory) {
                    extractAudioFromNetworkVideo(selected.first())
                }
            }
            pm.ACTION_CONVERT_TO_MP4 -> {
                if (selected.size == 1 && !selected.first().isDirectory) {
                    convertNetworkVideoToMp4(selected.first())
                }
            }
            pm.ACTION_COMPRESS -> showArchiveOptions(selected)
            pm.ACTION_EXTRACT -> {
                val archives = selected.filter { za.kilowatch.ultimatefilemanager.archive.ArchiveManager.isSupportedArchiveExtension(it.name.substringAfterLast('.')) }
                if (archives.isNotEmpty()) performNetworkExtractHere(archives)
            }
            pm.ACTION_FAVORITE -> {
                if (count == 1) showFavoriteDialog(selected.first())
            }
            pm.ACTION_SELECT_ALL -> {
                if (fileAdapter.isAllSelected()) fileAdapter.deselectAll() else fileAdapter.selectAll()
            }
            pm.ACTION_INVERT_SELECTION -> fileAdapter.invertSelection()
            pm.ACTION_CHECKSUM -> {
                val files = selected.filter { !it.isDirectory }
                if (files.isNotEmpty()) {
                    fileAdapter.exitSelectionMode()
                    val sources = files.map { za.kilowatch.ultimatefilemanager.checksum.NetworkFileSource(share, it) }
                    za.kilowatch.ultimatefilemanager.checksum.ChecksumDialogFragment.newInstance(sources)
                        .show(supportFragmentManager, za.kilowatch.ultimatefilemanager.checksum.ChecksumDialogFragment.TAG)
                }
            }
            pm.ACTION_DELETE_RULES -> {
                if (!share.readOnly && selected.isNotEmpty() && selected.all { it.isDirectory }) {
                    openDeleteRulesForNetworkFolders(selected)
                }
            }
            pm.ACTION_MUSIC_TAGGER -> {
                val audioFiles = selected.filter {
                    !it.isDirectory && za.kilowatch.ultimatefilemanager.viewer.FileViewerRouter.isAudio(it.name.substringAfterLast('.'))
                }
                if (audioFiles.isNotEmpty()) {
                    fileAdapter.exitSelectionMode()
                    downloadNetworkAudioAndLaunchTagger(audioFiles)
                }
            }
            pm.ACTION_COPY_ENCRYPT -> {
                val encryptable = selected.filter { !it.isDirectory }
                if (encryptable.isNotEmpty()) {
                    showNetworkVaultPicker(encryptable, isMove = false)
                }
            }
            pm.ACTION_MOVE_ENCRYPT -> {
                val encryptable = selected.filter { !it.isDirectory }
                if (encryptable.isNotEmpty()) {
                    showNetworkVaultPicker(encryptable, isMove = true)
                }
            }
            pm.ACTION_IMAGE_COMPRESS -> {
                val netImages = selected.filter {
                    !it.isDirectory && it.name.substringAfterLast('.').lowercase() in za.kilowatch.ultimatefilemanager.viewer.FileViewerRouter.IMAGE_EXTENSIONS
                }
                if (netImages.isNotEmpty()) {
                    downloadNetworkImagesAndCompress(netImages)
                }
            }
            pm.ACTION_CREATE_GIF -> {
                val netImages = selected.filter {
                    !it.isDirectory && it.name.substringAfterLast('.').lowercase() in za.kilowatch.ultimatefilemanager.viewer.FileViewerRouter.IMAGE_EXTENSIONS
                }
                if (netImages.size >= 2) {
                    downloadNetworkImagesAndCreateGif(netImages)
                }
            }
            pm.ACTION_EXIF_TOOLS -> {
                val netImages = selected.filter {
                    !it.isDirectory && it.name.substringAfterLast('.').lowercase() in za.kilowatch.ultimatefilemanager.viewer.FileViewerRouter.IMAGE_EXTENSIONS
                }
                if (netImages.isNotEmpty() && !DeviceUtils.isTvDevice(this)) {
                    downloadNetworkImagesAndLaunchExifTools(netImages)
                }
            }
            pm.ACTION_TOOLS_HUB -> {
                fileAdapter.exitSelectionMode()
                startActivity(Intent(this, za.kilowatch.ultimatefilemanager.tools.hub.ToolsHubActivity::class.java))
            }
            pm.ACTION_SET_HOME_WALLPAPER -> {
                if (count == 1 && !selected.first().isDirectory && !DeviceUtils.isTvDevice(this)) {
                    setNetworkWallpaper(selected.first(), android.app.WallpaperManager.FLAG_SYSTEM)
                }
            }
            pm.ACTION_SET_LOCK_WALLPAPER -> {
                if (count == 1 && !selected.first().isDirectory && !DeviceUtils.isTvDevice(this)) {
                    setNetworkWallpaper(selected.first(), android.app.WallpaperManager.FLAG_LOCK)
                }
            }
            pm.ACTION_SET_RINGTONE -> {
                if (count == 1 && !selected.first().isDirectory && !DeviceUtils.isTvDevice(this)) {
                    setNetworkSystemSound(selected.first(), android.media.RingtoneManager.TYPE_RINGTONE)
                }
            }
            pm.ACTION_SET_NOTIFICATION -> {
                if (count == 1 && !selected.first().isDirectory && !DeviceUtils.isTvDevice(this)) {
                    setNetworkSystemSound(selected.first(), android.media.RingtoneManager.TYPE_NOTIFICATION)
                }
            }
            pm.ACTION_SET_ALARM -> {
                if (count == 1 && !selected.first().isDirectory && !DeviceUtils.isTvDevice(this)) {
                    setNetworkSystemSound(selected.first(), android.media.RingtoneManager.TYPE_ALARM)
                }
            }
            "protect", pm.ACTION_PROTECT_UNPROTECT -> {
                val hasUnprotected = fileAdapter.hasAnySelectedUnprotected(this, share.id)
                val targetProtect = hasUnprotected
                lifecycleScope.launch(Dispatchers.IO) {
                    for (file in selected) {
                        za.kilowatch.ultimatefilemanager.settings.ProtectedFilesManager.setProtected(this@NetworkBrowserActivity, file.path, share.id, protected = targetProtect)
                    }
                    withContext(Dispatchers.Main) {
                        fileAdapter.exitSelectionMode()
                        loadDirectory()
                        val msg = if (targetProtect) getString(R.string.toast_protected_success, selected.size) else getString(R.string.toast_unprotected_success, selected.size)
                        showPremiumSnackbar(msg)
                    }
                }
            }
            "unprotect" -> {
                lifecycleScope.launch(Dispatchers.IO) {
                    for (file in selected) {
                        za.kilowatch.ultimatefilemanager.settings.ProtectedFilesManager.setProtected(this@NetworkBrowserActivity, file.path, share.id, protected = false)
                    }
                    withContext(Dispatchers.Main) {
                        fileAdapter.exitSelectionMode()
                        loadDirectory()
                        showPremiumSnackbar(getString(R.string.toast_unprotected_success, selected.size))
                    }
                }
            }
            "pin", pm.ACTION_PIN_UNPIN -> {
                val hasUnpinned = fileAdapter.hasAnySelectedUnpinned(this, share.id)
                val targetPin = hasUnpinned
                lifecycleScope.launch(Dispatchers.IO) {
                    for (file in selected) {
                        za.kilowatch.ultimatefilemanager.settings.PinnedFilesManager.setPinned(this@NetworkBrowserActivity, file.path, share.id, pinned = targetPin)
                    }
                    withContext(Dispatchers.Main) {
                        fileAdapter.exitSelectionMode()
                        loadDirectory()
                        val msg = if (targetPin) getString(R.string.toast_pinned_success, selected.size) else getString(R.string.toast_unpinned_success, selected.size)
                        showPremiumSnackbar(msg)
                    }
                }
            }
            "unpin" -> {
                lifecycleScope.launch(Dispatchers.IO) {
                    for (file in selected) {
                        za.kilowatch.ultimatefilemanager.settings.PinnedFilesManager.setPinned(this@NetworkBrowserActivity, file.path, share.id, pinned = false)
                    }
                    withContext(Dispatchers.Main) {
                        fileAdapter.exitSelectionMode()
                        loadDirectory()
                        showPremiumSnackbar(getString(R.string.toast_unpinned_success, selected.size))
                    }
                }
            }
            pm.ACTION_MORE -> {
                fabTools?.performClick()
            }
        }
    }

    private fun buildSelectionToolActions(forTv: Boolean): List<FileToolsBottomSheet.ActionItem> {
        val selected = fileAdapter.getSelectedFiles()
        val count = selected.size
        if (count == 0) return emptyList()

        val list = mutableListOf<FileToolsBottomSheet.ActionItem>()
        val pm = za.kilowatch.ultimatefilemanager.settings.ToolbarIconsPreferenceManager

        // 0. Invert Selection
        if (pm.isIconEnabled(this, pm.KEY_INVERT_SELECTION)) {
            list.add(FileToolsBottomSheet.ActionItem("invert_selection", getString(R.string.action_invert_selection), R.drawable.ic_invert_selection, "toolbar_invert_selection") {
                fileAdapter.invertSelection()
            })
        }

        // 1. Copy
        if (pm.isIconEnabled(this, pm.KEY_COPY)) {
            list.add(FileToolsBottomSheet.ActionItem("copy", getString(R.string.action_copy), R.drawable.ic_copy, "toolbar_copy") {
                handleNetworkCopyOrCut(selected, isMove = false)
            })
        }

        // 2. Move (Cut)
        if (!share.readOnly && pm.isIconEnabled(this, pm.KEY_MOVE)) {
            list.add(FileToolsBottomSheet.ActionItem("move", getString(R.string.action_move), R.drawable.ic_move, "toolbar_move") {
                handleNetworkCopyOrCut(selected, isMove = true)
            })
        }

        // Delete
        if (!share.readOnly && pm.isIconEnabled(this, pm.KEY_DELETE)) {
            list.add(FileToolsBottomSheet.ActionItem("delete", getString(R.string.action_delete), R.drawable.ic_delete, "toolbar_delete") {
                showDeleteConfirmation()
            })
        }

        // 3. Rename (strictly single-item on TV; Batch Rename on mobile only)
        if (!share.readOnly && pm.isIconEnabled(this, pm.KEY_RENAME) && (!forTv || count == 1)) {
            list.add(FileToolsBottomSheet.ActionItem("rename", getString(R.string.action_rename), R.drawable.ic_edit, "toolbar_rename") {
                if (selected.size == 1) {
                    showRenameDialog(selected.first())
                } else if (!forTv) {
                    val items = selected.map { BatchRenameItem.fromNetworkFile(it, share) }
                    val dialog = BatchRenameDialogFragment.newInstance(items)
                    dialog.setOnCompleteListener { _, _, renamedMap ->
                        onBatchRenameCompleted(renamedMap)
                    }
                    dialog.show(supportFragmentManager, BatchRenameDialogFragment.TAG)
                }
            })
        }

            // Upload to Other Storage
            if (pm.isIconEnabled(this, pm.KEY_UPLOAD_OTHER_STORAGE)) {
                list.add(FileToolsBottomSheet.ActionItem("upload_other_storage", getString(R.string.action_upload_other_storage), R.drawable.ic_cloud, "toolbar_upload_other_storage") {
                    fileAdapter.exitSelectionMode()
                    uploadNetworkFilesToOtherStorage(selected)
                })
            }

            // 4. Share
            if (pm.isIconEnabled(this, pm.KEY_SHARE)) {
                val shareable = selected.filter { !it.isDirectory }
                if (shareable.isNotEmpty()) {
                    list.add(FileToolsBottomSheet.ActionItem("share", getString(R.string.action_share), R.drawable.ic_share, "toolbar_share") {
                        shareNetworkFiles(shareable)
                    })
                }
            }

            // 4a. Open With
            if (count == 1 && !selected.first().isDirectory && pm.isIconEnabled(this, pm.KEY_OPEN_WITH)) {
                list.add(FileToolsBottomSheet.ActionItem("open_with", getString(R.string.toolbar_open_with), R.drawable.ic_apps, "toolbar_open_with") {
                    cacheNetworkFile(selected.first()) { localFile ->
                        FileViewerRouter.showOpenWithDialog(this, localFile, isNetwork = true)
                    }
                })
            }

            // 4b. Open As
            if (count == 1 && !selected.first().isDirectory && pm.isIconEnabled(this, pm.KEY_OPEN_AS)) {
                list.add(FileToolsBottomSheet.ActionItem("open_as", getString(R.string.toolbar_open_as), R.drawable.ic_apps, "toolbar_open_as") {
                    cacheNetworkFile(selected.first()) { localFile ->
                        OpenAsBottomSheet.newInstance(localFile.absolutePath, selected.first().name, true)
                            .show(supportFragmentManager, OpenAsBottomSheet.TAG)
                    }
                })
            }

            // 5. Favorite
            if (count == 1 && pm.isIconEnabled(this, pm.KEY_FAVORITE)) {
                list.add(FileToolsBottomSheet.ActionItem("favorite", getString(R.string.action_favorite), R.drawable.ic_star, "toolbar_favorite") {
                    showFavoriteDialog(selected.first())
                })
            }

            // 6. Compress
            if (pm.isIconEnabled(this, pm.KEY_COMPRESS)) {
                list.add(FileToolsBottomSheet.ActionItem("compress", getString(R.string.action_compress), R.drawable.ic_compress, "toolbar_compress") {
                    showArchiveOptions(selected)
                })
            }

            // 6b. Extract Here
            val hasArchiveSelected = selected.isNotEmpty() && selected.any {
                ArchiveManager.isSupportedArchiveExtension(it.name.substringAfterLast('.'))
            }
            if (hasArchiveSelected && pm.isIconEnabled(this, pm.KEY_EXTRACT)) {
                list.add(FileToolsBottomSheet.ActionItem("extract_here", getString(R.string.action_extract_here), R.drawable.ic_extract, "toolbar_extract") {
                    performNetworkExtractHere(selected.filter {
                        ArchiveManager.isSupportedArchiveExtension(it.name.substringAfterLast('.'))
                    })
                })
            }

            // 7. Compress Image
            val allImages = selected.isNotEmpty() && selected.all {
                it.name.substringAfterLast('.').lowercase() in za.kilowatch.ultimatefilemanager.viewer.FileViewerRouter.IMAGE_EXTENSIONS
            }
            if (allImages && pm.isIconEnabled(this, pm.KEY_IMAGE_COMPRESS)) {
                list.add(FileToolsBottomSheet.ActionItem("image_compress", getString(R.string.action_compress_image), R.drawable.ic_compress_image, "toolbar_image_compress") {
                    downloadNetworkImagesAndCompress(selected.filter {
                        it.name.substringAfterLast('.').lowercase() in za.kilowatch.ultimatefilemanager.viewer.FileViewerRouter.IMAGE_EXTENSIONS
                    })
                })
            }

            // Create GIF (Requires 2+ images)
            val canCreateGif = selected.size >= 2 && allImages
            if (canCreateGif && pm.isIconEnabled(this, pm.KEY_CREATE_GIF)) {
                list.add(FileToolsBottomSheet.ActionItem("create_gif", getString(R.string.action_create_gif), R.drawable.ic_gif, "toolbar_create_gif") {
                    downloadNetworkImagesAndCreateGif(selected.filter {
                        it.name.substringAfterLast('.').lowercase() in za.kilowatch.ultimatefilemanager.viewer.FileViewerRouter.IMAGE_EXTENSIONS
                    })
                })
            }

            // Extract Subtitles from Video
            if (count == 1 && !selected.first().isDirectory &&
                za.kilowatch.ultimatefilemanager.viewer.FileViewerRouter.isVideo(selected.first().name.substringAfterLast('.')) &&
                za.kilowatch.ultimatefilemanager.media.FFmpegMediaHelper.isAvailable() &&
                pm.isIconEnabled(this, pm.KEY_EXTRACT_SUBTITLES)) {
                list.add(FileToolsBottomSheet.ActionItem("extract_subtitles", getString(R.string.toolbar_extract_subtitles), R.drawable.ic_subtitles, "toolbar_extract_subtitles") {
                    extractSubtitlesFromNetworkVideo(selected.first())
                })
            }

            // Extract Audio from Video
            if (count == 1 && !selected.first().isDirectory &&
                za.kilowatch.ultimatefilemanager.viewer.FileViewerRouter.isVideo(selected.first().name.substringAfterLast('.')) &&
                za.kilowatch.ultimatefilemanager.media.FFmpegMediaHelper.isAvailable() &&
                pm.isIconEnabled(this, pm.KEY_EXTRACT_AUDIO)) {
                list.add(FileToolsBottomSheet.ActionItem("extract_audio", getString(R.string.toolbar_extract_audio), R.drawable.ic_audio_track, "toolbar_extract_audio") {
                    extractAudioFromNetworkVideo(selected.first())
                })
            }

            // Convert Video to MP4
            if (count == 1 && !selected.first().isDirectory &&
                za.kilowatch.ultimatefilemanager.viewer.FileViewerRouter.isVideo(selected.first().name.substringAfterLast('.')) &&
                za.kilowatch.ultimatefilemanager.media.FFmpegMediaHelper.isAvailable() &&
                pm.isIconEnabled(this, pm.KEY_CONVERT_TO_MP4)) {
                list.add(FileToolsBottomSheet.ActionItem("convert_to_mp4", getString(R.string.toolbar_convert_to_mp4), R.drawable.ic_convert_video, "toolbar_convert_to_mp4") {
                    convertNetworkVideoToMp4(selected.first())
                })
            }

            // Photo EXIF Cleaner & Renamer (Mobile Only)
            if (allImages && !za.kilowatch.ultimatefilemanager.util.DeviceUtils.isTvDevice(this) && pm.isIconEnabled(this, pm.KEY_EXIF_TOOLS)) {
                list.add(FileToolsBottomSheet.ActionItem("exif_tools", getString(R.string.action_exif_cleaner_renamer), R.drawable.ic_exif_cleaner, "toolbar_exif_cleaner") {
                    downloadNetworkImagesAndLaunchExifTools(selected.filter {
                        it.name.substringAfterLast('.').lowercase() in za.kilowatch.ultimatefilemanager.viewer.FileViewerRouter.IMAGE_EXTENSIONS
                    })
                })
            }

            // Tools Hub (PDF, Image, Video & Audio Suite)
            if (pm.isIconEnabled(this, pm.KEY_TOOLS_HUB)) {
                list.add(FileToolsBottomSheet.ActionItem("tools_hub", getString(R.string.tools_hub_title), R.drawable.ic_tools_hub, "toolbar_tools_hub") {
                    fileAdapter.exitSelectionMode()
                    startActivity(Intent(this, za.kilowatch.ultimatefilemanager.tools.hub.ToolsHubActivity::class.java))
                })
            }

            // Wallpaper (Single network image file, mobile only)
            val isSingleNetworkImage = count == 1 && !selected.first().isDirectory &&
                selected.first().name.substringAfterLast('.').lowercase() in za.kilowatch.ultimatefilemanager.viewer.FileViewerRouter.IMAGE_EXTENSIONS
            if (isSingleNetworkImage && !za.kilowatch.ultimatefilemanager.util.DeviceUtils.isTvDevice(this)) {
                val targetFile = selected.first()

                // Set Home Wallpaper
                if (pm.isIconEnabled(this, pm.KEY_SET_HOME_WALLPAPER)) {
                    list.add(FileToolsBottomSheet.ActionItem("set_home_wallpaper", getString(R.string.action_set_home_wallpaper), R.drawable.ic_wallpaper_home, "toolbar_set_home_wallpaper") {
                        setNetworkWallpaper(targetFile, android.app.WallpaperManager.FLAG_SYSTEM)
                    })
                }

                // Set Lock Wallpaper
                if (pm.isIconEnabled(this, pm.KEY_SET_LOCK_WALLPAPER)) {
                    list.add(FileToolsBottomSheet.ActionItem("set_lock_wallpaper", getString(R.string.action_set_lock_wallpaper), R.drawable.ic_wallpaper_lock, "toolbar_set_lock_wallpaper") {
                        setNetworkWallpaper(targetFile, android.app.WallpaperManager.FLAG_LOCK)
                    })
                }
            }

            // Music Tagger (All selected items are audio files, mobile only)
            val allNetworkAudio = selected.isNotEmpty() && selected.all {
                !it.isDirectory && za.kilowatch.ultimatefilemanager.viewer.FileViewerRouter.isAudio(it.name.substringAfterLast('.'))
            }
            if (allNetworkAudio && !za.kilowatch.ultimatefilemanager.util.DeviceUtils.isTvDevice(this) && pm.isIconEnabled(this, pm.KEY_MUSIC_TAGGER)) {
                list.add(FileToolsBottomSheet.ActionItem("music_tagger", getString(R.string.action_music_tagger), R.drawable.ic_music_tag, "toolbar_music_tagger") {
                    downloadNetworkAudioAndLaunchTagger(selected.filter {
                        !it.isDirectory && za.kilowatch.ultimatefilemanager.viewer.FileViewerRouter.isAudio(it.name.substringAfterLast('.'))
                    })
                })
            }

            // System Sound (Single network audio file, mobile only)
            val isSingleNetworkAudio = count == 1 && !selected.first().isDirectory &&
                za.kilowatch.ultimatefilemanager.viewer.FileViewerRouter.isAudio(selected.first().name.substringAfterLast('.'))
            if (isSingleNetworkAudio && !za.kilowatch.ultimatefilemanager.util.DeviceUtils.isTvDevice(this)) {
                val targetFile = selected.first()

                // Set Ringtone
                if (pm.isIconEnabled(this, pm.KEY_SET_RINGTONE)) {
                    list.add(FileToolsBottomSheet.ActionItem("set_ringtone", getString(R.string.action_set_ringtone), R.drawable.ic_ringtone, "toolbar_set_ringtone") {
                        setNetworkSystemSound(targetFile, android.media.RingtoneManager.TYPE_RINGTONE)
                    })
                }

                // Set Notification Sound
                if (pm.isIconEnabled(this, pm.KEY_SET_NOTIFICATION)) {
                    list.add(FileToolsBottomSheet.ActionItem("set_notification", getString(R.string.action_set_notification), R.drawable.ic_notification_sound, "toolbar_set_notification") {
                        setNetworkSystemSound(targetFile, android.media.RingtoneManager.TYPE_NOTIFICATION)
                    })
                }

                // Set Alarm Sound
                if (pm.isIconEnabled(this, pm.KEY_SET_ALARM)) {
                    list.add(FileToolsBottomSheet.ActionItem("set_alarm", getString(R.string.action_set_alarm), R.drawable.ic_alarm_sound, "toolbar_set_alarm") {
                        setNetworkSystemSound(targetFile, android.media.RingtoneManager.TYPE_ALARM)
                    })
                }
            }

            // 8. Copy Encrypted
            if (pm.isIconEnabled(this, pm.KEY_COPY_ENCRYPT)) {
                val encryptable = selected.filter { !it.isDirectory }
                if (encryptable.isNotEmpty()) {
                    list.add(FileToolsBottomSheet.ActionItem("copy_encrypt", getString(R.string.action_copy_encrypt), R.drawable.ic_copy, "toolbar_copy_encrypt") {
                        showNetworkVaultPicker(encryptable, isMove = false)
                    })
                }
            }

            // 9. Move Encrypted
            if (pm.isIconEnabled(this, pm.KEY_MOVE_ENCRYPT)) {
                val encryptable = selected.filter { !it.isDirectory }
                if (encryptable.isNotEmpty()) {
                    list.add(FileToolsBottomSheet.ActionItem("move_encrypt", getString(R.string.action_move_encrypt), R.drawable.ic_move, "toolbar_move_encrypt") {
                        showNetworkVaultPicker(encryptable, isMove = true)
                    })
                }
            }

            // 10. Protect
            val hasUnprotected = fileAdapter.hasAnySelectedUnprotected(this, share.id)
            if (hasUnprotected && pm.isIconEnabled(this, pm.KEY_PROTECT)) {
                list.add(FileToolsBottomSheet.ActionItem("protect", getString(R.string.protect), R.drawable.ic_shield_protected, "toolbar_protect") {
                    lifecycleScope.launch(Dispatchers.IO) {
                        for (file in selected) {
                            za.kilowatch.ultimatefilemanager.settings.ProtectedFilesManager.setProtected(this@NetworkBrowserActivity, file.path, share.id, protected = true)
                        }
                        withContext(Dispatchers.Main) {
                            fileAdapter.deselectAll()
                            loadDirectory()
                            showPremiumSnackbar(getString(R.string.toast_protected_success, selected.size))
                        }
                    }
                })
            }

            // 11. Unprotect
            val hasProtected = fileAdapter.hasAnySelectedProtected(this, share.id)
            if (hasProtected && pm.isIconEnabled(this, pm.KEY_UNPROTECT)) {
                list.add(FileToolsBottomSheet.ActionItem("unprotect", getString(R.string.unprotect), R.drawable.ic_shield_unprotected, "toolbar_unprotect") {
                    lifecycleScope.launch(Dispatchers.IO) {
                        for (file in selected) {
                            za.kilowatch.ultimatefilemanager.settings.ProtectedFilesManager.setProtected(this@NetworkBrowserActivity, file.path, share.id, protected = false)
                        }
                        withContext(Dispatchers.Main) {
                            fileAdapter.deselectAll()
                            loadDirectory()
                            showPremiumSnackbar(getString(R.string.toast_unprotected_success, selected.size))
                        }
                    }
                })
            }

            // Pin
            val hasUnpinned = fileAdapter.hasAnySelectedUnpinned(this, share.id)
            if (hasUnpinned && pm.isIconEnabled(this, pm.KEY_PIN)) {
                list.add(FileToolsBottomSheet.ActionItem("pin", getString(R.string.pin), R.drawable.ic_paperclip, "toolbar_pin") {
                    lifecycleScope.launch(Dispatchers.IO) {
                        for (file in selected) {
                            za.kilowatch.ultimatefilemanager.settings.PinnedFilesManager.setPinned(this@NetworkBrowserActivity, file.path, share.id, pinned = true)
                        }
                        withContext(Dispatchers.Main) {
                            fileAdapter.deselectAll()
                            loadDirectory()
                            showPremiumSnackbar(getString(R.string.toast_pinned_success, selected.size))
                        }
                    }
                })
            }

            // Unpin
            val hasPinned = fileAdapter.hasAnySelectedPinned(this, share.id)
            if (hasPinned && pm.isIconEnabled(this, pm.KEY_UNPIN)) {
                list.add(FileToolsBottomSheet.ActionItem("unpin", getString(R.string.unpin), R.drawable.ic_paperclip_off, "toolbar_unpin") {
                    lifecycleScope.launch(Dispatchers.IO) {
                        for (file in selected) {
                            za.kilowatch.ultimatefilemanager.settings.PinnedFilesManager.setPinned(this@NetworkBrowserActivity, file.path, share.id, pinned = false)
                        }
                        withContext(Dispatchers.Main) {
                            fileAdapter.deselectAll()
                            loadDirectory()
                            showPremiumSnackbar(getString(R.string.toast_unpinned_success, selected.size))
                        }
                    }
                })
            }

            // 12. Properties
            if (count > 0) {
                list.add(FileToolsBottomSheet.ActionItem("properties", getString(R.string.action_properties), R.drawable.ic_about, "toolbar_properties") {
                    val sheet = FilePropertiesBottomSheet.newInstanceForNetworkFiles(selected, currentPath)
                    sheet.show(supportFragmentManager, FilePropertiesBottomSheet.TAG)
                })
            }

            // 13. Tag
            val isMultiFileOnly = selected.size > 1 && selected.all { !it.isDirectory }
            val prefs = getSharedPreferences("ufm_prefs", MODE_PRIVATE)
            val isMultiTaggingEnabled = prefs.getBoolean("pref_multi_file_tagging", false)
            if (isMultiTaggingEnabled && isMultiFileOnly) {
                list.add(FileToolsBottomSheet.ActionItem("tag", getString(R.string.action_tag), R.drawable.ic_edit, "toolbar_tag") {
                    val filePaths = selected.map { it.path }
                    FileTagsManager.showMultiFileTagDialog(this@NetworkBrowserActivity, filePaths) {
                        fileAdapter.exitSelectionMode()
                        loadDirectory()
                    }
                })
            }

            // Retrigger Thumbnails
            val hasVideoOrFolder = selected.isNotEmpty() && selected.any {
                it.isDirectory || it.name.substringAfterLast('.').lowercase() in za.kilowatch.ultimatefilemanager.viewer.FileViewerRouter.VIDEO_EXTENSIONS
            }
            if (hasVideoOrFolder && pm.isIconEnabled(this, pm.KEY_RETRIGGER_THUMBNAILS)) {
                list.add(FileToolsBottomSheet.ActionItem("retrigger_thumbnails", getString(R.string.action_retrigger_thumbnails), R.drawable.ic_photo_video, "toolbar_retrigger_thumbnails") {
                    lifecycleScope.launch(Dispatchers.IO) {
                        cacheManager.clearCacheForSelection(share.id, selected)
                        for (file in selected) {
                            if (file.isDirectory) {
                                NetworkFileAdapter.clearCacheForFolder(file.path)
                            } else {
                                NetworkFileAdapter.clearCacheForPath(file.path)
                            }
                        }
                        withContext(Dispatchers.Main) {
                            fileAdapter.exitSelectionMode()
                            loadDirectory()
                            showPremiumSnackbar(getString(R.string.retrigger_thumbnails_success))
                        }
                    }
                })
            }

            // Per-Folder Delete Rules (strictly folders only, obeys Toolbar Icons show/hide)
            if (count > 0 && !share.readOnly && selected.all { it.isDirectory } && pm.isIconEnabled(this, pm.KEY_DELETE_RULES)) {
                list.add(FileToolsBottomSheet.ActionItem(pm.ACTION_DELETE_RULES, getString(R.string.action_delete_rules), R.drawable.ic_delete_rules, "toolbar_delete_rules") {
                    openDeleteRulesForNetworkFolders(selected)
                })
            }

            // Custom Per-Folder Icons (strictly Tools menu, strictly folders only; allowed on read-only shares)
            if (count > 0 && selected.all { it.isDirectory } && pm.isIconEnabled(this, pm.KEY_CHANGE_FOLDER_ICON)) {
                list.add(FileToolsBottomSheet.ActionItem(pm.ACTION_CHANGE_FOLDER_ICON, getString(R.string.action_change_folder_icon), R.drawable.ic_folder_custom, "toolbar_change_folder_icon") {
                    val keys = selected.map { za.kilowatch.ultimatefilemanager.settings.FolderIconUtils.networkFolderKey(share.id, it.path) }
                    val label = if (selected.size == 1) selected.first().name.ifBlank { selected.first().path } else ""
                    openChangeFolderIconDialogForKeys(keys, label, null)
                })
            }

            // Checksum Tools
            if (count > 0 && selected.any { !it.isDirectory } && pm.isIconEnabled(this, pm.KEY_CHECKSUM)) {
                list.add(FileToolsBottomSheet.ActionItem("checksum", getString(R.string.action_checksum), R.drawable.ic_checksum, "toolbar_checksum") {
                    val files = selected.filter { !it.isDirectory }
                    if (files.isNotEmpty()) {
                        fileAdapter.exitSelectionMode()
                        val sources = files.map { za.kilowatch.ultimatefilemanager.checksum.NetworkFileSource(share, it) }
                        za.kilowatch.ultimatefilemanager.checksum.ChecksumDialogFragment.newInstance(sources)
                            .show(supportFragmentManager, za.kilowatch.ultimatefilemanager.checksum.ChecksumDialogFragment.TAG)
                    }
                })
            }

            // Compare Files
            if (count == 2 && selected.all { !it.isDirectory } && pm.isIconEnabled(this, pm.KEY_CHECKSUM)) {
                list.add(FileToolsBottomSheet.ActionItem("compare_files", getString(R.string.action_compare_files), R.drawable.ic_checksum, "toolbar_checksum") {
                    val files = selected.filter { !it.isDirectory }
                    fileAdapter.exitSelectionMode()
                    val sources = files.map { za.kilowatch.ultimatefilemanager.checksum.NetworkFileSource(share, it) }
                    za.kilowatch.ultimatefilemanager.checksum.FileCompareDialogFragment.newInstance(sources[0], sources[1])
                        .show(supportFragmentManager, za.kilowatch.ultimatefilemanager.checksum.FileCompareDialogFragment.TAG)
                })
            }

            // Clipboard management actions (synchronized with Fragment Tools FAB)
            val inClipboard = selected.filter {
                za.kilowatch.ultimatefilemanager.storage.FileClipboard.getRemoteOperation(share.id, it.path) != null
            }
            if (inClipboard.isNotEmpty()) {
                list.add(FileToolsBottomSheet.ActionItem("remove_from_clipboard", getString(R.string.action_remove_from_clipboard), R.drawable.ic_delete, "toolbar_delete") {
                    val snapshot = za.kilowatch.ultimatefilemanager.storage.FileClipboard.snapshot()
                    za.kilowatch.ultimatefilemanager.storage.FileClipboard.removeByRemoteFiles(share.id, inClipboard.map { it.path })
                    fileAdapter.exitSelectionMode()
                    updatePasteFab()
                    za.kilowatch.ultimatefilemanager.ui.ClipboardSheetHelper.showUndoSnackbar(
                        findViewById(android.R.id.content), snapshot, R.string.clipboard_removed_undo
                    ) { updatePasteFab() }
                })
            }
            if (za.kilowatch.ultimatefilemanager.storage.FileClipboard.hasItems()) {
                list.add(FileToolsBottomSheet.ActionItem("clear_clipboard", getString(R.string.action_clear_clipboard), R.drawable.ic_delete, "toolbar_delete") {
                    val snapshot = za.kilowatch.ultimatefilemanager.storage.FileClipboard.snapshot()
                    za.kilowatch.ultimatefilemanager.storage.FileClipboard.clear()
                    fileAdapter.exitSelectionMode()
                    updatePasteFab()
                    za.kilowatch.ultimatefilemanager.ui.ClipboardSheetHelper.showUndoSnackbar(
                        findViewById(android.R.id.content), snapshot, R.string.clipboard_cleared_undo
                    ) { updatePasteFab() }
                })
            }

        return list
    }

    private fun toggleTvMoreDrawer(): Boolean {
        if (!isTv || !fileAdapter.isSelectionMode) return false
        val count = fileAdapter.getSelectedFiles().size
        if (count <= 0) return false
        val currentDrawer = tvActionDrawer
        if (currentDrawer != null && currentDrawer.isShowing) {
            currentDrawer.dismiss()
            return true
        }
        val partition = latestTvPartition ?: za.kilowatch.ultimatefilemanager.ui.TvSelectionActionPartitioner.partition(
            items = buildSelectionToolActions(forTv = true),
            selectedCount = count,
            isTwinWindow = false
        )
        if (!partition.hasDrawerActions) return false
        val subtitle = getString(R.string.selection_count, count)
        val drawer = za.kilowatch.ultimatefilemanager.ui.TvSelectionActionDrawer(
            context = this,
            subtitle = subtitle,
            sections = partition.drawerSections,
            onDismissReturnFocus = {
                btnMoreActions?.post { btnMoreActions?.requestFocus() }
            }
        )
        tvActionDrawer = drawer
        drawer.show()
        return true
    }

    private fun updateSelectionBar(count: Int) {
        val showSelection = fileAdapter.isSelectionMode
        val isTv = DeviceUtils.isTvDevice(this)

        if (!isTv) {
            val layoutHeaderNormal = findViewById<View>(R.id.layoutHeaderNormal)
            val layoutHeaderSelection = findViewById<View>(R.id.layoutHeaderSelection)
            val pm = za.kilowatch.ultimatefilemanager.settings.ToolbarIconsPreferenceManager
            val isQuickBarOn = pm.isQuickBarEnabled(this)

            if (showSelection) {
                val showActions = count > 0
                layoutHeaderNormal?.visibility = View.GONE
                layoutHeaderSelection?.visibility = View.VISIBLE
                layoutSelectionBar.visibility = View.GONE
                txtSelectionCount.text = if (count == 0) getString(R.string.selection_prompt_select_item) else getString(R.string.selection_count, count)

                val isAll = fileAdapter.isAllSelected()
                if (btnSelectAll is ImageView) {
                    (btnSelectAll as ImageView).setImageResource(if (isAll) R.drawable.ic_deselect_all else R.drawable.ic_select_all)
                    (btnSelectAll as ImageView).setAccessibleTooltip(getString(if (isAll) R.string.action_deselect_all else R.string.action_select_all))
                } else if (btnSelectAll is MaterialButton) {
                    (btnSelectAll as MaterialButton).text = if (isAll) getString(R.string.action_deselect_all) else getString(R.string.action_select_all)
                }

                if (isQuickBarOn && showActions) {
                    val netFiles = fileAdapter.getSelectedFiles()
                    val state = za.kilowatch.ultimatefilemanager.ui.FloatingQuickActionBar.SelectionState(
                        selectedCount = count,
                        isAllSelected = isAll,
                        hasProtected = fileAdapter.hasAnySelectedProtected(this, share.id),
                        hasUnprotected = fileAdapter.hasAnySelectedUnprotected(this, share.id),
                        hasPinned = fileAdapter.hasAnySelectedPinned(this, share.id),
                        hasUnpinned = fileAdapter.hasAnySelectedUnpinned(this, share.id),
                        hasArchiveSelected = netFiles.isNotEmpty() && netFiles.any {
                            ArchiveManager.isSupportedArchiveExtension(it.name.substringAfterLast('.'))
                        },
                        allImagesSelected = netFiles.isNotEmpty() && netFiles.all {
                            !it.isDirectory && it.name.substringAfterLast('.').lowercase() in za.kilowatch.ultimatefilemanager.viewer.FileViewerRouter.IMAGE_EXTENSIONS
                        },
                        allAudioSelected = netFiles.isNotEmpty() && netFiles.all {
                            !it.isDirectory && za.kilowatch.ultimatefilemanager.viewer.FileViewerRouter.isAudio(it.name.substringAfterLast('.'))
                        },
                        allVideosSelected = netFiles.isNotEmpty() && netFiles.all {
                            !it.isDirectory && za.kilowatch.ultimatefilemanager.viewer.FileViewerRouter.isVideo(it.name.substringAfterLast('.'))
                        },
                        hasDirectories = netFiles.any { it.isDirectory },
                        allDirectoriesSelected = !share.readOnly && netFiles.isNotEmpty() && netFiles.all { it.isDirectory }
                    )
                    floatingQuickBar?.bindSelection(state)
                    floatingQuickBar?.showAnimated { updateFabPositions() }
                    fabTools?.visibility = View.GONE
                } else {
                    floatingQuickBar?.hideAnimated { updateFabPositions() }
                    fabTools?.visibility = if (showActions) View.VISIBLE else View.GONE
                }

                fabProperties?.visibility = View.GONE
                updatePasteFab()
            } else {
                layoutHeaderNormal?.visibility = View.VISIBLE
                layoutHeaderSelection?.visibility = View.GONE
                layoutSelectionBar.visibility = View.GONE
                fabProperties?.visibility = View.GONE
                fabTools?.visibility = View.GONE
                floatingQuickBar?.hideAnimated { updateFabPositions() }
                updatePasteFab()
            }
            return
        }

        if (showSelection) {
            val showActions = count > 0
            tvHeaderFocusHintHelper?.dismiss()
            tvHeaderLayout?.visibility = View.GONE
            layoutSelectionBar.visibility = View.VISIBLE
            txtSelectionCount.text = if (count == 0) getString(R.string.selection_prompt_select_item) else getString(R.string.selection_count, count)

            val pm = za.kilowatch.ultimatefilemanager.settings.ToolbarIconsPreferenceManager
            fabTools?.visibility = View.GONE

            if (showActions) {
                za.kilowatch.ultimatefilemanager.ui.SelectionAnimationHelper.stopAnimation(layoutSelectionBar)
                val partition = za.kilowatch.ultimatefilemanager.ui.TvSelectionActionPartitioner.partition(
                    items = buildSelectionToolActions(forTv = true),
                    selectedCount = count,
                    isTwinWindow = false
                )
                latestTvPartition = partition
                layoutPrimaryActions?.visibility = View.VISIBLE
                btnCopy.visibility = if (partition.primaryBarActions.containsKey(za.kilowatch.ultimatefilemanager.ui.TvSelectionActionPartitioner.ID_COPY)) View.VISIBLE else View.GONE
                btnMove.visibility = if (partition.primaryBarActions.containsKey(za.kilowatch.ultimatefilemanager.ui.TvSelectionActionPartitioner.ID_MOVE)) View.VISIBLE else View.GONE
                btnRename.visibility = if (partition.primaryBarActions.containsKey(za.kilowatch.ultimatefilemanager.ui.TvSelectionActionPartitioner.ID_RENAME)) View.VISIBLE else View.GONE
                btnDelete.visibility = if (partition.primaryBarActions.containsKey(za.kilowatch.ultimatefilemanager.ui.TvSelectionActionPartitioner.ID_DELETE)) View.VISIBLE else View.GONE
                btnMoreActions?.visibility = if (partition.hasDrawerActions) View.VISIBLE else View.GONE
            } else {
                latestTvPartition = null
                tvActionDrawer?.dismissSilently()
                layoutPrimaryActions?.visibility = View.GONE
                za.kilowatch.ultimatefilemanager.ui.SelectionAnimationHelper.startAnimation(layoutSelectionBar)
            }

            btnSelectAll.visibility = if (pm.isIconEnabled(this, pm.KEY_SELECT_ALL)) View.VISIBLE else View.GONE
            val isAll = fileAdapter.isAllSelected()
            if (btnSelectAll is MaterialButton) {
                val mb = btnSelectAll as MaterialButton
                mb.text = if (isAll) getString(R.string.action_deselect_all) else getString(R.string.action_select_all)
                mb.setIconResource(if (isAll) R.drawable.ic_deselect_all else R.drawable.ic_select_all)
            }

            fabProperties?.visibility = View.GONE
            updatePasteFab()
        } else {
            val wasFocusedInSelectionBar = currentFocus != null && layoutSelectionBar.hasFocus()
            tvActionDrawer?.dismissSilently()
            latestTvPartition = null
            layoutSelectionBar.visibility = View.GONE
            tvHeaderLayout?.visibility = View.VISIBLE
            za.kilowatch.ultimatefilemanager.ui.SelectionAnimationHelper.stopAnimation(layoutSelectionBar)
            fabProperties?.visibility = View.GONE
            fabTools?.visibility = View.GONE
            updatePasteFab()
            if (wasFocusedInSelectionBar) {
                recyclerFiles.post { recyclerFiles.requestFocus() }
            }
        }
    }

    private fun updatePasteFab() {
        // In sync/compress/quick-transfer folder picker mode + location picker mode the FAB is "Use This Folder" / "Copy Here" / "Move Here" — never hide it here
        if (isQuickTransferPickerMode || isSyncFolderPickerMode || isAdvancedSyncFolderPickerMode || isCompressDestPickerMode || isLocationPickerMode || isShareDestPickerMode || isScannerFolderPicker || isToolDestPicker || (isPickerMode && isPickerMultiSelect) || isViewerDestPicker || isAutoBackupFolderPicker || isImageCompressDestPickerMode || isSafCopyDestPickerMode || isSmartSortPickerMode || isSmartSortCategoryPickerMode) {
            showUseFolderFab()
            return
        }

        if (isPickerMode) {
            fabPaste.visibility = View.GONE
            return
        }

        // At root of an SMB server in server mode, there is no share open to paste into!
        if (share.type == ShareType.SMB && share.isServerMode && currentPath.isEmpty()) {
            fabPaste.visibility = View.GONE
            if (isTv) updateTvClipboardPanel()
            updateFabPositions()
            return
        }

        val total = za.kilowatch.ultimatefilemanager.storage.FileClipboard.totalItemCount()
        val access = DestinationWritabilityChecker.peekNetwork(share, currentPath).let {
            if (it == DestinationWritabilityChecker.WriteAccess.UNKNOWN) currentWriteAccess else it
        }

        if (total > 0) {
            if (access.isKnownReadOnly) {
                fabPaste.text = getString(R.string.paste_readonly_label, total)
                fabPaste.setIconResource(R.drawable.ic_lock)
                fabPaste.alpha = 0.65f
            } else if (za.kilowatch.ultimatefilemanager.storage.FileClipboard.slots.any { it.isExtract }) {
                fabPaste.text = "${getString(R.string.extract_here)} ($total)"
                fabPaste.setIconResource(R.drawable.ic_extract)
                fabPaste.alpha = 1.0f
            } else {
                fabPaste.text = "${getString(R.string.action_paste)} ($total)"
                fabPaste.setIconResource(R.drawable.ic_paste)
                fabPaste.alpha = 1.0f
            }
            fabPaste.visibility = if (isTv) View.GONE else View.VISIBLE
        } else {
            fabPaste.visibility = View.GONE
        }
        if (isTv) updateTvClipboardPanel()
        updateFabPositions()
    }

    /**
     * Updates the TV inline clipboard panel. Shown automatically whenever the clipboard
     * has items — no tap needed. Called instead of BottomSheetDialog on TV to avoid clipping.
     */
    private fun updateTvClipboardPanel() {
        val panel = tvClipboardPanel ?: return
        if (isPickerMode || (::share.isInitialized && share.type == ShareType.SMB && share.isServerMode && currentPath.isEmpty())) {
            panel.visibility = View.GONE
            return
        }
        val total = za.kilowatch.ultimatefilemanager.storage.FileClipboard.totalItemCount()

        if (total == 0) {
            panel.visibility = View.GONE
            return
        }

        // Update title and always show when items are present
        tvClipboardTitle?.text = if (total == 1) getString(R.string.clipboard_1_file) else getString(R.string.clipboard_total_files, total)
        panel.visibility = View.VISIBLE
    }

    private fun loadDirectory(targetPath: String = currentPath, forceReload: Boolean = true) {
        if (isTransferring) return   // Don't refresh while a copy/move is in progress
        val navToken = navGuard.beginNavigation(targetPath, forceReload = forceReload) ?: return
        Log.d("NetBrowser", "loadDirectory: share=${share.name} type=${share.type} targetPath='$targetPath'")

        if (::share.isInitialized && !LocalNetworkPermissionManager.isLoopbackAddress(share.host)) {
            if (!LocalNetworkPermissionManager.hasPermission(this)) {
                navGuard.rollbackFailure(navToken)
                showLocalNetworkBanner(true)
                progressBar.visibility = View.GONE
                layoutEmpty.visibility = View.VISIBLE
                return
            } else {
                showLocalNetworkBanner(false)
            }
        }

        progressBar.visibility = View.VISIBLE
        layoutEmpty.visibility = View.GONE
        findViewById<View>(R.id.layoutEmptyActions)?.visibility = View.GONE
        // NOTE: Do NOT mutate currentPath, subtitle, or breadcrumbs until listFiles() succeeds
        // (FR-19 / Issue 5). Header and breadcrumbs stay synced with committed content.

        loadJob?.cancel()
        loadJob = lifecycleScope.launch(Dispatchers.IO) {
            try {
                // Load sort/filter state for targetPath (not stale currentPath) inside loadJob
                // so it is cancelled on rapid navigation and committed atomically before applyData().
                val loadedSortState = za.kilowatch.ultimatefilemanager.storage.SortFilterPreferenceManager.loadForPath(
                    this@NetworkBrowserActivity, targetPath, share.id
                ) ?: za.kilowatch.ultimatefilemanager.storage.SortFilterPreferenceManager.loadGlobal(this@NetworkBrowserActivity)
                val loadedHasOverride = za.kilowatch.ultimatefilemanager.storage.SortFilterPreferenceManager.hasFolderOverride(
                    this@NetworkBrowserActivity, targetPath, share.id
                )
                val loadedViewMode = loadedSortState.viewMode ?: ViewModeManager.load(this@NetworkBrowserActivity)

                // Server-mode SMB: intercept at root to discover shares
                if (share.type == ShareType.SMB && share.isServerMode) {
                    kotlinx.coroutines.withTimeout(35_000L) {
                        val cleanPath = targetPath.trimStart('/')
                        if (cleanPath.isEmpty()) {
                            val effectiveShare = if (share.remotePath != originalRemotePath) {
                                share.copy(remotePath = originalRemotePath)
                            } else share
                            val discovered = discoverServerShares(effectiveShare)
                            withContext(Dispatchers.Main) {
                                if (!navGuard.commitSuccess(navToken, targetPath)) return@withContext
                                if (effectiveShare != share) {
                                    share = effectiveShare
                                    fileAdapter.share = share
                                }
                                currentPath = targetPath
                                applyLoadedSortState(loadedSortState, loadedHasOverride, loadedViewMode)
                                updateSubtitle()
                                updateBreadcrumbs()
                                if (discovered.isEmpty()) {
                                    progressBar.visibility = View.GONE
                                    layoutEmpty.visibility = View.VISIBLE
                                    val tvEmptyState = findViewById<TextView>(R.id.txtEmptyState)
                                    tvEmptyState.text = getString(R.string.smb_server_no_shares)
                                    tvEmptyState.visibility = View.VISIBLE
                                    recyclerFiles.visibility = View.GONE
                                    updatePasteFab()
                                } else {
                                    currentFiles = discovered
                                    applyData()
                                    updatePasteFab()
                                }
                            }
                        } else {
                            // Inside a discovered share: first segment is ALWAYS the SMB share name
                            val shareName = cleanPath.substringBefore('/')
                            val innerPath = if (cleanPath.contains('/')) cleanPath.substringAfter('/') else ""
                            val targetRemotePath = "/$shareName"
                            val effectiveShare = if (share.remotePath != targetRemotePath) {
                                share.copy(remotePath = targetRemotePath)
                            } else share
                            var files = SmbShareClient.listFiles(effectiveShare, innerPath)
                            files = files.filter { it.name != ".." }
                            val checkedAccess = DestinationWritabilityChecker.checkNetwork(effectiveShare, targetPath, forceRefresh = forceReload)
                            withContext(Dispatchers.Main) {
                                if (!navGuard.commitSuccess(navToken, targetPath)) return@withContext
                                if (effectiveShare != share) {
                                    share = effectiveShare
                                    fileAdapter.share = share
                                }
                                currentPath = targetPath
                                currentWriteAccess = checkedAccess
                                currentFiles = files
                                applyLoadedSortState(loadedSortState, loadedHasOverride, loadedViewMode)
                                updateSubtitle()
                                updateBreadcrumbs()
                                applyData()
                                updatePasteFab()
                            }
                        }
                    }
                    return@launch
                }

                var files = kotlinx.coroutines.withTimeout(35_000L) {
                    when (share.type) {
                        ShareType.SMB -> SmbShareClient.listFiles(share, targetPath)
                        ShareType.FTP -> FtpShareClient.listFiles(share, targetPath)
                        ShareType.TV  -> TvShareClient.listFiles(share, targetPath)
                        ShareType.SFTP, ShareType.SCP -> SshShareClient.listFiles(share, targetPath)
                        ShareType.ONEDRIVE -> OnedriveShareClient.listFiles(share, targetPath)
                        ShareType.GOOGLE_DRIVE -> GoogleDriveShareClient.listFiles(share, targetPath)
                        ShareType.DROPBOX -> DropboxShareClient.listFiles(share, targetPath)
                        ShareType.AWS_S3, ShareType.IDRIVE_E2 -> S3ShareClient.listFiles(share, targetPath)
                        ShareType.WEBDAV                      -> WebDavShareClient.listFiles(share, targetPath)
                        ShareType.NFS                         -> NfsShareClient.listFiles(share, targetPath)
                        ShareType.DLNA                        -> DlnaShareClient.listFiles(share, targetPath)
                    }
                }

                // Remove '..' for safety on UI
                files = files.filter { it.name != ".." }

                // Apply picker filter
                if (isPickerMode && pickerExtensions.isNotEmpty()) {
                    files = files.filter { it.isDirectory || it.name.substringAfterLast('.', "").lowercase() in pickerExtensions }
                }

                val checkedAccess = DestinationWritabilityChecker.checkNetwork(share, targetPath, forceRefresh = forceReload)

                withContext(Dispatchers.Main) {
                    if (!navGuard.commitSuccess(navToken, targetPath)) return@withContext
                    currentPath = targetPath
                    currentWriteAccess = checkedAccess
                    currentFiles = files
                    applyLoadedSortState(loadedSortState, loadedHasOverride, loadedViewMode)
                    updateSubtitle()
                    updateBreadcrumbs()
                    applyData()
                    updatePasteFab()
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException && e !is kotlinx.coroutines.TimeoutCancellationException) {
                    navGuard.rollbackFailure(navToken)
                    throw e
                }
                withContext(Dispatchers.Main) {
                    navGuard.rollbackFailure(navToken)
                    progressBar.visibility = View.GONE
                    if (e is FtpCertUntrustedException && !isFinishing && !isDestroyed) {
                        FtpCertDialogHelper.show(
                            context = this@NetworkBrowserActivity,
                            certInfo = e.certInfo,
                            onTrust = { fp ->
                                if (isFinishing || isDestroyed) return@show
                                val updated = share.copy(hostKeyFingerprint = fp)
                                share = updated
                                NetworkShareRepository.getInstance(this@NetworkBrowserActivity).save(updated)
                                loadDirectory(targetPath)
                            },
                            onCancel = {
                                if (isFinishing || isDestroyed) return@show
                                layoutEmpty.visibility = View.VISIBLE
                                findViewById<TextView>(R.id.txtEmptyState)?.text = getString(R.string.ftp_error_cert_rejected)
                                findViewById<View>(R.id.layoutEmptyActions)?.visibility = View.VISIBLE
                            }
                        )
                        return@withContext
                    }
                    if (e is FtpTlsRequiredException) {
                        val msg = getString(R.string.ftp_error_tls_required)
                        if (currentFiles.isNotEmpty() && targetPath != currentPath) {
                            showPremiumSnackbar(msg)
                        } else {
                            layoutEmpty.visibility = View.VISIBLE
                            findViewById<TextView>(R.id.txtEmptyState)?.text = msg
                            findViewById<View>(R.id.layoutEmptyActions)?.visibility = View.VISIBLE
                        }
                        return@withContext
                    }
                    // If we already have committed files displayed from a parent directory, keep them visible
                    // and report the error via snackbar instead of desyncing the header and list (FR-19).
                    if (currentFiles.isNotEmpty() && targetPath != currentPath) {
                        val errMsg = if (e is kotlinx.coroutines.TimeoutCancellationException) {
                            getString(R.string.network_server_connection_failed)
                        } else {
                            getString(R.string.error_loading_emessage, e.message ?: "Unknown error")
                        }
                        showPremiumSnackbar(errMsg)
                        return@withContext
                    }
                    layoutEmpty.visibility = View.VISIBLE
                    
                    val errMessage = if (e is kotlinx.coroutines.TimeoutCancellationException) "Connection timed out" else (e.message ?: "")
                    val isConnectionError = errMessage.contains("timeout", ignoreCase = true) ||
                                            errMessage.contains("failed to connect", ignoreCase = true) ||
                                            errMessage.contains("unreachable", ignoreCase = true) ||
                                            errMessage.contains("reset", ignoreCase = true) ||
                                            errMessage.contains("refused", ignoreCase = true)

                    val isGDriveScopeError = errMessage.startsWith("GDrive") &&
                            errMessage.contains("403") &&
                            errMessage.contains("insufficient", ignoreCase = true)

                    val isGDriveAuthError = errMessage.startsWith("GDrive") &&
                            errMessage.contains("401") &&
                            (errMessage.contains("invalid authentication", ignoreCase = true) ||
                             errMessage.contains("Invalid Credentials") ||
                             errMessage.contains("UNAUTHENTICATED"))

                    val isRCloneBoxAuthError = share.host == RCloneShareClient.RCLONE_HOST_MARKER &&
                            errMessage.contains("401") &&
                            (errMessage.contains("unauthorized", ignoreCase = true) ||
                             errMessage.contains("invalid_token", ignoreCase = true) ||
                             errMessage.contains("expired_token", ignoreCase = true))

                    GoRoLog.d("NetworkBrowser", "Err msg: $errMessage")
                    GoRoLog.d("NetworkBrowser", "isConnectionError=$isConnectionError isGDriveScopeError=$isGDriveScopeError isGDriveAuthError=$isGDriveAuthError isRCloneBoxAuthError=$isRCloneBoxAuthError")

                    val tvEmptyState = findViewById<TextView>(R.id.txtEmptyState)
                    val cardGuide = findViewById<View>(R.id.cardScopeErrorGuide)
                    val tvGuide = findViewById<TextView>(R.id.txtScopeErrorGuide)
                    val imgEmptyIcon = findViewById<View>(R.id.imgEmptyIcon)
                    val layoutEmptyActions = findViewById<View>(R.id.layoutEmptyActions)

                    if (isConnectionError) {
                        imgEmptyIcon.visibility = View.VISIBLE
                        tvEmptyState.text = if (share.type == ShareType.TV) {
                            getString(R.string.network_connection_restored_first)
                        } else {
                            getString(R.string.network_server_connection_failed)
                        }
                        tvEmptyState.visibility = View.VISIBLE
                        cardGuide.visibility = View.GONE
                        layoutEmptyActions?.visibility = View.VISIBLE
                    } else if (isGDriveScopeError) {
                        imgEmptyIcon.visibility = View.GONE
                        tvEmptyState.visibility = View.GONE
                        layoutEmptyActions?.visibility = View.GONE
                        val guide = "${getString(R.string.gdrive_scope_error_title)}\n\n${getString(R.string.gdrive_scope_error_guide)}"
                        tvGuide.text = guide
                        cardGuide.visibility = View.VISIBLE
                    } else if (isGDriveAuthError) {
                        imgEmptyIcon.visibility = View.GONE
                        tvEmptyState.visibility = View.GONE
                        layoutEmptyActions?.visibility = View.GONE
                        val guide = "${getString(R.string.gdrive_401_error_title)}\n\n${getString(R.string.gdrive_401_error_guide)}"
                        tvGuide.text = guide
                        cardGuide.visibility = View.VISIBLE
                    } else if (isRCloneBoxAuthError) {
                        // Check connectivity first — if offline, show connection error
                        val cm = this@NetworkBrowserActivity.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                        val isOnline = cm?.activeNetwork?.let {
                            cm.getNetworkCapabilities(it)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                        } ?: false
                        if (!isOnline) {
                            imgEmptyIcon.visibility = View.VISIBLE
                            tvEmptyState.text = getString(R.string.network_connection_restored_first)
                            tvEmptyState.visibility = View.VISIBLE
                            cardGuide.visibility = View.GONE
                            layoutEmptyActions?.visibility = View.VISIBLE
                        } else {
                            imgEmptyIcon.visibility = View.GONE
                            tvEmptyState.visibility = View.GONE
                            layoutEmptyActions?.visibility = View.GONE
                            val guide = "${getString(R.string.rclone_box_401_error_title)}\n\n${getString(R.string.rclone_box_401_error_guide)}"
                            tvGuide.text = guide
                            cardGuide.visibility = View.VISIBLE
                        }
                    } else {
                        imgEmptyIcon.visibility = View.VISIBLE
                        tvEmptyState.text = "Error loading directory:\n$errMessage"
                        tvEmptyState.visibility = View.VISIBLE
                        cardGuide.visibility = View.GONE
                        layoutEmptyActions?.visibility = View.VISIBLE
                    }
                    if (isTv && layoutEmptyActions?.visibility == View.VISIBLE) {
                        val retryBtn = findViewById<View>(R.id.btnRetryConnection)
                        retryBtn?.post { retryBtn.requestFocus() }
                    }
                }
            }
        }
    }

    /**
     * Discovers all accessible shares on an SMB server.
     * Returns a list of [NetworkFile] entries (directories) representing each share.
     */
    /**
     * Discovers all accessible shares on an SMB server.
     * Throws if the server is unreachable or authentication fails.
     * Returns an empty list if the server is reachable but has no accessible shares.
     */
    private fun discoverServerShares(server: NetworkShare): List<NetworkFile> {
        val accessibleShares = SmbDiscovery.listAccessibleShares(
            server.host, server.username, server.password, server.domain
        )
        return accessibleShares.map { shareName ->
            NetworkFile(
                name = shareName,
                path = "/$shareName",
                isDirectory = true
            )
        }
    }

    private fun applyData() {
        // Snapshot the state the filter/sort needs so the heavy computation can run
        // off the main thread. On a large network listing (NAS/SMB/DLNA media shares)
        // the NaturalSort + per-comparison pinned-state sort is O(N log N) string work
        // over every entry; on a slow or huge share it blocked the main thread past
        // the 5 s ANR watchdog threshold (reported from an NVIDIA SHIELD, SDK 30,
        // app 1.8.6-GOOGLE).
        val snapshot = currentFiles
        val showHidden = effectiveShowHidden()
        val filterTypeNow = filterType
        val dateFilterNow = currentDateFilter
        val sizeFilterNow = currentSizeFilter
        val activeTagsNow = activeTagsFilter
        val sortModeNow = sortMode
        val sortOrderNow = sortOrder
        val shareNow = share
        val isTvRoot = shareNow.type == ShareType.TV && currentPath.isEmpty() && !isTv

        applyDataJob?.cancel()
        applyDataJob = lifecycleScope.launch {
            val displayFiles = withContext(Dispatchers.Default) {
                computeDisplayFiles(
                    snapshot = snapshot,
                    showHidden = showHidden,
                    filterTypeNow = filterTypeNow,
                    dateFilterNow = dateFilterNow,
                    sizeFilterNow = sizeFilterNow,
                    activeTagsNow = activeTagsNow,
                    sortModeNow = sortModeNow,
                    sortOrderNow = sortOrderNow,
                    shareNow = shareNow,
                    isTvRoot = isTvRoot
                )
            }
            presentDisplayFiles(displayFiles)
        }
    }

    /**
     * Pure CPU/filtering portion of [applyData]: hidden-file filter, extension/tag
     * filter, folders-first + NaturalSort ordering, and (mobile TV-root) action items.
     * Runs off the main thread and touches no views — it only reads the snapshotted
     * arguments and resources/prefs, so a large listing cannot freeze the UI.
     */
    private fun computeDisplayFiles(
        snapshot: List<NetworkFile>,
        showHidden: Boolean,
        filterTypeNow: za.kilowatch.ultimatefilemanager.storage.SortFilterSheet.FilterType,
        dateFilterNow: za.kilowatch.ultimatefilemanager.storage.SortFilterSheet.DateFilter = currentDateFilter,
        sizeFilterNow: za.kilowatch.ultimatefilemanager.storage.SortFilterSheet.SizeFilter = currentSizeFilter,
        activeTagsNow: Set<String>,
        sortModeNow: za.kilowatch.ultimatefilemanager.storage.SortFilterSheet.SortMode,
        sortOrderNow: za.kilowatch.ultimatefilemanager.storage.SortFilterSheet.SortOrder,
        shareNow: NetworkShare,
        isTvRoot: Boolean
    ): List<NetworkFile> {
        // Apply hidden files filter
        val withoutHidden = snapshot.filter { isNetworkFileVisible(it, showHidden) }

        // Apply category, date, and size filters
        val favPaths = if (filterTypeNow == za.kilowatch.ultimatefilemanager.storage.SortFilterSheet.FilterType.FAVORITES) {
            za.kilowatch.ultimatefilemanager.settings.FavoritesManager.getFavorites(this)
                .filter { it.isNetwork && it.shareId == shareNow.id }
                .mapTo(HashSet()) { it.path }
        } else null
        val filtered = withoutHidden.filter {
            val ext = if (it.name.contains(".")) it.name.substringAfterLast(".").lowercase() else ""
            val matchesCategory = when {
                filterTypeNow == za.kilowatch.ultimatefilemanager.storage.SortFilterSheet.FilterType.ALL -> true
                filterTypeNow == za.kilowatch.ultimatefilemanager.storage.SortFilterSheet.FilterType.FAVORITES -> {
                    val paths = favPaths ?: emptySet()
                    if (paths.isEmpty()) false
                    else it.path in paths || (shareNow.type == ShareType.SMB && shareNow.isServerMode &&
                        za.kilowatch.ultimatefilemanager.settings.FavoritesManager.normalizeSmbServerFavoritePath(
                            shareNow, currentPath, it.path
                        ) in paths)
                }
                it.isDirectory -> true
                else -> za.kilowatch.ultimatefilemanager.storage.SortFilterSheet.matchesExtension(ext, filterTypeNow)
            }

            val matchesDate = it.isDirectory || za.kilowatch.ultimatefilemanager.storage.SortFilterSheet.matchesDate(it.lastModified, dateFilterNow)
            val matchesSize = za.kilowatch.ultimatefilemanager.storage.SortFilterSheet.matchesSize(it.size, it.isDirectory, sizeFilterNow)

            matchesCategory && matchesDate && matchesSize
        }

        val tagFiltered = if (activeTagsNow.isNotEmpty()) {
            filtered.filter { it.isDirectory || za.kilowatch.ultimatefilemanager.storage.FileTagsManager.getTags(this, it.path).any { t -> t in activeTagsNow } }
        } else {
            filtered
        }

        val state = za.kilowatch.ultimatefilemanager.storage.SortFilterPreferenceManager.SortFilterState(
            sortMode = sortModeNow,
            sortOrder = sortOrderNow,
            filterType = filterTypeNow,
            showHidden = showHidden,
            groupByDate = false,
            activeTags = activeTagsNow,
            dateFilter = dateFilterNow,
            sizeFilter = sizeFilterNow
        )
        val fileComparator = za.kilowatch.ultimatefilemanager.storage.SortFilterPreferenceManager.getNetworkFileComparator(
            state = state,
            context = this,
            shareId = shareNow.id,
            directoriesFirst = true
        )
        val sortedFiles = tagFiltered.sortedWith(fileComparator)

        // Append action items at TV root (mobile only)
        return if (isTvRoot) {
            sortedFiles + listOf(
                NetworkFile(
                    name = getString(R.string.download_manager_title),
                    path = DOWNLOAD_MANAGER_PATH,
                    isDirectory = false,
                    iconRes = R.drawable.ic_download,
                    subtitle = getString(R.string.tv_download_manager_subtitle)
                ),
                NetworkFile(
                    name = getString(R.string.take_screenshot),
                    path = SCREENSHOT_PATH,
                    isDirectory = false,
                    iconRes = R.drawable.ic_screenshot,
                    subtitle = getString(R.string.take_screenshot_subtitle)
                ),
                NetworkFile(
                    name = getString(R.string.record_screen),
                    path = RECORD_SCREEN_PATH,
                    isDirectory = false,
                    iconRes = R.drawable.ic_record_screen,
                    subtitle = getString(R.string.record_screen_subtitle)
                ),
                NetworkFile(
                    name = getString(R.string.sideload_apk),
                    path = SIDELOAD_APK_PATH,
                    isDirectory = false,
                    iconRes = R.drawable.ic_apps,
                    subtitle = getString(R.string.sideload_apk_subtitle)
                ),
                NetworkFile(
                    name = getString(R.string.sideload_xapk),
                    path = SIDELOAD_XAPK_PATH,
                    isDirectory = false,
                    iconRes = R.drawable.ic_apps,
                    subtitle = getString(R.string.sideload_xapk_subtitle)
                ),
                NetworkFile(
                    name = getString(R.string.transfer_settings),
                    path = TRANSFER_SETTINGS_PATH,
                    isDirectory = false,
                    iconRes = R.drawable.ic_sync,
                    subtitle = getString(R.string.transfer_settings_action_subtitle)
                ),
                NetworkFile(
                    name = getUseRemoteLabel(),
                    path = USE_REMOTE_PATH,
                    isDirectory = false,
                    iconRes = getUseRemoteIcon(),
                    isToggle = true,
                    isToggled = RemoteTransportPrefs(this).isRemoteEnabled(
                        intent.getStringExtra(EXTRA_PAIRED_DEVICE_ID) ?: ""
                    ),
                    subtitle = getString(R.string.use_remote_disabled_subtitle)
                )
            )
        } else {
            sortedFiles
        }
    }

    private val folderScrollStates = mutableMapOf<String, FolderScrollState>()

    private fun saveCurrentFolderScroll(targetChildPath: String? = null) {
        if (!::recyclerFiles.isInitialized) return
        val state = FolderScrollState.capture(recyclerFiles, targetChildPath)
        if (state != null) {
            folderScrollStates[currentPath] = state
        }
    }

    /**
     * Applies the computed listing to the RecyclerView on the main thread: captures
     * the scroll position, swaps the adapter data, hides the progress bar, and runs
     * the folder-transition animation.
     */
    private fun presentDisplayFiles(displayFiles: List<NetworkFile>) {
        val oldPath = lastLoadedPath
        val isNavigatingFolder = oldPath != null && oldPath != currentPath
        lastLoadedPath = currentPath

        // 1. Capture scroll position for same-folder reloads
        val lm = if (!isNavigatingFolder && !isTv) recyclerFiles.layoutManager as? androidx.recyclerview.widget.LinearLayoutManager else null
        val sameFolderPosition = lm?.findFirstVisibleItemPosition() ?: androidx.recyclerview.widget.RecyclerView.NO_POSITION
        val sameFolderOffset = if (sameFolderPosition != androidx.recyclerview.widget.RecyclerView.NO_POSITION) {
            lm?.findViewByPosition(sameFolderPosition)?.top ?: 0
        } else 0

        // 2. Lookup saved scroll state if returning to a previously visited folder
        val restoredFolderState = if (isNavigatingFolder) folderScrollStates[currentPath] else null

        val restoreScroll = {
            if (!isNavigatingFolder && sameFolderPosition != androidx.recyclerview.widget.RecyclerView.NO_POSITION) {
                recyclerFiles.post {
                    (recyclerFiles.layoutManager as? androidx.recyclerview.widget.LinearLayoutManager)
                        ?.scrollToPositionWithOffset(sameFolderPosition, sameFolderOffset)
                }
            } else if (restoredFolderState != null) {
                if (isTv) {
                    val targetChild = restoredFolderState.targetChildPath
                    val targetPos = if (targetChild != null) fileAdapter.findPosition(targetChild) else -1
                    val focusPos = if (targetPos != -1) targetPos else restoredFolderState.position.coerceIn(0, (fileAdapter.itemCount - 1).coerceAtLeast(0))
                    if (fileAdapter.itemCount > 0) {
                        recyclerFiles.scrollToPosition(focusPos)
                        recyclerFiles.post {
                            val holder = recyclerFiles.findViewHolderForAdapterPosition(focusPos)
                            if (holder != null) {
                                holder.itemView.requestFocus()
                                recyclerFiles.isFocusable = false
                                recyclerFiles.isFocusableInTouchMode = false
                            } else {
                                recyclerFiles.isFocusable = true
                                recyclerFiles.isFocusableInTouchMode = true
                                recyclerFiles.requestFocus()
                            }
                        }
                    }
                } else {
                    recyclerFiles.post {
                        (recyclerFiles.layoutManager as? androidx.recyclerview.widget.LinearLayoutManager)
                            ?.scrollToPositionWithOffset(restoredFolderState.position, restoredFolderState.offset)
                    }
                }
            } else if (isNavigatingFolder && !isTv) {
                recyclerFiles.post {
                    (recyclerFiles.layoutManager as? androidx.recyclerview.widget.LinearLayoutManager)
                        ?.scrollToPositionWithOffset(0, 0)
                }
            }
        }

        val updateAdapter = {
            fileAdapter.submitList(displayFiles, showHidden = effectiveShowHidden())
            progressBar.visibility = View.GONE
            if (displayFiles.isEmpty()) layoutEmpty.visibility = View.VISIBLE else recyclerFiles.visibility = View.VISIBLE
            restoreScroll()
            val currentFolder = currentPath
            lifecycleScope.launch(Dispatchers.IO) {
                try {
                    za.kilowatch.ultimatefilemanager.settings.NetworkThumbnailCacheManager(applicationContext)
                        .warmCacheForFolder(share.id, currentFolder)
                } catch (_: Throwable) {}
            }
            updatePasteFab()
        }

        if (isNavigatingFolder && ::recyclerFiles.isInitialized && za.kilowatch.ultimatefilemanager.util.AnimationHelper.areFolderTransitionsEnabled(this)) {
            val isForward = currentPath.length > (oldPath?.length ?: 0)
            za.kilowatch.ultimatefilemanager.util.AnimationHelper.animateFolderTransition(recyclerFiles, isForward) {
                updateAdapter()
            }
        } else {
            updateAdapter()
        }
    }

    private fun handleUseRemoteToggle(deviceId: String, enable: Boolean) {
        if (enable) {
            val device = PairingManager.getInstance(this).getPairedDevice(deviceId)
            val tvName = device?.name ?: share.name.ifEmpty { share.host }

            fun attemptAdbRemoteConnect() {
                // Show connecting progress dialog
                val progressView = layoutInflater.inflate((if (za.kilowatch.ultimatefilemanager.util.DeviceUtils.isTvDevice(this)) R.layout.dialog_connecting_progress_tv else R.layout.dialog_connecting_progress), null)
                val tvTitle = progressView.findViewById<TextView>(R.id.tvConnectingTitle)
                val tvStatus = progressView.findViewById<TextView>(R.id.tvConnectingStatus)
                val btnCancelProgress = progressView.findViewById<View>(R.id.btnCancelConnecting)
                tvTitle?.text = getString(R.string.use_remote_disabled)
                tvStatus?.text = getString(R.string.connecting_to_device, tvName)

                val progressDialog = MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
                    .setView(progressView)
                    .setCancelable(false)
                    .create()
                progressDialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))

                var isCancelled = false
                btnCancelProgress?.setOnClickListener {
                    isCancelled = true
                    progressDialog.dismiss()
                    loadDirectory()
                }
                progressDialog.show()

                lifecycleScope.launch {
                    val adbManager = AdbManager.getInstance()
                    val success = withContext(Dispatchers.IO) {
                        adbManager.connect(share.host, 5555)
                    }
                    if (isCancelled) return@launch

                    withContext(Dispatchers.Main) {
                        progressDialog.dismiss()
                        if (success) {
                            RemoteTransportPrefs(this@NetworkBrowserActivity).setRemoteEnabled(deviceId, true)
                            adbManager.disconnectExplicit()
                            showPremiumSnackbar(getString(R.string.use_remote_enabled))
                            loadDirectory()
                        } else {
                            showAdbRemoteFailedDialog(deviceId, tvName) {
                                attemptAdbRemoteConnect()
                            }
                            loadDirectory()
                        }
                    }
                }
            }

            val authView = layoutInflater.inflate(R.layout.dialog_wifi_remote_auth, null)
            val tvSubtitle = authView.findViewById<TextView>(R.id.tvRemoteTargetTv)
            val btnConnect = authView.findViewById<View>(R.id.btnConnect)
            val btnCancel = authView.findViewById<View>(R.id.btnCancel)

            tvSubtitle?.text = "Connect directly to $tvName using ADB remote control."

            val authDialog = MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
                .setView(authView)
                .create()
            authDialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))

            btnConnect?.setOnClickListener {
                authDialog.dismiss()
                attemptAdbRemoteConnect()
            }
            btnCancel?.setOnClickListener {
                authDialog.dismiss()
                loadDirectory()
            }
            authDialog.setOnCancelListener {
                loadDirectory()
            }
            authDialog.show()
        } else {
            RemoteTransportPrefs(this).setRemoteEnabled(deviceId, false)
            loadDirectory()
        }
    }

    private fun showAdbRemoteFailedDialog(deviceId: String, tvName: String, onRetry: () -> Unit) {
        val failedView = layoutInflater.inflate(R.layout.dialog_wifi_remote_failed, null)
        val btnRetry = failedView.findViewById<View>(R.id.btnRetry)
        val btnDismiss = failedView.findViewById<View>(R.id.btnDismiss)

        val failedDialog = MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(failedView)
            .create()
        failedDialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))

        btnRetry?.setOnClickListener {
            failedDialog.dismiss()
            onRetry()
        }
        btnDismiss?.setOnClickListener {
            failedDialog.dismiss()
        }
        failedDialog.show()
    }

    private fun showSortFilterSheet() {
        val sheet = za.kilowatch.ultimatefilemanager.storage.SortFilterSheet()
        sheet.currentSortMode = sortMode
        sheet.currentSortOrder = sortOrder
        sheet.currentFilterType = filterType
        sheet.currentDateFilter = currentDateFilter
        sheet.currentSizeFilter = currentSizeFilter
        sheet.isSearchMode = isSearchActive
        sheet.currentGroupByDate = effectiveGroupByDate()
        sheet.activeTags = activeTagsFilter

        val shareLabel = if (share.name.isNotEmpty()) share.name else share.host
        val folderKey = za.kilowatch.ultimatefilemanager.storage.SortFilterPreferenceManager.folderKey(share.id, currentPath)
        sheet.currentFolderKey = folderKey
        sheet.currentFolderDisplayPath = za.kilowatch.ultimatefilemanager.storage.SortFilterPreferenceManager.formatNetworkDisplayPath(shareLabel, currentPath)
        val hasFolderOverride = za.kilowatch.ultimatefilemanager.storage.SortFilterPreferenceManager.hasFolderOverride(this, currentPath, share.id)
        sheet.currentScope = if (hasFolderOverride)
            za.kilowatch.ultimatefilemanager.storage.SortFilterSheet.Scope.FOLDER
            else za.kilowatch.ultimatefilemanager.storage.SortFilterSheet.Scope.GLOBAL

        val activeState = if (hasFolderOverride) {
            za.kilowatch.ultimatefilemanager.storage.SortFilterPreferenceManager.loadForPath(this, currentPath, share.id)
        } else {
            null
        }
        sheet.currentShowHidden = if (hasFolderOverride) {
            activeState?.showHidden ?: za.kilowatch.ultimatefilemanager.settings.HiddenFilesManager.isShowHiddenFilesEnabled
        } else {
            za.kilowatch.ultimatefilemanager.settings.HiddenFilesManager.isShowHiddenFilesEnabled
        }
        sheet.currentShowExtensions = if (hasFolderOverride && activeState?.showExtensions != null) {
            activeState.showExtensions
        } else {
            za.kilowatch.ultimatefilemanager.settings.ScrollingTextPreferenceManager.isShowFileExtensions(this)
        }
        sheet.currentViewMode = activeState?.viewMode
        sheet.currentIsRecursive = activeState?.isRecursive ?: false

        sheet.onApply = { mode, order, filter, dateFilter, sizeFilter, showHidden, groupByDate, tags, scope, selectedViewMode, isRecursive, showExtensions ->
            sortMode = mode
            sortOrder = order
            filterType = filter
            currentDateFilter = dateFilter
            currentSizeFilter = sizeFilter
            activeTagsFilter = tags
            if (scope == za.kilowatch.ultimatefilemanager.storage.SortFilterSheet.Scope.GLOBAL) {
                folderSpecificShowHidden = null
                folderSpecificShowExtensions = null
                folderSpecificGroupByDate = null
                za.kilowatch.ultimatefilemanager.settings.HiddenFilesManager.isShowHiddenFilesEnabled = showHidden
                za.kilowatch.ultimatefilemanager.settings.ScrollingTextPreferenceManager.setShowFileExtensions(this, showExtensions)
                if (groupByDate != za.kilowatch.ultimatefilemanager.settings.DateGroupPreferenceManager.isEnabled(this)) {
                    za.kilowatch.ultimatefilemanager.settings.DateGroupPreferenceManager.setEnabled(this, groupByDate)
                }
            } else {
                folderSpecificShowHidden = showHidden
                folderSpecificShowExtensions = showExtensions
                folderSpecificGroupByDate = groupByDate
            }
            fileAdapter.showExtensionsOverride = folderSpecificShowExtensions
            fileAdapter.isGroupedByDate = effectiveGroupByDate()
            syncDateGroupDecoration()
            fileAdapter.notifyDataSetChanged()

            if (!isSearchActive) {
                val state = za.kilowatch.ultimatefilemanager.storage.SortFilterPreferenceManager.SortFilterState(
                    mode, order, filter, showHidden, groupByDate, tags,
                    viewMode = if (scope == za.kilowatch.ultimatefilemanager.storage.SortFilterSheet.Scope.FOLDER) selectedViewMode else null,
                    isRecursive = if (scope == za.kilowatch.ultimatefilemanager.storage.SortFilterSheet.Scope.FOLDER) isRecursive else false,
                    dateFilter = dateFilter,
                    sizeFilter = sizeFilter,
                    showExtensions = if (scope == za.kilowatch.ultimatefilemanager.storage.SortFilterSheet.Scope.FOLDER) showExtensions else null
                )
                val targetPath = currentPath
                val targetShareId = share.id
                lifecycleScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                    if (scope == za.kilowatch.ultimatefilemanager.storage.SortFilterSheet.Scope.FOLDER) {
                        za.kilowatch.ultimatefilemanager.storage.SortFilterPreferenceManager.saveFolderSpecific(
                            this@NetworkBrowserActivity, folderKey,
                            za.kilowatch.ultimatefilemanager.storage.SortFilterPreferenceManager.formatNetworkDisplayPath(shareLabel, targetPath),
                            state, isNetwork = true
                        )
                        za.kilowatch.ultimatefilemanager.storage.SortFilterPreferenceManager.pruneLegacyNetworkKeys(
                            this@NetworkBrowserActivity, targetShareId, targetPath
                        )
                    } else {
                        za.kilowatch.ultimatefilemanager.storage.SortFilterPreferenceManager.saveGlobal(this@NetworkBrowserActivity, state)
                        ViewModeManager.save(this@NetworkBrowserActivity, selectedViewMode)
                        za.kilowatch.ultimatefilemanager.storage.SortFilterPreferenceManager.clearFolderSpecificForPath(
                            this@NetworkBrowserActivity, targetPath, targetShareId
                        )
                    }
                    val hasFolderOverrideNow = za.kilowatch.ultimatefilemanager.storage.SortFilterPreferenceManager.hasFolderOverride(this@NetworkBrowserActivity, targetPath, targetShareId)
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                        if (currentPath == targetPath) {
                            updateSortBadge(hasFolderOverrideNow)
                        }
                    }
                }
            }

            applyViewMode(selectedViewMode)
            if (isSearchActive && !edtSearch.text.isNullOrEmpty()) {
                performSearch(edtSearch.text.toString().trim())
            } else {
                applyData()
            }
        }
        sheet.show(supportFragmentManager, za.kilowatch.ultimatefilemanager.storage.SortFilterSheet.TAG)
    }

    /**
     * Tints the sort icon to signal an active folder-specific sort override.
     */
    private fun updateSortBadge(hasFolderOverride: Boolean) {
        val btn = btnSort ?: return
        val isTv = za.kilowatch.ultimatefilemanager.util.DeviceUtils.isTvDevice(this)
        if (hasFolderOverride) {
            btn.imageTintList = android.content.res.ColorStateList.valueOf(
                if (isTv) ColorblindPalette.focusFill(this) else getColor(R.color.ufm_primary))
        } else {
            btn.imageTintList = android.content.res.ColorStateList.valueOf(
                getColor(if (isTv) za.kilowatch.ultimatefilemanager.R.color.tv_text_primary else za.kilowatch.ultimatefilemanager.R.color.mobile_icon_tint))
        }
    }

    /**
     * Determines whether a network file should be visible in the file list.
     * When [showHidden] is false, filters out files/folders whose name starts with "." (Unix dotfile convention).
     */
    private fun isNetworkFileVisible(nf: NetworkFile, showHidden: Boolean): Boolean {
        return showHidden || !HiddenFilesManager.isJunkOrHidden(nf.name)
    }



    fun showArchiveOptions(files: List<NetworkFile>) {
        val dialog = ArchiveOptionsDialog()
        dialog.setOnConfirm { filename, format, password, useCurrentFolder ->
            if (useCurrentFolder) {
                performNetworkCompression(files, CompressDest.Network(share, currentPath), filename, format, password)
            } else {
                // Stash params then open the storage/destination picker
                pendingCompressSourceFiles = files
                pendingCompressFileName    = filename
                pendingCompressFormat      = format
                pendingCompressPassword    = password
                pickDestinationFolder()
            }
        }
        dialog.show(supportFragmentManager, "ArchiveOptions")
    }

    private fun pickDestinationFolder() {
        val intent = Intent(this, za.kilowatch.ultimatefilemanager.storage.StorageBrowserActivity::class.java).apply {
            putExtra(za.kilowatch.ultimatefilemanager.storage.StorageBrowserActivity.EXTRA_COMPRESS_DEST_PICKER, true)
        }
        localFolderPickerLauncher.launch(intent)
    }

    /** Sealed destination type for performNetworkCompression */
    private sealed class CompressDest {
        data class Local(val dir: File) : CompressDest()
        data class Network(val share: NetworkShare, val remotePath: String) : CompressDest()
    }

    private fun performNetworkCompression(sourceFiles: List<NetworkFile>, dest: CompressDest, customFileName: String, format: ArchiveManager.Format, password: String?) {
        val isTv = DeviceUtils.isTvDevice(this)
        val layoutRes = if (isTv) R.layout.dialog_transfer_progress_tv else R.layout.dialog_transfer_progress
        val dialogView = layoutInflater.inflate(layoutRes, null)
        val statusText = dialogView.findViewById<TextView>(R.id.txtProgressCurrentFile)
        val dialogProgress = dialogView.findViewById<com.google.android.material.progressindicator.LinearProgressIndicator>(R.id.progressFile)
        val txtTitle = dialogView.findViewById<TextView>(R.id.txtProgressTitle)
        txtTitle?.setText(R.string.compressing_network_files)
        statusText?.setText(R.string.preparing)

        val dialog = MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(dialogView)
            .setCancelable(false)
            .create()
        dialog.show()
        dialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))
        dialogView.findViewById<View>(R.id.btnCancel)?.setOnClickListener { dialog.dismiss() }
        dialogView.findViewById<View>(R.id.layoutThreadSection)?.visibility = View.GONE

        val job = lifecycleScope.launch(Dispatchers.IO) {
            val tempDir = File(cacheDir, "comp_${System.currentTimeMillis()}")
            tempDir.mkdirs()
            var tempArchive: File? = null  // set once archive is created; cleaned in finally

            // downloadNetworkEntry extracted to class level

            try {
                // 1. Recursively download all selected items to temp dir
                val localFiles = mutableListOf<File>()
                sourceFiles.forEachIndexed { index, netFile ->
                    withContext(Dispatchers.Main) {
                        statusText.text = if (netFile.isDirectory) getString(R.string.downloading_folder_netfilename) else "Downloading: ${netFile.name}"
                        dialogProgress.progress = ((index.toFloat() / sourceFiles.size) * 50).toInt()
                    }
                    localFiles.add(downloadNetworkEntry(netFile, tempDir) { msg ->
                        runOnUiThread { statusText.text = msg }
                    })
                }

                // 2. Compress into a temp archive alongside tempDir
                val extension = format.displayName
                val archiveName = "$customFileName$extension"
                val tempArchiveFile = File(cacheDir, "comp_arch_${System.currentTimeMillis()}$extension")
                tempArchive = tempArchiveFile

                withContext(Dispatchers.Main) { statusText.setText(R.string.compressing) }
                ArchiveManager.compress(
                    sourceFiles = localFiles,
                    destFile = tempArchiveFile,
                    password = password,
                    format = format,
                    onProgress = { progress ->
                        runOnUiThread { dialogProgress.progress = 50 + (progress / 2) }
                    }
                )

                // 3. Deliver to chosen destination
                when (dest) {
                    is CompressDest.Local -> {
                        val finalFile = uniqueFile(dest.dir, customFileName, extension)
                        withContext(Dispatchers.Main) { statusText.setText(R.string.saving) }
                        tempArchiveFile.copyTo(finalFile, overwrite = false)
                        tempArchiveFile.delete(); tempArchive = null
                        withContext(Dispatchers.Main) {
                            dialog.dismiss()
                            fileAdapter.exitSelectionMode()
                            showPremiumSnackbar(getString(R.string.compression_completed_finalfilename, finalFile.name))
                        }
                    }
                    is CompressDest.Network -> {
                        withContext(Dispatchers.Main) {
                            statusText.text = getString(R.string.uploading_to_destsharename)
                        }
                        val cleanDestPath = if (dest.share.isServerMode) {
                            stripSharePrefix(dest.remotePath.trimStart('/'))
                        } else {
                            dest.remotePath
                        }
                        val remotePath = if (cleanDestPath.isEmpty()) archiveName
                                         else "$cleanDestPath/$archiveName"
                        val inStream = tempArchiveFile.inputStream()
                        try {
                            when (dest.share.type) {
                                ShareType.SMB -> SmbShareClient.openOutputStream(dest.share, remotePath)
                                    .use { out -> inStream.copyTo(out) }
                                ShareType.FTP -> FtpShareClient.openOutputStream(dest.share, remotePath)
                                    .use { out -> inStream.copyTo(out) }
                                ShareType.TV  -> TvShareClient.uploadStream(dest.share, remotePath, inStream, tempArchiveFile.length())
                                ShareType.SFTP, ShareType.SCP -> SshShareClient.openOutputStream(dest.share, remotePath)
                                ShareType.ONEDRIVE -> OnedriveShareClient.openOutputStream(dest.share, remotePath)
                                    .use { out -> inStream.copyTo(out) }
                                ShareType.GOOGLE_DRIVE -> GoogleDriveShareClient.openOutputStream(dest.share, remotePath)
                                ShareType.DROPBOX -> DropboxShareClient.openOutputStream(dest.share, remotePath)
                        ShareType.AWS_S3, ShareType.IDRIVE_E2 -> S3ShareClient.openOutputStream(dest.share, remotePath)
                        ShareType.WEBDAV                      -> WebDavShareClient.openOutputStream(dest.share, remotePath)
                        ShareType.NFS                         -> NfsShareClient.openOutputStream(dest.share, remotePath)
                                    .use { out -> inStream.copyTo(out) }
                                ShareType.DLNA -> throw UnsupportedOperationException("DLNA is read-only")
                            }
                        } finally {
                            inStream.close()
                        }
                        tempArchiveFile.delete(); tempArchive = null
                        withContext(Dispatchers.Main) {
                            dialog.dismiss()
                            fileAdapter.exitSelectionMode()
                            loadDirectory()
                            showPremiumSnackbar(getString(R.string.compression_completed_archivename_destsharename, archiveName, dest.share.name))
                        }
                    }
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    dialog.dismiss()
                    showPremiumSnackbar(getString(R.string.compression_failed_emessage))
                }
            } finally {
                // Always clean up: temp download tree + any leftover temp archive
                tempDir.deleteRecursively()
                tempArchive?.delete()
            }
        }

        dialog.getButton(android.app.AlertDialog.BUTTON_NEGATIVE).setOnClickListener {
            job.cancel()
            dialog.dismiss()
            showPremiumSnackbar(getString(R.string.compression_cancelled))
        }
    }

    /** Returns a File with no conflicts in [dir] — appends (1), (2) … if needed. */
    private fun uniqueFile(dir: File, baseName: String, extension: String): File {
        var candidate = File(dir, "$baseName$extension")
        var count = 1
        while (candidate.exists()) {
            candidate = File(dir, "$baseName ($count)$extension")
            count++
        }
        return candidate
    }

    private suspend fun downloadNetworkEntry(
        netFile: NetworkFile,
        localParent: File,
        onStatusUpdate: ((String) -> Unit)? = null
    ): File {
        val localFile = File(localParent, netFile.name)
        val cleanNetPath = stripSharePrefix(netFile.path)
        if (netFile.isDirectory) {
            localFile.mkdirs()
            val children = when (share.type) {
                ShareType.SMB -> SmbShareClient.listFiles(share, cleanNetPath)
                ShareType.FTP -> FtpShareClient.listFiles(share, cleanNetPath)
                ShareType.TV  -> TvShareClient.listFiles(share, cleanNetPath)
                ShareType.SFTP, ShareType.SCP -> SshShareClient.listFiles(share, cleanNetPath)
                ShareType.ONEDRIVE -> OnedriveShareClient.listFiles(share, cleanNetPath)
                ShareType.GOOGLE_DRIVE -> GoogleDriveShareClient.listFiles(share, cleanNetPath)
                ShareType.DROPBOX -> DropboxShareClient.listFiles(share, cleanNetPath)
                ShareType.AWS_S3, ShareType.IDRIVE_E2 -> S3ShareClient.listFiles(share, cleanNetPath)
                ShareType.WEBDAV                      -> WebDavShareClient.listFiles(share, cleanNetPath)
                ShareType.NFS                         -> NfsShareClient.listFiles(share, cleanNetPath)
                ShareType.DLNA                        -> DlnaShareClient.listFiles(share, cleanNetPath)
            }
            for (child in children) {
                if (!kotlinx.coroutines.currentCoroutineContext().isActive) throw kotlinx.coroutines.CancellationException()
                downloadNetworkEntry(child, localFile, onStatusUpdate)
            }
        } else {
            onStatusUpdate?.invoke(getString(R.string.downloading_netfilename, netFile.name))
            val inStream = when (share.type) {
                ShareType.SMB -> SmbShareClient.openInputStream(share, cleanNetPath)
                ShareType.FTP -> FtpShareClient.openInputStream(share, cleanNetPath)
                ShareType.TV  -> TvShareClient.openInputStream(share, cleanNetPath)
                ShareType.SFTP, ShareType.SCP -> SshShareClient.openInputStream(share, cleanNetPath)
                ShareType.ONEDRIVE -> OnedriveShareClient.openInputStream(share, cleanNetPath).first
                ShareType.GOOGLE_DRIVE -> GoogleDriveShareClient.openInputStream(share, cleanNetPath).first
                ShareType.DROPBOX -> DropboxShareClient.openInputStream(share, cleanNetPath).first
                ShareType.AWS_S3, ShareType.IDRIVE_E2 -> S3ShareClient.openInputStream(share, cleanNetPath).first
                ShareType.WEBDAV                      -> WebDavShareClient.openInputStream(share, cleanNetPath).first
                ShareType.NFS                         -> NfsShareClient.openInputStream(share, cleanNetPath)
                ShareType.DLNA                        -> DlnaShareClient.openInputStream(share, cleanNetPath)
            }
            inStream.use { inp ->
                FileOutputStream(localFile).use { out ->
                    val buf = ByteArray(64 * 1024)
                    var read: Int
                    while (inp.read(buf).also { read = it } >= 0) {
                        if (!kotlinx.coroutines.currentCoroutineContext().isActive) throw kotlinx.coroutines.CancellationException()
                        out.write(buf, 0, read)
                    }
                }
            }
        }
        return localFile
    }

    private suspend fun uploadLocalEntryToNetwork(localFile: File, rawRemotePath: String) {
        val cleanRemotePath = stripSharePrefix(rawRemotePath).replace('\\', '/')
        if (localFile.isDirectory) {
            val segments = cleanRemotePath.split("/").filter { it.isNotEmpty() }
            var currentSegment = ""
            for (segment in segments) {
                currentSegment = if (currentSegment.isEmpty()) segment else "$currentSegment/$segment"
                try {
                    when (share.type) {
                        ShareType.SMB -> SmbShareClient.mkdir(share, currentSegment)
                        ShareType.FTP -> FtpShareClient.mkdir(share, currentSegment)
                        ShareType.TV  -> TvShareClient.mkdir(share, currentSegment)
                        ShareType.SFTP, ShareType.SCP -> SshShareClient.mkdir(share, currentSegment)
                        ShareType.ONEDRIVE -> OnedriveShareClient.mkdir(share, currentSegment)
                        ShareType.GOOGLE_DRIVE -> GoogleDriveShareClient.mkdir(share, currentSegment)
                        ShareType.DROPBOX -> DropboxShareClient.mkdir(share, currentSegment)
                        ShareType.AWS_S3, ShareType.IDRIVE_E2 -> S3ShareClient.mkdir(share, currentSegment)
                        ShareType.WEBDAV -> WebDavShareClient.mkdir(share, currentSegment)
                        ShareType.NFS -> NfsShareClient.mkdir(share, currentSegment)
                        ShareType.DLNA -> throw UnsupportedOperationException("DLNA is read-only")
                    }
                } catch (_: Exception) {}
            }
            val children = localFile.listFiles() ?: return
            for (child in children) {
                val childRemotePath = if (cleanRemotePath.isEmpty()) child.name else "$cleanRemotePath/${child.name}"
                uploadLocalEntryToNetwork(child, childRemotePath)
            }
        } else {
            val parentPath = cleanRemotePath.substringBeforeLast('/', "")
            if (parentPath.isNotEmpty()) {
                val segments = parentPath.split("/").filter { it.isNotEmpty() }
                var currentSegment = ""
                for (segment in segments) {
                    currentSegment = if (currentSegment.isEmpty()) segment else "$currentSegment/$segment"
                    try {
                        when (share.type) {
                            ShareType.SMB -> SmbShareClient.mkdir(share, currentSegment)
                            ShareType.FTP -> FtpShareClient.mkdir(share, currentSegment)
                            ShareType.TV  -> TvShareClient.mkdir(share, currentSegment)
                            ShareType.SFTP, ShareType.SCP -> SshShareClient.mkdir(share, currentSegment)
                            ShareType.ONEDRIVE -> OnedriveShareClient.mkdir(share, currentSegment)
                            ShareType.GOOGLE_DRIVE -> GoogleDriveShareClient.mkdir(share, currentSegment)
                            ShareType.DROPBOX -> DropboxShareClient.mkdir(share, currentSegment)
                            ShareType.AWS_S3, ShareType.IDRIVE_E2 -> S3ShareClient.mkdir(share, currentSegment)
                            ShareType.WEBDAV -> WebDavShareClient.mkdir(share, currentSegment)
                            ShareType.NFS -> NfsShareClient.mkdir(share, currentSegment)
                            ShareType.DLNA -> throw UnsupportedOperationException("DLNA is read-only")
                        }
                    } catch (_: Exception) {}
                }
            }
            val inStream = localFile.inputStream()
            try {
                when (share.type) {
                    ShareType.SMB -> SmbShareClient.openOutputStream(share, cleanRemotePath).use { out -> inStream.copyTo(out) }
                    ShareType.FTP -> FtpShareClient.openOutputStream(share, cleanRemotePath).use { out -> inStream.copyTo(out) }
                    ShareType.TV -> TvShareClient.uploadStream(share, cleanRemotePath, inStream, localFile.length())
                    ShareType.SFTP, ShareType.SCP -> SshShareClient.openOutputStream(share, cleanRemotePath).use { out -> inStream.copyTo(out) }
                    ShareType.ONEDRIVE -> OnedriveShareClient.openOutputStream(share, cleanRemotePath).use { out -> inStream.copyTo(out) }
                    ShareType.GOOGLE_DRIVE -> GoogleDriveShareClient.openOutputStream(share, cleanRemotePath).use { out -> inStream.copyTo(out) }
                    ShareType.DROPBOX -> DropboxShareClient.openOutputStream(share, cleanRemotePath).use { out -> inStream.copyTo(out) }
                    ShareType.AWS_S3, ShareType.IDRIVE_E2 -> S3ShareClient.openOutputStream(share, cleanRemotePath).use { out -> inStream.copyTo(out) }
                    ShareType.WEBDAV -> WebDavShareClient.openOutputStream(share, cleanRemotePath).use { out -> inStream.copyTo(out) }
                    ShareType.NFS -> NfsShareClient.openOutputStream(share, cleanRemotePath).use { out -> inStream.copyTo(out) }
                    ShareType.DLNA -> throw UnsupportedOperationException("DLNA is read-only")
                }
            } finally {
                inStream.close()
            }
        }
    }

    fun performNetworkExtractHere(archives: List<NetworkFile>) {
        showNetworkExtractOptions(archives)
    }

    private fun showNetworkExtractOptions(archives: List<NetworkFile>) {
        if (archives.isEmpty()) return
        val dialog = za.kilowatch.ultimatefilemanager.archive.ExtractOptionsDialog.newInstance(archives.map { it.name })
        dialog.setOnExtractHere {
            performNetworkExtract(archives, customDestPath = null, isSelectFolderMode = false)
        }
        dialog.setOnExtractToNewFolder {
            promptExtractToNewFolder(archives)
        }
        dialog.setOnExtractAndSelectFolder {
            performNetworkExtract(archives, customDestPath = null, isSelectFolderMode = true)
        }
        dialog.show(supportFragmentManager, za.kilowatch.ultimatefilemanager.archive.ExtractOptionsDialog.TAG)
    }

    private fun promptExtractToNewFolder(archives: List<NetworkFile>) {
        if (archives.isEmpty()) return
        val defaultName = if (archives.size == 1) za.kilowatch.ultimatefilemanager.archive.ArchiveManager.getArchiveBaseName(archives.first().name) else "Extracted"
        val isOnTv = DeviceUtils.isTvDevice(this)

        val layoutRes = if (isOnTv) R.layout.dialog_create_folder_tv else R.layout.dialog_create_folder
        val dialogView = LayoutInflater.from(this).inflate(layoutRes, null)
        val edtFolderName = dialogView.findViewById<com.google.android.material.textfield.TextInputEditText>(R.id.edtFolderName)
        val txtTitle = dialogView.findViewById<TextView>(R.id.txtTitle)
        val btnCreate = dialogView.findViewById<com.google.android.material.button.MaterialButton>(R.id.btnCreate)
        val btnCancel = dialogView.findViewById<View>(R.id.btnCancel)

        txtTitle?.setText(R.string.extract_new_folder_title)
        btnCreate?.setText(R.string.extract_to_new_folder)
        edtFolderName?.hint = getString(R.string.extract_new_folder_hint)
        edtFolderName?.setText(defaultName)
        edtFolderName?.selectAll()

        val dialog = MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(dialogView)
            .setCancelable(true)
            .create()

        btnCancel?.setOnClickListener {
            dialog.dismiss()
        }

        btnCreate?.setOnClickListener {
            val name = edtFolderName?.text?.toString()?.trim().orEmpty()
            if (name.isEmpty()) {
                showPremiumSnackbar(getString(R.string.new_folder_empty))
                return@setOnClickListener
            }
            dialog.dismiss()
            val remoteTarget = if (currentPath.isEmpty()) name else "$currentPath/$name"
            performNetworkExtract(archives, customDestPath = remoteTarget, isSelectFolderMode = false)
        }

        dialog.show()
        dialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))
        DialogInputHelper.setupDialogInput(dialog, edtFolderName) {
            btnCreate?.performClick()
        }
    }

    private fun performNetworkExtract(archives: List<NetworkFile>, customDestPath: String? = null, isSelectFolderMode: Boolean) {
        if (archives.isEmpty()) return
        fileAdapter.exitSelectionMode()

        // Ensure effective share remotePath is resolved when in server mode inside a share
        if (share.type == ShareType.SMB && share.isServerMode && share.remotePath.isEmpty() && currentPath.isNotEmpty()) {
            val shareName = currentPath.trimStart('/').substringBefore('/')
            share = share.copy(remotePath = "/$shareName")
            fileAdapter.share = share
        }

        val isTv = DeviceUtils.isTvDevice(this)
        val layoutRes = if (isTv) R.layout.dialog_transfer_progress_tv else R.layout.dialog_transfer_progress
        val dialogView = layoutInflater.inflate(layoutRes, null)
        val statusText = dialogView.findViewById<TextView>(R.id.txtProgressCurrentFile)
        val dialogProgress = dialogView.findViewById<com.google.android.material.progressindicator.LinearProgressIndicator>(R.id.progressFile)
        val txtTitle = dialogView.findViewById<TextView>(R.id.txtProgressTitle)
        txtTitle?.setText(R.string.extract_progress_title)
        statusText?.setText(R.string.extract_progress_title)

        val dialog = MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(dialogView)
            .setCancelable(false)
            .create()
        dialog.show()
        dialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))
        dialogView.findViewById<View>(R.id.btnCancel)?.setOnClickListener { dialog.dismiss() }
        dialogView.findViewById<View>(R.id.layoutThreadSection)?.visibility = View.GONE

        val job = lifecycleScope.launch(Dispatchers.IO) {
            val tempExtractDir = File(cacheDir, "net_extract_${System.currentTimeMillis()}")
            tempExtractDir.mkdirs()

            suspend fun ensureRemoteDir(rawPath: String) {
                val cleanPath = stripSharePrefix(rawPath).replace('\\', '/').trim('/')
                if (cleanPath.isEmpty()) return
                val segments = cleanPath.split("/").filter { it.isNotEmpty() }
                var currentSegment = ""
                for (segment in segments) {
                    currentSegment = if (currentSegment.isEmpty()) segment else "$currentSegment/$segment"
                    try {
                        when(share.type) {
                            ShareType.SMB          -> SmbShareClient.mkdir(share, currentSegment)
                            ShareType.FTP          -> FtpShareClient.mkdir(share, currentSegment)
                            ShareType.TV           -> TvShareClient.mkdir(share, currentSegment)
                            ShareType.SFTP, ShareType.SCP -> SshShareClient.mkdir(share, currentSegment)
                            ShareType.ONEDRIVE     -> OnedriveShareClient.mkdir(share, currentSegment)
                            ShareType.GOOGLE_DRIVE -> GoogleDriveShareClient.mkdir(share, currentSegment)
                            ShareType.DROPBOX      -> DropboxShareClient.mkdir(share, currentSegment)
                            ShareType.AWS_S3, ShareType.IDRIVE_E2 -> S3ShareClient.mkdir(share, currentSegment)
                            ShareType.WEBDAV       -> WebDavShareClient.mkdir(share, currentSegment)
                            ShareType.NFS          -> NfsShareClient.mkdir(share, currentSegment)
                            ShareType.DLNA         -> throw UnsupportedOperationException("DLNA is read-only")
                        }
                    } catch (_: Exception) {}
                }
            }

            if (customDestPath != null) {
                ensureRemoteDir(customDestPath)
            }

            try {
                var extractedCount = 0
                val stagedFiles = mutableListOf<File>()

                for ((index, netArchive) in archives.withIndex()) {
                    withContext(Dispatchers.Main) {
                        statusText.text = getString(R.string.downloading_netfilename, netArchive.name)
                        dialogProgress.progress = ((index.toFloat() / archives.size) * 30).toInt()
                    }

                    val archiveBaseName = za.kilowatch.ultimatefilemanager.archive.ArchiveManager.getArchiveBaseName(netArchive.name)

                    // 1. Download network archive to temp file
                    val tempArchiveFile = downloadNetworkEntry(netArchive, tempExtractDir)

                    // 2. Extract locally into subfolder
                    val localExtractedDir = if (isSelectFolderMode && archives.size > 1) {
                        File(tempExtractDir, archiveBaseName).apply { mkdirs() }
                    } else {
                        File(tempExtractDir, "extracted_$archiveBaseName").apply { mkdirs() }
                    }

                    withContext(Dispatchers.Main) {
                        statusText.text = getString(R.string.archive_extracting)
                    }

                    val extractRes = ArchiveManager.extract(
                        context = this@NetworkBrowserActivity,
                        archiveFile = tempArchiveFile,
                        destDir = localExtractedDir,
                        password = null,
                        onArchiveProgress = { p ->
                            runOnUiThread {
                                dialogProgress.progress = (30 + ((p.percentage * 0.3f) + (index * 30))).toInt().coerceIn(0, 100)
                                if (p.currentFileName.isNotEmpty()) {
                                    statusText.text = "${getString(R.string.archive_extracting)}: ${p.currentFileName}"
                                }
                            }
                        }
                    )

                    if (extractRes.isFailure) {
                        val ex = extractRes.exceptionOrNull()
                        if (ex is za.kilowatch.ultimatefilemanager.archive.RarArchiveEngine.RarException) {
                            throw Exception(za.kilowatch.ultimatefilemanager.archive.RarArchiveEngine.formatUserError(this@NetworkBrowserActivity, ex), ex)
                        }
                        throw ex ?: Exception("Extraction failed")
                    }

                    extractedCount++
                    tempArchiveFile.delete()

                    if (isSelectFolderMode) {
                        if (archives.size > 1) {
                            stagedFiles.add(localExtractedDir)
                        } else {
                            val items = localExtractedDir.listFiles() ?: emptyArray()
                            stagedFiles.addAll(items)
                        }
                    } else {
                        // 3. Upload extracted items to network share at currentPath, customDestPath, or customDestPath/subfolder
                        withContext(Dispatchers.Main) {
                            statusText.text = getString(R.string.uploading_to_sharename, share.name)
                        }

                        val itemsToUpload = localExtractedDir.listFiles() ?: emptyArray()
                        val baseUploadPath = if (customDestPath != null) {
                            if (archives.size > 1) {
                                val subPath = if (customDestPath.isEmpty()) archiveBaseName else "$customDestPath/$archiveBaseName"
                                ensureRemoteDir(subPath)
                                subPath
                            } else {
                                ensureRemoteDir(customDestPath)
                                customDestPath
                            }
                        } else {
                            if (archives.size > 1) {
                                val subPath = if (currentPath.isEmpty()) archiveBaseName else "$currentPath/$archiveBaseName"
                                ensureRemoteDir(subPath)
                                subPath
                            } else {
                                currentPath
                            }
                        }

                        for ((itemIndex, item) in itemsToUpload.withIndex()) {
                            val remoteDestPath = if (baseUploadPath.isEmpty()) item.name else "$baseUploadPath/${item.name}"
                            try {
                                uploadLocalEntryToNetwork(item, remoteDestPath)
                            } catch (e: Exception) {
                                za.kilowatch.ultimatefilemanager.util.LocalFileErrorClassifier.rethrowIfCancellation(e)
                                if (za.kilowatch.ultimatefilemanager.util.LocalFileErrorClassifier.isMissingFileError(e)) {
                                    android.util.Log.w("NetworkBrowser", "Skipping vanished extracted item: ${item.name}")
                                } else {
                                    throw e
                                }
                            }
                            withContext(Dispatchers.Main) {
                                dialogProgress.progress = 60 + (((itemIndex + 1).toFloat() / itemsToUpload.size) * 40).toInt()
                            }
                        }

                        localExtractedDir.deleteRecursively()
                    }
                }

                withContext(Dispatchers.Main) {
                    dialog.dismiss()
                    if (isSelectFolderMode) {
                        if (stagedFiles.isNotEmpty()) {
                            za.kilowatch.ultimatefilemanager.storage.FileClipboard.setExtract(stagedFiles, tempExtractDir)
                            updatePasteFab()
                            showPremiumSnackbar(getString(R.string.extract_staged_snackbar))
                        } else {
                            tempExtractDir.deleteRecursively()
                            showPremiumSnackbar(getString(R.string.extract_error, "No files extracted"))
                        }
                    } else {
                        tempExtractDir.deleteRecursively()
                        showPremiumSnackbar(getString(R.string.extract_success, extractedCount))
                        loadDirectory()
                    }
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    dialog.dismiss()
                    tempExtractDir.deleteRecursively()
                    val msg = e.message ?: "Unknown error"
                    showPremiumSnackbar(getString(R.string.extract_error, msg))
                    loadDirectory()
                }
            }
        }

        dialog.getButton(android.app.AlertDialog.BUTTON_NEGATIVE).setOnClickListener {
            job.cancel()
            dialog.dismiss()
        }
    }

    // ── Operations ────────────────────────────────────────────────────────────

    /**
     * Shows a modern premium dialog with two choices: "New Folder" and "New Text File".
     */
    private fun showCreateNewMenu() {
        val isOnTv = DeviceUtils.isTvDevice(this)
        val dialogView = LayoutInflater.from(this).inflate(
            if (isOnTv) R.layout.dialog_create_new_options_tv else R.layout.dialog_create_new_options,
            null
        )

        val dialog = com.google.android.material.dialog.MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(dialogView)
            .setCancelable(true)
            .create()

        dialogView.findViewById<View>(R.id.btnOptionNewFolder)?.setOnClickListener {
            dialog.dismiss()
            showCreateFolderDialog()
        }
        dialogView.findViewById<View>(R.id.btnOptionNewFile)?.setOnClickListener {
            dialog.dismiss()
            showCreateTextFileDialog()
        }
        dialogView.findViewById<View>(R.id.btnCancel)?.setOnClickListener {
            dialog.dismiss()
        }

        dialog.show()

        dialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))
        if (isOnTv) {
            val widthPx = (800 * resources.displayMetrics.density).toInt()
            val screenWidth = resources.displayMetrics.widthPixels
            val finalWidth = minOf(widthPx, (screenWidth * 0.85).toInt())
            dialog.window?.setLayout(finalWidth, android.view.WindowManager.LayoutParams.WRAP_CONTENT)
        }
    }

    /** Shows a dialog to name and create a new .txt file at the current network path. */
    private fun showCreateTextFileDialog() {
        val isOnTv = DeviceUtils.isTvDevice(this)
        val layoutRes = if (isOnTv) R.layout.dialog_create_text_file_tv else R.layout.dialog_create_text_file
        val dialogView = LayoutInflater.from(this).inflate(layoutRes, null)
        val edtFileName = dialogView.findViewById<com.google.android.material.textfield.TextInputEditText>(R.id.edtFileName)
        edtFileName?.setText(getString(R.string.new_file_default))
        edtFileName?.selectAll()

        val dialog = MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(dialogView)
            .setCancelable(true)
            .create()

        dialogView.findViewById<View>(R.id.btnCancel)?.setOnClickListener {
            dialog.dismiss()
        }

        dialogView.findViewById<View>(R.id.btnCreate)?.setOnClickListener {
            val name = edtFileName?.text?.toString()?.trim().orEmpty()
            if (name.isEmpty()) {
                showPremiumSnackbar(getString(R.string.new_file_empty))
            } else {
                dialog.dismiss()
                createNetworkTextFile(name)
            }
        }

        dialog.show()
        dialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))
        DialogInputHelper.setupDialogInput(dialog, edtFileName) {
            dialogView.findViewById<View>(R.id.btnCreate)?.performClick()
        }
    }

    /**
     * Strips the share-name prefix from [path] when the current share is in server-mode.
     * In server-mode, `share.remotePath` already encodes the share name (e.g. "/docker"),
     * so `currentPath` contains it as a leading segment too (e.g. "/docker/_projects").
     * Passing the raw `currentPath` to SmbShareClient would produce a duplicate segment
     * (e.g. \\server\docker\docker\_projects), so we strip it here before use.
     */
    private fun stripSharePrefix(path: String): String {
        val clean = path.trimStart('/')
        if (!share.isServerMode || share.remotePath.isEmpty()) return clean
        val prefix = share.remotePath.trimStart('/')
        return when {
            clean.startsWith("$prefix/", ignoreCase = true) -> clean.substring(prefix.length + 1)
            clean.equals(prefix, ignoreCase = true)         -> ""
            else                                           -> clean
        }
    }

    /**
     * Creates a 0-byte .txt file on the current network/online share.
     * Dispatches to the correct provider API, auto-renames on collision.
     */
    private fun createNetworkTextFile(filename: String) {
        val cleanPath = stripSharePrefix(currentPath.trimStart('/'))
        val remotePath = if (cleanPath.isEmpty()) filename else "$cleanPath/$filename"
        // Clear any stale network save bridge from a previous operation
        za.kilowatch.ultimatefilemanager.viewer.NetworkSaveBridge.onFileSaved = null
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                // Auto-rename: check existing files for local-like providers
                val existingNames = try {
                    val files = when (share.type) {
                        ShareType.SMB -> SmbShareClient.listFiles(share, cleanPath)
                        ShareType.FTP -> FtpShareClient.listFiles(share, cleanPath)
                        ShareType.TV -> TvShareClient.listFiles(share, cleanPath)
                        ShareType.SFTP, ShareType.SCP -> SshShareClient.listFiles(share, cleanPath)
                        ShareType.NFS -> NfsShareClient.listFiles(share, cleanPath)
                        else -> emptyList()
                    }
                    files.map { it.name }.toSet()
                } catch (_: Exception) { emptySet() }

                val finalName = if (existingNames.contains(filename)) {
                    val base = filename.substringBeforeLast(".")
                    val ext = filename.substringAfterLast(".", "txt")
                    var counter = 2
                    var candidate = "$base ($counter).$ext"
                    while (candidate in existingNames) {
                        counter++
                        candidate = "$base ($counter).$ext"
                    }
                    candidate
                } else filename

                val finalPath = if (cleanPath.isEmpty()) finalName else "$cleanPath/$finalName"

                when (share.type) {
                    ShareType.SMB -> SmbShareClient.openOutputStream(share, finalPath).use { /* 0-byte */ }
                    ShareType.FTP -> FtpShareClient.openOutputStream(share, finalPath).use { /* 0-byte */ }
                    ShareType.SFTP, ShareType.SCP -> withContext(Dispatchers.IO) {
                        SshShareClient.openOutputStream(share, finalPath).use { /* 0-byte */ }
                    }
                    ShareType.TV -> TvShareClient.uploadStream(share, finalPath,
                        java.io.ByteArrayInputStream(ByteArray(0)), 0L)
                    ShareType.ONEDRIVE -> OnedriveShareClient.openOutputStream(share, finalPath).use { /* 0-byte */ }
                    ShareType.GOOGLE_DRIVE -> GoogleDriveShareClient.openOutputStream(share, finalPath).use { /* 0-byte */ }
                    ShareType.DROPBOX -> DropboxShareClient.openOutputStream(share, finalPath).use { /* 0-byte */ }
                    ShareType.AWS_S3, ShareType.IDRIVE_E2 -> S3ShareClient.openOutputStream(share, finalPath).use { /* 0-byte */ }
                    ShareType.WEBDAV -> WebDavShareClient.openOutputStream(share, finalPath).use { /* 0-byte */ }
                    ShareType.NFS -> withContext(Dispatchers.IO) {
                        NfsShareClient.openOutputStream(share, finalPath).use { /* 0-byte */ }
                    }
                    ShareType.DLNA -> throw UnsupportedOperationException("DLNA is read-only")
                }

                withContext(Dispatchers.Main) {
                    loadDirectory()
                    showPremiumSnackbar(getString(R.string.new_file_success))

                    // Open text viewer in edit mode (download network file to cache first)
                    withContext(Dispatchers.IO) {
                        val safeName = finalName.replace(Regex("[/\\\\:*?\"<>|]"), "_")
                        val cacheFile = java.io.File(cacheDir, "ufm_open_$safeName")
                        try {
                            val input = when (share.type) {
                                ShareType.SMB -> SmbShareClient.openInputStream(share, finalPath)
                                ShareType.FTP -> FtpShareClient.openInputStream(share, finalPath)
                                ShareType.TV -> TvShareClient.openInputStream(share, finalPath)
                                ShareType.SFTP, ShareType.SCP -> SshShareClient.openInputStream(share, finalPath)
                                ShareType.ONEDRIVE -> OnedriveShareClient.openInputStream(share, finalPath).first
                                ShareType.GOOGLE_DRIVE -> GoogleDriveShareClient.openInputStream(share, finalPath).first
                                ShareType.DROPBOX -> DropboxShareClient.openInputStream(share, finalPath).first
                                ShareType.AWS_S3, ShareType.IDRIVE_E2 -> S3ShareClient.openInputStream(share, finalPath).first
                                ShareType.WEBDAV -> WebDavShareClient.openInputStream(share, finalPath).first
                                ShareType.NFS -> NfsShareClient.openInputStream(share, finalPath)
                                ShareType.DLNA -> throw UnsupportedOperationException()
                            }
                            input.use { inp ->
                                java.io.FileOutputStream(cacheFile).use { out ->
                                    inp.copyTo(out)
                                }
                            }
                            // Set the network save bridge so content is uploaded back on save
                            val capturedShare = share
                            val capturedFinalPath = finalPath
                            za.kilowatch.ultimatefilemanager.viewer.NetworkSaveBridge.onFileSaved = { savedFile ->
                                lifecycleScope.launch(Dispatchers.IO) {
                                    try {
                                        val inp = java.io.FileInputStream(savedFile)
                                        inp.use { fis ->
                                            when (capturedShare.type) {
                                                ShareType.SMB -> SmbShareClient.openOutputStream(capturedShare, capturedFinalPath).use { out -> fis.copyTo(out) }
                                                ShareType.FTP -> FtpShareClient.openOutputStream(capturedShare, capturedFinalPath).use { out -> fis.copyTo(out) }
                                                ShareType.SFTP, ShareType.SCP -> withContext(Dispatchers.IO) { SshShareClient.openOutputStream(capturedShare, capturedFinalPath).use { out -> fis.copyTo(out) } }
                                                ShareType.TV -> TvShareClient.uploadStream(capturedShare, capturedFinalPath, fis, savedFile.length())
                                                ShareType.ONEDRIVE -> OnedriveShareClient.openOutputStream(capturedShare, capturedFinalPath).use { out -> fis.copyTo(out) }
                                                ShareType.GOOGLE_DRIVE -> GoogleDriveShareClient.openOutputStream(capturedShare, capturedFinalPath).use { out -> fis.copyTo(out) }
                                                ShareType.DROPBOX -> DropboxShareClient.openOutputStream(capturedShare, capturedFinalPath).use { out -> fis.copyTo(out) }
                                                ShareType.AWS_S3, ShareType.IDRIVE_E2 -> S3ShareClient.openOutputStream(capturedShare, capturedFinalPath).use { out -> fis.copyTo(out) }
                                                ShareType.WEBDAV -> WebDavShareClient.openOutputStream(capturedShare, capturedFinalPath).use { out -> fis.copyTo(out) }
                                                ShareType.NFS -> withContext(Dispatchers.IO) { NfsShareClient.openOutputStream(capturedShare, capturedFinalPath).use { out -> fis.copyTo(out) } }
                                                ShareType.DLNA -> throw UnsupportedOperationException()
                                            }
                                        }
                                        // Keep the bridge alive for subsequent saves.
                                        // The existing stale-cache sweeper (30 min) cleans up cache files.
                                    } catch (_: Exception) { }
                                }
                            }
                            withContext(Dispatchers.Main) {
                                val intent = Intent(this@NetworkBrowserActivity, za.kilowatch.ultimatefilemanager.viewer.TextViewerActivity::class.java).apply {
                                    putExtra(FileViewerRouter.EXTRA_FILE_PATH, cacheFile.absolutePath)
                                    putExtra(FileViewerRouter.EXTRA_FILE_NAME, finalName)
                                    putExtra(FileViewerRouter.EXTRA_START_IN_EDIT_MODE, true)
                                }
                                startActivity(intent)
                            }
                        } catch (_: Exception) {
                            // Fallback: just show snackbar
                            withContext(Dispatchers.Main) {
                                showPremiumSnackbar(getString(R.string.new_file_success))
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    showPremiumSnackbar(getString(R.string.new_file_error) + ": ${e.message}")
                }
            }
        }
    }

    private fun showCreateFolderDialog() {
        val isOnTv = DeviceUtils.isTvDevice(this)
        val layoutRes = if (isOnTv) R.layout.dialog_create_folder_tv else R.layout.dialog_create_folder
        val dialogView = LayoutInflater.from(this).inflate(layoutRes, null)
        val edtFolderName = dialogView.findViewById<com.google.android.material.textfield.TextInputEditText>(R.id.edtFolderName)
        edtFolderName?.setText(getString(R.string.new_menu_new_folder))
        edtFolderName?.selectAll()

        val dialog = MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(dialogView)
            .setCancelable(true)
            .create()

        dialogView.findViewById<View>(R.id.btnCancel)?.setOnClickListener {
            dialog.dismiss()
        }

        dialogView.findViewById<View>(R.id.btnCreate)?.setOnClickListener {
            val name = edtFolderName?.text?.toString()?.trim().orEmpty()
            val targetShare = share
            val ignoreCase = targetShare.type == ShareType.SMB
            if (name.isEmpty()) {
                showPremiumSnackbar(getString(R.string.new_folder_empty))
            } else if (name == "." || name == ".." || name.contains('/') || name.contains('\\')) {
                showPremiumSnackbar(getString(R.string.new_folder_error))
            } else if (currentFiles.any { it.name.equals(name, ignoreCase = ignoreCase) }) {
                showPremiumSnackbar(getString(R.string.new_folder_exists))
            } else {
                dialog.dismiss()
                val targetPath = if (targetShare.type == ShareType.TV) {
                    val base = currentPath.trimEnd('/')
                    if (base.isEmpty()) "/$name" else "$base/$name"
                } else {
                    val cleanPath = stripSharePrefix(currentPath.trimStart('/'))
                    if (cleanPath.isEmpty()) name else "$cleanPath/$name"
                }
                lifecycleScope.launch(Dispatchers.IO) {
                    try {
                        when (targetShare.type) {
                            ShareType.SMB -> SmbShareClient.mkdir(targetShare, targetPath)
                            ShareType.FTP -> FtpShareClient.mkdir(targetShare, targetPath)
                            ShareType.TV  -> TvShareClient.mkdir(targetShare, targetPath)
                            ShareType.SFTP, ShareType.SCP -> SshShareClient.mkdir(targetShare, targetPath)
                            ShareType.ONEDRIVE -> OnedriveShareClient.mkdir(targetShare, targetPath)
                            ShareType.GOOGLE_DRIVE -> GoogleDriveShareClient.mkdir(targetShare, targetPath)
                            ShareType.DROPBOX -> DropboxShareClient.mkdir(targetShare, targetPath)
                            ShareType.AWS_S3, ShareType.IDRIVE_E2 -> S3ShareClient.mkdir(targetShare, targetPath)
                            ShareType.WEBDAV -> WebDavShareClient.mkdir(targetShare, targetPath)
                            ShareType.NFS -> NfsShareClient.mkdir(targetShare, targetPath)
                            ShareType.DLNA -> throw UnsupportedOperationException("DLNA is read-only")
                        }
                        withContext(Dispatchers.Main) {
                            loadDirectory()
                            showPremiumSnackbar(getString(R.string.new_folder_success))
                        }
                    } catch (e: Exception) {
                        withContext(Dispatchers.Main) { showPremiumSnackbar(getString(R.string.new_folder_error) + ": ${e.message}") }
                    }
                }
            }
        }

        dialog.show()
        dialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))
        DialogInputHelper.setupDialogInput(dialog, edtFolderName) {
            dialogView.findViewById<View>(R.id.btnCreate)?.performClick()
        }
    }

    private fun showRenameDialog(file: NetworkFile?) {
        if (file == null) return
        val isOnTv = DeviceUtils.isTvDevice(this)
        val layoutRes = if (isOnTv) R.layout.dialog_file_rename_tv else R.layout.dialog_file_rename
        val dialogView = LayoutInflater.from(this).inflate(layoutRes, null)

        val dialog = MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(dialogView)
            .create()

        val txtOriginalName = dialogView.findViewById<TextView>(R.id.txtOriginalName)
        val editFileName = dialogView.findViewById<com.google.android.material.textfield.TextInputEditText>(R.id.editFileName)
        val btnSaveRename = dialogView.findViewById<View>(R.id.btnSaveRename)
        val btnCancel = dialogView.findViewById<View>(R.id.btnCancel)

        txtOriginalName?.text = file.name
        editFileName?.setText(file.name)
        val dotIndex = file.name.lastIndexOf('.')
        if (!file.isDirectory && dotIndex > 0) {
            editFileName?.setSelection(0, dotIndex)
        } else {
            editFileName?.selectAll()
        }

        btnSaveRename?.setOnClickListener {
            val newName = editFileName?.text?.toString()?.trim().orEmpty()
            if (newName.isNotEmpty() && newName != file.name) {
                val targetPath = if (share.type == ShareType.TV) {
                    val base = currentPath.trimEnd('/')
                    if (base.isEmpty()) "/$newName" else "$base/$newName"
                } else {
                    val cleanPath = stripSharePrefix(currentPath.trimStart('/'))
                    if (cleanPath.isEmpty()) newName else "$cleanPath/$newName"
                }
                lifecycleScope.launch(Dispatchers.IO) {
                    try {
                        when (share.type) {
                            ShareType.SMB -> SmbShareClient.rename(share, file.path, targetPath)
                            ShareType.FTP -> FtpShareClient.rename(share, file.path, targetPath)
                            ShareType.TV  -> TvShareClient.rename(share, file.path, targetPath)
                            ShareType.SFTP, ShareType.SCP -> SshShareClient.rename(share, file.path, targetPath)
                            ShareType.ONEDRIVE -> OnedriveShareClient.rename(share, file.path, targetPath)
                            ShareType.GOOGLE_DRIVE -> GoogleDriveShareClient.rename(share, file.path, targetPath)
                            ShareType.DROPBOX -> DropboxShareClient.rename(share, file.path, targetPath)
                            ShareType.AWS_S3, ShareType.IDRIVE_E2 -> S3ShareClient.rename(share, file.path, targetPath)
                            ShareType.WEBDAV -> WebDavShareClient.rename(share, file.path, targetPath, file.isDirectory)
                            ShareType.NFS -> NfsShareClient.rename(share, file.path, targetPath)
                            ShareType.DLNA -> throw UnsupportedOperationException("DLNA is read-only")
                        }
                        if (file.isDirectory) {
                            za.kilowatch.ultimatefilemanager.recycle.FolderDeleteRulesManager.onFolderRenamedOrMoved(
                                this@NetworkBrowserActivity,
                                za.kilowatch.ultimatefilemanager.recycle.FolderDeleteRuleResolver.networkScopeKey(share.id),
                                file.path,
                                targetPath,
                                targetPath.substringAfterLast('/')
                            )
                        }
                        withContext(Dispatchers.Main) {
                            fileAdapter.exitSelectionMode()
                            if (isSearchActive) {
                                currentFiles = currentFiles.map { nf ->
                                    if (nf.path == file.path) {
                                        nf.copy(name = newName, path = targetPath)
                                    } else nf
                                }
                                val query = edtSearch.text?.toString()?.trim().orEmpty()
                                if (query.isNotEmpty()) {
                                    performSearch(query)
                                }
                            } else {
                                loadDirectory()
                            }
                            showPremiumSnackbar(getString(R.string.rename_success))
                            dialog.dismiss()
                        }
                    } catch (e: Exception) {
                        withContext(Dispatchers.Main) { showPremiumSnackbar("Error: ${e.message}") }
                    }
                }
            } else if (newName == file.name) {
                dialog.dismiss()
            }
        }

        btnCancel?.setOnClickListener {
            dialog.dismiss()
        }

        dialog.show()
        dialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))
        DialogInputHelper.setupDialogInput(dialog, editFileName) {
            btnSaveRename?.performClick()
        }
    }

    private fun showDeleteConfirmation() {
        val selected = fileAdapter.getSelectedFiles()
        if (selected.isEmpty()) return

        val hasProtected = selected.any {
            za.kilowatch.ultimatefilemanager.settings.ProtectedFilesManager.isOrContainsProtected(this, it.path, share.id)
        }
        if (hasProtected) {
            za.kilowatch.ultimatefilemanager.settings.ProtectedFilesManager.showProtectedDeleteDialog(this, isTv)
            return
        }

        val allFolders = selected.isNotEmpty() && selected.all { it.isDirectory }
        val folderClassification = za.kilowatch.ultimatefilemanager.recycle.FolderDeleteRulesManager
            .classifyNetworkItems(this, share.id, selected) { it.path }

        if (allFolders && za.kilowatch.ultimatefilemanager.recycle.RecycleBinSettingsManager.isPromptFolderOrContentsEnabled(this)) {
            val contentsClassification = za.kilowatch.ultimatefilemanager.recycle.FolderDeleteRulesManager
                .classifyNetworkFoldersContents(this, share.id, selected) { it.path }
            za.kilowatch.ultimatefilemanager.recycle.DeleteFlowDialogHelper.showFolderOrContentsChoiceDialog(
                context = this,
                singleFolderName = if (selected.size == 1) selected.first().name else null,
                folderCount = selected.size,
                folderClassification = folderClassification,
                contentsClassification = contentsClassification,
                onDeleteFolders = { performNetworkDelete(selected) },
                onDeleteContentsOnly = { performNetworkDeleteFolderContents(selected) }
            )
            return
        }

        val folders = selected.count { it.isDirectory }
        val files = selected.count { !it.isDirectory }
        za.kilowatch.ultimatefilemanager.recycle.DeleteFlowDialogHelper.showDeleteConfirmDialog(
            context = this,
            classification = folderClassification,
            folderCount = folders,
            fileCount = files,
            singleItemName = if (selected.size == 1) selected.first().name else null,
            onConfirm = { forcePermanent -> performNetworkDelete(selected, forcePermanent) }
        )
    }

    private fun openChangeFolderIconDialogForKeys(
        folderKeys: List<String>,
        folderLabel: String,
        initialSourcePath: String?
    ) {
        pendingFolderIconKeys = folderKeys
        pendingFolderIconLabel = folderLabel
        za.kilowatch.ultimatefilemanager.settings.FolderIconDialogHelper.show(
            context = this,
            lifecycleOwner = this,
            folderKeys = folderKeys,
            folderDisplayLabel = folderLabel,
            initialSourcePath = initialSourcePath,
            onLaunchImagePicker = { pickerIntent -> folderIconImagePickerLauncher.launch(pickerIntent) },
            onApplied = {
                fileAdapter.exitSelectionMode()
                fileAdapter.notifyDataSetChanged()
                lastSeenIconVersion = za.kilowatch.ultimatefilemanager.settings.IconCustomizationManager.currentIconVersion()
            }
        )
    }

    private fun openDeleteRulesForNetworkFolders(folders: List<NetworkFile>) {
        if (folders.isEmpty() || !folders.all { it.isDirectory }) return
        val scopeKey = za.kilowatch.ultimatefilemanager.recycle.FolderDeleteRuleResolver.networkScopeKey(share.id)
        val targets = folders.map { folder ->
            za.kilowatch.ultimatefilemanager.recycle.FolderDeleteRuleTarget(
                scopeKey = scopeKey,
                folderPath = folder.path,
                displayName = folder.name.ifBlank { folder.path },
                storageLabel = share.name
            )
        }
        za.kilowatch.ultimatefilemanager.recycle.FolderDeleteRuleDialogHelper.showForFolders(
            context = this,
            targets = targets,
            onComplete = { wasCancelled ->
                if (!wasCancelled) {
                    fileAdapter.exitSelectionMode()
                }
            }
        )
    }

    private fun performNetworkDeleteFolderContents(folders: List<NetworkFile>) {
        lifecycleScope.launch(Dispatchers.IO) {
            val children = za.kilowatch.ultimatefilemanager.recycle.DeleteFlowDialogHelper
                .listNetworkFolderChildren(share, folders)
            withContext(Dispatchers.Main) {
                if (children.isEmpty()) {
                    fileAdapter.exitSelectionMode()
                    showPremiumSnackbar(getString(R.string.delete_contents_already_empty))
                } else {
                    performNetworkDelete(children)
                }
            }
        }
    }

    private fun performNetworkDelete(items: List<NetworkFile>, forcePermanent: Boolean = false) {
        val permItems = if (forcePermanent) {
            items
        } else {
            val classification = za.kilowatch.ultimatefilemanager.recycle.FolderDeleteRulesManager
                .classifyNetworkItems(this, share.id, items) { it.path }
            classification.permanentDeleteItems
        }
        val showProgress = permItems.isNotEmpty()
        val folderName = if (permItems.size == 1 && permItems[0].isDirectory) {
            permItems[0].name
        } else ""
        val progressDialog = if (showProgress) {
            za.kilowatch.ultimatefilemanager.indexing.IndexingUiHelper.showDeletionProgressDialog(this, folderName, isIndexing = false)
        } else null

        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val summary = za.kilowatch.ultimatefilemanager.recycle.DeleteFlowDialogHelper
                    .deleteNetworkItemsWithRules(this@NetworkBrowserActivity, share, items, forcePermanent = forcePermanent)
                withContext(Dispatchers.Main) {
                    fileAdapter.exitSelectionMode()
                    loadDirectory()
                    val msg = za.kilowatch.ultimatefilemanager.recycle.DeleteFlowDialogHelper
                        .formatSummaryMessage(this@NetworkBrowserActivity, summary)
                    if (summary.movedTrashIds.isNotEmpty()) {
                        za.kilowatch.ultimatefilemanager.recycle.RecycleBinUndoHelper.showUndoSnackbar(
                            anchorView = findViewById(R.id.main),
                            lifecycleOwner = this@NetworkBrowserActivity,
                            movedIds = summary.movedTrashIds,
                            message = msg,
                            onRestored = { loadDirectory() }
                        )
                    } else {
                        showPremiumSnackbar(msg)
                    }
                }
            } finally {
                withContext(Dispatchers.Main) {
                    progressDialog?.dismiss()
                }
            }
        }
    }

    private fun performPaste(targetSlotId: Long? = null) {
        if (isTransferring) return
        val targetSlots = if (targetSlotId != null) za.kilowatch.ultimatefilemanager.storage.FileClipboard.slots.filter { it.id == targetSlotId } else za.kilowatch.ultimatefilemanager.storage.FileClipboard.slots
        if (targetSlots.isEmpty()) return
        val isExtractOperation = targetSlots.any { it.isExtract }
        val outcomeTracker = za.kilowatch.ultimatefilemanager.util.TransferOutcomeTracker()

        // Ensure effective share remotePath is resolved when in server mode inside a share
        if (share.type == ShareType.SMB && share.isServerMode && currentPath.isNotEmpty()) {
            val shareName = currentPath.trimStart('/').substringBefore('/')
            share = share.copy(remotePath = "/$shareName")
            fileAdapter.share = share
        }

        // ── Build progress dialog (mobile / TV) ────────────────────────
        val isTv = DeviceUtils.isTvDevice(this)
        val layoutRes = if (isTv) R.layout.dialog_transfer_progress_tv else R.layout.dialog_transfer_progress
        val dialogView = layoutInflater.inflate(layoutRes, null)
        val statusText = dialogView.findViewById<TextView>(R.id.txtProgressTitle)
        val detailText = dialogView.findViewById<TextView>(R.id.txtProgressSize)
        val currentFileText = dialogView.findViewById<TextView>(R.id.txtProgressCurrentFile)
        val filesText = dialogView.findViewById<TextView>(R.id.txtProgressFiles)
        val dialogProgress = dialogView.findViewById<com.google.android.material.progressindicator.LinearProgressIndicator>(R.id.progressFile)
        val speedText = dialogView.findViewById<TextView>(R.id.txtProgressSpeed)
        statusText?.setText(R.string.transferring_files)

        // Speed tracking state (captured in the onProgress closure below)
        var speedLastBytes = 0L
        var speedLastMs = android.os.SystemClock.elapsedRealtime()

        val helper = TransferProgressDialogHelper(this, dialogView, isTv)

        val dialog = MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(dialogView)
            .setCancelable(false)
            .create()
        dialog.show()
        dialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))
        helper.attachCancelButton(dialog) {
            za.kilowatch.ultimatefilemanager.util.TransferManager.cancelAll()
        }

        progressBar.visibility = View.VISIBLE
        isTransferring = true

        // ── UI adapter — TransferManager drives these callbacks on the main thread ──
        val ui = object : za.kilowatch.ultimatefilemanager.util.TransferManager.TransferUi {
            override val activity: android.app.Activity? get() = this@NetworkBrowserActivity

            private val formatLocale: java.util.Locale =
                resources.configuration.locales.get(0) ?: java.util.Locale.getDefault()
            private val fileIndexFmt: String = getString(R.string.file_fileindex_of_totalfiles_filename)
            private val copiedTotalFmt: String = getString(R.string.copiedstr_totalstr)
            private val speedFmt: String = getString(R.string.transfer_speed_mbs)

            private var lastTotalBytes: Long = Long.MIN_VALUE
            private var lastTotalStr: String = "?"
            private var lastFileName: String? = null
            private var lastFilesHeaderIndex: Int = -1
            private var lastFilesHeaderTotal: Int = -1
            private var lastDetailStr: String? = null

            override fun onStarted(opLabel: String, isExtract: Boolean) {
                // Dialog already shown above.
            }

            override fun onProgress(fileName: String, bytesCopied: Long, totalBytes: Long, fileIndex: Int, totalFiles: Int) {
                if (isFinishing || isDestroyed) return
                try {
                    val copiedStr = android.text.format.Formatter.formatFileSize(this@NetworkBrowserActivity, bytesCopied)
                    val totalStr = if (totalBytes == lastTotalBytes) {
                        lastTotalStr
                    } else {
                        lastTotalBytes = totalBytes
                        (if (totalBytes > 0) android.text.format.Formatter.formatFileSize(this@NetworkBrowserActivity, totalBytes) else "?").also {
                            lastTotalStr = it
                        }
                    }
                    if (totalFiles > 1 && (fileIndex != lastFilesHeaderIndex || totalFiles != lastFilesHeaderTotal || fileName != lastFileName)) {
                        lastFilesHeaderIndex = fileIndex
                        lastFilesHeaderTotal = totalFiles
                        filesText?.text = String.format(formatLocale, fileIndexFmt, fileIndex, totalFiles, fileName)
                    }
                    if (fileName != lastFileName) {
                        lastFileName = fileName
                        currentFileText?.text = fileName
                    }
                    val detailStr = String.format(formatLocale, copiedTotalFmt, copiedStr, totalStr)
                    if (detailStr != lastDetailStr) {
                        lastDetailStr = detailStr
                        detailText?.text = detailStr
                    }
                    if (totalBytes > 0) {
                        dialogProgress?.isIndeterminate = false
                        dialogProgress?.progress = ((bytesCopied * 100L) / totalBytes).toInt()
                    } else {
                        dialogProgress?.isIndeterminate = true
                    }
                    // Compute MB/s from delta since last callback
                    val nowMs = android.os.SystemClock.elapsedRealtime()
                    val deltaMs = nowMs - speedLastMs
                    if (bytesCopied == 0L) {
                        // New file starting — reset tracker and clear speed label
                        speedLastBytes = 0L
                        speedLastMs = nowMs
                        if (!speedText?.text.isNullOrEmpty()) {
                            speedText?.text = ""
                        }
                        helper.updateSpeed(0.0)
                    } else if (deltaMs >= 500L) {
                        val deltaBytes = bytesCopied - speedLastBytes
                        if (deltaBytes > 0) {
                            val mbps = (deltaBytes.toDouble() / (deltaMs / 1000.0)) / (1024.0 * 1024.0)
                            speedText?.text = String.format(formatLocale, speedFmt, mbps)
                            helper.updateSpeed(mbps)
                        }
                        speedLastBytes = bytesCopied
                        speedLastMs = nowMs
                    }
                } catch (_: Exception) {}
            }

            override fun onRetry(fileName: String, attempt: Int, maxAttempts: Int) {
                if (isFinishing || isDestroyed) return
                try {
                    statusText?.text = getString(R.string.transfer_retrying_notif, fileName, attempt, maxAttempts)
                } catch (_: Exception) {}
            }

            override fun onFinished(summary: za.kilowatch.ultimatefilemanager.util.TransferManager.TransferSummary) {
                isTransferring = false
                progressBar.visibility = View.GONE
                if (isFinishing || isDestroyed) return
                try { dialog.dismiss() } catch (_: Exception) {}

                if (isQuickTransferPickerMode) {
                    val result = Intent().apply {
                        putExtra("QT_SUCCESS_COUNT", summary.successCount)
                        putExtra("QT_FAIL_COUNT", summary.failCount)
                        putExtra("QT_SKIPPED_COUNT", summary.skippedCount)
                        putExtra("QT_MESSAGE", summary.message)
                    }
                    setResult(RESULT_OK, result)
                    finish()
                    return
                }

                updatePasteFab()
                loadDirectory()
                if (!summary.cancelled) {
                    if (outcomeTracker.failedCount > 0 || outcomeTracker.isAllSkipped) {
                        za.kilowatch.ultimatefilemanager.ui.TransferResultDialogHelper.showOutcome(
                            context = this@NetworkBrowserActivity,
                            operationLabel = getString(R.string.action_paste),
                            successMessage = TransferSummaryText.pasteResult(
                                context = this@NetworkBrowserActivity,
                                successCount = summary.successCount,
                                failCount = summary.failCount,
                                skippedCount = summary.skippedCount,
                                message = summary.message,
                                isExtract = summary.isExtract
                            ),
                            tracker = outcomeTracker,
                            onSuccessFeedback = { msg -> showPremiumSnackbar(msg) }
                        )
                    } else {
                        showPremiumSnackbar(
                            TransferSummaryText.pasteResult(
                                // `this` here is the anonymous TransferUi, not the Activity.
                                context = this@NetworkBrowserActivity,
                                successCount = summary.successCount,
                                failCount = summary.failCount,
                                skippedCount = summary.skippedCount,
                                message = summary.message,
                                isExtract = summary.isExtract
                            )
                        )
                    }
                }
            }
        }

        // Cancel → abort via the holder (closes sockets, cancels the coroutine,
        // notification clears when the last transfer ends).
        dialog.getButton(android.app.AlertDialog.BUTTON_NEGATIVE).setOnClickListener {
            if (isFinishing || isDestroyed) return@setOnClickListener
            za.kilowatch.ultimatefilemanager.util.TransferManager.cancelAll()
        }

        val engineCtx = NetworkPasteEngine.NetworkPasteContext(
            appContext = applicationContext,
            share = share,
            destPath = currentPath,
            destChildren = currentFiles,
            slots = targetSlots,
            targetSlotId = targetSlotId,
            outcomeTracker = outcomeTracker
        )

        za.kilowatch.ultimatefilemanager.util.TransferManager.submit(ui, currentPath, isExtractOperation) { session ->
            NetworkPasteEngine.pasteIntoNetwork(session, engineCtx)
        }
    }

    // ── Share & Vault ─────────────────────────────────────────────────────────

    /**
     * Downloads selected network files to a temp directory, then shares them.
     */
    private fun uploadNetworkFilesToOtherStorage(files: List<NetworkFile>) {
        if (files.isEmpty()) return
        val mounted = DocumentProviderRepository.getMountedProviders(this)
        if (mounted.isEmpty()) {
            Toast.makeText(this, getString(R.string.no_mounted_doc_providers_toast), Toast.LENGTH_SHORT).show()
            startActivity(Intent(this, OtherStorageActivity::class.java))
            return
        }
        showSelectMountedProviderForExportDialog(files, mounted)
    }

    private fun showSelectMountedProviderForExportDialog(files: List<NetworkFile>, mountedProviders: List<MountedDocumentProvider>) {
        DocumentProviderExportHelper.showSelectMountedProviderDialog(this, emptyList(), mountedProviders) { provider ->
            handleExportToProvider(files, provider)
        }
    }

    private fun handleExportToProvider(files: List<NetworkFile>, provider: MountedDocumentProvider) {
        val hasDirectory = files.any { it.isDirectory }
        val firstName = files.firstOrNull()?.name.orEmpty()
        DocumentProviderExportHelper.handleExportChoice(
            activity = this,
            itemCount = files.size,
            hasDirectory = hasDirectory,
            firstName = firstName,
            provider = provider,
            onExportSingleFile = { prov ->
                stageNetworkFilesWithProgress(files, prov) { stagedFiles ->
                    val single = stagedFiles.firstOrNull() ?: return@stageNetworkFilesWithProgress
                    exportSingleFileToProvider(single, prov)
                }
            },
            onExportZip = { prov ->
                stageNetworkFilesWithProgress(files, prov) { stagedFiles ->
                    exportFilesAsZipToProvider(stagedFiles, prov)
                }
            },
            onExportShareSheet = { prov ->
                stageNetworkFilesWithProgress(files, prov) { stagedFiles ->
                    DocumentProviderExportHelper.exportFilesViaProviderApp(this, stagedFiles, prov)
                }
            }
        )
    }

    private fun stageNetworkFilesWithProgress(
        files: List<NetworkFile>,
        provider: MountedDocumentProvider,
        onStaged: (List<File>) -> Unit
    ) {
        val tempDir = File(cacheDir, "upload_other_${System.currentTimeMillis()}")
        tempDir.mkdirs()
        stagedExportTempDir = tempDir

        val initialFileName = files.firstOrNull()?.name.orEmpty()
        val progressTitle = getString(R.string.downloading_netfilename, initialFileName)
        val progressDialog = za.kilowatch.ultimatefilemanager.archive.ArchiveProgressDialog(
            this,
            initialTitle = progressTitle,
            initialArchiveName = provider.displayName
        )
        progressDialog.show(
            operation = za.kilowatch.ultimatefilemanager.archive.ArchiveOperationType.ADD,
            archiveName = provider.displayName,
            totalFiles = files.size
        )

        var isCancelled = false
        val downloadJob = lifecycleScope.launch(Dispatchers.IO) {
            val localFiles = mutableListOf<File>()
            var fileIndex = 0
            for (nf in files) {
                if (!isActive || isCancelled) break
                fileIndex++
                val pct = if (files.isNotEmpty()) ((fileIndex * 100) / files.size) else 0
                progressDialog.update(
                    za.kilowatch.ultimatefilemanager.archive.ArchiveProgress(
                        operation = za.kilowatch.ultimatefilemanager.archive.ArchiveOperationType.ADD,
                        archiveName = provider.displayName,
                        currentFileName = nf.name,
                        fileIndex = fileIndex,
                        totalFiles = files.size,
                        percentage = pct
                    )
                )
                try {
                    val localEntry = downloadNetworkEntry(nf, tempDir) { statusMsg ->
                        if (isActive && !isCancelled) {
                            progressDialog.update(
                                za.kilowatch.ultimatefilemanager.archive.ArchiveProgress(
                                    operation = za.kilowatch.ultimatefilemanager.archive.ArchiveOperationType.ADD,
                                    archiveName = provider.displayName,
                                    currentFileName = statusMsg,
                                    fileIndex = fileIndex,
                                    totalFiles = files.size,
                                    percentage = pct
                                )
                            )
                        }
                    }
                    if (localEntry.exists()) {
                        localFiles.add(localEntry)
                    }
                } catch (e: Exception) {
                    if (e is kotlinx.coroutines.CancellationException) {
                        isCancelled = true
                        break
                    }
                    za.kilowatch.ultimatefilemanager.util.GoRoLog.w("NetworkBrowser", "Failed to download ${nf.name}: ${e.message}")
                }
            }

            withContext(Dispatchers.Main) {
                progressDialog.dismiss()
                if (isCancelled || !isActive) {
                    stagedExportTempDir = null
                    tempDir.deleteRecursively()
                    return@withContext
                }
                if (localFiles.isNotEmpty()) {
                    onStaged(localFiles)
                } else {
                    showPremiumSnackbar(getString(R.string.share_error))
                    stagedExportTempDir = null
                    tempDir.deleteRecursively()
                }
            }
        }

        progressDialog.setOnCancelListener {
            isCancelled = true
            downloadJob.cancel()
            stagedExportTempDir = null
            tempDir.deleteRecursively()
        }
    }

    private fun exportSingleFileToProvider(file: File, provider: MountedDocumentProvider) {
        pendingExportLocalFile = file
        pendingExportProvider = provider
        val ext = file.extension.lowercase()
        val mimeType = android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "*/*"
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = mimeType
            putExtra(Intent.EXTRA_TITLE, file.name)
        }
        try {
            safCreateDocForExportLauncher.launch(intent)
        } catch (_: Exception) {
            DocumentProviderExportHelper.exportFilesViaProviderApp(this, listOf(file), provider)
        }
    }

    private fun exportFilesAsZipToProvider(files: List<File>, provider: MountedDocumentProvider) {
        DocumentProviderExportHelper.createZipForExport(
            activity = this,
            files = files,
            provider = provider,
            onComplete = { zipFile ->
                exportSingleFileToProvider(zipFile, provider)
            },
            onError = { e ->
                Toast.makeText(this@NetworkBrowserActivity, "Failed to create ZIP: ${e.message}", Toast.LENGTH_SHORT).show()
            }
        )
    }

    fun shareNetworkFiles(files: List<NetworkFile>) {
        progressBar.visibility = View.VISIBLE
        fileAdapter.exitSelectionMode()
        lifecycleScope.launch(Dispatchers.IO) {
            val tempDir = File(cacheDir, "share_temp_${System.currentTimeMillis()}")
            tempDir.mkdirs()
            val localFiles = mutableListOf<File>()
            for (nf in files) {
                try {
                    val dest = File(tempDir, nf.name)
                    val inStream = when (share.type) {
                        ShareType.SMB -> SmbShareClient.openInputStream(share, nf.path)
                        ShareType.FTP -> FtpShareClient.openInputStream(share, nf.path)
                        ShareType.TV  -> TvShareClient.openInputStream(share, nf.path)
                        ShareType.SFTP, ShareType.SCP -> SshShareClient.openInputStream(share, nf.path)
                        ShareType.ONEDRIVE -> OnedriveShareClient.openInputStream(share, nf.path).first
                        ShareType.GOOGLE_DRIVE -> GoogleDriveShareClient.openInputStream(share, nf.path).first
                        ShareType.DROPBOX -> DropboxShareClient.openInputStream(share, nf.path).first
                        ShareType.AWS_S3, ShareType.IDRIVE_E2 -> S3ShareClient.openInputStream(share, nf.path).first
                        ShareType.WEBDAV                      -> WebDavShareClient.openInputStream(share, nf.path).first
                        ShareType.NFS                         -> NfsShareClient.openInputStream(share, nf.path)
                        ShareType.DLNA                        -> DlnaShareClient.openInputStream(share, nf.path)
                    }
                    inStream.use { inp -> FileOutputStream(dest).use { out -> inp.copyTo(out) } }
                    localFiles.add(dest)
                } catch (_: Exception) { }
            }
            withContext(Dispatchers.Main) {
                progressBar.visibility = View.GONE
                if (localFiles.isEmpty()) {
                    showPremiumSnackbar(getString(R.string.share_error))
                    return@withContext
                }

                showPremiumShareChooserDialog(localFiles)
            }
        }
    }

    private fun setupTvShareChooserFocus(
        dialog: androidx.appcompat.app.AlertDialog,
        dialogView: View,
        cardStandard: com.google.android.material.card.MaterialCardView?,
        cardPremium: com.google.android.material.card.MaterialCardView?,
        btnCancel: View?
    ) {
        val white = getColor(R.color.tv_text_primary)
        val black = ColorblindPalette.focusFillText(this)
        val yellow = ColorblindPalette.focusFill(this)
        val secondary = getColor(R.color.tv_text_secondary)

        dialog.window?.setBackgroundDrawable(
            android.graphics.drawable.ColorDrawable(getColor(R.color.tv_bg_gradient_end))
        )

        fun setupCardFocus(card: com.google.android.material.card.MaterialCardView, defaultStrokeColor: Int) {
            val horizontal = card.getChildAt(0) as? android.widget.LinearLayout
            val vertical = horizontal?.getChildAt(1) as? android.widget.LinearLayout
            val title = vertical?.getChildAt(0) as? android.widget.TextView
            val desc = vertical?.getChildAt(1) as? android.widget.TextView

            card.setOnFocusChangeListener { _, hasFocus ->
                if (hasFocus) {
                    card.setCardBackgroundColor(android.content.res.ColorStateList.valueOf(yellow))
                    card.strokeColor = yellow
                    title?.setTextColor(black)
                    desc?.setTextColor(black)
                } else {
                    card.setCardBackgroundColor(android.content.res.ColorStateList.valueOf(getColor(R.color.tv_glass_white_10)))
                    card.strokeColor = defaultStrokeColor
                    title?.setTextColor(white)
                    desc?.setTextColor(secondary)
                }
            }
        }

        cardStandard?.let { setupCardFocus(it, getColor(R.color.tv_glass_border)) }
        cardPremium?.let { setupCardFocus(it, getColor(R.color.tv_accent)) }

        btnCancel?.let { btn ->
            (btn as? com.google.android.material.button.MaterialButton)?.apply {
                val glassCsl = android.content.res.ColorStateList.valueOf(0x26FFFFFF.toInt())
                val yellowCsl = android.content.res.ColorStateList.valueOf(yellow)
                backgroundTintList = glassCsl
                setTextColor(white)
                setOnFocusChangeListener { _, hasFocus ->
                    backgroundTintList = if (hasFocus) yellowCsl else glassCsl
                    setTextColor(if (hasFocus) black else white)
                }
            }
        }
    }

    private fun showPremiumShareChooserDialog(localFiles: List<File>) {
        var proceeded = false
        val isTv = za.kilowatch.ultimatefilemanager.util.DeviceUtils.isTvDevice(this)
        val layoutRes = if (isTv) R.layout.dialog_premium_share_chooser_tv else R.layout.dialog_premium_share_chooser
        val dialogView = android.view.LayoutInflater.from(this).inflate(layoutRes, null)
        val dialog = MaterialAlertDialogBuilder(this, com.google.android.material.R.style.ThemeOverlay_Material3_MaterialAlertDialog)
            .setView(dialogView)
            .create()

        val cardStandardShare = dialogView.findViewById<com.google.android.material.card.MaterialCardView>(R.id.cardStandardShare)
        val cardPremiumShare = dialogView.findViewById<com.google.android.material.card.MaterialCardView>(R.id.cardPremiumShare)
        val btnCancel = dialogView.findViewById<View>(R.id.btnCancel)

        cardStandardShare.setOnClickListener {
            proceeded = true
            dialog.dismiss()
            localFiles.firstOrNull()?.parentFile?.let {
                standardShareTempDir = it
            }
            performStandardShareNetwork(localFiles)
        }

        cardPremiumShare.setOnClickListener {
            proceeded = true
            dialog.dismiss()
            if (isTv) {
                val filePaths = ArrayList(localFiles.map { it.absolutePath })
                val intent = Intent(this, PremiumShareTvActivity::class.java).apply {
                    putStringArrayListExtra("files", filePaths)
                    putExtra("target_type", "web")
                    putExtra("clean_up_on_stop", true)
                }
                startActivity(intent)
            } else {
                showPremiumTargetChooserDialog(localFiles)
            }
        }

        btnCancel.setOnClickListener {
            dialog.dismiss()
        }

        dialog.setOnDismissListener {
            if (!proceeded) {
                lifecycleScope.launch(Dispatchers.IO) {
                    try {
                        localFiles.firstOrNull()?.parentFile?.deleteRecursively()
                    } catch (_: Exception) {}
                }
            }
        }

        if (isTv) {
            setupTvShareChooserFocus(dialog, dialogView, cardStandardShare, cardPremiumShare, btnCancel)
        }

        dialog.show()
    }

    private fun showPremiumTargetChooserDialog(localFiles: List<File>) {
        var proceeded = false
        val dialogView = android.view.LayoutInflater.from(this).inflate((if (za.kilowatch.ultimatefilemanager.util.DeviceUtils.isTvDevice(this)) R.layout.dialog_premium_target_chooser_tv else R.layout.dialog_premium_target_chooser), null)
        val dialog = MaterialAlertDialogBuilder(this, com.google.android.material.R.style.ThemeOverlay_Material3_MaterialAlertDialog)
            .setView(dialogView)
            .create()

        val cardTargetTv = dialogView.findViewById<com.google.android.material.card.MaterialCardView>(R.id.cardTargetTv)
        val cardTargetMobilePc = dialogView.findViewById<com.google.android.material.card.MaterialCardView>(R.id.cardTargetMobilePc)
        val btnCancel = dialogView.findViewById<View>(R.id.btnCancel)

        val filePaths = ArrayList(localFiles.map { it.absolutePath })

        cardTargetTv.setOnClickListener {
            proceeded = true
            dialog.dismiss()
            val intent = Intent(this, PremiumShareActivity::class.java).apply {
                putStringArrayListExtra("files", filePaths)
                putExtra("target_type", "tv")
                putExtra("clean_up_on_stop", true)
            }
            startActivity(intent)
        }

        cardTargetMobilePc.setOnClickListener {
            proceeded = true
            dialog.dismiss()
            val intent = Intent(this, PremiumShareActivity::class.java).apply {
                putStringArrayListExtra("files", filePaths)
                putExtra("target_type", "web")
                putExtra("clean_up_on_stop", true)
            }
            startActivity(intent)
        }

        btnCancel.setOnClickListener {
            dialog.dismiss()
        }

        dialog.setOnDismissListener {
            if (!proceeded) {
                lifecycleScope.launch(Dispatchers.IO) {
                    try {
                        localFiles.firstOrNull()?.parentFile?.deleteRecursively()
                    } catch (_: Exception) {}
                }
            }
        }

        dialog.show()
    }

    private fun performStandardShareNetwork(localFiles: List<File>) {
        try {
            val uris = ArrayList<Uri>()
            for (file in localFiles) {
                uris.add(FileProvider.getUriForFile(this, "${packageName}.fileprovider", file))
            }
            val intent = if (uris.size == 1) {
                Intent(Intent.ACTION_SEND).apply {
                    val ext = localFiles[0].extension.lowercase()
                    type = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "*/*"
                    putExtra(Intent.EXTRA_STREAM, uris[0])
                }
            } else {
                Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                    type = "*/*"
                    putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
                }
            }
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            startActivity(Intent.createChooser(intent, getString(R.string.action_share)))
        } catch (e: Exception) {
            showPremiumSnackbar(getString(R.string.share_error))
        }
    }

    /**
     * Shows a vault picker dialog for encrypting network files.
     * Downloads them to temp, then opens VaultActivity.
     */
    private fun showNetworkVaultPicker(files: List<NetworkFile>, isMove: Boolean) {
        val vaultDir = File(filesDir, "vault")
        val entries = mutableListOf<za.kilowatch.ultimatefilemanager.storage.VaultEntry>()
        if (vaultDir.exists() && vaultDir.isDirectory) {
            vaultDir.listFiles()?.forEach { entryDir ->
                if (entryDir.isDirectory) {
                    readVaultEntry(entryDir)?.let { entries.add(it) }
                }
            }
        }

        if (entries.isEmpty()) {
            val isOnTv = DeviceUtils.isTvDevice(this)
            val layoutRes = if (isOnTv) R.layout.dialog_support_message_tv else R.layout.dialog_support_message
            val noVaultView = layoutInflater.inflate(layoutRes, null)
            val imgIcon = noVaultView.findViewById<android.widget.ImageView>(R.id.imgDialogIcon)
            val txtTitle = noVaultView.findViewById<TextView>(R.id.txtDialogTitle)
            val txtMessage = noVaultView.findViewById<TextView>(R.id.txtDialogMessage)
            val btnPositive = noVaultView.findViewById<com.google.android.material.button.MaterialButton>(R.id.btnDialogPositive)
            val btnNegative = noVaultView.findViewById<com.google.android.material.button.MaterialButton>(R.id.btnDialogNegative)

            imgIcon?.setImageResource(R.drawable.ic_lock)
            txtTitle?.setText(R.string.encrypt_no_vaults)
            txtMessage?.setText(R.string.encrypt_create_first)
            btnPositive?.setText(R.string.encrypt_create_vault)
            btnNegative?.visibility = View.VISIBLE
            btnNegative?.setText(android.R.string.cancel)

            val noVaultDialog = MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
                .setView(noVaultView)
                .create()

            btnPositive?.setOnClickListener {
                noVaultDialog.dismiss()
                startActivity(Intent(this, VaultActivity::class.java))
            }
            btnNegative?.setOnClickListener {
                noVaultDialog.dismiss()
            }

            noVaultDialog.show()
            noVaultDialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))
            return
        }

        // Show vault picker list with white text
        val vaultNames = entries.map { it.displayName }.toTypedArray()
        val title = if (isMove) getString(R.string.encrypt_move_title)
                    else getString(R.string.encrypt_copy_title)

        val white = getColor(R.color.tv_text_primary)
        val adapter = object : android.widget.ArrayAdapter<String>(
            this, android.R.layout.simple_list_item_1, vaultNames.toList()
        ) {
            override fun getView(position: Int, convertView: android.view.View?, parent: android.view.ViewGroup): android.view.View {
                val view = super.getView(position, convertView, parent)
                val tv = view.findViewById<TextView>(android.R.id.text1)
                tv.setTextColor(white)
                tv.textSize = 17f
                tv.setPadding(48, 28, 48, 28)
                view.setBackgroundColor(android.graphics.Color.TRANSPARENT)
                return view
            }
        }

        val listView = android.widget.ListView(this).apply {
            this.adapter = adapter
            divider = android.graphics.drawable.ColorDrawable(getColor(if (isTv) R.color.tv_glass_border else R.color.mobile_glass_stroke))
            dividerHeight = 1
            setBackgroundColor(android.graphics.Color.TRANSPARENT)
        }

        val dialog = MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setTitle(title)
            .setView(listView)
            .setNegativeButton(android.R.string.cancel, null)
            .show()
        dialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))

        listView.setOnItemClickListener { _, _, which, _ ->
            dialog.dismiss()
            val entry = entries[which]
            downloadAndEncrypt(files, entry, isMove)
        }
    }

    private fun downloadAndEncrypt(files: List<NetworkFile>, entry: za.kilowatch.ultimatefilemanager.storage.VaultEntry, isMove: Boolean) {
        progressBar.visibility = View.VISIBLE
        fileAdapter.exitSelectionMode()
        lifecycleScope.launch(Dispatchers.IO) {
            val tempDir = File(cacheDir, "net_temp")
            tempDir.mkdirs()
            var successCount = 0
            val encryptedNames = mutableListOf<String>()
            for (nf in files) {
                try {
                    val dest = File(tempDir, nf.name)
                    val inStream = when (share.type) {
                        ShareType.SMB -> SmbShareClient.openInputStream(share, nf.path)
                        ShareType.FTP -> FtpShareClient.openInputStream(share, nf.path)
                        ShareType.TV  -> TvShareClient.openInputStream(share, nf.path)
                            ShareType.SFTP, ShareType.SCP -> SshShareClient.openInputStream(share, nf.path)
                            ShareType.ONEDRIVE -> OnedriveShareClient.openInputStream(share, nf.path).first
                            ShareType.GOOGLE_DRIVE -> GoogleDriveShareClient.openInputStream(share, nf.path).first
                            ShareType.DROPBOX -> DropboxShareClient.openInputStream(share, nf.path).first
                        ShareType.AWS_S3, ShareType.IDRIVE_E2 -> S3ShareClient.openInputStream(share, nf.path).first
                        ShareType.WEBDAV                      -> WebDavShareClient.openInputStream(share, nf.path).first
                        ShareType.NFS                         -> NfsShareClient.openInputStream(share, nf.path)
                        ShareType.DLNA                        -> DlnaShareClient.openInputStream(share, nf.path)
                    }
                    inStream.use { inp -> FileOutputStream(dest).use { out -> inp.copyTo(out) } }

                    // Encrypt file to vault
                    val entryDir = File(filesDir, "vault/${entry.id}")
                    entryDir.mkdirs()
                    val encFile = File(entryDir, "${nf.name}.enc")
                    za.kilowatch.ultimatefilemanager.storage.VaultCrypto.encryptFile(dest, encFile)
                    dest.delete()
                    encryptedNames.add(nf.name)

                    if (isMove) {
                        when (share.type) {
                                ShareType.SMB -> SmbShareClient.deleteFile(share, nf.path)
                                ShareType.FTP -> FtpShareClient.deleteFile(share, nf.path)
                                ShareType.TV  -> TvShareClient.deleteFile(share, nf.path)
                                        ShareType.SFTP, ShareType.SCP -> SshShareClient.delete(share, nf.path, false)
                                        ShareType.ONEDRIVE -> OnedriveShareClient.deleteFile(share, nf.path)
                                        ShareType.GOOGLE_DRIVE -> GoogleDriveShareClient.deleteFile(share, nf.path)
                                        ShareType.DROPBOX -> DropboxShareClient.deleteFile(share, nf.path)
                        ShareType.AWS_S3, ShareType.IDRIVE_E2 -> S3ShareClient.deleteFile(share, nf.path)
                        ShareType.WEBDAV                      -> WebDavShareClient.deleteFile(share, nf.path)
                        ShareType.NFS                         -> NfsShareClient.deleteFile(share, nf.path)
                        ShareType.DLNA                        -> throw UnsupportedOperationException("DLNA is read-only")
                            }
                    }
                    successCount++
                } catch (_: Exception) { }
            }

            // Update vault metadata
            if (encryptedNames.isNotEmpty()) {
                val entryDir = File(filesDir, "vault/${entry.id}")
                val existingFiles = entry.files.toMutableList()
                encryptedNames.forEach { name ->
                    if (!existingFiles.contains(name)) existingFiles.add(name)
                }
                val metadata = org.json.JSONObject().apply {
                    put("id", entry.id)
                    put("displayName", entry.displayName)
                    put("originalRoot", entry.originalRoot)
                    put("files", org.json.JSONArray(existingFiles))
                }
                File(entryDir, "metadata.json").writeText(metadata.toString())
            }

            withContext(Dispatchers.Main) {
                progressBar.visibility = View.GONE
                if (successCount > 0) {
                    showPremiumSnackbar(getString(R.string.encrypted_successcount_files_to_vault))
                    if (isMove) loadDirectory()
                } else {
                    showPremiumSnackbar(getString(R.string.failed_to_encrypt_files))
                }
            }
        }
    }

    private fun readVaultEntry(dir: File): za.kilowatch.ultimatefilemanager.storage.VaultEntry? {
        val metaFile = File(dir, "metadata.json")
        val fileToRead = if (metaFile.exists()) metaFile else File(dir, "metadata.json.bak")
        if (!fileToRead.exists()) return null
        return try {
            val json = org.json.JSONObject(fileToRead.readText())
            val rawName = json.getString("displayName")
            val displayName = if (rawName.startsWith("enc:")) za.kilowatch.ultimatefilemanager.storage.VaultCrypto.decryptString(rawName.removePrefix("enc:")) else rawName
            val rawRoot = json.optString("originalRoot", "")
            val originalRoot = if (rawRoot.startsWith("enc:")) za.kilowatch.ultimatefilemanager.storage.VaultCrypto.decryptString(rawRoot.removePrefix("enc:")) else rawRoot

            val filesList = if (json.has("filesPayload")) {
                za.kilowatch.ultimatefilemanager.storage.VaultCrypto.decryptStrings(json.getString("filesPayload"))
            } else if (json.has("files")) {
                val filesArray = json.optJSONArray("files") ?: org.json.JSONArray()
                val list = ArrayList<String>(filesArray.length())
                for (i in 0 until filesArray.length()) {
                    val rawF = filesArray.getString(i)
                    list.add(if (rawF.startsWith("enc:")) za.kilowatch.ultimatefilemanager.storage.VaultCrypto.decryptString(rawF.removePrefix("enc:")) else rawF)
                }
                list
            } else {
                emptyList()
            }
            za.kilowatch.ultimatefilemanager.storage.VaultEntry(
                id = json.getString("id"),
                displayName = displayName,
                originalRoot = originalRoot,
                files = filesList
            )
        } catch (_: Exception) { null }
    }

    // ── Dialog Styling ────────────────────────────────────────────────────────

    /**
     * Applies dark-theme styling to a MaterialAlertDialog: dark background,
     * white title + message text, and themed buttons.
     */
    private fun applyDarkDialogStyle(dialog: androidx.appcompat.app.AlertDialog) {
        val bgColor = getColor(R.color.tv_bg_gradient_end)
        val white = getColor(R.color.tv_text_primary)
        val black = ColorblindPalette.focusFillText(this)
        val yellow = ColorblindPalette.focusFill(this)
        val yellowCsl = android.content.res.ColorStateList.valueOf(yellow)
        val glassCsl = android.content.res.ColorStateList.valueOf(0x26FFFFFF.toInt())

        // Dark background
        dialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(bgColor))

        // White title
        val titleView = dialog.findViewById<TextView>(com.google.android.material.R.id.alertTitle)
            ?: dialog.findViewById(resources.getIdentifier("alertTitle", "id", "android"))
        titleView?.setTextColor(white)

        // White message
        dialog.findViewById<TextView>(android.R.id.message)?.setTextColor(white)

        // Positive button: yellow bg + black text
        dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE)?.apply {
            backgroundTintList = yellowCsl
            setTextColor(black)
        }
        // Negative button: glass default, focus-aware on TV
        dialog.getButton(android.app.AlertDialog.BUTTON_NEGATIVE)?.apply {
            backgroundTintList = glassCsl
            setTextColor(white)
            if (isTv) {
                setOnFocusChangeListener { _, hasFocus ->
                    backgroundTintList = if (hasFocus) yellowCsl else glassCsl
                    setTextColor(if (hasFocus) black else white)
                }
            }
        }

        dialog.window?.setSoftInputMode(
            android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE
        )
    }

    /**
     * Shows a clipboard dialog listing all clipboard items (NetworkClipboard + FileClipboard).
     * Each row displays the operation type (COPY/CUT) and has a bin button to dequeue.
     * On mobile: BottomSheetDialog. On TV: centered AlertDialog with D-pad focus states.
     */
    private fun showClipboardSheet() {
        if (!za.kilowatch.ultimatefilemanager.storage.FileClipboard.hasItems()) return
        za.kilowatch.ultimatefilemanager.ui.ClipboardSheetHelper.show(
            activity = this,
            anchorView = findViewById(android.R.id.content),
            onPasteAll = { performPaste() },
            onPasteSlot = { slotId -> performPaste(targetSlotId = slotId) },
            onClipboardMutated = { updatePasteFab() }
        )
    }

    /**
     * Downloads a network file to the app's cache directory, then opens it with an ACTION_VIEW
     * intent so the system can launch the appropriate viewer (video player, image viewer, etc.).
     */
    private fun openNetworkFile(file: NetworkFile) {
        val isStreamingSupported = share.type == za.kilowatch.ultimatefilemanager.network.ShareType.GOOGLE_DRIVE ||
                                   share.type == za.kilowatch.ultimatefilemanager.network.ShareType.ONEDRIVE ||
                                   share.type == za.kilowatch.ultimatefilemanager.network.ShareType.SMB ||
                                   share.type == za.kilowatch.ultimatefilemanager.network.ShareType.FTP ||
                                   share.type == za.kilowatch.ultimatefilemanager.network.ShareType.SFTP ||
                                   share.type == za.kilowatch.ultimatefilemanager.network.ShareType.SCP ||
                                   share.type == za.kilowatch.ultimatefilemanager.network.ShareType.NFS ||
                                   share.type == za.kilowatch.ultimatefilemanager.network.ShareType.DLNA ||
                                   share.type == za.kilowatch.ultimatefilemanager.network.ShareType.WEBDAV
        val ext = file.name.substringAfterLast('.', "").lowercase()
        val isMedia = za.kilowatch.ultimatefilemanager.viewer.FileViewerRouter.isAudio(ext) || za.kilowatch.ultimatefilemanager.viewer.FileViewerRouter.isVideo(ext)
        
        if (isStreamingSupported && isMedia) {
            // Check for saved default preference (network context)
            val defaultAction = za.kilowatch.ultimatefilemanager.viewer.DefaultOpenManager.getDefaultAction(this, ext, isNetwork = true)
            if (defaultAction != za.kilowatch.ultimatefilemanager.viewer.DefaultOpenManager.Action.ASK) {
                when (defaultAction) {
                    za.kilowatch.ultimatefilemanager.viewer.DefaultOpenManager.Action.INTERNAL -> {
                        openNetworkFileDirectly(file, forceExternal = false)
                        return
                    }
                    za.kilowatch.ultimatefilemanager.viewer.DefaultOpenManager.Action.SLIDESHOW -> {
                        val filesToConsider = currentFiles.filter { !it.isDirectory && !it.name.startsWith(".") }
                            .filter { f ->
                                val e = f.name.substringAfterLast('.', "").lowercase()
                                e in za.kilowatch.ultimatefilemanager.viewer.FileViewerRouter.IMAGE_EXTENSIONS ||
                                e in za.kilowatch.ultimatefilemanager.viewer.FileViewerRouter.VIDEO_EXTENSIONS
                            }
                        startSlideShow(file, filesToConsider)
                        return
                    }
                    za.kilowatch.ultimatefilemanager.viewer.DefaultOpenManager.Action.PLAYER -> {
                        startUfmPlayer(file)
                        return
                    }
                    za.kilowatch.ultimatefilemanager.viewer.DefaultOpenManager.Action.EXTERNAL -> {
                        val preferred = za.kilowatch.ultimatefilemanager.viewer.DefaultOpenManager.getPreferredPackage(this, ext, isNetwork = true)
                        openNetworkFileDirectly(
                            file, forceExternal = true,
                            preferredPackage = preferred,
                            // If EXTERNAL is saved but no specific app yet, capture it now.
                            remember = preferred == null,
                            extension = ext
                        )
                        return
                    }
                    else -> {}
                }
            }
            showNetworkMediaChoiceDialog(file)
            return
        }
        openNetworkFileDirectly(file, forceExternal = false)
    }

    private fun showNetworkMediaChoiceDialog(file: NetworkFile) {
        val dp = { px: Int -> (px * resources.displayMetrics.density).toInt() }
        val isTv = za.kilowatch.ultimatefilemanager.util.DeviceUtils.isTvDevice(this)
        val bgColor = getColor(R.color.tv_dialog_background)
        val textPrimary = getColor(R.color.tv_text_primary)
        val textSecondary = getColor(R.color.tv_text_secondary)

        val dialogBg = android.graphics.drawable.GradientDrawable().apply {
            shape = android.graphics.drawable.GradientDrawable.RECTANGLE
            cornerRadius = dp(20).toFloat()
            setColor(bgColor)
        }

        val root = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            background = dialogBg
            setPadding(dp(24), dp(28), dp(24), dp(20))
        }

        val title = android.widget.TextView(this).apply {
            text = getString(R.string.open_with_1)
            textSize = 22f
            setTextColor(textPrimary)
            typeface = android.graphics.Typeface.create("sans-serif-black", android.graphics.Typeface.BOLD)
            gravity = android.view.Gravity.CENTER
        }
        root.addView(title, android.widget.LinearLayout.LayoutParams(
            android.view.ViewGroup.LayoutParams.MATCH_PARENT,
            android.view.ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(4) })

        val subtitle = android.widget.TextView(this).apply {
            text = file.name
            textSize = 13f
            setTextColor(textSecondary)
            gravity = android.view.Gravity.CENTER
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
        }
        root.addView(subtitle, android.widget.LinearLayout.LayoutParams(
            android.view.ViewGroup.LayoutParams.MATCH_PARENT,
            android.view.ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(24) })

        // ── Remember toggle ──
        val checkbox = com.google.android.material.materialswitch.MaterialSwitch(this).apply {
            isClickable = false
            isFocusable = false
        }
        val rememberLabel = android.widget.TextView(this).apply {
            text = getString(R.string.remember_my_choice)
            textSize = 14f
            if (isTv) {
                setTextColor(androidx.core.content.ContextCompat.getColorStateList(this@NetworkBrowserActivity, R.color.tv_button_text_selector))
                isDuplicateParentStateEnabled = true
            } else {
                setTextColor(textSecondary)
            }
        }
        val rememberRow = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            if (isTv) {
                setBackgroundResource(R.drawable.selector_tv_button)
            } else {
                val outValue = android.util.TypedValue()
                if (this@NetworkBrowserActivity.theme.resolveAttribute(android.R.attr.selectableItemBackground, outValue, true)) {
                    setBackgroundResource(outValue.resourceId)
                }
            }
            setPadding(dp(12), dp(8), dp(12), dp(8))
            setOnClickListener { checkbox.isChecked = !checkbox.isChecked }
            addView(
                rememberLabel,
                android.widget.LinearLayout.LayoutParams(
                    0,
                    android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
                    1f
                ).apply { marginEnd = dp(12) }
            )
            addView(
                checkbox,
                android.widget.LinearLayout.LayoutParams(
                    android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
                    android.view.ViewGroup.LayoutParams.WRAP_CONTENT
                )
            )
        }
        root.addView(rememberRow, android.widget.LinearLayout.LayoutParams(
            android.view.ViewGroup.LayoutParams.MATCH_PARENT,
            android.view.ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply {
            bottomMargin = dp(16)
        })

        val dialog = androidx.appcompat.app.AlertDialog.Builder(this)
            .setView(root)
            .setCancelable(true)
            .create()

        fun createChoiceButton(label: String, desc: String, icon: String, gradientColors: IntArray, isFocusedYellow: Boolean, onClick: () -> Unit): android.widget.LinearLayout {
            val btnBg = android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.RECTANGLE
                cornerRadius = dp(14).toFloat()
                colors = gradientColors
                orientation = android.graphics.drawable.GradientDrawable.Orientation.LEFT_RIGHT
            }
            val focusedBg = android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.RECTANGLE
                cornerRadius = dp(14).toFloat()
                // FR-05. `this` is the GradientDrawable being configured, so the
                // Activity is named explicitly. #FBBF24 == ufmFocusFill's default.
                setColor(if (isFocusedYellow) ColorblindPalette.focusFill(this@NetworkBrowserActivity) else getColor(R.color.ufm_surface_variant))
            }
            val container = android.widget.LinearLayout(this).apply {
                orientation = android.widget.LinearLayout.HORIZONTAL
                background = btnBg
                setPadding(dp(16), dp(16), dp(16), dp(16))
                gravity = android.view.Gravity.CENTER_VERTICAL
                isClickable = true
                isFocusable = true
                setOnClickListener { onClick() }
            }
            val iconView = android.widget.TextView(this).apply {
                text = icon
                textSize = 24f
            }
            val textContainer = android.widget.LinearLayout(this).apply {
                orientation = android.widget.LinearLayout.VERTICAL
                setPadding(dp(16), 0, 0, 0)
            }
            val labelView = android.widget.TextView(this).apply {
                text = label
                textSize = 16f
                setTextColor(textPrimary)
                typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
            }
            val descView = android.widget.TextView(this).apply {
                text = desc
                textSize = 12f
                setTextColor(textSecondary)
            }
            textContainer.addView(labelView)
            textContainer.addView(descView)
            container.addView(iconView)
            container.addView(textContainer, android.widget.LinearLayout.LayoutParams(0, android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            
            container.setOnFocusChangeListener { _, hasFocus ->
                container.background = if (hasFocus) focusedBg else btnBg
                if (hasFocus && isFocusedYellow) {
                    labelView.setTextColor(android.graphics.Color.BLACK)
                    descView.setTextColor(android.graphics.Color.DKGRAY)
                } else {
                    labelView.setTextColor(textPrimary)
                    descView.setTextColor(textSecondary)
                }
            }
            return container
        }

        val ext = file.name.substringAfterLast('.', "").lowercase()
        val isVideo = za.kilowatch.ultimatefilemanager.viewer.FileViewerRouter.isVideo(ext)
        val isAudio = za.kilowatch.ultimatefilemanager.viewer.FileViewerRouter.isAudio(ext)

        // UFM Viewer
        if (!isVideo && !isAudio) {
            root.addView(createChoiceButton(
                label = getString(R.string.ufm_viewer),
                desc = getString(R.string.open_with_builtin_viewer),
                icon = "📂",
                gradientColors = intArrayOf(za.kilowatch.ultimatefilemanager.util.ThemeColors.primary(this), android.graphics.Color.parseColor("#0369A1")),
                isFocusedYellow = isTv
            ) {
                if (checkbox.isChecked) {
                    za.kilowatch.ultimatefilemanager.viewer.DefaultOpenManager.setDefaultAction(this, ext, true, za.kilowatch.ultimatefilemanager.viewer.DefaultOpenManager.Action.INTERNAL)
                }
                dialog.dismiss()
                openNetworkFileDirectly(file, forceExternal = false)
            }, android.widget.LinearLayout.LayoutParams(android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(12) })
        }

        // UFM Media Player (STREAMING)
        if (isVideo || isAudio) {
            root.addView(createChoiceButton(
                label = getString(R.string.ufm_media_player),
                desc = getString(R.string.ufm_media_player_stream_desc),
                icon = "▶️",
                gradientColors = intArrayOf(android.graphics.Color.parseColor("#10B981"), android.graphics.Color.parseColor("#059669")),
                isFocusedYellow = isTv
            ) {
                if (checkbox.isChecked) {
                    val ext = file.name.substringAfterLast('.', "").lowercase()
                    za.kilowatch.ultimatefilemanager.viewer.DefaultOpenManager.setDefaultAction(this, ext, true, za.kilowatch.ultimatefilemanager.viewer.DefaultOpenManager.Action.PLAYER)
                }
                dialog.dismiss()
                startUfmPlayer(file)
            }, android.widget.LinearLayout.LayoutParams(android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(12) })
        }

        // External App
        root.addView(createChoiceButton(
            label = getString(R.string.external_app),
            desc = getString(R.string.choose_another_app_to_open),
            icon = "🔗",
            gradientColors = intArrayOf(bgColor, bgColor),
            isFocusedYellow = isTv
        ) {
            val remember = checkbox.isChecked
            val ext = file.name.substringAfterLast('.', "").lowercase()
            if (remember) {
                za.kilowatch.ultimatefilemanager.viewer.DefaultOpenManager.setDefaultAction(this, ext, true, za.kilowatch.ultimatefilemanager.viewer.DefaultOpenManager.Action.EXTERNAL)
            }
            dialog.dismiss()
            openNetworkFileDirectly(file, forceExternal = true,
                preferredPackage = null,
                remember = remember,
                extension = ext
            )
        })

        dialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))
        dialog.show()
        dialog.window?.setLayout(dp(320), android.view.ViewGroup.LayoutParams.WRAP_CONTENT)
    }

    private fun getActiveNetworkComparator(): Comparator<NetworkFile> {
        val state = za.kilowatch.ultimatefilemanager.storage.SortFilterPreferenceManager.SortFilterState(
            sortMode = sortMode,
            sortOrder = sortOrder,
            filterType = filterType,
            showHidden = false,
            groupByDate = false,
            activeTags = emptySet()
        )
        return za.kilowatch.ultimatefilemanager.storage.SortFilterPreferenceManager.getNetworkFileComparator(
            state = state,
            context = this,
            shareId = share.id,
            directoriesFirst = false
        )
    }

    private fun startUfmPlayer(file: NetworkFile) {
        val comparator = getActiveNetworkComparator()
        val sortedFiles = currentFiles.sortedWith(comparator)
        val playlist = sortedFiles.filter {
            val x = it.name.substringAfterLast('.', "").lowercase()
            za.kilowatch.ultimatefilemanager.viewer.FileViewerRouter.isAudio(x) || za.kilowatch.ultimatefilemanager.viewer.FileViewerRouter.isVideo(x)
        }.map { it.path }
        
        val sizesMap = currentFiles.associate { it.path to it.size }
        val cacheKey = za.kilowatch.ultimatefilemanager.viewer.PlaylistCache.put(playlist, sizesMap)
        
        val intent = android.content.Intent(this, za.kilowatch.ultimatefilemanager.viewer.UFMPlayerActivity::class.java).apply {
            putExtra("shareId", share.id)
            putExtra(EXTRA_REMOTE_PATH, share.remotePath)
            putExtra("shareHost", share.host)
            putExtra("shareUsername", share.username)
            putExtra("shareName", share.name)
            putExtra("provider", share.type.name)
            putExtra("isServerMode", share.isServerMode)
            putExtra("allowInsecureTls", share.allowInsecureTls)
            putExtra("initialPath", file.path)
            putExtra("initialSize", file.size)
            putExtra("playlistCacheKey", cacheKey)
        }
        startActivity(intent)
    }

    private fun startSlideShow(file: NetworkFile, filesToConsider: List<NetworkFile>) {
        val comparator = getActiveNetworkComparator()
        val sortedFiles = filesToConsider.sortedWith(comparator)
        val playlist = sortedFiles.map { it.path }
        val sizesMap = sortedFiles.associate { it.path to it.size }
        val cacheKey = za.kilowatch.ultimatefilemanager.viewer.PlaylistCache.put(playlist, sizesMap)
        val intent = android.content.Intent(this, za.kilowatch.ultimatefilemanager.viewer.SlideShowActivity::class.java).apply {
            putExtra("shareId", share.id)
            putExtra(EXTRA_REMOTE_PATH, share.remotePath)
            putExtra("shareHost", share.host)
            putExtra("shareName", share.name)
            putExtra("provider", share.type.name)
            putExtra("allowInsecureTls", share.allowInsecureTls)
            putExtra("initialPath", file.path)
            putExtra("initialSize", file.size)
            putExtra("playlistCacheKey", cacheKey)
        }
        startActivity(intent)
    }

    private fun openNetworkFileDirectly(
        file: NetworkFile,
        forceExternal: Boolean,
        preferredPackage: String? = null,
        remember: Boolean = false,
        extension: String = file.name.substringAfterLast('.', "").lowercase()
    ) {
        // Set up the network save bridge so edits to this file upload back.
        // Also clean up the save-target cache file from any previous session.
        val capturedUploadShare = share
        val capturedUploadPath = file.path
        val ext = file.name.substringAfterLast('.', "").lowercase()
        val isDotConfig = za.kilowatch.ultimatefilemanager.viewer.FileViewerRouter.isDotConfigFile(file.name)
        val saveTarget = java.io.File(cacheDir, file.name)
        if (saveTarget.exists()) saveTarget.delete()
        if (!forceExternal && (ext in za.kilowatch.ultimatefilemanager.viewer.FileViewerRouter.TEXT_EXTENSIONS || ext in za.kilowatch.ultimatefilemanager.viewer.FileViewerRouter.DAT_EXTENSIONS || isDotConfig)) {
            za.kilowatch.ultimatefilemanager.viewer.NetworkSaveBridge.onFileSaved = { savedFile ->
                lifecycleScope.launch(Dispatchers.IO) {
                    try {
                        val fis = java.io.FileInputStream(savedFile)
                        fis.use { inp ->
                            when (capturedUploadShare.type) {
                                ShareType.SMB -> SmbShareClient.openOutputStream(capturedUploadShare, capturedUploadPath).use { out -> inp.copyTo(out) }
                                ShareType.FTP -> FtpShareClient.openOutputStream(capturedUploadShare, capturedUploadPath).use { out -> inp.copyTo(out) }
                                ShareType.SFTP, ShareType.SCP -> withContext(Dispatchers.IO) { SshShareClient.openOutputStream(capturedUploadShare, capturedUploadPath).use { out -> inp.copyTo(out) } }
                                ShareType.TV -> TvShareClient.uploadStream(capturedUploadShare, capturedUploadPath, inp, savedFile.length())
                                ShareType.ONEDRIVE -> OnedriveShareClient.openOutputStream(capturedUploadShare, capturedUploadPath).use { out -> inp.copyTo(out) }
                                ShareType.GOOGLE_DRIVE -> GoogleDriveShareClient.openOutputStream(capturedUploadShare, capturedUploadPath).use { out -> inp.copyTo(out) }
                                ShareType.DROPBOX -> DropboxShareClient.openOutputStream(capturedUploadShare, capturedUploadPath).use { out -> inp.copyTo(out) }
                                ShareType.AWS_S3, ShareType.IDRIVE_E2 -> S3ShareClient.openOutputStream(capturedUploadShare, capturedUploadPath).use { out -> inp.copyTo(out) }
                                ShareType.WEBDAV -> WebDavShareClient.openOutputStream(capturedUploadShare, capturedUploadPath).use { out -> inp.copyTo(out) }
                                ShareType.NFS -> withContext(Dispatchers.IO) { NfsShareClient.openOutputStream(capturedUploadShare, capturedUploadPath).use { out -> inp.copyTo(out) } }
                                ShareType.DLNA -> throw UnsupportedOperationException()
                            }
                        }
                    } catch (_: Exception) { }
                }
            }
        } else {
            za.kilowatch.ultimatefilemanager.viewer.NetworkSaveBridge.onFileSaved = null
        }
        val snack = com.google.android.material.snackbar.Snackbar.make(
            findViewById(R.id.main), getString(R.string.opening_filename, file.name), com.google.android.material.snackbar.Snackbar.LENGTH_INDEFINITE)
        snack.show()

        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val isNetworkOpenCacheEnabled = za.kilowatch.ultimatefilemanager.settings.NetworkOpenCachePreferenceManager.isEnabled(this@NetworkBrowserActivity)
                val isInternalViewer = (za.kilowatch.ultimatefilemanager.viewer.FileViewerRouter.canOpenInternally(ext) || isDotConfig) && !forceExternal

                if (isNetworkOpenCacheEnabled || isInternalViewer) {
                    // Sweep stale cache files (older than 30 minutes) before writing new ones
                    val cutoff = System.currentTimeMillis() - 30 * 60 * 1000L
                    cacheDir.listFiles { f -> f.name.startsWith("ufm_open_") && f.lastModified() < cutoff }
                        ?.forEach { it.delete() }

                    // Use a safe filename (clean slashes/colons)
                    val safeName = file.name.replace(Regex("[/\\\\:*?\"<>|]"), "_")
                    val cacheFile = java.io.File(cacheDir, "ufm_open_$safeName")

                    // Stream from whichever share type
                    val inStream = when (share.type) {
                        ShareType.SMB -> SmbShareClient.openInputStream(share, file.path)
                        ShareType.FTP -> FtpShareClient.openInputStream(share, file.path)
                        ShareType.TV  -> TvShareClient.openInputStream(share, file.path)
                                ShareType.SFTP, ShareType.SCP -> SshShareClient.openInputStream(share, file.path)
                                ShareType.ONEDRIVE -> OnedriveShareClient.openInputStream(share, file.path).first
                                ShareType.GOOGLE_DRIVE -> GoogleDriveShareClient.openInputStream(share, file.path).first
                                ShareType.DROPBOX -> DropboxShareClient.openInputStream(share, file.path).first
                        ShareType.AWS_S3, ShareType.IDRIVE_E2 -> S3ShareClient.openInputStream(share, file.path).first
                        ShareType.WEBDAV                      -> WebDavShareClient.openInputStream(share, file.path).first
                        ShareType.NFS                         -> NfsShareClient.openInputStream(share, file.path)
                        ShareType.DLNA                        -> DlnaShareClient.openInputStream(share, file.path)
                    }
                    inStream.use { inp -> cacheFile.outputStream().use { out -> inp.copyTo(out) } }

                    // Resolve MIME type from extension
                    var mime = za.kilowatch.ultimatefilemanager.util.MimeTypeHelper.getOrFallback(ext)
                    if (mime == "application/octet-stream" || mime == "*/*") {
                        mime = when {
                            za.kilowatch.ultimatefilemanager.viewer.FileViewerRouter.isVideo(ext) -> "video/*"
                            za.kilowatch.ultimatefilemanager.viewer.FileViewerRouter.isAudio(ext) -> "audio/*"
                            ext in za.kilowatch.ultimatefilemanager.viewer.FileViewerRouter.IMAGE_EXTENSIONS -> "image/*"
                            ext == "pdf" -> "application/pdf"
                            else -> "*/*"
                        }
                    }

                    // Build a FileProvider URI (required for Android 7+)
                    val uri = androidx.core.content.FileProvider.getUriForFile(
                        this@NetworkBrowserActivity,
                        "${packageName}.fileprovider",
                        cacheFile
                    )

                    withContext(Dispatchers.Main) {
                        snack.dismiss()

                        if (!forceExternal) {
                            val ext = file.name.substringAfterLast('.', "").lowercase()
                            val isTextViewable = ext in za.kilowatch.ultimatefilemanager.viewer.FileViewerRouter.TEXT_EXTENSIONS ||
                                ext in za.kilowatch.ultimatefilemanager.viewer.FileViewerRouter.DAT_EXTENSIONS ||
                                isDotConfig
                            if (isTextViewable) {
                                // Launch text viewer directly with the ORIGINAL filename (not the cache filename)
                                val intent = android.content.Intent(this@NetworkBrowserActivity, za.kilowatch.ultimatefilemanager.viewer.TextViewerActivity::class.java).apply {
                                    putExtra(za.kilowatch.ultimatefilemanager.viewer.FileViewerRouter.EXTRA_FILE_PATH, cacheFile.absolutePath)
                                    putExtra(za.kilowatch.ultimatefilemanager.viewer.FileViewerRouter.EXTRA_FILE_NAME, file.name)
                                }
                                startActivity(intent)
                                return@withContext
                            }
                            // For non-text files, use the standard router
                            if (za.kilowatch.ultimatefilemanager.viewer.FileViewerRouter.openFile(
                                    this@NetworkBrowserActivity, cacheFile, isNetwork = true)) return@withContext
                        }

                        // Fall back to external app — try preferred package first
                        // ── Subtitle support: download all companion subtitles to cache ──
                        val isExternalVideo = za.kilowatch.ultimatefilemanager.viewer.FileViewerRouter.isVideo(ext)
                        if (isExternalVideo && forceExternal) {
                            val subFiles = SubtitleIntentHelper.findNetworkSubtitles(file.name, currentFiles)
                            if (subFiles.isNotEmpty()) {
                                val cachedSubs = SubtitleIntentHelper.downloadSubtitlesToCache(
                                    cacheDir, subFiles
                                ) { subPath ->
                                    when (share.type) {
                                        ShareType.SMB -> SmbShareClient.openInputStream(share, subPath)
                                        ShareType.FTP -> FtpShareClient.openInputStream(share, subPath)
                                        ShareType.TV  -> TvShareClient.openInputStream(share, subPath)
                                        ShareType.SFTP, ShareType.SCP -> SshShareClient.openInputStream(share, subPath)
                                        ShareType.ONEDRIVE -> OnedriveShareClient.openInputStream(share, subPath).first
                                        ShareType.GOOGLE_DRIVE -> GoogleDriveShareClient.openInputStream(share, subPath).first
                                        ShareType.DROPBOX -> DropboxShareClient.openInputStream(share, subPath).first
                                        ShareType.AWS_S3, ShareType.IDRIVE_E2 -> S3ShareClient.openInputStream(share, subPath).first
                                        ShareType.WEBDAV -> WebDavShareClient.openInputStream(share, subPath).first
                                        ShareType.NFS -> NfsShareClient.openInputStream(share, subPath)
                                        ShareType.DLNA -> DlnaShareClient.openInputStream(share, subPath)
                                    }
                                }
                                // Attach to both the direct intent and the chooser
                                withContext(Dispatchers.Main) {
                                    val externalIntent = android.content.Intent(android.content.Intent.ACTION_VIEW).apply {
                                        setDataAndType(uri, mime)
                                        addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                        addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                                        SubtitleIntentHelper.attachCachedSubtitleExtras(this, packageName, this@NetworkBrowserActivity, cachedSubs)
                                        MediaIntentHelper.attachMediaExtras(this, file.name, file.size, mime)
                                    }
                                    if (preferredPackage != null) {
                                        val pm = packageManager
                                        val isInstalled = try { pm.getPackageInfo(preferredPackage, 0); true }
                                                          catch (_: android.content.pm.PackageManager.NameNotFoundException) { false }
                                        if (isInstalled) {
                                            val directIntent = android.content.Intent(android.content.Intent.ACTION_VIEW).apply {
                                                setDataAndType(uri, mime)
                                                setPackage(preferredPackage)
                                                addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                                addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                                                SubtitleIntentHelper.attachCachedSubtitleExtras(this, packageName, this@NetworkBrowserActivity, cachedSubs)
                                                MediaIntentHelper.attachMediaExtras(this, file.name, file.size, mime)
                                            }
                                            val resolves = pm.queryIntentActivities(directIntent, android.content.pm.PackageManager.MATCH_DEFAULT_ONLY)
                                            if (resolves.isNotEmpty()) {
                                                startActivity(directIntent)
                                                return@withContext
                                            }
                                        }
                                        za.kilowatch.ultimatefilemanager.viewer.DefaultOpenManager.clearPreferredPackage(
                                            this@NetworkBrowserActivity, extension, isNetwork = true
                                        )
                                    }
                                    try {
                                        za.kilowatch.ultimatefilemanager.viewer.openwith.OpenWithManager.show(
                                            context = this@NetworkBrowserActivity,
                                            uri = uri,
                                            mimeType = mime,
                                            fileName = file.name,
                                            isNetwork = true,
                                            forceChooser = true
                                        )
                                    } catch (e: Exception) {
                                        showPremiumSnackbar(getString(R.string.no_app_found_to_open_this_file_type))
                                    }
                                }
                                return@withContext
                            }
                        }
                        // No subtitles (or not a video) — fall through to standard intent
                        val intent = android.content.Intent(android.content.Intent.ACTION_VIEW).apply {
                            setDataAndType(uri, mime)
                            addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                            MediaIntentHelper.attachMediaExtras(this, file.name, file.size, mime)
                        }

                        // Attempt direct launch if a preferred package is saved
                        if (preferredPackage != null) {
                            val pm = packageManager
                            val isInstalled = try { pm.getPackageInfo(preferredPackage, 0); true }
                                              catch (_: android.content.pm.PackageManager.NameNotFoundException) { false }
                            if (isInstalled) {
                                val directIntent = android.content.Intent(android.content.Intent.ACTION_VIEW).apply {
                                    setDataAndType(uri, mime)
                                    setPackage(preferredPackage)
                                    addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                                    MediaIntentHelper.attachMediaExtras(this, file.name, file.size, mime)
                                }
                                val resolves = pm.queryIntentActivities(directIntent, android.content.pm.PackageManager.MATCH_DEFAULT_ONLY)
                                if (resolves.isNotEmpty()) {
                                    startActivity(directIntent)
                                    return@withContext
                                }
                            }
                            // Stale pref — clear it and fall through to chooser
                            za.kilowatch.ultimatefilemanager.viewer.DefaultOpenManager.clearPreferredPackage(
                                this@NetworkBrowserActivity, extension, isNetwork = true
                            )
                        }

                        try {
                            za.kilowatch.ultimatefilemanager.viewer.openwith.OpenWithManager.show(
                                context = this@NetworkBrowserActivity,
                                uri = uri,
                                mimeType = mime,
                                fileName = file.name,
                                isNetwork = true,
                                forceChooser = (preferredPackage == null)
                            )
                        } catch (e: Exception) {
                            showPremiumSnackbar(getString(R.string.no_app_found_to_open_this_file_type))
                        }
                    }
                } else {
                    // Direct Stream — no local cache
                    var mime = za.kilowatch.ultimatefilemanager.util.MimeTypeHelper.getOrFallback(ext)
                    if (mime == "application/octet-stream" || mime == "*/*") {
                        mime = when {
                            za.kilowatch.ultimatefilemanager.viewer.FileViewerRouter.isVideo(ext) -> "video/*"
                            za.kilowatch.ultimatefilemanager.viewer.FileViewerRouter.isAudio(ext) -> "audio/*"
                            ext in za.kilowatch.ultimatefilemanager.viewer.FileViewerRouter.IMAGE_EXTENSIONS -> "image/*"
                            ext == "pdf" -> "application/pdf"
                            else -> "*/*"
                        }
                    }

                    // Share types with true random-access APIs get a seekable local HTTP proxy URL.
                    // VLC/MX Player send HTTP Range requests which the proxy translates into seeks.
                    // This completely bypasses FUSE/DocumentsProvider (which has a ~13-slot system limit).
                    //
                    // The proxy is ONLY used for Audio and Video formats. Other formats (APKs, ZIPs, Docs)
                    // MUST use standard content:// URIs because the Android OS (e.g. PackageInstaller) 
                    // rejects http:// URIs.
                    val isMedia = za.kilowatch.ultimatefilemanager.viewer.FileViewerRouter.isVideo(ext) || 
                                  za.kilowatch.ultimatefilemanager.viewer.FileViewerRouter.isAudio(ext)
                                  
                    val supportsProxy = isMedia && (share.type == ShareType.SMB ||
                        share.type == ShareType.FTP ||
                        share.type == ShareType.SFTP ||
                        share.type == ShareType.SCP ||
                        share.type == ShareType.GOOGLE_DRIVE ||
                        share.type == ShareType.ONEDRIVE ||
                        share.type == ShareType.DROPBOX ||
                        share.type == ShareType.AWS_S3 ||
                        share.type == ShareType.IDRIVE_E2 ||
                        share.type == ShareType.WEBDAV ||
                        share.type == ShareType.NFS)

                    if (supportsProxy) {
                        val proxyUrl = NetworkHttpProxyServer.register(share, file.path, mime, file.size)
                        val mediaTypeLabel = if (za.kilowatch.ultimatefilemanager.viewer.FileViewerRouter.isVideo(ext)) "video" else "audio"
                        val streamTitle = "Streaming $mediaTypeLabel file"
                        val streamText  = "Streaming ${file.name} to external player"
                        za.kilowatch.ultimatefilemanager.util.TransferManager.startStream(streamTitle, streamText)
                        android.util.Log.d("NetworkBrowser", "Streaming via HTTP proxy for: ${file.name}")

                        // ── Subtitle support ──
                        val isExternalVideo = za.kilowatch.ultimatefilemanager.viewer.FileViewerRouter.isVideo(ext)
                        val proxySubtitleUris: List<android.net.Uri> = if (isExternalVideo && forceExternal) {
                            SubtitleIntentHelper.findNetworkSubtitles(file.name, currentFiles).map { subFile ->
                                val subExt = subFile.name.substringAfterLast('.', "").lowercase()
                                val subMime = when (subExt) {
                                    "vtt" -> "text/vtt"
                                    "ass", "ssa" -> "text/x-ass"
                                    else -> "application/x-subrip"
                                }
                                val subProxyUrl = NetworkHttpProxyServer.register(share, subFile.path, subMime, subFile.size)
                                android.net.Uri.parse(subProxyUrl)
                            }
                        } else emptyList()

                        withContext(Dispatchers.Main) {
                            snack.dismiss()
                            val intent = android.content.Intent(android.content.Intent.ACTION_VIEW).apply {
                                setDataAndType(android.net.Uri.parse(proxyUrl), mime)
                                addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                                if (proxySubtitleUris.isNotEmpty()) {
                                    val subNames  = currentFiles.filter { f ->
                                        val e = f.name.substringAfterLast('.', "").lowercase()
                                        e in SubtitleIntentHelper.SUBTITLE_EXTENSIONS &&
                                        f.name.substringBeforeLast('.').let { b ->
                                            val vb = file.name.substringBeforeLast('.')
                                            b.equals(vb, ignoreCase = true) || b.startsWith("$vb.", ignoreCase = true)
                                        }
                                    }.sortedBy { it.name.lowercase() }
                                    val names  = subNames.map { it.name.substringBeforeLast('.') }
                                    val fnames = subNames.map { it.name }
                                    SubtitleIntentHelper.attachSubtitleExtras(this, proxySubtitleUris, names, fnames)
                                }
                                MediaIntentHelper.attachMediaExtras(this, file.name, file.size, mime)
                            }

                            // Attempt direct launch if a preferred package is saved
                            if (preferredPackage != null) {
                                val pm = packageManager
                                val isInstalled = try { pm.getPackageInfo(preferredPackage, 0); true }
                                                  catch (_: android.content.pm.PackageManager.NameNotFoundException) { false }
                                if (isInstalled) {
                                    val directIntent = android.content.Intent(android.content.Intent.ACTION_VIEW).apply {
                                        setDataAndType(android.net.Uri.parse(proxyUrl), mime)
                                        setPackage(preferredPackage)
                                        addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                                        if (proxySubtitleUris.isNotEmpty()) {
                                            val subNames  = currentFiles.filter { f ->
                                                val e = f.name.substringAfterLast('.', "").lowercase()
                                                e in SubtitleIntentHelper.SUBTITLE_EXTENSIONS &&
                                                f.name.substringBeforeLast('.').let { b ->
                                                    val vb = file.name.substringBeforeLast('.')
                                                    b.equals(vb, ignoreCase = true) || b.startsWith("$vb.", ignoreCase = true)
                                                }
                                            }.sortedBy { it.name.lowercase() }
                                            val names  = subNames.map { it.name.substringBeforeLast('.') }
                                            val fnames = subNames.map { it.name }
                                            SubtitleIntentHelper.attachSubtitleExtras(this, proxySubtitleUris, names, fnames)
                                        }
                                        MediaIntentHelper.attachMediaExtras(this, file.name, file.size, mime)
                                    }
                                    val resolves = pm.queryIntentActivities(directIntent, android.content.pm.PackageManager.MATCH_DEFAULT_ONLY)
                                    if (resolves.isNotEmpty()) { startActivity(directIntent); return@withContext }
                                }
                                za.kilowatch.ultimatefilemanager.viewer.DefaultOpenManager.clearPreferredPackage(
                                    this@NetworkBrowserActivity, extension, isNetwork = true
                                )
                            }

                            try {
                                za.kilowatch.ultimatefilemanager.viewer.openwith.OpenWithManager.show(
                                    context = this@NetworkBrowserActivity,
                                    uri = android.net.Uri.parse(proxyUrl),
                                    mimeType = mime,
                                    fileName = file.name,
                                    isNetwork = true,
                                    forceChooser = (preferredPackage == null)
                                )
                            } catch (e: Exception) {
                                showPremiumSnackbar(getString(R.string.no_app_found_to_open_this_file_type))
                            }
                        }
                    } else {
                        // FTP / TV: sequential pipe via UfmDocumentsProvider (no seeking)
                        // ── Subtitle support: always download companion subtitles to cache ──
                        val isExternalVideo = za.kilowatch.ultimatefilemanager.viewer.FileViewerRouter.isVideo(ext)
                        val cachedSubsFtpTv: List<java.io.File> = if (isExternalVideo && forceExternal) {
                            val subFiles = SubtitleIntentHelper.findNetworkSubtitles(file.name, currentFiles)
                            SubtitleIntentHelper.downloadSubtitlesToCache(cacheDir, subFiles) { subPath ->
                                when (share.type) {
                                    ShareType.FTP  -> FtpShareClient.openInputStream(share, subPath)
                                    ShareType.TV   -> TvShareClient.openInputStream(share, subPath)
                                    ShareType.DLNA -> DlnaShareClient.openInputStream(share, subPath)
                                    else -> throw UnsupportedOperationException("Subtitle download not supported for ${share.type}")
                                }
                            }
                        } else emptyList()

                        val cleanPath = file.path.removePrefix("/")
                        val docId = "${share.docIdPrefix}${cleanPath}"
                        val uri = android.provider.DocumentsContract.buildDocumentUri(
                            "${packageName}.documents",
                            docId
                        )

                        withContext(Dispatchers.Main) {
                            snack.dismiss()

                            val intent = android.content.Intent(android.content.Intent.ACTION_VIEW).apply {
                                setDataAndType(uri, mime)
                                addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                                if (cachedSubsFtpTv.isNotEmpty()) {
                                    SubtitleIntentHelper.attachCachedSubtitleExtras(this, packageName, this@NetworkBrowserActivity, cachedSubsFtpTv)
                                }
                                MediaIntentHelper.attachMediaExtras(this, file.name, file.size, mime)
                            }

                            // Attempt direct launch if a preferred package is saved
                            if (preferredPackage != null) {
                                val pm = packageManager
                                val isInstalled = try { pm.getPackageInfo(preferredPackage, 0); true }
                                                  catch (_: android.content.pm.PackageManager.NameNotFoundException) { false }
                                if (isInstalled) {
                                    val directIntent = android.content.Intent(android.content.Intent.ACTION_VIEW).apply {
                                        setDataAndType(uri, mime)
                                        setPackage(preferredPackage)
                                        addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                        addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                                        if (cachedSubsFtpTv.isNotEmpty()) {
                                            SubtitleIntentHelper.attachCachedSubtitleExtras(this, packageName, this@NetworkBrowserActivity, cachedSubsFtpTv)
                                        }
                                        MediaIntentHelper.attachMediaExtras(this, file.name, file.size, mime)
                                    }
                                    val resolves = pm.queryIntentActivities(directIntent, android.content.pm.PackageManager.MATCH_DEFAULT_ONLY)
                                    if (resolves.isNotEmpty()) { startActivity(directIntent); return@withContext }
                                }
                                za.kilowatch.ultimatefilemanager.viewer.DefaultOpenManager.clearPreferredPackage(
                                    this@NetworkBrowserActivity, extension, isNetwork = true
                                )
                            }

                            try {
                                za.kilowatch.ultimatefilemanager.viewer.openwith.OpenWithManager.show(
                                    context = this@NetworkBrowserActivity,
                                    uri = uri,
                                    mimeType = mime,
                                    fileName = file.name,
                                    isNetwork = true,
                                    forceChooser = (preferredPackage == null)
                                )
                            } catch (e: Exception) {
                                showPremiumSnackbar(getString(R.string.no_app_found_to_open_this_file_type))
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                za.kilowatch.ultimatefilemanager.util.LocalFileErrorClassifier.rethrowIfCancellation(e)
                android.util.Log.e("NetworkBrowser", "openNetworkFile failed: ", e)
                withContext(Dispatchers.Main) {
                    snack.dismiss()
                    if (za.kilowatch.ultimatefilemanager.util.LocalFileErrorClassifier.isMissingFileError(e)) {
                        showPremiumSnackbar(getString(R.string.transfer_err_not_found))
                        loadDirectory()
                    } else {
                        showPremiumSnackbar(getString(R.string.failed_to_open_file_emessage, e.message ?: ""))
                    }
                }
            }
        }
    }

    private fun cacheNetworkFile(file: NetworkFile, onReady: (File) -> Unit) {
        val snack = com.google.android.material.snackbar.Snackbar.make(
            findViewById(R.id.main), getString(R.string.opening_filename, file.name), com.google.android.material.snackbar.Snackbar.LENGTH_INDEFINITE)
        snack.show()
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val safeName = file.name.replace(Regex("[/\\\\:*?\"<>|]"), "_")
                val cacheFile = File(cacheDir, "ufm_open_$safeName")
                val inStream = when (share.type) {
                    ShareType.SMB -> SmbShareClient.openInputStream(share, file.path)
                    ShareType.FTP -> FtpShareClient.openInputStream(share, file.path)
                    ShareType.TV  -> TvShareClient.openInputStream(share, file.path)
                    ShareType.SFTP, ShareType.SCP -> SshShareClient.openInputStream(share, file.path)
                    ShareType.ONEDRIVE -> OnedriveShareClient.openInputStream(share, file.path).first
                    ShareType.GOOGLE_DRIVE -> GoogleDriveShareClient.openInputStream(share, file.path).first
                    ShareType.DROPBOX -> DropboxShareClient.openInputStream(share, file.path).first
                    ShareType.AWS_S3, ShareType.IDRIVE_E2 -> S3ShareClient.openInputStream(share, file.path).first
                    ShareType.WEBDAV                      -> WebDavShareClient.openInputStream(share, file.path).first
                    ShareType.NFS                         -> NfsShareClient.openInputStream(share, file.path)
                    ShareType.DLNA                        -> DlnaShareClient.openInputStream(share, file.path)
                }
                inStream.use { inp -> cacheFile.outputStream().use { out -> inp.copyTo(out) } }
                withContext(Dispatchers.Main) {
                    snack.dismiss()
                    onReady(cacheFile)
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    snack.dismiss()
                    Toast.makeText(this@NetworkBrowserActivity, R.string.error_generic, Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun checkCopyToLocalAndProceed(file: NetworkFile, onProceed: (copyToLocal: Boolean) -> Unit) {
        // Read-only shares: output will be saved to Downloads — inform the user upfront.
        if (share.readOnly) {
            za.kilowatch.ultimatefilemanager.ui.UfmDialogHelper.showConfirmation(
                context = this,
                title = getString(R.string.dialog_media_op_readonly_title),
                message = getString(R.string.dialog_media_op_readonly_msg, share.name),
                iconRes = R.drawable.ic_direction_download,
                positiveText = getString(android.R.string.ok),
                negativeText = getString(android.R.string.cancel),
                onPositive = { onProceed(false) }
            )
            return
        }
        val copyPref = za.kilowatch.ultimatefilemanager.settings.NetworkMediaProcessPreferenceManager.isCopyBeforeProcessing(this)
        if (copyPref) {
            val sizeStr = android.text.format.Formatter.formatFileSize(this, file.size)
            za.kilowatch.ultimatefilemanager.ui.UfmDialogHelper.showConfirmation(
                context = this,
                title = getString(R.string.dialog_copy_before_process_title),
                message = getString(R.string.dialog_copy_before_process_msg, file.name, sizeStr),
                iconRes = R.drawable.ic_direction_download,
                positiveText = getString(R.string.action_copy_and_proceed),
                negativeText = getString(android.R.string.cancel),
                onPositive = { onProceed(true) }
            )
        } else {
            onProceed(false)
        }
    }

    private suspend fun openNetworkInputStreamForFile(file: NetworkFile): java.io.InputStream {
        val targetShare = if (share.type == ShareType.SMB && share.isServerMode) {
            val fromShare = share.remotePath.trimStart('/').substringBefore('/')
            val resolvedShare = if (fromShare.isNotEmpty()) fromShare else currentPath.trimStart('/').substringBefore('/')
            if (resolvedShare.isNotEmpty()) share.copy(remotePath = "/$resolvedShare") else share
        } else share
        return when (targetShare.type) {
            ShareType.SMB -> SmbShareClient.openInputStream(targetShare, file.path)
            ShareType.FTP -> FtpShareClient.openInputStream(targetShare, file.path)
            ShareType.TV  -> TvShareClient.openInputStream(targetShare, file.path)
            ShareType.SFTP, ShareType.SCP -> SshShareClient.openInputStream(targetShare, file.path)
            ShareType.ONEDRIVE -> OnedriveShareClient.openInputStream(targetShare, file.path).first
            ShareType.GOOGLE_DRIVE -> GoogleDriveShareClient.openInputStream(targetShare, file.path).first
            ShareType.DROPBOX -> DropboxShareClient.openInputStream(targetShare, file.path).first
            ShareType.AWS_S3, ShareType.IDRIVE_E2 -> S3ShareClient.openInputStream(targetShare, file.path).first
            ShareType.WEBDAV                      -> WebDavShareClient.openInputStream(targetShare, file.path).first
            ShareType.NFS                         -> NfsShareClient.openInputStream(targetShare, file.path)
            ShareType.DLNA                        -> DlnaShareClient.openInputStream(targetShare, file.path)
        }
    }

    private fun launchNetworkMediaWorker(
        opType: String,
        file: NetworkFile,
        copyToLocal: Boolean,
        streamIndex: Int = -1,
        langTag: String? = null,
        universalAac: Boolean = false,
        title: String,
        iconRes: Int
    ) {
        val progress = za.kilowatch.ultimatefilemanager.media.MediaOperationProgressDialog(
            this@NetworkBrowserActivity,
            title,
            file.name,
            iconRes
        )
        progress.show()

        // For isServerMode SMB, derive the effective share name from share.remotePath or currentPath
        val effectiveShareName = if (share.type == za.kilowatch.ultimatefilemanager.network.ShareType.SMB && share.isServerMode) {
            val fromShare = share.remotePath.trimStart('/').substringBefore('/')
            if (fromShare.isNotEmpty()) fromShare else currentPath.trimStart('/').substringBefore('/')
        } else ""

        val workId = za.kilowatch.ultimatefilemanager.media.MediaOperationWorker.enqueueNetwork(
            context = this,
            opType = opType,
            shareId = share.id,
            remoteFilePath = file.path,
            remoteDir = currentPath,
            fileName = file.name,
            fileSize = file.size,
            copyToLocal = copyToLocal,
            streamIndex = streamIndex,
            langTag = langTag,
            universalAac = universalAac,
            effectiveShareName = effectiveShareName
        )

        androidx.work.WorkManager.getInstance(this).getWorkInfoByIdLiveData(workId)
            .observe(this) { workInfo ->
                if (workInfo != null) {
                    when (workInfo.state) {
                        androidx.work.WorkInfo.State.SUCCEEDED -> {
                            progress.dismiss()
                            fileAdapter.exitSelectionMode()
                            val count = workInfo.outputData.getInt(za.kilowatch.ultimatefilemanager.media.MediaOperationWorker.KEY_OUTPUT_COUNT, 1)
                            val name = workInfo.outputData.getString(za.kilowatch.ultimatefilemanager.media.MediaOperationWorker.KEY_OUTPUT_NAME)
                            val msg = when (opType) {
                                za.kilowatch.ultimatefilemanager.media.MediaOperationWorker.OP_CONVERT_TO_MP4 -> getString(R.string.convert_to_mp4_success, name ?: file.name)
                                za.kilowatch.ultimatefilemanager.media.MediaOperationWorker.OP_EXTRACT_ALL_SUBTITLES -> getString(R.string.subtitles_extracted_multiple_success, count)
                                za.kilowatch.ultimatefilemanager.media.MediaOperationWorker.OP_EXTRACT_SUBTITLES -> getString(R.string.subtitles_extracted_success) + (if (!name.isNullOrBlank()) "\n$name" else "")
                                za.kilowatch.ultimatefilemanager.media.MediaOperationWorker.OP_EXTRACT_ALL_AUDIO -> getString(R.string.audio_extracted_multiple_success, count)
                                else -> getString(R.string.audio_extracted_success) + (if (!name.isNullOrBlank()) "\n$name" else "")
                            }
                            Toast.makeText(this@NetworkBrowserActivity, msg, Toast.LENGTH_LONG).show()
                            loadDirectory()
                        }
                        androidx.work.WorkInfo.State.FAILED -> {
                            progress.dismiss()
                            val err = workInfo.outputData.getString(za.kilowatch.ultimatefilemanager.media.MediaOperationWorker.KEY_ERROR_MESSAGE)
                            Toast.makeText(this@NetworkBrowserActivity, err ?: getString(R.string.error_generic), Toast.LENGTH_SHORT).show()
                        }
                        androidx.work.WorkInfo.State.CANCELLED -> {
                            progress.dismiss()
                        }
                        else -> { /* In progress */ }
                    }
                }
            }
    }

    private fun extractSubtitlesFromNetworkVideo(file: NetworkFile) {
        checkCopyToLocalAndProceed(file) { copyToLocal ->
            val progress = za.kilowatch.ultimatefilemanager.media.MediaOperationProgressDialog(
                this@NetworkBrowserActivity,
                getString(R.string.extracting_subtitles),
                file.name,
                R.drawable.ic_subtitles
            )
            progress.show()
            lifecycleScope.launch(Dispatchers.IO) {
                try {
                    val subStreams = if (copyToLocal) {
                        val safeName = file.name.replace(Regex("[/\\\\:*?\"<>|]"), "_")
                        val cacheFile = File(cacheDir, "ufm_inspect_$safeName")
                        val inStream = openNetworkInputStreamForFile(file)
                        inStream.use { inp -> cacheFile.outputStream().use { out -> inp.copyTo(out) } }
                        val info = za.kilowatch.ultimatefilemanager.media.FFmpegMediaHelper.getMediaInfo(cacheFile)
                        cacheFile.delete()
                        info?.subtitleStreams ?: emptyList()
                    } else {
                        val mimeType = za.kilowatch.ultimatefilemanager.util.MimeTypeHelper.getOrFallback(file.name.substringAfterLast('.'))
                        val effectiveShare = if (share.type == ShareType.SMB && share.isServerMode) {
                            val fromShare = share.remotePath.trimStart('/').substringBefore('/')
                            val resolvedShare = if (fromShare.isNotEmpty()) fromShare else currentPath.trimStart('/').substringBefore('/')
                            if (resolvedShare.isNotEmpty()) share.copy(remotePath = "/$resolvedShare") else share
                        } else share
                        val streamUrl = za.kilowatch.ultimatefilemanager.network.NetworkHttpProxyServer.register(effectiveShare, file.path, mimeType, file.size)
                        val sessionUuid = streamUrl.substringAfter("127.0.0.1:").substringAfter('/').substringBefore('/')
                        val info = za.kilowatch.ultimatefilemanager.media.FFmpegMediaHelper.getMediaInfoFromPathOrUrl(streamUrl)
                        za.kilowatch.ultimatefilemanager.network.NetworkHttpProxyServer.unregister(sessionUuid)
                        info?.subtitleStreams ?: emptyList()
                    }

                    withContext(Dispatchers.Main) {
                        progress.dismiss()
                        if (subStreams.isEmpty()) {
                            Toast.makeText(this@NetworkBrowserActivity, R.string.no_subtitles_found_in_video, Toast.LENGTH_SHORT).show()
                            return@withContext
                        }

                        if (subStreams.size == 1) {
                            val stream = subStreams.first()
                            launchNetworkMediaWorker(
                                opType = za.kilowatch.ultimatefilemanager.media.MediaOperationWorker.OP_EXTRACT_SUBTITLES,
                                file = file,
                                copyToLocal = copyToLocal,
                                streamIndex = stream.index,
                                langTag = stream.lang,
                                title = getString(R.string.extracting_subtitles),
                                iconRes = R.drawable.ic_subtitles
                            )
                        } else {
                            val sheet = za.kilowatch.ultimatefilemanager.viewer.SubtitleTrackBottomSheet.newInstance(file.name, subStreams)
                            sheet.onTrackSelected = { streamIndex, langTag, extractAll ->
                                val op = if (extractAll) {
                                    za.kilowatch.ultimatefilemanager.media.MediaOperationWorker.OP_EXTRACT_ALL_SUBTITLES
                                } else {
                                    za.kilowatch.ultimatefilemanager.media.MediaOperationWorker.OP_EXTRACT_SUBTITLES
                                }
                                launchNetworkMediaWorker(
                                    opType = op,
                                    file = file,
                                    copyToLocal = copyToLocal,
                                    streamIndex = streamIndex,
                                    langTag = langTag,
                                    title = getString(R.string.extracting_subtitles),
                                    iconRes = R.drawable.ic_subtitles
                                )
                            }
                            sheet.show(supportFragmentManager, za.kilowatch.ultimatefilemanager.viewer.SubtitleTrackBottomSheet.TAG)
                        }
                    }
                } catch (e: Exception) {
                    withContext(Dispatchers.Main) {
                        progress.dismiss()
                        Toast.makeText(this@NetworkBrowserActivity, R.string.error_generic, Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
    }

    private fun extractAudioFromNetworkVideo(file: NetworkFile) {
        checkCopyToLocalAndProceed(file) { copyToLocal ->
            val progress = za.kilowatch.ultimatefilemanager.media.MediaOperationProgressDialog(
                this@NetworkBrowserActivity,
                getString(R.string.extracting_audio),
                file.name,
                R.drawable.ic_audio
            )
            progress.show()
            lifecycleScope.launch(Dispatchers.IO) {
                try {
                    val audioStreams = if (copyToLocal) {
                        val safeName = file.name.replace(Regex("[/\\\\:*?\"<>|]"), "_")
                        val cacheFile = File(cacheDir, "ufm_inspect_$safeName")
                        val inStream = openNetworkInputStreamForFile(file)
                        inStream.use { inp -> cacheFile.outputStream().use { out -> inp.copyTo(out) } }
                        val info = za.kilowatch.ultimatefilemanager.media.FFmpegMediaHelper.getMediaInfo(cacheFile)
                        cacheFile.delete()
                        info?.audioStreams ?: emptyList()
                    } else {
                        val mimeType = za.kilowatch.ultimatefilemanager.util.MimeTypeHelper.getOrFallback(file.name.substringAfterLast('.'))
                        val effectiveShare = if (share.type == ShareType.SMB && share.isServerMode) {
                            val fromShare = share.remotePath.trimStart('/').substringBefore('/')
                            val resolvedShare = if (fromShare.isNotEmpty()) fromShare else currentPath.trimStart('/').substringBefore('/')
                            if (resolvedShare.isNotEmpty()) share.copy(remotePath = "/$resolvedShare") else share
                        } else share
                        val streamUrl = za.kilowatch.ultimatefilemanager.network.NetworkHttpProxyServer.register(effectiveShare, file.path, mimeType, file.size)
                        val sessionUuid = streamUrl.substringAfter("127.0.0.1:").substringAfter('/').substringBefore('/')
                        val info = za.kilowatch.ultimatefilemanager.media.FFmpegMediaHelper.getMediaInfoFromPathOrUrl(streamUrl)
                        za.kilowatch.ultimatefilemanager.network.NetworkHttpProxyServer.unregister(sessionUuid)
                        info?.audioStreams ?: emptyList()
                    }

                    withContext(Dispatchers.Main) {
                        progress.dismiss()
                        if (audioStreams.isEmpty()) {
                            Toast.makeText(this@NetworkBrowserActivity, R.string.no_audio_found_in_video, Toast.LENGTH_SHORT).show()
                            return@withContext
                        }

                        val sheet = za.kilowatch.ultimatefilemanager.viewer.AudioTrackBottomSheet.newInstance(file.name, audioStreams)
                        sheet.onTrackSelected = { streamIndex, langTag, extractAll, universalM4a ->
                            val op = if (extractAll) {
                                za.kilowatch.ultimatefilemanager.media.MediaOperationWorker.OP_EXTRACT_ALL_AUDIO
                            } else {
                                za.kilowatch.ultimatefilemanager.media.MediaOperationWorker.OP_EXTRACT_AUDIO
                            }
                            launchNetworkMediaWorker(
                                opType = op,
                                file = file,
                                copyToLocal = copyToLocal,
                                streamIndex = streamIndex,
                                langTag = langTag,
                                universalAac = universalM4a,
                                title = getString(R.string.extracting_audio),
                                iconRes = R.drawable.ic_audio
                            )
                        }
                        sheet.show(supportFragmentManager, za.kilowatch.ultimatefilemanager.viewer.AudioTrackBottomSheet.TAG)
                    }
                } catch (e: Exception) {
                    withContext(Dispatchers.Main) {
                        progress.dismiss()
                        Toast.makeText(this@NetworkBrowserActivity, R.string.error_generic, Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
    }

    private fun convertNetworkVideoToMp4(file: NetworkFile) {
        za.kilowatch.ultimatefilemanager.ui.UfmDialogHelper.showConfirmation(
            context = this,
            title = getString(R.string.convert_to_mp4_title),
            message = getString(R.string.convert_to_mp4_confirm, file.name),
            iconRes = R.drawable.ic_convert_video,
            positiveText = getString(R.string.action_convert_to_mp4),
            negativeText = getString(android.R.string.cancel),
            onPositive = {
                checkCopyToLocalAndProceed(file) { copyToLocal ->
                    launchNetworkMediaWorker(
                        opType = za.kilowatch.ultimatefilemanager.media.MediaOperationWorker.OP_CONVERT_TO_MP4,
                        file = file,
                        copyToLocal = copyToLocal,
                        title = getString(R.string.convert_to_mp4_progress),
                        iconRes = R.drawable.ic_convert_video
                    )
                }
            }
        )
    }

    /**
     * Downloads selected image files to a local temp cache directory and launches ImageCompressActivity.
     */
    private fun downloadNetworkImagesAndCompress(files: List<NetworkFile>) {
        val snack = Snackbar.make(findViewById(R.id.main), getString(R.string.fetching_filename, files.first().name), Snackbar.LENGTH_INDEFINITE)
        snack.show()
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val tempDir = java.io.File(cacheDir, "img_compress_${System.currentTimeMillis()}")
                tempDir.mkdirs()
                val localPaths = java.util.ArrayList<String>()

                for (nf in files) {
                    val tempFile = java.io.File(tempDir, nf.name)
                    val inp = when (share.type) {
                        ShareType.SMB -> SmbShareClient.openInputStream(share, nf.path)
                        ShareType.FTP -> FtpShareClient.openInputStream(share, nf.path)
                        ShareType.TV  -> TvShareClient.openInputStream(share, nf.path)
                        ShareType.SFTP, ShareType.SCP -> SshShareClient.openInputStream(share, nf.path)
                        ShareType.ONEDRIVE -> OnedriveShareClient.openInputStream(share, nf.path).first
                        ShareType.GOOGLE_DRIVE -> GoogleDriveShareClient.openInputStream(share, nf.path).first
                        ShareType.DROPBOX -> DropboxShareClient.openInputStream(share, nf.path).first
                        ShareType.AWS_S3, ShareType.IDRIVE_E2 -> S3ShareClient.openInputStream(share, nf.path).first
                        ShareType.WEBDAV -> WebDavShareClient.openInputStream(share, nf.path).first
                        ShareType.NFS -> NfsShareClient.openInputStream(share, nf.path)
                        ShareType.DLNA -> DlnaShareClient.openInputStream(share, nf.path)
                        else -> null
                    }
                    if (inp != null) {
                        inp.use { input ->
                            java.io.FileOutputStream(tempFile).use { out -> input.copyTo(out) }
                        }
                        localPaths.add(tempFile.absolutePath)
                    }
                }

                withContext(Dispatchers.Main) {
                    snack.dismiss()
                    if (localPaths.isNotEmpty()) {
                        startActivity(android.content.Intent(this@NetworkBrowserActivity, za.kilowatch.ultimatefilemanager.viewer.ImageCompressActivity::class.java).apply {
                            putStringArrayListExtra(za.kilowatch.ultimatefilemanager.viewer.ImageCompressActivity.EXTRA_FILE_PATHS, localPaths)
                            putExtra(za.kilowatch.ultimatefilemanager.viewer.ImageCompressActivity.EXTRA_SOURCE_SHARE_ID, share.id)
                            putExtra(za.kilowatch.ultimatefilemanager.viewer.ImageCompressActivity.EXTRA_NETWORK_SHARE_ID, share.id)
                            putExtra(za.kilowatch.ultimatefilemanager.viewer.ImageCompressActivity.EXTRA_NETWORK_PATH, currentPath)
                        })
                    }
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    snack.dismiss()
                    showPremiumSnackbar(getString(R.string.compress_image_error, files.first().name, e.message ?: ""))
                }
            }
        }
    }

    /**
     * Downloads selected image files to a local temp cache directory and launches GifCreatorActivity.
     */
    fun downloadNetworkImagesAndCreateGif(files: List<NetworkFile>) {
        if (files.isEmpty()) return
        val snack = Snackbar.make(findViewById(R.id.main), getString(R.string.fetching_filename, files.first().name), Snackbar.LENGTH_INDEFINITE)
        snack.show()
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val tempDir = java.io.File(cacheDir, "gif_src_${System.currentTimeMillis()}")
                tempDir.mkdirs()
                val localPaths = java.util.ArrayList<String>()

                for (nf in files) {
                    val tempFile = java.io.File(tempDir, nf.name)
                    val inp = when (share.type) {
                        ShareType.SMB -> SmbShareClient.openInputStream(share, nf.path)
                        ShareType.FTP -> FtpShareClient.openInputStream(share, nf.path)
                        ShareType.TV  -> TvShareClient.openInputStream(share, nf.path)
                        ShareType.SFTP, ShareType.SCP -> SshShareClient.openInputStream(share, nf.path)
                        ShareType.ONEDRIVE -> OnedriveShareClient.openInputStream(share, nf.path).first
                        ShareType.GOOGLE_DRIVE -> GoogleDriveShareClient.openInputStream(share, nf.path).first
                        ShareType.DROPBOX -> DropboxShareClient.openInputStream(share, nf.path).first
                        ShareType.AWS_S3, ShareType.IDRIVE_E2 -> S3ShareClient.openInputStream(share, nf.path).first
                        ShareType.WEBDAV -> WebDavShareClient.openInputStream(share, nf.path).first
                        ShareType.NFS -> NfsShareClient.openInputStream(share, nf.path)
                        ShareType.DLNA -> DlnaShareClient.openInputStream(share, nf.path)
                        else -> null
                    }
                    if (inp != null) {
                        inp.use { input ->
                            java.io.FileOutputStream(tempFile).use { out -> input.copyTo(out) }
                        }
                        localPaths.add(tempFile.absolutePath)
                    }
                }

                withContext(Dispatchers.Main) {
                    snack.dismiss()
                    if (localPaths.isNotEmpty()) {
                        startActivity(android.content.Intent(this@NetworkBrowserActivity, za.kilowatch.ultimatefilemanager.viewer.GifCreatorActivity::class.java).apply {
                            putStringArrayListExtra(za.kilowatch.ultimatefilemanager.viewer.GifCreatorActivity.EXTRA_FILE_PATHS, localPaths)
                            putExtra(za.kilowatch.ultimatefilemanager.viewer.GifCreatorActivity.EXTRA_SOURCE_SHARE_ID, share.id)
                            putExtra(za.kilowatch.ultimatefilemanager.viewer.GifCreatorActivity.EXTRA_NETWORK_SHARE_ID, share.id)
                            putExtra(za.kilowatch.ultimatefilemanager.viewer.GifCreatorActivity.EXTRA_NETWORK_PATH, currentPath)
                        })
                    }
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    snack.dismiss()
                    showPremiumSnackbar(getString(R.string.compress_image_error, files.first().name, e.message ?: ""))
                }
            }
        }
    }

    /**
     * Downloads selected image files to a local temp cache directory and launches ExifToolsActivity.
     */
    fun downloadNetworkImagesAndLaunchExifTools(files: List<NetworkFile>) {
        if (files.isEmpty()) return
        val snack = Snackbar.make(findViewById(R.id.main), getString(R.string.fetching_filename, files.first().name), Snackbar.LENGTH_INDEFINITE)
        snack.show()
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val tempDir = java.io.File(cacheDir, "exif_src_${System.currentTimeMillis()}")
                tempDir.mkdirs()
                val localPaths = java.util.ArrayList<String>()

                for (nf in files) {
                    val tempFile = java.io.File(tempDir, nf.name)
                    val inp = when (share.type) {
                        ShareType.SMB -> SmbShareClient.openInputStream(share, nf.path)
                        ShareType.FTP -> FtpShareClient.openInputStream(share, nf.path)
                        ShareType.TV  -> TvShareClient.openInputStream(share, nf.path)
                        ShareType.SFTP, ShareType.SCP -> SshShareClient.openInputStream(share, nf.path)
                        ShareType.ONEDRIVE -> OnedriveShareClient.openInputStream(share, nf.path).first
                        ShareType.GOOGLE_DRIVE -> GoogleDriveShareClient.openInputStream(share, nf.path).first
                        ShareType.DROPBOX -> DropboxShareClient.openInputStream(share, nf.path).first
                        ShareType.AWS_S3, ShareType.IDRIVE_E2 -> S3ShareClient.openInputStream(share, nf.path).first
                        ShareType.WEBDAV -> WebDavShareClient.openInputStream(share, nf.path).first
                        ShareType.NFS -> NfsShareClient.openInputStream(share, nf.path)
                        ShareType.DLNA -> DlnaShareClient.openInputStream(share, nf.path)
                        else -> null
                    }
                    if (inp != null) {
                        inp.use { input ->
                            java.io.FileOutputStream(tempFile).use { out -> input.copyTo(out) }
                        }
                        localPaths.add(tempFile.absolutePath)
                    }
                }

                withContext(Dispatchers.Main) {
                    snack.dismiss()
                    if (localPaths.isNotEmpty()) {
                        startActivity(android.content.Intent(this@NetworkBrowserActivity, za.kilowatch.ultimatefilemanager.viewer.ExifToolsActivity::class.java).apply {
                            putStringArrayListExtra(za.kilowatch.ultimatefilemanager.viewer.ExifToolsActivity.EXTRA_FILE_PATHS, localPaths)
                        })
                    }
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    snack.dismiss()
                    showPremiumSnackbar(getString(R.string.compress_image_error, files.first().name, e.message ?: ""))
                }
            }
        }
    }

    /**
     * Downloads selected audio files to a local temp cache directory and launches MusicTaggerActivity.
     * Integrates with [za.kilowatch.ultimatefilemanager.viewer.NetworkSaveBridge] to upload modified audio tags or sync remote file renames.
     */
    fun downloadNetworkAudioAndLaunchTagger(files: List<NetworkFile>) {
        if (files.isEmpty()) return
        val snack = Snackbar.make(findViewById(R.id.main), getString(R.string.fetching_filename, files.first().name), Snackbar.LENGTH_INDEFINITE)
        snack.show()
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val tempDir = java.io.File(cacheDir, "music_tagger_${System.currentTimeMillis()}")
                tempDir.mkdirs()
                val localPaths = java.util.ArrayList<String>()
                val remotePathMap = java.util.concurrent.ConcurrentHashMap<String, String>()

                for (nf in files) {
                    val tempFile = java.io.File(tempDir, nf.name)
                    val inp = when (share.type) {
                        ShareType.SMB -> SmbShareClient.openInputStream(share, nf.path)
                        ShareType.FTP -> FtpShareClient.openInputStream(share, nf.path)
                        ShareType.TV  -> TvShareClient.openInputStream(share, nf.path)
                        ShareType.SFTP, ShareType.SCP -> SshShareClient.openInputStream(share, nf.path)
                        ShareType.ONEDRIVE -> OnedriveShareClient.openInputStream(share, nf.path).first
                        ShareType.GOOGLE_DRIVE -> GoogleDriveShareClient.openInputStream(share, nf.path).first
                        ShareType.DROPBOX -> DropboxShareClient.openInputStream(share, nf.path).first
                        ShareType.AWS_S3, ShareType.IDRIVE_E2 -> S3ShareClient.openInputStream(share, nf.path).first
                        ShareType.WEBDAV -> WebDavShareClient.openInputStream(share, nf.path).first
                        ShareType.NFS -> NfsShareClient.openInputStream(share, nf.path)
                        ShareType.DLNA -> DlnaShareClient.openInputStream(share, nf.path)
                    }
                    if (inp != null) {
                        inp.use { input ->
                            java.io.FileOutputStream(tempFile).use { out -> input.copyTo(out) }
                        }
                        localPaths.add(tempFile.absolutePath)
                        remotePathMap[tempFile.absolutePath] = nf.path
                    }
                }

                if (localPaths.isNotEmpty()) {
                    val capturedShare = share
                    za.kilowatch.ultimatefilemanager.viewer.NetworkSaveBridge.onFileSaved = { savedFile ->
                        val remotePath = remotePathMap[savedFile.absolutePath]
                        if (remotePath != null && !capturedShare.readOnly) {
                            lifecycleScope.launch(Dispatchers.IO) {
                                try {
                                    val fis = java.io.FileInputStream(savedFile)
                                    fis.use { input ->
                                        when (capturedShare.type) {
                                            ShareType.SMB -> SmbShareClient.openOutputStream(capturedShare, remotePath).use { out -> input.copyTo(out) }
                                            ShareType.FTP -> FtpShareClient.openOutputStream(capturedShare, remotePath).use { out -> input.copyTo(out) }
                                            ShareType.SFTP, ShareType.SCP -> withContext(Dispatchers.IO) { SshShareClient.openOutputStream(capturedShare, remotePath).use { out -> input.copyTo(out) } }
                                            ShareType.TV -> TvShareClient.uploadStream(capturedShare, remotePath, input, savedFile.length())
                                            ShareType.ONEDRIVE -> OnedriveShareClient.openOutputStream(capturedShare, remotePath).use { out -> input.copyTo(out) }
                                            ShareType.GOOGLE_DRIVE -> GoogleDriveShareClient.openOutputStream(capturedShare, remotePath).use { out -> input.copyTo(out) }
                                            ShareType.DROPBOX -> DropboxShareClient.openOutputStream(capturedShare, remotePath).use { out -> input.copyTo(out) }
                                            ShareType.AWS_S3, ShareType.IDRIVE_E2 -> S3ShareClient.openOutputStream(capturedShare, remotePath).use { out -> input.copyTo(out) }
                                            ShareType.WEBDAV -> WebDavShareClient.openOutputStream(capturedShare, remotePath).use { out -> input.copyTo(out) }
                                            ShareType.NFS -> withContext(Dispatchers.IO) { NfsShareClient.openOutputStream(capturedShare, remotePath).use { out -> input.copyTo(out) } }
                                            ShareType.DLNA -> throw UnsupportedOperationException("DLNA is read-only")
                                        }
                                    }
                                    za.kilowatch.ultimatefilemanager.audio.AudioCoverHelper.clearCacheForPath(remotePath)
                                    za.kilowatch.ultimatefilemanager.settings.NetworkThumbnailCacheManager(this@NetworkBrowserActivity).evictThumbnail(capturedShare.id, remotePath)
                                    withContext(Dispatchers.Main) {
                                        loadDirectory()
                                    }
                                } catch (_: Exception) { }
                            }
                        }
                    }

                    za.kilowatch.ultimatefilemanager.viewer.NetworkSaveBridge.onFileRenamed = { oldFile, newFile ->
                        val oldRemotePath = remotePathMap[oldFile.absolutePath]
                        if (oldRemotePath != null && !capturedShare.readOnly) {
                            val parent = if (oldRemotePath.contains('/')) oldRemotePath.substringBeforeLast('/') else ""
                            val newRemotePath = if (parent.isEmpty()) newFile.name else "$parent/${newFile.name}"
                            lifecycleScope.launch(Dispatchers.IO) {
                                try {
                                    when (capturedShare.type) {
                                        ShareType.SMB -> SmbShareClient.rename(capturedShare, oldRemotePath, newRemotePath)
                                        ShareType.FTP -> FtpShareClient.rename(capturedShare, oldRemotePath, newRemotePath)
                                        ShareType.TV  -> TvShareClient.rename(capturedShare, oldRemotePath, newRemotePath)
                                        ShareType.SFTP, ShareType.SCP -> SshShareClient.rename(capturedShare, oldRemotePath, newRemotePath)
                                        ShareType.ONEDRIVE -> OnedriveShareClient.rename(capturedShare, oldRemotePath, newRemotePath)
                                        ShareType.GOOGLE_DRIVE -> GoogleDriveShareClient.rename(capturedShare, oldRemotePath, newRemotePath)
                                        ShareType.DROPBOX -> DropboxShareClient.rename(capturedShare, oldRemotePath, newRemotePath)
                                        ShareType.AWS_S3, ShareType.IDRIVE_E2 -> S3ShareClient.rename(capturedShare, oldRemotePath, newRemotePath)
                                        ShareType.WEBDAV -> WebDavShareClient.rename(capturedShare, oldRemotePath, newRemotePath, false)
                                        ShareType.NFS -> NfsShareClient.rename(capturedShare, oldRemotePath, newRemotePath)
                                        ShareType.DLNA -> throw UnsupportedOperationException("DLNA is read-only")
                                    }
                                    remotePathMap.remove(oldFile.absolutePath)
                                    remotePathMap[newFile.absolutePath] = newRemotePath
                                    withContext(Dispatchers.Main) {
                                        loadDirectory()
                                    }
                                } catch (_: Exception) { }
                            }
                        }
                    }
                }

                withContext(Dispatchers.Main) {
                    snack.dismiss()
                    if (localPaths.isNotEmpty()) {
                        startActivity(android.content.Intent(this@NetworkBrowserActivity, za.kilowatch.ultimatefilemanager.viewer.MusicTaggerActivity::class.java).apply {
                            putStringArrayListExtra(za.kilowatch.ultimatefilemanager.viewer.MusicTaggerActivity.EXTRA_FILE_PATHS, localPaths)
                        })
                    }
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    snack.dismiss()
                    showPremiumSnackbar(getString(R.string.music_tag_save_error, e.message ?: ""))
                }
            }
        }
    }

    private fun setNetworkWallpaper(networkFile: NetworkFile, flag: Int) {
        za.kilowatch.ultimatefilemanager.util.WallpaperHelper.showConfirmDialog(
            this,
            networkFile.name,
            flag
        ) {
            val snack = Snackbar.make(findViewById(R.id.main), getString(R.string.fetching_filename, networkFile.name), Snackbar.LENGTH_INDEFINITE)
            snack.show()
            lifecycleScope.launch(Dispatchers.IO) {
                var tempFile: java.io.File? = null
                var success = false
                try {
                    val tempDir = java.io.File(cacheDir, "wallpaper_temp")
                    tempDir.mkdirs()
                    tempFile = java.io.File(tempDir, "${System.currentTimeMillis()}_${networkFile.name}")
                    val inp = when (share.type) {
                        ShareType.SMB -> SmbShareClient.openInputStream(share, networkFile.path)
                        ShareType.FTP -> FtpShareClient.openInputStream(share, networkFile.path)
                        ShareType.TV  -> TvShareClient.openInputStream(share, networkFile.path)
                        ShareType.SFTP, ShareType.SCP -> SshShareClient.openInputStream(share, networkFile.path)
                        ShareType.ONEDRIVE -> OnedriveShareClient.openInputStream(share, networkFile.path).first
                        ShareType.GOOGLE_DRIVE -> GoogleDriveShareClient.openInputStream(share, networkFile.path).first
                        ShareType.DROPBOX -> DropboxShareClient.openInputStream(share, networkFile.path).first
                        ShareType.AWS_S3, ShareType.IDRIVE_E2 -> S3ShareClient.openInputStream(share, networkFile.path).first
                        ShareType.WEBDAV -> WebDavShareClient.openInputStream(share, networkFile.path).first
                        ShareType.NFS -> NfsShareClient.openInputStream(share, networkFile.path)
                        ShareType.DLNA -> DlnaShareClient.openInputStream(share, networkFile.path)
                        else -> null
                    }
                    if (inp != null) {
                        inp.use { input ->
                            java.io.FileOutputStream(tempFile).use { output -> input.copyTo(output) }
                        }
                        success = za.kilowatch.ultimatefilemanager.util.WallpaperHelper.setWallpaper(this@NetworkBrowserActivity, tempFile, flag)
                    }
                } catch (e: Exception) {
                    e.printStackTrace()
                } finally {
                    tempFile?.delete()
                }

                withContext(Dispatchers.Main) {
                    snack.dismiss()
                    fileAdapter.exitSelectionMode()
                    val isHome = flag == android.app.WallpaperManager.FLAG_SYSTEM
                    val msgRes = if (success) {
                        if (isHome) R.string.toast_wallpaper_set_home_success else R.string.toast_wallpaper_set_lock_success
                    } else {
                        R.string.toast_wallpaper_set_failed
                    }
                    showPremiumSnackbar(getString(msgRes))
                }
            }
        }
    }

    private fun setNetworkSystemSound(networkFile: NetworkFile, type: Int) {
        za.kilowatch.ultimatefilemanager.util.RingtoneHelper.showConfirmDialog(
            this,
            networkFile.name,
            type
        ) {
            if (!za.kilowatch.ultimatefilemanager.util.RingtoneHelper.canWriteSettings(this@NetworkBrowserActivity)) {
                showPremiumSnackbar(getString(R.string.toast_sound_permission_required))
                za.kilowatch.ultimatefilemanager.util.RingtoneHelper.requestWriteSettings(this@NetworkBrowserActivity)
                return@showConfirmDialog
            }
            val snack = Snackbar.make(findViewById(R.id.main), getString(R.string.fetching_filename, networkFile.name), Snackbar.LENGTH_INDEFINITE)
            snack.show()
            lifecycleScope.launch(Dispatchers.IO) {
                var tempFile: java.io.File? = null
                var success = false
                try {
                    val tempDir = java.io.File(cacheDir, "ringtone_temp")
                    tempDir.mkdirs()
                    tempFile = java.io.File(tempDir, "${System.currentTimeMillis()}_${networkFile.name}")
                    val inp = when (share.type) {
                        ShareType.SMB -> SmbShareClient.openInputStream(share, networkFile.path)
                        ShareType.FTP -> FtpShareClient.openInputStream(share, networkFile.path)
                        ShareType.TV  -> TvShareClient.openInputStream(share, networkFile.path)
                        ShareType.SFTP, ShareType.SCP -> SshShareClient.openInputStream(share, networkFile.path)
                        ShareType.ONEDRIVE -> OnedriveShareClient.openInputStream(share, networkFile.path).first
                        ShareType.GOOGLE_DRIVE -> GoogleDriveShareClient.openInputStream(share, networkFile.path).first
                        ShareType.DROPBOX -> DropboxShareClient.openInputStream(share, networkFile.path).first
                        ShareType.AWS_S3, ShareType.IDRIVE_E2 -> S3ShareClient.openInputStream(share, networkFile.path).first
                        ShareType.WEBDAV -> WebDavShareClient.openInputStream(share, networkFile.path).first
                        ShareType.NFS -> NfsShareClient.openInputStream(share, networkFile.path)
                        ShareType.DLNA -> DlnaShareClient.openInputStream(share, networkFile.path)
                        else -> null
                    }
                    if (inp != null) {
                        inp.use { input ->
                            java.io.FileOutputStream(tempFile).use { output -> input.copyTo(output) }
                        }
                        success = za.kilowatch.ultimatefilemanager.util.RingtoneHelper.setAsSystemSound(this@NetworkBrowserActivity, tempFile, type)
                    }
                } catch (e: Exception) {
                    e.printStackTrace()
                } finally {
                    tempFile?.delete()
                }

                withContext(Dispatchers.Main) {
                    snack.dismiss()
                    fileAdapter.exitSelectionMode()
                    val msgRes = if (success) {
                        when (type) {
                            android.media.RingtoneManager.TYPE_RINGTONE -> R.string.toast_ringtone_set_success
                            android.media.RingtoneManager.TYPE_NOTIFICATION -> R.string.toast_notification_set_success
                            android.media.RingtoneManager.TYPE_ALARM -> R.string.toast_alarm_set_success
                            else -> R.string.toast_ringtone_set_success
                        }
                    } else {
                        R.string.toast_sound_set_failed
                    }
                    showPremiumSnackbar(getString(msgRes))
                }
            }
        }
    }

    /**
     * Downloads an SMB/FTP file to the local cache and returns the path to the Caller.
     */
    private fun downloadAndReturnFile(file: NetworkFile) {
        val snack = Snackbar.make(findViewById(R.id.main), getString(R.string.fetching_filename, file.name), Snackbar.LENGTH_INDEFINITE)
        snack.show()
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val tempDir = java.io.File(cacheDir, "unified_picker")
                tempDir.mkdirs()
                val tempFile = za.kilowatch.ultimatefilemanager.tools.common.ToolFileStagingHelper.uniqueFile(tempDir, file.name)
                
                val inp = when (share.type) {
                    ShareType.SMB -> SmbShareClient.openInputStream(share, file.path)
                    ShareType.FTP -> FtpShareClient.openInputStream(share, file.path)
                    ShareType.TV  -> TvShareClient.openInputStream(share, file.path)
                            ShareType.SFTP, ShareType.SCP -> SshShareClient.openInputStream(share, file.path)
                            ShareType.ONEDRIVE -> OnedriveShareClient.openInputStream(share, file.path).first
                            ShareType.GOOGLE_DRIVE -> GoogleDriveShareClient.openInputStream(share, file.path).first
                            ShareType.DROPBOX -> DropboxShareClient.openInputStream(share, file.path).first
                    ShareType.AWS_S3, ShareType.IDRIVE_E2 -> S3ShareClient.openInputStream(share, file.path).first
                    ShareType.WEBDAV                      -> WebDavShareClient.openInputStream(share, file.path).first
                    ShareType.NFS                         -> NfsShareClient.openInputStream(share, file.path)
                    ShareType.DLNA                        -> DlnaShareClient.openInputStream(share, file.path)
                }

                inp.use { input ->
                    java.io.FileOutputStream(tempFile).use { out ->
                        input.copyTo(out)
                    }
                }
                
                withContext(Dispatchers.Main) {
                    snack.dismiss()
                    val resultIntent = android.content.Intent().apply {
                        putExtra(FileBrowserActivity.RESULT_SELECTED_PATH, tempFile.absolutePath)
                    }
                    setResult(RESULT_OK, resultIntent)
                    finish()
                }
            } catch(e: Exception) {
                withContext(Dispatchers.Main) {
                    snack.dismiss()
                    showPremiumSnackbar(getString(R.string.failed_to_download_file_emessage, e.message ?: "Unknown error"))
                }
            }
        }
    }

    private fun downloadAndReturnFiles(selected: List<Pair<NetworkShare, NetworkFile>>) {
        if (selected.isEmpty() || isMultiDownloading) return
        isMultiDownloading = true
        fabPaste.isEnabled = false
        val total = selected.size
        val snack = Snackbar.make(
            findViewById(R.id.main),
            getString(R.string.tool_picker_downloading_files, 1, total),
            Snackbar.LENGTH_INDEFINITE
        )
        snack.show()
        lifecycleScope.launch(Dispatchers.IO) {
            val downloaded = ArrayList<String>(total)
            try {
                val tempDir = java.io.File(cacheDir, "unified_picker")
                tempDir.mkdirs()
                selected.forEachIndexed { index, (itemShare, file) ->
                    withContext(Dispatchers.Main) {
                        snack.setText(getString(R.string.tool_picker_downloading_files, index + 1, total))
                    }
                    val tempFile = za.kilowatch.ultimatefilemanager.tools.common.ToolFileStagingHelper
                        .uniqueFile(tempDir, file.name)
                    val inp = when (itemShare.type) {
                        ShareType.SMB -> SmbShareClient.openInputStream(itemShare, file.path)
                        ShareType.FTP -> FtpShareClient.openInputStream(itemShare, file.path)
                        ShareType.TV -> TvShareClient.openInputStream(itemShare, file.path)
                        ShareType.SFTP, ShareType.SCP -> SshShareClient.openInputStream(itemShare, file.path)
                        ShareType.ONEDRIVE -> OnedriveShareClient.openInputStream(itemShare, file.path).first
                        ShareType.GOOGLE_DRIVE -> GoogleDriveShareClient.openInputStream(itemShare, file.path).first
                        ShareType.DROPBOX -> DropboxShareClient.openInputStream(itemShare, file.path).first
                        ShareType.AWS_S3, ShareType.IDRIVE_E2 -> S3ShareClient.openInputStream(itemShare, file.path).first
                        ShareType.WEBDAV -> WebDavShareClient.openInputStream(itemShare, file.path).first
                        ShareType.NFS -> NfsShareClient.openInputStream(itemShare, file.path)
                        ShareType.DLNA -> DlnaShareClient.openInputStream(itemShare, file.path)
                    }
                    inp.use { input ->
                        java.io.FileOutputStream(tempFile).use { out ->
                            input.copyTo(out)
                        }
                    }
                    downloaded.add(tempFile.absolutePath)
                }
                withContext(Dispatchers.Main) {
                    snack.dismiss()
                    val resultIntent = android.content.Intent().apply {
                        putStringArrayListExtra(FileBrowserActivity.RESULT_SELECTED_PATHS, downloaded)
                    }
                    setResult(RESULT_OK, resultIntent)
                    finish()
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                downloaded.forEach { path -> runCatching { java.io.File(path).delete() } }
                throw e
            } catch (e: Exception) {
                downloaded.forEach { path -> runCatching { java.io.File(path).delete() } }
                withContext(Dispatchers.Main) {
                    isMultiDownloading = false
                    fabPaste.isEnabled = true
                    snack.dismiss()
                    showPremiumSnackbar(getString(R.string.failed_to_download_file_emessage, e.message ?: "Unknown error"))
                }
            }
        }
    }

    // ── Sideload APK / XAPK ──────────────────────────────────────────────────

    /**
     * Shows a user-friendly instruction guide dialog before launching
     * the file picker to choose an APK or XAPK package.
     */
    private fun launchFilePicker(extensions: String) {
        val isXapk = extensions.contains("xapk")
        val dialogView = layoutInflater.inflate(R.layout.dialog_sideload_guide, null)
        val tvTitle = dialogView.findViewById<TextView>(R.id.tvSideloadTitle)
        val tvDesc = dialogView.findViewById<TextView>(R.id.tvSideloadDesc)
        val tvStep1 = dialogView.findViewById<TextView>(R.id.tvSideloadStep1)
        val btnProceed = dialogView.findViewById<View>(R.id.btnProceed)
        val btnCancel = dialogView.findViewById<View>(R.id.btnCancel)

        if (isXapk) {
            tvTitle?.text = getString(R.string.sideload_xapk)
            tvDesc?.text = getString(R.string.sideload_dialog_desc_xapk)
            tvStep1?.text = getString(R.string.sideload_step_1_xapk)
        } else {
            tvTitle?.text = getString(R.string.sideload_apk)
            tvDesc?.text = getString(R.string.sideload_dialog_desc_apk)
            tvStep1?.text = getString(R.string.sideload_step_1_apk)
        }

        val dialog = MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(dialogView)
            .create()
        dialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))

        btnProceed?.setOnClickListener {
            dialog.dismiss()
            pendingSideloadType = extensions.split(",").first().trim() // "apk" or "xapk"

            val intent = android.content.Intent(this, za.kilowatch.ultimatefilemanager.storage.StorageBrowserActivity::class.java).apply {
                putExtra(FileBrowserActivity.EXTRA_PICKER_MODE, true)
                putExtra(FileBrowserActivity.EXTRA_PICKER_EXTENSIONS, extensions)
            }
            sideloadPickerLauncher.launch(intent)
        }

        btnCancel?.setOnClickListener {
            dialog.dismiss()
        }

        dialog.show()
    }

    /**
     * Performs the full sideload flow:
     * 1. Upload the local file to the TV's ufm-temp directory.
     * 2. Trigger the appropriate install endpoint.
     * 3. Show progress & results via Snackbar.
     */
    private fun performSideloadInstall(localFile: File, type: String) {
        val snack = Snackbar.make(
            findViewById(R.id.main),
            getString(R.string.uploading_localfilename_to_tv, localFile.name),
            Snackbar.LENGTH_INDEFINITE
        )
        snack.show()

        lifecycleScope.launch(Dispatchers.IO) {
            try {
                // 1. Ensure remote temp directory exists
                val tempDir = "%CACHE%/ufm-temp"
                runCatching { TvShareClient.mkdir(share, tempDir) }

                // 2. Upload file to TV temp
                val remotePath = "$tempDir/${localFile.name}"
                localFile.inputStream().use { inp ->
                    TvShareClient.uploadStream(share, remotePath, inp, localFile.length())
                }

                withContext(Dispatchers.Main) {
                    snack.setText(getString(R.string.installing_localfilename_on_tv, localFile.name))
                }

                // 3. Trigger install
                if (type == "apk") {
                    TvShareClient.installApk(share, remotePath)
                    withContext(Dispatchers.Main) {
                        snack.dismiss()
                        showPremiumSnackbar(getString(R.string.apk_install_triggered_on_tv))
                    }
                } else {
                                val useTmp = share.type != ShareType.AWS_S3 && share.type != ShareType.IDRIVE_E2 && share.type != ShareType.WEBDAV && share.type != ShareType.NFS
                    // XAPK — start job and poll status
                    val jobId = TvShareClient.installXapk(share, remotePath)
                    if (jobId.isEmpty()) {
                        withContext(Dispatchers.Main) {
                            snack.dismiss()
                            showPremiumSnackbar(getString(R.string.failed_to_start_xapk_install_on_tv))
                        }
                        return@launch
                    }

                    // Poll status
                    var done = false
                    while (!done) {
                        kotlinx.coroutines.delay(1000)
                        val status = TvShareClient.getXapkInstallStatus(share, jobId)
                        val state = status.optString("status", "")
                        val current = status.optInt("current", 0)
                        val total = status.optInt("total", 0)
                        val currentFile = status.optString("currentFile", "")

                        when (state) {
                            "extracting" -> {
                                withContext(Dispatchers.Main) {
                                    snack.setText(getString(R.string.extracting_currentfile_currenttotal, currentFile, current, total))
                                }
                            }
                            "installing" -> {
                                withContext(Dispatchers.Main) {
                                    snack.setText(getString(R.string.installing_split_apks_on_tv))
                                }
                            }
                            "awaiting_os" -> {
                                withContext(Dispatchers.Main) {
                                    snack.dismiss()
                                    showPremiumSnackbar(getString(R.string.xapk_install_triggered_on_tv_check_the_tv_screen))
                                }
                                done = true
                            }
                            "error" -> {
                                val error = status.optString("error", "Unknown error")
                                withContext(Dispatchers.Main) {
                                    snack.dismiss()
                                    showPremiumSnackbar(getString(R.string.xapk_install_failed_error, error))
                                }
                                done = true
                            }
                            else -> {
                                done = true
                                withContext(Dispatchers.Main) {
                                    snack.dismiss()
                                    showPremiumSnackbar(getString(R.string.xapk_install_status_state, state))
                                }
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                android.util.Log.e("NetworkBrowser", "Sideload install failed", e)
                withContext(Dispatchers.Main) {
                    snack.dismiss()
                    showPremiumSnackbar(getString(R.string.sideload_failed_emessage, e.message ?: "Unknown error"))
                }
            }
        }
    }


    // ── TV Screenshot ─────────────────────────────────────────────────────────

    private var screenshotJob: kotlinx.coroutines.Job? = null

    private fun getUseRemoteLabel(): String {
        val deviceId = intent.getStringExtra(EXTRA_PAIRED_DEVICE_ID) ?: ""
        val enabled = RemoteTransportPrefs(this).isRemoteEnabled(deviceId)
        return getString(if (enabled) R.string.use_remote_enabled else R.string.use_remote_disabled)
    }

    private fun getUseRemoteIcon(): Int {
        return R.drawable.ic_tv_remote
    }

    private fun showRestrictedFeatureGuidanceDialog() {
        za.kilowatch.ultimatefilemanager.ui.UfmDialogHelper.showConfirmation(
            context = this,
            title = getString(R.string.restricted_feature_dialog_title),
            message = getString(R.string.restricted_feature_dialog_desc),
            iconRes = R.drawable.ic_warning,
            positiveText = getString(R.string.btn_open_settings),
            negativeText = getString(R.string.cancel),
            onPositive = {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    try {
                        val intent = Intent(
                            android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                            Uri.parse("package:$packageName")
                        )
                        startActivity(intent)
                    } catch (_: Exception) {
                        try {
                            val intent = Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))
                            startActivity(intent)
                        } catch (_: Exception) {}
                    }
                }
            }
        )
    }

    private fun performTvScreenshot() {
        if (!isTv && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && !android.os.Environment.isExternalStorageManager()) {
            showRestrictedFeatureGuidanceDialog()
            return
        }
        // First check if ADB is enabled on the TV via HTTP
        lifecycleScope.launch {
            val adbEnabled = withContext(Dispatchers.IO) {
                TvShareClient.isAdbEnabled(share)
            }
            android.util.Log.d("GoRoScreen", "performTvScreenshot() adbEnabled=$adbEnabled")

            if (!adbEnabled) {
                // Show dialog prompting user to enable USB debugging
                showEnableAdbDialog()
            } else {
                // ADB is enabled — proceed with screenshot
                startAdbScreenshot()
            }
        }
    }

    private fun showEnableAdbDialog() {
        val dialogView = layoutInflater.inflate(R.layout.dialog_enable_adb, null)
        val dialog = MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(dialogView)
            .create()
        dialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))
        dialogView.findViewById<View>(R.id.btnDone)?.setOnClickListener {
            dialog.dismiss()
        }
        dialog.show()
    }

    private fun startAdbScreenshot() {
        val adbManager = AdbManager.getInstance(this)

        val dialogView = layoutInflater.inflate(R.layout.dialog_screenshot_progress, null)
        val tvStatus = dialogView.findViewById<TextView>(R.id.tvScreenshotStatus)
        val btnCancel = dialogView.findViewById<View>(R.id.btnCancelCapture)

        val dialog = MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(dialogView)
            .setCancelable(false)
            .create()
        dialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))

        btnCancel?.setOnClickListener {
            screenshotJob?.cancel()
            adbManager.disconnectExplicit()
            dialog.dismiss()
        }
        dialog.show()

        val host = share.host
        val port = 5555
        android.util.Log.d("GoRoScreen", "startAdbScreenshot() connecting to $host:$port")

        screenshotJob = lifecycleScope.launch {
            try {
                // 1. Connect via ADB
                val connected = adbManager.connect(host, port)
                if (!connected) {
                    dialog.dismiss()
                    val reason = adbManager.lastError ?: ""
                    showPremiumSnackbar(getString(R.string.adb_connection_denied_or_failed) + " ($host:$port) $reason")
                    return@launch
                }

                withContext(Dispatchers.Main) {
                    tvStatus?.setText(R.string.connected_capturing_screen)
                }

                // 2. Run screencap via ADB exec (shell user has framebuffer access)
                val pngBytes = withContext(Dispatchers.IO) {
                    android.util.Log.d("GoRoScreen", "startAdbScreenshot() opening exec:screencap -p")
                    val stream = adbManager.openExec("screencap -p")
                    if (stream == null) {
                        android.util.Log.e("GoRoScreen", "startAdbScreenshot() openExec returned null")
                        null
                    } else {
                        val baos = java.io.ByteArrayOutputStream()
                        try {
                            val inputStream = stream.openInputStream()
                            val buffer = ByteArray(8192)
                            var bytesRead: Int
                            while (inputStream.read(buffer).also { bytesRead = it } != -1) {
                                baos.write(buffer, 0, bytesRead)
                            }
                        } catch (e: Exception) {
                            // Stream closed = command finished, which is expected
                            android.util.Log.d("GoRoScreen", "startAdbScreenshot() stream ended: ${e.message}")
                        }
                        android.util.Log.d("GoRoScreen", "startAdbScreenshot() captured ${baos.size()} bytes")
                        if (baos.size() > 0) baos.toByteArray() else null
                    }
                }

                // 3. Disconnect ADB immediately — we only needed it for the screenshot
                withContext(Dispatchers.IO) {
                    adbManager.disconnectExplicit()
                }

                if (pngBytes == null || pngBytes.isEmpty()) {
                    dialog.dismiss()
                    showPremiumSnackbar(getString(R.string.screenshot_failed_no_data_received))
                    return@launch
                }

                // 4. Save to Pictures/Screenshots/
                withContext(Dispatchers.Main) {
                    tvStatus?.setText(R.string.saving_screenshot)
                }

                val savedFileName = withContext(Dispatchers.IO) {
                    val screenshotsDir = File(
                        android.os.Environment.getExternalStoragePublicDirectory(
                            android.os.Environment.DIRECTORY_PICTURES
                        ),
                        "Screenshots"
                    )
                    if (!screenshotsDir.exists()) screenshotsDir.mkdirs()

                    val timestamp = java.text.SimpleDateFormat(
                        "yyyyMMdd_HHmmss", java.util.Locale.US
                    ).format(java.util.Date())
                    val fileName = "TV_Screenshot_$timestamp.png"
                    val outputFile = File(screenshotsDir, fileName)

                    FileOutputStream(outputFile).use { out ->
                        out.write(pngBytes)
                    }

                    // Notify MediaStore so it appears in gallery
                    val values = android.content.ContentValues().apply {
                        put(android.provider.MediaStore.Images.Media.DISPLAY_NAME, fileName)
                        put(android.provider.MediaStore.Images.Media.MIME_TYPE, "image/png")
                        put(android.provider.MediaStore.Images.Media.DATA, outputFile.absolutePath)
                    }
                    contentResolver.insert(
                        android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                        values
                    )
                    android.util.Log.d("GoRoScreen", "startAdbScreenshot() saved: ${outputFile.absolutePath} (${pngBytes.size} bytes)")
                    fileName
                }

                dialog.dismiss()
                showPremiumSnackbar(getString(R.string.screenshot_saved_savedfilename, savedFileName))

            } catch (e: kotlinx.coroutines.CancellationException) {
                android.util.Log.d("GoRoScreen", "startAdbScreenshot() cancelled")
                withContext(kotlinx.coroutines.NonCancellable) {
                    adbManager.disconnectExplicit()
                }
                dialog.dismiss()
            } catch (e: Exception) {
                android.util.Log.e("GoRoScreen", "startAdbScreenshot() error: ${e.message}", e)
                withContext(Dispatchers.IO) { adbManager.disconnectExplicit() }
                dialog.dismiss()
                showPremiumSnackbar(getString(R.string.screenshot_failed_emessage, e.message ?: "Unknown error"))
            }
        }
    }

    // ── TV Screen Record ───────────────────────────────────────────────────────

    private fun performTvRecordScreen() {
        if (!isTv && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && !android.os.Environment.isExternalStorageManager()) {
            showRestrictedFeatureGuidanceDialog()
            return
        }
        lifecycleScope.launch {
            val adbEnabled = withContext(Dispatchers.IO) {
                TvShareClient.isAdbEnabled(share)
            }
            android.util.Log.d("GoRoScreen", "performTvRecordScreen() adbEnabled=$adbEnabled")

            if (!adbEnabled) {
                showEnableAdbDialog()
            } else {
                showScreenRecordingDialog()
            }
        }
    }

    private fun showScreenRecordingDialog() {
        val adbManager = AdbManager.getInstance(this)
        val sheetView = layoutInflater.inflate(R.layout.bottom_sheet_record_screen, null)
        val bottomSheet = com.google.android.material.bottomsheet.BottomSheetDialog(this).apply {
            setContentView(sheetView)
            setCancelable(false)
        }
        bottomSheet.window?.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)?.background =
            android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT)

        val cardMicToggle = sheetView.findViewById<View>(R.id.cardMicToggle)
        val imgMicIcon = sheetView.findViewById<ImageView>(R.id.imgMicIcon)
        val tvMicDesc = sheetView.findViewById<TextView>(R.id.tvMicDesc)
        val switchMicAudio = sheetView.findViewById<com.google.android.material.materialswitch.MaterialSwitch>(R.id.switchMicAudio)

        val layoutConfigContainer = sheetView.findViewById<View>(R.id.layoutConfigContainer)
        val cardActiveRecording = sheetView.findViewById<View>(R.id.cardActiveRecording)
        val tvCountdownClock = sheetView.findViewById<TextView>(R.id.tvCountdownClock)
        val tvRecordingStatusDetail = sheetView.findViewById<TextView>(R.id.tvRecordingStatusDetail)

        val chip1Min = sheetView.findViewById<TextView>(R.id.chip1Min)
        val chip3Min = sheetView.findViewById<TextView>(R.id.chip3Min)
        val chip5Min = sheetView.findViewById<TextView>(R.id.chip5Min)
        val chip10Min = sheetView.findViewById<TextView>(R.id.chip10Min)

        val btnExit = sheetView.findViewById<com.google.android.material.button.MaterialButton>(R.id.btnExit)
        val btnStartStop = sheetView.findViewById<com.google.android.material.button.MaterialButton>(R.id.btnStartStop)

        var isAudioEnabled = true
        fun updateMicUI() {
            if (isAudioEnabled) {
                imgMicIcon.setImageResource(R.drawable.ic_mic)
                val accent = DefaultIconColorManager.getMobileIconTint(this@NetworkBrowserActivity)
                imgMicIcon.imageTintList = android.content.res.ColorStateList.valueOf(accent)
                tvMicDesc.text = getString(R.string.record_screen_audio_enabled)
                switchMicAudio.isChecked = true
            } else {
                imgMicIcon.setImageResource(R.drawable.ic_mic_off)
                imgMicIcon.imageTintList = android.content.res.ColorStateList.valueOf(getColor(R.color.mobile_text_secondary))
                tvMicDesc.text = getString(R.string.record_screen_audio_disabled)
                switchMicAudio.isChecked = false
            }
        }

        cardMicToggle.setOnClickListener {
            isAudioEnabled = !isAudioEnabled
            updateMicUI()
        }
        switchMicAudio.setOnCheckedChangeListener { _, isChecked ->
            if (isAudioEnabled != isChecked) {
                isAudioEnabled = isChecked
                updateMicUI()
            }
        }

        var selectedDurationSeconds = 180
        fun selectDurationChip(selectedChip: TextView, duration: Int) {
            selectedDurationSeconds = duration
            val chips = listOf(chip1Min, chip3Min, chip5Min, chip10Min)
            for (c in chips) {
                if (c == selectedChip) {
                    c.setBackgroundResource(R.drawable.bg_chip_selected)
                    c.setTextColor(getColor(R.color.white))
                    c.setTypeface(null, android.graphics.Typeface.BOLD)
                } else {
                    c.setBackgroundResource(R.drawable.bg_chip_unselected)
                    c.setTextColor(getColor(R.color.mobile_text_primary))
                    c.setTypeface(null, android.graphics.Typeface.NORMAL)
                }
            }
        }

        // Pre-select 3 Min by default
        selectDurationChip(chip3Min, 180)

        chip1Min.setOnClickListener { selectDurationChip(chip1Min, 60) }
        chip3Min.setOnClickListener { selectDurationChip(chip3Min, 180) }
        chip5Min.setOnClickListener { selectDurationChip(chip5Min, 300) }
        chip10Min.setOnClickListener { selectDurationChip(chip10Min, 600) }

        var isRecording = false
        var isStopping = false
        var recordingExecJob: kotlinx.coroutines.Job? = null
        var timerJob: kotlinx.coroutines.Job? = null
        var screenRecordPid: Int? = null

        fun stopAndSaveRecording(userInitiated: Boolean) {
            if (isStopping) return
            isStopping = true
            isRecording = false
            timerJob?.cancel()

            btnStartStop.isEnabled = false
            btnStartStop.text = getString(R.string.record_screen_stop)
            tvRecordingStatusDetail.text = getString(R.string.record_screen_saving)

            lifecycleScope.launch {
                var savedFile: File? = null
                try {
                    if (userInitiated) {
                        screenRecordPid?.let { pid ->
                            withContext(Dispatchers.IO) {
                                try {
                                    adbManager.sendShellCommandSync("kill -2 $pid")
                                } catch (e: Exception) {
                                    android.util.Log.w("GoRoScreen", "kill -2 $pid failed: ${e.message}")
                                }
                            }
                        }
                        delay(2000)
                    }

                    // Wait for the recording coroutine to finish
                    try {
                        kotlinx.coroutines.withTimeout(10_000L) {
                            recordingExecJob?.join()
                        }
                    } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
                        android.util.Log.e("GoRoScreen", "screenrecord did not exit within 10s, force-cancelling")
                        recordingExecJob?.cancel()
                    }

                    savedFile = pullRecordingFile(adbManager) { pct ->
                        android.os.Handler(android.os.Looper.getMainLooper()).post {
                            tvRecordingStatusDetail.text = getString(R.string.record_screen_saving) + " $pct%"
                        }
                    }

                    withContext(Dispatchers.IO) {
                        adbManager.sendShellCommandSync("rm -f /data/local/tmp/ufm_record.mp4")
                        adbManager.disconnectExplicit()
                    }

                } catch (e: kotlinx.coroutines.CancellationException) {
                    withContext(kotlinx.coroutines.NonCancellable) {
                        adbManager.disconnectExplicit()
                    }
                } catch (e: Exception) {
                    android.util.Log.e("GoRoScreen", "stopAndSaveRecording error: ${e.message}", e)
                    withContext(Dispatchers.IO) { adbManager.disconnectExplicit() }
                } finally {
                    withContext(Dispatchers.Main) {
                        if (bottomSheet.isShowing) {
                            bottomSheet.dismiss()
                        }
                        if (savedFile != null && savedFile.length() > 0) {
                            showPremiumSnackbar(getString(R.string.record_screen_saved, "Movies/Recordings/${savedFile.name}"))
                        } else {
                            showPremiumSnackbar(getString(R.string.record_screen_failed, "No video data received"))
                        }
                    }
                }
            }
        }

        btnExit.setOnClickListener {
            if (!isRecording && !isStopping) {
                lifecycleScope.launch(Dispatchers.IO) {
                    adbManager.disconnectExplicit()
                }
                bottomSheet.dismiss()
            }
        }

        btnStartStop.setOnClickListener {
            if (!isRecording && !isStopping) {
                btnStartStop.isEnabled = false
                btnStartStop.text = getString(R.string.adb_terminal_status_connecting)

                lifecycleScope.launch {
                    val host = share.host
                    val port = 5555
                    val connected = withContext(Dispatchers.IO) {
                        adbManager.connect(host, port)
                    }

                    if (!connected) {
                        btnStartStop.isEnabled = true
                        btnStartStop.text = getString(R.string.record_screen_start)
                        val reason = adbManager.lastError ?: ""
                        showPremiumSnackbar(getString(R.string.adb_connection_denied_or_failed) + " ($host:$port) $reason")
                        return@launch
                    }

                    isRecording = true
                    btnStartStop.isEnabled = true
                    layoutConfigContainer.visibility = View.GONE
                    cardActiveRecording.visibility = View.VISIBLE
                    btnExit.visibility = View.GONE

                    btnStartStop.text = getString(R.string.record_screen_stop)
                    btnStartStop.setIconResource(R.drawable.ic_stop)
                    btnStartStop.backgroundTintList = android.content.res.ColorStateList.valueOf(0xFFD32F2F.toInt())

                    // Clean slate: best-effort cleanup of stale screenrecord processes
                    withContext(Dispatchers.IO) {
                        try { adbManager.sendShellCommandSync("pkill -2 -f screenrecord") } catch (_: Exception) {}
                        try { adbManager.sendShellCommandSync("rm -f /data/local/tmp/ufm_record.mp4") } catch (_: Exception) {}
                    }
                    delay(300)

                    // Reset PID before starting new recording
                    screenRecordPid = null

                    // Auto-detect: resolution → bitrate, refresh rate → fps
                    tvRecordingStatusDetail.text = getString(R.string.record_screen_detecting)
                    var resW = 0; var resH = 0
                    var bitrate = 8000000
                    var frameRate = 60
                    try {
                        withContext(Dispatchers.IO) {
                            val wmStream = adbManager.openExec("wm size")
                            val wmOutput = wmStream?.openInputStream()?.bufferedReader()?.readLine()?.trim() ?: ""
                            val match = Regex("""(\d+)x(\d+)""").find(wmOutput)
                            if (match != null) {
                                resW = match.groupValues[1].toInt()
                                resH = match.groupValues[2].toInt()
                                bitrate = ((resW * resH) * 4).coerceIn(4_000_000, 20_000_000)
                            }
                        }
                    } catch (_: Exception) {}
                    try {
                        withContext(Dispatchers.IO) {
                            // Use head -1 instead of grep -m1 (toybox grep lacks -m).
                            // Drop stderr redirect — toybox sh may not support 2>/dev/null.
                            val fpsStream = adbManager.openExec("sh -c \"dumpsys display | grep mRefreshRate | head -1\"")
                            val fpsLine = fpsStream?.openInputStream()?.bufferedReader()?.readLine()?.trim() ?: ""
                            val fpsMatch = Regex("""(\d+)""").find(fpsLine)
                            if (fpsMatch != null) {
                                val detected = fpsMatch.groupValues[1].toInt()
                                if (detected > 0) frameRate = detected
                            }
                        }
                    } catch (_: Exception) {}

                    val mbps = bitrate / 1_000_000
                    tvRecordingStatusDetail.text = if (resW > 0) {
                        getString(R.string.record_screen_quality_full, resW, resH, frameRate, mbps)
                    } else {
                        getString(R.string.record_screen_quality_min, frameRate, mbps)
                    }

                    // Use 180s as the screenrecord time-limit — this is the max supported on all
                    // Android TV versions. Our own timer + SIGINT handle stopping at the user's
                    // selected duration (60s, 180s, 300s, 600s). The screenrecord time-limit is
                    // just a safety fallback in case SIGINT delivery fails.
                    val tvSafetyLimit = kotlin.math.min(selectedDurationSeconds, 180)
                    // audio-source=playback reliably fails on most Android TVs — shell
                    // doesn't have the system-level permissions required for internal capture
                    val cmd = "screenrecord --time-limit $tvSafetyLimit --bit-rate $bitrate /data/local/tmp/ufm_record.mp4"
                    recordingExecJob = lifecycleScope.launch(Dispatchers.IO) {
                        val stream = adbManager.openExec(cmd)
                        if (stream != null) {
                            try {
                                stream.openInputStream()?.use { it.readBytes() }
                            } catch (_: Exception) {}
                        }
                    }

                    // Give screenrecord a moment to start, then capture its PID
                    delay(500)
                    try {
                        withContext(Dispatchers.IO) {
                            val pidofStream = adbManager.openExec("pidof screenrecord")
                            val pidOutput = pidofStream?.openInputStream()?.bufferedReader()?.readLine()?.trim() ?: ""
                            screenRecordPid = pidOutput.split("\\s+".toRegex()).mapNotNull { it.toIntOrNull() }.firstOrNull()
                        }
                    } catch (_: Exception) {
                        screenRecordPid = null
                    }

                    var remainingSeconds = selectedDurationSeconds
                    timerJob = lifecycleScope.launch(Dispatchers.Main) {
                        while (isActive && isRecording) {
                            val mins = remainingSeconds / 60
                            val secs = remainingSeconds % 60
                            val timeStr = String.format("%02d:%02d", mins, secs)
                            tvCountdownClock.text = timeStr
                            if (remainingSeconds <= 0) {
                                stopAndSaveRecording(userInitiated = false)
                                break
                            }
                            delay(1000)
                            remainingSeconds--
                        }
                    }
                }
            } else if (isRecording && !isStopping) {
                stopAndSaveRecording(userInitiated = true)
            }
        }

        bottomSheet.show()
    }

    private suspend fun pullRecordingFile(adbManager: AdbManager, onProgress: (Int) -> Unit = {}): File? = withContext(Dispatchers.IO) {
        // Check file exists on TV before attempting pull
        val existsCheck = adbManager.openExec("test -f /data/local/tmp/ufm_record.mp4 && echo 1 || echo 0")
        if (existsCheck?.openInputStream()?.bufferedReader()?.readLine()?.trim() != "1") return@withContext null

        // Get file size for progress tracking and dd block count
        val totalSize = try {
            val s = adbManager.openExec("stat -c%s /data/local/tmp/ufm_record.mp4")
            s?.openInputStream()?.bufferedReader()?.readLine()?.trim()?.toLongOrNull() ?: 0L
        } catch (_: Exception) { 0L }

        onProgress(0)

        val blockSize = 65536 // larger blocks = faster transfer for big files
        val blockCount = if (totalSize > 0) ((totalSize + blockSize - 1) / blockSize).toInt() else 0
        val ddCmd = if (blockCount > 0)
            "dd if=/data/local/tmp/ufm_record.mp4 bs=$blockSize count=$blockCount"
        else
            "dd if=/data/local/tmp/ufm_record.mp4 bs=$blockSize"
        val ddStream = adbManager.openExec(ddCmd) ?: return@withContext null

        val moviesDir = File(
            android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_MOVIES),
            "Recordings"
        ).apply { if (!exists()) mkdirs() }

        val timestamp = java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.US).format(java.util.Date())
        val outputFile = File(moviesDir, "TV_Record_$timestamp.mp4")

        var totalBytes = 0L
        // Dynamic watchdog: at least 60s, scales with file size assuming ~1 MB/s worst-case
        val watchdogSec = if (totalSize > 0) kotlin.math.max(totalSize / 1_000_000L, 60L) else 60L
        val watchdogJob = kotlinx.coroutines.GlobalScope.launch {
            delay(watchdogSec * 1000L)
            try { ddStream.close() } catch (_: Exception) {}
        }
        try {
            ddStream.openInputStream().use { input ->
                java.io.FileOutputStream(outputFile).use { out ->
                    val buffer = ByteArray(blockSize)
                    var bytesRead: Int
                    while (input.read(buffer).also { bytesRead = it } != -1) {
                        out.write(buffer, 0, bytesRead)
                        totalBytes += bytesRead
                        if (totalSize > 0) {
                            onProgress(((totalBytes * 100) / totalSize).toInt().coerceAtMost(99))
                        }
                    }
                }
            }
        } catch (_: Exception) {
        } finally {
            watchdogJob.cancel()
        }

        onProgress(100)

        if (!outputFile.exists() || outputFile.length() == 0L) {
            android.util.Log.w("GoRoScreen", "Recording file empty or missing after pull")
            return@withContext null
        }

        // Extract duration via MediaPlayer for accurate container timestamps
        val durationMs = try {
            val player = android.media.MediaPlayer()
            try {
                player.setDataSource(outputFile.absolutePath)
                player.prepare()
                val dur = player.duration.toLong()
                if (dur > 0) dur else 0L
            } finally {
                player.release()
            }
        } catch (_: Exception) {
            // Fallback to MediaMetadataRetriever
            try {
                android.media.MediaMetadataRetriever().use { retriever ->
                    retriever.setDataSource(outputFile.absolutePath)
                    retriever.extractMetadata(
                        android.media.MediaMetadataRetriever.METADATA_KEY_DURATION
                    )?.toLongOrNull() ?: 0L
                }
            } catch (_: Exception) { 0L }
        }

        contentResolver.insert(
            android.provider.MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
            android.content.ContentValues().apply {
                put(android.provider.MediaStore.Video.Media.DISPLAY_NAME, outputFile.name)
                put(android.provider.MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                put(android.provider.MediaStore.Video.Media.DATA, outputFile.absolutePath)
                put(android.provider.MediaStore.Video.Media.DURATION, durationMs)
            }
        )
        android.media.MediaScannerConnection.scanFile(
            this@NetworkBrowserActivity,
            arrayOf(outputFile.absolutePath),
            arrayOf("video/mp4"),
            null
        )

        outputFile
    }

    private fun showPremiumSnackbar(message: String) {
        val rootView = findViewById<View>(R.id.main)
        Snackbar.make(rootView, message, Snackbar.LENGTH_SHORT)
            .setBackgroundTint(getColor(R.color.ufm_surface_variant))
            .setTextColor(getColor(R.color.ufm_text_primary))
            .setActionTextColor(getColor(R.color.ufm_primary))
            .show()
    }



    private fun applyViewMode(mode: ViewModeManager.ViewMode) {
        val updateLayout = {
            fileAdapter.viewMode = mode
            btnViewToggle?.setImageResource(ViewModeManager.iconRes(mode))

            val lm = if (!ViewModeManager.isGrid(mode)) {
                za.kilowatch.ultimatefilemanager.storage.SafeLinearLayoutManager(this)
            } else {
                za.kilowatch.ultimatefilemanager.storage.SafeGridLayoutManager(
                    this, ViewModeManager.spanCount(this, mode)
                ).apply {
                    spanSizeLookup = object : androidx.recyclerview.widget.GridLayoutManager.SpanSizeLookup() {
                        override fun getSpanSize(position: Int): Int {
                            val vt = fileAdapter.getItemViewType(position)
                            return if (vt == 3 || vt == 4) spanCount else 1
                        }
                    }
                }
            }
            recyclerFiles.layoutManager = lm
            syncDateGroupDecoration()

            // Re-attach adapter to ensure layout manager updates correctly
            recyclerFiles.adapter = fileAdapter
        }

        if (::recyclerFiles.isInitialized) {
            za.kilowatch.ultimatefilemanager.util.AnimationHelper.animateViewModeSwitch(recyclerFiles) {
                updateLayout()
            }
        } else {
            updateLayout()
        }
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        if (::fileAdapter.isInitialized && ViewModeManager.isGrid(fileAdapter.viewMode)) {
            applyViewMode(fileAdapter.viewMode)
        }
    }

    /**
     * Resolves the display label for the root storage or server profile.
     * Cloud accounts prefer the explicit storage label (account email/name passed via EXTRA_STORAGE_LABEL);
     * self-hosted network shares (SMB, FTP, SFTP, etc.) prefer the configured profile name or host.
     */
    private fun getStorageProfileLabel(): String {
        if (intent.hasExtra("favId")) {
            return share.name.ifEmpty { share.host }
        }
        return if (share.type == ShareType.GOOGLE_DRIVE || share.type == ShareType.ONEDRIVE || share.type == ShareType.DROPBOX) {
            intent.getStringExtra(EXTRA_STORAGE_LABEL) ?: share.name.ifEmpty { share.host }
        } else {
            share.name.ifEmpty { share.host }
        }
    }

    private fun updateBreadcrumbs() {
        val scroll = layoutBreadcrumbsScroll ?: return
        val container = layoutBreadcrumbs ?: return
        
        val enabled = za.kilowatch.ultimatefilemanager.settings.BreadcrumbsPreferenceManager.isEnabled(this)
                && !isTv
                
        if (!enabled) {
            scroll.visibility = View.GONE
            return
        }
        
        scroll.visibility = View.VISIBLE
        container.removeAllViews()
        
        val list = mutableListOf<Pair<String, String>>()
        list.add(Pair("Home", ""))
        val serverLabel = getStorageProfileLabel()
        list.add(Pair(serverLabel, if (share.type == ShareType.TV) initialRootPath ?: "" else ""))
        
        if (currentPath.isNotEmpty()) {
            if (share.type == ShareType.TV) {
                val initRoot = initialRootPath
                if (initRoot != null && currentPath.startsWith(initRoot) && currentPath != initRoot) {
                    val relativePath = currentPath.substring(initRoot.length).removePrefix("/")
                    if (relativePath.isNotEmpty()) {
                        val parts = relativePath.split("/")
                        var accumulated = initRoot.removeSuffix("/")
                        for (part in parts) {
                            if (part.isNotEmpty()) {
                                accumulated = "$accumulated/$part"
                                list.add(Pair(part, accumulated))
                            }
                        }
                    }
                }
            } else {
                val parts = currentPath.split("/").filter { it.isNotEmpty() }
                var accumulated = ""
                for (part in parts) {
                    accumulated = if (accumulated.isEmpty()) part else "$accumulated/$part"
                    list.add(Pair(part, accumulated))
                }
            }
        }
        
        val inflater = android.view.LayoutInflater.from(this)
        for (i in list.indices) {
            val item = list[i]
            
            // Inflate breadcrumb item
            val view = if (i == 0) {
                // Home icon
                inflater.inflate(R.layout.item_breadcrumb_home, container, false).apply {
                    setOnClickListener {
                        val intent = Intent(this@NetworkBrowserActivity, za.kilowatch.ultimatefilemanager.storage.StorageBrowserActivity::class.java)
                        intent.flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
                        startActivity(intent)
                        finish()
                    }
                }
            } else {
                // Text item
                inflater.inflate(R.layout.item_breadcrumb_text, container, false).apply {
                    findViewById<TextView>(R.id.txtBreadcrumbName).apply {
                        text = item.first
                    }
                    if (i == list.lastIndex) {
                        findViewById<TextView>(R.id.txtBreadcrumbName).setTextColor(getColor(R.color.ufm_primary))
                        isClickable = false
                        isFocusable = false
                    } else {
                        setOnClickListener {
                            loadDirectory(targetPath = item.second, forceReload = false)
                        }
                    }
                }
            }
            
            container.addView(view)
            
            // Add separator if not the last item
            if (i < list.lastIndex) {
                val separator = inflater.inflate(R.layout.item_breadcrumb_separator, container, false)
                container.addView(separator)
            }
        }
        
        // Auto scroll to the end
        scroll.post {
            scroll.fullScroll(View.FOCUS_RIGHT)
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (isTv && event.action == KeyEvent.ACTION_DOWN && event.keyCode == KeyEvent.KEYCODE_MENU) {
            if (toggleTvMoreDrawer()) {
                return true
            }
        }
        if (!isTv && ::keyboardShortcutHandler.isInitialized && keyboardShortcutHandler.handleKeyEvent(event)) {
            return true
        }
        return super.dispatchKeyEvent(event)
    }
}
