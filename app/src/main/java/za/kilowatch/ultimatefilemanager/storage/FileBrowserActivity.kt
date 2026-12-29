package za.kilowatch.ultimatefilemanager.storage

import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.webkit.MimeTypeMap
import android.widget.EditText
import android.widget.ImageView
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import za.kilowatch.ultimatefilemanager.ui.setAccessibleTooltip
import za.kilowatch.ultimatefilemanager.viewer.OpenAsBottomSheet
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.core.content.FileProvider
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.floatingactionbutton.ExtendedFloatingActionButton
import com.google.android.material.snackbar.Snackbar
import kotlin.coroutines.cancellation.CancellationException
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.isActive
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.settings.ColorblindPalette
import za.kilowatch.ultimatefilemanager.indexing.FileIndex
import za.kilowatch.ultimatefilemanager.indexing.MetadataExtractor
import za.kilowatch.ultimatefilemanager.indexing.UfmIndexingDatabase
import za.kilowatch.ultimatefilemanager.sync.advanced.InstantSyncWatcher
import za.kilowatch.ultimatefilemanager.util.DeviceUtils
import za.kilowatch.ultimatefilemanager.util.DialogInputHelper
import za.kilowatch.ultimatefilemanager.util.MediaScannerNotifier
import za.kilowatch.ultimatefilemanager.util.NaturalSort
import za.kilowatch.ultimatefilemanager.util.TransferProgressDialogHelper
import za.kilowatch.ultimatefilemanager.UfmApplication
import za.kilowatch.ultimatefilemanager.indexing.IndexingRepository
import za.kilowatch.ultimatefilemanager.ui.PremiumShareActivity
import za.kilowatch.ultimatefilemanager.ui.PremiumShareTvActivity
import java.io.File
import za.kilowatch.ultimatefilemanager.archive.ArchiveProgressDialog
import za.kilowatch.ultimatefilemanager.archive.ArchiveOperationType
import za.kilowatch.ultimatefilemanager.archive.ArchiveProgress
import java.util.Locale
import za.kilowatch.ultimatefilemanager.settings.SearchResultsLimitManager
import za.kilowatch.ultimatefilemanager.settings.FontSizeHelper
import za.kilowatch.ultimatefilemanager.settings.IconCustomizationManager
import za.kilowatch.ultimatefilemanager.settings.LocaleHelper
import za.kilowatch.ultimatefilemanager.settings.HiddenFilesManager
import za.kilowatch.ultimatefilemanager.viewer.FileViewerRouter
import za.kilowatch.ultimatefilemanager.archive.ArchiveOptionsDialog
import za.kilowatch.ultimatefilemanager.archive.ArchiveManager
import za.kilowatch.ultimatefilemanager.util.FolderScrollState
import za.kilowatch.ultimatefilemanager.util.GoRoLog
import za.kilowatch.ultimatefilemanager.util.KeyboardShortcutHandler
import za.kilowatch.ultimatefilemanager.util.TransferSummaryText
import za.kilowatch.ultimatefilemanager.ui.KeyboardShortcutDialog

/**
 * Displays the contents of a directory.
 * Supports navigating into sub-folders, opening files,
 * multi-select via long-press, batch delete, copy, move,
 * rename, share, sort, and filter.
 */
class FileBrowserActivity : AppCompatActivity(), VolumeEjectHost {

    private val isTv by lazy { DeviceUtils.isTvDevice(this) }
    private lateinit var keyboardShortcutHandler: KeyboardShortcutHandler

    private val fastNavHandler = Handler(Looper.getMainLooper())
    private val resumeThumbnailsRunnable = Runnable {
        fileAdapter.isFastNavigating = false
        if (::recyclerFiles.isInitialized) {
            fileAdapter.loadVisibleThumbnails(recyclerFiles)
        }
    }

    private lateinit var toolbar: MaterialToolbar
    private lateinit var recyclerFiles: RecyclerView
    private lateinit var layoutEmpty: LinearLayout
    private var lottieEmptyFolder: com.airbnb.lottie.LottieAnimationView? = null
    private var lastRootError: RootListResult.Failure? = null
    private lateinit var layoutSelectionBar: LinearLayout
    private lateinit var txtSelectionCount: TextView
    private lateinit var btnCloseSelection: ImageView
    private lateinit var btnSelectAll: View
    private lateinit var btnDelete: View
    private lateinit var btnCopy: View
    private lateinit var btnMove: View
    private lateinit var btnRename: View
    private var btnShare: ImageView? = null
    private var btnCopyEncrypt: ImageView? = null
    private var btnMoveEncrypt: ImageView? = null
    private var btnFavorite: ImageView? = null
    private var btnHide: ImageView? = null
    private var btnUnhide: ImageView? = null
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
    private var btnViewToggle: ImageView? = null
    private var btnChecksum: ImageView? = null

    private var btnSort: ImageView? = null
    private var btnOptionsToggle: ImageView? = null
    private var layoutOptionsRow: LinearLayout? = null
    private var isOptionsVisible = false
    private lateinit var btnSearchToggle: android.widget.ImageView
    private lateinit var layoutSearchRow: android.widget.LinearLayout
    private lateinit var edtSearch: android.widget.EditText
    private lateinit var btnSearchClear: android.widget.ImageView
    private var isSearchVisible = false
    private var searchJob: kotlinx.coroutines.Job? = null
    private var isKeyfilePickerMode = false
    private var isCertPickerMode = false
    private var selectedKeyFilePath: String? = null
    private lateinit var fabPaste: ExtendedFloatingActionButton
    private var fabProperties: ExtendedFloatingActionButton? = null
    private var fabTools: ExtendedFloatingActionButton? = null
    private var floatingQuickBar: za.kilowatch.ultimatefilemanager.ui.FloatingQuickActionBar? = null

    private var pendingExportLocalFile: File? = null
    private var pendingExportProvider: MountedDocumentProvider? = null

    private val safCreateDocForExportLauncher = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val localFile = pendingExportLocalFile
        val prov = pendingExportProvider
        pendingExportLocalFile = null
        pendingExportProvider = null

        if (result.resultCode == android.app.Activity.RESULT_OK && result.data != null) {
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

    private lateinit var fileAdapter: FileAdapter
    private var layoutBreadcrumbsScroll: android.widget.HorizontalScrollView? = null
    private var layoutBreadcrumbs: android.widget.LinearLayout? = null

    private val batchRenameTvLauncher = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            val oldPaths = result.data?.getStringArrayListExtra(BatchRenameTvActivity.EXTRA_RENAMED_OLD_PATHS) ?: emptyList()
            val newPaths = result.data?.getStringArrayListExtra(BatchRenameTvActivity.EXTRA_RENAMED_NEW_PATHS) ?: emptyList()
            val renamedMap = oldPaths.zip(newPaths).toMap()
            onBatchRenameCompleted(renamedMap)
        }
    }

    private val folderDuplicateFinderLauncher = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            fileAdapter.exitSelectionMode()
            triggerReindex()
        }
    }

    private val folderLargeFilesFinderLauncher = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            fileAdapter.exitSelectionMode()
            triggerReindex()
        }
    }

    private var pendingFolderIconKeys: List<String> = emptyList()
    private var pendingFolderIconLabel: String = ""

    private val folderIconImagePickerLauncher = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            val pickedPath = result.data?.getStringExtra(RESULT_SELECTED_PATH)
                ?: result.data?.getStringExtra(RESULT_SELECTED_LOCAL_PATH)
            val keys = pendingFolderIconKeys
            val label = pendingFolderIconLabel
            if (!pickedPath.isNullOrBlank() && keys.isNotEmpty()) {
                openChangeFolderIconDialogForKeys(keys, label, pickedPath)
            }
        }
    }

    private val emptyFolderCleanerLauncher = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            val deleted = result.data?.getBooleanExtra(EmptyFolderCleanerActivity.EXTRA_FOLDERS_DELETED, false) ?: false
            if (deleted) {
                fileAdapter.exitSelectionMode()
                loadDirectory(currentDir)
            }
        }
    }


    private lateinit var rootPath: String
    private lateinit var currentDir: File
    private var storageLabel: String = ""

    // Sort & filter state
    private var sortMode = SortFilterSheet.SortMode.NAME
    private var sortOrder = SortFilterSheet.SortOrder.ASC
    private var filterType = SortFilterSheet.FilterType.ALL
    private var currentDateFilter = SortFilterSheet.DateFilter.ANY
    private var currentSizeFilter = SortFilterSheet.SizeFilter.ANY
    private var activeTagsFilter: Set<String> = emptySet()
    private var rawSearchResults: List<File>? = null
    private var isSearchActive = false
    private var isSearchIndexed = false

    private var folderSpecificShowHidden: Boolean? = null
    private var folderSpecificShowExtensions: Boolean? = null
    private var lastShowFileExtensions: Boolean? = null

    private val extensionVisibilityListener: () -> Unit = {
        runOnUiThread {
            if (::fileAdapter.isInitialized) {
                fileAdapter.notifyDataSetChanged()
            }
        }
    }

    override fun onStart() {
        super.onStart()
        za.kilowatch.ultimatefilemanager.settings.ScrollingTextPreferenceManager.registerExtensionVisibilityListener(extensionVisibilityListener)
    }

    override fun onStop() {
        super.onStop()
        za.kilowatch.ultimatefilemanager.settings.ScrollingTextPreferenceManager.unregisterExtensionVisibilityListener(extensionVisibilityListener)
    }

    private fun effectiveShowHidden(): Boolean {
        return folderSpecificShowHidden
            ?: za.kilowatch.ultimatefilemanager.settings.HiddenFilesManager.isShowHiddenFilesEnabled
    }
    private var isTransferring = false
    private var folderFlowJob: kotlinx.coroutines.Job? = null
    private var storageSpaceJob: kotlinx.coroutines.Job? = null

    private var onFolderPicked: ((File) -> Unit)? = null

    // â”€â”€ Quick Transfer (Copy To / Move To) â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€
    private var isQuickTransferPickerMode = false
    private var pendingQuickTransferFiles: List<File>? = null
    private var pendingQuickTransferIsMove: Boolean = false
    /**
     * Set by [handleQuickTransferResult] before calling [performPaste].
     * The paste coroutine captures this as a local val and uses it as the
     * destination base â€” avoiding a race where restoring [currentDir] on the
     * main thread would win over the coroutine reading it on the IO thread.
     * Cleared at the end of the paste coroutine.
     */
    private var quickTransferDestDir: File? = null

    /**
     * Launched when the user taps "Copy To..." or "Move To...".
     * StorageBrowserActivity (with EXTRA_QUICK_TRANSFER_PICKER) opens FileBrowserActivity
     * as a destination picker; the chosen local path is forwarded back here.
     */
    private val quickTransferLauncher = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()
    ) { result ->
        handleQuickTransferResult(result)
    }

    // Stash for compress params when dest is a network share (TV/Phone/SMB/FTP)
    private var pendingCompressSourceFiles: List<File>? = null
    private var pendingCompressFileName: String? = null
    private var pendingCompressFormat: za.kilowatch.ultimatefilemanager.archive.ArchiveManager.Format? = null
    private var pendingCompressPassword: String? = null

    private val folderPickerLauncher = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            val data = result.data ?: return@registerForActivityResult
            // Local / SAF destination
            val localPath = data.getStringExtra(RESULT_SELECTED_LOCAL_PATH) ?: data.getStringExtra(RESULT_SELECTED_PATH)
            if (localPath != null) {
                val pickedFile = if (za.kilowatch.ultimatefilemanager.storage.SafTreeManager.isSafPath(localPath)) {
                    za.kilowatch.ultimatefilemanager.storage.SafFile(localPath, isDir = true)
                } else {
                    File(localPath)
                }
                onFolderPicked?.invoke(pickedFile)
                onFolderPicked = null
                return@registerForActivityResult
            }
            // Network destination (TV/Phone/SMB/FTP selected in StorageBrowserActivity)
            val shareId = data.getStringExtra(za.kilowatch.ultimatefilemanager.network.NetworkBrowserActivity.RESULT_SELECTED_COMPRESS_SHARE_ID)
            val netPath = data.getStringExtra(za.kilowatch.ultimatefilemanager.network.NetworkBrowserActivity.RESULT_SELECTED_COMPRESS_NET_PATH)
            if (shareId != null && netPath != null) {
                val src  = pendingCompressSourceFiles ?: return@registerForActivityResult
                val name = pendingCompressFileName    ?: return@registerForActivityResult
                val fmt  = pendingCompressFormat      ?: return@registerForActivityResult
                val share = resolveShareById(shareId)
                if (share != null) {
                    performNetworkUploadCompress(src, share, netPath, name, fmt, pendingCompressPassword)
                }
            }
        }
        onFolderPicked = null
        pendingCompressSourceFiles = null
        pendingCompressFileName    = null
        pendingCompressFormat      = null
        pendingCompressPassword    = null
    }

    private var pendingAddToArchiveSources: List<File>? = null

    private val archivePickerLauncher = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            val data = result.data
            val path = data?.getStringExtra(RESULT_SELECTED_LOCAL_PATH) ?: data?.getStringExtra(RESULT_SELECTED_PATH)
            val sources = pendingAddToArchiveSources
            if (!path.isNullOrEmpty() && sources != null) {
                val archiveFile = File(path)
                if (za.kilowatch.ultimatefilemanager.archive.ArchiveManager.isWritableArchive(archiveFile)) {
                    confirmAddFilesToArchive(archiveFile, sources)
                } else {
                    showPremiumSnackbar(getString(R.string.archive_format_not_writable))
                }
            }
        }
        pendingAddToArchiveSources = null
    }

    private val safTreeLauncher = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            val uri = result.data?.data
            if (uri != null) {
                try {
                    val takeFlags = (result.data?.flags ?: 0) and (
                        android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                    )
                    val flagsToUse = if (takeFlags != 0) takeFlags else (
                        android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                    )
                    contentResolver.takePersistableUriPermission(uri, flagsToUse)

                    val authority = uri.authority ?: ""
                    val doc = androidx.documentfile.provider.DocumentFile.fromTreeUri(this, uri)
                    val defaultName = doc?.name ?: getString(R.string.storage_location_saf_default_name)
                    val docId = try {
                        android.provider.DocumentsContract.getTreeDocumentId(uri)
                    } catch (_: Exception) { "" }

                    val newLocation = za.kilowatch.ultimatefilemanager.storage.SafLocation(
                        displayName = defaultName,
                        treeUriString = uri.toString(),
                        authority = authority,
                        rootDocId = docId,
                        iconType = "folder"
                    )
                    za.kilowatch.ultimatefilemanager.storage.SafLocationRepository.addLocation(this, newLocation)
                    val resolvedPath = newLocation.getDisplayPath()
                    if (resolvedPath.isNotEmpty()) {
                        za.kilowatch.ultimatefilemanager.storage.SafTreeManager.saveTreePermission(this, resolvedPath, uri)
                    } else if (::currentDir.isInitialized) {
                        za.kilowatch.ultimatefilemanager.storage.SafTreeManager.saveTreePermission(this, currentDir.absolutePath, uri)
                    }

                    android.widget.Toast.makeText(this, R.string.protected_folder_saf_success, android.widget.Toast.LENGTH_SHORT).show()
                    if (::currentDir.isInitialized) {
                        loadDirectory(currentDir)
                    }
                } catch (e: Exception) {
                    android.util.Log.e("FileBrowser", "Failed to persist SAF tree uri: ${e.message}")
                }
            }
        } else {
            android.widget.Toast.makeText(this, R.string.protected_folder_saf_denied, android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    private fun launchSafTreePicker(path: String) {
        try {
            val intent = za.kilowatch.ultimatefilemanager.storage.SafTreeManager.createDocumentTreeIntent(path)
            safTreeLauncher.launch(intent)
        } catch (e: Exception) {
            android.widget.Toast.makeText(this, "Could not launch folder picker: ${e.message}", android.widget.Toast.LENGTH_LONG).show()
        }
    }



    private fun launchAllFilesSettings() {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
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

    companion object {
        const val EXTRA_MOUNT_PATH = "extra_mount_path"
        const val EXTRA_STORAGE_LABEL = "extra_storage_label"
        const val EXTRA_STORAGE_ID = "extra_storage_id"
        const val EXTRA_STORAGE_TYPE = "extra_storage_type"
        const val EXTRA_IS_REMOVABLE = "extra_is_removable"
        const val EXTRA_PICKER_MODE = "extra_picker_mode"
        const val EXTRA_PICKER_LOCAL_ONLY = "extra_picker_local_only"
        const val EXTRA_PICKER_EXTENSIONS = "extra_picker_extensions" // comma-separated, e.g. "apk" or "xapk,apks"
        const val EXTRA_PICKER_MULTI_SELECT = "extra_picker_multi_select"
        const val EXTRA_PICKER_MAX_COUNT = "extra_picker_max_count"
        const val RESULT_SELECTED_PATHS = "result_selected_paths"
        /** When true, the user is picking a destination folder for Tools Hub outputs */
        const val EXTRA_TOOL_DEST_PICKER = "extra_tool_dest_picker"
        const val EXTRA_SYNC_FOLDER_PICKER = "extra_sync_folder_picker"
        /** When true, the user is picking a source folder for Advanced Sync */
        const val EXTRA_ADVANCED_SYNC_FOLDER_PICKER = "extra_advanced_sync_folder_picker"
        /** When true, the user is picking a destination folder for Advanced Sync */
        const val EXTRA_ADVANCED_SYNC_DEST_PICKER = "extra_advanced_sync_dest_picker"
        /** When true the user is picking a destination folder for Compress */
        const val EXTRA_COMPRESS_DEST_PICKER = "extra_compress_dest_picker"
        /** When true the user is picking a destination folder for Extract */
        const val EXTRA_EXTRACT_DEST_PICKER = "extra_extract_dest_picker"
        /** When true the user is picking a destination folder for Image Compress */
        const val EXTRA_IMAGE_COMPRESS_DEST_PICKER = "extra_image_compress_dest_picker"
        /** When true the user is picking a destination folder for GIF Creator */
        const val EXTRA_GIF_CREATOR_DEST_PICKER = "extra_gif_creator_dest_picker"
        const val EXTRA_KEYFILE_PICKER = "extra_keyfile_picker"
        const val EXTRA_CERT_PICKER = "extra_cert_picker"
        const val RESULT_SELECTED_PATH = "selected_path"
        const val RESULT_SELECTED_LOCAL_PATH = "result_selected_local_path"
        const val EXTRA_FOCUS_PATH = "extra_focus_path"
        const val EXTRA_INITIAL_PATH = "extra_initial_path"
        const val EXTRA_IS_CATEGORY_MODE = "extra_is_category_mode"
        const val EXTRA_CATEGORY_NAME = "extra_category_name"
        const val EXTRA_FILTER_TYPE = "extra_filter_type"
        
        /** When true, use this activity to pick a location (URI, etc) for server/vault */
        const val EXTRA_LOCATION_PICKER = "extra_location_picker"
        /** When true, the user is picking a destination folder for Share Receive */
        const val EXTRA_SHARE_DEST_PICKER = "extra_share_dest_picker"
        /** When true the user is picking a local folder for network thumbnail caching */
        const val EXTRA_NETWORK_CACHE_PICKER = "extra_network_cache_picker"
        /** When true the user is picking a local folder for local media thumbnail caching */
        const val EXTRA_LOCAL_CACHE_PICKER = "extra_local_cache_picker"
        const val RESULT_URI = "result_uri"
        const val RESULT_LABEL = "result_label"
        const val RESULT_TYPE = "result_type"
        const val RESULT_META_ID = "result_meta_id"
        /** When true, this FileBrowserActivity is acting as a destination folder picker for Quick Transfer */
        const val EXTRA_QUICK_TRANSFER_PICKER = "extra_quick_transfer_picker"
        /** "COPY" or "MOVE" â€” passed alongside EXTRA_QUICK_TRANSFER_PICKER */
        const val EXTRA_QUICK_TRANSFER_OP = "extra_quick_transfer_op"

        /** When true, the user is picking a destination folder for Notepad Save As */
        const val EXTRA_NOTEPAD_FOLDER_PICKER = "extra_notepad_folder_picker"

        /** When true, the user is picking a destination folder for Document Scanner Save As */
        const val EXTRA_SCANNER_FOLDER_PICKER = "extra_scanner_folder_picker"

        /** When true, the user is picking a destination folder for UFM Viewer and Slide Show triage */
        const val EXTRA_VIEWER_DEST_PICKER = "extra_viewer_dest_picker"

        /** When true, the user is picking a download folder for Download Manager */
        const val EXTRA_TORRENT_DOWNLOAD_LOCATION_PICKER = "extra_torrent_download_location_picker"

        /** When true, the user is picking a folder for Smart Sort */
        const val EXTRA_SMART_SORT_PICKER = "extra_smart_sort_picker"

        /** When true, the user is picking a destination folder for Auto Backup */
        const val EXTRA_AUTO_BACKUP_FOLDER_PICKER = "extra_auto_backup_folder_picker"
        /** When true, the user is picking a destination folder for SAF file copies */
        const val EXTRA_SAF_COPY_DEST_PICKER = "extra_saf_copy_dest_picker"
        const val EXTRA_SAF_UPLOAD_FILE_PICKER = "extra_saf_upload_file_picker"

        /** When true, the user is picking a file to attach to a support request */
        const val EXTRA_SUPPORT_ATTACHMENT_PICKER = "extra_support_attachment_picker"
        /** When true, opened from SearchActivity ("Open Folder Location" or folder click) */
        const val EXTRA_FROM_SEARCH = "extra_from_search"
        /** When true, browsing root filesystem (/) */
        const val EXTRA_IS_ROOT_STORAGE = "extra_is_root_storage"
    }
    
    private var isFromSearch = false
    private var isLocationPickerMode = false
    private var isRootStorage = false
    private var isRemovableStorage = false
    private val storageReceiver = StorageEventReceiver()

    private var isPickerMode = false
    private var isPickerMultiSelect = false
    private var pickerMaxCount = 0
    private val multiPickedPaths = LinkedHashSet<String>()
    private var pickerExtensions: Set<String> = emptySet()
    private var isToolDestPicker = false
    private var isSyncFolderPickerMode = false
    private var isAdvancedSyncFolderPickerMode = false
    private var isAdvancedSyncDestPickerMode = false
    private var isCompressDestPickerMode = false
    private var isExtractDestPickerMode = false
    private var isImageCompressDestPickerMode = false
    private var isGifCreatorDestPickerMode = false
    private var isNetworkCachePickerMode = false
    private var isLocalCachePickerMode = false
    private var isShareDestPickerMode = false
    private var isNotepadFolderPicker = false
    private var isScannerFolderPicker = false
    private var isViewerDestPicker = false
    private var isTorrentDownloadLocationPicker = false
    private var isAutoBackupFolderPicker = false
    private var isSafCopyDestPickerMode = false
    private var isSafUploadFilePickerMode = false
    private var isSupportAttachmentPicker = false
    private var isSmartSortPickerMode = false

    private var searchOffset = 0
    private var hasMoreSearchResults = false
    private var isLoadingMoreSearch = false
    private var currentSearchQuery = ""

    // (Removed Saf directory permission launchers)

    private var storageId: String = ""
    private var storageType: String = ""
    private var focusPath: String? = null
    private var isCategoryMode = false
    private var categoryName: String? = null
    private var categoryFilterType = SortFilterSheet.FilterType.ALL

    private fun getEffectiveFilterType(): SortFilterSheet.FilterType {
        return if (isCategoryMode && filterType == SortFilterSheet.FilterType.ALL) {
            categoryFilterType
        } else {
            filterType
        }
    }

    // ── Category-mode pagination ─────────────────────────────────────────────
    private val CATEGORY_PAGE_SIZE = 1000
    private var categoryPage = 0          // next page index (0-based)
    private var categoryAllLoaded = false // true once DB returns < PAGE_SIZE rows
    private var isCategoryLoading = false // guard against overlapping fetches
    private var categoryScrollListener: RecyclerView.OnScrollListener? = null
    private var browserGuideController: za.kilowatch.ultimatefilemanager.guide.BrowserGuideController? = null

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
        val isTv = DeviceUtils.isTvDevice(this)
        setContentView(if (isTv) R.layout.activity_file_browser_tv else R.layout.activity_file_browser)

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main)) { v, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            // TV layout has built-in safe-zone padding; only apply system bars
            v.setPadding(
                systemBars.left, systemBars.top,
                systemBars.right, systemBars.bottom
            )
            insets
        }

        lifecycleScope.launch(Dispatchers.IO) {
            DocumentProviderExportHelper.pruneStaleExportTempFiles(this@FileBrowserActivity)
        }

        val internalPath = android.os.Environment.getExternalStorageDirectory().absolutePath
        val internalLabel = getString(R.string.storage_internal)

        val rawMountPath = intent.getStringExtra(EXTRA_MOUNT_PATH)
        isRootStorage = intent.getBooleanExtra(EXTRA_IS_ROOT_STORAGE, false) ||
                        intent.getStringExtra(EXTRA_STORAGE_TYPE).equals("ROOT", ignoreCase = true) ||
                        rawMountPath == "/"

        rootPath = if (isRootStorage) "/" else SafFile.cleanSafPath(rawMountPath ?: internalPath)
        val isRootProtected = ShizukuShellWrapper.isProtectedPath(rootPath)
        val isRootSaf = SafTreeManager.isSafPath(rootPath) || (rootPath != internalPath && SafTreeManager.hasTreePermissionForPath(this, rootPath))

        za.kilowatch.ultimatefilemanager.util.GoRoLog.d("SafStorage", "FileBrowserActivity onCreate: rootPath=$rootPath, isRootProtected=$isRootProtected, isRootSaf=$isRootSaf, isRootStorage=$isRootStorage")

        if (!isRootStorage && (rootPath.isEmpty() || (!isRootProtected && !isRootSaf && !File(rootPath).exists()))) {
            za.kilowatch.ultimatefilemanager.util.GoRoLog.w("SafStorage", "Root path $rootPath does not exist and is neither protected nor SAF. Falling back to internal storage.")
            rootPath = internalPath
            storageLabel = internalLabel
            storageId = "internal"
            storageType = "internal"
        } else {
            val rawStorageLabel = intent.getStringExtra(EXTRA_STORAGE_LABEL) ?: if (isRootStorage) getString(R.string.root_storage_title) else getString(R.string.storage)
            storageLabel = if (!isRootStorage && intent.hasExtra("favId")) {
                za.kilowatch.ultimatefilemanager.settings.FavoritesManager.resolveStorageLabelForFavorite(this, rootPath, false, null)
            } else {
                rawStorageLabel
            }
            val (resolvedSid, resolvedStype, _) = za.kilowatch.ultimatefilemanager.indexing.IndexingRepository.resolveStorageForPath(rootPath)
            storageId = intent.getStringExtra(EXTRA_STORAGE_ID) ?: if (isRootStorage) "root" else resolvedSid
            storageType = intent.getStringExtra(EXTRA_STORAGE_TYPE) ?: if (isRootStorage) "ROOT" else resolvedStype
        }

        isRemovableStorage = intent.getBooleanExtra(EXTRA_IS_REMOVABLE, false) ||
            za.kilowatch.ultimatefilemanager.storage.MockUsbStorageManager.isMockUsbStorageId(storageId) ||
            za.kilowatch.ultimatefilemanager.storage.MockUsbStorageManager.isMockUsbPath(this, rootPath)

        currentDir = if (isRootStorage) {
            za.kilowatch.ultimatefilemanager.storage.RootFile("", "")
        } else if (isRootProtected && ShizukuShellWrapper.canUseShizukuForPath(rootPath)) {
            val pName = rootPath.substringAfterLast("/")
            val pParent = rootPath.substringBeforeLast("/", "")
            ShizukuFile(pParent, pName, true)
        } else if (isRootSaf) {
            SafFile(rootPath, true)
        } else {
            File(rootPath)
        }
        
        // ANR Watchdog Verification Snippet: Simulates a 6-second main-thread freeze when opening local storage
        // Uncomment the line below to test genuine ANR detection:
        // Thread.sleep(6_000L)
        focusPath = intent.getStringExtra(EXTRA_FOCUS_PATH)

        // If an initial subfolder was provided (e.g. from closing twin window), navigate there
        val initialPath = intent.getStringExtra(EXTRA_INITIAL_PATH)
        if (!initialPath.isNullOrEmpty()) {
            val cleanInit = SafFile.cleanSafPath(initialPath)
            val isInitProtected = ShizukuShellWrapper.isProtectedPath(cleanInit)
            val isInitSaf = SafTreeManager.isSafPath(cleanInit) || SafTreeManager.hasTreePermissionForPath(this, cleanInit)
            val isInitRoot = isRootStorage || cleanInit == "/" || za.kilowatch.ultimatefilemanager.storage.RootShellWrapper.isRootPath(cleanInit)
            val initExists = if (isInitRoot) {
                za.kilowatch.ultimatefilemanager.storage.RootShellWrapper.exists(cleanInit)
            } else if (isInitProtected) {
                if (ShizukuShellWrapper.canUseShizukuForPath(cleanInit)) {
                    cleanInit.startsWith(rootPath)
                } else if (SafTreeManager.hasTreePermissionForPath(this, cleanInit)) {
                    SafTreeManager.exists(this, cleanInit)
                } else if (za.kilowatch.ultimatefilemanager.settings.RootPreferenceManager.isRootEnabled(this) &&
                    za.kilowatch.ultimatefilemanager.storage.RootShellWrapper.isAuthorized(this)) {
                    za.kilowatch.ultimatefilemanager.storage.RootShellWrapper.exists(cleanInit)
                } else if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.R && File(cleanInit).canRead()) {
                    File(cleanInit).exists()
                } else {
                    false
                }
            } else if (isInitSaf) {
                cleanInit == rootPath || SafTreeManager.exists(this, cleanInit)
            } else {
                File(cleanInit).exists()
            }
            if (initExists && (isInitRoot || cleanInit.startsWith(rootPath))) {
                currentDir = if (isInitRoot) {
                    val pName = cleanInit.substringAfterLast("/")
                    val pParent = cleanInit.substringBeforeLast("/", "")
                    za.kilowatch.ultimatefilemanager.storage.RootFile(pParent, pName, true)
                } else if (isInitProtected && ShizukuShellWrapper.canUseShizukuForPath(cleanInit)) {
                    val pName = cleanInit.substringAfterLast("/")
                    val pParent = cleanInit.substringBeforeLast("/", "")
                    ShizukuFile(pParent, pName, true)
                } else if (isInitSaf) {
                    SafFile(cleanInit, true)
                } else {
                    File(cleanInit)
                }
            }
        }

        // Search navigation origin
        isFromSearch = intent.getBooleanExtra(EXTRA_FROM_SEARCH, false)

        // Picker mode
        isPickerMode = intent.getBooleanExtra(EXTRA_PICKER_MODE, false)
        isPickerMultiSelect = intent.getBooleanExtra(EXTRA_PICKER_MULTI_SELECT, false)
        pickerMaxCount = intent.getIntExtra(EXTRA_PICKER_MAX_COUNT, 0)
        isToolDestPicker = intent.getBooleanExtra(EXTRA_TOOL_DEST_PICKER, false)
        isKeyfilePickerMode = intent.getBooleanExtra(EXTRA_KEYFILE_PICKER, false)
        isCertPickerMode = intent.getBooleanExtra(EXTRA_CERT_PICKER, false)
        val extString = intent.getStringExtra(EXTRA_PICKER_EXTENSIONS) ?: ""
        pickerExtensions = extString.split(",").map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toSet()
        if (isPickerMode && pickerExtensions.isNotEmpty()) {
            storageLabel = "Select ${pickerExtensions.joinToString("/") { ".${it.uppercase()}" }} File"
        }
        isSyncFolderPickerMode = intent.getBooleanExtra(EXTRA_SYNC_FOLDER_PICKER, false)
        isAdvancedSyncFolderPickerMode = intent.getBooleanExtra(EXTRA_ADVANCED_SYNC_FOLDER_PICKER, false)
        isAdvancedSyncDestPickerMode = intent.getBooleanExtra(EXTRA_ADVANCED_SYNC_DEST_PICKER, false)
        isCompressDestPickerMode = intent.getBooleanExtra(EXTRA_COMPRESS_DEST_PICKER, false)
        isExtractDestPickerMode = intent.getBooleanExtra(EXTRA_EXTRACT_DEST_PICKER, false)
        isImageCompressDestPickerMode = intent.getBooleanExtra(EXTRA_IMAGE_COMPRESS_DEST_PICKER, false)
        isGifCreatorDestPickerMode = intent.getBooleanExtra(EXTRA_GIF_CREATOR_DEST_PICKER, false)
        isLocationPickerMode = intent.getBooleanExtra(EXTRA_LOCATION_PICKER, false)
        isNetworkCachePickerMode = intent.getBooleanExtra(EXTRA_NETWORK_CACHE_PICKER, false)
        isLocalCachePickerMode = intent.getBooleanExtra(EXTRA_LOCAL_CACHE_PICKER, false)
        isQuickTransferPickerMode = intent.getBooleanExtra(EXTRA_QUICK_TRANSFER_PICKER, false)
        isShareDestPickerMode = intent.getBooleanExtra(EXTRA_SHARE_DEST_PICKER, false)
        isNotepadFolderPicker = intent.getBooleanExtra(EXTRA_NOTEPAD_FOLDER_PICKER, false)
        isScannerFolderPicker = intent.getBooleanExtra(EXTRA_SCANNER_FOLDER_PICKER, false)
        isViewerDestPicker = intent.getBooleanExtra(EXTRA_VIEWER_DEST_PICKER, false)
        isTorrentDownloadLocationPicker = intent.getBooleanExtra(EXTRA_TORRENT_DOWNLOAD_LOCATION_PICKER, false)
        isAutoBackupFolderPicker = intent.getBooleanExtra(EXTRA_AUTO_BACKUP_FOLDER_PICKER, false)
        isSafCopyDestPickerMode = intent.getBooleanExtra(EXTRA_SAF_COPY_DEST_PICKER, false)
        isSafUploadFilePickerMode = intent.getBooleanExtra(EXTRA_SAF_UPLOAD_FILE_PICKER, false)
        isSupportAttachmentPicker = intent.getBooleanExtra(EXTRA_SUPPORT_ATTACHMENT_PICKER, false)
        isSmartSortPickerMode = intent.getBooleanExtra(EXTRA_SMART_SORT_PICKER, false)

        // Category mode — read extras that drive the filtered file list
        isCategoryMode = savedInstanceState?.getBoolean(EXTRA_IS_CATEGORY_MODE)
            ?: intent.getBooleanExtra(EXTRA_IS_CATEGORY_MODE, false)
        categoryName = savedInstanceState?.getString(EXTRA_CATEGORY_NAME)
            ?: intent.getStringExtra(EXTRA_CATEGORY_NAME)
        if (isCategoryMode) {
            val filterOrdinal = savedInstanceState?.getInt(EXTRA_FILTER_TYPE)
                ?: intent.getIntExtra(EXTRA_FILTER_TYPE, 0)
            categoryFilterType = SortFilterSheet.FilterType.entries.getOrElse(filterOrdinal) { SortFilterSheet.FilterType.ALL }
            val currentFilterOrdinal = savedInstanceState?.getInt("CURRENT_FILTER_TYPE", categoryFilterType.ordinal)
                ?: categoryFilterType.ordinal
            filterType = SortFilterSheet.FilterType.entries.getOrElse(currentFilterOrdinal) { categoryFilterType }

            val catState = SortFilterPreferenceManager.loadCategory(this, categoryFilterType)
                ?: SortFilterPreferenceManager.loadGlobal(this)
            sortMode  = catState.sortMode
            sortOrder = catState.sortOrder
            currentDateFilter = catState.dateFilter
            currentSizeFilter = catState.sizeFilter
            activeTagsFilter = catState.activeTags
        } else {
            // Restore sort preferences — prefer folder-specific, fall back to global
            val globalState = SortFilterPreferenceManager.loadGlobal(this)
            sortMode  = globalState.sortMode
            sortOrder = globalState.sortOrder
        }
        // Folder-specific overrides are applied in loadDirectory() on the IO thread.

        setupViews()
        browserGuideController?.restoreInstanceState(savedInstanceState)
        loadDirectory(currentDir)
    }

    private val folderChangedReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: android.content.Context, intent: android.content.Intent) {
            val folderPath = intent.getStringExtra(InstantSyncWatcher.EXTRA_FOLDER_PATH) ?: return
            if (::currentDir.isInitialized) {
                val currentNorm = InstantSyncWatcher.normalizePath(currentDir.absolutePath)
                val targetNorm = InstantSyncWatcher.normalizePath(folderPath)
                if (currentNorm == targetNorm || currentNorm.startsWith("$targetNorm/") || targetNorm.startsWith("$currentNorm/")) {
                    Log.d("FileBrowserActivity", "folderChangedReceiver: Auto-refreshing $currentNorm")
                    android.os.Handler(android.os.Looper.getMainLooper()).post {
                        loadDirectory(currentDir)
                    }
                }
            }
        }
    }

    private var lastIndexIndicatorEnabled: Boolean? = null
    private var lastMetadataSnapshot: Int = -1
    private var lastSeenIconVersion: Long = -1L
    private var activeFolderWatchHandle: za.kilowatch.ultimatefilemanager.indexing.IndexDirectoryChangeWatcher.ActiveWatchHandle? = null
    private var indexChangesJob: kotlinx.coroutines.Job? = null
    private var indexRefreshDebounceJob: kotlinx.coroutines.Job? = null

    private fun updateActiveFolderWatch(dirPath: String?) {
        if (!UfmApplication.isIndexingRepositoryInitialized()) return
        try {
            UfmApplication.indexingRepository.unwatchActiveFolder(activeFolderWatchHandle)
            activeFolderWatchHandle = null
            if (!dirPath.isNullOrBlank() &&
                !isCategoryMode &&
                !isRootStorage &&
                lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)
            ) {
                activeFolderWatchHandle = UfmApplication.indexingRepository.watchActiveFolder(dirPath)
            }
        } catch (_: Exception) {}
    }

    override fun onResume() {
        super.onResume()
        if (::fileAdapter.isInitialized) {
            fileAdapter.refreshFavorites(this)
            val currentIndicatorEnabled = za.kilowatch.ultimatefilemanager.settings.IndexIndicatorPreferenceManager.isEnabled(this)
            if (lastIndexIndicatorEnabled != null && lastIndexIndicatorEnabled != currentIndicatorEnabled) {
                fileAdapter.notifyDataSetChanged()
            }
            lastIndexIndicatorEnabled = currentIndicatorEnabled
            val currentShowExtensions = za.kilowatch.ultimatefilemanager.settings.ScrollingTextPreferenceManager.isShowFileExtensions(this)
            if (lastShowFileExtensions != null && lastShowFileExtensions != currentShowExtensions) {
                fileAdapter.notifyDataSetChanged()
            }
            lastShowFileExtensions = currentShowExtensions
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
        za.kilowatch.ultimatefilemanager.storage.ProtectedFileStagingManager.syncAllPendingAsync(this) { syncedCount ->
            if (syncedCount > 0 && !isFinishing && !isDestroyed) {
                showPremiumSnackbar(getString(R.string.protected_file_synced_success))
            }
        }
        applyLeftHandedFabSettings()
        applyToolbarIconVisibility()
        if (!isTv) {
            findViewById<View>(R.id.headerLayout)?.post {
                browserGuideController?.maybeStartOrRestore()
            }
        }
        val hasFolderOverride = if (isCategoryMode || !::currentDir.isInitialized) false else SortFilterPreferenceManager.hasFolderOverride(this, currentDir.absolutePath)
        val folderState = if (hasFolderOverride) SortFilterPreferenceManager.loadForPath(this, currentDir.absolutePath) else null
        val savedMode = folderState?.viewMode ?: ViewModeManager.load(this)
        val currentSpan = (recyclerFiles.layoutManager as? androidx.recyclerview.widget.GridLayoutManager)?.spanCount
        val targetSpan = if (ViewModeManager.isGrid(savedMode)) ViewModeManager.spanCount(this, savedMode) else 1
        if (fileAdapter.viewMode != savedMode || (ViewModeManager.isGrid(savedMode) && currentSpan != targetSpan)) {
            applyViewMode(savedMode)
        }
        // Refresh file list so files created/modified in child activities
        // (image viewer, text viewer, etc.) appear immediately on return
        if (::currentDir.isInitialized && !isSearchActive) {
            loadDirectory(currentDir, preserveSelection = true)
        } else if (isSearchActive) {
            fileAdapter.notifyDataSetChanged()
        }
        // Show/hide paste FAB based on clipboard state or picker modes
        updatePasteFab()
        try {
            androidx.core.content.ContextCompat.registerReceiver(
                this,
                folderChangedReceiver,
                android.content.IntentFilter(InstantSyncWatcher.ACTION_FOLDER_CHANGED),
                androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED
            )
        } catch (_: Exception) {}

        if (isRemovableStorage) {
            checkRemovableDriveMounted()
            storageReceiver.onStorageChanged = {
                checkRemovableDriveMounted()
            }
            try {
                StorageEventReceiver.register(this, storageReceiver)
            } catch (_: Exception) {}
        }

        // Live index watcher & open-folder auto-refresh
        if (::currentDir.isInitialized) {
            updateActiveFolderWatch(SafFile.cleanSafPath(currentDir.absolutePath))
        }
        indexChangesJob?.cancel()
        if (UfmApplication.isIndexingRepositoryInitialized()) {
            indexChangesJob = lifecycleScope.launch {
                try {
                    UfmApplication.indexingRepository.indexChanges.collect { affectedDirs ->
                        if (isTransferring || isSearchActive || isCategoryMode || !::currentDir.isInitialized) return@collect
                        val curPath = SafFile.cleanSafPath(currentDir.absolutePath).trimEnd('/')
                        val matches = affectedDirs.any { dir ->
                            val d = dir.trimEnd('/')
                            d == curPath || (curPath.startsWith("$d/") && d.count { it == '/' } <= 3)
                        }
                        if (matches) {
                            indexRefreshDebounceJob?.cancel()
                            indexRefreshDebounceJob = lifecycleScope.launch {
                                kotlinx.coroutines.delay(400L)
                                if (!isFinishing && !isDestroyed && !isTransferring && !isSearchActive && ::currentDir.isInitialized) {
                                    loadDirectory(currentDir, preserveSelection = true)
                                }
                            }
                        }
                    }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (_: Exception) {}
            }
        }
    }

    override fun onPause() {
        super.onPause()
        tvHeaderFocusHintHelper?.dismiss()
        tvActionDrawer?.dismissSilently()
        indexChangesJob?.cancel()
        indexChangesJob = null
        indexRefreshDebounceJob?.cancel()
        indexRefreshDebounceJob = null
        updateActiveFolderWatch(null)
        fastNavHandler.removeCallbacks(resumeThumbnailsRunnable)
        try {
            unregisterReceiver(folderChangedReceiver)
        } catch (_: Exception) {}
        if (isRemovableStorage) {
            try {
                unregisterReceiver(storageReceiver)
            } catch (_: Exception) {}
        }

        recordCurrentLocation()
        if (!isCategoryMode && ::currentDir.isInitialized) {
            val pathStr = SafFile.cleanSafPath(currentDir.absolutePath)
            za.kilowatch.ultimatefilemanager.settings.FavoriteBadgeManager.markFolderSeenByPathAsync(applicationContext, pathStr)
        }
    }

    fun recordCurrentLocation() {
        val isAnyPicker = isPickerMode || isSyncFolderPickerMode || isAdvancedSyncFolderPickerMode ||
                isAdvancedSyncDestPickerMode || isCompressDestPickerMode || isExtractDestPickerMode ||
                isImageCompressDestPickerMode || isGifCreatorDestPickerMode || isLocationPickerMode ||
                isQuickTransferPickerMode || isShareDestPickerMode || isNotepadFolderPicker ||
                isScannerFolderPicker || isToolDestPicker || isViewerDestPicker || isTorrentDownloadLocationPicker || isAutoBackupFolderPicker || isSafCopyDestPickerMode || isSupportAttachmentPicker ||
                isFromSearch

        val isFavoriteShortcut = LastLocationManager.isFromFavoriteShortcut(intent)

        if (!isAnyPicker && !isFavoriteShortcut && ::rootPath.isInitialized && ::currentDir.isInitialized) {
            LastLocationManager.recordFileBrowser(
                context = this,
                mountPath = rootPath,
                currentPath = currentDir.absolutePath,
                storageLabel = storageLabel,
                storageId = storageId,
                storageType = storageType,
                isRemovable = isRemovableStorage,
                isRoot = isRootStorage
            )
        }
    }

    override fun onDestroy() {
        browserGuideController?.dismiss(markSeen = false)
        protectedGuidanceDialog?.dismiss()
        protectedGuidanceDialog = null
        super.onDestroy()
        storageSpaceJob?.cancel()
        if (::fileAdapter.isInitialized) {
            fileAdapter.cancelPendingJobs()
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
        if (isCategoryMode) {
            outState.putBoolean(EXTRA_IS_CATEGORY_MODE, isCategoryMode)
            outState.putString(EXTRA_CATEGORY_NAME, categoryName)
            outState.putInt(EXTRA_FILTER_TYPE, categoryFilterType.ordinal)
            outState.putInt("CURRENT_FILTER_TYPE", filterType.ordinal)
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

    private fun applyLeftHandedFabSettings() {
        updateFabPositions()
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
        btnHide?.visibility = if (pm.isIconEnabled(this, pm.KEY_HIDE)) View.VISIBLE else View.GONE
        btnUnhide?.visibility = if (pm.isIconEnabled(this, pm.KEY_UNHIDE)) View.VISIBLE else View.GONE
        btnCompress?.visibility = if (pm.isIconEnabled(this, pm.KEY_COMPRESS)) View.VISIBLE else View.GONE
        btnImageCompress?.visibility = View.GONE
        btnSelectAll.visibility = if (pm.isIconEnabled(this, pm.KEY_SELECT_ALL)) View.VISIBLE else View.GONE
        btnDelete.visibility = if (pm.isIconEnabled(this, pm.KEY_DELETE)) View.VISIBLE else View.GONE
        findViewById<View>(R.id.btnCreateNew)?.visibility = if (pm.isIconEnabled(this, pm.KEY_CREATE_NEW)) View.VISIBLE else View.GONE

        val isIndexed = UfmApplication.indexingRepository.isStorageFullyIndexed(storageId)
        findViewById<View>(R.id.btnRefreshIndex)?.visibility = if (isIndexed) View.VISIBLE else View.GONE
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

    private fun showConfirmExtractLocalFolderDialog() {
        val path = currentDir.absolutePath
        val folderName = if (currentDir.name.isNotEmpty()) currentDir.name else path
        showFolderConfirmDialog(
            heroIconRes = R.drawable.ic_extract,
            title = getString(R.string.extract_here),
            subtitle = "Choose destination for archive extraction",
            folderName = folderName,
            path = path,
            description = getString(R.string.extract_contents_to_path, path),
            actionText = getString(R.string.extract_here_1),
            actionIconRes = R.drawable.ic_extract
        ) {
            val result = Intent().apply {
                putExtra(RESULT_SELECTED_LOCAL_PATH, path)
                putExtra(RESULT_SELECTED_PATH, path)
            }
            setResult(RESULT_OK, result)
            finish()
        }
    }

    private fun confirmSmartSortFolder() {
        val path = currentDir.absolutePath
        if (!isHighRiskFolder(path)) {
            returnSmartSortResult(path)
            return
        }
        val folderName = if (currentDir.name.isNotEmpty()) currentDir.name else path
        showFolderConfirmDialog(
            heroIconRes = R.drawable.ic_warning,
            title = getString(R.string.smart_sort_warning_title),
            subtitle = "High-Risk Directory Warning",
            folderName = folderName,
            path = path,
            description = getString(R.string.smart_sort_warning_message, path),
            actionText = getString(R.string.btn_continue),
            actionIconRes = R.drawable.ic_warning
        ) {
            returnSmartSortResult(path)
        }
    }

    private fun returnSmartSortResult(path: String) {
        Intent().apply { putExtra(RESULT_SELECTED_LOCAL_PATH, path) }
            .let { setResult(RESULT_OK, it); finish() }
    }

    private fun isHighRiskFolder(path: String): Boolean {
        val normalized = path.trimEnd('/').lowercase()
        return normalized in setOf(
            "/", "/system", "/data", "/cache", "/vendor",
            "/dev", "/proc", "/sys", "/etc", "/sbin",
            "/storage/emulated", "/storage/emulated/0",
            "/storage/emulated/0/android",
            "/storage/emulated/0/data",
            "/storage/emulated/0/obb"
        )
    }

    private fun showConfirmCompressLocalFolderDialog() {
        val path = currentDir.absolutePath
        val folderName = if (currentDir.name.isNotEmpty()) currentDir.name else path
        showFolderConfirmDialog(
            heroIconRes = R.drawable.ic_compress,
            title = getString(R.string.compress_here),
            subtitle = "Choose destination folder for archive",
            folderName = folderName,
            path = path,
            description = getString(R.string.save_archive_to_path, path),
            actionText = getString(R.string.use_this_folder),
            actionIconRes = R.drawable.ic_compress
        ) {
            val result = Intent().apply {
                putExtra(RESULT_SELECTED_LOCAL_PATH, path)
                putExtra(RESULT_SELECTED_PATH, path)
            }
            setResult(RESULT_OK, result)
            finish()
        }
    }

    private fun showConfirmImageCompressLocalFolderDialog() {
        val path = currentDir.absolutePath
        val folderName = if (currentDir.name.isNotEmpty()) currentDir.name else path
        showFolderConfirmDialog(
            heroIconRes = R.drawable.ic_compress_image,
            title = getString(R.string.compress_here),
            subtitle = "Choose destination folder for compressed images",
            folderName = folderName,
            path = path,
            description = getString(R.string.save_archive_to_path, path),
            actionText = getString(R.string.use_this_folder_image),
            actionIconRes = R.drawable.ic_compress_image
        ) {
            val result = Intent().apply {
                putExtra(RESULT_SELECTED_LOCAL_PATH, path)
                putExtra(RESULT_SELECTED_PATH, path)
            }
            setResult(RESULT_OK, result)
            finish()
        }
    }

    private fun showConfirmGifCreatorLocalFolderDialog() {
        val path = currentDir.absolutePath
        val folderName = if (currentDir.name.isNotEmpty()) currentDir.name else path
        showFolderConfirmDialog(
            heroIconRes = R.drawable.ic_gif,
            title = getString(R.string.gif_creator_title),
            subtitle = "Choose destination folder for generated GIF",
            folderName = folderName,
            path = path,
            description = getString(R.string.save_archive_to_path, path),
            actionText = getString(R.string.use_this_folder),
            actionIconRes = R.drawable.ic_gif
        ) {
            val result = Intent().apply {
                putExtra(RESULT_SELECTED_LOCAL_PATH, path)
                putExtra(RESULT_SELECTED_PATH, path)
            }
            setResult(RESULT_OK, result)
            finish()
        }
    }

    private fun showConfirmSyncLocalFolderDialog() {
        val path = currentDir.absolutePath
        val folderName = if (currentDir.name.isNotEmpty()) currentDir.name else path
        showFolderConfirmDialog(
            heroIconRes = R.drawable.ic_sync,
            title = getString(R.string.confirm_source_folder),
            subtitle = "Select source directory for folder sync",
            folderName = folderName,
            path = path,
            description = getString(R.string.use_folder_as_sync_source, path) + " " +
                getString(R.string.files_in_this_folder_will_be_backed_up_to_your_network_share),
            actionText = getString(R.string.btn_continue),
            actionIconRes = R.drawable.ic_sync
        ) {
            val result = Intent().apply {
                putExtra(RESULT_SELECTED_LOCAL_PATH, path)
                putExtra(RESULT_SELECTED_PATH, path)
            }
            setResult(RESULT_OK, result)
            finish()
        }
    }

    private fun showConfirmAdvancedSyncLocalFolderDialog() {
        val path = currentDir.absolutePath
        val folderName = if (currentDir.name.isNotEmpty()) currentDir.name else path
        showFolderConfirmDialog(
            heroIconRes = R.drawable.ic_sync_advanced,
            title = getString(R.string.confirm_source_folder),
            subtitle = "Select source directory for advanced sync profile",
            folderName = folderName,
            path = path,
            description = getString(R.string.use_folder_as_sync_source, path) + " " +
                getString(R.string.files_in_this_folder_will_be_backed_up_to_your_network_share),
            actionText = getString(R.string.btn_continue),
            actionIconRes = R.drawable.ic_sync_advanced
        ) {
            val result = Intent().apply {
                putExtra(RESULT_SELECTED_LOCAL_PATH, path)
                putExtra(RESULT_SELECTED_PATH, path)
            }
            setResult(RESULT_OK, result)
            finish()
        }
    }

    private fun showConfirmAdvancedSyncDestFolderDialog() {
        val path = currentDir.absolutePath
        val folderName = if (currentDir.name.isNotEmpty()) currentDir.name else path
        showFolderConfirmDialog(
            heroIconRes = R.drawable.ic_sync_advanced,
            title = getString(R.string.confirm_destination_folder),
            subtitle = "Select destination directory for advanced sync profile",
            folderName = folderName,
            path = path,
            description = getString(R.string.use_folder_as_sync_destination, path),
            actionText = getString(R.string.btn_continue),
            actionIconRes = R.drawable.ic_sync_advanced
        ) {
            val result = Intent().apply {
                putExtra(RESULT_SELECTED_LOCAL_PATH, path)
                putExtra(RESULT_SELECTED_PATH, path)
            }
            setResult(RESULT_OK, result)
            finish()
        }
    }

    private fun showConfirmLocationPickerLocalFolderDialog() {
        val path = currentDir.absolutePath
        val isSafExplicit = za.kilowatch.ultimatefilemanager.storage.SafTreeManager.isSafPath(path)
        val matchingSafLoc = if (isSafExplicit) {
            val locId = path.removePrefix("saf://").substringBefore('/')
            za.kilowatch.ultimatefilemanager.storage.SafLocationRepository.getLocationById(this, locId)
        } else {
            za.kilowatch.ultimatefilemanager.storage.SafLocationRepository.getLocations(this).firstOrNull { loc ->
                val disp = loc.getDisplayPath().trimEnd('/')
                disp.isNotEmpty() && (path == disp || path.startsWith("$disp/"))
            }
        }
        val isSaf = isSafExplicit || matchingSafLoc != null ||
                    za.kilowatch.ultimatefilemanager.storage.SafTreeManager.hasTreePermissionForPath(this, path)

        val resolvedUri = when {
            isSafExplicit -> path
            matchingSafLoc != null -> {
                val baseDisp = matchingSafLoc.getDisplayPath().trimEnd('/')
                val rel = path.removePrefix(baseDisp).trimStart('/')
                if (rel.isEmpty()) "saf://${matchingSafLoc.id}" else "saf://${matchingSafLoc.id}/$rel"
            }
            isSaf -> "saf://$path"
            else -> "file://$path"
        }

        val folderName = when {
            currentDir.name.isNotEmpty() -> currentDir.name
            matchingSafLoc != null -> matchingSafLoc.displayName
            else -> path.substringAfterLast('/').ifEmpty { path }
        }

        showFolderConfirmDialog(
            heroIconRes = R.drawable.ic_folder,
            title = getString(R.string.select_folder),
            subtitle = "Choose root storage location",
            folderName = folderName,
            path = path,
            description = getString(R.string.use_folder_as_default_location, path),
            actionText = getString(R.string.use_this_folder),
            actionIconRes = R.drawable.ic_folder
        ) {
            val result = Intent().apply {
                putExtra(RESULT_URI, resolvedUri)
                putExtra(RESULT_LABEL, folderName)
                putExtra(RESULT_TYPE, if (isSaf) "SAF" else "LOCAL")
                putExtra(RESULT_META_ID, matchingSafLoc?.id)
                putExtra(RESULT_SELECTED_LOCAL_PATH, path)
                putExtra(RESULT_SELECTED_PATH, path)
            }
            setResult(RESULT_OK, result)
            finish()
        }
    }

    private fun showConfirmSupportAttachmentDialog() {
        val path = selectedKeyFilePath ?: return
        val fileName = path.substringAfterLast('/')
        val isTv = za.kilowatch.ultimatefilemanager.util.DeviceUtils.isTvDevice(this)
        val layoutRes = if (isTv) R.layout.dialog_support_message_tv else R.layout.dialog_support_message
        val customView = layoutInflater.inflate(layoutRes, null)

        val dialog = com.google.android.material.dialog.MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(customView)
            .create()

        dialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(
            android.graphics.Color.TRANSPARENT
        ))

        val imgIcon = customView.findViewById<android.widget.ImageView>(R.id.imgDialogIcon)
        imgIcon.setImageResource(R.drawable.ic_add)
        imgIcon.imageTintList = android.content.res.ColorStateList.valueOf(getColor(R.color.ufm_primary))

        customView.findViewById<android.widget.TextView>(R.id.txtDialogTitle).text = getString(R.string.support_attach_file)
        customView.findViewById<android.widget.TextView>(R.id.txtDialogMessage).text = getString(R.string.support_file_attached, fileName)

        val btnPositive = customView.findViewById<android.view.View>(R.id.btnDialogPositive)
        if (btnPositive is android.widget.TextView) btnPositive.text = getString(R.string.support_attach_file)

        if (isTv && btnPositive is android.widget.Button) {
            val yellowCsl = android.content.res.ColorStateList.valueOf(ColorblindPalette.focusFillText(this))
            val defaultCsl = android.content.res.ColorStateList.valueOf(getColor(R.color.tv_text_primary))
            btnPositive.setTextColor(defaultCsl)
            btnPositive.setOnFocusChangeListener { _, hasFocus ->
                btnPositive.setTextColor(if (hasFocus) yellowCsl else defaultCsl)
                btnPositive.setBackgroundResource(
                    if (hasFocus) R.drawable.selector_tv_button_yellow else R.drawable.selector_tv_button
                )
            }
        }

        btnPositive.setOnClickListener {
            dialog.dismiss()
            val result = Intent().apply {
                putExtra(RESULT_SELECTED_LOCAL_PATH, path)
            }
            setResult(RESULT_OK, result)
            finish()
        }

        val btnNegative = customView.findViewById<android.view.View>(R.id.btnDialogNegative)
        btnNegative.visibility = android.view.View.VISIBLE
        if (btnNegative is android.widget.TextView) btnNegative.text = getString(R.string.cancel)

        if (isTv && btnNegative is android.widget.Button) {
            val yellowCsl = android.content.res.ColorStateList.valueOf(ColorblindPalette.focusFillText(this))
            val defaultCsl = android.content.res.ColorStateList.valueOf(getColor(R.color.tv_text_secondary))
            btnNegative.setTextColor(defaultCsl)
            btnNegative.setOnFocusChangeListener { _, hasFocus ->
                btnNegative.setTextColor(if (hasFocus) yellowCsl else defaultCsl)
                btnNegative.setBackgroundResource(
                    if (hasFocus) R.drawable.selector_tv_button_yellow else R.drawable.selector_tv_button
                )
            }
        }

        btnNegative.setOnClickListener {
            dialog.dismiss()
        }

        dialog.show()
        if (isTv) {
            btnPositive.requestFocus()
        }
    }

    private fun showConfirmKeyfilePickedDialog() {
        val path = selectedKeyFilePath ?: return
        val fileName = java.io.File(path).name
        showFolderConfirmDialog(
            heroIconRes = R.drawable.ic_lock,
            title = getString(R.string.use_this_key_file),
            subtitle = "Public Key Authentication",
            folderName = fileName,
            path = path,
            description = getString(R.string.use_key_file_confirm, path),
            actionText = getString(R.string.use_this_key_file),
            actionIconRes = R.drawable.ic_lock
        ) {
            val result = Intent().apply {
                putExtra(RESULT_SELECTED_PATH, path)
            }
            setResult(RESULT_OK, result)
            finish()
        }
    }

    private fun showConfirmCertPickedDialog() {
        val path = selectedKeyFilePath ?: return
        val fileName = java.io.File(path).name

        val dialogView = layoutInflater.inflate((if (za.kilowatch.ultimatefilemanager.util.DeviceUtils.isTvDevice(this)) R.layout.dialog_confirm_use_cert_tv else R.layout.dialog_confirm_use_cert), null)
        val txtFileName = dialogView.findViewById<TextView>(R.id.txtCertFileName)
        val txtPath = dialogView.findViewById<TextView>(R.id.txtCertPath)
        val btnConfirm = dialogView.findViewById<View>(R.id.btnConfirmUseCert)
        val btnCancel = dialogView.findViewById<View>(R.id.btnCancelUseCert)

        txtFileName?.text = fileName
        txtPath?.text = path

        val dialog = com.google.android.material.dialog.MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(dialogView)
            .create()
        dialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))

        btnConfirm?.setOnClickListener {
            dialog.dismiss()
            val result = Intent().apply {
                putExtra(RESULT_SELECTED_PATH, path)
            }
            setResult(RESULT_OK, result)
            finish()
        }

        btnCancel?.setOnClickListener {
            dialog.dismiss()
        }

        dialog.show()
    }

    private fun showConfirmNetworkCacheFolderDialog() {
        val path = currentDir.absolutePath
        val folderName = if (currentDir.name.isNotEmpty()) currentDir.name else path
        showFolderConfirmDialog(
            heroIconRes = R.drawable.ic_folder,
            title = getString(R.string.nt_use_this_folder_for_caching),
            subtitle = getString(R.string.nt_cache_folder_guide_title),
            folderName = folderName,
            path = path,
            description = getString(R.string.nt_confirm_cache_folder_msg, path),
            actionText = getString(R.string.nt_use_this_folder_for_caching),
            actionIconRes = R.drawable.ic_folder
        ) {
            val result = Intent().apply {
                putExtra(RESULT_SELECTED_LOCAL_PATH, path)
            }
            setResult(RESULT_OK, result)
            finish()
        }
    }

    private fun showConfirmLocalCacheFolderDialog() {
        val path = currentDir.absolutePath
        val folderName = if (currentDir.name.isNotEmpty()) currentDir.name else path
        showFolderConfirmDialog(
            heroIconRes = R.drawable.ic_folder,
            title = getString(R.string.lt_use_this_folder_for_caching),
            subtitle = getString(R.string.lt_cache_folder_guide_title),
            folderName = folderName,
            path = path,
            description = getString(R.string.lt_confirm_cache_folder_msg, path),
            actionText = getString(R.string.lt_use_this_folder_for_caching),
            actionIconRes = R.drawable.ic_folder
        ) {
            val result = Intent().apply {
                putExtra(RESULT_SELECTED_LOCAL_PATH, path)
            }
            setResult(RESULT_OK, result)
            finish()
        }
    }

    private fun showConfirmShareDestDialog() {
        val path = currentDir.absolutePath
        val folderName = if (currentDir.name.isNotEmpty()) currentDir.name else path
        showFolderConfirmDialog(
            heroIconRes = R.drawable.ic_folder,
            title = getString(R.string.use_this_folder),
            subtitle = "Save Incoming Files",
            folderName = folderName,
            path = path,
            description = getString(R.string.share_receive_confirm, path),
            actionText = getString(R.string.use_this_folder),
            actionIconRes = R.drawable.ic_folder
        ) {
            val result = Intent().apply {
                putExtra(RESULT_SELECTED_LOCAL_PATH, path)
                putExtra(RESULT_SELECTED_PATH, path)
            }
            setResult(RESULT_OK, result)
            finish()
        }
    }

    private fun showConfirmNotepadFolderDialog() {
        val path = currentDir.absolutePath
        val folderName = if (currentDir.name.isNotEmpty()) currentDir.name else path
        showFolderConfirmDialog(
            heroIconRes = R.drawable.ic_folder,
            title = getString(R.string.use_this_folder),
            subtitle = "Notepad Save Destination",
            folderName = folderName,
            path = path,
            description = getString(R.string.notepad_folder_picker_title),
            actionText = getString(R.string.use_this_folder),
            actionIconRes = R.drawable.ic_folder
        ) {
            val result = Intent().apply {
                putExtra(RESULT_SELECTED_LOCAL_PATH, path)
                putExtra(RESULT_SELECTED_PATH, path)
            }
            setResult(RESULT_OK, result)
            finish()
        }
    }

    private fun showConfirmToolDestDialog() {
        val path = currentDir.absolutePath
        val folderName = if (currentDir.name.isNotEmpty()) currentDir.name else path
        showFolderConfirmDialog(
            heroIconRes = R.drawable.ic_tools_hub,
            title = getString(R.string.tool_dest_picker_confirm_title),
            subtitle = getString(R.string.tools_hub_title),
            folderName = folderName,
            path = path,
            description = getString(R.string.tool_dest_picker_confirm_message, path),
            actionText = getString(R.string.tool_dest_picker_confirm_btn),
            actionIconRes = R.drawable.ic_check
        ) {
            val result = Intent().apply {
                putExtra(RESULT_SELECTED_LOCAL_PATH, path)
                putExtra(RESULT_SELECTED_PATH, path)
            }
            setResult(RESULT_OK, result)
            finish()
        }
    }

    private fun updateMultiPickerFab() {
        val count = multiPickedPaths.size
        if (count > 0) {
            fabPaste.text = getString(R.string.tool_picker_confirm_files, count)
            fabPaste.setIconResource(R.drawable.ic_check)
            fabPaste.visibility = View.VISIBLE
            fabPaste.setOnClickListener {
                val resultIntent = Intent().apply {
                    putStringArrayListExtra(RESULT_SELECTED_PATHS, ArrayList(multiPickedPaths))
                }
                setResult(RESULT_OK, resultIntent)
                finish()
            }
        } else {
            fabPaste.visibility = View.GONE
        }
    }

    private fun showConfirmScannerFolderDialog() {
        val path = currentDir.absolutePath
        val folderName = if (currentDir.name.isNotEmpty()) currentDir.name else path
        showFolderConfirmDialog(
            heroIconRes = R.drawable.ic_scanner,
            title = getString(R.string.scanner_use_this_folder),
            subtitle = "Document Scanner Destination",
            folderName = folderName,
            path = path,
            description = getString(R.string.scanner_folder_picker_title),
            actionText = getString(R.string.scanner_use_this_folder),
            actionIconRes = R.drawable.ic_scanner
        ) {
            val result = Intent().apply {
                putExtra(RESULT_SELECTED_LOCAL_PATH, path)
                putExtra(RESULT_SELECTED_PATH, path)
            }
            setResult(RESULT_OK, result)
            finish()
        }
    }

    private fun showConfirmViewerDestDialog() {
        val path = currentDir.absolutePath
        val folderName = if (currentDir.name.isNotEmpty()) currentDir.name else path
        showFolderConfirmDialog(
            heroIconRes = R.drawable.ic_folder,
            title = getString(R.string.viewer_picker_confirm_title),
            subtitle = getString(R.string.viewer_picker_confirm_subtitle),
            folderName = folderName,
            path = path,
            description = getString(R.string.viewer_picker_confirm_desc),
            actionText = getString(R.string.viewer_picker_fab_text),
            actionIconRes = R.drawable.ic_check_circle
        ) {
            val result = Intent().apply {
                putExtra(RESULT_SELECTED_LOCAL_PATH, path)
                putExtra(RESULT_SELECTED_PATH, path)
            }
            setResult(RESULT_OK, result)
            finish()
        }
    }

    private fun showConfirmDownloadLocationDialog() {
        val path = currentDir.absolutePath
        val folderName = if (currentDir.name.isNotEmpty()) currentDir.name else path
        showFolderConfirmDialog(
            heroIconRes = R.drawable.ic_folder,
            title = getString(R.string.torrent_location_confirm_title),
            subtitle = getString(R.string.torrent_location_confirm_subtitle),
            folderName = folderName,
            path = path,
            description = getString(R.string.torrent_location_confirm_desc),
            actionText = getString(R.string.torrent_location_picker_fab_text),
            actionIconRes = R.drawable.ic_check_circle
        ) {
            val result = Intent().apply {
                putExtra(RESULT_SELECTED_LOCAL_PATH, path)
                putExtra(RESULT_SELECTED_PATH, path)
            }
            setResult(RESULT_OK, result)
            finish()
        }
    }

    private fun showConfirmSafCopyDestDialog() {
        val path = currentDir.absolutePath
        val folderName = if (currentDir.name.isNotEmpty()) currentDir.name else path
        showFolderConfirmDialog(
            heroIconRes = R.drawable.ic_folder,
            title = getString(R.string.saf_copy_destination_confirm_title),
            subtitle = getString(R.string.saf_copy_destination_confirm_subtitle),
            folderName = folderName,
            path = path,
            description = getString(R.string.saf_copy_destination_confirm_message, path),
            actionText = getString(R.string.use_this_folder),
            actionIconRes = R.drawable.ic_folder
        ) {
            val result = Intent().apply {
                putExtra(RESULT_SELECTED_LOCAL_PATH, path)
            }
            setResult(RESULT_OK, result)
            finish()
        }
    }

    private fun showConfirmAutoBackupFolderDialog() {
        val path = currentDir.absolutePath
        val folderName = if (currentDir.name.isNotEmpty()) currentDir.name else path
        showFolderConfirmDialog(
            heroIconRes = R.drawable.ic_cloud,
            title = getString(R.string.auto_backup_location_confirm_title),
            subtitle = "Automatic Backup Destination",
            folderName = folderName,
            path = path,
            description = getString(R.string.auto_backup_location_confirm_message),
            actionText = getString(R.string.auto_backup_select_folder),
            actionIconRes = R.drawable.ic_cloud
        ) {
            val result = Intent().apply {
                putExtra(RESULT_SELECTED_LOCAL_PATH, path)
                putExtra(RESULT_SELECTED_PATH, path)
            }
            setResult(RESULT_OK, result)
            finish()
        }
    }

    // ── Quick Transfer helpers ──────────────────────────────────────────────────

    /**
     * Confirms the chosen folder and immediately triggers the file transfer.
     * The transfer engine reuses [performPaste]: currentDir is temporarily swapped
     * to the destination, paste is invoked, then currentDir is restored.
     */
    private fun showConfirmQuickTransferDialog(isMove: Boolean) {
        val path = currentDir.absolutePath
        val folderName = if (currentDir.name.isNotEmpty()) currentDir.name else path
        // In the picker instance pendingQuickTransferFiles is null — fall back to FileClipboard
        val fileCount = pendingQuickTransferFiles?.size ?: FileClipboard.totalItemCount()
        val titleRes = if (isMove) R.string.action_move_to else R.string.action_copy_to
        val msgRes   = if (isMove) R.string.quick_transfer_move_confirm else R.string.quick_transfer_copy_confirm
        val posRes   = if (isMove) R.string.quick_transfer_move_here else R.string.quick_transfer_copy_here
        val iconRes  = if (isMove) R.drawable.ic_move else R.drawable.ic_copy

        showFolderConfirmDialog(
            heroIconRes = iconRes,
            title = getString(titleRes),
            subtitle = if (isMove) "Move files to destination" else "Copy files to destination",
            folderName = folderName,
            path = path,
            description = getString(msgRes, fileCount),
            actionText = getString(posRes),
            actionIconRes = iconRes
        ) {
            quickTransferDestDir = currentDir
            performPaste()
        }
    }

    /**
     * Opens StorageBrowserActivity in Quick Transfer picker mode.
     * Stores the selected files and operation type for use when the result returns.
     */
    private fun launchQuickTransferPicker(files: List<File>, isMove: Boolean) {
        pendingQuickTransferFiles = files
        pendingQuickTransferIsMove = isMove
        fileAdapter.exitSelectionMode()
        // Pre-load FileClipboard so NetworkBrowserActivity.performPaste() can read it
        // directly when the user picks a network destination.
        FileClipboard.set(files, if (isMove) FileClipboard.Operation.MOVE else FileClipboard.Operation.COPY)
        val intent = android.content.Intent(this, StorageBrowserActivity::class.java).apply {
            putExtra(EXTRA_QUICK_TRANSFER_PICKER, true)
            putExtra(EXTRA_QUICK_TRANSFER_OP, if (isMove) "MOVE" else "COPY")
        }
        quickTransferLauncher.launch(intent)
    }

    private fun handleCopyOrCut(selected: List<File>, isMove: Boolean) {
        if (selected.isEmpty()) return
        if (za.kilowatch.ultimatefilemanager.settings.QuickTransferPreferenceManager.isEnabled(this)) {
            launchQuickTransferPicker(selected, isMove = isMove)
            return
        }

        val op = if (isMove) FileClipboard.Operation.MOVE else FileClipboard.Operation.COPY
        val recentSlot = FileClipboard.getRecentSlot()

        if (recentSlot == null) {
            FileClipboard.pushLocalSlot(selected, op, currentDir.absolutePath)
            fileAdapter.exitSelectionMode()
            showPremiumSnackbar(getString(if (isMove) R.string.clipboard_cut else R.string.clipboard_copied, selected.size))
            updatePasteFab()
        } else {
            fileAdapter.exitSelectionMode()
            val isOnTv = DeviceUtils.isTvDevice(this)
            val layoutRes = if (isOnTv) R.layout.dialog_clipboard_add_or_new_tv else R.layout.dialog_clipboard_add_or_new
            val itemLayoutRes = if (isOnTv) R.layout.item_clipboard_slot_choice_tv else R.layout.item_clipboard_slot_choice
            val dialogView = layoutInflater.inflate(layoutRes, null)
            val txtSubtitle = dialogView.findViewById<android.widget.TextView>(R.id.txtAddOrNewSubtitle)
            val recyclerSlots = dialogView.findViewById<androidx.recyclerview.widget.RecyclerView>(R.id.recyclerExistingSlots)
            val btnNewSlot = dialogView.findViewById<com.google.android.material.button.MaterialButton>(R.id.btnNewSlot)
            val btnCancel = dialogView.findViewById<com.google.android.material.button.MaterialButton>(R.id.btnCancelAddOrNew)

            txtSubtitle.text = getString(R.string.clipboard_slots_title, FileClipboard.slots.size, FileClipboard.totalItemCount())

            val dialog: android.app.Dialog = if (isOnTv) {
                MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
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

            val slotsList = FileClipboard.slots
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

                    if (isOnTv) {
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
                        FileClipboard.addLocalToSlot(slot.id, selected, op)
                        showPremiumSnackbar(getString(if (isMove) R.string.clipboard_cut else R.string.clipboard_copied, selected.size))
                        updatePasteFab()
                    }
                }
            }

            btnNewSlot.setOnClickListener {
                dialog.dismiss()
                if (FileClipboard.isFull) {
                    android.widget.Toast.makeText(this, R.string.clipboard_full_paste_first, android.widget.Toast.LENGTH_SHORT).show()
                } else {
                    FileClipboard.pushLocalSlot(selected, op, currentDir.absolutePath)
                    if (FileClipboard.slots.size == 9) {
                        android.widget.Toast.makeText(this, R.string.clipboard_warning_one_slot_left, android.widget.Toast.LENGTH_SHORT).show()
                    }
                    showPremiumSnackbar(getString(R.string.clipboard_slot_created, selected.size, FileClipboard.slots.size))
                    updatePasteFab()
                }
            }

            btnCancel.setOnClickListener {
                dialog.dismiss()
            }

            if (isOnTv) {
                dialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))
            }
            dialog.show()
        }
    }

    /**
     * Handles the result from the Quick Transfer destination picker.
     * Temporarily sets the clipboard to the pending files, swaps [currentDir] to
     * the chosen destination, calls [performPaste], then restores state.
     */
    private fun handleQuickTransferResult(result: androidx.activity.result.ActivityResult) {
        pendingQuickTransferFiles = null   // clear stash regardless of outcome

        if (result.resultCode != android.app.Activity.RESULT_OK) {
            // User cancelled â€” clear the clipboard we pre-loaded in launchQuickTransferPicker
            FileClipboard.clear()
            updatePasteFab()
            return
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
        loadDirectory(currentDir)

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

    /**
     * Fetches one page of category files from the Room DB and delivers them to the adapter.
     *
     * @param append  false → replaces the adapter list (first page); true → appends (subsequent pages)
     *
     * Each call advances [categoryPage] by 1.  Once the DB returns fewer than [CATEGORY_PAGE_SIZE]
     * rows, [categoryAllLoaded] is set to true so the scroll listener stops triggering new fetches.
     */
    private suspend fun loadCategoryPage(append: Boolean) {
        val db = UfmIndexingDatabase.getInstance(applicationContext)
        val dao = db.fileIndexDao()
        val offset = categoryPage * CATEGORY_PAGE_SIZE
        val effectiveFilter = getEffectiveFilterType()

        val fileIndices = withContext(Dispatchers.IO) {
            dao.getFilesByCategory(
                storageId  = storageId,
                filterType = effectiveFilter.ordinal,
                sortMode   = sortMode.ordinal,
                sortOrder  = sortOrder.ordinal,
                limit      = CATEGORY_PAGE_SIZE,
                offset     = offset
            )
        }

        // Mark exhausted if we got fewer rows than requested
        if (fileIndices.size < CATEGORY_PAGE_SIZE) {
            categoryAllLoaded = true
        }
        categoryPage++

        withContext(Dispatchers.IO) {
            val showHidden  = za.kilowatch.ultimatefilemanager.settings.HiddenFilesManager.isShowHiddenFilesEnabled
            val hiddenPaths = za.kilowatch.ultimatefilemanager.settings.HiddenFilesDatabase
                .getInstance(applicationContext).hiddenFileDao().getAllPaths().toSet()
            val files = fileIndices.map { index ->
                if (za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.canUseShizukuForPath(index.path)) {
                    za.kilowatch.ultimatefilemanager.storage.ShizukuFile(
                        parentPath = index.folderPath,
                        docName = index.filename,
                        isDir = index.isDirectory,
                        docLength = index.size,
                        docLastModified = index.lastModified
                    )
                } else if (za.kilowatch.ultimatefilemanager.storage.SafTreeManager.hasTreePermissionForPath(this@FileBrowserActivity, index.path) ||
                           za.kilowatch.ultimatefilemanager.storage.SafTreeManager.isSaf(this@FileBrowserActivity, index.path)) {
                    za.kilowatch.ultimatefilemanager.storage.SafFile(
                        parentPath = index.folderPath,
                        docName = index.filename,
                        isDir = index.isDirectory,
                        docLength = index.size,
                        docLastModified = index.lastModified
                    )
                } else {
                    File(index.path)
                }
            }.filter { file ->
                (file is za.kilowatch.ultimatefilemanager.storage.ShizukuFile ||
                 file is za.kilowatch.ultimatefilemanager.storage.SafFile ||
                 file.exists()) && isFileVisible(file, showHidden, hiddenPaths)
            }
            val processed = sortAndFilterFiles(files)

            withContext(Dispatchers.Main) {
                if (append) {
                    fileAdapter.appendList(processed)
                } else {
                    fileAdapter.submitList(processed, showAllAsIndexed = true, hiddenPaths = hiddenPaths, showHidden = showHidden)
                    updateEmptyState(processed.isEmpty())
                    applyFileFocus()
                }
            }
        }
    }

    private var lastLoadedPath: String? = null
    private val folderScrollStates = mutableMapOf<String, FolderScrollState>()

    private fun saveCurrentFolderScroll(targetChildPath: String? = null) {
        if (!::recyclerFiles.isInitialized || !::currentDir.isInitialized) return
        val state = FolderScrollState.capture(recyclerFiles, targetChildPath)
        if (state != null) {
            folderScrollStates[currentDir.absolutePath] = state
        }
    }

    private fun submitAdapterList(action: () -> Unit) {
        val currentPath = currentDir.absolutePath
        val oldPath = lastLoadedPath
        val isNavigatingFolder = oldPath != null && oldPath != currentPath
        lastLoadedPath = currentPath

        // Lookup saved scroll state if returning to a previously visited folder
        val restoredFolderState = if (isNavigatingFolder) folderScrollStates[currentPath] else null

        val restoreScroll = {
            if (isNavigatingFolder) {
                if (restoredFolderState != null) {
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
                } else if (!isTv) {
                    recyclerFiles.post {
                        (recyclerFiles.layoutManager as? androidx.recyclerview.widget.LinearLayoutManager)
                            ?.scrollToPositionWithOffset(0, 0)
                    }
                }
            }
            // For same-folder updates (!isNavigatingFolder), DiffUtil natively maintains viewport stability without jitter.
        }

        val updateAdapter = {
            action()
            restoreScroll()
            if (::currentDir.isInitialized) {
                val currentFolder = currentDir.absolutePath
                val items = fileAdapter.getFiles()
                lifecycleScope.launch(Dispatchers.IO) {
                    try {
                        val mgr = za.kilowatch.ultimatefilemanager.settings.LocalThumbnailCacheManager(applicationContext)
                        mgr.warmCacheForFolder(currentFolder)
                        if (items.isNotEmpty()) {
                            mgr.pruneStaleThumbnails(currentFolder, items)
                        }
                    } catch (_: Throwable) {}
                }
            }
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

    private fun navigateBack() {
        // If in selection mode (outside multi-picker), exit it first
        if (fileAdapter.isSelectionMode && !(isPickerMode && isPickerMultiSelect)) {
            fileAdapter.exitSelectionMode()
            return
        }
        if (isSearchVisible || isSearchActive) {
            toggleSearch()
            return
        }
        if (currentDir.absolutePath != rootPath) {
            currentDir.parentFile?.let { parent ->
                loadDirectory(parent)
                return
            }
        }
        if (isTaskRoot) {
            val intent = Intent(this, za.kilowatch.ultimatefilemanager.storage.StorageBrowserActivity::class.java)
            za.kilowatch.ultimatefilemanager.util.AnimationHelper.startActivityWithTransition(this, intent)
        }
        finish()
        za.kilowatch.ultimatefilemanager.util.AnimationHelper.applyActivityCloseTransition(this)
    }

    private fun triggerReindex() {
        val ctx = this
        val currentPath = currentDir.absolutePath
        if (UfmApplication.indexingRepository.hasUserDeclinedIndexing(storageId) || storageId.isEmpty()) {
            loadDirectory(currentDir)
            android.widget.Toast.makeText(ctx, R.string.refresh, android.widget.Toast.LENGTH_SHORT).show()
            return
        }

        val isTv = DeviceUtils.isTvDevice(ctx)
        val optionsDialogView = LayoutInflater.from(ctx).inflate(
            if (isTv) R.layout.dialog_reindex_options_tv else R.layout.dialog_reindex_options, 
            null
        )

        val optionsDialog = com.google.android.material.dialog.MaterialAlertDialogBuilder(ctx, R.style.UFM_Dialog)
            .setView(optionsDialogView)
            .setCancelable(true)
            .create()

        optionsDialogView.findViewById<View>(R.id.btnOptionShallow).setOnClickListener {
            optionsDialog.dismiss()
            startReindexingFlow(currentPath, recursive = false)
        }

        optionsDialogView.findViewById<View>(R.id.btnOptionRecursive).setOnClickListener {
            optionsDialog.dismiss()
            startReindexingFlow(currentPath, recursive = true)
        }

        optionsDialogView.findViewById<View>(R.id.btnCancel).setOnClickListener {
            optionsDialog.dismiss()
        }

        optionsDialog.show()

        if (isTv) {
            optionsDialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))
            val widthPx = (800 * ctx.resources.displayMetrics.density).toInt()
            val screenWidth = ctx.resources.displayMetrics.widthPixels
            val finalWidth = minOf(widthPx, (screenWidth * 0.85).toInt())
            optionsDialog.window?.setLayout(finalWidth, android.view.WindowManager.LayoutParams.WRAP_CONTENT)
        }
    }

    private fun startReindexingFlow(currentPath: String, recursive: Boolean) {
        val ctx = this
        val dialogView = LayoutInflater.from(ctx).inflate((if (za.kilowatch.ultimatefilemanager.util.DeviceUtils.isTvDevice(ctx)) R.layout.dialog_reindex_progress_tv else R.layout.dialog_reindex_progress), null)
        
        val msgView = dialogView.findViewById<TextView>(R.id.txtMessage)
        if (recursive) {
            msgView.setText(R.string.reindexing_msg)
        } else {
            msgView.setText(R.string.reindex_option_shallow_desc)
        }

        val dialog = com.google.android.material.dialog.MaterialAlertDialogBuilder(ctx, R.style.UFM_Dialog)
            .setView(dialogView)
            .setCancelable(false)
            .create()

        dialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))
        dialog.show()

        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    UfmApplication.indexingRepository.reindexFolder(
                        folderPath = currentPath,
                        storageId = storageId,
                        storageType = storageType,
                        recursive = recursive
                    )
                }
                loadDirectory(currentDir)
                android.widget.Toast.makeText(ctx, R.string.reindexing_complete, android.widget.Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                Log.e("FileBrowser", "Re-index error: ${e.message}")
            } finally {
                dialog.dismiss()
            }
        }
    }

    @android.annotation.SuppressLint("InvalidSetHasFixedSize")
    private fun setupViews() {
        val isTv = DeviceUtils.isTvDevice(this)
        toolbar = findViewById(R.id.toolbar)
        recyclerFiles = findViewById(R.id.recyclerFiles)
        layoutEmpty = findViewById(R.id.layoutEmpty)
        lottieEmptyFolder = null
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
        btnHide = findViewById(R.id.btnHide)
        btnUnhide = findViewById(R.id.btnUnhide)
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



        // Apply custom toolbar action icons
        applyCustomToolbarIcons()

        btnSearchToggle = findViewById(R.id.btnSearchToggle)
        btnSearchToggle.setImageResource(R.drawable.ic_search)
        if (isTv) {
            btnSearchToggle.imageTintList = android.content.res.ColorStateList.valueOf(ColorblindPalette.denied(this)) // Initial state: red on TV
        }
        layoutSearchRow = findViewById(R.id.layoutSearchRow)
        edtSearch = findViewById(R.id.edtSearch)
        btnSearchClear = findViewById(R.id.btnSearchClear)

        // Modern back handling
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (browserGuideController?.onBackPressed() == true) {
                    return
                }
                if (isTransferring) {
                    showPremiumSnackbar(getString(R.string.please_wait_for_the_transfer_to_finish_or_press_cancel_on_the_dialog))
                    return
                }
                if (isFromSearch) {
                    if (fileAdapter.isSelectionMode) {
                        fileAdapter.exitSelectionMode()
                        return
                    }
                    if (isSearchVisible || isSearchActive) {
                        toggleSearch()
                        return
                    }
                    finish()
                    za.kilowatch.ultimatefilemanager.util.AnimationHelper.applyActivityCloseTransition(this@FileBrowserActivity)
                    return
                }
                navigateBack()
            }
        })

        if (isTv) {
            val iconTintFocused = android.content.res.ColorStateList.valueOf(
                ColorblindPalette.focusFillText(this)  // near-black
            )
            val iconTintDefault = android.content.res.ColorStateList.valueOf(
                getColor(R.color.tv_text_primary)  // white
            )

            fun wireTvIconBtn(id: Int, onClick: () -> Unit) {
                val btn = findViewById<android.widget.ImageView>(id) ?: return
                btn.imageTintList = iconTintDefault  // set initial white tint (app:tint removed from XML)
                btn.setOnClickListener { onClick() }
                btn.setOnFocusChangeListener { _, hasFocus ->
                    btn.imageTintList = if (hasFocus) iconTintFocused else iconTintDefault
                }
            }

            wireTvIconBtn(R.id.btnTvBack) { navigateBack() }
            wireTvIconBtn(R.id.btnCreateNew) { showCreateNewMenu() }
            
            val btnSortTv = findViewById<ImageView?>(R.id.btnSort)
            btnSortTv?.setOnClickListener { showSortFilterSheet() }
            btnSortTv?.setOnFocusChangeListener { _, hasFocus ->
                if (hasFocus) {
                    btnSortTv.imageTintList = iconTintFocused
                } else {
                    val hasOverride = SortFilterPreferenceManager.hasFolderOverride(this, currentDir.absolutePath)
                    btnSortTv.imageTintList = android.content.res.ColorStateList.valueOf(
                        if (hasOverride) ColorblindPalette.focusFill(this) else getColor(R.color.tv_text_primary)
                    )
                }
            }

            wireTvIconBtn(R.id.btnSearchToggle) { toggleSearch() }
            wireTvIconBtn(R.id.btnRefreshIndex) { triggerReindex() }
            wireTvIconBtn(R.id.btnViewToggle) {
                ViewModeManager.showSelectionDialog(this, fileAdapter.viewMode) { selectedMode ->
                    val folderKey = SortFilterPreferenceManager.folderKey(currentDir.absolutePath)
                    if (SortFilterPreferenceManager.hasFolderOverride(this, currentDir.absolutePath)) {
                        lifecycleScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                            val state = SortFilterPreferenceManager.loadForPath(this@FileBrowserActivity, currentDir.absolutePath)
                            if (state != null) {
                                SortFilterPreferenceManager.saveFolderSpecific(
                                    this@FileBrowserActivity, folderKey, currentDir.absolutePath,
                                    state.copy(viewMode = selectedMode), isNetwork = false
                                )
                            }
                        }
                    } else {
                        ViewModeManager.save(this, selectedMode)
                    }
                    applyViewMode(selectedMode)
                }
            }

            // Twin Window: launch with current directory as top pane (TV)
            wireTvIconBtn(R.id.btnTwinWindow) {
                val intent = Intent(this, TwinWindowActivity::class.java).apply {
                    putExtra(TwinWindowActivity.EXTRA_TOP_LOCAL_PATH, rootPath)
                    putExtra(TwinWindowActivity.EXTRA_TOP_LOCAL_LABEL, storageLabel)
                    putExtra(TwinWindowActivity.EXTRA_TOP_LOCAL_INITIAL_PATH, currentDir.absolutePath)
                }
                startActivity(intent)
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

            // FAB focus: toggle yellow bg + black text/icon on focus
            val fabYellowBg = android.content.res.ColorStateList.valueOf(ColorblindPalette.focusFill(this))
            val fabDefaultBg = fabPaste.backgroundTintList  // preserve original tint
            fabPaste.setOnFocusChangeListener { _, hasFocus ->
                fabPaste.backgroundTintList = if (hasFocus) fabYellowBg else fabDefaultBg
                fabPaste.setTextColor(
                    if (hasFocus) ColorblindPalette.focusFillText(this)
                    else getColor(R.color.tv_text_primary)
                )
                fabPaste.iconTint = if (hasFocus) iconTintFocused else iconTintDefault
            }
        } else {
            // Mobile: wire up header bar buttons directly
            val btnBack = findViewById<android.widget.ImageView>(R.id.btnTvBack)
            btnBack?.setOnClickListener { navigateBack() }
            
            btnOptionsToggle = findViewById(R.id.btnOptionsToggle)
            btnOptionsToggle?.setImageResource(R.drawable.ic_more_vert)
            btnOptionsToggle?.setOnClickListener { v ->
                if (browserGuideController?.interceptTopBarClick(za.kilowatch.ultimatefilemanager.guide.BrowserGuideStep.MORE) == true) {
                    return@setOnClickListener
                }
                showMobileOptionsPopupMenu(v)
            }
            
            val btnCreateNew = findViewById<android.widget.ImageView>(R.id.btnCreateNew)
            btnCreateNew?.setOnClickListener {
                if (browserGuideController?.interceptTopBarClick(za.kilowatch.ultimatefilemanager.guide.BrowserGuideStep.CREATE_NEW) == true) {
                    return@setOnClickListener
                }
                showCreateNewMenu()
            }

            btnViewToggle = findViewById(R.id.btnViewToggle)
            if (!isTv) {
                btnViewToggle?.setOnClickListener {
                    if (browserGuideController?.interceptTopBarClick(za.kilowatch.ultimatefilemanager.guide.BrowserGuideStep.VIEW_MODE) == true) {
                        return@setOnClickListener
                    }
                    ViewModeManager.showSelectionDialog(this, fileAdapter.viewMode) { selectedMode ->
                        val folderKey = SortFilterPreferenceManager.folderKey(currentDir.absolutePath)
                        if (SortFilterPreferenceManager.hasFolderOverride(this, currentDir.absolutePath)) {
                            lifecycleScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                                val state = SortFilterPreferenceManager.loadForPath(this@FileBrowserActivity, currentDir.absolutePath)
                                if (state != null) {
                                    SortFilterPreferenceManager.saveFolderSpecific(
                                        this@FileBrowserActivity, folderKey, currentDir.absolutePath,
                                        state.copy(viewMode = selectedMode), isNetwork = false
                                    )
                                }
                            }
                        } else {
                            ViewModeManager.save(this, selectedMode)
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
            
            btnSearchToggle.setOnClickListener {
                if (browserGuideController?.interceptTopBarClick(za.kilowatch.ultimatefilemanager.guide.BrowserGuideStep.SEARCH) == true) {
                    return@setOnClickListener
                }
                toggleSearch()
            }

            findViewById<android.widget.ImageView>(R.id.btnRefreshIndex)?.setOnClickListener {
                if (browserGuideController?.interceptTopBarClick(za.kilowatch.ultimatefilemanager.guide.BrowserGuideStep.REFRESH_OR_INDEX) == true) {
                    return@setOnClickListener
                }
                triggerReindex()
            }

            setupMobileBrowserGuide()
            
            // Twin Window: launch with current directory as top pane
            findViewById<android.widget.ImageView>(R.id.btnTwinWindow)?.setOnClickListener {
                val intent = Intent(this, TwinWindowActivity::class.java).apply {
                    putExtra(TwinWindowActivity.EXTRA_TOP_LOCAL_PATH, rootPath)
                    putExtra(TwinWindowActivity.EXTRA_TOP_LOCAL_LABEL, storageLabel)
                    putExtra(TwinWindowActivity.EXTRA_TOP_LOCAL_INITIAL_PATH, currentDir.absolutePath)
                }
                startActivity(intent)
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
        }
        fileAdapter = FileAdapter(
            isTv = isTv,
            onItemClick = { file, transitionView ->
                if (file.isDirectory) {
                    saveCurrentFolderScroll(targetChildPath = file.absolutePath)
                    folderScrollStates.remove(file.absolutePath)
                    loadDirectory(file)
                } else if (isKeyfilePickerMode) {
                    selectedKeyFilePath = file.absolutePath
                    fabPaste.visibility = View.VISIBLE
                    fabPaste.text = getString(R.string.use_this_key_file)
                } else if (isCertPickerMode) {
                    selectedKeyFilePath = file.absolutePath
                    fabPaste.visibility = View.VISIBLE
                    fabPaste.text = getString(R.string.remote_use_ca)
                } else if (isSupportAttachmentPicker) {
                    selectedKeyFilePath = file.absolutePath
                    fabPaste.visibility = View.VISIBLE
                    fabPaste.text = getString(R.string.support_attach_file)
                    // Highlight the selected file
                    fileAdapter.focusedPath = file.absolutePath
                    fileAdapter.notifyDataSetChanged()
                } else if (isPickerMode && isPickerMultiSelect) {
                    val path = file.absolutePath
                    if (path in multiPickedPaths) {
                        multiPickedPaths.remove(path)
                    } else if (pickerMaxCount > 0 && multiPickedPaths.size >= pickerMaxCount) {
                        Toast.makeText(
                            this,
                            getString(R.string.tool_picker_max_limit, pickerMaxCount),
                            Toast.LENGTH_SHORT
                        ).show()
                    } else {
                        multiPickedPaths.add(path)
                    }
                    fileAdapter.syncPickerSelection(multiPickedPaths)
                    updateMultiPickerFab()
                } else if (isPickerMode) {
                    // Return selected file path to caller
                    val resultIntent = Intent().apply {
                        putExtra(RESULT_SELECTED_PATH, file.absolutePath)
                    }
                    setResult(RESULT_OK, resultIntent)
                    finish()
                } else {
                    openFile(file, transitionView)
                }
            },
            onSelectionChanged = { count ->
                if (!isPickerMode) {
                    updateSelectionBar(count)
                }
            }
        )

        fileAdapter.isSafUploadFilePickerMode = isSafUploadFilePickerMode
        fileAdapter.isPickerMode = isPickerMode
        recyclerFiles.setHasFixedSize(true)
        recyclerFiles.setItemViewCacheSize(12)
        (recyclerFiles.itemAnimator as? androidx.recyclerview.widget.SimpleItemAnimator)?.supportsChangeAnimations = false
        recyclerFiles.adapter = fileAdapter
        recyclerFiles.addOnScrollListener(object : androidx.recyclerview.widget.RecyclerView.OnScrollListener() {
            override fun onScrollStateChanged(rv: androidx.recyclerview.widget.RecyclerView, newState: Int) {
                super.onScrollStateChanged(rv, newState)
                if (newState == androidx.recyclerview.widget.RecyclerView.SCROLL_STATE_SETTLING ||
                    newState == androidx.recyclerview.widget.RecyclerView.SCROLL_STATE_DRAGGING) {
                    fastNavHandler.removeCallbacks(resumeThumbnailsRunnable)
                    fileAdapter.isFastNavigating = true
                } else if (newState == androidx.recyclerview.widget.RecyclerView.SCROLL_STATE_IDLE) {
                    fastNavHandler.removeCallbacks(resumeThumbnailsRunnable)
                    fastNavHandler.postDelayed(resumeThumbnailsRunnable, 150)
                }
            }

            override fun onScrolled(rv: androidx.recyclerview.widget.RecyclerView, dx: Int, dy: Int) {
                if (dy <= 0 || !isSearchActive || isLoadingMoreSearch || !hasMoreSearchResults) return
                val lm = rv.layoutManager as? androidx.recyclerview.widget.LinearLayoutManager ?: return
                val lastVisible = lm.findLastVisibleItemPosition()
                val total = rv.adapter?.itemCount ?: return
                if (total > 0 && lastVisible >= total - 5) {
                    loadMoreSearchResults()
                }
            }
        })
        fileAdapter.isGroupedByDate = za.kilowatch.ultimatefilemanager.settings.DateGroupPreferenceManager.isEnabled(this)

        if (!isTv) {
        keyboardShortcutHandler = KeyboardShortcutHandler(this, object : KeyboardShortcutHandler.KeyboardActionListener {
            override fun onMoveDown() {
                val currentPos = fileAdapter.findPosition(fileAdapter.focusedPath)
                val nextPos = if (currentPos == -1) 0 else (currentPos + 1).coerceAtMost(fileAdapter.itemCount - 1)
                val item = fileAdapter.getItemAt(nextPos) as? ListItem.FileEntry
                if (item != null) {
                    fileAdapter.focusedPath = item.javaFile.absolutePath
                    recyclerFiles.scrollToPosition(nextPos)
                }
            }

            override fun onMoveUp() {
                val currentPos = fileAdapter.findPosition(fileAdapter.focusedPath)
                val prevPos = if (currentPos == -1) 0 else (currentPos - 1).coerceAtLeast(0)
                val item = fileAdapter.getItemAt(prevPos) as? ListItem.FileEntry
                if (item != null) {
                    fileAdapter.focusedPath = item.javaFile.absolutePath
                    recyclerFiles.scrollToPosition(prevPos)
                }
            }

            override fun onOpen() {
                val path = fileAdapter.focusedPath
                if (path != null) {
                    val file = fileAdapter.getFiles().firstOrNull { it.absolutePath == path } ?: File(path)
                    if (file.isDirectory) {
                        saveCurrentFolderScroll(targetChildPath = file.absolutePath)
                        folderScrollStates.remove(file.absolutePath)
                        loadDirectory(file)
                    } else openFile(file, null)
                }
            }

            override fun onParentDir() {
                if (::currentDir.isInitialized && currentDir.absolutePath != rootPath) {
                    val parent = currentDir.parentFile
                    if (parent != null) loadDirectory(parent)
                } else {
                    finish()
                }
            }

            override fun onJumpTop() {
                if (fileAdapter.itemCount > 0) {
                    val item = fileAdapter.getItemAt(0) as? ListItem.FileEntry
                    if (item != null) {
                        fileAdapter.focusedPath = item.javaFile.absolutePath
                        recyclerFiles.scrollToPosition(0)
                    }
                }
            }

            override fun onJumpBottom() {
                if (fileAdapter.itemCount > 0) {
                    val lastIdx = fileAdapter.itemCount - 1
                    val item = fileAdapter.getItemAt(lastIdx) as? ListItem.FileEntry
                    if (item != null) {
                        fileAdapter.focusedPath = item.javaFile.absolutePath
                        recyclerFiles.scrollToPosition(lastIdx)
                    }
                }
            }

            override fun onGoToPath() {
                showGoToPathDialog()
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
                val selected = fileAdapter.getSelectedFiles().ifEmpty {
                    fileAdapter.focusedPath?.let { listOf(File(it)) } ?: emptyList()
                }
                if (selected.isNotEmpty()) handleCopyOrCut(selected, isMove = false)
            }

            override fun onCut() {
                val selected = fileAdapter.getSelectedFiles().ifEmpty {
                    fileAdapter.focusedPath?.let { listOf(File(it)) } ?: emptyList()
                }
                if (selected.isNotEmpty()) handleCopyOrCut(selected, isMove = true)
            }

            override fun onPaste() {
                if (FileClipboard.hasItems()) {
                    showClipboardSheet()
                }
            }

            override fun onDelete() {
                val selected = fileAdapter.getSelectedFiles().ifEmpty {
                    fileAdapter.focusedPath?.let { listOf(File(it)) } ?: emptyList()
                }
                if (selected.isNotEmpty()) {
                    findViewById<View?>(R.id.btnDelete)?.performClick()
                }
            }

            override fun onRename() {
                findViewById<View?>(R.id.btnRename)?.performClick()
            }

            override fun onNewFolder() {
                findViewById<View?>(R.id.btnCreateNew)?.performClick()
            }

            override fun onSearch() {
                findViewById<ImageView?>(R.id.btnSearchToggle)?.performClick()
            }

            override fun onToggleHidden() {
                za.kilowatch.ultimatefilemanager.settings.HiddenFilesManager.isShowHiddenFilesEnabled =
                    !za.kilowatch.ultimatefilemanager.settings.HiddenFilesManager.isShowHiddenFilesEnabled
                loadDirectory(currentDir)
            }

            override fun onRefresh() {
                lifecycleScope.launch(Dispatchers.IO) {
                    za.kilowatch.ultimatefilemanager.storage.SafTreeManager.invalidatePath(currentDir.absolutePath)
                    syncFolderWithIndex(currentDir)
                    withContext(Dispatchers.Main) {
                        loadDirectory(currentDir)
                        showPremiumSnackbar(getString(R.string.refresh))
                    }
                }
            }

            override fun onCheatsheet() {
                KeyboardShortcutDialog.show(this@FileBrowserActivity)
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

        // Picker mode FAB setup: configure and return early to avoid overwriting FAB click listeners
        if (isExtractDestPickerMode || isCompressDestPickerMode || isImageCompressDestPickerMode ||
            isGifCreatorDestPickerMode || isSyncFolderPickerMode || isAdvancedSyncFolderPickerMode ||
            isAdvancedSyncDestPickerMode || isLocationPickerMode || isNetworkCachePickerMode || isLocalCachePickerMode ||
            isQuickTransferPickerMode || isShareDestPickerMode || isNotepadFolderPicker ||
            isScannerFolderPicker || isToolDestPicker || isViewerDestPicker || isTorrentDownloadLocationPicker || isAutoBackupFolderPicker || isSafCopyDestPickerMode || isSupportAttachmentPicker ||
            isKeyfilePickerMode || isCertPickerMode || isSmartSortPickerMode) {
            layoutSelectionBar.visibility = View.GONE
            applyPickerFabState()
            if (isKeyfilePickerMode || isCertPickerMode || isSupportAttachmentPicker || isSmartSortPickerMode) {
                findViewById<android.widget.ImageView>(R.id.btnCreateNew)?.visibility = View.GONE
                findViewById<android.widget.ImageView>(R.id.btnViewToggle)?.visibility = View.GONE
                findViewById<android.widget.ImageView>(R.id.btnSort)?.visibility = View.GONE
            }
            return
        }

        // Hide editing controls in standard file picker mode
        if (isPickerMode) {
            layoutSelectionBar.visibility = View.GONE
            fabPaste.visibility = View.GONE
            findViewById<android.widget.ImageView>(R.id.btnCreateNew)?.visibility = View.GONE
            findViewById<android.widget.ImageView>(R.id.btnViewToggle)?.visibility = View.GONE
            findViewById<android.widget.ImageView>(R.id.btnSort)?.visibility = View.GONE
            return // Skip wiring selection/paste buttons
        }

        // Selection bar actions
        btnCloseSelection.setOnClickListener {
            fileAdapter.exitSelectionMode()
        }

        btnSelectAll.setOnClickListener {
            if (fileAdapter.isAllSelected()) {
                fileAdapter.deselectAll()
            } else {
                fileAdapter.selectAll()
            }
        }

        btnDelete.setOnClickListener {
            showDeleteConfirmation()
        }

        btnCopy.setOnClickListener {
            val selected = fileAdapter.getSelectedFiles()
            handleCopyOrCut(selected, isMove = false)
        }

        btnMove.setOnClickListener {
            val selected = fileAdapter.getSelectedFiles()
            handleCopyOrCut(selected, isMove = true)
        }

        btnRename.setOnClickListener {
            val selected = fileAdapter.getSelectedFiles()
            if (selected.isEmpty()) return@setOnClickListener
            if (selected.size == 1) {
                showRenameDialog(selected.first())
            } else if (!DeviceUtils.isTvDevice(this)) {
                val items = selected.map { BatchRenameItem.fromLocalFile(it) }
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

        btnShare?.setOnClickListener {
            val selected = fileAdapter.getSelectedFiles().filter { it.isFile }
            if (selected.isEmpty()) return@setOnClickListener
            shareFiles(selected)
        }

        btnCopyEncrypt?.setOnClickListener {
            val selected = fileAdapter.getSelectedFiles()
            if (selected.isNotEmpty()) {
                showVaultPickerForEncrypt(selected, isMove = false)
            }
        }

        btnMoveEncrypt?.setOnClickListener {
            val selected = fileAdapter.getSelectedFiles()
            if (selected.isNotEmpty()) {
                showVaultPickerForEncrypt(selected, isMove = true)
            }
        }
        
        btnFavorite?.setOnClickListener {
            val selected = fileAdapter.getSelectedFiles()
            if (selected.size == 1) {
                showFavoriteDialog(selected.first())
            }
        }

        btnCompress?.setOnClickListener {
            val selected = fileAdapter.getSelectedFiles()
            if (selected.isNotEmpty()) {
                showArchiveOptions(selected)
            }
        }

        btnExtract?.setOnClickListener {
            val selected = fileAdapter.getSelectedFiles()
            if (selected.isNotEmpty()) {
                performExtractHere(selected)
            }
        }

        btnImageCompress?.setOnClickListener {
            val selected = fileAdapter.getSelectedFiles()
            if (selected.isNotEmpty()) {
                startActivity(android.content.Intent(this, za.kilowatch.ultimatefilemanager.viewer.ImageCompressActivity::class.java).apply {
                    putStringArrayListExtra(
                        za.kilowatch.ultimatefilemanager.viewer.ImageCompressActivity.EXTRA_FILE_PATHS,
                        java.util.ArrayList(selected.map { it.absolutePath })
                    )
                })
            }
        }

        btnHide?.setOnClickListener {
            val selected = fileAdapter.getSelectedFiles()
            if (selected.isNotEmpty()) {
                lifecycleScope.launch(Dispatchers.IO) {
                    for (file in selected) {
                        za.kilowatch.ultimatefilemanager.settings.HiddenFilesManager.hide(file.absolutePath)
                    }
                    withContext(Dispatchers.Main) {
                        fileAdapter.exitSelectionMode()
                        loadDirectory(currentDir)
                        showPremiumSnackbar(getString(R.string.toast_hidden_success, selected.size))
                    }
                }
            }
        }



        btnUnhide?.setOnClickListener {
            val selected = fileAdapter.getSelectedFiles()
            if (selected.isNotEmpty()) {
                lifecycleScope.launch(Dispatchers.IO) {
                    for (file in selected) {
                        za.kilowatch.ultimatefilemanager.settings.HiddenFilesManager.unhide(file.absolutePath)
                    }
                    withContext(Dispatchers.Main) {
                        fileAdapter.exitSelectionMode()
                        loadDirectory(currentDir)
                        showPremiumSnackbar(getString(R.string.toast_unhidden_success, selected.size))
                    }
                }
            }
        }

        btnProtect?.setOnClickListener {
            val selected = fileAdapter.getSelectedFiles()
            if (selected.isNotEmpty()) {
                lifecycleScope.launch(Dispatchers.IO) {
                    for (file in selected) {
                        za.kilowatch.ultimatefilemanager.settings.ProtectedFilesManager.setProtected(this@FileBrowserActivity, file.absolutePath, protected = true)
                    }
                    withContext(Dispatchers.Main) {
                        fileAdapter.exitSelectionMode()
                        loadDirectory(currentDir)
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
                        za.kilowatch.ultimatefilemanager.settings.ProtectedFilesManager.setProtected(this@FileBrowserActivity, file.absolutePath, protected = false)
                    }
                    withContext(Dispatchers.Main) {
                        fileAdapter.exitSelectionMode()
                        loadDirectory(currentDir)
                        showPremiumSnackbar(getString(R.string.toast_unprotected_success, selected.size))
                    }
                }
            }
        }

        fabPaste.setOnClickListener {
            showClipboardSheet()
        }

        btnChecksum?.setOnClickListener {
            val files = fileAdapter.getSelectedFiles().filter { !it.isDirectory }
            if (files.isNotEmpty()) {
                fileAdapter.exitSelectionMode()
                val sources = files.map { za.kilowatch.ultimatefilemanager.checksum.LocalFileSource(it) }
                za.kilowatch.ultimatefilemanager.checksum.ChecksumDialogFragment.newInstance(sources)
                    .show(supportFragmentManager, za.kilowatch.ultimatefilemanager.checksum.ChecksumDialogFragment.TAG)
            }
        }


        fabProperties?.setOnClickListener {
            val selected = fileAdapter.getSelectedFiles()
            if (selected.isNotEmpty()) {
                val sheet = FilePropertiesBottomSheet.newInstanceForLocalFiles(selected)
                sheet.show(supportFragmentManager, FilePropertiesBottomSheet.TAG)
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

        // TV: attach floating focus hints to normal header icons and Close Selection
        if (DeviceUtils.isTvDevice(this)) {
            tvHeaderFocusHintHelper = za.kilowatch.ultimatefilemanager.ui.TvHeaderFocusHintHelper(this).apply {
                attachAll(
                    findViewById(R.id.btnTvBack),
                    findViewById(R.id.btnSort),
                    findViewById(R.id.btnViewToggle),
                    findViewById(R.id.btnCreateNew),
                    findViewById(R.id.btnSearchToggle),
                    findViewById(R.id.btnSearchClear),
                    findViewById(R.id.btnTwinWindow),
                    findViewById(R.id.btnRefreshIndex),
                    btnCloseSelection
                )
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
                handleCopyOrCut(selected, isMove = false)
            })
        }

        // 2. Move (Cut)
        if (pm.isIconEnabled(this, pm.KEY_MOVE)) {
            list.add(FileToolsBottomSheet.ActionItem("move", getString(R.string.action_move), R.drawable.ic_move, "toolbar_move") {
                handleCopyOrCut(selected, isMove = true)
            })
        }

        // Delete
        if (pm.isIconEnabled(this, pm.KEY_DELETE)) {
            list.add(FileToolsBottomSheet.ActionItem("delete", getString(R.string.action_delete), R.drawable.ic_delete, "toolbar_delete") {
                showDeleteConfirmation()
            })
        }

        // 3. Rename (strictly single-item on TV; Batch Rename on mobile only)
        if (pm.isIconEnabled(this, pm.KEY_RENAME) && (!forTv || count == 1)) {
            list.add(FileToolsBottomSheet.ActionItem("rename", getString(R.string.action_rename), R.drawable.ic_edit, "toolbar_rename") {
                if (selected.size == 1) {
                    showRenameDialog(selected.first())
                } else if (!forTv) {
                    val items = selected.map { BatchRenameItem.fromLocalFile(it) }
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
                    val mounted = DocumentProviderRepository.getMountedProviders(this)
                    showSelectMountedProviderForExportDialog(selected, mounted)
                })
            }

            // 4. Share
            if (pm.isIconEnabled(this, pm.KEY_SHARE)) {
                val shareable = selected.filter { it.isFile }
                if (shareable.isNotEmpty()) {
                    list.add(FileToolsBottomSheet.ActionItem("share", getString(R.string.action_share), R.drawable.ic_share, "toolbar_share") {
                        shareFiles(shareable)
                    })
                }
            }

            // 4a. Open With
            if (count == 1 && selected.first().isFile && pm.isIconEnabled(this, pm.KEY_OPEN_WITH)) {
                list.add(FileToolsBottomSheet.ActionItem("open_with", getString(R.string.toolbar_open_with), R.drawable.ic_apps, "toolbar_open_with") {
                    FileViewerRouter.showOpenWithDialog(this, selected.first(), isNetwork = false)
                })
            }

            // 4b. Open As
            if (count == 1 && selected.first().isFile && pm.isIconEnabled(this, pm.KEY_OPEN_AS)) {
                list.add(FileToolsBottomSheet.ActionItem("open_as", getString(R.string.toolbar_open_as), R.drawable.ic_apps, "toolbar_open_as") {
                    OpenAsBottomSheet.newInstance(selected.first().absolutePath, selected.first().name, false)
                        .show(supportFragmentManager, OpenAsBottomSheet.TAG)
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

            // Add to Existing Archive
            list.add(FileToolsBottomSheet.ActionItem("add_to_existing_archive", getString(R.string.action_add_to_existing_archive), R.drawable.ic_compress, "toolbar_add_to_archive") {
                showAddToExistingArchive(selected)
            })

            // Paste into this Archive (if exactly 1 writable archive selected and clipboard has items)
            if (selected.size == 1 && ArchiveManager.isWritableArchive(selected.first()) && FileClipboard.hasItems()) {
                val clipFiles = FileClipboard.files
                val isMove = FileClipboard.slots.any { slot ->
                    slot.items.any { it.operation == FileClipboard.Operation.MOVE }
                }
                val pasteLabel = if (isMove) {
                    getString(R.string.move_to_archive_count, clipFiles.size)
                } else {
                    getString(R.string.copy_to_archive_count, clipFiles.size)
                }
                val pasteIcon = if (isMove) R.drawable.ic_move else R.drawable.ic_paste
                list.add(FileToolsBottomSheet.ActionItem("paste_into_archive", pasteLabel, pasteIcon, "toolbar_paste_into_archive") {
                    confirmPasteIntoArchiveFromBrowser(selected.first())
                })
            }

            // Extract Here
            val hasArchiveSelected = selected.any { ArchiveManager.isSupportedArchive(it) }
            if (hasArchiveSelected && pm.isIconEnabled(this, pm.KEY_EXTRACT)) {
                list.add(FileToolsBottomSheet.ActionItem("extract_here", getString(R.string.action_extract_here), R.drawable.ic_extract, "toolbar_extract") {
                    performExtractHere(selected)
                })
            }

            // 7. Compress Image
            val allImages = selected.isNotEmpty() && selected.all {
                it.extension.lowercase() in za.kilowatch.ultimatefilemanager.viewer.FileViewerRouter.IMAGE_EXTENSIONS
            }
            if (allImages && pm.isIconEnabled(this, pm.KEY_IMAGE_COMPRESS)) {
                list.add(FileToolsBottomSheet.ActionItem("image_compress", getString(R.string.action_compress_image), R.drawable.ic_compress_image, "toolbar_image_compress") {
                    startActivity(Intent(this, za.kilowatch.ultimatefilemanager.viewer.ImageCompressActivity::class.java).apply {
                        putStringArrayListExtra(
                            za.kilowatch.ultimatefilemanager.viewer.ImageCompressActivity.EXTRA_FILE_PATHS,
                            ArrayList(selected.map { it.absolutePath })
                        )
                    })
                })
            }

            // Create GIF (Requires 2+ images)
            val canCreateGif = selected.size >= 2 && allImages
            if (canCreateGif && pm.isIconEnabled(this, pm.KEY_CREATE_GIF)) {
                list.add(FileToolsBottomSheet.ActionItem("create_gif", getString(R.string.action_create_gif), R.drawable.ic_gif, "toolbar_create_gif") {
                    startActivity(Intent(this, za.kilowatch.ultimatefilemanager.viewer.GifCreatorActivity::class.java).apply {
                        putStringArrayListExtra(
                            za.kilowatch.ultimatefilemanager.viewer.GifCreatorActivity.EXTRA_FILE_PATHS,
                            ArrayList(selected.map { it.absolutePath })
                        )
                    })
                })
            }

            // Extract Subtitles from Video
            if (count == 1 && selected.first().isFile && FileViewerRouter.isVideo(selected.first().extension) &&
                za.kilowatch.ultimatefilemanager.media.FFmpegMediaHelper.isAvailable() &&
                pm.isIconEnabled(this, pm.KEY_EXTRACT_SUBTITLES)) {
                list.add(FileToolsBottomSheet.ActionItem("extract_subtitles", getString(R.string.toolbar_extract_subtitles), R.drawable.ic_subtitles, "toolbar_extract_subtitles") {
                    extractSubtitlesFromVideo(selected.first())
                })
            }

            // Extract Audio from Video
            if (count == 1 && selected.first().isFile && FileViewerRouter.isVideo(selected.first().extension) &&
                za.kilowatch.ultimatefilemanager.media.FFmpegMediaHelper.isAvailable() &&
                pm.isIconEnabled(this, pm.KEY_EXTRACT_AUDIO)) {
                list.add(FileToolsBottomSheet.ActionItem("extract_audio", getString(R.string.toolbar_extract_audio), R.drawable.ic_audio_track, "toolbar_extract_audio") {
                    extractAudioFromVideo(selected.first())
                })
            }

            // Convert Video to MP4
            if (count == 1 && selected.first().isFile && FileViewerRouter.isVideo(selected.first().extension) &&
                za.kilowatch.ultimatefilemanager.media.FFmpegMediaHelper.isAvailable() &&
                pm.isIconEnabled(this, pm.KEY_CONVERT_TO_MP4)) {
                list.add(FileToolsBottomSheet.ActionItem("convert_to_mp4", getString(R.string.toolbar_convert_to_mp4), R.drawable.ic_convert_video, "toolbar_convert_to_mp4") {
                    convertVideoToMp4(selected.first())
                })
            }

            // Photo EXIF Cleaner & Renamer (Mobile Only)
            if (allImages && !DeviceUtils.isTvDevice(this) && pm.isIconEnabled(this, pm.KEY_EXIF_TOOLS)) {
                list.add(FileToolsBottomSheet.ActionItem("exif_tools", getString(R.string.action_exif_cleaner_renamer), R.drawable.ic_exif_cleaner, "toolbar_exif_cleaner") {
                    startActivity(Intent(this, za.kilowatch.ultimatefilemanager.viewer.ExifToolsActivity::class.java).apply {
                        putStringArrayListExtra(
                            za.kilowatch.ultimatefilemanager.viewer.ExifToolsActivity.EXTRA_FILE_PATHS,
                            ArrayList(selected.map { it.absolutePath })
                        )
                    })
                })
            }

            // Tools Hub (PDF, Image, Video & Audio Suite)
            if (pm.isIconEnabled(this, pm.KEY_TOOLS_HUB)) {
                list.add(FileToolsBottomSheet.ActionItem("tools_hub", getString(R.string.tools_hub_title), R.drawable.ic_tools_hub, "toolbar_tools_hub") {
                    val paths = ArrayList(selected.filter { it.isFile }.map { it.absolutePath })
                    fileAdapter.exitSelectionMode()
                    startActivity(Intent(this, za.kilowatch.ultimatefilemanager.tools.hub.ToolsHubActivity::class.java).apply {
                        putStringArrayListExtra(
                            za.kilowatch.ultimatefilemanager.tools.hub.ToolsHubActivity.EXTRA_PRESELECTED_PATHS,
                            paths
                        )
                    })
                })
            }

            // Wallpaper (Single image file, mobile only)
            val isSingleImage = count == 1 && selected.first().isFile &&
                selected.first().extension.lowercase() in za.kilowatch.ultimatefilemanager.viewer.FileViewerRouter.IMAGE_EXTENSIONS
            if (isSingleImage && !DeviceUtils.isTvDevice(this)) {
                val imageFile = selected.first()

                // Set Home Wallpaper
                if (pm.isIconEnabled(this, pm.KEY_SET_HOME_WALLPAPER)) {
                    list.add(FileToolsBottomSheet.ActionItem("set_home_wallpaper", getString(R.string.action_set_home_wallpaper), R.drawable.ic_wallpaper_home, "toolbar_set_home_wallpaper") {
                        za.kilowatch.ultimatefilemanager.util.WallpaperHelper.showConfirmDialog(
                            this@FileBrowserActivity,
                            imageFile.name,
                            android.app.WallpaperManager.FLAG_SYSTEM
                        ) {
                            lifecycleScope.launch(Dispatchers.IO) {
                                val success = za.kilowatch.ultimatefilemanager.util.WallpaperHelper.setWallpaper(
                                    this@FileBrowserActivity,
                                    imageFile,
                                    android.app.WallpaperManager.FLAG_SYSTEM
                                )
                                withContext(Dispatchers.Main) {
                                    fileAdapter.exitSelectionMode()
                                    val msg = if (success) getString(R.string.toast_wallpaper_set_home_success) else getString(R.string.toast_wallpaper_set_failed)
                                    showPremiumSnackbar(msg)
                                }
                            }
                        }
                    })
                }

                // Set Lock Wallpaper
                if (pm.isIconEnabled(this, pm.KEY_SET_LOCK_WALLPAPER)) {
                    list.add(FileToolsBottomSheet.ActionItem("set_lock_wallpaper", getString(R.string.action_set_lock_wallpaper), R.drawable.ic_wallpaper_lock, "toolbar_set_lock_wallpaper") {
                        za.kilowatch.ultimatefilemanager.util.WallpaperHelper.showConfirmDialog(
                            this@FileBrowserActivity,
                            imageFile.name,
                            android.app.WallpaperManager.FLAG_LOCK
                        ) {
                            lifecycleScope.launch(Dispatchers.IO) {
                                val success = za.kilowatch.ultimatefilemanager.util.WallpaperHelper.setWallpaper(
                                    this@FileBrowserActivity,
                                    imageFile,
                                    android.app.WallpaperManager.FLAG_LOCK
                                )
                                withContext(Dispatchers.Main) {
                                    fileAdapter.exitSelectionMode()
                                    val msg = if (success) getString(R.string.toast_wallpaper_set_lock_success) else getString(R.string.toast_wallpaper_set_failed)
                                    showPremiumSnackbar(msg)
                                }
                            }
                        }
                    })
                }
            }

            // Audio → System Sound (single audio file, mobile only)
            val isSingleAudio = count == 1 && selected.first().isFile &&
                za.kilowatch.ultimatefilemanager.viewer.FileViewerRouter.isAudio(selected.first().extension)
            if (isSingleAudio && !DeviceUtils.isTvDevice(this)) {
                val audioFile = selected.first()

                // Set Ringtone
                if (pm.isIconEnabled(this, pm.KEY_SET_RINGTONE)) {
                    list.add(FileToolsBottomSheet.ActionItem("set_ringtone", getString(R.string.action_set_ringtone), R.drawable.ic_ringtone, "toolbar_set_ringtone") {
                        za.kilowatch.ultimatefilemanager.util.RingtoneHelper.showConfirmDialog(
                            this@FileBrowserActivity,
                            audioFile.name,
                            android.media.RingtoneManager.TYPE_RINGTONE
                        ) {
                            if (!za.kilowatch.ultimatefilemanager.util.RingtoneHelper.canWriteSettings(this@FileBrowserActivity)) {
                                showPremiumSnackbar(getString(R.string.toast_sound_permission_required))
                                za.kilowatch.ultimatefilemanager.util.RingtoneHelper.requestWriteSettings(this@FileBrowserActivity)
                                return@showConfirmDialog
                            }
                            lifecycleScope.launch(Dispatchers.IO) {
                                val success = za.kilowatch.ultimatefilemanager.util.RingtoneHelper.setAsSystemSound(
                                    this@FileBrowserActivity,
                                    audioFile,
                                    android.media.RingtoneManager.TYPE_RINGTONE
                                )
                                withContext(Dispatchers.Main) {
                                    fileAdapter.exitSelectionMode()
                                    val msg = if (success) getString(R.string.toast_ringtone_set_success) else getString(R.string.toast_sound_set_failed)
                                    showPremiumSnackbar(msg)
                                }
                            }
                        }
                    })
                }

                // Set Notification Sound
                if (pm.isIconEnabled(this, pm.KEY_SET_NOTIFICATION)) {
                    list.add(FileToolsBottomSheet.ActionItem("set_notification", getString(R.string.action_set_notification), R.drawable.ic_notification_sound, "toolbar_set_notification") {
                        za.kilowatch.ultimatefilemanager.util.RingtoneHelper.showConfirmDialog(
                            this@FileBrowserActivity,
                            audioFile.name,
                            android.media.RingtoneManager.TYPE_NOTIFICATION
                        ) {
                            if (!za.kilowatch.ultimatefilemanager.util.RingtoneHelper.canWriteSettings(this@FileBrowserActivity)) {
                                showPremiumSnackbar(getString(R.string.toast_sound_permission_required))
                                za.kilowatch.ultimatefilemanager.util.RingtoneHelper.requestWriteSettings(this@FileBrowserActivity)
                                return@showConfirmDialog
                            }
                            lifecycleScope.launch(Dispatchers.IO) {
                                val success = za.kilowatch.ultimatefilemanager.util.RingtoneHelper.setAsSystemSound(
                                    this@FileBrowserActivity,
                                    audioFile,
                                    android.media.RingtoneManager.TYPE_NOTIFICATION
                                )
                                withContext(Dispatchers.Main) {
                                    fileAdapter.exitSelectionMode()
                                    val msg = if (success) getString(R.string.toast_notification_set_success) else getString(R.string.toast_sound_set_failed)
                                    showPremiumSnackbar(msg)
                                }
                            }
                        }
                    })
                }

                // Set Alarm Sound
                if (pm.isIconEnabled(this, pm.KEY_SET_ALARM)) {
                    list.add(FileToolsBottomSheet.ActionItem("set_alarm", getString(R.string.action_set_alarm), R.drawable.ic_alarm_sound, "toolbar_set_alarm") {
                        za.kilowatch.ultimatefilemanager.util.RingtoneHelper.showConfirmDialog(
                            this@FileBrowserActivity,
                            audioFile.name,
                            android.media.RingtoneManager.TYPE_ALARM
                        ) {
                            if (!za.kilowatch.ultimatefilemanager.util.RingtoneHelper.canWriteSettings(this@FileBrowserActivity)) {
                                showPremiumSnackbar(getString(R.string.toast_sound_permission_required))
                                za.kilowatch.ultimatefilemanager.util.RingtoneHelper.requestWriteSettings(this@FileBrowserActivity)
                                return@showConfirmDialog
                            }
                            lifecycleScope.launch(Dispatchers.IO) {
                                val success = za.kilowatch.ultimatefilemanager.util.RingtoneHelper.setAsSystemSound(
                                    this@FileBrowserActivity,
                                    audioFile,
                                    android.media.RingtoneManager.TYPE_ALARM
                                )
                                withContext(Dispatchers.Main) {
                                    fileAdapter.exitSelectionMode()
                                    val msg = if (success) getString(R.string.toast_alarm_set_success) else getString(R.string.toast_sound_set_failed)
                                    showPremiumSnackbar(msg)
                                }
                            }
                        }
                    })
                }
            }

            // Music Tagger (All selected items are audio files, mobile only)
            val allAudio = selected.isNotEmpty() && selected.all {
                it.isFile && za.kilowatch.ultimatefilemanager.viewer.FileViewerRouter.isAudio(it.extension)
            }
            if (allAudio && !DeviceUtils.isTvDevice(this) && pm.isIconEnabled(this, pm.KEY_MUSIC_TAGGER)) {
                list.add(FileToolsBottomSheet.ActionItem("music_tagger", getString(R.string.action_music_tagger), R.drawable.ic_music_tag, "toolbar_music_tagger") {
                    startActivity(Intent(this, za.kilowatch.ultimatefilemanager.viewer.MusicTaggerActivity::class.java).apply {
                        putStringArrayListExtra(
                            za.kilowatch.ultimatefilemanager.viewer.MusicTaggerActivity.EXTRA_FILE_PATHS,
                            ArrayList(selected.map { it.absolutePath })
                        )
                    })
                })
            }

            // 8. Copy Encrypted
            if (pm.isIconEnabled(this, pm.KEY_COPY_ENCRYPT)) {
                list.add(FileToolsBottomSheet.ActionItem("copy_encrypt", getString(R.string.action_copy_encrypt), R.drawable.ic_copy, "toolbar_copy_encrypt") {
                    showVaultPickerForEncrypt(selected, isMove = false)
                })
            }

            // 9. Move Encrypted
            if (pm.isIconEnabled(this, pm.KEY_MOVE_ENCRYPT)) {
                list.add(FileToolsBottomSheet.ActionItem("move_encrypt", getString(R.string.action_move_encrypt), R.drawable.ic_move, "toolbar_move_encrypt") {
                    showVaultPickerForEncrypt(selected, isMove = true)
                })
            }

            // 10. Hide
            val hasVisible = fileAdapter.hasAnySelectedVisible()
            if (hasVisible && pm.isIconEnabled(this, pm.KEY_HIDE)) {
                list.add(FileToolsBottomSheet.ActionItem("hide", getString(R.string.hide), R.drawable.ic_eye_off, "toolbar_hide") {
                    lifecycleScope.launch(Dispatchers.IO) {
                        for (file in selected) {
                            za.kilowatch.ultimatefilemanager.settings.HiddenFilesManager.hide(file.absolutePath)
                        }
                        withContext(Dispatchers.Main) {
                            fileAdapter.exitSelectionMode()
                            loadDirectory(currentDir)
                            showPremiumSnackbar(getString(R.string.toast_hidden_success, selected.size))
                        }
                    }
                })
            }

            // 11. Unhide
            val hasHidden = fileAdapter.hasAnySelectedHidden()
            if (hasHidden && pm.isIconEnabled(this, pm.KEY_UNHIDE)) {
                list.add(FileToolsBottomSheet.ActionItem("unhide", getString(R.string.unhide), R.drawable.ic_eye, "toolbar_unhide") {
                    lifecycleScope.launch(Dispatchers.IO) {
                        for (file in selected) {
                            za.kilowatch.ultimatefilemanager.settings.HiddenFilesManager.unhide(file.absolutePath)
                        }
                        withContext(Dispatchers.Main) {
                            fileAdapter.exitSelectionMode()
                            loadDirectory(currentDir)
                            showPremiumSnackbar(getString(R.string.toast_unhidden_success, selected.size))
                        }
                    }
                })
            }

            // 12. Protect
            val hasUnprotected = fileAdapter.hasAnySelectedUnprotected(this)
            if (hasUnprotected && pm.isIconEnabled(this, pm.KEY_PROTECT)) {
                list.add(FileToolsBottomSheet.ActionItem("protect", getString(R.string.protect), R.drawable.ic_shield_protected, "toolbar_protect") {
                    lifecycleScope.launch(Dispatchers.IO) {
                        for (file in selected) {
                            za.kilowatch.ultimatefilemanager.settings.ProtectedFilesManager.setProtected(this@FileBrowserActivity, file.absolutePath, protected = true)
                        }
                        withContext(Dispatchers.Main) {
                            fileAdapter.exitSelectionMode()
                            loadDirectory(currentDir)
                            showPremiumSnackbar(getString(R.string.toast_protected_success, selected.size))
                        }
                    }
                })
            }

            // 13. Unprotect
            val hasProtectedItem = fileAdapter.hasAnySelectedProtected(this)
            if (hasProtectedItem && pm.isIconEnabled(this, pm.KEY_UNPROTECT)) {
                list.add(FileToolsBottomSheet.ActionItem("unprotect", getString(R.string.unprotect), R.drawable.ic_shield_unprotected, "toolbar_unprotect") {
                    lifecycleScope.launch(Dispatchers.IO) {
                        for (file in selected) {
                            za.kilowatch.ultimatefilemanager.settings.ProtectedFilesManager.setProtected(this@FileBrowserActivity, file.absolutePath, protected = false)
                        }
                        withContext(Dispatchers.Main) {
                            fileAdapter.exitSelectionMode()
                            loadDirectory(currentDir)
                            showPremiumSnackbar(getString(R.string.toast_unprotected_success, selected.size))
                        }
                    }
                })
            }

            // In-Place Encrypt / Decrypt
            if (pm.isIconEnabled(this, pm.KEY_ENCRYPT_DECRYPT)) {
                val hasUnencrypted = selected.any { it.isDirectory || !za.kilowatch.ultimatefilemanager.security.UfmFileCrypto.isEncryptedFileName(it.name) }
                val hasEncrypted = selected.any { !it.isDirectory && za.kilowatch.ultimatefilemanager.security.UfmFileCrypto.isEncryptedFileName(it.name) }
                if (hasUnencrypted) {
                    list.add(FileToolsBottomSheet.ActionItem("encrypt", getString(R.string.action_encrypt), R.drawable.ic_file_ufm_encrypted, "file_ufm_encrypted") {
                        za.kilowatch.ultimatefilemanager.security.InPlaceCryptoDialogs.startEncryptFlow(this, lifecycleScope, selected) {
                            fileAdapter.exitSelectionMode()
                            loadDirectory(currentDir)
                        }
                    })
                }
                if (hasEncrypted) {
                    list.add(FileToolsBottomSheet.ActionItem("decrypt", getString(R.string.action_decrypt), R.drawable.ic_file_ufm_encrypted, "file_ufm_encrypted") {
                        za.kilowatch.ultimatefilemanager.security.InPlaceCryptoDialogs.startDecryptFlow(this, lifecycleScope, selected) {
                            fileAdapter.exitSelectionMode()
                            loadDirectory(currentDir)
                        }
                    })
                }
            }

            // Pin
            val hasUnpinned = fileAdapter.hasAnySelectedUnpinned(this)
            if (hasUnpinned && pm.isIconEnabled(this, pm.KEY_PIN)) {
                list.add(FileToolsBottomSheet.ActionItem("pin", getString(R.string.pin), R.drawable.ic_paperclip, "toolbar_pin") {
                    lifecycleScope.launch(Dispatchers.IO) {
                        for (file in selected) {
                            za.kilowatch.ultimatefilemanager.settings.PinnedFilesManager.setPinned(this@FileBrowserActivity, file.absolutePath, pinned = true)
                        }
                        withContext(Dispatchers.Main) {
                            fileAdapter.exitSelectionMode()
                            loadDirectory(currentDir)
                            showPremiumSnackbar(getString(R.string.toast_pinned_success, selected.size))
                        }
                    }
                })
            }

            // Unpin
            val hasPinned = fileAdapter.hasAnySelectedPinned(this)
            if (hasPinned && pm.isIconEnabled(this, pm.KEY_UNPIN)) {
                list.add(FileToolsBottomSheet.ActionItem("unpin", getString(R.string.unpin), R.drawable.ic_paperclip_off, "toolbar_unpin") {
                    lifecycleScope.launch(Dispatchers.IO) {
                        for (file in selected) {
                            za.kilowatch.ultimatefilemanager.settings.PinnedFilesManager.setPinned(this@FileBrowserActivity, file.absolutePath, pinned = false)
                        }
                        withContext(Dispatchers.Main) {
                            fileAdapter.exitSelectionMode()
                            loadDirectory(currentDir)
                            showPremiumSnackbar(getString(R.string.toast_unpinned_success, selected.size))
                        }
                    }
                })
            }

            // 14. Properties
            if (count > 0) {
                list.add(FileToolsBottomSheet.ActionItem("properties", getString(R.string.action_properties), R.drawable.ic_about, "toolbar_properties") {
                    val sheet = FilePropertiesBottomSheet.newInstanceForLocalFiles(selected)
                    sheet.show(supportFragmentManager, FilePropertiesBottomSheet.TAG)
                })
            }

            // 15. Tag
            val isMultiFileOnly = selected.size > 1 && selected.all { !it.isDirectory }
            val prefs = getSharedPreferences("ufm_prefs", MODE_PRIVATE)
            val isMultiTaggingEnabled = prefs.getBoolean("pref_multi_file_tagging", false)
            if (isMultiTaggingEnabled && isMultiFileOnly) {
                list.add(FileToolsBottomSheet.ActionItem("tag", getString(R.string.action_tag), R.drawable.ic_edit, "toolbar_tag") {
                    val filePaths = selected.map { it.absolutePath }
                    FileTagsManager.showMultiFileTagDialog(this@FileBrowserActivity, filePaths) {
                        fileAdapter.exitSelectionMode()
                        loadDirectory(currentDir)
                    }
                })
            }

            // Retrigger Thumbnails
            val hasVideoOrFolder = selected.isNotEmpty() && selected.any {
                it.isDirectory || it.extension.lowercase() in za.kilowatch.ultimatefilemanager.viewer.FileViewerRouter.VIDEO_EXTENSIONS
            }
            if (hasVideoOrFolder && pm.isIconEnabled(this, pm.KEY_RETRIGGER_THUMBNAILS)) {
                list.add(FileToolsBottomSheet.ActionItem("retrigger_thumbnails", getString(R.string.action_retrigger_thumbnails), R.drawable.ic_photo_video, "toolbar_retrigger_thumbnails") {
                    lifecycleScope.launch(Dispatchers.IO) {
                        for (file in selected) {
                            if (file.isDirectory) {
                                FileAdapter.clearCacheForFolder(file.absolutePath)
                            } else {
                                FileAdapter.clearCacheForPath(file.absolutePath)
                            }
                        }
                        withContext(Dispatchers.Main) {
                            fileAdapter.exitSelectionMode()
                            loadDirectory(currentDir)
                            showPremiumSnackbar(getString(R.string.retrigger_thumbnails_success))
                        }
                    }
                })
            }

            // Duplicate Finder (single folder, indexed storage)
            if (count == 1 && selected.first().isDirectory && pm.isIconEnabled(this, pm.KEY_DUPLICATE_FINDER)) {
                val targetFolder = selected.first()
                val (folderStorageId, _, _) = za.kilowatch.ultimatefilemanager.indexing.IndexingRepository.resolveStorageForPath(targetFolder.absolutePath)
                val isFolderIndexed = folderStorageId.isNotEmpty() && UfmApplication.indexingRepository.isStorageFullyIndexed(folderStorageId)
                if (isFolderIndexed) {
                    list.add(FileToolsBottomSheet.ActionItem("duplicate_finder", getString(R.string.action_duplicate_finder), R.drawable.ic_duplicate_finder, "toolbar_duplicate_finder") {
                        fileAdapter.exitSelectionMode()
                        val intent = Intent(this@FileBrowserActivity, FolderDuplicateFinderActivity::class.java).apply {
                            putExtra(FolderDuplicateFinderActivity.EXTRA_FOLDER_PATH, targetFolder.absolutePath)
                            putExtra(FolderDuplicateFinderActivity.EXTRA_STORAGE_ID, folderStorageId)
                        }
                        folderDuplicateFinderLauncher.launch(intent)
                    })
                }
            }

            // Large Files Finder (single folder, indexed storage)
            if (count == 1 && selected.first().isDirectory && pm.isIconEnabled(this, pm.KEY_LARGE_FILES_FINDER)) {
                val targetFolder = selected.first()
                val (folderStorageId, _, _) = za.kilowatch.ultimatefilemanager.indexing.IndexingRepository.resolveStorageForPath(targetFolder.absolutePath)
                val isFolderIndexed = folderStorageId.isNotEmpty() && UfmApplication.indexingRepository.isStorageFullyIndexed(folderStorageId)
                if (isFolderIndexed) {
                    list.add(FileToolsBottomSheet.ActionItem("large_files_finder", getString(R.string.action_large_files_finder), R.drawable.ic_folder_large_files, "toolbar_large_files_finder") {
                        fileAdapter.exitSelectionMode()
                        val intent = Intent(this@FileBrowserActivity, FolderLargeFilesFinderActivity::class.java).apply {
                            putExtra(FolderLargeFilesFinderActivity.EXTRA_FOLDER_PATH, targetFolder.absolutePath)
                            putExtra(FolderLargeFilesFinderActivity.EXTRA_STORAGE_ID, folderStorageId)
                        }
                        folderLargeFilesFinderLauncher.launch(intent)
                    })
                }
            }

            // Empty Folder Cleaner (single folder, works on both indexed & non-indexed local storage)
            if (count == 1 && selected.first().isDirectory && pm.isIconEnabled(this, pm.KEY_EMPTY_FOLDER_CLEANER)) {
                val targetFolder = selected.first()
                list.add(FileToolsBottomSheet.ActionItem(pm.ACTION_EMPTY_FOLDER_CLEANER, getString(R.string.action_empty_folder_cleaner), R.drawable.ic_empty_folder_cleaner, "toolbar_empty_folder_cleaner") {
                    fileAdapter.exitSelectionMode()
                    val intent = Intent(this@FileBrowserActivity, EmptyFolderCleanerActivity::class.java).apply {
                        putExtra(EmptyFolderCleanerActivity.EXTRA_IS_DRIVE_MODE, false)
                        putExtra(EmptyFolderCleanerActivity.EXTRA_FOLDER_PATH, targetFolder.absolutePath)
                    }
                    emptyFolderCleanerLauncher.launch(intent)
                })
            }

            // Per-Folder Delete Rules (strictly folders only, obeys Toolbar Icons show/hide)
            if (count > 0 && selected.all { it.isDirectory } && pm.isIconEnabled(this, pm.KEY_DELETE_RULES)) {
                list.add(FileToolsBottomSheet.ActionItem(pm.ACTION_DELETE_RULES, getString(R.string.action_delete_rules), R.drawable.ic_delete_rules, "toolbar_delete_rules") {
                    openDeleteRulesForLocalFolders(selected)
                })
            }

            // Custom Per-Folder Icons (strictly Tools menu, strictly folders only, obeys Toolbar Icons show/hide)
            if (count > 0 && selected.all { it.isDirectory } && pm.isIconEnabled(this, pm.KEY_CHANGE_FOLDER_ICON)) {
                list.add(FileToolsBottomSheet.ActionItem(pm.ACTION_CHANGE_FOLDER_ICON, getString(R.string.action_change_folder_icon), R.drawable.ic_folder_custom, "toolbar_change_folder_icon") {
                    val keys = selected.map { za.kilowatch.ultimatefilemanager.settings.FolderIconUtils.localFolderKey(it.absolutePath) }
                    val label = if (selected.size == 1) selected.first().name.ifBlank { selected.first().absolutePath } else ""
                    openChangeFolderIconDialogForKeys(keys, label, null)
                })
            }

            // Checksum Tools
            if (count > 0 && selected.any { !it.isDirectory } && pm.isIconEnabled(this, pm.KEY_CHECKSUM)) {
                list.add(FileToolsBottomSheet.ActionItem("checksum", getString(R.string.action_checksum), R.drawable.ic_checksum, "toolbar_checksum") {
                    val files = selected.filter { !it.isDirectory }
                    if (files.isNotEmpty()) {
                        fileAdapter.exitSelectionMode()
                        val sources = files.map { za.kilowatch.ultimatefilemanager.checksum.LocalFileSource(it) }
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
                    val sources = files.map { za.kilowatch.ultimatefilemanager.checksum.LocalFileSource(it) }
                    za.kilowatch.ultimatefilemanager.checksum.FileCompareDialogFragment.newInstance(sources[0], sources[1])
                        .show(supportFragmentManager, za.kilowatch.ultimatefilemanager.checksum.FileCompareDialogFragment.TAG)
                })
            }

            // Manifest verify (if single file is a checksum manifest)
            if (count == 1 && !selected.first().isDirectory) {
                val sel = selected.first()
                val ext = sel.extension.lowercase(Locale.ROOT)
                if (ext in listOf("sha256", "sha512", "sha1", "md5", "sfv", "crc")) {
                    list.add(FileToolsBottomSheet.ActionItem("verify_checksum_manifest", getString(R.string.action_verify_checksum_file), R.drawable.ic_checksum, "toolbar_checksum") {
                        fileAdapter.exitSelectionMode()
                        za.kilowatch.ultimatefilemanager.checksum.ChecksumManifestVerifyDialogFragment.newInstance(
                            za.kilowatch.ultimatefilemanager.checksum.LocalFileSource(sel),
                            sel.parentFile
                        ).show(supportFragmentManager, za.kilowatch.ultimatefilemanager.checksum.ChecksumManifestVerifyDialogFragment.TAG)
                    })
                }
            }

            // Clipboard management actions (synchronized with Fragment Tools FAB)
            val inClipboard = selected.filter { FileClipboard.getLocalOperation(it) != null }
            if (inClipboard.isNotEmpty()) {
                list.add(FileToolsBottomSheet.ActionItem("remove_from_clipboard", getString(R.string.action_remove_from_clipboard), R.drawable.ic_delete, "toolbar_delete") {
                    val snapshot = FileClipboard.snapshot()
                    FileClipboard.removeByLocalFiles(inClipboard)
                    fileAdapter.exitSelectionMode()
                    updatePasteFab()
                    za.kilowatch.ultimatefilemanager.ui.ClipboardSheetHelper.showUndoSnackbar(
                        findViewById(android.R.id.content), snapshot, R.string.clipboard_removed_undo
                    ) { updatePasteFab() }
                })
            }
            if (FileClipboard.hasItems()) {
                list.add(FileToolsBottomSheet.ActionItem("clear_clipboard", getString(R.string.action_clear_clipboard), R.drawable.ic_delete, "toolbar_delete") {
                    val snapshot = FileClipboard.snapshot()
                    FileClipboard.clear()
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

    // --- Storage Usage Bars -------------------------------------------------
    private var usageBarsJob: kotlinx.coroutines.Job? = null

    /**
     * Enables/disables usage bars for [path]. Active only when the user enabled the feature
     * (global or per-folder) AND the storage is fully indexed. Room work runs on IO.
     */
    private fun refreshUsageBars(path: String) {
        usageBarsJob?.cancel()
        fileAdapter.resetUsageBars() // drop stale stats from the previous directory
        val appCtx = this
        val active = !path.startsWith("saf://") && !isCategoryMode &&
            UsageBarsHelper.isEnabled(appCtx, path) && UsageBarsHelper.isIndexed(path)
        if (!active) {
            fileAdapter.setUsageStats(false, emptyMap())
            return
        }
        usageBarsJob = lifecycleScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val stats = try { UsageBarsHelper.load(appCtx, path) } catch (_: Exception) { emptyMap() }
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                // Discard results if the user navigated away meanwhile
                if (currentDir.absolutePath.trimEnd('/') == path.trimEnd('/')) {
                    fileAdapter.setUsageStats(true, stats, path)
                }
            }
        }
    }
    private fun showSortFilterSheet() {
        val sheet = SortFilterSheet()
        sheet.currentSortMode = sortMode
        sheet.currentSortOrder = sortOrder
        sheet.currentFilterType = filterType
        sheet.currentDateFilter = currentDateFilter
        sheet.currentSizeFilter = currentSizeFilter
        sheet.isSearchMode = isSearchActive
        sheet.currentGroupByDate = za.kilowatch.ultimatefilemanager.settings.DateGroupPreferenceManager.isEnabled(this)
        sheet.activeTags = activeTagsFilter

        val folderKey = SortFilterPreferenceManager.folderKey(currentDir.absolutePath)
        sheet.currentFolderKey = if (isCategoryMode) SortFilterPreferenceManager.categoryKey(categoryFilterType) else folderKey
        sheet.currentFolderDisplayPath = if (isCategoryMode) (categoryName ?: "Category") else currentDir.absolutePath
        val hasFolderOverride = if (isCategoryMode) false else SortFilterPreferenceManager.hasFolderOverride(this, currentDir.absolutePath)
        sheet.currentScope = if (hasFolderOverride) SortFilterSheet.Scope.FOLDER else SortFilterSheet.Scope.GLOBAL
        
        val activeState = if (hasFolderOverride) {
            SortFilterPreferenceManager.loadForPath(this, currentDir.absolutePath)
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

        // Storage Usage Bars toggle: only offered on indexed storage
        sheet.usageBarsAvailable = !isSearchActive && !isCategoryMode && UsageBarsHelper.isIndexed(currentDir.absolutePath)
        sheet.currentUsageBars = UsageBarsHelper.isEnabled(this, currentDir.absolutePath)

        sheet.onApply = { mode, order, filter, dateFilter, sizeFilter, showHidden, groupByDate, tags, scope, selectedViewMode, isRecursive, showExtensions ->
            if (sheet.usageBarsAvailable) {
                UsageBarsHelper.save(this, currentDir.absolutePath, scope == SortFilterSheet.Scope.FOLDER, sheet.chosenUsageBars, sheet.pendingPrevSort)
                refreshUsageBars(currentDir.absolutePath)
            }
            sortMode = mode
            sortOrder = order
            filterType = filter
            currentDateFilter = dateFilter
            currentSizeFilter = sizeFilter
            activeTagsFilter = tags
            if (scope == SortFilterSheet.Scope.GLOBAL) {
                folderSpecificShowHidden = null
                folderSpecificShowExtensions = null
                za.kilowatch.ultimatefilemanager.settings.HiddenFilesManager.isShowHiddenFilesEnabled = showHidden
                za.kilowatch.ultimatefilemanager.settings.ScrollingTextPreferenceManager.setShowFileExtensions(this, showExtensions)
            } else {
                folderSpecificShowHidden = showHidden
                folderSpecificShowExtensions = showExtensions
            }
            fileAdapter.showExtensionsOverride = folderSpecificShowExtensions
            fileAdapter.notifyDataSetChanged()

            if (isCategoryMode) {
                val state = SortFilterPreferenceManager.SortFilterState(
                    mode, order, filter, showHidden, groupByDate, tags,
                    viewMode = selectedViewMode,
                    isRecursive = false,
                    dateFilter = dateFilter,
                    sizeFilter = sizeFilter,
                    showExtensions = null
                )
                lifecycleScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                    SortFilterPreferenceManager.saveCategory(this@FileBrowserActivity, categoryFilterType, state)
                    ViewModeManager.save(this@FileBrowserActivity, selectedViewMode)
                }
            } else if (!isSearchActive) {
                val state = SortFilterPreferenceManager.SortFilterState(
                    mode, order, filter, showHidden, groupByDate, tags,
                    viewMode = if (scope == SortFilterSheet.Scope.FOLDER) selectedViewMode else null,
                    isRecursive = if (scope == SortFilterSheet.Scope.FOLDER) isRecursive else false,
                    dateFilter = dateFilter,
                    sizeFilter = sizeFilter,
                    showExtensions = if (scope == SortFilterSheet.Scope.FOLDER) showExtensions else null
                )
                lifecycleScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                    if (scope == SortFilterSheet.Scope.FOLDER) {
                        SortFilterPreferenceManager.saveFolderSpecific(
                            this@FileBrowserActivity, folderKey, currentDir.absolutePath, state, isNetwork = false)
                    } else {
                        SortFilterPreferenceManager.saveGlobal(this@FileBrowserActivity, state)
                        ViewModeManager.save(this@FileBrowserActivity, selectedViewMode)
                        SortFilterPreferenceManager.clearFolderSpecific(this@FileBrowserActivity, folderKey)
                    }
                    val hasFolderOverrideNow = SortFilterPreferenceManager.hasFolderOverride(this@FileBrowserActivity, currentDir.absolutePath)
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                        updateSortBadge(hasFolderOverrideNow)
                    }
                }
            }

            if (groupByDate != za.kilowatch.ultimatefilemanager.settings.DateGroupPreferenceManager.isEnabled(this)) {
                za.kilowatch.ultimatefilemanager.settings.DateGroupPreferenceManager.setEnabled(this, groupByDate)
                fileAdapter.isGroupedByDate = groupByDate
            }
            applyViewMode(selectedViewMode)
            if (isSearchActive && rawSearchResults != null) {
                applySearchResultsFilterAndSort()
            } else {
                loadDirectory(currentDir)
            }
        }
        sheet.show(supportFragmentManager, SortFilterSheet.TAG)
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

    private fun handleQuickActionClick(actionId: String) {
        val selected = fileAdapter.getSelectedFiles()
        val count = selected.size
        val pm = za.kilowatch.ultimatefilemanager.settings.ToolbarIconsPreferenceManager

        when (actionId) {
            pm.ACTION_DELETE -> showDeleteConfirmation()
            pm.ACTION_COPY -> handleCopyOrCut(selected, isMove = false)
            pm.ACTION_MOVE -> handleCopyOrCut(selected, isMove = true)
            pm.ACTION_RENAME -> {
                if (selected.size == 1) {
                    showRenameDialog(selected.first())
                } else if (selected.size > 1) {
                    val items = selected.map { BatchRenameItem.fromLocalFile(it) }
                    if (DeviceUtils.isTvDevice(this)) {
                        val intent = Intent(this, BatchRenameTvActivity::class.java).apply {
                            putParcelableArrayListExtra("items", ArrayList(items))
                        }
                        batchRenameTvLauncher.launch(intent)
                    } else {
                        val dialog = BatchRenameDialogFragment.newInstance(items)
                        dialog.setOnCompleteListener { _, _, renamedMap -> onBatchRenameCompleted(renamedMap) }
                        dialog.show(supportFragmentManager, BatchRenameDialogFragment.TAG)
                    }
                }
            }
            pm.ACTION_UPLOAD_OTHER_STORAGE -> {
                fileAdapter.exitSelectionMode()
                val mounted = DocumentProviderRepository.getMountedProviders(this)
                showSelectMountedProviderForExportDialog(selected, mounted)
            }
            pm.ACTION_SHARE -> {
                val shareable = selected.filter { it.isFile }
                if (shareable.isNotEmpty()) shareFiles(shareable)
            }
            pm.ACTION_OPEN_WITH -> {
                if (selected.size == 1 && selected.first().isFile) {
                    FileViewerRouter.showOpenWithDialog(this, selected.first(), isNetwork = false)
                }
            }
            pm.ACTION_OPEN_AS -> {
                if (selected.size == 1 && selected.first().isFile) {
                    OpenAsBottomSheet.newInstance(selected.first().absolutePath, selected.first().name, false)
                        .show(supportFragmentManager, OpenAsBottomSheet.TAG)
                }
            }
            pm.ACTION_EXTRACT_SUBTITLES -> {
                if (selected.size == 1 && selected.first().isFile) {
                    extractSubtitlesFromVideo(selected.first())
                }
            }
            pm.ACTION_EXTRACT_AUDIO -> {
                if (selected.size == 1 && selected.first().isFile) {
                    extractAudioFromVideo(selected.first())
                }
            }
            pm.ACTION_CONVERT_TO_MP4 -> {
                if (selected.size == 1 && selected.first().isFile) {
                    convertVideoToMp4(selected.first())
                }
            }
            pm.ACTION_COMPRESS -> showArchiveOptions(selected)
            pm.ACTION_EXTRACT -> performExtractHere(selected)
            pm.ACTION_FAVORITE -> {
                if (count == 1) showFavoriteDialog(selected.first())
            }
            pm.ACTION_SELECT_ALL -> {
                if (fileAdapter.isAllSelected()) fileAdapter.deselectAll() else fileAdapter.selectAll()
            }
            pm.ACTION_INVERT_SELECTION -> fileAdapter.invertSelection()
            "protect", pm.ACTION_PROTECT_UNPROTECT -> {
                val hasUnprotected = fileAdapter.hasAnySelectedUnprotected(this)
                val targetProtect = hasUnprotected
                lifecycleScope.launch(Dispatchers.IO) {
                    for (file in selected) {
                        za.kilowatch.ultimatefilemanager.settings.ProtectedFilesManager.setProtected(this@FileBrowserActivity, file.absolutePath, protected = targetProtect)
                    }
                    withContext(Dispatchers.Main) {
                        fileAdapter.exitSelectionMode()
                        loadDirectory(currentDir)
                        val msg = if (targetProtect) getString(R.string.toast_protected_success, selected.size) else getString(R.string.toast_unprotected_success, selected.size)
                        showPremiumSnackbar(msg)
                    }
                }
            }
            "unprotect" -> {
                lifecycleScope.launch(Dispatchers.IO) {
                    for (file in selected) {
                        za.kilowatch.ultimatefilemanager.settings.ProtectedFilesManager.setProtected(this@FileBrowserActivity, file.absolutePath, protected = false)
                    }
                    withContext(Dispatchers.Main) {
                        fileAdapter.exitSelectionMode()
                        loadDirectory(currentDir)
                        showPremiumSnackbar(getString(R.string.toast_unprotected_success, selected.size))
                    }
                }
            }
            "hide", pm.ACTION_HIDE_UNHIDE -> {
                val hasVisible = fileAdapter.hasAnySelectedVisible()
                val targetHide = hasVisible
                lifecycleScope.launch(Dispatchers.IO) {
                    for (file in selected) {
                        if (targetHide) {
                            za.kilowatch.ultimatefilemanager.settings.HiddenFilesManager.hide(file.absolutePath)
                        } else {
                            za.kilowatch.ultimatefilemanager.settings.HiddenFilesManager.unhide(file.absolutePath)
                        }
                    }
                    withContext(Dispatchers.Main) {
                        fileAdapter.exitSelectionMode()
                        loadDirectory(currentDir)
                        val msg = if (targetHide) getString(R.string.toast_hidden_success, selected.size) else getString(R.string.toast_unhidden_success, selected.size)
                        showPremiumSnackbar(msg)
                    }
                }
            }
            "unhide" -> {
                lifecycleScope.launch(Dispatchers.IO) {
                    for (file in selected) {
                        za.kilowatch.ultimatefilemanager.settings.HiddenFilesManager.unhide(file.absolutePath)
                    }
                    withContext(Dispatchers.Main) {
                        fileAdapter.exitSelectionMode()
                        loadDirectory(currentDir)
                        showPremiumSnackbar(getString(R.string.toast_unhidden_success, selected.size))
                    }
                }
            }
            "pin", pm.ACTION_PIN_UNPIN -> {
                val hasUnpinned = fileAdapter.hasAnySelectedUnpinned(this)
                val targetPin = hasUnpinned
                lifecycleScope.launch(Dispatchers.IO) {
                    for (file in selected) {
                        za.kilowatch.ultimatefilemanager.settings.PinnedFilesManager.setPinned(this@FileBrowserActivity, file.absolutePath, pinned = targetPin)
                    }
                    withContext(Dispatchers.Main) {
                        fileAdapter.exitSelectionMode()
                        loadDirectory(currentDir)
                        val msg = if (targetPin) getString(R.string.toast_pinned_success, selected.size) else getString(R.string.toast_unpinned_success, selected.size)
                        showPremiumSnackbar(msg)
                    }
                }
            }
            "unpin" -> {
                lifecycleScope.launch(Dispatchers.IO) {
                    for (file in selected) {
                        za.kilowatch.ultimatefilemanager.settings.PinnedFilesManager.setPinned(this@FileBrowserActivity, file.absolutePath, pinned = false)
                    }
                    withContext(Dispatchers.Main) {
                        fileAdapter.exitSelectionMode()
                        loadDirectory(currentDir)
                        showPremiumSnackbar(getString(R.string.toast_unpinned_success, selected.size))
                    }
                }
            }
            pm.ACTION_COPY_ENCRYPT -> showVaultPickerForEncrypt(selected, isMove = false)
            pm.ACTION_MOVE_ENCRYPT -> showVaultPickerForEncrypt(selected, isMove = true)
            "encrypt" -> {
                za.kilowatch.ultimatefilemanager.security.InPlaceCryptoDialogs.startEncryptFlow(this, lifecycleScope, selected) {
                    fileAdapter.exitSelectionMode()
                    loadDirectory(currentDir)
                }
            }
            "decrypt" -> {
                za.kilowatch.ultimatefilemanager.security.InPlaceCryptoDialogs.startDecryptFlow(this, lifecycleScope, selected) {
                    fileAdapter.exitSelectionMode()
                    loadDirectory(currentDir)
                }
            }
            pm.ACTION_ENCRYPT_DECRYPT -> {
                val allEncrypted = selected.isNotEmpty() && selected.all { !it.isDirectory && za.kilowatch.ultimatefilemanager.security.UfmFileCrypto.isEncryptedFileName(it.name) }
                if (allEncrypted) {
                    za.kilowatch.ultimatefilemanager.security.InPlaceCryptoDialogs.startDecryptFlow(this, lifecycleScope, selected) {
                        fileAdapter.exitSelectionMode()
                        loadDirectory(currentDir)
                    }
                } else {
                    za.kilowatch.ultimatefilemanager.security.InPlaceCryptoDialogs.startEncryptFlow(this, lifecycleScope, selected) {
                        fileAdapter.exitSelectionMode()
                        loadDirectory(currentDir)
                    }
                }
            }
            pm.ACTION_IMAGE_COMPRESS -> {
                startActivity(Intent(this, za.kilowatch.ultimatefilemanager.viewer.ImageCompressActivity::class.java).apply {
                    putStringArrayListExtra(
                        za.kilowatch.ultimatefilemanager.viewer.ImageCompressActivity.EXTRA_FILE_PATHS,
                        ArrayList(selected.map { it.absolutePath })
                    )
                })
            }
            pm.ACTION_CREATE_GIF -> {
                startActivity(Intent(this, za.kilowatch.ultimatefilemanager.viewer.GifCreatorActivity::class.java).apply {
                    putStringArrayListExtra(
                        za.kilowatch.ultimatefilemanager.viewer.GifCreatorActivity.EXTRA_FILE_PATHS,
                        ArrayList(selected.map { it.absolutePath })
                    )
                })
            }
            pm.ACTION_EXIF_TOOLS -> {
                startActivity(Intent(this, za.kilowatch.ultimatefilemanager.viewer.ExifToolsActivity::class.java).apply {
                    putStringArrayListExtra(
                        za.kilowatch.ultimatefilemanager.viewer.ExifToolsActivity.EXTRA_FILE_PATHS,
                        ArrayList(selected.map { it.absolutePath })
                    )
                })
            }
            pm.ACTION_TOOLS_HUB -> {
                val paths = ArrayList(selected.filter { it.isFile }.map { it.absolutePath })
                fileAdapter.exitSelectionMode()
                startActivity(Intent(this, za.kilowatch.ultimatefilemanager.tools.hub.ToolsHubActivity::class.java).apply {
                    putStringArrayListExtra(
                        za.kilowatch.ultimatefilemanager.tools.hub.ToolsHubActivity.EXTRA_PRESELECTED_PATHS,
                        paths
                    )
                })
            }
            pm.ACTION_SET_HOME_WALLPAPER -> {
                if (count == 1 && selected.first().isFile) {
                    val imageFile = selected.first()
                    za.kilowatch.ultimatefilemanager.util.WallpaperHelper.showConfirmDialog(
                        this, imageFile.name, android.app.WallpaperManager.FLAG_SYSTEM
                    ) {
                        lifecycleScope.launch(Dispatchers.IO) {
                            val success = za.kilowatch.ultimatefilemanager.util.WallpaperHelper.setWallpaper(
                                this@FileBrowserActivity, imageFile, android.app.WallpaperManager.FLAG_SYSTEM
                            )
                            withContext(Dispatchers.Main) {
                                fileAdapter.exitSelectionMode()
                                val msg = if (success) getString(R.string.toast_wallpaper_set_home_success) else getString(R.string.toast_wallpaper_set_failed)
                                showPremiumSnackbar(msg)
                            }
                        }
                    }
                }
            }
            pm.ACTION_SET_LOCK_WALLPAPER -> {
                if (count == 1 && selected.first().isFile) {
                    val imageFile = selected.first()
                    za.kilowatch.ultimatefilemanager.util.WallpaperHelper.showConfirmDialog(
                        this, imageFile.name, android.app.WallpaperManager.FLAG_LOCK
                    ) {
                        lifecycleScope.launch(Dispatchers.IO) {
                            val success = za.kilowatch.ultimatefilemanager.util.WallpaperHelper.setWallpaper(
                                this@FileBrowserActivity, imageFile, android.app.WallpaperManager.FLAG_LOCK
                            )
                            withContext(Dispatchers.Main) {
                                fileAdapter.exitSelectionMode()
                                val msg = if (success) getString(R.string.toast_wallpaper_set_lock_success) else getString(R.string.toast_wallpaper_set_failed)
                                showPremiumSnackbar(msg)
                            }
                        }
                    }
                }
            }
            pm.ACTION_SET_RINGTONE -> {
                if (count == 1 && selected.first().isFile) {
                    val audioFile = selected.first()
                    za.kilowatch.ultimatefilemanager.util.RingtoneHelper.showConfirmDialog(
                        this, audioFile.name, android.media.RingtoneManager.TYPE_RINGTONE
                    ) {
                        if (!za.kilowatch.ultimatefilemanager.util.RingtoneHelper.canWriteSettings(this@FileBrowserActivity)) {
                            showPremiumSnackbar(getString(R.string.toast_sound_permission_required))
                            za.kilowatch.ultimatefilemanager.util.RingtoneHelper.requestWriteSettings(this@FileBrowserActivity)
                            return@showConfirmDialog
                        }
                        lifecycleScope.launch(Dispatchers.IO) {
                            val success = za.kilowatch.ultimatefilemanager.util.RingtoneHelper.setAsSystemSound(
                                this@FileBrowserActivity, audioFile, android.media.RingtoneManager.TYPE_RINGTONE
                            )
                            withContext(Dispatchers.Main) {
                                fileAdapter.exitSelectionMode()
                                val msg = if (success) getString(R.string.toast_ringtone_set_success) else getString(R.string.toast_sound_set_failed)
                                showPremiumSnackbar(msg)
                            }
                        }
                    }
                }
            }
            pm.ACTION_SET_NOTIFICATION -> {
                if (count == 1 && selected.first().isFile) {
                    val audioFile = selected.first()
                    za.kilowatch.ultimatefilemanager.util.RingtoneHelper.showConfirmDialog(
                        this, audioFile.name, android.media.RingtoneManager.TYPE_NOTIFICATION
                    ) {
                        if (!za.kilowatch.ultimatefilemanager.util.RingtoneHelper.canWriteSettings(this@FileBrowserActivity)) {
                            showPremiumSnackbar(getString(R.string.toast_sound_permission_required))
                            za.kilowatch.ultimatefilemanager.util.RingtoneHelper.requestWriteSettings(this@FileBrowserActivity)
                            return@showConfirmDialog
                        }
                        lifecycleScope.launch(Dispatchers.IO) {
                            val success = za.kilowatch.ultimatefilemanager.util.RingtoneHelper.setAsSystemSound(
                                this@FileBrowserActivity, audioFile, android.media.RingtoneManager.TYPE_NOTIFICATION
                            )
                            withContext(Dispatchers.Main) {
                                fileAdapter.exitSelectionMode()
                                val msg = if (success) getString(R.string.toast_notification_set_success) else getString(R.string.toast_sound_set_failed)
                                showPremiumSnackbar(msg)
                            }
                        }
                    }
                }
            }
            pm.ACTION_SET_ALARM -> {
                if (count == 1 && selected.first().isFile) {
                    val audioFile = selected.first()
                    za.kilowatch.ultimatefilemanager.util.RingtoneHelper.showConfirmDialog(
                        this, audioFile.name, android.media.RingtoneManager.TYPE_ALARM
                    ) {
                        if (!za.kilowatch.ultimatefilemanager.util.RingtoneHelper.canWriteSettings(this@FileBrowserActivity)) {
                            showPremiumSnackbar(getString(R.string.toast_sound_permission_required))
                            za.kilowatch.ultimatefilemanager.util.RingtoneHelper.requestWriteSettings(this@FileBrowserActivity)
                            return@showConfirmDialog
                        }
                        lifecycleScope.launch(Dispatchers.IO) {
                            val success = za.kilowatch.ultimatefilemanager.util.RingtoneHelper.setAsSystemSound(
                                this@FileBrowserActivity, audioFile, android.media.RingtoneManager.TYPE_ALARM
                            )
                            withContext(Dispatchers.Main) {
                                fileAdapter.exitSelectionMode()
                                val msg = if (success) getString(R.string.toast_alarm_set_success) else getString(R.string.toast_sound_set_failed)
                                showPremiumSnackbar(msg)
                            }
                        }
                    }
                }
            }
            pm.ACTION_CHECKSUM -> {
                val files = selected.filter { !it.isDirectory }
                if (files.isNotEmpty()) {
                    fileAdapter.exitSelectionMode()
                    val sources = files.map { za.kilowatch.ultimatefilemanager.checksum.LocalFileSource(it) }
                    za.kilowatch.ultimatefilemanager.checksum.ChecksumDialogFragment.newInstance(sources)
                        .show(supportFragmentManager, za.kilowatch.ultimatefilemanager.checksum.ChecksumDialogFragment.TAG)
                }
            }
            pm.ACTION_DELETE_RULES -> {
                if (selected.isNotEmpty() && selected.all { it.isDirectory }) {
                    openDeleteRulesForLocalFolders(selected)
                }
            }
            pm.ACTION_MUSIC_TAGGER -> {
                val audioFiles = selected.filter { it.isFile && za.kilowatch.ultimatefilemanager.viewer.FileViewerRouter.isAudio(it.extension) }
                if (audioFiles.isNotEmpty()) {
                    fileAdapter.exitSelectionMode()
                    startActivity(Intent(this, za.kilowatch.ultimatefilemanager.viewer.MusicTaggerActivity::class.java).apply {
                        putStringArrayListExtra(
                            za.kilowatch.ultimatefilemanager.viewer.MusicTaggerActivity.EXTRA_FILE_PATHS,
                            ArrayList(audioFiles.map { it.absolutePath })
                        )
                    })
                }
            }
            pm.ACTION_MORE -> {
                fabTools?.performClick()
            }
        }
    }

    private fun launchLocalMediaWorker(
        opType: String,
        file: File,
        streamIndex: Int = -1,
        langTag: String? = null,
        universalAac: Boolean = false,
        title: String,
        iconRes: Int
    ) {
        val progress = za.kilowatch.ultimatefilemanager.media.MediaOperationProgressDialog(
            this@FileBrowserActivity,
            title,
            file.name,
            iconRes
        )
        progress.show()

        val workId = za.kilowatch.ultimatefilemanager.media.MediaOperationWorker.enqueueLocal(
            context = this,
            opType = opType,
            localFile = file,
            streamIndex = streamIndex,
            langTag = langTag,
            universalAac = universalAac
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
                            Toast.makeText(this@FileBrowserActivity, msg, Toast.LENGTH_LONG).show()
                            loadDirectory(currentDir)
                        }
                        androidx.work.WorkInfo.State.FAILED -> {
                            progress.dismiss()
                            val err = workInfo.outputData.getString(za.kilowatch.ultimatefilemanager.media.MediaOperationWorker.KEY_ERROR_MESSAGE)
                            Toast.makeText(this@FileBrowserActivity, err ?: getString(R.string.error_generic), Toast.LENGTH_SHORT).show()
                        }
                        androidx.work.WorkInfo.State.CANCELLED -> {
                            progress.dismiss()
                        }
                        else -> { /* In progress */ }
                    }
                }
            }
    }

    private fun extractSubtitlesFromVideo(file: File) {
        lifecycleScope.launch(Dispatchers.IO) {
            val info = za.kilowatch.ultimatefilemanager.media.FFmpegMediaHelper.getMediaInfo(file)
            val subStreams = info?.subtitleStreams ?: emptyList()
            withContext(Dispatchers.Main) {
                if (subStreams.isEmpty()) {
                    Toast.makeText(this@FileBrowserActivity, R.string.no_subtitles_found_in_video, Toast.LENGTH_SHORT).show()
                    return@withContext
                }

                if (subStreams.size == 1) {
                    val stream = subStreams.first()
                    launchLocalMediaWorker(
                        opType = za.kilowatch.ultimatefilemanager.media.MediaOperationWorker.OP_EXTRACT_SUBTITLES,
                        file = file,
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
                        launchLocalMediaWorker(
                            opType = op,
                            file = file,
                            streamIndex = streamIndex,
                            langTag = langTag,
                            title = getString(R.string.extracting_subtitles),
                            iconRes = R.drawable.ic_subtitles
                        )
                    }
                    sheet.show(supportFragmentManager, za.kilowatch.ultimatefilemanager.viewer.SubtitleTrackBottomSheet.TAG)
                }
            }
        }
    }

    private fun extractAudioFromVideo(file: File) {
        lifecycleScope.launch(Dispatchers.IO) {
            val info = za.kilowatch.ultimatefilemanager.media.FFmpegMediaHelper.getMediaInfo(file)
            val audioStreams = info?.audioStreams ?: emptyList()
            withContext(Dispatchers.Main) {
                if (audioStreams.isEmpty()) {
                    Toast.makeText(this@FileBrowserActivity, R.string.no_audio_found_in_video, Toast.LENGTH_SHORT).show()
                    return@withContext
                }

                val sheet = za.kilowatch.ultimatefilemanager.viewer.AudioTrackBottomSheet.newInstance(file.name, audioStreams)
                sheet.onTrackSelected = { streamIndex, langTag, extractAll, universalM4a ->
                    val op = if (extractAll) {
                        za.kilowatch.ultimatefilemanager.media.MediaOperationWorker.OP_EXTRACT_ALL_AUDIO
                    } else {
                        za.kilowatch.ultimatefilemanager.media.MediaOperationWorker.OP_EXTRACT_AUDIO
                    }
                    launchLocalMediaWorker(
                        opType = op,
                        file = file,
                        streamIndex = streamIndex,
                        langTag = langTag,
                        universalAac = universalM4a,
                        title = getString(R.string.extracting_audio),
                        iconRes = R.drawable.ic_audio
                    )
                }
                sheet.show(supportFragmentManager, za.kilowatch.ultimatefilemanager.viewer.AudioTrackBottomSheet.TAG)
            }
        }
    }

    private fun convertVideoToMp4(file: File) {
        za.kilowatch.ultimatefilemanager.ui.UfmDialogHelper.showConfirmation(
            context = this,
            title = getString(R.string.convert_to_mp4_title),
            message = getString(R.string.convert_to_mp4_confirm, file.name),
            iconRes = R.drawable.ic_convert_video,
            positiveText = getString(R.string.action_convert_to_mp4),
            negativeText = getString(android.R.string.cancel),
            onPositive = {
                launchLocalMediaWorker(
                    opType = za.kilowatch.ultimatefilemanager.media.MediaOperationWorker.OP_CONVERT_TO_MP4,
                    file = file,
                    title = getString(R.string.convert_to_mp4_progress),
                    iconRes = R.drawable.ic_convert_video
                )
            }
        )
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
                    val imgFiles = fileAdapter.getSelectedFiles()
                    val state = za.kilowatch.ultimatefilemanager.ui.FloatingQuickActionBar.SelectionState(
                        selectedCount = count,
                        isAllSelected = isAll,
                        hasHidden = fileAdapter.hasAnySelectedHidden(),
                        hasVisible = fileAdapter.hasAnySelectedVisible(),
                        hasProtected = fileAdapter.hasAnySelectedProtected(this),
                        hasUnprotected = fileAdapter.hasAnySelectedUnprotected(this),
                        hasPinned = fileAdapter.hasAnySelectedPinned(this),
                        hasUnpinned = fileAdapter.hasAnySelectedUnpinned(this),
                        hasArchiveSelected = imgFiles.isNotEmpty() && imgFiles.any { za.kilowatch.ultimatefilemanager.archive.ArchiveManager.isSupportedArchive(it) },
                        allImagesSelected = imgFiles.isNotEmpty() && imgFiles.all {
                            it.extension.lowercase() in za.kilowatch.ultimatefilemanager.viewer.FileViewerRouter.IMAGE_EXTENSIONS
                        },
                        allAudioSelected = imgFiles.isNotEmpty() && imgFiles.all {
                            it.isFile && za.kilowatch.ultimatefilemanager.viewer.FileViewerRouter.isAudio(it.extension)
                        },
                        allVideosSelected = imgFiles.isNotEmpty() && imgFiles.all {
                            it.isFile && za.kilowatch.ultimatefilemanager.viewer.FileViewerRouter.isVideo(it.extension)
                        },
                        hasDirectories = imgFiles.any { it.isDirectory },
                        allDirectoriesSelected = imgFiles.isNotEmpty() && imgFiles.all { it.isDirectory },
                        hasEncryptedFiles = imgFiles.any { !it.isDirectory && za.kilowatch.ultimatefilemanager.security.UfmFileCrypto.isEncryptedFileName(it.name) },
                        hasUnencryptedFiles = imgFiles.any { it.isDirectory || !za.kilowatch.ultimatefilemanager.security.UfmFileCrypto.isEncryptedFileName(it.name) },
                        allowInPlaceCrypto = true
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

    private fun showDeleteConfirmation() {
        val selected = fileAdapter.getSelectedFiles()
        if (selected.isEmpty()) return

        val hasProtected = selected.any {
            za.kilowatch.ultimatefilemanager.settings.ProtectedFilesManager.isOrContainsProtected(this, it.absolutePath)
        }
        if (hasProtected) {
            za.kilowatch.ultimatefilemanager.settings.ProtectedFilesManager.showProtectedDeleteDialog(this, DeviceUtils.isTvDevice(this))
            return
        }

        val allFolders = selected.isNotEmpty() && selected.all { it.isDirectory }
        val folderClassification = za.kilowatch.ultimatefilemanager.recycle.FolderDeleteRulesManager
            .classifyLocalItems(this, selected) { it.absolutePath }

        if (allFolders && za.kilowatch.ultimatefilemanager.recycle.RecycleBinSettingsManager.isPromptFolderOrContentsEnabled(this)) {
            val contentsClassification = za.kilowatch.ultimatefilemanager.recycle.FolderDeleteRulesManager
                .classifyLocalFoldersContents(this, selected) { it.absolutePath }
            za.kilowatch.ultimatefilemanager.recycle.DeleteFlowDialogHelper.showFolderOrContentsChoiceDialog(
                context = this,
                singleFolderName = if (selected.size == 1) selected.first().name else null,
                folderCount = selected.size,
                folderClassification = folderClassification,
                contentsClassification = contentsClassification,
                onDeleteFolders = { performDelete(selected) },
                onDeleteContentsOnly = { performDeleteFolderContents(selected) }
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
            onConfirm = { forcePermanent -> performDelete(selected, forcePermanent) }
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

    private fun openDeleteRulesForLocalFolders(folders: List<File>) {
        if (folders.isEmpty() || !folders.all { it.isDirectory }) return
        val targets = folders.map { folder ->
            val (storageId, _, _) = za.kilowatch.ultimatefilemanager.indexing.IndexingRepository.resolveStorageForPath(folder.absolutePath)
            za.kilowatch.ultimatefilemanager.recycle.FolderDeleteRuleTarget(
                scopeKey = za.kilowatch.ultimatefilemanager.recycle.FolderDeleteRuleResolver.SCOPE_LOCAL,
                folderPath = folder.absolutePath,
                displayName = folder.name.ifBlank { folder.absolutePath },
                storageLabel = storageId.ifBlank { getString(R.string.internal_storage) }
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

    private fun performDeleteFolderContents(folders: List<File>) {
        lifecycleScope.launch(Dispatchers.IO) {
            val children = za.kilowatch.ultimatefilemanager.recycle.DeleteFlowDialogHelper
                .listLocalFolderChildren(this@FileBrowserActivity, folders)
            withContext(Dispatchers.Main) {
                if (children.isEmpty()) {
                    fileAdapter.exitSelectionMode()
                    showPremiumSnackbar(getString(R.string.delete_contents_already_empty))
                } else {
                    performDelete(children)
                }
            }
        }
    }

    private fun performDelete(filesToDelete: List<File>, forcePermanent: Boolean = false) {
        val permItems = if (forcePermanent) {
            filesToDelete
        } else {
            val classification = za.kilowatch.ultimatefilemanager.recycle.FolderDeleteRulesManager
                .classifyLocalItems(this, filesToDelete) { it.absolutePath }
            val (rootTrashBypass, _) = classification.recycleBinItems.partition {
                it is za.kilowatch.ultimatefilemanager.storage.RootFile ||
                    za.kilowatch.ultimatefilemanager.storage.RootShellWrapper.isRootPath(it.absolutePath)
            }
            classification.permanentDeleteItems + rootTrashBypass
        }

        val showProgress = permItems.isNotEmpty()
        val folderName = if (permItems.size == 1 && permItems[0].isDirectory) permItems[0].name else ""
        val isIndexed = if (permItems.isNotEmpty()) {
            val (storageId, _, _) = za.kilowatch.ultimatefilemanager.indexing.IndexingRepository.resolveStorageForPath(permItems[0].absolutePath)
            UfmApplication.indexingRepository.isStorageFullyIndexed(storageId) && !UfmApplication.indexingRepository.hasUserDeclinedIndexing(storageId)
        } else false
        val progressDialog = if (showProgress) {
            za.kilowatch.ultimatefilemanager.indexing.IndexingUiHelper.showDeletionProgressDialog(this, folderName, isIndexing = isIndexed)
        } else null

        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val hasProtected = filesToDelete.any { za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.isProtectedPath(it.absolutePath) }
                val shizukuAuthorized = za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.isAuthorized()
                val summary = za.kilowatch.ultimatefilemanager.recycle.DeleteFlowDialogHelper
                    .deleteLocalItemsWithRules(this@FileBrowserActivity, filesToDelete, forcePermanent = forcePermanent)
                val movedCount = summary.movedToTrashCount
                val deletedCount = summary.permanentlyDeletedCount
                val failedCount = summary.failedCount
                val movedTrashIds = summary.movedTrashIds

                syncFolderWithIndex(currentDir)

                withContext(Dispatchers.Main) {
                    fileAdapter.exitSelectionMode()
                    loadDirectory(currentDir)
                    if (failedCount == 0) {
                        val msg = when {
                            movedCount > 0 && deletedCount > 0 ->
                                getString(R.string.delete_mixed_result, movedCount, deletedCount)
                            movedCount > 0 ->
                                getString(R.string.recycle_bin_move_success, movedCount)
                            else ->
                                getString(R.string.delete_success, deletedCount)
                        }
                        if (movedTrashIds.isNotEmpty()) {
                            za.kilowatch.ultimatefilemanager.recycle.RecycleBinUndoHelper.showUndoSnackbar(
                                anchorView = findViewById(R.id.main),
                                lifecycleOwner = this@FileBrowserActivity,
                                movedIds = movedTrashIds,
                                message = msg,
                                onRestored = { loadDirectory(currentDir) }
                            )
                        } else {
                            showPremiumSnackbar(msg)
                        }
                    } else {
                        val partialMsg = za.kilowatch.ultimatefilemanager.recycle.DeleteFlowDialogHelper.formatSummaryMessage(
                            this@FileBrowserActivity,
                            za.kilowatch.ultimatefilemanager.recycle.DeleteExecutionSummary(
                                movedToTrashCount = movedCount,
                                permanentlyDeletedCount = deletedCount,
                                failedCount = failedCount,
                                movedTrashIds = movedTrashIds
                            )
                        )
                        val msg = if (hasProtected && !shizukuAuthorized) {
                            "$partialMsg — ${getString(R.string.delete_error_shizuku_required)}"
                        } else if (movedTrashIds.isNotEmpty()) {
                            partialMsg
                        } else {
                            getString(R.string.delete_error)
                        }
                        if (movedTrashIds.isNotEmpty()) {
                            za.kilowatch.ultimatefilemanager.recycle.RecycleBinUndoHelper.showUndoSnackbar(
                                anchorView = findViewById(R.id.main),
                                lifecycleOwner = this@FileBrowserActivity,
                                movedIds = movedTrashIds,
                                message = msg,
                                onRestored = { loadDirectory(currentDir) }
                            )
                        } else {
                            showPremiumSnackbar(msg)
                        }
                    }
                }
            } finally {
                withContext(Dispatchers.Main) {
                    progressDialog?.dismiss()
                }
            }
        }
    }

    private fun showRenameDialog(file: File) {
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
                val isRoot = file is za.kilowatch.ultimatefilemanager.storage.RootFile || za.kilowatch.ultimatefilemanager.storage.RootShellWrapper.isRootPath(file.absolutePath)
                val newFile = if (isRoot) {
                    za.kilowatch.ultimatefilemanager.storage.RootFile(file.parent ?: "/", newName, file.isDirectory)
                } else {
                    File(file.parent, newName)
                }
                lifecycleScope.launch(Dispatchers.IO) {
                    val isSaf = za.kilowatch.ultimatefilemanager.storage.SafTreeManager.isSafPath(file.absolutePath) || za.kilowatch.ultimatefilemanager.storage.SafTreeManager.hasTreePermissionForPath(this@FileBrowserActivity, file.absolutePath)
                    val success = if (isRoot) {
                        za.kilowatch.ultimatefilemanager.storage.RootShellWrapper.move(file.absolutePath, newFile.absolutePath)
                    } else if (isSaf) {
                        za.kilowatch.ultimatefilemanager.storage.SafTreeManager.rename(this@FileBrowserActivity, file.absolutePath, newName)
                    } else {
                        file.renameTo(newFile)
                    }
                    if (success) {
                        FileTagsManager.onPathMoved(this@FileBrowserActivity, file.absolutePath, newFile.absolutePath)
                        za.kilowatch.ultimatefilemanager.recycle.FolderDeleteRulesManager.onFolderRenamedOrMoved(
                            this@FileBrowserActivity,
                            za.kilowatch.ultimatefilemanager.recycle.FolderDeleteRuleResolver.SCOPE_LOCAL,
                            file.absolutePath,
                            newFile.absolutePath,
                            newName
                        )
                        MediaScannerNotifier.scanFiles(this@FileBrowserActivity, listOf(file.absolutePath, newFile.absolutePath))
                        lifecycleScope.launch(Dispatchers.IO) {
                            try {
                                val repo = UfmApplication.indexingRepository
                                if (file.isDirectory) {
                                    repo.deleteTreeFromIndex(file.absolutePath)
                                    val (sid, stype, _) = za.kilowatch.ultimatefilemanager.indexing.IndexingRepository.resolveStorageForPath(newFile.absolutePath)
                                    repo.indexFolder(newFile.absolutePath, sid, stype)
                                } else {
                                    repo.deleteFromIndex(file.absolutePath)
                                    val (sid, stype, _) = za.kilowatch.ultimatefilemanager.indexing.IndexingRepository.resolveStorageForPath(newFile.absolutePath)
                                    repo.indexFile(newFile, sid, stype)
                                }
                            } catch (e: Exception) {
                                Log.e("FileBrowser", "Index update failed for rename: ${e.message}")
                            }
                        }
                        withContext(Dispatchers.Main) {
                            fileAdapter.exitSelectionMode()
                            if (isSearchActive && rawSearchResults != null) {
                                val oldPath = file.absolutePath
                                val newPath = newFile.absolutePath
                                val oldPrefix = if (file.isDirectory) "$oldPath/" else ""
                                val newPrefix = if (file.isDirectory) "$newPath/" else ""
                                rawSearchResults = rawSearchResults?.map { f ->
                                    if (f.absolutePath == oldPath) {
                                        newFile
                                    } else if (file.isDirectory && f.absolutePath.startsWith(oldPrefix)) {
                                        File(newPrefix + f.absolutePath.removePrefix(oldPrefix))
                                    } else {
                                        f
                                    }
                                }
                                applySearchResultsFilterAndSort()
                            } else {
                                loadDirectory(currentDir)
                            }
                            showPremiumSnackbar(getString(R.string.rename_success))
                            dialog.dismiss()
                        }
                    } else {
                        withContext(Dispatchers.Main) {
                            showPremiumSnackbar(getString(R.string.rename_error))
                        }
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
    
    fun showFavoriteDialog(file: File) {
        za.kilowatch.ultimatefilemanager.shortcuts.FavoriteDialogHelper.showAddFavoriteDialog(
            context = this,
            activity = this,
            originalName = file.name,
            path = file.absolutePath,
            isFolder = file.isDirectory,
            isNetwork = false,
            onValidationError = { msg -> showPremiumSnackbar(msg) },
            onSaved = {
                fileAdapter.refreshFavorites(this)
                fileAdapter.notifyItemRangeChanged(0, fileAdapter.itemCount)
                fileAdapter.exitSelectionMode()
                showPremiumSnackbar(getString(R.string.favorite_added))
            }
        )
    }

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

    /**
     * Shows a dialog to name and create a new .txt file in [currentDir].
     * On success, opens the text viewer in edit mode.
     */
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
                createTextFile(name)
            }
        }

        dialog.show()
        dialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))
        DialogInputHelper.setupDialogInput(dialog, edtFileName) {
            dialogView.findViewById<View>(R.id.btnCreate)?.performClick()
        }
    }

    /**
     * Creates the .txt file with auto-rename on collision,
     * indexes it, reloads the directory, and opens the text viewer.
     */
    private fun createTextFile(baseName: String) {
        val isSaf = za.kilowatch.ultimatefilemanager.storage.SafTreeManager.isSafPath(currentDir.absolutePath) || za.kilowatch.ultimatefilemanager.storage.SafTreeManager.hasTreePermissionForPath(this, currentDir.absolutePath)
        val isRoot = isRootStorage || currentDir is za.kilowatch.ultimatefilemanager.storage.RootFile || za.kilowatch.ultimatefilemanager.storage.RootShellWrapper.isRootPath(currentDir.absolutePath)
        val fileToCreate = if (isSaf) {
            za.kilowatch.ultimatefilemanager.storage.SafFile(currentDir.absolutePath, baseName, false)
        } else if (isRoot) {
            var targetFile = za.kilowatch.ultimatefilemanager.storage.RootFile(currentDir.absolutePath, baseName, false)
            if (targetFile.exists()) {
                val nameWithoutExt = targetFile.nameWithoutExtension
                val ext = targetFile.extension
                var counter = 2
                while (targetFile.exists()) {
                    targetFile = za.kilowatch.ultimatefilemanager.storage.RootFile(currentDir.absolutePath, "$nameWithoutExt ($counter).$ext", false)
                    counter++
                }
            }
            targetFile
        } else {
            var targetFile = File(currentDir, baseName)
            if (targetFile.exists()) {
                val nameWithoutExt = targetFile.nameWithoutExtension
                val ext = targetFile.extension
                var counter = 2
                while (targetFile.exists()) {
                    targetFile = File(currentDir, "$nameWithoutExt ($counter).$ext")
                    counter++
                }
            }
            targetFile
        }

        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val created = if (isSaf) {
                    za.kilowatch.ultimatefilemanager.storage.SafTreeManager.createFile(this@FileBrowserActivity, currentDir.absolutePath, fileToCreate.name, "text/plain") != null
                } else if (isRoot) {
                    za.kilowatch.ultimatefilemanager.storage.RootShellWrapper.createFile(fileToCreate.absolutePath)
                } else {
                    fileToCreate.createNewFile()
                }
                if (created) {
                    // Index the new file (skip for root partitions)
                    if (!isRoot) {
                        try {
                            val (sid, stype) = IndexingRepository.resolveStorageForPath(fileToCreate.absolutePath)
                                .let { it.first to it.second }
                            UfmApplication.indexingRepository.indexFile(fileToCreate, sid, stype)
                        } catch (_: Exception) { }
                    }

                    withContext(Dispatchers.Main) {
                        loadDirectory(currentDir)
                        showPremiumSnackbar(getString(R.string.new_file_success))

                        // Open text viewer in edit mode
                        val intent = Intent(this@FileBrowserActivity, za.kilowatch.ultimatefilemanager.viewer.TextViewerActivity::class.java).apply {
                            putExtra(FileViewerRouter.EXTRA_FILE_PATH, fileToCreate.absolutePath)
                            putExtra(FileViewerRouter.EXTRA_FILE_NAME, fileToCreate.name)
                            putExtra(FileViewerRouter.EXTRA_START_IN_EDIT_MODE, true)
                        }
                        startActivity(intent)
                    }
                } else {
                    withContext(Dispatchers.Main) {
                        showPremiumSnackbar(getString(R.string.new_file_error))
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
            if (name.isEmpty()) {
                showPremiumSnackbar(getString(R.string.new_folder_empty))
            } else {
                dialog.dismiss()
                val isSaf = za.kilowatch.ultimatefilemanager.storage.SafTreeManager.isSafPath(currentDir.absolutePath) || za.kilowatch.ultimatefilemanager.storage.SafTreeManager.hasTreePermissionForPath(this@FileBrowserActivity, currentDir.absolutePath)
                val isRoot = isRootStorage || currentDir is za.kilowatch.ultimatefilemanager.storage.RootFile || za.kilowatch.ultimatefilemanager.storage.RootShellWrapper.isRootPath(currentDir.absolutePath)
                val newDir = if (isRoot) {
                    za.kilowatch.ultimatefilemanager.storage.RootFile(currentDir.absolutePath, name, true)
                } else if (za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.canUseShizukuForPath(currentDir.absolutePath)) {
                    za.kilowatch.ultimatefilemanager.storage.ShizukuFile(currentDir.absolutePath, name, true)
                } else if (isSaf) {
                    za.kilowatch.ultimatefilemanager.storage.SafFile(currentDir.absolutePath, name, true)
                } else {
                    File(currentDir, name)
                }
                lifecycleScope.launch(Dispatchers.IO) {
                    val exists = if (isRoot) {
                        za.kilowatch.ultimatefilemanager.storage.RootShellWrapper.exists(newDir.absolutePath)
                    } else if (za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.canUseShizukuForPath(currentDir.absolutePath)) {
                        za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.exists(newDir.absolutePath)
                    } else if (isSaf) {
                        za.kilowatch.ultimatefilemanager.storage.SafTreeManager.exists(this@FileBrowserActivity, newDir.absolutePath)
                    } else {
                        newDir.exists()
                    }
                    val created = if (exists) {
                        false
                    } else if (isRoot) {
                        za.kilowatch.ultimatefilemanager.storage.RootShellWrapper.mkdir(newDir.absolutePath)
                    } else if (za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.canUseShizukuForPath(currentDir.absolutePath)) {
                        za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.mkdir(newDir.absolutePath)
                    } else if (isSaf) {
                        za.kilowatch.ultimatefilemanager.storage.SafTreeManager.mkdir(this@FileBrowserActivity, currentDir.absolutePath, name)
                    } else {
                        newDir.mkdirs()
                    }

                    withContext(Dispatchers.Main) {
                        when {
                            exists -> showPremiumSnackbar(getString(R.string.new_folder_exists))
                            created -> {
                                if (!isRoot) {
                                    try {
                                        val (sid, stype) = za.kilowatch.ultimatefilemanager.indexing
                                            .IndexingRepository.resolveStorageForPath(newDir.absolutePath)
                                            .let { it.first to it.second }
                                        UfmApplication.indexingRepository.indexFile(newDir, sid, stype)
                                    } catch (_: Exception) { }
                                }
                                loadDirectory(currentDir)
                                showPremiumSnackbar(getString(R.string.new_folder_success))
                            }
                            else -> showPremiumSnackbar(getString(R.string.new_folder_error))
                        }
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
        (dialogView.findViewById<com.google.android.material.card.MaterialCardView>(R.id.cardExportMountedProvider))?.let { setupCardFocus(it, getColor(R.color.tv_glass_border)) }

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


    private fun showSelectMountedProviderForExportDialog(files: List<File>, mountedProviders: List<MountedDocumentProvider>) {
        DocumentProviderExportHelper.showSelectMountedProviderDialog(this, files, mountedProviders) { provider ->
            handleExportToProvider(files, provider)
        }
    }

    private fun handleExportToProvider(files: List<File>, provider: MountedDocumentProvider) {
        DocumentProviderExportHelper.handleExportToProvider(
            activity = this,
            files = files,
            provider = provider,
            onExportSingleFile = { file, prov ->
                exportSingleFileToProvider(file, prov)
            },
            onExportZip = { items, prov ->
                exportFilesAsZipToProvider(items, prov)
            },
            onExportShareSheet = { items, prov ->
                DocumentProviderExportHelper.exportFilesViaProviderApp(this, items, prov)
            }
        )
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
                android.widget.Toast.makeText(this@FileBrowserActivity, "Failed to create ZIP: ${e.message}", android.widget.Toast.LENGTH_SHORT).show()
            }
        )
    }

    private fun shareFiles(files: List<File>) {
        if (files.isEmpty()) return
        val isTv = za.kilowatch.ultimatefilemanager.util.DeviceUtils.isTvDevice(this)

        val layoutRes = if (isTv) R.layout.dialog_premium_share_chooser_tv else R.layout.dialog_premium_share_chooser
        val dialogView = LayoutInflater.from(this).inflate(layoutRes, null)
        val dialog = MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(dialogView)
            .create()

        val cardStandardShare = dialogView.findViewById<com.google.android.material.card.MaterialCardView>(R.id.cardStandardShare)
        val cardPremiumShare = dialogView.findViewById<com.google.android.material.card.MaterialCardView>(R.id.cardPremiumShare)
        val cardExportMountedProvider = dialogView.findViewById<com.google.android.material.card.MaterialCardView>(R.id.cardExportMountedProvider)
        val btnCancel = dialogView.findViewById<View>(R.id.btnCancel)

        val mountedProviders = DocumentProviderRepository.getMountedProviders(this)
        if (mountedProviders.isNotEmpty()) {
            cardExportMountedProvider?.visibility = View.VISIBLE
            cardExportMountedProvider?.setOnClickListener {
                dialog.dismiss()
                showSelectMountedProviderForExportDialog(files, mountedProviders)
            }
        } else {
            cardExportMountedProvider?.visibility = View.GONE
        }

        cardStandardShare.setOnClickListener {
            dialog.dismiss()
            performStandardShare(files)
        }

        cardPremiumShare.setOnClickListener {
            dialog.dismiss()
            if (isTv) {
                val filePaths = ArrayList(files.map { it.absolutePath })
                val intent = Intent(this, PremiumShareTvActivity::class.java).apply {
                    putStringArrayListExtra("files", filePaths)
                    putExtra("target_type", "web")
                }
                startActivity(intent)
                fileAdapter.exitSelectionMode()
            } else {
                showTargetChooserDialog(files)
            }
        }

        btnCancel.setOnClickListener {
            dialog.dismiss()
        }

        if (isTv) {
            setupTvShareChooserFocus(dialog, dialogView, cardStandardShare, cardPremiumShare, btnCancel)
        }

        dialog.show()
        dialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))
    }

    private fun performStandardShare(files: List<File>) {
        try {
            val uris = ArrayList<Uri>()
            for (file in files) {
                val uri = FileProvider.getUriForFile(this, "${packageName}.fileprovider", file)
                uris.add(uri)
            }

            val intent = if (uris.size == 1) {
                Intent(Intent.ACTION_SEND).apply {
                    val ext = files[0].extension.lowercase()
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
            fileAdapter.exitSelectionMode()
        } catch (e: Exception) {
            showPremiumSnackbar(getString(R.string.share_error))
        }
    }

    private fun showTargetChooserDialog(files: List<File>) {
        val dialogView = LayoutInflater.from(this).inflate((if (za.kilowatch.ultimatefilemanager.util.DeviceUtils.isTvDevice(this)) R.layout.dialog_premium_target_chooser_tv else R.layout.dialog_premium_target_chooser), null)
        val dialog = MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(dialogView)
            .create()

        val cardTargetTv = dialogView.findViewById<com.google.android.material.card.MaterialCardView>(R.id.cardTargetTv)
        val cardTargetMobilePc = dialogView.findViewById<com.google.android.material.card.MaterialCardView>(R.id.cardTargetMobilePc)
        val btnCancel = dialogView.findViewById<View>(R.id.btnCancel)

        val filePaths = ArrayList(files.map { it.absolutePath })

        cardTargetTv.setOnClickListener {
            dialog.dismiss()
            val intent = Intent(this, PremiumShareActivity::class.java).apply {
                putStringArrayListExtra("files", filePaths)
                putExtra("target_type", "tv")
            }
            startActivity(intent)
            fileAdapter.exitSelectionMode()
        }

        cardTargetMobilePc.setOnClickListener {
            dialog.dismiss()
            val intent = Intent(this, PremiumShareActivity::class.java).apply {
                putStringArrayListExtra("files", filePaths)
                putExtra("target_type", "web")
            }
            startActivity(intent)
            fileAdapter.exitSelectionMode()
        }

        btnCancel.setOnClickListener {
            dialog.dismiss()
        }

        dialog.show()
        dialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))
    }

    private fun updatePasteFab() {
        if (isExtractDestPickerMode || isCompressDestPickerMode || isImageCompressDestPickerMode ||
            isGifCreatorDestPickerMode || isSyncFolderPickerMode || isAdvancedSyncFolderPickerMode ||
            isAdvancedSyncDestPickerMode || isLocationPickerMode || isNetworkCachePickerMode || isLocalCachePickerMode ||
            isQuickTransferPickerMode || isShareDestPickerMode || isNotepadFolderPicker ||
            isScannerFolderPicker || isToolDestPicker || (isPickerMode && isPickerMultiSelect) || isViewerDestPicker || isTorrentDownloadLocationPicker || isAutoBackupFolderPicker || isSafCopyDestPickerMode || isKeyfilePickerMode ||
            isCertPickerMode || isSupportAttachmentPicker || isSmartSortPickerMode) {
            applyPickerFabState()
            return
        }

        val total = FileClipboard.totalItemCount()

        if (total > 0) {
            if (FileClipboard.slots.any { it.isExtract }) {
                fabPaste.text = "${getString(R.string.extract_here)} ($total)"
                fabPaste.setIconResource(R.drawable.ic_extract)
            } else {
                fabPaste.text = "${getString(R.string.action_paste)} ($total)"
                fabPaste.setIconResource(R.drawable.ic_paste)
            }
            fabPaste.visibility = View.VISIBLE
        } else {
            fabPaste.visibility = View.GONE
        }
        updateFabPositions()
    }

    private fun applyPickerFabState() {
        when {
            isExtractDestPickerMode -> {
                fabPaste.setText(R.string.extract_here_1)
                fabPaste.setIconResource(R.drawable.ic_folder)
                fabPaste.visibility = View.VISIBLE
                fabPaste.setOnClickListener { showConfirmExtractLocalFolderDialog() }
            }
            isCompressDestPickerMode -> {
                fabPaste.setText(R.string.use_this_folder)
                fabPaste.setIconResource(R.drawable.ic_compress)
                fabPaste.visibility = View.VISIBLE
                fabPaste.setOnClickListener { showConfirmCompressLocalFolderDialog() }
            }
            isImageCompressDestPickerMode -> {
                fabPaste.setText(R.string.use_this_folder_image)
                fabPaste.setIconResource(R.drawable.ic_compress_image)
                fabPaste.visibility = View.VISIBLE
                fabPaste.setOnClickListener { showConfirmImageCompressLocalFolderDialog() }
            }
            isGifCreatorDestPickerMode -> {
                fabPaste.setText(R.string.use_this_folder)
                fabPaste.setIconResource(R.drawable.ic_gif)
                fabPaste.visibility = View.VISIBLE
                fabPaste.setOnClickListener { showConfirmGifCreatorLocalFolderDialog() }
            }
            isSyncFolderPickerMode -> {
                fabPaste.setText(R.string.use_this_folder)
                fabPaste.setIconResource(R.drawable.ic_sync)
                fabPaste.visibility = View.VISIBLE
                fabPaste.setOnClickListener { showConfirmSyncLocalFolderDialog() }
            }
            isAdvancedSyncFolderPickerMode -> {
                fabPaste.setText(R.string.use_this_folder)
                fabPaste.setIconResource(R.drawable.ic_sync_advanced)
                fabPaste.visibility = View.VISIBLE
                fabPaste.setOnClickListener { showConfirmAdvancedSyncLocalFolderDialog() }
            }
            isAdvancedSyncDestPickerMode -> {
                fabPaste.setText(R.string.use_this_folder)
                fabPaste.setIconResource(R.drawable.ic_sync_advanced)
                fabPaste.visibility = View.VISIBLE
                fabPaste.setOnClickListener { showConfirmAdvancedSyncDestFolderDialog() }
            }
            isLocationPickerMode -> {
                fabPaste.setText(R.string.use_this_folder)
                fabPaste.setIconResource(R.drawable.ic_folder)
                fabPaste.visibility = View.VISIBLE
                fabPaste.setOnClickListener { showConfirmLocationPickerLocalFolderDialog() }
            }
            isNetworkCachePickerMode -> {
                fabPaste.setText(R.string.nt_use_this_folder_for_caching)
                fabPaste.setIconResource(R.drawable.ic_folder)
                fabPaste.visibility = View.VISIBLE
                fabPaste.setOnClickListener { showConfirmNetworkCacheFolderDialog() }
            }
            isLocalCachePickerMode -> {
                fabPaste.setText(R.string.lt_use_this_folder_for_caching)
                fabPaste.setIconResource(R.drawable.ic_folder)
                fabPaste.visibility = View.VISIBLE
                fabPaste.setOnClickListener { showConfirmLocalCacheFolderDialog() }
            }
            isQuickTransferPickerMode -> {
                val isMove = intent.getStringExtra(EXTRA_QUICK_TRANSFER_OP) == "MOVE"
                fabPaste.setText(if (isMove) R.string.quick_transfer_move_here else R.string.quick_transfer_copy_here)
                fabPaste.setIconResource(if (isMove) R.drawable.ic_move else R.drawable.ic_copy)
                fabPaste.visibility = View.VISIBLE
                fabPaste.setOnClickListener { showConfirmQuickTransferDialog(isMove) }
            }
            isShareDestPickerMode -> {
                fabPaste.setText(R.string.use_this_folder)
                fabPaste.setIconResource(R.drawable.ic_folder)
                fabPaste.visibility = View.VISIBLE
                fabPaste.setOnClickListener { showConfirmShareDestDialog() }
            }
            isNotepadFolderPicker -> {
                fabPaste.setText(R.string.use_this_folder)
                fabPaste.setIconResource(R.drawable.ic_folder)
                fabPaste.visibility = View.VISIBLE
                fabPaste.setOnClickListener { showConfirmNotepadFolderDialog() }
            }
            isScannerFolderPicker -> {
                fabPaste.setText(R.string.scanner_use_this_folder)
                fabPaste.setIconResource(R.drawable.ic_scanner)
                fabPaste.visibility = View.VISIBLE
                fabPaste.setOnClickListener { showConfirmScannerFolderDialog() }
            }
            isToolDestPicker -> {
                fabPaste.setText(R.string.tool_dest_picker_fab)
                fabPaste.setIconResource(R.drawable.ic_folder)
                fabPaste.visibility = View.VISIBLE
                fabPaste.setOnClickListener { showConfirmToolDestDialog() }
            }
            isPickerMode && isPickerMultiSelect -> {
                updateMultiPickerFab()
            }
            isViewerDestPicker -> {
                fabPaste.setText(R.string.viewer_picker_fab_text)
                fabPaste.setIconResource(R.drawable.ic_folder)
                fabPaste.visibility = View.VISIBLE
                fabPaste.setOnClickListener { showConfirmViewerDestDialog() }
            }
            isTorrentDownloadLocationPicker -> {
                fabPaste.setText(R.string.torrent_location_picker_fab_text)
                fabPaste.setIconResource(R.drawable.ic_folder)
                fabPaste.visibility = View.VISIBLE
                fabPaste.setOnClickListener { showConfirmDownloadLocationDialog() }
            }
            isAutoBackupFolderPicker -> {
                fabPaste.setText(R.string.auto_backup_select_folder)
                fabPaste.setIconResource(R.drawable.ic_cloud)
                fabPaste.visibility = View.VISIBLE
                fabPaste.setOnClickListener { showConfirmAutoBackupFolderDialog() }
            }
            isSafCopyDestPickerMode -> {
                fabPaste.setText(R.string.use_this_folder)
                fabPaste.setIconResource(R.drawable.ic_folder)
                fabPaste.visibility = View.VISIBLE
                fabPaste.setOnClickListener { showConfirmSafCopyDestDialog() }
            }
            isSupportAttachmentPicker -> {
                fabPaste.setText(R.string.support_attach_file)
                fabPaste.setIconResource(R.drawable.ic_add)
                fabPaste.visibility = if (selectedKeyFilePath != null) View.VISIBLE else View.GONE
                fabPaste.setOnClickListener { showConfirmSupportAttachmentDialog() }
            }
            isKeyfilePickerMode -> {
                fabPaste.setText(R.string.use_this_key_file)
                fabPaste.setIconResource(R.drawable.ic_folder)
                fabPaste.visibility = if (selectedKeyFilePath != null) View.VISIBLE else View.GONE
                fabPaste.setOnClickListener { showConfirmKeyfilePickedDialog() }
            }
            isCertPickerMode -> {
                fabPaste.setText(R.string.remote_use_ca)
                fabPaste.setIconResource(R.drawable.ic_lock)
                fabPaste.visibility = if (selectedKeyFilePath != null) View.VISIBLE else View.GONE
                fabPaste.setOnClickListener { showConfirmCertPickedDialog() }
            }
            isSmartSortPickerMode -> {
                fabPaste.setText(R.string.smart_sort_here)
                fabPaste.setIconResource(R.drawable.ic_sort)
                fabPaste.visibility = View.VISIBLE
                fabPaste.setOnClickListener { confirmSmartSortFolder() }
            }
        }
        updateFabPositions()
    }

    private fun showClipboardSheet() {
        if (!FileClipboard.hasItems()) return
        za.kilowatch.ultimatefilemanager.ui.ClipboardSheetHelper.show(
            activity = this,
            anchorView = findViewById(android.R.id.content),
            onPasteAll = { performPaste() },
            onPasteSlot = { slotId -> performPaste(targetSlotId = slotId) },
            onClipboardMutated = { updatePasteFab() }
        )
    }

    private fun performPaste(targetSlotId: Long? = null) {
        if (isTransferring) return
        val targetSlots = if (targetSlotId != null) FileClipboard.slots.filter { it.id == targetSlotId } else FileClipboard.slots
        if (targetSlots.isEmpty()) return
        val isExtractOperation = targetSlots.any { it.isExtract }
        val effectiveDestDir = quickTransferDestDir ?: currentDir

        // ── Build progress dialog (mobile / TV) ────────────────────────
        val isTvDevice = DeviceUtils.isTvDevice(this)
        val layoutRes = if (isTvDevice) R.layout.dialog_transfer_progress_tv else R.layout.dialog_transfer_progress
        val dialogView = layoutInflater.inflate(layoutRes, null)
        val txtTitle = dialogView.findViewById<TextView>(R.id.txtProgressTitle)
        val filesText = dialogView.findViewById<TextView>(R.id.txtProgressFiles)
        val statusText = dialogView.findViewById<TextView>(R.id.txtProgressCurrentFile)
        val detailText = dialogView.findViewById<TextView>(R.id.txtProgressSize)
        val dialogProgress = dialogView.findViewById<com.google.android.material.progressindicator.LinearProgressIndicator>(R.id.progressFile)
        val speedText = dialogView.findViewById<TextView>(R.id.txtProgressSpeed)
        txtTitle?.setText(R.string.transferring_files)
        statusText?.setText(R.string.preparing)

        val helper = TransferProgressDialogHelper(this, dialogView, isTvDevice)

        val dialog = MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(dialogView)
            .setCancelable(false)
            .create()
        dialog.show()
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        helper.attachCancelButton(dialog) {
            za.kilowatch.ultimatefilemanager.util.TransferManager.cancelAll()
        }

        isTransferring = true

        // Speed tracking state (captured in the onProgress closure below)
        var speedLastBytes = 0L
        var speedLastMs = android.os.SystemClock.elapsedRealtime()

        // ── UI adapter — TransferManager drives these callbacks on the main thread ──
        val pasteOutcomeTracker = za.kilowatch.ultimatefilemanager.util.TransferOutcomeTracker()
        val ui = object : za.kilowatch.ultimatefilemanager.util.TransferManager.TransferUi {
            override val activity: android.app.Activity? get() = this@FileBrowserActivity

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
                    val copiedStr = android.text.format.Formatter.formatFileSize(this@FileBrowserActivity, bytesCopied)
                    val totalStr = if (totalBytes == lastTotalBytes) {
                        lastTotalStr
                    } else {
                        lastTotalBytes = totalBytes
                        (if (totalBytes > 0) android.text.format.Formatter.formatFileSize(this@FileBrowserActivity, totalBytes) else "?").also {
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
                        statusText?.text = fileName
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
                    lastFileName = null
                    statusText.text = getString(R.string.transfer_retrying_notif, fileName, attempt, maxAttempts)
                } catch (_: Exception) {}
            }

            override fun onFinished(summary: za.kilowatch.ultimatefilemanager.util.TransferManager.TransferSummary) {
                isTransferring = false
                if (isFinishing || isDestroyed) return
                try { dialog.dismiss() } catch (_: Exception) {}

                // Cancelled (dialog or notification): behave like the old in-app cancel — dismiss,
                // refresh, and stay (a quick-picker keeps its destination folder so the user can retry).
                if (summary.cancelled) {
                    updatePasteFab()
                    loadDirectory(currentDir)
                    return
                }

                quickTransferDestDir = null
                if (isQuickTransferPickerMode) {
                    val result = Intent().apply {
                        putExtra(RESULT_SELECTED_LOCAL_PATH, effectiveDestDir.absolutePath)
                        putExtra("QT_SUCCESS_COUNT", summary.successCount)
                        putExtra("QT_FAIL_COUNT", summary.failCount)
                        // FR-15 — the caller has no TransferSummary of its own, so the two pieces
                        // it needs to report exclusions have to travel with the result. Without
                        // these the reason is dropped for every Quick Transfer, which is the
                        // transfer route most likely to hit a FAT32 card (the destination is
                        // picked by hand, and an SD card is a normal thing to pick).
                        putExtra("QT_SKIPPED_COUNT", summary.skippedCount)
                        putExtra("QT_MESSAGE", summary.message)
                    }
                    setResult(RESULT_OK, result)
                    finish()
                    return
                }

                updatePasteFab()
                loadDirectory(currentDir)
                InstantSyncWatcher.notifyDirectoryChanged(this@FileBrowserActivity, currentDir.absolutePath)

                val summaryText = TransferSummaryText.pasteResult(
                    // `this` here is the anonymous TransferUi, not the Activity.
                    context = this@FileBrowserActivity,
                    successCount = summary.successCount,
                    failCount = summary.failCount,
                    skippedCount = summary.skippedCount,
                    message = summary.message,
                    isExtract = summary.isExtract
                )
                if (pasteOutcomeTracker.failedCount > 0) {
                    val opLabel = if (summary.isExtract) getString(R.string.action_extract_here) else getString(R.string.action_paste)
                    za.kilowatch.ultimatefilemanager.ui.TransferResultDialogHelper.showOutcome(
                        context = this@FileBrowserActivity,
                        operationLabel = opLabel,
                        successMessage = summaryText,
                        tracker = pasteOutcomeTracker,
                        onSuccessFeedback = { msg -> showPremiumSnackbar(msg) }
                    )
                } else {
                    showPremiumSnackbar(summaryText)
                }
            }
        }

        // Cancel → abort via the holder (closes sockets, cancels the coroutine).
        dialog.getButton(android.app.AlertDialog.BUTTON_NEGATIVE).setOnClickListener {
            if (isFinishing || isDestroyed) return@setOnClickListener
            za.kilowatch.ultimatefilemanager.util.TransferManager.cancelAll()
        }

        val engineCtx = LocalPasteEngine.LocalPasteContext(
            appContext = applicationContext,
            outcomeTracker = pasteOutcomeTracker,
            currentDir = currentDir,
            effectiveDestDir = effectiveDestDir,
            storageId = storageId,
            storageType = storageType,
            slots = targetSlots,
            targetSlotId = targetSlotId
        )

        za.kilowatch.ultimatefilemanager.util.TransferManager.submit(ui, currentDir.absolutePath, isExtractOperation) { session ->
            LocalPasteEngine.pasteIntoLocal(session, engineCtx)
        }
    }

    private suspend fun syncFolderWithIndex(directory: File) {
        if (UfmApplication.indexingRepository.hasUserDeclinedIndexing(storageId)) return
        
        try {
            val db = UfmIndexingDatabase.getInstance(this@FileBrowserActivity)
            val dao = db.fileIndexDao()
            val metadataExtractor = MetadataExtractor(this@FileBrowserActivity)
            
            // 1. Snapshot physical files
            val isSaf = directory is za.kilowatch.ultimatefilemanager.storage.SafFile ||
                        za.kilowatch.ultimatefilemanager.storage.SafTreeManager.isSafPath(directory.absolutePath) ||
                        za.kilowatch.ultimatefilemanager.storage.SafTreeManager.hasTreePermissionForPath(this@FileBrowserActivity, directory.absolutePath)
            if (isSaf) {
                za.kilowatch.ultimatefilemanager.storage.SafTreeManager.invalidatePath(directory.absolutePath)
            }
            val actualFiles: List<File> = if (isSaf) {
                za.kilowatch.ultimatefilemanager.storage.SafTreeManager.listFiles(this@FileBrowserActivity, directory.absolutePath)
            } else if (za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.canUseShizukuForPath(directory.absolutePath)) {
                when (val res = za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.listFilesDetailed(directory.absolutePath)) {
                    is za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.ShizukuListResult.Success -> res.files
                    is za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.ShizukuListResult.PermissionDenied,
                    is za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.ShizukuListResult.Error -> return
                }
            } else {
                directory.listFiles()?.toList() ?: emptyList<File>()
            }

            val actualFilePaths = actualFiles.map { it.absolutePath }.toSet()
            
            // 2. Fetch existing DB entries to compare against physical files before writing
            val existingInDb = dao.getFilesInFolder(directory.absolutePath)
            val existingByPath = existingInDb.associateBy { it.path }

            // 3. Identify only new or modified files
            val toInsertOrUpdate = mutableListOf<za.kilowatch.ultimatefilemanager.indexing.FileIndex>()
            for (file in actualFiles) {
                val existing = existingByPath[file.absolutePath]
                val fileLen = file.length()
                val fileLastMod = file.lastModified()
                val fileIsDir = file.isDirectory
                if (existing == null || existing.lastModified != fileLastMod || existing.size != fileLen || existing.isDirectory != fileIsDir) {
                    toInsertOrUpdate.add(metadataExtractor.extractMetadata(file, storageId, storageType, MetadataExtractor.HashAlgorithm.NONE))
                }
            }

            if (toInsertOrUpdate.isNotEmpty()) {
                dao.insertAll(toInsertOrUpdate)
            }
            
            // 4. Remove DB entries that are physically gone
            val stalePaths = existingInDb.map { it.path }.filter { it !in actualFilePaths }
            if (stalePaths.isNotEmpty()) {
                dao.deleteByPaths(stalePaths)
            }
            
            if (toInsertOrUpdate.isNotEmpty() || stalePaths.isNotEmpty()) {
                Log.d("FileBrowser", "Synchronized folder to DB index (changed ${toInsertOrUpdate.size}, removed ${stalePaths.size}): ${directory.absolutePath}")
            }
        } catch (e: Exception) {
            Log.e("FileBrowser", "Error syncing folder: ${e.message}")
        }
    }

    private fun isAppSpecificPath(path: String): Boolean {
        val appData = "Android/data/$packageName"
        val appMedia = "Android/media/$packageName"
        val appObb = "Android/obb/$packageName"
        val intFiles = filesDir.absolutePath
        val intCache = cacheDir.absolutePath
        return path.contains(appData) || path.contains(appMedia) || path.contains(appObb) ||
               path.startsWith(intFiles) || path.startsWith(intCache)
    }

    private fun isRestrictedStorageRoot(dir: File, sessionRoot: String): Boolean {
        if (isTv) return false
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.R) return false
        if (android.os.Environment.isExternalStorageManager()) return false
        if (isAppSpecificPath(dir.absolutePath)) return false
        if (dir.absolutePath.startsWith("saf://") || za.kilowatch.ultimatefilemanager.storage.SafTreeManager.isSafPath(dir.absolutePath)) return false
        if (dir.absolutePath != sessionRoot) return false

        val canList = try {
            val list = dir.listFiles()
            list != null && dir.canRead()
        } catch (_: Exception) {
            false
        }
        if (canList) return false

        val internalRoot = android.os.Environment.getExternalStorageDirectory().absolutePath
        return dir.absolutePath == internalRoot ||
               dir.absolutePath == "/storage/emulated/0" ||
               dir.absolutePath == "/sdcard" ||
               dir.absolutePath.matches(Regex("^/storage/[^/]+/?$"))
    }

    private fun loadDirectory(directory: File, preserveSelection: Boolean = false) {
        if (isTransferring) return   // Don't refresh while a copy/move is in progress
        storageSpaceJob?.cancel()

        val pathStr = SafFile.cleanSafPath(directory.absolutePath)
        if (!isCategoryMode) {
            za.kilowatch.ultimatefilemanager.settings.FavoriteBadgeManager.markFolderSeenByPathAsync(applicationContext, pathStr)
        }
        updateActiveFolderWatch(pathStr)
        refreshUsageBars(pathStr)
        val isProtected = za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.isProtectedPath(pathStr)
        val canUseRoot = directory is za.kilowatch.ultimatefilemanager.storage.RootFile ||
                (za.kilowatch.ultimatefilemanager.settings.RootPreferenceManager.isRootEnabled(this) &&
                 za.kilowatch.ultimatefilemanager.storage.RootShellWrapper.isAuthorized(this))
        val canUseShizuku = isProtected && za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.canUseShizukuForPath(pathStr)
        val isSaf = za.kilowatch.ultimatefilemanager.storage.SafTreeManager.isSafPath(pathStr) ||
                za.kilowatch.ultimatefilemanager.storage.SafTreeManager.hasTreePermissionForPath(this, pathStr) ||
                directory is za.kilowatch.ultimatefilemanager.storage.SafFile ||
                pathStr.startsWith("saf://")

        za.kilowatch.ultimatefilemanager.util.GoRoLog.d("SafStorage", "loadDirectory: path=$pathStr, isProtected=$isProtected, canUseRoot=$canUseRoot, canUseShizuku=$canUseShizuku, isSaf=$isSaf, directoryClass=${directory::class.java.simpleName}")

        val targetDir = if (pathStr == rootPath && !pathStr.startsWith("saf://") && !isRootStorage) {
            File(pathStr)
        } else if (isProtected && canUseRoot && directory !is za.kilowatch.ultimatefilemanager.storage.RootFile) {
            za.kilowatch.ultimatefilemanager.storage.RootFile(pathStr, true)
        } else if (canUseShizuku && directory !is za.kilowatch.ultimatefilemanager.storage.ShizukuFile) {
            val pName = pathStr.substringAfterLast("/")
            val pParent = pathStr.substringBeforeLast("/", "")
            za.kilowatch.ultimatefilemanager.storage.ShizukuFile(pParent, pName, true)
        } else if (isSaf && directory !is za.kilowatch.ultimatefilemanager.storage.SafFile) {
            za.kilowatch.ultimatefilemanager.storage.SafFile(pathStr, true)
        } else {
            directory
        }

        // Clear file selection highlight when navigating directories
        if (isSupportAttachmentPicker) {
            selectedKeyFilePath = null
            fileAdapter.focusedPath = null
        }

        // Load folder-specific sort settings (or fall back to global) on IO thread
        lifecycleScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val state = if (isCategoryMode) {
                SortFilterPreferenceManager.loadCategory(this@FileBrowserActivity, categoryFilterType)
                    ?: SortFilterPreferenceManager.loadGlobal(this@FileBrowserActivity)
            } else {
                SortFilterPreferenceManager.loadForPath(this@FileBrowserActivity, targetDir.absolutePath)
                    ?: SortFilterPreferenceManager.loadGlobal(this@FileBrowserActivity)
            }
            val hasFolderOverride = if (isCategoryMode) false else SortFilterPreferenceManager.hasFolderOverride(this@FileBrowserActivity, targetDir.absolutePath)
            val viewModeToApply = state.viewMode ?: ViewModeManager.load(this@FileBrowserActivity)
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                sortMode  = state.sortMode
                sortOrder = state.sortOrder
                if (!isCategoryMode) {
                    filterType = state.filterType
                    currentDateFilter = state.dateFilter
                    currentSizeFilter = state.sizeFilter
                    activeTagsFilter = state.activeTags
                }
                folderSpecificShowHidden = if (hasFolderOverride) state.showHidden else null
                folderSpecificShowExtensions = if (hasFolderOverride) state.showExtensions else null
                if (fileAdapter.showExtensionsOverride != folderSpecificShowExtensions) {
                    fileAdapter.showExtensionsOverride = folderSpecificShowExtensions
                    fileAdapter.notifyDataSetChanged()
                }
                updateSortBadge(hasFolderOverride)
                if (fileAdapter.viewMode != viewModeToApply) {
                    applyViewMode(viewModeToApply)
                }
            }
        }

        currentDir = targetDir
        recordCurrentLocation()
        updateBreadcrumbs()

        // Exit selection mode when navigating or after an operation. Preserve it only
        // when reloading the same directory on resume (background/foreground).
        if (fileAdapter.isSelectionMode && !preserveSelection) {
            fileAdapter.exitSelectionMode()
        }

        // Update toolbar (mobile) or TV header views
        val title = if (isCategoryMode) (categoryName ?: storageLabel) else {
             if (targetDir.absolutePath == rootPath) storageLabel else targetDir.name
        }
        val isRestrictedRoot = isRestrictedStorageRoot(targetDir, rootPath)

        val subtitleText = if (isCategoryMode) {
            getString(R.string.files_on_storagelabel, storageLabel)
        } else if (isRestrictedRoot) {
            val count = za.kilowatch.ultimatefilemanager.storage.SafLocationRepository.getLocationsForStorage(this, targetDir.absolutePath).size +
                    za.kilowatch.ultimatefilemanager.storage.SafTreeManager.getGrantedPathsForStorage(this, targetDir.absolutePath).size
            getString(R.string.storage_selected_folders_mode, count)
        } else if (targetDir.absolutePath == rootPath) {
            if (SafTreeManager.isSafPath(targetDir.absolutePath)) {
                getString(R.string.saf_storage)
            } else {
                storageSpaceJob = lifecycleScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                    try {
                        val freeBytes = targetDir.freeSpace
                        val totalBytes = targetDir.totalSpace
                        if (totalBytes > 0) {
                            val freeStr = android.text.format.Formatter.formatFileSize(this@FileBrowserActivity, freeBytes)
                            val totalStr = android.text.format.Formatter.formatFileSize(this@FileBrowserActivity, totalBytes)
                            val spaceText = "$freeStr free of $totalStr"
                            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                                if (currentDir.absolutePath == targetDir.absolutePath && !isDestroyed && !isFinishing) {
                                    toolbar.subtitle = spaceText
                                    findViewById<android.widget.TextView>(R.id.txtTvSubtitle)?.text = spaceText
                                    findViewById<android.widget.TextView>(R.id.txtSubtitle)?.text = spaceText
                                }
                            }
                        }
                    } catch (_: Exception) {
                        // Keep initial path subtitle
                    }
                }
                targetDir.absolutePath
            }
        } else {
            val rel = targetDir.absolutePath.removePrefix(rootPath).trimStart('/')
            if (rel.isNotEmpty()) rel else targetDir.absolutePath
        }
        toolbar.subtitle = subtitleText
        // TV and Mobile header views
        findViewById<android.widget.TextView>(R.id.txtTvTitle)?.text = title
        findViewById<android.widget.TextView>(R.id.txtTvSubtitle)?.text = subtitleText
        findViewById<android.widget.TextView>(R.id.txtSubtitle)?.text = subtitleText



        val badgeStorage = findViewById<android.widget.TextView>(R.id.badgeStorageType)
        if (badgeStorage != null && !isTv) {
            badgeStorage.visibility = View.VISIBLE
            badgeStorage.text = when {
                storageLabel.contains("Vault", ignoreCase = true) -> "VAULT"
                isCategoryMode -> "CATEGORY"
                isRootStorage || currentDir is za.kilowatch.ultimatefilemanager.storage.RootFile ||
                    za.kilowatch.ultimatefilemanager.storage.RootShellWrapper.isRootPath(currentDir.absolutePath) -> "ROOT"
                SafTreeManager.isSafPath(rootPath) || isRestrictedRoot -> "SAF"
                rootPath.contains("emulated", ignoreCase = true) -> "LOCAL"
                rootPath.contains("sdcard", ignoreCase = true) || rootPath.contains("storage/", ignoreCase = true) -> "STORAGE"
                else -> "LOCAL"
            }
        }

        if (isCategoryMode) {
            // Hide "New Folder" and "Paste" in category mode
            findViewById<View>(R.id.btnCreateNew)?.visibility = View.GONE
            findViewById<View>(R.id.btnViewToggle)?.visibility = View.GONE
            updatePasteFab() // This will check isCategoryMode
        }

        // In restricted mode at the storage root, list granted SAF folders directly
        if (isRestrictedRoot) {
            folderFlowJob?.cancel()
            folderFlowJob = lifecycleScope.launch(Dispatchers.IO) {
                val showHidden = effectiveShowHidden()
                val hiddenPaths = za.kilowatch.ultimatefilemanager.settings.HiddenFilesDatabase.getInstance(applicationContext).hiddenFileDao().getAllPaths().toSet()

                val locations = za.kilowatch.ultimatefilemanager.storage.SafLocationRepository.getLocationsForStorage(this@FileBrowserActivity, targetDir.absolutePath)
                val grantedPaths = za.kilowatch.ultimatefilemanager.storage.SafTreeManager.getGrantedPathsForStorage(this@FileBrowserActivity, targetDir.absolutePath)

                val fileList = mutableListOf<File>()
                val seenPaths = mutableSetOf<String>()

                for (loc in locations) {
                    val p = if (loc.getDisplayPath().isNotEmpty()) loc.getDisplayPath() else "saf://${loc.id}"
                    if (seenPaths.add(p)) {
                        val safFile = za.kilowatch.ultimatefilemanager.storage.SafFile(pathname = p, isDir = true)
                        fileList.add(safFile)
                    }
                }

                for (path in grantedPaths) {
                    if (seenPaths.add(path)) {
                        val safFile = za.kilowatch.ultimatefilemanager.storage.SafFile(pathname = path, isDir = true)
                        fileList.add(safFile)
                    }
                }

                val visibleFiles = fileList.filter { isFileVisible(it, showHidden, hiddenPaths) }
                val sorted = sortAndFilterFiles(visibleFiles)

                withContext(Dispatchers.Main) {
                    submitAdapterList {
                        fileAdapter.submitList(sorted, showAllAsIndexed = false, hiddenPaths = hiddenPaths, showHidden = showHidden)
                        updateEmptyState(sorted.isEmpty())
                        applyFileFocus()
                    }
                }
            }
            return
        }

        // Show files: 
        // 1. If indexing is NOT declined, collect from Room Flow for reactive updates.
        // 2. If indexing IS declined, fetch directly from filesystem via listFiles().
        folderFlowJob?.cancel()
        lastRootError = null
        lastElevatedError = null

        val isRootDir = isRootStorage || targetDir is za.kilowatch.ultimatefilemanager.storage.RootFile || za.kilowatch.ultimatefilemanager.storage.RootShellWrapper.isRootPath(targetDir.absolutePath)
        if (isRootDir) {
            folderFlowJob = lifecycleScope.launch(Dispatchers.IO) {
                val showHidden = effectiveShowHidden()
                val hiddenPaths = za.kilowatch.ultimatefilemanager.settings.HiddenFilesDatabase.getInstance(applicationContext).hiddenFileDao().getAllPaths().toSet()
                coroutineContext.ensureActive()
                if (!za.kilowatch.ultimatefilemanager.settings.RootPreferenceManager.isRootEnabled(this@FileBrowserActivity)) {
                    val disabledFailure = RootListResult.Failure(
                        reason = RootFailureReason.ROOT_DISABLED,
                        exitCode = -1,
                        detail = "",
                        diagnostics = RootDiagnostics(
                            path = targetDir.absolutePath,
                            mountMasterActive = RootShellWrapper.isMountMaster(),
                            suPath = RootShellWrapper.getResolvedSuPath(),
                            reason = RootFailureReason.ROOT_DISABLED,
                            exitCode = -1
                        )
                    )
                    withContext(Dispatchers.Main) {
                        lastRootError = disabledFailure
                        submitAdapterList {
                            fileAdapter.submitList(emptyList(), showAllAsIndexed = false, hiddenPaths = hiddenPaths, showHidden = showHidden)
                            updateEmptyState(true)
                        }
                    }
                    return@launch
                }
                when (val result = za.kilowatch.ultimatefilemanager.storage.RootShellWrapper.listFilesDetailed(targetDir.absolutePath)) {
                    is RootListResult.Success -> {
                        val visibleFiles = result.files.filter { isFileVisible(it, showHidden, hiddenPaths) }
                        val sorted = sortAndFilterFiles(visibleFiles)
                        withContext(Dispatchers.Main) {
                            lastRootError = null
        lastElevatedError = null
                            submitAdapterList {
                                fileAdapter.submitList(sorted, showAllAsIndexed = false, hiddenPaths = hiddenPaths, showHidden = showHidden)
                                updateEmptyState(sorted.isEmpty())
                                applyFileFocus()
                            }
                        }
                    }
                    is RootListResult.Failure -> {
                        Log.w(
                            "FileBrowser",
                            "Root listing failed for ${targetDir.absolutePath}: reason=${result.reason}, exitCode=${result.exitCode}, mountMaster=${RootShellWrapper.isMountMaster()}"
                        )
                        withContext(Dispatchers.Main) {
                            lastRootError = result
                            submitAdapterList {
                                fileAdapter.submitList(emptyList(), showAllAsIndexed = false, hiddenPaths = hiddenPaths, showHidden = showHidden)
                                updateEmptyState(true)
                            }
                        }
                    }
                }
            }
            return
        }

        // Cert and keyfile pickers always list directly from the filesystem so that
        // unindexed SD cards (and any other storage) are fully browseable with all
        // files visible — no hidden-file filtering or Room DB dependency.
        if (isCertPickerMode || isKeyfilePickerMode) {
            folderFlowJob = lifecycleScope.launch(Dispatchers.IO) {
                val rawFiles = directory.listFiles()?.toList() ?: emptyList()
                val sorted = rawFiles.sortedWith(
                    compareBy<File> { !it.isDirectory }
                        .thenBy(String.CASE_INSENSITIVE_ORDER) { it.name }
                )
                withContext(Dispatchers.Main) {
                    fileAdapter.submitList(sorted, showAllAsIndexed = false, hiddenPaths = emptySet(), showHidden = true)
                    updateEmptyState(sorted.isEmpty())
                }
            }
            return
        }

        val hasDeclined = UfmApplication.indexingRepository.hasUserDeclinedIndexing(storageId)
        
        if (isCategoryMode) {
            // Reset pagination state for each fresh category load (drive change, etc.)
            categoryPage = 0
            categoryAllLoaded = false
            isCategoryLoading = false

            // Remove any existing scroll listener before attaching a new one
            categoryScrollListener?.let { recyclerFiles.removeOnScrollListener(it) }
            categoryScrollListener = null

            if (storageId.isNotEmpty()) {
                // ── Indexed storage: paginated DB query ─────────────────────
                folderFlowJob = lifecycleScope.launch {
                    try {
                        loadCategoryPage(append = false)

                        // Attach scroll listener for subsequent pages
                        val listener = object : RecyclerView.OnScrollListener() {
                            override fun onScrolled(rv: RecyclerView, dx: Int, dy: Int) {
                                if (dy <= 0 || categoryAllLoaded || isCategoryLoading) return
                                val lm = rv.layoutManager as? LinearLayoutManager ?: return
                                val lastVisible = lm.findLastVisibleItemPosition()
                                val total = rv.adapter?.itemCount ?: return
                                if (total - lastVisible <= 50) {
                                    // Near bottom — fetch next page
                                    isCategoryLoading = true
                                    lifecycleScope.launch {
                                        try { loadCategoryPage(append = true) }
                                        finally { isCategoryLoading = false }
                                    }
                                }
                            }
                        }
                        categoryScrollListener = listener
                        recyclerFiles.addOnScrollListener(listener)
                    } catch (e: Exception) {
                        Log.w("FileBrowser", "Error fetching category files: ${e.message}")
                        withContext(Dispatchers.Main) {
                            fileAdapter.submitList(emptyList())
                            updateEmptyState(true)
                        }
                    }
                }
            } else {
                // ── Non-indexed storage: full filesystem walk ────────────────
                folderFlowJob = lifecycleScope.launch(Dispatchers.IO) {
                    try {
                        val showHidden = effectiveShowHidden()
                        val hiddenPaths = za.kilowatch.ultimatefilemanager.settings.HiddenFilesDatabase.getInstance(applicationContext).hiddenFileDao().getAllPaths().toSet()
                        val isSaf = currentDir is za.kilowatch.ultimatefilemanager.storage.SafFile ||
                                    za.kilowatch.ultimatefilemanager.storage.SafTreeManager.isSafPath(currentDir.absolutePath) ||
                                    za.kilowatch.ultimatefilemanager.storage.SafTreeManager.hasTreePermissionForPath(this@FileBrowserActivity, currentDir.absolutePath)
                        val trashFolder = za.kilowatch.ultimatefilemanager.recycle.RecycleBinManager.TRASH_FOLDER_NAME
                        val rawFiles = if (isSaf) {
                            za.kilowatch.ultimatefilemanager.storage.SafTreeManager.walkSafTopDown(this@FileBrowserActivity, currentDir.absolutePath)
                                .filter { coroutineContext.ensureActive(); true }
                                .filter {
                                    val p = it.absolutePath
                                    !p.contains("/$trashFolder/", ignoreCase = true) && !p.endsWith("/$trashFolder", ignoreCase = true)
                                }
                                .filter { !it.isDirectory && isFileVisible(it, showHidden, hiddenPaths) }
                                .toList()
                        } else {
                            currentDir.walkTopDown()
                                .onEnter { !it.name.equals(trashFolder, ignoreCase = true) }
                                .filter { coroutineContext.ensureActive(); true }
                                .filter { it.isFile && isFileVisible(it, showHidden, hiddenPaths) }
                                .toList()
                        }
                        val sorted = sortAndFilterFiles(rawFiles)
                        withContext(Dispatchers.Main) {
                            submitAdapterList {
                                fileAdapter.submitList(sorted, showAllAsIndexed = false, hiddenPaths = hiddenPaths, showHidden = showHidden)
                                updateEmptyState(sorted.isEmpty())
                                applyFileFocus()
                            }
                        }
                    } catch (e: Exception) {
                        Log.w("FileBrowser", "Category walk error: ${e.message}")
                        withContext(Dispatchers.Main) {
                            fileAdapter.submitList(emptyList())
                            updateEmptyState(true)
                        }
                    }
                }
            }
        } else if (hasDeclined) {
            folderFlowJob = lifecycleScope.launch(Dispatchers.IO) {
                val showHidden = effectiveShowHidden()
                val hiddenPaths = za.kilowatch.ultimatefilemanager.settings.HiddenFilesDatabase.getInstance(applicationContext).hiddenFileDao().getAllPaths().toSet()

                val db = UfmIndexingDatabase.getInstance(applicationContext)
                val dao = db.fileIndexDao()
                
                val outcome = listNonRootDirectoryFiles(targetDir)
                val rawFiles = outcome.files
                val visibleFiles = rawFiles.filter { isFileVisible(it, showHidden, hiddenPaths) }

                val indexedPaths = try { dao.getIndexedPathsInFolder(targetDir.absolutePath).toSet() } catch (e: Exception) { emptySet<String>() }
                val sorted = sortAndFilterFiles(visibleFiles)
                withContext(Dispatchers.Main) {
                    if (currentDir.absolutePath == targetDir.absolutePath) {
                        lastElevatedError = outcome.elevatedError
                    }
                    submitAdapterList {
                        fileAdapter.submitList(sorted, indexedPaths = indexedPaths, hiddenPaths = hiddenPaths, showHidden = showHidden)
                        updateEmptyState(sorted.isEmpty())
                        applyFileFocus()
                    }
                }
            }
        } else {
            folderFlowJob = lifecycleScope.launch {
                try {
                    val db = UfmIndexingDatabase.getInstance(applicationContext)
                    val dao = db.fileIndexDao()
                    dao.getFilesInFolderFlow(targetDir.absolutePath)
                        .distinctUntilChanged { old, new ->
                            if (old.size != new.size) return@distinctUntilChanged false
                            for (i in old.indices) {
                                val a = old[i]
                                val b = new[i]
                                if (a.path != b.path || a.lastModified != b.lastModified || a.size != b.size || a.isDirectory != b.isDirectory) {
                                    return@distinctUntilChanged false
                                }
                            }
                            true
                        }
                        .collectLatest { fileIndices ->
                        withContext(Dispatchers.IO) {
                            val showHidden = effectiveShowHidden()
                            val hiddenPaths = za.kilowatch.ultimatefilemanager.settings.HiddenFilesDatabase.getInstance(applicationContext).hiddenFileDao().getAllPaths().toSet()

                            if (fileIndices.isEmpty()) {
                                // Fallback to filesystem if DB has no entries yet
                                val outcome = listNonRootDirectoryFiles(targetDir)
                                val visibleFiles = outcome.files.filter { isFileVisible(it, showHidden, hiddenPaths) }
                                val sorted = sortAndFilterFiles(visibleFiles)
                                withContext(Dispatchers.Main) {
                                    if (currentDir.absolutePath == targetDir.absolutePath) {
                                        lastElevatedError = outcome.elevatedError
                                    }
                                    submitAdapterList {
                                        fileAdapter.submitList(sorted, showAllAsIndexed = false, hiddenPaths = hiddenPaths, showHidden = showHidden)
                                        updateEmptyState(sorted.isEmpty())
                                        applyFileFocus()
                                    }
                                }
                            } else {
                                val files = fileIndices.map { index ->
                                    if (za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.canUseShizukuForPath(index.path)) {
                                        za.kilowatch.ultimatefilemanager.storage.ShizukuFile(
                                            parentPath = index.folderPath,
                                            docName = index.filename,
                                            isDir = index.isDirectory,
                                            docLength = index.size,
                                            docLastModified = index.lastModified
                                        )
                                    } else if (za.kilowatch.ultimatefilemanager.storage.SafTreeManager.hasTreePermissionForPath(this@FileBrowserActivity, index.path)) {
                                        za.kilowatch.ultimatefilemanager.storage.SafFile(
                                            parentPath = index.folderPath,
                                            docName = index.filename,
                                            isDir = index.isDirectory,
                                            docLength = index.size,
                                            docLastModified = index.lastModified
                                        )
                                    } else {
                                        File(index.path)
                                    }
                                }.filter { file ->
                                    (file is za.kilowatch.ultimatefilemanager.storage.ShizukuFile || file is za.kilowatch.ultimatefilemanager.storage.SafFile || file.exists()) && isFileVisible(file, showHidden, hiddenPaths)
                                }
                                val sorted = sortAndFilterFiles(files)
                                withContext(Dispatchers.Main) {
                                    if (currentDir.absolutePath == targetDir.absolutePath) {
                                        lastElevatedError = null
                                    }
                                    val isStorageIndexed = za.kilowatch.ultimatefilemanager.UfmApplication.indexingRepository.isStorageFullyIndexed(storageId)
                                    submitAdapterList {
                                        fileAdapter.submitList(sorted, showAllAsIndexed = isStorageIndexed, hiddenPaths = hiddenPaths, showHidden = showHidden)
                                        updateEmptyState(sorted.isEmpty())
                                        applyFileFocus()
                                    }
                                }
                            }
                        }
                    }
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    Log.w("FileBrowser", "Error collecting folder index flow: ${e.message}")
                    withContext(Dispatchers.Main) {
                        fileAdapter.submitList(emptyList())
                        updateEmptyState(true)
                    }
                }
            }
        }

        // Background sync to ensure index matches filesystem
        lifecycleScope.launch(Dispatchers.IO) {
            syncFolderWithIndex(targetDir)
        }
    }

    private var protectedGuidanceDialog: androidx.appcompat.app.AlertDialog? = null
    private var lastElevatedError: za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.ElevatedListError? = null

    private data class NonRootListOutcome(
        val files: List<File>,
        val elevatedError: za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.ElevatedListError? = null
    )

    private suspend fun listNonRootDirectoryFiles(targetDir: File): NonRootListOutcome {
        return if (za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.canUseShizukuForPath(targetDir.absolutePath)) {
            kotlin.coroutines.coroutineContext.ensureActive()
            when (val res = za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.listFilesDetailed(targetDir.absolutePath)) {
                is za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.ShizukuListResult.Success -> NonRootListOutcome(res.files, null)
                is za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.ShizukuListResult.PermissionDenied -> NonRootListOutcome(emptyList(), res.error)
                is za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.ShizukuListResult.Error -> NonRootListOutcome(emptyList(), res.error)
            }
        } else if (za.kilowatch.ultimatefilemanager.storage.SafTreeManager.isSafPath(targetDir.absolutePath) ||
            za.kilowatch.ultimatefilemanager.storage.SafTreeManager.hasTreePermissionForPath(this@FileBrowserActivity, targetDir.absolutePath)
        ) {
            kotlin.coroutines.coroutineContext.ensureActive()
            NonRootListOutcome(za.kilowatch.ultimatefilemanager.storage.SafTreeManager.listFiles(this@FileBrowserActivity, targetDir.absolutePath), null)
        } else {
            kotlin.coroutines.coroutineContext.ensureActive()
            NonRootListOutcome(targetDir.listFiles()?.toList() ?: emptyList(), null)
        }
    }

    private fun showRomRestrictedProtectedDialog(path: String) {
        if (protectedGuidanceDialog?.isShowing == true) return
        protectedGuidanceDialog = za.kilowatch.ultimatefilemanager.ui.ProtectedAccessDialog.showPermissionGuidance(
            activity = this,
            path = path,
            romRestricted = true,
            onRequestSaf = { launchSafTreePicker(path) }
        )
    }

    private fun applyFileFocus() {
        val path = focusPath ?: return
        val pos = fileAdapter.findPosition(path)
        if (pos != -1) {
            fileAdapter.focusedPath = path
            recyclerFiles.scrollToPosition(pos)
            
            // Clear highlight after 3 seconds
            lifecycleScope.launch {
                delay(3000)
                if (fileAdapter.focusedPath == path) {
                    fileAdapter.focusedPath = null
                }
            }
        }
        // Only focus once per intent
        focusPath = null
    }

    /**
     * Determines whether a file should be visible in the file list.
     * When [showHidden] is false, filters out both:
     * - Files/folders whose name starts with "." (Unix dotfile convention)
     * - Files whose absolute path is in the explicit hidden-paths database
     */
    private fun isFileVisible(file: File, showHidden: Boolean, hiddenPaths: Set<String>): Boolean {
        return showHidden || (!HiddenFilesManager.isJunkOrHidden(file.name) && file.absolutePath !in hiddenPaths)
    }

    private fun onBatchRenameCompleted(renamedMap: Map<String, String> = emptyMap()) {
        fileAdapter.exitSelectionMode()
        if (isSearchActive && rawSearchResults != null) {
            if (renamedMap.isNotEmpty()) {
                rawSearchResults = rawSearchResults?.map { f ->
                    val newPath = renamedMap[f.absolutePath]
                    if (newPath != null) File(newPath) else f
                }
            }
            applySearchResultsFilterAndSort()
        } else {
            val query = edtSearch.text?.toString()?.trim().orEmpty()
            if (isSearchActive && query.isNotEmpty()) {
                performSearch(query)
            } else {
                loadDirectory(currentDir)
            }
        }
    }

    /**
     * Helper to apply current filter, picker extensions, and sorting to a list of files.
     */
    private fun sortAndFilterFiles(files: List<File>): List<File> {
        val preFiltered = if (isPickerMode && pickerExtensions.isNotEmpty()) {
            files.filter { it.isDirectory || it.extension.lowercase() in pickerExtensions }
        } else files

        val effectiveFilter = getEffectiveFilterType()
        val favPaths = if (effectiveFilter == SortFilterSheet.FilterType.FAVORITES) {
            za.kilowatch.ultimatefilemanager.settings.FavoritesManager.getFavorites(this)
                .filter { !it.isNetwork }
                .mapTo(HashSet()) { it.path }
        } else null
        val filtered = preFiltered.filter { SortFilterSheet.matchesFilter(it, effectiveFilter, currentDateFilter, currentSizeFilter, favPaths) }

        val tagFiltered = if (activeTagsFilter.isNotEmpty()) {
            filtered.filter { it.isDirectory || FileTagsManager.getTags(this, it.absolutePath).any { t -> t in activeTagsFilter } }
        } else {
            filtered
        }

        val state = SortFilterPreferenceManager.SortFilterState(
            sortMode = sortMode,
            sortOrder = sortOrder,
            filterType = effectiveFilter,
            showHidden = effectiveShowHidden(),
            groupByDate = false,
            activeTags = activeTagsFilter,
            dateFilter = currentDateFilter,
            sizeFilter = currentSizeFilter
        )
        if (state.sortMode == SortFilterSheet.SortMode.SIZE) UsageBarsHelper.primeSortSizes(this, tagFiltered)
        val fileComparator = SortFilterPreferenceManager.getFileComparator(state, this, directoriesFirst = true)
        return tagFiltered.sortedWith(fileComparator)
    }

    private fun applySearchResultsFilterAndSort() {
        val raw = rawSearchResults ?: return
        lifecycleScope.launch(Dispatchers.Default) {
            val processed = sortAndFilterFiles(raw)
            val hiddenPaths = za.kilowatch.ultimatefilemanager.settings.HiddenFilesDatabase.getInstance(applicationContext).hiddenFileDao().getAllPaths().toSet()
            withContext(Dispatchers.Main) {
                fileAdapter.submitList(
                    newFiles = processed,
                    showAllAsIndexed = isSearchIndexed,
                    hiddenPaths = hiddenPaths,
                    searchBasePath = currentDir.absolutePath,
                    showHidden = effectiveShowHidden()
                )
                updateEmptyState(processed.isEmpty())
            }
        }
    }

    private fun openFile(file: File, transitionView: android.view.View? = null) {
        lifecycleScope.launch {
            val exists = withContext(Dispatchers.IO) {
                val isSaf = file is za.kilowatch.ultimatefilemanager.storage.SafFile ||
                    za.kilowatch.ultimatefilemanager.storage.SafTreeManager.isSafPath(file.absolutePath) ||
                    za.kilowatch.ultimatefilemanager.storage.SafTreeManager.hasTreePermissionForPath(this@FileBrowserActivity, file.absolutePath)
                when {
                    file is za.kilowatch.ultimatefilemanager.storage.RootFile -> true
                    za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.canUseShizukuForPath(file.absolutePath) -> true
                    isSaf -> za.kilowatch.ultimatefilemanager.storage.SafTreeManager.exists(this@FileBrowserActivity, file.absolutePath)
                    else -> file.exists()
                }
            }
            if (isFinishing || isDestroyed) return@launch
            if (!exists) {
                showPremiumSnackbar(getString(R.string.file_not_found))
                lifecycleScope.launch(Dispatchers.IO) {
                    runCatching { za.kilowatch.ultimatefilemanager.UfmApplication.indexingRepository.notifyPathDeleted(file.absolutePath, isDirectory = false) }
                    runCatching { za.kilowatch.ultimatefilemanager.indexing.recents.RecentsRepository.getInstance(applicationContext).removePath(file.absolutePath) }
                }
                loadDirectory(currentDir)
                return@launch
            }
            openVerifiedFile(file, transitionView)
        }
    }

    private fun openVerifiedFile(file: File, transitionView: android.view.View? = null) {
        if (!file.isDirectory && za.kilowatch.ultimatefilemanager.security.UfmFileCrypto.isEncryptedFileName(file.name)) {
            za.kilowatch.ultimatefilemanager.security.InPlaceCryptoDialogs.showSingleTapDecryptDialog(
                context = this,
                scope = lifecycleScope,
                encFile = file,
                onOpenDecryptedTemp = { tempFile ->
                    za.kilowatch.ultimatefilemanager.viewer.FileViewerRouter.openFile(this, tempFile, transitionView)
                },
                onRefresh = { loadDirectory(currentDir) }
            )
            return
        }
        za.kilowatch.ultimatefilemanager.viewer.ProtectedFileOpener.openFile(
            activity = this,
            scope = lifecycleScope,
            file = file,
            transitionView = transitionView,
            onRequestSaf = { launchSafTreePicker(file.parent ?: currentDir.absolutePath) },
            onFallbackExternal = { resolvedFile ->
                val isSaf = za.kilowatch.ultimatefilemanager.storage.SafTreeManager.isSafPath(resolvedFile.absolutePath) ||
                    za.kilowatch.ultimatefilemanager.storage.SafTreeManager.hasTreePermissionForPath(this, resolvedFile.absolutePath)
                val safDocUri = if (isSaf) {
                    (resolvedFile as? za.kilowatch.ultimatefilemanager.storage.SafFile)?.documentUri
                        ?: za.kilowatch.ultimatefilemanager.storage.SafTreeManager.getDocumentUriForPath(this, resolvedFile.absolutePath)
                } else null
                try {
                    val extension = resolvedFile.extension.lowercase()
                    val mimeType = MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension) ?: "*/*"
                    val uri: Uri = safDocUri ?: FileProvider.getUriForFile(
                        this,
                        "${packageName}.fileprovider",
                        resolvedFile
                    )
                    val intent = Intent(Intent.ACTION_VIEW).apply {
                        setDataAndType(uri, mimeType)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                        za.kilowatch.ultimatefilemanager.viewer.MediaIntentHelper.attachMediaExtras(this, resolvedFile.name, resolvedFile.length(), mimeType)
                    }
                    if (intent.resolveActivity(packageManager) != null) {
                        startActivity(intent)
                    } else {
                        showPremiumSnackbar(getString(R.string.no_app_found_to_open_this_file_type))
                    }
                } catch (e: Exception) {
                    val msg = e.localizedMessage ?: e.javaClass.simpleName
                    showPremiumSnackbar(getString(R.string.unable_to_open_file_emessage, msg))
                }
            }
        )
    }

    private fun setFolderIndexingIndicator(show: Boolean) {
        try {
            val base = currentDir.absolutePath
            val subtitle = if (show) getString(R.string.base_indexing) else base
            toolbar.subtitle = subtitle
            findViewById<android.widget.TextView>(R.id.txtTvSubtitle)?.text = subtitle
        } catch (e: Exception) {
            // Ignore UI errors
        }
    }

    /**
     * Shows a modern Material Snackbar with premium styling.
     */
    fun showPremiumSnackbar(message: String) {
        val rootView = findViewById<View>(R.id.main)
        Snackbar.make(rootView, message, Snackbar.LENGTH_SHORT)
            .setBackgroundTint(getColor(R.color.ufm_surface_variant))
            .setTextColor(getColor(R.color.ufm_text_primary))
            .setActionTextColor(getColor(R.color.ufm_primary))
            .show()
    }

    /**
     * Entry point for Copy & Encrypt / Move & Encrypt.
     * - Folders: always auto-create a new vault entry (original always deleted). Show warning first.
     * - Files: existing vault picker dialog (copy keeps original, move deletes).
     */
    fun showVaultPickerForEncrypt(files: List<File>, isMove: Boolean) {
        val folders = files.filter { it.isDirectory }
        val fileItems = files.filter { it.isFile }

        if (folders.isNotEmpty()) {
            // Show premium warning dialog before encrypting folders
            showFolderEncryptWarning(folders, fileItems, isMove)
        } else {
            // Only files — use existing vault picker
            showVaultPickerForFiles(fileItems, isMove)
        }
    }

    /**
     * Premium warning dialog for folder encryption.
     * Yellow confirm button + black text to match design system.
     */
    private fun showFolderEncryptWarning(folders: List<File>, extraFiles: List<File>, isMove: Boolean) {
        val folderNames = folders.joinToString(", ") { it.name }
        val message = getString(R.string.vault_folder_encrypt_warning, folderNames)
        val isTv = DeviceUtils.isTvDevice(this)

        val layoutRes = if (isTv) R.layout.dialog_support_message_tv else R.layout.dialog_support_message
        val dialogView = layoutInflater.inflate(layoutRes, null)
        val imgIcon = dialogView.findViewById<android.widget.ImageView>(R.id.imgDialogIcon)
        val txtTitle = dialogView.findViewById<TextView>(R.id.txtDialogTitle)
        val txtMessage = dialogView.findViewById<TextView>(R.id.txtDialogMessage)
        val btnPositive = dialogView.findViewById<com.google.android.material.button.MaterialButton>(R.id.btnDialogPositive)
        val btnNegative = dialogView.findViewById<com.google.android.material.button.MaterialButton>(R.id.btnDialogNegative)

        imgIcon?.setImageResource(R.drawable.ic_lock)
        txtTitle?.setText(R.string.vault_folder_encrypt_title)
        txtMessage?.text = message
        btnPositive?.setText(R.string.vault_folder_encrypt_confirm)
        btnNegative?.visibility = View.VISIBLE
        btnNegative?.setText(android.R.string.cancel)

        val dialog = MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(dialogView)
            .create()

        btnPositive?.setOnClickListener {
            dialog.dismiss()
            folders.forEach { folder ->
                encryptFolderToNewVaultEntry(folder)
            }
            if (extraFiles.isNotEmpty()) {
                showVaultPickerForFiles(extraFiles, isMove)
            }
        }

        btnNegative?.setOnClickListener {
            dialog.dismiss()
        }

        dialog.show()
        dialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))
    }

    /**
     * Auto-creates a new vault entry for a folder (same logic as VaultActivity.encryptFolder).
     * Always deletes the original folder after encryption.
     */
    private fun encryptFolderToNewVaultEntry(root: File) {
        val isSaf = root is za.kilowatch.ultimatefilemanager.storage.SafFile ||
                    za.kilowatch.ultimatefilemanager.storage.SafTreeManager.isSafPath(root.absolutePath) ||
                    za.kilowatch.ultimatefilemanager.storage.SafTreeManager.hasTreePermissionForPath(this, root.absolutePath)
        val exists = if (isSaf) za.kilowatch.ultimatefilemanager.storage.SafTreeManager.exists(this, root.absolutePath) else (root.exists() && root.isDirectory)
        if (!exists) return

        val progressView = layoutInflater.inflate(R.layout.dialog_vault_progress, null)
        val txtProgress = progressView.findViewById<TextView>(R.id.txtVaultProgress)
        val progressBar = progressView.findViewById<android.widget.ProgressBar>(R.id.progressVault)

        val progressDialog = MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setTitle(getString(R.string.encrypt_copy_title))
            .setView(progressView)
            .setCancelable(false)
            .create()
        progressDialog.show()
        progressDialog.window?.setBackgroundDrawable(
            android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT)
        )

        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main).launch {
            val success = withContext(kotlinx.coroutines.Dispatchers.IO) {
                try {
                    val entryId = java.util.UUID.randomUUID().toString()
                    val vaultBase = File(filesDir, "vault")
                    val entryDir = File(vaultBase, entryId)
                    entryDir.mkdirs()

                    val allFiles = if (isSaf) {
                        za.kilowatch.ultimatefilemanager.storage.SafTreeManager.walkSafTopDown(this@FileBrowserActivity, root.absolutePath)
                            .filter { !it.isDirectory }
                            .filter { !isSystemFile(it) }
                    } else {
                        root.walkTopDown()
                            .filter { it.isFile }
                            .filter { !isSystemFile(it) }
                            .toList()
                    }

                    val total = allFiles.size.coerceAtLeast(1)
                    val relativeList = mutableListOf<String>()

                    allFiles.forEachIndexed { index, file ->
                        val relative = if (isSaf) {
                            val normRoot = za.kilowatch.ultimatefilemanager.storage.SafTreeManager.normalizePath(root.absolutePath)
                            val normFile = za.kilowatch.ultimatefilemanager.storage.SafTreeManager.normalizePath(file.absolutePath)
                            normFile.removePrefix(normRoot).removePrefix("/")
                        } else {
                            file.relativeTo(root).path
                        }
                        val encryptedFile = File(entryDir, "$relative.enc")
                        encryptedFile.parentFile?.mkdirs()
                        try {
                            VaultCrypto.encryptFile(this@FileBrowserActivity, file, encryptedFile)
                            relativeList.add(relative)
                            if (isSaf) {
                                za.kilowatch.ultimatefilemanager.storage.SafTreeManager.delete(this@FileBrowserActivity, file.absolutePath)
                            } else if (za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.canUseShizukuForPath(file.absolutePath)) {
                                za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.delete(file.absolutePath)
                            } else {
                                file.delete()
                            }
                        } catch (e: Exception) {
                            za.kilowatch.ultimatefilemanager.util.LocalFileErrorClassifier.rethrowIfCancellation(e)
                            if (za.kilowatch.ultimatefilemanager.util.LocalFileErrorClassifier.isMissingFileError(e)) {
                                za.kilowatch.ultimatefilemanager.util.GoRoLog.w("FileBrowser", "Skipping vanished file during vault encrypt: ${file.name}")
                            } else {
                                throw e
                            }
                        }

                        val percent = (((index + 1).toFloat() / total.toFloat()) * 100).toInt()
                        runOnUiThread {
                            txtProgress.text = getString(R.string.encrypt_progress, index + 1, total)
                            progressBar.progress = percent
                        }
                    }

                    if (relativeList.isEmpty() && allFiles.isNotEmpty()) {
                        entryDir.deleteRecursively()
                        return@withContext false
                    }

                    // Clean empty directories
                    if (isSaf) {
                        za.kilowatch.ultimatefilemanager.storage.SafTreeManager.deleteRecursively(this@FileBrowserActivity, root.absolutePath)
                    } else {
                        root.walkBottomUp().forEach { dir ->
                            if (dir.isDirectory) {
                                val isEmpty = if (za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.canUseShizukuForPath(dir.absolutePath)) {
                                    za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.listFiles(dir.absolutePath).isEmpty()
                                } else {
                                    dir.listFiles()?.isEmpty() == true
                                }
                                if (isEmpty) {
                                    if (za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.canUseShizukuForPath(dir.absolutePath)) {
                                        za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.delete(dir.absolutePath)
                                    } else {
                                        dir.delete()
                                    }
                                }
                            }
                        }
                    }

                    val sortedRelatives = relativeList.toList()
                    val metadata = org.json.JSONObject().apply {
                        put("id", entryId)
                        put("displayName", "enc:" + VaultCrypto.encryptString(root.name))
                        put("originalRoot", "enc:" + VaultCrypto.encryptString(root.absolutePath))
                        put("filesPayload", VaultCrypto.encryptStrings(sortedRelatives))
                        put("files", org.json.JSONArray(sortedRelatives.map { "enc:" + VaultCrypto.encryptString(it) }))
                    }
                    val tempMeta = File(entryDir, "metadata.json.tmp")
                    tempMeta.writeText(metadata.toString())
                    val finalMeta = File(entryDir, "metadata.json")
                    finalMeta.delete()
                    tempMeta.renameTo(finalMeta)
                    true
                } catch (_: Exception) { false }
            }

            progressDialog.dismiss()
            fileAdapter.exitSelectionMode()
            loadDirectory(currentDir)

            if (success) {
                showPremiumSnackbar(getString(R.string.encrypt_success, 1))
            } else {
                showPremiumSnackbar(getString(R.string.encrypt_error))
            }
        }
    }

    private fun performExtractHere(files: List<File>) {
        showExtractOptions(files)
    }

    private fun showExtractOptions(files: List<File>) {
        val archives = files.filter { ArchiveManager.isSupportedArchive(it) }
        if (archives.isEmpty()) return

        val dialog = za.kilowatch.ultimatefilemanager.archive.ExtractOptionsDialog.newInstance(archives.map { it.name })
        dialog.setOnExtractHere {
            performExtract(archives, isSelectFolderMode = false)
        }
        dialog.setOnExtractToNewFolder {
            promptExtractToNewFolder(archives)
        }
        dialog.setOnExtractAndSelectFolder {
            performExtract(archives, isSelectFolderMode = true)
        }
        dialog.show(supportFragmentManager, za.kilowatch.ultimatefilemanager.archive.ExtractOptionsDialog.TAG)
    }

    private fun promptExtractToNewFolder(archives: List<File>) {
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
            val isCurrentSaf = currentDir is za.kilowatch.ultimatefilemanager.storage.SafFile ||
                              za.kilowatch.ultimatefilemanager.storage.SafTreeManager.isSafPath(currentDir.absolutePath) ||
                              za.kilowatch.ultimatefilemanager.storage.SafTreeManager.hasTreePermissionForPath(this, currentDir.absolutePath)
            val newDir = if (isCurrentSaf) {
                za.kilowatch.ultimatefilemanager.storage.SafTreeManager.mkdir(this, currentDir.absolutePath, name)
                za.kilowatch.ultimatefilemanager.storage.SafFile(za.kilowatch.ultimatefilemanager.storage.SafTreeManager.getSafChildPath(currentDir.absolutePath, name), isDir = true)
            } else if (za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.canUseShizukuForPath(currentDir.absolutePath)) {
                za.kilowatch.ultimatefilemanager.storage.ShizukuFile(currentDir.absolutePath, name, true).apply { if (!exists()) mkdirs() }
            } else {
                File(currentDir, name).apply { if (!exists()) mkdirs() }
            }
            performExtract(archives, customDestFolder = newDir, isSelectFolderMode = false)
        }

        dialog.show()
        dialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))
        DialogInputHelper.setupDialogInput(dialog, edtFolderName) {
            btnCreate?.performClick()
        }
    }

    private fun performExtract(archives: List<File>, customDestFolder: File? = null, isSelectFolderMode: Boolean) {
        if (archives.isEmpty()) return

        fileAdapter.exitSelectionMode()

        val progressDialog = ArchiveProgressDialog(this@FileBrowserActivity)
        var extractJob: kotlinx.coroutines.Job? = null
        progressDialog.setOnCancelListener {
            extractJob?.cancel()
        }
        progressDialog.show(
            operation = ArchiveOperationType.EXTRACT,
            archiveName = archives.first().name,
            totalFiles = archives.size
        )

        extractJob = lifecycleScope.launch(Dispatchers.Main) {
            var extractedCount = 0
            var lastError: Exception? = null
            var wasCancelled = false
            val tempExtractDir = if (isSelectFolderMode) {
                File(cacheDir, "extract_temp_${System.currentTimeMillis()}").apply { mkdirs() }
            } else null

            try {
                withContext(Dispatchers.IO) {
                    for (archive in archives) {
                        ensureActive()
                        var password: String? = null
                        var success = false
                        var attempts = 0

                        val targetDest = if (isSelectFolderMode && tempExtractDir != null) {
                            if (archives.size > 1) {
                                File(tempExtractDir, za.kilowatch.ultimatefilemanager.archive.ArchiveManager.getArchiveBaseName(archive.name)).apply { mkdirs() }
                            } else {
                                tempExtractDir
                            }
                        } else if (customDestFolder != null) {
                            val isCustomSaf = customDestFolder is za.kilowatch.ultimatefilemanager.storage.SafFile ||
                                             za.kilowatch.ultimatefilemanager.storage.SafTreeManager.isSafPath(customDestFolder.absolutePath) ||
                                             za.kilowatch.ultimatefilemanager.storage.SafTreeManager.hasTreePermissionForPath(this@FileBrowserActivity, customDestFolder.absolutePath)
                            if (archives.size > 1) {
                                val subName = za.kilowatch.ultimatefilemanager.archive.ArchiveManager.getArchiveBaseName(archive.name)
                                if (isCustomSaf) {
                                    za.kilowatch.ultimatefilemanager.storage.SafTreeManager.mkdir(this@FileBrowserActivity, customDestFolder.absolutePath, subName)
                                    za.kilowatch.ultimatefilemanager.storage.SafFile(za.kilowatch.ultimatefilemanager.storage.SafTreeManager.getSafChildPath(customDestFolder.absolutePath, subName), isDir = true)
                                } else if (za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.canUseShizukuForPath(customDestFolder.absolutePath)) {
                                    za.kilowatch.ultimatefilemanager.storage.ShizukuFile(customDestFolder.absolutePath, subName, true).apply { if (!exists()) mkdirs() }
                                } else {
                                    File(customDestFolder, subName).apply { if (!exists()) mkdirs() }
                                }
                            } else {
                                customDestFolder
                            }
                        } else {
                            val baseParent = archive.parentFile ?: currentDir
                            val isParentSaf = baseParent is za.kilowatch.ultimatefilemanager.storage.SafFile ||
                                             za.kilowatch.ultimatefilemanager.storage.SafTreeManager.isSafPath(baseParent.absolutePath) ||
                                             za.kilowatch.ultimatefilemanager.storage.SafTreeManager.hasTreePermissionForPath(this@FileBrowserActivity, baseParent.absolutePath)
                            if (archives.size > 1) {
                                val subName = za.kilowatch.ultimatefilemanager.archive.ArchiveManager.getArchiveBaseName(archive.name)
                                if (isParentSaf) {
                                    za.kilowatch.ultimatefilemanager.storage.SafTreeManager.mkdir(this@FileBrowserActivity, baseParent.absolutePath, subName)
                                    za.kilowatch.ultimatefilemanager.storage.SafFile(za.kilowatch.ultimatefilemanager.storage.SafTreeManager.getSafChildPath(baseParent.absolutePath, subName), isDir = true)
                                } else if (za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.canUseShizukuForPath(baseParent.absolutePath)) {
                                    za.kilowatch.ultimatefilemanager.storage.ShizukuFile(baseParent.absolutePath, subName, true).apply { if (!exists()) mkdirs() }
                                } else {
                                    File(baseParent, subName).apply { if (!exists()) mkdirs() }
                                }
                            } else {
                                baseParent
                            }
                        }

                        while (!success && attempts < 4) {
                            ensureActive()
                            val result = ArchiveManager.extract(
                                context = this@FileBrowserActivity,
                                archiveFile = archive,
                                destDir = targetDest,
                                password = password,
                                onArchiveProgress = { progress ->
                                    runOnUiThread { progressDialog.update(progress) }
                                },
                                onProgress = {},
                                onConflict = { file, isFolder, destSizeBytes, applyToAllRef ->
                                    za.kilowatch.ultimatefilemanager.util.TransferConflictHelper.showConflictDialog(
                                        this@FileBrowserActivity,
                                        file.name,
                                        isFolder,
                                        destSizeBytes,
                                        applyToAllRef
                                    )
                                }
                            )

                            if (result.isSuccess) {
                                success = true
                                extractedCount++
                            } else {
                                val ex = result.exceptionOrNull()
                                if (ex is kotlinx.coroutines.CancellationException) {
                                    throw ex
                                }
                                lastError = if (ex is za.kilowatch.ultimatefilemanager.archive.RarArchiveEngine.RarException) {
                                    Exception(za.kilowatch.ultimatefilemanager.archive.RarArchiveEngine.formatUserError(this@FileBrowserActivity, ex), ex)
                                } else {
                                    ex as? Exception ?: Exception(ex?.message)
                                }
                                val msg = ex?.message?.lowercase(java.util.Locale.ROOT) ?: ""
                                val isEncryptedErr = za.kilowatch.ultimatefilemanager.archive.RarArchiveEngine.isPasswordRelatedError(ex) ||
                                        msg.contains("password") || msg.contains("encrypt") || msg.contains("decrypt") ||
                                        (ex is net.lingala.zip4j.exception.ZipException && ex.type == net.lingala.zip4j.exception.ZipException.Type.WRONG_PASSWORD)

                                if (isEncryptedErr && attempts < 3) {
                                    if (password != null) {
                                        withContext(Dispatchers.Main) {
                                            android.widget.Toast.makeText(this@FileBrowserActivity, R.string.invalid_password, android.widget.Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                    val pwd = withContext(Dispatchers.Main) {
                                        suspendCancellableCoroutine<String?> { cont ->
                                            val dialog = za.kilowatch.ultimatefilemanager.archive.PasswordPromptDialog()
                                            dialog.setOnConfirm { pw ->
                                                if (cont.isActive) cont.resume(pw)
                                            }
                                            dialog.setOnCancel {
                                                if (cont.isActive) cont.resume(null)
                                            }
                                            dialog.show(supportFragmentManager, za.kilowatch.ultimatefilemanager.archive.PasswordPromptDialog.TAG)
                                        }
                                    }
                                    if (pwd == null) {
                                        lastError = null
                                        wasCancelled = true
                                        break
                                    }
                                    password = pwd
                                    attempts++
                                } else {
                                    break
                                }
                            }
                        }
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                wasCancelled = true
            } finally {
                progressDialog.dismiss()
            }

            if (wasCancelled) {
                tempExtractDir?.deleteRecursively()
                showPremiumSnackbar(getString(R.string.archive_cancelled))
                return@launch
            }

            if (isSelectFolderMode && tempExtractDir != null) {
                if (extractedCount > 0) {
                    val extractedFiles = tempExtractDir.listFiles()?.toList() ?: emptyList()
                    if (extractedFiles.isNotEmpty()) {
                        FileClipboard.setExtract(extractedFiles, tempExtractDir)
                        updatePasteFab()
                        showPremiumSnackbar(getString(R.string.extract_staged_snackbar))
                    } else {
                        tempExtractDir.deleteRecursively()
                        showPremiumSnackbar(getString(R.string.extract_error, "No files extracted"))
                    }
                } else {
                    tempExtractDir.deleteRecursively()
                    if (lastError != null) {
                        showPremiumSnackbar(getString(R.string.extract_error, lastError?.message ?: "Extraction failed"))
                    }
                }
            } else {
                loadDirectory(currentDir)
                if (extractedCount > 0) {
                    showPremiumSnackbar(getString(R.string.extract_success, extractedCount))
                } else if (lastError != null) {
                    showPremiumSnackbar(getString(R.string.extract_error, lastError?.message ?: "Extraction failed"))
                }
            }
        }
    }

    /**
     * Shows vault picker dialog for encrypting files (files only, not folders).
     * If no vaults exist, prompts user to create one first.
     */
    fun showArchiveOptions(files: List<File>) {
        val dialog = ArchiveOptionsDialog()
        dialog.setOnConfirm { filename, format, password, useCurrentFolder ->
            if (useCurrentFolder) {
                performCompression(files, currentDir, filename, format, password)
            } else {
                // Stash so folderPickerLauncher can reach them for network destinations
                pendingCompressSourceFiles = files
                pendingCompressFileName    = filename
                pendingCompressFormat      = format
                pendingCompressPassword    = password
                pickDestinationFolder { destDir ->
                    performCompression(files, destDir, filename, format, password)
                }
            }
        }
        dialog.show(supportFragmentManager, "ArchiveOptions")
    }

    private fun pickDestinationFolder(callback: (File) -> Unit) {
        onFolderPicked = callback
        val intent = Intent(this, StorageBrowserActivity::class.java).apply {
            putExtra(StorageBrowserActivity.EXTRA_COMPRESS_DEST_PICKER, true)
        }
        folderPickerLauncher.launch(intent)
    }

    fun showAddToExistingArchive(files: List<File>) {
        if (files.isEmpty()) return
        val currentArchives = currentDir.listFiles()?.filter { it.isFile && ArchiveManager.isWritableArchive(it) } ?: emptyList()
        if (currentArchives.isEmpty()) {
            launchArchivePicker(files)
        } else {
            val items = currentArchives.map { it.name }.toMutableList()
            items.add(getString(R.string.browse_other_archive))

            MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
                .setTitle(R.string.select_target_archive)
                .setItems(items.toTypedArray()) { _, which ->
                    if (which < currentArchives.size) {
                        confirmAddFilesToArchive(currentArchives[which], files)
                    } else {
                        launchArchivePicker(files)
                    }
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }
    }

    fun launchArchivePicker(files: List<File>) {
        pendingAddToArchiveSources = files
        val intent = Intent(this, StorageBrowserActivity::class.java).apply {
            putExtra(EXTRA_PICKER_MODE, true)
            putExtra(EXTRA_PICKER_EXTENSIONS, "zip,7z,tar,gz,tgz,bz2,tbz2,tbz,xz,txz,zst,tzst")
        }
        archivePickerLauncher.launch(intent)
    }

    fun confirmAddFilesToArchive(archiveFile: File, sources: List<File>) {
        val count = sources.size
        MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setTitle(R.string.confirm_add_to_archive_title)
            .setMessage(getString(R.string.confirm_add_to_archive_msg, count, archiveFile.name))
            .setPositiveButton(R.string.copy_to_archive) { _, _ ->
                executeAddFilesToArchive(archiveFile, sources, isMove = false)
            }
            .setNeutralButton(R.string.move_to_archive) { _, _ ->
                executeAddFilesToArchive(archiveFile, sources, isMove = true)
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    fun confirmPasteIntoArchiveFromBrowser(archiveFile: File) {
        val sources = FileClipboard.files
        if (sources.isEmpty()) return
        val isMove = FileClipboard.slots.any { slot ->
            slot.items.any { it.operation == FileClipboard.Operation.MOVE }
        }
        val count = sources.size
        za.kilowatch.ultimatefilemanager.ui.UfmDialogHelper.showConfirmation(
            context = this,
            title = getString(R.string.confirm_add_to_archive_title),
            message = getString(R.string.confirm_add_to_archive_msg, count, archiveFile.name),
            iconRes = R.drawable.ic_file_archive,
            positiveText = getString(if (isMove) R.string.move_to_archive else R.string.copy_to_archive),
            negativeText = getString(android.R.string.cancel),
            onPositive = {
                executeAddFilesToArchive(archiveFile, sources, isMove) {
                    FileClipboard.clear()
                    updatePasteFab()
                }
            }
        )
    }

    private fun executeAddFilesToArchive(
        archiveFile: File,
        sources: List<File>,
        isMove: Boolean,
        onSuccess: (() -> Unit)? = null
    ) {
        fileAdapter.exitSelectionMode()

        val progressDialog = ArchiveProgressDialog(this@FileBrowserActivity)
        var addJob: kotlinx.coroutines.Job? = null
        progressDialog.setOnCancelListener {
            addJob?.cancel()
        }
        progressDialog.show(
            operation = if (isMove) ArchiveOperationType.MOVE else ArchiveOperationType.ADD,
            archiveName = archiveFile.name,
            totalFiles = sources.size
        )

        addJob = lifecycleScope.launch(Dispatchers.Main) {
            var password: String? = null
            if (archiveFile.name.lowercase().endsWith(".zip")) {
                try {
                    val zf = net.lingala.zip4j.ZipFile(archiveFile)
                    if (zf.isEncrypted) {
                        val pwd = kotlinx.coroutines.suspendCancellableCoroutine<String?> { cont ->
                            val dialog = za.kilowatch.ultimatefilemanager.archive.PasswordPromptDialog()
                            dialog.setOnConfirm { pw -> if (cont.isActive) cont.resume(pw) }
                            dialog.setOnCancel { if (cont.isActive) cont.resume(null) }
                            dialog.show(supportFragmentManager, za.kilowatch.ultimatefilemanager.archive.PasswordPromptDialog.TAG)
                        }
                        if (pwd == null) {
                            progressDialog.dismiss()
                            return@launch
                        }
                        password = pwd
                    }
                } catch (_: Exception) {}
            }

            var wasCancelled = false
            val res = try {
                withContext(Dispatchers.IO) {
                    ArchiveManager.addFilesToArchive(
                        context = this@FileBrowserActivity,
                        archiveFile = archiveFile,
                        sourceFiles = sources,
                        targetDirInArchive = "",
                        isMove = isMove,
                        password = password,
                        onArchiveProgress = { progress ->
                            runOnUiThread { progressDialog.update(progress) }
                        },
                        onProgress = { _, _, _ -> }
                    )
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                wasCancelled = true
                Result.failure(e)
            } finally {
                progressDialog.dismiss()
            }

            if (wasCancelled) {
                showPremiumSnackbar(getString(R.string.archive_cancelled))
                return@launch
            }

            if (res.isSuccess) {
                val count = res.getOrDefault(sources.size)
                showPremiumSnackbar(getString(R.string.add_to_archive_success, count, archiveFile.name))
                onSuccess?.invoke()
                loadDirectory(currentDir)
            } else {
                showPremiumSnackbar(getString(R.string.archive_operation_failed, res.exceptionOrNull()?.message ?: "Unknown error"))
            }
        }
    }

    /** Resolves a share ID to a NetworkShare — checks SMB/FTP repo first, then paired TV/Phone devices. */
    private fun resolveShareById(id: String): za.kilowatch.ultimatefilemanager.network.NetworkShare? {
        val fromRepo = za.kilowatch.ultimatefilemanager.network.NetworkShareRepository.getInstance(this).getById(id)
        if (fromRepo != null) return fromRepo
        val dev = za.kilowatch.ultimatefilemanager.network.PairingManager.getInstance(this).getPairedDevice(id)
        if (dev != null) return za.kilowatch.ultimatefilemanager.network.NetworkShare(
            id = dev.deviceId, name = dev.name,
            type = za.kilowatch.ultimatefilemanager.network.ShareType.TV,
            host = dev.lastIp, port = dev.lastPort, readOnly = false
        )
        return null
    }

    /**
     * Compresses [sourceFiles] locally to a temp archive, then uploads the archive to
     * the given network [share] at [remotePath] via TvShareClient / SmbShareClient / FtpShareClient.
     * Called when the user picks a Phone / SMB / FTP / TV destination for a local compress.
     */
    private fun performNetworkUploadCompress(
        sourceFiles: List<File>,
        share: za.kilowatch.ultimatefilemanager.network.NetworkShare,
        remotePath: String,
        customFileName: String,
        format: ArchiveManager.Format,
        password: String?
    ) {
        val dialogView = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(48, 32, 48, 8)
        }
        val statusText = android.widget.TextView(this).apply {
            text = getString(R.string.compressing_2)
            textSize = 14f
        }
        val dialogProgress = android.widget.ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = false; max = 100; progress = 0
            layoutParams = android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                android.widget.LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = 16; bottomMargin = 8 }
        }
        dialogView.addView(statusText)
        dialogView.addView(dialogProgress)

        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.compressing_uploading)
            .setView(dialogView)
            .setCancelable(false)
            .setNegativeButton(R.string.cancel, null)
            .create()
        dialog.show()

        val extension = format.displayName
        val archiveName = "$customFileName$extension"

        val job = lifecycleScope.launch(Dispatchers.IO) {
            val tempArchive = File(cacheDir, "local_comp_${System.currentTimeMillis()}$extension")
            try {
                // 1. Compress locally
                ArchiveManager.compress(
                    sourceFiles = sourceFiles,
                    destFile = tempArchive,
                    password = password,
                    format = format,
                    onProgress = { progress ->
                        runOnUiThread { dialogProgress.progress = (progress * 0.7f).toInt() }
                    }
                )

                // 2. Upload to network destination
                withContext(Dispatchers.Main) { statusText.text = getString(R.string.uploading_to_sharename) }
                val destPath = if (remotePath.isEmpty()) archiveName else "$remotePath/$archiveName"
                val inStream = tempArchive.inputStream()
                try {
                    when (share.type) {
                        za.kilowatch.ultimatefilemanager.network.ShareType.TV  ->
                            za.kilowatch.ultimatefilemanager.network.TvShareClient.uploadStream(share, destPath, inStream, tempArchive.length())
                        za.kilowatch.ultimatefilemanager.network.ShareType.SMB ->
                            za.kilowatch.ultimatefilemanager.network.SmbShareClient.openOutputStream(share, destPath)
                                .use { out -> inStream.copyTo(out) }
                        za.kilowatch.ultimatefilemanager.network.ShareType.FTP ->
                            za.kilowatch.ultimatefilemanager.network.FtpShareClient.openOutputStream(share, destPath)
                                .use { out -> inStream.copyTo(out) }
                        za.kilowatch.ultimatefilemanager.network.ShareType.SFTP, za.kilowatch.ultimatefilemanager.network.ShareType.SCP ->
                            za.kilowatch.ultimatefilemanager.network.SshShareClient.openOutputStream(share, destPath)
                                .use { out -> inStream.copyTo(out) }
                        za.kilowatch.ultimatefilemanager.network.ShareType.ONEDRIVE ->
                            za.kilowatch.ultimatefilemanager.network.OnedriveShareClient.openOutputStream(share, destPath)
                                .use { out -> inStream.copyTo(out) }
                        za.kilowatch.ultimatefilemanager.network.ShareType.GOOGLE_DRIVE ->
                            za.kilowatch.ultimatefilemanager.network.GoogleDriveShareClient.openOutputStream(share, destPath)
                                .use { out -> inStream.copyTo(out) }
                        za.kilowatch.ultimatefilemanager.network.ShareType.DROPBOX ->
                            za.kilowatch.ultimatefilemanager.network.DropboxShareClient.openOutputStream(share, destPath)
                                .use { out -> inStream.copyTo(out) }
                        za.kilowatch.ultimatefilemanager.network.ShareType.AWS_S3, za.kilowatch.ultimatefilemanager.network.ShareType.IDRIVE_E2 ->
                            za.kilowatch.ultimatefilemanager.network.S3ShareClient.openOutputStream(share, destPath)
                                .use { out -> inStream.copyTo(out) }
                        za.kilowatch.ultimatefilemanager.network.ShareType.WEBDAV ->
                            za.kilowatch.ultimatefilemanager.network.WebDavShareClient.openOutputStream(share, destPath)
                                .use { out -> inStream.copyTo(out) }
                        za.kilowatch.ultimatefilemanager.network.ShareType.NFS ->
                            za.kilowatch.ultimatefilemanager.network.NfsShareClient.openOutputStream(share, destPath)
                                .use { out -> inStream.copyTo(out) }
                        za.kilowatch.ultimatefilemanager.network.ShareType.DLNA -> throw UnsupportedOperationException("DLNA is read-only")
                    }
                } finally {
                    inStream.close()
                }

                withContext(Dispatchers.Main) {
                    dialog.dismiss()
                    fileAdapter.exitSelectionMode()
                    showPremiumSnackbar(getString(R.string.compression_complete_archivename_sharename))
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    dialog.dismiss()
                    showPremiumSnackbar(getString(R.string.compression_failed_emessage))
                }
            } finally {
                tempArchive.delete()
            }
        }

        dialog.getButton(android.app.AlertDialog.BUTTON_NEGATIVE)?.setOnClickListener {
            job.cancel()
            dialog.dismiss()
            showPremiumSnackbar(getString(R.string.compression_cancelled))
        }
    }

    private fun performCompression(sourceFiles: List<File>, destDir: File, customFileName: String, format: ArchiveManager.Format, password: String?) {
        val fileName = customFileName
        val extension = format.displayName
        val isDestSaf = destDir is za.kilowatch.ultimatefilemanager.storage.SafFile ||
                        za.kilowatch.ultimatefilemanager.storage.SafTreeManager.isSafPath(destDir.absolutePath) ||
                        za.kilowatch.ultimatefilemanager.storage.SafTreeManager.hasTreePermissionForPath(this, destDir.absolutePath)

        var destFile = if (isDestSaf) {
            za.kilowatch.ultimatefilemanager.storage.SafFile(za.kilowatch.ultimatefilemanager.storage.SafTreeManager.getSafChildPath(destDir.absolutePath, "$fileName$extension"))
        } else {
            File(destDir, "$fileName$extension")
        }
        var counter = 1
        if (isDestSaf) {
            while (za.kilowatch.ultimatefilemanager.storage.SafTreeManager.exists(this, destFile.absolutePath)) {
                destFile = za.kilowatch.ultimatefilemanager.storage.SafFile(za.kilowatch.ultimatefilemanager.storage.SafTreeManager.getSafChildPath(destDir.absolutePath, "$fileName ($counter)$extension"))
                counter++
            }
        } else {
            while (destFile.exists()) {
                destFile = File(destDir, "$fileName ($counter)$extension")
                counter++
            }
        }

        val progressDialog = ArchiveProgressDialog(this).apply {
            show(
                operation = ArchiveOperationType.COMPRESS,
                archiveName = destFile.name,
                totalFiles = sourceFiles.size
            )
        }

        var compressJob: kotlinx.coroutines.Job? = null
        progressDialog.setOnCancelListener {
            compressJob?.cancel()
        }

        compressJob = lifecycleScope.launch(Dispatchers.IO) {
            try {
                ArchiveManager.compress(
                    context = this@FileBrowserActivity,
                    sourceFiles = sourceFiles,
                    destFile = destFile,
                    password = password,
                    format = format,
                    onArchiveProgress = { progress ->
                        runOnUiThread { progressDialog.update(progress) }
                    },
                    onProgress = {}
                )
                withContext(Dispatchers.Main) {
                    progressDialog.dismiss()
                    fileAdapter.exitSelectionMode()
                    loadDirectory(currentDir)
                    showPremiumSnackbar(getString(R.string.compression_completed_destfilename, destFile.name))
                    syncFolderWithIndex(destDir)
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                withContext(Dispatchers.Main) {
                    progressDialog.dismiss()
                    destFile.delete()
                    showPremiumSnackbar(getString(R.string.archive_cancelled))
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    progressDialog.dismiss()
                    destFile.delete()
                    showPremiumSnackbar(getString(R.string.compression_failed_emessage))
                }
            }
        }
    }

    private fun showVaultPickerForFiles(files: List<File>, isMove: Boolean) {
        val vaultDir = File(filesDir, "vault")
        val entries = mutableListOf<VaultEntry>()
        
        // Read existing vault entries
        if (vaultDir.exists() && vaultDir.isDirectory) {
            vaultDir.listFiles()?.forEach { entryDir ->
                if (entryDir.isDirectory) {
                    readVaultEntry(entryDir)?.let { entries.add(it) }
                }
            }
        }
        
        if (entries.isEmpty()) {
            // No vaults exist - prompt to create one
            val isTv = DeviceUtils.isTvDevice(this)
            val layoutRes = if (isTv) R.layout.dialog_support_message_tv else R.layout.dialog_support_message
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
                val intent = Intent(this, VaultActivity::class.java)
                startActivity(intent)
            }

            btnNegative?.setOnClickListener {
                noVaultDialog.dismiss()
            }

            noVaultDialog.show()
            noVaultDialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))
            return
        }
        
        // Build a premium dark-styled vault picker
        val vaultNames = entries.map { it.displayName }.toTypedArray()
        val title = if (isMove) getString(R.string.encrypt_move_title)
                    else getString(R.string.encrypt_copy_title)

        val bgColor   = getColor(R.color.tv_bg_gradient_end)
        val white     = getColor(R.color.tv_text_primary)
        val black     = ColorblindPalette.focusFillText(this)
        val yellow    = ColorblindPalette.focusFill(this)
        val yellowCsl = android.content.res.ColorStateList.valueOf(yellow)
        val glassCsl  = android.content.res.ColorStateList.valueOf(getColor(if (isTv) R.color.tv_glass_white_20 else R.color.mobile_glass_white_20))

        // Yellow selector for ListView rows (handles D-pad focus state)
        val focusedDrawable = android.graphics.drawable.ColorDrawable(yellow)
        val normalDrawable  = android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT)
        val rowSelector = android.graphics.drawable.StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), focusedDrawable)
            addState(intArrayOf(android.R.attr.state_pressed), focusedDrawable)
            addState(intArrayOf(), normalDrawable)
        }

        // Custom adapter: white text, turns black when row is focused/selected
        val adapter = object : android.widget.ArrayAdapter<String>(
            this, android.R.layout.simple_list_item_1, vaultNames.toList()
        ) {
            override fun getView(position: Int, convertView: android.view.View?, parent: android.view.ViewGroup): android.view.View {
                val view = super.getView(position, convertView, parent)
                val tv = view.findViewById<android.widget.TextView>(android.R.id.text1)
                tv.textSize = 17f
                tv.setPadding(48, 36, 48, 36)
                tv.isFocusable = false  // let the ListView row handle focus
                // Use a text color state list so text turns black when row is focused
                val textCsl = android.content.res.ColorStateList(
                    arrayOf(
                        intArrayOf(android.R.attr.state_focused),
                        intArrayOf(android.R.attr.state_pressed),
                        intArrayOf()
                    ),
                    intArrayOf(black, black, white)
                )
                tv.setTextColor(textCsl)
                view.setBackgroundColor(android.graphics.Color.TRANSPARENT)
                return view
            }
        }

        // Container: subtitle label + list
        val container = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setBackgroundColor(android.graphics.Color.TRANSPARENT)
        }

        // Subtitle label
        val subtitle = android.widget.TextView(this).apply {
            text = getString(R.string.encrypt_select_vault)
            setTextColor(getColor(if (isTv) R.color.tv_text_secondary else R.color.mobile_text_secondary))
            textSize = 13f
            setPadding(48, 16, 48, 8)
        }
        container.addView(subtitle)

        // Divider above list
        val topDivider = android.view.View(this).apply {
            setBackgroundColor(getColor(if (isTv) R.color.tv_glass_border else R.color.mobile_glass_stroke))
            layoutParams = android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.MATCH_PARENT, 1
            )
        }
        container.addView(topDivider)

        val listView = android.widget.ListView(this).apply {
            this.adapter = adapter
            divider = android.graphics.drawable.ColorDrawable(getColor(if (isTv) R.color.tv_glass_border else R.color.mobile_glass_stroke))
            dividerHeight = 1
            setSelector(rowSelector)
            isFocusable = true
            isFocusableInTouchMode = false
            setBackgroundColor(android.graphics.Color.TRANSPARENT)
            // Constrain height so dialog doesn't overflow screen
            layoutParams = android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                android.widget.LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        container.addView(listView)

        // Auto-select if only one vault exists
        var selectedIndex = if (entries.size == 1) 0 else -1

        val dialog = MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setTitle(title)
            .setView(container)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                if (selectedIndex >= 0) {
                    encryptFilesToVault(files, entries[selectedIndex], isMove)
                }
            }
            .create()

        // Row click: highlight selection and track index
        listView.setOnItemClickListener { _, view, which, _ ->
            // Reset previously selected row tint
            for (i in 0 until listView.childCount) {
                listView.getChildAt(i)?.setBackgroundColor(android.graphics.Color.TRANSPARENT)
            }
            // Highlight selected row with a persistent 20% yellow tint
            view.setBackgroundColor(0x33FBBF24.toInt())
            selectedIndex = which
            // Enable OK button and immediately brighten it to full yellow
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE)?.apply {
                isEnabled = true
                backgroundTintList = yellowCsl
            }
        }

        dialog.show()

        // Apply dark theme styling after show()
        dialog.window?.setBackgroundDrawable(
            android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT)
        )
        val titleView = dialog.findViewById<android.widget.TextView>(
            com.google.android.material.R.id.alertTitle
        ) ?: dialog.findViewById(resources.getIdentifier("alertTitle", "id", "android"))
        titleView?.setTextColor(white)

        // OK button: bright yellow if auto-selected (single vault), dim if waiting for selection
        val okEnabled = selectedIndex >= 0
        dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE)?.apply {
            isEnabled = okEnabled
            backgroundTintList = android.content.res.ColorStateList.valueOf(
                if (okEnabled) yellow else 0x66FBBF24.toInt()
            )
            setTextColor(black)
            if (DeviceUtils.isTvDevice(this@FileBrowserActivity)) {
                setOnFocusChangeListener { _, hasFocus ->
                    backgroundTintList = if (hasFocus) yellowCsl
                        else android.content.res.ColorStateList.valueOf(if (isEnabled) yellow else 0x66FBBF24.toInt())
                    setTextColor(if (hasFocus) black else black)
                }
            }
        }

        // Cancel button: glass-white default, yellow on TV focus
        dialog.getButton(android.app.AlertDialog.BUTTON_NEGATIVE)?.apply {
            backgroundTintList = glassCsl
            setTextColor(white)
            if (DeviceUtils.isTvDevice(this@FileBrowserActivity)) {
                setOnFocusChangeListener { _, hasFocus ->
                    backgroundTintList = if (hasFocus) yellowCsl else glassCsl
                    setTextColor(if (hasFocus) black else white)
                }
            }
        }
    }
    
    /**
     * Encrypts files to the selected vault entry.
     */
    private fun encryptFilesToVault(files: List<File>, entry: VaultEntry, isMove: Boolean) {
        val entryDir = File(filesDir, "vault/${entry.id}")
        
        // Show progress dialog
        val progressView = layoutInflater.inflate(R.layout.dialog_vault_progress, null)
        val txtProgress = progressView.findViewById<TextView>(R.id.txtVaultProgress)
        val progressBar = progressView.findViewById<android.widget.ProgressBar>(R.id.progressVault)
        
        val dialog = MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setTitle(if (isMove) R.string.encrypt_move_title else R.string.encrypt_copy_title)
            .setView(progressView)
            .setCancelable(false)
            .create()
        dialog.show()

        dialog.window?.setBackgroundDrawable(
            android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT)
        )
        val titleView = dialog.findViewById<android.widget.TextView>(
            com.google.android.material.R.id.alertTitle
        ) ?: dialog.findViewById(resources.getIdentifier("alertTitle", "id", "android"))
        titleView?.setTextColor(getColor(R.color.tv_text_primary))
        
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main).launch {
            val success = withContext(kotlinx.coroutines.Dispatchers.IO) {
                try {
                    // Filter out system files
                    val filesToEncrypt = files.filter { !isSystemFile(it) }
                    val total = filesToEncrypt.size.coerceAtLeast(1)
                    var count = 0
                    val encryptedNames = mutableListOf<String>()
                    
                    filesToEncrypt.forEach { file ->
                        val relativePath = file.name
                        val encryptedFile = File(entryDir, "$relativePath.enc")
                        encryptedFile.parentFile?.mkdirs()
                        try {
                            VaultCrypto.encryptFile(file, encryptedFile)
                            encryptedNames.add(file.name)
                        } catch (e: Exception) {
                            za.kilowatch.ultimatefilemanager.util.LocalFileErrorClassifier.rethrowIfCancellation(e)
                            if (za.kilowatch.ultimatefilemanager.util.LocalFileErrorClassifier.isMissingFileError(e)) {
                                za.kilowatch.ultimatefilemanager.util.GoRoLog.w("FileBrowser", "Skipping vanished file during vault add: ${file.name}")
                            } else {
                                throw e
                            }
                        }
                        
                        count++
                        val percent = ((count.toFloat() / total.toFloat()) * 100).toInt()
                        runOnUiThread {
                            txtProgress.text = getString(R.string.encrypt_progress, count, total)
                            progressBar.progress = percent
                        }
                    }
                    
                    if (encryptedNames.isEmpty() && filesToEncrypt.isNotEmpty()) {
                        return@withContext false
                    }

                    // Update metadata only with files that actually encrypted
                    val existingFiles = entry.files.toMutableList()
                    encryptedNames.forEach { name ->
                        if (!existingFiles.contains(name)) {
                            existingFiles.add(name)
                        }
                    }
                    
                    val metadata = org.json.JSONObject().apply {
                        put("id", entry.id)
                        put("displayName", "enc:" + VaultCrypto.encryptString(entry.displayName))
                        put("originalRoot", "enc:" + VaultCrypto.encryptString(entry.originalRoot))
                        put("filesPayload", VaultCrypto.encryptStrings(existingFiles))
                        put("files", org.json.JSONArray(existingFiles.map { "enc:" + VaultCrypto.encryptString(it) }))
                    }
                    val tempMeta = File(entryDir, "metadata.json.tmp")
                    tempMeta.writeText(metadata.toString())
                    val finalMeta = File(entryDir, "metadata.json")
                    finalMeta.delete()
                    tempMeta.renameTo(finalMeta)
                    
                    // If move, delete originals
                    if (isMove) {
                        filesToEncrypt.forEach { file ->
                            if (za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.canUseShizukuForPath(file.absolutePath)) {
                                za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.delete(file.absolutePath)
                            } else if (file.isDirectory) {
                                file.deleteRecursively()
                            } else {
                                file.delete()
                            }
                        }
                    }
                    
                    true
                } catch (e: Exception) {
                    false
                }
            }
            
            dialog.dismiss()
            fileAdapter.exitSelectionMode()
            loadDirectory(currentDir)
            
            if (success) {
                showPremiumSnackbar(getString(R.string.encrypt_success, files.size))
            } else {
                showPremiumSnackbar(getString(R.string.encrypt_error))
            }
        }
    }
    
    /**
     * Checks if a file is a system file that should not be encrypted.
     */
    private fun isSystemFile(file: File): Boolean {
        val path = file.absolutePath.lowercase()
        
        val systemPaths = listOf(
            "/system/", "/proc/", "/sys/", "/dev/", "/data/system/",
            "/data/dalvik-cache/", "/data/app/"
        )
        
        if (systemPaths.any { path.startsWith(it) }) return true
        
        val systemFilePatterns = listOf(
            ".nomedia", "thumbs.db", "desktop.ini", ".ds_store"
        )
        
        return systemFilePatterns.any { file.name.lowercase() == it.lowercase() }
    }
    
    /**
     * Reads a vault entry from its directory.
     */
    private fun readVaultEntry(dir: File): VaultEntry? {
        val metadataFile = File(dir, "metadata.json")
        val fileToRead = if (metadataFile.exists()) metadataFile else File(dir, "metadata.json.bak")
        if (!fileToRead.exists()) return null
        return try {
            val json = org.json.JSONObject(fileToRead.readText())
            val rawName = json.getString("displayName")
            val displayName = if (rawName.startsWith("enc:")) VaultCrypto.decryptString(rawName.removePrefix("enc:")) else rawName
            val rawRoot = json.optString("originalRoot", "")
            val originalRoot = if (rawRoot.startsWith("enc:")) VaultCrypto.decryptString(rawRoot.removePrefix("enc:")) else rawRoot

            val files: List<String> = if (json.has("filesPayload")) {
                VaultCrypto.decryptStrings(json.getString("filesPayload"))
            } else if (json.has("files")) {
                val filesJson = json.getJSONArray("files")
                val list = ArrayList<String>(filesJson.length())
                for (i in 0 until filesJson.length()) {
                    val rawF = filesJson.getString(i)
                    list.add(if (rawF.startsWith("enc:")) VaultCrypto.decryptString(rawF.removePrefix("enc:")) else rawF)
                }
                list
            } else {
                emptyList()
            }
            VaultEntry(
                id = json.getString("id"),
                displayName = displayName,
                originalRoot = originalRoot,
                files = files
            )
        } catch (e: Exception) {
            null
        }
    }

    private fun updateEmptyState(isEmpty: Boolean) {
        val imgRootErrorIcon = findViewById<ImageView>(R.id.imgRootErrorIcon)
        if (isEmpty) {
            layoutEmpty.visibility = View.VISIBLE
            recyclerFiles.visibility = View.GONE

            val layoutProtected = findViewById<View>(R.id.layoutProtectedPrompt)
            val txtEmptyFolder = findViewById<TextView>(R.id.txtEmptyFolder)
            val txtProtectedTitle = findViewById<TextView>(R.id.txtProtectedTitle)
            val txtProtectedDesc = findViewById<TextView>(R.id.txtProtectedDesc)
            val btnEnableElevated = findViewById<com.google.android.material.button.MaterialButton>(R.id.btnEnableElevated)
            val btnGrantSaf = findViewById<com.google.android.material.button.MaterialButton>(R.id.btnGrantSaf)

            val rootErr = lastRootError
            if (rootErr != null) {
                lottieEmptyFolder?.cancelAnimation()
                lottieEmptyFolder?.visibility = View.GONE
                imgRootErrorIcon?.visibility = View.VISIBLE
                layoutProtected?.visibility = View.VISIBLE
                txtEmptyFolder?.visibility = View.GONE
                txtProtectedTitle?.text = getString(R.string.root_error_title)
                val baseDesc = when (rootErr.reason) {
                    RootFailureReason.ROOT_DISABLED -> getString(R.string.root_error_desc_disabled)
                    RootFailureReason.NOT_AUTHORIZED,
                    RootFailureReason.SHELL_UNAVAILABLE,
                    RootFailureReason.PERMISSION_DENIED -> getString(R.string.root_error_desc_denied_guidance)
                    RootFailureReason.PARSE_FAILED -> getString(R.string.root_error_desc_parse_failed)
                    RootFailureReason.TIMEOUT -> getString(R.string.root_error_desc_timeout)
                    RootFailureReason.COMMAND_FAILED -> getString(R.string.root_error_desc_generic)
                }
                val diagLine = buildString {
                    append("\n\n")
                    append(getString(R.string.root_error_code_summary, rootErr.reason.name, rootErr.exitCode))
                    if (rootErr.detail.isNotBlank()) {
                        append("\n${rootErr.detail.take(140)}")
                    }
                }
                txtProtectedDesc?.text = baseDesc + diagLine
                btnEnableElevated?.visibility = View.VISIBLE
                btnEnableElevated?.isEnabled = true
                btnEnableElevated?.text = if (rootErr.reason == RootFailureReason.ROOT_DISABLED) {
                    getString(R.string.root_enable_and_retry)
                } else {
                    getString(R.string.root_error_retry)
                }
                btnEnableElevated?.setIconResource(R.drawable.ic_refresh)
                btnEnableElevated?.setOnClickListener {
                    btnEnableElevated.isEnabled = false
                    za.kilowatch.ultimatefilemanager.settings.RootPreferenceManager.requestAndEnableRootAccess(this) { granted, _ ->
                        if (isFinishing || isDestroyed) return@requestAndEnableRootAccess
                        btnEnableElevated.isEnabled = true
                        if (granted) {
                            lastRootError = null
        lastElevatedError = null
                        }
                        loadDirectory(currentDir)
                    }
                }
                btnGrantSaf?.visibility = View.VISIBLE
                btnGrantSaf?.icon = null
                btnGrantSaf?.text = getString(R.string.root_copy_diagnostics)
                btnGrantSaf?.setOnClickListener {
                    val report = za.kilowatch.ultimatefilemanager.util.RootDetector.buildDiagnosticReport(this, rootErr)
                    val clipboard = getSystemService(android.content.Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
                    clipboard?.setPrimaryClip(android.content.ClipData.newPlainText(getString(R.string.root_details_title), report))
                    android.widget.Toast.makeText(this, R.string.root_diagnostics_copied, android.widget.Toast.LENGTH_SHORT).show()
                }
                return
            }

            val elevatedErr = lastElevatedError
            if (elevatedErr != null && za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.isProtectedPath(currentDir.absolutePath)) {
                lottieEmptyFolder?.cancelAnimation()
                lottieEmptyFolder?.visibility = View.GONE
                imgRootErrorIcon?.visibility = View.VISIBLE
                layoutProtected?.visibility = View.VISIBLE
                txtEmptyFolder?.visibility = View.GONE
                txtProtectedTitle?.text = when (elevatedErr.reason) {
                    za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.ElevatedFailureReason.PERMISSION_DENIED ->
                        getString(R.string.elevated_error_title_restricted)
                    za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.ElevatedFailureReason.NOT_CONNECTED ->
                        getString(R.string.elevated_error_title_disconnected)
                    za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.ElevatedFailureReason.PATH_NOT_FOUND,
                    za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.ElevatedFailureReason.COMMAND_FAILED ->
                        getString(R.string.elevated_error_title_failed)
                }
                val baseDesc = when (elevatedErr.reason) {
                    za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.ElevatedFailureReason.PERMISSION_DENIED ->
                        getString(R.string.elevated_error_desc_restricted)
                    za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.ElevatedFailureReason.NOT_CONNECTED ->
                        getString(R.string.elevated_error_desc_disconnected)
                    za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.ElevatedFailureReason.PATH_NOT_FOUND ->
                        getString(R.string.elevated_error_desc_not_found)
                    za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.ElevatedFailureReason.COMMAND_FAILED ->
                        getString(R.string.elevated_error_desc_failed)
                }
                val diagLine = buildString {
                    append("\n\n")
                    append(getString(R.string.elevated_error_diag_summary, elevatedErr.backendLabel, elevatedErr.reason.name, elevatedErr.exitCode))
                    if (elevatedErr.detail.isNotBlank()) {
                        append("\n${elevatedErr.detail.take(140)}")
                    }
                }
                txtProtectedDesc?.text = baseDesc + diagLine
                btnEnableElevated?.visibility = View.VISIBLE
                btnEnableElevated?.isEnabled = true
                if (elevatedErr.reason == za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.ElevatedFailureReason.NOT_CONNECTED) {
                    btnEnableElevated?.text = getString(R.string.elevated_error_manage)
                    btnEnableElevated?.setIconResource(R.drawable.ic_shield_protected)
                    btnEnableElevated?.setOnClickListener {
                        startActivity(Intent(this, za.kilowatch.ultimatefilemanager.ui.elevated.ElevatedAccessActivity::class.java))
                    }
                } else {
                    btnEnableElevated?.text = getString(R.string.elevated_error_retry)
                    btnEnableElevated?.setIconResource(R.drawable.ic_refresh)
                    btnEnableElevated?.setOnClickListener {
                        za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.invalidateMountCaches()
                        lastElevatedError = null
                        loadDirectory(currentDir)
                    }
                }
                val canOfferSaf = elevatedErr.reason == za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.ElevatedFailureReason.PERMISSION_DENIED &&
                    android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
                    za.kilowatch.ultimatefilemanager.storage.SafTreeManager.isDocumentTreePickerAvailable(this)
                btnGrantSaf?.visibility = View.VISIBLE
                if (canOfferSaf) {
                    btnGrantSaf?.text = getString(R.string.protected_folder_btn_saf)
                    btnGrantSaf?.setIconResource(R.drawable.ic_folder)
                    btnGrantSaf?.setOnClickListener {
                        launchSafTreePicker(currentDir.absolutePath)
                    }
                } else {
                    btnGrantSaf?.icon = null
                    btnGrantSaf?.text = getString(R.string.elevated_copy_diagnostics)
                    btnGrantSaf?.setOnClickListener {
                        za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.copyDiagnosticsToClipboard(
                            this,
                            currentDir.absolutePath,
                            elevatedErr
                        )
                    }
                }
                return
            }

            imgRootErrorIcon?.visibility = View.GONE
            val lottie = lottieEmptyFolder
                ?: (findViewById<android.view.ViewStub>(R.id.stubLottieEmptyFolder)?.inflate() as? com.airbnb.lottie.LottieAnimationView)
                    ?.also { lottieEmptyFolder = it }
            lottie?.visibility = View.VISIBLE
            lottie?.playAnimation()

            val isSaf = za.kilowatch.ultimatefilemanager.storage.SafTreeManager.isSafPath(currentDir.absolutePath) ||
                    za.kilowatch.ultimatefilemanager.storage.SafTreeManager.hasTreePermissionForPath(this, currentDir.absolutePath) ||
                    currentDir is za.kilowatch.ultimatefilemanager.storage.SafFile ||
                    currentDir.absolutePath.startsWith("saf://")
            val isRestrictedRoot = isRestrictedStorageRoot(currentDir, rootPath)

            val isProtected = za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.isProtectedPath(currentDir.absolutePath)
            val canUseShizuku = isProtected && za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.canUseShizukuForPath(currentDir.absolutePath)
            val hasSaf = za.kilowatch.ultimatefilemanager.storage.SafTreeManager.isSafPath(currentDir.absolutePath) || za.kilowatch.ultimatefilemanager.storage.SafTreeManager.hasTreePermissionForPath(this, currentDir.absolutePath)
            val hasRoot = currentDir is za.kilowatch.ultimatefilemanager.storage.RootFile ||
                          (za.kilowatch.ultimatefilemanager.settings.RootPreferenceManager.isRootEnabled(this) &&
                           za.kilowatch.ultimatefilemanager.storage.RootShellWrapper.isAuthorized(this))

            if (isRestrictedRoot) {
                layoutProtected?.visibility = View.VISIBLE
                txtEmptyFolder?.visibility = View.GONE
                txtProtectedTitle?.text = getString(R.string.restricted_storage_empty_title)
                txtProtectedDesc?.text = getString(R.string.restricted_storage_empty_desc)
                btnEnableElevated?.visibility = View.GONE
                btnGrantSaf?.visibility = View.VISIBLE
                btnGrantSaf?.text = getString(R.string.restricted_storage_grant_all_files)
                btnGrantSaf?.setIconResource(R.drawable.ic_shield_protected)
                btnGrantSaf?.setOnClickListener {
                    launchAllFilesSettings()
                }
            } else if (isProtected && !canUseShizuku && !hasSaf && !hasRoot) {
                layoutProtected?.visibility = View.VISIBLE
                txtEmptyFolder?.visibility = View.GONE
                txtProtectedTitle?.text = getString(R.string.protected_folder_title)
                txtProtectedDesc?.text = getString(R.string.protected_folder_desc)
                btnEnableElevated?.visibility = View.VISIBLE
                btnEnableElevated?.text = getString(R.string.protected_folder_btn_shizuku)
                btnEnableElevated?.setIconResource(R.drawable.ic_shield_protected)
                btnEnableElevated?.setOnClickListener {
                    // No isTv branch — ElevatedAccessActivity selects its own layout.
                    startActivity(
                        Intent(
                            this,
                            za.kilowatch.ultimatefilemanager.ui.elevated.ElevatedAccessActivity::class.java
                        )
                    )
                }
                btnGrantSaf?.visibility = View.VISIBLE
                btnGrantSaf?.text = getString(R.string.protected_folder_btn_saf)
                btnGrantSaf?.setIconResource(R.drawable.ic_folder)
                btnGrantSaf?.setOnClickListener {
                    launchSafTreePicker(currentDir.absolutePath)
                }
            } else {
                layoutProtected?.visibility = View.GONE
                txtEmptyFolder?.visibility = View.VISIBLE
            }
        } else {
            layoutEmpty.visibility = View.GONE
            recyclerFiles.visibility = View.VISIBLE
            lottieEmptyFolder?.cancelAnimation()
            imgRootErrorIcon?.visibility = View.GONE
        }
    }

    private fun applyViewMode(mode: ViewModeManager.ViewMode) {
        val updateLayout = {
            fileAdapter.viewMode = mode
            btnViewToggle?.setImageResource(ViewModeManager.iconRes(mode))

            val lm = if (!ViewModeManager.isGrid(mode)) {
                SafeLinearLayoutManager(this)
            } else {
                SafeGridLayoutManager(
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
            
            for (i in 0 until recyclerFiles.itemDecorationCount) {
                val dec = recyclerFiles.getItemDecorationAt(i)
                if (dec is za.kilowatch.ultimatefilemanager.storage.DateGroupStickyHeaderDecoration) {
                    recyclerFiles.removeItemDecoration(dec)
                }
            }
            
            if (fileAdapter.isGroupedByDate) {
                recyclerFiles.addItemDecoration(za.kilowatch.ultimatefilemanager.storage.DateGroupStickyHeaderDecoration(fileAdapter, 3))
            }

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
            isSearchActive = false
            rawSearchResults = null
            loadDirectory(currentDir)
        }
    }

    private fun loadMoreSearchResults() {
        if (!isSearchActive || isLoadingMoreSearch || !hasMoreSearchResults || currentSearchQuery.isEmpty()) return
        val batchSize = SearchResultsLimitManager.getSearchLimit(this)
        searchOffset += batchSize
        isLoadingMoreSearch = true
        performSearch(currentSearchQuery, offset = searchOffset, append = true)
    }

    private fun performSearch(query: String, offset: Int = 0, append: Boolean = false) {
        if (query.isEmpty()) {
            isSearchActive = false
            hasMoreSearchResults = false
            isLoadingMoreSearch = false
            searchOffset = 0
            currentSearchQuery = ""
            rawSearchResults = null
            loadDirectory(currentDir)
            return
        }

        isSearchActive = true
        if (!append) {
            searchOffset = 0
            currentSearchQuery = query
            hasMoreSearchResults = false
        }
        val batchSize = SearchResultsLimitManager.getSearchLimit(this)

        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val indexingRepository = UfmApplication.indexingRepository
                val isIndexed = indexingRepository.isStorageFullyIndexed(storageId)
                isSearchIndexed = isIndexed

                val files = if (isIndexed) {
                    val results = indexingRepository.searchSmart(
                        query = query,
                        storageId = storageId,
                        folderScope = currentDir.absolutePath,
                        limit = batchSize,
                        offset = offset
                    )
                    hasMoreSearchResults = results.size >= batchSize
                    results.map {
                        if (za.kilowatch.ultimatefilemanager.storage.SafTreeManager.isSaf(this@FileBrowserActivity, it.path)) {
                            za.kilowatch.ultimatefilemanager.storage.SafFile(
                                pathname = it.path,
                                isDir = it.isDirectory,
                                docLength = it.size,
                                docLastModified = it.lastModified
                            )
                        } else {
                            File(it.path)
                        }
                    }.filter { file ->
                        if (file is za.kilowatch.ultimatefilemanager.storage.SafFile) {
                            za.kilowatch.ultimatefilemanager.storage.SafTreeManager.exists(this@FileBrowserActivity, file.absolutePath)
                        } else {
                            file.exists() || za.kilowatch.ultimatefilemanager.storage.SafTreeManager.exists(this@FileBrowserActivity, file.absolutePath)
                        }
                    }
                } else {
                    val isSaf = currentDir is za.kilowatch.ultimatefilemanager.storage.SafFile ||
                                za.kilowatch.ultimatefilemanager.storage.SafTreeManager.isSafPath(currentDir.absolutePath) ||
                                (za.kilowatch.ultimatefilemanager.storage.SafTreeManager.hasTreePermissionForPath(this@FileBrowserActivity, currentDir.absolutePath))
                    if (isSaf) {
                        val safResults = za.kilowatch.ultimatefilemanager.storage.SafTreeManager.searchSaf(
                            this@FileBrowserActivity, currentDir.absolutePath, query, maxResults = batchSize * (offset / batchSize + 1)
                        )
                        hasMoreSearchResults = safResults.size >= batchSize * (offset / batchSize + 1)
                        if (append) safResults.drop(offset) else safResults
                    } else {
                        val lowerQuery = query.lowercase()
                        val found = mutableListOf<File>()
                        try {
                            currentDir.walkTopDown()
                                .onEnter { isActive }
                                .filter { it.name.lowercase().contains(lowerQuery) }
                                .drop(offset)
                                .take(batchSize)
                                .forEach { found.add(it) }
                        } catch (_: Exception) {}
                        hasMoreSearchResults = found.size >= batchSize
                        found
                    }
                }

                if (append) {
                    val prev = rawSearchResults ?: emptyList()
                    rawSearchResults = prev + files
                } else {
                    rawSearchResults = files
                }

                withContext(Dispatchers.Main) {
                    isLoadingMoreSearch = false
                    applySearchResultsFilterAndSort()
                }
            } catch (e: Exception) {
                Log.e("FileBrowser", "Search failed: ${e.message}")
                withContext(Dispatchers.Main) {
                    isLoadingMoreSearch = false
                }
            }
        }
    }

    private fun updateBreadcrumbs() {
        val scroll = layoutBreadcrumbsScroll ?: return
        val container = layoutBreadcrumbs ?: return
        
        val enabled = za.kilowatch.ultimatefilemanager.settings.BreadcrumbsPreferenceManager.isEnabled(this)
                && !DeviceUtils.isTvDevice(this)
                && !isCategoryMode
                
        if (!enabled) {
            scroll.visibility = View.GONE
            return
        }
        
        scroll.visibility = View.VISIBLE
        container.removeAllViews()
        
        val isRootSaf = SafTreeManager.isSafPath(rootPath)
        val isRoot = isRootStorage || rootPath == "/"
        val list = mutableListOf<Pair<String, File?>>()
        list.add(Pair("Home", null))
        val rootFileObj: File = if (isRoot) za.kilowatch.ultimatefilemanager.storage.RootFile("", "")
                                else if (isRootSaf) SafFile(rootPath, true)
                                else File(rootPath)
        list.add(Pair(storageLabel, rootFileObj))
        
        if (currentDir.absolutePath != rootPath && (isRoot || currentDir.absolutePath.startsWith(rootPath))) {
            val relativePath = if (rootPath == "/") currentDir.absolutePath.removePrefix("/")
                               else currentDir.absolutePath.substring(rootPath.length).removePrefix("/")
            if (relativePath.isNotEmpty()) {
                val parts = relativePath.split("/")
                var currentAccumulated: File = rootFileObj
                for (part in parts) {
                    if (part.isNotEmpty()) {
                        currentAccumulated = if (isRoot) za.kilowatch.ultimatefilemanager.storage.RootFile(currentAccumulated.absolutePath, part, true)
                                             else if (isRootSaf) SafFile(currentAccumulated.absolutePath, part, true)
                                             else File(currentAccumulated, part)
                        list.add(Pair(part, currentAccumulated))
                    }
                }
            }
        }
        
        val inflater = LayoutInflater.from(this)
        for (i in list.indices) {
            val item = list[i]
            
            // Inflate breadcrumb item
            val view = if (item.second == null) {
                // Home icon
                inflater.inflate(R.layout.item_breadcrumb_home, container, false).apply {
                    setOnClickListener {
                        val intent = Intent(this@FileBrowserActivity, za.kilowatch.ultimatefilemanager.storage.StorageBrowserActivity::class.java)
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
                            saveCurrentFolderScroll()
                            loadDirectory(item.second!!)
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

    private fun showMobileOptionsPopupMenu(anchor: View) {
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
                putExtra(za.kilowatch.ultimatefilemanager.tabs.TabbedBrowserActivity.EXTRA_INITIAL_PATH, currentDir.absolutePath)
                putExtra(za.kilowatch.ultimatefilemanager.tabs.TabbedBrowserActivity.EXTRA_INITIAL_ROOT_PATH, rootPath)
                putExtra(za.kilowatch.ultimatefilemanager.tabs.TabbedBrowserActivity.EXTRA_INITIAL_LABEL, storageLabel)
                val isSaf = za.kilowatch.ultimatefilemanager.storage.SafTreeManager.isSafPath(rootPath)
                putExtra(za.kilowatch.ultimatefilemanager.tabs.TabbedBrowserActivity.EXTRA_INITIAL_STORAGE_TYPE,
                    if (isSaf) za.kilowatch.ultimatefilemanager.tabs.StorageType.SAF.name else za.kilowatch.ultimatefilemanager.tabs.StorageType.LOCAL.name)
                putExtra(za.kilowatch.ultimatefilemanager.tabs.TabbedBrowserActivity.EXTRA_OPEN_NEW_TAB_DIALOG, true)
            }
            startActivity(intent)
            finish()
        }

        popupView.findViewById<View>(R.id.menuItemTwinWindow)?.setOnClickListener {
            popupWindow.dismiss()
            val intent = Intent(this, TwinWindowActivity::class.java).apply {
                putExtra(TwinWindowActivity.EXTRA_TOP_LOCAL_PATH, rootPath)
                putExtra(TwinWindowActivity.EXTRA_TOP_LOCAL_LABEL, storageLabel)
                putExtra(TwinWindowActivity.EXTRA_TOP_LOCAL_INITIAL_PATH, currentDir.absolutePath)
            }
            startActivity(intent)
        }

        val isAtRoot = currentDir.absolutePath == rootPath
        val isStorageIndexed = UfmApplication.indexingRepository.isStorageFullyIndexed(storageId)
        val itemFlatView = popupView.findViewById<View>(R.id.menuItemFlatView)
        val dividerFlatView = popupView.findViewById<View>(R.id.dividerFlatView)
        if (isAtRoot && isStorageIndexed) {
            itemFlatView?.visibility = View.VISIBLE
            dividerFlatView?.visibility = View.VISIBLE
            itemFlatView?.setOnClickListener {
                popupWindow.dismiss()
                val intent = Intent(this, za.kilowatch.ultimatefilemanager.flatview.FlatViewActivity::class.java).apply {
                    putExtra(za.kilowatch.ultimatefilemanager.flatview.FlatViewActivity.EXTRA_ROOT_PATH, rootPath)
                    putExtra(za.kilowatch.ultimatefilemanager.flatview.FlatViewActivity.EXTRA_STORAGE_ID, storageId)
                    putExtra(za.kilowatch.ultimatefilemanager.flatview.FlatViewActivity.EXTRA_STORAGE_LABEL, storageLabel)
                }
                startActivity(intent)
            }
        } else {
            itemFlatView?.visibility = View.GONE
            dividerFlatView?.visibility = View.GONE
        }

        val itemCopyFolderPath = popupView.findViewById<View>(R.id.menuItemCopyFolderPath)
        val dividerCopyFolderPath = popupView.findViewById<View>(R.id.dividerCopyFolderPath)
        if (isCategoryMode) {
            itemCopyFolderPath?.visibility = View.GONE
            dividerCopyFolderPath?.visibility = View.GONE
        } else {
            itemCopyFolderPath?.visibility = View.VISIBLE
            dividerCopyFolderPath?.visibility = View.VISIBLE
            itemCopyFolderPath?.setOnClickListener {
                popupWindow.dismiss()
                copyCurrentFolderPathToClipboard()
            }
        }

        val itemEject = popupView.findViewById<View>(R.id.menuItemEjectDrive)
        if (isRemovableStorage) {
            itemEject?.visibility = View.VISIBLE
            itemEject?.setOnClickListener {
                popupWindow.dismiss()
                safelyRemoveCurrentDrive()
            }
        } else {
            itemEject?.visibility = View.GONE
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
                override val guideContext = za.kilowatch.ultimatefilemanager.guide.BrowserGuideContext.LOCAL_OR_SD

                override fun isEligibleForAutoStart(): Boolean {
                    if (isTv) return false
                    if (isCategoryMode) return false
                    val isAnyPicker = isPickerMode || isSyncFolderPickerMode || isAdvancedSyncFolderPickerMode ||
                        isAdvancedSyncDestPickerMode || isCompressDestPickerMode || isExtractDestPickerMode ||
                        isImageCompressDestPickerMode || isGifCreatorDestPickerMode || isLocationPickerMode ||
                        isQuickTransferPickerMode || isShareDestPickerMode || isNotepadFolderPicker ||
                        isScannerFolderPicker || isToolDestPicker || isViewerDestPicker || isTorrentDownloadLocationPicker ||
                        isAutoBackupFolderPicker || isSafCopyDestPickerMode || isSupportAttachmentPicker ||
                        isKeyfilePickerMode || isCertPickerMode || isNetworkCachePickerMode ||
                        isLocalCachePickerMode || isSmartSortPickerMode || isSafUploadFilePickerMode ||
                        isFromSearch
                    if (isAnyPicker) return false
                    if (::fileAdapter.isInitialized && fileAdapter.isSelectionMode) return false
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
                        za.kilowatch.ultimatefilemanager.guide.BrowserGuideStep.REFRESH_OR_INDEX -> findViewById(R.id.btnRefreshIndex)
                        za.kilowatch.ultimatefilemanager.guide.BrowserGuideStep.MORE -> findViewById(R.id.btnOptionsToggle)
                        else -> null
                    }
                }

                override fun isFlatViewVisible(): Boolean {
                    if (!::currentDir.isInitialized || !::rootPath.isInitialized) return false
                    val isAtRoot = currentDir.absolutePath == rootPath
                    val isStorageIndexed = UfmApplication.indexingRepository.isStorageFullyIndexed(storageId)
                    return isAtRoot && isStorageIndexed
                }

                override fun isSafelyRemoveVisible(): Boolean = isRemovableStorage
            }
        )
    }

    private fun checkRemovableDriveMounted() {
        if (!isRemovableStorage || isRootStorage) return
        lifecycleScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val isMock = za.kilowatch.ultimatefilemanager.storage.MockUsbStorageManager.isMockUsbStorageId(storageId) ||
                za.kilowatch.ultimatefilemanager.storage.MockUsbStorageManager.isMockUsbPath(this@FileBrowserActivity, rootPath)
            val isMounted = if (isMock) {
                za.kilowatch.ultimatefilemanager.storage.MockUsbStorageManager.isMockUsbMounted(this@FileBrowserActivity)
            } else {
                try {
                    val rootFile = File(rootPath)
                    rootFile.exists() && rootFile.canRead()
                } catch (_: Exception) {
                    false
                }
            }

            if (!isMounted) {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                    if (!isFinishing && !isDestroyed) {
                        android.widget.Toast.makeText(
                            this@FileBrowserActivity,
                            R.string.safely_remove_unmounted_switched,
                            android.widget.Toast.LENGTH_LONG
                        ).show()
                        if (isTaskRoot) {
                            val intent = Intent(this@FileBrowserActivity, StorageBrowserActivity::class.java)
                            startActivity(intent)
                        }
                        finish()
                    }
                }
            }
        }
    }

    /**
     * The [StorageItem] describing the drive this browser is showing. The eject flow is handed
     * it so that what the user sees and what gets unmounted cannot disagree.
     */
    private fun currentDriveItem(): StorageItem = StorageItem(
        id = storageId.ifEmpty {
            if (MockUsbStorageManager.isMockUsbPath(this, rootPath)) {
                MockUsbStorageManager.MOCK_USB_ID
            } else {
                "removable"
            }
        },
        label = storageLabel.ifEmpty { getString(R.string.mock_usb_title) },
        iconRes = R.drawable.ic_storage_usb,
        totalBytes = 0L,
        usedBytes = 0L,
        mountPath = rootPath,
        isRemovable = true
    )

    /**
     * FR-05 for the standalone browser: this Activity *is* the volume's UI, so its FR-06
     * destination — the Main Menu — is reached by finishing, which is also what the existing
     * FR-08(c) path in [checkRemovableDriveMounted] already does for a drive pulled outside
     * the app.
     *
     * The adapter's pending jobs are cancelled by the caller *before* the release starts, not
     * here: doing it at this point would be too late, since this runs after the descriptor
     * sweep and a warm-cache job could have reopened a file in between. What is left for this
     * method is the move itself.
     */
    override fun navigateOutOfVolume(onDone: () -> Unit) {
        if (!isFinishing && !isDestroyed) {
            finish()
        }
        onDone()
    }

    private fun safelyRemoveCurrentDrive() {
        if (::fileAdapter.isInitialized) {
            fileAdapter.cancelPendingJobs()
        }
        UsbEjectManager.safelyRemove(this, currentDriveItem(), this) { success: Boolean ->
            // FR-06 is satisfied by navigateOutOfVolume, which has already run by the time a
            // successful unmount reports back; finish() here covers the paths that do not go
            // through it, and is a no-op when they have.
            if (success) {
                if (!isFinishing && !isDestroyed) finish()
            }
        }
    }

    private fun copyCurrentFolderPathToClipboard() {
        val rawPath = if (::currentDir.isInitialized) currentDir.absolutePath else rootPath
        val isSafExplicit = za.kilowatch.ultimatefilemanager.storage.SafTreeManager.isSafPath(rawPath)
        val matchingSafLoc = if (isSafExplicit) {
            val locId = rawPath.removePrefix("saf://").substringBefore('/')
            za.kilowatch.ultimatefilemanager.storage.SafLocationRepository.getLocationById(this, locId)
        } else {
            za.kilowatch.ultimatefilemanager.storage.SafLocationRepository.getLocations(this).firstOrNull { loc ->
                val disp = loc.getDisplayPath().trimEnd('/')
                disp.isNotEmpty() && (rawPath == disp || rawPath.startsWith("$disp/"))
            }
        }
        val resolvedPath = if (isSafExplicit && matchingSafLoc != null) {
            val baseDisp = matchingSafLoc.getDisplayPath().trimEnd('/')
            val rel = rawPath.removePrefix("saf://${matchingSafLoc.id}").trimStart('/')
            if (baseDisp.isNotEmpty()) {
                if (rel.isEmpty()) baseDisp else "$baseDisp/$rel"
            } else {
                rawPath
            }
        } else {
            rawPath
        }

        val clipboard = getSystemService(android.content.Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
        if (clipboard != null) {
            val clip = android.content.ClipData.newPlainText("Folder Path", resolvedPath)
            clipboard.setPrimaryClip(clip)
            showPremiumSnackbar(getString(R.string.folder_path_copied))
        }
    }

    private fun applyCustomToolbarIcons() {
        if (!::btnCopy.isInitialized) return
        (btnCopy as? ImageView)?.let { IconCustomizationManager.applyToView(this, it, "toolbar_copy", R.drawable.ic_copy) }
        (btnMove as? ImageView)?.let { IconCustomizationManager.applyToView(this, it, "toolbar_move", R.drawable.ic_move) }
        (btnRename as? ImageView)?.let { IconCustomizationManager.applyToView(this, it, "toolbar_rename", R.drawable.ic_edit) }
        btnShare?.let { IconCustomizationManager.applyToView(this, it, "toolbar_share", R.drawable.ic_share) }
        btnCopyEncrypt?.let { IconCustomizationManager.applyToView(this, it, "toolbar_copy_encrypt", R.drawable.ic_copy) }
        btnMoveEncrypt?.let { IconCustomizationManager.applyToView(this, it, "toolbar_move_encrypt", R.drawable.ic_move) }
        btnFavorite?.let { IconCustomizationManager.applyToView(this, it, "toolbar_favorite", R.drawable.ic_star) }
        btnHide?.let { IconCustomizationManager.applyToView(this, it, "toolbar_hide", R.drawable.ic_eye_off) }
        btnUnhide?.let { IconCustomizationManager.applyToView(this, it, "toolbar_unhide", R.drawable.ic_eye) }
        (btnCompress as? ImageView)?.let { IconCustomizationManager.applyToView(this, it, "toolbar_compress", R.drawable.ic_compress) }
        (btnImageCompress as? ImageView)?.let { IconCustomizationManager.applyToView(this, it, "toolbar_image_compress", R.drawable.ic_compress_image) }
    }

    private fun showGoToPathDialog() {
        val initial = if (::currentDir.isInitialized) currentDir.absolutePath else null
        za.kilowatch.ultimatefilemanager.ui.UfmDialogHelper.showGoToPath(this, initial) { inputPath ->
            val target = File(inputPath)
            if (target.exists() && target.isDirectory) {
                loadDirectory(target)
            } else if (za.kilowatch.ultimatefilemanager.storage.SafTreeManager.hasTreePermissionForPath(this, inputPath) ||
                ShizukuShellWrapper.canUseShizukuForPath(inputPath) ||
                (za.kilowatch.ultimatefilemanager.storage.RootShellWrapper.isRootPath(inputPath) &&
                    za.kilowatch.ultimatefilemanager.storage.RootShellWrapper.isAuthorized(this))
            ) {
                loadDirectory(File(inputPath))
            } else {
                showPremiumSnackbar(getString(R.string.go_to_path_invalid))
            }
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
        if (isTv && event.keyCode in listOf(KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT)) {
            when (event.action) {
                KeyEvent.ACTION_DOWN -> {
                    if (event.repeatCount > 0) {
                        fileAdapter.isFastNavigating = true
                        fastNavHandler.removeCallbacks(resumeThumbnailsRunnable)
                        fastNavHandler.postDelayed(resumeThumbnailsRunnable, 150)
                    }
                }
                KeyEvent.ACTION_UP -> {
                    fastNavHandler.removeCallbacks(resumeThumbnailsRunnable)
                    fastNavHandler.postDelayed(resumeThumbnailsRunnable, 100)
                }
            }
        }
        return super.dispatchKeyEvent(event)
    }
}
