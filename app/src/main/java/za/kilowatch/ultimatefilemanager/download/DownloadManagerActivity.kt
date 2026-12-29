package za.kilowatch.ultimatefilemanager.download

import android.app.Activity
import android.app.Dialog
import android.app.TimePickerDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.webkit.MimeTypeMap
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.ImageView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.FileProvider
import za.kilowatch.ultimatefilemanager.download.db.DownloadDatabase
import za.kilowatch.ultimatefilemanager.download.db.DownloadScheduleEntity
import za.kilowatch.ultimatefilemanager.viewer.ProtectedFileOpener
import java.util.concurrent.atomic.AtomicBoolean
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.libtorrent4j.TorrentInfo
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.indexing.IndexingRepository
import za.kilowatch.ultimatefilemanager.settings.LocaleHelper
import za.kilowatch.ultimatefilemanager.settings.ThemeHelper
import za.kilowatch.ultimatefilemanager.storage.FileBrowserActivity
import za.kilowatch.ultimatefilemanager.storage.StorageBrowserActivity
import za.kilowatch.ultimatefilemanager.util.DeviceUtils
import za.kilowatch.ultimatefilemanager.util.TransferConflictHelper
import java.io.File

/**
 * Unified Download Manager Activity for Mobile and Android TV.
 * Supports Direct HTTP/HTTPS downloads and BitTorrent / Magnet transfers.
 * Modeled after images/layout.jpeg with zero-seeding privacy protection.
 */
class DownloadManagerActivity : AppCompatActivity(), DownloadTransferManager.TransferUpdateListener {

    private var isTv = false
    private var txtSubtitle: TextView? = null
    private var layoutEmptyContainer: View? = null
    private var txtCurrentLocation: TextView? = null
    private var recyclerDownloads: RecyclerView? = null
    private var txtEmptyTransfers: TextView? = null
    private var adapter: DownloadTransferAdapter? = null
    private var activeDialogSaveLocationText: TextView? = null
    private var switchHttpIntercept: MaterialSwitch? = null
    private var txtHttpInterceptStatus: TextView? = null
    private var activeDirectDownloadDialog: Dialog? = null
    private var activeInterceptExplainDialog: Dialog? = null
    private var activeLegalGateDialog: Dialog? = null
    private var activeTorrentUnavailableDialog: Dialog? = null
    private var btnSpeedLimitPill: MaterialButton? = null
    private var editSearchDownloads: EditText? = null
    private var spinnerStatusFilter: Spinner? = null
    private var spinnerCategoryFilter: Spinner? = null
    private var cardClipboardBanner: View? = null
    private var txtClipboardUrl: TextView? = null
    private var statusFilterIndex: Int = 0
    private var categoryFilterIndex: Int = 0
    private var searchQuery: String = ""
    private var dismissedClipboardUrl: String? = null
    private var activeBatchUrlsEdit: EditText? = null
    private var activeSecondaryDialog: Dialog? = null
    private var activeDetailsItemId: String? = null
    private var activeDetailsStatus: TextView? = null
    private var activeDetailsProgress: SegmentedProgressView? = null
    private var activeDetailsTelemetry: TextView? = null
    private var activeDetailsSegmentsHeader: TextView? = null
    private var activeDetailsSegmentsList: TextView? = null
    private var activeDetailsForceRecheck: MaterialButton? = null
    private var activeDetailsRefreshUrl: View? = null
    private var activeDetailsChecksum: View? = null
    private var activeDetailsMismatchBanner: View? = null
    private var activeDetailsRestartZero: MaterialButton? = null
    private var activeDetailsErrorHistory: TextView? = null
    private var activeDetailsCancel: View? = null

