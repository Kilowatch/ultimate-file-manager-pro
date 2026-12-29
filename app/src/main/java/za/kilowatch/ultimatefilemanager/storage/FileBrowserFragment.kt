package za.kilowatch.ultimatefilemanager.storage

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.webkit.MimeTypeMap
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.FileProvider
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import za.kilowatch.ultimatefilemanager.ui.setAccessibleTooltip
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.floatingactionbutton.ExtendedFloatingActionButton
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.isActive
import kotlinx.coroutines.ensureActive
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.settings.ColorblindPalette
import za.kilowatch.ultimatefilemanager.util.NaturalSort
import za.kilowatch.ultimatefilemanager.UfmApplication
import za.kilowatch.ultimatefilemanager.indexing.IndexingRepository
import za.kilowatch.ultimatefilemanager.viewer.FileViewerRouter
import za.kilowatch.ultimatefilemanager.viewer.OpenAsBottomSheet
import za.kilowatch.ultimatefilemanager.indexing.MetadataExtractor
import za.kilowatch.ultimatefilemanager.indexing.UfmIndexingDatabase
import za.kilowatch.ultimatefilemanager.util.DeviceUtils
import za.kilowatch.ultimatefilemanager.util.DialogInputHelper
import za.kilowatch.ultimatefilemanager.ui.PremiumShareActivity
import za.kilowatch.ultimatefilemanager.ui.PremiumShareTvActivity
import java.io.File
import za.kilowatch.ultimatefilemanager.archive.ArchiveProgressDialog
import za.kilowatch.ultimatefilemanager.archive.ArchiveOperationType
import za.kilowatch.ultimatefilemanager.archive.ArchiveProgress
import za.kilowatch.ultimatefilemanager.archive.ArchiveOptionsDialog
import za.kilowatch.ultimatefilemanager.archive.ArchiveManager
import com.google.android.material.snackbar.Snackbar
import za.kilowatch.ultimatefilemanager.network.NetworkShare
import za.kilowatch.ultimatefilemanager.network.ShareType
import za.kilowatch.ultimatefilemanager.network.NetworkShareRepository
import za.kilowatch.ultimatefilemanager.network.PairingManager
import java.util.Locale
import za.kilowatch.ultimatefilemanager.settings.SearchResultsLimitManager
import za.kilowatch.ultimatefilemanager.settings.HiddenFilesManager
import za.kilowatch.ultimatefilemanager.util.FolderScrollState
import za.kilowatch.ultimatefilemanager.util.KeyboardShortcutHandler
import za.kilowatch.ultimatefilemanager.ui.KeyboardShortcutDialog
import za.kilowatch.ultimatefilemanager.util.MediaScannerNotifier

/**
 * Reusable Fragment for browsing files.
 * Extracted from FileBrowserActivity to support Twin Window (dual-pane) mode.
 */
class FileBrowserFragment : Fragment() {

    private val isTv: Boolean
        get() = context?.let { DeviceUtils.isTvDevice(it) } ?: false

    private lateinit var keyboardShortcutHandler: KeyboardShortcutHandler

    private val fastNavHandler = Handler(Looper.getMainLooper())
    private val resumeThumbnailsRunnable = Runnable {
        fileAdapter.isFastNavigating = false
        if (::recyclerFiles.isInitialized) {
            fileAdapter.loadVisibleThumbnails(recyclerFiles)
        }
    }

    private lateinit var recyclerFiles: RecyclerView
    private lateinit var layoutEmpty: LinearLayout
    private var lottieEmptyFolder: com.airbnb.lottie.LottieAnimationView? = null
    private var lastRootError: RootListResult.Failure? = null
    private lateinit var layoutSelectionBar: LinearLayout
    private lateinit var layoutActionPills: View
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
    private var btnCompress: View? = null
    private var btnExtract: View? = null
    private var btnImageCompress: View? = null
    private var tvHeaderLayout: View? = null
    private var layoutPrimaryActions: View? = null
    private var btnMoreActions: com.google.android.material.button.MaterialButton? = null
    private var tvActionDrawer: za.kilowatch.ultimatefilemanager.ui.TvSelectionActionDrawer? = null
    private var tvHeaderFocusHintHelper: za.kilowatch.ultimatefilemanager.ui.TvHeaderFocusHintHelper? = null
    private var latestTvPartition: za.kilowatch.ultimatefilemanager.ui.TvPartitionedActions? = null
    private var btnViewToggle: ImageView? = null
    private var btnSort: ImageView? = null
    private var btnOptionsToggle: View? = null
    private var layoutOptionsRow: View? = null
    private var isOptionsVisible = false
    private var fabPaste: ExtendedFloatingActionButton? = null
    private var fabProperties: ExtendedFloatingActionButton? = null
    private var fabTools: ExtendedFloatingActionButton? = null
    private var fabSelectAll: ExtendedFloatingActionButton? = null
    private var floatingQuickBar: za.kilowatch.ultimatefilemanager.ui.FloatingQuickActionBar? = null
    private var btnChecksum: ImageView? = null

    private var pendingExportLocalFile: File? = null
    private var pendingExportProvider: MountedDocumentProvider? = null

    private val safCreateDocForExportLauncher = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val act = activity as? androidx.appcompat.app.AppCompatActivity
        val localFile = pendingExportLocalFile
        val prov = pendingExportProvider
        pendingExportLocalFile = null
        pendingExportProvider = null

