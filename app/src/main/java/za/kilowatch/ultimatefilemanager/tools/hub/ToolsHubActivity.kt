package za.kilowatch.ultimatefilemanager.tools.hub

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.ChipGroup
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.settings.LocaleHelper
import za.kilowatch.ultimatefilemanager.settings.ThemeHelper
import za.kilowatch.ultimatefilemanager.tools.common.ToolLauncher
import za.kilowatch.ultimatefilemanager.tools.common.ToolPreferencesManager
import za.kilowatch.ultimatefilemanager.tools.model.SearchableTool
import za.kilowatch.ultimatefilemanager.tools.model.ToolCatalog
import za.kilowatch.ultimatefilemanager.tools.model.ToolCategory
import za.kilowatch.ultimatefilemanager.tools.model.ToolIds
import za.kilowatch.ultimatefilemanager.tools.model.ToolSearchEngine
import za.kilowatch.ultimatefilemanager.util.DeviceUtils
import za.kilowatch.ultimatefilemanager.util.safeDismiss

/**
 * Unified Tools Hub (Mobile + Android TV) with instant search bar, category filtering,
 * recently used quick section, and direct launching of all 36 Issue #98 tools + existing utilities.
 */
class ToolsHubActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_PRESELECTED_PATHS = "extra_preselected_paths"
    }

    private var isTv = false
    private var preselectedPaths: ArrayList<String> = arrayListOf()
    private var selectedCategory: ToolCategory? = null
    private var currentQuery: String = ""

    private lateinit var allSearchableTools: List<SearchableTool>
    private lateinit var adapter: ToolsHubAdapter
    private lateinit var recyclerTools: RecyclerView
    private lateinit var edtSearch: EditText
    private lateinit var btnClearSearch: View
    private lateinit var layoutEmptyState: View
    private lateinit var txtEmptyMessage: TextView
    private var tvCategoryButtons: List<Pair<MaterialButton, ToolCategory?>> = emptyList()
    private var tvOptionsDialog: AlertDialog? = null

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(LocaleHelper.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeHelper.applyTheme(this)
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        isTv = DeviceUtils.isTvDevice(this)
        setContentView(if (isTv) R.layout.activity_tools_hub_tv else R.layout.activity_tools_hub)

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main)) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        preselectedPaths = intent.getStringArrayListExtra(EXTRA_PRESELECTED_PATHS) ?: arrayListOf()

        allSearchableTools = ToolCatalog.allTools
            .filter { !isTv || it.id != ToolIds.UTIL_SCANNER }
            .map { def ->
                SearchableTool(
                    definition = def,
                    title = getString(def.titleRes),
                    subtitle = getString(def.subtitleRes),
                    keywords = getString(def.keywordsRes),
                    categoryLabel = categoryTitle(def.category)
                )
            }

        findViewById<View>(R.id.btnBack).setOnClickListener { finish() }
        edtSearch = findViewById(R.id.edtSearch)
        btnClearSearch = findViewById(R.id.btnClearSearch)
        layoutEmptyState = findViewById(R.id.layoutEmptyState)
        txtEmptyMessage = findViewById(R.id.txtEmptyMessage)
        recyclerTools = findViewById(R.id.recyclerTools)

        val spanCount = if (isTv) 3 else 2
        val gridLayoutManager = GridLayoutManager(this, spanCount)
        adapter = ToolsHubAdapter(
            isTv = isTv,
            spanCount = spanCount,
            onTopRowFocusUp = if (isTv) { { focusActiveTvCategoryButton() } } else null,
            onPinToggle = if (!isTv) { { tool -> togglePinTool(tool) } } else null,
            onTvCardOptions = if (isTv) { { tool, isPinned -> showTvToolOptionsDialog(tool, isPinned) } } else null
        ) { tool -> launchTool(tool) }
        gridLayoutManager.spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() {
            override fun getSpanSize(position: Int): Int {
                return if (adapter.getItemViewType(position) == ToolsHubAdapter.TYPE_HEADER) spanCount else 1
            }
        }
        recyclerTools.layoutManager = gridLayoutManager
        recyclerTools.adapter = adapter

        setupSearch()
        setupCategories()
        if (isTv && tvCategoryButtons.isNotEmpty()) {
            tvCategoryButtons.first().first.post {
                if (!isFinishing && !isDestroyed) {
                    tvCategoryButtons.first().first.requestFocus()
                }
            }
        }
    }

    private var lastSubmittedIds: List<String> = emptyList()

    override fun onResume() {
        super.onResume()
        refreshList()
    }

    override fun onDestroy() {
        tvOptionsDialog.safeDismiss(this)
        tvOptionsDialog = null
        recyclerTools.adapter = null
        super.onDestroy()
    }

    private fun setupSearch() {
        edtSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                currentQuery = s?.toString() ?: ""
                btnClearSearch.visibility = if (currentQuery.isNotEmpty()) View.VISIBLE else View.GONE
                refreshList()
            }
        })

        val clearAction = View.OnClickListener {
            edtSearch.setText("")
            edtSearch.clearFocus()
            if (isTv) {
                focusActiveTvCategoryButton()
            }
        }
        btnClearSearch.setOnClickListener(clearAction)
        findViewById<View>(R.id.btnEmptyClearSearch).setOnClickListener(clearAction)
        if (isTv) {
            findViewById<View>(R.id.btnEmptyClearSearch).setOnKeyListener { _, keyCode, event ->
                if (event.action == android.view.KeyEvent.ACTION_DOWN && keyCode == android.view.KeyEvent.KEYCODE_DPAD_UP) {
                    focusActiveTvCategoryButton()
                } else {
                    false
                }
            }
        }

        if (isTv) {
            val searchCard = findViewById<com.google.android.material.card.MaterialCardView>(R.id.cardTvSearch)
            edtSearch.setOnFocusChangeListener { _, hasFocus ->
                searchCard?.strokeColor = if (hasFocus) {
                    za.kilowatch.ultimatefilemanager.settings.ColorblindPalette.focusFill(this)
                } else {
                    getColor(R.color.tv_glass_border)
                }
            }
        }
    }

    private fun focusActiveTvCategoryButton(): Boolean {
        if (!isTv || tvCategoryButtons.isEmpty()) return false
        recyclerTools.scrollToPosition(0)
        val target = tvCategoryButtons.firstOrNull { it.second == selectedCategory }?.first
            ?: tvCategoryButtons.first().first
        return target.requestFocus()
    }

    private fun setupCategories() {
        if (isTv) {
            tvCategoryButtons = listOf(
                findViewById<MaterialButton>(R.id.btnTvCatAll) to null,
                findViewById<MaterialButton>(R.id.btnTvCatPdf) to ToolCategory.PDF,
                findViewById<MaterialButton>(R.id.btnTvCatImage) to ToolCategory.IMAGE,
                findViewById<MaterialButton>(R.id.btnTvCatVideo) to ToolCategory.VIDEO,
                findViewById<MaterialButton>(R.id.btnTvCatAudio) to ToolCategory.AUDIO,
                findViewById<MaterialButton>(R.id.btnTvCatUtility) to ToolCategory.UTILITY
            )
            fun updateSelectedState() {
                tvCategoryButtons.forEach { (btn, cat) -> btn.isSelected = (cat == selectedCategory) }
            }
            tvCategoryButtons.forEach { (btn, cat) ->
                btn.setOnClickListener {
                    selectedCategory = cat
                    updateSelectedState()
                    recyclerTools.scrollToPosition(0)
                    refreshList()
                }
            }
            updateSelectedState()
        } else {
            val chipGroup = findViewById<ChipGroup>(R.id.chipGroupCategories)
            chipGroup.setOnCheckedStateChangeListener { _, checkedIds ->
                val id = checkedIds.firstOrNull()
                selectedCategory = when (id) {
                    R.id.chipCatPdf -> ToolCategory.PDF
                    R.id.chipCatImage -> ToolCategory.IMAGE
                    R.id.chipCatVideo -> ToolCategory.VIDEO
                    R.id.chipCatAudio -> ToolCategory.AUDIO
                    R.id.chipCatUtility -> ToolCategory.UTILITY
                    else -> null
                }
                refreshList()
            }
        }
    }

    private fun refreshList() {
        val filtered = ToolSearchEngine.filter(allSearchableTools, currentQuery, selectedCategory)
        if (filtered.isEmpty()) {
            recyclerTools.visibility = View.GONE
            layoutEmptyState.visibility = View.VISIBLE
            val cat = selectedCategory
            txtEmptyMessage.text = if (cat != null && currentQuery.isNotBlank()) {
                getString(R.string.tools_hub_no_results_in_category, currentQuery.trim(), categoryTitle(cat))
            } else {
                getString(R.string.tools_hub_no_results, currentQuery.trim())
            }
            lastSubmittedIds = emptyList()
            return
        }

        recyclerTools.visibility = View.VISIBLE
        layoutEmptyState.visibility = View.GONE

        val rows = mutableListOf<ToolsHubRow>()
        val pinnedIds = ToolPreferencesManager.getPinnedToolIds(this).toSet()

        // When user typed a search query, preserve ToolSearchEngine relevance ordering directly
        // so an exact title match in Audio/Utility isn't buried beneath weak keyword matches in PDF.
        if (currentQuery.isNotBlank()) {
            filtered.forEach { rows.add(ToolsHubRow.ToolCard(it, isPinned = it.definition.id in pinnedIds)) }
        } else {
            // Show "Recently Used" quick section only on unfiltered "All" view
            if (selectedCategory == null) {
                val recentIds = ToolPreferencesManager.getRecentToolIds(this)
                val recentTools = recentIds.mapNotNull { id -> allSearchableTools.firstOrNull { it.definition.id == id } }
                if (recentTools.isNotEmpty()) {
                    rows.add(ToolsHubRow.SectionHeader(getString(R.string.tools_hub_section_recent)))
                    recentTools.forEach {
                        rows.add(ToolsHubRow.ToolCard(it, isRecent = true, isPinned = it.definition.id in pinnedIds))
                    }
                }
            }

            // Group remaining tools by category in canonical order
            val orderedCategories = listOf(
                ToolCategory.PDF,
                ToolCategory.IMAGE,
                ToolCategory.VIDEO,
                ToolCategory.AUDIO,
                ToolCategory.UTILITY
            )
            for (cat in orderedCategories) {
                val catTools = filtered.filter { it.definition.category == cat }
                if (catTools.isNotEmpty()) {
                    rows.add(ToolsHubRow.SectionHeader(categoryTitle(cat)))
                    catTools.forEach {
                        rows.add(ToolsHubRow.ToolCard(it, isPinned = it.definition.id in pinnedIds))
                    }
                }
            }
        }

        val newKeys = rows.map {
            when (it) {
                is ToolsHubRow.SectionHeader -> "H:${it.title}"
                is ToolsHubRow.ToolCard -> "${if (it.isRecent) "R:" else "T:"}${it.tool.definition.id}:${if (it.isPinned) "1" else "0"}"
            }
        }
        if (newKeys != lastSubmittedIds) {
            lastSubmittedIds = newKeys
            adapter.submitRows(rows)
        }
    }

    private fun togglePinTool(tool: SearchableTool) {
        val nowPinned = ToolPreferencesManager.togglePinTool(this, tool.definition.id)
        refreshList()
        val msgRes = if (nowPinned) R.string.tool_pinned_toast else R.string.tool_unpinned_toast
        Toast.makeText(this, getString(msgRes, tool.title), Toast.LENGTH_SHORT).show()
    }

    private fun showTvToolOptionsDialog(tool: SearchableTool, isPinned: Boolean) {
        if (isFinishing || isDestroyed) return
        tvOptionsDialog.safeDismiss(this)
        tvOptionsDialog = null

        val density = resources.displayMetrics.density
        val dialogWidth = (650 * density).toInt()
        val pad = (24 * density).toInt()
        val btnHeight = (48 * density).toInt()
        val btnGap = (10 * density).toInt()
        val btnTextColors = ContextCompat.getColorStateList(this, R.color.tv_button_text_selector)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = ViewGroup.LayoutParams(dialogWidth, ViewGroup.LayoutParams.WRAP_CONTENT)
            minimumWidth = dialogWidth
            setBackgroundResource(R.drawable.bg_dialog_glass)
            setPadding(pad, pad, pad, pad)
        }

        val titleView = TextView(this).apply {
            text = tool.title
            setTextColor(getColor(R.color.tv_text_primary))
            textSize = 20f
            typeface = Typeface.create("sans-serif-bold", Typeface.NORMAL)
        }
        val subtitleView = TextView(this).apply {
            text = tool.subtitle
            setTextColor(getColor(R.color.tv_text_secondary))
            textSize = 14f
            setPadding(0, (6 * density).toInt(), 0, (18 * density).toInt())
        }

        fun makeTvButton(label: String, bgRes: Int, bottomMargin: Int): Button = Button(this).apply {
            text = label
            isAllCaps = false
            textSize = 15f
            gravity = Gravity.CENTER
            isFocusable = true
            isClickable = true
            setBackgroundResource(bgRes)
            if (btnTextColors != null) setTextColor(btnTextColors)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                btnHeight
            ).apply { this.bottomMargin = bottomMargin }
        }

        val btnOpen = makeTvButton(getString(R.string.tool_open), R.drawable.selector_tv_button_yellow, btnGap).apply {
            typeface = Typeface.create("sans-serif-bold", Typeface.BOLD)
        }
        val pinLabel = getString(if (isPinned) R.string.tool_unpin_from_main_menu else R.string.tool_pin_to_main_menu)
        val btnPin = makeTvButton(pinLabel, R.drawable.selector_tv_button, btnGap)
        val btnCancel = makeTvButton(getString(R.string.cancel), R.drawable.selector_tv_button, 0)

        root.addView(titleView)
        root.addView(subtitleView)
        root.addView(btnOpen)
        root.addView(btnPin)
        root.addView(btnCancel)

        val dialog = MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(root)
            .create()
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        btnOpen.setOnClickListener {
            dialog.safeDismiss(this)
            launchTool(tool)
        }
        btnPin.setOnClickListener {
            dialog.safeDismiss(this)
            togglePinTool(tool)
        }
        btnCancel.setOnClickListener { dialog.safeDismiss(this) }
        dialog.setOnDismissListener {
            if (tvOptionsDialog === dialog) tvOptionsDialog = null
        }

        dialog.setOnShowListener {
            btnOpen.requestFocus()
        }
        tvOptionsDialog = dialog
        dialog.show()
    }

    private fun categoryTitle(category: ToolCategory): String = when (category) {
        ToolCategory.PDF -> getString(R.string.tools_hub_cat_pdf)
        ToolCategory.IMAGE -> getString(R.string.tools_hub_cat_image)
        ToolCategory.VIDEO -> getString(R.string.tools_hub_cat_video)
        ToolCategory.AUDIO -> getString(R.string.tools_hub_cat_audio)
        ToolCategory.UTILITY -> getString(R.string.tools_hub_cat_utility)
    }

    private fun compatiblePreselected(tool: SearchableTool): ArrayList<String> {
        val exts = tool.definition.allowedExtensions
        if (exts.isEmpty()) return arrayListOf()
        return ArrayList(preselectedPaths.filter { path ->
            path.substringAfterLast('.', "").lowercase() in exts
        })
    }

    private fun launchTool(tool: SearchableTool) {
        ToolLauncher.launch(this, tool.definition.id, compatiblePreselected(tool))
    }
}
