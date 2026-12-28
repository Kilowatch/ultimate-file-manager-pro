package za.kilowatch.ultimatefilemanager.tools.hub

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.ChipGroup
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.scanner.DocumentScannerActivity
import za.kilowatch.ultimatefilemanager.settings.LocaleHelper
import za.kilowatch.ultimatefilemanager.settings.ThemeHelper
import za.kilowatch.ultimatefilemanager.storage.StorageAnalyzerActivity
import za.kilowatch.ultimatefilemanager.tools.audio.AudioConvertActivity
import za.kilowatch.ultimatefilemanager.tools.audio.AudioToolsActivity
import za.kilowatch.ultimatefilemanager.tools.common.ToolPreferencesManager
import za.kilowatch.ultimatefilemanager.tools.image.BackgroundRemoverActivity
import za.kilowatch.ultimatefilemanager.tools.image.ImageOcrActivity
import za.kilowatch.ultimatefilemanager.tools.image.PhotoCollageActivity
import za.kilowatch.ultimatefilemanager.tools.image.PhotoQrScannerActivity
import za.kilowatch.ultimatefilemanager.tools.model.SearchableTool
import za.kilowatch.ultimatefilemanager.tools.model.ToolCatalog
import za.kilowatch.ultimatefilemanager.tools.model.ToolCategory
import za.kilowatch.ultimatefilemanager.tools.model.ToolIds
import za.kilowatch.ultimatefilemanager.tools.model.ToolSearchEngine
import za.kilowatch.ultimatefilemanager.tools.pdf.PdfEditSignActivity
import za.kilowatch.ultimatefilemanager.tools.pdf.PdfLockUnlockActivity
import za.kilowatch.ultimatefilemanager.tools.pdf.PdfMergeSplitActivity
import za.kilowatch.ultimatefilemanager.tools.pdf.PdfPageToolsActivity
import za.kilowatch.ultimatefilemanager.tools.video.VideoToolsActivity
import za.kilowatch.ultimatefilemanager.storage.VaultActivity
import za.kilowatch.ultimatefilemanager.util.DeviceUtils
import za.kilowatch.ultimatefilemanager.viewer.ExifToolsActivity
import za.kilowatch.ultimatefilemanager.viewer.GifCreatorActivity
import za.kilowatch.ultimatefilemanager.viewer.ImageCompressActivity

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
            onTopRowFocusUp = if (isTv) { { focusActiveTvCategoryButton() } } else null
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

        // When user typed a search query, preserve ToolSearchEngine relevance ordering directly
        // so an exact title match in Audio/Utility isn't buried beneath weak keyword matches in PDF.
        if (currentQuery.isNotBlank()) {
            filtered.forEach { rows.add(ToolsHubRow.ToolCard(it)) }
        } else {
            // Show "Recently Used" quick section only on unfiltered "All" view
            if (selectedCategory == null) {
                val recentIds = ToolPreferencesManager.getRecentToolIds(this)
                val recentTools = recentIds.mapNotNull { id -> allSearchableTools.firstOrNull { it.definition.id == id } }
                if (recentTools.isNotEmpty()) {
                    rows.add(ToolsHubRow.SectionHeader(getString(R.string.tools_hub_section_recent)))
                    recentTools.forEach { rows.add(ToolsHubRow.ToolCard(it, isRecent = true)) }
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
                    catTools.forEach { rows.add(ToolsHubRow.ToolCard(it)) }
                }
            }
        }

        val newKeys = rows.map {
            when (it) {
                is ToolsHubRow.SectionHeader -> "H:${it.title}"
                is ToolsHubRow.ToolCard -> "${if (it.isRecent) "R:" else "T:"}${it.tool.definition.id}"
            }
        }
        if (newKeys != lastSubmittedIds) {
            lastSubmittedIds = newKeys
            adapter.submitRows(rows)
        }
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
        val id = tool.definition.id
        ToolPreferencesManager.recordToolUsed(this, id)
        val matching = compatiblePreselected(tool)

        when (id) {
            // ── Existing / Extended Tools ──────────────────────────────────
            ToolIds.IMG_EXACT_SIZE -> startActivity(Intent(this, ImageCompressActivity::class.java).apply {
                putStringArrayListExtra(ImageCompressActivity.EXTRA_FILE_PATHS, matching)
                putExtra(ImageCompressActivity.EXTRA_INITIAL_MODE, ImageCompressActivity.MODE_EXACT_SIZE)
            })
            ToolIds.IMG_RESIZE -> startActivity(Intent(this, ImageCompressActivity::class.java).apply {
                putStringArrayListExtra(ImageCompressActivity.EXTRA_FILE_PATHS, matching)
                putExtra(ImageCompressActivity.EXTRA_INITIAL_MODE, ImageCompressActivity.MODE_RESIZE)
            })
            ToolIds.IMG_CONVERT -> startActivity(Intent(this, ImageCompressActivity::class.java).apply {
                putStringArrayListExtra(ImageCompressActivity.EXTRA_FILE_PATHS, matching)
                putExtra(ImageCompressActivity.EXTRA_INITIAL_MODE, ImageCompressActivity.MODE_CONVERT)
            })
            ToolIds.IMG_REMOVE_LOCATION -> {
                if (isTv) {
                    Toast.makeText(this, R.string.tools_hub_mobile_optimized_badge, Toast.LENGTH_SHORT).show()
                }
                startActivity(Intent(this, ExifToolsActivity::class.java).apply {
                    putStringArrayListExtra(ExifToolsActivity.EXTRA_FILE_PATHS, matching)
                    putExtra(ExifToolsActivity.EXTRA_INITIAL_TAB, 1)
                    putExtra(ExifToolsActivity.EXTRA_CLEAN_PRESET, ExifToolsActivity.PRESET_GPS_ONLY)
                })
            }
            ToolIds.PDF_LOCK_UNLOCK -> startActivity(Intent(this, PdfLockUnlockActivity::class.java).apply {
                putStringArrayListExtra(EXTRA_PRESELECTED_PATHS, matching)
            })
            ToolIds.AUD_VIDEO_TO_MP3 -> startActivity(Intent(this, AudioConvertActivity::class.java).apply {
                putStringArrayListExtra(EXTRA_PRESELECTED_PATHS, matching)
                putExtra(AudioConvertActivity.EXTRA_DEFAULT_FORMAT, "mp3")
                putExtra(AudioConvertActivity.EXTRA_TITLE_OVERRIDE, getString(R.string.tool_aud_video_to_mp3_title))
            })
            ToolIds.AUD_CONVERT -> startActivity(Intent(this, AudioConvertActivity::class.java).apply {
                putStringArrayListExtra(EXTRA_PRESELECTED_PATHS, matching)
            })

            // ── PDF Suite ──────────────────────────────────────────────────
            ToolIds.PDF_EDIT_SIGN -> startActivity(Intent(this, PdfEditSignActivity::class.java).apply {
                putStringArrayListExtra(EXTRA_PRESELECTED_PATHS, matching)
            })
            ToolIds.PDF_MERGE -> startActivity(Intent(this, PdfMergeSplitActivity::class.java).apply {
                putExtra(PdfMergeSplitActivity.EXTRA_MODE, PdfMergeSplitActivity.MODE_MERGE)
                putStringArrayListExtra(EXTRA_PRESELECTED_PATHS, matching)
            })
            ToolIds.PDF_SPLIT -> startActivity(Intent(this, PdfMergeSplitActivity::class.java).apply {
                putExtra(PdfMergeSplitActivity.EXTRA_MODE, PdfMergeSplitActivity.MODE_SPLIT)
                putStringArrayListExtra(EXTRA_PRESELECTED_PATHS, matching)
            })
            ToolIds.PDF_IMAGES_TO_PDF,
            ToolIds.PDF_TO_WORD,
            ToolIds.WORD_TO_PDF,
            ToolIds.PDF_TO_IMAGES,
            ToolIds.PDF_OCR_SEARCHABLE,
            ToolIds.PDF_WATERMARK,
            ToolIds.PDF_CROP_MARGINS,
            ToolIds.PDF_REMOVE_BLANK,
            ToolIds.PDF_EXTRACT_IMAGES,
            ToolIds.MARKDOWN_TO_PDF -> startActivity(Intent(this, PdfPageToolsActivity::class.java).apply {
                putExtra(PdfPageToolsActivity.EXTRA_TOOL_ID, id)
                putStringArrayListExtra(EXTRA_PRESELECTED_PATHS, matching)
            })

            // ── Image Suite ────────────────────────────────────────────────
            ToolIds.IMG_REMOVE_BG -> startActivity(Intent(this, BackgroundRemoverActivity::class.java).apply {
                putStringArrayListExtra(EXTRA_PRESELECTED_PATHS, matching)
            })
            ToolIds.IMG_OCR_COPY_TEXT -> startActivity(Intent(this, ImageOcrActivity::class.java).apply {
                putStringArrayListExtra(EXTRA_PRESELECTED_PATHS, matching)
            })
            ToolIds.IMG_QR_SCAN -> startActivity(Intent(this, PhotoQrScannerActivity::class.java).apply {
                putStringArrayListExtra(EXTRA_PRESELECTED_PATHS, matching)
            })
            ToolIds.IMG_COLLAGE -> startActivity(Intent(this, PhotoCollageActivity::class.java).apply {
                putStringArrayListExtra(EXTRA_PRESELECTED_PATHS, matching)
            })

            // ── Video Suite ────────────────────────────────────────────────
            ToolIds.VID_TRIM,
            ToolIds.VID_JOIN,
            ToolIds.VID_CROP,
            ToolIds.VID_ROTATE,
            ToolIds.VID_REMOVE_AUDIO,
            ToolIds.VID_SPEED,
            ToolIds.VID_TO_GIF -> startActivity(Intent(this, VideoToolsActivity::class.java).apply {
                putExtra(VideoToolsActivity.EXTRA_TOOL_ID, id)
                putStringArrayListExtra(EXTRA_PRESELECTED_PATHS, matching)
            })

            // ── Audio Suite ────────────────────────────────────────────────
            ToolIds.AUD_CUT,
            ToolIds.AUD_JOIN,
            ToolIds.AUD_REMOVE_SILENCE,
            ToolIds.AUD_SPEED_PITCH,
            ToolIds.AUD_VOICE_CLEANER -> startActivity(Intent(this, AudioToolsActivity::class.java).apply {
                putExtra(AudioToolsActivity.EXTRA_TOOL_ID, id)
                putStringArrayListExtra(EXTRA_PRESELECTED_PATHS, matching)
            })

            // ── Existing UFM Utilities ─────────────────────────────────────
            ToolIds.UTIL_SCANNER -> startActivity(Intent(this, DocumentScannerActivity::class.java))
            ToolIds.UTIL_GIF_CREATOR -> startActivity(Intent(this, GifCreatorActivity::class.java).apply {
                putStringArrayListExtra(GifCreatorActivity.EXTRA_FILE_PATHS, matching)
            })
            ToolIds.UTIL_ANALYZER -> startActivity(Intent(this, StorageAnalyzerActivity::class.java))
            ToolIds.UTIL_VAULT -> startActivity(Intent(this, VaultActivity::class.java))
        }
    }
}
