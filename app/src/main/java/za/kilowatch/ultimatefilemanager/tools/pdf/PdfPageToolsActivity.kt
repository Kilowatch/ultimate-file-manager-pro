package za.kilowatch.ultimatefilemanager.tools.pdf

import android.content.Context
import android.graphics.Color
import android.os.Bundle
import android.view.View
import android.widget.ProgressBar
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.Chip
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.settings.LocaleHelper
import za.kilowatch.ultimatefilemanager.settings.ThemeHelper
import za.kilowatch.ultimatefilemanager.tools.common.ToolFileStagingHelper
import za.kilowatch.ultimatefilemanager.tools.common.ToolOutputDestination
import za.kilowatch.ultimatefilemanager.tools.common.ToolPickerHelper
import za.kilowatch.ultimatefilemanager.tools.common.ToolPreferencesManager
import za.kilowatch.ultimatefilemanager.tools.hub.ToolsHubActivity
import za.kilowatch.ultimatefilemanager.tools.model.ToolCatalog
import za.kilowatch.ultimatefilemanager.tools.model.ToolIds
import za.kilowatch.ultimatefilemanager.util.DeviceUtils
import za.kilowatch.ultimatefilemanager.util.PdfConverter
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Multi-mode PDF Tools screen handling:
 * Images to PDF, Watermark, Crop Margins, Remove Blank Pages, PDF to Images,
 * Extract Images, Searchable OCR PDF, PDF to Word, Word to PDF, and Markdown to PDF.
 */
class PdfPageToolsActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_TOOL_ID = "extra_tool_id"

        private val WM_COLOR_GRAY = Color.rgb(80, 80, 80)
        private val WM_COLOR_RED = Color.rgb(200, 32, 32)
        private val WM_COLOR_BLACK = Color.rgb(20, 20, 20)
        private val WM_COLOR_BLUE = Color.rgb(25, 85, 190)
    }

    private var isTv = false
    private var toolId: String = ToolIds.PDF_TO_IMAGES
    private val selectedPaths = mutableListOf<String>()
    private lateinit var outputDestination: ToolOutputDestination
    private var userChoseDestination = false
    private val cancelFlag = AtomicBoolean(false)

    // Watermark options (T020)
    private var watermarkOpacity = 0.40f
    private var watermarkStyle = PdfToolboxEngine.WatermarkStyle.CENTERED_DIAGONAL
    private var watermarkColorRgb = WM_COLOR_GRAY

    // PDF to Images format option (T018)
    private var pdfToImagesAsPng = true

    private lateinit var txtFileSummary: TextView
    private lateinit var btnPickFiles: MaterialButton
    private lateinit var btnClearFiles: MaterialButton
    private lateinit var tilParam: TextInputLayout
    private lateinit var edtParam: TextInputEditText
    private lateinit var progressBar: ProgressBar
    private lateinit var btnProcess: MaterialButton
    private lateinit var btnCancelOp: MaterialButton

    private val pickFilesLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            val picked = ToolPickerHelper.extractPickedPaths(result.data)
            if (picked.isNotEmpty()) {
                if (toolId == ToolIds.PDF_IMAGES_TO_PDF) {
                    picked.forEach { p -> if (p !in selectedPaths) selectedPaths.add(p) }
                } else {
                    selectedPaths.clear()
                    selectedPaths.add(picked.first())
                }
                if (!userChoseDestination) {
                    outputDestination = ToolFileStagingHelper.resolveDefaultDestination(this, selectedPaths.firstOrNull())
                    ToolPickerHelper.updateSaveLocationLabel(this, outputDestination)
                }
                updateSummary()
            }
        }
    }

    private val pickFolderLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            ToolPickerHelper.extractOutputDestination(this, result.data)?.let { dest ->
                outputDestination = dest
                userChoseDestination = true
                ToolPreferencesManager.saveLastOutputDestination(this, dest)
                ToolPickerHelper.updateSaveLocationLabel(this, dest)
            }
        }
    }

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(LocaleHelper.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeHelper.applyTheme(this)
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        isTv = DeviceUtils.isTvDevice(this)
        toolId = intent.getStringExtra(EXTRA_TOOL_ID) ?: ToolIds.PDF_TO_IMAGES
        setContentView(if (isTv) R.layout.activity_pdf_page_tools_tv else R.layout.activity_pdf_page_tools)

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main)) { v, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime()
            )
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        findViewById<View>(R.id.btnBack).setOnClickListener { finish() }
        ToolCatalog.findById(toolId)?.let { def ->
            findViewById<TextView>(R.id.txtTitle).text = getString(def.titleRes)
        }

        txtFileSummary = findViewById(R.id.txtFileSummary)
        btnPickFiles = findViewById(R.id.btnPickFiles)
        btnClearFiles = findViewById(R.id.btnClearFiles)
        tilParam = findViewById(R.id.tilParam)
        edtParam = findViewById(R.id.edtParam)
        progressBar = findViewById(R.id.progressBar)
        btnProcess = findViewById(R.id.btnProcess)
        btnCancelOp = findViewById(R.id.btnCancelOp)

        btnPickFiles.setText(
            if (toolId == ToolIds.PDF_IMAGES_TO_PDF) R.string.tool_add_files else R.string.tool_choose_file
        )
        btnClearFiles.setOnClickListener {
            ToolFileStagingHelper.cleanupUnifiedPickerFiles(this, selectedPaths)
            selectedPaths.clear()
            updateSummary()
        }

        when (toolId) {
            ToolIds.PDF_WATERMARK -> {
                tilParam.visibility = View.VISIBLE
                tilParam.hint = getString(R.string.pdf_watermark_text_hint)
                edtParam.setText(getString(R.string.pdf_watermark_default))
                bindWatermarkControls()
            }
            ToolIds.PDF_CROP_MARGINS -> {
                tilParam.visibility = View.VISIBLE
                tilParam.hint = getString(R.string.pdf_crop_margin_hint)
                edtParam.setText("36")
            }
            ToolIds.PDF_TO_IMAGES -> {
                bindImageFormatControls()
            }
        }

        intent.getStringArrayListExtra(ToolsHubActivity.EXTRA_PRESELECTED_PATHS)?.let { pre ->
            if (toolId == ToolIds.PDF_IMAGES_TO_PDF) {
                selectedPaths.addAll(pre)
            } else {
                pre.firstOrNull()?.let { selectedPaths.add(it) }
            }
            updateSummary()
        }

        outputDestination = ToolFileStagingHelper.resolveDefaultDestination(this, selectedPaths.firstOrNull())
        val isMultiOut = toolId == ToolIds.PDF_TO_IMAGES || toolId == ToolIds.PDF_EXTRACT_IMAGES
        ToolPickerHelper.bindSaveLocationCard(this, outputDestination, isPrefixMode = isMultiOut) {
            pickFolderLauncher.launch(ToolPickerHelper.buildFolderPickerIntent(this))
        }

        btnPickFiles.setOnClickListener {
            val (exts, multi) = when (toolId) {
                ToolIds.PDF_IMAGES_TO_PDF -> ToolCatalog.IMAGE_EXTENSIONS to true
                ToolIds.WORD_TO_PDF -> ToolCatalog.WORD_EXTENSIONS to false
                ToolIds.MARKDOWN_TO_PDF -> ToolCatalog.MARKDOWN_EXTENSIONS to false
                else -> ToolCatalog.PDF_EXTENSIONS to false
            }
            pickFilesLauncher.launch(
                ToolPickerHelper.buildFilePickerIntent(this, exts, multiSelect = multi)
            )
        }

        btnCancelOp.setOnClickListener { cancelFlag.set(true) }
        btnProcess.setOnClickListener { runTool() }
    }

    private fun bindWatermarkControls() {
        findViewById<View>(R.id.layoutWatermarkOptions).visibility = View.VISIBLE
        val txtOpacity = findViewById<TextView>(R.id.txtWatermarkOpacity)
        fun updateOpacityLabel() {
            txtOpacity.text = getString(R.string.pdf_watermark_opacity_label, (watermarkOpacity * 100).toInt())
        }
        updateOpacityLabel()

        if (isTv) {
            val opButtons = listOf(
                findViewById<MaterialButton>(R.id.btnTvWmOp20) to 0.20f,
                findViewById<MaterialButton>(R.id.btnTvWmOp40) to 0.40f,
                findViewById<MaterialButton>(R.id.btnTvWmOp60) to 0.60f,
                findViewById<MaterialButton>(R.id.btnTvWmOp80) to 0.80f
            )
            fun syncOp() {
                opButtons.forEach { (btn, v) -> btn.isSelected = (watermarkOpacity == v) }
                updateOpacityLabel()
            }
            opButtons.forEach { (btn, v) -> btn.setOnClickListener { watermarkOpacity = v; syncOp() } }
            syncOp()

            val styleButtons = listOf(
                findViewById<MaterialButton>(R.id.btnTvWmCenter) to PdfToolboxEngine.WatermarkStyle.CENTERED_DIAGONAL,
                findViewById<MaterialButton>(R.id.btnTvWmTiled) to PdfToolboxEngine.WatermarkStyle.TILED,
                findViewById<MaterialButton>(R.id.btnTvWmCorners) to PdfToolboxEngine.WatermarkStyle.CORNERS
            )
            fun syncStyle() {
                styleButtons.forEach { (btn, s) -> btn.isSelected = (watermarkStyle == s) }
            }
            styleButtons.forEach { (btn, s) -> btn.setOnClickListener { watermarkStyle = s; syncStyle() } }
            syncStyle()

            val colorButtons = listOf(
                findViewById<MaterialButton>(R.id.btnTvWmGray) to WM_COLOR_GRAY,
                findViewById<MaterialButton>(R.id.btnTvWmRed) to WM_COLOR_RED,
                findViewById<MaterialButton>(R.id.btnTvWmBlack) to WM_COLOR_BLACK,
                findViewById<MaterialButton>(R.id.btnTvWmBlue) to WM_COLOR_BLUE
            )
            fun syncColor() {
                colorButtons.forEach { (btn, c) -> btn.isSelected = (watermarkColorRgb == c) }
            }
            colorButtons.forEach { (btn, c) -> btn.setOnClickListener { watermarkColorRgb = c; syncColor() } }
            syncColor()
        } else {
            val seekOpacity = findViewById<SeekBar>(R.id.seekWatermarkOpacity)
            seekOpacity.progress = ((watermarkOpacity * 100).toInt() - 10).coerceIn(0, 90)
            seekOpacity.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                    watermarkOpacity = ((progress + 10).coerceIn(10, 100)) / 100f
                    updateOpacityLabel()
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })

            findViewById<Chip>(R.id.chipWmCenter).setOnClickListener {
                watermarkStyle = PdfToolboxEngine.WatermarkStyle.CENTERED_DIAGONAL
            }
            findViewById<Chip>(R.id.chipWmTiled).setOnClickListener {
                watermarkStyle = PdfToolboxEngine.WatermarkStyle.TILED
            }
            findViewById<Chip>(R.id.chipWmCorners).setOnClickListener {
                watermarkStyle = PdfToolboxEngine.WatermarkStyle.CORNERS
            }

            findViewById<Chip>(R.id.chipWmGray).setOnClickListener { watermarkColorRgb = WM_COLOR_GRAY }
            findViewById<Chip>(R.id.chipWmRed).setOnClickListener { watermarkColorRgb = WM_COLOR_RED }
            findViewById<Chip>(R.id.chipWmBlack).setOnClickListener { watermarkColorRgb = WM_COLOR_BLACK }
            findViewById<Chip>(R.id.chipWmBlue).setOnClickListener { watermarkColorRgb = WM_COLOR_BLUE }
        }
    }

    private fun bindImageFormatControls() {
        findViewById<View>(R.id.layoutImageFormat).visibility = View.VISIBLE
        if (isTv) {
            val btnPng = findViewById<MaterialButton>(R.id.btnTvFmtPng)
            val btnJpeg = findViewById<MaterialButton>(R.id.btnTvFmtJpeg)
            fun syncFmt() {
                btnPng.isSelected = pdfToImagesAsPng
                btnJpeg.isSelected = !pdfToImagesAsPng
            }
            btnPng.setOnClickListener { pdfToImagesAsPng = true; syncFmt() }
            btnJpeg.setOnClickListener { pdfToImagesAsPng = false; syncFmt() }
            syncFmt()
        } else {
            findViewById<Chip>(R.id.chipFmtPng).setOnClickListener { pdfToImagesAsPng = true }
            findViewById<Chip>(R.id.chipFmtJpeg).setOnClickListener { pdfToImagesAsPng = false }
        }
    }

    override fun onDestroy() {
        cancelFlag.set(true)
        ToolFileStagingHelper.cleanupUnifiedPickerFiles(this, selectedPaths)
        super.onDestroy()
    }

    private fun updateSummary() {
        txtFileSummary.text = if (selectedPaths.isEmpty()) {
            getString(R.string.tool_error_no_files)
        } else {
            selectedPaths.joinToString("\n") { "• ${ToolFileStagingHelper.displayNameForPath(this, it)}" }
        }
        btnClearFiles.visibility =
            if (toolId == ToolIds.PDF_IMAGES_TO_PDF && selectedPaths.isNotEmpty()) View.VISIBLE else View.GONE
    }

    private fun requiresPdfPassword(): Boolean = toolId in setOf(
        ToolIds.PDF_TO_IMAGES,
        ToolIds.PDF_WATERMARK,
        ToolIds.PDF_CROP_MARGINS,
        ToolIds.PDF_REMOVE_BLANK,
        ToolIds.PDF_EXTRACT_IMAGES,
        ToolIds.PDF_TO_WORD,
        ToolIds.PDF_OCR_SEARCHABLE
    )

    private fun runTool() {
        if (selectedPaths.isEmpty()) {
            Toast.makeText(this, R.string.tool_error_no_files, Toast.LENGTH_SHORT).show()
            return
        }

        if (toolId == ToolIds.PDF_CROP_MARGINS) {
            val inset = edtParam.text?.toString()?.trim()?.toFloatOrNull()
            if (inset == null || inset <= 0f) {
                Toast.makeText(this, R.string.pdf_crop_invalid_margin, Toast.LENGTH_SHORT).show()
                return
            }
        }

        val customName = ToolPickerHelper.readCustomOutputName(this)
        cancelFlag.set(false)
        btnProcess.isEnabled = false
        progressBar.progress = 0
        progressBar.visibility = View.VISIBLE
        btnCancelOp.visibility = View.VISIBLE
        if (isTv) btnCancelOp.requestFocus()

        lifecycleScope.launch(Dispatchers.IO) {
            val tempDir = ToolFileStagingHelper.createSessionTempDir(this@PdfPageToolsActivity, "pdf_tool")
            var pendingOutFile: File? = null
            try {
                val stagedFiles = selectedPaths.mapNotNull {
                    ToolFileStagingHelper.stageToLocalFile(this@PdfPageToolsActivity, it, tempDir)?.localFile
                }
                if (stagedFiles.isEmpty()) {
                    showToast(getString(R.string.tool_error_invalid_file))
                    return@launch
                }
                val first = stagedFiles.first()

                val pdfPassword: String? = if (requiresPdfPassword()) {
                    val resolved = PdfPasswordPromptHelper.resolvePasswordIfNeeded(this@PdfPageToolsActivity, first)
                    if (resolved == null) {
                        return@launch
                    }
                    resolved.ifEmpty { null }
                } else {
                    null
                }

                val outDir = ToolFileStagingHelper.prepareWorkingOutputDir(
                    this@PdfPageToolsActivity, outputDestination, tempDir
                )
                val onProg: (Int) -> Unit = { pct -> runOnUiThread { progressBar.progress = pct } }
                val isCanc: () -> Boolean = { cancelFlag.get() }

                when (toolId) {
                    ToolIds.PDF_IMAGES_TO_PDF -> {
                        val desired = ToolOutputDestination.buildCustomFileName(customName, "images_${System.currentTimeMillis()}", "pdf")
                        val outFile = ToolFileStagingHelper.uniqueFile(outDir, desired).also { pendingOutFile = it }
                        val ok = PdfConverter(this@PdfPageToolsActivity).convertImagesToPdf(
                            stagedFiles.map { it.absolutePath },
                            outFile.absolutePath,
                            password = null,
                            onProgress = { cur, tot -> onProg((cur * 100) / tot.coerceAtLeast(1)) },
                            isCancelled = isCanc
                        )
                        pendingOutFile = null
                        finishSingle(ok, outFile)
                    }
                    ToolIds.PDF_TO_IMAGES -> {
                        val rawOuts = PdfToolboxEngine.pdfToImages(
                            this@PdfPageToolsActivity, first, outDir,
                            asPng = pdfToImagesAsPng, scale = 2.0f,
                            password = pdfPassword, onProgress = onProg, isCancelled = isCanc
                        )
                        val outs = ToolFileStagingHelper.applyCustomPrefixToOutputs(outDir, rawOuts, customName)
                        finishMulti(outs)
                    }
                    ToolIds.PDF_WATERMARK -> {
                        val text = edtParam.text?.toString()?.trim().orEmpty().ifEmpty { getString(R.string.pdf_watermark_default) }
                        val desired = ToolOutputDestination.buildCustomFileName(customName, "${first.nameWithoutExtension}_watermarked", "pdf")
                        val outFile = ToolFileStagingHelper.uniqueFile(outDir, desired).also { pendingOutFile = it }
                        val ok = PdfToolboxEngine.watermarkPdf(
                            context = this@PdfPageToolsActivity,
                            input = first,
                            output = outFile,
                            text = text,
                            opacity = watermarkOpacity,
                            angleDeg = 45f,
                            password = pdfPassword,
                            style = watermarkStyle,
                            colorRgb = watermarkColorRgb,
                            onProgress = onProg,
                            isCancelled = isCanc
                        )
                        pendingOutFile = null
                        finishSingle(ok, outFile)
                    }
                    ToolIds.PDF_CROP_MARGINS -> {
                        val inset = edtParam.text?.toString()?.trim()?.toFloatOrNull() ?: 36f
                        val desired = ToolOutputDestination.buildCustomFileName(customName, "${first.nameWithoutExtension}_cropped", "pdf")
                        val outFile = ToolFileStagingHelper.uniqueFile(outDir, desired).also { pendingOutFile = it }
                        val ok = PdfToolboxEngine.cropPdfMargins(
                            this@PdfPageToolsActivity, first, outFile, inset, pdfPassword, onProg, isCanc
                        )
                        pendingOutFile = null
                        finishSingle(ok, outFile)
                    }
                    ToolIds.PDF_REMOVE_BLANK -> {
                        val blanks = PdfToolboxEngine.detectBlankPages(
                            this@PdfPageToolsActivity, first, 0.004f, pdfPassword, onProg, isCanc
                        )
                        if (cancelFlag.get()) {
                            showToast(getString(R.string.tool_cancelled))
                            return@launch
                        }
                        val totalPages = PdfToolboxEngine.getPageCount(this@PdfPageToolsActivity, first, pdfPassword)
                        if (blanks.isEmpty()) {
                            showToast(getString(R.string.pdf_no_blank_pages))
                        } else if (blanks.size >= totalPages) {
                            showToast(getString(R.string.pdf_all_pages_blank))
                        } else {
                            val desired = ToolOutputDestination.buildCustomFileName(customName, "${first.nameWithoutExtension}_cleaned", "pdf")
                            val outFile = ToolFileStagingHelper.uniqueFile(outDir, desired).also { pendingOutFile = it }
                            val ok = PdfToolboxEngine.removePages(
                                this@PdfPageToolsActivity, first, blanks.toSet(), outFile, pdfPassword
                            )
                            pendingOutFile = null
                            if (ok) {
                                showToast(getString(R.string.pdf_removed_blank_count, blanks.size))
                            }
                            finishSingle(ok, outFile)
                        }
                    }
                    ToolIds.PDF_EXTRACT_IMAGES -> {
                        val rawOuts = PdfToolboxEngine.extractImagesFromPdf(
                            this@PdfPageToolsActivity, first, outDir, pdfPassword, onProg, isCanc
                        )
                        if (cancelFlag.get()) {
                            rawOuts.forEach { runCatching { it.delete() } }
                            showToast(getString(R.string.tool_cancelled))
                        } else if (rawOuts.isEmpty()) {
                            showToast(getString(R.string.pdf_no_images_found))
                        } else {
                            finishMulti(ToolFileStagingHelper.applyCustomPrefixToOutputs(outDir, rawOuts, customName))
                        }
                    }
                    ToolIds.PDF_TO_WORD -> {
                        val desired = ToolOutputDestination.buildCustomFileName(customName, first.nameWithoutExtension, "docx")
                        val outFile = ToolFileStagingHelper.uniqueFile(outDir, desired).also { pendingOutFile = it }
                        val outcome = PdfToolboxEngine.pdfToDocxWithOutcome(
                            this@PdfPageToolsActivity, first, outFile, pdfPassword, onProg, isCanc
                        )
                        pendingOutFile = null
                        when (outcome) {
                            PdfToolboxEngine.PdfToDocxOutcome.SUCCESS -> finishSingle(true, outFile)
                            PdfToolboxEngine.PdfToDocxOutcome.NO_EXTRACTABLE_TEXT -> {
                                runCatching { outFile.delete() }
                                showToast(getString(R.string.pdf_no_extractable_text))
                            }
                            PdfToolboxEngine.PdfToDocxOutcome.CANCELLED -> {
                                runCatching { outFile.delete() }
                                showToast(getString(R.string.tool_cancelled))
                            }
                            PdfToolboxEngine.PdfToDocxOutcome.FAILED -> finishSingle(false, outFile)
                        }
                    }
                    ToolIds.WORD_TO_PDF -> {
                        val desired = ToolOutputDestination.buildCustomFileName(customName, first.nameWithoutExtension, "pdf")
                        val outFile = ToolFileStagingHelper.uniqueFile(outDir, desired).also { pendingOutFile = it }
                        val ok = PdfToolboxEngine.wordToPdf(this@PdfPageToolsActivity, first, outFile, onProg, isCanc)
                        pendingOutFile = null
                        finishSingle(ok, outFile)
                    }
                    ToolIds.MARKDOWN_TO_PDF -> {
                        val desired = ToolOutputDestination.buildCustomFileName(customName, first.nameWithoutExtension, "pdf")
                        val outFile = ToolFileStagingHelper.uniqueFile(outDir, desired).also { pendingOutFile = it }
                        val ok = PdfToolboxEngine.markdownToPdf(this@PdfPageToolsActivity, first, outFile, onProg, isCanc)
                        pendingOutFile = null
                        finishSingle(ok, outFile)
                    }
                    ToolIds.PDF_OCR_SEARCHABLE -> {
                        val desired = ToolOutputDestination.buildCustomFileName(customName, "${first.nameWithoutExtension}_searchable", "pdf")
                        val outFile = ToolFileStagingHelper.uniqueFile(outDir, desired).also { pendingOutFile = it }
                        val ocrRes = PdfToolboxEngine.makeSearchablePdfWithResult(
                            this@PdfPageToolsActivity, first, outFile, pdfPassword, onProg, isCanc
                        )
                        pendingOutFile = null
                        if (ocrRes.success && ocrRes.totalWords == 0) {
                            showToast(getString(R.string.pdf_no_extractable_text))
                        }
                        finishSingle(ocrRes.success, outFile)
                    }
                }
            } catch (e: CancellationException) {
                pendingOutFile?.let { runCatching { it.delete() } }
                throw e
            } catch (e: Exception) {
                pendingOutFile?.let { runCatching { it.delete() } }
                showToast(getString(R.string.tool_error_generic, e.message ?: ""))
            } finally {
                ToolFileStagingHelper.cleanupDir(tempDir)
                withContext(Dispatchers.Main) {
                    progressBar.visibility = View.GONE
                    btnCancelOp.visibility = View.GONE
                    btnProcess.isEnabled = true
                    if (isTv) btnProcess.requestFocus()
                }
            }
        }
    }

    private suspend fun finishSingle(ok: Boolean, outFile: File) {
        if (ok && !cancelFlag.get() && outFile.exists() && outFile.length() > 0L) {
            val pub = ToolFileStagingHelper.publishOutputFiles(this, listOf(outFile), outputDestination)
            withContext(Dispatchers.Main) {
                ToolPickerHelper.showCompletionDialog(this@PdfPageToolsActivity, pub, outputDestination) {
                    resetToolState()
                }
            }
        } else {
            runCatching { outFile.delete() }
            showToast(getString(if (cancelFlag.get()) R.string.tool_cancelled else R.string.tool_error_invalid_file))
        }
    }

    private suspend fun finishMulti(outputs: List<File>) {
        if (outputs.isNotEmpty() && !cancelFlag.get()) {
            val pub = ToolFileStagingHelper.publishOutputFiles(this, outputs, outputDestination)
            withContext(Dispatchers.Main) {
                ToolPickerHelper.showCompletionDialog(this@PdfPageToolsActivity, pub, outputDestination) {
                    resetToolState()
                }
            }
        } else if (cancelFlag.get()) {
            outputs.forEach { runCatching { it.delete() } }
            showToast(getString(R.string.tool_cancelled))
        } else {
            showToast(getString(R.string.tool_error_invalid_file))
        }
    }

    private fun resetToolState() {
        ToolFileStagingHelper.cleanupUnifiedPickerFiles(this, selectedPaths)
        selectedPaths.clear()
        updateSummary()
        ToolPickerHelper.clearOutputName(this)
    }

    private suspend fun showToast(msg: String) {
        withContext(Dispatchers.Main) {
            Toast.makeText(this@PdfPageToolsActivity, msg, Toast.LENGTH_LONG).show()
        }
    }
}
