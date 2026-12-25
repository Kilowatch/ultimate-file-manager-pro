package za.kilowatch.ultimatefilemanager.viewer

import android.animation.ObjectAnimator
import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.doOnLayout
import androidx.core.view.doOnNextLayout
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.settings.LocaleHelper
import za.kilowatch.ultimatefilemanager.settings.ThemeHelper
import za.kilowatch.ultimatefilemanager.util.DeviceUtils
import java.io.ByteArrayInputStream
import java.io.File
import kotlin.math.abs

/**
 * Built-in EPUB 2 & EPUB 3 viewer (Mobile + Android TV).
 *
 * Uses [EpubParser] to extract and parse standard and WebToEpub archives, and serves chapter
 * content through [EpubAssetInterceptor] over a virtual local HTTPS origin with server-side
 * theme/font CSS injection and JavaScript permanently disabled.
 */
class EpubViewerActivity : AppCompatActivity() {

    companion object {
        private const val STATE_CHAPTER_INDEX = "state_chapter_index"
        private const val STATE_SCROLL_RATIO = "state_scroll_ratio"
        private const val TV_DIALOG_WIDTH_DP = 650
    }

    private lateinit var webView: WebView
    private lateinit var progressBar: ProgressBar
    private lateinit var chapterProgressBar: ProgressBar
    private lateinit var txtTitle: TextView
    private lateinit var txtChapterInfo: TextView
    private lateinit var btnBack: ImageView
    private lateinit var btnPrevChapter: View
    private lateinit var btnNextChapter: View
    private lateinit var btnToc: ImageView
    private lateinit var btnReadingSettings: ImageView
    private var prevChapterContainer: View? = null
    private var nextChapterContainer: View? = null
    private var scrollContainer: View? = null

    private var isTv = false
    private var book: EpubParser.EpubBook? = null
    private var bookKey: String? = null
    @Volatile
    private var assetInterceptor: EpubAssetInterceptor? = null

    private var currentChapterIndex = 0
    private var currentScrollRatio = 0f
    private var pendingScrollRatio: Float? = null
    private var isRestoringScroll = false
    private var scrollRestoreGeneration = 0L

    private var scrollAnimator: ObjectAnimator? = null
    private var pendingScrollRestoreRunnable: Runnable? = null
    private var pendingSecondPassRunnable: Runnable? = null
    private var activeDialog: AlertDialog? = null

    /** Temp directory where the EPUB is extracted; allocated on main thread and cleaned up in [onDestroy]. */
    @Volatile
    private var tempDir: File? = null

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(LocaleHelper.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeHelper.applyTheme(this)
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        isTv = DeviceUtils.isTvDevice(this)
        setContentView(
            if (isTv) R.layout.activity_epub_viewer_tv
            else R.layout.activity_epub_viewer
        )

        // Insets (mobile only; TV uses safe margins in XML)
        if (!isTv) {
            val root = findViewById<View>(R.id.main)
            ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
                val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
                v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
                insets
            }
        }

        // Bind views
        webView = findViewById(R.id.webView)
        progressBar = findViewById(R.id.progressBar)
        chapterProgressBar = findViewById(R.id.chapterProgressBar)
        txtTitle = findViewById(R.id.txtTitle)
        txtChapterInfo = findViewById(R.id.txtChapterInfo)
        btnBack = findViewById(R.id.btnBack)
        btnPrevChapter = findViewById(R.id.btnPrevChapter)
        btnNextChapter = findViewById(R.id.btnNextChapter)
        btnToc = findViewById(R.id.btnToc)
        btnReadingSettings = findViewById(R.id.btnReadingSettings)
        prevChapterContainer = findViewById(R.id.prevChapterContainer)
        nextChapterContainer = findViewById(R.id.nextChapterContainer)
        scrollContainer = findViewById(R.id.scrollContainer)

        // Restore saved instance state if recreated after process death / config change
        val savedChapter = savedInstanceState?.getInt(STATE_CHAPTER_INDEX, -1) ?: -1
        val savedRatio = savedInstanceState?.getFloat(STATE_SCROLL_RATIO, -1f) ?: -1f

