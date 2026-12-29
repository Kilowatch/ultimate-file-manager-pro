package za.kilowatch.ultimatefilemanager.storage

import za.kilowatch.ultimatefilemanager.util.safeDirectoryPath

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.storage.StorageManager
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.adapter.FragmentStateAdapter
import androidx.viewpager2.widget.ViewPager2
import com.google.android.material.floatingactionbutton.ExtendedFloatingActionButton
import com.google.android.material.tabs.TabLayout
import com.google.android.material.tabs.TabLayoutMediator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.settings.ColorblindPalette
import za.kilowatch.ultimatefilemanager.indexing.IndexingRepository
import za.kilowatch.ultimatefilemanager.settings.FontSizeHelper
import za.kilowatch.ultimatefilemanager.settings.LocaleHelper
import za.kilowatch.ultimatefilemanager.ui.StorageBarView
import za.kilowatch.ultimatefilemanager.util.DeviceUtils
import za.kilowatch.ultimatefilemanager.util.GoRoLog
import za.kilowatch.ultimatefilemanager.util.ThemeColors
import za.kilowatch.ultimatefilemanager.settings.ThemeHelper
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.widget.RadioButton
import android.widget.CheckBox
import za.kilowatch.ultimatefilemanager.indexing.FileIndex
import java.io.File
import android.os.StatFs
import android.text.format.Formatter
import android.widget.ProgressBar
import android.widget.Spinner
import za.kilowatch.ultimatefilemanager.storage.SafTreeManager
import za.kilowatch.ultimatefilemanager.storage.SafFile
import za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper
import za.kilowatch.ultimatefilemanager.viewer.FileViewerRouter
import za.kilowatch.ultimatefilemanager.util.TransferConflictHelper
import za.kilowatch.ultimatefilemanager.util.TransferConflictHelper.ConflictAction
import za.kilowatch.ultimatefilemanager.util.FileTypeIconProvider

/**
 * StorageAnalyzerActivity — reworked.
 *
 * Architecture:
 *  - Single storage selection (no "All Drives")
 *  - ⚡ spinner badge per indexed drive
 *  - 6-tab ViewPager2 (Overview, Large Files, Duplicates, Incomplete, Junk & Old, Suggestions)
 *  - Indexed storage → all tabs via StorageAnalyzerEngine
 *  - Non-indexed → Overview tab only (filesystem walk), others show "not indexed" banner
 *  - Duplicate delete → calls IndexingRepository.deleteFromIndex() per file
 */
interface DuplicateTabHost {
    fun showStrategyDialog(onChosen: (DuplicateRetentionManager.DuplicateRetentionPolicy) -> Unit)
    fun registerDuplicateAdapter(a: AnalyzerDuplicateAdapter)
    fun updateDuplicateFabState()
}

interface LargeFilesTabHost {
    fun showLargeFileActionDialog(file: FileIndex)
    fun registerLargeFileAdapter(a: AnalyzerLargeFileAdapter)
}

class StorageAnalyzerActivity : AppCompatActivity(), DuplicateTabHost, LargeFilesTabHost {
    private val TAG = "StorageAnalyzerActivity"

    // ── View references ─────────────────────────────────────────────────────
    private var cardDrive                      : View? = null
    private lateinit var spinnerDrive          : Spinner
    private lateinit var progressScanning      : ProgressBar
    private lateinit var txtNotIndexedBanner   : TextView
    private lateinit var tabLayout             : TabLayout
    private lateinit var viewPager             : ViewPager2
    private lateinit var fabDeleteDuplicates   : ExtendedFloatingActionButton

    private val isTv by lazy { DeviceUtils.isTvDevice(this) }
    internal val viewModel: StorageAnalyzerViewModel by viewModels()
    private val indexingRepo by lazy { IndexingRepository.getInstance(this) }

    // ── Drive entries ────────────────────────────────────────────────────────
    data class DriveEntry(val label: String, val path: File, val storageId: String, val isIndexed: Boolean) {
        override fun toString() = label
    }

    private val driveEntries = mutableListOf<DriveEntry>()
    private var selectedDrive: DriveEntry? = null
    private var isSpinnerUpdating: Boolean = false
    private var driveRefreshJob: Job? = null
    private var hasCompletedInitialDriveSetup: Boolean = false

    fun getSelectedDriveLabel(): String {
        return selectedDrive?.label?.replace(" ⚡", "") ?: ""
    }

    // ── Tab page adapter ─────────────────────────────────────────────────────
    private lateinit var pagerAdapter: AnalyzerPagerAdapter

    // ── Duplicate adapter reference (for delete FAB) ─────────────────────────
    private var duplicateAdapter: AnalyzerDuplicateAdapter? = null

    // ── Large file adapter reference & move picker launcher ──────────────────
    private var largeFileAdapter: AnalyzerLargeFileAdapter? = null
    private var pendingMoveFile: FileIndex? = null

