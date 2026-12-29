package za.kilowatch.ultimatefilemanager.storage

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.os.storage.StorageManager
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.floatingactionbutton.ExtendedFloatingActionButton
import com.google.android.material.materialswitch.MaterialSwitch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.indexing.IndexingRepository
import za.kilowatch.ultimatefilemanager.settings.LocaleHelper
import za.kilowatch.ultimatefilemanager.settings.ThemeHelper
import za.kilowatch.ultimatefilemanager.util.DeviceUtils
import za.kilowatch.ultimatefilemanager.util.GoRoLog
import za.kilowatch.ultimatefilemanager.util.safeDirectoryPath
import java.io.File

/**
 * Dedicated Empty Folder Cleaner Activity (Mobile & Android TV).
 *
 * Supports two launch modes:
 * 1. **Drive Mode** (`EXTRA_IS_DRIVE_MODE = true`, launched from Storage Analyzer):
 *    Shows a storage selector spinner to scan any local storage volume (Internal, SD Card/SAF, USB OTG).
 * 2. **Folder Mode** (`EXTRA_IS_DRIVE_MODE = false`, launched from File Browser):
 *    Scans a single user-selected folder and its subtree (including the folder itself if empty).
 */
class EmptyFolderCleanerActivity : AppCompatActivity() {

    private val viewModel: EmptyFolderCleanerViewModel by viewModels()

    private var isTv: Boolean = false
    private var isDriveMode: Boolean = true
    private var initialTargetPath: String = ""

    private lateinit var btnBack: View
    private lateinit var btnRescan: View
    private lateinit var txtSubtitle: TextView
    private lateinit var layoutDrivePicker: View
    private lateinit var spinnerDrive: Spinner
    private lateinit var rowToggleNomedia: View
    private lateinit var checkIncludeNomedia: MaterialSwitch
    private lateinit var rowToggleProtectStandard: View
    private lateinit var checkProtectStandard: MaterialSwitch
    private lateinit var layoutSelectionBar: View
    private var tvToolbar: View? = null
    private var btnCloseSelection: View? = null
    private var tvHeaderFocusHintHelper: za.kilowatch.ultimatefilemanager.ui.TvHeaderFocusHintHelper? = null
    private lateinit var txtSelectionSummary: TextView
    private lateinit var btnSelectAll: View
    private lateinit var btnDeselectAll: View
    private lateinit var layoutProgress: View
    private lateinit var txtProgressStatus: TextView
    private lateinit var txtProgressPath: TextView
    private lateinit var btnCancelScan: View
    private lateinit var layoutEmptyState: View
    private lateinit var txtEmptyTitle: TextView
    private lateinit var txtEmptyDesc: TextView
    private lateinit var recyclerEmptyFolders: RecyclerView

    private var fabCleanSelected: ExtendedFloatingActionButton? = null
    private var btnCleanSelectedTv: Button? = null

    private lateinit var adapter: EmptyFolderCleanerAdapter

    private data class StorageOption(
        val label: String,
        val path: String,
        val volumeRootPath: String
    ) {
        override fun toString(): String = label
    }

    private val storageOptions = mutableListOf<StorageOption>()
    private var selectedVolumeRootPath: String = "/storage/emulated/0"
    private var activeStoragePath: String = ""
    private var isSpinnerUpdating: Boolean = false
    private var driveRefreshJob: Job? = null
    private var hasCompletedInitialDriveSetup: Boolean = false