        configureWebView()
        if (isTv) {
            setupTvScrolling()
        }

        // Navigation & controls
        btnBack.setOnClickListener { finish() }
        btnPrevChapter.setOnClickListener { navigateChapter(-1, fromNavButton = true) }
        btnNextChapter.setOnClickListener { navigateChapter(+1, fromNavButton = true) }
        btnToc.setOnClickListener { showTocSheet() }
        btnReadingSettings.setOnClickListener { showReadingSettingsDialog() }

        // Load the EPUB
        val filePath = intent.getStringExtra(FileViewerRouter.EXTRA_FILE_PATH) ?: run {
            Toast.makeText(this, R.string.epub_error_open, Toast.LENGTH_LONG).show()
            finish()
            return
        }
        val contentUri = intent.getStringExtra(FileViewerRouter.EXTRA_CONTENT_URI)
        val epubFile = File(filePath)
        val fileSize = if (epubFile.isFile) epubFile.length() else 0L
        bookKey = EpubPreferencesManager.buildBookKey(filePath, contentUri, fileSize)

        loadEpub(epubFile, savedChapter, savedRatio)
    }

    // ── WebView setup ────────────────────────────────────────────────────────

    private fun configureWebView() {
        with(webView.settings) {
            javaScriptEnabled = false
            allowFileAccess = false
            allowContentAccess = false
            builtInZoomControls = false
            displayZoomControls = false
            loadWithOverviewMode = true
            useWideViewPort = false
            defaultTextEncodingName = "UTF-8"
            defaultFontSize = EpubPreferencesManager.getFontSize(this@EpubViewerActivity).px
        }

        applyWebViewBackgroundColor()

        webView.setOnScrollChangeListener { _, _, scrollY, _, _ ->
            if (!isRestoringScroll) {
                // Cancel any pending second-pass image-settle jump once the user scrolls manually
                cancelSecondPassScrollRestore()
                updateScrollProgress(scrollY)
            }
        }

        webView.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(
                view: WebView,
                request: WebResourceRequest
            ): WebResourceResponse {
                val interceptor = assetInterceptor
                if (interceptor != null) {
                    return interceptor.intercept(
                        scheme = request.url.scheme,
                        host = request.url.host,
                        rawPath = request.url.encodedPath
                    )
                }
                return WebResourceResponse(
                    "text/plain",
                    "utf-8",
                    403,
                    "Blocked",
                    emptyMap(),
                    ByteArrayInputStream(ByteArray(0))
                )
            }

            override fun shouldOverrideUrlLoading(
                view: WebView,
                request: WebResourceRequest
            ): Boolean {
                val chapters = book?.chapters ?: return true
                val target = EpubAssetInterceptor.resolveInternalLink(
                    scheme = request.url.scheme,
                    host = request.url.host,
                    rawPath = request.url.encodedPath,
                    fragment = request.url.fragment,
                    chapters = chapters
                )
                if (target != null) {
                    showChapter(
                        index = target.chapterIndex,
                        scrollRatio = 0f,
                        fragment = target.fragment,
                        focusReadingPane = isTv
                    )
                    saveCurrentPosition()
                }
                // Always return true: internal links are handled above; external links are silently ignored
                return true
            }

            override fun onPageFinished(view: WebView, url: String) {
                if (isFinishing || isDestroyed) return
                val ratioToRestore = pendingScrollRatio
                if (ratioToRestore != null && ratioToRestore > 0f) {
                    scheduleScrollRestore(ratioToRestore)
                } else {
                    isRestoringScroll = false
                    updateScrollProgress(view.scrollY)
                }
            }
        }
    }

    // ── Android TV D-pad scrolling ───────────────────────────────────────────

    private fun setupTvScrolling() {
        val container = scrollContainer ?: return
        container.setOnKeyListener { _, keyCode, event ->
            if (event.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener false
            val stepPx = (96 * resources.displayMetrics.density).toInt().coerceAtLeast(48)
            val pagePx = (webView.height * 0.85f).toInt().coerceAtLeast(stepPx * 2)

            when (keyCode) {
                KeyEvent.KEYCODE_DPAD_DOWN -> {
                    if (webView.canScrollVertically(1)) {
                        smoothScrollWebView(stepPx, 110L)
                    } else {
                        false // Escape focus to bottom chapter bar
                    }
                }
                KeyEvent.KEYCODE_DPAD_UP -> {
                    if (webView.canScrollVertically(-1)) {
                        smoothScrollWebView(-stepPx, 110L)
                    } else {
                        false // Escape focus to header bar
                    }
                }
                KeyEvent.KEYCODE_PAGE_DOWN, KeyEvent.KEYCODE_CHANNEL_DOWN -> {
                    if (webView.canScrollVertically(1)) {
                        smoothScrollWebView(pagePx, 170L)
                    } else {
                        false
                    }
                }
                KeyEvent.KEYCODE_PAGE_UP, KeyEvent.KEYCODE_CHANNEL_UP -> {
                    if (webView.canScrollVertically(-1)) {
                        smoothScrollWebView(-pagePx, 170L)
                    } else {
                        false
                    }
                }
                KeyEvent.KEYCODE_DPAD_LEFT -> {
                    val target = when {
                        btnPrevChapter.isEnabled -> btnPrevChapter
                        btnNextChapter.isEnabled -> btnNextChapter
                        else -> null
                    } ?: return@setOnKeyListener false
                    target.requestFocus()
                    true
                }
                KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    val target = when {
                        btnNextChapter.isEnabled -> btnNextChapter
                        btnPrevChapter.isEnabled -> btnPrevChapter
                        else -> null
                    } ?: return@setOnKeyListener false
                    target.requestFocus()
                    true
                }
                else -> false
            }
        }
    }

    /**
     * Smoothly scrolls [webView] by [deltaY] pixels.
     * Returns `true` if the scroll position actually changed, or `false` if already at the
     * boundary (preventing D-pad focus traps when `canScrollVertically` differs by 1–2px).
     */
    private fun smoothScrollWebView(deltaY: Int, durationMs: Long): Boolean {
        cancelSecondPassScrollRestore()
        val maxScroll = computeMaxScrollY()
        val currentY = webView.scrollY
        val targetY = (currentY + deltaY).coerceIn(0, maxScroll)
        if (targetY == currentY) return false

        scrollAnimator?.cancel()
        scrollAnimator = ObjectAnimator.ofInt(webView, "scrollY", currentY, targetY).apply {
            duration = durationMs
            interpolator = DecelerateInterpolator()
            start()
        }
        return true
    }

    private fun computeMaxScrollY(): Int {
        // Zoom is disabled, so CSS px -> view px uses displayMetrics.density (avoids deprecated WebView.getScale())
        val contentPx = (webView.contentHeight * resources.displayMetrics.density).toInt()
        return (contentPx - webView.height).coerceAtLeast(0)
    }

    private fun updateScrollProgress(scrollY: Int) {
        val maxScroll = computeMaxScrollY()
        currentScrollRatio = if (maxScroll > 0) {
            (scrollY.toFloat() / maxScroll.toFloat()).coerceIn(0f, 1f)
        } else {
            0f
        }
        chapterProgressBar.progress = (currentScrollRatio * 1000f).toInt().coerceIn(0, 1000)
    }

    private fun scheduleScrollRestore(ratio: Float) {
        cancelPendingScrollRestores()
        val generation = ++scrollRestoreGeneration
        isRestoringScroll = true

        val applyScroll = Runnable {
            if (generation != scrollRestoreGeneration || isFinishing || isDestroyed) return@Runnable
            val maxScroll = computeMaxScrollY()
            if (maxScroll > 0) {
                val targetY = (ratio * maxScroll).toInt().coerceIn(0, maxScroll)
                webView.scrollTo(0, targetY)
                currentScrollRatio = ratio
                chapterProgressBar.progress = (ratio * 1000f).toInt().coerceIn(0, 1000)
            }
            isRestoringScroll = false
            pendingScrollRatio = null
        }

        // Second pass handles chapters whose height grows slightly after inline images decode
        val secondPass = Runnable {
            if (generation != scrollRestoreGeneration || isFinishing || isDestroyed) return@Runnable
            val maxScroll = computeMaxScrollY()
            if (maxScroll > 0 && currentScrollRatio > 0f) {
                val targetY = (ratio * maxScroll).toInt().coerceIn(0, maxScroll)
                if (abs(webView.scrollY - targetY) > 48) {
                    isRestoringScroll = true
                    webView.scrollTo(0, targetY)
                    isRestoringScroll = false
                }
            }
        }

        pendingScrollRestoreRunnable = applyScroll
        pendingSecondPassRunnable = secondPass

        webView.postVisualStateCallback(
            generation,
            object : WebView.VisualStateCallback() {
                override fun onComplete(requestId: Long) {
                    if (requestId != scrollRestoreGeneration || isFinishing || isDestroyed) return
                    webView.postDelayed(applyScroll, 40L)
                    webView.postDelayed(secondPass, 260L)
                }
            }
        )
    }

    private fun cancelSecondPassScrollRestore() {
        pendingSecondPassRunnable?.let { webView.removeCallbacks(it) }
        pendingSecondPassRunnable = null
    }

    private fun cancelPendingScrollRestores() {
        scrollRestoreGeneration++
        pendingScrollRestoreRunnable?.let { webView.removeCallbacks(it) }
        pendingSecondPassRunnable?.let { webView.removeCallbacks(it) }
        pendingScrollRestoreRunnable = null
        pendingSecondPassRunnable = null
    }

    // ── EPUB loading ─────────────────────────────────────────────────────────

    private fun loadEpub(epubFile: File, savedChapter: Int, savedRatio: Float) {
        progressBar.visibility = View.VISIBLE
        txtTitle.text = epubFile.nameWithoutExtension.removePrefix("ufm_open_")

        // Allocate tempDir on main thread before launching IO so onDestroy() always knows about it
        val extractionDir = File(cacheDir, "epub_${epubFile.absolutePath.hashCode()}_${System.nanoTime()}")
        tempDir = extractionDir

        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    extractionDir.deleteRecursively()
                    EpubParser.parse(epubFile, extractionDir, this@EpubViewerActivity)
                }
            }

            if (isFinishing || isDestroyed) {
                CoroutineScope(Dispatchers.IO).launch { extractionDir.deleteRecursively() }
                return@launch
            }

            progressBar.visibility = View.GONE
            result.fold(
                onSuccess = { parsedBook ->
                    book = parsedBook
                    assetInterceptor = EpubAssetInterceptor(extractionDir) { currentReaderStyle() }
                    txtTitle.text = parsedBook.title

                    val persisted = bookKey?.let { EpubPreferencesManager.getPosition(this@EpubViewerActivity, it) }
                    val initialChapter = when {
                        savedChapter in parsedBook.chapters.indices -> savedChapter
                        persisted != null && persisted.chapterIndex in parsedBook.chapters.indices -> persisted.chapterIndex
                        else -> 0
                    }
                    val initialRatio = when {
                        savedChapter in parsedBook.chapters.indices && savedRatio >= 0f -> savedRatio
                        persisted != null && persisted.chapterIndex in parsedBook.chapters.indices -> persisted.scrollRatio
                        else -> 0f
                    }

                    showChapter(
                        index = initialChapter,
                        scrollRatio = initialRatio,
                        focusReadingPane = isTv
                    )
                },
                onFailure = { e ->
                    android.util.Log.e("EpubViewer", "Failed to parse EPUB", e)
                    Toast.makeText(this@EpubViewerActivity, R.string.epub_error_open, Toast.LENGTH_LONG).show()
                    finish()
                }
            )
        }
    }

    // ── Chapter display ───────────────────────────────────────────────────────

    private fun showChapter(
        index: Int,
        scrollRatio: Float = 0f,
        fragment: String? = null,
        focusReadingPane: Boolean = false
    ) {
        val chapters = book?.chapters ?: return
        if (index < 0 || index >= chapters.size) return

        scrollAnimator?.cancel()
        cancelPendingScrollRestores()

        currentChapterIndex = index
        currentScrollRatio = scrollRatio.coerceIn(0f, 1f)
        pendingScrollRatio = if (fragment.isNullOrBlank() && currentScrollRatio > 0f) currentScrollRatio else null
        chapterProgressBar.progress = (currentScrollRatio * 1000f).toInt().coerceIn(0, 1000)

        val chapter = chapters[index]

        txtChapterInfo.text = getString(
            R.string.epub_chapter_of,
            index + 1,
            chapters.size
        )

        val hasPrev = index > 0
        val hasNext = index < chapters.size - 1
        btnPrevChapter.isEnabled = hasPrev
        btnNextChapter.isEnabled = hasNext

        if (isTv) {
            btnPrevChapter.alpha = if (hasPrev) 1f else 0.4f
            btnNextChapter.alpha = if (hasNext) 1f else 0.4f
            // Dynamically point scrollContainer's bottom escape to an enabled nav button
            scrollContainer?.nextFocusDownId = when {
                hasNext -> R.id.btnNextChapter
                hasPrev -> R.id.btnPrevChapter
                else -> View.NO_ID
            }
        } else {
            (prevChapterContainer ?: btnPrevChapter).alpha = if (hasPrev) 1f else 0.35f
            (nextChapterContainer ?: btnNextChapter).alpha = if (hasNext) 1f else 0.35f
        }

        val url = EpubAssetInterceptor.buildChapterUrl(chapter.relativePath, fragment)
        webView.scrollTo(0, 0)
        webView.loadUrl(url)

        if (isTv) {
            if (focusReadingPane) {
                scrollContainer?.post { scrollContainer?.requestFocus() }
            } else {
                // Keep focus on Prev/Next button unless it just became disabled at book boundary
                if (currentFocus == btnPrevChapter && !hasPrev) {
                    scrollContainer?.requestFocus()
                } else if (currentFocus == btnNextChapter && !hasNext) {
                    scrollContainer?.requestFocus()
                }
            }
        }
    }

    private fun navigateChapter(delta: Int, fromNavButton: Boolean) {
        val chapters = book?.chapters ?: return
        val target = currentChapterIndex + delta
        if (target !in chapters.indices) return
        showChapter(
            index = target,
            scrollRatio = 0f,
            focusReadingPane = !fromNavButton && isTv
        )
        saveCurrentPosition()
    }

    // ── Theme & typography ───────────────────────────────────────────────────

    private fun currentReaderStyle(): EpubAssetInterceptor.ReaderStyle {
        val fontSizePx = EpubPreferencesManager.getFontSize(this).px
        val theme = EpubPreferencesManager.getReadingTheme(this)
        val useDark = when (theme) {
            EpubPreferencesManager.ReadingTheme.DARK -> true
            EpubPreferencesManager.ReadingTheme.LIGHT,
            EpubPreferencesManager.ReadingTheme.SEPIA -> false
            EpubPreferencesManager.ReadingTheme.SYSTEM ->
                (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        }

        return when {
            theme == EpubPreferencesManager.ReadingTheme.SEPIA -> EpubAssetInterceptor.ReaderStyle(
                backgroundColor = "#F4ECD8",
                textColor = "#3B2F23",
                linkColor = "#8B4513",
                fontSizePx = fontSizePx
            )
            useDark -> EpubAssetInterceptor.ReaderStyle(
                backgroundColor = "#141624",
                textColor = "#E6E8F0",
                linkColor = "#7EC8E3",
                fontSizePx = fontSizePx
            )
            else -> EpubAssetInterceptor.ReaderStyle(
                backgroundColor = "#FFFFFF",
                textColor = "#1A1A2E",
                linkColor = "#0369A1",
                fontSizePx = fontSizePx
            )
        }
    }

    private fun applyWebViewBackgroundColor() {
        val style = currentReaderStyle()
        webView.setBackgroundColor(Color.parseColor(style.backgroundColor))
    }

    // ── Dialog helpers ───────────────────────────────────────────────────────

    private fun showTrackedDialog(dialog: AlertDialog, applyTvWidth: Boolean) {
        activeDialog?.dismiss()
        activeDialog = dialog
        dialog.show()
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        if (applyTvWidth && isTv) {
            val widthPx = (TV_DIALOG_WIDTH_DP * resources.displayMetrics.density).toInt()
            dialog.window?.setLayout(widthPx, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
    }

    // ── Reading Settings dialog ──────────────────────────────────────────────

    private fun showReadingSettingsDialog() {
        val layoutRes = if (isTv) R.layout.dialog_epub_settings_tv else R.layout.dialog_epub_settings
        val dialogView = LayoutInflater.from(this).inflate(layoutRes, null)

        val dialog = MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(dialogView)
            .setCancelable(true)
            .create()

        val fontOptions = listOf(
            dialogView.findViewById<View>(R.id.optFontSmall) to EpubPreferencesManager.FontSize.SMALL,
            dialogView.findViewById<View>(R.id.optFontNormal) to EpubPreferencesManager.FontSize.NORMAL,
            dialogView.findViewById<View>(R.id.optFontLarge) to EpubPreferencesManager.FontSize.LARGE,
            dialogView.findViewById<View>(R.id.optFontXLarge) to EpubPreferencesManager.FontSize.XLARGE
        )

        val themeOptions = listOf(
            dialogView.findViewById<View>(R.id.optThemeSystem) to EpubPreferencesManager.ReadingTheme.SYSTEM,
            dialogView.findViewById<View>(R.id.optThemeLight) to EpubPreferencesManager.ReadingTheme.LIGHT,
            dialogView.findViewById<View>(R.id.optThemeSepia) to EpubPreferencesManager.ReadingTheme.SEPIA,
            dialogView.findViewById<View>(R.id.optThemeDark) to EpubPreferencesManager.ReadingTheme.DARK
        )

        fun refreshSelections() {
            val activeFont = EpubPreferencesManager.getFontSize(this)
            val activeTheme = EpubPreferencesManager.getReadingTheme(this)
            fontOptions.forEach { (view, size) -> view?.isSelected = (size == activeFont) }
            themeOptions.forEach { (view, theme) -> view?.isSelected = (theme == activeTheme) }
        }

        fun applyDisplayChange() {
            val preservedRatio = currentScrollRatio
            webView.settings.defaultFontSize = EpubPreferencesManager.getFontSize(this).px
            applyWebViewBackgroundColor()
            showChapter(
                index = currentChapterIndex,
                scrollRatio = preservedRatio,
                focusReadingPane = false
            )
        }

        fontOptions.forEach { (view, size) ->
            view?.setOnClickListener {
                EpubPreferencesManager.setFontSize(this, size)
                refreshSelections()
                applyDisplayChange()
            }
        }

        themeOptions.forEach { (view, theme) ->
            view?.setOnClickListener {
                EpubPreferencesManager.setReadingTheme(this, theme)
                refreshSelections()
                applyDisplayChange()
            }
        }

        refreshSelections()

        dialogView.findViewById<View>(R.id.btnCloseSettings)?.setOnClickListener {
            dialog.dismiss()
        }

        dialog.setOnDismissListener {
            if (activeDialog === dialog) activeDialog = null
            if (isTv) scrollContainer?.post { scrollContainer?.requestFocus() }
        }

        showTrackedDialog(dialog, applyTvWidth = true)

        if (isTv) {
            val activeFont = EpubPreferencesManager.getFontSize(this)
            fontOptions.firstOrNull { it.second == activeFont }?.first?.requestFocus()
        }
    }

    // ── Table of Contents dialog ─────────────────────────────────────────────

    private fun showTocSheet() {
        val chapters = book?.chapters ?: return

        val layoutRes = if (isTv) R.layout.dialog_epub_toc_tv else R.layout.dialog_epub_toc
        val dialogView = LayoutInflater.from(this).inflate(layoutRes, null)

        val dialog = MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(dialogView)
            .setCancelable(true)
            .create()

        val rvChapters = dialogView.findViewById<RecyclerView>(R.id.rvChapters)
        val lm = LinearLayoutManager(this)
        rvChapters?.layoutManager = lm
        rvChapters?.adapter = TocAdapter(chapters, currentChapterIndex, isTv) { index ->
            dialog.dismiss()
            showChapter(index = index, scrollRatio = 0f, focusReadingPane = isTv)
            saveCurrentPosition()
        }

        dialogView.findViewById<View>(R.id.btnCancel)?.setOnClickListener {
            dialog.dismiss()
        }

        dialog.setOnDismissListener {
            if (activeDialog === dialog) activeDialog = null
            rvChapters?.adapter = null
            if (isTv) scrollContainer?.post { scrollContainer?.requestFocus() }
        }

        showTrackedDialog(dialog, applyTvWidth = true)

        // Auto-scroll to active chapter and focus it reliably after layout on TV
        if (currentChapterIndex in chapters.indices) {
            lm.scrollToPositionWithOffset(currentChapterIndex, 120)
            if (isTv) {
                rvChapters?.doOnLayout {
                    rvChapters.post {
                        val targetView = rvChapters.findViewHolderForAdapterPosition(currentChapterIndex)?.itemView
                            ?: dialogView.findViewById(R.id.btnCancel)
                        targetView?.requestFocus()
                    }
                }
            }
        }
    }

    // ── TOC RecyclerView Adapter ──────────────────────────────────────────────

    private class TocAdapter(
        private val chapters: List<EpubParser.EpubChapter>,
        private val activeIndex: Int,
        private val isTv: Boolean,
        private val onSelect: (Int) -> Unit
    ) : RecyclerView.Adapter<TocAdapter.TocVh>() {

        class TocVh(itemView: View) : RecyclerView.ViewHolder(itemView) {
            val txtChapterTitle: TextView = itemView.findViewById(R.id.txtChapterTitle)
            val imgActiveChapter: ImageView = itemView.findViewById(R.id.imgActiveChapter)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): TocVh {
            val itemLayout = if (isTv) R.layout.item_epub_toc_chapter_tv else R.layout.item_epub_toc_chapter
            val v = LayoutInflater.from(parent.context).inflate(itemLayout, parent, false)
            return TocVh(v)
        }

        override fun onBindViewHolder(holder: TocVh, position: Int) {
            val chapter = chapters[position]
            holder.txtChapterTitle.text = chapter.title
            val isActive = position == activeIndex
            holder.imgActiveChapter.visibility = if (isActive) View.VISIBLE else View.GONE
            holder.itemView.isSelected = isActive
            if (!isTv) {
                holder.txtChapterTitle.alpha = if (isActive) 1.0f else 0.87f
            }
            holder.itemView.setOnClickListener {
                val pos = holder.bindingAdapterPosition
                if (pos != RecyclerView.NO_POSITION) onSelect(pos)
            }
        }

        override fun getItemCount() = chapters.size
    }

    // ── Lifecycle & persistence ──────────────────────────────────────────────

    private fun saveCurrentPosition() {
        val key = bookKey ?: return
        if (book == null) return
        EpubPreferencesManager.savePosition(this, key, currentChapterIndex, currentScrollRatio)
    }

    override fun onResume() {
        super.onResume()
        webView.onResume()
    }

    override fun onPause() {
        saveCurrentPosition()
        webView.onPause()
        super.onPause()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(STATE_CHAPTER_INDEX, currentChapterIndex)
        outState.putFloat(STATE_SCROLL_RATIO, currentScrollRatio)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val ratio = currentScrollRatio
        if (ratio > 0f && book != null) {
            isRestoringScroll = true
            webView.doOnNextLayout {
                if (!isFinishing && !isDestroyed) {
                    scheduleScrollRestore(ratio)
                }
            }
        }
    }

    override fun onDestroy() {
        activeDialog?.dismiss()
        activeDialog = null
        scrollAnimator?.cancel()
        scrollAnimator = null
        cancelPendingScrollRestores()
        assetInterceptor = null
        webView.setOnScrollChangeListener(null)
        webView.stopLoading()
        webView.webViewClient = WebViewClient()
        (webView.parent as? ViewGroup)?.removeView(webView)
        webView.destroy()
        super.onDestroy()

        // Clean up extracted EPUB files from cache using an independent IO scope
        val dir = tempDir
        if (dir != null) {
            CoroutineScope(Dispatchers.IO).launch { dir.deleteRecursively() }
        }
    }
}
