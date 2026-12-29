package za.kilowatch.ultimatefilemanager.settings

import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.storage.StorageManager
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.indexing.FileIndexingService
import za.kilowatch.ultimatefilemanager.indexing.IndexingManager
import za.kilowatch.ultimatefilemanager.indexing.IndexingRepository
import za.kilowatch.ultimatefilemanager.indexing.recents.RecentsRepository
import za.kilowatch.ultimatefilemanager.indexing.recents.RecentsSettingsManager
import za.kilowatch.ultimatefilemanager.storage.FileBrowserActivity
import za.kilowatch.ultimatefilemanager.storage.StorageItem
import za.kilowatch.ultimatefilemanager.util.DeviceUtils
import za.kilowatch.ultimatefilemanager.util.safeDismiss

/**
 * Storage Indexer Activity — hub for managing indexing across all storage devices.
 * Shows a list of Internal, SD, and USB storages.
 * Follows the Language and Grouped Glass Card design standard.
 */
class StorageIndexerActivity : AppCompatActivity() {

    private var isTv = false
    private lateinit var adapter: StorageIndexerAdapter
    private lateinit var progressBar: ProgressBar
    private lateinit var txtSubtitle: TextView
    private lateinit var switchRecents: MaterialSwitch
    private var homeRecentCountDialog: AlertDialog? = null
    private var pickStorageDialog: AlertDialog? = null
    private var activeRefreshDialog: AlertDialog? = null
    private var activeRefreshListener: FileIndexingService.IndexingProgressListener? = null
    private var detectedStorages: List<StorageItem> = emptyList()