    companion object {
        private const val TAG = "EmptyFolderCleanerAct"
        const val EXTRA_IS_DRIVE_MODE = "extra_is_drive_mode"
        const val EXTRA_FOLDER_PATH = "extra_folder_path"
        const val EXTRA_DRIVE_PATH = "extra_drive_path"
        const val EXTRA_FOLDERS_DELETED = "extra_folders_deleted"
    }

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(LocaleHelper.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeHelper.applyTheme(this)
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        isTv = DeviceUtils.isTvDevice(this)
        setContentView(
            if (isTv) R.layout.activity_empty_folder_cleaner_tv
            else R.layout.activity_empty_folder_cleaner
        )

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main)) { v, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom)
            insets
        }

        isDriveMode = intent.getBooleanExtra(EXTRA_IS_DRIVE_MODE, true)
        initialTargetPath = if (isDriveMode) {
            intent.getStringExtra(EXTRA_DRIVE_PATH).orEmpty()
        } else {
            intent.getStringExtra(EXTRA_FOLDER_PATH).orEmpty()
        }

        bindViews()
        setupListeners()
        setupRecycler()
        observeViewModel()

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                finishWithResult()
            }
        })

        if (isDriveMode) {
            lifecycle.addObserver(StorageVolumeChangeObserver(this) {
                if (!isFinishing && !isDestroyed) {
                    refreshDriveOptions(isInitialSetup = false)
                }
            })
            refreshDriveOptions(isInitialSetup = true)
        } else {
            setupFolderMode()
        }
    }

    override fun onResume() {
        super.onResume()
        if (isDriveMode && hasCompletedInitialDriveSetup) {
            refreshDriveOptions(isInitialSetup = false)
        }
    }

    override fun onDestroy() {
        driveRefreshJob?.cancel()
        super.onDestroy()
    }

    private fun bindViews() {
        btnBack = findViewById(R.id.btnBack)
        btnRescan = findViewById(R.id.btnRescan)
        txtSubtitle = findViewById(R.id.txtSubtitle)
        layoutDrivePicker = findViewById(R.id.layoutDrivePicker)
        spinnerDrive = findViewById(R.id.spinnerDrive)
        rowToggleNomedia = findViewById(R.id.rowToggleNomedia)
        checkIncludeNomedia = findViewById(R.id.checkIncludeNomedia)
        rowToggleProtectStandard = findViewById(R.id.rowToggleProtectStandard)
        checkProtectStandard = findViewById(R.id.checkProtectStandard)
        layoutSelectionBar = findViewById(R.id.layoutSelectionBar)
        tvToolbar = findViewById(R.id.toolbar)
        btnCloseSelection = findViewById(R.id.btnCloseSelection)
        txtSelectionSummary = findViewById(R.id.txtSelectionSummary)
        btnSelectAll = findViewById(R.id.btnSelectAll)
        btnDeselectAll = findViewById(R.id.btnDeselectAll)
        layoutProgress = findViewById(R.id.layoutProgress)
        txtProgressStatus = findViewById(R.id.txtProgressStatus)
        txtProgressPath = findViewById(R.id.txtProgressPath)
        btnCancelScan = findViewById(R.id.btnCancelScan)
        layoutEmptyState = findViewById(R.id.layoutEmptyState)
        txtEmptyTitle = findViewById(R.id.txtEmptyTitle)
        txtEmptyDesc = findViewById(R.id.txtEmptyDesc)
        recyclerEmptyFolders = findViewById(R.id.recyclerEmptyFolders)
        fabCleanSelected = findViewById(R.id.fabCleanSelected)
        btnCleanSelectedTv = findViewById(R.id.btnCleanSelectedTv)
    }

    private fun setupListeners() {
        btnBack.setOnClickListener { finishWithResult() }
        btnRescan.setOnClickListener { viewModel.rescan() }
        btnCancelScan.setOnClickListener {
            viewModel.cancelScan()
            Toast.makeText(this, getString(R.string.empty_cleaner_scan_cancelled), Toast.LENGTH_SHORT).show()
        }
        btnSelectAll.setOnClickListener { viewModel.selectAll() }
        btnDeselectAll.setOnClickListener { viewModel.deselectAll() }
        btnCloseSelection?.setOnClickListener { viewModel.deselectAll() }
        if (isTv) {
            tvHeaderFocusHintHelper = za.kilowatch.ultimatefilemanager.ui.TvHeaderFocusHintHelper(this).apply {
                attachAll(btnBack, btnCloseSelection)
            }
        }

        rowToggleNomedia.setOnClickListener {
            viewModel.setIncludeNomediaOnly(!viewModel.includeNomediaOnly.value)
        }
        rowToggleProtectStandard.setOnClickListener {
            viewModel.setProtectStandardFolders(!viewModel.protectStandardFolders.value)
        }

        val cleanClick = View.OnClickListener { showDeleteConfirmationDialog() }
        fabCleanSelected?.setOnClickListener(cleanClick)
        btnCleanSelectedTv?.setOnClickListener(cleanClick)
    }

    private fun setupRecycler() {
        adapter = EmptyFolderCleanerAdapter(
            isTv = isTv,
            onToggle = { candidate -> viewModel.toggleCandidate(candidate.path) },
            onInspect = { candidate -> openFolderInBrowser(candidate) }
        )
        recyclerEmptyFolders.layoutManager = LinearLayoutManager(this)
        recyclerEmptyFolders.adapter = adapter
    }

    private fun refreshDriveOptions(isInitialSetup: Boolean) {
        if (!isDriveMode) return
        txtSubtitle.text = getString(R.string.empty_cleaner_subtitle_drive)

        driveRefreshJob?.cancel()
        driveRefreshJob = lifecycleScope.launch {
            val newOptions = withContext(Dispatchers.IO) {
                enumerateStorageOptions()
            }
            if (isFinishing || isDestroyed) return@launch

            if (newOptions.isEmpty()) {
                StorageDropdownUiHelper.applyDropdownVisibility(
                    container = layoutDrivePicker,
                    spinner = spinnerDrive,
                    visible = false,
                    isTv = isTv,
                    fallbackFocusTarget = btnRescan
                )
                if (!isInitialSetup) {
                    viewModel.cancelScan()
                }
                storageOptions.clear()
                activeStoragePath = ""
                spinnerDrive.adapter = null
                hasCompletedInitialDriveSetup = true
                showEmptyMessage(
                    getString(R.string.empty_cleaner_no_storage),
                    getString(R.string.empty_cleaner_empty_desc)
                )
                return@launch
            }

            val previousIds = storageOptions.map { it.path }
            val newIds = newOptions.map { it.path }
            val currentActiveId = if (isInitialSetup) {
                val seed = viewModel.currentRootPath.ifEmpty { initialTargetPath }
                if (seed.isNotBlank()) EmptyFolderCleanerEngine.normalizePath(seed) else ""
            } else {
                activeStoragePath
            }

            val reconciliation = StorageSelectorVisibilityHelper.reconcileSelection(
                previousOptionIds = previousIds,
                newOptionIds = newIds,
                currentActiveId = currentActiveId,
                distinctPhysicalCount = newOptions.size
            )

            StorageDropdownUiHelper.applyDropdownVisibility(
                container = layoutDrivePicker,
                spinner = spinnerDrive,
                visible = reconciliation.shouldShowDropdown,
                isTv = isTv,
                fallbackFocusTarget = btnRescan
            )

            val nextOption = reconciliation.nextActiveId?.let { activeId ->
                newOptions.firstOrNull { it.path == activeId }
            } ?: newOptions.first()

            if (isInitialSetup || reconciliation.listChanged) {
                storageOptions.clear()
                storageOptions.addAll(newOptions)
                bindDriveSpinner(nextOption)
            }

            hasCompletedInitialDriveSetup = true

            if (isInitialSetup) {
                activeStoragePath = nextOption.path
                selectedVolumeRootPath = nextOption.volumeRootPath
                if (viewModel.uiState.value is EmptyFolderCleanerViewModel.UiState.Idle) {
                    viewModel.startScan(nextOption.path, nextOption.volumeRootPath, isVolumeRoot = true)
                }
            } else if (reconciliation.selectionChanged) {
                viewModel.cancelScan()
                activeStoragePath = nextOption.path
                selectedVolumeRootPath = nextOption.volumeRootPath
                viewModel.startScan(nextOption.path, nextOption.volumeRootPath, isVolumeRoot = true)
            }
        }
    }

    private fun enumerateStorageOptions(): List<StorageOption> {
        val options = mutableListOf<StorageOption>()
        val seenPaths = HashSet<String>()

        try {
            val sm = getSystemService(Context.STORAGE_SERVICE) as StorageManager
            for (vol in sm.storageVolumes) {
                val dirPath = vol.safeDirectoryPath ?: continue
                val dir = File(dirPath)
                val norm = EmptyFolderCleanerEngine.normalizePath(dir.absolutePath)
                if (!seenPaths.add(norm)) continue
                val readable = (dir.exists() && dir.canRead()) || SafTreeManager.hasTreePermissionForPath(this, dir.absolutePath)
                if (!readable) continue

                val label = when {
                    norm.contains("emulated/0") -> getString(R.string.internal_storage)
                    !vol.getDescription(this).isNullOrBlank() -> vol.getDescription(this)
                    else -> dir.name
                }
                options.add(StorageOption(label, norm, norm))
            }
        } catch (e: Exception) {
            GoRoLog.w(TAG, "Failed to enumerate storage volumes: ${e.message}")
        }

        // Also include persisted SAF locations not already covered
        try {
            val safLocations = SafLocationRepository.getLocations(this)
            for (loc in safLocations) {
                val safPath = "saf://${loc.id}"
                val norm = EmptyFolderCleanerEngine.normalizePath(safPath)
                if (seenPaths.add(norm) && SafTreeManager.hasTreePermissionForPath(this, norm)) {
                    options.add(StorageOption(loc.displayName, norm, norm))
                }
            }
        } catch (e: Exception) {
            GoRoLog.w(TAG, "Failed to enumerate SAF locations: ${e.message}")
        }

        if (options.isEmpty()) {
            val fallback = File("/storage/emulated/0")
            if (fallback.exists() && fallback.canRead()) {
                val norm = EmptyFolderCleanerEngine.normalizePath(fallback.absolutePath)
                options.add(StorageOption(getString(R.string.internal_storage), norm, norm))
            }
        }

        return options
    }

    private fun bindDriveSpinner(activeOption: StorageOption) {
        val itemLayout = if (isTv) R.layout.item_tv_spinner_dropdown else R.layout.item_dropdown_popup
        val padV = (8 * resources.displayMetrics.density).toInt()
        val padH = (12 * resources.displayMetrics.density).toInt()
        val spinnerAdapter = object : ArrayAdapter<StorageOption>(this, itemLayout, storageOptions) {
            override fun getView(position: Int, convertView: View?, parent: android.view.ViewGroup): View {
                val view = super.getView(position, convertView, parent)
                (view as? TextView)?.apply {
                    textSize = if (isTv) 13f else 13.5f
                    minHeight = 0
                    setPadding(padH, padV, padH, padV)
                }
                return view
            }
        }
        spinnerAdapter.setDropDownViewResource(itemLayout)

        isSpinnerUpdating = true
        spinnerDrive.onItemSelectedListener = null
        spinnerDrive.adapter = spinnerAdapter
        val initialIdx = storageOptions.indexOfFirst { it.path == activeOption.path }.coerceAtLeast(0)
        spinnerDrive.setSelection(initialIdx, false)
        spinnerDrive.post { isSpinnerUpdating = false }

        spinnerDrive.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (isSpinnerUpdating) {
                    isSpinnerUpdating = false
                    return
                }
                val chosen = storageOptions.getOrNull(position) ?: return
                if (chosen.path == activeStoragePath) return
                activeStoragePath = chosen.path
                selectedVolumeRootPath = chosen.volumeRootPath
                viewModel.startScan(chosen.path, chosen.volumeRootPath, isVolumeRoot = true)
            }

            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
    }

    private fun setupFolderMode() {
        layoutDrivePicker.visibility = View.GONE
        val normTarget = EmptyFolderCleanerEngine.normalizePath(initialTargetPath)
        txtSubtitle.text = getString(R.string.empty_cleaner_subtitle_folder, normTarget)

        selectedVolumeRootPath = if (normTarget.startsWith("saf://")) {
            "saf://" + normTarget.removePrefix("saf://").substringBefore("/")
        } else {
            val (_, _, volumeRoot) = IndexingRepository.resolveStorageForPath(normTarget)
            if (volumeRoot.isNotEmpty()) {
                EmptyFolderCleanerEngine.normalizePath(volumeRoot)
            } else {
                "/storage/emulated/0"
            }
        }

        if (viewModel.uiState.value is EmptyFolderCleanerViewModel.UiState.Idle && normTarget.isNotEmpty()) {
            viewModel.startScan(
                rootPath = normTarget,
                volumeRootPath = selectedVolumeRootPath,
                isVolumeRoot = false
            )
        }
    }

    private fun observeViewModel() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    viewModel.includeNomediaOnly.collect { checked ->
                        checkIncludeNomedia.isChecked = checked
                    }
                }
                launch {
                    viewModel.protectStandardFolders.collect { checked ->
                        checkProtectStandard.isChecked = checked
                    }
                }
                launch {
                    viewModel.uiState.collect { state ->
                        renderState(state)
                    }
                }
                launch {
                    viewModel.deleteEvents.collect { result ->
                        val deletedCount = result.deletedFolders.size
                        val skippedCount = result.skippedPaths.size
                        val msg = if (skippedCount > 0) {
                            getString(R.string.empty_cleaner_result_deleted_skipped, deletedCount, skippedCount)
                        } else {
                            getString(R.string.empty_cleaner_result_deleted, deletedCount)
                        }
                        Toast.makeText(this@EmptyFolderCleanerActivity, msg, Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
    }

    override fun onPause() {
        super.onPause()
        tvHeaderFocusHintHelper?.dismiss()
    }

    private fun renderState(state: EmptyFolderCleanerViewModel.UiState) {
        when (state) {
            is EmptyFolderCleanerViewModel.UiState.Idle -> {
                layoutProgress.visibility = View.GONE
                layoutSelectionBar.visibility = View.GONE
                if (isTv) tvToolbar?.visibility = View.VISIBLE
                recyclerEmptyFolders.visibility = View.GONE
                fabCleanSelected?.visibility = View.GONE
                btnCleanSelectedTv?.visibility = View.GONE
                showEmptyMessage(
                    getString(R.string.empty_cleaner_empty_title),
                    getString(R.string.empty_cleaner_empty_desc)
                )
            }

            is EmptyFolderCleanerViewModel.UiState.Scanning -> {
                layoutProgress.visibility = View.VISIBLE
                btnCancelScan.visibility = View.VISIBLE
                layoutSelectionBar.visibility = View.GONE
                if (isTv) tvToolbar?.visibility = View.VISIBLE
                layoutEmptyState.visibility = View.GONE
                recyclerEmptyFolders.visibility = View.GONE
                fabCleanSelected?.visibility = View.GONE
                btnCleanSelectedTv?.visibility = View.GONE
                txtProgressStatus.text = getString(
                    R.string.empty_cleaner_scan_progress,
                    state.progress.scannedFolders,
                    state.progress.foundCount
                )
                txtProgressPath.text = state.progress.currentPath
            }

            is EmptyFolderCleanerViewModel.UiState.Deleting -> {
                layoutProgress.visibility = View.VISIBLE
                btnCancelScan.visibility = View.GONE
                layoutSelectionBar.visibility = View.GONE
                if (isTv) tvToolbar?.visibility = View.VISIBLE
                layoutEmptyState.visibility = View.GONE
                recyclerEmptyFolders.visibility = View.GONE
                fabCleanSelected?.visibility = View.GONE
                btnCleanSelectedTv?.visibility = View.GONE
                txtProgressStatus.text = getString(
                    R.string.empty_cleaner_deleting,
                    state.completed,
                    state.total
                )
                txtProgressPath.text = ""
            }

            is EmptyFolderCleanerViewModel.UiState.Results -> {
                layoutProgress.visibility = View.GONE
                if (state.candidates.isEmpty()) {
                    layoutSelectionBar.visibility = View.GONE
                    if (isTv) tvToolbar?.visibility = View.VISIBLE
                    recyclerEmptyFolders.visibility = View.GONE
                    fabCleanSelected?.visibility = View.GONE
                    btnCleanSelectedTv?.visibility = View.GONE
                    showEmptyMessage(
                        getString(R.string.empty_cleaner_empty_title),
                        getString(R.string.empty_cleaner_empty_desc)
                    )
                } else {
                    layoutEmptyState.visibility = View.GONE
                    recyclerEmptyFolders.visibility = View.VISIBLE

                    val selectedCount = state.selectedPaths.size
                    val totalCount = state.candidates.size
                    if (isTv) {
                        if (selectedCount > 0) {
                            tvHeaderFocusHintHelper?.dismiss()
                            tvToolbar?.visibility = View.GONE
                            layoutSelectionBar.visibility = View.VISIBLE
                        } else {
                            val wasFocusedInSel = layoutSelectionBar.hasFocus()
                            layoutSelectionBar.visibility = View.GONE
                            tvToolbar?.visibility = View.VISIBLE
                            if (wasFocusedInSel) {
                                recyclerEmptyFolders.post { recyclerEmptyFolders.requestFocus() }
                            }
                        }
                    } else {
                        layoutSelectionBar.visibility = View.VISIBLE
                    }
                    txtSelectionSummary.text = getString(
                        R.string.empty_cleaner_summary_selected,
                        selectedCount,
                        totalCount
                    )

                    val rows = state.candidates.map { candidate ->
                        EmptyFolderRowItem(
                            candidate = candidate,
                            isSelected = EmptyFolderCleanerEngine.normalizePath(candidate.path) in state.selectedPaths
                        )
                    }
                    adapter.submitList(rows)

                    val cleanLabel = getString(R.string.empty_cleaner_btn_clean, selectedCount)
                    fabCleanSelected?.apply {
                        text = cleanLabel
                        visibility = if (selectedCount > 0) View.VISIBLE else View.GONE
                    }
                    btnCleanSelectedTv?.apply {
                        text = cleanLabel
                        visibility = if (selectedCount > 0) View.VISIBLE else View.GONE
                        isEnabled = selectedCount > 0
                    }
                }
            }

            is EmptyFolderCleanerViewModel.UiState.Error -> {
                layoutProgress.visibility = View.GONE
                layoutSelectionBar.visibility = View.GONE
                if (isTv) tvToolbar?.visibility = View.VISIBLE
                recyclerEmptyFolders.visibility = View.GONE
                fabCleanSelected?.visibility = View.GONE
                btnCleanSelectedTv?.visibility = View.GONE
                showEmptyMessage(
                    getString(R.string.empty_cleaner_title),
                    getString(R.string.empty_cleaner_error_generic, state.message)
                )
            }
        }
    }

    private fun showEmptyMessage(title: String, desc: String) {
        layoutEmptyState.visibility = View.VISIBLE
        txtEmptyTitle.text = title
        txtEmptyDesc.text = desc
    }

    private fun showDeleteConfirmationDialog() {
        val selected = viewModel.getSelectedCandidates()
        if (selected.isEmpty()) return

        val nomediaCount = selected.count { it.hasDirectNomedia }
        val message = if (nomediaCount > 0) {
            getString(R.string.empty_cleaner_confirm_message_nomedia, selected.size, nomediaCount)
        } else {
            getString(R.string.empty_cleaner_confirm_message, selected.size)
        }

        val dialogLayout = if (isTv) R.layout.dialog_empty_folder_confirm_tv else R.layout.dialog_empty_folder_confirm
        val dialogView = layoutInflater.inflate(dialogLayout, null)
        dialogView.findViewById<TextView>(R.id.txtConfirmMessage).text = message

        val dialog = MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(dialogView)
            .create()
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        dialogView.findViewById<View>(R.id.btnDeleteConfirm).setOnClickListener {
            dialog.dismiss()
            viewModel.deleteSelected()
        }
        dialogView.findViewById<View>(R.id.btnCancel).setOnClickListener {
            dialog.dismiss()
        }

        dialog.show()
    }

    private fun openFolderInBrowser(candidate: EmptyFolderCandidate) {
        try {
            val intent = Intent(this, FileBrowserActivity::class.java).apply {
                putExtra(FileBrowserActivity.EXTRA_MOUNT_PATH, selectedVolumeRootPath)
                putExtra(FileBrowserActivity.EXTRA_INITIAL_PATH, candidate.path)
            }
            startActivity(intent)
        } catch (e: Exception) {
            GoRoLog.w(TAG, "Failed to inspect folder ${candidate.path}: ${e.message}")
        }
    }

    private fun finishWithResult() {
        if (viewModel.hasDeletedAny.value) {
            setResult(Activity.RESULT_OK, Intent().putExtra(EXTRA_FOLDERS_DELETED, true))
        }
        finish()
    }
}