    private val batchTxtPickerLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            lifecycleScope.launch {
                val content = withContext(Dispatchers.IO) {
                    runCatching {
                        contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                    }.getOrNull()
                }
                if (!content.isNullOrBlank()) {
                    val edit = activeBatchUrlsEdit
                    val existing = edit?.text?.toString()?.trim().orEmpty()
                    val merged = if (existing.isEmpty()) content else "$existing\n$content"
                    edit?.setText(merged)
                }
            }
        }
    }

    private val defaultBrowserRoleLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        updateHttpInterceptToggleUi()
    }

    private val folderPickerLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            val pickedPath = result.data?.getStringExtra(FileBrowserActivity.RESULT_SELECTED_LOCAL_PATH)
                ?: result.data?.getStringExtra(FileBrowserActivity.RESULT_SELECTED_PATH)
            if (!pickedPath.isNullOrBlank()) {
                DownloadPreferencesManager.setDownloadDir(this, pickedPath)
                updateLocationDisplay()
                activeDialogSaveLocationText?.text = pickedPath
            }
        }
    }

    private val torrentFilePickerLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            if (!TorrentEngineAvailability.isAvailable()) {
                showTorrentUnavailableDialog()
                return@registerForActivityResult
            }
            val pickedPath = result.data?.getStringExtra(FileBrowserActivity.RESULT_SELECTED_LOCAL_PATH)
                ?: result.data?.getStringExtra(FileBrowserActivity.RESULT_SELECTED_PATH)
            if (!pickedPath.isNullOrBlank()) {
                val file = File(pickedPath)
                if (file.exists()) {
                    val info = runCatching { TorrentInfo(file) }.getOrNull()
                    if (info != null) {
                        showTorrentFileSelectionDialog(info, file, DownloadPreferencesManager.getDownloadDir(this))
                    } else {
                        showTorrentInputDialog(preselectedFile = file)
                    }
                }
            }
        }
    }

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(LocaleHelper.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeHelper.applyTheme(this)
        super.onCreate(savedInstanceState)
        isTv = DeviceUtils.isTvDevice(this)

        if (!isTv) {
            enableEdgeToEdge()
        }

        val layoutRes = if (isTv) R.layout.activity_download_manager_tv else R.layout.activity_download_manager
        setContentView(layoutRes)

        // Setup Edge-to-Edge insets for mobile
        if (!isTv) {
            val root = findViewById<View>(R.id.main)
            if (root != null) {
                ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
                    val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
                    v.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom)
                    insets
                }
            }
        }

        txtSubtitle = findViewById(R.id.txtSubtitle)
        layoutEmptyContainer = findViewById(R.id.layoutEmptyContainer)
        txtCurrentLocation = findViewById(R.id.txtDownloadLocationPath)
        recyclerDownloads = findViewById(R.id.recyclerDownloads)
        txtEmptyTransfers = findViewById(R.id.txtEmptyTransfers)
        switchHttpIntercept = findViewById(R.id.switchHttpIntercept)
        txtHttpInterceptStatus = findViewById(R.id.txtHttpInterceptStatus)
        btnSpeedLimitPill = findViewById(R.id.btnSpeedLimitPill)
        editSearchDownloads = findViewById(R.id.editSearchDownloads)
        spinnerStatusFilter = findViewById(R.id.spinnerStatusFilter)
        spinnerCategoryFilter = findViewById(R.id.spinnerCategoryFilter)
        cardClipboardBanner = findViewById(R.id.cardClipboardBanner)
        txtClipboardUrl = findViewById(R.id.txtClipboardUrl)

        DownloadTransferManager.ensureInitialized(this)

        // Ensure PackageManager alias state stays synchronized with saved preference off the main thread
        lifecycleScope.launch(Dispatchers.IO) {
            HttpDownloadInterceptManager.syncComponentState(applicationContext)
        }

        findViewById<View>(R.id.btnBack)?.setOnClickListener { finish() }
        btnSpeedLimitPill?.setOnClickListener { showSpeedLimitDialog() }
        findViewById<View>(R.id.btnScheduler)?.setOnClickListener { showSchedulerDialog() }
        findViewById<View>(R.id.btnDownloadSettings)?.setOnClickListener {
            startActivity(Intent(this, DownloadSettingsActivity::class.java))
        }

        // Setup Top Cards
        findViewById<View>(R.id.cardDirectDownloads)?.setOnClickListener {
            showDirectDownloadInputDialog()
        }
        findViewById<View>(R.id.cardTorrentDownloads)?.setOnClickListener {
            if (!TorrentEngineAvailability.isAvailable()) {
                showTorrentUnavailableDialog()
            } else {
                showTorrentInputDialog()
            }
        }
        applyTorrentAvailabilityUi()
        findViewById<View>(R.id.cardBatchDownloads)?.setOnClickListener {
            showBatchDownloadDialog()
        }

        // Global queue actions & collapsible filter bar toggle
        val layoutFiltersBar = findViewById<View>(R.id.layoutFiltersBar)
        findViewById<View>(R.id.btnToggleFilters)?.setOnClickListener {
            layoutFiltersBar?.visibility =
                if (layoutFiltersBar?.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        }
        findViewById<View>(R.id.btnPauseAll)?.setOnClickListener {
            DownloadTransferManager.pauseAll()
        }
        findViewById<View>(R.id.btnResumeAll)?.setOnClickListener {
            DownloadTransferManager.resumeAll(this)
        }
        findViewById<View>(R.id.btnRetryFailed)?.setOnClickListener {
            DownloadTransferManager.retryAllFailed(this)
        }

        // Clipboard capture banner actions
        findViewById<View>(R.id.btnClipboardDownload)?.setOnClickListener {
            val url = txtClipboardUrl?.text?.toString()?.trim()
            cardClipboardBanner?.visibility = View.GONE
            if (!url.isNullOrBlank()) {
                dismissedClipboardUrl = url
                showDirectDownloadInputDialog(preselectedUrl = url)
            }
        }
        findViewById<View>(R.id.btnClipboardDismiss)?.setOnClickListener {
            dismissedClipboardUrl = txtClipboardUrl?.text?.toString()?.trim()
            cardClipboardBanner?.visibility = View.GONE
        }

        setupSearchAndFilters()

        // Setup HTTP Download Interception Toggle Card
        findViewById<View>(R.id.cardHttpIntercept)?.setOnClickListener {
            if (HttpDownloadInterceptManager.isEnabled(this)) {
                HttpDownloadInterceptManager.setEnabled(this, false)
                updateHttpInterceptToggleUi()
            } else {
                showHttpInterceptExplanationDialog()
            }
        }
        updateHttpInterceptToggleUi()

        // Setup Location row
        findViewById<View>(R.id.rowDownloadLocation)?.setOnClickListener {
            launchFolderPicker()
        }
        findViewById<View>(R.id.btnChangeLocation)?.setOnClickListener {
            launchFolderPicker()
        }

        // Setup RecyclerView
        adapter = DownloadTransferAdapter(
            isTv = isTv,
            onPauseResumeClicked = { item ->
                if (item.state == DownloadTransferManager.TransferState.DOWNLOADING ||
                    item.state == DownloadTransferManager.TransferState.QUEUED ||
                    item.state == DownloadTransferManager.TransferState.CHECKING
                ) {
                    DownloadTransferManager.pauseTransfer(item.id)
                } else {
                    DownloadTransferManager.resumeTransfer(this, item.id)
                    if (item.type != DownloadTransferManager.TransferType.DIRECT_HTTP &&
                        !TorrentEngineAvailability.isAvailable()
                    ) {
                        showTorrentUnavailableDialog()
                    }
                }
            },
            onCancelClicked = { item ->
                showDeleteTransferConfirmationDialog(item)
            },
            onItemClicked = { item ->
                if (item.state == DownloadTransferManager.TransferState.COMPLETED) {
                    openCompletedFile(item)
                } else {
                    showDownloadDetailsDialog(item)
                }
            },
            onMoreClicked = { item ->
                showTransferActionDialog(item)
            }
        )
        recyclerDownloads?.layoutManager = LinearLayoutManager(this)
        recyclerDownloads?.adapter = adapter

        updateLocationDisplay()
        updateSpeedLimitPillUi()
        refreshTransfersList()

        // Defer Mandatory Legal Gate check until after onCreate finishes so the activity
        // does not synchronously inflate a second Material dialog layout during launch.
        window.decorView.post {
            if (!isFinishing && !isDestroyed) {
                runLegalGateForIntent(intent)
            }
        }
    }

    private fun runLegalGateForIntent(targetIntent: Intent?) {
        if (activeLegalGateDialog?.isShowing == true) return
        activeLegalGateDialog = DownloadLegalGateHelper.checkAndGate(this) {
            activeLegalGateDialog = null
            handleIncomingIntent(targetIntent)
        }
    }

    override fun onResume() {
        super.onResume()
        DownloadTransferManager.addListener(this)
        applyTorrentAvailabilityUi()
        updateLocationDisplay()
        updateHttpInterceptToggleUi()
        updateSpeedLimitPillUi()
        checkClipboardUrlBanner()
        refreshTransfersList()
    }

    override fun onPause() {
        super.onPause()
        DownloadTransferManager.removeListener(this)
    }

    override fun onDestroy() {
        activeLegalGateDialog?.takeIf { it.isShowing }?.dismiss()
        activeLegalGateDialog = null
        activeTorrentUnavailableDialog?.takeIf { it.isShowing }?.dismiss()
        activeTorrentUnavailableDialog = null
        activeDirectDownloadDialog?.takeIf { it.isShowing }?.dismiss()
        activeDirectDownloadDialog = null
        activeInterceptExplainDialog?.takeIf { it.isShowing }?.dismiss()
        activeInterceptExplainDialog = null
        activeSecondaryDialog?.takeIf { it.isShowing }?.dismiss()
        activeSecondaryDialog = null
        clearActiveDetailsRefs()
        super.onDestroy()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        runLegalGateForIntent(intent)
    }

    override fun onTransfersChanged() {
        runOnUiThread {
            refreshTransfersList()
            activeDetailsItemId?.let { id ->
                DownloadTransferManager.getTransferById(id)?.let { updateLiveDetailsUi(it) }
            }
        }
    }

    override fun onTransferProgress(item: DownloadTransferManager.TransferItem) {
        runOnUiThread {
            refreshTransfersList()
            if (activeDetailsItemId == item.id) {
                updateLiveDetailsUi(item)
            }
        }
    }

    override fun onPreflightFailed(
        item: DownloadTransferManager.TransferItem,
        result: StoragePreflightValidator.ValidationResult
    ) {
        runOnUiThread {
            when (result.errorType) {
                StoragePreflightValidator.ErrorType.FAT32_LIMIT_EXCEEDED -> {
                    val sizeFormatted = formatBytes(result.offendingFileSize)
                    MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
                        .setTitle(R.string.download_storage_fat32_error_title)
                        .setMessage(getString(R.string.download_storage_fat32_error_msg, sizeFormatted))
                        .setPositiveButton(R.string.download_storage_choose_new_location) { _, _ ->
                            launchFolderPicker()
                        }
                        .setNegativeButton(android.R.string.cancel, null)
                        .show()
                }
                StoragePreflightValidator.ErrorType.INSUFFICIENT_SPACE -> {
                    val reqFormatted = formatBytes(result.requiredBytes)
                    val availFormatted = formatBytes(result.availableBytes)
                    MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
                        .setTitle(R.string.download_storage_insufficient_title)
                        .setMessage(getString(R.string.download_storage_insufficient_msg, reqFormatted, availFormatted))
                        .setPositiveButton(R.string.download_storage_choose_new_location) { _, _ ->
                            launchFolderPicker()
                        }
                        .setNegativeButton(android.R.string.cancel, null)
                        .show()
                }
                else -> {
                    Toast.makeText(this, "Target directory is not writable", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun refreshTransfersList() {
        val allList = DownloadTransferManager.getAllTransfers()
        val filtered = allList.filter { item ->
            val statusMatches = when (statusFilterIndex) {
                1 -> item.state == DownloadTransferManager.TransferState.DOWNLOADING ||
                    item.state == DownloadTransferManager.TransferState.CHECKING
                2 -> item.state == DownloadTransferManager.TransferState.QUEUED ||
                    item.state == DownloadTransferManager.TransferState.SCHEDULED ||
                    item.isConstraintQueued()
                3 -> item.state == DownloadTransferManager.TransferState.PAUSED
                4 -> item.state == DownloadTransferManager.TransferState.COMPLETED
                5 -> item.state == DownloadTransferManager.TransferState.ERROR
                else -> true
            }
            val categoryMatches = when (categoryFilterIndex) {
                1 -> item.category == DownloadCategoryMatcher.DownloadCategory.COMPRESSED.name
                2 -> item.category == DownloadCategoryMatcher.DownloadCategory.DOCUMENTS.name
                3 -> item.category == DownloadCategoryMatcher.DownloadCategory.MUSIC.name
                4 -> item.category == DownloadCategoryMatcher.DownloadCategory.PROGRAMS.name
                5 -> item.category == DownloadCategoryMatcher.DownloadCategory.VIDEOS.name
                6 -> item.category == DownloadCategoryMatcher.DownloadCategory.IMAGES.name
                7 -> item.category == DownloadCategoryMatcher.DownloadCategory.OTHER.name
                else -> true
            }
            val queryMatches = searchQuery.isBlank() ||
                item.title.contains(searchQuery, ignoreCase = true) ||
                item.sourceUriOrUrl.contains(searchQuery, ignoreCase = true)

            statusMatches && categoryMatches && queryMatches
        }

        adapter?.submitList(filtered)
        layoutEmptyContainer?.visibility = if (filtered.isEmpty()) View.VISIBLE else View.GONE
        recyclerDownloads?.visibility = if (filtered.isEmpty()) View.GONE else View.VISIBLE

        val activeCount = allList.count { it.state == DownloadTransferManager.TransferState.DOWNLOADING }
        val checkingCount = allList.count { it.state == DownloadTransferManager.TransferState.CHECKING }
        val totalSpeed = allList.sumOf { it.speedBytesPerSec }
        txtSubtitle?.text = when {
            allList.isEmpty() -> getString(R.string.download_no_transfers)
            activeCount > 0 && checkingCount > 0 -> {
                val speedStr = formatSpeed(totalSpeed)
                val checkStr = getString(R.string.download_subtitle_checking, checkingCount)
                if (totalSpeed > 0) "$activeCount downloading • $checkStr • $speedStr"
                else "$activeCount downloading • $checkStr"
            }
            activeCount > 0 -> {
                val speedStr = formatSpeed(totalSpeed)
                if (totalSpeed > 0) "$activeCount downloading • $speedStr" else "$activeCount downloading"
            }
            checkingCount > 0 -> getString(R.string.download_subtitle_checking, checkingCount)
            else -> "${allList.size} transfers"
        }
    }

    private fun updateLocationDisplay() {
        val appCtx = applicationContext
        lifecycleScope.launch {
            val path = withContext(Dispatchers.IO) {
                DownloadPreferencesManager.getDownloadDir(appCtx).absolutePath
            }
            if (!isFinishing && !isDestroyed) {
                txtCurrentLocation?.text = path
            }
        }
    }

    private fun launchFolderPicker() {
        val intent = Intent(this, StorageBrowserActivity::class.java).apply {
            putExtra(FileBrowserActivity.EXTRA_TORRENT_DOWNLOAD_LOCATION_PICKER, true)
        }
        folderPickerLauncher.launch(intent)
    }

    private fun cacheTorrentUri(uri: Uri): File? {
        return try {
            val fileName = contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (nameIndex != -1 && cursor.moveToFirst()) cursor.getString(nameIndex) else null
            } ?: "download_${System.currentTimeMillis()}.torrent"

            val torrentDir = File(filesDir, "torrents").apply { mkdirs() }
            val target = File(torrentDir, fileName)
            contentResolver.openInputStream(uri)?.use { input ->
                target.outputStream().use { output ->
                    input.copyTo(output)
                }
            }
            if (target.exists() && target.length() > 0) target else null
        } catch (e: Exception) {
            null
        }
    }

    private fun updateHttpInterceptToggleUi() {
        val appCtx = applicationContext
        val enabled = HttpDownloadInterceptManager.isEnabled(appCtx)
        switchHttpIntercept?.isChecked = enabled
        if (!enabled) {
            txtHttpInterceptStatus?.text = getString(R.string.download_intercept_subtitle_off)
            return
        }
        lifecycleScope.launch {
            val (isDefault, fallback) = withContext(Dispatchers.IO) {
                val defaultHeld = HttpDownloadInterceptManager.isDefaultBrowser(appCtx)
                val fb = if (defaultHeld) HttpDownloadInterceptManager.resolveFallbackBrowser(appCtx) else null
                defaultHeld to fb
            }
            if (!isFinishing && !isDestroyed && HttpDownloadInterceptManager.isEnabled(appCtx)) {
                txtHttpInterceptStatus?.text = when {
                    isDefault && fallback != null ->
                        getString(R.string.download_intercept_subtitle_on_browser, fallback.label)
                    isDefault ->
                        getString(R.string.download_intercept_subtitle_on)
                    else ->
                        getString(R.string.download_intercept_subtitle_needs_default)
                }
            }
        }
    }

    private fun showHttpInterceptExplanationDialog() {
        activeInterceptExplainDialog?.takeIf { it.isShowing }?.dismiss()
        activeInterceptExplainDialog = null

        val layoutRes = if (isTv) {
            R.layout.dialog_http_intercept_explain_tv
        } else {
            R.layout.dialog_http_intercept_explain
        }
        val dialogView = LayoutInflater.from(this).inflate(layoutRes, null, false)

        val btnEnable = dialogView.findViewById<MaterialButton>(R.id.btnInterceptEnable)
        val btnCancel = dialogView.findViewById<MaterialButton>(R.id.btnInterceptCancel)
        val fallbackSection = dialogView.findViewById<View>(R.id.layoutFallbackBrowserSection)
        val spinnerFallback = dialogView.findViewById<Spinner>(R.id.spinnerFallbackBrowser)

        val installedBrowsers = HttpDownloadInterceptManager.getInstalledBrowsers(this)
        val currentFallback = HttpDownloadInterceptManager.resolveFallbackBrowser(this)
        if (installedBrowsers.isNotEmpty() && spinnerFallback != null) {
            fallbackSection?.visibility = View.VISIBLE
            val itemLayoutRes = if (isTv) R.layout.item_tv_spinner_dropdown else R.layout.item_dropdown_popup
            val labels = installedBrowsers.map { it.label }
            val padV = (8 * resources.displayMetrics.density).toInt()
            val padH = (12 * resources.displayMetrics.density).toInt()
            val adapter = object : ArrayAdapter<String>(this, itemLayoutRes, labels) {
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
            adapter.setDropDownViewResource(itemLayoutRes)
            spinnerFallback.adapter = adapter
            val selectedIndex = currentFallback?.let { fb ->
                installedBrowsers.indexOfFirst { it.packageName == fb.packageName }
            }?.takeIf { it >= 0 } ?: 0
            spinnerFallback.setSelection(selectedIndex)
        } else {
            fallbackSection?.visibility = View.GONE
        }

        val dialog = MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(dialogView)
            .setCancelable(true)
            .create()

        btnEnable?.setOnClickListener {
            if (installedBrowsers.isNotEmpty() && spinnerFallback != null) {
                val idx = spinnerFallback.selectedItemPosition.coerceIn(0, installedBrowsers.lastIndex)
                HttpDownloadInterceptManager.setFallbackBrowserPackage(this, installedBrowsers[idx].packageName)
            }
            HttpDownloadInterceptManager.setEnabled(this, true)
            updateHttpInterceptToggleUi()
            dialog.dismiss()

            // Prompt user to set UFM as Default Browser so direct link taps (e.g. WhatsApp) route through UFM
            if (!HttpDownloadInterceptManager.isDefaultBrowser(this)) {
                runCatching {
                    defaultBrowserRoleLauncher.launch(
                        HttpDownloadInterceptManager.createRequestDefaultBrowserIntent(this)
                    )
                }
            }
        }

        btnCancel?.setOnClickListener {
            updateHttpInterceptToggleUi()
            dialog.dismiss()
        }

        dialog.setOnCancelListener {
            updateHttpInterceptToggleUi()
        }

        dialog.setOnDismissListener {
            if (activeInterceptExplainDialog === dialog) {
                activeInterceptExplainDialog = null
            }
        }

        activeInterceptExplainDialog = dialog
        dialog.show()
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        if (isTv) {
            btnEnable?.requestFocus()
        }
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent == null) return
        val extraPath = intent.getStringExtra("extra_torrent_path")
        if (!extraPath.isNullOrBlank()) {
            if (!TorrentEngineAvailability.isAvailable()) {
                showTorrentUnavailableDialog()
                return
            }
            val f = File(extraPath)
            if (f.exists()) {
                val info = runCatching { TorrentInfo(f) }.getOrNull()
                if (info != null) {
                    showTorrentFileSelectionDialog(info, f, DownloadPreferencesManager.getDownloadDir(this))
                } else {
                    showTorrentInputDialog(preselectedFile = f)
                }
                return
            }
        }

        // Handle "Share to UFM" ("Download with UFM") text/URL shares
        if (intent.action == Intent.ACTION_SEND) {
            if (!HttpDownloadInterceptManager.isEnabled(this)) {
                Toast.makeText(this, R.string.download_intercept_disabled_notice, Toast.LENGTH_SHORT).show()
                if (isTaskRoot) finish()
                return
            }
            val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT)?.takeIf { it.isNotBlank() }
                ?: intent.getStringExtra(Intent.EXTRA_SUBJECT)?.takeIf { it.isNotBlank() }
                ?: intent.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)?.toString()
            val extractedUrl = HttpDownloadUrlExtractor.extractHttpUrl(sharedText)
            if (extractedUrl != null) {
                showDirectDownloadInputDialog(preselectedUrl = extractedUrl)
            } else {
                Toast.makeText(this, R.string.download_intercept_invalid_url, Toast.LENGTH_SHORT).show()
                if (isTaskRoot) finish()
            }
            return
        }

        val uri = intent.data ?: intent.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri ?: return
        val scheme = uri.scheme?.lowercase()

        when {
            scheme == "magnet" -> {
                if (!TorrentEngineAvailability.isAvailable()) {
                    showTorrentUnavailableDialog()
                } else {
                    showTorrentInputDialog(preselectedMagnet = uri.toString())
                }
            }
            scheme == "http" || scheme == "https" -> {
                if (!HttpDownloadInterceptManager.isEnabled(this)) {
                    Toast.makeText(this, R.string.download_intercept_disabled_notice, Toast.LENGTH_SHORT).show()
                    if (isTaskRoot) finish()
                    return
                }
                val rawUrl = uri.toString()
                if (HttpDownloadUrlExtractor.isValidHttpUrl(rawUrl)) {
                    showDirectDownloadInputDialog(preselectedUrl = rawUrl)
                } else {
                    Toast.makeText(this, R.string.download_intercept_invalid_url, Toast.LENGTH_SHORT).show()
                    if (isTaskRoot) finish()
                }
            }
            scheme == "file" -> {
                val path = uri.path
                if (path != null && path.endsWith(".torrent", ignoreCase = true)) {
                    if (!TorrentEngineAvailability.isAvailable()) {
                        showTorrentUnavailableDialog()
                    } else {
                        val f = File(path)
                        val info = runCatching { TorrentInfo(f) }.getOrNull()
                        if (info != null) {
                            showTorrentFileSelectionDialog(info, f, DownloadPreferencesManager.getDownloadDir(this))
                        } else {
                            showTorrentInputDialog(preselectedFile = f)
                        }
                    }
                }
            }
            scheme == "content" -> {
                if (!TorrentEngineAvailability.isAvailable()) {
                    showTorrentUnavailableDialog()
                } else {
                    val cached = cacheTorrentUri(uri)
                    if (cached != null) {
                        val info = runCatching { TorrentInfo(cached) }.getOrNull()
                        if (info != null) {
                            showTorrentFileSelectionDialog(info, cached, DownloadPreferencesManager.getDownloadDir(this))
                        } else {
                            showTorrentInputDialog(preselectedFile = cached)
                        }
                    }
                }
            }
        }
    }

    private fun showDirectDownloadInputDialog(preselectedUrl: String? = null) {
        activeDirectDownloadDialog?.takeIf { it.isShowing }?.dismiss()
        activeDirectDownloadDialog = null

        val layoutRes = if (isTv) R.layout.dialog_direct_download_tv else R.layout.dialog_direct_download
        val dialogView = LayoutInflater.from(this).inflate(layoutRes, null, false)

        val editUrl = dialogView.findViewById<EditText>(R.id.editDownloadUrl)
        val btnPaste = dialogView.findViewById<View>(R.id.btnPasteClipboard)
        val txtLocation = dialogView.findViewById<TextView>(R.id.txtSaveLocation)
        val btnChangeLoc = dialogView.findViewById<View>(R.id.btnChangeLocation)
        val btnStart = dialogView.findViewById<MaterialButton>(R.id.btnStartDownload)
        val btnCancel = dialogView.findViewById<MaterialButton>(R.id.btnCancel)
        val btnToggleAdvanced = dialogView.findViewById<MaterialButton>(R.id.btnToggleAdvanced)
        val layoutAdvanced = dialogView.findViewById<View>(R.id.layoutAdvancedOptions)
        val editCustomName = dialogView.findViewById<EditText>(R.id.editCustomFileName)
        val spinnerSegments = dialogView.findViewById<Spinner>(R.id.spinnerAddSegments)
        val editSpeedKb = dialogView.findViewById<EditText>(R.id.editAddSpeedLimitKb)
        val editReferer = dialogView.findViewById<EditText>(R.id.editAddReferer)
        val editCookie = dialogView.findViewById<EditText>(R.id.editAddCookie)
        val editUa = dialogView.findViewById<EditText>(R.id.editAddUserAgent)
        val editCustomHeaders = dialogView.findViewById<EditText>(R.id.editAddCustomHeaders)
        val editAuthUser = dialogView.findViewById<EditText>(R.id.editAddAuthUser)
        val editAuthPass = dialogView.findViewById<EditText>(R.id.editAddAuthPass)
        val editExpectedChecksum = dialogView.findViewById<EditText>(R.id.editAddExpectedChecksum)
        val switchScheduled = dialogView.findViewById<com.google.android.material.materialswitch.MaterialSwitch>(R.id.switchAddScheduled)
        dialogView.findViewById<View>(R.id.rowAddScheduled)?.setOnClickListener {
            switchScheduled?.let { it.isChecked = !it.isChecked }
        }

        val segmentOptions = listOf(1, 2, 4, 6, 8, 12, 16)
        if (spinnerSegments != null) {
            setupUfmSpinner(spinnerSegments, segmentOptions.map { "$it" })
            val defSeg = DownloadPreferencesManager.getDefaultSegments(this)
            spinnerSegments.setSelection(segmentOptions.indexOf(defSeg).takeIf { it >= 0 } ?: 4, false)
        }

        btnToggleAdvanced?.setOnClickListener {
            layoutAdvanced?.visibility = if (layoutAdvanced?.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        }

        if (!preselectedUrl.isNullOrBlank()) {
            editUrl?.setText(preselectedUrl)
        } else if (DownloadPreferencesManager.isClipboardCaptureEnabled(this)) {
            val clipUrl = readValidClipboardUrl()
            if (clipUrl != null) editUrl?.setText(clipUrl)
        }

        txtLocation?.text = DownloadPreferencesManager.getDownloadDir(this).absolutePath
        activeDialogSaveLocationText = txtLocation

        btnPaste?.setOnClickListener {
            val clip = (getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager)?.primaryClip
            if (clip != null && clip.itemCount > 0) {
                val text = clip.getItemAt(0).text?.toString()?.trim()
                if (!text.isNullOrEmpty()) {
                    editUrl?.setText(text)
                }
            }
        }

        btnChangeLoc?.setOnClickListener {
            launchFolderPicker()
        }

        val dialog = MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(dialogView)
            .setCancelable(true)
            .create()

        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        btnCancel?.setOnClickListener {
            dialog.dismiss()
        }

        btnStart?.setOnClickListener {
            val url = editUrl?.text?.toString()?.trim() ?: ""
            if (!HttpDownloadUrlExtractor.isValidHttpUrl(url)) {
                editUrl?.error = getString(R.string.download_intercept_invalid_url)
                return@setOnClickListener
            }

            val baseDir = DownloadPreferencesManager.getDownloadDir(this)
            val customName = editCustomName?.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }
            val fileName = SegmentSplitter.sanitizeFileName(customName)
                ?: HttpDownloadUrlExtractor.extractSafeFileName(url)
            val chosenSegments = segmentOptions.getOrElse(spinnerSegments?.selectedItemPosition ?: 4) {
                DownloadPreferencesManager.getDefaultSegments(this)
            }
            val perItemSpeedBps = (editSpeedKb?.text?.toString()?.trim()?.toLongOrNull() ?: 0L) * 1024L
            val headers = DownloadCredentialStore.HttpRequestHeaders(
                userAgent = editUa?.text?.toString()?.trim()?.takeIf { it.isNotEmpty() },
                referer = editReferer?.text?.toString()?.trim()?.takeIf { it.isNotEmpty() },
                cookie = editCookie?.text?.toString()?.trim()?.takeIf { it.isNotEmpty() },
                basicAuthUser = editAuthUser?.text?.toString()?.trim()?.takeIf { it.isNotEmpty() },
                basicAuthPassword = editAuthPass?.text?.toString()?.takeIf { it.isNotEmpty() },
                customHeaders = DownloadCredentialStore.parseCustomHeadersText(editCustomHeaders?.text?.toString())
            )
            val expectedHash = editExpectedChecksum?.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }
            val inferredAlgo = DownloadChecksumVerifier.Algorithm.inferFromHash(expectedHash)?.jcaName
            val addScheduled = switchScheduled?.isChecked == true

            val baseOptions = DownloadTransferManager.HttpAddOptions(
                targetFolder = baseDir,
                customFileName = fileName,
                segmentCount = chosenSegments,
                speedLimitBytesPerSec = perItemSpeedBps,
                headers = headers,
                expectedChecksum = expectedHash,
                expectedChecksumAlgo = inferredAlgo,
                addAsScheduled = addScheduled
            )

            val resolvedDir = DownloadCategoryMatcher.resolveTargetDirectory(
                baseDir = baseDir,
                fileName = fileName,
                autoCategorizeEnabled = DownloadPreferencesManager.isAutoCategorizeEnabled(this),
                rulesJson = DownloadPreferencesManager.getCategoryRulesJson(this)
            )
            val destFile = File(resolvedDir, fileName)
            val dupPolicy = DownloadPreferencesManager.getDuplicatePolicy(this)

            fun proceedEnqueue() {
                if (destFile.exists() && dupPolicy == DownloadPreferencesManager.DuplicatePolicy.ASK) {
                    lifecycleScope.launch {
                        val action = TransferConflictHelper.showConflictDialog(
                            activity = this@DownloadManagerActivity,
                            fileName = fileName,
                            isFolder = destFile.isDirectory,
                            destSizeBytes = destFile.length(),
                            applyToAllRef = booleanArrayOf(false)
                        )
                        when (action) {
                            TransferConflictHelper.ConflictAction.OVERWRITE -> {
                                DownloadTransferManager.startHttpDownload(
                                    this@DownloadManagerActivity,
                                    url,
                                    baseOptions.copy(duplicatePolicyOverride = DownloadPreferencesManager.DuplicatePolicy.OVERWRITE)
                                )
                                dialog.dismiss()
                            }
                            TransferConflictHelper.ConflictAction.KEEP_BOTH -> {
                                DownloadTransferManager.startHttpDownload(
                                    this@DownloadManagerActivity,
                                    url,
                                    baseOptions.copy(duplicatePolicyOverride = DownloadPreferencesManager.DuplicatePolicy.AUTO_RENAME)
                                )
                                dialog.dismiss()
                            }
                            TransferConflictHelper.ConflictAction.SKIP,
                            TransferConflictHelper.ConflictAction.CANCEL -> Unit
                        }
                    }
                } else {
                    DownloadTransferManager.startHttpDownload(this, url, baseOptions)
                    dialog.dismiss()
                }
            }

            if (DownloadTransferManager.hasActiveOrQueuedUrl(url)) {
                MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
                    .setMessage(R.string.download_duplicate_url_warning)
                    .setPositiveButton(R.string.download_action_start) { _, _ -> proceedEnqueue() }
                    .setNegativeButton(R.string.cancel, null)
                    .show()
            } else {
                proceedEnqueue()
            }
        }

        dialog.setOnDismissListener {
            if (activeDialogSaveLocationText == txtLocation) {
                activeDialogSaveLocationText = null
            }
            if (activeDirectDownloadDialog === dialog) {
                activeDirectDownloadDialog = null
            }
        }

        activeDirectDownloadDialog = dialog
        dialog.show()

        if (isTv) {
            dialog.window?.setLayout(
                (resources.displayMetrics.widthPixels * 0.50).toInt(),
                android.view.WindowManager.LayoutParams.WRAP_CONTENT
            )
        }
    }

    private fun applyTorrentAvailabilityUi() {
        if (TorrentEngineAvailability.isAvailable()) return
        val isOldAndroid = TorrentEngineAvailability.unavailableReason() ==
            TorrentEngineAvailability.UnavailableReason.ANDROID_VERSION_TOO_OLD

        if (isTv) {
            findViewById<TextView>(R.id.txtTorrentDownloadsSubtitle)?.setText(
                if (isOldAndroid) R.string.download_torrent_android_9_subtitle
                else R.string.download_torrent_unavailable_subtitle
            )
        } else {
            findViewById<View>(R.id.imgTorrentDownloadsIcon)?.alpha = 0.65f
            findViewById<TextView>(R.id.txtTorrentDownloadsTitle)?.apply {
                alpha = 0.78f
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
            }
            findViewById<TextView>(R.id.txtTorrentUnavailableBadge)?.apply {
                setText(
                    if (isOldAndroid) R.string.download_torrent_android_9_badge
                    else R.string.download_torrent_unavailable_badge
                )
                visibility = View.VISIBLE
            }
        }
    }

    private fun showTorrentUnavailableDialog() {
        if (isFinishing || isDestroyed) return
        activeTorrentUnavailableDialog?.takeIf { it.isShowing }?.dismiss()
        activeTorrentUnavailableDialog = null

        val layoutRes = if (isTv) R.layout.dialog_torrent_unavailable_tv else R.layout.dialog_torrent_unavailable
        val dialogView = LayoutInflater.from(this).inflate(layoutRes, null, false)

        val isOldAndroid = TorrentEngineAvailability.unavailableReason() ==
            TorrentEngineAvailability.UnavailableReason.ANDROID_VERSION_TOO_OLD
        dialogView.findViewById<TextView>(R.id.txtMessage)?.setText(
            if (isOldAndroid) R.string.download_torrent_unavailable_android_9_msg
            else R.string.download_torrent_unavailable_native_msg
        )

        val btnDismiss = dialogView.findViewById<MaterialButton>(R.id.btnDismiss)

        val dialog = MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(dialogView)
            .setCancelable(true)
            .create()

        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        btnDismiss?.setOnClickListener { dialog.dismiss() }
        dialog.setOnDismissListener {
            if (activeTorrentUnavailableDialog == dialog) {
                activeTorrentUnavailableDialog = null
            }
        }
        activeTorrentUnavailableDialog = dialog

        dialog.show()

        if (isTv) {
            dialog.window?.setLayout(
                (560 * resources.displayMetrics.density).toInt(),
                android.view.WindowManager.LayoutParams.WRAP_CONTENT
            )
            btnDismiss?.requestFocus()
        }
    }

    private fun showTorrentInputDialog(preselectedFile: File? = null, preselectedMagnet: String? = null) {
        if (!TorrentEngineAvailability.isAvailable()) {
            showTorrentUnavailableDialog()
            return
        }
        val layoutRes = if (isTv) R.layout.dialog_torrent_download_tv else R.layout.dialog_torrent_download
        val dialogView = LayoutInflater.from(this).inflate(layoutRes, null, false)

        var currentSelectedFile: File? = preselectedFile

        val cardSelectedTorrent = dialogView.findViewById<View>(R.id.cardSelectedTorrent)
        val txtTorrentFileName = dialogView.findViewById<TextView>(R.id.txtTorrentFileName)
        val txtTorrentFileSize = dialogView.findViewById<TextView>(R.id.txtTorrentFileSize)
        val btnRemoveTorrentFile = dialogView.findViewById<View>(R.id.btnRemoveTorrentFile)

        val layoutMagnetSection = dialogView.findViewById<View>(R.id.layoutMagnetSection)
        val editMagnetUrl = dialogView.findViewById<EditText>(R.id.editMagnetUrl)
        val btnPasteMagnet = dialogView.findViewById<View>(R.id.btnPasteMagnet)
        val btnBrowseTorrentFile = dialogView.findViewById<View>(R.id.btnBrowseTorrentFile)

        val txtLocation = dialogView.findViewById<TextView>(R.id.txtSaveLocation)
        val btnChangeLoc = dialogView.findViewById<View>(R.id.btnChangeLocation)
        val btnStart = dialogView.findViewById<MaterialButton>(R.id.btnStartDownload)
        val btnCancel = dialogView.findViewById<MaterialButton>(R.id.btnCancel)

        txtLocation?.text = DownloadPreferencesManager.getDownloadDir(this).absolutePath
        activeDialogSaveLocationText = txtLocation

        fun updateUI() {
            val f = currentSelectedFile
            if (f != null && f.exists()) {
                cardSelectedTorrent?.visibility = View.VISIBLE
                txtTorrentFileName?.text = f.name
                txtTorrentFileSize?.text = formatBytes(f.length())
                layoutMagnetSection?.visibility = View.GONE
            } else {
                cardSelectedTorrent?.visibility = View.GONE
                layoutMagnetSection?.visibility = View.VISIBLE
                if (!preselectedMagnet.isNullOrBlank()) {
                    editMagnetUrl?.setText(preselectedMagnet)
                }
            }
        }
        updateUI()

        btnRemoveTorrentFile?.setOnClickListener {
            currentSelectedFile = null
            updateUI()
        }

        btnPasteMagnet?.setOnClickListener {
            val clip = (getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager)?.primaryClip
            if (clip != null && clip.itemCount > 0) {
                val text = clip.getItemAt(0).text?.toString()?.trim()
                if (!text.isNullOrEmpty()) {
                    editMagnetUrl?.setText(text)
                }
            }
        }

        btnChangeLoc?.setOnClickListener {
            launchFolderPicker()
        }

        val dialog = MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(dialogView)
            .setCancelable(true)
            .create()

        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        btnBrowseTorrentFile?.setOnClickListener {
            dialog.dismiss()
            val intent = Intent(this, StorageBrowserActivity::class.java).apply {
                putExtra(FileBrowserActivity.EXTRA_PICKER_MODE, true)
                putExtra(FileBrowserActivity.EXTRA_PICKER_EXTENSIONS, "torrent")
            }
            torrentFilePickerLauncher.launch(intent)
        }

        btnCancel?.setOnClickListener {
            dialog.dismiss()
        }

        btnStart?.setOnClickListener {
            val targetDir = DownloadPreferencesManager.getDownloadDir(this)
            val file = currentSelectedFile

            if (file != null && file.exists()) {
                val torrentInfo = runCatching { TorrentInfo(file) }.getOrNull()
                if (torrentInfo != null) {
                    dialog.dismiss()
                    showTorrentFileSelectionDialog(torrentInfo, file, targetDir)
                    return@setOnClickListener
                }
                Toast.makeText(this, "Failed to inspect torrent file", Toast.LENGTH_SHORT).show()
            } else {
                val magnetUri = editMagnetUrl?.text?.toString()?.trim() ?: ""
                if (magnetUri.isBlank() || !magnetUri.startsWith("magnet:?", ignoreCase = true)) {
                    editMagnetUrl?.error = "Please enter a valid Magnet link"
                    return@setOnClickListener
                }
                startMagnetResolutionFlow(magnetUri, dialog)
            }
        }
        za.kilowatch.ultimatefilemanager.ui.IconTooltipHelper.attachTooltips(dialogView)

        dialog.setOnDismissListener {
            if (activeDialogSaveLocationText == txtLocation) {
                activeDialogSaveLocationText = null
            }
        }

        dialog.show()

        if (isTv) {
            dialog.window?.setLayout(
                (resources.displayMetrics.widthPixels * 0.50).toInt(),
                android.view.WindowManager.LayoutParams.WRAP_CONTENT
            )
        }
    }

    private fun startMagnetResolutionFlow(magnetUri: String, parentDialogToDismiss: Dialog?) {
        if (!TorrentEngineAvailability.isAvailable()) {
            parentDialogToDismiss?.dismiss()
            showTorrentUnavailableDialog()
            return
        }
        val layoutRes = if (isTv) R.layout.dialog_torrent_fetch_metadata_tv else R.layout.dialog_torrent_fetch_metadata
        val dialogView = LayoutInflater.from(this).inflate(layoutRes, null, false)
        val btnCancel = dialogView.findViewById<MaterialButton>(R.id.btnCancelFetch)

        val progressDialog = MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(dialogView)
            .setCancelable(false)
            .create()

        progressDialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        btnCancel?.setOnClickListener { progressDialog.dismiss() }
        progressDialog.show()

        if (isTv) {
            progressDialog.window?.setLayout(
                (520 * resources.displayMetrics.density).toInt(),
                android.view.WindowManager.LayoutParams.WRAP_CONTENT
            )
        }

        var isResolved = false
        var isCancelled = false

        progressDialog.setOnCancelListener { isCancelled = true }
        progressDialog.setOnDismissListener { isCancelled = true }

        val timeoutHandler = Handler(Looper.getMainLooper())
        val timeoutRunnable = Runnable {
            if (isFinishing || isDestroyed) return@Runnable
            if (!isResolved && !isCancelled && progressDialog.isShowing) {
                progressDialog.dismiss()
                showMagnetTimeoutDialog(magnetUri, parentDialogToDismiss)
            }
        }
        timeoutHandler.postDelayed(timeoutRunnable, 20_000L)

        DownloadTransferManager.fetchMagnetMetadata(this, magnetUri, timeoutSeconds = 25) { cachedTorrentFile ->
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                timeoutHandler.removeCallbacks(timeoutRunnable)
                if (isCancelled) return@runOnUiThread
                isResolved = true
                if (progressDialog.isShowing) {
                    progressDialog.dismiss()
                }
                if (cachedTorrentFile != null && cachedTorrentFile.exists()) {
                    parentDialogToDismiss?.dismiss()
                    val info = runCatching { TorrentInfo(cachedTorrentFile) }.getOrNull()
                    if (info != null) {
                        showTorrentFileSelectionDialog(
                            torrentInfo = info,
                            torrentFile = cachedTorrentFile,
                            initialTargetDir = DownloadPreferencesManager.getDownloadDir(this)
                        )
                    } else {
                        Toast.makeText(this, "Failed to parse torrent metadata", Toast.LENGTH_SHORT).show()
                    }
                } else {
                    showMagnetTimeoutDialog(magnetUri, parentDialogToDismiss)
                }
            }
        }
    }

    private fun showMagnetTimeoutDialog(magnetUri: String, parentDialogToDismiss: Dialog?) {
        if (!TorrentEngineAvailability.isAvailable()) {
            parentDialogToDismiss?.dismiss()
            showTorrentUnavailableDialog()
            return
        }
        val layoutRes = if (isTv) R.layout.dialog_torrent_metadata_timeout_tv else R.layout.dialog_torrent_metadata_timeout
        val dialogView = LayoutInflater.from(this).inflate(layoutRes, null, false)

        val btnDownloadAll = dialogView.findViewById<MaterialButton>(R.id.btnDownloadAllDirect)
        val btnKeepWaiting = dialogView.findViewById<MaterialButton>(R.id.btnKeepWaiting)
        val btnCancel = dialogView.findViewById<MaterialButton>(R.id.btnCancelTimeout)

        val timeoutDialog = MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(dialogView)
            .setCancelable(true)
            .create()

        timeoutDialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        btnDownloadAll?.setOnClickListener {
            timeoutDialog.dismiss()
            parentDialogToDismiss?.dismiss()
            val targetDir = DownloadPreferencesManager.getDownloadDir(this)
            DownloadTransferManager.startTorrentDownload(this, magnetUri, targetDir)
        }

        btnKeepWaiting?.setOnClickListener {
            timeoutDialog.dismiss()
            startMagnetResolutionFlow(magnetUri, parentDialogToDismiss)
        }

        btnCancel?.setOnClickListener {
            timeoutDialog.dismiss()
        }

        timeoutDialog.show()

        if (isTv) {
            timeoutDialog.window?.setLayout(
                (560 * resources.displayMetrics.density).toInt(),
                android.view.WindowManager.LayoutParams.WRAP_CONTENT
            )
        }
    }

    private fun showTorrentFileSelectionDialog(
        torrentInfo: TorrentInfo,
        torrentFile: File,
        initialTargetDir: File
    ) {
        val layoutRes = if (isTv) R.layout.dialog_torrent_file_selection_tv else R.layout.dialog_torrent_file_selection
        val dialogView = LayoutInflater.from(this).inflate(layoutRes, null, false)

        val rootNode = TorrentFileNode.fromTorrentInfo(torrentInfo)

        val txtTorrentTitle = dialogView.findViewById<TextView>(R.id.txtTorrentTitle)
        val txtSelectedSummary = dialogView.findViewById<TextView>(R.id.txtSelectedSummary)
        val txtSaveLocation = dialogView.findViewById<TextView>(R.id.txtSaveLocation)
        val btnChangeLocation = dialogView.findViewById<View>(R.id.btnChangeLocation)
        val cardLocation = dialogView.findViewById<View>(R.id.cardLocation)
        val recycler = dialogView.findViewById<RecyclerView>(R.id.recyclerTorrentFiles)
        val btnSelectAll = dialogView.findViewById<View>(R.id.btnSelectAll)
        val btnDeselectAll = dialogView.findViewById<View>(R.id.btnDeselectAll)
        val editSearch = dialogView.findViewById<EditText>(R.id.editSearchFiles)
        val btnStart = dialogView.findViewById<MaterialButton>(R.id.btnStartDownload)
        val btnCancel = dialogView.findViewById<MaterialButton>(R.id.btnCancel)

        // Category filter chips
        val chipAll = dialogView.findViewById<TextView>(R.id.chipFilterAll)
        val chipVideos = dialogView.findViewById<TextView>(R.id.chipFilterVideos)
        val chipAudio = dialogView.findViewById<TextView>(R.id.chipFilterAudio)
        val chipImages = dialogView.findViewById<TextView>(R.id.chipFilterImages)
        val chipArchives = dialogView.findViewById<TextView>(R.id.chipFilterArchives)
        val chipDocs = dialogView.findViewById<TextView>(R.id.chipFilterDocs)

        txtTorrentTitle?.text = torrentInfo.name().ifBlank { torrentFile.nameWithoutExtension }
        txtSaveLocation?.text = initialTargetDir.absolutePath
        activeDialogSaveLocationText = txtSaveLocation

        val totalFiles = rootNode.getLeafFileCount()
        val totalBytes = torrentInfo.totalSize()
        var downloadStarted = false

        fun updateMetricsDisplay() {
            val selectedCount = rootNode.getSelectedLeafFileCount()
            val selectedBytes = rootNode.getSelectedBytes()
            txtSelectedSummary?.text = getString(
                R.string.torrent_selected_summary,
                selectedCount,
                totalFiles,
                formatBytes(selectedBytes),
                formatBytes(totalBytes)
            )

            btnStart?.isEnabled = selectedCount > 0
            btnStart?.alpha = if (selectedCount > 0) 1.0f else 0.5f
        }
        updateMetricsDisplay()

        val selectionAdapter = TorrentFileSelectionAdapter(
            rootNode = rootNode,
            isTv = isTv,
            onSelectionChanged = {
                runOnUiThread { updateMetricsDisplay() }
            }
        )
        recycler?.layoutManager = LinearLayoutManager(this)
        recycler?.adapter = selectionAdapter

        val chips = listOf(
            chipAll to TorrentFileSelectionAdapter.CategoryFilter.ALL,
            chipVideos to TorrentFileSelectionAdapter.CategoryFilter.VIDEOS,
            chipAudio to TorrentFileSelectionAdapter.CategoryFilter.AUDIO,
            chipImages to TorrentFileSelectionAdapter.CategoryFilter.IMAGES,
            chipArchives to TorrentFileSelectionAdapter.CategoryFilter.ARCHIVES,
            chipDocs to TorrentFileSelectionAdapter.CategoryFilter.DOCS
        )

        fun highlightChip(selectedChip: TextView?) {
            chips.forEach { (chip, _) ->
                if (chip == selectedChip) {
                    chip?.setTextColor(if (isTv) ContextCompat.getColor(this, R.color.tv_button_focused_yellow_text) else Color.WHITE)
                    chip?.setBackgroundResource(if (isTv) R.drawable.selector_tv_button_yellow else R.drawable.bg_btn_icon_frosted)
                } else {
                    chip?.setTextColor(ContextCompat.getColor(this, if (isTv) R.color.tv_text_secondary else R.color.mobile_text_secondary))
                    chip?.setBackgroundResource(if (isTv) R.drawable.selector_tv_button else R.drawable.bg_btn_icon_frosted)
                }
            }
        }

        chips.forEach { (chip, filter) ->
            chip?.setOnClickListener {
                highlightChip(chip)
                selectionAdapter.setCategoryFilter(filter)
            }
        }

        editSearch?.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                selectionAdapter.setSearchQuery(s?.toString() ?: "")
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        btnSelectAll?.setOnClickListener {
            selectionAdapter.selectAll()
        }

        btnDeselectAll?.setOnClickListener {
            selectionAdapter.deselectAll()
        }

        val dialog = MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(dialogView)
            .setCancelable(true)
            .create()

        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        btnChangeLocation?.setOnClickListener {
            launchFolderPicker()
        }
        cardLocation?.setOnClickListener {
            launchFolderPicker()
        }

        btnCancel?.setOnClickListener {
            dialog.dismiss()
        }

        btnStart?.setOnClickListener {
            val selectedIndices = rootNode.getSelectedFileIndices()
            if (selectedIndices.isEmpty()) {
                Toast.makeText(this, R.string.torrent_zero_selected_error, Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }

            val targetDir = DownloadPreferencesManager.getDownloadDir(this)
            val torrentName = torrentInfo.name().ifBlank { torrentFile.nameWithoutExtension }
            val isFolder = torrentInfo.numFiles() > 1
            val destFile = File(targetDir, torrentName)

            if (destFile.exists()) {
                lifecycleScope.launch {
                    val action = TransferConflictHelper.showConflictDialog(
                        activity = this@DownloadManagerActivity,
                        fileName = torrentName,
                        isFolder = destFile.isDirectory || isFolder,
                        destSizeBytes = if (destFile.isFile) destFile.length() else 0L,
                        applyToAllRef = booleanArrayOf(false)
                    )
                    when (action) {
                        TransferConflictHelper.ConflictAction.OVERWRITE -> {
                            downloadStarted = true
                            DownloadTransferManager.startTorrentFileDownload(
                                this@DownloadManagerActivity,
                                torrentFile,
                                targetDir,
                                selectedIndices
                            )
                            dialog.dismiss()
                        }
                        TransferConflictHelper.ConflictAction.KEEP_BOTH -> {
                            downloadStarted = true
                            val unique = TransferConflictHelper.uniqueLocalFile(targetDir, torrentName, this@DownloadManagerActivity)
                            val saveFolder = if (isFolder) unique else File(targetDir, "${unique.nameWithoutExtension}_dir")
                            saveFolder.mkdirs()
                            DownloadTransferManager.startTorrentFileDownload(
                                this@DownloadManagerActivity,
                                torrentFile,
                                saveFolder,
                                selectedIndices
                            )
                            dialog.dismiss()
                        }
                        TransferConflictHelper.ConflictAction.SKIP,
                        TransferConflictHelper.ConflictAction.CANCEL -> {
                            // Leave dialog open
                        }
                    }
                }
            } else {
                downloadStarted = true
                DownloadTransferManager.startTorrentFileDownload(
                    this,
                    torrentFile,
                    targetDir,
                    selectedIndices
                )
                dialog.dismiss()
            }
        }

        dialog.setOnDismissListener {
            if (activeDialogSaveLocationText == txtSaveLocation) {
                activeDialogSaveLocationText = null
            }
            if (!downloadStarted && torrentFile.absolutePath.startsWith(cacheDir.absolutePath)) {
                runCatching { torrentFile.delete() }
            }
        }

        dialog.show()

        if (isTv) {
            dialog.window?.setLayout(
                (800 * resources.displayMetrics.density).toInt(),
                android.view.WindowManager.LayoutParams.WRAP_CONTENT
            )
        }
    }

    private fun formatBytes(bytes: Long): String {
        return when {
            bytes >= 1024L * 1024L * 1024L -> String.format("%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0))
            bytes >= 1024L * 1024L -> String.format("%.1f MB", bytes / (1024.0 * 1024.0))
            bytes >= 1024L -> String.format("%.0f KB", bytes / 1024.0)
            else -> "$bytes B"
        }
    }

    private fun formatSpeed(bytesPerSec: Long): String {
        return when {
            bytesPerSec >= 1024 * 1024 -> String.format(java.util.Locale.US, "%.1f MB/s", bytesPerSec / (1024.0 * 1024.0))
            bytesPerSec >= 1024 -> String.format(java.util.Locale.US, "%.0f KB/s", bytesPerSec / 1024.0)
            else -> "$bytesPerSec B/s"
        }
    }

    private fun formatEta(seconds: Long): String {
        val mins = seconds / 60
        val secs = seconds % 60
        return if (mins > 0) "${mins}m ${secs}s" else "${secs}s"
    }

    private fun showTransferActionDialog(item: DownloadTransferManager.TransferItem) {
        val layoutRes = if (isTv) R.layout.dialog_transfer_action_tv else R.layout.dialog_transfer_action
        val dialogView = LayoutInflater.from(this).inflate(layoutRes, null, false)

        val imgIcon = dialogView.findViewById<ImageView>(R.id.imgActionIcon)
        val txtFileName = dialogView.findViewById<TextView>(R.id.txtActionFileName)
        val txtStatus = dialogView.findViewById<TextView>(R.id.txtActionStatus)
        val txtSizeSpeed = dialogView.findViewById<TextView>(R.id.txtActionSizeSpeed)
        val txtEtaPeers = dialogView.findViewById<TextView>(R.id.txtActionEtaPeers)
        val txtSavePath = dialogView.findViewById<TextView>(R.id.txtActionSavePath)
        val btnPauseResume = dialogView.findViewById<MaterialButton>(R.id.btnActionPauseResume)
        val btnForceRecheck = dialogView.findViewById<MaterialButton>(R.id.btnActionForceRecheck)
        val btnOpenFolder = dialogView.findViewById<MaterialButton>(R.id.btnActionOpenFolder)
        val btnDelete = dialogView.findViewById<MaterialButton>(R.id.btnActionDelete)
        val btnDismiss = dialogView.findViewById<MaterialButton>(R.id.btnActionDismiss)

        val iconRes = when (item.type) {
            DownloadTransferManager.TransferType.DIRECT_HTTP -> R.drawable.ic_link
            DownloadTransferManager.TransferType.TORRENT -> R.drawable.ic_file_torrent
            DownloadTransferManager.TransferType.MAGNET -> R.drawable.ic_magnet
        }
        imgIcon?.setImageResource(iconRes)
        txtFileName?.text = item.title

        val stateStr = when (item.state) {
            DownloadTransferManager.TransferState.DOWNLOADING -> "${getString(R.string.download_state_downloading)} (${item.progressPercent}%)"
            DownloadTransferManager.TransferState.CHECKING -> getString(R.string.download_state_checking_percent, item.progressPercent)
            DownloadTransferManager.TransferState.QUEUED -> getString(R.string.download_state_queued)
            DownloadTransferManager.TransferState.SCHEDULED -> getString(R.string.download_state_scheduled)
            DownloadTransferManager.TransferState.PAUSED -> getString(R.string.download_state_paused)
            DownloadTransferManager.TransferState.QUEUED_WIFI -> getString(R.string.download_state_waiting_wifi)
            DownloadTransferManager.TransferState.QUEUED_CHARGING -> getString(R.string.download_state_waiting_charging)
            DownloadTransferManager.TransferState.QUEUED_BATTERY -> getString(R.string.download_state_waiting_battery)
            DownloadTransferManager.TransferState.QUEUED_ROAMING -> getString(R.string.download_state_waiting_roaming)
            DownloadTransferManager.TransferState.COMPLETED -> getString(R.string.download_state_completed)
            DownloadTransferManager.TransferState.ERROR -> "${getString(R.string.download_state_error)}: ${item.errorMessage ?: ""}"
        }
        txtStatus?.text = stateStr

        val downloadedText = formatBytes(item.downloadedBytes)
        val totalText = if (item.totalBytes > 0) formatBytes(item.totalBytes) else ""
        val speedText = formatSpeed(item.speedBytesPerSec)
        txtSizeSpeed?.text = if (totalText.isNotEmpty()) "$downloadedText / $totalText • $speedText" else "$downloadedText • $speedText"

        txtEtaPeers?.text = if (item.state == DownloadTransferManager.TransferState.CHECKING) {
            getString(R.string.download_state_verifying_hint)
        } else {
            val etaPart = if (item.etaSeconds > 0) "ETA: ${formatEta(item.etaSeconds)}" else "ETA: Calculating..."
            val peersPart = if (item.type != DownloadTransferManager.TransferType.DIRECT_HTTP) {
                " • Peers: ${item.connectedPeers} (${item.totalPeers}) • Seeds: ${item.connectedSeeds}"
            } else ""
            "$etaPart$peersPart"
        }
        txtSavePath?.text = item.targetFolder.absolutePath

        val dialog = MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(dialogView)
            .setCancelable(true)
            .create()

        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        dialog.setOnDismissListener {
            if (activeSecondaryDialog === dialog) activeSecondaryDialog = null
        }

        if (item.state == DownloadTransferManager.TransferState.COMPLETED) {
            btnPauseResume?.text = getString(R.string.download_action_details)
            btnPauseResume?.setIconResource(R.drawable.ic_view_list)
            btnPauseResume?.setOnClickListener {
                dialog.dismiss()
                showDownloadDetailsDialog(item)
            }
        } else {
            val isPausedOrWaiting = item.state == DownloadTransferManager.TransferState.PAUSED ||
                item.state == DownloadTransferManager.TransferState.SCHEDULED ||
                item.state == DownloadTransferManager.TransferState.ERROR ||
                item.isConstraintQueued()
            if (isPausedOrWaiting) {
                btnPauseResume?.text = getString(R.string.transfer_action_resume)
                btnPauseResume?.setIconResource(R.drawable.ic_play)
            } else {
                btnPauseResume?.text = getString(R.string.transfer_action_pause)
                btnPauseResume?.setIconResource(R.drawable.ic_pause)
            }
            btnPauseResume?.setOnClickListener {
                if (item.state == DownloadTransferManager.TransferState.DOWNLOADING ||
                    item.state == DownloadTransferManager.TransferState.QUEUED ||
                    item.state == DownloadTransferManager.TransferState.CHECKING
                ) {
                    DownloadTransferManager.pauseTransfer(item.id)
                    dialog.dismiss()
                } else {
                    DownloadTransferManager.resumeTransfer(this, item.id)
                    dialog.dismiss()
                    if (item.type != DownloadTransferManager.TransferType.DIRECT_HTTP &&
                        !TorrentEngineAvailability.isAvailable()
                    ) {
                        showTorrentUnavailableDialog()
                    }
                }
            }
        }

        btnForceRecheck?.visibility = if (item.state == DownloadTransferManager.TransferState.CHECKING) {
            View.GONE
        } else {
            View.VISIBLE
        }
        btnForceRecheck?.setOnClickListener {
            dialog.dismiss()
            if (item.type != DownloadTransferManager.TransferType.DIRECT_HTTP &&
                !TorrentEngineAvailability.isAvailable()
            ) {
                showTorrentUnavailableDialog()
            } else {
                DownloadTransferManager.forceRecheckTransfer(this, item.id)
            }
        }

        btnOpenFolder?.setOnClickListener {
            dialog.dismiss()
            val downloadDest = if (item.title.isNotBlank()) File(item.targetFolder, item.title) else item.targetFolder
            val folderToOpen = if (downloadDest.exists() && downloadDest.isDirectory) {
                downloadDest
            } else {
                item.targetFolder
            }

            if (!folderToOpen.exists()) {
                folderToOpen.mkdirs()
            }

            if (folderToOpen.exists()) {
                val (resolvedSid, resolvedStype, resolvedRoot) = IndexingRepository.resolveStorageForPath(folderToOpen.absolutePath)
                val intent = Intent(this, FileBrowserActivity::class.java).apply {
                    action = Intent.ACTION_VIEW
                    putExtra(FileBrowserActivity.EXTRA_MOUNT_PATH, resolvedRoot)
                    putExtra(FileBrowserActivity.EXTRA_INITIAL_PATH, folderToOpen.absolutePath)
                    if (downloadDest.exists() && downloadDest.isFile) {
                        putExtra(FileBrowserActivity.EXTRA_FOCUS_PATH, downloadDest.absolutePath)
                    }
                    putExtra(FileBrowserActivity.EXTRA_STORAGE_ID, resolvedSid)
                    putExtra(FileBrowserActivity.EXTRA_STORAGE_TYPE, resolvedStype)
                }
                startActivity(intent)
            } else {
                Toast.makeText(this, "Folder does not exist", Toast.LENGTH_SHORT).show()
            }
        }

        btnDelete?.setOnClickListener {
            dialog.dismiss()
            showDeleteTransferConfirmationDialog(item)
        }

        btnDismiss?.setOnClickListener {
            dialog.dismiss()
        }

        activeSecondaryDialog?.takeIf { it.isShowing }?.dismiss()
        activeSecondaryDialog = dialog
        dialog.show()

        if (isTv) {
            dialog.window?.setLayout(
                (650 * resources.displayMetrics.density).toInt(),
                android.view.WindowManager.LayoutParams.WRAP_CONTENT
            )
        }
    }

    private fun showDeleteTransferConfirmationDialog(item: DownloadTransferManager.TransferItem) {
        val layoutRes = if (isTv) R.layout.dialog_transfer_delete_confirm_tv else R.layout.dialog_transfer_delete_confirm
        val dialogView = LayoutInflater.from(this).inflate(layoutRes, null, false)

        val btnKeepFiles = dialogView.findViewById<MaterialButton>(R.id.btnDeleteKeepFiles)
        val btnRemoveFiles = dialogView.findViewById<MaterialButton>(R.id.btnDeleteRemoveFiles)
        val btnCancel = dialogView.findViewById<MaterialButton>(R.id.btnDeleteCancel)

        val dialog = MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(dialogView)
            .setCancelable(true)
            .create()

        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        btnKeepFiles?.setOnClickListener {
            DownloadTransferManager.cancelTransfer(item.id, deleteFiles = false)
            dialog.dismiss()
        }

        btnRemoveFiles?.setOnClickListener {
            DownloadTransferManager.cancelTransfer(item.id, deleteFiles = true)
            dialog.dismiss()
        }

        btnCancel?.setOnClickListener {
            dialog.dismiss()
        }

        dialog.show()

        if (isTv) {
            dialog.window?.setLayout(
                (600 * resources.displayMetrics.density).toInt(),
                android.view.WindowManager.LayoutParams.WRAP_CONTENT
            )
        }
    }

    // ── IDM Filters, Clipboard & Completed File Open ────────────────────────

    private fun setupSearchAndFilters() {
        val statusLabels = listOf(
            getString(R.string.download_filter_all),
            getString(R.string.download_filter_active),
            getString(R.string.download_filter_queued),
            getString(R.string.download_filter_paused),
            getString(R.string.download_filter_completed),
            getString(R.string.download_filter_failed)
        )
        spinnerStatusFilter?.let { spinner ->
            setupUfmSpinner(spinner, statusLabels)
            spinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                    statusFilterIndex = position
                    refreshTransfersList()
                }
                override fun onNothingSelected(parent: AdapterView<*>?) = Unit
            }
        }

        val categoryLabels = listOf(
            getString(R.string.download_cat_all),
            getString(R.string.download_cat_compressed),
            getString(R.string.download_cat_documents),
            getString(R.string.download_cat_music),
            getString(R.string.download_cat_programs),
            getString(R.string.download_cat_videos),
            getString(R.string.download_cat_images),
            getString(R.string.download_cat_other)
        )
        spinnerCategoryFilter?.let { spinner ->
            setupUfmSpinner(spinner, categoryLabels)
            spinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                    categoryFilterIndex = position
                    refreshTransfersList()
                }
                override fun onNothingSelected(parent: AdapterView<*>?) = Unit
            }
        }

        editSearchDownloads?.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                searchQuery = s?.toString()?.trim().orEmpty()
                refreshTransfersList()
            }
        })
    }

    private fun updateSpeedLimitPillUi() {
        val enabled = DownloadPreferencesManager.isSpeedLimitEnabled(this)
        val bps = DownloadPreferencesManager.getGlobalSpeedLimitBps(this)
        btnSpeedLimitPill?.text = if (enabled && bps > 0L) {
            getString(R.string.download_speed_limit_pill_on, formatSpeed(bps))
        } else {
            getString(R.string.download_speed_limit_pill_off)
        }
    }

    private fun readValidClipboardUrl(): String? {
        val clip = (getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager)?.primaryClip
            ?: return null
        if (clip.itemCount <= 0) return null
        val raw = clip.getItemAt(0).text?.toString()?.trim() ?: return null
        return HttpDownloadUrlExtractor.extractHttpUrl(raw)
    }

    private fun checkClipboardUrlBanner() {
        if (!DownloadPreferencesManager.isClipboardCaptureEnabled(this)) {
            cardClipboardBanner?.visibility = View.GONE
            return
        }
        val url = readValidClipboardUrl()
        if (url != null && url != dismissedClipboardUrl && !DownloadTransferManager.hasActiveOrQueuedUrl(url)) {
            txtClipboardUrl?.text = url
            cardClipboardBanner?.visibility = View.VISIBLE
        } else {
            cardClipboardBanner?.visibility = View.GONE
        }
    }

    private fun openCompletedFile(item: DownloadTransferManager.TransferItem) {
        val target = File(item.targetFolder, item.title)
        if (!target.exists()) {
            showDownloadDetailsDialog(item)
            return
        }
        if (target.isDirectory) {
            showTransferActionDialog(item)
            return
        }
        ProtectedFileOpener.openFile(
            activity = this,
            scope = lifecycleScope,
            file = target
        ) { fallbackFile ->
            runCatching {
                val uri = FileProvider.getUriForFile(this, "${packageName}.fileprovider", fallbackFile)
                val ext = fallbackFile.extension.lowercase()
                val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "*/*"
                val viewIntent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(uri, mime)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                startActivity(Intent.createChooser(viewIntent, fallbackFile.name))
            }.onFailure {
                Toast.makeText(this, "No app available to open ${fallbackFile.name}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    // ── Batch Downloads Dialog ──────────────────────────────────────────────

    private fun showBatchDownloadDialog() {
        val layoutRes = if (isTv) R.layout.dialog_batch_download_tv else R.layout.dialog_batch_download
        val view = LayoutInflater.from(this).inflate(layoutRes, null, false)
        val editUrls = view.findViewById<EditText>(R.id.editBatchUrls)
        val txtPreview = view.findViewById<TextView>(R.id.txtBatchPreview)
        val btnImportTxt = view.findViewById<MaterialButton>(R.id.btnBatchImportTxt)
        val switchScheduled = view.findViewById<com.google.android.material.materialswitch.MaterialSwitch>(R.id.switchBatchScheduled)
        view.findViewById<View>(R.id.rowBatchScheduled)?.setOnClickListener {
            switchScheduled?.let { it.isChecked = !it.isChecked }
        }
        val btnStart = view.findViewById<MaterialButton>(R.id.btnBatchStart)
        val btnCancel = view.findViewById<MaterialButton>(R.id.btnCancel)

        activeBatchUrlsEdit = editUrls

        fun updatePreview(raw: String) {
            val result = BatchUrlExpander.parseLines(raw)
            txtPreview?.text = when {
                result.truncatedByCap -> getString(R.string.download_batch_preview_capped, result.validUrls.size)
                result.invalidLines.isNotEmpty() -> getString(
                    R.string.download_batch_preview_mixed,
                    result.validUrls.size,
                    result.invalidLines.size
                )
                else -> getString(R.string.download_batch_preview_valid, result.validUrls.size)
            }
        }

        editUrls?.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) = updatePreview(s?.toString().orEmpty())
        })
        updatePreview("")

        btnImportTxt?.setOnClickListener {
            batchTxtPickerLauncher.launch(arrayOf("text/plain", "*/*"))
        }

        val dialog = MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(view)
            .create()
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        btnStart?.setOnClickListener {
            val parsed = BatchUrlExpander.parseLines(editUrls?.text?.toString().orEmpty())
            if (parsed.validUrls.isEmpty()) {
                Toast.makeText(this, R.string.download_batch_empty_error, Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val added = DownloadTransferManager.enqueueBatchDownloads(
                context = this,
                urls = parsed.validUrls,
                targetFolder = DownloadPreferencesManager.getDownloadDir(this),
                addAsScheduled = switchScheduled?.isChecked == true
            )
            Toast.makeText(this, getString(R.string.download_batch_enqueued, added), Toast.LENGTH_SHORT).show()
            dialog.dismiss()
        }

        btnCancel?.setOnClickListener { dialog.dismiss() }
        dialog.setOnDismissListener {
            if (activeBatchUrlsEdit === editUrls) activeBatchUrlsEdit = null
            if (activeSecondaryDialog === dialog) activeSecondaryDialog = null
        }

        activeSecondaryDialog?.takeIf { it.isShowing }?.dismiss()
        activeSecondaryDialog = dialog
        dialog.show()
        if (isTv) {
            dialog.window?.setLayout(
                (resources.displayMetrics.widthPixels * 0.55).toInt(),
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
    }

    // ── Global Speed Limit Dialog ───────────────────────────────────────────

    private fun showSpeedLimitDialog() {
        val layoutRes = if (isTv) R.layout.dialog_download_speed_limit_tv else R.layout.dialog_download_speed_limit
        val view = LayoutInflater.from(this).inflate(layoutRes, null, false)
        val switchEnabled = view.findViewById<com.google.android.material.materialswitch.MaterialSwitch>(R.id.switchSpeedLimitEnabled)
        view.findViewById<View>(R.id.rowSpeedLimitEnabled)?.setOnClickListener {
            switchEnabled?.let { it.isChecked = !it.isChecked }
        }
        val editKb = view.findViewById<EditText>(R.id.editSpeedLimitKb)

        switchEnabled?.isChecked = DownloadPreferencesManager.isSpeedLimitEnabled(this)
        val currentKb = DownloadPreferencesManager.getGlobalSpeedLimitBps(this) / 1024L
        if (currentKb > 0L) editKb?.setText(currentKb.toString())

        val dialog = MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(view)
            .create()
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        view.findViewById<View>(R.id.btnPresetMax)?.setOnClickListener {
            switchEnabled?.isChecked = false
            editKb?.setText("0")
            DownloadTransferManager.setGlobalSpeedLimit(this, 0L, false)
            updateSpeedLimitPillUi()
            dialog.dismiss()
        }
        view.findViewById<View>(R.id.btnPreset500K)?.setOnClickListener {
            switchEnabled?.isChecked = true; editKb?.setText("500")
        }
        view.findViewById<View>(R.id.btnPreset1M)?.setOnClickListener {
            switchEnabled?.isChecked = true; editKb?.setText("1024")
        }
        view.findViewById<View>(R.id.btnPreset5M)?.setOnClickListener {
            switchEnabled?.isChecked = true; editKb?.setText("5120")
        }
        view.findViewById<View>(R.id.btnPreset10M)?.setOnClickListener {
            switchEnabled?.isChecked = true; editKb?.setText("10240")
        }

        view.findViewById<View>(R.id.btnApplySpeedLimit)?.setOnClickListener {
            val kb = editKb?.text?.toString()?.trim()?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L
            val enabled = switchEnabled?.isChecked == true && kb > 0L
            DownloadTransferManager.setGlobalSpeedLimit(this, kb * 1024L, enabled)
            updateSpeedLimitPillUi()
            dialog.dismiss()
        }
        view.findViewById<View>(R.id.btnCancel)?.setOnClickListener { dialog.dismiss() }
        dialog.setOnDismissListener { if (activeSecondaryDialog === dialog) activeSecondaryDialog = null }

        activeSecondaryDialog?.takeIf { it.isShowing }?.dismiss()
        activeSecondaryDialog = dialog
        dialog.show()
        if (isTv) {
            dialog.window?.setLayout(
                (resources.displayMetrics.widthPixels * 0.50).toInt(),
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
    }

    // ── Scheduler Dialog ────────────────────────────────────────────────────

    private fun showSchedulerDialog() {
        lifecycleScope.launch {
            val existing = withContext(Dispatchers.IO) {
                DownloadDatabase.getInstance(applicationContext).downloadDao().getScheduleSync()
            } ?: DownloadScheduleEntity()

            if (isFinishing || isDestroyed) return@launch

            val layoutRes = if (isTv) R.layout.dialog_download_scheduler_tv else R.layout.dialog_download_scheduler
            val view = LayoutInflater.from(this@DownloadManagerActivity).inflate(layoutRes, null, false)

            val switchEnabled = view.findViewById<com.google.android.material.materialswitch.MaterialSwitch>(R.id.switchScheduleEnabled)
            view.findViewById<View>(R.id.rowScheduleEnabled)?.setOnClickListener {
                switchEnabled?.let { it.isChecked = !it.isChecked }
            }
            val btnStartTime = view.findViewById<MaterialButton>(R.id.btnPickStartTime)
            val switchStop = view.findViewById<com.google.android.material.materialswitch.MaterialSwitch>(R.id.switchStopEnabled)
            view.findViewById<View>(R.id.rowStopEnabled)?.setOnClickListener {
                switchStop?.let { it.isChecked = !it.isChecked }
            }
            val rowStopTime = view.findViewById<View>(R.id.rowStopTime)
            val btnStopTime = view.findViewById<MaterialButton>(R.id.btnPickStopTime)
            val spinnerRecurrence = view.findViewById<Spinner>(R.id.spinnerScheduleRecurrence)
            val rowDays = view.findViewById<View>(R.id.rowScheduleDays)

            val dayButtons = listOf(
                view.findViewById<MaterialButton>(R.id.btnDayMon),
                view.findViewById<MaterialButton>(R.id.btnDayTue),
                view.findViewById<MaterialButton>(R.id.btnDayWed),
                view.findViewById<MaterialButton>(R.id.btnDayThu),
                view.findViewById<MaterialButton>(R.id.btnDayFri),
                view.findViewById<MaterialButton>(R.id.btnDaySat),
                view.findViewById<MaterialButton>(R.id.btnDaySun)
            )

            var startHour = existing.startHour
            var startMin = existing.startMinute
            var stopHour = existing.stopHour
            var stopMin = existing.stopMinute
            var daysMask = existing.daysMask

            fun formatHm(h: Int, m: Int) = String.format("%02d:%02d", h, m)

            switchEnabled?.isChecked = existing.enabled
            btnStartTime?.text = formatHm(startHour, startMin)
            switchStop?.isChecked = existing.stopEnabled
            rowStopTime?.visibility = if (existing.stopEnabled) View.VISIBLE else View.GONE
            btnStopTime?.text = formatHm(stopHour, stopMin)

            switchStop?.setOnCheckedChangeListener { _, checked ->
                rowStopTime?.visibility = if (checked) View.VISIBLE else View.GONE
            }

            btnStartTime?.setOnClickListener {
                TimePickerDialog(this@DownloadManagerActivity, { _, h, m ->
                    startHour = h; startMin = m
                    btnStartTime.text = formatHm(h, m)
                }, startHour, startMin, true).show()
            }

            btnStopTime?.setOnClickListener {
                TimePickerDialog(this@DownloadManagerActivity, { _, h, m ->
                    stopHour = h; stopMin = m
                    btnStopTime.text = formatHm(h, m)
                }, stopHour, stopMin, true).show()
            }

            val recurrences = listOf(
                DownloadScheduleWorker.RECURRENCE_ONCE,
                DownloadScheduleWorker.RECURRENCE_DAILY,
                DownloadScheduleWorker.RECURRENCE_WEEKLY
            )
            val recLabels = listOf(
                getString(R.string.download_scheduler_once),
                getString(R.string.download_scheduler_daily),
                getString(R.string.download_scheduler_weekly)
            )
            if (spinnerRecurrence != null) {
                setupUfmSpinner(spinnerRecurrence, recLabels)
                val recIdx = recurrences.indexOf(existing.recurrence).coerceAtLeast(0)
                spinnerRecurrence.setSelection(recIdx, false)
                rowDays?.visibility = if (recurrences[recIdx] == DownloadScheduleWorker.RECURRENCE_WEEKLY) View.VISIBLE else View.GONE
                spinnerRecurrence.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                    override fun onItemSelected(parent: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                        rowDays?.visibility = if (recurrences[pos] == DownloadScheduleWorker.RECURRENCE_WEEKLY) View.VISIBLE else View.GONE
                    }
                    override fun onNothingSelected(parent: AdapterView<*>?) = Unit
                }
            }

            dayButtons.forEachIndexed { idx, btn ->
                val bit = 1 shl idx
                val checked = (daysMask and bit) != 0
                btn?.isChecked = checked
                btn?.isSelected = checked
                btn?.setOnClickListener {
                    daysMask = daysMask xor bit
                    val nowChecked = (daysMask and bit) != 0
                    btn.isChecked = nowChecked
                    btn.isSelected = nowChecked
                }
            }

            val dialog = MaterialAlertDialogBuilder(this@DownloadManagerActivity, R.style.UFM_Dialog)
                .setView(view)
                .create()
            dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

            view.findViewById<View>(R.id.btnSaveSchedule)?.setOnClickListener {
                val chosenRec = recurrences.getOrElse(spinnerRecurrence?.selectedItemPosition ?: 1) {
                    DownloadScheduleWorker.RECURRENCE_DAILY
                }
                val updated = DownloadScheduleEntity(
                    id = 1,
                    enabled = switchEnabled?.isChecked == true,
                    startHour = startHour,
                    startMinute = startMin,
                    stopEnabled = switchStop?.isChecked == true,
                    stopHour = stopHour,
                    stopMinute = stopMin,
                    recurrence = chosenRec,
                    daysMask = if (daysMask and 0x7F == 0) 0x7F else (daysMask and 0x7F)
                )
                lifecycleScope.launch(Dispatchers.IO) {
                    DownloadDatabase.getInstance(applicationContext).downloadDao().upsertScheduleSync(updated)
                    DownloadScheduleWorker.scheduleFromDb(applicationContext)
                }
                Toast.makeText(this@DownloadManagerActivity, R.string.download_scheduler_saved, Toast.LENGTH_SHORT).show()
                dialog.dismiss()
            }

            view.findViewById<View>(R.id.btnCancel)?.setOnClickListener { dialog.dismiss() }
            dialog.show()
            if (isTv) {
                dialog.window?.setLayout(
                    (resources.displayMetrics.widthPixels * 0.55).toInt(),
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            }
        }
    }

    // ── Download Details Dialog ─────────────────────────────────────────────

    private fun showDownloadDetailsDialog(item: DownloadTransferManager.TransferItem) {
        val layoutRes = if (isTv) R.layout.dialog_download_details_tv else R.layout.dialog_download_details
        val view = LayoutInflater.from(this).inflate(layoutRes, null, false)

        val txtStatus = view.findViewById<TextView>(R.id.txtDetailsStatus)
        val segProgress = view.findViewById<SegmentedProgressView>(R.id.segmentedProgressDetails)
        val txtTelemetry = view.findViewById<TextView>(R.id.txtDetailsTelemetry)
        activeSecondaryDialog?.takeIf { it.isShowing }?.dismiss()

        val txtSegHeader = view.findViewById<TextView>(R.id.txtDetailsSegmentsHeader)
        val txtSegList = view.findViewById<TextView>(R.id.txtDetailsSegmentsList)
        val btnForceRecheck = view.findViewById<MaterialButton>(R.id.btnDetailsForceRecheck)
        val btnRefreshUrl = view.findViewById<View>(R.id.btnDetailsRefreshUrl)
        val btnChecksum = view.findViewById<View>(R.id.btnDetailsChecksum)
        val mismatchBanner = view.findViewById<View>(R.id.txtValidatorMismatchBanner)
        val btnRestartZero = view.findViewById<MaterialButton>(R.id.btnDetailsRestartZero)
        val txtErrorHistory = view.findViewById<TextView>(R.id.txtDetailsErrorHistory)
        val btnCancel = view.findViewById<View>(R.id.btnCancel)

        activeDetailsItemId = item.id
        activeDetailsStatus = txtStatus
        activeDetailsProgress = segProgress
        activeDetailsTelemetry = txtTelemetry
        activeDetailsSegmentsHeader = txtSegHeader
        activeDetailsSegmentsList = txtSegList
        activeDetailsForceRecheck = btnForceRecheck
        activeDetailsRefreshUrl = btnRefreshUrl
        activeDetailsChecksum = btnChecksum
        activeDetailsMismatchBanner = mismatchBanner
        activeDetailsRestartZero = btnRestartZero
        activeDetailsErrorHistory = txtErrorHistory
        activeDetailsCancel = btnCancel

        view.findViewById<TextView>(R.id.txtDetailsTitle)?.text = item.title
        updateLiveDetailsUi(item)

        view.findViewById<TextView>(R.id.txtDetailsRangeStatus)?.text = if (item.supportsRange) {
            getString(R.string.download_details_range_yes)
        } else {
            getString(R.string.download_details_range_no)
        }

        val headersSummary = DownloadCredentialStore.redactedSummary(
            DownloadCredentialStore.decryptHeaders(item.encryptedHeadersJson)
        )
        view.findViewById<TextView>(R.id.txtDetailsHeadersSummary)?.text =
            getString(R.string.download_details_headers, headersSummary)

        view.findViewById<TextView>(R.id.txtDetailsPath)?.text =
            File(item.targetFolder, item.title).absolutePath

        val priorities = listOf(
            DownloadTransferManager.TransferPriority.HIGH,
            DownloadTransferManager.TransferPriority.NORMAL,
            DownloadTransferManager.TransferPriority.LOW
        )
        val priorityLabels = listOf(
            getString(R.string.download_priority_high),
            getString(R.string.download_priority_normal),
            getString(R.string.download_priority_low)
        )
        val spinnerPriority = view.findViewById<Spinner>(R.id.spinnerDetailsPriority)
        if (spinnerPriority != null) {
            setupUfmSpinner(spinnerPriority, priorityLabels)
            spinnerPriority.setSelection(priorities.indexOf(item.priority).coerceAtLeast(0), false)
        }

        val editSpeedKb = view.findViewById<EditText>(R.id.editDetailsSpeedLimitKb)
        if (item.speedLimitBytesPerSec > 0L) {
            editSpeedKb?.setText((item.speedLimitBytesPerSec / 1024L).toString())
        }

        val dialog = MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(view)
            .create()
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        btnRefreshUrl?.setOnClickListener {
            dialog.dismiss()
            showRefreshUrlDialog(item)
        }

        btnChecksum?.setOnClickListener {
            dialog.dismiss()
            showChecksumDialog(item)
        }

        btnForceRecheck?.setOnClickListener {
            if (item.type != DownloadTransferManager.TransferType.DIRECT_HTTP &&
                !TorrentEngineAvailability.isAvailable()
            ) {
                showTorrentUnavailableDialog()
            } else {
                DownloadTransferManager.forceRecheckTransfer(this, item.id)
            }
        }

        btnRestartZero?.setOnClickListener {
            DownloadTransferManager.resumeTransfer(this, item.id, resetOnValidatorMismatch = true)
            dialog.dismiss()
        }

        view.findViewById<View>(R.id.btnDetailsPrimary)?.setOnClickListener {
            val chosenPriority = priorities.getOrElse(spinnerPriority?.selectedItemPosition ?: 1) {
                DownloadTransferManager.TransferPriority.NORMAL
            }
            DownloadTransferManager.setPriority(item.id, chosenPriority)
            val kb = editSpeedKb?.text?.toString()?.trim()?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L
            DownloadTransferManager.setItemSpeedLimit(item.id, kb * 1024L)
            dialog.dismiss()
        }

        btnCancel?.setOnClickListener { dialog.dismiss() }
        dialog.setOnDismissListener {
            if (activeSecondaryDialog === dialog) {
                activeSecondaryDialog = null
                if (activeDetailsItemId == item.id) clearActiveDetailsRefs()
            }
        }

        activeSecondaryDialog = dialog
        dialog.show()
        if (isTv) {
            dialog.window?.setLayout(
                (resources.displayMetrics.widthPixels * 0.56).toInt(),
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
    }

    // ── Refresh Expired URL Dialog ──────────────────────────────────────────

    private fun showRefreshUrlDialog(item: DownloadTransferManager.TransferItem) {
        val layoutRes = if (isTv) R.layout.dialog_download_refresh_url_tv else R.layout.dialog_download_refresh_url
        val view = LayoutInflater.from(this).inflate(layoutRes, null, false)

        view.findViewById<TextView>(R.id.txtRefreshSubtitle)?.text =
            getString(R.string.download_refresh_url_subtitle, formatBytes(item.downloadedBytes))
        val editUrl = view.findViewById<EditText>(R.id.editRefreshUrl)
        val editCookie = view.findViewById<EditText>(R.id.editRefreshCookie)
        editUrl?.setText(item.sourceUriOrUrl)

        view.findViewById<View>(R.id.btnPasteRefreshUrl)?.setOnClickListener {
            val clipUrl = readValidClipboardUrl()
            if (clipUrl != null) editUrl?.setText(clipUrl)
        }

        val dialog = MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(view)
            .create()
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        view.findViewById<View>(R.id.btnApplyRefreshUrl)?.setOnClickListener {
            val newUrl = editUrl?.text?.toString()?.trim().orEmpty()
            if (!HttpDownloadUrlExtractor.isValidHttpUrl(newUrl)) {
                editUrl?.error = getString(R.string.download_intercept_invalid_url)
                return@setOnClickListener
            }
            val newCookie = editCookie?.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }
            val updatedHeaders = if (newCookie != null) {
                DownloadCredentialStore.decryptHeaders(item.encryptedHeadersJson).copy(cookie = newCookie)
            } else {
                null
            }
            DownloadTransferManager.refreshDownloadUrl(this, item.id, newUrl, updatedHeaders)
            dialog.dismiss()
        }

        view.findViewById<View>(R.id.btnCancel)?.setOnClickListener { dialog.dismiss() }
        dialog.show()
        if (isTv) {
            dialog.window?.setLayout(
                (resources.displayMetrics.widthPixels * 0.50).toInt(),
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
    }

    // ── Checksum Verification Dialog ────────────────────────────────────────

    private fun showChecksumDialog(item: DownloadTransferManager.TransferItem) {
        val layoutRes = if (isTv) R.layout.dialog_download_checksum_tv else R.layout.dialog_download_checksum
        val view = LayoutInflater.from(this).inflate(layoutRes, null, false)

        val targetFile = File(item.targetFolder, item.title)
        view.findViewById<TextView>(R.id.txtChecksumFileName)?.text = targetFile.name
        val spinnerAlgo = view.findViewById<Spinner>(R.id.spinnerChecksumAlgo)
        val editExpected = view.findViewById<EditText>(R.id.editExpectedChecksum)
        val txtStatus = view.findViewById<TextView>(R.id.txtChecksumStatus)
        val txtComputed = view.findViewById<TextView>(R.id.txtComputedHash)
        val btnCopy = view.findViewById<MaterialButton>(R.id.btnCopyChecksum)
        val btnCompute = view.findViewById<MaterialButton>(R.id.btnComputeChecksum)

        val algos = listOf(
            DownloadChecksumVerifier.Algorithm.SHA256,
            DownloadChecksumVerifier.Algorithm.MD5
        )
        if (spinnerAlgo != null) {
            setupUfmSpinner(spinnerAlgo, algos.map { it.jcaName })
            val defaultIdx = if (item.expectedChecksumAlgo.equals("MD5", true)) 1 else 0
            spinnerAlgo.setSelection(defaultIdx, false)
        }
        if (!item.expectedChecksum.isNullOrBlank()) {
            editExpected?.setText(item.expectedChecksum)
        }
        if (!item.computedChecksum.isNullOrBlank()) {
            txtComputed?.text = item.computedChecksum
            txtComputed?.visibility = View.VISIBLE
            btnCopy?.visibility = View.VISIBLE
        }

        val cancelFlag = AtomicBoolean(false)
        val dialog = MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(view)
            .create()
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        btnCopy?.setOnClickListener {
            val hash = txtComputed?.text?.toString()?.trim().orEmpty()
            if (hash.isNotEmpty()) {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                cm?.setPrimaryClip(ClipData.newPlainText("Checksum", hash))
                Toast.makeText(this, R.string.download_checksum_copied, Toast.LENGTH_SHORT).show()
            }
        }

        btnCompute?.setOnClickListener {
            val algo = algos.getOrElse(spinnerAlgo?.selectedItemPosition ?: 0) {
                DownloadChecksumVerifier.Algorithm.SHA256
            }
            val expected = editExpected?.text?.toString()?.trim()
            btnCompute.isEnabled = false
            txtStatus?.visibility = View.VISIBLE
            txtStatus?.text = getString(R.string.download_checksum_computing, algo.jcaName, 0)

            lifecycleScope.launch {
                val result = withContext(Dispatchers.IO) {
                    DownloadChecksumVerifier.verify(targetFile, algo, expected, cancelFlag) { pct ->
                        runOnUiThread {
                            txtStatus?.text = getString(R.string.download_checksum_computing, algo.jcaName, pct)
                        }
                    }
                }
                btnCompute.isEnabled = true
                if (result != null) {
                    DownloadTransferManager.updateComputedChecksum(item.id, result.computedHash)
                    txtComputed?.text = result.computedHash
                    txtComputed?.visibility = View.VISIBLE
                    btnCopy?.visibility = View.VISIBLE
                    when (result.isMatch) {
                        true -> {
                            txtStatus?.text = getString(R.string.download_checksum_match)
                            txtStatus?.setTextColor(0xFF00E676.toInt())
                        }
                        false -> {
                            txtStatus?.text = getString(R.string.download_checksum_mismatch)
                            txtStatus?.setTextColor(0xFFFF5252.toInt())
                        }
                        null -> {
                            txtStatus?.text = getString(R.string.download_checksum_computed_only, algo.jcaName)
                        }
                    }
                }
            }
        }

        view.findViewById<View>(R.id.btnCancel)?.setOnClickListener {
            cancelFlag.set(true)
            dialog.dismiss()
        }
        dialog.setOnDismissListener { cancelFlag.set(true) }

        dialog.show()
        if (isTv) {
            dialog.window?.setLayout(
                (resources.displayMetrics.widthPixels * 0.50).toInt(),
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
    }

    private fun updateLiveDetailsUi(item: DownloadTransferManager.TransferItem) {
        val stateLabel = when (item.state) {
            DownloadTransferManager.TransferState.DOWNLOADING -> getString(R.string.download_state_downloading)
            DownloadTransferManager.TransferState.CHECKING -> getString(R.string.download_state_checking)
            DownloadTransferManager.TransferState.QUEUED -> getString(R.string.download_state_queued)
            DownloadTransferManager.TransferState.SCHEDULED -> getString(R.string.download_state_scheduled)
            DownloadTransferManager.TransferState.PAUSED -> getString(R.string.download_state_paused)
            DownloadTransferManager.TransferState.QUEUED_WIFI -> getString(R.string.download_state_waiting_wifi)
            DownloadTransferManager.TransferState.QUEUED_CHARGING -> getString(R.string.download_state_waiting_charging)
            DownloadTransferManager.TransferState.QUEUED_BATTERY -> getString(R.string.download_state_waiting_battery)
            DownloadTransferManager.TransferState.QUEUED_ROAMING -> getString(R.string.download_state_waiting_roaming)
            DownloadTransferManager.TransferState.COMPLETED -> getString(R.string.download_state_completed)
            DownloadTransferManager.TransferState.ERROR -> getString(R.string.download_state_error)
        }
        activeDetailsStatus?.text = if (item.state == DownloadTransferManager.TransferState.CHECKING) {
            getString(R.string.download_state_checking_percent, item.progressPercent)
        } else {
            "$stateLabel • ${item.progressPercent}%"
        }

        val isChecking = item.state == DownloadTransferManager.TransferState.CHECKING
        if (isChecking && activeDetailsForceRecheck?.hasFocus() == true) {
            activeDetailsCancel?.requestFocus()
        }
        activeDetailsForceRecheck?.visibility = if (isChecking) View.GONE else View.VISIBLE
        activeDetailsRefreshUrl?.visibility = if (item.type == DownloadTransferManager.TransferType.DIRECT_HTTP &&
            item.state != DownloadTransferManager.TransferState.COMPLETED
        ) View.VISIBLE else View.GONE
        activeDetailsChecksum?.visibility = if (item.state == DownloadTransferManager.TransferState.COMPLETED) {
            View.VISIBLE
        } else {
            View.GONE
        }
        activeDetailsMismatchBanner?.visibility = if (item.isValidatorMismatch) View.VISIBLE else View.GONE
        activeDetailsRestartZero?.visibility = if (item.isValidatorMismatch) View.VISIBLE else View.GONE

        activeDetailsProgress?.setProgressState(
            if (isChecking) emptyList() else item.segments,
            item.totalBytes,
            item.progressPercent
        )
        val downloadedStr = formatBytes(item.downloadedBytes)
        val totalStr = if (item.totalBytes > 0L) formatBytes(item.totalBytes) else "—"
        val speedStr = formatSpeed(item.speedBytesPerSec)
        val etaStr = if (item.etaSeconds > 0L) formatEta(item.etaSeconds) else "--"
        activeDetailsTelemetry?.text = when {
            isChecking -> "$downloadedStr / $totalStr\n${getString(R.string.download_state_verifying_hint)}"
            item.type == DownloadTransferManager.TransferType.DIRECT_HTTP ->
                "$downloadedStr / $totalStr\n$speedStr • ETA: $etaStr • ${getString(R.string.download_connections_badge, item.activeConnections)}"
            else ->
                "$downloadedStr / $totalStr\n$speedStr • ETA: $etaStr • Peers: ${item.connectedPeers} • Seeds: ${item.connectedSeeds}"
        }
        activeDetailsSegmentsHeader?.text = getString(R.string.download_details_segments, item.segments.size)
        activeDetailsSegmentsList?.text = if (item.segments.isEmpty()) {
            "—"
        } else {
            item.segments.joinToString("\n") { seg ->
                val pct = (seg.progressFraction * 100f).toInt()
                "#${seg.index + 1}: $pct% (${formatBytes(seg.downloadedBytes)}) [${seg.status.name}]"
            }
        }
        activeDetailsErrorHistory?.text = if (item.errorHistory.isEmpty()) {
            getString(R.string.download_details_no_errors)
        } else {
            item.errorHistory.joinToString("\n")
        }
    }

    private fun clearActiveDetailsRefs() {
        activeDetailsItemId = null
        activeDetailsStatus = null
        activeDetailsProgress = null
        activeDetailsTelemetry = null
        activeDetailsSegmentsHeader = null
        activeDetailsSegmentsList = null
        activeDetailsForceRecheck = null
        activeDetailsRefreshUrl = null
        activeDetailsChecksum = null
        activeDetailsMismatchBanner = null
        activeDetailsRestartZero = null
        activeDetailsErrorHistory = null
        activeDetailsCancel = null
    }

    private fun setupUfmSpinner(spinner: Spinner, items: List<String>) {
        val itemLayout = if (isTv) R.layout.item_tv_spinner_dropdown else R.layout.item_dropdown_popup
        val dp = resources.displayMetrics.density
        val adapter = object : ArrayAdapter<String>(this, itemLayout, items) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val v = super.getView(position, convertView, parent)
                v.minimumHeight = 0
                v.setPadding((12 * dp).toInt(), (8 * dp).toInt(), (12 * dp).toInt(), (8 * dp).toInt())
                return v
            }
        }
        adapter.setDropDownViewResource(itemLayout)
        spinner.adapter = adapter
    }
}
