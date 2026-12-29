package za.kilowatch.ultimatefilemanager.storage

import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.floatingactionbutton.ExtendedFloatingActionButton
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.text.format.Formatter
import android.widget.RadioButton
import android.widget.CheckBox
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.UfmApplication
import za.kilowatch.ultimatefilemanager.indexing.FileIndex
import za.kilowatch.ultimatefilemanager.settings.LocaleHelper
import za.kilowatch.ultimatefilemanager.util.DeviceUtils
import za.kilowatch.ultimatefilemanager.settings.ThemeHelper
import java.io.File

/**
 * Scoped Duplicate Finder Activity for mobile and TV devices.
 * Scans a target folder and all subfolders for duplicate files.
 */
class FolderDuplicateFinderActivity : AppCompatActivity() {

    private val viewModel: FolderDuplicateFinderViewModel by viewModels()

    private var folderPath: String = ""
    private var storageId: String = ""

    private var isTv: Boolean = false
    private var hasDeletedFiles: Boolean = false

    private lateinit var txtTitle: TextView
    private lateinit var txtSubtitle: TextView
    private lateinit var txtScopeDescription: TextView
    private lateinit var btnBack: View
    private lateinit var recyclerDuplicates: RecyclerView
    private lateinit var layoutEmptyState: View
    private lateinit var progressBarLoading: ProgressBar
    private lateinit var layoutVerifying: View

    private var btnScopeThisFolder: TextView? = null
    private var btnScopeAcrossStorage: TextView? = null
    private var btnScopeThisFolderTv: Button? = null
    private var btnScopeAcrossStorageTv: Button? = null

    private var fabDeleteDuplicates: ExtendedFloatingActionButton? = null
    private var btnDeleteDuplicatesTv: Button? = null

    private var layoutDuplicateControls: View? = null
    private var txtDuplicateSummary: TextView? = null
    private var btnClearSelection: View? = null
    private var btnSelectAllDuplicates: View? = null

    private var duplicateAdapter: AnalyzerDuplicateAdapter? = null
    private var currentDuplicateGroups: List<DuplicateGroup> = emptyList()

