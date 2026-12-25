package za.kilowatch.ultimatefilemanager.storage.media

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.storage.StorageManager
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.webkit.MimeTypeMap
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.ViewPager2
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.floatingactionbutton.ExtendedFloatingActionButton
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.indexing.IndexingRepository
import za.kilowatch.ultimatefilemanager.indexing.UfmIndexingDatabase
import za.kilowatch.ultimatefilemanager.recycle.DeleteFlowDialogHelper
import za.kilowatch.ultimatefilemanager.recycle.FolderDeleteRulesManager
import za.kilowatch.ultimatefilemanager.recycle.RecycleBinManager
import za.kilowatch.ultimatefilemanager.settings.ColorblindPalette
import za.kilowatch.ultimatefilemanager.settings.LocaleHelper
import za.kilowatch.ultimatefilemanager.settings.ThemeHelper
import za.kilowatch.ultimatefilemanager.storage.StorageDropdownUiHelper
import za.kilowatch.ultimatefilemanager.storage.StorageSelectorVisibilityHelper
import za.kilowatch.ultimatefilemanager.storage.StorageVolumeChangeObserver
import za.kilowatch.ultimatefilemanager.settings.ToolbarIconsPreferenceManager
import za.kilowatch.ultimatefilemanager.storage.FileClipboard
import za.kilowatch.ultimatefilemanager.storage.FilePropertiesBottomSheet
import za.kilowatch.ultimatefilemanager.storage.FileToolsBottomSheet
import za.kilowatch.ultimatefilemanager.viewer.FileViewerRouter
import za.kilowatch.ultimatefilemanager.storage.SortFilterSheet
import za.kilowatch.ultimatefilemanager.ui.FloatingQuickActionBar
import za.kilowatch.ultimatefilemanager.util.DeviceUtils
import java.io.File
import java.text.DateFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Dedicated Media Gallery screen (Mobile + Android TV).
 * Provides:
 * - Local storage selector (Internal Storage, SD card, USB OTG + "All Local Storages")
 * - Works with Room file index and falls back automatically to filesystem walk when unindexed
 * - Category switcher (Images / Videos / Audio)
 * - Two tabs: chronological day-grouped Items tab & folder-based Albums tab
 * - Mobile horizontal swipe via ViewPager2; TV direct D-pad RecyclerViews
 * - Album drill-down with preserved scroll position
 * - Direct 1-tap List <-> Grid view toggle & contextual search
 * - Full Edit Mode parity (selection header, Tools FAB, FloatingQuickActionBar, Paste FAB)
 */
class MediaGalleryActivity : AppCompatActivity() {

    companion object {
        private const val KEY_CATEGORY = "key_media_category"
        private const val KEY_TAB = "key_media_tab"
        private const val KEY_ITEMS_GRID = "key_media_items_grid"
        private const val KEY_ALBUMS_GRID = "key_media_albums_grid"
        private const val KEY_STORAGE_PATH = "key_media_storage_path"
        private const val KEY_ALBUM_PATH = "key_media_album_path"
        private const val KEY_ALBUM_NAME = "key_media_album_name"
        private const val KEY_ALBUM_SCROLL = "key_media_album_scroll"
        private const val KEY_SEARCH_QUERY = "key_media_search_query"
        private const val KEY_SEARCH_VISIBLE = "key_media_search_visible"

        private const val ALL_STORAGES_KEY = "__ALL_LOCAL_STORAGES__"
        private const val TAB_ITEMS = 0
        private const val TAB_ALBUMS = 1

        private val IMAGE_EXTS = setOf(
            "jpg", "jpeg", "png", "gif", "bmp", "webp", "svg", "heic", "heif", "avif", "jxl",
            "dng", "cr2", "cr3", "crw", "nef", "nrw", "arw", "srf", "sr2", "raf", "rw2", "orf",
            "pef", "ptx", "srw", "x3f", "erf", "kdc", "dcr", "k25", "mrw", "mos", "mef", "3fr",
            "rwl", "iiq", "raw"
        )
        private val VIDEO_EXTS = setOf(
            "mp4", "mkv", "avi", "mov", "wmv", "flv", "webm", "3gp", "m4v"
        )
        private val AUDIO_EXTS = setOf(
            "mp3", "wav", "aac", "flac", "ogg", "wma", "m4a", "opus"
        )
    }

    private data class LocalStorageOption(
        val id: String,
        val label: String,
        val rootPath: String?,
        val isAll: Boolean = false
    )

    private var isTv: Boolean = false
    private var storageOptions: List<LocalStorageOption> = emptyList()
    private var selectedStorageKey: String = ""

    private var activeCategory: SortFilterSheet.FilterType = SortFilterSheet.FilterType.IMAGES
    private var activeTab: Int = TAB_ITEMS
    private var isItemsGrid: Boolean = false
    private var isAlbumsGrid: Boolean = true
    private var activeAlbumFolderPath: String? = null
    private var activeAlbumFolderName: String? = null
    private var searchQuery: String = ""
    private var isSearchVisible: Boolean = false

    private var allItemsCache: List<MediaListEntry.Item> = emptyList()
    private var allAlbumsCache: List<MediaAlbum> = emptyList()
    private var drillDownItemsCache: List<MediaListEntry.Item> = emptyList()

    private var loadJob: Job? = null
    private var drillDownJob: Job? = null
    private var storageRefreshJob: Job? = null
    private var hasCompletedInitialStorageSetup: Boolean = false

    private lateinit var layoutHeaderNormal: View
    private lateinit var layoutHeaderSelection: View
    private lateinit var layoutSearchRow: View
    private lateinit var layoutControls: View
    private var layoutTabs: View? = null
    private lateinit var layoutLoading: View
    private lateinit var layoutEmpty: View
    private lateinit var txtTitle: TextView
    private var txtSubtitle: TextView? = null
    private lateinit var txtSelectionCount: TextView
    private lateinit var txtEmpty: TextView
    private lateinit var imgEmpty: ImageView
    private lateinit var btnBack: ImageView
    private lateinit var btnSearchToggle: ImageView
    private lateinit var btnViewToggle: ImageView
    private var btnSelectMode: ImageView? = null
    private lateinit var btnCloseSelection: ImageView
    private lateinit var btnSelectAll: View
    private lateinit var edtSearch: EditText
    private lateinit var btnSearchClear: ImageView
    private var storageSpinnerContainer: View? = null
    private var layoutCategoryChips: View? = null
    private lateinit var spinnerStorage: Spinner
    private lateinit var chipImages: MaterialButton
    private lateinit var chipVideos: MaterialButton
    private lateinit var chipAudio: MaterialButton
    private lateinit var tabMediaItems: View
    private lateinit var tabMediaAlbums: View
    private var txtTabItems: TextView? = null
    private var txtTabAlbums: TextView? = null
    private var indicatorTabItems: View? = null
    private var indicatorTabAlbums: View? = null

    private var viewPager: ViewPager2? = null
    private lateinit var recyclerItems: RecyclerView
    private lateinit var recyclerAlbums: RecyclerView
    private lateinit var recyclerDrillDown: RecyclerView

    private var floatingQuickBar: FloatingQuickActionBar? = null
    private var fabPaste: ExtendedFloatingActionButton? = null
    private var tvPrimaryActions: View? = null
    private var tvBtnCopy: View? = null
    private var tvBtnMove: View? = null
    private var tvBtnRename: View? = null
    private var tvBtnDelete: View? = null
    private var tvBtnMoreActions: View? = null

    private lateinit var itemsAdapter: MediaItemAdapter
    private lateinit var albumsAdapter: MediaAlbumAdapter
    private lateinit var drillDownAdapter: MediaItemAdapter

    private val dayKeyFormat = SimpleDateFormat("yyyy-MM-dd", Locale.US)
    private lateinit var dayDisplayFormat: DateFormat

    private val clipboardListener = FileClipboard.ClipboardChangeListener {
        runOnUiThread { updatePasteFab() }
    }