        if (result.resultCode == android.app.Activity.RESULT_OK && result.data != null && act != null) {
            val targetUri = result.data?.data
            if (targetUri != null && localFile != null && prov != null) {
                SafFileTransferManager.exportLocalFileToSaf(act, localFile, targetUri, prov.displayName)
            } else if (localFile != null) {
                DocumentProviderExportHelper.cleanupTempFile(act, localFile)
            }
        } else {
            if (localFile != null && act != null) {
                DocumentProviderExportHelper.cleanupTempFile(act, localFile)
            }
        }
    }

    private lateinit var fileAdapter: FileAdapter


    private val batchRenameTvLauncher = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == android.app.Activity.RESULT_OK) {
            val oldPaths = result.data?.getStringArrayListExtra(BatchRenameTvActivity.EXTRA_RENAMED_OLD_PATHS) ?: emptyList()
            val newPaths = result.data?.getStringArrayListExtra(BatchRenameTvActivity.EXTRA_RENAMED_NEW_PATHS) ?: emptyList()
            val renamedMap = oldPaths.zip(newPaths).toMap()
            onBatchRenameCompleted(renamedMap)
        }
    }

    private val folderDuplicateFinderLauncher = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == android.app.Activity.RESULT_OK) {
            fileAdapter.exitSelectionMode()
            triggerReindex()
        }
    }

    private val folderLargeFilesFinderLauncher = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == android.app.Activity.RESULT_OK) {
            fileAdapter.exitSelectionMode()
            triggerReindex()
        }
    }

    private var pendingFolderIconKeys: List<String> = emptyList()
    private var pendingFolderIconLabel: String = ""

    private val folderIconImagePickerLauncher = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == android.app.Activity.RESULT_OK) {
            val pickedPath = result.data?.getStringExtra(FileBrowserActivity.RESULT_SELECTED_PATH)
                ?: result.data?.getStringExtra(FileBrowserActivity.RESULT_SELECTED_LOCAL_PATH)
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
        if (result.resultCode == android.app.Activity.RESULT_OK) {
            val deleted = result.data?.getBooleanExtra(EmptyFolderCleanerActivity.EXTRA_FOLDERS_DELETED, false) ?: false
            if (deleted) {
                fileAdapter.exitSelectionMode()
                loadDirectory(currentDir)
            }
        }
    }

    private val safTreeLauncher = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == android.app.Activity.RESULT_OK) {
            val uri = result.data?.data
            if (uri != null) {
                val ctx = context ?: return@registerForActivityResult
                try {
                    val takeFlags = (result.data?.flags ?: 0) and (
                        android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                    )
                    val flagsToUse = if (takeFlags != 0) takeFlags else (
                        android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                    )
                    ctx.contentResolver.takePersistableUriPermission(uri, flagsToUse)

                    val authority = uri.authority ?: ""
                    val doc = androidx.documentfile.provider.DocumentFile.fromTreeUri(ctx, uri)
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
                    za.kilowatch.ultimatefilemanager.storage.SafLocationRepository.addLocation(ctx, newLocation)
                    val resolvedPath = newLocation.getDisplayPath()
                    if (resolvedPath.isNotEmpty()) {
                        za.kilowatch.ultimatefilemanager.storage.SafTreeManager.saveTreePermission(ctx, resolvedPath, uri)
                    } else if (::currentDir.isInitialized) {
                        za.kilowatch.ultimatefilemanager.storage.SafTreeManager.saveTreePermission(ctx, currentDir.absolutePath, uri)
                    }

                    android.widget.Toast.makeText(ctx, R.string.protected_folder_saf_success, android.widget.Toast.LENGTH_SHORT).show()
                    if (::currentDir.isInitialized) {
                        loadDirectory(currentDir)
                    }
                } catch (e: Exception) {
                    android.util.Log.e("FileBrowserFragment", "Failed to persist SAF tree uri: ${e.message}")
                }
            }
        } else {
            context?.let { android.widget.Toast.makeText(it, R.string.protected_folder_saf_denied, android.widget.Toast.LENGTH_SHORT).show() }
        }
    }

    private fun launchSafTreePicker(path: String) {
        try {
            val intent = za.kilowatch.ultimatefilemanager.storage.SafTreeManager.createDocumentTreeIntent(path)
            safTreeLauncher.launch(intent)
        } catch (e: Exception) {
            context?.let { android.widget.Toast.makeText(it, "Could not launch folder picker: ${e.message}", android.widget.Toast.LENGTH_LONG).show() }
        }
    }

    private var onFolderPicked: ((File) -> Unit)? = null
    private var pendingCompressSourceFiles: List<File>? = null
    private var pendingCompressFileName: String? = null
    private var pendingCompressFormat: ArchiveManager.Format? = null
    private var pendingCompressPassword: String? = null
    private var pendingAddToArchiveSources: List<File>? = null

    private val folderPickerLauncher = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == android.app.Activity.RESULT_OK) {
            val data = result.data ?: return@registerForActivityResult
            val localPath = data.getStringExtra(FileBrowserActivity.RESULT_SELECTED_LOCAL_PATH)
                ?: data.getStringExtra(FileBrowserActivity.RESULT_SELECTED_PATH)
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
    }

    private val archivePickerLauncher = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == android.app.Activity.RESULT_OK) {
            val data = result.data ?: return@registerForActivityResult
            val archivePath = data.getStringExtra(FileBrowserActivity.RESULT_SELECTED_LOCAL_PATH)
                ?: data.getStringExtra(FileBrowserActivity.RESULT_SELECTED_PATH)
            if (archivePath != null) {
                val sources = pendingAddToArchiveSources ?: return@registerForActivityResult
                confirmAddFilesToArchive(File(archivePath), sources)
            }
        }
        pendingAddToArchiveSources = null
    }





    
    private var btnSearchToggle: ImageView? = null
    private var layoutSearchRow: LinearLayout? = null
    private var edtSearch: EditText? = null
    private var btnSearchClear: ImageView? = null
    private var isSearchVisible = false
    private var searchJob: Job? = null

    private lateinit var rootPath: String
    private lateinit var currentDir: File
    private var storageLabel: String = ""
    private var storageId: String = ""
    private var storageType: String = ""
    private var labelPrefix: String = ""
    private var hideBack: Boolean = false
    private var isTwinWindow: Boolean = false
    private var isCompactMode: Boolean = false   // true when mobile + twin window + vertical split

    private var sortMode = SortFilterSheet.SortMode.NAME
    private var sortOrder = SortFilterSheet.SortOrder.ASC
    private var filterType = SortFilterSheet.FilterType.ALL
    private var currentDateFilter = SortFilterSheet.DateFilter.ANY
    private var currentSizeFilter = SortFilterSheet.SizeFilter.ANY
    private var activeTagsFilter: Set<String> = emptySet()

    /**
     * Holds the per-folder "show hidden" override from [SortFilterPreferenceManager].
     * `null` means no folder-specific override is active — fall back to the global
     * [za.kilowatch.ultimatefilemanager.settings.HiddenFilesManager.isShowHiddenFilesEnabled].
     * Set in [loadDirectory]'s IO coroutine whenever a folder-specific state is loaded.
     */
    private var folderSpecificShowHidden: Boolean? = null
    private var folderSpecificShowExtensions: Boolean? = null

    private val extensionVisibilityListener: () -> Unit = {
        activity?.runOnUiThread {
            if (isAdded && ::fileAdapter.isInitialized) {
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

    /**
     * Cached folder-specific [SortFilterPreferenceManager.SortFilterState] for the current
     * directory, used by [onResume] to restore the correct view-mode without an extra IO hit.
     */
    private var lastAppliedFolderState: za.kilowatch.ultimatefilemanager.storage.SortFilterPreferenceManager.SortFilterState? = null

    /** Returns the effective "show hidden files" flag for the current directory. */
    private fun effectiveShowHidden(): Boolean =
        folderSpecificShowHidden
            ?: za.kilowatch.ultimatefilemanager.settings.HiddenFilesManager.isShowHiddenFilesEnabled

    private var rawSearchResults: List<File>? = null
    private var isSearchActive: Boolean = false
    private var isSearchIndexed: Boolean = false
    private var searchOffset = 0
    private var hasMoreSearchResults = false
    private var isLoadingMoreSearch = false
    private var currentSearchQuery = ""

    private var isPickerMode = false
    var onStoragePickerRequested: (() -> Unit)? = null
    var onActionRequested: ((String) -> Unit)? = null
    var onSwitchToApps: (() -> Unit)? = null  // set only on the left pane for local storage
    var onMediaFileSelected: ((File) -> Unit)? = null
    var onCloseTwinWindow: (() -> Unit)? = null
    var onNavigateAtRoot: (() -> Unit)? = null
    var onDirectoryChanged: ((File) -> Unit)? = null
    private var folderFlowJob: Job? = null
    private var lastExitedDir: File? = null
    private var shouldRestoreFocus = false

    companion object {
        private const val ARG_MOUNT_PATH = "arg_mount_path"
        private const val ARG_STORAGE_LABEL = "arg_storage_label"
        private const val ARG_PICKER_MODE = "arg_picker_mode"
        private const val ARG_LABEL_PREFIX = "arg_label_prefix"
        private const val ARG_HIDE_BACK = "arg_hide_back"
        private const val ARG_IS_TWIN_WINDOW = "arg_is_twin_window"
        private const val ARG_INITIAL_PATH = "arg_initial_path"
        private const val ARG_REQUEST_INITIAL_FOCUS = "arg_request_initial_focus"
        private const val ARG_TAB_ID = "arg_tab_id"

        fun newInstance(
            mountPath: String,
            label: String,
            isPicker: Boolean = false,
            labelPrefix: String = "",
            hideBack: Boolean = false,
            isTwinWindow: Boolean = true,
            initialPath: String = "",
            requestInitialFocus: Boolean = false,
            tabId: String = ""
        ): FileBrowserFragment {
            return FileBrowserFragment().apply {
                arguments = Bundle().apply {
                    putString(ARG_MOUNT_PATH, mountPath)
                    putString(ARG_STORAGE_LABEL, label)
                    putBoolean(ARG_PICKER_MODE, isPicker)
                    putString(ARG_LABEL_PREFIX, labelPrefix)
                    putBoolean(ARG_HIDE_BACK, hideBack)
                    putBoolean(ARG_IS_TWIN_WINDOW, isTwinWindow)
                    if (initialPath.isNotEmpty()) putString(ARG_INITIAL_PATH, initialPath)
                    putBoolean(ARG_REQUEST_INITIAL_FOCUS, requestInitialFocus)
                    if (tabId.isNotEmpty()) putString(ARG_TAB_ID, tabId)
                }
            }
        }
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View? {
        val isTv = DeviceUtils.isTvDevice(requireContext())
        val isTwinWindowArg = arguments?.getBoolean(ARG_IS_TWIN_WINDOW, false) == true
        val isVerticalSplit = !isTv && isTwinWindowArg &&
            za.kilowatch.ultimatefilemanager.settings.TwinWindowPreferenceManager.isVerticalSplit(requireContext())
        isCompactMode = isVerticalSplit
        return inflater.inflate(
            when {
                isTv            -> R.layout.fragment_file_browser_tv
                isVerticalSplit -> R.layout.fragment_file_browser_compact
                else            -> R.layout.fragment_file_browser
            },
            container, false
        )
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        savedInstanceState?.getBundle("KEY_FOLDER_SCROLL_STATES")?.let { bundle ->
            folderScrollStates.putAll(FolderScrollState.fromBundle(bundle))
        }
        savedInstanceState?.getStringArrayList("KEY_PENDING_FOLDER_ICON_KEYS")?.let {
            pendingFolderIconKeys = it
        }
        savedInstanceState?.getString("KEY_PENDING_FOLDER_ICON_LABEL")?.let {
            pendingFolderIconLabel = it
        }
        
        val internalPath = android.os.Environment.getExternalStorageDirectory().absolutePath
        val internalLabel = getString(R.string.storage_internal)

        var mount = SafFile.cleanSafPath(arguments?.getString(ARG_MOUNT_PATH) ?: "")
        var label = arguments?.getString(ARG_STORAGE_LABEL) ?: internalLabel
        val isMountRoot = RootShellWrapper.isRootPath(mount) || mount == "/"
        val isMountProtected = !isMountRoot && ShizukuShellWrapper.isProtectedPath(mount)
        val isMountSaf = !isMountRoot && (SafTreeManager.isSafPath(mount) || (context != null && SafTreeManager.hasTreePermissionForPath(requireContext(), mount)))

        za.kilowatch.ultimatefilemanager.util.GoRoLog.d("SafStorage", "FileBrowserFragment init: mount=$mount, isMountProtected=$isMountProtected, isMountSaf=$isMountSaf, isMountRoot=$isMountRoot")

        if (!isMountRoot && (mount.isEmpty() || (!isMountProtected && !isMountSaf && !File(mount).exists()))) {
            za.kilowatch.ultimatefilemanager.util.GoRoLog.w("SafStorage", "FileBrowserFragment mount $mount does not exist and is neither protected nor SAF. Falling back to internal storage.")
            mount = internalPath
            label = internalLabel
        }
        rootPath = mount
        storageLabel = label
        isPickerMode = arguments?.getBoolean(ARG_PICKER_MODE, false) == true
        labelPrefix = arguments?.getString(ARG_LABEL_PREFIX) ?: ""
        hideBack = arguments?.getBoolean(ARG_HIDE_BACK, false) == true
        isTwinWindow = arguments?.getBoolean(ARG_IS_TWIN_WINDOW, false) == true

        val initialPath = arguments?.getString(ARG_INITIAL_PATH)
        val cleanInit = if (!initialPath.isNullOrEmpty()) SafFile.cleanSafPath(initialPath) else null
        val isInitRoot = cleanInit != null && (RootShellWrapper.isRootPath(cleanInit) || cleanInit == "/")
        val isInitProtected = cleanInit != null && !isInitRoot && ShizukuShellWrapper.isProtectedPath(cleanInit)
        val isInitSaf = cleanInit != null && !isInitRoot && (SafTreeManager.isSafPath(cleanInit) || (context != null && SafTreeManager.hasTreePermissionForPath(requireContext(), cleanInit)))
        val initExists = if (isInitRoot) {
            true
        } else if (isInitProtected) {
            if (ShizukuShellWrapper.canUseShizukuForPath(cleanInit!!)) {
                cleanInit.startsWith(rootPath) && File(cleanInit).exists()
            } else if (context != null && SafTreeManager.hasTreePermissionForPath(requireContext(), cleanInit)) {
                SafTreeManager.exists(requireContext(), cleanInit)
            } else if (context != null && za.kilowatch.ultimatefilemanager.settings.RootPreferenceManager.isRootEnabled(requireContext()) &&
                za.kilowatch.ultimatefilemanager.storage.RootShellWrapper.isAuthorized(requireContext())) {
                za.kilowatch.ultimatefilemanager.storage.RootShellWrapper.exists(cleanInit)
            } else if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.R && File(cleanInit).canRead()) {
                File(cleanInit).exists()
            } else {
                false
            }
        } else if (isInitSaf) {
            cleanInit == rootPath || (context != null && SafTreeManager.exists(requireContext(), cleanInit!!))
        } else {
            cleanInit != null && File(cleanInit).exists()
        }

        currentDir = when {
            isInitRoot -> {
                if (cleanInit == "/") RootFile("", "")
                else RootFile(cleanInit!!.substringBeforeLast("/", ""), cleanInit.substringAfterLast("/"), true)
            }
            initExists -> {
                if (isInitProtected && ShizukuShellWrapper.canUseShizukuForPath(cleanInit!!)) {
                    val pName = cleanInit.substringAfterLast("/")
                    val pParent = cleanInit.substringBeforeLast("/", "")
                    ShizukuFile(pParent, pName, true)
                } else if (isInitSaf) {
                    SafFile(cleanInit!!, true)
                } else {
                    File(cleanInit!!)
                }
            }
            isMountRoot -> {
                if (rootPath == "/") RootFile("", "")
                else RootFile(rootPath.substringBeforeLast("/", ""), rootPath.substringAfterLast("/"), true)
            }
            isMountProtected && ShizukuShellWrapper.canUseShizukuForPath(rootPath) -> {
                val pName = rootPath.substringAfterLast("/")
                val pParent = rootPath.substringBeforeLast("/", "")
                ShizukuFile(pParent, pName, true)
            }
            isMountSaf -> {
                SafFile(rootPath, true)
            }
            File(rootPath).exists() -> File(rootPath)
            else -> {
                rootPath = internalPath
                storageLabel = internalLabel
                File(internalPath)
            }
        }

        // Resolve storage ID/Type for indexing
        val resolved = IndexingRepository.resolveStorageForPath(rootPath)
        storageId = resolved.first
        storageType = resolved.second

        // Restore sort preferences — prefer folder-specific, fall back to global
        // Read synchronously on the main thread using the lightweight global prefs;
        // encrypted folder prefs are initialised lazily on first background access.
        val globalState = SortFilterPreferenceManager.loadGlobal(requireContext())
        sortMode  = globalState.sortMode
        sortOrder = globalState.sortOrder
        filterType = globalState.filterType
        // Folder-specific overrides are applied in loadDirectory() on the IO thread.

        setupViews(view)
        loadDirectory(currentDir)
    }

    private val folderChangedReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: android.content.Context, intent: android.content.Intent) {
            val folderPath = intent.getStringExtra(za.kilowatch.ultimatefilemanager.sync.advanced.InstantSyncWatcher.EXTRA_FOLDER_PATH) ?: return
            if (::currentDir.isInitialized) {
                val currentNorm = za.kilowatch.ultimatefilemanager.sync.advanced.InstantSyncWatcher.normalizePath(currentDir.absolutePath)
                val targetNorm = za.kilowatch.ultimatefilemanager.sync.advanced.InstantSyncWatcher.normalizePath(folderPath)
                if (currentNorm == targetNorm || currentNorm.startsWith("$targetNorm/") || targetNorm.startsWith("$currentNorm/")) {
                    android.util.Log.d("FileBrowserFragment", "folderChangedReceiver: Auto-refreshing $currentNorm")
                    android.os.Handler(android.os.Looper.getMainLooper()).post {
                        loadDirectory(currentDir, preserveSelection = true)
                    }
                }
            }
        }
    }

    private var lastIndexIndicatorEnabled: Boolean? = null
    private var lastMetadataSnapshot: Int = -1
    private var lastSeenIconVersion: Long = -1L

    fun refreshVisibleIcons() {
        lastSeenIconVersion = za.kilowatch.ultimatefilemanager.settings.IconCustomizationManager.currentIconVersion()
        if (::fileAdapter.isInitialized) {
            fileAdapter.notifyDataSetChanged()
        }
    }
    private var activeFolderWatchHandle: za.kilowatch.ultimatefilemanager.indexing.IndexDirectoryChangeWatcher.ActiveWatchHandle? = null
    private var indexChangesJob: kotlinx.coroutines.Job? = null
    private var indexRefreshDebounceJob: kotlinx.coroutines.Job? = null

    private fun updateActiveFolderWatch(dirPath: String?) {
        if (!UfmApplication.isIndexingRepositoryInitialized()) return
        try {
            UfmApplication.indexingRepository.unwatchActiveFolder(activeFolderWatchHandle)
            activeFolderWatchHandle = null
            if (!dirPath.isNullOrBlank() &&
                isAdded &&
                view != null &&
                viewLifecycleOwner.lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)
            ) {
                activeFolderWatchHandle = UfmApplication.indexingRepository.watchActiveFolder(dirPath)
            }
        } catch (_: Exception) {}
    }

    override fun onResume() {
        super.onResume()
        context?.let { ctx ->
            if (::fileAdapter.isInitialized) {
                fileAdapter.refreshFavorites(ctx)
                val currentIndicatorEnabled = za.kilowatch.ultimatefilemanager.settings.IndexIndicatorPreferenceManager.isEnabled(ctx)
                if (lastIndexIndicatorEnabled != null && lastIndexIndicatorEnabled != currentIndicatorEnabled) {
                    fileAdapter.notifyDataSetChanged()
                }
                lastIndexIndicatorEnabled = currentIndicatorEnabled
                val currentMetadataSnapshot = za.kilowatch.ultimatefilemanager.settings.ListMetadataPreferenceManager.snapshot(ctx)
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
        }
        applyLeftHandedFabSettings()
        applyToolbarIconVisibility()
        updatePasteFab()
        context?.let { ctx ->
            // Prefer the folder-specific viewMode (cached from the last loadDirectory call);
            // fall back to the global ViewModeManager preference only when no override is active.
            val folderState = lastAppliedFolderState
            val effectiveMode = if (folderState?.viewMode != null) folderState.viewMode!! else ViewModeManager.load(ctx)
            val currentSpan = (recyclerFiles.layoutManager as? androidx.recyclerview.widget.GridLayoutManager)?.spanCount
            val targetSpan = if (ViewModeManager.isGrid(effectiveMode)) ViewModeManager.spanCount(ctx, effectiveMode) else 1
            if (fileAdapter.viewMode != effectiveMode || (ViewModeManager.isGrid(effectiveMode) && currentSpan != targetSpan)) {
                applyViewMode(effectiveMode)
            }
            za.kilowatch.ultimatefilemanager.storage.ProtectedFileStagingManager.syncAllPendingAsync(ctx) { syncedCount ->
                if (syncedCount > 0 && isAdded && view != null) {
                    showFeedback(getString(R.string.protected_file_synced_success))
                }
            }
        }
        // Refresh file list on return from child activities (e.g. Settings toggle)
        if (::currentDir.isInitialized && !isSearchActive) {
            loadDirectory(currentDir, preserveSelection = true)
        } else if (isSearchActive) {
            fileAdapter.notifyDataSetChanged()
        }
        context?.let { ctx ->
            try {
                androidx.core.content.ContextCompat.registerReceiver(
                    ctx,
                    folderChangedReceiver,
                    android.content.IntentFilter(za.kilowatch.ultimatefilemanager.sync.advanced.InstantSyncWatcher.ACTION_FOLDER_CHANGED),
                    androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED
                )
            } catch (_: Exception) {}
        }

        // Live index watcher & open-folder auto-refresh (Tabbed & Twin Window)
        if (::currentDir.isInitialized) {
            updateActiveFolderWatch(SafFile.cleanSafPath(currentDir.absolutePath))
        }
        indexChangesJob?.cancel()
        if (UfmApplication.isIndexingRepositoryInitialized()) {
            indexChangesJob = viewLifecycleOwner.lifecycleScope.launch {
                try {
                    UfmApplication.indexingRepository.indexChanges.collect { affectedDirs ->
                        if (isSearchActive || !::currentDir.isInitialized || !isAdded) return@collect
                        val curPath = SafFile.cleanSafPath(currentDir.absolutePath).trimEnd('/')
                        val matches = affectedDirs.any { dir ->
                            val d = dir.trimEnd('/')
                            d == curPath || (curPath.startsWith("$d/") && d.count { it == '/' } <= 3)
                        }
                        if (matches) {
                            indexRefreshDebounceJob?.cancel()
                            indexRefreshDebounceJob = viewLifecycleOwner.lifecycleScope.launch {
                                kotlinx.coroutines.delay(400L)
                                if (isAdded && isResumed && !isSearchActive && ::currentDir.isInitialized) {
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
        context?.let { ctx ->
            try {
                ctx.unregisterReceiver(folderChangedReceiver)
            } catch (_: Exception) {}
            if (::currentDir.isInitialized) {
                val pathStr = SafFile.cleanSafPath(currentDir.absolutePath)
                za.kilowatch.ultimatefilemanager.settings.FavoriteBadgeManager.markFolderSeenByPathAsync(ctx.applicationContext, pathStr)
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        saveCurrentFolderScroll()
        outState.putBundle("KEY_FOLDER_SCROLL_STATES", FolderScrollState.toBundle(folderScrollStates))
        if (pendingFolderIconKeys.isNotEmpty()) {
            outState.putStringArrayList("KEY_PENDING_FOLDER_ICON_KEYS", ArrayList(pendingFolderIconKeys))
            outState.putString("KEY_PENDING_FOLDER_ICON_LABEL", pendingFolderIconLabel)
        }
    }

    fun updateFabPositions() {
        val ctx = context ?: return
        val isToolsVisible = fabTools?.visibility == View.VISIBLE
        val isQuickBarVisible = floatingQuickBar?.visibility == View.VISIBLE
        val isPasteVisible = fabPaste?.visibility == View.VISIBLE

        if (isCompactMode) {
            val fabT = fabTools
            val fabS = fabSelectAll
            val fabP = fabPaste

            fabT?.let { fab ->
                val lp = fab.layoutParams as? androidx.constraintlayout.widget.ConstraintLayout.LayoutParams ?: return@let
                lp.startToStart = androidx.constraintlayout.widget.ConstraintLayout.LayoutParams.PARENT_ID
                lp.endToEnd = androidx.constraintlayout.widget.ConstraintLayout.LayoutParams.PARENT_ID
                lp.startToEnd = androidx.constraintlayout.widget.ConstraintLayout.LayoutParams.UNSET
                lp.bottomToBottom = androidx.constraintlayout.widget.ConstraintLayout.LayoutParams.PARENT_ID
                lp.bottomToTop = androidx.constraintlayout.widget.ConstraintLayout.LayoutParams.UNSET
                fab.layoutParams = lp
            }
            fabP?.let { fab ->
                val lp = fab.layoutParams as? androidx.constraintlayout.widget.ConstraintLayout.LayoutParams ?: return@let
                lp.startToStart = androidx.constraintlayout.widget.ConstraintLayout.LayoutParams.PARENT_ID
                lp.endToEnd = androidx.constraintlayout.widget.ConstraintLayout.LayoutParams.PARENT_ID
                lp.startToEnd = androidx.constraintlayout.widget.ConstraintLayout.LayoutParams.UNSET
                if (isToolsVisible) {
                    lp.bottomToTop = R.id.fabTools
                    lp.bottomToBottom = androidx.constraintlayout.widget.ConstraintLayout.LayoutParams.UNSET
                } else if (isQuickBarVisible) {
                    lp.bottomToTop = R.id.floatingQuickBar
                    lp.bottomToBottom = androidx.constraintlayout.widget.ConstraintLayout.LayoutParams.UNSET
                } else {
                    lp.bottomToBottom = androidx.constraintlayout.widget.ConstraintLayout.LayoutParams.PARENT_ID
                    lp.bottomToTop = androidx.constraintlayout.widget.ConstraintLayout.LayoutParams.UNSET
                }
                fab.layoutParams = lp
            }
            fabS?.let { fab ->
                val lp = fab.layoutParams as? androidx.constraintlayout.widget.ConstraintLayout.LayoutParams ?: return@let
                lp.startToStart = androidx.constraintlayout.widget.ConstraintLayout.LayoutParams.PARENT_ID
                lp.endToEnd = androidx.constraintlayout.widget.ConstraintLayout.LayoutParams.PARENT_ID
                lp.startToEnd = androidx.constraintlayout.widget.ConstraintLayout.LayoutParams.UNSET
                val anchorTop = when {
                    isPasteVisible -> R.id.fabPaste
                    isToolsVisible -> R.id.fabTools
                    else -> 0
                }
                if (anchorTop != 0) {
                    lp.bottomToTop = anchorTop
                    lp.bottomToBottom = androidx.constraintlayout.widget.ConstraintLayout.LayoutParams.UNSET
                } else {
                    lp.bottomToBottom = androidx.constraintlayout.widget.ConstraintLayout.LayoutParams.PARENT_ID
                    lp.bottomToTop = androidx.constraintlayout.widget.ConstraintLayout.LayoutParams.UNSET
                }
                fab.layoutParams = lp
            }
            return
        }

        if (isTwinWindow) {
            val fabS = fabSelectAll
            val fabT = fabTools
            val fabP = fabPaste

            fabS?.let { fab ->
                val lp = fab.layoutParams as? androidx.constraintlayout.widget.ConstraintLayout.LayoutParams ?: return@let
                lp.startToStart = androidx.constraintlayout.widget.ConstraintLayout.LayoutParams.PARENT_ID
                lp.endToStart = R.id.fabTools
                lp.startToEnd = androidx.constraintlayout.widget.ConstraintLayout.LayoutParams.UNSET
                lp.bottomToBottom = androidx.constraintlayout.widget.ConstraintLayout.LayoutParams.PARENT_ID
                lp.bottomToTop = androidx.constraintlayout.widget.ConstraintLayout.LayoutParams.UNSET
                lp.horizontalChainStyle = androidx.constraintlayout.widget.ConstraintLayout.LayoutParams.CHAIN_PACKED
                lp.horizontalBias = 0.5f
                fab.layoutParams = lp
            }
            fabT?.let { fab ->
                val lp = fab.layoutParams as? androidx.constraintlayout.widget.ConstraintLayout.LayoutParams ?: return@let
                lp.startToStart = androidx.constraintlayout.widget.ConstraintLayout.LayoutParams.UNSET
                lp.startToEnd = R.id.fabSelectAll
                lp.endToEnd = androidx.constraintlayout.widget.ConstraintLayout.LayoutParams.PARENT_ID
                lp.bottomToBottom = androidx.constraintlayout.widget.ConstraintLayout.LayoutParams.PARENT_ID
                lp.bottomToTop = androidx.constraintlayout.widget.ConstraintLayout.LayoutParams.UNSET
                fab.layoutParams = lp
            }
            fabP?.let { fab ->
                val lp = fab.layoutParams as? androidx.constraintlayout.widget.ConstraintLayout.LayoutParams ?: return@let
                lp.startToStart = androidx.constraintlayout.widget.ConstraintLayout.LayoutParams.UNSET
                lp.startToEnd = R.id.fabSelectAll
                lp.endToEnd = androidx.constraintlayout.widget.ConstraintLayout.LayoutParams.PARENT_ID
                if (isToolsVisible) {
                    lp.bottomToTop = R.id.fabTools
                    lp.bottomToBottom = androidx.constraintlayout.widget.ConstraintLayout.LayoutParams.UNSET
                } else if (isQuickBarVisible) {
                    lp.bottomToTop = R.id.floatingQuickBar
                    lp.bottomToBottom = androidx.constraintlayout.widget.ConstraintLayout.LayoutParams.UNSET
                } else {
                    lp.bottomToBottom = androidx.constraintlayout.widget.ConstraintLayout.LayoutParams.PARENT_ID
                    lp.bottomToTop = androidx.constraintlayout.widget.ConstraintLayout.LayoutParams.UNSET
                }
                fab.layoutParams = lp
            }
            return
        }

        val isLeftHanded = za.kilowatch.ultimatefilemanager.settings.LeftHandedFabPreferenceManager.isLeftHanded(ctx)
        val isSelectionMode = fileAdapter.isSelectionMode
        val density = resources.displayMetrics.density
        val baseMargin = (16 * density).toInt()
        val selectionLeftMargin = (56 * density).toInt()

        fabTools?.let { fab ->
            val lp = fab.layoutParams as? androidx.constraintlayout.widget.ConstraintLayout.LayoutParams ?: return@let
            lp.startToEnd = androidx.constraintlayout.widget.ConstraintLayout.LayoutParams.UNSET
            lp.bottomToTop = R.id.layoutActionPillsScroll
            lp.bottomToBottom = androidx.constraintlayout.widget.ConstraintLayout.LayoutParams.UNSET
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
            fab.layoutParams = lp
        }

        fabPaste?.let { fab ->
            val lp = fab.layoutParams as? androidx.constraintlayout.widget.ConstraintLayout.LayoutParams ?: return@let
            lp.startToEnd = androidx.constraintlayout.widget.ConstraintLayout.LayoutParams.UNSET
            if (isToolsVisible) {
                lp.bottomToTop = R.id.fabTools
                lp.bottomToBottom = androidx.constraintlayout.widget.ConstraintLayout.LayoutParams.UNSET
            } else if (isQuickBarVisible) {
                lp.bottomToTop = R.id.floatingQuickBar
                lp.bottomToBottom = androidx.constraintlayout.widget.ConstraintLayout.LayoutParams.UNSET
            } else {
                lp.bottomToTop = R.id.layoutActionPillsScroll
                lp.bottomToBottom = androidx.constraintlayout.widget.ConstraintLayout.LayoutParams.UNSET
            }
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
            fab.layoutParams = lp
        }
    }

    private fun applyLeftHandedFabSettings() {
        updateFabPositions()
    }

    private fun applyToolbarIconVisibility() {
        val context = context ?: return
        if (!::btnCopy.isInitialized) return
        
        val pm = za.kilowatch.ultimatefilemanager.settings.ToolbarIconsPreferenceManager
        btnCopy.visibility = if (pm.isIconEnabled(context, pm.KEY_COPY)) View.VISIBLE else View.GONE
        btnMove.visibility = if (pm.isIconEnabled(context, pm.KEY_MOVE)) View.VISIBLE else View.GONE
        btnRename.visibility = if (pm.isIconEnabled(context, pm.KEY_RENAME)) View.VISIBLE else View.GONE
        btnShare?.visibility = if (pm.isIconEnabled(context, pm.KEY_SHARE)) View.VISIBLE else View.GONE
        btnCopyEncrypt?.visibility = if (pm.isIconEnabled(context, pm.KEY_COPY_ENCRYPT)) View.VISIBLE else View.GONE
        btnMoveEncrypt?.visibility = if (pm.isIconEnabled(context, pm.KEY_MOVE_ENCRYPT)) View.VISIBLE else View.GONE
        btnFavorite?.visibility = if (pm.isIconEnabled(context, pm.KEY_FAVORITE)) View.VISIBLE else View.GONE
        btnHide?.visibility = if (pm.isIconEnabled(context, pm.KEY_HIDE)) View.VISIBLE else View.GONE
        btnUnhide?.visibility = if (pm.isIconEnabled(context, pm.KEY_UNHIDE)) View.VISIBLE else View.GONE
        btnProtect?.visibility = if (pm.isIconEnabled(context, pm.KEY_PROTECT)) View.VISIBLE else View.GONE
        btnUnprotect?.visibility = if (pm.isIconEnabled(context, pm.KEY_UNPROTECT)) View.VISIBLE else View.GONE
        btnCompress?.visibility = if (pm.isIconEnabled(context, pm.KEY_COMPRESS)) View.VISIBLE else View.GONE
        btnImageCompress?.visibility = View.GONE
        btnSelectAll.visibility = if (pm.isIconEnabled(context, pm.KEY_SELECT_ALL)) View.VISIBLE else View.GONE
        btnDelete.visibility = if (pm.isIconEnabled(context, pm.KEY_DELETE)) View.VISIBLE else View.GONE

        val isIndexed = UfmApplication.indexingRepository.isStorageFullyIndexed(storageId)
        view?.findViewById<View>(R.id.btnRefreshIndex)?.visibility = if (isIndexed) View.VISIBLE else View.GONE
    }

    @android.annotation.SuppressLint("InvalidSetHasFixedSize")
    private fun setupViews(view: View) {
        recyclerFiles = view.findViewById(R.id.recyclerFiles)
        layoutEmpty = view.findViewById(R.id.layoutEmpty)
        lottieEmptyFolder = null
        layoutSelectionBar = view.findViewById(R.id.layoutSelectionBar)
        tvHeaderLayout = view.findViewById(R.id.headerLayout)
        layoutPrimaryActions = view.findViewById(R.id.layoutPrimaryActions)
        btnMoreActions = view.findViewById(R.id.btnMoreActions)
        if (isTv && isTwinWindow) {
            val padPx = (12 * resources.displayMetrics.density).toInt()
            layoutSelectionBar.setPadding(padPx, layoutSelectionBar.paddingTop, padPx, layoutSelectionBar.paddingBottom)
        }
        layoutActionPills = view.findViewById(R.id.layoutActionPillsScroll)
        txtSelectionCount = view.findViewById(R.id.txtSelectionCount)
        btnCloseSelection = view.findViewById(R.id.btnCloseSelection)
        btnSelectAll = view.findViewById(R.id.btnSelectAll)
        btnDelete = view.findViewById(R.id.btnDelete)
        btnCopy = view.findViewById(R.id.btnCopy)
        btnMove = view.findViewById(R.id.btnMove)
        btnRename = view.findViewById(R.id.btnRename)
        btnShare = view.findViewById(R.id.btnShare)
        btnFavorite = view.findViewById(R.id.btnFavorite)
        btnCopyEncrypt = view.findViewById(R.id.btnCopyEncrypt)
        btnMoveEncrypt = view.findViewById(R.id.btnMoveEncrypt)
        btnChecksum = view.findViewById(R.id.btnChecksum)

        btnHide = view.findViewById(R.id.btnHide)
        btnUnhide = view.findViewById(R.id.btnUnhide)
        btnProtect = view.findViewById(R.id.btnProtect)
        btnUnprotect = view.findViewById(R.id.btnUnprotect)
        btnCompress = view.findViewById(R.id.btnCompress)
        btnExtract = view.findViewById(R.id.btnExtract)
        btnImageCompress = view.findViewById(R.id.btnImageCompress)
        fabPaste = view.findViewById(R.id.fabPaste)
        fabTools = view.findViewById(R.id.fabTools)
        floatingQuickBar = view.findViewById(R.id.floatingQuickBar)
        floatingQuickBar?.attachToScrollable(recyclerFiles)
        floatingQuickBar?.setOnActionClickListener { actionId ->
            handleQuickActionClick(actionId)
        }
        fabSelectAll = view.findViewById(R.id.fabSelectAll)
        fabSelectAll?.setOnClickListener {
            if (fileAdapter.isAllSelected()) fileAdapter.deselectAll() else fileAdapter.selectAll()
        }
        
        btnSearchToggle = view.findViewById(R.id.btnSearchToggle)
        btnSearchToggle?.setImageResource(R.drawable.ic_search)
        if (isTv) {
            btnSearchToggle?.imageTintList = android.content.res.ColorStateList.valueOf(ColorblindPalette.denied(requireContext()))
        }
        layoutSearchRow = view.findViewById(R.id.layoutSearchRow)
        edtSearch = view.findViewById(R.id.edtSearch)
        btnSearchClear = view.findViewById(R.id.btnSearchClear)

        val btnBack = view.findViewById<ImageView>(R.id.btnTvBack)
        // In twin-window mode: hide the decorative pipe dividers on BOTH rows
        // Row 1: the | between back button and the rest of the header
        // Row 2 (options row): the spacer + | that align with the back button width
        if (isTwinWindow) {
            view.findViewById<View>(R.id.divider_back)?.visibility = View.GONE
            view.findViewById<View>(R.id.spacerOptions)?.visibility = View.GONE
            view.findViewById<View>(R.id.dividerOptions)?.visibility = View.GONE
        }
        if (hideBack) {
            btnBack?.visibility = View.GONE
            (btnBack?.parent as? android.widget.FrameLayout)?.visibility = View.GONE
            view.findViewById<View>(R.id.spacerHeaderFlex)?.visibility = View.GONE
        } else {
            btnBack?.visibility = View.VISIBLE
            (btnBack?.parent as? android.widget.FrameLayout)?.visibility = View.VISIBLE
            btnBack?.setOnClickListener { navigateBack() }
        }

        if (activity is za.kilowatch.ultimatefilemanager.tabs.TabbedBrowserActivity) {
            view.findViewById<View>(R.id.headerLayout)?.visibility = View.GONE
            view.findViewById<View>(R.id.layoutSearchRow)?.visibility = View.GONE
        }

        // Apps-switch button: visible only when onSwitchToApps callback is wired (left local pane)
        val btnAppsSwitch = view.findViewById<ImageView?>(R.id.btnAppsSwitch)
        if (onSwitchToApps != null) {
            btnAppsSwitch?.visibility = View.VISIBLE
            btnAppsSwitch?.setOnClickListener { onSwitchToApps?.invoke() }
        } else {
            btnAppsSwitch?.visibility = View.GONE
        }

        // Close Twin Window button: visible only in twin window mode
        val btnCloseTwin = view.findViewById<ImageView>(R.id.btnCloseTwin)
        if (btnCloseTwin != null) {
            btnCloseTwin.visibility = if (isTwinWindow) View.VISIBLE else View.GONE
            btnCloseTwin.setOnClickListener { onCloseTwinWindow?.invoke() }
        }

        if (isTv && isTwinWindow) {
            za.kilowatch.ultimatefilemanager.ui.TvTwinHeaderHelper.applyCompactHeader(
                rootView = view,
                titleId = R.id.txtTvTitle,
                subtitleId = R.id.txtTvSubtitle,
                backId = R.id.btnTvBack,
                R.id.btnTvBack, R.id.btnSort, R.id.btnViewToggle, R.id.btnCreateNew,
                R.id.btnDrivePicker, R.id.btnSearchToggle, R.id.btnCloseTwin,
                R.id.btnAppsSwitch, R.id.btnRefreshIndex
            )
        }

        view.findViewById<ImageView>(R.id.btnCreateNew)?.setOnClickListener { showCreateNewMenu() }
        view.findViewById<ImageView>(R.id.btnRefreshIndex)?.setOnClickListener { triggerReindex() }
        view.findViewById<View>(R.id.btnDrivePicker)?.setOnClickListener { 
            if (isTwinWindow) {
                onStoragePickerRequested?.invoke()
            } else {
                showDrivePicker() 
            }
        }

        // Action Pills
        view.findViewById<View>(R.id.btnPillSelectAll)?.setOnClickListener {
            if (fileAdapter.isAllSelected()) fileAdapter.deselectAll() else fileAdapter.selectAll()
        }
        view.findViewById<View>(R.id.btnPillCopy)?.setOnClickListener {
            val selected = fileAdapter.getSelectedFiles()
            if (selected.isNotEmpty()) {
                if (isTwinWindow) {
                    onActionRequested?.invoke("copy")
                } else {
                    (activity as? FileOperationsListener)?.onCopyRequested(this, selected)
                }
                fileAdapter.exitSelectionMode()
            }
        }
        view.findViewById<View>(R.id.btnPillMove)?.setOnClickListener {
            val selected = fileAdapter.getSelectedFiles()
            if (selected.isNotEmpty()) {
                if (isTwinWindow) {
                    onActionRequested?.invoke("move")
                } else {
                    (activity as? FileOperationsListener)?.onMoveRequested(this, selected)
                }
                fileAdapter.exitSelectionMode()
            }
        }
        view.findViewById<View>(R.id.btnPillDelete)?.setOnClickListener {
            val selected = fileAdapter.getSelectedFiles()
            if (selected.isNotEmpty()) {
                if (isTwinWindow) {
                    onActionRequested?.invoke("delete")
                } else {
                    (activity as? FileOperationsListener)?.onDeleteRequested(this, selected)
                }
                fileAdapter.exitSelectionMode()
            }
        }
        
        btnViewToggle = view.findViewById(R.id.btnViewToggle)
        btnSort = view.findViewById(R.id.btnSort)
        btnOptionsToggle = view.findViewById(R.id.btnOptionsToggle)
        layoutOptionsRow = view.findViewById(R.id.layoutOptionsRow)

        btnOptionsToggle?.visibility = View.GONE
        layoutOptionsRow?.visibility = View.GONE
        
        btnSearchToggle?.setOnClickListener { toggleSearch() }
        btnSearchClear?.setOnClickListener { edtSearch?.setText("") }
        
        edtSearch?.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) {
                val query = s?.toString()?.trim() ?: ""
                btnSearchClear?.visibility = if (query.isNotEmpty()) View.VISIBLE else View.GONE
                
                searchJob?.cancel()
                searchJob = lifecycleScope.launch {
                    kotlinx.coroutines.delay(500)
                    performSearch(query)
                }
            }
        })
        
        edtSearch?.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH) {
                val query = edtSearch?.text?.toString()?.trim() ?: ""
                performSearch(query)
                true
            } else false
        }

        if (isTwinWindow) {
            // In twin window, we normally hide these, but with the new row and toggle, 
            // we'll follow the gear icon's state by default.
            // If the user wants them hidden in Twin window ALWAYS, we could force it here.
            // But let's allow the toggle to work.
        } else {
            // Already handled in layoutOptionsRow visibility
        }

        if (!isTv) {
            btnViewToggle?.setOnClickListener {
                ViewModeManager.showSelectionDialog(requireContext(), fileAdapter.viewMode) { selectedMode ->
                    val folderKey = SortFilterPreferenceManager.folderKey(currentDir.absolutePath)
                    if (SortFilterPreferenceManager.hasFolderOverride(requireContext(), currentDir.absolutePath)) {
                        lifecycleScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                            val state = SortFilterPreferenceManager.loadForPath(requireContext(), currentDir.absolutePath)
                            if (state != null) {
                                SortFilterPreferenceManager.saveFolderSpecific(
                                    requireContext(), folderKey, currentDir.absolutePath,
                                    state.copy(viewMode = selectedMode), isNetwork = false
                                )
                            }
                        }
                    } else {
                        ViewModeManager.save(requireContext(), selectedMode)
                    }
                    applyViewMode(selectedMode)
                }
            }
        }
        btnSort?.setOnClickListener { showSortFilterSheet() }

        fileAdapter = FileAdapter(
            isTv = isTv,
            isCompact = isCompactMode,
            onItemClick = { file, transitionView ->
                if (file.isDirectory) {
                    saveCurrentFolderScroll(targetChildPath = file.absolutePath)
                    folderScrollStates.remove(file.absolutePath)
                    loadDirectory(file)
                } else {
                    openFile(file, transitionView)
                }
            },
            onSelectionChanged = { count ->
                updateSelectionBar(count)
            }
        )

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

        if (!isTv) {
        keyboardShortcutHandler = KeyboardShortcutHandler(requireActivity(), object : KeyboardShortcutHandler.KeyboardActionListener {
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
                if (selected.isNotEmpty()) {
                    if (isTwinWindow) {
                        onActionRequested?.invoke("copy")
                    } else {
                        (activity as? FileOperationsListener)?.onCopyRequested(this@FileBrowserFragment, selected)
                    }
                }
            }

            override fun onCut() {
                val selected = fileAdapter.getSelectedFiles().ifEmpty {
                    fileAdapter.focusedPath?.let { listOf(File(it)) } ?: emptyList()
                }
                if (selected.isNotEmpty()) {
                    if (isTwinWindow) {
                        onActionRequested?.invoke("move")
                    } else {
                        (activity as? FileOperationsListener)?.onMoveRequested(this@FileBrowserFragment, selected)
                    }
                }
            }

            override fun onPaste() {
                if (isTwinWindow) {
                    onActionRequested?.invoke("paste")
                }
            }

            override fun onDelete() {
                val selected = fileAdapter.getSelectedFiles().ifEmpty {
                    fileAdapter.focusedPath?.let { listOf(File(it)) } ?: emptyList()
                }
                if (selected.isNotEmpty()) {
                    if (isTwinWindow) {
                        onActionRequested?.invoke("delete")
                    } else {
                        (activity as? FileOperationsListener)?.onDeleteRequested(this@FileBrowserFragment, selected)
                    }
                }
            }

            override fun onRename() {
                onActionRequested?.invoke("rename")
            }

            override fun onNewFolder() {
                onActionRequested?.invoke("new_folder")
            }

            override fun onSearch() {
                toggleSearch()
            }

            override fun onToggleHidden() {
                za.kilowatch.ultimatefilemanager.settings.HiddenFilesManager.isShowHiddenFilesEnabled =
                    !za.kilowatch.ultimatefilemanager.settings.HiddenFilesManager.isShowHiddenFilesEnabled
                loadDirectory(currentDir)
            }

            override fun onRefresh() {
                refresh()
            }

            override fun onCheatsheet() {
                activity?.let { KeyboardShortcutDialog.show(it) }
            }

            override fun onEscape() {
                if (fileAdapter.isSelectionMode) {
                    fileAdapter.exitSelectionMode()
                }
            }
        })
        }

        val initialMode = ViewModeManager.load(requireContext())
        applyViewMode(initialMode)

        // TV: intercept DPAD_CENTER long-press at the RecyclerView level.
        // Individual item setOnLongClickListener / setOnKeyListener are unreliable on TV
        // because the RecyclerView may never forward the raw key events to the focused child.
        // Listening here is guaranteed — the RecyclerView always receives key events.
        if (isTv) {
            val tvLongPressHandler = Handler(Looper.getMainLooper())
            var tvLongPressRunnable: Runnable? = null

            recyclerFiles.setOnKeyListener { _, keyCode, event ->
                if (keyCode in listOf(KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT)) {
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
                    false
                } else if (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER) {
                    when (event.action) {
                        KeyEvent.ACTION_DOWN -> {
                            if (event.repeatCount == 0) {
                                val ctx = context ?: return@setOnKeyListener false
                                val durationMs = za.kilowatch.ultimatefilemanager.settings.LongPressDurationManager
                                    .loadDurationMs(ctx)
                                tvLongPressRunnable = Runnable {
                                    // Null self out first — ACTION_UP checks this to decide
                                    // whether to consume the event and block the follow-up click.
                                    tvLongPressRunnable = null
                                    // Find the currently focused child in the RecyclerView
                                    val focusedChild = recyclerFiles.focusedChild ?: return@Runnable
                                    val position = recyclerFiles.getChildAdapterPosition(focusedChild)
                                    if (position == RecyclerView.NO_ID.toInt()) return@Runnable
                                    focusedChild.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                                    fileAdapter.enterSelectionModeAt(position)
                                }
                                tvLongPressHandler.postDelayed(tvLongPressRunnable!!, durationMs)
                            }
                            false // don't consume: short press still navigates/clicks normally
                        }
                        KeyEvent.ACTION_UP -> {
                            if (tvLongPressRunnable != null) {
                                // Short press — timer hasn't fired: cancel it, let click through
                                tvLongPressHandler.removeCallbacks(tvLongPressRunnable!!)
                                tvLongPressRunnable = null
                                false
                            } else {
                                // Long press already fired — consume ACTION_UP to block
                                // the follow-up click that would toggle selection back off.
                                true
                            }
                        }
                        else -> false
                    }
                } else false
            }
        }

        // Selection actions
        btnCloseSelection.setOnClickListener { fileAdapter.exitSelectionMode() }
        btnSelectAll.setOnClickListener {
            if (fileAdapter.isAllSelected()) fileAdapter.deselectAll() else fileAdapter.selectAll()
        }
        
        btnDelete.setOnClickListener {
            if (isTwinWindow) {
                onActionRequested?.invoke("delete")
                fileAdapter.exitSelectionMode()
            } else {
                (activity as? FileOperationsListener)?.onDeleteRequested(this, fileAdapter.getSelectedFiles())
            }
        }
        btnCopy.setOnClickListener {
            if (isTwinWindow) {
                onActionRequested?.invoke("copy")
                fileAdapter.exitSelectionMode()
            } else {
                (activity as? FileOperationsListener)?.onCopyRequested(this, fileAdapter.getSelectedFiles())
            }
        }
        btnMove.setOnClickListener {
            if (isTwinWindow) {
                onActionRequested?.invoke("move")
                fileAdapter.exitSelectionMode()
            } else {
                (activity as? FileOperationsListener)?.onMoveRequested(this, fileAdapter.getSelectedFiles())
            }
        }
        btnRename.setOnClickListener {
            val selected = fileAdapter.getSelectedFiles()
            if (selected.isEmpty()) return@setOnClickListener
            if (selected.size == 1) {
                showRenameDialog(selected.first())
            } else if (!DeviceUtils.isTvDevice(requireContext())) {
                val items = selected.map { BatchRenameItem.fromLocalFile(it) }
                val dialog = BatchRenameDialogFragment.newInstance(items)
                dialog.setOnCompleteListener { _, _, renamedMap ->
                    onBatchRenameCompleted(renamedMap)
                }
                dialog.show(parentFragmentManager, BatchRenameDialogFragment.TAG)
            }
        }
        btnMoreActions?.setOnClickListener {
            toggleTvSelectionDrawer()
        }
        btnShare?.setOnClickListener { shareFiles(fileAdapter.getSelectedFiles()) }

        btnChecksum?.setOnClickListener {
            val files = fileAdapter.getSelectedFiles().filter { !it.isDirectory }
            if (files.isNotEmpty()) {
                fileAdapter.exitSelectionMode()
                val sources = files.map { za.kilowatch.ultimatefilemanager.checksum.LocalFileSource(it) }
                za.kilowatch.ultimatefilemanager.checksum.ChecksumDialogFragment.newInstance(sources)
                    .show(parentFragmentManager, za.kilowatch.ultimatefilemanager.checksum.ChecksumDialogFragment.TAG)
            }
        }


        btnImageCompress?.setOnClickListener {
            val selected = fileAdapter.getSelectedFiles()
            if (selected.isNotEmpty()) {
                startActivity(android.content.Intent(requireContext(), za.kilowatch.ultimatefilemanager.viewer.ImageCompressActivity::class.java).apply {
                    putStringArrayListExtra(
                        za.kilowatch.ultimatefilemanager.viewer.ImageCompressActivity.EXTRA_FILE_PATHS,
                        java.util.ArrayList(selected.map { it.absolutePath })
                    )
                })
            }
        }

        btnProtect?.setOnClickListener {
            val selected = fileAdapter.getSelectedFiles()
            if (selected.isNotEmpty()) {
                lifecycleScope.launch(Dispatchers.IO) {
                    for (file in selected) {
                        za.kilowatch.ultimatefilemanager.settings.ProtectedFilesManager.setProtected(requireContext(), file.absolutePath, protected = true)
                    }
                    withContext(Dispatchers.Main) {
                        fileAdapter.exitSelectionMode()
                        loadDirectory(currentDir)
                        android.widget.Toast.makeText(requireContext(), getString(R.string.toast_protected_success, selected.size), android.widget.Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }

        btnUnprotect?.setOnClickListener {
            val selected = fileAdapter.getSelectedFiles()
            if (selected.isNotEmpty()) {
                lifecycleScope.launch(Dispatchers.IO) {
                    for (file in selected) {
                        za.kilowatch.ultimatefilemanager.settings.ProtectedFilesManager.setProtected(requireContext(), file.absolutePath, protected = false)
                    }
                    withContext(Dispatchers.Main) {
                        fileAdapter.exitSelectionMode()
                        loadDirectory(currentDir)
                        android.widget.Toast.makeText(requireContext(), getString(R.string.toast_unprotected_success, selected.size), android.widget.Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }

        
        btnExtract?.setOnClickListener {
            val selected = fileAdapter.getSelectedFiles()
            if (selected.isNotEmpty()) {
                performExtractHere(selected)
            }
        }

        fabPaste?.setOnClickListener {
            val ctx = context ?: return@setOnClickListener
            val isSpecialLocal = currentDir is SafFile || currentDir is RootFile ||
                SafTreeManager.isSafPath(currentDir.absolutePath) ||
                RootShellWrapper.isRootPath(currentDir.absolutePath) ||
                ShizukuShellWrapper.canUseShizukuForPath(currentDir.absolutePath)
            if (!isSpecialLocal) {
                val access = za.kilowatch.ultimatefilemanager.network.DestinationWritabilityChecker.checkLocal(currentDir)
                if (access.isKnownReadOnly) {
                    za.kilowatch.ultimatefilemanager.ui.ReadOnlyDialogHelper.showReadOnlyDialog(ctx, null, access)
                    return@setOnClickListener
                }
            }
            val act = activity
            if (act is TwinWindowActivity) {
                act.onPasteRequested(this)
            } else {
                (act as? FileOperationsListener)?.onPasteRequested(this, currentDir)
            }
        }

        fabProperties?.setOnClickListener {
            val selected = fileAdapter.getSelectedFiles()
            if (selected.isNotEmpty()) {
                val sheet = FilePropertiesBottomSheet.newInstanceForLocalFiles(selected)
                sheet.show(parentFragmentManager, FilePropertiesBottomSheet.TAG)
            }
        }

        fabTools?.setOnClickListener {
            val selected = fileAdapter.getSelectedFiles()
            if (selected.isEmpty()) return@setOnClickListener
            val context = context ?: return@setOnClickListener
            val pm = za.kilowatch.ultimatefilemanager.settings.ToolbarIconsPreferenceManager
            val displayList = pm.filterItemsForBottomSheet(context, buildSelectionToolActions(forTv = false))
            if (displayList.isNotEmpty()) {
                val title = getString(R.string.action_tools)
                val subtitle = getString(R.string.selection_count, selected.size)
                val sheet = FileToolsBottomSheet.newInstance(displayList, title, subtitle)
                sheet.show(parentFragmentManager, FileToolsBottomSheet.TAG)
            }
        }

        if (isTv) setupTvFocus(view)
    }

    private fun buildSelectionToolActions(forTv: Boolean): List<FileToolsBottomSheet.ActionItem> {
        val selected = fileAdapter.getSelectedFiles()
        val count = selected.size
        if (count == 0) return emptyList()
        val context = context ?: return emptyList()

        val list = mutableListOf<FileToolsBottomSheet.ActionItem>()
        val pm = za.kilowatch.ultimatefilemanager.settings.ToolbarIconsPreferenceManager

        // 0. Invert Selection
        if (pm.isIconEnabled(context, pm.KEY_INVERT_SELECTION)) {
            list.add(FileToolsBottomSheet.ActionItem("invert_selection", getString(R.string.action_invert_selection), R.drawable.ic_invert_selection, "toolbar_invert_selection") {
                fileAdapter.invertSelection()
            })
        }

        // 1. Copy
        if (pm.isIconEnabled(context, pm.KEY_COPY)) {
            list.add(FileToolsBottomSheet.ActionItem("copy", getString(R.string.action_copy), R.drawable.ic_copy, "toolbar_copy") {
                if (isTwinWindow) {
                    onActionRequested?.invoke("copy")
                } else {
                    (activity as? FileOperationsListener)?.onCopyRequested(this@FileBrowserFragment, selected)
                }
                fileAdapter.exitSelectionMode()
            })
        }

        // 2. Move (Cut)
        if (pm.isIconEnabled(context, pm.KEY_MOVE)) {
            list.add(FileToolsBottomSheet.ActionItem("move", getString(R.string.action_move), R.drawable.ic_move, "toolbar_move") {
                if (isTwinWindow) {
                    onActionRequested?.invoke("move")
                } else {
                    (activity as? FileOperationsListener)?.onMoveRequested(this@FileBrowserFragment, selected)
                }
                fileAdapter.exitSelectionMode()
            })
        }

        // Delete
        if (pm.isIconEnabled(context, pm.KEY_DELETE)) {
            list.add(FileToolsBottomSheet.ActionItem("delete", getString(R.string.action_delete), R.drawable.ic_delete, "toolbar_delete") {
                if (isTwinWindow) {
                    onActionRequested?.invoke("delete")
                } else {
                    (activity as? FileOperationsListener)?.onDeleteRequested(this@FileBrowserFragment, selected)
                }
                fileAdapter.exitSelectionMode()
            })
        }

        // 3. Rename (strictly single-item on TV; Batch Rename on mobile only)
        if (pm.isIconEnabled(context, pm.KEY_RENAME) && (!forTv || count == 1)) {
            list.add(FileToolsBottomSheet.ActionItem("rename", getString(R.string.action_rename), R.drawable.ic_edit, "toolbar_rename") {
                if (selected.size == 1) {
                    showRenameDialog(selected.first())
                } else if (!forTv) {
                    val items = selected.map { BatchRenameItem.fromLocalFile(it) }
                    val dialog = BatchRenameDialogFragment.newInstance(items)
                    dialog.setOnCompleteListener { _, _, renamedMap ->
                        onBatchRenameCompleted(renamedMap)
                    }
                    dialog.show(parentFragmentManager, BatchRenameDialogFragment.TAG)
                }
            })
        }

            // Upload to Other Storage
            if (pm.isIconEnabled(context, pm.KEY_UPLOAD_OTHER_STORAGE)) {
                list.add(FileToolsBottomSheet.ActionItem("upload_other_storage", getString(R.string.action_upload_other_storage), R.drawable.ic_cloud, "toolbar_upload_other_storage") {
                    fileAdapter.exitSelectionMode()
                    val mounted = DocumentProviderRepository.getMountedProviders(context)
                    showSelectMountedProviderForExportDialog(selected, mounted)
                })
            }

            // 4. Share
            if (pm.isIconEnabled(context, pm.KEY_SHARE)) {
                val shareable = selected.filter { it.isFile }
                if (shareable.isNotEmpty()) {
                    list.add(FileToolsBottomSheet.ActionItem("share", getString(R.string.action_share), R.drawable.ic_share, "toolbar_share") {
                        shareFiles(shareable)
                    })
                }
            }

            // 4a. Open With
            if (count == 1 && selected.first().isFile && pm.isIconEnabled(context, pm.KEY_OPEN_WITH)) {
                list.add(FileToolsBottomSheet.ActionItem("open_with", getString(R.string.toolbar_open_with), R.drawable.ic_apps, "toolbar_open_with") {
                    FileViewerRouter.showOpenWithDialog(requireActivity(), selected.first(), isNetwork = false)
                })
            }

            // 4b. Open As
            if (count == 1 && selected.first().isFile && pm.isIconEnabled(context, pm.KEY_OPEN_AS)) {
                list.add(FileToolsBottomSheet.ActionItem("open_as", getString(R.string.toolbar_open_as), R.drawable.ic_apps, "toolbar_open_as") {
                    OpenAsBottomSheet.newInstance(selected.first().absolutePath, selected.first().name, false)
                        .show(parentFragmentManager, OpenAsBottomSheet.TAG)
                })
            }

            // 5. Favorite
            if (count == 1 && pm.isIconEnabled(context, pm.KEY_FAVORITE)) {
                list.add(FileToolsBottomSheet.ActionItem("favorite", getString(R.string.action_favorite), R.drawable.ic_star, "toolbar_favorite") {
                    showFavoriteDialog(selected.first())
                })
            }

            // 6. Compress
            if (pm.isIconEnabled(context, pm.KEY_COMPRESS)) {
                list.add(FileToolsBottomSheet.ActionItem("compress", getString(R.string.action_compress), R.drawable.ic_compress, "toolbar_compress") {
                    showArchiveOptions(selected)
                })
            }

            // Add to Existing Archive
            list.add(FileToolsBottomSheet.ActionItem("add_to_existing_archive", getString(R.string.action_add_to_existing_archive), R.drawable.ic_compress, "toolbar_add_to_archive") {
                showAddToExistingArchive(selected)
            })

            // Paste into this Archive
            if (count == 1 && za.kilowatch.ultimatefilemanager.archive.ArchiveManager.isWritableArchive(selected.first()) && FileClipboard.hasItems()) {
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
            val hasArchiveSelected = selected.any { za.kilowatch.ultimatefilemanager.archive.ArchiveManager.isSupportedArchive(it) }
            if (hasArchiveSelected && pm.isIconEnabled(context, pm.KEY_EXTRACT)) {
                list.add(FileToolsBottomSheet.ActionItem("extract_here", getString(R.string.action_extract_here), R.drawable.ic_extract, "toolbar_extract") {
                    performExtractHere(selected)
                })
            }

            // 7. Compress Image
            val allImages = selected.isNotEmpty() && selected.all {
                it.extension.lowercase() in za.kilowatch.ultimatefilemanager.viewer.FileViewerRouter.IMAGE_EXTENSIONS
            }
            if (allImages && pm.isIconEnabled(context, pm.KEY_IMAGE_COMPRESS)) {
                list.add(FileToolsBottomSheet.ActionItem("image_compress", getString(R.string.action_compress_image), R.drawable.ic_compress_image, "toolbar_image_compress") {
                    startActivity(android.content.Intent(requireContext(), za.kilowatch.ultimatefilemanager.viewer.ImageCompressActivity::class.java).apply {
                        putStringArrayListExtra(
                            za.kilowatch.ultimatefilemanager.viewer.ImageCompressActivity.EXTRA_FILE_PATHS,
                            java.util.ArrayList(selected.map { it.absolutePath })
                        )
                    })
                })
            }

            // Create GIF (Requires 2+ images)
            val canCreateGif = selected.size >= 2 && allImages
            if (canCreateGif && pm.isIconEnabled(requireContext(), pm.KEY_CREATE_GIF)) {
                list.add(FileToolsBottomSheet.ActionItem("create_gif", getString(R.string.action_create_gif), R.drawable.ic_gif, "toolbar_create_gif") {
                    startActivity(android.content.Intent(requireContext(), za.kilowatch.ultimatefilemanager.viewer.GifCreatorActivity::class.java).apply {
                        putStringArrayListExtra(
                            za.kilowatch.ultimatefilemanager.viewer.GifCreatorActivity.EXTRA_FILE_PATHS,
                            java.util.ArrayList(selected.map { it.absolutePath })
                        )
                    })
                })
            }

            // Extract Subtitles from Video
            if (count == 1 && selected.first().isFile && FileViewerRouter.isVideo(selected.first().extension) &&
                za.kilowatch.ultimatefilemanager.media.FFmpegMediaHelper.isAvailable() &&
                pm.isIconEnabled(context, pm.KEY_EXTRACT_SUBTITLES)) {
                list.add(FileToolsBottomSheet.ActionItem("extract_subtitles", getString(R.string.toolbar_extract_subtitles), R.drawable.ic_subtitles, "toolbar_extract_subtitles") {
                    extractSubtitlesFromVideo(selected.first())
                })
            }

            // Extract Audio from Video
            if (count == 1 && selected.first().isFile && FileViewerRouter.isVideo(selected.first().extension) &&
                za.kilowatch.ultimatefilemanager.media.FFmpegMediaHelper.isAvailable() &&
                pm.isIconEnabled(context, pm.KEY_EXTRACT_AUDIO)) {
                list.add(FileToolsBottomSheet.ActionItem("extract_audio", getString(R.string.toolbar_extract_audio), R.drawable.ic_audio_track, "toolbar_extract_audio") {
                    extractAudioFromVideo(selected.first())
                })
            }

            // Convert Video to MP4
            if (count == 1 && selected.first().isFile && FileViewerRouter.isVideo(selected.first().extension) &&
                za.kilowatch.ultimatefilemanager.media.FFmpegMediaHelper.isAvailable() &&
                pm.isIconEnabled(context, pm.KEY_CONVERT_TO_MP4)) {
                list.add(FileToolsBottomSheet.ActionItem("convert_to_mp4", getString(R.string.toolbar_convert_to_mp4), R.drawable.ic_convert_video, "toolbar_convert_to_mp4") {
                    convertVideoToMp4(selected.first())
                })
            }

            // Photo EXIF Cleaner & Renamer (Mobile Only)
            if (allImages && !za.kilowatch.ultimatefilemanager.util.DeviceUtils.isTvDevice(requireContext()) && pm.isIconEnabled(context, pm.KEY_EXIF_TOOLS)) {
                list.add(FileToolsBottomSheet.ActionItem("exif_tools", getString(R.string.action_exif_cleaner_renamer), R.drawable.ic_exif_cleaner, "toolbar_exif_cleaner") {
                    startActivity(android.content.Intent(requireContext(), za.kilowatch.ultimatefilemanager.viewer.ExifToolsActivity::class.java).apply {
                        putStringArrayListExtra(
                            za.kilowatch.ultimatefilemanager.viewer.ExifToolsActivity.EXTRA_FILE_PATHS,
                            java.util.ArrayList(selected.map { it.absolutePath })
                        )
                    })
                })
            }

            // Tools Hub (PDF, Image, Video & Audio Suite — self-contained, no Activity cast)
            if (pm.isIconEnabled(context, pm.KEY_TOOLS_HUB)) {
                list.add(FileToolsBottomSheet.ActionItem("tools_hub", getString(R.string.tools_hub_title), R.drawable.ic_tools_hub, "toolbar_tools_hub") {
                    val paths = java.util.ArrayList(selected.filter { it.isFile }.map { it.absolutePath })
                    exitSelectionMode()
                    startActivity(android.content.Intent(requireContext(), za.kilowatch.ultimatefilemanager.tools.hub.ToolsHubActivity::class.java).apply {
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
            if (isSingleImage && !DeviceUtils.isTvDevice(requireContext())) {
                val imageFile = selected.first()

                // Set Home Wallpaper
                if (pm.isIconEnabled(context, pm.KEY_SET_HOME_WALLPAPER)) {
                    list.add(FileToolsBottomSheet.ActionItem("set_home_wallpaper", getString(R.string.action_set_home_wallpaper), R.drawable.ic_wallpaper_home, "toolbar_set_home_wallpaper") {
                        za.kilowatch.ultimatefilemanager.util.WallpaperHelper.showConfirmDialog(
                            requireContext(),
                            imageFile.name,
                            android.app.WallpaperManager.FLAG_SYSTEM
                        ) {
                            lifecycleScope.launch(Dispatchers.IO) {
                                val success = za.kilowatch.ultimatefilemanager.util.WallpaperHelper.setWallpaper(
                                    requireContext(),
                                    imageFile,
                                    android.app.WallpaperManager.FLAG_SYSTEM
                                )
                                withContext(Dispatchers.Main) {
                                    fileAdapter.exitSelectionMode()
                                    val msg = if (success) getString(R.string.toast_wallpaper_set_home_success) else getString(R.string.toast_wallpaper_set_failed)
                                    android.widget.Toast.makeText(requireContext(), msg, android.widget.Toast.LENGTH_SHORT).show()
                                }
                            }
                        }
                    })
                }

                // Set Lock Wallpaper
                if (pm.isIconEnabled(context, pm.KEY_SET_LOCK_WALLPAPER)) {
                    list.add(FileToolsBottomSheet.ActionItem("set_lock_wallpaper", getString(R.string.action_set_lock_wallpaper), R.drawable.ic_wallpaper_lock, "toolbar_set_lock_wallpaper") {
                        za.kilowatch.ultimatefilemanager.util.WallpaperHelper.showConfirmDialog(
                            requireContext(),
                            imageFile.name,
                            android.app.WallpaperManager.FLAG_LOCK
                        ) {
                            lifecycleScope.launch(Dispatchers.IO) {
                                val success = za.kilowatch.ultimatefilemanager.util.WallpaperHelper.setWallpaper(
                                    requireContext(),
                                    imageFile,
                                    android.app.WallpaperManager.FLAG_LOCK
                                )
                                withContext(Dispatchers.Main) {
                                    fileAdapter.exitSelectionMode()
                                    val msg = if (success) getString(R.string.toast_wallpaper_set_lock_success) else getString(R.string.toast_wallpaper_set_failed)
                                    android.widget.Toast.makeText(requireContext(), msg, android.widget.Toast.LENGTH_SHORT).show()
                                }
                            }
                        }
                    })
                }
            }

            // Audio → System Sound (single audio file, mobile only)
            val isSingleAudio = count == 1 && selected.first().isFile &&
                za.kilowatch.ultimatefilemanager.viewer.FileViewerRouter.isAudio(selected.first().extension)
            if (isSingleAudio && !DeviceUtils.isTvDevice(requireContext())) {
                val audioFile = selected.first()

                // Set Ringtone
                if (pm.isIconEnabled(context, pm.KEY_SET_RINGTONE)) {
                    list.add(FileToolsBottomSheet.ActionItem("set_ringtone", getString(R.string.action_set_ringtone), R.drawable.ic_ringtone, "toolbar_set_ringtone") {
                        za.kilowatch.ultimatefilemanager.util.RingtoneHelper.showConfirmDialog(
                            requireContext(),
                            audioFile.name,
                            android.media.RingtoneManager.TYPE_RINGTONE
                        ) {
                            if (!za.kilowatch.ultimatefilemanager.util.RingtoneHelper.canWriteSettings(requireContext())) {
                                android.widget.Toast.makeText(requireContext(), R.string.toast_sound_permission_required, android.widget.Toast.LENGTH_LONG).show()
                                za.kilowatch.ultimatefilemanager.util.RingtoneHelper.requestWriteSettings(requireContext())
                                return@showConfirmDialog
                            }
                            lifecycleScope.launch(Dispatchers.IO) {
                                val success = za.kilowatch.ultimatefilemanager.util.RingtoneHelper.setAsSystemSound(
                                    requireContext(),
                                    audioFile,
                                    android.media.RingtoneManager.TYPE_RINGTONE
                                )
                                withContext(Dispatchers.Main) {
                                    fileAdapter.exitSelectionMode()
                                    val msg = if (success) getString(R.string.toast_ringtone_set_success) else getString(R.string.toast_sound_set_failed)
                                    android.widget.Toast.makeText(requireContext(), msg, android.widget.Toast.LENGTH_SHORT).show()
                                }
                            }
                        }
                    })
                }

                // Set Notification Sound
                if (pm.isIconEnabled(context, pm.KEY_SET_NOTIFICATION)) {
                    list.add(FileToolsBottomSheet.ActionItem("set_notification", getString(R.string.action_set_notification), R.drawable.ic_notification_sound, "toolbar_set_notification") {
                        za.kilowatch.ultimatefilemanager.util.RingtoneHelper.showConfirmDialog(
                            requireContext(),
                            audioFile.name,
                            android.media.RingtoneManager.TYPE_NOTIFICATION
                        ) {
                            if (!za.kilowatch.ultimatefilemanager.util.RingtoneHelper.canWriteSettings(requireContext())) {
                                android.widget.Toast.makeText(requireContext(), R.string.toast_sound_permission_required, android.widget.Toast.LENGTH_LONG).show()
                                za.kilowatch.ultimatefilemanager.util.RingtoneHelper.requestWriteSettings(requireContext())
                                return@showConfirmDialog
                            }
                            lifecycleScope.launch(Dispatchers.IO) {
                                val success = za.kilowatch.ultimatefilemanager.util.RingtoneHelper.setAsSystemSound(
                                    requireContext(),
                                    audioFile,
                                    android.media.RingtoneManager.TYPE_NOTIFICATION
                                )
                                withContext(Dispatchers.Main) {
                                    fileAdapter.exitSelectionMode()
                                    val msg = if (success) getString(R.string.toast_notification_set_success) else getString(R.string.toast_sound_set_failed)
                                    android.widget.Toast.makeText(requireContext(), msg, android.widget.Toast.LENGTH_SHORT).show()
                                }
                            }
                        }
                    })
                }

                // Set Alarm Sound
                if (pm.isIconEnabled(context, pm.KEY_SET_ALARM)) {
                    list.add(FileToolsBottomSheet.ActionItem("set_alarm", getString(R.string.action_set_alarm), R.drawable.ic_alarm_sound, "toolbar_set_alarm") {
                        za.kilowatch.ultimatefilemanager.util.RingtoneHelper.showConfirmDialog(
                            requireContext(),
                            audioFile.name,
                            android.media.RingtoneManager.TYPE_ALARM
                        ) {
                            if (!za.kilowatch.ultimatefilemanager.util.RingtoneHelper.canWriteSettings(requireContext())) {
                                android.widget.Toast.makeText(requireContext(), R.string.toast_sound_permission_required, android.widget.Toast.LENGTH_LONG).show()
                                za.kilowatch.ultimatefilemanager.util.RingtoneHelper.requestWriteSettings(requireContext())
                                return@showConfirmDialog
                            }
                            lifecycleScope.launch(Dispatchers.IO) {
                                val success = za.kilowatch.ultimatefilemanager.util.RingtoneHelper.setAsSystemSound(
                                    requireContext(),
                                    audioFile,
                                    android.media.RingtoneManager.TYPE_ALARM
                                )
                                withContext(Dispatchers.Main) {
                                    fileAdapter.exitSelectionMode()
                                    val msg = if (success) getString(R.string.toast_alarm_set_success) else getString(R.string.toast_sound_set_failed)
                                    android.widget.Toast.makeText(requireContext(), msg, android.widget.Toast.LENGTH_SHORT).show()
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
            if (allAudio && !DeviceUtils.isTvDevice(requireContext()) && pm.isIconEnabled(context, pm.KEY_MUSIC_TAGGER)) {
                list.add(FileToolsBottomSheet.ActionItem("music_tagger", getString(R.string.action_music_tagger), R.drawable.ic_music_tag, "toolbar_music_tagger") {
                    startActivity(android.content.Intent(requireContext(), za.kilowatch.ultimatefilemanager.viewer.MusicTaggerActivity::class.java).apply {
                        putStringArrayListExtra(
                            za.kilowatch.ultimatefilemanager.viewer.MusicTaggerActivity.EXTRA_FILE_PATHS,
                            java.util.ArrayList(selected.map { it.absolutePath })
                        )
                    })
                })
            }

            // Copy Encrypted
            if (pm.isIconEnabled(context, pm.KEY_COPY_ENCRYPT)) {
                list.add(FileToolsBottomSheet.ActionItem("copy_encrypt", getString(R.string.action_copy_encrypt), R.drawable.ic_copy, "toolbar_copy_encrypt") {
                    showVaultPickerForEncrypt(selected, isMove = false)
                })
            }

            // Move Encrypted
            if (pm.isIconEnabled(context, pm.KEY_MOVE_ENCRYPT)) {
                list.add(FileToolsBottomSheet.ActionItem("move_encrypt", getString(R.string.action_move_encrypt), R.drawable.ic_move, "toolbar_move_encrypt") {
                    showVaultPickerForEncrypt(selected, isMove = true)
                })
            }

            // 6. Hide
            val hasVisible = fileAdapter.hasAnySelectedVisible()
            if (hasVisible && pm.isIconEnabled(context, pm.KEY_HIDE)) {
                list.add(FileToolsBottomSheet.ActionItem("hide", getString(R.string.hide), R.drawable.ic_eye_off, "toolbar_hide") {
                    lifecycleScope.launch(Dispatchers.IO) {
                        for (file in selected) {
                            za.kilowatch.ultimatefilemanager.settings.HiddenFilesManager.hide(file.absolutePath)
                        }
                        withContext(Dispatchers.Main) {
                            fileAdapter.exitSelectionMode()
                            refresh()
                            android.widget.Toast.makeText(requireContext(), getString(R.string.toast_hidden_success, selected.size), android.widget.Toast.LENGTH_SHORT).show()
                        }
                    }
                })
            }

            // 7. Unhide
            val hasHidden = fileAdapter.hasAnySelectedHidden()
            if (hasHidden && pm.isIconEnabled(context, pm.KEY_UNHIDE)) {
                list.add(FileToolsBottomSheet.ActionItem("unhide", getString(R.string.unhide), R.drawable.ic_eye, "toolbar_unhide") {
                    lifecycleScope.launch(Dispatchers.IO) {
                        for (file in selected) {
                            za.kilowatch.ultimatefilemanager.settings.HiddenFilesManager.unhide(file.absolutePath)
                        }
                        withContext(Dispatchers.Main) {
                            fileAdapter.exitSelectionMode()
                            refresh()
                            android.widget.Toast.makeText(requireContext(), getString(R.string.toast_unhidden_success, selected.size), android.widget.Toast.LENGTH_SHORT).show()
                        }
                    }
                })
            }

            // 8. Protect
            val hasUnprotected = fileAdapter.hasAnySelectedUnprotected(context)
            if (hasUnprotected && pm.isIconEnabled(context, pm.KEY_PROTECT)) {
                list.add(FileToolsBottomSheet.ActionItem("protect", getString(R.string.protect), R.drawable.ic_shield_protected, "toolbar_protect") {
                    lifecycleScope.launch(Dispatchers.IO) {
                        for (file in selected) {
                            za.kilowatch.ultimatefilemanager.settings.ProtectedFilesManager.setProtected(requireContext(), file.absolutePath, protected = true)
                        }
                        withContext(Dispatchers.Main) {
                            fileAdapter.exitSelectionMode()
                            refresh()
                            android.widget.Toast.makeText(requireContext(), getString(R.string.toast_protected_success, selected.size), android.widget.Toast.LENGTH_SHORT).show()
                        }
                    }
                })
            }

            // 9. Unprotect
            val hasProtectedItem = fileAdapter.hasAnySelectedProtected(context)
            if (hasProtectedItem && pm.isIconEnabled(context, pm.KEY_UNPROTECT)) {
                list.add(FileToolsBottomSheet.ActionItem("unprotect", getString(R.string.unprotect), R.drawable.ic_shield_unprotected, "toolbar_unprotect") {
                    lifecycleScope.launch(Dispatchers.IO) {
                        for (file in selected) {
                            za.kilowatch.ultimatefilemanager.settings.ProtectedFilesManager.setProtected(requireContext(), file.absolutePath, protected = false)
                        }
                        withContext(Dispatchers.Main) {
                            fileAdapter.exitSelectionMode()
                            refresh()
                            android.widget.Toast.makeText(requireContext(), getString(R.string.toast_unprotected_success, selected.size), android.widget.Toast.LENGTH_SHORT).show()
                        }
                    }
                })
            }

            // In-Place Encrypt / Decrypt
            if (pm.isIconEnabled(context, pm.KEY_ENCRYPT_DECRYPT)) {
                val hasUnencrypted = selected.any { it.isDirectory || !za.kilowatch.ultimatefilemanager.security.UfmFileCrypto.isEncryptedFileName(it.name) }
                val hasEncrypted = selected.any { !it.isDirectory && za.kilowatch.ultimatefilemanager.security.UfmFileCrypto.isEncryptedFileName(it.name) }
                if (hasUnencrypted) {
                    list.add(FileToolsBottomSheet.ActionItem("encrypt", getString(R.string.action_encrypt), R.drawable.ic_file_ufm_encrypted, "file_ufm_encrypted") {
                        za.kilowatch.ultimatefilemanager.security.InPlaceCryptoDialogs.startEncryptFlow(requireContext(), viewLifecycleOwner.lifecycleScope, selected) {
                            fileAdapter.exitSelectionMode()
                            refresh()
                        }
                    })
                }
                if (hasEncrypted) {
                    list.add(FileToolsBottomSheet.ActionItem("decrypt", getString(R.string.action_decrypt), R.drawable.ic_file_ufm_encrypted, "file_ufm_encrypted") {
                        za.kilowatch.ultimatefilemanager.security.InPlaceCryptoDialogs.startDecryptFlow(requireContext(), viewLifecycleOwner.lifecycleScope, selected) {
                            fileAdapter.exitSelectionMode()
                            refresh()
                        }
                    })
                }
            }

            // Pin
            val hasUnpinned = fileAdapter.hasAnySelectedUnpinned(context)
            if (hasUnpinned && pm.isIconEnabled(context, pm.KEY_PIN)) {
                list.add(FileToolsBottomSheet.ActionItem("pin", getString(R.string.pin), R.drawable.ic_paperclip, "toolbar_pin") {
                    lifecycleScope.launch(Dispatchers.IO) {
                        for (file in selected) {
                            za.kilowatch.ultimatefilemanager.settings.PinnedFilesManager.setPinned(requireContext(), file.absolutePath, pinned = true)
                        }
                        withContext(Dispatchers.Main) {
                            fileAdapter.exitSelectionMode()
                            loadDirectory(currentDir)
                            android.widget.Toast.makeText(requireContext(), getString(R.string.toast_pinned_success, selected.size), android.widget.Toast.LENGTH_SHORT).show()
                        }
                    }
                })
            }

            // Unpin
            val hasPinned = fileAdapter.hasAnySelectedPinned(context)
            if (hasPinned && pm.isIconEnabled(context, pm.KEY_UNPIN)) {
                list.add(FileToolsBottomSheet.ActionItem("unpin", getString(R.string.unpin), R.drawable.ic_paperclip_off, "toolbar_unpin") {
                    lifecycleScope.launch(Dispatchers.IO) {
                        for (file in selected) {
                            za.kilowatch.ultimatefilemanager.settings.PinnedFilesManager.setPinned(requireContext(), file.absolutePath, pinned = false)
                        }
                        withContext(Dispatchers.Main) {
                            fileAdapter.exitSelectionMode()
                            loadDirectory(currentDir)
                            android.widget.Toast.makeText(requireContext(), getString(R.string.toast_unpinned_success, selected.size), android.widget.Toast.LENGTH_SHORT).show()
                        }
                    }
                })
            }

            // 14. Properties
            if (count > 0) {
                list.add(FileToolsBottomSheet.ActionItem("properties", getString(R.string.action_properties), R.drawable.ic_about, "toolbar_properties") {
                    val sheet = FilePropertiesBottomSheet.newInstanceForLocalFiles(selected)
                    sheet.show(parentFragmentManager, FilePropertiesBottomSheet.TAG)
                })
            }

            // 15. Tag
            val isMultiFileOnly = selected.size > 1 && selected.all { !it.isDirectory }
            val prefs = requireContext().getSharedPreferences("ufm_prefs", android.content.Context.MODE_PRIVATE)
            val isMultiTaggingEnabledPref = prefs.getBoolean("pref_multi_file_tagging", false)
            if (isMultiTaggingEnabledPref && isMultiFileOnly) {
                list.add(FileToolsBottomSheet.ActionItem("tag", getString(R.string.action_tag), R.drawable.ic_edit, "toolbar_tag") {
                    val filePaths = selected.map { it.absolutePath }
                    FileTagsManager.showMultiFileTagDialog(requireContext(), filePaths) {
                        fileAdapter.exitSelectionMode()
                        loadDirectory(currentDir)
                    }
                })
            }

            // Retrigger Thumbnails
            val hasVideoOrFolder = selected.isNotEmpty() && selected.any {
                it.isDirectory || it.extension.lowercase() in za.kilowatch.ultimatefilemanager.viewer.FileViewerRouter.VIDEO_EXTENSIONS
            }
            if (hasVideoOrFolder && pm.isIconEnabled(context, pm.KEY_RETRIGGER_THUMBNAILS)) {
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
                            context?.let { ctx ->
                                android.widget.Toast.makeText(ctx, getString(R.string.retrigger_thumbnails_success), android.widget.Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                })
            }

            // Duplicate Finder (single folder, indexed storage)
            if (count == 1 && selected.first().isDirectory && pm.isIconEnabled(context, pm.KEY_DUPLICATE_FINDER)) {
                val targetFolder = selected.first()
                val (folderStorageId, _, _) = za.kilowatch.ultimatefilemanager.indexing.IndexingRepository.resolveStorageForPath(targetFolder.absolutePath)
                val isFolderIndexed = folderStorageId.isNotEmpty() && UfmApplication.indexingRepository.isStorageFullyIndexed(folderStorageId)
                if (isFolderIndexed) {
                    list.add(FileToolsBottomSheet.ActionItem("duplicate_finder", getString(R.string.action_duplicate_finder), R.drawable.ic_duplicate_finder, "toolbar_duplicate_finder") {
                        fileAdapter.exitSelectionMode()
                        val intent = android.content.Intent(requireContext(), FolderDuplicateFinderActivity::class.java).apply {
                            putExtra(FolderDuplicateFinderActivity.EXTRA_FOLDER_PATH, targetFolder.absolutePath)
                            putExtra(FolderDuplicateFinderActivity.EXTRA_STORAGE_ID, folderStorageId)
                        }
                        folderDuplicateFinderLauncher.launch(intent)
                    })
                }
            }

            // Large Files Finder (single folder, indexed storage)
            if (count == 1 && selected.first().isDirectory && pm.isIconEnabled(context, pm.KEY_LARGE_FILES_FINDER)) {
                val targetFolder = selected.first()
                val (folderStorageId, _, _) = za.kilowatch.ultimatefilemanager.indexing.IndexingRepository.resolveStorageForPath(targetFolder.absolutePath)
                val isFolderIndexed = folderStorageId.isNotEmpty() && UfmApplication.indexingRepository.isStorageFullyIndexed(folderStorageId)
                if (isFolderIndexed) {
                    list.add(FileToolsBottomSheet.ActionItem("large_files_finder", getString(R.string.action_large_files_finder), R.drawable.ic_folder_large_files, "toolbar_large_files_finder") {
                        fileAdapter.exitSelectionMode()
                        val intent = android.content.Intent(requireContext(), FolderLargeFilesFinderActivity::class.java).apply {
                            putExtra(FolderLargeFilesFinderActivity.EXTRA_FOLDER_PATH, targetFolder.absolutePath)
                            putExtra(FolderLargeFilesFinderActivity.EXTRA_STORAGE_ID, folderStorageId)
                        }
                        folderLargeFilesFinderLauncher.launch(intent)
                    })
                }
            }

            // Empty Folder Cleaner (single folder, works on both indexed & non-indexed local storage)
            if (count == 1 && selected.first().isDirectory && pm.isIconEnabled(context, pm.KEY_EMPTY_FOLDER_CLEANER)) {
                val targetFolder = selected.first()
                list.add(FileToolsBottomSheet.ActionItem(pm.ACTION_EMPTY_FOLDER_CLEANER, getString(R.string.action_empty_folder_cleaner), R.drawable.ic_empty_folder_cleaner, "toolbar_empty_folder_cleaner") {
                    fileAdapter.exitSelectionMode()
                    val intent = android.content.Intent(requireContext(), EmptyFolderCleanerActivity::class.java).apply {
                        putExtra(EmptyFolderCleanerActivity.EXTRA_IS_DRIVE_MODE, false)
                        putExtra(EmptyFolderCleanerActivity.EXTRA_FOLDER_PATH, targetFolder.absolutePath)
                    }
                    emptyFolderCleanerLauncher.launch(intent)
                })
            }

            // Per-Folder Delete Rules (strictly folders only, self-contained with zero Activity casts)
            if (count > 0 && selected.all { it.isDirectory } && pm.isIconEnabled(context, pm.KEY_DELETE_RULES)) {
                list.add(FileToolsBottomSheet.ActionItem(pm.ACTION_DELETE_RULES, getString(R.string.action_delete_rules), R.drawable.ic_delete_rules, "toolbar_delete_rules") {
                    openDeleteRulesForLocalFolders(selected)
                })
            }

            // Custom Per-Folder Icons (strictly Tools menu, strictly folders only, self-contained with zero Activity casts)
            if (count > 0 && selected.all { it.isDirectory } && pm.isIconEnabled(context, pm.KEY_CHANGE_FOLDER_ICON)) {
                list.add(FileToolsBottomSheet.ActionItem(pm.ACTION_CHANGE_FOLDER_ICON, getString(R.string.action_change_folder_icon), R.drawable.ic_folder_custom, "toolbar_change_folder_icon") {
                    val keys = selected.map { za.kilowatch.ultimatefilemanager.settings.FolderIconUtils.localFolderKey(it.absolutePath) }
                    val label = if (selected.size == 1) selected.first().name.ifBlank { selected.first().absolutePath } else ""
                    openChangeFolderIconDialogForKeys(keys, label, null)
                })
            }

            // Checksum Tools
            if (count > 0 && selected.any { !it.isDirectory } && pm.isIconEnabled(context, pm.KEY_CHECKSUM)) {
                list.add(FileToolsBottomSheet.ActionItem("checksum", getString(R.string.action_checksum), R.drawable.ic_checksum, "toolbar_checksum") {
                    val files = selected.filter { !it.isDirectory }
                    if (files.isNotEmpty()) {
                        fileAdapter.exitSelectionMode()
                        val sources = files.map { za.kilowatch.ultimatefilemanager.checksum.LocalFileSource(it) }
                        za.kilowatch.ultimatefilemanager.checksum.ChecksumDialogFragment.newInstance(sources)
                            .show(parentFragmentManager, za.kilowatch.ultimatefilemanager.checksum.ChecksumDialogFragment.TAG)
                    }
                })
            }

            // Compare Files
            if (count == 2 && selected.all { !it.isDirectory } && pm.isIconEnabled(context, pm.KEY_CHECKSUM)) {
                list.add(FileToolsBottomSheet.ActionItem("compare_files", getString(R.string.action_compare_files), R.drawable.ic_checksum, "toolbar_checksum") {
                    val files = selected.filter { !it.isDirectory }
                    fileAdapter.exitSelectionMode()
                    val sources = files.map { za.kilowatch.ultimatefilemanager.checksum.LocalFileSource(it) }
                    za.kilowatch.ultimatefilemanager.checksum.FileCompareDialogFragment.newInstance(sources[0], sources[1])
                        .show(parentFragmentManager, za.kilowatch.ultimatefilemanager.checksum.FileCompareDialogFragment.TAG)
                })
            }
            if (isTwinWindow && count == 1 && !selected.first().isDirectory && pm.isIconEnabled(context, pm.KEY_CHECKSUM)) {
                list.add(FileToolsBottomSheet.ActionItem("compare_twin", getString(R.string.action_compare_files), R.drawable.ic_checksum, "toolbar_checksum") {
                    fileAdapter.exitSelectionMode()
                    onActionRequested?.invoke("compare")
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
                        ).show(parentFragmentManager, za.kilowatch.ultimatefilemanager.checksum.ChecksumManifestVerifyDialogFragment.TAG)
                    })
                }
            }

            // Clipboard management actions (Remove selected from clipboard / Clear clipboard)
            val inClipboard = selected.filter { FileClipboard.getLocalOperation(it) != null }
            if (inClipboard.isNotEmpty()) {
                list.add(FileToolsBottomSheet.ActionItem("remove_from_clipboard", getString(R.string.action_remove_from_clipboard), R.drawable.ic_delete, "toolbar_delete") {
                    val snapshot = FileClipboard.snapshot()
                    FileClipboard.removeByLocalFiles(inClipboard)
                    fileAdapter.exitSelectionMode()
                    updatePasteFab()
                    za.kilowatch.ultimatefilemanager.ui.ClipboardSheetHelper.showUndoSnackbar(
                        view, snapshot, R.string.clipboard_removed_undo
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
                        view, snapshot, R.string.clipboard_cleared_undo
                    ) { updatePasteFab() }
                })
            }

        return list
    }

    fun toggleTvSelectionDrawer(): Boolean {
        val ctx = context ?: return false
        if (!DeviceUtils.isTvDevice(ctx) || !fileAdapter.isSelectionMode) return false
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
            isTwinWindow = isTwinWindow,
            selectAllAction = buildTvSelectAllDrawerAction(ctx)
        )
        if (!partition.hasDrawerActions) return false
        val countStr = getString(R.string.selection_count, count)
        val subtitle = if (isTwinWindow) {
            val paneLabel = view?.findViewById<TextView>(R.id.txtTvTitle)?.text?.toString()?.takeIf { it.isNotBlank() }
            if (paneLabel != null) "$paneLabel · $countStr" else countStr
        } else {
            countStr
        }
        val drawer = za.kilowatch.ultimatefilemanager.ui.TvSelectionActionDrawer(
            context = ctx,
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

    private fun buildTvSelectAllDrawerAction(ctx: android.content.Context): za.kilowatch.ultimatefilemanager.ui.TvSelectionAction? {
        val pm = za.kilowatch.ultimatefilemanager.settings.ToolbarIconsPreferenceManager
        if (!pm.isIconEnabled(ctx, pm.KEY_SELECT_ALL)) return null
        val isAll = fileAdapter.isAllSelected()
        return za.kilowatch.ultimatefilemanager.ui.TvSelectionAction(
            id = za.kilowatch.ultimatefilemanager.ui.TvSelectionActionPartitioner.ID_SELECT_ALL,
            label = getString(if (isAll) R.string.action_deselect_all else R.string.action_select_all),
            defaultIconRes = if (isAll) R.drawable.ic_deselect_all else R.drawable.ic_select_all,
            customIconId = "toolbar_select_all",
            category = za.kilowatch.ultimatefilemanager.ui.TvActionCategory.SELECTION_AND_FILE,
            action = {
                if (fileAdapter.isAllSelected()) fileAdapter.deselectAll() else fileAdapter.selectAll()
            }
        )
    }

    override fun onDestroyView() {
        tvHeaderFocusHintHelper?.dismiss()
        tvHeaderFocusHintHelper = null
        tvActionDrawer?.dismissSilently()
        tvActionDrawer = null
        protectedGuidanceDialog?.dismiss()
        protectedGuidanceDialog = null
        super.onDestroyView()
    }

    private fun setupTvFocus(view: View) {
        val iconTintFocused = android.content.res.ColorStateList.valueOf(ColorblindPalette.focusFillText(requireContext()))
        val iconTintDefault = android.content.res.ColorStateList.valueOf(requireContext().getColor(R.color.tv_text_primary))

        fun wireTvIconBtn(v: View?, onClick: () -> Unit) {
            val btn = v as? ImageView ?: return
            btn.imageTintList = iconTintDefault
            btn.setOnClickListener { onClick() }
            btn.setOnFocusChangeListener { _, hasFocus ->
                btn.imageTintList = if (hasFocus) iconTintFocused else iconTintDefault
            }
        }

        wireTvIconBtn(view.findViewById(R.id.btnTvBack)) { navigateBack() }
        wireTvIconBtn(view.findViewById(R.id.btnCreateNew)) { showCreateNewMenu() }
        
        val btnSortTv = view.findViewById<ImageView?>(R.id.btnSort)
        btnSortTv?.setOnClickListener { showSortFilterSheet() }
        btnSortTv?.setOnFocusChangeListener { _, hasFocus ->
            if (hasFocus) {
                btnSortTv.imageTintList = iconTintFocused
            } else {
                val hasOverride = SortFilterPreferenceManager.hasFolderOverride(requireContext(), currentDir.absolutePath)
                btnSortTv.imageTintList = android.content.res.ColorStateList.valueOf(
                    if (hasOverride) ColorblindPalette.focusFill(requireContext()) else requireContext().getColor(R.color.tv_text_primary)
                )
            }
        }

        wireTvIconBtn(view.findViewById(R.id.btnSearchToggle)) { toggleSearch() }
        wireTvIconBtn(view.findViewById(R.id.btnRefreshIndex)) { triggerReindex() }

        wireTvIconBtn(view.findViewById(R.id.btnViewToggle)) {
            ViewModeManager.showSelectionDialog(requireContext(), fileAdapter.viewMode) { selectedMode ->
                val folderKey = SortFilterPreferenceManager.folderKey(currentDir.absolutePath)
                if (SortFilterPreferenceManager.hasFolderOverride(requireContext(), currentDir.absolutePath)) {
                    lifecycleScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                        val state = SortFilterPreferenceManager.loadForPath(requireContext(), currentDir.absolutePath)
                        if (state != null) {
                            SortFilterPreferenceManager.saveFolderSpecific(
                                requireContext(), folderKey, currentDir.absolutePath,
                                state.copy(viewMode = selectedMode), isNetwork = false
                            )
                        }
                    }
                } else {
                    ViewModeManager.save(requireContext(), selectedMode)
                }
                applyViewMode(selectedMode)
            }
        }
        // Update initial TV tint
        val btnSearch = view.findViewById<ImageView>(R.id.btnSearchToggle)
        btnSearch?.imageTintList = android.content.res.ColorStateList.valueOf(ColorblindPalette.denied(requireContext()))

        tvHeaderFocusHintHelper = za.kilowatch.ultimatefilemanager.ui.TvHeaderFocusHintHelper(requireContext()).apply {
            attachAll(
                view.findViewById(R.id.btnTvBack),
                view.findViewById(R.id.btnSort),
                view.findViewById(R.id.btnViewToggle),
                view.findViewById(R.id.btnCreateNew),
                view.findViewById(R.id.btnDrivePicker),
                view.findViewById(R.id.btnSearchToggle),
                view.findViewById(R.id.btnSearchClear),
                view.findViewById(R.id.btnCloseTwin),
                view.findViewById(R.id.btnAppsSwitch),
                view.findViewById(R.id.btnRefreshIndex),
                btnCloseSelection
            )
        }

        // Action pills yellow theme
        listOf(R.id.btnPillCopy, R.id.btnPillMove, R.id.btnPillDelete).forEach { id ->
            val btn = view.findViewById<com.google.android.material.button.MaterialButton>(id) ?: return@forEach
            btn.setOnFocusChangeListener { _, hasFocus ->
                if (hasFocus) {
                    btn.setBackgroundColor(ColorblindPalette.focusFill(requireContext()))
                    btn.setTextColor(ColorblindPalette.focusFillText(requireContext()))
                    btn.iconTint = android.content.res.ColorStateList.valueOf(ColorblindPalette.focusFillText(requireContext()))
                } else {
                    btn.setBackgroundColor(requireContext().getColor(R.color.tv_glass_white_10))
                    btn.setTextColor(requireContext().getColor(R.color.tv_text_primary))
                    btn.iconTint = android.content.res.ColorStateList.valueOf(requireContext().getColor(R.color.tv_text_primary))
                }
            }
        }
    }

    private fun applyViewMode(mode: ViewModeManager.ViewMode) {
        val safeContext = context ?: return
        val updateLayout = {
            if (isAdded) {
                val ctx = context ?: safeContext
                fileAdapter.viewMode = mode
                val lm = if (!ViewModeManager.isGrid(mode)) {
                    SafeLinearLayoutManager(ctx)
                } else {
                    SafeGridLayoutManager(
                        ctx, ViewModeManager.spanCount(ctx, mode)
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
                
                // Remove existing sticky decoration
                for (i in 0 until recyclerFiles.itemDecorationCount) {
                    val dec = recyclerFiles.getItemDecorationAt(i)
                    if (dec is DateGroupStickyHeaderDecoration) {
                        recyclerFiles.removeItemDecoration(dec)
                    }
                }
                
                if (fileAdapter.isGroupedByDate) {
                    recyclerFiles.addItemDecoration(DateGroupStickyHeaderDecoration(fileAdapter, 3))
                }

                btnViewToggle?.setImageResource(ViewModeManager.iconRes(mode))
                // Re-attach adapter so the layout manager change takes effect immediately
                recyclerFiles.adapter = fileAdapter
            }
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
        if (isAdded && ::fileAdapter.isInitialized && ViewModeManager.isGrid(fileAdapter.viewMode)) {
            applyViewMode(fileAdapter.viewMode)
        }
    }

    private fun handleQuickActionClick(actionId: String) {
        val selected = fileAdapter.getSelectedFiles()
        val count = selected.size
        val pm = za.kilowatch.ultimatefilemanager.settings.ToolbarIconsPreferenceManager
        val ctx = context ?: return

        when (actionId) {
            pm.ACTION_DELETE -> {
                if (isTwinWindow) {
                    onActionRequested?.invoke("delete")
                } else {
                    (activity as? FileOperationsListener)?.onDeleteRequested(this, selected)
                }
                fileAdapter.exitSelectionMode()
            }
            pm.ACTION_COPY -> {
                if (isTwinWindow) {
                    onActionRequested?.invoke("copy")
                } else {
                    (activity as? FileOperationsListener)?.onCopyRequested(this, selected)
                }
                fileAdapter.exitSelectionMode()
            }
            pm.ACTION_MOVE -> {
                if (isTwinWindow) {
                    onActionRequested?.invoke("move")
                } else {
                    (activity as? FileOperationsListener)?.onMoveRequested(this, selected)
                }
                fileAdapter.exitSelectionMode()
            }
            pm.ACTION_RENAME -> {
                if (selected.size == 1) {
                    showRenameDialog(selected.first())
                } else if (selected.size > 1) {
                    val items = selected.map { BatchRenameItem.fromLocalFile(it) }
                    if (DeviceUtils.isTvDevice(requireContext())) {
                        val intent = android.content.Intent(requireContext(), BatchRenameTvActivity::class.java).apply {
                            putParcelableArrayListExtra("items", java.util.ArrayList(items))
                        }
                        batchRenameTvLauncher.launch(intent)
                    } else {
                        val dialog = BatchRenameDialogFragment.newInstance(items)
                        dialog.setOnCompleteListener { _, _, renamedMap -> onBatchRenameCompleted(renamedMap) }
                        dialog.show(parentFragmentManager, BatchRenameDialogFragment.TAG)
                    }
                }
            }
            pm.ACTION_UPLOAD_OTHER_STORAGE -> {
                fileAdapter.exitSelectionMode()
                val mounted = DocumentProviderRepository.getMountedProviders(ctx)
                showSelectMountedProviderForExportDialog(selected, mounted)
            }
            pm.ACTION_SHARE -> {
                val shareable = selected.filter { it.isFile }
                if (shareable.isNotEmpty()) shareFiles(shareable)
            }
            pm.ACTION_OPEN_WITH -> {
                if (selected.size == 1 && selected.first().isFile) {
                    FileViewerRouter.showOpenWithDialog(requireActivity(), selected.first(), isNetwork = false)
                }
            }
            pm.ACTION_OPEN_AS -> {
                if (selected.size == 1 && selected.first().isFile) {
                    OpenAsBottomSheet.newInstance(selected.first().absolutePath, selected.first().name, false)
                        .show(parentFragmentManager, OpenAsBottomSheet.TAG)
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
                val hasUnprotected = fileAdapter.hasAnySelectedUnprotected(ctx)
                val targetProtect = hasUnprotected
                viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
                    for (file in selected) {
                        za.kilowatch.ultimatefilemanager.settings.ProtectedFilesManager.setProtected(ctx, file.absolutePath, protected = targetProtect)
                    }
                    withContext(Dispatchers.Main) {
                        fileAdapter.exitSelectionMode()
                        loadDirectory(currentDir)
                        val msg = if (targetProtect) getString(R.string.toast_protected_success, selected.size) else getString(R.string.toast_unprotected_success, selected.size)
                        android.widget.Toast.makeText(ctx, msg, android.widget.Toast.LENGTH_SHORT).show()
                    }
                }
            }
            "unprotect" -> {
                viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
                    for (file in selected) {
                        za.kilowatch.ultimatefilemanager.settings.ProtectedFilesManager.setProtected(ctx, file.absolutePath, protected = false)
                    }
                    withContext(Dispatchers.Main) {
                        fileAdapter.exitSelectionMode()
                        loadDirectory(currentDir)
                        android.widget.Toast.makeText(ctx, getString(R.string.toast_unprotected_success, selected.size), android.widget.Toast.LENGTH_SHORT).show()
                    }
                }
            }
            "hide", pm.ACTION_HIDE_UNHIDE -> {
                val hasVisible = fileAdapter.hasAnySelectedVisible()
                val targetHide = hasVisible
                viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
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
                        android.widget.Toast.makeText(ctx, msg, android.widget.Toast.LENGTH_SHORT).show()
                    }
                }
            }
            "unhide" -> {
                viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
                    for (file in selected) {
                        za.kilowatch.ultimatefilemanager.settings.HiddenFilesManager.unhide(file.absolutePath)
                    }
                    withContext(Dispatchers.Main) {
                        fileAdapter.exitSelectionMode()
                        loadDirectory(currentDir)
                        android.widget.Toast.makeText(ctx, getString(R.string.toast_unhidden_success, selected.size), android.widget.Toast.LENGTH_SHORT).show()
                    }
                }
            }
            "pin", pm.ACTION_PIN_UNPIN -> {
                val hasUnpinned = fileAdapter.hasAnySelectedUnpinned(ctx)
                val targetPin = hasUnpinned
                viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
                    for (file in selected) {
                        za.kilowatch.ultimatefilemanager.settings.PinnedFilesManager.setPinned(ctx, file.absolutePath, pinned = targetPin)
                    }
                    withContext(Dispatchers.Main) {
                        fileAdapter.exitSelectionMode()
                        loadDirectory(currentDir)
                        val msg = if (targetPin) getString(R.string.toast_pinned_success, selected.size) else getString(R.string.toast_unpinned_success, selected.size)
                        android.widget.Toast.makeText(ctx, msg, android.widget.Toast.LENGTH_SHORT).show()
                    }
                }
            }
            "unpin" -> {
                viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
                    for (file in selected) {
                        za.kilowatch.ultimatefilemanager.settings.PinnedFilesManager.setPinned(ctx, file.absolutePath, pinned = false)
                    }
                    withContext(Dispatchers.Main) {
                        fileAdapter.exitSelectionMode()
                        loadDirectory(currentDir)
                        android.widget.Toast.makeText(ctx, getString(R.string.toast_unpinned_success, selected.size), android.widget.Toast.LENGTH_SHORT).show()
                    }
                }
            }
            pm.ACTION_COPY_ENCRYPT -> showVaultPickerForEncrypt(selected, isMove = false)
            pm.ACTION_MOVE_ENCRYPT -> showVaultPickerForEncrypt(selected, isMove = true)
            "encrypt" -> {
                za.kilowatch.ultimatefilemanager.security.InPlaceCryptoDialogs.startEncryptFlow(ctx, viewLifecycleOwner.lifecycleScope, selected) {
                    fileAdapter.exitSelectionMode()
                    loadDirectory(currentDir)
                }
            }
            "decrypt" -> {
                za.kilowatch.ultimatefilemanager.security.InPlaceCryptoDialogs.startDecryptFlow(ctx, viewLifecycleOwner.lifecycleScope, selected) {
                    fileAdapter.exitSelectionMode()
                    loadDirectory(currentDir)
                }
            }
            pm.ACTION_ENCRYPT_DECRYPT -> {
                val allEncrypted = selected.isNotEmpty() && selected.all { !it.isDirectory && za.kilowatch.ultimatefilemanager.security.UfmFileCrypto.isEncryptedFileName(it.name) }
                if (allEncrypted) {
                    za.kilowatch.ultimatefilemanager.security.InPlaceCryptoDialogs.startDecryptFlow(ctx, viewLifecycleOwner.lifecycleScope, selected) {
                        fileAdapter.exitSelectionMode()
                        loadDirectory(currentDir)
                    }
                } else {
                    za.kilowatch.ultimatefilemanager.security.InPlaceCryptoDialogs.startEncryptFlow(ctx, viewLifecycleOwner.lifecycleScope, selected) {
                        fileAdapter.exitSelectionMode()
                        loadDirectory(currentDir)
                    }
                }
            }
            pm.ACTION_IMAGE_COMPRESS -> {
                startActivity(Intent(requireContext(), za.kilowatch.ultimatefilemanager.viewer.ImageCompressActivity::class.java).apply {
                    putStringArrayListExtra(
                        za.kilowatch.ultimatefilemanager.viewer.ImageCompressActivity.EXTRA_FILE_PATHS,
                        ArrayList(selected.map { it.absolutePath })
                    )
                })
            }
            pm.ACTION_CREATE_GIF -> {
                startActivity(Intent(requireContext(), za.kilowatch.ultimatefilemanager.viewer.GifCreatorActivity::class.java).apply {
                    putStringArrayListExtra(
                        za.kilowatch.ultimatefilemanager.viewer.GifCreatorActivity.EXTRA_FILE_PATHS,
                        ArrayList(selected.map { it.absolutePath })
                    )
                })
            }
            pm.ACTION_EXIF_TOOLS -> {
                startActivity(Intent(requireContext(), za.kilowatch.ultimatefilemanager.viewer.ExifToolsActivity::class.java).apply {
                    putStringArrayListExtra(
                        za.kilowatch.ultimatefilemanager.viewer.ExifToolsActivity.EXTRA_FILE_PATHS,
                        ArrayList(selected.map { it.absolutePath })
                    )
                })
            }
            pm.ACTION_TOOLS_HUB -> {
                val paths = ArrayList(selected.filter { it.isFile }.map { it.absolutePath })
                exitSelectionMode()
                startActivity(Intent(requireContext(), za.kilowatch.ultimatefilemanager.tools.hub.ToolsHubActivity::class.java).apply {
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
                        requireContext(), imageFile.name, android.app.WallpaperManager.FLAG_SYSTEM
                    ) {
                        viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
                            val success = za.kilowatch.ultimatefilemanager.util.WallpaperHelper.setWallpaper(
                                requireContext(), imageFile, android.app.WallpaperManager.FLAG_SYSTEM
                            )
                            withContext(Dispatchers.Main) {
                                fileAdapter.exitSelectionMode()
                                val msg = if (success) getString(R.string.toast_wallpaper_set_home_success) else getString(R.string.toast_wallpaper_set_failed)
                                android.widget.Toast.makeText(ctx, msg, android.widget.Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                }
            }
            pm.ACTION_SET_LOCK_WALLPAPER -> {
                if (count == 1 && selected.first().isFile) {
                    val imageFile = selected.first()
                    za.kilowatch.ultimatefilemanager.util.WallpaperHelper.showConfirmDialog(
                        requireContext(), imageFile.name, android.app.WallpaperManager.FLAG_LOCK
                    ) {
                        viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
                            val success = za.kilowatch.ultimatefilemanager.util.WallpaperHelper.setWallpaper(
                                requireContext(), imageFile, android.app.WallpaperManager.FLAG_LOCK
                            )
                            withContext(Dispatchers.Main) {
                                fileAdapter.exitSelectionMode()
                                val msg = if (success) getString(R.string.toast_wallpaper_set_lock_success) else getString(R.string.toast_wallpaper_set_failed)
                                android.widget.Toast.makeText(ctx, msg, android.widget.Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                }
            }
            pm.ACTION_SET_RINGTONE -> {
                if (count == 1 && selected.first().isFile) {
                    val audioFile = selected.first()
                    za.kilowatch.ultimatefilemanager.util.RingtoneHelper.showConfirmDialog(
                        requireContext(), audioFile.name, android.media.RingtoneManager.TYPE_RINGTONE
                    ) {
                        if (!za.kilowatch.ultimatefilemanager.util.RingtoneHelper.canWriteSettings(requireContext())) {
                            android.widget.Toast.makeText(requireContext(), R.string.toast_sound_permission_required, android.widget.Toast.LENGTH_LONG).show()
                            za.kilowatch.ultimatefilemanager.util.RingtoneHelper.requestWriteSettings(requireContext())
                            return@showConfirmDialog
                        }
                        viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
                            val success = za.kilowatch.ultimatefilemanager.util.RingtoneHelper.setAsSystemSound(
                                requireContext(), audioFile, android.media.RingtoneManager.TYPE_RINGTONE
                            )
                            withContext(Dispatchers.Main) {
                                fileAdapter.exitSelectionMode()
                                val msg = if (success) getString(R.string.toast_ringtone_set_success) else getString(R.string.toast_sound_set_failed)
                                android.widget.Toast.makeText(ctx, msg, android.widget.Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                }
            }
            pm.ACTION_SET_NOTIFICATION -> {
                if (count == 1 && selected.first().isFile) {
                    val audioFile = selected.first()
                    za.kilowatch.ultimatefilemanager.util.RingtoneHelper.showConfirmDialog(
                        requireContext(), audioFile.name, android.media.RingtoneManager.TYPE_NOTIFICATION
                    ) {
                        if (!za.kilowatch.ultimatefilemanager.util.RingtoneHelper.canWriteSettings(requireContext())) {
                            android.widget.Toast.makeText(requireContext(), R.string.toast_sound_permission_required, android.widget.Toast.LENGTH_LONG).show()
                            za.kilowatch.ultimatefilemanager.util.RingtoneHelper.requestWriteSettings(requireContext())
                            return@showConfirmDialog
                        }
                        viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
                            val success = za.kilowatch.ultimatefilemanager.util.RingtoneHelper.setAsSystemSound(
                                requireContext(), audioFile, android.media.RingtoneManager.TYPE_NOTIFICATION
                            )
                            withContext(Dispatchers.Main) {
                                fileAdapter.exitSelectionMode()
                                val msg = if (success) getString(R.string.toast_notification_set_success) else getString(R.string.toast_sound_set_failed)
                                android.widget.Toast.makeText(ctx, msg, android.widget.Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                }
            }
            pm.ACTION_SET_ALARM -> {
                if (count == 1 && selected.first().isFile) {
                    val audioFile = selected.first()
                    za.kilowatch.ultimatefilemanager.util.RingtoneHelper.showConfirmDialog(
                        requireContext(), audioFile.name, android.media.RingtoneManager.TYPE_ALARM
                    ) {
                        if (!za.kilowatch.ultimatefilemanager.util.RingtoneHelper.canWriteSettings(requireContext())) {
                            android.widget.Toast.makeText(requireContext(), R.string.toast_sound_permission_required, android.widget.Toast.LENGTH_LONG).show()
                            za.kilowatch.ultimatefilemanager.util.RingtoneHelper.requestWriteSettings(requireContext())
                            return@showConfirmDialog
                        }
                        viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
                            val success = za.kilowatch.ultimatefilemanager.util.RingtoneHelper.setAsSystemSound(
                                requireContext(), audioFile, android.media.RingtoneManager.TYPE_ALARM
                            )
                            withContext(Dispatchers.Main) {
                                fileAdapter.exitSelectionMode()
                                val msg = if (success) getString(R.string.toast_alarm_set_success) else getString(R.string.toast_sound_set_failed)
                                android.widget.Toast.makeText(ctx, msg, android.widget.Toast.LENGTH_SHORT).show()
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
                        .show(parentFragmentManager, za.kilowatch.ultimatefilemanager.checksum.ChecksumDialogFragment.TAG)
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
                    startActivity(android.content.Intent(requireContext(), za.kilowatch.ultimatefilemanager.viewer.MusicTaggerActivity::class.java).apply {
                        putStringArrayListExtra(
                            za.kilowatch.ultimatefilemanager.viewer.MusicTaggerActivity.EXTRA_FILE_PATHS,
                            java.util.ArrayList(audioFiles.map { it.absolutePath })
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
        val ctx = context ?: return
        val progress = za.kilowatch.ultimatefilemanager.media.MediaOperationProgressDialog(
            ctx,
            title,
            file.name,
            iconRes
        )
        progress.show()

        val workId = za.kilowatch.ultimatefilemanager.media.MediaOperationWorker.enqueueLocal(
            context = ctx,
            opType = opType,
            localFile = file,
            streamIndex = streamIndex,
            langTag = langTag,
            universalAac = universalAac
        )

        androidx.work.WorkManager.getInstance(ctx).getWorkInfoByIdLiveData(workId)
            .observe(viewLifecycleOwner) { workInfo ->
                if (workInfo != null) {
                    when (workInfo.state) {
                        androidx.work.WorkInfo.State.SUCCEEDED -> {
                            progress.dismiss()
                            if (!isAdded) return@observe
                            if (::fileAdapter.isInitialized) {
                                fileAdapter.exitSelectionMode()
                            }
                            val count = workInfo.outputData.getInt(za.kilowatch.ultimatefilemanager.media.MediaOperationWorker.KEY_OUTPUT_COUNT, 1)
                            val name = workInfo.outputData.getString(za.kilowatch.ultimatefilemanager.media.MediaOperationWorker.KEY_OUTPUT_NAME)
                            val msg = when (opType) {
                                za.kilowatch.ultimatefilemanager.media.MediaOperationWorker.OP_CONVERT_TO_MP4 -> getString(R.string.convert_to_mp4_success, name ?: file.name)
                                za.kilowatch.ultimatefilemanager.media.MediaOperationWorker.OP_EXTRACT_ALL_SUBTITLES -> getString(R.string.subtitles_extracted_multiple_success, count)
                                za.kilowatch.ultimatefilemanager.media.MediaOperationWorker.OP_EXTRACT_SUBTITLES -> getString(R.string.subtitles_extracted_success) + (if (!name.isNullOrBlank()) "\n$name" else "")
                                za.kilowatch.ultimatefilemanager.media.MediaOperationWorker.OP_EXTRACT_ALL_AUDIO -> getString(R.string.audio_extracted_multiple_success, count)
                                else -> getString(R.string.audio_extracted_success) + (if (!name.isNullOrBlank()) "\n$name" else "")
                            }
                            android.widget.Toast.makeText(requireContext(), msg, android.widget.Toast.LENGTH_LONG).show()
                            loadDirectory(currentDir)
                        }
                        androidx.work.WorkInfo.State.FAILED -> {
                            progress.dismiss()
                            if (!isAdded) return@observe
                            val err = workInfo.outputData.getString(za.kilowatch.ultimatefilemanager.media.MediaOperationWorker.KEY_ERROR_MESSAGE)
                            android.widget.Toast.makeText(requireContext(), err ?: getString(R.string.error_generic), android.widget.Toast.LENGTH_SHORT).show()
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
        val ctx = context ?: return
        viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
            val info = za.kilowatch.ultimatefilemanager.media.FFmpegMediaHelper.getMediaInfo(file)
            val subStreams = info?.subtitleStreams ?: emptyList()
            withContext(Dispatchers.Main) {
                if (!isAdded) return@withContext
                if (subStreams.isEmpty()) {
                    android.widget.Toast.makeText(requireContext(), R.string.no_subtitles_found_in_video, android.widget.Toast.LENGTH_SHORT).show()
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
                    sheet.show(childFragmentManager, za.kilowatch.ultimatefilemanager.viewer.SubtitleTrackBottomSheet.TAG)
                }
            }
        }
    }

    private fun extractAudioFromVideo(file: File) {
        val ctx = context ?: return
        viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
            val info = za.kilowatch.ultimatefilemanager.media.FFmpegMediaHelper.getMediaInfo(file)
            val audioStreams = info?.audioStreams ?: emptyList()
            withContext(Dispatchers.Main) {
                if (!isAdded) return@withContext
                if (audioStreams.isEmpty()) {
                    android.widget.Toast.makeText(requireContext(), R.string.no_audio_found_in_video, android.widget.Toast.LENGTH_SHORT).show()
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
                sheet.show(childFragmentManager, za.kilowatch.ultimatefilemanager.viewer.AudioTrackBottomSheet.TAG)
            }
        }
    }

    private fun convertVideoToMp4(file: File) {
        val ctx = context ?: return
        za.kilowatch.ultimatefilemanager.ui.UfmDialogHelper.showConfirmation(
            context = ctx,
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
        if (isPickerMode) return
        
        val showSelection = fileAdapter.isSelectionMode
        val isTv = DeviceUtils.isTvDevice(requireContext())
        (activity as? FileOperationsListener)?.onSelectionChanged(this, showSelection, count, fileAdapter.isAllSelected())
        if (!isTv) {
            val layoutHeaderNormal = view?.findViewById<View>(R.id.layoutHeaderNormal)
            val layoutHeaderSelection = view?.findViewById<View>(R.id.layoutHeaderSelection)
            val pm = za.kilowatch.ultimatefilemanager.settings.ToolbarIconsPreferenceManager
            val isQuickBarOn = pm.isQuickBarEnabled(requireContext())

            if (showSelection) {
                val showActions = count > 0
                layoutHeaderNormal?.visibility = View.GONE
                layoutHeaderSelection?.visibility = View.VISIBLE
                layoutSelectionBar.visibility = View.GONE
                layoutActionPills.visibility = View.GONE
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
                        hasProtected = fileAdapter.hasAnySelectedProtected(requireContext()),
                        hasUnprotected = fileAdapter.hasAnySelectedUnprotected(requireContext()),
                        hasPinned = fileAdapter.hasAnySelectedPinned(requireContext()),
                        hasUnpinned = fileAdapter.hasAnySelectedUnpinned(requireContext()),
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
                fabSelectAll?.visibility = View.GONE
                updatePasteFab()
            } else {
                layoutHeaderNormal?.visibility = View.VISIBLE
                layoutHeaderSelection?.visibility = View.GONE
                layoutSelectionBar.visibility = View.GONE
                layoutActionPills.visibility = View.GONE
                fabProperties?.visibility = View.GONE
                fabTools?.visibility = View.GONE
                fabSelectAll?.visibility = View.GONE
                floatingQuickBar?.hideAnimated { updateFabPositions() }
                updatePasteFab()
            }
            return
        }

        layoutActionPills.visibility = View.GONE
        val isHostedInTabs = activity is za.kilowatch.ultimatefilemanager.tabs.TabbedBrowserActivity

        if (showSelection) {
            val showActions = count > 0
            val ctx = context ?: return
            val pm = za.kilowatch.ultimatefilemanager.settings.ToolbarIconsPreferenceManager
            tvHeaderFocusHintHelper?.dismiss()
            tvHeaderLayout?.visibility = View.GONE
            layoutSelectionBar.visibility = View.VISIBLE

            fabTools?.visibility = View.GONE
            fabSelectAll?.visibility = View.GONE

            txtSelectionCount.text = if (count == 0) {
                getString(R.string.selection_prompt_select_item)
            } else if (isTwinWindow) {
                count.toString()
            } else {
                getString(R.string.selection_count, count)
            }

            if (showActions) {
                za.kilowatch.ultimatefilemanager.ui.SelectionAnimationHelper.stopAnimation(layoutSelectionBar)
                val partition = za.kilowatch.ultimatefilemanager.ui.TvSelectionActionPartitioner.partition(
                    items = buildSelectionToolActions(forTv = true),
                    selectedCount = count,
                    isTwinWindow = isTwinWindow,
                    selectAllAction = buildTvSelectAllDrawerAction(ctx)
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

            btnSelectAll.visibility = if ((!isTwinWindow || !showActions) && pm.isIconEnabled(ctx, pm.KEY_SELECT_ALL)) View.VISIBLE else View.GONE
            val isAll = fileAdapter.isAllSelected()
            if (btnSelectAll is MaterialButton) {
                val mb = btnSelectAll as MaterialButton
                mb.text = if (isAll) getString(R.string.action_deselect_all) else getString(R.string.action_select_all)
                mb.setIconResource(if (isAll) R.drawable.ic_deselect_all else R.drawable.ic_select_all)
            }

            fabProperties?.visibility = View.GONE
            updatePasteFab()
        } else {
            val wasFocusedInSelectionBar = layoutSelectionBar.hasFocus()
            tvActionDrawer?.dismissSilently()
            latestTvPartition = null
            layoutSelectionBar.visibility = View.GONE
            if (!isHostedInTabs) {
                tvHeaderLayout?.visibility = View.VISIBLE
            }
            za.kilowatch.ultimatefilemanager.ui.SelectionAnimationHelper.stopAnimation(layoutSelectionBar)
            fabProperties?.visibility = View.GONE
            fabTools?.visibility = View.GONE
            fabSelectAll?.visibility = View.GONE
            updatePasteFab()
            if (wasFocusedInSelectionBar) {
                recyclerFiles.post { recyclerFiles.requestFocus() }
            }
        }
    }

    private fun isAppSpecificPath(path: String): Boolean {
        val ctx = context ?: return false
        val pkg = ctx.packageName
        val appData = "Android/data/$pkg"
        val appMedia = "Android/media/$pkg"
        val appObb = "Android/obb/$pkg"
        val intFiles = ctx.filesDir.absolutePath
        val intCache = ctx.cacheDir.absolutePath
        return path.contains(appData) || path.contains(appMedia) || path.contains(appObb) ||
               path.startsWith(intFiles) || path.startsWith(intCache)
    }

    private fun isRestrictedStorageRoot(dir: File, sessionRoot: String): Boolean {
        val ctx = context ?: return false
        val isTv = DeviceUtils.isTvDevice(ctx)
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
        val ctx = context ?: return
        val isTv = DeviceUtils.isTvDevice(ctx)
        val internalPath = android.os.Environment.getExternalStorageDirectory().absolutePath
        val internalLabel = getString(R.string.storage_internal)

        val pathStr = SafFile.cleanSafPath(directory.absolutePath)
        za.kilowatch.ultimatefilemanager.settings.FavoriteBadgeManager.markFolderSeenByPathAsync(ctx.applicationContext, pathStr)
        updateActiveFolderWatch(pathStr)
        refreshUsageBars(pathStr)
        var targetDir: File = directory
        val canUseRoot = directory is RootFile ||
                (za.kilowatch.ultimatefilemanager.settings.RootPreferenceManager.isRootEnabled(ctx) &&
                 za.kilowatch.ultimatefilemanager.storage.RootShellWrapper.isAuthorized(ctx))
        val isRoot = directory is RootFile || RootShellWrapper.isRootPath(pathStr) || pathStr == "/" ||
                (canUseRoot && za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.isProtectedPath(pathStr))
        val isProtected = !isRoot && za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.isProtectedPath(pathStr)
        val canUseShizuku = isProtected && za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.canUseShizukuForPath(pathStr)
        val isSaf = !isRoot && (za.kilowatch.ultimatefilemanager.storage.SafTreeManager.isSafPath(pathStr) ||
                za.kilowatch.ultimatefilemanager.storage.SafTreeManager.hasTreePermissionForPath(ctx, pathStr) ||
                directory is za.kilowatch.ultimatefilemanager.storage.SafFile ||
                pathStr.startsWith("saf://"))

        za.kilowatch.ultimatefilemanager.util.GoRoLog.d("SafStorage", "FileBrowserFragment loadDirectory: path=$pathStr, isProtected=$isProtected, canUseShizuku=$canUseShizuku, isSaf=$isSaf, isRoot=$isRoot")

        val dirExists = if (isRoot) {
            true
        } else if (isProtected) {
            if (canUseShizuku) {
                true
            } else if (isSaf) {
                if (targetDir is za.kilowatch.ultimatefilemanager.storage.SafFile) true else za.kilowatch.ultimatefilemanager.storage.SafTreeManager.exists(ctx, pathStr)
            } else {
                true
            }
        } else if (isSaf) {
            if (targetDir is za.kilowatch.ultimatefilemanager.storage.SafFile) true else za.kilowatch.ultimatefilemanager.storage.SafTreeManager.exists(ctx, pathStr)
        } else {
            targetDir.exists()
        }
        if (!dirExists) {
            if (rootPath.isNotEmpty() && (RootShellWrapper.isRootPath(rootPath) || rootPath == "/" || za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.isProtectedPath(rootPath) || SafTreeManager.isSafPath(rootPath) || File(rootPath).exists())) {
                targetDir = if (RootShellWrapper.isRootPath(rootPath) || rootPath == "/") {
                    if (rootPath == "/") RootFile("", "") else RootFile(rootPath.substringBeforeLast("/", ""), rootPath.substringAfterLast("/"), true)
                } else if (SafTreeManager.isSafPath(rootPath)) za.kilowatch.ultimatefilemanager.storage.SafFile(rootPath, true) else File(rootPath)
            } else {
                rootPath = internalPath
                storageLabel = internalLabel
                targetDir = File(internalPath)
            }
        } else if (isRoot && targetDir !is RootFile) {
            targetDir = if (pathStr == "/") RootFile("", "") else RootFile(pathStr, true)
        } else if (pathStr == rootPath && !pathStr.startsWith("saf://")) {
            targetDir = File(pathStr)
        } else if (isProtected && canUseShizuku && targetDir !is za.kilowatch.ultimatefilemanager.storage.ShizukuFile) {
            val pName = pathStr.substringAfterLast("/")
            val pParent = pathStr.substringBeforeLast("/", "")
            targetDir = za.kilowatch.ultimatefilemanager.storage.ShizukuFile(pParent, pName, true)
        } else if (isSaf && targetDir !is za.kilowatch.ultimatefilemanager.storage.SafFile) {
            targetDir = za.kilowatch.ultimatefilemanager.storage.SafFile(pathStr, true)
        }

        // Load folder-specific sort settings (or fall back to global) on IO thread
        // before the coroutine that actually reads the files starts.
        lifecycleScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val folderState = SortFilterPreferenceManager.loadForPath(ctx, targetDir.absolutePath)
            val hasFolderOverride = SortFilterPreferenceManager.hasFolderOverride(ctx, targetDir.absolutePath)
            val state = folderState ?: SortFilterPreferenceManager.loadGlobal(ctx)
            val viewModeToApply = state.viewMode ?: ViewModeManager.load(ctx)
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                sortMode  = state.sortMode
                sortOrder = state.sortOrder
                filterType = state.filterType
                currentDateFilter = state.dateFilter
                currentSizeFilter = state.sizeFilter
                activeTagsFilter = state.activeTags
                // Apply folder-specific showHidden & showExtensions overrides (null = use global setting).
                folderSpecificShowHidden = if (hasFolderOverride) folderState?.showHidden else null
                folderSpecificShowExtensions = if (hasFolderOverride) folderState?.showExtensions else null
                if (::fileAdapter.isInitialized && fileAdapter.showExtensionsOverride != folderSpecificShowExtensions) {
                    fileAdapter.showExtensionsOverride = folderSpecificShowExtensions
                    fileAdapter.notifyDataSetChanged()
                }
                // Cache the state so onResume() can restore viewMode without an IO call.
                lastAppliedFolderState = if (hasFolderOverride) folderState else null
                // Badge: tint the sort button to signal a folder-specific override is active
                updateSortBadge(hasFolderOverride)
                if (::fileAdapter.isInitialized && fileAdapter.viewMode != viewModeToApply) {
                    applyViewMode(viewModeToApply)
                }
            }
        }

        val isIndexed = UfmApplication.indexingRepository.isStorageFullyIndexed(storageId)
        view?.findViewById<View>(R.id.btnRefreshIndex)?.visibility = if (isIndexed) View.VISIBLE else View.GONE
        if (isTv && ::recyclerFiles.isInitialized) {
            val hadFocus = view?.hasFocus() == true || recyclerFiles.hasFocus()
            if (hadFocus) {
                shouldRestoreFocus = true
                recyclerFiles.isFocusable = true
                recyclerFiles.isFocusableInTouchMode = true
                recyclerFiles.requestFocus()
            }
        }

        currentDir = targetDir
        onDirectoryChanged?.invoke(targetDir)
        val displayTitle = if (labelPrefix.isNotEmpty()) "$labelPrefix${if (targetDir.absolutePath == rootPath) storageLabel else targetDir.name}" 
                          else if (targetDir.absolutePath == rootPath) storageLabel else targetDir.name
        view?.findViewById<TextView>(R.id.txtTvTitle)?.text = displayTitle
        val displaySubtitle = if (isTwinWindow) {
            val rel = targetDir.absolutePath.removePrefix(rootPath)
            if (rel.isEmpty()) "/" else rel
        } else {
            targetDir.absolutePath
        }
        view?.findViewById<TextView>(R.id.txtTvSubtitle)?.text = displaySubtitle
        view?.findViewById<TextView>(R.id.txtSubtitle)?.text = displaySubtitle

        val badgeStorage = view?.findViewById<TextView>(R.id.badgeStorageType)
        if (badgeStorage != null && !isTv) {
            badgeStorage.visibility = View.VISIBLE
            badgeStorage.text = when {
                isRoot -> "ROOT"
                storageLabel.contains("Vault", ignoreCase = true) -> "VAULT"
                SafTreeManager.isSafPath(rootPath) -> "SAF"
                rootPath.contains("emulated", ignoreCase = true) -> "LOCAL"
                rootPath.contains("sdcard", ignoreCase = true) || rootPath.contains("storage/", ignoreCase = true) -> "STORAGE"
                else -> "LOCAL"
            }
        }

        // Exit selection mode when navigating or after an operation. Preserve it only
        // when reloading the same directory on resume (background/foreground or tab switch).
        if (::fileAdapter.isInitialized && fileAdapter.isSelectionMode && !preserveSelection) {
            fileAdapter.exitSelectionMode()
        }

        lastRootError = null
        lastElevatedError = null
        if (isRoot) {
            folderFlowJob?.cancel()
            folderFlowJob = lifecycleScope.launch(Dispatchers.IO) {
                val appCtx = context?.applicationContext ?: return@launch
                val showHidden = effectiveShowHidden()
                val hiddenPaths = za.kilowatch.ultimatefilemanager.settings.HiddenFilesDatabase.getInstance(appCtx).hiddenFileDao().getAllPaths().toSet()
                if (!za.kilowatch.ultimatefilemanager.settings.RootPreferenceManager.isRootEnabled(appCtx)) {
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
                        if (!isAdded) return@withContext
                        lastRootError = disabledFailure
                        submitAdapterList(emptyList(), false, hiddenPaths, showHidden)
                    }
                    return@launch
                }
                when (val result = za.kilowatch.ultimatefilemanager.storage.RootShellWrapper.listFilesDetailed(targetDir.absolutePath)) {
                    is RootListResult.Success -> {
                        val visibleFiles = result.files.filter { isFileVisible(it, showHidden, hiddenPaths) }
                        val sorted = sortAndFilterFiles(visibleFiles)
                        withContext(Dispatchers.Main) {
                            if (!isAdded) return@withContext
                            lastRootError = null
        lastElevatedError = null
                            submitAdapterList(sorted, false, hiddenPaths, showHidden)
                        }
                    }
                    is RootListResult.Failure -> {
                        android.util.Log.w(
                            "FileBrowserFragment",
                            "Root listing failed for ${targetDir.absolutePath}: reason=${result.reason}, exitCode=${result.exitCode}, mountMaster=${RootShellWrapper.isMountMaster()}"
                        )
                        withContext(Dispatchers.Main) {
                            if (!isAdded) return@withContext
                            lastRootError = result
                            submitAdapterList(emptyList(), false, hiddenPaths, showHidden)
                        }
                    }
                }
            }
            return
        }

        val isRestrictedRoot = isRestrictedStorageRoot(targetDir, rootPath)

        // In restricted mode at the storage root, list granted SAF folders directly
        if (isRestrictedRoot) {
            folderFlowJob?.cancel()
            lifecycleScope.launch(Dispatchers.IO) {
                val showHidden = za.kilowatch.ultimatefilemanager.settings.HiddenFilesManager.isShowHiddenFilesEnabled
                val hiddenPaths = za.kilowatch.ultimatefilemanager.settings.HiddenFilesDatabase.getInstance(requireContext().applicationContext).hiddenFileDao().getAllPaths().toSet()

                val locations = za.kilowatch.ultimatefilemanager.storage.SafLocationRepository.getLocationsForStorage(requireContext(), targetDir.absolutePath)
                val grantedPaths = za.kilowatch.ultimatefilemanager.storage.SafTreeManager.getGrantedPathsForStorage(requireContext(), targetDir.absolutePath)

                val fileList = mutableListOf<File>()
                val seenPaths = mutableSetOf<String>()

                for (loc in locations) {
                    val p = if (loc.getDisplayPath().isNotEmpty()) loc.getDisplayPath() else "saf://${loc.id}"
                    if (seenPaths.add(p)) {
                        fileList.add(za.kilowatch.ultimatefilemanager.storage.SafFile(pathname = p, isDir = true))
                    }
                }

                for (path in grantedPaths) {
                    if (seenPaths.add(path)) {
                        fileList.add(za.kilowatch.ultimatefilemanager.storage.SafFile(pathname = path, isDir = true))
                    }
                }

                val visibleFiles = fileList.filter { isFileVisible(it, showHidden, hiddenPaths) }
                val sorted = sortAndFilterFiles(visibleFiles)
                withContext(Dispatchers.Main) {
                    submitAdapterList(sorted, false, hiddenPaths, showHidden)
                }
            }
            return
        }

        folderFlowJob?.cancel()
        val hasDeclined = UfmApplication.indexingRepository.hasUserDeclinedIndexing(storageId)

        if (hasDeclined) {
            folderFlowJob = lifecycleScope.launch(Dispatchers.IO) {
                val showHidden = effectiveShowHidden()
                val hiddenPaths = za.kilowatch.ultimatefilemanager.settings.HiddenFilesDatabase.getInstance(requireContext().applicationContext).hiddenFileDao().getAllPaths().toSet()
                val outcome = listNonRootDirectoryFiles(targetDir)
                val visibleFiles = outcome.files.filter { isFileVisible(it, showHidden, hiddenPaths) }
                val sorted = sortAndFilterFiles(visibleFiles)
                withContext(Dispatchers.Main) {
                    if (!isAdded) return@withContext
                    if (currentDir.absolutePath == targetDir.absolutePath) {
                        lastElevatedError = outcome.elevatedError
                    }
                    submitAdapterList(sorted, null, hiddenPaths, showHidden)
                }
            }
        } else {
            folderFlowJob = lifecycleScope.launch {
                try {
                    val db = UfmIndexingDatabase.getInstance(requireContext().applicationContext)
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
                            val hiddenPaths = za.kilowatch.ultimatefilemanager.settings.HiddenFilesDatabase.getInstance(requireContext().applicationContext).hiddenFileDao().getAllPaths().toSet()
                            if (fileIndices.isEmpty()) {
                                val outcome = listNonRootDirectoryFiles(targetDir)
                                val visibleFiles = outcome.files.filter { isFileVisible(it, showHidden, hiddenPaths) }
                                val sorted = sortAndFilterFiles(visibleFiles)
                                withContext(Dispatchers.Main) {
                                    if (currentDir.absolutePath == targetDir.absolutePath) {
                                        lastElevatedError = outcome.elevatedError
                                    }
                                    submitAdapterList(sorted, false, hiddenPaths, showHidden)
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
                                    } else if (za.kilowatch.ultimatefilemanager.storage.SafTreeManager.isSafPath(index.path) || za.kilowatch.ultimatefilemanager.storage.SafTreeManager.hasTreePermissionForPath(requireContext(), index.path)) {
                                        val docUri = za.kilowatch.ultimatefilemanager.storage.SafTreeManager.getDocumentUriForPath(requireContext(), index.path)
                                        za.kilowatch.ultimatefilemanager.storage.SafFile(
                                            parentPath = index.folderPath,
                                            docName = index.filename,
                                            isDir = index.isDirectory,
                                            docLength = index.size,
                                            docLastModified = index.lastModified,
                                            documentUri = docUri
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
                                    submitAdapterList(sorted, isStorageIndexed, hiddenPaths, showHidden)
                                }
                            }
                        }
                    }
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    Log.w("FileBrowser", "Error collecting flow: ${e.message}")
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
        val ctx = context ?: return NonRootListOutcome(emptyList(), null)
        return if (za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.canUseShizukuForPath(targetDir.absolutePath)) {
            kotlin.coroutines.coroutineContext.ensureActive()
            when (val res = za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.listFilesDetailed(targetDir.absolutePath)) {
                is za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.ShizukuListResult.Success -> NonRootListOutcome(res.files, null)
                is za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.ShizukuListResult.PermissionDenied -> NonRootListOutcome(emptyList(), res.error)
                is za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.ShizukuListResult.Error -> NonRootListOutcome(emptyList(), res.error)
            }
        } else if (za.kilowatch.ultimatefilemanager.storage.SafTreeManager.isSafPath(targetDir.absolutePath) ||
            za.kilowatch.ultimatefilemanager.storage.SafTreeManager.hasTreePermissionForPath(ctx, targetDir.absolutePath)
        ) {
            kotlin.coroutines.coroutineContext.ensureActive()
            NonRootListOutcome(za.kilowatch.ultimatefilemanager.storage.SafTreeManager.listFiles(ctx, targetDir.absolutePath), null)
        } else {
            kotlin.coroutines.coroutineContext.ensureActive()
            NonRootListOutcome(targetDir.listFiles()?.toList() ?: emptyList(), null)
        }
    }

    private fun showRomRestrictedProtectedDialog(path: String) {
        val act = activity ?: return
        if (protectedGuidanceDialog?.isShowing == true) return
        protectedGuidanceDialog = za.kilowatch.ultimatefilemanager.ui.ProtectedAccessDialog.showPermissionGuidance(
            activity = act,
            path = path,
            romRestricted = true,
            onRequestSaf = { launchSafTreePicker(path) }
        )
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

    private fun submitAdapterList(
        sorted: List<File>,
        showAllAsIndexed: Boolean?,
        hiddenPaths: Set<String>,
        showHidden: Boolean = za.kilowatch.ultimatefilemanager.settings.HiddenFilesManager.isShowHiddenFilesEnabled
    ) {
        val safeContext = context ?: return
        val currentPath = currentDir.absolutePath
        val oldPath = lastLoadedPath
        val isNavigatingFolder = oldPath != null && oldPath != currentPath
        lastLoadedPath = currentPath

        val isTv = DeviceUtils.isTvDevice(safeContext)

        // Lookup saved scroll state if returning to a previously visited folder
        val restoredFolderState = if (isNavigatingFolder) folderScrollStates[currentPath] else null

        val restoreScroll = {
            if (isNavigatingFolder && !isTv) {
                if (restoredFolderState != null) {
                    recyclerFiles.post {
                        (recyclerFiles.layoutManager as? androidx.recyclerview.widget.LinearLayoutManager)
                            ?.scrollToPositionWithOffset(restoredFolderState.position, restoredFolderState.offset)
                    }
                } else {
                    recyclerFiles.post {
                        (recyclerFiles.layoutManager as? androidx.recyclerview.widget.LinearLayoutManager)
                            ?.scrollToPositionWithOffset(0, 0)
                    }
                }
            }
            // For same-folder updates (!isNavigatingFolder), DiffUtil natively maintains viewport stability without jitter.
        }

        val updateAdapter = {
            if (isAdded && ::fileAdapter.isInitialized) {
                if (showAllAsIndexed != null) {
                    fileAdapter.submitList(sorted, showAllAsIndexed = showAllAsIndexed, hiddenPaths = hiddenPaths, showHidden = showHidden)
                } else {
                    fileAdapter.submitList(sorted, hiddenPaths = hiddenPaths, showHidden = showHidden)
                }
                updateEmptyState(sorted.isEmpty())
                updatePasteFab()
                restoreScroll()
                if (::currentDir.isInitialized) {
                    val currentFolder = currentDir.absolutePath
                    val items = sorted.toList()
                    lifecycleScope.launch(Dispatchers.IO) {
                        try {
                            val mgr = za.kilowatch.ultimatefilemanager.settings.LocalThumbnailCacheManager(safeContext)
                            mgr.warmCacheForFolder(currentFolder)
                            if (items.isNotEmpty()) {
                                mgr.pruneStaleThumbnails(currentFolder, items)
                            }
                        } catch (_: Throwable) {}
                    }
                }
            }
        }

        if (isNavigatingFolder && ::recyclerFiles.isInitialized && za.kilowatch.ultimatefilemanager.util.AnimationHelper.areFolderTransitionsEnabled(safeContext)) {
            val isForward = currentPath.length > (oldPath?.length ?: 0)
            za.kilowatch.ultimatefilemanager.util.AnimationHelper.animateFolderTransition(recyclerFiles, isForward) {
                updateAdapter()
            }
        } else {
            updateAdapter()
        }

        if (isTv) {
            val requestFocus = shouldRestoreFocus || arguments?.getBoolean(ARG_REQUEST_INITIAL_FOCUS, false) == true || (isNavigatingFolder && restoredFolderState != null)
            arguments?.putBoolean(ARG_REQUEST_INITIAL_FOCUS, false)
            shouldRestoreFocus = false
            
            if (requestFocus) {
                recyclerFiles.post {
                    var focusPos = 0
                    if (::fileAdapter.isInitialized) {
                        val exitedDir = lastExitedDir ?: (restoredFolderState?.targetChildPath?.let { File(it) })
                        if (exitedDir != null) {
                            val index = fileAdapter.findPosition(exitedDir.absolutePath)
                            if (index != -1) {
                                focusPos = index
                            } else if (restoredFolderState != null) {
                                focusPos = restoredFolderState.position.coerceIn(0, (fileAdapter.itemCount - 1).coerceAtLeast(0))
                            }
                            lastExitedDir = null
                        } else if (restoredFolderState != null) {
                            focusPos = restoredFolderState.position.coerceIn(0, (fileAdapter.itemCount - 1).coerceAtLeast(0))
                        }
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
                        recyclerFiles.isFocusable = true
                        recyclerFiles.isFocusableInTouchMode = true
                        recyclerFiles.requestFocus()
                    }
                }
            } else {
                val hasFocusNow = recyclerFiles.hasFocus() || (view?.findFocus() == recyclerFiles)
                if (!hasFocusNow) {
                    recyclerFiles.isFocusable = false
                    recyclerFiles.isFocusableInTouchMode = false
                }
            }
        }
    }

    fun updatePasteFab() {
        if (!isAdded) return
        val fab = fabPaste ?: return
        val total = FileClipboard.totalItemCount()

        if (total > 0) {
            val isSpecialLocal = ::currentDir.isInitialized && (
                currentDir is SafFile || currentDir is RootFile ||
                SafTreeManager.isSafPath(currentDir.absolutePath) ||
                RootShellWrapper.isRootPath(currentDir.absolutePath) ||
                ShizukuShellWrapper.canUseShizukuForPath(currentDir.absolutePath)
            )
            val access = if (::currentDir.isInitialized && !isSpecialLocal) {
                za.kilowatch.ultimatefilemanager.network.DestinationWritabilityChecker.checkLocal(currentDir)
            } else {
                za.kilowatch.ultimatefilemanager.network.DestinationWritabilityChecker.WriteAccess.WRITABLE
            }

            if (access.isKnownReadOnly) {
                fab.text = getString(R.string.paste_readonly_label, total)
                fab.setIconResource(R.drawable.ic_lock)
                fab.alpha = 0.65f
            } else if (FileClipboard.slots.any { it.isExtract }) {
                fab.text = "${getString(R.string.extract_here)} ($total)"
                fab.setIconResource(R.drawable.ic_extract)
                fab.alpha = 1.0f
            } else {
                fab.text = "${getString(R.string.action_paste)} ($total)"
                fab.setIconResource(R.drawable.ic_paste)
                fab.alpha = 1.0f
            }
            fab.visibility = View.VISIBLE
        } else {
            fab.visibility = View.GONE
        }
        updateFabPositions()
    }

    private suspend fun syncFolderWithIndex(directory: File) {
        if (directory is RootFile || RootShellWrapper.isRootPath(directory.absolutePath) || directory.absolutePath == "/") return
        if (UfmApplication.indexingRepository.hasUserDeclinedIndexing(storageId)) return
        try {
            val db = UfmIndexingDatabase.getInstance(requireContext().applicationContext)
            val dao = db.fileIndexDao()
            val metadataExtractor = MetadataExtractor(requireContext())
            val isSaf = directory is za.kilowatch.ultimatefilemanager.storage.SafFile ||
                        za.kilowatch.ultimatefilemanager.storage.SafTreeManager.isSafPath(directory.absolutePath) ||
                        za.kilowatch.ultimatefilemanager.storage.SafTreeManager.hasTreePermissionForPath(requireContext(), directory.absolutePath)
            val actualFiles = if (isSaf) {
                za.kilowatch.ultimatefilemanager.storage.SafTreeManager.listFiles(requireContext(), directory.absolutePath)
            } else if (za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.canUseShizukuForPath(directory.absolutePath)) {
                when (val res = za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.listFilesDetailed(directory.absolutePath)) {
                    is za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.ShizukuListResult.Success -> res.files
                    is za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.ShizukuListResult.PermissionDenied,
                    is za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.ShizukuListResult.Error -> return
                }
            } else {
                directory.listFiles()?.toList() ?: emptyList()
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
        } catch (e: Exception) {
            Log.e("FileBrowser", "Sync error: ${e.message}")
        }
    }

    private fun onBatchRenameCompleted(renamedMap: Map<String, String> = emptyMap()) {
        if (::fileAdapter.isInitialized) {
            fileAdapter.exitSelectionMode()
        }
        if (isSearchActive && rawSearchResults != null) {
            if (renamedMap.isNotEmpty()) {
                rawSearchResults = rawSearchResults?.map { f ->
                    val newPath = renamedMap[f.absolutePath]
                    if (newPath != null) File(newPath) else f
                }
            }
            applySearchResultsFilterAndSort()
        } else {
            val query = edtSearch?.text?.toString()?.trim().orEmpty()
            if (isSearchActive && query.isNotEmpty()) {
                performSearch(query)
            } else {
                refresh()
            }
        }
    }

    private fun sortAndFilterFiles(files: List<File>): List<File> {
        val favPaths = if (filterType == SortFilterSheet.FilterType.FAVORITES) {
            context?.let { ctx ->
                za.kilowatch.ultimatefilemanager.settings.FavoritesManager.getFavorites(ctx)
                    .filter { !it.isNetwork }
                    .mapTo(HashSet()) { it.path }
            } ?: emptySet()
        } else null
        val filtered = files.filter { SortFilterSheet.matchesFilter(it, filterType, currentDateFilter, currentSizeFilter, favPaths) }
        val tagFiltered = if (activeTagsFilter.isNotEmpty()) {
            val ctx = context ?: return filtered
            filtered.filter { it.isDirectory || FileTagsManager.getTags(ctx, it.absolutePath).any { t -> t in activeTagsFilter } }
        } else {
            filtered
        }
        val state = SortFilterPreferenceManager.SortFilterState(
            sortMode = sortMode,
            sortOrder = sortOrder,
            filterType = filterType,
            showHidden = za.kilowatch.ultimatefilemanager.settings.HiddenFilesManager.isShowHiddenFilesEnabled,
            groupByDate = false,
            activeTags = activeTagsFilter,
            dateFilter = currentDateFilter,
            sizeFilter = currentSizeFilter
        )
        if (state.sortMode == SortFilterSheet.SortMode.SIZE) context?.let { UsageBarsHelper.primeSortSizes(it, tagFiltered) }
        val fileComparator = SortFilterPreferenceManager.getFileComparator(state, context, directoriesFirst = true)
        return tagFiltered.sortedWith(fileComparator)
    }

    private fun applySearchResultsFilterAndSort() {
        val raw = rawSearchResults ?: return
        lifecycleScope.launch(Dispatchers.Default) {
            val processed = sortAndFilterFiles(raw)
            val ctx = context?.applicationContext
            val hiddenPaths = if (ctx != null) {
                za.kilowatch.ultimatefilemanager.settings.HiddenFilesDatabase.getInstance(ctx).hiddenFileDao().getAllPaths().toSet()
            } else {
                emptySet()
            }
            withContext(Dispatchers.Main) {
                fileAdapter.submitList(
                    newFiles = processed,
                    showAllAsIndexed = isSearchIndexed,
                    hiddenPaths = hiddenPaths,
                    searchBasePath = currentDir.absolutePath,
                    showHidden = za.kilowatch.ultimatefilemanager.settings.HiddenFilesManager.isShowHiddenFilesEnabled
                )
                updateEmptyState(processed.isEmpty())
            }
        }
    }

    private fun openFile(file: File, transitionView: View? = null) {
        val ctx = context ?: return
        viewLifecycleOwner.lifecycleScope.launch {
            val exists = withContext(Dispatchers.IO) {
                val isSaf = file is za.kilowatch.ultimatefilemanager.storage.SafFile ||
                    za.kilowatch.ultimatefilemanager.storage.SafTreeManager.isSafPath(file.absolutePath) ||
                    za.kilowatch.ultimatefilemanager.storage.SafTreeManager.hasTreePermissionForPath(ctx, file.absolutePath)
                when {
                    file is za.kilowatch.ultimatefilemanager.storage.RootFile -> true
                    za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.canUseShizukuForPath(file.absolutePath) -> true
                    isSaf -> za.kilowatch.ultimatefilemanager.storage.SafTreeManager.exists(ctx, file.absolutePath)
                    else -> file.exists()
                }
            }
            if (!isAdded) return@launch
            if (!exists) {
                showPremiumSnackbar(getString(R.string.file_not_found))
                viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
                    runCatching { za.kilowatch.ultimatefilemanager.UfmApplication.indexingRepository.notifyPathDeleted(file.absolutePath, isDirectory = false) }
                    runCatching { za.kilowatch.ultimatefilemanager.indexing.recents.RecentsRepository.getInstance(ctx.applicationContext).removePath(file.absolutePath) }
                }
                refresh()
                return@launch
            }
            openVerifiedFile(file, transitionView)
        }
    }

    private fun openVerifiedFile(file: File, transitionView: View? = null) {
        if (!file.isDirectory && za.kilowatch.ultimatefilemanager.security.UfmFileCrypto.isEncryptedFileName(file.name)) {
            za.kilowatch.ultimatefilemanager.security.InPlaceCryptoDialogs.showSingleTapDecryptDialog(
                context = requireContext(),
                scope = viewLifecycleOwner.lifecycleScope,
                encFile = file,
                onOpenDecryptedTemp = { tempFile ->
                    if (isAdded) {
                        za.kilowatch.ultimatefilemanager.viewer.FileViewerRouter.openFile(requireActivity(), tempFile, transitionView)
                    }
                },
                onRefresh = { if (isAdded) refresh() }
            )
            return
        }
        val ext = file.extension.lowercase()
        if (onMediaFileSelected != null &&
            !za.kilowatch.ultimatefilemanager.storage.ProtectedFileStagingManager.isProtectedOrUnreadable(requireContext(), file) &&
            (za.kilowatch.ultimatefilemanager.viewer.FileViewerRouter.isAudio(ext) || za.kilowatch.ultimatefilemanager.viewer.FileViewerRouter.isVideo(ext))
        ) {
            onMediaFileSelected!!(file)
            return
        }
        za.kilowatch.ultimatefilemanager.viewer.ProtectedFileOpener.openFile(
            activity = requireActivity(),
            scope = viewLifecycleOwner.lifecycleScope,
            file = file,
            transitionView = transitionView,
            onRequestSaf = {
                if (isAdded) {
                    launchSafTreePicker(file.parent ?: currentDir.absolutePath)
                }
            },
            onFallbackExternal = { resolvedFile ->
                try {
                    za.kilowatch.ultimatefilemanager.viewer.openwith.OpenWithManager.show(
                        context = requireContext(),
                        file = resolvedFile,
                        fragmentManager = parentFragmentManager
                    )
                } catch (e: Exception) {
                    Log.e("FileBrowser", "Open error: ${e.message}")
                }
            }
        )
    }

    private fun navigateBack() {
        if (!handleBackPress()) {
            val rootCallback = onNavigateAtRoot
            if (isTwinWindow && rootCallback != null) {
                rootCallback.invoke()
            } else {
                activity?.onBackPressedDispatcher?.onBackPressed()
            }
        }
    }

    private fun triggerReindex() {
        val ctx = context ?: return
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
        val ctx = context ?: return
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

        viewLifecycleOwner.lifecycleScope.launch {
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

    fun handleBackPress(): Boolean {
        if (::fileAdapter.isInitialized && fileAdapter.isSelectionMode) {
            fileAdapter.exitSelectionMode()
            return true
        }
        if (isSearchVisible || isSearchActive) {
            toggleSearch()
            return true
        }
        val isCurrentRoot = currentDir is RootFile || RootShellWrapper.isRootPath(currentDir.absolutePath) || currentDir.absolutePath == "/"
        if (isCurrentRoot) {
            val currentNorm = currentDir.absolutePath.trimEnd('/')
            val rootNorm = rootPath.trimEnd('/')
            if (currentNorm.isNotEmpty() && currentNorm != rootNorm) {
                val parentPath = currentNorm.substringBeforeLast('/', "")
                val parentDir = if (parentPath.isEmpty()) RootFile("", "") else RootFile(parentPath.substringBeforeLast('/', ""), parentPath.substringAfterLast('/'), true)
                lastExitedDir = currentDir
                shouldRestoreFocus = true
                loadDirectory(parentDir)
                return true
            }
            return false
        }
        if (currentDir.absolutePath != rootPath) {
            val parent = currentDir.parentFile ?: return false
            lastExitedDir = currentDir
            shouldRestoreFocus = true
            loadDirectory(parent)
            return true
        }
        return false
    }

    private fun showCreateNewMenu() {
        val ctx = requireContext()
        val isOnTv = DeviceUtils.isTvDevice(ctx)
        val dialogView = LayoutInflater.from(ctx).inflate(
            if (isOnTv) R.layout.dialog_create_new_options_tv else R.layout.dialog_create_new_options,
            null
        )

        val dialog = com.google.android.material.dialog.MaterialAlertDialogBuilder(ctx, R.style.UFM_Dialog)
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
            val widthPx = (800 * ctx.resources.displayMetrics.density).toInt()
            val screenWidth = ctx.resources.displayMetrics.widthPixels
            val finalWidth = minOf(widthPx, (screenWidth * 0.85).toInt())
            dialog.window?.setLayout(finalWidth, android.view.WindowManager.LayoutParams.WRAP_CONTENT)
        }
    }

    fun showCreateTextFileDialog() {
        val ctx = requireContext()
        val isOnTv = DeviceUtils.isTvDevice(ctx)
        val layoutRes = if (isOnTv) R.layout.dialog_create_text_file_tv else R.layout.dialog_create_text_file
        val dialogView = LayoutInflater.from(ctx).inflate(layoutRes, null)
        val edtFileName = dialogView.findViewById<com.google.android.material.textfield.TextInputEditText>(R.id.edtFileName)
        edtFileName?.setText(getString(R.string.new_file_default))
        edtFileName?.selectAll()

        val dialog = MaterialAlertDialogBuilder(ctx, R.style.UFM_Dialog)
            .setView(dialogView)
            .setCancelable(true)
            .create()

        dialogView.findViewById<View>(R.id.btnCancel)?.setOnClickListener {
            dialog.dismiss()
        }

        dialogView.findViewById<View>(R.id.btnCreate)?.setOnClickListener {
            val name = edtFileName?.text?.toString()?.trim().orEmpty()
            if (name.isEmpty()) {
                showFeedback(getString(R.string.new_file_empty))
            } else {
                dialog.dismiss()
                createTextFileInFragment(name)
            }
        }

        dialog.show()
        dialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))
        DialogInputHelper.setupDialogInput(dialog, edtFileName) {
            dialogView.findViewById<View>(R.id.btnCreate)?.performClick()
        }
    }

    private fun openChangeFolderIconDialogForKeys(
        folderKeys: List<String>,
        folderLabel: String,
        initialSourcePath: String?
    ) {
        if (!isAdded || view == null) return
        val ctx = context ?: return
        pendingFolderIconKeys = folderKeys
        pendingFolderIconLabel = folderLabel
        za.kilowatch.ultimatefilemanager.settings.FolderIconDialogHelper.show(
            context = ctx,
            lifecycleOwner = viewLifecycleOwner,
            folderKeys = folderKeys,
            folderDisplayLabel = folderLabel,
            initialSourcePath = initialSourcePath,
            onLaunchImagePicker = { pickerIntent -> folderIconImagePickerLauncher.launch(pickerIntent) },
            onApplied = {
                if (::fileAdapter.isInitialized) {
                    fileAdapter.exitSelectionMode()
                    fileAdapter.notifyDataSetChanged()
                }
                lastSeenIconVersion = za.kilowatch.ultimatefilemanager.settings.IconCustomizationManager.currentIconVersion()
                if (isTwinWindow) {
                    onActionRequested?.invoke("refresh_icons")
                }
            }
        )
    }

    private fun openDeleteRulesForLocalFolders(folders: List<File>) {
        val ctx = context ?: return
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
            context = ctx,
            targets = targets,
            onComplete = { wasCancelled ->
                if (!wasCancelled) {
                    fileAdapter.exitSelectionMode()
                }
            }
        )
    }

    private fun showRenameDialog(file: File) {
        val ctx = context ?: return
        val isOnTv = DeviceUtils.isTvDevice(ctx)
        val layoutRes = if (isOnTv) R.layout.dialog_file_rename_tv else R.layout.dialog_file_rename
        val dialogView = LayoutInflater.from(ctx).inflate(layoutRes, null)

        val dialog = com.google.android.material.dialog.MaterialAlertDialogBuilder(ctx, R.style.UFM_Dialog)
            .setView(dialogView)
            .create()

        val txtOriginalName = dialogView.findViewById<android.widget.TextView>(R.id.txtOriginalName)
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
                val isRoot = file is RootFile || RootShellWrapper.isRootPath(file.absolutePath)
                val newFile = if (isRoot) {
                    val parent = if (file.parent.isNullOrEmpty() || file.parent == "/") "" else file.parent
                    RootFile(parent, newName, file.isDirectory)
                } else {
                    File(file.parent, newName)
                }
                lifecycleScope.launch(Dispatchers.IO) {
                    val isSaf = !isRoot && (za.kilowatch.ultimatefilemanager.storage.SafTreeManager.isSafPath(file.absolutePath) || za.kilowatch.ultimatefilemanager.storage.SafTreeManager.hasTreePermissionForPath(ctx, file.absolutePath))
                    val success = if (isRoot) {
                        RootShellWrapper.move(file.absolutePath, newFile.absolutePath)
                    } else if (isSaf) {
                        za.kilowatch.ultimatefilemanager.storage.SafTreeManager.rename(ctx, file.absolutePath, newName)
                    } else {
                        file.renameTo(newFile)
                    }
                    if (success) {
                        za.kilowatch.ultimatefilemanager.recycle.FolderDeleteRulesManager.onFolderRenamedOrMoved(
                            ctx,
                            za.kilowatch.ultimatefilemanager.recycle.FolderDeleteRuleResolver.SCOPE_LOCAL,
                            file.absolutePath,
                            newFile.absolutePath,
                            newName
                        )
                        if (!isRoot) {
                            FileTagsManager.onPathMoved(ctx, file.absolutePath, newFile.absolutePath)
                            MediaScannerNotifier.scanFiles(ctx, listOf(file.absolutePath, newFile.absolutePath))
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
                                Log.e("FileBrowserFragment", "Index update failed for rename: ${e.message}")
                            }
                        }
                        withContext(Dispatchers.Main) {
                            if (::fileAdapter.isInitialized) {
                                fileAdapter.exitSelectionMode()
                            }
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
                            showFeedback(getString(R.string.rename_success))
                            dialog.dismiss()
                        }
                    } else {
                        withContext(Dispatchers.Main) {
                            showFeedback(getString(R.string.rename_error))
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

    private fun showFeedback(message: String) {
        val act = activity
        if (act is FileBrowserActivity) {
            act.showPremiumSnackbar(message)
        } else {
            view?.let {
                Snackbar.make(it, message, Snackbar.LENGTH_LONG).show()
            } ?: context?.let { android.widget.Toast.makeText(it, message, android.widget.Toast.LENGTH_SHORT).show() }
        }
    }

    fun showPremiumSnackbar(message: String) {
        showFeedback(message)
    }


    private fun createTextFileInFragment(baseName: String) {
        val ctx = context ?: return
        val isRoot = currentDir is RootFile || RootShellWrapper.isRootPath(currentDir.absolutePath) || currentDir.absolutePath == "/"
        val isSaf = !isRoot && (za.kilowatch.ultimatefilemanager.storage.SafTreeManager.isSafPath(currentDir.absolutePath) || za.kilowatch.ultimatefilemanager.storage.SafTreeManager.hasTreePermissionForPath(ctx, currentDir.absolutePath))
        val fileToCreate = if (isRoot) {
            val parentPath = currentDir.absolutePath.trimEnd('/')
            RootFile(parentPath, baseName, false)
        } else if (isSaf) {
            za.kilowatch.ultimatefilemanager.storage.SafFile(currentDir.absolutePath, baseName, false)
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
                val created = if (isRoot) {
                    RootShellWrapper.createFile(fileToCreate.absolutePath)
                } else if (isSaf) {
                    za.kilowatch.ultimatefilemanager.storage.SafTreeManager.createFile(ctx, currentDir.absolutePath, fileToCreate.name, "text/plain") != null
                } else {
                    fileToCreate.createNewFile()
                }
                if (created) {
                    if (!isRoot) {
                        try {
                            val (sid, stype) = IndexingRepository.resolveStorageForPath(fileToCreate.absolutePath)
                                .let { it.first to it.second }
                            UfmApplication.indexingRepository.indexFile(fileToCreate, sid, stype)
                        } catch (_: Exception) { }
                    }

                    withContext(Dispatchers.Main) {
                        loadDirectory(currentDir)
                        showFeedback(getString(R.string.new_file_success))
                        val act = activity
                        if (act != null) {
                            val intent = Intent(act, za.kilowatch.ultimatefilemanager.viewer.TextViewerActivity::class.java).apply {
                                putExtra(FileViewerRouter.EXTRA_FILE_PATH, fileToCreate.absolutePath)
                                putExtra(FileViewerRouter.EXTRA_FILE_NAME, fileToCreate.name)
                                putExtra(FileViewerRouter.EXTRA_START_IN_EDIT_MODE, true)
                            }
                            startActivity(intent)
                        }
                    }
                } else {
                    withContext(Dispatchers.Main) {
                        showFeedback(getString(R.string.new_file_error))
                    }
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    showFeedback(getString(R.string.new_file_error) + ": ${e.message}")
                }
            }
        }
    }

    fun showCreateFolderDialog() {
        val ctx = requireContext()
        val isOnTv = DeviceUtils.isTvDevice(ctx)
        val layoutRes = if (isOnTv) R.layout.dialog_create_folder_tv else R.layout.dialog_create_folder
        val dialogView = LayoutInflater.from(ctx).inflate(layoutRes, null)
        val edtFolderName = dialogView.findViewById<com.google.android.material.textfield.TextInputEditText>(R.id.edtFolderName)
        edtFolderName?.setText(getString(R.string.new_menu_new_folder))
        edtFolderName?.selectAll()

        val dialog = MaterialAlertDialogBuilder(ctx, R.style.UFM_Dialog)
            .setView(dialogView)
            .setCancelable(true)
            .create()

        dialogView.findViewById<View>(R.id.btnCancel)?.setOnClickListener {
            dialog.dismiss()
        }

        dialogView.findViewById<View>(R.id.btnCreate)?.setOnClickListener {
            val name = edtFolderName?.text?.toString()?.trim().orEmpty()
            if (name.isEmpty()) {
                showFeedback(getString(R.string.new_folder_empty))
            } else {
                dialog.dismiss()
                val isRoot = currentDir is RootFile || RootShellWrapper.isRootPath(currentDir.absolutePath) || currentDir.absolutePath == "/"
                val isSaf = !isRoot && (za.kilowatch.ultimatefilemanager.storage.SafTreeManager.isSafPath(currentDir.absolutePath) || za.kilowatch.ultimatefilemanager.storage.SafTreeManager.hasTreePermissionForPath(ctx, currentDir.absolutePath))
                val newDir = if (isRoot) {
                    val parentPath = currentDir.absolutePath.trimEnd('/')
                    RootFile(parentPath, name, true)
                } else if (za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.canUseShizukuForPath(currentDir.absolutePath)) {
                    za.kilowatch.ultimatefilemanager.storage.ShizukuFile(currentDir.absolutePath, name, true)
                } else if (isSaf) {
                    za.kilowatch.ultimatefilemanager.storage.SafFile(currentDir.absolutePath, name, true)
                } else {
                    File(currentDir, name)
                }
                lifecycleScope.launch(Dispatchers.IO) {
                    val exists = if (isRoot) {
                        RootShellWrapper.exists(newDir.absolutePath)
                    } else if (za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.canUseShizukuForPath(currentDir.absolutePath)) {
                        za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.exists(newDir.absolutePath)
                    } else if (isSaf) {
                        za.kilowatch.ultimatefilemanager.storage.SafTreeManager.exists(ctx, newDir.absolutePath)
                    } else {
                        newDir.exists()
                    }
                    val created = if (exists) {
                        false
                    } else if (isRoot) {
                        RootShellWrapper.mkdir(newDir.absolutePath)
                    } else if (za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.canUseShizukuForPath(currentDir.absolutePath)) {
                        za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.mkdir(newDir.absolutePath)
                    } else if (isSaf) {
                        za.kilowatch.ultimatefilemanager.storage.SafTreeManager.mkdir(ctx, currentDir.absolutePath, name)
                    } else {
                        newDir.mkdirs()
                    }

                    withContext(Dispatchers.Main) {
                        when {
                            exists -> showFeedback(getString(R.string.new_folder_exists))
                            created -> {
                                if (!isRoot) {
                                    try {
                                        val (sid, stype) = za.kilowatch.ultimatefilemanager.indexing
                                            .IndexingRepository.resolveStorageForPath(newDir.absolutePath)
                                            .let { it.first to it.second }
                                        UfmApplication.indexingRepository.indexFile(newDir, sid, stype)
                                    } catch (_: Exception) {}
                                }
                                loadDirectory(currentDir)
                                showFeedback(getString(R.string.new_folder_success))
                            }
                            else -> showFeedback(getString(R.string.new_folder_error))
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
        ctx: Context,
        dialog: androidx.appcompat.app.AlertDialog,
        dialogView: View,
        cardStandard: com.google.android.material.card.MaterialCardView?,
        cardPremium: com.google.android.material.card.MaterialCardView?,
        btnCancel: View?
    ) {
        val white = ctx.getColor(R.color.tv_text_primary)
        val black = ColorblindPalette.focusFillText(ctx)
        val yellow = ColorblindPalette.focusFill(ctx)
        val secondary = ctx.getColor(R.color.tv_text_secondary)

        dialog.window?.setBackgroundDrawable(
            android.graphics.drawable.ColorDrawable(ctx.getColor(R.color.tv_bg_gradient_end))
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
                    card.setCardBackgroundColor(android.content.res.ColorStateList.valueOf(ctx.getColor(R.color.tv_glass_white_10)))
                    card.strokeColor = defaultStrokeColor
                    title?.setTextColor(white)
                    desc?.setTextColor(secondary)
                }
            }
        }

        cardStandard?.let { setupCardFocus(it, ctx.getColor(R.color.tv_glass_border)) }
        cardPremium?.let { setupCardFocus(it, ctx.getColor(R.color.tv_accent)) }
        (dialogView.findViewById<com.google.android.material.card.MaterialCardView>(R.id.cardExportMountedProvider))?.let { setupCardFocus(it, ctx.getColor(R.color.tv_glass_border)) }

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
        val act = activity as? androidx.appcompat.app.AppCompatActivity ?: return
        DocumentProviderExportHelper.showSelectMountedProviderDialog(act, files, mountedProviders) { provider ->
            handleExportToProvider(files, provider)
        }
    }

    private fun handleExportToProvider(files: List<File>, provider: MountedDocumentProvider) {
        val act = activity as? androidx.appcompat.app.AppCompatActivity ?: return
        DocumentProviderExportHelper.handleExportToProvider(
            activity = act,
            files = files,
            provider = provider,
            onExportSingleFile = { file, prov ->
                exportSingleFileToProvider(file, prov)
            },
            onExportZip = { items, prov ->
                exportFilesAsZipToProvider(items, prov)
            },
            onExportShareSheet = { items, prov ->
                DocumentProviderExportHelper.exportFilesViaProviderApp(act, items, prov)
            }
        )
    }

    private fun exportSingleFileToProvider(file: File, provider: MountedDocumentProvider) {
        val act = activity as? androidx.appcompat.app.AppCompatActivity ?: return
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
            DocumentProviderExportHelper.exportFilesViaProviderApp(act, listOf(file), provider)
        }
    }

    private fun exportFilesAsZipToProvider(files: List<File>, provider: MountedDocumentProvider) {
        val act = activity as? androidx.appcompat.app.AppCompatActivity ?: return
        DocumentProviderExportHelper.createZipForExport(
            activity = act,
            files = files,
            provider = provider,
            onComplete = { zipFile ->
                exportSingleFileToProvider(zipFile, provider)
            },
            onError = { e ->
                android.widget.Toast.makeText(act, "Failed to create ZIP: ${e.message}", android.widget.Toast.LENGTH_SHORT).show()
            }
        )
    }

    private fun shareFiles(files: List<File>) {
        if (files.isEmpty()) return
        val ctx = context ?: return
        val isTv = za.kilowatch.ultimatefilemanager.util.DeviceUtils.isTvDevice(ctx)

        val layoutRes = if (isTv) R.layout.dialog_premium_share_chooser_tv else R.layout.dialog_premium_share_chooser
        val dialogView = LayoutInflater.from(ctx).inflate(layoutRes, null)
        val dialog = MaterialAlertDialogBuilder(ctx, R.style.UFM_Dialog)
            .setView(dialogView)
            .create()

        val cardStandardShare = dialogView.findViewById<com.google.android.material.card.MaterialCardView>(R.id.cardStandardShare)
        val cardPremiumShare = dialogView.findViewById<com.google.android.material.card.MaterialCardView>(R.id.cardPremiumShare)
        val cardExportMountedProvider = dialogView.findViewById<com.google.android.material.card.MaterialCardView>(R.id.cardExportMountedProvider)
        val btnCancel = dialogView.findViewById<View>(R.id.btnCancel)

        val mountedProviders = DocumentProviderRepository.getMountedProviders(ctx)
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
                val intent = Intent(ctx, PremiumShareTvActivity::class.java).apply {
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
            setupTvShareChooserFocus(ctx, dialog, dialogView, cardStandardShare, cardPremiumShare, btnCancel)
        }

        dialog.show()
        dialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))
    }

    private fun performStandardShare(files: List<File>) {
        val ctx = context ?: return
        try {
            val uris = ArrayList<Uri>()
            files.forEach { file ->
                uris.add(FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", file))
            }
            val intent = if (uris.size == 1) {
                Intent(Intent.ACTION_SEND).apply {
                    type = MimeTypeMap.getSingleton().getMimeTypeFromExtension(files[0].extension.lowercase()) ?: "*/*"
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
        } catch (_: Exception) {}
    }

    private fun showTargetChooserDialog(files: List<File>) {
        val ctx = context ?: return
        val dialogView = LayoutInflater.from(ctx).inflate((if (za.kilowatch.ultimatefilemanager.util.DeviceUtils.isTvDevice(ctx)) R.layout.dialog_premium_target_chooser_tv else R.layout.dialog_premium_target_chooser), null)
        val dialog = MaterialAlertDialogBuilder(ctx, R.style.UFM_Dialog)
            .setView(dialogView)
            .create()

        val cardTargetTv = dialogView.findViewById<com.google.android.material.card.MaterialCardView>(R.id.cardTargetTv)
        val cardTargetMobilePc = dialogView.findViewById<com.google.android.material.card.MaterialCardView>(R.id.cardTargetMobilePc)
        val btnCancel = dialogView.findViewById<View>(R.id.btnCancel)

        val filePaths = ArrayList(files.map { it.absolutePath })

        cardTargetTv.setOnClickListener {
            dialog.dismiss()
            val intent = Intent(ctx, PremiumShareActivity::class.java).apply {
                putStringArrayListExtra("files", filePaths)
                putExtra("target_type", "tv")
            }
            startActivity(intent)
            fileAdapter.exitSelectionMode()
        }

        cardTargetMobilePc.setOnClickListener {
            dialog.dismiss()
            val intent = Intent(ctx, PremiumShareActivity::class.java).apply {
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

    // --- Storage Usage Bars -------------------------------------------------
    private var usageBarsJob: kotlinx.coroutines.Job? = null

    /**
     * Enables/disables usage bars for [path]. Active only when the user enabled the feature
     * (global or per-folder) AND the storage is fully indexed. Room work runs on IO.
     */
    private fun refreshUsageBars(path: String) {
        usageBarsJob?.cancel()
        if (::fileAdapter.isInitialized) fileAdapter.resetUsageBars() // drop stale stats from the previous directory
        val appCtx = context ?: return
        val active = !path.startsWith("saf://") &&
            UsageBarsHelper.isEnabled(appCtx, path) && UsageBarsHelper.isIndexed(path)
        if (!active) {
            if (::fileAdapter.isInitialized) fileAdapter.setUsageStats(false, emptyMap())
            return
        }
        usageBarsJob = viewLifecycleOwner.lifecycleScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val stats = try { UsageBarsHelper.load(appCtx, path) } catch (_: Exception) { emptyMap() }
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                // Discard results if the user navigated away meanwhile
                if (currentDir.absolutePath.trimEnd('/') == path.trimEnd('/')) {
                    if (::fileAdapter.isInitialized) fileAdapter.setUsageStats(true, stats, path)
                }
            }
        }
    }
    private fun showSortFilterSheet() {
        val ctx = context ?: return
        val sheet = SortFilterSheet()
        sheet.currentSortMode = sortMode
        sheet.currentSortOrder = sortOrder
        sheet.currentFilterType = filterType
        sheet.currentDateFilter = currentDateFilter
        sheet.currentSizeFilter = currentSizeFilter
        sheet.isSearchMode = isSearchActive
        sheet.currentGroupByDate = za.kilowatch.ultimatefilemanager.settings.DateGroupPreferenceManager.isEnabled(ctx)
        sheet.activeTags = activeTagsFilter

        val folderKey = SortFilterPreferenceManager.folderKey(currentDir.absolutePath)
        sheet.currentFolderKey = folderKey
        sheet.currentFolderDisplayPath = currentDir.absolutePath
        val hasFolderOverride = SortFilterPreferenceManager.hasFolderOverride(ctx, currentDir.absolutePath)
        sheet.currentScope = if (hasFolderOverride) SortFilterSheet.Scope.FOLDER else SortFilterSheet.Scope.GLOBAL
        
        val activeState = if (hasFolderOverride) {
            SortFilterPreferenceManager.loadForPath(ctx, currentDir.absolutePath)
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
            za.kilowatch.ultimatefilemanager.settings.ScrollingTextPreferenceManager.isShowFileExtensions(ctx)
        }
        sheet.currentViewMode = activeState?.viewMode
        sheet.currentIsRecursive = activeState?.isRecursive ?: false

        // Storage Usage Bars toggle: only offered on indexed storage
        sheet.usageBarsAvailable = !isSearchActive && UsageBarsHelper.isIndexed(currentDir.absolutePath)
        sheet.currentUsageBars = UsageBarsHelper.isEnabled(ctx, currentDir.absolutePath)

        sheet.onApply = { mode, order, filter, dateFilter, sizeFilter, showHidden, groupByDate, tags, scope, selectedViewMode, isRecursive, showExtensions ->
            if (sheet.usageBarsAvailable) {
                UsageBarsHelper.save(ctx, currentDir.absolutePath, scope == SortFilterSheet.Scope.FOLDER, sheet.chosenUsageBars, sheet.pendingPrevSort)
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
                za.kilowatch.ultimatefilemanager.settings.ScrollingTextPreferenceManager.setShowFileExtensions(ctx, showExtensions)
            } else {
                folderSpecificShowHidden = showHidden
                folderSpecificShowExtensions = showExtensions
            }
            if (::fileAdapter.isInitialized) {
                fileAdapter.showExtensionsOverride = folderSpecificShowExtensions
                fileAdapter.notifyDataSetChanged()
            }

            if (!isSearchActive) {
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
                            ctx, folderKey, currentDir.absolutePath, state, isNetwork = false)
                    } else {
                        SortFilterPreferenceManager.saveGlobal(ctx, state)
                        ViewModeManager.save(ctx, selectedViewMode)
                        // When switching to global, remove any existing folder override
                        SortFilterPreferenceManager.clearFolderSpecific(ctx, folderKey)
                    }
                    val hasFolderOverrideNow = SortFilterPreferenceManager.hasFolderOverride(ctx, currentDir.absolutePath)
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                        updateSortBadge(hasFolderOverrideNow)
                    }
                }
            }

            if (groupByDate != za.kilowatch.ultimatefilemanager.settings.DateGroupPreferenceManager.isEnabled(ctx)) {
                za.kilowatch.ultimatefilemanager.settings.DateGroupPreferenceManager.setEnabled(ctx, groupByDate)
                fileAdapter.isGroupedByDate = groupByDate
            }
            applyViewMode(selectedViewMode)
            if (isSearchActive && rawSearchResults != null) {
                applySearchResultsFilterAndSort()
            } else {
                loadDirectory(currentDir)
            }
        }
        sheet.show(parentFragmentManager, SortFilterSheet.TAG)
    }

    /**
     * Updates the sort button tint to indicate whether a folder-specific sort override is active.
     * A coloured tint (accent) signals an active override; the default tint means global.
     */
    private fun updateSortBadge(hasFolderOverride: Boolean) {
        val ctx = context ?: return
        val btn = btnSort ?: return
        val isTv = za.kilowatch.ultimatefilemanager.util.DeviceUtils.isTvDevice(ctx)
        if (hasFolderOverride) {
            btn.imageTintList = android.content.res.ColorStateList.valueOf(
                if (isTv) ColorblindPalette.focusFill(ctx) else ctx.getColor(R.color.ufm_primary))
        } else {
            btn.imageTintList = android.content.res.ColorStateList.valueOf(
                ctx.getColor(if (isTv) za.kilowatch.ultimatefilemanager.R.color.tv_text_primary else za.kilowatch.ultimatefilemanager.R.color.mobile_icon_tint))
        }
    }

    interface FileOperationsListener {
        fun onDeleteRequested(fragment: FileBrowserFragment, files: List<File>)
        fun onCopyRequested(fragment: FileBrowserFragment, files: List<File>)
        fun onMoveRequested(fragment: FileBrowserFragment, files: List<File>)
        fun onRenameRequested(fragment: FileBrowserFragment, file: File?)
        fun onPasteRequested(fragment: FileBrowserFragment, destination: File)
        fun onSelectionChanged(fragment: FileBrowserFragment, isSelectionMode: Boolean, count: Int, isAllSelected: Boolean) {}
    }

    fun getCurrentDir() = currentDir
    fun getRootPath(): String = rootPath
    fun getStorageLabel(): String = storageLabel
    fun getSelectedFiles(): List<File> = if (::fileAdapter.isInitialized) fileAdapter.getSelectedFiles() else emptyList()
    fun isSelectionMode(): Boolean = if (::fileAdapter.isInitialized) fileAdapter.isSelectionMode else false
    fun getSelectedCount(): Int = if (::fileAdapter.isInitialized) fileAdapter.getSelectedFiles().size else 0
    fun isAllSelected(): Boolean = if (::fileAdapter.isInitialized) fileAdapter.isAllSelected() else false
    fun selectAll() {
        if (::fileAdapter.isInitialized) fileAdapter.selectAll()
    }
    fun deselectAll() {
        if (::fileAdapter.isInitialized) fileAdapter.deselectAll()
    }
    fun exitSelectionMode() {
        if (::fileAdapter.isInitialized) fileAdapter.exitSelectionMode()
    }
    fun refresh() = loadDirectory(currentDir)
    fun getStorageId() = storageId
    fun getTabId(): String = arguments?.getString(ARG_TAB_ID) ?: ""
    fun getStorageType() = storageType
    fun navigateTo(directory: File) {
        saveCurrentFolderScroll()
        loadDirectory(directory)
    }
    fun search(query: String) {
        performSearch(query)
    }
    fun openSortFilterSheet() {
        showSortFilterSheet()
    }
    fun openViewModeDialog() {
        val currentMode = if (::fileAdapter.isInitialized) fileAdapter.viewMode else ViewModeManager.load(requireContext())
        ViewModeManager.showSelectionDialog(requireContext(), currentMode) { selectedMode ->
            val folderKey = SortFilterPreferenceManager.folderKey(currentDir.absolutePath)
            if (SortFilterPreferenceManager.hasFolderOverride(requireContext(), currentDir.absolutePath)) {
                lifecycleScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                    val state = SortFilterPreferenceManager.loadForPath(requireContext(), currentDir.absolutePath)
                    if (state != null) {
                        SortFilterPreferenceManager.saveFolderSpecific(
                            requireContext(), folderKey, currentDir.absolutePath,
                            state.copy(viewMode = selectedMode), isNetwork = false
                        )
                    }
                }
            } else {
                ViewModeManager.save(requireContext(), selectedMode)
            }
            applyViewMode(selectedMode)
        }
    }

    private fun performExtractHere(files: List<File>) {
        showExtractOptions(files)
    }

    private fun showExtractOptions(files: List<File>) {
        val archives = files.filter { za.kilowatch.ultimatefilemanager.archive.ArchiveManager.isSupportedArchive(it) }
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
        dialog.show(parentFragmentManager, za.kilowatch.ultimatefilemanager.archive.ExtractOptionsDialog.TAG)
    }

    private fun promptExtractToNewFolder(archives: List<File>) {
        val ctx = context ?: return
        if (archives.isEmpty()) return
        val defaultName = if (archives.size == 1) za.kilowatch.ultimatefilemanager.archive.ArchiveManager.getArchiveBaseName(archives.first().name) else "Extracted"
        val isOnTv = DeviceUtils.isTvDevice(ctx)

        val layoutRes = if (isOnTv) R.layout.dialog_create_folder_tv else R.layout.dialog_create_folder
        val dialogView = LayoutInflater.from(ctx).inflate(layoutRes, null)
        val edtFolderName = dialogView.findViewById<com.google.android.material.textfield.TextInputEditText>(R.id.edtFolderName)
        val txtTitle = dialogView.findViewById<TextView>(R.id.txtTitle)
        val btnCreate = dialogView.findViewById<com.google.android.material.button.MaterialButton>(R.id.btnCreate)
        val btnCancel = dialogView.findViewById<View>(R.id.btnCancel)

        txtTitle?.setText(R.string.extract_new_folder_title)
        btnCreate?.setText(R.string.extract_to_new_folder)
        edtFolderName?.hint = getString(R.string.extract_new_folder_hint)
        edtFolderName?.setText(defaultName)
        edtFolderName?.selectAll()

        val dialog = MaterialAlertDialogBuilder(ctx, R.style.UFM_Dialog)
            .setView(dialogView)
            .setCancelable(true)
            .create()

        btnCancel?.setOnClickListener {
            dialog.dismiss()
        }

        btnCreate?.setOnClickListener {
            val name = edtFolderName?.text?.toString()?.trim().orEmpty()
            if (name.isEmpty()) {
                android.widget.Toast.makeText(ctx, getString(R.string.new_folder_empty), android.widget.Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            dialog.dismiss()
            val isCurrentSaf = currentDir is za.kilowatch.ultimatefilemanager.storage.SafFile ||
                              za.kilowatch.ultimatefilemanager.storage.SafTreeManager.isSafPath(currentDir.absolutePath) ||
                              za.kilowatch.ultimatefilemanager.storage.SafTreeManager.hasTreePermissionForPath(ctx, currentDir.absolutePath)
            val newDir = if (isCurrentSaf) {
                za.kilowatch.ultimatefilemanager.storage.SafTreeManager.mkdir(ctx, currentDir.absolutePath, name)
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

        if (::fileAdapter.isInitialized) {
            fileAdapter.exitSelectionMode()
        }

        val ctx = context ?: return
        val act = activity ?: return
        val progressDialog = ArchiveProgressDialog(act)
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
                File(ctx.cacheDir, "extract_temp_${System.currentTimeMillis()}").apply { mkdirs() }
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
                                             za.kilowatch.ultimatefilemanager.storage.SafTreeManager.hasTreePermissionForPath(ctx, customDestFolder.absolutePath)
                            if (archives.size > 1) {
                                val subName = za.kilowatch.ultimatefilemanager.archive.ArchiveManager.getArchiveBaseName(archive.name)
                                if (isCustomSaf) {
                                    za.kilowatch.ultimatefilemanager.storage.SafTreeManager.mkdir(ctx, customDestFolder.absolutePath, subName)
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
                                             za.kilowatch.ultimatefilemanager.storage.SafTreeManager.hasTreePermissionForPath(ctx, baseParent.absolutePath)
                            if (archives.size > 1) {
                                val subName = za.kilowatch.ultimatefilemanager.archive.ArchiveManager.getArchiveBaseName(archive.name)
                                if (isParentSaf) {
                                    za.kilowatch.ultimatefilemanager.storage.SafTreeManager.mkdir(ctx, baseParent.absolutePath, subName)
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
                            val act = activity ?: break
                            val result = za.kilowatch.ultimatefilemanager.archive.ArchiveManager.extract(
                                context = ctx,
                                archiveFile = archive,
                                destDir = targetDest,
                                password = password,
                                onArchiveProgress = { progress ->
                                    activity?.runOnUiThread { progressDialog.update(progress) }
                                },
                                onProgress = {},
                                onConflict = { file, isFolder, destSizeBytes, applyToAllRef ->
                                    za.kilowatch.ultimatefilemanager.util.TransferConflictHelper.showConflictDialog(
                                        act,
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
                                    Exception(za.kilowatch.ultimatefilemanager.archive.RarArchiveEngine.formatUserError(ctx, ex), ex)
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
                                            android.widget.Toast.makeText(ctx, R.string.invalid_password, android.widget.Toast.LENGTH_SHORT).show()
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
                                            dialog.show(parentFragmentManager, za.kilowatch.ultimatefilemanager.archive.PasswordPromptDialog.TAG)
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
                android.widget.Toast.makeText(ctx, R.string.archive_cancelled, android.widget.Toast.LENGTH_SHORT).show()
                return@launch
            }

            if (isSelectFolderMode && tempExtractDir != null) {
                if (extractedCount > 0) {
                    val extractedFiles = tempExtractDir.listFiles()?.toList() ?: emptyList()
                    if (extractedFiles.isNotEmpty()) {
                        za.kilowatch.ultimatefilemanager.storage.FileClipboard.setExtract(extractedFiles, tempExtractDir)
                        updatePasteFab()
                        android.widget.Toast.makeText(ctx, R.string.extract_staged_snackbar, android.widget.Toast.LENGTH_LONG).show()
                    } else {
                        tempExtractDir.deleteRecursively()
                        android.widget.Toast.makeText(ctx, getString(R.string.extract_error, "No files extracted"), android.widget.Toast.LENGTH_SHORT).show()
                    }
                } else {
                    tempExtractDir.deleteRecursively()
                    if (lastError != null) {
                        android.widget.Toast.makeText(ctx, getString(R.string.extract_error, lastError?.message ?: "Extraction failed"), android.widget.Toast.LENGTH_SHORT).show()
                    }
                }
            } else {
                loadDirectory(currentDir)
                if (extractedCount > 0) {
                    android.widget.Toast.makeText(ctx, getString(R.string.extract_success, extractedCount), android.widget.Toast.LENGTH_SHORT).show()
                } else if (lastError != null) {
                    android.widget.Toast.makeText(ctx, getString(R.string.extract_error, lastError?.message ?: "Extraction failed"), android.widget.Toast.LENGTH_SHORT).show()
                }
            }
        }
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

    private fun showDrivePicker() {
        val drives = StorageBrowserActivity.getConnectedStorages(requireContext())
        if (drives.isEmpty()) return

        val names = drives.map { it.label }.toTypedArray()
        val dialog = MaterialAlertDialogBuilder(requireContext(), R.style.UFM_Dialog)
            .setTitle(R.string.select_drive)
            .setItems(names) { _, which ->
                val drive = drives[which]
                rootPath = drive.mountPath
                storageLabel = drive.label
                val resolved = IndexingRepository.resolveStorageForPath(rootPath)
                storageId = resolved.first
                storageType = resolved.second
                val target = if (rootPath == "/" || RootShellWrapper.isRootPath(rootPath)) {
                    RootFile(rootPath, true)
                } else {
                    File(rootPath)
                }
                loadDirectory(target)
            }
            .create()
        dialog.show()
        dialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))
    }
    private fun toggleSearch() {
        val btnToggle = btnSearchToggle ?: return
        val searchEdit = edtSearch ?: return
        val searchRow = layoutSearchRow ?: return

        isSearchVisible = !isSearchVisible
        searchRow.visibility = if (isSearchVisible) View.VISIBLE else View.GONE
        
        if (DeviceUtils.isTvDevice(requireContext())) {
            val color = if (isSearchVisible) ColorblindPalette.statusSuccess(requireContext())
                         else ColorblindPalette.denied(requireContext())
            btnToggle.imageTintList = android.content.res.ColorStateList.valueOf(color)
        }
        
        if (isSearchVisible) {
            searchEdit.requestFocus()
            val imm = requireContext().getSystemService(android.content.Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager
            imm.showSoftInput(searchEdit, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
        } else {
            searchEdit.setText("")
            val imm = requireContext().getSystemService(android.content.Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager
            imm.hideSoftInputFromWindow(searchEdit.windowToken, 0)
            isSearchActive = false
            rawSearchResults = null
            loadDirectory(currentDir)
        }
    }

    private fun loadMoreSearchResults() {
        val ctx = context ?: return
        if (!isSearchActive || isLoadingMoreSearch || !hasMoreSearchResults || currentSearchQuery.isEmpty()) return
        val batchSize = SearchResultsLimitManager.getSearchLimit(ctx)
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
        val ctx = context ?: return
        val batchSize = SearchResultsLimitManager.getSearchLimit(ctx)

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
                        val ctx = context
                        if (ctx != null && za.kilowatch.ultimatefilemanager.storage.SafTreeManager.isSaf(ctx, it.path)) {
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
                        val ctx = context
                        if (file is za.kilowatch.ultimatefilemanager.storage.SafFile && ctx != null) {
                            za.kilowatch.ultimatefilemanager.storage.SafTreeManager.exists(ctx, file.absolutePath)
                        } else {
                            file.exists() || (ctx != null && za.kilowatch.ultimatefilemanager.storage.SafTreeManager.exists(ctx, file.absolutePath))
                        }
                    }
                } else {
                    val isSaf = currentDir is za.kilowatch.ultimatefilemanager.storage.SafFile ||
                                za.kilowatch.ultimatefilemanager.storage.SafTreeManager.isSafPath(currentDir.absolutePath) ||
                                (context != null && za.kilowatch.ultimatefilemanager.storage.SafTreeManager.hasTreePermissionForPath(requireContext(), currentDir.absolutePath))
                    if (isSaf) {
                        val safResults = za.kilowatch.ultimatefilemanager.storage.SafTreeManager.searchSaf(
                            requireContext(), currentDir.absolutePath, query, maxResults = batchSize * (offset / batchSize + 1)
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
    private fun updateEmptyState(isEmpty: Boolean) {
        val imgRootErrorIcon = view?.findViewById<ImageView>(R.id.imgRootErrorIcon)
        if (isEmpty) {
            layoutEmpty.visibility = View.VISIBLE
            recyclerFiles.visibility = View.GONE

            val ctx = context
            val layoutProtected = view?.findViewById<View>(R.id.layoutProtectedPrompt)
            val txtEmptyFolder = view?.findViewById<View>(R.id.txtEmptyFolder)
            val txtProtectedTitle = view?.findViewById<TextView>(R.id.txtProtectedTitle)
            val txtProtectedDesc = view?.findViewById<TextView>(R.id.txtProtectedDesc)
            val btnEnableElevated = view?.findViewById<com.google.android.material.button.MaterialButton>(R.id.btnEnableElevated)
            val btnGrantSaf = view?.findViewById<com.google.android.material.button.MaterialButton>(R.id.btnGrantSaf)

            val rootErr = lastRootError
            if (rootErr != null && ctx != null) {
                lottieEmptyFolder?.cancelAnimation()
                lottieEmptyFolder?.visibility = View.GONE
                imgRootErrorIcon?.visibility = View.VISIBLE
                layoutProtected?.visibility = View.VISIBLE
                txtEmptyFolder?.visibility = View.GONE
                txtProtectedTitle?.text = ctx.getString(R.string.root_error_title)
                val baseDesc = when (rootErr.reason) {
                    RootFailureReason.ROOT_DISABLED -> ctx.getString(R.string.root_error_desc_disabled)
                    RootFailureReason.NOT_AUTHORIZED,
                    RootFailureReason.SHELL_UNAVAILABLE,
                    RootFailureReason.PERMISSION_DENIED -> ctx.getString(R.string.root_error_desc_denied_guidance)
                    RootFailureReason.PARSE_FAILED -> ctx.getString(R.string.root_error_desc_parse_failed)
                    RootFailureReason.TIMEOUT -> ctx.getString(R.string.root_error_desc_timeout)
                    RootFailureReason.COMMAND_FAILED -> ctx.getString(R.string.root_error_desc_generic)
                }
                val diagLine = buildString {
                    append("\n\n")
                    append(ctx.getString(R.string.root_error_code_summary, rootErr.reason.name, rootErr.exitCode))
                    if (rootErr.detail.isNotBlank()) {
                        append("\n${rootErr.detail.take(140)}")
                    }
                }
                txtProtectedDesc?.text = baseDesc + diagLine
                btnEnableElevated?.visibility = View.VISIBLE
                btnEnableElevated?.isEnabled = true
                btnEnableElevated?.text = if (rootErr.reason == RootFailureReason.ROOT_DISABLED) {
                    ctx.getString(R.string.root_enable_and_retry)
                } else {
                    ctx.getString(R.string.root_error_retry)
                }
                btnEnableElevated?.setIconResource(R.drawable.ic_refresh)
                btnEnableElevated?.setOnClickListener {
                    btnEnableElevated.isEnabled = false
                    za.kilowatch.ultimatefilemanager.settings.RootPreferenceManager.requestAndEnableRootAccess(ctx) { granted, _ ->
                        if (!isAdded) return@requestAndEnableRootAccess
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
                btnGrantSaf?.text = ctx.getString(R.string.root_copy_diagnostics)
                btnGrantSaf?.setOnClickListener {
                    val report = za.kilowatch.ultimatefilemanager.util.RootDetector.buildDiagnosticReport(ctx, rootErr)
                    val clipboard = ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
                    clipboard?.setPrimaryClip(android.content.ClipData.newPlainText(ctx.getString(R.string.root_details_title), report))
                    android.widget.Toast.makeText(ctx, R.string.root_diagnostics_copied, android.widget.Toast.LENGTH_SHORT).show()
                }
                return
            }

            val elevatedErr = lastElevatedError
            if (elevatedErr != null && ctx != null && za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.isProtectedPath(currentDir.absolutePath)) {
                lottieEmptyFolder?.cancelAnimation()
                lottieEmptyFolder?.visibility = View.GONE
                imgRootErrorIcon?.visibility = View.VISIBLE
                layoutProtected?.visibility = View.VISIBLE
                txtEmptyFolder?.visibility = View.GONE
                txtProtectedTitle?.text = when (elevatedErr.reason) {
                    za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.ElevatedFailureReason.PERMISSION_DENIED ->
                        ctx.getString(R.string.elevated_error_title_restricted)
                    za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.ElevatedFailureReason.NOT_CONNECTED ->
                        ctx.getString(R.string.elevated_error_title_disconnected)
                    za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.ElevatedFailureReason.PATH_NOT_FOUND,
                    za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.ElevatedFailureReason.COMMAND_FAILED ->
                        ctx.getString(R.string.elevated_error_title_failed)
                }
                val baseDesc = when (elevatedErr.reason) {
                    za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.ElevatedFailureReason.PERMISSION_DENIED ->
                        ctx.getString(R.string.elevated_error_desc_restricted)
                    za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.ElevatedFailureReason.NOT_CONNECTED ->
                        ctx.getString(R.string.elevated_error_desc_disconnected)
                    za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.ElevatedFailureReason.PATH_NOT_FOUND ->
                        ctx.getString(R.string.elevated_error_desc_not_found)
                    za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.ElevatedFailureReason.COMMAND_FAILED ->
                        ctx.getString(R.string.elevated_error_desc_failed)
                }
                val diagLine = buildString {
                    append("\n\n")
                    append(ctx.getString(R.string.elevated_error_diag_summary, elevatedErr.backendLabel, elevatedErr.reason.name, elevatedErr.exitCode))
                    if (elevatedErr.detail.isNotBlank()) {
                        append("\n${elevatedErr.detail.take(140)}")
                    }
                }
                txtProtectedDesc?.text = baseDesc + diagLine
                btnEnableElevated?.visibility = View.VISIBLE
                btnEnableElevated?.isEnabled = true
                if (elevatedErr.reason == za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.ElevatedFailureReason.NOT_CONNECTED) {
                    btnEnableElevated?.text = ctx.getString(R.string.elevated_error_manage)
                    btnEnableElevated?.setIconResource(R.drawable.ic_shield_protected)
                    btnEnableElevated?.setOnClickListener {
                        startActivity(Intent(ctx, za.kilowatch.ultimatefilemanager.ui.elevated.ElevatedAccessActivity::class.java))
                    }
                } else {
                    btnEnableElevated?.text = ctx.getString(R.string.elevated_error_retry)
                    btnEnableElevated?.setIconResource(R.drawable.ic_refresh)
                    btnEnableElevated?.setOnClickListener {
                        za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.invalidateMountCaches()
                        lastElevatedError = null
                        loadDirectory(currentDir)
                    }
                }
                val canOfferSaf = elevatedErr.reason == za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.ElevatedFailureReason.PERMISSION_DENIED &&
                    android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
                    za.kilowatch.ultimatefilemanager.storage.SafTreeManager.isDocumentTreePickerAvailable(ctx)
                btnGrantSaf?.visibility = View.VISIBLE
                if (canOfferSaf) {
                    btnGrantSaf?.text = ctx.getString(R.string.protected_folder_btn_saf)
                    btnGrantSaf?.setIconResource(R.drawable.ic_folder)
                    btnGrantSaf?.setOnClickListener {
                        launchSafTreePicker(currentDir.absolutePath)
                    }
                } else {
                    btnGrantSaf?.icon = null
                    btnGrantSaf?.text = ctx.getString(R.string.elevated_copy_diagnostics)
                    btnGrantSaf?.setOnClickListener {
                        za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.copyDiagnosticsToClipboard(
                            ctx,
                            currentDir.absolutePath,
                            elevatedErr
                        )
                    }
                }
                return
            }

            imgRootErrorIcon?.visibility = View.GONE
            val lottie = lottieEmptyFolder
                ?: (view?.findViewById<android.view.ViewStub>(R.id.stubLottieEmptyFolder)?.inflate() as? com.airbnb.lottie.LottieAnimationView)
                    ?.also { lottieEmptyFolder = it }
            lottie?.visibility = View.VISIBLE
            lottie?.playAnimation()

            val isProtected = za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.isProtectedPath(currentDir.absolutePath)
            val canUseShizuku = isProtected && za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.canUseShizukuForPath(currentDir.absolutePath)
            val hasSaf = ctx != null && (za.kilowatch.ultimatefilemanager.storage.SafTreeManager.isSafPath(currentDir.absolutePath) || za.kilowatch.ultimatefilemanager.storage.SafTreeManager.hasTreePermissionForPath(ctx, currentDir.absolutePath))
            val hasRoot = currentDir is za.kilowatch.ultimatefilemanager.storage.RootFile ||
                    (ctx != null && za.kilowatch.ultimatefilemanager.settings.RootPreferenceManager.isRootEnabled(ctx) &&
                     za.kilowatch.ultimatefilemanager.storage.RootShellWrapper.isAuthorized(ctx))

            if (isProtected && !canUseShizuku && !hasSaf && !hasRoot && ctx != null) {
                layoutProtected?.visibility = View.VISIBLE
                txtEmptyFolder?.visibility = View.GONE
                txtProtectedTitle?.text = ctx.getString(R.string.protected_folder_title)
                txtProtectedDesc?.text = ctx.getString(R.string.protected_folder_desc)
                btnEnableElevated?.visibility = View.VISIBLE
                btnEnableElevated?.text = ctx.getString(R.string.protected_folder_btn_shizuku)
                btnEnableElevated?.setIconResource(R.drawable.ic_shield_protected)
                btnEnableElevated?.setOnClickListener {
                    // No isTv branch — ElevatedAccessActivity selects its own layout. Note this is a
                    // Fragment: it launches the Activity, it does not cast to any browser Activity.
                    startActivity(
                        Intent(
                            ctx,
                            za.kilowatch.ultimatefilemanager.ui.elevated.ElevatedAccessActivity::class.java
                        )
                    )
                }
                btnGrantSaf?.visibility = View.VISIBLE
                btnGrantSaf?.text = ctx.getString(R.string.protected_folder_btn_saf)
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

    private fun showGoToPathDialog() {
        val ctx = context ?: return
        val initial = if (::currentDir.isInitialized) currentDir.absolutePath else null
        za.kilowatch.ultimatefilemanager.ui.UfmDialogHelper.showGoToPath(ctx, initial) { inputPath ->
            val target = File(inputPath)
            if (target.exists() && target.isDirectory) {
                loadDirectory(target)
            } else if (za.kilowatch.ultimatefilemanager.storage.SafTreeManager.hasTreePermissionForPath(ctx, inputPath)) {
                loadDirectory(File(inputPath))
            } else {
                showFeedback(getString(R.string.go_to_path_invalid))
            }
        }
    }

    fun showFavoriteDialog(file: File) {
        val ctx = context ?: return
        za.kilowatch.ultimatefilemanager.shortcuts.FavoriteDialogHelper.showAddFavoriteDialog(
            context = ctx,
            activity = activity,
            originalName = file.name,
            path = file.absolutePath,
            isFolder = file.isDirectory,
            isNetwork = false,
            focusSaveOnTv = true,
            onValidationError = { msg -> showPremiumSnackbar(msg) },
            onSaved = {
                fileAdapter.refreshFavorites(ctx)
                fileAdapter.notifyItemRangeChanged(0, fileAdapter.itemCount)
                fileAdapter.exitSelectionMode()
                showPremiumSnackbar(ctx.getString(R.string.favorite_added))
            }
        )
    }

    fun showArchiveOptions(files: List<File>) {
        val dialog = ArchiveOptionsDialog()
        dialog.setOnConfirm { filename, format, password, useCurrentFolder ->
            if (useCurrentFolder) {
                performCompression(files, currentDir, filename, format, password)
            } else {
                pendingCompressSourceFiles = files
                pendingCompressFileName    = filename
                pendingCompressFormat      = format
                pendingCompressPassword    = password
                pickDestinationFolder { destDir ->
                    performCompression(files, destDir, filename, format, password)
                }
            }
        }
        dialog.show(parentFragmentManager, "ArchiveOptions")
    }

    private fun pickDestinationFolder(callback: (File) -> Unit) {
        onFolderPicked = callback
        val intent = Intent(requireContext(), StorageBrowserActivity::class.java).apply {
            putExtra(StorageBrowserActivity.EXTRA_COMPRESS_DEST_PICKER, true)
        }
        folderPickerLauncher.launch(intent)
    }

    private fun performCompression(sourceFiles: List<File>, destDir: File, customFileName: String, format: ArchiveManager.Format, password: String?) {
        val act = activity ?: return
        val ctx = context ?: return
        val fileName = customFileName
        val extension = format.displayName
        val isDestSaf = destDir is za.kilowatch.ultimatefilemanager.storage.SafFile ||
                        za.kilowatch.ultimatefilemanager.storage.SafTreeManager.isSafPath(destDir.absolutePath) ||
                        za.kilowatch.ultimatefilemanager.storage.SafTreeManager.hasTreePermissionForPath(ctx, destDir.absolutePath)

        var destFile = if (isDestSaf) {
            za.kilowatch.ultimatefilemanager.storage.SafFile(za.kilowatch.ultimatefilemanager.storage.SafTreeManager.getSafChildPath(destDir.absolutePath, "$fileName$extension"))
        } else {
            File(destDir, "$fileName$extension")
        }
        var counter = 1
        if (isDestSaf) {
            while (za.kilowatch.ultimatefilemanager.storage.SafTreeManager.exists(ctx, destFile.absolutePath)) {
                destFile = za.kilowatch.ultimatefilemanager.storage.SafFile(za.kilowatch.ultimatefilemanager.storage.SafTreeManager.getSafChildPath(destDir.absolutePath, "$fileName ($counter)$extension"))
                counter++
            }
        } else {
            while (destFile.exists()) {
                destFile = File(destDir, "$fileName ($counter)$extension")
                counter++
            }
        }

        val progressDialog = ArchiveProgressDialog(act).apply {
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
                    context = ctx,
                    sourceFiles = sourceFiles,
                    destFile = destFile,
                    password = password,
                    format = format,
                    onArchiveProgress = { progress ->
                        activity?.runOnUiThread { progressDialog.update(progress) }
                    },
                    onProgress = {}
                )
                withContext(Dispatchers.Main) {
                    progressDialog.dismiss()
                    fileAdapter.exitSelectionMode()
                    loadDirectory(currentDir)
                    showPremiumSnackbar(getString(R.string.compression_completed_destfilename, destFile.name))
                    lifecycleScope.launch(Dispatchers.IO) {
                        syncFolderWithIndex(destDir)
                    }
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

    private fun performNetworkUploadCompress(
        sourceFiles: List<File>,
        share: NetworkShare,
        remotePath: String,
        customFileName: String,
        format: ArchiveManager.Format,
        password: String?
    ) {
        val ctx = context ?: return
        val dialogView = android.widget.LinearLayout(ctx).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(48, 32, 48, 8)
        }
        val statusText = android.widget.TextView(ctx).apply {
            text = getString(R.string.compressing_2)
            textSize = 14f
        }
        val dialogProgress = android.widget.ProgressBar(ctx, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = false; max = 100; progress = 0
            layoutParams = android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                android.widget.LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = 16; bottomMargin = 8 }
        }
        dialogView.addView(statusText)
        dialogView.addView(dialogProgress)

        val dialog = MaterialAlertDialogBuilder(ctx, R.style.UFM_Dialog)
            .setTitle(R.string.compressing_uploading)
            .setView(dialogView)
            .setCancelable(false)
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        dialog.show()

        val job = lifecycleScope.launch(Dispatchers.IO) {
            val extension = format.displayName
            val archiveName = "$customFileName$extension"
            val tempArchive = File(ctx.cacheDir, "comp_upload_${System.currentTimeMillis()}$extension")

            try {
                ArchiveManager.compress(
                    context = ctx,
                    sourceFiles = sourceFiles,
                    destFile = tempArchive,
                    password = password,
                    format = format,
                    onArchiveProgress = { progress ->
                        activity?.runOnUiThread {
                            dialogProgress.progress = progress.percentage
                            statusText.text = "${getString(R.string.archive_progress_compressing)} ${progress.percentage}%"
                        }
                    },
                    onProgress = {}
                )

                withContext(Dispatchers.Main) {
                    statusText.text = getString(R.string.uploading_to_sharename, share.name)
                    dialogProgress.isIndeterminate = true
                }

                val cleanRemotePath = stripSharePrefix(share, remotePath)
                val destPath = if (cleanRemotePath.isEmpty()) archiveName else "$cleanRemotePath/$archiveName"
                val inStream = tempArchive.inputStream()
                try {
                    when (share.type) {
                        ShareType.TV ->
                            za.kilowatch.ultimatefilemanager.network.TvShareClient.uploadStream(share, destPath, inStream, tempArchive.length())
                        ShareType.SMB ->
                            za.kilowatch.ultimatefilemanager.network.SmbShareClient.openOutputStream(share, destPath)
                                .use { out -> inStream.copyTo(out) }
                        ShareType.FTP ->
                            za.kilowatch.ultimatefilemanager.network.FtpShareClient.openOutputStream(share, destPath)
                                .use { out -> inStream.copyTo(out) }
                        ShareType.SFTP, ShareType.SCP ->
                            za.kilowatch.ultimatefilemanager.network.SshShareClient.openOutputStream(share, destPath)
                                .use { out -> inStream.copyTo(out) }
                        ShareType.ONEDRIVE ->
                            za.kilowatch.ultimatefilemanager.network.OnedriveShareClient.openOutputStream(share, destPath)
                                .use { out -> inStream.copyTo(out) }
                        ShareType.GOOGLE_DRIVE ->
                            za.kilowatch.ultimatefilemanager.network.GoogleDriveShareClient.openOutputStream(share, destPath)
                                .use { out -> inStream.copyTo(out) }
                        ShareType.DROPBOX ->
                            za.kilowatch.ultimatefilemanager.network.DropboxShareClient.openOutputStream(share, destPath)
                                .use { out -> inStream.copyTo(out) }
                        ShareType.AWS_S3, ShareType.IDRIVE_E2 ->
                            za.kilowatch.ultimatefilemanager.network.S3ShareClient.openOutputStream(share, destPath)
                                .use { out -> inStream.copyTo(out) }
                        ShareType.WEBDAV ->
                            za.kilowatch.ultimatefilemanager.network.WebDavShareClient.openOutputStream(share, destPath)
                                .use { out -> inStream.copyTo(out) }
                        ShareType.NFS ->
                            za.kilowatch.ultimatefilemanager.network.NfsShareClient.openOutputStream(share, destPath)
                                .use { out -> inStream.copyTo(out) }
                        ShareType.DLNA -> throw UnsupportedOperationException("DLNA is read-only")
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

    private fun resolveShareById(id: String): NetworkShare? {
        val ctx = context ?: return null
        val fromRepo = NetworkShareRepository.getInstance(ctx).getById(id)
        if (fromRepo != null) return fromRepo
        val dev = PairingManager.getInstance(ctx).getPairedDevice(id)
        if (dev != null) return NetworkShare(
            id = dev.deviceId, name = dev.name,
            type = ShareType.TV,
            host = dev.lastIp, port = dev.lastPort, readOnly = false
        )
        return null
    }

    private fun stripSharePrefix(share: NetworkShare, path: String): String {
        if (!share.isServerMode || share.remotePath.isEmpty()) return path
        val prefix = share.remotePath.trimStart('/')
        val clean = path.trimStart('/')
        return when {
            clean.startsWith("$prefix/") -> clean.removePrefix("$prefix/")
            clean == prefix              -> ""
            else                         -> clean
        }
    }

    fun showAddToExistingArchive(files: List<File>) {
        val ctx = context ?: return
        if (files.isEmpty()) return
        val currentArchives = currentDir.listFiles()?.filter { it.isFile && ArchiveManager.isWritableArchive(it) } ?: emptyList()
        if (currentArchives.isEmpty()) {
            launchArchivePicker(files)
        } else {
            val items = currentArchives.map { it.name }.toMutableList()
            items.add(getString(R.string.browse_other_archive))

            MaterialAlertDialogBuilder(ctx, R.style.UFM_Dialog)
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
        val intent = Intent(requireContext(), StorageBrowserActivity::class.java).apply {
            putExtra(FileBrowserActivity.EXTRA_PICKER_MODE, true)
            putExtra(FileBrowserActivity.EXTRA_PICKER_EXTENSIONS, "zip,7z,tar,gz,tgz,bz2,tbz2,tbz,xz,txz,zst,tzst")
        }
        archivePickerLauncher.launch(intent)
    }

    fun confirmAddFilesToArchive(archiveFile: File, sources: List<File>) {
        val ctx = context ?: return
        val count = sources.size
        MaterialAlertDialogBuilder(ctx, R.style.UFM_Dialog)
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
        val ctx = context ?: return
        val sources = FileClipboard.files
        if (sources.isEmpty()) return
        val isMove = FileClipboard.slots.any { slot ->
            slot.items.any { it.operation == FileClipboard.Operation.MOVE }
        }
        val count = sources.size
        za.kilowatch.ultimatefilemanager.ui.UfmDialogHelper.showConfirmation(
            context = ctx,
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
        val act = activity ?: return
        val ctx = context ?: return
        if (::fileAdapter.isInitialized) {
            fileAdapter.exitSelectionMode()
        }

        val progressDialog = ArchiveProgressDialog(act)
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
                            dialog.show(parentFragmentManager, za.kilowatch.ultimatefilemanager.archive.PasswordPromptDialog.TAG)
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
                        context = ctx,
                        archiveFile = archiveFile,
                        sourceFiles = sources,
                        targetDirInArchive = "",
                        isMove = isMove,
                        password = password,
                        onArchiveProgress = { progress ->
                            activity?.runOnUiThread { progressDialog.update(progress) }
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

    fun showVaultPickerForEncrypt(files: List<File>, isMove: Boolean) {
        val folders = files.filter { it.isDirectory }
        val fileItems = files.filter { it.isFile }

        if (folders.isNotEmpty()) {
            showFolderEncryptWarning(folders, fileItems, isMove)
        } else {
            showVaultPickerForFiles(fileItems, isMove)
        }
    }

    private fun showFolderEncryptWarning(folders: List<File>, extraFiles: List<File>, isMove: Boolean) {
        val ctx = context ?: return
        val folderNames = folders.joinToString(", ") { it.name }
        val message = getString(R.string.vault_folder_encrypt_warning, folderNames)
        val isOnTv = DeviceUtils.isTvDevice(ctx)

        val layoutRes = if (isOnTv) R.layout.dialog_support_message_tv else R.layout.dialog_support_message
        val dialogView = LayoutInflater.from(ctx).inflate(layoutRes, null)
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

        val dialog = MaterialAlertDialogBuilder(ctx, R.style.UFM_Dialog)
            .setView(dialogView)
            .create()

        btnPositive?.setOnClickListener {
            dialog.dismiss()
            showVaultPickerForFiles(folders + extraFiles, isMove)
        }

        btnNegative?.setOnClickListener {
            dialog.dismiss()
        }

        dialog.show()
        dialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))
        if (isOnTv) {
            btnPositive?.requestFocus()
        }
    }

    private fun showVaultPickerForFiles(files: List<File>, isMove: Boolean) {
        val ctx = context ?: return
        val vaultDir = File(ctx.filesDir, "vault")
        val entries = mutableListOf<VaultEntry>()

        if (vaultDir.exists() && vaultDir.isDirectory) {
            vaultDir.listFiles()?.forEach { entryDir ->
                if (entryDir.isDirectory) {
                    readVaultEntry(entryDir)?.let { entries.add(it) }
                }
            }
        }

        if (entries.isEmpty()) {
            val isOnTv = DeviceUtils.isTvDevice(ctx)
            val layoutRes = if (isOnTv) R.layout.dialog_support_message_tv else R.layout.dialog_support_message
            val noVaultView = LayoutInflater.from(ctx).inflate(layoutRes, null)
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

            val noVaultDialog = MaterialAlertDialogBuilder(ctx, R.style.UFM_Dialog)
                .setView(noVaultView)
                .create()

            btnPositive?.setOnClickListener {
                noVaultDialog.dismiss()
                startActivity(Intent(ctx, VaultActivity::class.java))
            }

            btnNegative?.setOnClickListener {
                noVaultDialog.dismiss()
            }

            noVaultDialog.show()
            noVaultDialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))
            return
        }

        val vaultNames = entries.map { it.displayName }.toTypedArray()
        val title = if (isMove) getString(R.string.encrypt_move_title)
                    else getString(R.string.encrypt_copy_title)

        val white     = androidx.core.content.ContextCompat.getColor(ctx, R.color.tv_text_primary)
        val black     = ColorblindPalette.focusFillText(ctx)
        val yellow    = ColorblindPalette.focusFill(ctx)
        val yellowCsl = android.content.res.ColorStateList.valueOf(yellow)
        val glassCsl  = android.content.res.ColorStateList.valueOf(androidx.core.content.ContextCompat.getColor(ctx, if (isTv) R.color.tv_glass_white_20 else R.color.mobile_glass_white_20))

        val focusedDrawable = android.graphics.drawable.ColorDrawable(yellow)
        val normalDrawable  = android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT)
        val rowSelector = android.graphics.drawable.StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), focusedDrawable)
            addState(intArrayOf(android.R.attr.state_pressed), focusedDrawable)
            addState(intArrayOf(), normalDrawable)
        }

        val adapter = object : android.widget.ArrayAdapter<String>(
            ctx, android.R.layout.simple_list_item_1, vaultNames.toList()
        ) {
            override fun getView(position: Int, convertView: android.view.View?, parent: android.view.ViewGroup): android.view.View {
                val view = super.getView(position, convertView, parent)
                val tv = view.findViewById<android.widget.TextView>(android.R.id.text1)
                tv.textSize = 17f
                tv.setPadding(48, 36, 48, 36)
                tv.isFocusable = false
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

        val container = android.widget.LinearLayout(ctx).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setBackgroundColor(android.graphics.Color.TRANSPARENT)
        }

        val subtitle = android.widget.TextView(ctx).apply {
            text = getString(R.string.encrypt_select_vault)
            setTextColor(androidx.core.content.ContextCompat.getColor(ctx, if (isTv) R.color.tv_text_secondary else R.color.mobile_text_secondary))
            textSize = 13f
            setPadding(48, 16, 48, 8)
        }
        container.addView(subtitle)

        val topDivider = android.view.View(ctx).apply {
            setBackgroundColor(androidx.core.content.ContextCompat.getColor(ctx, if (isTv) R.color.tv_glass_border else R.color.mobile_glass_stroke))
            layoutParams = android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.MATCH_PARENT, 1
            )
        }
        container.addView(topDivider)

        val listView = android.widget.ListView(ctx).apply {
            this.adapter = adapter
            divider = android.graphics.drawable.ColorDrawable(androidx.core.content.ContextCompat.getColor(ctx, if (isTv) R.color.tv_glass_border else R.color.mobile_glass_stroke))
            dividerHeight = 1
            setSelector(rowSelector)
            isFocusable = true
            isFocusableInTouchMode = false
            setBackgroundColor(android.graphics.Color.TRANSPARENT)
            layoutParams = android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                android.widget.LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        container.addView(listView)

        var selectedIndex = if (entries.size == 1) 0 else -1

        val dialog = MaterialAlertDialogBuilder(ctx, R.style.UFM_Dialog)
            .setTitle(title)
            .setView(container)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                if (selectedIndex >= 0) {
                    encryptFilesToVault(files, entries[selectedIndex], isMove)
                }
            }
            .create()

        listView.setOnItemClickListener { _, view, which, _ ->
            for (i in 0 until listView.childCount) {
                listView.getChildAt(i)?.setBackgroundColor(android.graphics.Color.TRANSPARENT)
            }
            view.setBackgroundColor(0x33FBBF24.toInt())
            selectedIndex = which
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE)?.apply {
                isEnabled = true
                backgroundTintList = yellowCsl
            }
        }

        dialog.show()
        dialog.window?.setBackgroundDrawable(
            android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT)
        )
        val titleView = dialog.findViewById<android.widget.TextView>(
            com.google.android.material.R.id.alertTitle
        ) ?: dialog.findViewById(resources.getIdentifier("alertTitle", "id", "android"))
        titleView?.setTextColor(white)

        val okEnabled = selectedIndex >= 0
        dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE)?.apply {
            isEnabled = okEnabled
            backgroundTintList = android.content.res.ColorStateList.valueOf(
                if (okEnabled) yellow else 0x66FBBF24.toInt()
            )
            setTextColor(black)
            if (DeviceUtils.isTvDevice(ctx)) {
                setOnFocusChangeListener { _, hasFocus ->
                    backgroundTintList = if (hasFocus) yellowCsl
                        else android.content.res.ColorStateList.valueOf(if (isEnabled) yellow else 0x66FBBF24.toInt())
                    setTextColor(black)
                }
            }
        }

        dialog.getButton(android.app.AlertDialog.BUTTON_NEGATIVE)?.apply {
            backgroundTintList = glassCsl
            setTextColor(white)
            if (DeviceUtils.isTvDevice(ctx)) {
                setOnFocusChangeListener { _, hasFocus ->
                    backgroundTintList = if (hasFocus) yellowCsl else glassCsl
                    setTextColor(if (hasFocus) black else white)
                }
            }
        }
    }

    private fun encryptFilesToVault(files: List<File>, entry: VaultEntry, isMove: Boolean) {
        val ctx = context ?: return
        val entryDir = File(ctx.filesDir, "vault/${entry.id}")

        val progressView = LayoutInflater.from(ctx).inflate(R.layout.dialog_vault_progress, null)
        val txtProgress = progressView.findViewById<TextView>(R.id.txtVaultProgress)
        val progressBar = progressView.findViewById<android.widget.ProgressBar>(R.id.progressVault)

        val dialog = MaterialAlertDialogBuilder(ctx, R.style.UFM_Dialog)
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
        titleView?.setTextColor(androidx.core.content.ContextCompat.getColor(ctx, R.color.tv_text_primary))

        lifecycleScope.launch(Dispatchers.Main) {
            val success = withContext(Dispatchers.IO) {
                try {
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
                                za.kilowatch.ultimatefilemanager.util.GoRoLog.w("FileBrowserFragment", "Skipping vanished file during vault add: ${file.name}")
                            } else {
                                throw e
                            }
                        }

                        count++
                        val percent = ((count.toFloat() / total.toFloat()) * 100).toInt()
                        activity?.runOnUiThread {
                            if (!isAdded) return@runOnUiThread
                            txtProgress.text = getString(R.string.encrypt_progress, count, total)
                            progressBar.progress = percent
                        }
                    }

                    if (encryptedNames.isEmpty() && filesToEncrypt.isNotEmpty()) {
                        return@withContext false
                    }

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

                    if (isMove) {
                        filesToEncrypt.forEach { file ->
                            if (file is RootFile || RootShellWrapper.isRootPath(file.absolutePath)) {
                                RootShellWrapper.delete(file.absolutePath)
                            } else if (za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.canUseShizukuForPath(file.absolutePath)) {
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

            if (!isAdded) return@launch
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

    fun handleKeyEvent(event: KeyEvent): Boolean {
        if (!isTv && ::keyboardShortcutHandler.isInitialized && keyboardShortcutHandler.handleKeyEvent(event)) {
            return true
        }
        return false
    }
}