    // Persisted through recreate() to prevent looping when restartPending is still true.
    private var handledFontChange = false
    private var handledLocaleChange = false

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(LocaleHelper.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeHelper.applyTheme(this)
        super.onCreate(savedInstanceState)
        handledFontChange = savedInstanceState?.getBoolean("font_handled", false) ?: false
        handledLocaleChange = savedInstanceState?.getBoolean("locale_handled", false) ?: false

        enableEdgeToEdge()

        isTv = DeviceUtils.isTvDevice(this)
        if (isTv) {
            setContentView(R.layout.activity_storage_indexer_tv)
        } else {
            setContentView(R.layout.activity_storage_indexer)
        }

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main)) { v, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            val tvPad = if (isTv) (27 * resources.displayMetrics.density).toInt() else 0
            v.setPadding(
                systemBars.left + tvPad, systemBars.top + tvPad,
                systemBars.right + tvPad, systemBars.bottom + tvPad
            )
            insets
        }

        val btnBack = findViewById<ImageView>(R.id.btnBack)
        if (isTv) {
            val whiteCsl = android.content.res.ColorStateList.valueOf(getColor(R.color.tv_text_primary))
            val blackCsl = android.content.res.ColorStateList.valueOf(ColorblindPalette.focusFillText(this))
            btnBack.imageTintList = whiteCsl
            btnBack.setOnFocusChangeListener { _, hasFocus ->
                btnBack.imageTintList = if (hasFocus) blackCsl else whiteCsl
            }
        }
        btnBack.setOnClickListener { finish() }

        txtSubtitle = findViewById(R.id.txtSubtitle)
        progressBar = findViewById(R.id.progressBar)
        val recyclerView = findViewById<RecyclerView>(R.id.recyclerView)

        findViewById<View?>(R.id.btnRefreshIndex)?.setOnClickListener {
            onIndexNowClicked()
        }

        // Recent Files settings card
        switchRecents = findViewById(R.id.switchRecents)
        val btnClearRecents = findViewById<View>(R.id.btnClearRecentsHistory)
        val rowRecentsToggle = findViewById<View?>(R.id.rowRecentsToggle)

        switchRecents.isChecked = RecentsSettingsManager.isEnabled(this)
        switchRecents.setOnCheckedChangeListener { _, isChecked ->
            RecentsSettingsManager.setEnabled(this, isChecked)
            if (!isTv) {
                refreshHomeRecentFilesIndexerUi()
            }
        }

        rowRecentsToggle?.setOnClickListener {
            switchRecents.toggle()
        }

        if (!isTv) {
            setupHomeRecentFilesIndexerRows()
        }

        btnClearRecents.setOnClickListener {
            lifecycleScope.launch {
                RecentsRepository.getInstance(this@StorageIndexerActivity).clearHistory()
                Toast.makeText(this@StorageIndexerActivity, R.string.recent_history_cleared, Toast.LENGTH_SHORT).show()
            }
        }

        recyclerView.layoutManager = LinearLayoutManager(this)
        adapter = StorageIndexerAdapter(
            isTv = isTv,
            onStorageClick = { storage -> onStorageClick(storage) }
        )
        recyclerView.adapter = adapter

        loadStorages()
    }

    override fun onResume() {
        super.onResume()
        if (LocaleHelper.restartPending && !handledLocaleChange) {
            handledLocaleChange = true
            recreate()
            return
        }
        if (FontSizeHelper.restartPending && !handledFontChange) {
            handledFontChange = true
            recreate()
            return
        }
        if (::switchRecents.isInitialized) {
            val enabled = RecentsSettingsManager.isEnabled(this)
            if (switchRecents.isChecked != enabled) {
                switchRecents.isChecked = enabled
            }
        }
        if (!isTv) {
            refreshHomeRecentFilesIndexerUi()
        }
        loadStorages()
    }

    override fun onDestroy() {
        activeRefreshListener?.let {
            IndexingRepository.getInstance(this).removeProgressListener(it)
        }
        activeRefreshListener = null
        homeRecentCountDialog.safeDismiss(this)
        homeRecentCountDialog = null
        pickStorageDialog.safeDismiss(this)
        pickStorageDialog = null
        activeRefreshDialog.safeDismiss(this)
        activeRefreshDialog = null
        super.onDestroy()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean("font_handled", handledFontChange)
        outState.putBoolean("locale_handled", handledLocaleChange)
    }

    private fun setupHomeRecentFilesIndexerRows() {
        val rowToggle = findViewById<View?>(R.id.rowHomeRecentFilesToggle)
        val rowCount = findViewById<View?>(R.id.rowHomeRecentFilesCount)

        refreshHomeRecentFilesIndexerUi()

        rowToggle?.setOnClickListener {
            val newState = !RecentsSettingsManager.isShowOnHomePageEnabled(this)
            RecentsSettingsManager.setShowOnHomePageEnabled(this, newState)
            refreshHomeRecentFilesIndexerUi()
        }

        rowCount?.setOnClickListener {
            if (homeRecentCountDialog?.isShowing == true) return@setOnClickListener
            val current = RecentsSettingsManager.getHomePageCount(this)
            homeRecentCountDialog = HomeRecentCountDialog.show(this, current) {
                refreshHomeRecentFilesIndexerUi()
            }?.also { dialog ->
                dialog.setOnDismissListener {
                    if (homeRecentCountDialog === dialog) {
                        homeRecentCountDialog = null
                    }
                }
            }
        }
    }

    private fun refreshHomeRecentFilesIndexerUi() {
        val dividerToggle = findViewById<View?>(R.id.dividerHomeRecentFilesIndexer)
        val switchHome = findViewById<MaterialSwitch?>(R.id.switchHomeRecentFiles) ?: return
        val rowToggle = findViewById<View?>(R.id.rowHomeRecentFilesToggle)
        val txtSubtitle = findViewById<TextView?>(R.id.txtHomeRecentFilesIndexerSubtitle)
        val dividerCount = findViewById<View?>(R.id.dividerHomeRecentFilesCountIndexer)
        val rowCount = findViewById<View?>(R.id.rowHomeRecentFilesCount)
        val txtCountValue = findViewById<TextView?>(R.id.txtHomeRecentFilesCountIndexerValue)

        val supportedLayout = za.kilowatch.ultimatefilemanager.storage.recents.isHomeRecentFilesSupportedMode(
            za.kilowatch.ultimatefilemanager.storage.MainMenuViewModeManager.loadViewMode(this)
        )
        val showOnHome = RecentsSettingsManager.isShowOnHomePageEnabled(this)
        val trackingEnabled = RecentsSettingsManager.isEnabled(this)
        val count = RecentsSettingsManager.getHomePageCount(this)

        switchHome.isChecked = showOnHome
        rowToggle?.alpha = if (trackingEnabled) 1f else 0.7f
        txtSubtitle?.setText(
            if (trackingEnabled) R.string.settings_home_recent_files_subtitle
            else R.string.settings_home_recent_files_tracking_off_note
        )
        txtCountValue?.text = HomeRecentCountDialog.formatCountSubtitle(this, count)

        val toggleVisibility = if (supportedLayout) View.VISIBLE else View.GONE
        val countVisibility = if (supportedLayout && showOnHome) View.VISIBLE else View.GONE
        dividerToggle?.visibility = toggleVisibility
        rowToggle?.visibility = toggleVisibility
        dividerCount?.visibility = countVisibility
        rowCount?.visibility = countVisibility
        rowCount?.alpha = if (trackingEnabled) 1f else 0.7f
    }

    private fun loadStorages() {
        progressBar.visibility = View.VISIBLE
        lifecycleScope.launch {
            val storageItems = withContext(Dispatchers.IO) {
                val items = mutableListOf<StorageItem>()
                val repo = IndexingRepository.getInstance(this@StorageIndexerActivity)
                
                val isRestricted = !DeviceUtils.isTvDevice(this@StorageIndexerActivity) &&
                        Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
                        !Environment.isExternalStorageManager()

                if (isRestricted) {
                    val safLocations = za.kilowatch.ultimatefilemanager.storage.SafLocationRepository.getLocations(this@StorageIndexerActivity)
                    val addedPaths = mutableSetOf<String>()
                    for (loc in safLocations) {
                        val p = if (loc.isStandalone) "saf://${loc.id}" else loc.getDisplayPath()
                        if (p.isNotEmpty() && addedPaths.add(p)) {
                            val storageId = "saf_${loc.id}"
                            val isIndexed = repo.isStorageFullyIndexed(storageId)
                            val count = if (isIndexed) repo.getFileCount(storageId) else 0L
                            items.add(StorageItem(
                                id = storageId,
                                label = loc.displayName.ifEmpty { p.substringAfterLast('/') },
                                iconRes = if (loc.isStandalone) R.drawable.ic_terminal else R.drawable.ic_folder,
                                totalBytes = 0,
                                usedBytes = 0,
                                mountPath = p,
                                isIndexed = isIndexed,
                                indexedFileCount = count
                            ))
                        }
                    }
                } else {
                    // 1. Local Storage
                    val sm = getSystemService(Context.STORAGE_SERVICE) as StorageManager
                    sm.storageVolumes.forEach { volume ->
                        val path = if (volume.isPrimary) "/storage/emulated/0" else "/storage/${volume.uuid}"
                        if (path != "/storage/null" && volume.state == Environment.MEDIA_MOUNTED) {
                            val storageId = IndexingRepository.resolveStorageForPath(path).first
                            val isIndexed = repo.isStorageFullyIndexed(storageId)
                            val count = if (isIndexed) repo.getFileCount(storageId) else 0L

                            items.add(StorageItem(
                                id = storageId,
                                label = volume.getDescription(this@StorageIndexerActivity),
                                iconRes = StorageItem.iconForType(volume.isRemovable, volume.getDescription(this@StorageIndexerActivity)),
                                totalBytes = 0,
                                usedBytes = 0,
                                mountPath = path,
                                isIndexed = isIndexed,
                                indexedFileCount = count
                            ))
                        }
                    }

                    // 2. Standalone SAF Folders
                    val safLocations = za.kilowatch.ultimatefilemanager.storage.SafLocationRepository.getLocations(this@StorageIndexerActivity)
                    val addedPaths = mutableSetOf<String>()
                    for (loc in safLocations) {
                        if (loc.isStandalone) {
                            val p = "saf://${loc.id}"
                            if (addedPaths.add(p)) {
                                val storageId = "saf_${loc.id}"
                                val isIndexed = repo.isStorageFullyIndexed(storageId)
                                val count = if (isIndexed) repo.getFileCount(storageId) else 0L
                                items.add(StorageItem(
                                    id = storageId,
                                    label = loc.displayName.ifEmpty { "SAF Storage" },
                                    iconRes = R.drawable.ic_terminal,
                                    totalBytes = 0,
                                    usedBytes = 0,
                                    mountPath = p,
                                    isIndexed = isIndexed,
                                    indexedFileCount = count
                                ))
                            }
                        }
                    }
                }

                items
            }

            detectedStorages = storageItems
            adapter.submitList(storageItems)
            progressBar.visibility = View.GONE
            txtSubtitle.text = getString(R.string.storage_indexer_subtitle)
        }
    }

    private fun onIndexNowClicked() {
        val localVolumes = detectedStorages.filter {
            !it.isNetworkRoot && !it.mountPath.startsWith("saf://") && it.mountPath.isNotBlank()
        }
        if (localVolumes.isEmpty()) {
            Toast.makeText(this, R.string.storage_indexer_no_storages_available, Toast.LENGTH_SHORT).show()
            return
        }
        showPickStorageToRefreshDialog(localVolumes)
    }

    private fun showPickStorageToRefreshDialog(volumes: List<StorageItem>) {
        if (pickStorageDialog?.isShowing == true) return

        val dialogView = layoutInflater.inflate(
            if (isTv) R.layout.dialog_indexer_pick_storage_tv else R.layout.dialog_indexer_pick_storage,
            null
        )

        val dialog = MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(dialogView)
            .create()

        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        val container = dialogView.findViewById<LinearLayout>(R.id.containerStorageOptions)
        val btnCancel = dialogView.findViewById<View>(R.id.btnCancel)

        var firstOptionView: View? = null

        val allRow = createPickerOptionRow(
            iconRes = R.drawable.ic_refresh,
            title = getString(R.string.storage_indexer_all_storages),
            subtitle = getString(R.string.storage_indexer_all_storages_subtitle, volumes.size)
        ) {
            dialog.safeDismiss(this)
            if (pickStorageDialog === dialog) pickStorageDialog = null
            runManualRefreshQueue(volumes, isAll = true)
        }
        container.addView(allRow)
        firstOptionView = allRow

        volumes.forEach { volume ->
            val subtitle = if (volume.isIndexed) {
                getString(R.string.storage_indexer_indexed_count, volume.indexedFileCount.toString())
            } else {
                getString(R.string.storage_indexer_status_never)
            }
            val row = createPickerOptionRow(
                iconRes = volume.iconRes,
                title = volume.label,
                subtitle = subtitle
            ) {
                dialog.safeDismiss(this)
                if (pickStorageDialog === dialog) pickStorageDialog = null
                runManualRefreshQueue(listOf(volume), isAll = false)
            }
            container.addView(row)
        }

        btnCancel.setOnClickListener {
            dialog.safeDismiss(this)
            if (pickStorageDialog === dialog) pickStorageDialog = null
        }

        dialog.setOnDismissListener {
            if (pickStorageDialog === dialog) pickStorageDialog = null
        }

        pickStorageDialog = dialog
        dialog.show()
        if (isTv) {
            firstOptionView?.requestFocus()
        }
    }

    private fun createPickerOptionRow(
        iconRes: Int,
        title: String,
        subtitle: String,
        onClick: () -> Unit
    ): View {
        val density = resources.displayMetrics.density
        fun dp(v: Int): Int = (v * density).toInt()

        val card = MaterialCardView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(8)
            }
            radius = dp(12).toFloat()
            cardElevation = 0f
            isClickable = true
            isFocusable = true
            isFocusableInTouchMode = false
            if (isTv) {
                setCardBackgroundColor(0x1AFFFFFF)
                strokeWidth = dp(2)
                strokeColor = getColor(R.color.tv_glass_border)
                foreground = getDrawable(R.drawable.selector_tv_card)
            } else {
                setCardBackgroundColor(getColor(R.color.mobile_glass_card))
                strokeWidth = dp(1)
                strokeColor = getColor(R.color.mobile_glass_stroke)
            }
        }

        val inner = LinearLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }

        val accentColor = if (isTv) {
            ColorblindPalette.focusFill(this)
        } else {
            val tv = TypedValue()
            theme.resolveAttribute(androidx.appcompat.R.attr.colorPrimary, tv, true)
            tv.data
        }
        val titleColor = getColor(if (isTv) R.color.tv_text_primary else R.color.mobile_card_text_primary)
        val subColor = getColor(if (isTv) R.color.tv_text_secondary else R.color.mobile_text_secondary)

        val iconView = ImageView(this).apply {
            val size = dp(if (isTv) 28 else 22)
            layoutParams = LinearLayout.LayoutParams(size, size).apply {
                marginEnd = dp(12)
            }
            setImageResource(iconRes)
            imageTintList = ColorStateList.valueOf(accentColor)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }

        val textCol = LinearLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            orientation = LinearLayout.VERTICAL
        }

        val txtTitle = TextView(this).apply {
            text = title
            setTextColor(titleColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, if (isTv) 16f else 15f)
            setTypeface(null, Typeface.BOLD)
        }

        val txtSub = TextView(this).apply {
            text = subtitle
            setTextColor(subColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, if (isTv) 13f else 12f)
        }

        val chevron = ImageView(this).apply {
            val size = dp(18)
            layoutParams = LinearLayout.LayoutParams(size, size).apply {
                marginStart = dp(8)
            }
            setImageResource(R.drawable.ic_chevron_right)
            imageTintList = ColorStateList.valueOf(subColor)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }

        textCol.addView(txtTitle)
        textCol.addView(txtSub)
        inner.addView(iconView)
        inner.addView(textCol)
        inner.addView(chevron)
        card.addView(inner)

        if (isTv) {
            val yellow = ColorblindPalette.focusFill(this)
            val black = ColorblindPalette.focusFillText(this)
            card.setOnFocusChangeListener { _, hasFocus ->
                card.backgroundTintList = ColorStateList.valueOf(if (hasFocus) yellow else 0x1AFFFFFF)
                txtTitle.setTextColor(if (hasFocus) black else titleColor)
                txtSub.setTextColor(if (hasFocus) black else subColor)
                iconView.imageTintList = ColorStateList.valueOf(if (hasFocus) black else accentColor)
                chevron.imageTintList = ColorStateList.valueOf(if (hasFocus) black else subColor)
            }
        }

        card.setOnClickListener { onClick() }
        return card
    }

    private fun runManualRefreshQueue(targets: List<StorageItem>, isAll: Boolean) {
        val repo = IndexingRepository.getInstance(this)
        val queue = targets.filterNot { repo.isIndexing(it.id) }
        if (queue.isEmpty()) {
            Toast.makeText(this, R.string.storage_indexer_already_running, Toast.LENGTH_SHORT).show()
            return
        }

        val dialogView = layoutInflater.inflate(
            if (isTv) R.layout.dialog_indexing_progress_tv else R.layout.dialog_indexing_progress,
            null
        )

        val dialog = MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(dialogView)
            .setCancelable(false)
            .create()

        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        val txtDescription = dialogView.findViewById<TextView>(R.id.txtDescription)
        val txtProgressStats = dialogView.findViewById<TextView>(R.id.txtProgressStats)
        val btnRunBackground = dialogView.findViewById<MaterialButton>(R.id.btnRunBackground)
        val btnCancel = dialogView.findViewById<MaterialButton>(R.id.btnCancel)

        val indexingManager = IndexingManager.getInstance(this)
        val cancelled = AtomicBoolean(false)
        var runningInBackground = false
        var currentStorageId: String? = null

        activeRefreshListener?.let { repo.removeProgressListener(it) }
        activeRefreshListener = null

        btnCancel.setOnClickListener {
            cancelled.set(true)
            activeRefreshListener?.let { repo.removeProgressListener(it) }
            activeRefreshListener = null
            currentStorageId?.let { FileIndexingService.getInstance(this).cancelIndexing(it) }
            dialog.safeDismiss(this)
            if (activeRefreshDialog === dialog) activeRefreshDialog = null
            loadStorages()
        }

        btnRunBackground.setOnClickListener {
            runningInBackground = true
            dialog.safeDismiss(this)
            if (activeRefreshDialog === dialog) activeRefreshDialog = null
        }

        activeRefreshDialog = dialog
        dialog.show()
        if (isTv) btnCancel.requestFocus()

        fun startNext(index: Int, lastTotal: Int) {
            runOnUiThread {
                if (cancelled.get() || isFinishing || isDestroyed) return@runOnUiThread
                if (index >= queue.size) {
                    activeRefreshListener = null
                    dialog.safeDismiss(this)
                    if (activeRefreshDialog === dialog) activeRefreshDialog = null
                    loadStorages()
                    if (!runningInBackground) {
                        val msg = if (isAll || queue.size > 1) {
                            getString(R.string.storage_indexer_refresh_all_complete)
                        } else {
                            getString(R.string.storage_indexer_refresh_complete, lastTotal)
                        }
                        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
                    }
                    return@runOnUiThread
                }

                val item = queue[index]
                currentStorageId = item.id
                val storageType = IndexingRepository.resolveStorageForPath(item.mountPath).second

                if (dialog.isShowing) {
                    txtDescription?.text = if (queue.size > 1) {
                        "${item.label} (${index + 1}/${queue.size})"
                    } else {
                        item.label
                    }
                    txtProgressStats.text = getString(R.string.indexed_0_files)
                }

                activeRefreshListener = indexingManager.startManualRefresh(
                    storageId = item.id,
                    storagePath = item.mountPath,
                    storageType = storageType,
                    onProgress = { current, _ ->
                        runOnUiThread {
                            if (!cancelled.get() && !isFinishing && !isDestroyed && dialog.isShowing) {
                                txtProgressStats.text = getString(R.string.indexed_current_files, current)
                            }
                        }
                    },
                    onComplete = { totalIndexed ->
                        if (!cancelled.get()) {
                            startNext(index + 1, totalIndexed)
                        }
                    },
                    onError = { e ->
                        runOnUiThread {
                            activeRefreshListener = null
                            if (!cancelled.get() && !isFinishing && !isDestroyed && dialog.isShowing) {
                                txtProgressStats.text = getString(
                                    R.string.error_emessage,
                                    e.message ?: getString(R.string.error_generic)
                                )
                                val errColor = if (isTv) ColorblindPalette.tvErrorRed(this)
                                               else ColorblindPalette.denied(this)
                                txtProgressStats.setTextColor(errColor)
                                btnRunBackground.setText(R.string.continue_anyway)
                            }
                        }
                    }
                )
            }
        }

        startNext(0, 0)
    }

    private fun onStorageClick(storage: StorageItem) {
        val repo = IndexingRepository.getInstance(this)
        val storageId = storage.id
        
        if (repo.isStorageFullyIndexed(storageId)) {
            // Already indexed -> Open Detail Screen
            val intent = Intent(this, StorageIndexDetailActivity::class.java).apply {
                putExtra(StorageIndexDetailActivity.EXTRA_STORAGE_ID, storageId)
                putExtra(StorageIndexDetailActivity.EXTRA_STORAGE_LABEL, storage.label)
                putExtra(StorageIndexDetailActivity.EXTRA_STORAGE_PATH, storage.mountPath)
            }
            startActivity(intent)
        } else {
            // Not indexed -> Show Premium Indexing Popup
            showPremiumIndexingPopup(storage)
        }
    }

    private fun showPremiumIndexingPopup(storage: StorageItem) {
        val dialogTheme = R.style.UFM_Dialog
        val dialogView = layoutInflater.inflate(
            if (isTv) R.layout.dialog_storage_indexer_premium_tv else R.layout.dialog_storage_indexer_premium,
            null
        )

        val dialog = MaterialAlertDialogBuilder(this, dialogTheme)
            .setView(dialogView)
            .create()

        dialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))

        dialogView.findViewById<TextView>(R.id.txtTitle).text = getString(R.string.storage_indexer_premium_title)
        dialogView.findViewById<TextView>(R.id.txtMessage).text = getString(R.string.storage_indexer_premium_message)

        val btnContinue = dialogView.findViewById<View>(R.id.btnContinue)
        val btnExit = dialogView.findViewById<View>(R.id.btnExit)

        btnContinue.setOnClickListener {
            dialog.dismiss()
            startIndexing(storage)
        }

        btnExit.setOnClickListener {
            dialog.dismiss()
        }

        dialog.show()
        if (isTv) btnContinue.requestFocus()
    }

    private fun startIndexing(storage: StorageItem) {
        val repo = IndexingRepository.getInstance(this)
        // Clear "Not Now" flag as user chose to Continue
        val prefs = getSharedPreferences("ufm_index_prefs", Context.MODE_PRIVATE)
        prefs.edit().remove("declinedIndexing_${storage.id}").apply()
        
        val storageType = when {
            storage.isNetworkRoot -> "NETWORK"
            storage.mountPath.startsWith("saf://") || za.kilowatch.ultimatefilemanager.storage.SafTreeManager.isSaf(this, storage.mountPath) -> "SAF"
            else -> "LOCAL"
        }
        showIndexingProgressDialog(storage, storage.id, storageType)
    }

    private fun showIndexingProgressDialog(item: StorageItem, storageId: String, storageType: String) {
        val dialogView = layoutInflater.inflate(
            if (isTv) R.layout.dialog_indexing_progress_tv else R.layout.dialog_indexing_progress,
            null
        )

        val dialog = MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(dialogView)
            .setCancelable(false)
            .create()

        dialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))

        val txtProgressStats = dialogView.findViewById<TextView>(R.id.txtProgressStats)
        val btnRunBackground = dialogView.findViewById<com.google.android.material.button.MaterialButton>(R.id.btnRunBackground)
        val btnCancel = dialogView.findViewById<com.google.android.material.button.MaterialButton>(R.id.btnCancel)

        val indexingManager = IndexingManager.getInstance(this)

        btnCancel.setOnClickListener {
            indexingManager.stopIndexing()
            dialog.dismiss()
            loadStorages() // Refresh list
        }

        btnRunBackground.setOnClickListener {
            dialog.dismiss()
            navigateToFileBrowser(item, storageId, storageType)
        }

        dialog.show()
        if (isTv) btnCancel.requestFocus()

        indexingManager.startBackgroundIndexing(
            storageId = storageId,
            storagePath = item.mountPath,
            storageType = storageType,
            onProgress = { current, _ ->
                runOnUiThread {
                    if (!isFinishing && !isDestroyed && dialog.isShowing) {
                        txtProgressStats.text = "Indexed $current Files"
                    }
                }
            },
            onComplete = {
                runOnUiThread {
                    dialog.safeDismiss(this)
                    if (!isFinishing && !isDestroyed) {
                        loadStorages() // Refresh list to show lightning bolt
                        navigateToFileBrowser(item, storageId, storageType)
                    }
                }
            },
            onError = { e ->
                runOnUiThread {
                    if (!isFinishing && !isDestroyed && dialog.isShowing) {
                        txtProgressStats.text = "Error: ${e.message}"
                        // Two different reds (the TV red is #FF5252, status_error
                        // resolves to ufm_denied), so they keep their own levers.
                        val errColor = if (isTv) ColorblindPalette.tvErrorRed(this)
                                       else ColorblindPalette.denied(this)
                        txtProgressStats.setTextColor(errColor)
                        btnRunBackground.setText(R.string.continue_anyway)
                    }
                }
            }
        )
    }

    private fun navigateToFileBrowser(item: StorageItem, storageId: String, storageType: String) {
        val intent = Intent(this, FileBrowserActivity::class.java).apply {
            putExtra(FileBrowserActivity.EXTRA_MOUNT_PATH, item.mountPath)
            putExtra(FileBrowserActivity.EXTRA_STORAGE_LABEL, item.label)
            putExtra(FileBrowserActivity.EXTRA_STORAGE_ID, storageId)
            putExtra(FileBrowserActivity.EXTRA_STORAGE_TYPE, storageType)
        }
        startActivity(intent)
    }
}