    private var savedAlbumScrollPosition: Int = 0
    private var isSpinnerInitializing = true

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(LocaleHelper.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeHelper.applyTheme(this)
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        isTv = DeviceUtils.isTvDevice(this)
        setContentView(if (isTv) R.layout.activity_media_gallery_tv else R.layout.activity_media_gallery)

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main)) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            val tvPad = if (isTv) (27 * resources.displayMetrics.density).toInt() else 0
            v.setPadding(bars.left + tvPad, bars.top + tvPad, bars.right + tvPad, bars.bottom + tvPad)
            insets
        }

        dayDisplayFormat = android.text.format.DateFormat.getDateFormat(this)

        if (savedInstanceState != null) {
            val catOrd = savedInstanceState.getInt(KEY_CATEGORY, SortFilterSheet.FilterType.IMAGES.ordinal)
            val restoredCat = SortFilterSheet.FilterType.entries.getOrElse(catOrd) { SortFilterSheet.FilterType.IMAGES }
            activeCategory = when (restoredCat) {
                SortFilterSheet.FilterType.IMAGES,
                SortFilterSheet.FilterType.VIDEOS,
                SortFilterSheet.FilterType.AUDIO -> restoredCat
                else -> SortFilterSheet.FilterType.IMAGES
            }
            activeTab = savedInstanceState.getInt(KEY_TAB, TAB_ITEMS)
            isItemsGrid = savedInstanceState.getBoolean(KEY_ITEMS_GRID, false)
            isAlbumsGrid = savedInstanceState.getBoolean(KEY_ALBUMS_GRID, true)
            selectedStorageKey = savedInstanceState.getString(KEY_STORAGE_PATH, "")
            activeAlbumFolderPath = savedInstanceState.getString(KEY_ALBUM_PATH)
            activeAlbumFolderName = savedInstanceState.getString(KEY_ALBUM_NAME)
            savedAlbumScrollPosition = savedInstanceState.getInt(KEY_ALBUM_SCROLL, 0)
            searchQuery = savedInstanceState.getString(KEY_SEARCH_QUERY, "")
            isSearchVisible = savedInstanceState.getBoolean(KEY_SEARCH_VISIBLE, false)
        }

        bindViews()
        setupAdapters()
        setupHeaderAndControls()
        setupBackNavigation()

        lifecycle.addObserver(StorageVolumeChangeObserver(this) {
            if (!isFinishing && !isDestroyed) {
                refreshStorageOptions(isInitialSetup = false)
            }
        })

        FileClipboard.addListener(clipboardListener)
        updateCategoryChipStyles()
        if (!isTv) {
            viewPager?.setCurrentItem(activeTab, false)
        }
        updateTabUI()
        updateViewToggleIcon()
        updatePasteFab()

        if (isSearchVisible || searchQuery.isNotEmpty()) {
            layoutSearchRow.visibility = View.VISIBLE
            edtSearch.setText(searchQuery)
            btnSearchClear.visibility = if (searchQuery.isNotEmpty()) View.VISIBLE else View.GONE
        }

        val pendingAlbumPath = activeAlbumFolderPath
        val pendingAlbumName = activeAlbumFolderName
        refreshStorageOptions(
            isInitialSetup = true,
            onInitialReady = {
                loadMediaForCurrentSelection(
                    onComplete = {
                        if (!pendingAlbumPath.isNullOrBlank() && !pendingAlbumName.isNullOrBlank()) {
                            openAlbum(MediaAlbum(pendingAlbumPath, pendingAlbumName, 0, 0L, ""))
                        }
                    }
                )
            }
        )
    }

    override fun onResume() {
        super.onResume()
        if (hasCompletedInitialStorageSetup) {
            refreshStorageOptions(isInitialSetup = false)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(KEY_CATEGORY, activeCategory.ordinal)
        outState.putInt(KEY_TAB, activeTab)
        outState.putBoolean(KEY_ITEMS_GRID, isItemsGrid)
        outState.putBoolean(KEY_ALBUMS_GRID, isAlbumsGrid)
        outState.putString(KEY_STORAGE_PATH, selectedStorageKey)
        outState.putString(KEY_ALBUM_PATH, activeAlbumFolderPath)
        outState.putString(KEY_ALBUM_NAME, activeAlbumFolderName)
        outState.putInt(KEY_ALBUM_SCROLL, savedAlbumScrollPosition)
        outState.putString(KEY_SEARCH_QUERY, searchQuery)
        outState.putBoolean(KEY_SEARCH_VISIBLE, isSearchVisible)
    }

    override fun onDestroy() {
        storageRefreshJob?.cancel()
        FileClipboard.removeListener(clipboardListener)
        viewPager?.adapter = null
        recyclerItems.adapter = null
        recyclerAlbums.adapter = null
        recyclerDrillDown.adapter = null
        super.onDestroy()
    }

    private fun bindViews() {
        layoutHeaderNormal = findViewById(if (isTv) R.id.headerLayout else R.id.layoutHeaderNormal)
        layoutHeaderSelection = findViewById(if (isTv) R.id.layoutSelectionBar else R.id.layoutHeaderSelection)
        layoutSearchRow = findViewById(R.id.layoutSearchRow)
        layoutControls = findViewById(R.id.layoutControls)
        layoutTabs = findViewById(R.id.layoutTabs)
        layoutLoading = findViewById(R.id.layoutLoading)
        layoutEmpty = findViewById(R.id.layoutEmpty)
        txtTitle = findViewById(R.id.txtTitle)
        txtSubtitle = findViewById(R.id.txtSubtitle)
        txtSelectionCount = findViewById(R.id.txtSelectionCount)
        txtEmpty = findViewById(R.id.txtEmpty)
        imgEmpty = findViewById(R.id.imgEmpty)
        btnBack = findViewById(R.id.btnBack)
        btnSearchToggle = findViewById(R.id.btnSearchToggle)
        btnViewToggle = findViewById(R.id.btnViewToggle)
        btnSelectMode = findViewById(R.id.btnSelectMode)
        btnCloseSelection = findViewById(R.id.btnCloseSelection)
        btnSelectAll = findViewById(R.id.btnSelectAll)
        edtSearch = findViewById(R.id.edtSearch)
        btnSearchClear = findViewById(R.id.btnSearchClear)
        storageSpinnerContainer = findViewById(R.id.storageSpinnerContainer)
        layoutCategoryChips = findViewById(R.id.layoutCategoryChips)
        spinnerStorage = findViewById(R.id.spinnerStorage)
        chipImages = findViewById(R.id.chipImages)
        chipVideos = findViewById(R.id.chipVideos)
        chipAudio = findViewById(R.id.chipAudio)
        tabMediaItems = findViewById(R.id.tabMediaItems)
        tabMediaAlbums = findViewById(R.id.tabMediaAlbums)
        txtTabItems = findViewById(R.id.txtTabItems)
        txtTabAlbums = findViewById(R.id.txtTabAlbums)
        indicatorTabItems = findViewById(R.id.indicatorTabItems)
        indicatorTabAlbums = findViewById(R.id.indicatorTabAlbums)
        recyclerDrillDown = findViewById(R.id.recyclerDrillDown)
        floatingQuickBar = findViewById(R.id.floatingQuickBar)
        fabPaste = findViewById(R.id.fabPaste)

        if (isTv) {
            tvPrimaryActions = findViewById(R.id.layoutPrimaryActions)
            tvBtnCopy = findViewById(R.id.btnCopy)
            tvBtnMove = findViewById(R.id.btnMove)
            tvBtnRename = findViewById(R.id.btnRename)
            tvBtnDelete = findViewById(R.id.btnDelete)
            tvBtnMoreActions = findViewById(R.id.btnMoreActions)
            recyclerItems = findViewById(R.id.recyclerItems)
            recyclerAlbums = findViewById(R.id.recyclerAlbums)
            wireTvIconFocusTint(btnBack)
            wireTvIconFocusTint(btnSearchToggle)
            wireTvIconFocusTint(btnViewToggle)
            btnSelectMode?.let { wireTvIconFocusTint(it) }
            wireTvIconFocusTint(btnCloseSelection)
            wireTvIconFocusTint(btnSearchClear)
        } else {
            viewPager = findViewById(R.id.viewPagerMedia)
            recyclerItems = RecyclerView(this).apply {
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
                clipToPadding = false
                setPadding(0, 0, 0, (96 * resources.displayMetrics.density).toInt())
                isVerticalScrollBarEnabled = true
                isScrollbarFadingEnabled = true
            }
            recyclerAlbums = RecyclerView(this).apply {
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
                clipToPadding = false
                setPadding(
                    (8 * resources.displayMetrics.density).toInt(),
                    (8 * resources.displayMetrics.density).toInt(),
                    (8 * resources.displayMetrics.density).toInt(),
                    (96 * resources.displayMetrics.density).toInt()
                )
                isVerticalScrollBarEnabled = true
                isScrollbarFadingEnabled = true
            }
        }
    }

    private fun wireTvIconFocusTint(view: ImageView) {
        val defaultTint = ContextCompat.getColorStateList(this, R.color.tv_text_primary)
        val focusTint = android.content.res.ColorStateList.valueOf(ColorblindPalette.focusFillText(this))
        view.imageTintList = defaultTint
        view.setOnFocusChangeListener { _, hasFocus ->
            view.imageTintList = if (hasFocus) focusTint else defaultTint
        }
    }

    private fun setupAdapters() {
        val focusActiveTab: () -> Boolean = {
            if (activeAlbumFolderPath != null) {
                btnBack.requestFocus()
            } else if (activeTab == TAB_ITEMS) {
                tabMediaItems.requestFocus()
            } else {
                tabMediaAlbums.requestFocus()
            }
            true
        }

        itemsAdapter = MediaItemAdapter(
            context = this,
            isTv = isTv,
            scope = lifecycleScope,
            onItemClick = { item -> FileViewerRouter.openFile(this, File(item.path)) },
            onItemLongClick = { item -> itemsAdapter.enterSelectionModeAt(item) },
            onSelectionChanged = { updateEditModeUI() },
            onTopRowFocusUp = focusActiveTab
        )

        albumsAdapter = MediaAlbumAdapter(
            context = this,
            isTv = isTv,
            scope = lifecycleScope,
            onAlbumClick = { album -> openAlbum(album) },
            onAlbumLongClick = { album -> albumsAdapter.enterSelectionModeAt(album) },
            onSelectionChanged = { updateEditModeUI() },
            onTopRowFocusUp = focusActiveTab
        )

        drillDownAdapter = MediaItemAdapter(
            context = this,
            isTv = isTv,
            scope = lifecycleScope,
            onItemClick = { item -> FileViewerRouter.openFile(this, File(item.path)) },
            onItemLongClick = { item -> drillDownAdapter.enterSelectionModeAt(item) },
            onSelectionChanged = { updateEditModeUI() },
            onTopRowFocusUp = { btnBack.requestFocus(); true }
        )

        applyItemsLayoutManager(recyclerItems, itemsAdapter, isItemsGrid)
        applyAlbumsLayoutManager()
        applyItemsLayoutManager(recyclerDrillDown, drillDownAdapter, isItemsGrid)

        floatingQuickBar?.attachToScrollable(recyclerItems)
        floatingQuickBar?.attachToScrollable(recyclerAlbums)
        floatingQuickBar?.attachToScrollable(recyclerDrillDown)
        floatingQuickBar?.setOnActionClickListener { actionId -> handleQuickAction(actionId) }

        if (!isTv) {
            viewPager?.offscreenPageLimit = 1
            viewPager?.adapter = object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
                override fun getItemCount(): Int = 2
                override fun getItemViewType(position: Int): Int = position
                override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
                    val container = FrameLayout(parent.context).apply {
                        layoutParams = ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT
                        )
                    }
                    val rv = if (viewType == TAB_ITEMS) recyclerItems else recyclerAlbums
                    (rv.parent as? ViewGroup)?.removeView(rv)
                    container.addView(rv, FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.MATCH_PARENT
                    ))
                    return object : RecyclerView.ViewHolder(container) {}
                }
                override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {}
            }
            viewPager?.registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
                override fun onPageSelected(position: Int) {
                    if (position != activeTab) {
                        exitAllSelectionModes()
                        activeTab = position
                        updateTabUI()
                        updateViewToggleIcon()
                        applySearchFilter()
                    }
                }
            })
        }
    }

    private fun refreshStorageOptions(
        isInitialSetup: Boolean,
        onInitialReady: (() -> Unit)? = null
    ) {
        storageRefreshJob?.cancel()
        storageRefreshJob = lifecycleScope.launch {
            val physicalList = withContext(Dispatchers.IO) {
                enumeratePhysicalStorages()
            }
            if (isFinishing || isDestroyed) return@launch

            val distinctPhysicalCount = physicalList.size
            val newOptions = mutableListOf<LocalStorageOption>()
            if (distinctPhysicalCount > 1) {
                newOptions.add(
                    LocalStorageOption(
                        id = ALL_STORAGES_KEY,
                        label = getString(R.string.media_all_local_storages),
                        rootPath = null,
                        isAll = true
                    )
                )
            }
            newOptions.addAll(physicalList)

            val previousIds = storageOptions.map { it.id }
            val newIds = newOptions.map { it.id }
            val reconciliation = StorageSelectorVisibilityHelper.reconcileSelection(
                previousOptionIds = previousIds,
                newOptionIds = newIds,
                currentActiveId = selectedStorageKey,
                distinctPhysicalCount = distinctPhysicalCount
            )

            StorageDropdownUiHelper.applyDropdownVisibility(
                container = storageSpinnerContainer ?: spinnerStorage,
                spinner = spinnerStorage,
                visible = reconciliation.shouldShowDropdown,
                isTv = isTv,
                fallbackFocusTarget = btnSelectMode ?: btnSearchToggle
            )
            updateMobileCategoryChipsTopMargin(reconciliation.shouldShowDropdown)

            if (isInitialSetup || reconciliation.listChanged) {
                selectedStorageKey = reconciliation.nextActiveId.orEmpty()
                isSpinnerInitializing = true
                bindStorageSpinner(newOptions)
            }

            hasCompletedInitialStorageSetup = true

            if (isInitialSetup) {
                onInitialReady?.invoke()
            } else if (reconciliation.selectionChanged) {
                selectedStorageKey = reconciliation.nextActiveId.orEmpty()
                exitAllSelectionModes()
                val currentAlbum = activeAlbumFolderPath
                if (currentAlbum != null) {
                    val normAlbum = MediaAlbumGrouper.normalizePath(currentAlbum)
                    val stillReachable = physicalList.any { opt ->
                        val root = opt.rootPath?.let { MediaAlbumGrouper.normalizePath(it) }
                        root != null && (normAlbum == root || normAlbum.startsWith("$root/"))
                    }
                    if (!stillReachable) {
                        closeAlbum()
                    }
                }
                loadMediaForCurrentSelection()
            }
        }
    }

    private fun enumeratePhysicalStorages(): List<LocalStorageOption> {
        val list = mutableListOf<LocalStorageOption>()
        val primaryRoot = Environment.getExternalStorageDirectory().absolutePath
        val primaryLabel = getString(R.string.media_storage_internal)
        list.add(LocalStorageOption(id = primaryRoot, label = primaryLabel, rootPath = primaryRoot))

        val seenPaths = HashSet<String>().apply { add(MediaAlbumGrouper.normalizePath(primaryRoot)) }

        try {
            val sm = getSystemService(Context.STORAGE_SERVICE) as StorageManager
            for (vol in sm.storageVolumes) {
                if (vol.state != Environment.MEDIA_MOUNTED) continue
                val dir = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) vol.directory else null
                val path = dir?.absolutePath ?: continue
                if (!dir.exists() || !dir.canRead()) continue
                val norm = MediaAlbumGrouper.normalizePath(path)
                if (seenPaths.add(norm)) {
                    val label = vol.getDescription(this) ?: File(path).name.ifBlank { path }
                    list.add(LocalStorageOption(id = norm, label = label, rootPath = path))
                }
            }
        } catch (_: SecurityException) {
            // Fall back to primary storage only
        }

        if (isTv) {
            val usbRoots = listOf("/storage", "/mnt/media_rw", "/mnt/usb")
            for (base in usbRoots) {
                val baseDir = File(base)
                if (!baseDir.exists() || !baseDir.isDirectory) continue
                baseDir.listFiles()?.forEach { child ->
                    if (child.isDirectory && child.canRead() &&
                        child.name != "emulated" && child.name != "self"
                    ) {
                        val norm = MediaAlbumGrouper.normalizePath(child.absolutePath)
                        if (seenPaths.add(norm)) {
                            list.add(LocalStorageOption(id = norm, label = child.name, rootPath = child.absolutePath))
                        }
                    }
                }
            }
        }

        return list
    }

    private fun updateMobileCategoryChipsTopMargin(dropdownVisible: Boolean) {
        if (isTv) return
        val chips = layoutCategoryChips ?: return
        val lp = chips.layoutParams as? ViewGroup.MarginLayoutParams ?: return
        val desiredTop = if (dropdownVisible) (8 * resources.displayMetrics.density).toInt() else 0
        if (lp.topMargin != desiredTop) {
            lp.topMargin = desiredTop
            chips.layoutParams = lp
        }
    }

    private fun bindStorageSpinner(list: List<LocalStorageOption>) {
        storageOptions = list
        if (storageOptions.isEmpty()) {
            selectedStorageKey = ""
            spinnerStorage.adapter = null
            isSpinnerInitializing = false
            return
        }
        if (selectedStorageKey.isBlank() || storageOptions.none { it.id == selectedStorageKey }) {
            selectedStorageKey = storageOptions.first().id
        }

        val labels = storageOptions.map { it.label }
        val itemLayout = if (isTv) R.layout.item_tv_spinner_dropdown else R.layout.item_dropdown_popup
        val adapter = object : ArrayAdapter<String>(this, itemLayout, labels) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val v = super.getView(position, convertView, parent)
                v.minimumHeight = 0
                val hp = (12 * resources.displayMetrics.density).toInt()
                val vp = (8 * resources.displayMetrics.density).toInt()
                v.setPadding(hp, vp, hp, vp)
                return v
            }
        }
        adapter.setDropDownViewResource(itemLayout)
        spinnerStorage.onItemSelectedListener = null
        spinnerStorage.adapter = adapter
        val initialIdx = storageOptions.indexOfFirst { it.id == selectedStorageKey }.coerceAtLeast(0)
        spinnerStorage.setSelection(initialIdx, false)
        spinnerStorage.post { isSpinnerInitializing = false }

        spinnerStorage.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (isSpinnerInitializing) {
                    isSpinnerInitializing = false
                    return
                }
                val chosen = storageOptions.getOrNull(position) ?: return
                if (chosen.id != selectedStorageKey) {
                    selectedStorageKey = chosen.id
                    exitAllSelectionModes()
                    if (activeAlbumFolderPath != null) closeAlbum()
                    loadMediaForCurrentSelection()
                }
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
    }

    private fun setupHeaderAndControls() {
        btnBack.setOnClickListener { handleBackAction() }
        btnSearchToggle.setOnClickListener { toggleSearch() }
        btnViewToggle.setOnClickListener { toggleGridList() }
        btnSelectMode?.setOnClickListener {
            if (isAnySelectionMode()) {
                exitAllSelectionModes()
            } else {
                when {
                    activeAlbumFolderPath != null -> drillDownAdapter.getCurrentItems().firstOrNull()?.let {
                        drillDownAdapter.enterSelectionModeAt(it)
                    }
                    activeTab == TAB_ITEMS -> itemsAdapter.getCurrentItems().firstOrNull()?.let {
                        itemsAdapter.enterSelectionModeAt(it)
                    }
                    else -> albumsAdapter.getCurrentAlbums().firstOrNull()?.let {
                        albumsAdapter.enterSelectionModeAt(it)
                    }
                }
            }
        }

        btnCloseSelection.setOnClickListener { exitAllSelectionModes() }
        btnSelectAll.setOnClickListener { selectAllInActiveView() }
        fabPaste?.setOnClickListener { performPaste() }
        tvBtnCopy?.setOnClickListener {
            val files = getSelectedFiles()
            if (files.isNotEmpty()) executeCopy(files)
        }
        tvBtnMove?.setOnClickListener {
            val files = getSelectedFiles()
            if (files.isNotEmpty()) executeMove(files)
        }
        tvBtnRename?.setOnClickListener {
            val files = getSelectedFiles()
            if (files.size == 1 && !albumsAdapter.isSelectionMode) showRenameDialog(files.first())
        }
        tvBtnDelete?.setOnClickListener {
            val files = getSelectedFiles()
            if (files.isNotEmpty()) confirmAndDelete(files)
        }
        tvBtnMoreActions?.setOnClickListener { showToolsBottomSheet() }

        btnSearchClear.setOnClickListener {
            edtSearch.setText("")
            searchQuery = ""
            applySearchFilter()
        }

        edtSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                searchQuery = s?.toString() ?: ""
                btnSearchClear.visibility = if (searchQuery.isNotEmpty()) View.VISIBLE else View.GONE
                applySearchFilter()
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        chipImages.setOnClickListener { switchCategory(SortFilterSheet.FilterType.IMAGES) }
        chipVideos.setOnClickListener { switchCategory(SortFilterSheet.FilterType.VIDEOS) }
        chipAudio.setOnClickListener { switchCategory(SortFilterSheet.FilterType.AUDIO) }

        tabMediaItems.setOnClickListener { selectTab(TAB_ITEMS) }
        tabMediaAlbums.setOnClickListener { selectTab(TAB_ALBUMS) }
    }

    private fun setupBackNavigation() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                handleBackAction()
            }
        })
    }

    private fun handleBackAction() {
        when {
            isAnySelectionMode() -> exitAllSelectionModes()
            activeAlbumFolderPath != null -> closeAlbum()
            isSearchVisible || searchQuery.isNotEmpty() -> {
                isSearchVisible = false
                searchQuery = ""
                edtSearch.setText("")
                layoutSearchRow.visibility = View.GONE
                hideKeyboard()
                applySearchFilter()
            }
            else -> finish()
        }
    }

    private fun switchCategory(category: SortFilterSheet.FilterType) {
        if (category == activeCategory && activeAlbumFolderPath == null) return
        exitAllSelectionModes()
        if (activeAlbumFolderPath != null) closeAlbum()
        activeCategory = category
        updateCategoryChipStyles()
        updateTabUI()
        loadMediaForCurrentSelection()
    }

    private fun selectTab(tabIndex: Int) {
        if (tabIndex == activeTab) return
        exitAllSelectionModes()
        activeTab = tabIndex
        if (!isTv) {
            viewPager?.setCurrentItem(tabIndex, true)
        }
        updateTabUI()
        updateViewToggleIcon()
        applySearchFilter()
    }

    private fun updateCategoryChipStyles() {
        val pairs = listOf(
            chipImages to SortFilterSheet.FilterType.IMAGES,
            chipVideos to SortFilterSheet.FilterType.VIDEOS,
            chipAudio to SortFilterSheet.FilterType.AUDIO
        )
        for ((chip, type) in pairs) {
            val selected = type == activeCategory
            chip.isSelected = selected
            if (!isTv) {
                chip.strokeWidth = if (selected) (2 * resources.displayMetrics.density).toInt() else 0
                chip.alpha = if (selected) 1f else 0.72f
            }
        }
        val catLabel = when (activeCategory) {
            SortFilterSheet.FilterType.VIDEOS -> getString(R.string.analyzer_category_videos)
            SortFilterSheet.FilterType.AUDIO -> getString(R.string.analyzer_category_audio)
            else -> getString(R.string.analyzer_category_images)
        }
        if (isTv) {
            (tabMediaItems as? MaterialButton)?.text = catLabel
        } else {
            txtTabItems?.text = catLabel
        }
    }

    private fun updateTabUI() {
        val isItems = activeTab == TAB_ITEMS
        tabMediaItems.isSelected = isItems
        tabMediaAlbums.isSelected = !isItems
        if (!isTv) {
            val primary = resolveColorAttr(androidx.appcompat.R.attr.colorPrimary)
            val secondary = ContextCompat.getColor(this, R.color.mobile_text_secondary)
            txtTabItems?.setTextColor(if (isItems) primary else secondary)
            txtTabAlbums?.setTextColor(if (!isItems) primary else secondary)
            indicatorTabItems?.visibility = if (isItems) View.VISIBLE else View.INVISIBLE
            indicatorTabAlbums?.visibility = if (!isItems) View.VISIBLE else View.INVISIBLE
        } else if (activeAlbumFolderPath == null) {
            recyclerItems.visibility = if (isItems) View.VISIBLE else View.GONE
            recyclerAlbums.visibility = if (!isItems) View.VISIBLE else View.GONE
        }
    }

    private fun toggleGridList() {
        when {
            activeAlbumFolderPath != null -> {
                isItemsGrid = !isItemsGrid
                applyItemsLayoutManager(recyclerDrillDown, drillDownAdapter, isItemsGrid)
                applyItemsLayoutManager(recyclerItems, itemsAdapter, isItemsGrid)
            }
            activeTab == TAB_ITEMS -> {
                isItemsGrid = !isItemsGrid
                applyItemsLayoutManager(recyclerItems, itemsAdapter, isItemsGrid)
            }
            else -> {
                isAlbumsGrid = !isAlbumsGrid
                applyAlbumsLayoutManager()
            }
        }
        updateViewToggleIcon()
    }

    private fun updateViewToggleIcon() {
        val currentlyGrid = when {
            activeAlbumFolderPath != null -> isItemsGrid
            activeTab == TAB_ITEMS -> isItemsGrid
            else -> isAlbumsGrid
        }
        btnViewToggle.setImageResource(if (currentlyGrid) R.drawable.ic_view_list else R.drawable.ic_view_grid_medium)
        btnViewToggle.contentDescription = getString(
            if (currentlyGrid) R.string.content_desc_media_view_list else R.string.content_desc_media_view_grid
        )
    }

    private fun applyItemsLayoutManager(rv: RecyclerView, adapter: MediaItemAdapter, grid: Boolean) {
        val modeChanged = adapter.isGridMode != grid
        adapter.isGridMode = grid
        adapter.filterType = activeCategory
        val span = if (isTv) 5 else 3
        adapter.spanCount = span
        rv.layoutManager = if (grid) {
            GridLayoutManager(this, span).apply {
                spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() {
                    override fun getSpanSize(position: Int): Int {
                        if (position !in 0 until adapter.itemCount) return span
                        return if (adapter.getItemViewType(position) == MediaItemAdapter.TYPE_DAY_HEADER) span else 1
                    }
                }
            }
        } else {
            LinearLayoutManager(this)
        }
        if (rv.adapter !== adapter) {
            rv.adapter = adapter
        } else if (modeChanged) {
            rv.recycledViewPool.clear()
            adapter.forceRefresh()
        }
    }

    private fun applyAlbumsLayoutManager() {
        val modeChanged = albumsAdapter.isGridMode != isAlbumsGrid
        albumsAdapter.isGridMode = isAlbumsGrid
        albumsAdapter.filterType = activeCategory
        val span = if (isTv) 4 else 3
        albumsAdapter.spanCount = span
        recyclerAlbums.layoutManager = if (isAlbumsGrid) {
            GridLayoutManager(this, span)
        } else {
            LinearLayoutManager(this)
        }
        if (recyclerAlbums.adapter !== albumsAdapter) {
            recyclerAlbums.adapter = albumsAdapter
        } else if (modeChanged) {
            recyclerAlbums.recycledViewPool.clear()
            albumsAdapter.forceRefresh()
        }
    }

    private fun toggleSearch() {
        isSearchVisible = !isSearchVisible
        layoutSearchRow.visibility = if (isSearchVisible) View.VISIBLE else View.GONE
        if (isSearchVisible) {
            edtSearch.requestFocus()
            val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
            imm.showSoftInput(edtSearch, InputMethodManager.SHOW_IMPLICIT)
        } else {
            edtSearch.clearFocus()
            hideKeyboard()
            searchQuery = ""
            edtSearch.setText("")
            applySearchFilter()
        }
    }

    private fun hideKeyboard() {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.hideSoftInputFromWindow(edtSearch.windowToken, 0)
        WindowCompat.getInsetsController(window, edtSearch).hide(WindowInsetsCompat.Type.ime())
    }

    private fun resolveIndexedStorageId(path: String): String? {
        val norm = MediaAlbumGrouper.normalizePath(path)
        // IndexingRepository.resolveStorageForPath maps unknown paths like /mnt/media_rw/* to "internal".
        // Only query Room when the path is a real internal or /storage/<UUID> volume.
        val isPrimaryInternal = norm == MediaAlbumGrouper.normalizePath(Environment.getExternalStorageDirectory().absolutePath)
        val isSdCardUuid = norm.startsWith("/storage/") && !norm.startsWith("/storage/emulated") && norm.count { it == '/' } == 2
        if (!isPrimaryInternal && !isSdCardUuid) return null
        return IndexingRepository.resolveStorageForPath(path).first.takeIf { it.isNotBlank() }
    }

    private fun loadMediaForCurrentSelection(onComplete: (() -> Unit)? = null) {
        loadJob?.cancel()
        drillDownJob?.cancel()
        val filterChanged = itemsAdapter.filterType != activeCategory || albumsAdapter.filterType != activeCategory
        allItemsCache = emptyList()
        allAlbumsCache = emptyList()
        itemsAdapter.filterType = activeCategory
        albumsAdapter.filterType = activeCategory
        itemsAdapter.submitList(emptyList())
        albumsAdapter.submitList(emptyList())
        layoutLoading.visibility = View.VISIBLE
        layoutEmpty.visibility = View.GONE

        val category = activeCategory
        val selectedOpt = storageOptions.firstOrNull { it.id == selectedStorageKey } ?: storageOptions.firstOrNull()
        val roots = if (selectedOpt?.isAll == true) {
            storageOptions.mapNotNull { opt -> if (!opt.isAll) opt.rootPath?.let { it to opt.label } else null }
        } else {
            listOfNotNull(selectedOpt?.rootPath?.let { it to selectedOpt.label })
        }
        val includeHidden = getSharedPreferences("ufm_prefs", Context.MODE_PRIVATE)
            .getBoolean("show_hidden", false)

        loadJob = lifecycleScope.launch {
            val (items, albums) = withContext(Dispatchers.IO) {
                val indexedResult = queryIndexed(category, roots, includeHidden)
                if (indexedResult != null && (indexedResult.first.isNotEmpty() || indexedResult.second.isNotEmpty())) {
                    indexedResult
                } else {
                    walkFilesFallback(category, roots, includeHidden)
                }
            }
            allItemsCache = items
            allAlbumsCache = albums
            itemsAdapter.filterType = category
            albumsAdapter.filterType = category
            layoutLoading.visibility = View.GONE
            val openAlbumPath = activeAlbumFolderPath
            val openAlbumName = activeAlbumFolderName
            if (!openAlbumPath.isNullOrBlank() && !openAlbumName.isNullOrBlank() && onComplete == null) {
                reloadAlbumDrillDown(openAlbumPath)
            } else {
                applySearchFilter()
            }
            if (filterChanged) {
                itemsAdapter.forceRefresh()
                albumsAdapter.forceRefresh()
            }
            updatePasteFab()
            onComplete?.invoke()
        }
    }

    private suspend fun queryIndexed(
        category: SortFilterSheet.FilterType,
        roots: List<Pair<String, String>>,
        includeHidden: Boolean
    ): Pair<List<MediaListEntry.Item>, List<MediaAlbum>>? {
        return try {
            val dao = UfmIndexingDatabase.getInstance(applicationContext).fileIndexDao()
            val storageIds = roots.mapNotNull { (path, _) -> resolveIndexedStorageId(path) }.distinct()
            if (storageIds.isEmpty()) return null
            val rows = dao.getFilesByCategoryAcrossStorages(
                storageIds = storageIds,
                filterType = category.ordinal,
                includeHidden = includeHidden
            )
            if (rows.isEmpty()) return null
            val albumRows = dao.getCategoryAlbums(
                storageIds = storageIds,
                filterType = category.ordinal,
                includeHidden = includeHidden
            )
            val rootFallback = roots.firstOrNull()?.second ?: getString(R.string.media_storage_internal)
            val rootPathFallback = roots.firstOrNull()?.first ?: Environment.getExternalStorageDirectory().absolutePath

            val items = rows.map {
                MediaListEntry.Item(it.path, it.filename, it.size, it.lastModified)
            }
            val albums = albumRows.map { row ->
                val matchingRoot = roots.firstOrNull { MediaAlbumGrouper.normalizePath(it.first) == MediaAlbumGrouper.normalizePath(row.folderPath) }
                MediaAlbum(
                    folderPath = row.folderPath,
                    folderName = matchingRoot?.second ?: MediaAlbumGrouper.resolveDisplayName(row.folderPath, rootPathFallback, rootFallback),
                    itemCount = row.itemCount,
                    latestModified = row.latestModified,
                    coverPath = row.coverPath
                )
            }
            items to albums
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Exception) {
            null
        }
    }

    private suspend fun walkFilesFallback(
        category: SortFilterSheet.FilterType,
        roots: List<Pair<String, String>>,
        includeHidden: Boolean
    ): Pair<List<MediaListEntry.Item>, List<MediaAlbum>> {
        val exts = when (category) {
            SortFilterSheet.FilterType.VIDEOS -> VIDEO_EXTS
            SortFilterSheet.FilterType.AUDIO -> AUDIO_EXTS
            else -> IMAGE_EXTS
        }
        val allFiles = mutableListOf<File>()
        val allAlbums = mutableListOf<MediaAlbum>()

        for ((rootPath, rootLabel) in roots) {
            val rootDir = File(rootPath)
            if (!rootDir.exists() || !rootDir.isDirectory) continue
            val rootFiles = mutableListOf<File>()
            rootDir.walkTopDown()
                .onEnter { dir ->
                    if (dir.name.equals(RecycleBinManager.TRASH_FOLDER_NAME, ignoreCase = true)) return@onEnter false
                    if (!includeHidden && dir != rootDir && dir.name.startsWith(".")) return@onEnter false
                    true
                }
                .forEach { file ->
                    currentCoroutineContext().ensureActive()
                    if (file.isFile) {
                        if (!includeHidden && file.name.startsWith(".")) return@forEach
                        val ext = file.extension.lowercase(Locale.US)
                        if (ext in exts) {
                            rootFiles.add(file)
                        }
                    }
                }
            allFiles.addAll(rootFiles)
            allAlbums.addAll(MediaAlbumGrouper.groupFiles(rootFiles, rootPath, rootLabel))
        }

        val items = allFiles
            .map { MediaListEntry.Item(it.absolutePath, it.name, it.length(), it.lastModified()) }
            .sortedWith(compareByDescending<MediaListEntry.Item> { it.lastModified }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.name })
        val sortedAlbums = allAlbums.sortedWith(
            compareByDescending<MediaAlbum> { it.latestModified }
                .thenBy(String.CASE_INSENSITIVE_ORDER) { it.folderName }
        )
        return items to sortedAlbums
    }

    private fun openAlbum(album: MediaAlbum) {
        exitAllSelectionModes()
        savedAlbumScrollPosition = (recyclerAlbums.layoutManager as? LinearLayoutManager)
            ?.findFirstVisibleItemPosition() ?: 0
        activeAlbumFolderPath = album.folderPath
        activeAlbumFolderName = album.folderName

        txtTitle.text = album.folderName
        txtSubtitle?.text = album.folderPath
        layoutControls.visibility = View.GONE
        layoutTabs?.visibility = View.GONE
        if (isTv) {
            recyclerItems.visibility = View.GONE
            recyclerAlbums.visibility = View.GONE
        } else {
            viewPager?.visibility = View.GONE
        }
        recyclerDrillDown.visibility = View.VISIBLE
        layoutEmpty.visibility = View.GONE
        drillDownAdapter.filterType = activeCategory
        updateViewToggleIcon()
        updatePasteFab()
        reloadAlbumDrillDown(album.folderPath)
    }

    private fun reloadAlbumDrillDown(folderPath: String) {
        drillDownJob?.cancel()
        val includeHidden = getSharedPreferences("ufm_prefs", Context.MODE_PRIVATE)
            .getBoolean("show_hidden", false)
        drillDownJob = lifecycleScope.launch {
            val folderItems = withContext(Dispatchers.IO) {
                val targetNorm = MediaAlbumGrouper.normalizePath(folderPath)
                val selectedOpt = storageOptions.firstOrNull { it.id == selectedStorageKey } ?: storageOptions.firstOrNull()
                val storageIds = if (selectedOpt?.isAll == true) {
                    storageOptions.mapNotNull { opt ->
                        if (!opt.isAll) opt.rootPath?.let { resolveIndexedStorageId(it) } else null
                    }.distinct()
                } else {
                    listOfNotNull(selectedOpt?.rootPath?.let { resolveIndexedStorageId(it) })
                }
                val indexedRows = try {
                    if (storageIds.isNotEmpty()) {
                        UfmIndexingDatabase.getInstance(applicationContext)
                            .fileIndexDao()
                            .getFilesByCategoryInFolder(
                                storageIds = storageIds,
                                filterType = activeCategory.ordinal,
                                folderPath = folderPath,
                                includeHidden = includeHidden
                            )
                    } else {
                        emptyList()
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: Exception) {
                    emptyList()
                }
                if (indexedRows.isNotEmpty()) {
                    indexedRows.map { MediaListEntry.Item(it.path, it.filename, it.size, it.lastModified) }
                } else {
                    allItemsCache.filter {
                        MediaAlbumGrouper.normalizePath(File(it.path).parentFile?.absolutePath ?: "") == targetNorm
                    }
                }
            }
            drillDownItemsCache = folderItems
            applySearchFilter()
        }
    }

    private fun closeAlbum() {
        drillDownJob?.cancel()
        exitAllSelectionModes()
        activeAlbumFolderPath = null
        activeAlbumFolderName = null
        drillDownItemsCache = emptyList()

        txtTitle.text = getString(R.string.media_gallery_title)
        txtSubtitle?.text = getString(R.string.media_gallery_subtitle)
        layoutControls.visibility = View.VISIBLE
        layoutTabs?.visibility = View.VISIBLE
        recyclerDrillDown.visibility = View.GONE
        if (isTv) {
            recyclerItems.visibility = if (activeTab == TAB_ITEMS) View.VISIBLE else View.GONE
            recyclerAlbums.visibility = if (activeTab == TAB_ALBUMS) View.VISIBLE else View.GONE
        } else {
            recyclerItems.visibility = View.VISIBLE
            recyclerAlbums.visibility = View.VISIBLE
            viewPager?.visibility = View.VISIBLE
            viewPager?.setCurrentItem(activeTab, false)
        }
        updateViewToggleIcon()
        updatePasteFab()
        applySearchFilter()
        recyclerAlbums.scrollToPosition(savedAlbumScrollPosition)
    }

    private fun applySearchFilter() {
        val isDrillDown = activeAlbumFolderPath != null
        val q = searchQuery.trim()

        if (isDrillDown) {
            val filtered = MediaAlbumGrouper.filterItems(drillDownItemsCache, q)
            val grouped = MediaAlbumGrouper.groupItemsByDay(
                items = filtered,
                formatKey = { dayKeyFormat.format(Date(it)) },
                formatDisplay = { dayDisplayFormat.format(Date(it)) }
            )
            drillDownAdapter.submitList(grouped)
            updateEmptyState(filtered.isEmpty(), q.isNotEmpty(), isAlbumsTab = false)
            return
        }

        val filteredItems = MediaAlbumGrouper.filterItems(allItemsCache, q)
        val groupedItems = MediaAlbumGrouper.groupItemsByDay(
            items = filteredItems,
            formatKey = { dayKeyFormat.format(Date(it)) },
            formatDisplay = { dayDisplayFormat.format(Date(it)) }
        )
        itemsAdapter.submitList(groupedItems)

        val filteredAlbums = MediaAlbumGrouper.filterAlbums(allAlbumsCache, q)
        albumsAdapter.submitList(filteredAlbums)

        if (activeTab == TAB_ITEMS) {
            updateEmptyState(filteredItems.isEmpty(), q.isNotEmpty(), isAlbumsTab = false)
        } else {
            updateEmptyState(filteredAlbums.isEmpty(), q.isNotEmpty(), isAlbumsTab = true)
        }
    }

    private fun updateEmptyState(isEmpty: Boolean, isSearch: Boolean, isAlbumsTab: Boolean) {
        if (!isEmpty || layoutLoading.visibility == View.VISIBLE) {
            layoutEmpty.visibility = View.GONE
            return
        }
        layoutEmpty.visibility = View.VISIBLE
        imgEmpty.setImageResource(MediaThumbnailLoader.placeholderRes(activeCategory))
        txtEmpty.text = when {
            isAlbumsTab && isSearch -> getString(R.string.media_albums_search_empty)
            isAlbumsTab -> getString(R.string.media_albums_empty)
            isSearch -> getString(R.string.media_items_search_empty)
            activeCategory == SortFilterSheet.FilterType.VIDEOS -> getString(R.string.media_items_empty_videos)
            activeCategory == SortFilterSheet.FilterType.AUDIO -> getString(R.string.media_items_empty_audio)
            else -> getString(R.string.media_items_empty_images)
        }
    }

    // ==================== Edit Mode ====================

    private fun isAnySelectionMode(): Boolean =
        itemsAdapter.isSelectionMode || albumsAdapter.isSelectionMode || drillDownAdapter.isSelectionMode

    private fun getSelectedFiles(): List<File> = when {
        drillDownAdapter.isSelectionMode -> drillDownAdapter.getSelectedItems().map { File(it.path) }
        itemsAdapter.isSelectionMode -> itemsAdapter.getSelectedItems().map { File(it.path) }
        albumsAdapter.isSelectionMode -> {
            val selectedFolders = albumsAdapter.getSelectedAlbums().mapTo(HashSet()) { MediaAlbumGrouper.normalizePath(it.folderPath) }
            allItemsCache
                .filter { MediaAlbumGrouper.normalizePath(File(it.path).parentFile?.absolutePath ?: "") in selectedFolders }
                .map { File(it.path) }
        }
        else -> emptyList()
    }

    private fun getSelectedCount(): Int = when {
        drillDownAdapter.isSelectionMode -> drillDownAdapter.selectedPaths.size
        itemsAdapter.isSelectionMode -> itemsAdapter.selectedPaths.size
        albumsAdapter.isSelectionMode -> albumsAdapter.selectedPaths.size
        else -> 0
    }

    private fun selectAllInActiveView() {
        val total = when {
            activeAlbumFolderPath != null -> drillDownAdapter.getCurrentItems().size
            activeTab == TAB_ITEMS -> itemsAdapter.getCurrentItems().size
            else -> albumsAdapter.getCurrentAlbums().size
        }
        val isAllSelected = total > 0 && getSelectedCount() == total
        if (isAllSelected) {
            exitAllSelectionModes()
        } else {
            when {
                activeAlbumFolderPath != null -> drillDownAdapter.selectAll()
                activeTab == TAB_ITEMS -> itemsAdapter.selectAll()
                else -> albumsAdapter.selectAll()
            }
        }
    }

    private fun exitAllSelectionModes() {
        itemsAdapter.exitSelectionMode()
        albumsAdapter.exitSelectionMode()
        drillDownAdapter.exitSelectionMode()
        updateEditModeUI()
    }

    private fun isViewInside(view: View?, ancestor: View): Boolean {
        var current: View? = view
        while (current != null) {
            if (current === ancestor) return true
            current = current.parent as? View
        }
        return false
    }

    private fun updateTvEditModeFocus(
        active: Boolean,
        wasSelectionVisible: Boolean,
        focusedBefore: View?
    ) {
        if (!isTv || active == wasSelectionVisible) return
        if (active) {
            if (focusedBefore == null || isViewInside(focusedBefore, layoutHeaderNormal) || isViewInside(focusedBefore, layoutControls)) {
                val target = if (btnSelectAll.visibility == View.VISIBLE) btnSelectAll else btnCloseSelection
                target.post {
                    if (!isFinishing && !isDestroyed && isAnySelectionMode() && target.isAttachedToWindow && target.visibility == View.VISIBLE) {
                        target.requestFocus()
                    }
                }
            }
        } else if (focusedBefore == null || isViewInside(focusedBefore, layoutHeaderSelection)) {
            val target: View = btnSelectMode?.takeIf { it.visibility == View.VISIBLE }
                ?: when {
                    activeAlbumFolderPath != null -> recyclerDrillDown
                    activeTab == TAB_ITEMS -> recyclerItems
                    else -> recyclerAlbums
                }
            target.post {
                if (!isFinishing && !isDestroyed && !isAnySelectionMode() && target.isAttachedToWindow && target.visibility == View.VISIBLE) {
                    target.requestFocus()
                }
            }
        }
    }

    private fun updateEditModeUI() {
        val active = isAnySelectionMode()
        val count = getSelectedCount()
        val pm = ToolbarIconsPreferenceManager
        val wasSelectionVisible = if (isTv) layoutHeaderSelection.visibility == View.VISIBLE else false
        val focusedBefore = if (isTv) currentFocus else null
        layoutHeaderNormal.visibility = if (active) View.GONE else View.VISIBLE
        layoutHeaderSelection.visibility = if (active) View.VISIBLE else View.GONE
        if (isTv) {
            layoutControls.visibility = if (!active && activeAlbumFolderPath == null) View.VISIBLE else View.GONE
        }
        txtSelectionCount.text = if (count == 0) {
            getString(R.string.selection_prompt_select_item)
        } else {
            getString(R.string.selection_count, count)
        }
        val totalCount = when {
            activeAlbumFolderPath != null -> drillDownAdapter.getCurrentItems().size
            activeTab == TAB_ITEMS -> itemsAdapter.getCurrentItems().size
            else -> albumsAdapter.getCurrentAlbums().size
        }
        val isAllSelected = totalCount > 0 && count == totalCount
        btnSelectAll.visibility = if (pm.isIconEnabled(this, pm.KEY_SELECT_ALL)) View.VISIBLE else View.GONE
        if (btnSelectAll is ImageView) {
            (btnSelectAll as ImageView).setImageResource(
                if (isAllSelected) R.drawable.ic_deselect_all else R.drawable.ic_select_all
            )
            btnSelectAll.contentDescription = getString(
                if (isAllSelected) R.string.action_deselect_all else R.string.action_select_all
            )
        } else if (btnSelectAll is MaterialButton) {
            val mb = btnSelectAll as MaterialButton
            mb.setText(if (isAllSelected) R.string.action_deselect_all else R.string.action_select_all)
            mb.setIconResource(if (isAllSelected) R.drawable.ic_deselect_all else R.drawable.ic_select_all)
        }

        // Disable horizontal swipe on Mobile while Edit Mode is active
        viewPager?.isUserInputEnabled = !active

        if (active) {
            val files = getSelectedFiles()
            if (isTv) {
                tvPrimaryActions?.visibility = View.VISIBLE
                tvBtnCopy?.visibility = if (files.isNotEmpty() && pm.isIconEnabled(this, pm.KEY_COPY)) View.VISIBLE else View.GONE
                tvBtnMove?.visibility = if (files.isNotEmpty() && pm.isIconEnabled(this, pm.KEY_MOVE)) View.VISIBLE else View.GONE
                tvBtnRename?.visibility = if (files.size == 1 && !albumsAdapter.isSelectionMode && pm.isIconEnabled(this, pm.KEY_RENAME)) View.VISIBLE else View.GONE
                tvBtnDelete?.visibility = if (files.isNotEmpty() && pm.isIconEnabled(this, pm.KEY_DELETE)) View.VISIBLE else View.GONE
            }
            val allImages = files.isNotEmpty() && activeCategory == SortFilterSheet.FilterType.IMAGES
            val allVideos = files.isNotEmpty() && activeCategory == SortFilterSheet.FilterType.VIDEOS
            val allAudio = files.isNotEmpty() && activeCategory == SortFilterSheet.FilterType.AUDIO
            floatingQuickBar?.bindSelection(
                FloatingQuickActionBar.SelectionState(
                    selectedCount = count,
                    isAllSelected = isAllSelected,
                    allImagesSelected = allImages,
                    allVideosSelected = allVideos,
                    allAudioSelected = allAudio,
                    hasDirectories = false
                )
            )
            floatingQuickBar?.visibility = View.VISIBLE
        } else {
            tvPrimaryActions?.visibility = View.GONE
            floatingQuickBar?.visibility = View.GONE
        }
        updatePasteFab()
        updateTvEditModeFocus(active, wasSelectionVisible, focusedBefore)
    }

    private fun updatePasteFab() {
        val recentHasLocal = FileClipboard.getRecentSlot()?.hasLocal == true
        val canPaste = activeAlbumFolderPath != null && recentHasLocal && !isAnySelectionMode()
        fabPaste?.visibility = if (canPaste) View.VISIBLE else View.GONE
    }

    private fun executeCopy(files: List<File>) {
        FileClipboard.set(files, FileClipboard.Operation.COPY)
        Toast.makeText(this, getString(R.string.media_copied_to_clipboard, files.size), Toast.LENGTH_SHORT).show()
        exitAllSelectionModes()
    }

    private fun executeMove(files: List<File>) {
        FileClipboard.set(files, FileClipboard.Operation.MOVE)
        Toast.makeText(this, getString(R.string.media_moved_to_clipboard, files.size), Toast.LENGTH_SHORT).show()
        exitAllSelectionModes()
    }

    private fun launchRenameOrBatchRename(files: List<File>) {
        if (albumsAdapter.isSelectionMode) return
        if (files.size == 1) {
            showRenameDialog(files.first())
        } else if (!isTv) {
            val items = files.map { za.kilowatch.ultimatefilemanager.storage.BatchRenameItem.fromLocalFile(it) }
            val dialog = za.kilowatch.ultimatefilemanager.storage.BatchRenameDialogFragment.newInstance(items)
            dialog.setOnCompleteListener { _, _, _ ->
                exitAllSelectionModes()
                loadMediaForCurrentSelection()
            }
            dialog.show(supportFragmentManager, za.kilowatch.ultimatefilemanager.storage.BatchRenameDialogFragment.TAG)
        }
    }

    private fun launchSetWallpaper(imageFile: File, flag: Int) {
        za.kilowatch.ultimatefilemanager.util.WallpaperHelper.showConfirmDialog(this, imageFile.name, flag) {
            lifecycleScope.launch(Dispatchers.IO) {
                val ok = za.kilowatch.ultimatefilemanager.util.WallpaperHelper.setWallpaper(
                    this@MediaGalleryActivity,
                    imageFile,
                    flag
                )
                withContext(Dispatchers.Main) {
                    exitAllSelectionModes()
                    val msg = when {
                        !ok -> R.string.toast_wallpaper_set_failed
                        flag == android.app.WallpaperManager.FLAG_LOCK -> R.string.toast_wallpaper_set_lock_success
                        else -> R.string.toast_wallpaper_set_home_success
                    }
                    Toast.makeText(this@MediaGalleryActivity, msg, Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun handleQuickAction(actionId: String) {
        val pm = ToolbarIconsPreferenceManager
        if (actionId == pm.ACTION_SELECT_ALL) {
            selectAllInActiveView()
            return
        }
        if (actionId == pm.ACTION_INVERT_SELECTION) {
            when {
                drillDownAdapter.isSelectionMode -> drillDownAdapter.invertSelection()
                itemsAdapter.isSelectionMode -> itemsAdapter.invertSelection()
                albumsAdapter.isSelectionMode -> albumsAdapter.invertSelection()
            }
            return
        }
        val files = getSelectedFiles()
        if (files.isEmpty()) return
        when (actionId) {
            pm.ACTION_COPY -> executeCopy(files)
            pm.ACTION_MOVE -> executeMove(files)
            pm.ACTION_DELETE -> confirmAndDelete(files)
            pm.ACTION_RENAME -> launchRenameOrBatchRename(files)
            pm.ACTION_SHARE -> {
                val shareable = files.filter { it.isFile }
                if (shareable.isNotEmpty()) shareFiles(shareable)
            }
            pm.ACTION_OPEN_WITH -> if (files.size == 1 && files.first().isFile) {
                FileViewerRouter.showOpenWithDialog(this, files.first(), isNetwork = false)
            }
            pm.ACTION_OPEN_AS -> if (files.size == 1 && files.first().isFile) {
                za.kilowatch.ultimatefilemanager.viewer.OpenAsBottomSheet
                    .newInstance(files.first().absolutePath, files.first().name, false)
                    .show(supportFragmentManager, za.kilowatch.ultimatefilemanager.viewer.OpenAsBottomSheet.TAG)
            }
            pm.ACTION_IMAGE_COMPRESS -> startActivity(Intent(this, za.kilowatch.ultimatefilemanager.viewer.ImageCompressActivity::class.java).apply {
                putStringArrayListExtra(
                    za.kilowatch.ultimatefilemanager.viewer.ImageCompressActivity.EXTRA_FILE_PATHS,
                    ArrayList(files.map { it.absolutePath })
                )
            })
            pm.ACTION_CREATE_GIF -> if (files.size >= 2) {
                startActivity(Intent(this, za.kilowatch.ultimatefilemanager.viewer.GifCreatorActivity::class.java).apply {
                    putStringArrayListExtra(
                        za.kilowatch.ultimatefilemanager.viewer.GifCreatorActivity.EXTRA_FILE_PATHS,
                        ArrayList(files.map { it.absolutePath })
                    )
                })
            }
            pm.ACTION_EXIF_TOOLS -> if (!isTv) {
                startActivity(Intent(this, za.kilowatch.ultimatefilemanager.viewer.ExifToolsActivity::class.java).apply {
                    putStringArrayListExtra(
                        za.kilowatch.ultimatefilemanager.viewer.ExifToolsActivity.EXTRA_FILE_PATHS,
                        ArrayList(files.map { it.absolutePath })
                    )
                })
            }
            pm.ACTION_SET_HOME_WALLPAPER -> if (files.size == 1 && files.first().isFile && !isTv) {
                launchSetWallpaper(files.first(), android.app.WallpaperManager.FLAG_SYSTEM)
            }
            pm.ACTION_SET_LOCK_WALLPAPER -> if (files.size == 1 && files.first().isFile && !isTv) {
                launchSetWallpaper(files.first(), android.app.WallpaperManager.FLAG_LOCK)
            }
            "properties" -> showPropertiesDialog(files)
            else -> showToolsBottomSheet()
        }
    }

    private fun buildSelectionToolActions(): List<FileToolsBottomSheet.ActionItem> {
        val files = getSelectedFiles()
        val count = files.size
        if (count == 0) return emptyList()

        val list = mutableListOf<FileToolsBottomSheet.ActionItem>()
        val pm = ToolbarIconsPreferenceManager

        // 0. Invert Selection
        if (pm.isIconEnabled(this, pm.KEY_INVERT_SELECTION)) {
            list.add(FileToolsBottomSheet.ActionItem("invert_selection", getString(R.string.action_invert_selection), R.drawable.ic_invert_selection, "toolbar_invert_selection") {
                when {
                    drillDownAdapter.isSelectionMode -> drillDownAdapter.invertSelection()
                    itemsAdapter.isSelectionMode -> itemsAdapter.invertSelection()
                    albumsAdapter.isSelectionMode -> albumsAdapter.invertSelection()
                }
            })
        }

        // 1. Copy
        if (pm.isIconEnabled(this, pm.KEY_COPY)) {
            list.add(FileToolsBottomSheet.ActionItem("copy", getString(R.string.action_copy), R.drawable.ic_copy, "toolbar_copy") {
                executeCopy(files)
            })
        }

        // 2. Move
        if (pm.isIconEnabled(this, pm.KEY_MOVE)) {
            list.add(FileToolsBottomSheet.ActionItem("move", getString(R.string.action_move), R.drawable.ic_move, "toolbar_move") {
                executeMove(files)
            })
        }

        // 3. Delete
        if (pm.isIconEnabled(this, pm.KEY_DELETE)) {
            list.add(FileToolsBottomSheet.ActionItem("delete", getString(R.string.action_delete), R.drawable.ic_delete, "toolbar_delete") {
                confirmAndDelete(files)
            })
        }

        // 4. Rename / Batch Rename
        if (pm.isIconEnabled(this, pm.KEY_RENAME) && !albumsAdapter.isSelectionMode && (!isTv || count == 1)) {
            list.add(FileToolsBottomSheet.ActionItem("rename", getString(R.string.action_rename), R.drawable.ic_edit, "toolbar_rename") {
                launchRenameOrBatchRename(files)
            })
        }

        // 5. Share
        if (pm.isIconEnabled(this, pm.KEY_SHARE)) {
            val shareable = files.filter { it.isFile }
            if (shareable.isNotEmpty()) {
                list.add(FileToolsBottomSheet.ActionItem("share", getString(R.string.action_share), R.drawable.ic_share, "toolbar_share") {
                    shareFiles(shareable)
                })
            }
        }

        // 6. Open With
        if (count == 1 && files.first().isFile && pm.isIconEnabled(this, pm.KEY_OPEN_WITH)) {
            list.add(FileToolsBottomSheet.ActionItem("open_with", getString(R.string.toolbar_open_with), R.drawable.ic_apps, "toolbar_open_with") {
                FileViewerRouter.showOpenWithDialog(this, files.first(), isNetwork = false)
            })
        }

        // 7. Open As
        if (count == 1 && files.first().isFile && pm.isIconEnabled(this, pm.KEY_OPEN_AS)) {
            list.add(FileToolsBottomSheet.ActionItem("open_as", getString(R.string.toolbar_open_as), R.drawable.ic_apps, "toolbar_open_as") {
                za.kilowatch.ultimatefilemanager.viewer.OpenAsBottomSheet
                    .newInstance(files.first().absolutePath, files.first().name, false)
                    .show(supportFragmentManager, za.kilowatch.ultimatefilemanager.viewer.OpenAsBottomSheet.TAG)
            })
        }

        // Image tools
        val allImages = files.isNotEmpty() && files.all {
            it.extension.lowercase(Locale.US) in FileViewerRouter.IMAGE_EXTENSIONS
        }
        if (allImages && pm.isIconEnabled(this, pm.KEY_IMAGE_COMPRESS)) {
            list.add(FileToolsBottomSheet.ActionItem("image_compress", getString(R.string.action_compress_image), R.drawable.ic_compress_image, "toolbar_image_compress") {
                startActivity(Intent(this, za.kilowatch.ultimatefilemanager.viewer.ImageCompressActivity::class.java).apply {
                    putStringArrayListExtra(
                        za.kilowatch.ultimatefilemanager.viewer.ImageCompressActivity.EXTRA_FILE_PATHS,
                        ArrayList(files.map { it.absolutePath })
                    )
                })
            })
        }
        if (count >= 2 && allImages && pm.isIconEnabled(this, pm.KEY_CREATE_GIF)) {
            list.add(FileToolsBottomSheet.ActionItem("create_gif", getString(R.string.action_create_gif), R.drawable.ic_gif, "toolbar_create_gif") {
                startActivity(Intent(this, za.kilowatch.ultimatefilemanager.viewer.GifCreatorActivity::class.java).apply {
                    putStringArrayListExtra(
                        za.kilowatch.ultimatefilemanager.viewer.GifCreatorActivity.EXTRA_FILE_PATHS,
                        ArrayList(files.map { it.absolutePath })
                    )
                })
            })
        }
        if (allImages && !isTv && pm.isIconEnabled(this, pm.KEY_EXIF_TOOLS)) {
            list.add(FileToolsBottomSheet.ActionItem("exif_tools", getString(R.string.action_exif_cleaner_renamer), R.drawable.ic_exif_cleaner, "toolbar_exif_cleaner") {
                startActivity(Intent(this, za.kilowatch.ultimatefilemanager.viewer.ExifToolsActivity::class.java).apply {
                    putStringArrayListExtra(
                        za.kilowatch.ultimatefilemanager.viewer.ExifToolsActivity.EXTRA_FILE_PATHS,
                        ArrayList(files.map { it.absolutePath })
                    )
                })
            })
        }
        if (count == 1 && files.first().isFile && allImages && !isTv) {
            val imageFile = files.first()
            if (pm.isIconEnabled(this, pm.KEY_SET_HOME_WALLPAPER)) {
                list.add(FileToolsBottomSheet.ActionItem("set_home_wallpaper", getString(R.string.action_set_home_wallpaper), R.drawable.ic_wallpaper_home, "toolbar_set_home_wallpaper") {
                    launchSetWallpaper(imageFile, android.app.WallpaperManager.FLAG_SYSTEM)
                })
            }
            if (pm.isIconEnabled(this, pm.KEY_SET_LOCK_WALLPAPER)) {
                list.add(FileToolsBottomSheet.ActionItem("set_lock_wallpaper", getString(R.string.action_set_lock_wallpaper), R.drawable.ic_wallpaper_lock, "toolbar_set_lock_wallpaper") {
                    launchSetWallpaper(imageFile, android.app.WallpaperManager.FLAG_LOCK)
                })
            }
        }

        // Properties
        list.add(FileToolsBottomSheet.ActionItem("properties", getString(R.string.action_properties), R.drawable.ic_about, "toolbar_properties") {
            showPropertiesDialog(files)
        })
        return list
    }

    private fun showToolsBottomSheet() {
        val files = getSelectedFiles()
        if (files.isEmpty()) return
        val pm = ToolbarIconsPreferenceManager
        val displayList = pm.filterItemsForBottomSheet(this, buildSelectionToolActions())
        if (displayList.isNotEmpty()) {
            val title = getString(R.string.action_tools)
            val subtitle = getString(R.string.selection_count, getSelectedCount())
            val sheet = FileToolsBottomSheet.newInstance(displayList, title, subtitle)
            sheet.show(supportFragmentManager, FileToolsBottomSheet.TAG)
        }
    }

    private fun confirmAndDelete(files: List<File>) {
        val classification = FolderDeleteRulesManager.classifyLocalItems(this, files) { it.absolutePath }
        val folders = files.count { it.isDirectory }
        val fileCount = files.size - folders
        DeleteFlowDialogHelper.showDeleteConfirmDialog(
            context = this,
            classification = classification,
            folderCount = folders,
            fileCount = fileCount,
            onConfirm = { forcePermanent ->
                lifecycleScope.launch {
                    DeleteFlowDialogHelper.deleteLocalItemsWithRules(this@MediaGalleryActivity, files, forcePermanent = forcePermanent)
                    exitAllSelectionModes()
                    loadMediaForCurrentSelection()
                }
            }
        )
    }

    private fun performPaste() {
        val destPath = activeAlbumFolderPath ?: return
        val destDir = File(destPath)
        val slot = FileClipboard.getRecentSlot() ?: return
        val localItems = slot.items.filterIsInstance<FileClipboard.ClipItem.Local>()
        if (localItems.isEmpty()) return

        lifecycleScope.launch {
            val (pastedCount, failedCount, movedFiles) = withContext(Dispatchers.IO) {
                var pasted = 0
                var failed = 0
                val moved = mutableListOf<File>()
                if (!destDir.exists() || !destDir.isDirectory || !destDir.canWrite()) {
                    return@withContext Triple(0, localItems.size, moved)
                }
                val destCanonical = try { destDir.canonicalPath } catch (_: Exception) { destDir.absolutePath }
                for (clip in localItems) {
                    try {
                        val src = clip.file
                        if (!src.exists()) {
                            failed++
                            continue
                        }
                        val srcCanonical = try { src.canonicalPath } catch (_: Exception) { src.absolutePath }
                        if (srcCanonical == destCanonical || destCanonical.startsWith("$srcCanonical/")) {
                            failed++
                            continue
                        }
                        val target = uniqueDestination(destDir, src.name)
                        if (clip.operation == FileClipboard.Operation.MOVE) {
                            val movedOk = if (src.renameTo(target)) {
                                true
                            } else {
                                val copied = src.copyRecursively(target, overwrite = false)
                                if (copied) src.deleteRecursively() else false
                            }
                            if (movedOk) {
                                moved.add(src)
                                pasted++
                            } else {
                                failed++
                            }
                        } else {
                            if (src.copyRecursively(target, overwrite = false)) {
                                pasted++
                            } else {
                                failed++
                            }
                        }
                    } catch (_: Exception) {
                        failed++
                    }
                }
                Triple(pasted, failed, moved)
            }
            if (movedFiles.isNotEmpty()) {
                FileClipboard.removeByLocalFiles(movedFiles)
            }
            if (pastedCount > 0) {
                Toast.makeText(this@MediaGalleryActivity, getString(R.string.media_paste_success, pastedCount), Toast.LENGTH_SHORT).show()
            }
            if (failedCount > 0) {
                Toast.makeText(this@MediaGalleryActivity, getString(R.string.media_paste_failed, failedCount), Toast.LENGTH_SHORT).show()
            }
            loadMediaForCurrentSelection()
        }
    }

    private fun uniqueDestination(destDir: File, name: String): File {
        var candidate = File(destDir, name)
        if (!candidate.exists()) return candidate
        val dot = name.lastIndexOf('.')
        val base = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        var i = 1
        while (candidate.exists()) {
            candidate = File(destDir, "${base}_$i$ext")
            i++
        }
        return candidate
    }

    private fun showRenameDialog(file: File) {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (20 * resources.displayMetrics.density).toInt()
            setPadding(pad, pad, pad, pad)
            setBackgroundResource(R.drawable.bg_dialog_glass)
        }
        val til = TextInputLayout(this).apply {
            hint = getString(R.string.action_rename)
        }
        val edt = TextInputEditText(this).apply {
            setText(file.name)
            selectAll()
        }
        til.addView(edt)
        container.addView(til)

        val btnOk = MaterialButton(this).apply {
            text = getString(R.string.action_rename)
            if (isTv) {
                setBackgroundResource(R.drawable.selector_tv_button_yellow)
                setTextColor(ContextCompat.getColorStateList(context, R.color.tv_button_text_selector))
                backgroundTintList = null
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = (14 * resources.displayMetrics.density).toInt() }
        }
        val btnCancel = MaterialButton(this, null, android.R.attr.borderlessButtonStyle).apply {
            text = getString(android.R.string.cancel)
            if (isTv) {
                setBackgroundResource(R.drawable.selector_tv_button)
                setTextColor(ContextCompat.getColorStateList(context, R.color.tv_button_text_selector))
                backgroundTintList = null
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        container.addView(btnOk)
        container.addView(btnCancel)

        val dialog = MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(container)
            .create()
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        btnOk.setOnClickListener {
            val newName = edt.text?.toString()?.trim().orEmpty()
            if (newName.isEmpty() || newName.contains('/') || newName.contains('\\') || newName == "." || newName == "..") {
                til.error = getString(R.string.media_rename_invalid)
                return@setOnClickListener
            }
            if (newName == file.name) {
                dialog.dismiss()
                return@setOnClickListener
            }
            til.error = null
            lifecycleScope.launch {
                val parentDir = file.parentFile ?: run {
                    til.error = getString(R.string.media_rename_failed)
                    return@launch
                }
                val target = File(parentDir, newName)
                val result = withContext(Dispatchers.IO) {
                    val isCaseOnly = newName.equals(file.name, ignoreCase = true)
                    when {
                        !isCaseOnly && target.exists() -> R.string.media_rename_exists
                        file.renameTo(target) -> 0
                        else -> R.string.media_rename_failed
                    }
                }
                if (result == 0) {
                    dialog.dismiss()
                    exitAllSelectionModes()
                    loadMediaForCurrentSelection()
                } else {
                    til.error = getString(result)
                }
            }
        }
        btnCancel.setOnClickListener { dialog.dismiss() }
        dialog.show()
    }

    private fun shareFiles(files: List<File>) {
        val pairs = ArrayList<Pair<File, Uri>>(files.size)
        for (file in files) {
            try {
                val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
                pairs.add(file to uri)
            } catch (_: IllegalArgumentException) {
                // Skip unshareable file
            }
        }
        if (pairs.isEmpty()) return
        val intent = if (pairs.size == 1) {
            val (singleFile, singleUri) = pairs.first()
            val mime = MimeTypeMap.getSingleton()
                .getMimeTypeFromExtension(singleFile.extension.lowercase(Locale.US)) ?: "*/*"
            Intent(Intent.ACTION_SEND).apply {
                type = mime
                putExtra(Intent.EXTRA_STREAM, singleUri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        } else {
            Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                type = "*/*"
                putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(pairs.map { it.second }))
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }
        try {
            startActivity(Intent.createChooser(intent, getString(R.string.action_share)))
        } catch (_: android.content.ActivityNotFoundException) {
            Toast.makeText(this, getString(R.string.media_share_unavailable), Toast.LENGTH_SHORT).show()
        }
    }

    private fun showPropertiesDialog(files: List<File>) {
        if (files.isEmpty()) return
        val sheet = FilePropertiesBottomSheet.newInstanceForLocalFiles(files)
        sheet.show(supportFragmentManager, FilePropertiesBottomSheet.TAG)
    }

    private fun resolveColorAttr(attrRes: Int): Int {
        val tv = android.util.TypedValue()
        theme.resolveAttribute(attrRes, tv, true)
        return tv.data
    }
}