    companion object {
        const val EXTRA_FOLDER_PATH = "extra_folder_path"
        const val EXTRA_STORAGE_ID  = "extra_storage_id"
        const val EXTRA_FILES_DELETED = "extra_files_deleted"
    }

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(LocaleHelper.wrap(newBase))
    }


    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeHelper.applyTheme(this)
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        isTv = DeviceUtils.isTvDevice(this)
        setContentView(if (isTv) R.layout.activity_folder_duplicate_finder_tv else R.layout.activity_folder_duplicate_finder)

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main)) { v, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            val tvPad = if (isTv) (27 * resources.displayMetrics.density).toInt() else 0
            v.setPadding(
                systemBars.left + tvPad,
                systemBars.top + tvPad,
                systemBars.right + tvPad,
                systemBars.bottom + tvPad
            )
            insets
        }

        folderPath = intent.getStringExtra(EXTRA_FOLDER_PATH) ?: ""
        storageId  = intent.getStringExtra(EXTRA_STORAGE_ID)  ?: ""

        bindViews()
        setupListeners()
        observeViewModel()

        if (folderPath.isNotEmpty()) {
            txtSubtitle.text = folderPath
            viewModel.scanFolder(storageId, folderPath)
        } else {
            finish()
        }
    }

    private fun bindViews() {
        btnBack = findViewById(R.id.btnBack)
        txtTitle = findViewById(R.id.txtTitle)
        txtSubtitle = findViewById(R.id.txtSubtitle)
        txtScopeDescription = findViewById(R.id.txtScopeDescription)
        recyclerDuplicates = findViewById(R.id.recyclerDuplicates)
        layoutEmptyState = findViewById(R.id.layoutEmptyState)
        progressBarLoading = findViewById(R.id.progressBarLoading)
        layoutVerifying = findViewById(R.id.layoutVerifying)

        if (isTv) {
            btnDeleteDuplicatesTv = findViewById(R.id.btnDeleteDuplicates)
            btnScopeThisFolderTv = findViewById(R.id.btnScopeThisFolderTv)
            btnScopeAcrossStorageTv = findViewById(R.id.btnScopeAcrossStorageTv)
        } else {
            fabDeleteDuplicates = findViewById(R.id.fabDeleteDuplicates)
            btnScopeThisFolder = findViewById(R.id.btnScopeThisFolder)
            btnScopeAcrossStorage = findViewById(R.id.btnScopeAcrossStorage)
        }

        layoutDuplicateControls = findViewById(R.id.layoutDuplicateControls)
        txtDuplicateSummary = findViewById(R.id.txtDuplicateSummary)
        btnClearSelection = findViewById(R.id.btnClearSelection)
        btnSelectAllDuplicates = findViewById(R.id.btnSelectAllDuplicates)

        recyclerDuplicates.layoutManager = LinearLayoutManager(this)
    }


    private fun setupListeners() {
        btnBack.setOnClickListener {
            handleExit()
        }

        btnSelectAllDuplicates?.setOnClickListener {
            val adapter = duplicateAdapter ?: return@setOnClickListener
            val policy = DuplicateRetentionManager.getStrategy(this)
            if (policy != null) {
                adapter.selectAllDuplicates(policy)
                updateControls()
            } else {
                showStrategyDialog { chosenPolicy ->
                    adapter.selectAllDuplicates(chosenPolicy)
                    updateControls()
                }
            }
        }

        btnClearSelection?.setOnClickListener {
            duplicateAdapter?.clearSelection()
            updateControls()
        }

        fabDeleteDuplicates?.setOnClickListener {
            onDeleteClicked()
        }

        btnDeleteDuplicatesTv?.setOnClickListener {
            onDeleteClicked()
        }

        btnScopeThisFolder?.setOnClickListener {
            viewModel.setScope(StorageAnalyzerEngine.DuplicateScope.THIS_FOLDER_ONLY)
        }

        btnScopeAcrossStorage?.setOnClickListener {
            viewModel.setScope(StorageAnalyzerEngine.DuplicateScope.ACROSS_STORAGE)
        }

        btnScopeThisFolderTv?.setOnClickListener {
            viewModel.setScope(StorageAnalyzerEngine.DuplicateScope.THIS_FOLDER_ONLY)
        }

        btnScopeAcrossStorageTv?.setOnClickListener {
            viewModel.setScope(StorageAnalyzerEngine.DuplicateScope.ACROSS_STORAGE)
        }

        findViewById<View?>(R.id.btnCancelScan)?.setOnClickListener {
            viewModel.cancelScan()
            Toast.makeText(this, R.string.dup_scan_cancelled, Toast.LENGTH_SHORT).show()
        }

        findViewById<View?>(R.id.btnResetDupFilter)?.setOnClickListener {
            viewModel.setMinSizeBytes(0L)
            viewModel.setDetectionMethod(DuplicateRetentionManager.DuplicateDetectionMethod.SIZE_AND_NAME)
        }
        refreshFilterBar()
    }

    private fun refreshFilterBar() {
        val filterBar = findViewById<View?>(R.id.layoutDuplicateFilters) ?: return
        DuplicateCleanerUiHelper.bindFilterBar(
            root = filterBar,
            isTv = isTv,
            currentMethod = viewModel.detectionMethod.value,
            currentMinBytes = viewModel.minSizeBytes.value,
            onMethodSelected = { method -> viewModel.setDetectionMethod(method) },
            onMinSizeSelected = { bytes -> viewModel.setMinSizeBytes(bytes) }
        )
    }

    private var rawDuplicateGroups: List<DuplicateGroup> = emptyList()

    private fun observeViewModel() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    viewModel.isLoading.collectLatest { loading ->
                        progressBarLoading.visibility = if (loading) View.VISIBLE else View.GONE
                    }
                }

                launch {
                    viewModel.isScanRunning.collectLatest { running ->
                        layoutVerifying.visibility = if (running) View.VISIBLE else View.GONE
                    }
                }

                launch {
                    viewModel.scanProgress.collectLatest { progress ->
                        val txt = findViewById<TextView?>(R.id.txtVerifying) ?: return@collectLatest
                        txt.text = if (progress != null && progress.second > 0) {
                            getString(R.string.dup_scan_progress_count, progress.first, progress.second)
                        } else {
                            getString(R.string.analyzer_dup_verifying)
                        }
                    }
                }

                launch {
                    viewModel.scope.collectLatest { scope ->
                        updateScopeUI(scope)
                    }
                }

                launch {
                    viewModel.detectionMethod.collectLatest {
                        refreshFilterBar()
                    }
                }

                launch {
                    viewModel.minSizeBytes.collectLatest {
                        refreshFilterBar()
                        if (viewModel.duplicateGroups.value != null) {
                            applyFilteredGroups()
                        }
                    }
                }

                launch {
                    viewModel.duplicateGroups.collectLatest { groups ->
                        if (groups == null) return@collectLatest
                        rawDuplicateGroups = groups
                        applyFilteredGroups()
                    }
                }

                launch {
                    viewModel.errorEvent.collect { err ->
                        Toast.makeText(this@FolderDuplicateFinderActivity, err, Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
    }

    private fun applyFilteredGroups() {
        val filtered = DuplicateCleanerUiHelper.filterGroupsByMinSize(
            rawDuplicateGroups,
            viewModel.minSizeBytes.value
        )
        currentDuplicateGroups = filtered
        updateDuplicateList(filtered)
    }

    private fun updateScopeUI(scope: StorageAnalyzerEngine.DuplicateScope) {
        val isThisFolder = scope == StorageAnalyzerEngine.DuplicateScope.THIS_FOLDER_ONLY
        txtScopeDescription.setText(if (isThisFolder) R.string.duplicate_scope_desc_this_folder else R.string.duplicate_scope_desc_across_storage)

        if (isTv) {
            btnScopeThisFolderTv?.backgroundTintList = null
            btnScopeAcrossStorageTv?.backgroundTintList = null
            btnScopeThisFolderTv?.setBackgroundResource(R.drawable.selector_tv_button)
            btnScopeAcrossStorageTv?.setBackgroundResource(R.drawable.selector_tv_button)
            btnScopeThisFolderTv?.isSelected = isThisFolder
            btnScopeAcrossStorageTv?.isSelected = !isThisFolder
        } else {
            val activeTextColor = com.google.android.material.color.MaterialColors.getColor(
                this,
                com.google.android.material.R.attr.colorOnPrimary,
                ContextCompat.getColor(this, R.color.white)
            )
            if (isThisFolder) {
                btnScopeThisFolder?.setBackgroundResource(R.drawable.bg_view_toggle_item_active)
                btnScopeThisFolder?.setTextColor(activeTextColor)
                btnScopeThisFolder?.setTypeface(null, Typeface.BOLD)

                btnScopeAcrossStorage?.setBackgroundResource(android.R.color.transparent)
                btnScopeAcrossStorage?.setTextColor(ContextCompat.getColor(this, R.color.mobile_text_secondary))
                btnScopeAcrossStorage?.setTypeface(null, Typeface.NORMAL)
            } else {
                btnScopeAcrossStorage?.setBackgroundResource(R.drawable.bg_view_toggle_item_active)
                btnScopeAcrossStorage?.setTextColor(activeTextColor)
                btnScopeAcrossStorage?.setTypeface(null, Typeface.BOLD)

                btnScopeThisFolder?.setBackgroundResource(android.R.color.transparent)
                btnScopeThisFolder?.setTextColor(ContextCompat.getColor(this, R.color.mobile_text_secondary))
                btnScopeThisFolder?.setTypeface(null, Typeface.NORMAL)
            }
        }
    }

    private fun updateDuplicateList(groups: List<DuplicateGroup>) {
        val txtEmptyTitle = findViewById<TextView?>(R.id.txtEmptyTitle)
        val txtEmptyMessage = findViewById<TextView?>(R.id.txtEmptyMessage)
        val btnReset = findViewById<View?>(R.id.btnResetDupFilter)

        if (groups.isEmpty()) {
            val isFilteredOut = rawDuplicateGroups.isNotEmpty() || viewModel.minSizeBytes.value > 0L
            if (isFilteredOut) {
                txtEmptyTitle?.setText(R.string.dup_empty_filtered_title)
                txtEmptyMessage?.setText(R.string.dup_empty_filtered_message)
                btnReset?.visibility = View.VISIBLE
            } else {
                txtEmptyTitle?.setText(R.string.no_duplicates_found_title)
                txtEmptyMessage?.setText(R.string.no_duplicates_found_message)
                btnReset?.visibility = View.GONE
            }
            layoutEmptyState.visibility = View.VISIBLE
            recyclerDuplicates.visibility = View.GONE
            layoutDuplicateControls?.visibility = View.GONE
            duplicateAdapter?.submitList(emptyList())
            duplicateAdapter?.reconcileSelectionWithVisibleGroups(emptyList())
            updateDeleteButtonVisibility(0)
            return
        }

        btnReset?.visibility = View.GONE
        layoutEmptyState.visibility = View.GONE
        recyclerDuplicates.visibility = View.VISIBLE

        val adapter = duplicateAdapter ?: AnalyzerDuplicateAdapter(groups, isTv, folderPath) { count ->
            updateDeleteButtonVisibility(count)
            updateControls()
        }.also { created ->
            created.onFileInfoClick = { file, group ->
                DuplicateCleanerUiHelper.showFileActionsDialog(
                    activity = this,
                    scope = lifecycleScope,
                    isTv = isTv,
                    file = file,
                    group = group,
                    onFileDeleted = { deletedFile ->
                        hasDeletedFiles = true
                        removeSingleFile(deletedFile)
                    },
                    onMissingFile = { missingFile ->
                        removeSingleFile(missingFile)
                    }
                )
            }
            duplicateAdapter = created
            recyclerDuplicates.adapter = created
        }

        adapter.submitList(groups)
        adapter.reconcileSelectionWithVisibleGroups(groups)
        if (recyclerDuplicates.adapter !== adapter) {
            recyclerDuplicates.adapter = adapter
        }
        updateControls()
        updateDeleteButtonVisibility(adapter.checkedFiles.size)
    }

    private fun removeSingleFile(file: FileIndex) {
        duplicateAdapter?.removeFiles(setOf(file.path))
        rawDuplicateGroups = rawDuplicateGroups.mapNotNull { g ->
            val remaining = g.files.filter { it.path != file.path }
            if (remaining.size < 2) null
            else g.copy(files = remaining, wastedBytes = remaining.sumOf { it.size } - remaining.minOf { it.size })
        }
        applyFilteredGroups()
    }

    private fun updateControls() {
        val adapter = duplicateAdapter
        if (currentDuplicateGroups.isEmpty() || adapter == null) {
            layoutDuplicateControls?.visibility = View.GONE
            return
        }

        layoutDuplicateControls?.visibility = View.VISIBLE
        val totalWasted = currentDuplicateGroups.sumOf { it.wastedBytes }
        txtDuplicateSummary?.text = getString(
            R.string.analyzer_duplicate_summary,
            currentDuplicateGroups.size,
            Formatter.formatFileSize(this, totalWasted)
        )

        val checkedCount = adapter.checkedFiles.size
        btnClearSelection?.visibility = if (checkedCount > 0) View.VISIBLE else View.GONE
        btnSelectAllDuplicates?.visibility = View.VISIBLE
    }

    private fun updateDeleteButtonVisibility(checkedCount: Int) {
        val hasDuplicates = currentDuplicateGroups.isNotEmpty()
        val show = hasDuplicates
        fabDeleteDuplicates?.visibility = if (show) View.VISIBLE else View.GONE
        btnDeleteDuplicatesTv?.visibility = if (show) View.VISIBLE else View.GONE

        val text = if (checkedCount > 0) {
            getString(R.string.analyzer_delete_selected_count, checkedCount)
        } else {
            getString(R.string.analyzer_delete_all_duplicates)
        }
        fabDeleteDuplicates?.text = text
        btnDeleteDuplicatesTv?.text = text
    }

    private fun onDeleteClicked() {
        val adapter = duplicateAdapter ?: return
        val toDelete = adapter.checkedFiles.toList()
        if (toDelete.isEmpty()) {
            // Bulk delete triggered from FAB/button
            val rememberedPolicy = DuplicateRetentionManager.getStrategy(this)
            if (rememberedPolicy != null) {
                adapter.selectAllDuplicates(rememberedPolicy)
                val selected = adapter.checkedFiles.toList()
                updateControls()
                if (selected.isNotEmpty()) {
                    showBulkDeleteConfirmDialog(selected) {
                        deleteDuplicates(selected, adapter)
                    }
                }
            } else {
                showStrategyDialog { chosenPolicy ->
                    adapter.selectAllDuplicates(chosenPolicy)
                    val selected = adapter.checkedFiles.toList()
                    updateControls()
                    if (selected.isNotEmpty()) {
                        showBulkDeleteConfirmDialog(selected) {
                            deleteDuplicates(selected, adapter)
                        }
                    }
                }
            }
            return
        }

        // Safety check: check if any group is being entirely deleted
        val dangerousFiles = mutableListOf<String>()
        currentDuplicateGroups.forEach { group ->
            val groupFiles = group.files
            val selectedInGroup = groupFiles.filter { gf -> adapter.checkedFiles.any { it.path == gf.path } }
            if (selectedInGroup.size == groupFiles.size && groupFiles.isNotEmpty()) {
                dangerousFiles.add(groupFiles.first().filename)
            }
        }

        val onConfirm = {
            deleteDuplicates(toDelete, adapter)
        }

        if (dangerousFiles.isNotEmpty()) {
            DuplicateSafetySheet.newInstance(dangerousFiles, onConfirm)
                .show(supportFragmentManager, DuplicateSafetySheet.TAG)
        } else {
            showBulkDeleteConfirmDialog(toDelete, onConfirm)
        }
    }

    private fun showStrategyDialog(onChosen: (DuplicateRetentionManager.DuplicateRetentionPolicy) -> Unit) {
        val layoutRes = if (isTv) R.layout.dialog_duplicate_strategy_tv else R.layout.dialog_duplicate_strategy
        val dialogView = layoutInflater.inflate(layoutRes, null)
        val dialog = MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(dialogView)
            .create()

        val cardKeepOldest = dialogView.findViewById<View>(R.id.cardKeepOldest)
        val cardKeepNewest = dialogView.findViewById<View>(R.id.cardKeepNewest)
        val cardKeepMostComplete = dialogView.findViewById<View>(R.id.cardKeepMostComplete)
        val checkKeepOldest = dialogView.findViewById<ImageView>(R.id.checkKeepOldest)
        val checkKeepNewest = dialogView.findViewById<ImageView>(R.id.checkKeepNewest)
        val checkKeepMostComplete = dialogView.findViewById<ImageView>(R.id.checkKeepMostComplete)
        val checkRemember = dialogView.findViewById<android.widget.CompoundButton>(R.id.checkRememberStrategy)
        dialogView.findViewById<View>(R.id.rowRememberStrategy)?.setOnClickListener {
            checkRemember?.let { it.isChecked = !it.isChecked }
        }
        val btnConfirm = dialogView.findViewById<View>(R.id.btnConfirmStrategy)
        val btnCancel = dialogView.findViewById<View>(R.id.btnCancelStrategy)

        var selectedPolicy = DuplicateRetentionManager.DuplicateRetentionPolicy.KEEP_OLDEST

        fun updateSelection(policy: DuplicateRetentionManager.DuplicateRetentionPolicy) {
            selectedPolicy = policy
            val isOldest = policy == DuplicateRetentionManager.DuplicateRetentionPolicy.KEEP_OLDEST
            val isNewest = policy == DuplicateRetentionManager.DuplicateRetentionPolicy.KEEP_NEWEST
            val isComplete = policy == DuplicateRetentionManager.DuplicateRetentionPolicy.KEEP_MOST_COMPLETE

            checkKeepOldest?.visibility = if (isOldest) View.VISIBLE else View.GONE
            checkKeepNewest?.visibility = if (isNewest) View.VISIBLE else View.GONE
            checkKeepMostComplete?.visibility = if (isComplete) View.VISIBLE else View.GONE

            cardKeepOldest?.isSelected = isOldest
            cardKeepNewest?.isSelected = isNewest
            cardKeepMostComplete?.isSelected = isComplete
        }

        updateSelection(DuplicateRetentionManager.DuplicateRetentionPolicy.KEEP_OLDEST)

        cardKeepOldest?.setOnClickListener {
            updateSelection(DuplicateRetentionManager.DuplicateRetentionPolicy.KEEP_OLDEST)
        }
        cardKeepNewest?.setOnClickListener {
            updateSelection(DuplicateRetentionManager.DuplicateRetentionPolicy.KEEP_NEWEST)
        }
        cardKeepMostComplete?.setOnClickListener {
            updateSelection(DuplicateRetentionManager.DuplicateRetentionPolicy.KEEP_MOST_COMPLETE)
        }

        btnConfirm?.setOnClickListener {
            val remember = checkRemember?.isChecked == true
            if (remember) {
                DuplicateRetentionManager.saveStrategy(this, selectedPolicy, true)
            }
            dialog.dismiss()
            onChosen(selectedPolicy)
        }

        btnCancel?.setOnClickListener {
            dialog.dismiss()
        }

        dialog.show()
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        if (isTv) {
            cardKeepOldest?.requestFocus()
        }
    }

    private fun showBulkDeleteConfirmDialog(
        toDelete: List<FileIndex>,
        onConfirm: () -> Unit
    ) {
        val layoutRes = if (isTv) R.layout.dialog_analyzer_delete_confirm_tv else R.layout.dialog_analyzer_delete_confirm
        val dialogView = layoutInflater.inflate(layoutRes, null)
        val dialog = MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(dialogView)
            .create()

        val txtTitle = dialogView.findViewById<TextView>(R.id.txtTitle)
        val txtMessage = dialogView.findViewById<TextView>(R.id.txtDeleteMessage)

        val totalBytes = toDelete.sumOf { it.size }
        val sizeFormatted = Formatter.formatFileSize(this, totalBytes)
        txtTitle?.text = getString(R.string.analyzer_bulk_delete_confirm_title, toDelete.size)
        txtMessage?.text = getString(R.string.analyzer_bulk_delete_confirm_msg, toDelete.size, sizeFormatted)

        dialogView.findViewById<View>(R.id.btnDeleteConfirm)?.setOnClickListener {
            dialog.dismiss()
            onConfirm()
        }
        dialogView.findViewById<View>(R.id.btnCancel)?.setOnClickListener {
            dialog.dismiss()
        }

        dialog.show()
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
    }

    private fun showDeleteCompletionDialog(
        deletedCount: Int,
        savedBytes: Long,
        failedCount: Int,
        onDismiss: (() -> Unit)? = null
    ) {
        if (deletedCount == 0 && failedCount == 0) return
        val layoutRes = if (isTv) R.layout.dialog_duplicate_completion_tv else R.layout.dialog_duplicate_completion
        val dialogView = layoutInflater.inflate(layoutRes, null)
        val dialog = MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(dialogView)
            .create()

        val txtTitle = dialogView.findViewById<TextView>(R.id.txtCompletionTitle)
        val txtMessage = dialogView.findViewById<TextView>(R.id.txtCompletionMessage)
        val txtFailure = dialogView.findViewById<TextView>(R.id.txtCompletionFailure)
        val btnDone = dialogView.findViewById<View>(R.id.btnCompletionDone)

        val sizeFormatted = Formatter.formatFileSize(this, savedBytes)
        txtTitle?.text = getString(R.string.analyzer_delete_completion_title)
        txtMessage?.text = getString(R.string.analyzer_delete_completion_msg, deletedCount, sizeFormatted)

        if (failedCount > 0) {
            txtFailure?.visibility = View.VISIBLE
            txtFailure?.text = getString(R.string.analyzer_delete_completion_failed, failedCount)
        } else {
            txtFailure?.visibility = View.GONE
        }

        btnDone?.setOnClickListener {
            dialog.dismiss()
        }

        if (onDismiss != null) {
            dialog.setOnDismissListener { onDismiss() }
        }

        dialog.show()
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
    }

    private fun deleteDuplicates(toDelete: List<FileIndex>, adapter: AnalyzerDuplicateAdapter) {
        val paths = toDelete.map { it.path }.toSet()
        val totalCount = paths.size

        val progressLayoutRes = if (isTv) R.layout.dialog_deletion_progress_tv else R.layout.dialog_deletion_progress
        val progressView = layoutInflater.inflate(progressLayoutRes, null)
        val progressDialog = MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(progressView)
            .setCancelable(false)
            .create()

        val txtProgressDesc = progressView.findViewById<TextView>(R.id.txtDescription)
        txtProgressDesc?.text = getString(R.string.analyzer_delete_progress, 0, totalCount)
        progressDialog.show()
        progressDialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        lifecycleScope.launch {
            data class BatchDeleteOutcome(
                val deleted: Set<String>,
                val failedCount: Int,
                val hasProtectedFailed: Boolean,
                val movedTrashIds: List<Long>
            )
            val repo = UfmApplication.indexingRepository
            val outcome = withContext(Dispatchers.IO) {
                val deleted = mutableSetOf<String>()
                val movedTrashIds = mutableListOf<Long>()
                var failedCount = 0
                var hasProtectedFailed = false
                var processed = 0

                for (path in paths) {
                    val f = File(path)
                    val resolvedRule = za.kilowatch.ultimatefilemanager.recycle.FolderDeleteRulesManager
                        .resolveForLocalItem(this@FolderDuplicateFinderActivity, f)
                    val success = if (resolvedRule.shouldMoveToRecycleBin) {
                        val (storageId, storageType, _) = za.kilowatch.ultimatefilemanager.indexing.IndexingRepository.resolveStorageForPath(path)
                        val trashId = za.kilowatch.ultimatefilemanager.recycle.RecycleBinManager.moveToTrashWithId(
                            this@FolderDuplicateFinderActivity, f, storageType, storageId, storageId
                        )
                        if (trashId != null) {
                            movedTrashIds.add(trashId)
                            true
                        } else false
                    } else {
                        val isSaf = za.kilowatch.ultimatefilemanager.storage.SafTreeManager.isSafPath(path) ||
                                    za.kilowatch.ultimatefilemanager.storage.SafTreeManager.hasTreePermissionForPath(this@FolderDuplicateFinderActivity, path)
                        if (isSaf) {
                            za.kilowatch.ultimatefilemanager.storage.SafTreeManager.delete(this@FolderDuplicateFinderActivity, path)
                        } else if (ShizukuShellWrapper.canUseShizukuForPath(path)) {
                            ShizukuShellWrapper.delete(path)
                        } else {
                            f.exists() && f.delete()
                        }
                    }

                    if (success) {
                        deleted.add(path)
                    } else {
                        failedCount++
                        if (ShizukuShellWrapper.isProtectedPath(path)) {
                            hasProtectedFailed = true
                        }
                    }
                    processed++
                    if (processed % 15 == 0 || processed == totalCount) {
                        val current = processed
                        withContext(Dispatchers.Main) {
                            txtProgressDesc?.text = getString(R.string.analyzer_delete_progress, current, totalCount)
                        }
                    }
                }
                if (deleted.isNotEmpty()) {
                    repo.deleteFromIndex(deleted)
                }
                BatchDeleteOutcome(deleted, failedCount, hasProtectedFailed, movedTrashIds)
            }
            val deleted = outcome.deleted
            val failedCount = outcome.failedCount
            val hasProtectedFailed = outcome.hasProtectedFailed
            val movedTrashIds = outcome.movedTrashIds

            try {
                if (progressDialog.isShowing && !isFinishing && !isDestroyed) {
                    progressDialog.dismiss()
                }
            } catch (e: Exception) {
                // Ignore dismissal errors
            }

            if (deleted.isNotEmpty()) {
                hasDeletedFiles = true
                val deletedBytes = toDelete.filter { it.path in deleted }.sumOf { it.size }
                adapter.removeFiles(deleted)
                rawDuplicateGroups = rawDuplicateGroups.mapNotNull { g ->
                    val remaining = g.files.filter { it.path !in deleted }
                    if (remaining.size < 2) null
                    else g.copy(files = remaining, wastedBytes = remaining.sumOf { it.size } - remaining.minOf { it.size })
                }
                val remainingGroups = DuplicateCleanerUiHelper.filterGroupsByMinSize(
                    rawDuplicateGroups,
                    viewModel.minSizeBytes.value
                )

                currentDuplicateGroups = remainingGroups
                if (remainingGroups.isEmpty()) {
                    layoutEmptyState.visibility = View.VISIBLE
                    recyclerDuplicates.visibility = View.GONE
                    layoutDuplicateControls?.visibility = View.GONE
                } else {
                    updateControls()
                }

                val idsSnapshot = movedTrashIds.toList()
                showDeleteCompletionDialog(deleted.size, deletedBytes, failedCount) {
                    if (idsSnapshot.isNotEmpty() && !isFinishing && !isDestroyed) {
                        za.kilowatch.ultimatefilemanager.recycle.RecycleBinUndoHelper.showUndoSnackbar(
                            anchorView = findViewById(android.R.id.content),
                            lifecycleOwner = this@FolderDuplicateFinderActivity,
                            movedIds = idsSnapshot,
                            message = getString(R.string.recycle_bin_move_success, idsSnapshot.size),
                            onRestored = {
                                if (!isFinishing && !isDestroyed) {
                                    recreate()
                                }
                            }
                        )
                    }
                }
            }

            updateDeleteButtonVisibility(adapter.checkedFiles.size)

            if (failedCount > 0 && deleted.isEmpty()) {
                val shizukuAuthorized = ShizukuShellWrapper.isAuthorized()
                val msg = if (hasProtectedFailed && !shizukuAuthorized) {
                    getString(R.string.delete_error_shizuku_required)
                } else {
                    getString(R.string.delete_error)
                }
                Toast.makeText(this@FolderDuplicateFinderActivity, msg, Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun handleExit() {
        if (hasDeletedFiles) {
            val resultIntent = Intent().apply {
                putExtra(EXTRA_FILES_DELETED, true)
                putExtra(EXTRA_FOLDER_PATH, folderPath)
            }
            setResult(RESULT_OK, resultIntent)
        }
        finish()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        handleExit()
        super.onBackPressed()
    }
}