    private val moveFolderPickerLauncher = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            val destPath = result.data?.getStringExtra(FileBrowserActivity.RESULT_SELECTED_LOCAL_PATH)
                ?: result.data?.getStringExtra(FileBrowserActivity.RESULT_SELECTED_PATH)
                ?: result.data?.getStringExtra(FileBrowserActivity.RESULT_URI)?.removePrefix("file://")
            val fileToMove = pendingMoveFile
            pendingMoveFile = null
            if (fileToMove != null && !destPath.isNullOrEmpty()) {
                executeMoveLargeFile(fileToMove, destPath)
            }
        } else {
            pendingMoveFile = null
        }
    }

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
        setContentView(if (isTv) R.layout.activity_storage_analyzer_tv else R.layout.activity_storage_analyzer)

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main)) { v, insets ->
            val bars  = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            val tvPad = if (isTv) (27 * resources.displayMetrics.density).toInt() else 0
            v.setPadding(bars.left + tvPad, bars.top + tvPad, bars.right + tvPad, bars.bottom + tvPad)
            insets
        }

        // Bind views
        cardDrive           = findViewById(R.id.cardDrive)
        spinnerDrive        = findViewById(R.id.spinnerDrive)
        progressScanning    = findViewById(R.id.progressScanning)
        txtNotIndexedBanner = findViewById(R.id.txtNotIndexedBanner)
        tabLayout           = findViewById(R.id.tabLayout)
        viewPager           = findViewById(R.id.viewPager)
        fabDeleteDuplicates = findViewById(R.id.fabDeleteDuplicates)

        findViewById<View?>(R.id.btnBack)?.setOnClickListener { navigateBack() }
        findViewById<View?>(R.id.btnReindex)?.setOnClickListener {
            val drive = selectedDrive ?: return@setOnClickListener
            if (viewModel.isReindexing.value) return@setOnClickListener
            val (_, storageType, _) = IndexingRepository.resolveStorageForPath(drive.path.absolutePath)
            lifecycleScope.launch {
                withContext(Dispatchers.IO) {
                    indexingRepo.clearIndexForStorage(drive.storageId)
                }
                if (isFinishing || isDestroyed) return@launch
                za.kilowatch.ultimatefilemanager.indexing.IndexingUiHelper.showIndexingProgressDialog(
                    activity = this@StorageAnalyzerActivity,
                    storageLabel = drive.label,
                    storageId = drive.storageId,
                    storagePath = drive.path.absolutePath,
                    storageType = storageType,
                    onComplete = {
                        selectedDrive = drive.copy(isIndexed = true)
                        Toast.makeText(this@StorageAnalyzerActivity, R.string.analyzer_reindex_complete, Toast.LENGTH_SHORT).show()
                        viewModel.analyze(drive.storageId, drive.path, isIndexed = true)
                    },
                    onCancel = {
                        val stillIndexed = indexingRepo.isStorageFullyIndexed(drive.storageId)
                        selectedDrive = drive.copy(isIndexed = stillIndexed)
                        viewModel.analyze(drive.storageId, drive.path, isIndexed = stillIndexed)
                    }
                )
            }
        }

        onBackPressedDispatcher.addCallback(this, object : androidx.activity.OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                navigateBack()
            }
        })

        // Setup tabs
        pagerAdapter = AnalyzerPagerAdapter(this)
        viewPager.adapter = pagerAdapter
        TabLayoutMediator(tabLayout, viewPager) { tab, position ->
            tab.text = when (position) {
                TAB_OVERVIEW    -> getString(R.string.analyzer_tab_overview)
                TAB_LARGE       -> getString(R.string.analyzer_tab_large)
                TAB_DUPLICATES  -> getString(R.string.analyzer_tab_duplicates)
                TAB_INCOMPLETE  -> getString(R.string.analyzer_tab_incomplete)
                TAB_JUNK        -> getString(R.string.analyzer_tab_junk)
                TAB_SUGGESTIONS -> getString(R.string.analyzer_tab_suggestions)
                else            -> ""
            }
        }.attach()

        if (!isTv) {
            val primaryColor = ThemeColors.primary(this)
            tabLayout.setSelectedTabIndicatorColor(primaryColor)
            tabLayout.setTabTextColors(ContextCompat.getColor(this, R.color.mobile_text_secondary), primaryColor)
        }

        viewPager.registerOnPageChangeCallback(object : androidx.viewpager2.widget.ViewPager2.OnPageChangeCallback() {
            override fun onPageSelected(position: Int) {
                updateDuplicateFab()
            }
        })

        lifecycle.addObserver(StorageVolumeChangeObserver(this) {
            if (!isFinishing && !isDestroyed) {
                refreshDriveOptions(isInitialSetup = false)
            }
        })

        refreshDriveOptions(isInitialSetup = true)
        observeViewModel()
        setupDeleteFab()
        setupTvFocus()
    }

    override fun onDestroy() {
        driveRefreshJob?.cancel()
        super.onDestroy()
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
        if (hasCompletedInitialDriveSetup) {
            refreshDriveOptions(isInitialSetup = false)
        }
        za.kilowatch.ultimatefilemanager.storage.ProtectedFileStagingManager.syncAllPendingAsync(this) { syncedCount ->
            if (syncedCount > 0 && !isFinishing && !isDestroyed) {
                android.widget.Toast.makeText(this, R.string.protected_file_synced_success, android.widget.Toast.LENGTH_SHORT).show()
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean("font_handled", handledFontChange)
        outState.putBoolean("locale_handled", handledLocaleChange)
    }

    private fun setupTvFocus() {
        if (!isTv) return

        // Use 3-state ColorStateList so Focused = dark on yellow and Selected/Unfocused = crisp white,
        // without being overwritten when TabLayout.TabView.updateTextAndIcon() runs on selection.
        ContextCompat.getColorStateList(this, R.color.tv_button_text_selector)?.let {
            tabLayout.tabTextColors = it
        }

        // Inject horizontal spacing between TV tabs
        tabLayout.post {
            val tabContainer = tabLayout.getChildAt(0) as? ViewGroup ?: return@post
            val marginPx = (12 * resources.displayMetrics.density).toInt()

            for (i in 0 until tabContainer.childCount) {
                val tabView = tabContainer.getChildAt(i)
                val lp = tabView.layoutParams as? android.widget.LinearLayout.LayoutParams
                if (lp != null) {
                    lp.marginStart = marginPx
                    lp.marginEnd = marginPx
                    tabView.layoutParams = lp
                }
                findTextViewInViewGroup(tabView as ViewGroup)?.isDuplicateParentStateEnabled = true
            }
            tabLayout.requestLayout()
        }
    }

    private fun findTextViewInViewGroup(vg: ViewGroup): TextView? {
        for (i in 0 until vg.childCount) {
            val child = vg.getChildAt(i)
            if (child is TextView) return child
            if (child is ViewGroup) {
                val res = findTextViewInViewGroup(child)
                if (res != null) return res
            }
        }
        return null
    }

    /** Safely scroll to a view if ScrollView exists (mobile only), noop on TV with NestedScrollView */
    private fun safeScrollTo(fragmentView: View?, targetView: View?) {
        if (fragmentView == null || targetView == null) return
        val scroll = fragmentView.findViewById<View>(R.id.root_scroll)
        // Only scroll if it's a regular ScrollView (mobile)
        if (scroll is android.widget.ScrollView) {
            scroll.post { scroll.smoothScrollTo(0, targetView.top) }
        }
        // NestedScrollView auto-scrolls focused views, so no manual scroll needed
    }

    private fun navigateBack() {
        if (isTaskRoot) {
            val intent = Intent(this, za.kilowatch.ultimatefilemanager.storage.StorageBrowserActivity::class.java)
            startActivity(intent)
        }
        finish()
    }

    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
        if (!isTv) return super.dispatchKeyEvent(event)

        if (event.action == android.view.KeyEvent.ACTION_DOWN) {
            val focused = currentFocus ?: return super.dispatchKeyEvent(event)

            // Forward TV Menu key to long-click on file rows in Large Files, Incomplete, and Junk & Old tabs
            if (event.keyCode == android.view.KeyEvent.KEYCODE_MENU &&
                (viewPager.currentItem == TAB_LARGE ||
                    viewPager.currentItem == TAB_INCOMPLETE ||
                    viewPager.currentItem == TAB_JUNK)
            ) {
                var cur: android.view.View? = focused
                var longClickTarget: android.view.View? = null
                while (cur != null && cur.id != R.id.recyclerAnalyzerList) {
                    if (longClickTarget == null && cur.isLongClickable) {
                        longClickTarget = cur
                    }
                    cur = cur.parent as? android.view.View
                }
                if (cur?.id == R.id.recyclerAnalyzerList && longClickTarget != null && longClickTarget.performLongClick()) {
                    return true
                }
            }

            // Handle DPAD_LEFT/RIGHT from duplicate items to FAB
            if (viewPager.currentItem == TAB_DUPLICATES && fabDeleteDuplicates.visibility == View.VISIBLE) {
                if (event.keyCode == android.view.KeyEvent.KEYCODE_DPAD_LEFT || event.keyCode == android.view.KeyEvent.KEYCODE_DPAD_RIGHT) {
                    var cur: android.view.View? = focused
                    var inList = false
                    while (cur != null) {
                        if (cur.id == R.id.recyclerAnalyzerList) { inList = true; break }
                        cur = cur.parent as? android.view.View
                    }
                    if (inList) {
                        fabDeleteDuplicates.requestFocus()
                        return true
                    }
                }
            }

            if (event.keyCode == android.view.KeyEvent.KEYCODE_DPAD_DOWN) {

                // If focused is inside the Overview categories, move to next category or next section
                var node: android.view.View? = focused
                var container: android.widget.LinearLayout? = null
                var itemView: android.view.View? = null
                while (node != null) {
                    val parent = node.parent as? android.view.View
                    if (parent != null && parent.id == R.id.layoutOverviewCategories) {
                        container = parent as android.widget.LinearLayout
                        itemView = node
                        break
                    }
                    if (node.id == R.id.layoutOverviewCategories) { container = node as? android.widget.LinearLayout; break }
                    node = parent
                }

                if (container != null && viewPager.currentItem == TAB_OVERVIEW) {
                    var idx = -1
                    if (itemView != null) {
                        for (i in 0 until container.childCount) if (container.getChildAt(i) === itemView) { idx = i; break }
                    } else {
                        for (i in 0 until container.childCount) {
                            val child = container.getChildAt(i)
                            if (child.hasFocus()) { idx = i; itemView = child; break }
                        }
                    }

                    if (idx >= 0) {
                        for (j in idx + 1 until container.childCount) {
                            val next = container.getChildAt(j)
                            if (next.isFocusable) {
                                next.requestFocus()
                                safeScrollTo(container.rootView, next)
                                return true
                            }
                        }

                        // Move to next major card if no more categories
                        val frag = if (::pagerAdapter.isInitialized) pagerAdapter.getFragment(TAB_OVERVIEW) as? OverviewTabFragment else null
                        val fv = frag?.view
                        if (fv != null) {
                            val topCard = fv.findViewById<View>(R.id.cardTopFolders)
                            val appCard = fv.findViewById<View>(R.id.cardAppUsage)
                            if (topCard != null && topCard.visibility == View.VISIBLE) {
                                val folderContainer = fv.findViewById<android.widget.LinearLayout>(R.id.layoutTopFolders)
                                val firstChild = folderContainer?.let { if (it.childCount > 0) it.getChildAt(0) else null }
                                if (firstChild != null) {
                                    if (!firstChild.isFocusable) {
                                        firstChild.isFocusable = true
                                        firstChild.isFocusableInTouchMode = true
                                    }
                                    firstChild.requestFocus()
                                    safeScrollTo(fv, firstChild)
                                    return true
                                } else {
                                    if (!topCard.isFocusable) {
                                        topCard.isFocusable = true
                                        topCard.isFocusableInTouchMode = true
                                    }
                                    topCard.requestFocus()
                                    safeScrollTo(fv, topCard)
                                    return true
                                }
                            }
                            if (appCard != null && appCard.visibility == View.VISIBLE) {
                                val appContainer = fv.findViewById<android.widget.LinearLayout>(R.id.layoutAppUsage)
                                val firstApp = appContainer?.let { if (it.childCount > 0) it.getChildAt(0) else null }
                                if (firstApp != null) {
                                    if (!firstApp.isFocusable) {
                                        firstApp.isFocusable = true
                                        firstApp.isFocusableInTouchMode = true
                                    }
                                    firstApp.requestFocus()
                                    safeScrollTo(fv, firstApp)
                                    return true
                                } else {
                                    if (!appCard.isFocusable) {
                                        appCard.isFocusable = true
                                        appCard.isFocusableInTouchMode = true
                                    }
                                    appCard.requestFocus()
                                    safeScrollTo(fv, appCard)
                                    return true
                                }
                            }
                        }
                    }
                }

                // If focused is inside Top Folders or App Usage lists, handle DPAD_DOWN at boundaries
                if (viewPager.currentItem == TAB_OVERVIEW) {
                    val frag = if (::pagerAdapter.isInitialized) pagerAdapter.getFragment(TAB_OVERVIEW) as? OverviewTabFragment else null
                    val fv = frag?.view
                    if (fv != null) {
                        val folderContainer = fv.findViewById<android.widget.LinearLayout>(R.id.layoutTopFolders)
                        val appContainer = fv.findViewById<android.widget.LinearLayout>(R.id.layoutAppUsage)
                        
                        // Check if focused is inside folders
                        var inFolders = false
                        var folderIdx = -1
                        if (folderContainer != null) {
                            for (i in 0 until folderContainer.childCount) {
                                if (folderContainer.getChildAt(i) === focused || folderContainer.getChildAt(i).hasFocus()) {
                                    inFolders = true
                                    folderIdx = i
                                    break
                                }
                            }
                        }
                        
                        // If in folders, move to next folder or to apps if at last
                        if (inFolders && folderContainer != null && folderIdx >= 0) {
                            if (folderIdx < folderContainer.childCount - 1) {
                                // Move to next folder
                                val nextFolder = folderContainer.getChildAt(folderIdx + 1)
                                if (nextFolder != null && nextFolder.isFocusable) {
                                    nextFolder.requestFocus()
                                    return true
                                }
                            } else if (folderIdx == folderContainer.childCount - 1) {
                                // At last folder, try to move to first app
                                if (appContainer != null && appContainer.childCount > 0) {
                                    val firstApp = appContainer.getChildAt(0)
                                    if (!firstApp.isFocusable) {
                                        firstApp.isFocusable = true
                                        firstApp.isFocusableInTouchMode = true
                                    }
                                    firstApp.requestFocus()
                                    safeScrollTo(fv, firstApp)
                                    return true
                                }
                            }
                        }
                        
                        // Check if focused is inside apps
                        var inApps = false
                        var appIdx = -1
                        if (appContainer != null) {
                            for (i in 0 until appContainer.childCount) {
                                if (appContainer.getChildAt(i) === focused || appContainer.getChildAt(i).hasFocus()) {
                                    inApps = true
                                    appIdx = i
                                    break
                                }
                            }
                        }
                        
                        // If in apps, move to next app if not at last
                        if (inApps && appContainer != null && appIdx >= 0) {
                            if (appIdx < appContainer.childCount - 1) {
                                // Move to next app
                                val nextApp = appContainer.getChildAt(appIdx + 1)
                                if (nextApp != null && nextApp.isFocusable) {
                                    nextApp.requestFocus()
                                    return true
                                }
                            }
                            // If at last app, let system default handle it
                        }
                    }
                }

                // If toolbar area focused -> go into viewPager (back button -> Overview tab)
                var cur: android.view.View? = focused
                var inToolbar = false
                while (cur != null) { if (cur.id == R.id.toolbar) { inToolbar = true; break }; cur = cur.parent as? android.view.View }
                if (inToolbar) {
                    if (focused.id == R.id.btnBack) {
                        viewPager.currentItem = TAB_OVERVIEW
                        tabLayout.getTabAt(TAB_OVERVIEW)?.view?.requestFocus()
                        return true
                    }
                    tabLayout.getTabAt(tabLayout.selectedTabPosition)?.view?.requestFocus()
                    return true
                }


                // Handle DPAD_DOWN from toolbar/tab area to the first item in the list (for all tabs)
                var inBar = false
                var pBar: android.view.View? = focused
                while (pBar != null) {
                    if (pBar.id == R.id.toolbar || pBar.id == R.id.tabLayout || pBar.id == R.id.storageBar || pBar.id == R.id.layoutUsageSummary) {
                        inBar = true
                        break
                    }
                    pBar = pBar.parent as? android.view.View
                }

                if (inBar) {
                    val currentTab = viewPager.currentItem
                    if (currentTab == TAB_OVERVIEW) {
                        // Original Overview logic
                        val frag = if (::pagerAdapter.isInitialized) pagerAdapter.getFragment(TAB_OVERVIEW) as? OverviewTabFragment else null
                        val fv = frag?.view
                        if (fv != null) {
                            val container2 = fv.findViewById<android.widget.LinearLayout>(R.id.layoutOverviewCategories)
                            if (container2 != null) {
                                val otherText = getString(R.string.analyzer_category_other)
                                val fallbackText = getString(R.string.analyzer_category_videos)
                                var target: android.view.View? = null
                                for (i in 0 until container2.childCount) {
                                    val child = container2.getChildAt(i)
                                    val name = child.findViewById<TextView>(R.id.txtCategoryName)?.text?.toString()
                                    if (name == otherText && child.isFocusable) { target = child; break }
                                }
                                if (target == null) {
                                    for (i in 0 until container2.childCount) {
                                        val child = container2.getChildAt(i)
                                        val name = child.findViewById<TextView>(R.id.txtCategoryName)?.text?.toString()
                                        if (name == fallbackText && child.isFocusable) { target = child; break }
                                    }
                                }
                                if (target != null) {
                                    target.requestFocus()
                                    safeScrollTo(fv, target)
                                    return true
                                }
                            }
                        }
                    } else if (currentTab in TAB_LARGE..TAB_SUGGESTIONS) {
                        val frag = if (::pagerAdapter.isInitialized) pagerAdapter.getFragment(currentTab) else null
                        val fv = frag?.view
                        if (fv != null) {
                            if (currentTab == TAB_DUPLICATES) {
                                // Route DPAD_DOWN into duplicate filter chips or bulk controls first
                                val filters = fv.findViewById<View?>(R.id.layoutDuplicateFilters)
                                if (filters != null && filters.visibility == View.VISIBLE) {
                                    val firstChip = fv.findViewById<View?>(R.id.btnMethodSizeName)
                                    if (firstChip != null && firstChip.visibility == View.VISIBLE && firstChip.isFocusable) {
                                        firstChip.requestFocus()
                                        return true
                                    }
                                }
                                val controls = fv.findViewById<View?>(R.id.layoutDuplicateControls)
                                if (controls != null && controls.visibility == View.VISIBLE) {
                                    val btnSelect = fv.findViewById<View?>(R.id.btnSelectAllDuplicates)
                                    if (btnSelect != null && btnSelect.visibility == View.VISIBLE && btnSelect.isFocusable) {
                                        btnSelect.requestFocus()
                                        return true
                                    }
                                }
                            }
                            val recycler = fv.findViewById<RecyclerView>(R.id.recyclerAnalyzerList)
                            if (recycler != null && recycler.childCount > 0) {
                                // Find first focusable in recycler
                                for (i in 0 until recycler.childCount) {
                                    val child = recycler.getChildAt(i)
                                    if (child != null && child.isFocusable) {
                                        child.requestFocus()
                                        return true
                                    }
                                }
                                // Fallback to recycler itself if it's focusable, or first child
                                recycler.getChildAt(0)?.requestFocus()
                                return true
                            }
                        }
                    }
                }

                // Handle DPAD_DOWN from last item in Duplicates to FAB
                if (viewPager.currentItem == TAB_DUPLICATES && fabDeleteDuplicates.visibility == View.VISIBLE) {
                    var cur: android.view.View? = focused
                    var recycler: RecyclerView? = null
                    while (cur != null) {
                        if (cur is RecyclerView && cur.id == R.id.recyclerAnalyzerList) { recycler = cur; break }
                        cur = cur.parent as? android.view.View
                    }
                    if (recycler != null) {
                        val layoutManager = recycler.layoutManager as? LinearLayoutManager
                        val lastPos = layoutManager?.findLastVisibleItemPosition() ?: -1
                        val itemCount = recycler.adapter?.itemCount ?: 0
                        if (lastPos >= itemCount - 1 && !recycler.canScrollVertically(1)) {
                            fabDeleteDuplicates.requestFocus()
                            return true
                        }
                    }
                }
            }

            if (event.keyCode == android.view.KeyEvent.KEYCODE_DPAD_UP) {
                val focused = currentFocus
                if (focused != null) {
                    // Handle DPAD_UP from FAB back to list
                    if (focused.id == R.id.fabDeleteDuplicates) {
                        val frag = if (::pagerAdapter.isInitialized) pagerAdapter.getFragment(TAB_DUPLICATES) else null
                        val fv = frag?.view
                        if (fv != null) {
                            val recycler = fv.findViewById<RecyclerView>(R.id.recyclerAnalyzerList)
                            if (recycler != null && recycler.childCount > 0) {
                                recycler.getChildAt(recycler.childCount - 1)?.requestFocus()
                                return true
                            }
                        }
                    }

                    var cur: android.view.View? = focused
                    while (cur != null) {
                        if (cur.id == R.id.viewPager) {
                            val next = android.view.FocusFinder.getInstance().findNextFocus(viewPager, focused, android.view.View.FOCUS_UP)
                            if (next == null || next == focused) {
                                tabLayout.getTabAt(tabLayout.selectedTabPosition)?.view?.requestFocus()
                                return true
                            }
                            break
                        }
                        cur = cur.parent as? android.view.View
                    }
                }
            }
        }

        return super.dispatchKeyEvent(event)
    }

    // ──────────────────────────────────────────────────────────────────────────
    // Drive picker
    // ──────────────────────────────────────────────────────────────────────────

    private fun normalizeDriveKey(path: String): String =
        path.trimEnd('/').ifEmpty { "/" }

    private fun refreshDriveOptions(isInitialSetup: Boolean) {
        driveRefreshJob?.cancel()
        driveRefreshJob = lifecycleScope.launch {
            val newEntries = withContext(Dispatchers.IO) {
                enumerateReadableDrives()
            }
            if (isFinishing || isDestroyed) return@launch

            val previousIds = driveEntries.map { normalizeDriveKey(it.path.absolutePath) }
            val newIds = newEntries.map { normalizeDriveKey(it.path.absolutePath) }
            val currentActiveId = selectedDrive?.let { normalizeDriveKey(it.path.absolutePath) }

            val reconciliation = StorageSelectorVisibilityHelper.reconcileSelection(
                previousOptionIds = previousIds,
                newOptionIds = newIds,
                currentActiveId = currentActiveId,
                distinctPhysicalCount = newEntries.size
            )

            StorageDropdownUiHelper.applyDropdownVisibility(
                container = cardDrive ?: spinnerDrive,
                spinner = spinnerDrive,
                visible = reconciliation.shouldShowDropdown,
                isTv = isTv,
                fallbackFocusTarget = findViewById<View?>(R.id.btnReindex) ?: findViewById(R.id.btnBack)
            )

            val nextEntry = reconciliation.nextActiveId?.let { activeKey ->
                newEntries.firstOrNull { normalizeDriveKey(it.path.absolutePath) == activeKey }
            }

            if (isInitialSetup || reconciliation.listChanged || driveEntries != newEntries) {
                driveEntries.clear()
                driveEntries.addAll(newEntries)
                bindDriveSpinner(nextEntry)
            } else if (nextEntry != null) {
                selectedDrive = nextEntry
            }

            hasCompletedInitialDriveSetup = true

            if (isInitialSetup) {
                selectedDrive = nextEntry
                if (nextEntry != null) {
                    startAnalysis()
                }
            } else if (reconciliation.selectionChanged) {
                viewModel.clearReport()
                selectedDrive = nextEntry
                if (nextEntry != null) {
                    startAnalysis()
                }
            }
        }
    }

    private fun enumerateReadableDrives(): List<DriveEntry> {
        val entries = mutableListOf<DriveEntry>()
        val seenKeys = HashSet<String>()
        val sm = getSystemService(Context.STORAGE_SERVICE) as StorageManager
        for (vol in sm.storageVolumes) {
            try {
                val dirPath = vol.safeDirectoryPath ?: continue
                val dir = File(dirPath)
                if (!dir.exists() || !dir.canRead()) continue
                val key = normalizeDriveKey(dir.absolutePath)
                if (!seenKeys.add(key)) continue

                // Derive storage label
                val rawLabel = when {
                    dir.absolutePath.contains("emulated/0") -> getString(R.string.internal_storage)
                    vol.getDescription(this) != null -> vol.getDescription(this) ?: dir.name
                    else -> dir.name
                }

                // Resolve storageId for indexed check
                val (storageId, _, _) = IndexingRepository.resolveStorageForPath(dir.absolutePath)
                val indexed = indexingRepo.isStorageFullyIndexed(storageId)
                val badge   = if (indexed) " ⚡" else ""
                entries.add(DriveEntry("$rawLabel$badge", dir, storageId, indexed))
            } catch (e: Exception) {
                GoRoLog.w(TAG, getString(R.string.failed_to_enumerate_drive_emessage))
            }
        }
        if (entries.isEmpty()) {
            val def = File("/storage/emulated/0")
            if (def.exists() && def.canRead()) {
                val (storageId, _, _) = IndexingRepository.resolveStorageForPath(def.absolutePath)
                entries.add(DriveEntry(
                    getString(R.string.internal_storage), def, storageId,
                    indexingRepo.isStorageFullyIndexed(storageId)
                ))
            }
        }
        return entries
    }

    private fun bindDriveSpinner(activeEntry: DriveEntry?) {
        if (driveEntries.isEmpty()) {
            isSpinnerUpdating = false
            spinnerDrive.adapter = null
            return
        }

        val driveAdapter = object : ArrayAdapter<DriveEntry>(this, R.layout.item_drive_spinner_selected, driveEntries) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val v = convertView ?: LayoutInflater.from(context)
                    .inflate(R.layout.item_drive_spinner_selected, parent, false)
                bind(v, driveEntries[position])
                return v
            }
            override fun getDropDownView(position: Int, convertView: View?, parent: ViewGroup): View {
                val layoutRes = if (isTv) R.layout.item_drive_spinner_tv else R.layout.item_drive_spinner
                val v = convertView ?: LayoutInflater.from(context)
                    .inflate(layoutRes, parent, false)
                bind(v, driveEntries[position])
                return v
            }
            private fun bind(v: View, e: DriveEntry) {
                val txtName = v.findViewById<TextView>(R.id.txtDriveName)
                txtName?.text = e.label

                val iconRes = if (e.path.absolutePath.contains("emulated/0"))
                    R.drawable.ic_storage_internal else R.drawable.ic_storage_sdcard
                v.findViewById<ImageView>(R.id.imgDriveIcon)?.setImageResource(iconRes)
            }
        }

        isSpinnerUpdating = true
        spinnerDrive.onItemSelectedListener = null
        spinnerDrive.adapter = driveAdapter
        val targetIdx = activeEntry?.let { target ->
            val targetKey = normalizeDriveKey(target.path.absolutePath)
            driveEntries.indexOfFirst { normalizeDriveKey(it.path.absolutePath) == targetKey }
        }?.coerceAtLeast(0) ?: 0
        spinnerDrive.setSelection(targetIdx, false)
        spinnerDrive.post { isSpinnerUpdating = false }

        spinnerDrive.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, pos: Int, id: Long) {
                if (isSpinnerUpdating) {
                    isSpinnerUpdating = false
                    return
                }
                val chosen = driveEntries.getOrNull(pos) ?: return
                val currentKey = selectedDrive?.let { normalizeDriveKey(it.path.absolutePath) }
                if (normalizeDriveKey(chosen.path.absolutePath) == currentKey) return
                selectedDrive = chosen
                viewModel.clearReport()
                startAnalysis()
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
    }

    // ──────────────────────────────────────────────────────────────────────────
    // Analysis trigger
    // ──────────────────────────────────────────────────────────────────────────

    private fun startAnalysis() {
        val drive = selectedDrive ?: return
        viewModel.analyze(drive.storageId, drive.path, drive.isIndexed)
    }

    // ──────────────────────────────────────────────────────────────────────────
    // ViewModel observers
    // ──────────────────────────────────────────────────────────────────────────

    private fun observeViewModel() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    viewModel.isLoading.collectLatest { loading ->
                        progressScanning.visibility = if (loading || viewModel.isReindexing.value) View.VISIBLE else View.GONE
                    }
                }
                launch {
                    viewModel.isReindexing.collectLatest { reindexing ->
                        val btnReindex = findViewById<View?>(R.id.btnReindex)
                        btnReindex?.isEnabled = !reindexing
                        btnReindex?.alpha = if (reindexing) 0.45f else 1f
                        progressScanning.visibility = if (reindexing || viewModel.isLoading.value) View.VISIBLE else View.GONE
                    }
                }
                launch {
                    viewModel.errorEvent.collect { err ->
                        val msg = if (err.isReindex) {
                            getString(R.string.analyzer_reindex_failed, err.message)
                        } else {
                            err.message
                        }
                        Toast.makeText(this@StorageAnalyzerActivity, msg, Toast.LENGTH_LONG).show()
                    }
                }
                launch {
                    viewModel.report.collectLatest { report ->
                        report ?: return@collectLatest
                        val indexed = report.isIndexed
                        txtNotIndexedBanner.visibility = if (!indexed) View.VISIBLE else View.GONE

                        // Disable advanced tabs for non-indexed storage
                        for (i in TAB_LARGE..TAB_SUGGESTIONS) {
                            tabLayout.getTabAt(i)?.view?.isEnabled = indexed
                            tabLayout.getTabAt(i)?.view?.alpha    = if (indexed) 1f else 0.4f
                        }

                        // Notify each tab fragment
                        pagerAdapter.onReportReady(report)
                        updateDuplicateFab()
                    }
                }
            }
        }
    }

    // ──────────────────────────────────────────────────────────────────────────
    // FAB for duplicate deletion
    // ──────────────────────────────────────────────────────────────────────────

    private fun updateDuplicateFab() {
        if (viewPager.currentItem != TAB_DUPLICATES) {
            fabDeleteDuplicates.visibility = View.GONE
            return
        }
        val report = viewModel.report.value
        val visibleGroups = if (report != null) {
            DuplicateCleanerUiHelper.filterGroupsByMinSize(report.duplicateGroups, viewModel.minSizeBytes.value)
        } else {
            emptyList()
        }
        val hasDuplicates = visibleGroups.isNotEmpty() && (duplicateAdapter?.itemCount ?: 1) > 0
        if (!hasDuplicates) {
            fabDeleteDuplicates.visibility = View.GONE
            return
        }
        val count = duplicateAdapter?.checkedFiles?.size ?: 0
        fabDeleteDuplicates.visibility = View.VISIBLE
        if (count > 0) {
            fabDeleteDuplicates.text = getString(R.string.analyzer_delete_selected_count, count)
        } else {
            fabDeleteDuplicates.text = getString(R.string.analyzer_delete_all_duplicates)
        }
    }

    private fun setupDeleteFab() {
        if (isTv) {
            val dangerCsl = DuplicateCleanerUiHelper.tvDangerTextColorStateList(this)
            fabDeleteDuplicates.setTextColor(dangerCsl)
            fabDeleteDuplicates.iconTint = dangerCsl
        } else {
            val deniedBg = com.google.android.material.color.MaterialColors.getColor(
                this, R.attr.ufmDenied, ContextCompat.getColor(this, R.color.ufm_denied)
            )
            val ink = DuplicateCleanerUiHelper.contrastInkForBackground(deniedBg)
            fabDeleteDuplicates.setTextColor(ink)
            fabDeleteDuplicates.iconTint = android.content.res.ColorStateList.valueOf(ink)
        }
        fabDeleteDuplicates.setOnClickListener {
            val adapter = duplicateAdapter ?: return@setOnClickListener
            val toDelete = adapter.checkedFiles.toList()
            if (toDelete.isEmpty()) {
                // Bulk delete directly from FAB
                val rememberedPolicy = DuplicateRetentionManager.getStrategy(this)
                if (rememberedPolicy != null) {
                    adapter.selectAllDuplicates(rememberedPolicy)
                    val selected = adapter.checkedFiles.toList()
                    val frag = if (::pagerAdapter.isInitialized) pagerAdapter.getFragment(TAB_DUPLICATES) as? DuplicatesTabFragment else null
                    frag?.updateControls()
                    if (selected.isNotEmpty()) {
                        showBulkDeleteConfirmDialog(selected) {
                            deleteDuplicates(selected, adapter)
                        }
                    }
                } else {
                    showStrategyDialog { chosenPolicy ->
                        adapter.selectAllDuplicates(chosenPolicy)
                        val selected = adapter.checkedFiles.toList()
                        val frag = if (::pagerAdapter.isInitialized) pagerAdapter.getFragment(TAB_DUPLICATES) as? DuplicatesTabFragment else null
                        frag?.updateControls()
                        if (selected.isNotEmpty()) {
                            showBulkDeleteConfirmDialog(selected) {
                                deleteDuplicates(selected, adapter)
                            }
                        }
                    }
                }
                return@setOnClickListener
            }

            // Safety check: is any group being entirely deleted?
            val dangerousFiles = mutableListOf<String>()
            val report = viewModel.report.value
            report?.duplicateGroups?.forEach { group ->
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
    }

    override fun showStrategyDialog(onChosen: (DuplicateRetentionManager.DuplicateRetentionPolicy) -> Unit) {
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
        val totalBytes = toDelete.sumOf { it.size }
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
            val outcome = withContext(Dispatchers.IO) {
                val deleted = mutableSetOf<String>()
                val movedTrashIds = mutableListOf<Long>()
                var failedCount = 0
                var hasProtectedFailed = false
                var processed = 0
                for (path in paths) {
                    val f = File(path)
                    val isSaf = za.kilowatch.ultimatefilemanager.storage.SafTreeManager.isSafPath(path) ||
                                za.kilowatch.ultimatefilemanager.storage.SafTreeManager.hasTreePermissionForPath(this@StorageAnalyzerActivity, path)
                    val resolvedRule = za.kilowatch.ultimatefilemanager.recycle.FolderDeleteRulesManager
                        .resolveForLocalItem(this@StorageAnalyzerActivity, f)
                    val success = if (resolvedRule.shouldMoveToRecycleBin) {
                        val (storageId, storageType, _) = za.kilowatch.ultimatefilemanager.indexing.IndexingRepository.resolveStorageForPath(path)
                        val trashId = za.kilowatch.ultimatefilemanager.recycle.RecycleBinManager.moveToTrashWithId(
                            this@StorageAnalyzerActivity, f, storageType, storageId, storageId
                        )
                        if (trashId != null) {
                            movedTrashIds.add(trashId)
                            true
                        } else false
                    } else if (isSaf) {
                        za.kilowatch.ultimatefilemanager.storage.SafTreeManager.delete(this@StorageAnalyzerActivity, path)
                    } else if (za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.canUseShizukuForPath(path)) {
                        za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.delete(path)
                    } else {
                        f.exists() && f.delete()
                    }
                    if (success) {
                        deleted.add(path)
                    } else {
                        failedCount++
                        if (za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.isProtectedPath(path)) {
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
                    indexingRepo.deleteFromIndex(deleted)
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

            val deletedBytes = toDelete.filter { it.path in deleted }.sumOf { it.size }
            adapter.removeFiles(deleted)
            if (deleted.isNotEmpty()) {
                viewModel.pruneDeletedDuplicateFiles(deleted)
            }
            updateDuplicateFab()

            val frag = if (::pagerAdapter.isInitialized) pagerAdapter.getFragment(TAB_DUPLICATES) as? DuplicatesTabFragment else null
            frag?.updateControls()

            if (deleted.isNotEmpty()) {
                val idsSnapshot = movedTrashIds.toList()
                showDeleteCompletionDialog(deleted.size, deletedBytes, failedCount) {
                    if (idsSnapshot.isNotEmpty() && !isFinishing && !isDestroyed) {
                        za.kilowatch.ultimatefilemanager.recycle.RecycleBinUndoHelper.showUndoSnackbar(
                            anchorView = findViewById(android.R.id.content),
                            lifecycleOwner = this@StorageAnalyzerActivity,
                            movedIds = idsSnapshot,
                            message = getString(R.string.recycle_bin_move_success, idsSnapshot.size),
                            onRestored = {
                                selectedDrive?.let { drive ->
                                    viewModel.analyze(drive.storageId, drive.path, drive.isIndexed)
                                }
                            }
                        )
                    }
                }
            }

            if (failedCount > 0 && deleted.isEmpty()) {
                val shizukuAuthorized = za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.isAuthorized()
                val msg = if (hasProtectedFailed && !shizukuAuthorized) {
                    getString(R.string.delete_error_shizuku_required)
                } else {
                    getString(R.string.delete_error)
                }
                android.widget.Toast.makeText(this@StorageAnalyzerActivity, msg, android.widget.Toast.LENGTH_LONG).show()
            }
        }
    }

    /** Called by the Duplicates fragment when its adapter is created. */
    override fun registerDuplicateAdapter(a: AnalyzerDuplicateAdapter) {
        duplicateAdapter = a
        a.onSelectionChanged = { count ->
            updateDuplicateFab()
            val frag = if (::pagerAdapter.isInitialized) pagerAdapter.getFragment(TAB_DUPLICATES) as? DuplicatesTabFragment else null
            frag?.updateControls()
        }
        updateDuplicateFab()
    }

    override fun updateDuplicateFabState() {
        updateDuplicateFab()
    }

    /** Called by the Large Files fragment when its adapter is created. */
    override fun registerLargeFileAdapter(a: AnalyzerLargeFileAdapter) {
        largeFileAdapter = a
    }

    override fun showLargeFileActionDialog(file: FileIndex) {
        val layoutRes = if (isTv) R.layout.dialog_analyzer_large_file_actions_tv else R.layout.dialog_analyzer_large_file_actions
        val dialogView = layoutInflater.inflate(layoutRes, null)
        val dialog = MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(dialogView)
            .create()

        val imgIcon = dialogView.findViewById<ImageView>(R.id.imgItemIcon)
        val txtName = dialogView.findViewById<TextView>(R.id.txtItemName)
        val txtDetails = dialogView.findViewById<TextView>(R.id.txtItemDetails)

        val sizeFormatted = Formatter.formatFileSize(this, file.size)
        txtName?.text = file.filename
        txtDetails?.text = "$sizeFormatted · ${file.folderPath}"
        imgIcon?.setImageResource(FileTypeIconProvider.iconForMime(this, file.mimeType))

        // Open File
        dialogView.findViewById<View>(R.id.btnActionOpen)?.setOnClickListener {
            dialog.dismiss()
            openLargeFile(file)
        }

        // Open Folder Location
        dialogView.findViewById<View>(R.id.btnActionOpenFolder)?.setOnClickListener {
            dialog.dismiss()
            openFolderLocation(file)
        }

        // Move
        dialogView.findViewById<View>(R.id.btnActionMove)?.setOnClickListener {
            dialog.dismiss()
            pendingMoveFile = file
            val intent = Intent(this, StorageBrowserActivity::class.java).apply {
                putExtra(FileBrowserActivity.EXTRA_LOCATION_PICKER, true)
            }
            moveFolderPickerLauncher.launch(intent)
        }

        // Delete
        dialogView.findViewById<View>(R.id.btnActionDelete)?.setOnClickListener {
            dialog.dismiss()
            showSingleFileDeleteConfirmDialog(file)
        }

        dialogView.findViewById<View>(R.id.btnCancel)?.setOnClickListener {
            dialog.dismiss()
        }

        dialog.show()
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        if (isTv) {
            dialog.window?.setLayout((650 * resources.displayMetrics.density).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
            dialogView.findViewById<View>(R.id.btnActionOpen)?.requestFocus()
        }
    }

    private fun removeFileFromTabAdapters(file: FileIndex) {
        largeFileAdapter?.removeItem(file)
        if (::pagerAdapter.isInitialized) {
            (pagerAdapter.getFragment(TAB_INCOMPLETE) as? IncompleteTabFragment)?.removeFile(file)
            (pagerAdapter.getFragment(TAB_JUNK) as? JunkOldTabFragment)?.removeFile(file)
        }
    }

    private suspend fun isLocalFileMissing(file: FileIndex): Boolean = withContext(Dispatchers.IO) {
        val f = File(file.path)
        val isProtectedOrSaf = ShizukuShellWrapper.isProtectedPath(file.path) ||
            RootShellWrapper.isRootPath(file.path) ||
            SafTreeManager.isSaf(this@StorageAnalyzerActivity, f) ||
            SafTreeManager.isSafPath(file.path) ||
            SafTreeManager.hasTreePermissionForPath(this@StorageAnalyzerActivity, file.path)
        !isProtectedOrSaf && !f.exists()
    }

    private fun pruneMissingFile(file: FileIndex) {
        lifecycleScope.launch {
            withContext(Dispatchers.IO) {
                try {
                    indexingRepo.deleteFromIndex(setOf(file.path))
                } catch (e: Exception) {
                    GoRoLog.w(TAG, "Failed to prune missing file from index: ${e.message}")
                }
            }
            if (!isFinishing && !isDestroyed) {
                removeFileFromTabAdapters(file)
                android.widget.Toast.makeText(this@StorageAnalyzerActivity, R.string.file_not_found, android.widget.Toast.LENGTH_SHORT).show()
                selectedDrive?.let { drive ->
                    viewModel.analyze(drive.storageId, drive.path, drive.isIndexed)
                }
            }
        }
    }

    private fun openLargeFile(file: FileIndex) {
        lifecycleScope.launch {
            if (isLocalFileMissing(file)) {
                pruneMissingFile(file)
                return@launch
            }
            if (isFinishing || isDestroyed) return@launch
            val f = File(file.path)
            za.kilowatch.ultimatefilemanager.viewer.ProtectedFileOpener.openFile(
                activity = this@StorageAnalyzerActivity,
                scope = lifecycleScope,
                file = f,
                onFallbackExternal = { resolvedFile ->
                    try {
                        val extension = resolvedFile.extension.lowercase()
                        val mimeType = android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension) ?: file.mimeType.ifEmpty { "*/*" }
                        val uri = androidx.core.content.FileProvider.getUriForFile(this@StorageAnalyzerActivity, "${packageName}.fileprovider", resolvedFile)
                        val intent = Intent(Intent.ACTION_VIEW).apply {
                            setDataAndType(uri, mimeType)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                            za.kilowatch.ultimatefilemanager.viewer.MediaIntentHelper.attachMediaExtras(this, resolvedFile.name, resolvedFile.length(), mimeType)
                        }
                        if (intent.resolveActivity(packageManager) != null) {
                            startActivity(intent)
                        } else {
                            android.widget.Toast.makeText(this@StorageAnalyzerActivity, R.string.no_app_found_to_open_this_file_type, android.widget.Toast.LENGTH_SHORT).show()
                        }
                    } catch (e: Exception) {
                        val msg = e.localizedMessage ?: e.javaClass.simpleName
                        android.widget.Toast.makeText(this@StorageAnalyzerActivity, getString(R.string.unable_to_open_file_emessage, msg), android.widget.Toast.LENGTH_SHORT).show()
                    }
                }
            )
        }
    }

    private fun openFolderLocation(file: FileIndex) {
        val (sid, stype, volumeRoot) = IndexingRepository.resolveStorageForPath(file.folderPath)
        startActivity(Intent(this, FileBrowserActivity::class.java).apply {
            putExtra(FileBrowserActivity.EXTRA_MOUNT_PATH, volumeRoot)
            putExtra(FileBrowserActivity.EXTRA_INITIAL_PATH, file.folderPath)
            putExtra(FileBrowserActivity.EXTRA_FOCUS_PATH, file.path)
            putExtra(FileBrowserActivity.EXTRA_STORAGE_ID, sid)
            putExtra(FileBrowserActivity.EXTRA_STORAGE_LABEL, getSelectedDriveLabel())
            putExtra(FileBrowserActivity.EXTRA_STORAGE_TYPE, stype)
        })
    }

    private fun showSingleFileDeleteConfirmDialog(file: FileIndex) {
        val layoutRes = if (isTv) R.layout.dialog_analyzer_delete_confirm_tv else R.layout.dialog_analyzer_delete_confirm
        val dialogView = layoutInflater.inflate(layoutRes, null)
        val dialog = MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(dialogView)
            .create()

        val txtTitle = dialogView.findViewById<TextView>(R.id.txtTitle)
        val txtMessage = dialogView.findViewById<TextView>(R.id.txtDeleteMessage)

        val sizeFormatted = Formatter.formatFileSize(this, file.size)
        txtTitle?.text = getString(R.string.analyzer_delete_single_confirm_title)
        txtMessage?.text = getString(R.string.analyzer_delete_single_confirm_msg, file.filename, sizeFormatted)

        dialogView.findViewById<View>(R.id.btnDeleteConfirm)?.setOnClickListener {
            dialog.dismiss()
            executeDeleteLargeFile(file)
        }
        dialogView.findViewById<View>(R.id.btnCancel)?.setOnClickListener {
            dialog.dismiss()
        }

        dialog.show()
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        if (isTv) {
            dialog.window?.setLayout((650 * resources.displayMetrics.density).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
            dialogView.findViewById<View>(R.id.btnCancel)?.requestFocus()
        }
    }

    private fun executeDeleteLargeFile(file: FileIndex) {
        lifecycleScope.launch {
            if (isLocalFileMissing(file)) {
                pruneMissingFile(file)
                return@launch
            }

            val (success, hasProtectedFailed, movedTrashId) = withContext(Dispatchers.IO) {
                val path = file.path
                val f = File(path)
                val isSaf = SafTreeManager.isSafPath(path) ||
                            SafTreeManager.hasTreePermissionForPath(this@StorageAnalyzerActivity, path)
                val resolvedRule = za.kilowatch.ultimatefilemanager.recycle.FolderDeleteRulesManager
                    .resolveForLocalItem(this@StorageAnalyzerActivity, f)
                var trashId: Long? = null
                val deleted = if (resolvedRule.shouldMoveToRecycleBin) {
                    val (storageId, storageType, _) = za.kilowatch.ultimatefilemanager.indexing.IndexingRepository.resolveStorageForPath(path)
                    trashId = za.kilowatch.ultimatefilemanager.recycle.RecycleBinManager.moveToTrashWithId(
                        this@StorageAnalyzerActivity, f, storageType, storageId, storageId
                    )
                    trashId != null
                } else if (isSaf) {
                    SafTreeManager.delete(this@StorageAnalyzerActivity, path)
                } else if (ShizukuShellWrapper.canUseShizukuForPath(path)) {
                    ShizukuShellWrapper.delete(path)
                } else {
                    f.exists() && f.delete()
                }

                if (deleted) {
                    indexingRepo.deleteFromIndex(setOf(path))
                    // Notify media scanner
                    try {
                        android.media.MediaScannerConnection.scanFile(this@StorageAnalyzerActivity, arrayOf(path), null, null)
                    } catch (e: Exception) { /* ignore */ }
                    // Trigger background folder reindex
                    val (sid, stype, _) = IndexingRepository.resolveStorageForPath(file.folderPath)
                    indexingRepo.reindexFolder(file.folderPath, sid, stype, recursive = false)
                }
                val protectedFailed = !deleted && ShizukuShellWrapper.isProtectedPath(path)
                Triple(deleted, protectedFailed, trashId)
            }

            if (success) {
                // Instant UI removal
                removeFileFromTabAdapters(file)
                if (movedTrashId != null && !isFinishing && !isDestroyed) {
                    za.kilowatch.ultimatefilemanager.recycle.RecycleBinUndoHelper.showUndoSnackbar(
                        anchorView = findViewById(android.R.id.content),
                        lifecycleOwner = this@StorageAnalyzerActivity,
                        movedIds = listOf(movedTrashId),
                        message = getString(R.string.recycle_bin_move_success, 1),
                        onRestored = {
                            selectedDrive?.let { drive ->
                                viewModel.analyze(drive.storageId, drive.path, drive.isIndexed)
                            }
                        }
                    )
                } else {
                    android.widget.Toast.makeText(this@StorageAnalyzerActivity, getString(R.string.analyzer_delete_success, file.filename), android.widget.Toast.LENGTH_SHORT).show()
                }
                // Re-trigger analysis in background to refresh metrics & tabs
                selectedDrive?.let { drive ->
                    viewModel.analyze(drive.storageId, drive.path, drive.isIndexed)
                }
            } else {
                val shizukuAuthorized = ShizukuShellWrapper.isAuthorized()
                val msg = if (hasProtectedFailed && !shizukuAuthorized) {
                    getString(R.string.delete_error_shizuku_required)
                } else {
                    getString(R.string.delete_error)
                }
                android.widget.Toast.makeText(this@StorageAnalyzerActivity, msg, android.widget.Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun executeMoveLargeFile(file: FileIndex, destPath: String) {
        val srcDir = try { File(file.folderPath).canonicalPath } catch (e: Exception) { file.folderPath }
        val targetDir = try { File(destPath).canonicalPath } catch (e: Exception) { destPath }
        if (srcDir == targetDir) {
            android.widget.Toast.makeText(this, R.string.viewer_transfer_same_folder, android.widget.Toast.LENGTH_SHORT).show()
            return
        }

        lifecycleScope.launch {
            if (isLocalFileMissing(file)) {
                pruneMissingFile(file)
                return@launch
            }
            val destFolder = File(destPath)
            val fileName = file.filename
            val isDestSaf = SafTreeManager.isSafPath(destPath) ||
                    SafTreeManager.hasTreePermissionForPath(this@StorageAnalyzerActivity, destPath)
            val targetFile = if (isDestSaf) SafFile(destPath, fileName) else File(destFolder, fileName)

            val exists = withContext(Dispatchers.IO) {
                if (isDestSaf) {
                    SafTreeManager.exists(this@StorageAnalyzerActivity, targetFile.absolutePath)
                } else {
                    targetFile.exists()
                }
            }

            var chosenAction = ConflictAction.OVERWRITE
            var actualTargetName = fileName

            if (exists) {
                val targetSize = withContext(Dispatchers.IO) {
                    if (isDestSaf) {
                        SafTreeManager.getFileSize(this@StorageAnalyzerActivity, targetFile.absolutePath)
                    } else {
                        targetFile.length()
                    }
                }

                chosenAction = TransferConflictHelper.showConflictDialog(
                    activity = this@StorageAnalyzerActivity,
                    fileName = fileName,
                    isFolder = false,
                    destSizeBytes = targetSize,
                    applyToAllRef = BooleanArray(1)
                )

                when (chosenAction) {
                    ConflictAction.CANCEL -> return@launch
                    ConflictAction.SKIP -> {
                        android.widget.Toast.makeText(this@StorageAnalyzerActivity, getString(R.string.conflict_skipped_n, 1), android.widget.Toast.LENGTH_SHORT).show()
                        return@launch
                    }
                    ConflictAction.KEEP_BOTH -> {
                        actualTargetName = withContext(Dispatchers.IO) {
                            TransferConflictHelper.uniqueLocalFile(destFolder, fileName).name
                        }
                    }
                    ConflictAction.OVERWRITE -> { /* Handled atomically below */ }
                }
            }

            // Show progress dialog
            val progressLayoutRes = if (isTv) R.layout.dialog_deletion_progress_tv else R.layout.dialog_deletion_progress
            val progressView = layoutInflater.inflate(progressLayoutRes, null)
            val progressDialog = MaterialAlertDialogBuilder(this@StorageAnalyzerActivity, R.style.UFM_Dialog)
                .setView(progressView)
                .setCancelable(false)
                .create()
            progressView.findViewById<TextView>(R.id.txtTitle)?.setText(R.string.action_move)
            progressView.findViewById<TextView>(R.id.txtDescription)?.text = getString(R.string.analyzer_move_progress, file.filename)
            progressDialog.show()
            progressDialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

            val moveSuccess = withContext(Dispatchers.IO) {
                try {
                    val srcFile = File(file.path)
                    val destTarget = if (isDestSaf) SafFile(destPath, actualTargetName) else File(destFolder, actualTargetName)

                    val resultFile = TransferConflictHelper.copyLocalToLocalAtomic(
                        src = srcFile,
                        dest = destTarget,
                        action = chosenAction
                    )
                    val copied = resultFile.exists() && (srcFile.length() == 0L || resultFile.length() > 0L)
                    if (copied) {
                        // Delete source
                        val isSrcSaf = SafTreeManager.isSafPath(srcFile.absolutePath) ||
                                SafTreeManager.hasTreePermissionForPath(this@StorageAnalyzerActivity, srcFile.absolutePath)
                        val deleted = if (isSrcSaf) {
                            SafTreeManager.delete(this@StorageAnalyzerActivity, srcFile.absolutePath)
                        } else if (ShizukuShellWrapper.canUseShizukuForPath(srcFile.absolutePath)) {
                            ShizukuShellWrapper.delete(srcFile.absolutePath)
                        } else {
                            srcFile.exists() && srcFile.delete()
                        }

                        // Update index database
                        indexingRepo.deleteFromIndex(setOf(file.path))
                        val (destSid, destStype, _) = IndexingRepository.resolveStorageForPath(destPath)
                        indexingRepo.indexFile(resultFile, destSid, destStype)

                        // Background folder reindexing
                        val (srcSid, srcStype, _) = IndexingRepository.resolveStorageForPath(file.folderPath)
                        indexingRepo.reindexFolder(file.folderPath, srcSid, srcStype, recursive = false)
                        indexingRepo.reindexFolder(destPath, destSid, destStype, recursive = false)

                        // Media scanner notification
                        try {
                            android.media.MediaScannerConnection.scanFile(
                                this@StorageAnalyzerActivity,
                                arrayOf(file.path, resultFile.absolutePath),
                                null,
                                null
                            )
                        } catch (e: Exception) { /* ignore */ }
                        true
                    } else {
                        false
                    }
                } catch (e: Exception) {
                    GoRoLog.e(TAG, "Error moving large file: ${e.message}", e)
                    false
                }
            }

            try {
                if (progressDialog.isShowing && !isFinishing && !isDestroyed) {
                    progressDialog.dismiss()
                }
            } catch (e: Exception) { /* ignore */ }

            if (moveSuccess) {
                removeFileFromTabAdapters(file)
                android.widget.Toast.makeText(this@StorageAnalyzerActivity, getString(R.string.analyzer_move_success, file.filename), android.widget.Toast.LENGTH_SHORT).show()
                selectedDrive?.let { drive ->
                    viewModel.analyze(drive.storageId, drive.path, drive.isIndexed)
                }
            } else {
                android.widget.Toast.makeText(this@StorageAnalyzerActivity, R.string.error, android.widget.Toast.LENGTH_SHORT).show()
            }
        }
    }

    // ──────────────────────────────────────────────────────────────────────────
    // ViewPager tab adapter
    // ──────────────────────────────────────────────────────────────────────────

    private class AnalyzerPagerAdapter(fa: FragmentActivity) : FragmentStateAdapter(fa) {
        private val fragments = listOf(
            OverviewTabFragment.newInstance(),
            LargeFilesTabFragment.newInstance(),
            DuplicatesTabFragment.newInstance(),
            IncompleteTabFragment.newInstance(),
            JunkOldTabFragment.newInstance(),
            SuggestionsTabFragment.newInstance()
        )

        override fun getItemCount() = fragments.size
        override fun createFragment(position: Int) = fragments[position]

        fun getFragment(position: Int): AnalyzerTabFragment? = fragments.getOrNull(position)

        fun onReportReady(report: AnalyzerReport) {
            fragments.forEach { it.onReportReady(report) }
        }
    }

    companion object {
        const val TAB_OVERVIEW    = 0
        const val TAB_LARGE       = 1
        const val TAB_DUPLICATES  = 2
        const val TAB_INCOMPLETE  = 3
        const val TAB_JUNK        = 4
        const val TAB_SUGGESTIONS = 5
    }
}

// ──────────────────────────────────────────────────────────────────────────────
// Tab Fragments — one per tab
// ──────────────────────────────────────────────────────────────────────────────

/** Base class with common report-ready callback. */
abstract class AnalyzerTabFragment : Fragment() {
    protected var pendingReport: AnalyzerReport? = null
    protected var isTv: Boolean = false

    override fun onAttach(context: android.content.Context) {
        super.onAttach(context)
        isTv = DeviceUtils.isTvDevice(context)
    }

    open fun onReportReady(report: AnalyzerReport) {
        pendingReport = report
        if (isAdded) bindReport(report)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        pendingReport?.let { bindReport(it) }
    }

    abstract fun bindReport(report: AnalyzerReport)

    protected fun makeRecycler(view: View, id: Int): RecyclerView =
        view.findViewById<RecyclerView>(id).also {
            it.layoutManager = LinearLayoutManager(requireContext())
            it.setHasFixedSize(false)
        }
}

/* ── Overview Tab ─────────────────────────────────────────────────────────── */
class OverviewTabFragment : AnalyzerTabFragment() {

    companion object { fun newInstance() = OverviewTabFragment() }

    override fun onCreateView(inf: LayoutInflater, container: ViewGroup?, state: Bundle?): View =
        inf.inflate(if (isTv) R.layout.fragment_analyzer_overview_tv else R.layout.fragment_analyzer_overview, container, false)

    override fun bindReport(report: AnalyzerReport) {
        val v = view ?: return
        val totalFmt = Formatter.formatFileSize(requireContext(), report.totalBytes)
        val usedFmt  = Formatter.formatFileSize(requireContext(), report.usedBytes)

        v.findViewById<View>(R.id.cardEmptyFolderCleaner)?.setOnClickListener {
            val intent = Intent(requireContext(), EmptyFolderCleanerActivity::class.java).apply {
                putExtra(EmptyFolderCleanerActivity.EXTRA_IS_DRIVE_MODE, true)
                putExtra(EmptyFolderCleanerActivity.EXTRA_DRIVE_PATH, report.mountPath)
            }
            startActivity(intent)
        }

        v.findViewById<TextView>(R.id.txtAnalyzerTotalUsage)?.text =
            getString(R.string.analyzer_total_used, usedFmt, totalFmt)

        // Storage bar (FR-11)
        val ctx = requireContext()
        val segments = report.categoryBreakdown.map { cat ->
            // Keyed on cat.filterType rather than the list index. The old
            // positional R.color.ufm_analyzer_* list happened to match the order
            // buildCategories() emits, but the icon mapping below already keys on
            // filterType — so index-keyed colours and filterType-keyed icons were
            // two mappings that had to agree by coincidence. Now they cannot
            // disagree.
            val color = when (cat.filterType) {
                SortFilterSheet.FilterType.IMAGES -> ColorblindPalette.analyzerImages(ctx)
                SortFilterSheet.FilterType.VIDEOS -> ColorblindPalette.analyzerVideos(ctx)
                SortFilterSheet.FilterType.AUDIO -> ColorblindPalette.analyzerAudio(ctx)
                SortFilterSheet.FilterType.DOCUMENTS -> ColorblindPalette.analyzerDocuments(ctx)
                SortFilterSheet.FilterType.APKS -> ColorblindPalette.analyzerApks(ctx)
                else -> ColorblindPalette.analyzerOther(ctx)
            }
            StorageBarView.Segment(getString(cat.nameRes), cat.bytes, color)
        }
        v.findViewById<StorageBarView>(R.id.storageBar)?.setSegments(segments)

        val catContainer = v.findViewById<android.widget.LinearLayout>(R.id.layoutOverviewCategories)
        catContainer?.removeAllViews()
        val inflater = LayoutInflater.from(v.context)
        report.categoryBreakdown.forEachIndexed { pos, cat ->
            val l = if (isTv) R.layout.item_category_tv else R.layout.item_category
            val itemView = inflater.inflate(l, catContainer, false)
            if (isTv) itemView.id = View.generateViewId()

            val iconRes = when (cat.filterType) {
                SortFilterSheet.FilterType.IMAGES -> R.drawable.ic_photo_video
                SortFilterSheet.FilterType.VIDEOS -> R.drawable.ic_photo_video
                SortFilterSheet.FilterType.AUDIO -> R.drawable.ic_audio
                SortFilterSheet.FilterType.DOCUMENTS -> R.drawable.ic_file
                SortFilterSheet.FilterType.APKS -> R.drawable.ic_apps
                else -> R.drawable.ic_file
            }
            itemView.findViewById<ImageView>(R.id.imgCategoryIcon)?.apply {
                setImageResource(iconRes)
                // Routed through the palette so the legend icons follow the mode.
                // `tv_accent` and the base default of `ufmFocusAccent` are the
                // same colour, so the mode-off appearance is unchanged — but this
                // is the *accent*, not a category, so it takes the accent
                // attribute rather than one of the six analyzer colours.
                imageTintList = if (isTv) {
                    android.content.res.ColorStateList(
                        arrayOf(intArrayOf(android.R.attr.state_focused), intArrayOf()),
                        intArrayOf(
                            ColorblindPalette.focusFillText(context),
                            ColorblindPalette.focusAccent(context)
                        )
                    )
                } else {
                    android.content.res.ColorStateList.valueOf(
                        ColorblindPalette.focusAccent(context)
                    )
                }
            }
            itemView.findViewById<TextView>(R.id.txtCategoryName)?.text = getString(cat.nameRes)
            itemView.findViewById<TextView>(R.id.txtFileCount)?.text = if (cat.fileCount == 1L) getString(R.string.analyzer_file_count_singular, 1) else getString(R.string.analyzer_file_count_plural, cat.fileCount)
            itemView.findViewById<TextView>(R.id.txtCategorySize)?.text = Formatter.formatFileSize(v.context, cat.bytes)
            
            if (cat.fileCount > 0) {
                itemView.isFocusable = true
                itemView.isClickable = true
                itemView.alpha = 1.0f
                itemView.setOnClickListener {
                    val intent = Intent(requireContext(), FileBrowserActivity::class.java).apply {
                        putExtra(FileBrowserActivity.EXTRA_MOUNT_PATH, report.mountPath)
                        putExtra(FileBrowserActivity.EXTRA_STORAGE_ID, report.storageId)
                        putExtra(FileBrowserActivity.EXTRA_STORAGE_LABEL, (activity as? StorageAnalyzerActivity)?.getSelectedDriveLabel() ?: "")
                        putExtra(FileBrowserActivity.EXTRA_IS_CATEGORY_MODE, true)
                        putExtra(FileBrowserActivity.EXTRA_CATEGORY_NAME, getString(cat.nameRes))
                        putExtra(FileBrowserActivity.EXTRA_FILTER_TYPE, cat.filterType.ordinal)
                    }
                    startActivity(intent)
                }
            } else {
                itemView.isFocusable = false
                itemView.isClickable = false
                itemView.alpha = 0.5f
            }
            catContainer?.addView(itemView)
        }

        // Bridge focus explicitly through the items, skipping empty categories
        if (isTv && catContainer != null) {
            val focusableCats = mutableListOf<View>()
            for (i in 0 until catContainer.childCount) {
                val vCat = catContainer.getChildAt(i)
                if (vCat.isFocusable) focusableCats.add(vCat)
            }
            
            for (i in 0 until focusableCats.size) {
                val current = focusableCats[i]
                if (i > 0) current.nextFocusUpId = focusableCats[i - 1].id
                if (i < focusableCats.size - 1) current.nextFocusDownId = focusableCats[i + 1].id
            }

            val usageSummary = v.findViewById<View>(R.id.layoutUsageSummary)
            if (usageSummary != null && focusableCats.isNotEmpty()) {
                val firstCat = focusableCats.first()
                usageSummary.nextFocusDownId = firstCat.id
                firstCat.nextFocusUpId = usageSummary.id
            }
        }

        // Dynamic section headers tinting
        if (!isTv) {
            val primaryColor = ThemeColors.primary(v.context)
            v.findViewById<TextView>(R.id.labelSectionBreakdown)?.setTextColor(primaryColor)
            v.findViewById<TextView>(R.id.labelSectionTopFolders)?.setTextColor(primaryColor)
            v.findViewById<TextView>(R.id.labelSectionAppUsage)?.setTextColor(primaryColor)
        }

        // Top folders (if indexed)
        val showTopFolders = report.isIndexed && report.topFolders.isNotEmpty()
        v.findViewById<View>(R.id.labelSectionTopFolders)?.visibility = if (showTopFolders) View.VISIBLE else View.GONE
        v.findViewById<View>(R.id.cardTopFolders)?.visibility = if (showTopFolders) View.VISIBLE else View.GONE
        val folderContainer = v.findViewById<android.widget.LinearLayout>(R.id.layoutTopFolders)
        folderContainer?.removeAllViews()
        val maxSizeFolder = report.topFolders.maxOfOrNull { it.totalSize } ?: 1L
        report.topFolders.take(10).forEach { folder ->
            val l = if (isTv) R.layout.item_analyzer_folder_tv else R.layout.item_analyzer_folder
            val itemView = inflater.inflate(l, folderContainer, false)
            if (isTv) itemView.id = View.generateViewId()

            val segments = folder.folderPath.trimEnd('/').split("/")
            itemView.findViewById<TextView>(R.id.txtFolderName)?.text = when {
                segments.size >= 2 -> "…/${segments.takeLast(2).joinToString("/")}"
                else               -> folder.folderPath
            }
            itemView.findViewById<TextView>(R.id.txtFolderCount)?.text = if (folder.fileCount == 1L) getString(R.string.analyzer_file_count_singular, 1) else getString(R.string.analyzer_file_count_plural, folder.fileCount)
            itemView.findViewById<TextView>(R.id.txtFolderSize)?.text = Formatter.formatFileSize(v.context, folder.totalSize)
            itemView.findViewById<android.widget.ProgressBar>(R.id.progressFolder)?.apply {
                max = 1000
                progress = ((folder.totalSize.toFloat() / maxSizeFolder) * 1000).toInt()
            }
            itemView.setOnClickListener {
                val (sid, stype, volumeRoot) = za.kilowatch.ultimatefilemanager.indexing.IndexingRepository.resolveStorageForPath(folder.folderPath)
                startActivity(Intent(requireContext(), FileBrowserActivity::class.java).apply {
                    putExtra(FileBrowserActivity.EXTRA_MOUNT_PATH, volumeRoot)
                    putExtra(FileBrowserActivity.EXTRA_INITIAL_PATH, folder.folderPath)
                    putExtra(FileBrowserActivity.EXTRA_STORAGE_ID, sid)
                    putExtra(FileBrowserActivity.EXTRA_STORAGE_TYPE, stype)
                })
            }
            folderContainer?.addView(itemView)
        }

        // Bridge focus between folder items (TV only)
        if (isTv && folderContainer != null && folderContainer.childCount > 0) {
            for (i in 0 until folderContainer.childCount) {
                val item = folderContainer.getChildAt(i)
                if (!item.isFocusable) {
                    item.isFocusable = true
                    item.isFocusableInTouchMode = true
                }
                if (i > 0) item.nextFocusUpId = folderContainer.getChildAt(i - 1).id
                if (i < folderContainer.childCount - 1) item.nextFocusDownId = folderContainer.getChildAt(i + 1).id
            }
        }

        // App usage (if indexed)
        val showAppUsage = report.isIndexed && report.appUsage.isNotEmpty()
        v.findViewById<View>(R.id.labelSectionAppUsage)?.visibility = if (showAppUsage) View.VISIBLE else View.GONE
        v.findViewById<View>(R.id.cardAppUsage)?.visibility = if (showAppUsage) View.VISIBLE else View.GONE
        val appContainer = v.findViewById<android.widget.LinearLayout>(R.id.layoutAppUsage)
        appContainer?.removeAllViews()
        report.appUsage.forEach { app ->
            val l = if (isTv) R.layout.item_analyzer_app_usage_tv else R.layout.item_analyzer_app_usage
            val itemView = inflater.inflate(l, appContainer, false)
            if (isTv) itemView.id = View.generateViewId()

            itemView.findViewById<TextView>(R.id.txtAppName)?.text = getString(app.nameRes)
            itemView.findViewById<TextView>(R.id.txtAppSize)?.text = Formatter.formatFileSize(v.context, app.totalBytes)
            itemView.findViewById<TextView>(R.id.txtAppFileCount)?.text = if (app.fileCount == 1) getString(R.string.analyzer_file_count_singular, 1) else getString(R.string.analyzer_file_count_plural, app.fileCount)
            
            appContainer?.addView(itemView)
        }

        // Bridge focus between app items (TV only)
        if (isTv && appContainer != null && appContainer.childCount > 0) {
            for (i in 0 until appContainer.childCount) {
                val item = appContainer.getChildAt(i)
                if (!item.isFocusable) {
                    item.isFocusable = true
                    item.isFocusableInTouchMode = true
                }
                if (i > 0) item.nextFocusUpId = appContainer.getChildAt(i - 1).id
                if (i < appContainer.childCount - 1) item.nextFocusDownId = appContainer.getChildAt(i + 1).id
            }
        }

        // Connect folders to apps (TV only)
        if (isTv && folderContainer != null && appContainer != null && 
            folderContainer.childCount > 0 && appContainer.childCount > 0) {
            val lastFolder = folderContainer.getChildAt(folderContainer.childCount - 1)
            val firstApp = appContainer.getChildAt(0)
            lastFolder.nextFocusDownId = firstApp.id
            firstApp.nextFocusUpId = lastFolder.id
        }
    }


}

/* ── Large Files Tab ─────────────────────────────────────────────────────── */
class LargeFilesTabFragment : AnalyzerTabFragment() {

    private var largeFileAdapter: AnalyzerLargeFileAdapter? = null

    companion object { fun newInstance() = LargeFilesTabFragment() }

    override fun onCreateView(inf: LayoutInflater, container: ViewGroup?, state: Bundle?): View =
        inf.inflate(R.layout.fragment_analyzer_list, container, false)

    override fun bindReport(report: AnalyzerReport) {
        val v = view ?: return
        showNotIndexedIfNeeded(v, report)
        if (!report.isIndexed) return
        val adapter = AnalyzerLargeFileAdapter(
            items = report.largeFiles,
            isTv = isTv,
            onClick = { file ->
                // Open file via FileBrowserActivity at its folder
                val (sid, stype, volumeRoot) = za.kilowatch.ultimatefilemanager.indexing.IndexingRepository.resolveStorageForPath(file.folderPath)
                startActivity(Intent(requireContext(), FileBrowserActivity::class.java).apply {
                    putExtra(FileBrowserActivity.EXTRA_MOUNT_PATH, volumeRoot)
                    putExtra(FileBrowserActivity.EXTRA_INITIAL_PATH, file.folderPath)
                    putExtra(FileBrowserActivity.EXTRA_FOCUS_PATH, file.path)
                    putExtra(FileBrowserActivity.EXTRA_STORAGE_ID, report.storageId.ifEmpty { sid })
                    putExtra(FileBrowserActivity.EXTRA_STORAGE_LABEL, (activity as? StorageAnalyzerActivity)?.getSelectedDriveLabel() ?: "")
                    putExtra(FileBrowserActivity.EXTRA_STORAGE_TYPE, stype)
                })
            },
            onLongClick = { file, _ ->
                (activity as? LargeFilesTabHost)?.showLargeFileActionDialog(file)
                true
            }
        )
        largeFileAdapter = adapter
        (activity as? LargeFilesTabHost)?.registerLargeFileAdapter(adapter)
        makeRecycler(v, R.id.recyclerAnalyzerList).adapter = adapter
    }

    fun removeFile(file: FileIndex) {
        largeFileAdapter?.removeItem(file)
    }

    fun removeFiles(paths: Set<String>) {
        largeFileAdapter?.removeFiles(paths)
    }
}

/* ── Duplicates Tab ──────────────────────────────────────────────────────── */
class DuplicatesTabFragment : AnalyzerTabFragment() {

    private val viewModel: StorageAnalyzerViewModel by lazy {
        androidx.lifecycle.ViewModelProvider(requireActivity())[StorageAnalyzerViewModel::class.java]
    }
    private var duplicateAdapter: AnalyzerDuplicateAdapter? = null
    private var filteredGroups: List<DuplicateGroup> = emptyList()

    companion object { fun newInstance() = DuplicatesTabFragment() }

    override fun onCreateView(inf: LayoutInflater, container: ViewGroup?, state: Bundle?): View =
        inf.inflate(R.layout.fragment_analyzer_list, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        if (isTv) {
            DuplicateCleanerUiHelper.applyTvActionButtonStyle(view.findViewById(R.id.btnResetDupFilter), primary = true)
            DuplicateCleanerUiHelper.applyTvActionButtonStyle(view.findViewById(R.id.btnCancelScan), danger = true)
            DuplicateCleanerUiHelper.applyTvActionButtonStyle(view.findViewById(R.id.btnClearSelection))
            DuplicateCleanerUiHelper.applyTvActionButtonStyle(view.findViewById(R.id.btnSelectAllDuplicates), primary = true)
        }

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    viewModel.isDuplicateScanRunning.collectLatest { running: Boolean ->
                        view.findViewById<View>(R.id.layoutVerifying)?.visibility =
                            if (running) View.VISIBLE else View.GONE
                    }
                }
                launch {
                    viewModel.scanProgress.collectLatest { progress ->
                        val txt = view.findViewById<TextView>(R.id.txtVerifying) ?: return@collectLatest
                        txt.text = if (progress != null && progress.second > 0) {
                            getString(R.string.dup_scan_progress_count, progress.first, progress.second)
                        } else {
                            getString(R.string.analyzer_dup_verifying)
                        }
                    }
                }
                launch {
                    viewModel.detectionMethod.collectLatest {
                        refreshFilterBar(view)
                    }
                }
                launch {
                    viewModel.minSizeBytes.collectLatest {
                        refreshFilterBar(view)
                        viewModel.report.value?.let { bindFilteredGroups(view, it) }
                    }
                }
            }
        }

        view.findViewById<View>(R.id.btnCancelScan)?.setOnClickListener {
            viewModel.cancelDuplicateScan()
            Toast.makeText(it.context, R.string.dup_scan_cancelled, Toast.LENGTH_SHORT).show()
        }

        view.findViewById<View>(R.id.btnResetDupFilter)?.setOnClickListener {
            viewModel.setMinSizeBytes(0L)
            viewModel.setDetectionMethod(DuplicateRetentionManager.DuplicateDetectionMethod.SIZE_AND_NAME)
        }

        view.findViewById<View>(R.id.btnSelectAllDuplicates)?.setOnClickListener {
            val host = activity as? DuplicateTabHost ?: return@setOnClickListener
            val adapter = duplicateAdapter ?: return@setOnClickListener
            val ctx = it.context
            val policy = DuplicateRetentionManager.getStrategy(ctx)
            if (policy != null) {
                adapter.selectAllDuplicates(policy)
                updateControls()
            } else {
                host.showStrategyDialog { chosenPolicy ->
                    adapter.selectAllDuplicates(chosenPolicy)
                    updateControls()
                }
            }
        }

        view.findViewById<View>(R.id.btnClearSelection)?.setOnClickListener {
            duplicateAdapter?.clearSelection()
            updateControls()
        }
    }

    private fun refreshFilterBar(v: View) {
        val filterBar = v.findViewById<View>(R.id.layoutDuplicateFilters) ?: return
        DuplicateCleanerUiHelper.bindFilterBar(
            root = filterBar,
            isTv = isTv,
            currentMethod = viewModel.detectionMethod.value,
            currentMinBytes = viewModel.minSizeBytes.value,
            onMethodSelected = { method -> viewModel.setDetectionMethod(method) },
            onMinSizeSelected = { bytes -> viewModel.setMinSizeBytes(bytes) }
        )
    }

    fun updateControls() {
        val v = view ?: return
        val ctx = context ?: return
        val layoutControls = v.findViewById<View>(R.id.layoutDuplicateControls)
        val txtSummary = v.findViewById<TextView>(R.id.txtDuplicateSummary)
        val btnClear = v.findViewById<View>(R.id.btnClearSelection)
        val btnSelectAll = v.findViewById<View>(R.id.btnSelectAllDuplicates)

        if (filteredGroups.isEmpty()) {
            layoutControls?.visibility = View.GONE
            return
        }

        layoutControls?.visibility = View.VISIBLE
        val totalWasted = filteredGroups.sumOf { it.wastedBytes }
        txtSummary?.text = getString(
            R.string.analyzer_duplicate_summary,
            filteredGroups.size,
            Formatter.formatFileSize(ctx, totalWasted)
        )

        val checkedCount = duplicateAdapter?.checkedFiles?.size ?: 0
        btnClear?.visibility = if (checkedCount > 0) View.VISIBLE else View.GONE
        btnSelectAll?.visibility = View.VISIBLE
    }

    override fun bindReport(report: AnalyzerReport) {
        val v = view ?: return
        showNotIndexedIfNeeded(v, report)
        v.findViewById<View>(R.id.layoutDuplicateFilters)?.visibility =
            if (report.isIndexed) View.VISIBLE else View.GONE
        if (!report.isIndexed) return

        refreshFilterBar(v)
        bindFilteredGroups(v, report)
    }

    private fun bindFilteredGroups(v: View, report: AnalyzerReport) {
        filteredGroups = DuplicateCleanerUiHelper.filterGroupsByMinSize(
            report.duplicateGroups,
            viewModel.minSizeBytes.value
        )

        val emptyLayout = v.findViewById<View>(R.id.layoutEmptyState)
        val emptyTitle = v.findViewById<TextView>(R.id.txtListEmptyState)
        val emptyDesc = v.findViewById<TextView>(R.id.txtListEmptyDesc)
        val btnReset = v.findViewById<View>(R.id.btnResetDupFilter)
        val recycler = makeRecycler(v, R.id.recyclerAnalyzerList)

        val isFilteredOut = report.duplicateGroups.isNotEmpty() && filteredGroups.isEmpty()
        val isEmpty = filteredGroups.isEmpty()

        emptyLayout?.visibility = if (isEmpty) View.VISIBLE else View.GONE
        emptyTitle?.visibility = if (isEmpty) View.VISIBLE else View.GONE
        recycler.visibility = if (isEmpty) View.GONE else View.VISIBLE
        if (isEmpty) {
            if (isFilteredOut || viewModel.minSizeBytes.value > 0L) {
                emptyTitle?.setText(R.string.dup_empty_filtered_title)
                emptyDesc?.setText(R.string.dup_empty_filtered_message)
                btnReset?.visibility = View.VISIBLE
            } else {
                emptyTitle?.setText(R.string.no_duplicates_found_title)
                emptyDesc?.setText(R.string.analyzer_empty_state_desc)
                btnReset?.visibility = View.GONE
            }
            v.findViewById<View>(R.id.layoutDuplicateControls)?.visibility = View.GONE
            duplicateAdapter?.submitList(emptyList())
            duplicateAdapter?.reconcileSelectionWithVisibleGroups(emptyList())
            (activity as? DuplicateTabHost)?.updateDuplicateFabState()
            return
        }

        btnReset?.visibility = View.GONE

        val adapter = duplicateAdapter ?: AnalyzerDuplicateAdapter(filteredGroups, isTv).also { created ->
            duplicateAdapter = created
            created.onFileInfoClick = { file, group ->
                val act = activity as? AppCompatActivity
                if (act != null) {
                    DuplicateCleanerUiHelper.showFileActionsDialog(
                        activity = act,
                        scope = viewLifecycleOwner.lifecycleScope,
                        isTv = isTv,
                        file = file,
                        group = group,
                        onFileDeleted = { deletedFile ->
                            removeSingleFileFromAdapter(deletedFile)
                        },
                        onMissingFile = { missingFile ->
                            removeSingleFileFromAdapter(missingFile)
                        }
                    )
                }
            }
            (activity as? DuplicateTabHost)?.registerDuplicateAdapter(created)
            recycler.adapter = created
        }

        adapter.submitList(filteredGroups)
        adapter.reconcileSelectionWithVisibleGroups(filteredGroups)
        if (recycler.adapter !== adapter) {
            recycler.adapter = adapter
        }
        updateControls()
        (activity as? DuplicateTabHost)?.updateDuplicateFabState()
    }

    private fun removeSingleFileFromAdapter(file: za.kilowatch.ultimatefilemanager.indexing.FileIndex) {
        val adapter = duplicateAdapter ?: return
        val removedSet = setOf(file.path)
        adapter.removeFiles(removedSet)
        viewModel.pruneDeletedDuplicateFiles(removedSet)
        filteredGroups = filteredGroups.mapNotNull { g ->
            val remaining = g.files.filter { it.path != file.path }
            if (remaining.size < 2) null
            else g.copy(files = remaining, wastedBytes = remaining.sumOf { it.size } - remaining.minOf { it.size })
        }
        view?.let { v ->
            if (filteredGroups.isEmpty()) {
                v.findViewById<View>(R.id.layoutEmptyState)?.visibility = View.VISIBLE
                v.findViewById<View>(R.id.layoutDuplicateControls)?.visibility = View.GONE
            }
        }
        updateControls()
        (activity as? DuplicateTabHost)?.updateDuplicateFabState()
    }
}

/* ── Incomplete Downloads Tab ───────────────────────────────────────────── */
class IncompleteTabFragment : AnalyzerTabFragment() {

    private var incompleteAdapter: AnalyzerIncompleteAdapter? = null

    companion object { fun newInstance() = IncompleteTabFragment() }

    override fun onCreateView(inf: LayoutInflater, container: ViewGroup?, state: Bundle?): View =
        inf.inflate(R.layout.fragment_analyzer_list, container, false)

    override fun bindReport(report: AnalyzerReport) {
        val v = view ?: return
        showNotIndexedIfNeeded(v, report)
        if (!report.isIndexed) return

        val empty = report.incompleteFiles.isEmpty()
        v.findViewById<View>(R.id.layoutEmptyState)?.visibility = if (empty) View.VISIBLE else View.GONE
        v.findViewById<TextView>(R.id.txtListEmptyState)?.text = getString(R.string.analyzer_no_incomplete_files)
        v.findViewById<View>(R.id.layoutDuplicateControls)?.visibility = View.GONE

        if (empty) {
            incompleteAdapter = null
            v.findViewById<RecyclerView>(R.id.recyclerAnalyzerList)?.visibility = View.GONE
            return
        }

        v.findViewById<RecyclerView>(R.id.recyclerAnalyzerList)?.visibility = View.VISIBLE
        val adapter = AnalyzerIncompleteAdapter(
            items = report.incompleteFiles,
            isTv = isTv,
            onClick = { file ->
                val (sid, stype, volumeRoot) = za.kilowatch.ultimatefilemanager.indexing.IndexingRepository.resolveStorageForPath(file.folderPath)
                startActivity(Intent(requireContext(), FileBrowserActivity::class.java).apply {
                    putExtra(FileBrowserActivity.EXTRA_MOUNT_PATH, volumeRoot)
                    putExtra(FileBrowserActivity.EXTRA_INITIAL_PATH, file.folderPath)
                    putExtra(FileBrowserActivity.EXTRA_FOCUS_PATH, file.path)
                    putExtra(FileBrowserActivity.EXTRA_STORAGE_ID, report.storageId.ifEmpty { sid })
                    putExtra(FileBrowserActivity.EXTRA_STORAGE_LABEL, (activity as? StorageAnalyzerActivity)?.getSelectedDriveLabel() ?: "")
                    putExtra(FileBrowserActivity.EXTRA_STORAGE_TYPE, stype)
                })
            },
            onLongClick = { file, _ ->
                (activity as? LargeFilesTabHost)?.showLargeFileActionDialog(file)
                true
            }
        )
        incompleteAdapter = adapter
        makeRecycler(v, R.id.recyclerAnalyzerList).adapter = adapter
    }

    fun removeFile(file: FileIndex) {
        val nowEmpty = incompleteAdapter?.removeItem(file) ?: return
        if (nowEmpty) {
            incompleteAdapter = null
            val v = view ?: return
            v.findViewById<View>(R.id.layoutEmptyState)?.visibility = View.VISIBLE
            v.findViewById<RecyclerView>(R.id.recyclerAnalyzerList)?.visibility = View.GONE
        }
    }
}

/* ── Junk & Old Tab ──────────────────────────────────────────────────────── */
class JunkOldTabFragment : AnalyzerTabFragment() {

    private var junkOldAdapter: AnalyzerJunkOldAdapter? = null

    companion object { fun newInstance() = JunkOldTabFragment() }

    override fun onCreateView(inf: LayoutInflater, container: ViewGroup?, state: Bundle?): View =
        inf.inflate(R.layout.fragment_analyzer_list, container, false)

    override fun bindReport(report: AnalyzerReport) {
        val v = view ?: return
        showNotIndexedIfNeeded(v, report)
        if (!report.isIndexed) return

        val empty = report.junkReport.files.isEmpty() && report.oldFiles.isEmpty()
        v.findViewById<View>(R.id.layoutEmptyState)?.visibility = if (empty) View.VISIBLE else View.GONE
        v.findViewById<TextView>(R.id.txtListEmptyState)?.text = getString(R.string.analyzer_no_junk_old_files)
        v.findViewById<View>(R.id.layoutDuplicateControls)?.visibility = View.GONE

        if (empty) {
            junkOldAdapter = null
            v.findViewById<RecyclerView>(R.id.recyclerAnalyzerList)?.visibility = View.GONE
            return
        }

        v.findViewById<RecyclerView>(R.id.recyclerAnalyzerList)?.visibility = View.VISIBLE
        val adapter = AnalyzerJunkOldAdapter(
            context = requireContext(),
            junkFiles = report.junkReport.files,
            oldFiles = report.oldFiles,
            isTv = isTv,
            onClick = { file ->
                val (sid, stype, volumeRoot) = za.kilowatch.ultimatefilemanager.indexing.IndexingRepository.resolveStorageForPath(file.folderPath)
                startActivity(Intent(requireContext(), FileBrowserActivity::class.java).apply {
                    putExtra(FileBrowserActivity.EXTRA_MOUNT_PATH, volumeRoot)
                    putExtra(FileBrowserActivity.EXTRA_INITIAL_PATH, file.folderPath)
                    putExtra(FileBrowserActivity.EXTRA_FOCUS_PATH, file.path)
                    putExtra(FileBrowserActivity.EXTRA_STORAGE_ID, report.storageId.ifEmpty { sid })
                    putExtra(FileBrowserActivity.EXTRA_STORAGE_LABEL, (activity as? StorageAnalyzerActivity)?.getSelectedDriveLabel() ?: "")
                    putExtra(FileBrowserActivity.EXTRA_STORAGE_TYPE, stype)
                })
            },
            onLongClick = { file, _ ->
                (activity as? LargeFilesTabHost)?.showLargeFileActionDialog(file)
                true
            }
        )
        junkOldAdapter = adapter
        makeRecycler(v, R.id.recyclerAnalyzerList).adapter = adapter
    }

    fun removeFile(file: FileIndex) {
        val nowEmpty = junkOldAdapter?.removeItem(file) ?: return
        if (nowEmpty) {
            junkOldAdapter = null
            val v = view ?: return
            v.findViewById<View>(R.id.layoutEmptyState)?.visibility = View.VISIBLE
            v.findViewById<RecyclerView>(R.id.recyclerAnalyzerList)?.visibility = View.GONE
        }
    }
}

/* ── Suggestions Tab ─────────────────────────────────────────────────────── */
class SuggestionsTabFragment : AnalyzerTabFragment() {

    companion object { fun newInstance() = SuggestionsTabFragment() }

    override fun onCreateView(inf: LayoutInflater, container: ViewGroup?, state: Bundle?): View =
        inf.inflate(R.layout.fragment_analyzer_list, container, false)

    override fun bindReport(report: AnalyzerReport) {
        val v = view ?: return
        showNotIndexedIfNeeded(v, report)
        if (!report.isIndexed) return
        v.findViewById<View>(R.id.layoutEmptyState)?.visibility = View.GONE
        v.findViewById<RecyclerView>(R.id.recyclerAnalyzerList)?.visibility = View.VISIBLE
        makeRecycler(v, R.id.recyclerAnalyzerList).adapter =
            AnalyzerRecommendationAdapter(report.recommendations, isTv) { rec ->
                // Navigate to relevant tab
                val activity = activity as? StorageAnalyzerActivity ?: return@AnalyzerRecommendationAdapter
                val tab = if (rec.targetTab != -1) rec.targetTab else StorageAnalyzerActivity.TAB_JUNK
                activity.findViewById<ViewPager2>(R.id.viewPager)?.currentItem = tab
            }
    }
}

/** Helper extension for tab fragments. */
fun AnalyzerTabFragment.showNotIndexedIfNeeded(v: View, report: AnalyzerReport) {
    val banner = v.findViewById<TextView>(R.id.txtListNotIndexed)
    val card = v.findViewById<View>(R.id.layoutNotIndexed)
    if (!report.isIndexed) {
        banner?.visibility = View.VISIBLE
        card?.visibility = View.VISIBLE
        banner?.text = v.context.getString(R.string.analyzer_not_indexed_tab)
        v.findViewById<RecyclerView>(R.id.recyclerAnalyzerList)?.visibility = View.GONE
        v.findViewById<View>(R.id.layoutEmptyState)?.visibility = View.GONE
    } else {
        banner?.visibility = View.GONE
        card?.visibility = View.GONE
        v.findViewById<RecyclerView>(R.id.recyclerAnalyzerList)?.visibility = View.VISIBLE
    }
}
