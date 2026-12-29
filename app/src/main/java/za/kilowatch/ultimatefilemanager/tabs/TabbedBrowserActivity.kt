package za.kilowatch.ultimatefilemanager.tabs

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.content.res.ColorStateList
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import za.kilowatch.ultimatefilemanager.ui.setAccessibleTooltip
import android.widget.PopupWindow
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.adapter.FragmentStateAdapter
import androidx.viewpager2.widget.ViewPager2
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import za.kilowatch.ultimatefilemanager.UfmApplication
import com.google.android.material.snackbar.Snackbar
import com.google.android.material.tabs.TabLayout
import com.google.android.material.tabs.TabLayoutMediator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.network.NetworkBrowserActivity
import za.kilowatch.ultimatefilemanager.network.NetworkBrowserFragment
import za.kilowatch.ultimatefilemanager.network.DlnaShareClient
import za.kilowatch.ultimatefilemanager.network.DropboxShareClient
import za.kilowatch.ultimatefilemanager.network.FtpShareClient
import za.kilowatch.ultimatefilemanager.network.GoogleDriveShareClient
import za.kilowatch.ultimatefilemanager.network.NetworkFile
import za.kilowatch.ultimatefilemanager.network.NetworkShare
import za.kilowatch.ultimatefilemanager.network.NetworkShareRepository
import za.kilowatch.ultimatefilemanager.network.NfsShareClient
import za.kilowatch.ultimatefilemanager.network.OnedriveShareClient
import za.kilowatch.ultimatefilemanager.network.OnlineStorageProvider
import za.kilowatch.ultimatefilemanager.network.OnlineStorageRepository
import za.kilowatch.ultimatefilemanager.network.PairingManager
import za.kilowatch.ultimatefilemanager.network.RCloneShareClient
import za.kilowatch.ultimatefilemanager.network.S3ShareClient
import za.kilowatch.ultimatefilemanager.network.ShareType
import za.kilowatch.ultimatefilemanager.network.SmbShareClient
import za.kilowatch.ultimatefilemanager.network.SshShareClient
import za.kilowatch.ultimatefilemanager.network.TvShareClient
import za.kilowatch.ultimatefilemanager.network.WebDavShareClient
import za.kilowatch.ultimatefilemanager.settings.ColorblindPalette
import za.kilowatch.ultimatefilemanager.settings.LocaleHelper
import za.kilowatch.ultimatefilemanager.settings.QuickTransferPreferenceManager
import za.kilowatch.ultimatefilemanager.settings.SettingsActivity
import za.kilowatch.ultimatefilemanager.storage.FileBrowserActivity
import za.kilowatch.ultimatefilemanager.storage.FileBrowserFragment
import za.kilowatch.ultimatefilemanager.storage.FileClipboard
import za.kilowatch.ultimatefilemanager.storage.MockUsbStorageManager
import za.kilowatch.ultimatefilemanager.storage.SafFile
import za.kilowatch.ultimatefilemanager.storage.SafTreeManager
import za.kilowatch.ultimatefilemanager.storage.StorageBrowserActivity
import za.kilowatch.ultimatefilemanager.storage.StorageItem
import za.kilowatch.ultimatefilemanager.storage.TwinWindowActivity
import za.kilowatch.ultimatefilemanager.storage.UsbEjectManager
import za.kilowatch.ultimatefilemanager.storage.VolumeEjectHost
import za.kilowatch.ultimatefilemanager.util.DeviceUtils
import za.kilowatch.ultimatefilemanager.util.TransferProgressDialogHelper
import za.kilowatch.ultimatefilemanager.util.TransferConflictHelper
import za.kilowatch.ultimatefilemanager.settings.ThemeHelper
import java.io.File
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.ensureActive

class TabbedBrowserActivity : AppCompatActivity(),
    FileBrowserFragment.FileOperationsListener,
    NetworkBrowserFragment.NetworkOperationsListener,
    VolumeEjectHost {

    companion object {
        const val EXTRA_INITIAL_PATH = "extra_initial_path"
        const val EXTRA_INITIAL_ROOT_PATH = "extra_initial_root_path"
        const val EXTRA_INITIAL_LABEL = "extra_initial_label"
        const val EXTRA_INITIAL_SHARE_ID = "extra_initial_share_id"
        const val EXTRA_INITIAL_STORAGE_TYPE = "extra_initial_storage_type"
        const val EXTRA_OPEN_NEW_TAB_DIALOG = "extra_open_new_tab_dialog"
    }

    private val tabs = mutableListOf<TabModel>()
    private var activeTabId: String? = null

    /**
     * The tab whose volume is mid-eject, captured by [ejectVolumeInTab] and consumed by
     * [navigateOutOfVolume]. Only ever one, because FR-10 forbids a second eject of the same
     * volume while the first is running.
     */
    private var ejectingTabId: String? = null

    private lateinit var tabAdapter: TabAdapter
    private lateinit var tabPagerAdapter: TabPagerAdapter
    private lateinit var tabTouchHelper: ItemTouchHelper
    private lateinit var tabGuideSpotlight: TabGuideSpotlightView
    private lateinit var tabGuideController: TabGuideController

    private var isSelectionModeActive = false
    private var isUserSwipingViewPager = false
    private var didReorderTabDuringDrag = false

    // Views
    private lateinit var recyclerTabs: RecyclerView
    private lateinit var viewPagerTabs: ViewPager2
    private lateinit var badgeStorageType: TextView
    private lateinit var btnBack: ImageView
    private lateinit var btnSearchToggle: ImageView
    private lateinit var btnViewToggle: ImageView
    private lateinit var btnSort: ImageView
    private lateinit var btnTwinWindow: ImageView
    private lateinit var btnOptionsToggle: ImageView
    private lateinit var layoutHeaderNormal: LinearLayout
    private lateinit var layoutHeaderSelection: LinearLayout
    private lateinit var btnCloseSelection: ImageView
    private lateinit var txtSelectionCount: TextView
    private lateinit var btnSelectAll: ImageView
    private lateinit var layoutSearchRow: LinearLayout
    private lateinit var edtSearch: EditText
    private lateinit var btnSearchClear: ImageView
    private lateinit var layoutBreadcrumbsScroll: HorizontalScrollView
    private lateinit var layoutBreadcrumbs: LinearLayout

    private var storageReceiver: BroadcastReceiver? = null

    private val storagePickerLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val data = result.data ?: return@registerForActivityResult
            val isNetwork = data.getBooleanExtra("is_network", false)
            val isSafCustom = data.getBooleanExtra("is_saf_custom", false)

            if (isNetwork) {
                val shareId = data.getStringExtra("share_id") ?: return@registerForActivityResult
                val label = data.getStringExtra(FileBrowserActivity.EXTRA_STORAGE_LABEL) ?: getString(R.string.network_shares_title)
                val share = NetworkShareRepository.getInstance(this).getById(shareId)
                val protocol = share?.type?.name ?: "SMB"
                val type = if (share?.type == ShareType.GOOGLE_DRIVE || share?.type == ShareType.ONEDRIVE || share?.type == ShareType.DROPBOX) {
                    StorageType.CLOUD
                } else {
                    StorageType.NETWORK
                }
                addNewTab(
                    type = type,
                    rootPath = share?.remotePath ?: "",
                    currentPath = share?.remotePath ?: "",
                    label = label,
                    shareId = shareId,
                    protocol = protocol,
                    isEditing = false
                )
            } else {
                val path = data.getStringExtra("result_selected_local_path")
                    ?: data.getStringExtra(FileBrowserActivity.EXTRA_MOUNT_PATH)
                    ?: return@registerForActivityResult
                val label = data.getStringExtra(FileBrowserActivity.EXTRA_STORAGE_LABEL) ?: getString(R.string.storage_internal)
                val isSaf = isSafCustom || SafTreeManager.isSafPath(path)
                val isUsb = path.contains("usb", ignoreCase = true) || label.contains("usb", ignoreCase = true)
                val protocol = if (isUsb) "USB" else if (isSaf) "SD" else "LOCAL"
                addNewTab(
                    type = if (isSaf) StorageType.SAF else StorageType.LOCAL,
                    rootPath = path,
                    currentPath = path,
                    label = label,
                    protocol = protocol,
                    isEditing = false
                )
            }
        }
    }

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(LocaleHelper.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        ThemeHelper.applyTheme(this)
        super.onCreate(savedInstanceState)

        // Mobile only — tabs are not enabled on TV
        if (DeviceUtils.isTvDevice(this)) {
            finish()
            return
        }

        setContentView(R.layout.activity_tabbed_browser)

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main)) { v, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.updatePadding(
                top = systemBars.top,
                bottom = systemBars.bottom,
                left = systemBars.left,
                right = systemBars.right
            )
            insets
        }

        initViews()
        setupTabRecycler()
        setupViewPager()
        setupBackNavigation()
        initSessionFromIntentOrSaved()
        registerMediaReceiver()

        tabGuideController = TabGuideController(
            activity = this,
            spotlightView = tabGuideSpotlight,
            recyclerTabs = recyclerTabs,
            viewPagerTabs = viewPagerTabs,
            tabsProvider = { tabs },
            activeTabIdProvider = { activeTabId }
        )

        val shouldOpenNewTabDialog = intent.getBooleanExtra(EXTRA_OPEN_NEW_TAB_DIALOG, false)
        recyclerTabs.post {
            val startedGuide = tabGuideController.maybeStartFirstRun(
                originalTabId = activeTabId,
                onFinished = if (shouldOpenNewTabDialog) {
                    {
                        if (tabs.size <= 1) {
                            showNewTabDialog()
                        }
                    }
                } else {
                    null
                }
            )
            if (!startedGuide && shouldOpenNewTabDialog) {
                showNewTabDialog()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        updatePasteFab()
        validateAndPruneStorageTabs()
    }

    override fun onPause() {
        super.onPause()
        recordCurrentLocation()
    }

    fun getTabsCount(): Int = tabs.size

    fun recordCurrentLocation() {
        if (tabs.size > 1) {
            TabSessionManager.saveSession(this, tabs, activeTabId ?: "")
            za.kilowatch.ultimatefilemanager.storage.LastLocationManager.recordTabbedBrowser(this)
        } else if (tabs.size == 1) {
            val tab = tabs[0]
            if (tab.storageType == StorageType.NETWORK || tab.storageType == StorageType.CLOUD) {
                za.kilowatch.ultimatefilemanager.storage.LastLocationManager.recordNetworkBrowser(
                    context = this,
                    shareId = tab.shareId ?: "",
                    currentPath = tab.currentPath,
                    storageLabel = tab.storageLabel,
                    isOnlineStorage = tab.storageType == StorageType.CLOUD
                )
            } else {
                val isSaf = SafTreeManager.isSafPath(tab.rootPath) || tab.storageType == StorageType.SAF
                za.kilowatch.ultimatefilemanager.storage.LastLocationManager.recordFileBrowser(
                    context = this,
                    mountPath = tab.rootPath,
                    currentPath = tab.currentPath,
                    storageLabel = tab.storageLabel,
                    storageId = "",
                    storageType = if (isSaf) "SAF" else "LOCAL",
                    isRemovable = false,
                    isRoot = false
                )
            }
        }
    }

    override fun onDestroy() {
        if (::tabGuideController.isInitialized) {
            tabGuideController.dismiss(markSeen = false)
        }
        if (::recyclerTabs.isInitialized) {
            recyclerTabs.adapter = null
        }
        super.onDestroy()
        storageReceiver?.let {
            try {
                unregisterReceiver(it)
            } catch (_: Exception) {}
        }
    }

    private fun initViews() {
        recyclerTabs = findViewById(R.id.recyclerTabs)
        viewPagerTabs = findViewById(R.id.viewPagerTabs)
        badgeStorageType = findViewById(R.id.badgeStorageType)
        btnBack = findViewById(R.id.btnBack)
        btnSearchToggle = findViewById(R.id.btnSearchToggle)
        btnViewToggle = findViewById(R.id.btnViewToggle)
        btnSort = findViewById(R.id.btnSort)
        btnTwinWindow = findViewById(R.id.btnTwinWindow)
        btnOptionsToggle = findViewById(R.id.btnOptionsToggle)
        layoutHeaderNormal = findViewById(R.id.layoutHeaderNormal)
        layoutHeaderSelection = findViewById(R.id.layoutHeaderSelection)
        btnCloseSelection = findViewById(R.id.btnCloseSelection)
        txtSelectionCount = findViewById(R.id.txtSelectionCount)
        btnSelectAll = findViewById(R.id.btnSelectAll)
        layoutSearchRow = findViewById(R.id.layoutSearchRow)
        edtSearch = findViewById(R.id.edtSearch)
        btnSearchClear = findViewById(R.id.btnSearchClear)
        layoutBreadcrumbsScroll = findViewById(R.id.layoutBreadcrumbsScroll)
        layoutBreadcrumbs = findViewById(R.id.layoutBreadcrumbs)
        tabGuideSpotlight = findViewById(R.id.tabGuideSpotlight)

        btnCloseSelection.setOnClickListener {
            val frag = getActiveFragment()
            if (frag is FileBrowserFragment) frag.exitSelectionMode()
            else if (frag is NetworkBrowserFragment) frag.exitSelectionMode()
        }

        btnSelectAll.setOnClickListener {
            val frag = getActiveFragment()
            if (frag is FileBrowserFragment) {
                if (frag.isAllSelected()) frag.deselectAll() else frag.selectAll()
            } else if (frag is NetworkBrowserFragment) {
                if (frag.isAllSelected()) frag.deselectAll() else frag.selectAll()
            }
        }

        // Top Back button: cancels active tab rename first, goes up a level if possible, else navigates back
        btnBack.setOnClickListener {
            if (tabAdapter.cancelAllEdits()) return@setOnClickListener
            val activeFrag = getActiveFragment()
            val handled = when (activeFrag) {
                is FileBrowserFragment -> activeFrag.handleBackPress()
                is NetworkBrowserFragment -> activeFrag.handleBackPress()
                else -> false
            }
            if (!handled) {
                onBackPressedDispatcher.onBackPressed()
            }
        }

        btnSearchToggle.setOnClickListener {
            if (layoutSearchRow.visibility == View.VISIBLE) {
                layoutSearchRow.visibility = View.GONE
                edtSearch.setText("")
                getActiveFragment()?.let { frag ->
                    if (frag is FileBrowserFragment) frag.search("")
                    else if (frag is NetworkBrowserFragment) frag.search("")
                }
            } else {
                layoutSearchRow.visibility = View.VISIBLE
                edtSearch.requestFocus()
            }
        }

        btnSearchClear.setOnClickListener {
            edtSearch.setText("")
        }

        edtSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                val query = s?.toString()?.trim() ?: ""
                btnSearchClear.visibility = if (query.isNotEmpty()) View.VISIBLE else View.GONE
                getActiveFragment()?.let { frag ->
                    if (frag is FileBrowserFragment) frag.search(query)
                    else if (frag is NetworkBrowserFragment) frag.search(query)
                }
            }
        })

        edtSearch.setOnEditorActionListener { _, actionId, event ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH ||
                (event != null && event.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN)
            ) {
                val query = edtSearch.text.toString().trim()
                getActiveFragment()?.let { frag ->
                    if (frag is FileBrowserFragment) frag.search(query)
                    else if (frag is NetworkBrowserFragment) frag.search(query)
                }
                true
            } else false
        }

        btnViewToggle.setOnClickListener {
            getActiveFragment()?.let { frag ->
                if (frag is FileBrowserFragment) frag.openViewModeDialog()
                else if (frag is NetworkBrowserFragment) frag.openViewModeDialog()
            }
        }

        btnSort.setOnClickListener {
            getActiveFragment()?.let { frag ->
                if (frag is FileBrowserFragment) frag.openSortFilterSheet()
                else if (frag is NetworkBrowserFragment) frag.openSortFilterSheet()
            }
        }

        btnTwinWindow.setOnClickListener {
            val activeTab = getActiveTab() ?: return@setOnClickListener
            val intent = Intent(this, TwinWindowActivity::class.java).apply {
                if (activeTab.storageType == StorageType.NETWORK || activeTab.storageType == StorageType.CLOUD) {
                    putExtra(TwinWindowActivity.EXTRA_TOP_SHARE_ID, activeTab.shareId)
                    putExtra(TwinWindowActivity.EXTRA_TOP_SHARE_PATH, activeTab.currentPath)
                } else {
                    putExtra(TwinWindowActivity.EXTRA_TOP_LOCAL_PATH, activeTab.rootPath)
                    putExtra(TwinWindowActivity.EXTRA_TOP_LOCAL_LABEL, activeTab.storageLabel)
                    putExtra(TwinWindowActivity.EXTRA_TOP_LOCAL_INITIAL_PATH, activeTab.currentPath)
                }
            }
            startActivity(intent)
        }

        btnOptionsToggle.setOnClickListener { showOptionsMenu(it) }
    }

    private fun setupBackNavigation() {
        // System back gesture / hardware back: returns directly to Main Menu, preserving open tabs
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (::tabGuideController.isInitialized && tabGuideController.onBackPressed()) {
                    return
                }
                if (tabAdapter.cancelAllEdits()) {
                    return
                }
                val activeFrag = getActiveFragment()
                if (activeFrag is FileBrowserFragment && activeFrag.isSelectionMode()) {
                    activeFrag.exitSelectionMode()
                    return
                }
                if (activeFrag is NetworkBrowserFragment && activeFrag.isSelectionMode()) {
                    activeFrag.exitSelectionMode()
                    return
                }
                if (layoutSearchRow.visibility == View.VISIBLE) {
                    layoutSearchRow.visibility = View.GONE
                    edtSearch.setText("")
                    if (activeFrag is FileBrowserFragment) activeFrag.search("")
                    else if (activeFrag is NetworkBrowserFragment) activeFrag.search("")
                    return
                }

                if (tabs.size <= 1) {
                    TabSessionManager.clearSession(this@TabbedBrowserActivity)
                    za.kilowatch.ultimatefilemanager.storage.LastLocationManager.recordStorageBrowser(this@TabbedBrowserActivity)
                } else {
                    TabSessionManager.saveSession(this@TabbedBrowserActivity, tabs, activeTabId ?: "")
                }
                val intent = Intent(this@TabbedBrowserActivity, StorageBrowserActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
                }
                startActivity(intent)
                finish()
            }
        })
    }

    private fun setupTabRecycler() {
        val touchCallback = object : ItemTouchHelper.SimpleCallback(
            ItemTouchHelper.LEFT or ItemTouchHelper.RIGHT,
            0
        ) {
            override fun onMove(
                recyclerView: RecyclerView,
                viewHolder: RecyclerView.ViewHolder,
                target: RecyclerView.ViewHolder
            ): Boolean {
                val fromPos = viewHolder.bindingAdapterPosition
                val toPos = target.bindingAdapterPosition

                if (viewHolder is TabAdapter.AddTabViewHolder || target is TabAdapter.AddTabViewHolder) {
                    return false
                }
                if (fromPos !in tabs.indices || toPos !in tabs.indices) {
                    return false
                }

                java.util.Collections.swap(tabs, fromPos, toPos)
                tabAdapter.notifyItemMoved(fromPos, toPos)
                didReorderTabDuringDrag = true
                return true
            }

            override fun canDropOver(
                recyclerView: RecyclerView,
                current: RecyclerView.ViewHolder,
                target: RecyclerView.ViewHolder
            ): Boolean {
                val targetPos = target.bindingAdapterPosition
                return targetPos in tabs.indices
            }

            override fun isLongPressDragEnabled(): Boolean = false

            override fun isItemViewSwipeEnabled(): Boolean = false

            override fun onSwiped(viewHolder: RecyclerView.ViewHolder, direction: Int) {}

            override fun onSelectedChanged(viewHolder: RecyclerView.ViewHolder?, actionState: Int) {
                super.onSelectedChanged(viewHolder, actionState)
                if (actionState == ItemTouchHelper.ACTION_STATE_DRAG && viewHolder != null) {
                    viewHolder.itemView.animate()
                        .scaleX(1.06f)
                        .scaleY(1.06f)
                        .alpha(0.95f)
                        .setDuration(120)
                        .start()
                    viewHolder.itemView.elevation = 12f
                }
            }

            override fun clearView(recyclerView: RecyclerView, viewHolder: RecyclerView.ViewHolder) {
                super.clearView(recyclerView, viewHolder)
                viewHolder.itemView.animate()
                    .scaleX(1f)
                    .scaleY(1f)
                    .alpha(1f)
                    .setDuration(120)
                    .start()
                viewHolder.itemView.elevation = 0f

                tabPagerAdapter.notifyDataSetChanged()
                val activePos = tabs.indexOfFirst { it.id == activeTabId }
                if (activePos >= 0) {
                    viewPagerTabs.setCurrentItem(activePos, false)
                }
                TabSessionManager.saveSession(this@TabbedBrowserActivity, tabs, activeTabId ?: "")
                if (didReorderTabDuringDrag) {
                    didReorderTabDuringDrag = false
                    if (::tabGuideController.isInitialized) {
                        tabGuideController.onLiveGesture(TabGuideStep.LONG_PRESS_REORDER)
                    }
                }
            }
        }

        tabTouchHelper = ItemTouchHelper(touchCallback)
        tabTouchHelper.attachToRecyclerView(recyclerTabs)

        tabAdapter = TabAdapter(
            tabs = tabs,
            activeTabId = activeTabId,
            onTabSelected = { tab, _ ->
                selectTab(tab)
            },
            onTabClose = { tab, pos ->
                closeTab(tab, pos)
            },
            onTabDuplicate = { tab, pos ->
                duplicateTab(tab, pos)
            },
            onTabRenamed = { tab, newName, _ ->
                tab.title = newName
                tab.isCustomName = true
                TabSessionManager.saveSession(this, tabs, activeTabId ?: "")
                if (::tabGuideController.isInitialized) {
                    tabGuideController.onLiveGesture(TabGuideStep.DOUBLE_TAP_RENAME)
                }
            },
            onAddTabClicked = {
                showNewTabDialog()
            },
            onStartDrag = { holder ->
                didReorderTabDuringDrag = false
                tabTouchHelper.startDrag(holder)
            },
            onTabEditStarted = {
                if (::tabGuideController.isInitialized) {
                    tabGuideController.onInlineRenameStarted()
                }
            }
        )

        recyclerTabs.layoutManager = LinearLayoutManager(this, RecyclerView.HORIZONTAL, false)
        recyclerTabs.itemAnimator = null
        recyclerTabs.adapter = tabAdapter
    }

    private fun setupViewPager() {
        tabPagerAdapter = TabPagerAdapter(this)
        viewPagerTabs.adapter = tabPagerAdapter
        viewPagerTabs.offscreenPageLimit = 2

        viewPagerTabs.registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
            override fun onPageScrollStateChanged(state: Int) {
                super.onPageScrollStateChanged(state)
                if (state == ViewPager2.SCROLL_STATE_DRAGGING) {
                    isUserSwipingViewPager = true
                } else if (state == ViewPager2.SCROLL_STATE_IDLE) {
                    isUserSwipingViewPager = false
                }
            }

            override fun onPageSelected(position: Int) {
                super.onPageSelected(position)
                tabAdapter.commitAllEdits()
                if (position in tabs.indices) {
                    val tab = tabs[position]
                    if (activeTabId != tab.id) {
                        val wasUserSwipe = isUserSwipingViewPager
                        if (layoutSearchRow.visibility == View.VISIBLE) {
                            layoutSearchRow.visibility = View.GONE
                            edtSearch.setText("")
                        }
                        activeTabId = tab.id
                        tabAdapter.setActiveTabId(tab.id, recyclerTabs)
                        recyclerTabs.smoothScrollToPosition(position)
                        updateBadgeAndBreadcrumbs(tab)
                        updatePasteFab()
                        TabSessionManager.saveSession(this@TabbedBrowserActivity, tabs, tab.id)
                        if (wasUserSwipe && ::tabGuideController.isInitialized) {
                            tabGuideController.onLiveGesture(TabGuideStep.SWIPE_HORIZONTAL_SWITCH)
                        }
                    }
                    syncActiveTabSelectionState()
                    updateSortBadgeForActiveTab()
                }
            }
        })
    }

    private fun initSessionFromIntentOrSaved() {
        val (savedTabs, savedActiveId) = TabSessionManager.loadSession(this)
        val (validSavedTabs, _) = TabSessionManager.validateAndPrune(this, savedTabs)

        val initialPath = intent.getStringExtra(EXTRA_INITIAL_PATH)
        // Resolve the true storage mount root: prefer the explicitly-passed EXTRA_INITIAL_ROOT_PATH;
        // if absent, derive it from the path so FileBrowserFragment.rootPath is always the
        // volume root (e.g. /storage/emulated/0) and not the current deep folder.
        val intentRoot = intent.getStringExtra(EXTRA_INITIAL_ROOT_PATH)
        val initialRoot = when {
            !intentRoot.isNullOrEmpty() -> intentRoot
            !initialPath.isNullOrEmpty() -> resolveStorageMountRoot(initialPath)
            else -> initialPath
        }
        val initialLabel = intent.getStringExtra(EXTRA_INITIAL_LABEL)
        val initialShareId = intent.getStringExtra(EXTRA_INITIAL_SHARE_ID)
        val initialTypeStr = intent.getStringExtra(EXTRA_INITIAL_STORAGE_TYPE)

        tabs.clear()

        if (validSavedTabs.isNotEmpty()) {
            tabs.addAll(validSavedTabs)

            if (initialPath != null && initialLabel != null) {
                val existing = if (!initialShareId.isNullOrEmpty()) {
                    tabs.firstOrNull { it.shareId == initialShareId }
                } else {
                    tabs.firstOrNull { it.rootPath == initialRoot || it.currentPath == initialPath }
                }
                if (existing != null) {
                    activeTabId = existing.id
                } else {
                    val type = try {
                        StorageType.valueOf(initialTypeStr ?: StorageType.LOCAL.name)
                    } catch (_: Exception) {
                        StorageType.LOCAL
                    }
                    val isUsb = initialPath.contains("usb", ignoreCase = true) || initialLabel.contains("usb", ignoreCase = true)
                    val protocol = if (isUsb) "USB" else if (type == StorageType.SAF) "SD" else if (type == StorageType.NETWORK) "SMB" else null
                    val resolvedRoot = initialRoot ?: initialPath
                    val resolvedLabel = resolveStorageRootLabel(type, resolvedRoot, initialLabel)
                    val resolvedTitle = resolveDisplayTitleForPath(type, resolvedRoot, resolvedLabel, initialPath)
                    val newTab = TabModel(
                        title = resolvedTitle,
                        isCustomName = false,
                        storageType = type,
                        rootPath = resolvedRoot,
                        currentPath = initialPath,
                        shareId = initialShareId,
                        protocol = protocol,
                        storageLabel = resolvedLabel
                    )
                    tabs.add(newTab)
                    activeTabId = newTab.id
                }
            } else {
                activeTabId = validSavedTabs.firstOrNull { it.id == savedActiveId }?.id ?: validSavedTabs.first().id
            }
        } else if (initialPath != null && initialLabel != null) {
            val type = try {
                StorageType.valueOf(initialTypeStr ?: StorageType.LOCAL.name)
            } catch (_: Exception) {
                StorageType.LOCAL
            }
            val isUsb = initialPath.contains("usb", ignoreCase = true) || initialLabel.contains("usb", ignoreCase = true)
            val protocol = if (isUsb) "USB" else if (type == StorageType.SAF) "SD" else if (type == StorageType.NETWORK) "SMB" else null
            val resolvedRoot = initialRoot ?: initialPath
            val resolvedLabel = resolveStorageRootLabel(type, resolvedRoot, initialLabel)
            val resolvedTitle = resolveDisplayTitleForPath(type, resolvedRoot, resolvedLabel, initialPath)
            val defaultTab = TabModel(
                title = resolvedTitle,
                isCustomName = false,
                storageType = type,
                rootPath = resolvedRoot,
                currentPath = initialPath,
                shareId = initialShareId,
                protocol = protocol,
                storageLabel = resolvedLabel
            )
            tabs.add(defaultTab)
            activeTabId = defaultTab.id
        } else {
            val defaultTab = TabSessionManager.createDefaultTab(this)
            tabs.add(defaultTab)
            activeTabId = defaultTab.id
        }

        tabAdapter.setActiveTabId(activeTabId ?: tabs.first().id)
        tabAdapter.notifyDataSetChanged()
        tabPagerAdapter.notifyDataSetChanged()

        val activeIndex = tabs.indexOfFirst { it.id == activeTabId }.coerceAtLeast(0)
        viewPagerTabs.setCurrentItem(activeIndex, false)
        recyclerTabs.scrollToPosition(activeIndex)
        updateBadgeAndBreadcrumbs(tabs[activeIndex])
        updatePasteFab()
        updateViewPagerSwipeEnabled()
        TabSessionManager.saveSession(this, tabs, activeTabId ?: "")
    }

    fun selectTab(tab: TabModel) {
        tabAdapter.commitAllEdits()
        activeTabId = tab.id
        val pos = tabs.indexOfFirst { it.id == tab.id }
        if (pos >= 0) {
            tabAdapter.setActiveTabId(tab.id, recyclerTabs)
            if (viewPagerTabs.currentItem != pos) {
                viewPagerTabs.setCurrentItem(pos, true)
            }
            recyclerTabs.smoothScrollToPosition(pos)
        }
        updateBadgeAndBreadcrumbs(tab)
        updatePasteFab()
        syncActiveTabSelectionState()
        updateSortBadgeForActiveTab()
        TabSessionManager.saveSession(this, tabs, tab.id)
    }

    private var observedSortBadgeFragment: NetworkBrowserFragment? = null

    private fun updateSortBadgeForActiveTab() {
        val frag = getActiveFragment()
        if (observedSortBadgeFragment !== frag) {
            observedSortBadgeFragment?.onSortBadgeChanged = null
            observedSortBadgeFragment = null
        }
        val hasOverride = when (frag) {
            is NetworkBrowserFragment -> {
                observedSortBadgeFragment = frag
                frag.onSortBadgeChanged = { overrideActive ->
                    if (getActiveFragment() === frag) {
                        applyTabbedSortBadgeTint(overrideActive)
                    }
                }
                frag.hasActiveFolderSortOverride
            }
            else -> false
        }
        applyTabbedSortBadgeTint(hasOverride)
    }

    private fun applyTabbedSortBadgeTint(hasOverride: Boolean) {
        if (!::btnSort.isInitialized) return
        val isTv = za.kilowatch.ultimatefilemanager.util.DeviceUtils.isTvDevice(this)
        val color = if (hasOverride) {
            if (isTv) za.kilowatch.ultimatefilemanager.settings.ColorblindPalette.focusFill(this) else getColor(R.color.ufm_primary)
        } else {
            getColor(if (isTv) R.color.tv_text_primary else R.color.mobile_icon_tint)
        }
        btnSort.imageTintList = android.content.res.ColorStateList.valueOf(color)
    }

    private fun resolveStorageRootLabel(storageType: StorageType, rootPath: String, storageLabel: String): String {
        if (storageType == StorageType.LOCAL && (storageLabel.isBlank() || storageLabel == "0") && TabModel.isInternalStorageRootPath(rootPath)) {
            return getString(R.string.storage_internal)
        }
        return if (storageType == StorageType.LOCAL) {
            storageLabel.ifBlank { getString(R.string.storage_internal) }
        } else {
            storageLabel
        }
    }

    private fun resolveDisplayTitleForPath(
        storageType: StorageType,
        rootPath: String,
        storageLabel: String,
        path: String
    ): String {
        val normPath = path.trimEnd('/')
        val normRoot = rootPath.trimEnd('/')
        val resolvedRootLabel = resolveStorageRootLabel(storageType, rootPath, storageLabel)
        if (normPath.isEmpty() || normPath == normRoot || (storageType == StorageType.LOCAL && rootPath != "/" && TabModel.isInternalStorageRootPath(normPath))) {
            return resolvedRootLabel
        }
        val folderName = normPath.substringAfterLast('/')
        return folderName.ifEmpty { resolvedRootLabel }
    }

    private fun updateBadgeAndBreadcrumbs(tab: TabModel) {
        val accentColor = tab.getAccentColor()
        badgeStorageType.text = when (tab.storageType) {
            StorageType.LOCAL -> "LOCAL"
            StorageType.SAF -> "SAF"
            StorageType.NETWORK -> (tab.protocol ?: "NETWORK").uppercase()
            StorageType.CLOUD -> (tab.protocol ?: "CLOUD").uppercase()
        }
        badgeStorageType.setTextColor(TabModel.resolveReadableAccentColor(this, accentColor))
        updateBreadcrumbs(tab)
    }

    private fun onTabDirectoryChanged(tab: TabModel, newPath: String) {
        tab.currentPath = newPath
        if (!tab.isCustomName && !tab.isEditing) {
            tab.title = resolveDisplayTitleForPath(tab.storageType, tab.rootPath, tab.storageLabel, newPath)
            val pos = tabs.indexOf(tab)
            if (pos >= 0) {
                if (recyclerTabs.isComputingLayout) {
                    recyclerTabs.post {
                        if (pos < tabs.size) tabAdapter.notifyItemChanged(pos)
                    }
                } else {
                    tabAdapter.notifyItemChanged(pos)
                }
            }
        }
        if (tab.id == activeTabId) {
            updateBreadcrumbs(tab)
            updatePasteFab()
            updateSortBadgeForActiveTab()
        }
        TabSessionManager.saveSession(this, tabs, activeTabId ?: "")
    }

    fun addNewTab(
        type: StorageType,
        rootPath: String,
        currentPath: String,
        label: String,
        shareId: String? = null,
        protocol: String? = null,
        isEditing: Boolean = false
    ) {
        val resolvedLabel = resolveStorageRootLabel(type, rootPath, label)
        val initialTitle = resolveDisplayTitleForPath(type, rootPath, resolvedLabel, currentPath)
        val resolvedProtocol = protocol ?: when (type) {
            StorageType.LOCAL -> if (rootPath.contains("usb", ignoreCase = true) || label.contains("usb", ignoreCase = true)) "USB" else "LOCAL"
            StorageType.SAF -> if (rootPath.contains("usb", ignoreCase = true) || label.contains("usb", ignoreCase = true)) "USB" else "SD"
            StorageType.NETWORK -> "SMB"
            StorageType.CLOUD -> "CLOUD"
        }

        val newTab = TabModel(
            title = initialTitle,
            isCustomName = false,
            storageType = type,
            rootPath = rootPath,
            currentPath = currentPath,
            shareId = shareId,
            protocol = resolvedProtocol,
            storageLabel = resolvedLabel,
            isEditing = isEditing
        )

        tabs.add(newTab)
        val newIndex = tabs.size - 1
        tabAdapter.notifyDataSetChanged()
        tabPagerAdapter.notifyDataSetChanged()

        selectTab(newTab)
        updateViewPagerSwipeEnabled()
        if (::tabGuideController.isInitialized) {
            tabGuideController.onLiveGesture(TabGuideStep.ADD_TAB)
            tabGuideController.onTabsChanged()
        }
    }

    fun showNewTabDialog(onDismissed: (() -> Unit)? = null) {
        val activeTab = getActiveTab()
        val currentPathDisplay = activeTab?.currentPath ?: getString(R.string.storage_internal)

        val dialogView = LayoutInflater.from(this).inflate(R.layout.dialog_new_tab_location, null)
        val txtPath = dialogView.findViewById<TextView>(R.id.txtThisLocationPath)
        val cardThisLocation = dialogView.findViewById<View>(R.id.cardThisLocation)
        val cardOtherStorage = dialogView.findViewById<View>(R.id.cardOtherStorage)
        val btnCancel = dialogView.findViewById<MaterialButton>(R.id.btnCancel)

        txtPath.text = currentPathDisplay

        val dialog = MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(dialogView)
            .create()

        cardThisLocation.setOnClickListener {
            dialog.dismiss()
            if (activeTab != null) {
                addNewTab(
                    type = activeTab.storageType,
                    rootPath = activeTab.rootPath,
                    currentPath = activeTab.currentPath,
                    label = activeTab.storageLabel,
                    shareId = activeTab.shareId,
                    protocol = activeTab.protocol,
                    isEditing = false
                )
            } else {
                val internalPath = android.os.Environment.getExternalStorageDirectory().absolutePath
                addNewTab(
                    type = StorageType.LOCAL,
                    rootPath = internalPath,
                    currentPath = internalPath,
                    label = getString(R.string.storage_internal),
                    protocol = "LOCAL",
                    isEditing = false
                )
            }
        }

        cardOtherStorage.setOnClickListener {
            dialog.dismiss()
            val intent = Intent(this, StorageBrowserActivity::class.java).apply {
                putExtra(FileBrowserActivity.EXTRA_PICKER_MODE, true)
                putExtra(StorageBrowserActivity.EXTRA_DRIVE_PICKER, true)
            }
            storagePickerLauncher.launch(intent)
        }

        btnCancel.setOnClickListener {
            dialog.dismiss()
        }

        if (onDismissed != null) {
            dialog.setOnDismissListener { onDismissed() }
        }

        dialog.show()
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
    }

    private fun closeTab(tab: TabModel, position: Int) {
        if (::tabGuideController.isInitialized && tabGuideController.shouldProtectLastTabOnClose(tabs.size)) {
            tabGuideController.onLiveGesture(TabGuideStep.SWIPE_UP_CLOSE)
            return
        }
        if (tabs.size > 1) {
            val wasActive = tab.id == activeTabId
            tabs.removeAt(position)
            tabAdapter.notifyDataSetChanged()
            tabPagerAdapter.notifyDataSetChanged()

            if (wasActive) {
                val nextPos = (position.coerceAtMost(tabs.size - 1)).coerceAtLeast(0)
                val nextTab = tabs[nextPos]
                activeTabId = nextTab.id
                tabAdapter.setActiveTabId(nextTab.id, recyclerTabs)
                viewPagerTabs.setCurrentItem(nextPos, true)
                updateBadgeAndBreadcrumbs(nextTab)
            }
            updateViewPagerSwipeEnabled()
            TabSessionManager.saveSession(this, tabs, activeTabId ?: "")
            if (::tabGuideController.isInitialized) {
                tabGuideController.onLiveGesture(TabGuideStep.SWIPE_UP_CLOSE)
                tabGuideController.onTabsChanged()
            }
        } else {
            // Closing last remaining tab: exit tabbed session and keep open at that location in single browser mode
            closeLastTabAndKeepOpenAtLocation(tab)
        }
    }

    private fun duplicateTab(sourceTab: TabModel, position: Int) {
        // Source tab must strictly keep its exact title and remain custom
        sourceTab.isCustomName = true

        val allTitles = tabs.map { it.title }
        val newTitle = generateDuplicateTabName(sourceTab.title, allTitles)

        val duplicatedTab = TabModel(
            title = newTitle,
            isCustomName = true,
            storageType = sourceTab.storageType,
            rootPath = sourceTab.rootPath,
            currentPath = sourceTab.currentPath,
            shareId = sourceTab.shareId,
            protocol = sourceTab.protocol,
            storageLabel = sourceTab.storageLabel,
            isEditing = false
        )

        val sourceIndex = tabs.indexOfFirst { it.id == sourceTab.id }.let { if (it >= 0) it else position }
        val insertPos = (sourceIndex + 1).coerceAtMost(tabs.size)
        tabs.add(insertPos, duplicatedTab)

        tabAdapter.notifyDataSetChanged()
        tabPagerAdapter.notifyDataSetChanged()

        selectTab(duplicatedTab)
        updateViewPagerSwipeEnabled()
        recyclerTabs.post {
            recyclerTabs.smoothScrollToPosition(insertPos)
        }

        val msg = getString(R.string.tab_duplicated, newTitle)
        Snackbar.make(findViewById(R.id.main), msg, Snackbar.LENGTH_SHORT).show()
        if (::tabGuideController.isInitialized) {
            tabGuideController.onLiveGesture(TabGuideStep.SWIPE_DOWN_DUPLICATE)
            tabGuideController.onTabsChanged()
        }
    }

    private fun generateDuplicateTabName(sourceTitle: String, allTabTitles: List<String>): String {
        val regex = Regex("""^(.*?)\s*\((\d+)\)$""")
        val match = regex.find(sourceTitle)
        val baseName = if (match != null) {
            match.groupValues[1].trim()
        } else {
            sourceTitle.trim()
        }

        var nextIndex = 1
        var candidate = "$baseName ($nextIndex)"
        while (allTabTitles.contains(candidate)) {
            nextIndex++
            candidate = "$baseName ($nextIndex)"
        }
        return candidate
    }

    private fun closeLastTabAndKeepOpenAtLocation(lastTab: TabModel) {
        TabSessionManager.clearSession(this)
        if (lastTab.storageType == StorageType.NETWORK || lastTab.storageType == StorageType.CLOUD) {
            val intent = Intent(this, NetworkBrowserActivity::class.java).apply {
                putExtra(NetworkBrowserActivity.EXTRA_SHARE_ID, lastTab.shareId)
                putExtra(NetworkBrowserActivity.EXTRA_INITIAL_PATH, lastTab.currentPath)
                putExtra(NetworkBrowserActivity.EXTRA_STORAGE_LABEL, lastTab.storageLabel)
            }
            startActivity(intent)
        } else {
            val intent = Intent(this, FileBrowserActivity::class.java).apply {
                putExtra(FileBrowserActivity.EXTRA_MOUNT_PATH, lastTab.rootPath)
                putExtra(FileBrowserActivity.EXTRA_INITIAL_PATH, lastTab.currentPath)
                putExtra(FileBrowserActivity.EXTRA_STORAGE_LABEL, lastTab.storageLabel)
                val isSaf = SafTreeManager.isSafPath(lastTab.rootPath) || lastTab.storageType == StorageType.SAF
                putExtra(FileBrowserActivity.EXTRA_STORAGE_TYPE, if (isSaf) "SAF" else "LOCAL")
            }
            startActivity(intent)
        }
        finish()
    }

    /**
     * Resolves the storage mount root for a given file-system path so that
     * [TabModel.rootPath] always holds the volume root and not a deep subfolder.
     *
     * Priority:
     * 1. SAF paths are returned as-is (they already encode the root).
     * 2. Paths inside /storage/emulated/0 (or /sdcard) → internal storage root.
     * 3. Paths inside an SD card / USB volume detected via [StorageManager] → that volume root.
     * 4. Fallback: [android.os.Environment.getExternalStorageDirectory].
     */
    private fun resolveStorageMountRoot(path: String): String {
        if (za.kilowatch.ultimatefilemanager.storage.SafTreeManager.isSafPath(path)) return path
        if (path == "/" || za.kilowatch.ultimatefilemanager.storage.RootShellWrapper.isRootPath(path)) return "/"

        val internalRoot = android.os.Environment.getExternalStorageDirectory().absolutePath
        val normalised = path.trimEnd('/')

        // Internal primary storage
        if (normalised.startsWith(internalRoot)) return internalRoot
        if (normalised.startsWith("/sdcard")) return "/sdcard"

        // Check mounted volumes (SD cards, USB OTG, etc.)
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.N) {
            try {
                val sm = getSystemService(android.os.storage.StorageManager::class.java)
                val volumes = sm?.storageVolumes ?: emptyList()
                for (vol in volumes) {
                    val state = vol.state
                    if (state != android.os.Environment.MEDIA_MOUNTED &&
                        state != android.os.Environment.MEDIA_MOUNTED_READ_ONLY) continue
                    try {
                        val volPath = (vol.javaClass.getMethod("getPath").invoke(vol) as? String)
                            ?.trimEnd('/') ?: continue
                        if (normalised.startsWith(volPath)) return volPath
                    } catch (_: Throwable) {}
                }
            } catch (_: Throwable) {}
        }

        return internalRoot
    }

    private fun updateBreadcrumbs(tab: TabModel) {
        layoutBreadcrumbs.removeAllViews()
        val inflater = LayoutInflater.from(this)

        val homeLabel = getString(R.string.home)
        val rootLabel = resolveStorageRootLabel(tab.storageType, tab.rootPath, tab.storageLabel)
        val list = mutableListOf<Pair<String, String>>()
        list.add(Pair(homeLabel, ""))
        list.add(Pair(rootLabel, tab.rootPath))

        val normCurrent = tab.currentPath.trimEnd('/')
        val normRoot = tab.rootPath.trimEnd('/')
        if (normCurrent != normRoot) {
            val relative = if (normRoot.isEmpty()) {
                normCurrent.trimStart('/')
            } else if (normCurrent.startsWith(normRoot)) {
                normCurrent.removePrefix(normRoot).trimStart('/')
            } else {
                normCurrent.trimStart('/')
            }
            if (relative.isNotEmpty()) {
                val parts = relative.split('/')
                val isRootMount = tab.rootPath == "/"
                var accum = if (isRootMount) "" else normRoot
                for (part in parts) {
                    if (part.isNotEmpty()) {
                        accum = if (accum.isEmpty()) {
                            if (isRootMount) "/$part" else part
                        } else {
                            "$accum/$part"
                        }
                        list.add(Pair(part, accum))
                    }
                }
            }
        }

        for (i in list.indices) {
            val item = list[i]
            val view = if (i == 0) {
                inflater.inflate(R.layout.item_breadcrumb_home, layoutBreadcrumbs, false).apply {
                    setOnClickListener {
                        val intent = Intent(this@TabbedBrowserActivity, StorageBrowserActivity::class.java).apply {
                            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
                        }
                        startActivity(intent)
                    }
                }
            } else {
                inflater.inflate(R.layout.item_breadcrumb_text, layoutBreadcrumbs, false).apply {
                    findViewById<TextView>(R.id.txtBreadcrumbName).apply {
                        text = item.first
                    }
                    if (i == list.lastIndex) {
                        findViewById<TextView>(R.id.txtBreadcrumbName).setTextColor(
                            TabModel.resolveReadableAccentColor(this@TabbedBrowserActivity, tab.getAccentColor())
                        )
                        isClickable = false
                        isFocusable = false
                    } else {
                        setOnClickListener {
                            val frag = getActiveFragment()
                            if (frag is FileBrowserFragment) {
                                frag.navigateTo(File(item.second))
                            } else if (frag is NetworkBrowserFragment) {
                                frag.navigateTo(item.second)
                            }
                        }
                    }
                }
            }
            layoutBreadcrumbs.addView(view)

            if (i < list.lastIndex) {
                val sep = inflater.inflate(R.layout.item_breadcrumb_separator, layoutBreadcrumbs, false)
                layoutBreadcrumbs.addView(sep)
            }
        }

        layoutBreadcrumbsScroll.post {
            layoutBreadcrumbsScroll.fullScroll(HorizontalScrollView.FOCUS_RIGHT)
        }
    }

    private fun updatePasteFab() {
        val frag = getActiveFragment()
        if (frag is FileBrowserFragment) {
            frag.updatePasteFab()
        } else if (frag is NetworkBrowserFragment) {
            frag.updatePasteFab()
        }
    }

    private fun handleCopyOrCut(selected: List<File>, isMove: Boolean) {
        if (selected.isEmpty()) return
        val activeTab = getActiveTab()
        if (QuickTransferPreferenceManager.isEnabled(this)) {
            val otherTabs = tabs.filter { it.id != activeTab?.id }
            if (otherTabs.size == 1) {
                performQuickTransferToTab(selectedLocal = selected, selectedRemote = null, isMove = isMove, targetTab = otherTabs.first())
                return
            } else if (otherTabs.size > 1) {
                showQuickTransferTabPickerDialog(selectedLocal = selected, selectedRemote = null, isMove = isMove, candidateTabs = otherTabs)
                return
            }
        }
        val op = if (isMove) FileClipboard.Operation.MOVE else FileClipboard.Operation.COPY
        val currentPath = activeTab?.currentPath ?: ""
        val recentSlot = FileClipboard.getRecentSlot()

        if (recentSlot == null) {
            FileClipboard.pushLocalSlot(selected, op, currentPath)
            Snackbar.make(findViewById(R.id.main), getString(if (isMove) R.string.clipboard_cut else R.string.clipboard_copied, selected.size), Snackbar.LENGTH_SHORT).show()
            updatePasteFab()
        } else {
            val dialogView = layoutInflater.inflate(R.layout.dialog_clipboard_add_or_new, null)
            val txtSubtitle = dialogView.findViewById<TextView>(R.id.txtAddOrNewSubtitle)
            val recyclerSlots = dialogView.findViewById<RecyclerView>(R.id.recyclerExistingSlots)
            val btnNewSlot = dialogView.findViewById<MaterialButton>(R.id.btnNewSlot)
            val btnCancel = dialogView.findViewById<MaterialButton>(R.id.btnCancelAddOrNew)

            txtSubtitle.text = getString(R.string.clipboard_slots_title, FileClipboard.slots.size, FileClipboard.totalItemCount())

            val dialog = BottomSheetDialog(this).apply {
                setContentView(dialogView)
            }

            recyclerSlots.layoutManager = LinearLayoutManager(this)
            class SlotChoiceViewHolder(val v: View) : RecyclerView.ViewHolder(v) {
                val txtLabel: TextView = v.findViewById(R.id.txtSlotLabel)
                val txtSummary: TextView = v.findViewById(R.id.txtSlotSummary)
                val card: View = v.findViewById(R.id.cardSlotChoice)
            }

            val slotsList = FileClipboard.slots
            recyclerSlots.adapter = object : RecyclerView.Adapter<SlotChoiceViewHolder>() {
                override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): SlotChoiceViewHolder {
                    val view = layoutInflater.inflate(R.layout.item_clipboard_slot_choice, parent, false)
                    return SlotChoiceViewHolder(view)
                }

                override fun getItemCount(): Int = slotsList.size

                override fun onBindViewHolder(holder: SlotChoiceViewHolder, position: Int) {
                    val slot = slotsList.getOrNull(position) ?: return
                    holder.txtLabel.text = slot.label
                    val fileSummary = slot.items.take(3).joinToString(", ") { it.name }
                    holder.txtSummary.text = "${slot.totalCount} item(s) • $fileSummary"

                    holder.card.setOnClickListener {
                        dialog.dismiss()
                        FileClipboard.addLocalToSlot(slot.id, selected, op)
                        Snackbar.make(findViewById(R.id.main), getString(if (isMove) R.string.clipboard_cut else R.string.clipboard_copied, selected.size), Snackbar.LENGTH_SHORT).show()
                        updatePasteFab()
                    }
                }
            }

            btnNewSlot.setOnClickListener {
                dialog.dismiss()
                if (FileClipboard.isFull) {
                    Toast.makeText(this, R.string.clipboard_full_paste_first, Toast.LENGTH_SHORT).show()
                } else {
                    FileClipboard.pushLocalSlot(selected, op, currentPath)
                    if (FileClipboard.slots.size == 9) {
                        Toast.makeText(this, R.string.clipboard_warning_one_slot_left, Toast.LENGTH_SHORT).show()
                    }
                    Snackbar.make(findViewById(R.id.main), getString(R.string.clipboard_slot_created, selected.size, FileClipboard.slots.size), Snackbar.LENGTH_SHORT).show()
                    updatePasteFab()
                }
            }

            btnCancel.setOnClickListener {
                dialog.dismiss()
            }

            dialog.show()
        }
    }

    private fun handleNetworkCopyOrCut(selected: List<NetworkFile>, isMove: Boolean, share: NetworkShare) {
        if (selected.isEmpty()) return
        val activeTab = getActiveTab()
        if (QuickTransferPreferenceManager.isEnabled(this)) {
            val otherTabs = tabs.filter { it.id != activeTab?.id }
            if (otherTabs.size == 1) {
                performQuickTransferToTab(selectedLocal = null, selectedRemote = selected, isMove = isMove, targetTab = otherTabs.first(), share = share)
                return
            } else if (otherTabs.size > 1) {
                showQuickTransferTabPickerDialog(selectedLocal = null, selectedRemote = selected, isMove = isMove, candidateTabs = otherTabs, share = share)
                return
            }
        }
        val op = if (isMove) FileClipboard.Operation.MOVE else FileClipboard.Operation.COPY
        val currentPath = activeTab?.currentPath ?: ""
        val effectiveRemotePath = when {
            share.remotePath.isNotBlank() -> share.remotePath
            currentPath.isNotBlank() -> currentPath
            else -> ""
        }
        val recentSlot = FileClipboard.getRecentSlot()

        if (recentSlot == null) {
            FileClipboard.pushRemoteSlot(selected, op, share.id, effectiveRemotePath, customLabel = share.name)
            Snackbar.make(findViewById(R.id.main), getString(if (isMove) R.string.clipboard_cut else R.string.clipboard_copied, selected.size), Snackbar.LENGTH_SHORT).show()
            updatePasteFab()
        } else {
            val dialogView = layoutInflater.inflate(R.layout.dialog_clipboard_add_or_new, null)
            val txtSubtitle = dialogView.findViewById<TextView>(R.id.txtAddOrNewSubtitle)
            val recyclerSlots = dialogView.findViewById<RecyclerView>(R.id.recyclerExistingSlots)
            val btnNewSlot = dialogView.findViewById<MaterialButton>(R.id.btnNewSlot)
            val btnCancel = dialogView.findViewById<MaterialButton>(R.id.btnCancelAddOrNew)

            txtSubtitle.text = getString(R.string.clipboard_slots_title, FileClipboard.slots.size, FileClipboard.totalItemCount())

            val dialog = BottomSheetDialog(this).apply {
                setContentView(dialogView)
            }

            recyclerSlots.layoutManager = LinearLayoutManager(this)
            class SlotChoiceViewHolder(val v: View) : RecyclerView.ViewHolder(v) {
                val txtLabel: TextView = v.findViewById(R.id.txtSlotLabel)
                val txtSummary: TextView = v.findViewById(R.id.txtSlotSummary)
                val card: View = v.findViewById(R.id.cardSlotChoice)
            }

            val slotsList = FileClipboard.slots
            recyclerSlots.adapter = object : RecyclerView.Adapter<SlotChoiceViewHolder>() {
                override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): SlotChoiceViewHolder {
                    val view = layoutInflater.inflate(R.layout.item_clipboard_slot_choice, parent, false)
                    return SlotChoiceViewHolder(view)
                }

                override fun getItemCount(): Int = slotsList.size

                override fun onBindViewHolder(holder: SlotChoiceViewHolder, position: Int) {
                    val slot = slotsList.getOrNull(position) ?: return
                    holder.txtLabel.text = slot.label
                    val fileSummary = slot.items.take(3).joinToString(", ") { it.name }
                    holder.txtSummary.text = "${slot.totalCount} item(s) • $fileSummary"

                    holder.card.setOnClickListener {
                        dialog.dismiss()
                        FileClipboard.addRemoteToSlot(slot.id, selected, op, share.id, effectiveRemotePath)
                        Snackbar.make(findViewById(R.id.main), getString(if (isMove) R.string.clipboard_cut else R.string.clipboard_copied, selected.size), Snackbar.LENGTH_SHORT).show()
                        updatePasteFab()
                    }
                }
            }

            btnNewSlot.setOnClickListener {
                dialog.dismiss()
                if (FileClipboard.isFull) {
                    Toast.makeText(this, R.string.clipboard_full_paste_first, Toast.LENGTH_SHORT).show()
                } else {
                    FileClipboard.pushRemoteSlot(selected, op, share.id, effectiveRemotePath, customLabel = share.name)
                    if (FileClipboard.slots.size == 9) {
                        Toast.makeText(this, R.string.clipboard_warning_one_slot_left, Toast.LENGTH_SHORT).show()
                    }
                    Snackbar.make(findViewById(R.id.main), getString(R.string.clipboard_slot_created, selected.size, FileClipboard.slots.size), Snackbar.LENGTH_SHORT).show()
                    updatePasteFab()
                }
            }

            btnCancel.setOnClickListener {
                dialog.dismiss()
            }

            dialog.show()
        }
    }

    private fun performQuickTransferToTab(
        selectedLocal: List<File>?,
        selectedRemote: List<NetworkFile>?,
        isMove: Boolean,
        targetTab: TabModel,
        share: NetworkShare? = null
    ) {
        val activeFrag = getActiveFragment()
        if (activeFrag is FileBrowserFragment) {
            activeFrag.exitSelectionMode()
        } else if (activeFrag is NetworkBrowserFragment) {
            activeFrag.exitSelectionMode()
        }

        val op = if (isMove) FileClipboard.Operation.MOVE else FileClipboard.Operation.COPY
        val activeTab = getActiveTab()
        val currentPath = activeTab?.currentPath ?: ""

        if (!selectedLocal.isNullOrEmpty()) {
            FileClipboard.pushLocalSlot(selectedLocal, op, currentPath)
            val pushedSlotId = FileClipboard.slots.lastOrNull()?.id
            performPasteSlots(targetSlotId = pushedSlotId, overrideTargetTab = targetTab)
        } else if (!selectedRemote.isNullOrEmpty() && share != null) {
            val effectiveRemotePath = when {
                share.remotePath.isNotBlank() -> share.remotePath
                currentPath.isNotBlank() -> currentPath
                else -> ""
            }
            FileClipboard.pushRemoteSlot(selectedRemote, op, share.id, effectiveRemotePath, customLabel = share.name)
            val pushedSlotId = FileClipboard.slots.lastOrNull()?.id
            performPasteSlots(targetSlotId = pushedSlotId, overrideTargetTab = targetTab)
        }
    }

    private fun showQuickTransferTabPickerDialog(
        selectedLocal: List<File>?,
        selectedRemote: List<NetworkFile>?,
        isMove: Boolean,
        candidateTabs: List<TabModel>,
        share: NetworkShare? = null
    ) {
        val count = selectedLocal?.size ?: selectedRemote?.size ?: 0
        val dialogView = layoutInflater.inflate(R.layout.dialog_clipboard_add_or_new, null)
        val txtTitle = dialogView.findViewById<TextView>(R.id.txtAddOrNewTitle)
        val txtSubtitle = dialogView.findViewById<TextView>(R.id.txtAddOrNewSubtitle)
        val recycler = dialogView.findViewById<RecyclerView>(R.id.recyclerExistingSlots)
        val btnNewSlot = dialogView.findViewById<MaterialButton>(R.id.btnNewSlot)
        val btnCancel = dialogView.findViewById<MaterialButton>(R.id.btnCancelAddOrNew)

        txtTitle.text = getString(R.string.transfer_to_tab_title)
        txtSubtitle.text = getString(R.string.transfer_to_tab_prompt, count)
        btnNewSlot.visibility = View.GONE

        val dialog = BottomSheetDialog(this).apply {
            setContentView(dialogView)
        }

        btnCancel.setOnClickListener { dialog.dismiss() }

        recycler.layoutManager = LinearLayoutManager(this)
        class TabChoiceViewHolder(val v: View) : RecyclerView.ViewHolder(v) {
            val imgIcon: ImageView? = v.findViewById(R.id.imgSlotChoiceIcon)
            val txtLabel: TextView = v.findViewById(R.id.txtSlotLabel)
            val txtSummary: TextView = v.findViewById(R.id.txtSlotSummary)
            val card: View = v.findViewById(R.id.cardSlotChoice)
        }

        recycler.adapter = object : RecyclerView.Adapter<TabChoiceViewHolder>() {
            override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): TabChoiceViewHolder {
                val v = layoutInflater.inflate(R.layout.item_clipboard_slot_choice, parent, false)
                return TabChoiceViewHolder(v)
            }

            override fun getItemCount(): Int = candidateTabs.size

            override fun onBindViewHolder(holder: TabChoiceViewHolder, position: Int) {
                val tab = candidateTabs[position]
                holder.txtLabel.text = tab.title
                holder.txtSummary.text = tab.currentPath
                holder.imgIcon?.setImageResource(tab.getIconRes())
                holder.imgIcon?.imageTintList = ColorStateList.valueOf(tab.getAccentColor())

                holder.card.setOnClickListener {
                    dialog.dismiss()
                    performQuickTransferToTab(selectedLocal, selectedRemote, isMove, tab, share)
                }
            }
        }

        dialog.show()
    }

    private fun resolveShare(shareId: String?, remotePath: String = "", filePath: String = ""): NetworkShare? {
        if (shareId.isNullOrEmpty()) return null
        var fromRepo = NetworkShareRepository.getInstance(this).getById(shareId)
        if (fromRepo != null) {
            if (fromRepo.type == ShareType.SMB && fromRepo.isServerMode) {
                val shareName = when {
                    fromRepo.remotePath.isNotBlank() -> fromRepo.remotePath.trimStart('/').substringBefore('/')
                    remotePath.isNotBlank() -> remotePath.trimStart('/').substringBefore('/')
                    filePath.isNotBlank() && filePath.trimStart('/').contains('/') -> filePath.trimStart('/').substringBefore('/')
                    else -> ""
                }
                if (shareName.isNotEmpty()) {
                    fromRepo = fromRepo.copy(remotePath = "/$shareName")
                }
            }
            return fromRepo
        }
        val online = OnlineStorageRepository.getInstance(this).getById(shareId)
        if (online != null) {
            return online.toNetworkShare()
        }
        return PairingManager.getInstance(this).getPairedDevice(shareId)?.let { dev ->
            NetworkShare(id = dev.deviceId, name = dev.name, type = ShareType.TV, host = dev.lastIp, port = dev.lastPort, readOnly = false)
        }
    }

    private suspend fun listRemoteFiles(share: NetworkShare, path: String): List<NetworkFile> {
        return when (share.type) {
            ShareType.SMB -> SmbShareClient.listFiles(share, path)
            ShareType.FTP -> FtpShareClient.listFiles(share, path)
            ShareType.TV -> TvShareClient.listFiles(share, path)
            ShareType.SFTP, ShareType.SCP -> SshShareClient.listFiles(share, path)
            ShareType.ONEDRIVE -> OnedriveShareClient.listFiles(share, path)
            ShareType.GOOGLE_DRIVE -> GoogleDriveShareClient.listFiles(share, path)
            ShareType.DROPBOX -> DropboxShareClient.listFiles(share, path)
            ShareType.AWS_S3, ShareType.IDRIVE_E2 -> S3ShareClient.listFiles(share, path)
            ShareType.WEBDAV -> WebDavShareClient.listFiles(share, path)
            ShareType.NFS -> NfsShareClient.listFiles(share, path)
            ShareType.DLNA -> DlnaShareClient.listFiles(share, path)
        }
    }

    private suspend fun makeRemoteDir(share: NetworkShare, path: String) {
        when (share.type) {
            ShareType.SMB -> SmbShareClient.mkdir(share, path)
            ShareType.FTP -> FtpShareClient.mkdir(share, path)
            ShareType.TV -> TvShareClient.mkdir(share, path)
            ShareType.SFTP, ShareType.SCP -> SshShareClient.mkdir(share, path)
            ShareType.ONEDRIVE -> OnedriveShareClient.mkdir(share, path)
            ShareType.GOOGLE_DRIVE -> GoogleDriveShareClient.mkdir(share, path)
            ShareType.DROPBOX -> DropboxShareClient.mkdir(share, path)
            ShareType.AWS_S3, ShareType.IDRIVE_E2 -> S3ShareClient.mkdir(share, path)
            ShareType.WEBDAV -> WebDavShareClient.mkdir(share, path)
            ShareType.NFS -> NfsShareClient.mkdir(share, path)
            ShareType.DLNA -> throw UnsupportedOperationException("DLNA is read-only")
        }
    }

    private suspend fun deleteRemoteFile(share: NetworkShare, path: String, isDir: Boolean = false) {
        if (isDir) {
            TransferConflictHelper.deleteNetworkDirRecursively(share, path)
        } else {
            when (share.type) {
                ShareType.SMB -> SmbShareClient.deleteFile(share, path)
                ShareType.FTP -> FtpShareClient.deleteFile(share, path)
                ShareType.TV -> TvShareClient.deleteFile(share, path)
                ShareType.SFTP, ShareType.SCP -> SshShareClient.delete(share, path, false)
                ShareType.ONEDRIVE -> OnedriveShareClient.deleteFile(share, path)
                ShareType.GOOGLE_DRIVE -> GoogleDriveShareClient.deleteFile(share, path)
                ShareType.DROPBOX -> DropboxShareClient.deleteFile(share, path)
                ShareType.AWS_S3, ShareType.IDRIVE_E2 -> S3ShareClient.deleteFile(share, path)
                ShareType.WEBDAV -> WebDavShareClient.deleteFile(share, path)
                ShareType.NFS -> NfsShareClient.deleteFile(share, path)
                ShareType.DLNA -> throw UnsupportedOperationException("DLNA is read-only")
            }
        }
    }

    private suspend fun renameRemoteFile(share: NetworkShare, oldPath: String, newPath: String, isDir: Boolean = false) {
        when (share.type) {
            ShareType.SMB -> SmbShareClient.rename(share, oldPath, newPath)
            ShareType.FTP -> FtpShareClient.rename(share, oldPath, newPath)
            ShareType.TV -> TvShareClient.rename(share, oldPath, newPath)
            ShareType.SFTP, ShareType.SCP -> SshShareClient.rename(share, oldPath, newPath)
            ShareType.ONEDRIVE -> OnedriveShareClient.rename(share, oldPath, newPath)
            ShareType.GOOGLE_DRIVE -> GoogleDriveShareClient.rename(share, oldPath, newPath)
            ShareType.DROPBOX -> DropboxShareClient.rename(share, oldPath, newPath)
            ShareType.AWS_S3, ShareType.IDRIVE_E2 -> S3ShareClient.rename(share, oldPath, newPath)
            ShareType.WEBDAV -> WebDavShareClient.rename(share, oldPath, newPath, isDir)
            ShareType.NFS -> NfsShareClient.rename(share, oldPath, newPath)
            ShareType.DLNA -> throw UnsupportedOperationException("DLNA is read-only")
        }
    }

    private fun showClipboardSheet() {
        if (!FileClipboard.hasItems()) return
        za.kilowatch.ultimatefilemanager.ui.ClipboardSheetHelper.show(
            activity = this,
            anchorView = findViewById(R.id.main),
            onPasteAll = { performPasteSlots() },
            onPasteSlot = { slotId -> performPasteSlots(targetSlotId = slotId) },
            onClipboardMutated = { updatePasteFab() }
        )
    }

    private fun performPasteSlots(targetSlotId: Long? = null, overrideTargetTab: TabModel? = null) {
        val activeTab = getActiveTab() ?: return
        val targetTab = overrideTargetTab ?: activeTab
        val targetSlots = if (targetSlotId != null) FileClipboard.slots.filter { it.id == targetSlotId } else FileClipboard.slots.toList()
        if (targetSlots.isEmpty()) return

        val outcomeTracker = za.kilowatch.ultimatefilemanager.util.TransferOutcomeTracker()
        val totalItems = targetSlots.sumOf { it.items.size }
        if (totalItems == 0) return

        var fileCounter = 0
        var isCancelled = false
        var currentTransferConnection: AutoCloseable? = null
        val applyToAllRef = booleanArrayOf(false)
        var globalAction: TransferConflictHelper.ConflictAction? = null

        val anyMove = targetSlots.any { slot -> slot.items.any { it.operation == FileClipboard.Operation.MOVE } }

        val isTv = DeviceUtils.isTvDevice(this)
        val layoutRes = if (isTv) R.layout.dialog_transfer_progress_tv else R.layout.dialog_transfer_progress
        val dialogView = layoutInflater.inflate(layoutRes, null)
        val txtTitle = dialogView.findViewById<TextView>(R.id.txtProgressTitle)
        val txtFiles = dialogView.findViewById<TextView>(R.id.txtProgressFiles)
        val txtCurrentFile = dialogView.findViewById<TextView>(R.id.txtProgressCurrentFile)
        val txtSize = dialogView.findViewById<TextView>(R.id.txtProgressSize)
        val txtSpeed = dialogView.findViewById<TextView>(R.id.txtProgressSpeed)
        val progressFile = dialogView.findViewById<com.google.android.material.progressindicator.LinearProgressIndicator>(R.id.progressFile)

        txtTitle.text = if (anyMove) getString(R.string.moving_files) else getString(R.string.copying_files_1)
        txtFiles.text = getString(R.string.item_0_totalfiles, totalItems)

        val helper = TransferProgressDialogHelper(this, dialogView, isTv)

        val dialog = MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(dialogView)
            .setCancelable(false)
            .create()

        dialog.show()
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        helper.attachCancelButton(dialog) {
            isCancelled = true
            runCatching { currentTransferConnection?.close() }
            currentTransferConnection = null
        }

        val tabTaskId = za.kilowatch.ultimatefilemanager.tasks.BackgroundTaskRegistry.register(
            type = if (anyMove) {
                za.kilowatch.ultimatefilemanager.tasks.BackgroundTaskType.MOVE
            } else {
                za.kilowatch.ultimatefilemanager.tasks.BackgroundTaskType.COPY
            },
            title = if (anyMove) getString(R.string.moving_files) else getString(R.string.copying_files_1),
            totalItems = totalItems,
            supportsPause = false,
            supportsResume = false,
            onCancel = {
                isCancelled = true
                runCatching { currentTransferConnection?.close() }
                currentTransferConnection = null
            }
        )

        var speedLastBytes = 0L
        var speedLastMs = android.os.SystemClock.elapsedRealtime()

        val onProgress: (String, Long, Long, Int, Int) -> Unit = { fileName, copied, total, index, totalCount ->
            za.kilowatch.ultimatefilemanager.tasks.BackgroundTaskRegistry.updateProgress(
                taskId = tabTaskId,
                currentItemName = fileName,
                itemsProcessed = fileCounter,
                totalItems = totalItems,
                bytesProcessed = if (totalItems <= 1) copied else null,
                totalBytes = if (totalItems <= 1) total else null
            )
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                runCatching {
                    txtFiles.text = getString(R.string.item_index_totalcount, fileCounter, totalItems)
                    txtCurrentFile.text = fileName
                    if (total > 0) {
                        val percent = ((copied * 100L) / total).toInt().coerceIn(0, 100)
                        progressFile.isIndeterminate = false
                        progressFile.progress = percent
                        val copiedMb = copied / (1024 * 1024)
                        val totalMb = total / (1024 * 1024)
                        txtSize.text = getString(R.string.copiedmb_mb_totalmb_mb_percent, copiedMb.toString(), totalMb.toString(), percent)
                    } else {
                        progressFile.isIndeterminate = true
                        txtSize.setText(R.string.processing)
                    }

                    val nowMs = android.os.SystemClock.elapsedRealtime()
                    val deltaMs = nowMs - speedLastMs
                    if (copied == 0L) {
                        speedLastBytes = 0L
                        speedLastMs = nowMs
                        txtSpeed?.text = ""
                        helper.updateSpeed(0.0)
                    } else if (deltaMs >= 500L) {
                        val deltaBytes = copied - speedLastBytes
                        if (deltaBytes > 0) {
                            val mbps = (deltaBytes.toDouble() / (deltaMs / 1000.0)) / (1024.0 * 1024.0)
                            txtSpeed?.text = getString(R.string.transfer_speed_mbs, mbps)
                            helper.updateSpeed(mbps)
                        }
                        speedLastBytes = copied
                        speedLastMs = nowMs
                    }
                }
            }
        }

        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val targetIsLocal = targetTab.storageType == StorageType.LOCAL || targetTab.storageType == StorageType.SAF
                if (targetIsLocal) {
                    val destPath = targetTab.currentPath
                    val isDestSaf = targetTab.storageType == StorageType.SAF ||
                        SafTreeManager.isSafPath(destPath) ||
                        SafTreeManager.hasTreePermissionForPath(this@TabbedBrowserActivity, destPath)

                    suspend fun processLocalTarget(item: FileClipboard.ClipItem, currentDestPath: String) {
                        if (isCancelled) throw kotlinx.coroutines.CancellationException()
                        val itemName = item.name
                        val isMove = item.operation == FileClipboard.Operation.MOVE

                        if (item is FileClipboard.ClipItem.Local) {
                            val actualItem = item.file
                            val isSrcSaf = actualItem is SafFile ||
                                SafTreeManager.isSafPath(actualItem.absolutePath) ||
                                SafTreeManager.hasTreePermissionForPath(this@TabbedBrowserActivity, actualItem.absolutePath)

                            val destBase = if (isDestSaf) {
                                SafFile(currentDestPath, itemName, actualItem.isDirectory)
                            } else {
                                File(currentDestPath, itemName)
                            }

                            if (actualItem.isDirectory) {
                                val hasConflict = TransferConflictHelper.localFileExists(File(currentDestPath), itemName, this@TabbedBrowserActivity)
                                var effectiveDest = destBase
                                if (hasConflict) {
                                    val resolvedAction = globalAction ?: withContext(Dispatchers.Main) {
                                        TransferConflictHelper.showConflictDialog(this@TabbedBrowserActivity, itemName, true, -1L, applyToAllRef).also {
                                            if (applyToAllRef[0]) globalAction = it
                                        }
                                    }
                                    when (resolvedAction) {
                                        TransferConflictHelper.ConflictAction.CANCEL -> {
                                            isCancelled = true
                                            throw kotlinx.coroutines.CancellationException()
                                        }
                                        TransferConflictHelper.ConflictAction.SKIP -> return
                                        TransferConflictHelper.ConflictAction.KEEP_BOTH -> {
                                            effectiveDest = TransferConflictHelper.uniqueLocalFolder(File(currentDestPath), itemName, this@TabbedBrowserActivity)
                                        }
                                        TransferConflictHelper.ConflictAction.OVERWRITE -> {
                                            effectiveDest = destBase
                                        }
                                    }
                                }

                                if (isDestSaf) {
                                    if (!SafTreeManager.exists(this@TabbedBrowserActivity, effectiveDest.absolutePath)) {
                                        SafTreeManager.mkdir(this@TabbedBrowserActivity, currentDestPath, effectiveDest.name)
                                    }
                                } else {
                                    effectiveDest.mkdirs()
                                }

                                val children = if (isSrcSaf) {
                                    SafTreeManager.listFiles(this@TabbedBrowserActivity, actualItem.absolutePath)
                                } else {
                                    actualItem.listFiles()?.toList()
                                }
                                if (children != null) {
                                    for (child in children) {
                                        if (isCancelled) break
                                        coroutineContext.ensureActive()
                                        val childClip = FileClipboard.ClipItem.Local(child, item.operation)
                                        processLocalTarget(childClip, effectiveDest.absolutePath)
                                    }
                                }
                                if (isMove && !isCancelled) {
                                    if (isSrcSaf) {
                                        SafTreeManager.deleteRecursively(this@TabbedBrowserActivity, actualItem.absolutePath)
                                    } else {
                                        actualItem.deleteRecursively()
                                    }
                                }
                            } else {
                                val hasConflict = TransferConflictHelper.localFileExists(File(currentDestPath), itemName, this@TabbedBrowserActivity)
                                val resolvedAction = if (hasConflict) {
                                    val destSize = TransferConflictHelper.localFileSize(File(currentDestPath), itemName, this@TabbedBrowserActivity)
                                    globalAction ?: withContext(Dispatchers.Main) {
                                        TransferConflictHelper.showConflictDialog(this@TabbedBrowserActivity, itemName, false, destSize, applyToAllRef).also {
                                            if (applyToAllRef[0]) globalAction = it
                                        }
                                    }
                                } else TransferConflictHelper.ConflictAction.KEEP_BOTH

                                if (resolvedAction == TransferConflictHelper.ConflictAction.CANCEL) {
                                    isCancelled = true
                                    throw kotlinx.coroutines.CancellationException()
                                }
                                if (resolvedAction == TransferConflictHelper.ConflictAction.SKIP) {
                                    outcomeTracker.recordSkipped()
                                    return
                                }

                                val finalDest = if (resolvedAction == TransferConflictHelper.ConflictAction.KEEP_BOTH)
                                    TransferConflictHelper.uniqueLocalFile(File(currentDestPath), itemName, this@TabbedBrowserActivity)
                                else destBase

                                fileCounter++
                                try {
                                    TransferConflictHelper.copyLocalToLocalAtomic(actualItem, finalDest, resolvedAction) { c, t ->
                                        onProgress(itemName, c, t, fileCounter, totalItems)
                                    }
                                    if (isMove) {
                                        if (isSrcSaf) {
                                            SafTreeManager.delete(this@TabbedBrowserActivity, actualItem.absolutePath)
                                        } else {
                                            actualItem.delete()
                                        }
                                    }
                                    outcomeTracker.recordSuccess()
                                } catch (e: Exception) {
                                    za.kilowatch.ultimatefilemanager.util.LocalFileErrorClassifier.rethrowIfCancellation(e)
                                    if (isCancelled) throw kotlinx.coroutines.CancellationException()
                                    outcomeTracker.recordFailure(itemName, e)
                                }
                            }
                        } else if (item is FileClipboard.ClipItem.Remote) {
                            val actualItem = item.file
                            val srcShare = resolveShare(item.sourceShareId, item.sourceRemotePath, actualItem.path) ?: return

                            val destBase = if (isDestSaf) {
                                SafFile(currentDestPath, itemName, actualItem.isDirectory)
                            } else {
                                File(currentDestPath, itemName)
                            }

                            if (actualItem.isDirectory) {
                                val hasConflict = TransferConflictHelper.localFileExists(File(currentDestPath), itemName, this@TabbedBrowserActivity)
                                var effectiveDest = destBase
                                if (hasConflict) {
                                    val resolvedAction = globalAction ?: withContext(Dispatchers.Main) {
                                        TransferConflictHelper.showConflictDialog(this@TabbedBrowserActivity, itemName, true, -1L, applyToAllRef).also {
                                            if (applyToAllRef[0]) globalAction = it
                                        }
                                    }
                                    when (resolvedAction) {
                                        TransferConflictHelper.ConflictAction.CANCEL -> {
                                            isCancelled = true
                                            throw kotlinx.coroutines.CancellationException()
                                        }
                                        TransferConflictHelper.ConflictAction.SKIP -> return
                                        TransferConflictHelper.ConflictAction.KEEP_BOTH -> {
                                            effectiveDest = TransferConflictHelper.uniqueLocalFolder(File(currentDestPath), itemName, this@TabbedBrowserActivity)
                                        }
                                        TransferConflictHelper.ConflictAction.OVERWRITE -> {
                                            effectiveDest = destBase
                                        }
                                    }
                                }

                                if (isDestSaf) {
                                    if (!SafTreeManager.exists(this@TabbedBrowserActivity, effectiveDest.absolutePath)) {
                                        SafTreeManager.mkdir(this@TabbedBrowserActivity, currentDestPath, effectiveDest.name)
                                    }
                                } else {
                                    effectiveDest.mkdirs()
                                }

                                val children = listRemoteFiles(srcShare, actualItem.path)
                                for (child in children) {
                                    if (isCancelled) break
                                    coroutineContext.ensureActive()
                                    val childClip = FileClipboard.ClipItem.Remote(child, item.operation, item.sourceShareId, item.sourceRemotePath)
                                    processLocalTarget(childClip, effectiveDest.absolutePath)
                                }
                                if (isMove && !isCancelled) {
                                    deleteRemoteFile(srcShare, actualItem.path, isDir = true)
                                }
                            } else {
                                val hasConflict = TransferConflictHelper.localFileExists(File(currentDestPath), itemName, this@TabbedBrowserActivity)
                                val resolvedAction = if (hasConflict) {
                                    val destSize = TransferConflictHelper.localFileSize(File(currentDestPath), itemName, this@TabbedBrowserActivity)
                                    globalAction ?: withContext(Dispatchers.Main) {
                                        TransferConflictHelper.showConflictDialog(this@TabbedBrowserActivity, itemName, false, destSize, applyToAllRef).also {
                                            if (applyToAllRef[0]) globalAction = it
                                        }
                                    }
                                } else TransferConflictHelper.ConflictAction.OVERWRITE

                                if (resolvedAction == TransferConflictHelper.ConflictAction.CANCEL) {
                                    isCancelled = true
                                    throw kotlinx.coroutines.CancellationException()
                                }
                                if (resolvedAction == TransferConflictHelper.ConflictAction.SKIP) {
                                    outcomeTracker.recordSkipped()
                                    return
                                }

                                val finalDest = if (resolvedAction == TransferConflictHelper.ConflictAction.KEEP_BOTH)
                                    TransferConflictHelper.uniqueLocalFile(File(currentDestPath), itemName, this@TabbedBrowserActivity)
                                else destBase

                                fileCounter++
                                try {
                                    TransferConflictHelper.downloadNetworkToLocalAtomic(
                                        srcShare, actualItem, finalDest, resolvedAction,
                                        onProgress = { c, t -> onProgress(itemName, c, t, fileCounter, totalItems) },
                                        onConnectionReady = { conn -> currentTransferConnection = conn }
                                    )
                                    currentTransferConnection = null

                                    if (isMove) {
                                        deleteRemoteFile(srcShare, actualItem.path, isDir = false)
                                    }
                                    outcomeTracker.recordSuccess()
                                } catch (e: Exception) {
                                    currentTransferConnection = null
                                    za.kilowatch.ultimatefilemanager.util.LocalFileErrorClassifier.rethrowIfCancellation(e)
                                    if (isCancelled) throw kotlinx.coroutines.CancellationException()
                                    outcomeTracker.recordFailure(itemName, e)
                                }
                            }
                        }
                    }

                    for (slot in targetSlots) {
                        for (item in slot.items) {
                            coroutineContext.ensureActive()
                            processLocalTarget(item, destPath)
                        }
                        FileClipboard.removeSlot(slot.id)
                    }
                } else {
                    // Target is Network / Cloud
                    val dstShare = resolveShare(targetTab.shareId, targetTab.currentPath) ?: return@launch
                    val rawDst = targetTab.currentPath
                    val dstPath = if (dstShare.type == ShareType.TV) {
                        rawDst
                    } else {
                        val stripped = rawDst.removePrefix(dstShare.docIdPrefix).trimStart('/')
                        if (dstShare.type == ShareType.SMB && dstShare.isServerMode && dstShare.remotePath.isNotEmpty()) {
                            val prefix = dstShare.remotePath.trimStart('/')
                            when {
                                stripped.startsWith("$prefix/", ignoreCase = true) -> stripped.substring(prefix.length + 1)
                                stripped.equals(prefix, ignoreCase = true) -> ""
                                else -> stripped
                            }
                        } else {
                            stripped
                        }
                    }

                    fun recordNetFailure(name: String, err: Throwable?, destDir: String) {
                        val cat = za.kilowatch.ultimatefilemanager.util.TransferErrorClassifier.classify(err)
                        if (za.kilowatch.ultimatefilemanager.util.TransferErrorClassifier.isReadOnlyOrAccessDenied(cat)) {
                            za.kilowatch.ultimatefilemanager.network.DestinationWritabilityChecker.markServerReadOnly(dstShare.id, destDir)
                        }
                        outcomeTracker.recordFailure(name, err)
                    }

                    val preAccess = za.kilowatch.ultimatefilemanager.network.DestinationWritabilityChecker.checkNetwork(dstShare, dstPath)
                    if (preAccess.isKnownReadOnly) {
                        val errCat = if (preAccess == za.kilowatch.ultimatefilemanager.network.DestinationWritabilityChecker.WriteAccess.READ_ONLY_SETTING) {
                            za.kilowatch.ultimatefilemanager.util.TransferErrorCategory.READ_ONLY_SETTING
                        } else {
                            za.kilowatch.ultimatefilemanager.util.TransferErrorCategory.READ_ONLY_SERVER
                        }
                        targetSlots.forEach { slot ->
                            slot.items.forEach { item -> outcomeTracker.recordFailure(item.name, errCat) }
                            FileClipboard.removeSlot(slot.id)
                        }
                        if (targetSlotId == null) {
                            FileClipboard.clear()
                        }
                    } else {

                    suspend fun processNetTarget(item: FileClipboard.ClipItem, currentDestPath: String) {
                        if (isCancelled) throw kotlinx.coroutines.CancellationException()
                        val itemName = item.name
                        val isMove = item.operation == FileClipboard.Operation.MOVE
                        val targetPath = if (currentDestPath.isEmpty() || currentDestPath == "/") itemName else "${currentDestPath.trimEnd('/')}/$itemName"

                        if (item is FileClipboard.ClipItem.Local) {
                            val actualItem = item.file
                            val isSrcSaf = actualItem is SafFile ||
                                SafTreeManager.isSafPath(actualItem.absolutePath) ||
                                SafTreeManager.hasTreePermissionForPath(this@TabbedBrowserActivity, actualItem.absolutePath)

                            if (actualItem.isDirectory) {
                                val conflictData = try {
                                    val list = listRemoteFiles(dstShare, currentDestPath)
                                    Pair(TransferConflictHelper.networkFileExists(itemName, list), list)
                                } catch (_: Exception) { Pair(false, emptyList<NetworkFile>()) }

                                val hasConflict = conflictData.first
                                val destChildren = conflictData.second

                                var effectiveDest = targetPath
                                if (hasConflict) {
                                    val resolvedAction = globalAction ?: withContext(Dispatchers.Main) {
                                        TransferConflictHelper.showConflictDialog(this@TabbedBrowserActivity, itemName, true, -1L, applyToAllRef).also {
                                            if (applyToAllRef[0]) globalAction = it
                                        }
                                    }
                                    when (resolvedAction) {
                                        TransferConflictHelper.ConflictAction.CANCEL -> {
                                            isCancelled = true
                                            throw kotlinx.coroutines.CancellationException()
                                        }
                                        TransferConflictHelper.ConflictAction.SKIP -> {
                                            outcomeTracker.recordSkipped()
                                            return
                                        }
                                        TransferConflictHelper.ConflictAction.KEEP_BOTH -> {
                                            effectiveDest = TransferConflictHelper.uniqueNetworkPath(currentDestPath, itemName, destChildren, isFolder = true)
                                        }
                                        TransferConflictHelper.ConflictAction.OVERWRITE -> {
                                            effectiveDest = targetPath
                                        }
                                    }
                                }

                                var dirCreatedOrExists = hasConflict
                                try {
                                    makeRemoteDir(dstShare, effectiveDest)
                                    dirCreatedOrExists = true
                                } catch (e: kotlinx.coroutines.CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    za.kilowatch.ultimatefilemanager.util.GoRoLog.e("TabbedBrowser", "mkdir failed for $effectiveDest: ${e.message}", e)
                                    if (!dirCreatedOrExists) {
                                        recordNetFailure(itemName, e, currentDestPath)
                                        return
                                    }
                                }

                                val failuresBeforeDir = outcomeTracker.failedCount
                                val children = if (isSrcSaf) {
                                    SafTreeManager.listFiles(this@TabbedBrowserActivity, actualItem.absolutePath)
                                } else {
                                    actualItem.listFiles()?.toList()
                                }
                                if (children != null) {
                                    for (child in children) {
                                        if (isCancelled) break
                                        coroutineContext.ensureActive()
                                        val childClip = FileClipboard.ClipItem.Local(child, item.operation)
                                        processNetTarget(childClip, effectiveDest)
                                    }
                                }
                                val dirHadChildFailure = outcomeTracker.failedCount > failuresBeforeDir
                                if (children.isNullOrEmpty()) {
                                    outcomeTracker.recordSuccess()
                                }
                                if (isMove && !isCancelled && !dirHadChildFailure) {
                                    if (isSrcSaf) {
                                        SafTreeManager.deleteRecursively(this@TabbedBrowserActivity, actualItem.absolutePath)
                                    } else {
                                        actualItem.deleteRecursively()
                                    }
                                }
                            } else {
                                val conflictData = try {
                                    val list = listRemoteFiles(dstShare, currentDestPath)
                                    Pair(TransferConflictHelper.networkFileExists(itemName, list), list)
                                } catch (_: Exception) { Pair(false, emptyList<NetworkFile>()) }

                                val hasConflict = conflictData.first
                                val destChildren = conflictData.second

                                val resolvedAction = if (hasConflict) {
                                    globalAction ?: withContext(Dispatchers.Main) {
                                        TransferConflictHelper.showConflictDialog(this@TabbedBrowserActivity, itemName, false, -1L, applyToAllRef).also {
                                            if (applyToAllRef[0]) globalAction = it
                                        }
                                    }
                                } else TransferConflictHelper.ConflictAction.KEEP_BOTH

                                if (resolvedAction == TransferConflictHelper.ConflictAction.CANCEL) {
                                    isCancelled = true
                                    throw kotlinx.coroutines.CancellationException()
                                }
                                if (resolvedAction == TransferConflictHelper.ConflictAction.SKIP) {
                                    outcomeTracker.recordSkipped()
                                    return
                                }

                                val finalPath = if (resolvedAction == TransferConflictHelper.ConflictAction.KEEP_BOTH)
                                    TransferConflictHelper.uniqueNetworkPath(currentDestPath, itemName, destChildren)
                                else targetPath

                                fileCounter++
                                val expectedSize = if (isSrcSaf) {
                                    SafTreeManager.getFileSize(this@TabbedBrowserActivity, actualItem.absolutePath)
                                } else {
                                    actualItem.length()
                                }
                                try {
                                    TransferConflictHelper.uploadLocalToNetworkAtomic(
                                        actualItem, dstShare, finalPath,
                                        onProgress = { c, t -> onProgress(itemName, c, t, fileCounter, totalItems) },
                                        onConnectionReady = { conn -> currentTransferConnection = conn }
                                    )
                                    currentTransferConnection = null
                                    TransferConflictHelper.verifyRemoteWriteSize(dstShare, finalPath, expectedSize)

                                    if (isMove) {
                                        if (isSrcSaf) {
                                            SafTreeManager.delete(this@TabbedBrowserActivity, actualItem.absolutePath)
                                        } else {
                                            actualItem.delete()
                                        }
                                    }
                                    outcomeTracker.recordSuccess()
                                } catch (e: kotlinx.coroutines.CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    if (isCancelled) throw kotlinx.coroutines.CancellationException()
                                    za.kilowatch.ultimatefilemanager.util.GoRoLog.e("TabbedBrowser", "Upload failed for $itemName: ${e.message}", e)
                                    recordNetFailure(itemName, e, currentDestPath)
                                }
                            }
                        } else if (item is FileClipboard.ClipItem.Remote) {
                            val actualItem = item.file
                            val srcShare = resolveShare(item.sourceShareId, item.sourceRemotePath, actualItem.path) ?: return

                            if (actualItem.isDirectory) {
                                val conflictData = try {
                                    val list = listRemoteFiles(dstShare, currentDestPath)
                                    Pair(TransferConflictHelper.networkFileExists(itemName, list), list)
                                } catch (_: Exception) { Pair(false, emptyList<NetworkFile>()) }

                                val hasConflict = conflictData.first
                                val destChildren = conflictData.second

                                var effectiveDest = targetPath
                                if (hasConflict) {
                                    val resolvedAction = globalAction ?: withContext(Dispatchers.Main) {
                                        TransferConflictHelper.showConflictDialog(this@TabbedBrowserActivity, itemName, true, -1L, applyToAllRef).also {
                                            if (applyToAllRef[0]) globalAction = it
                                        }
                                    }
                                    when (resolvedAction) {
                                        TransferConflictHelper.ConflictAction.CANCEL -> {
                                            isCancelled = true
                                            throw kotlinx.coroutines.CancellationException()
                                        }
                                        TransferConflictHelper.ConflictAction.SKIP -> {
                                            outcomeTracker.recordSkipped()
                                            return
                                        }
                                        TransferConflictHelper.ConflictAction.KEEP_BOTH -> {
                                            effectiveDest = TransferConflictHelper.uniqueNetworkPath(currentDestPath, itemName, destChildren, isFolder = true)
                                        }
                                        TransferConflictHelper.ConflictAction.OVERWRITE -> {
                                            effectiveDest = targetPath
                                        }
                                    }
                                }

                                var dirCreatedOrExists = hasConflict
                                try {
                                    makeRemoteDir(dstShare, effectiveDest)
                                    dirCreatedOrExists = true
                                } catch (e: kotlinx.coroutines.CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    za.kilowatch.ultimatefilemanager.util.GoRoLog.e("TabbedBrowser", "mkdir failed for $effectiveDest: ${e.message}", e)
                                    if (!dirCreatedOrExists) {
                                        recordNetFailure(itemName, e, currentDestPath)
                                        return
                                    }
                                }

                                val failuresBeforeDir = outcomeTracker.failedCount
                                val children = listRemoteFiles(srcShare, actualItem.path)
                                for (child in children) {
                                    if (isCancelled) break
                                    coroutineContext.ensureActive()
                                    val childClip = FileClipboard.ClipItem.Remote(child, item.operation, item.sourceShareId, item.sourceRemotePath)
                                    processNetTarget(childClip, effectiveDest)
                                }
                                val dirHadChildFailure = outcomeTracker.failedCount > failuresBeforeDir
                                if (children.isEmpty()) {
                                    outcomeTracker.recordSuccess()
                                }
                                if (isMove && !isCancelled && !dirHadChildFailure) {
                                    deleteRemoteFile(srcShare, actualItem.path, isDir = true)
                                }
                            } else {
                                val conflictData = try {
                                    val list = listRemoteFiles(dstShare, currentDestPath)
                                    Pair(TransferConflictHelper.networkFileExists(itemName, list), list)
                                } catch (_: Exception) { Pair(false, emptyList<NetworkFile>()) }

                                val hasConflict = conflictData.first
                                val destChildren = conflictData.second

                                val resolvedAction = if (hasConflict) {
                                    globalAction ?: withContext(Dispatchers.Main) {
                                        TransferConflictHelper.showConflictDialog(this@TabbedBrowserActivity, itemName, false, -1L, applyToAllRef).also {
                                            if (applyToAllRef[0]) globalAction = it
                                        }
                                    }
                                } else TransferConflictHelper.ConflictAction.KEEP_BOTH

                                if (resolvedAction == TransferConflictHelper.ConflictAction.CANCEL) {
                                    isCancelled = true
                                    throw kotlinx.coroutines.CancellationException()
                                }
                                if (resolvedAction == TransferConflictHelper.ConflictAction.SKIP) {
                                    outcomeTracker.recordSkipped()
                                    return
                                }

                                val finalPath = if (resolvedAction == TransferConflictHelper.ConflictAction.KEEP_BOTH)
                                    TransferConflictHelper.uniqueNetworkPath(currentDestPath, itemName, destChildren)
                                else targetPath

                                fileCounter++
                                val useTmp = dstShare.type != ShareType.AWS_S3 && dstShare.type != ShareType.IDRIVE_E2 && dstShare.type != ShareType.WEBDAV && dstShare.type != ShareType.NFS && dstShare.type != ShareType.TV
                                val tmpPath = if (useTmp) "$finalPath.ufm_tmp" else finalPath
                                var writeAttempted = false
                                var destVerified = false
                                try {
                                    onProgress(itemName, 0, actualItem.size, fileCounter, totalItems)
                                    writeAttempted = true
                                    TransferConflictHelper.copyNetworkFileToNetwork(
                                        srcShare, actualItem, dstShare, tmpPath, onProgress, fileCounter, totalItems,
                                        onConnectionReady = { conn -> currentTransferConnection = conn }
                                    )
                                    currentTransferConnection = null

                                    if (resolvedAction == TransferConflictHelper.ConflictAction.OVERWRITE && useTmp) {
                                        try { deleteRemoteFile(dstShare, finalPath, false) } catch (_: Exception) {}
                                    }

                                    if (useTmp) {
                                        renameRemoteFile(dstShare, tmpPath, finalPath, false)
                                    }

                                    TransferConflictHelper.verifyRemoteWriteSize(dstShare, finalPath, actualItem.size)
                                    destVerified = true

                                    if (isMove) {
                                        deleteRemoteFile(srcShare, actualItem.path, false)
                                    }
                                    outcomeTracker.recordSuccess()
                                } catch (e: kotlinx.coroutines.CancellationException) {
                                    if (!destVerified && (useTmp || (dstShare.type == ShareType.TV && writeAttempted))) {
                                        withContext(kotlinx.coroutines.NonCancellable) {
                                            runCatching { deleteRemoteFile(dstShare, tmpPath, false) }
                                        }
                                    }
                                    throw e
                                } catch (e: Exception) {
                                    if (!destVerified && (useTmp || (dstShare.type == ShareType.TV && writeAttempted))) {
                                        withContext(kotlinx.coroutines.NonCancellable) {
                                            runCatching { deleteRemoteFile(dstShare, tmpPath, false) }
                                        }
                                    }
                                    if (isCancelled) throw kotlinx.coroutines.CancellationException()
                                    za.kilowatch.ultimatefilemanager.util.GoRoLog.e("TabbedBrowser", "Net copy failed for $itemName: ${e.message}", e)
                                    recordNetFailure(itemName, e, currentDestPath)
                                }
                            }
                        }
                    }

                    for (slot in targetSlots) {
                        for (item in slot.items) {
                            coroutineContext.ensureActive()
                            processNetTarget(item, dstPath)
                        }
                        FileClipboard.removeSlot(slot.id)
                    }
                    if (targetSlotId == null) {
                        FileClipboard.clear()
                    }
                    } // end else !preAccess.isKnownReadOnly
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) {
                    isCancelled = true
                    throw e
                } else if (isCancelled) {
                    // user cancelled
                } else {
                    za.kilowatch.ultimatefilemanager.util.GoRoLog.e("TabbedBrowser", "Paste failed: ${e.message}", e)
                    outcomeTracker.recordFailure(getString(R.string.action_paste), e)
                }
            } catch (e: Throwable) {
                za.kilowatch.ultimatefilemanager.tasks.BackgroundTaskRegistry.markFailed(tabTaskId, e.message)
                throw e
            } finally {
                when {
                    isCancelled -> za.kilowatch.ultimatefilemanager.tasks.BackgroundTaskRegistry.markCancelled(tabTaskId)
                    outcomeTracker.failedCount > 0 -> za.kilowatch.ultimatefilemanager.tasks.BackgroundTaskRegistry.markFailed(tabTaskId, "${outcomeTracker.failedCount} failed")
                    else -> za.kilowatch.ultimatefilemanager.tasks.BackgroundTaskRegistry.markCompleted(tabTaskId)
                }
                withContext(Dispatchers.Main) {
                    runCatching { dialog.dismiss() }
                    updatePasteFab()
                    val activeFrag = getActiveFragment()
                    if (activeFrag is FileBrowserFragment) {
                        activeFrag.refresh()
                    } else if (activeFrag is NetworkBrowserFragment) {
                        activeFrag.loadDirectory()
                    }
                    if (overrideTargetTab != null) {
                        val targetFrag = getFragmentForTab(overrideTargetTab)
                        if (targetFrag is FileBrowserFragment) {
                            targetFrag.refresh()
                        } else if (targetFrag is NetworkBrowserFragment) {
                            targetFrag.loadDirectory()
                        }
                    }
                    if (!isCancelled) {
                        val isNetTarget = targetTab.storageType != StorageType.LOCAL && targetTab.storageType != StorageType.SAF
                        if (isNetTarget || outcomeTracker.failedCount > 0 || outcomeTracker.isAllSkipped) {
                            za.kilowatch.ultimatefilemanager.ui.TransferResultDialogHelper.showOutcome(
                                context = this@TabbedBrowserActivity,
                                operationLabel = getString(R.string.action_paste),
                                successMessage = getString(R.string.transfer_complete),
                                tracker = outcomeTracker,
                                onSuccessFeedback = { msg ->
                                    Toast.makeText(this@TabbedBrowserActivity, msg, Toast.LENGTH_SHORT).show()
                                }
                            )
                        } else {
                            Toast.makeText(this@TabbedBrowserActivity, getString(R.string.transfer_complete), Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            }
        }
    }

    // ── FileOperationsListener Implementation ───────────────────────────
    override fun onCopyRequested(fragment: FileBrowserFragment, files: List<File>) {
        if (files.isEmpty()) return
        handleCopyOrCut(files, isMove = false)
    }

    override fun onMoveRequested(fragment: FileBrowserFragment, files: List<File>) {
        if (files.isEmpty()) return
        handleCopyOrCut(files, isMove = true)
    }

    override fun onDeleteRequested(fragment: FileBrowserFragment, files: List<File>) {
        if (files.isEmpty()) return
        val hasProtected = files.any {
            za.kilowatch.ultimatefilemanager.settings.ProtectedFilesManager.isOrContainsProtected(this, it.absolutePath)
        }
        if (hasProtected) {
            za.kilowatch.ultimatefilemanager.settings.ProtectedFilesManager.showProtectedDeleteDialog(this, DeviceUtils.isTvDevice(this))
            return
        }

        val allFolders = files.all { it.isDirectory }
        val folderClassification = za.kilowatch.ultimatefilemanager.recycle.FolderDeleteRulesManager
            .classifyLocalItems(this, files) { it.absolutePath }

        if (allFolders && za.kilowatch.ultimatefilemanager.recycle.RecycleBinSettingsManager.isPromptFolderOrContentsEnabled(this)) {
            val contentsClassification = za.kilowatch.ultimatefilemanager.recycle.FolderDeleteRulesManager
                .classifyLocalFoldersContents(this, files) { it.absolutePath }
            za.kilowatch.ultimatefilemanager.recycle.DeleteFlowDialogHelper.showFolderOrContentsChoiceDialog(
                context = this,
                singleFolderName = if (files.size == 1) files.first().name else null,
                folderCount = files.size,
                folderClassification = folderClassification,
                contentsClassification = contentsClassification,
                onDeleteFolders = { executeTabbedLocalDelete(fragment, files) },
                onDeleteContentsOnly = {
                    lifecycleScope.launch(Dispatchers.IO) {
                        val children = za.kilowatch.ultimatefilemanager.recycle.DeleteFlowDialogHelper
                            .listLocalFolderChildren(this@TabbedBrowserActivity, files)
                        withContext(Dispatchers.Main) {
                            if (children.isEmpty()) {
                                Snackbar.make(findViewById(R.id.main), getString(R.string.delete_contents_already_empty), Snackbar.LENGTH_SHORT).show()
                            } else {
                                executeTabbedLocalDelete(fragment, children)
                            }
                        }
                    }
                }
            )
            return
        }

        val folderCount = files.count { it.isDirectory }
        val fileCount = files.count { !it.isDirectory }
        za.kilowatch.ultimatefilemanager.recycle.DeleteFlowDialogHelper.showDeleteConfirmDialog(
            context = this,
            classification = folderClassification,
            folderCount = folderCount,
            fileCount = fileCount,
            singleItemName = if (files.size == 1) files.first().name else null,
            onConfirm = { forcePermanent -> executeTabbedLocalDelete(fragment, files, forcePermanent) }
        )
    }

    private fun executeTabbedLocalDelete(fragment: FileBrowserFragment, items: List<File>, forcePermanent: Boolean = false) {
        lifecycleScope.launch(Dispatchers.IO) {
            val summary = za.kilowatch.ultimatefilemanager.recycle.DeleteFlowDialogHelper
                .deleteLocalItemsWithRules(this@TabbedBrowserActivity, items, forcePermanent = forcePermanent)
            withContext(Dispatchers.Main) {
                fragment.refresh()
                val msg = za.kilowatch.ultimatefilemanager.recycle.DeleteFlowDialogHelper
                    .formatSummaryMessage(this@TabbedBrowserActivity, summary)
                if (summary.movedTrashIds.isNotEmpty()) {
                    za.kilowatch.ultimatefilemanager.recycle.RecycleBinUndoHelper.showUndoSnackbar(
                        anchorView = findViewById(R.id.main),
                        lifecycleOwner = this@TabbedBrowserActivity,
                        movedIds = summary.movedTrashIds,
                        message = msg,
                        onRestored = { fragment.refresh() }
                    )
                } else {
                    Snackbar.make(findViewById(R.id.main), msg, Snackbar.LENGTH_SHORT).show()
                }
            }
        }
    }

    override fun onRenameRequested(fragment: FileBrowserFragment, file: File?) {
        // Handled internally in FileBrowserFragment
    }

    override fun onPasteRequested(fragment: FileBrowserFragment, destination: File) {
        showClipboardSheet()
    }

    override fun onSelectionChanged(fragment: FileBrowserFragment, isSelectionMode: Boolean, count: Int, isAllSelected: Boolean) {
        val currentTab = getActiveTab()
        val isCurrent = (currentTab != null && fragment.getTabId().isNotEmpty() && fragment.getTabId() == currentTab.id)
            || fragment === getActiveFragment()
        if (isCurrent) {
            updateSelectionHeader(isSelectionMode, count, isAllSelected)
        }
    }

    // ── NetworkOperationsListener Implementation ────────────────────────
    override fun onNetworkCopyRequested(fragment: NetworkBrowserFragment, files: List<NetworkFile>) {
        if (files.isEmpty()) return
        handleNetworkCopyOrCut(files, isMove = false, fragment.getShare())
    }

    override fun onNetworkMoveRequested(fragment: NetworkBrowserFragment, files: List<NetworkFile>) {
        if (files.isEmpty()) return
        handleNetworkCopyOrCut(files, isMove = true, fragment.getShare())
    }

    override fun onNetworkDeleteRequested(fragment: NetworkBrowserFragment, files: List<NetworkFile>) {
        if (files.isEmpty()) return
        val share = fragment.getShare()
        val hasProtected = files.any {
            za.kilowatch.ultimatefilemanager.settings.ProtectedFilesManager.isOrContainsProtected(this, it.path, share.id)
        }
        if (hasProtected) {
            za.kilowatch.ultimatefilemanager.settings.ProtectedFilesManager.showProtectedDeleteDialog(this, DeviceUtils.isTvDevice(this))
            return
        }

        val allFolders = files.all { it.isDirectory }
        val folderClassification = za.kilowatch.ultimatefilemanager.recycle.FolderDeleteRulesManager
            .classifyNetworkItems(this, share.id, files) { it.path }

        if (allFolders && za.kilowatch.ultimatefilemanager.recycle.RecycleBinSettingsManager.isPromptFolderOrContentsEnabled(this)) {
            val contentsClassification = za.kilowatch.ultimatefilemanager.recycle.FolderDeleteRulesManager
                .classifyNetworkFoldersContents(this, share.id, files) { it.path }
            za.kilowatch.ultimatefilemanager.recycle.DeleteFlowDialogHelper.showFolderOrContentsChoiceDialog(
                context = this,
                singleFolderName = if (files.size == 1) files.first().name else null,
                folderCount = files.size,
                folderClassification = folderClassification,
                contentsClassification = contentsClassification,
                onDeleteFolders = { executeTabbedNetworkDelete(fragment, share, files) },
                onDeleteContentsOnly = {
                    lifecycleScope.launch(Dispatchers.IO) {
                        val children = za.kilowatch.ultimatefilemanager.recycle.DeleteFlowDialogHelper
                            .listNetworkFolderChildren(share, files)
                        withContext(Dispatchers.Main) {
                            if (children.isEmpty()) {
                                Snackbar.make(findViewById(R.id.main), getString(R.string.delete_contents_already_empty), Snackbar.LENGTH_SHORT).show()
                            } else {
                                executeTabbedNetworkDelete(fragment, share, children)
                            }
                        }
                    }
                }
            )
            return
        }

        val folderCount = files.count { it.isDirectory }
        val fileCount = files.count { !it.isDirectory }
        za.kilowatch.ultimatefilemanager.recycle.DeleteFlowDialogHelper.showDeleteConfirmDialog(
            context = this,
            classification = folderClassification,
            folderCount = folderCount,
            fileCount = fileCount,
            singleItemName = if (files.size == 1) files.first().name else null,
            onConfirm = { forcePermanent -> executeTabbedNetworkDelete(fragment, share, files, forcePermanent) }
        )
    }

    private fun executeTabbedNetworkDelete(fragment: NetworkBrowserFragment, share: NetworkShare, items: List<NetworkFile>, forcePermanent: Boolean = false) {
        lifecycleScope.launch(Dispatchers.IO) {
            val summary = za.kilowatch.ultimatefilemanager.recycle.DeleteFlowDialogHelper
                .deleteNetworkItemsWithRules(this@TabbedBrowserActivity, share, items, forcePermanent = forcePermanent)
            withContext(Dispatchers.Main) {
                fragment.loadDirectory()
                val msg = za.kilowatch.ultimatefilemanager.recycle.DeleteFlowDialogHelper
                    .formatSummaryMessage(this@TabbedBrowserActivity, summary)
                if (summary.movedTrashIds.isNotEmpty()) {
                    za.kilowatch.ultimatefilemanager.recycle.RecycleBinUndoHelper.showUndoSnackbar(
                        anchorView = findViewById(R.id.main),
                        lifecycleOwner = this@TabbedBrowserActivity,
                        movedIds = summary.movedTrashIds,
                        message = msg,
                        onRestored = { fragment.loadDirectory() }
                    )
                } else {
                    Snackbar.make(findViewById(R.id.main), msg, Snackbar.LENGTH_SHORT).show()
                }
            }
        }
    }

    override fun onNetworkPasteRequested(fragment: NetworkBrowserFragment, destinationPath: String) {
        val share = fragment.getShare()
        val access = za.kilowatch.ultimatefilemanager.network.DestinationWritabilityChecker.peekNetwork(share, destinationPath)
        if (access.isKnownReadOnly) {
            za.kilowatch.ultimatefilemanager.ui.ReadOnlyDialogHelper.showReadOnlyDialog(this, share, access)
            return
        }
        showClipboardSheet()
    }

    override fun onNetworkSelectionChanged(fragment: NetworkBrowserFragment, isSelectionMode: Boolean, count: Int, isAllSelected: Boolean) {
        val currentTab = getActiveTab()
        val isCurrent = (currentTab != null && fragment.getTabId().isNotEmpty() && fragment.getTabId() == currentTab.id)
            || fragment === getActiveFragment()
        if (isCurrent) {
            updateSelectionHeader(isSelectionMode, count, isAllSelected)
        }
    }

    fun updateSelectionHeader(isSelectionMode: Boolean, count: Int, isAllSelected: Boolean) {
        isSelectionModeActive = isSelectionMode
        updateViewPagerSwipeEnabled()
        if (isSelectionMode) {
            layoutHeaderNormal.visibility = View.GONE
            layoutHeaderSelection.visibility = View.VISIBLE
            txtSelectionCount.text = if (count == 0) getString(R.string.selection_prompt_select_item) else getString(R.string.selection_count, count)
            btnSelectAll.setImageResource(if (isAllSelected) R.drawable.ic_deselect_all else R.drawable.ic_select_all)
            btnSelectAll.setAccessibleTooltip(getString(if (isAllSelected) R.string.action_deselect_all else R.string.action_select_all))
        } else {
            layoutHeaderNormal.visibility = View.VISIBLE
            layoutHeaderSelection.visibility = View.GONE
        }
    }

    private fun updateViewPagerSwipeEnabled() {
        if (::viewPagerTabs.isInitialized) {
            viewPagerTabs.isUserInputEnabled = !isSelectionModeActive && tabs.size > 1
        }
    }

    private fun syncActiveTabSelectionState() {
        fun doSync() {
            val frag = getActiveFragment()
            val isSelection = try {
                when (frag) {
                    is FileBrowserFragment -> frag.isSelectionMode()
                    is NetworkBrowserFragment -> frag.isSelectionMode()
                    else -> false
                }
            } catch (_: Exception) {
                false
            }
            val count = try {
                when (frag) {
                    is FileBrowserFragment -> frag.getSelectedCount()
                    is NetworkBrowserFragment -> frag.getSelectedCount()
                    else -> 0
                }
            } catch (_: Exception) {
                0
            }
            val isAll = try {
                when (frag) {
                    is FileBrowserFragment -> frag.isAllSelected()
                    is NetworkBrowserFragment -> frag.isAllSelected()
                    else -> false
                }
            } catch (_: Exception) {
                false
            }
            updateSelectionHeader(isSelection, count, isAll)
        }
        doSync()
        window?.decorView?.post { doSync() }
    }

    private fun showOptionsMenu(anchor: View) {
        val popupView = layoutInflater.inflate(R.layout.popup_header_options_menu, null)
        val popupWidth = (215 * resources.displayMetrics.density).toInt()
        val popupWindow = PopupWindow(
            popupView,
            popupWidth,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            true
        ).apply {
            elevation = 16f * resources.displayMetrics.density
            isOutsideTouchable = true
            isFocusable = true
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            animationStyle = android.R.style.Animation_Dialog
        }

        popupView.findViewById<View>(R.id.menuItemNewTab)?.setOnClickListener {
            popupWindow.dismiss()
            showNewTabDialog()
        }

        val itemNewFolder = popupView.findViewById<View>(R.id.menuItemNewFolder)
        itemNewFolder?.visibility = View.VISIBLE
        itemNewFolder?.setOnClickListener {
            popupWindow.dismiss()
            val frag = getActiveFragment()
            if (frag is FileBrowserFragment) {
                frag.showCreateFolderDialog()
            } else if (frag is NetworkBrowserFragment) {
                val access = za.kilowatch.ultimatefilemanager.network.DestinationWritabilityChecker.peekNetwork(frag.getShare(), frag.getCurrentPath())
                if (access.isKnownReadOnly) {
                    za.kilowatch.ultimatefilemanager.ui.ReadOnlyDialogHelper.showReadOnlyDialog(this, frag.getShare(), access)
                } else {
                    frag.showCreateFolderDialog()
                }
            }
        }

        val itemNewFile = popupView.findViewById<View>(R.id.menuItemNewFile)
        itemNewFile?.visibility = View.VISIBLE
        itemNewFile?.setOnClickListener {
            popupWindow.dismiss()
            val frag = getActiveFragment()
            if (frag is FileBrowserFragment) {
                frag.showCreateTextFileDialog()
            } else if (frag is NetworkBrowserFragment) {
                val access = za.kilowatch.ultimatefilemanager.network.DestinationWritabilityChecker.peekNetwork(frag.getShare(), frag.getCurrentPath())
                if (access.isKnownReadOnly) {
                    za.kilowatch.ultimatefilemanager.ui.ReadOnlyDialogHelper.showReadOnlyDialog(this, frag.getShare(), access)
                } else {
                    frag.showCreateTextFileDialog()
                }
            }
        }

        popupView.findViewById<View>(R.id.dividerNewItems)?.visibility = View.VISIBLE

        val itemRenameTab = popupView.findViewById<View>(R.id.menuItemRenameTab)
        itemRenameTab?.visibility = if (getActiveTab() != null) View.VISIBLE else View.GONE
        itemRenameTab?.setOnClickListener {
            popupWindow.dismiss()
            val activeTab = getActiveTab() ?: return@setOnClickListener
            val pos = tabs.indexOf(activeTab)
            if (pos >= 0) {
                tabAdapter.startEditingTab(pos)
            }
        }

        val itemCloseCurrentTab = popupView.findViewById<View>(R.id.menuItemCloseCurrentTab)
        itemCloseCurrentTab?.visibility = if (getActiveTab() != null) View.VISIBLE else View.GONE
        itemCloseCurrentTab?.setOnClickListener {
            popupWindow.dismiss()
            val activeTab = getActiveTab() ?: return@setOnClickListener
            val pos = tabs.indexOf(activeTab)
            if (pos >= 0) {
                closeTab(activeTab, pos)
            }
        }

        val itemCloseAllTabs = popupView.findViewById<View>(R.id.menuItemCloseAllTabs)
        itemCloseAllTabs?.visibility = if (tabs.isNotEmpty()) View.VISIBLE else View.GONE
        itemCloseAllTabs?.setOnClickListener {
            popupWindow.dismiss()
            closeAllTabs()
        }

        popupView.findViewById<View>(R.id.menuItemTwinWindow)?.setOnClickListener {
            popupWindow.dismiss()
            btnTwinWindow.performClick()
        }

        val activeTab = getActiveTab()
        val isAtRoot = activeTab != null && activeTab.currentPath == activeTab.rootPath
        val storageId = if (activeTab?.storageType == StorageType.LOCAL) {
            if (activeTab.rootPath == android.os.Environment.getExternalStorageDirectory().absolutePath) "internal" else activeTab.rootPath
        } else ""
        val isStorageIndexed = storageId.isNotEmpty() && UfmApplication.indexingRepository.isStorageFullyIndexed(storageId)
        val itemFlatView = popupView.findViewById<View>(R.id.menuItemFlatView)
        val dividerFlatView = popupView.findViewById<View>(R.id.dividerFlatView)
        if (isAtRoot && isStorageIndexed && activeTab != null) {
            itemFlatView?.visibility = View.VISIBLE
            dividerFlatView?.visibility = View.VISIBLE
            itemFlatView?.setOnClickListener {
                popupWindow.dismiss()
                val intent = Intent(this, za.kilowatch.ultimatefilemanager.flatview.FlatViewActivity::class.java).apply {
                    putExtra(za.kilowatch.ultimatefilemanager.flatview.FlatViewActivity.EXTRA_ROOT_PATH, activeTab.rootPath)
                    putExtra(za.kilowatch.ultimatefilemanager.flatview.FlatViewActivity.EXTRA_STORAGE_ID, storageId)
                    putExtra(za.kilowatch.ultimatefilemanager.flatview.FlatViewActivity.EXTRA_STORAGE_LABEL, activeTab.storageLabel)
                }
                startActivity(intent)
            }
        } else {
            itemFlatView?.visibility = View.GONE
            dividerFlatView?.visibility = View.GONE
        }

        popupView.findViewById<View>(R.id.menuItemCopyFolderPath)?.setOnClickListener {
            popupWindow.dismiss()
            copyActiveFolderPath()
        }

        val itemTabGuide = popupView.findViewById<View>(R.id.menuItemTabGuide)
        itemTabGuide?.visibility = View.VISIBLE
        itemTabGuide?.setOnClickListener {
            popupWindow.dismiss()
            if (::tabGuideController.isInitialized) {
                tabGuideController.startReplay(activeTabId)
            }
        }

        popupView.findViewById<View>(R.id.menuItemSettings)?.setOnClickListener {
            popupWindow.dismiss()
            startActivity(Intent(this, SettingsActivity::class.java))
        }

        val itemEject = popupView.findViewById<View>(R.id.menuItemEjectDrive)
        val ejectTab = getActiveTab()?.takeIf { UsbEjectManager.isRemovablePath(this, it.rootPath) }
        if (ejectTab != null) {
            itemEject?.visibility = View.VISIBLE
            itemEject?.setOnClickListener {
                popupWindow.dismiss()
                ejectVolumeInTab(ejectTab)
            }
        } else {
            // Hidden for internal storage, SAF trees and network shares alike — the menu item
            // is declared in the shared popup layout, so it must be turned off explicitly.
            itemEject?.visibility = View.GONE
        }

        val xOffset = -(popupWidth - anchor.width)
        popupWindow.showAsDropDown(anchor, xOffset, (4 * resources.displayMetrics.density).toInt())
    }

    /**
     * FR-13: starts the Safely Remove flow for the removable volume the tab is showing.
     */
    private fun ejectVolumeInTab(tab: TabModel) {
        // Captured now, not read back in [navigateOutOfVolume]: the user can switch tabs while
        // the FR-09 dialog is on screen, and navigate-out must close the tab whose volume is
        // being removed rather than whichever one is focused by then.
        ejectingTabId = tab.id

        val isMock = MockUsbStorageManager.isMockUsbPath(this, tab.rootPath)
        val item = StorageItem(
            id = if (isMock) {
                MockUsbStorageManager.MOCK_USB_ID
            } else {
                tab.rootPath.removePrefix("/storage/").substringBefore('/').ifBlank { tab.rootPath }
            },
            label = tab.storageLabel,
            iconRes = R.drawable.ic_storage_usb,
            totalBytes = 0L,
            usedBytes = 0L,
            mountPath = tab.rootPath,
            isRemovable = true
        )
        UsbEjectManager.safelyRemove(this, item, this) { success ->
            // [navigateOutOfVolume] clears this on the path that reaches the unmount. Every other
            // outcome — "Keep It Mounted", an FR-10 rejection, a failed elevation — ends the flow
            // without it, so the id is cleared here too. It is never left pointing at a tab the
            // user may have closed in the meantime.
            ejectingTabId = null
            if (!success) {
                // The user already saw why (the FR-09 dialog, or the non-root Storage Settings
                // fallback). This records that the tab-side flow ended without a removal.
                za.kilowatch.ultimatefilemanager.util.GoRoLog.i(
                    "TabbedBrowser",
                    "Safely Remove of ${tab.storageLabel} ended without unmounting"
                )
            }
        }
    }

    /**
     * FR-05 for Tab mode: close the tab whose volume is being removed, and exit to the Main
     * Menu if it was the last one — which is FR-06's destination for this container.
     *
     * Idempotent by construction: the captured id is cleared on the first call, so a retry finds
     * nothing to close and cannot close a second tab. A tab already pruned by the FR-08(c)
     * unmount broadcast makes [closeTabById] return false, which is likewise not a failure.
     */
    override fun navigateOutOfVolume(onDone: () -> Unit) {
        val tabId = ejectingTabId
        ejectingTabId = null
        if (tabId != null) {
            closeTabById(tabId, exitToMainMenu = true)
        }
        onDone()
    }

    private fun closeAllTabs() {
        exitToMainMenuAndFinish()
    }

    /**
     * Closes the tab identified by [tabId], if it is still open.
     *
     * [exitToMainMenu] selects the destination when this was the last tab. The default keeps
     * the existing behaviour of handing the location to a standalone browser
     * ([closeLastTabAndKeepOpenAtLocation]); the eject flow passes `true` because FR-06 requires
     * the **Main Menu** instead — the volume that tab was showing is about to disappear, so
     * re-opening a standalone browser on it is exactly wrong.
     *
     * Returns false when no tab with that id is open, which is how the eject flow stays
     * idempotent: a tab already pruned by the FR-08(c) unmount broadcast must not throw and must
     * not be counted as a failed navigate-out.
     */
    private fun closeTabById(tabId: String, exitToMainMenu: Boolean = false): Boolean {
        val position = tabs.indexOfFirst { it.id == tabId }
        if (position < 0) return false
        if (tabs.size > 1 || !exitToMainMenu) {
            closeTab(tabs[position], position)
        } else {
            exitToMainMenuAndFinish()
        }
        return true
    }

    /**
     * Closes the tabbed session and returns to the Main Menu (FR-06).
     *
     * The `CLEAR_TOP or SINGLE_TOP` flags reuse the Main Menu instance already in the task
     * rather than stacking a second one, so Back from there still leaves the app.
     */
    private fun exitToMainMenuAndFinish() {
        TabSessionManager.clearSession(this)
        tabs.clear()
        tabAdapter.notifyDataSetChanged()
        tabPagerAdapter.notifyDataSetChanged()
        val intent = Intent(this, StorageBrowserActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        startActivity(intent)
        finish()
    }

    private fun copyActiveFolderPath() {
        val activeTab = getActiveTab() ?: return
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        if (clipboard != null) {
            val clip = ClipData.newPlainText("Folder Path", activeTab.currentPath)
            clipboard.setPrimaryClip(clip)
            Snackbar.make(findViewById(R.id.main), getString(R.string.folder_path_copied), Snackbar.LENGTH_SHORT).show()
        }
    }

    /**
     * Prunes tabs whose storage has gone away, and announces what closed.
     *
     * **The whole prune is deferred while the Activity is not started, not just the message.**
     * [registerMediaReceiver] registers in `onCreate`, so this still runs while the app is in
     * the background, and a [Snackbar] shown on a stopped Activity is not reliably seen —
     * FR-08(c) requires the user be told, so the removal must not be consumed invisibly. Pruning
     * here and deferring only the announcement would need a field to carry "what closed" across
     * to the next foreground; deferring the prune itself re-derives that from [tabs] on
     * `onResume`, which is already wired to re-run this. Same shape as
     * `TwinWindowActivity.prunePanesOnRemovedVolumes`.
     *
     * One consequence, accepted: [TabSessionManager.saveSession] is likewise deferred, so a
     * process death while backgrounded leaves a stale session on disk. That is harmless — the
     * next launch prunes it through this same path — and it matches Twin Window's behaviour.
     */
    private fun validateAndPruneStorageTabs() {
        if (!lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) {
            za.kilowatch.ultimatefilemanager.util.GoRoLog.d(
                "TabbedBrowser", "Storage change received while not started; deferring to onResume"
            )
            return
        }
        val previousCount = tabs.size
        val (valid, closed) = TabSessionManager.validateAndPrune(this, tabs)
        if (closed.size == previousCount && previousCount > 0) {
            android.widget.Toast.makeText(
                this,
                getString(R.string.tab_storage_unavailable_closed, closed.joinToString(", ")),
                android.widget.Toast.LENGTH_LONG
            ).show()
            exitToMainMenuAndFinish()
            return
        }
        if (closed.isNotEmpty()) {
            tabs.clear()
            tabs.addAll(valid)
            tabAdapter.notifyDataSetChanged()
            tabPagerAdapter.notifyDataSetChanged()

            if (!tabs.any { it.id == activeTabId }) {
                selectTab(tabs.first())
            }

            val msg = getString(R.string.tab_storage_unavailable_closed, closed.joinToString(", "))
            Snackbar.make(findViewById(R.id.main), msg, Snackbar.LENGTH_LONG).show()
            TabSessionManager.saveSession(this, tabs, activeTabId ?: "")
        }
    }

    private fun registerMediaReceiver() {
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_MEDIA_UNMOUNTED)
            addAction(Intent.ACTION_MEDIA_EJECT)
            addAction(Intent.ACTION_MEDIA_REMOVED)
            addDataScheme("file")
        }
        storageReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                validateAndPruneStorageTabs()
            }
        }
        registerReceiver(storageReceiver, filter)
    }

    private fun getActiveTab(): TabModel? = tabs.firstOrNull { it.id == activeTabId }

    private fun getActiveFragment(): Fragment? {
        val currentTab = getActiveTab() ?: return null
        return supportFragmentManager.fragments.firstOrNull { f ->
            when (f) {
                is FileBrowserFragment -> f.getTabId() == currentTab.id
                is NetworkBrowserFragment -> f.getTabId() == currentTab.id
                else -> false
            }
        } ?: run {
            val pos = tabs.indexOfFirst { it.id == currentTab.id }
            if (pos >= 0) {
                val itemId = tabPagerAdapter.getItemId(pos)
                supportFragmentManager.findFragmentByTag("f$itemId")
            } else null
        }
    }

    private fun getFragmentForTab(tab: TabModel): Fragment? {
        return supportFragmentManager.fragments.firstOrNull { f ->
            when (f) {
                is FileBrowserFragment -> f.getTabId() == tab.id
                is NetworkBrowserFragment -> f.getTabId() == tab.id
                else -> false
            }
        } ?: run {
            val pos = tabs.indexOfFirst { it.id == tab.id }
            if (pos >= 0) {
                val itemId = tabPagerAdapter.getItemId(pos)
                supportFragmentManager.findFragmentByTag("f$itemId")
            } else null
        }
    }

    // ── ViewPager2 FragmentStateAdapter ─────────────────────────────────
    private inner class TabPagerAdapter(activity: AppCompatActivity) : FragmentStateAdapter(activity) {

        override fun getItemCount(): Int = tabs.size

        override fun getItemId(position: Int): Long = tabs[position].id.hashCode().toLong()

        override fun containsItem(itemId: Long): Boolean = tabs.any { it.id.hashCode().toLong() == itemId }

        override fun createFragment(position: Int): Fragment {
            val tab = tabs[position]
            return when (tab.storageType) {
                StorageType.LOCAL, StorageType.SAF -> {
                    FileBrowserFragment.newInstance(
                        mountPath = tab.rootPath,
                        label = tab.storageLabel,
                        isTwinWindow = false,
                        initialPath = tab.currentPath,
                        tabId = tab.id
                    ).apply {
                        onDirectoryChanged = { file ->
                            onTabDirectoryChanged(tab, file.absolutePath)
                        }
                    }
                }
                StorageType.NETWORK, StorageType.CLOUD -> {
                    NetworkBrowserFragment.newInstance(
                        shareId = tab.shareId ?: "",
                        initialPath = tab.currentPath,
                        isTwinWindow = false,
                        tabId = tab.id
                    ).apply {
                        onDirectoryChanged = { path ->
                            onTabDirectoryChanged(tab, path)
                        }
                        onExitToMainMenu = {
                            exitToMainMenuAndFinish()
                        }
                    }
                }
            }
        }
    }

    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
        if (za.kilowatch.ultimatefilemanager.util.DeviceUtils.isTvDevice(this) &&
            event.action == android.view.KeyEvent.ACTION_DOWN &&
            event.keyCode == android.view.KeyEvent.KEYCODE_MENU
        ) {
            val activeFrag = getActiveFragment()
            val handled = when (activeFrag) {
                is FileBrowserFragment -> activeFrag.toggleTvSelectionDrawer()
                is NetworkBrowserFragment -> activeFrag.toggleTvSelectionDrawer()
                else -> false
            }
            if (handled) return true
        }
        return super.dispatchKeyEvent(event)
    }
}
