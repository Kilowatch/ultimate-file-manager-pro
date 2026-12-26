package za.kilowatch.ultimatefilemanager.tools.pdf

import android.content.Context
import android.os.Bundle
import android.view.View
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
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
    }

    private var isTv = false
    private var toolId: String = ToolIds.PDF_TO_IMAGES
    private val selectedPaths = mutableListOf<String>()
    private lateinit var outputDestination: ToolOutputDestination
    private var userChoseDestination = false
    private val cancelFlag = AtomicBoolean(false)

    private lateinit var txtFileSummary: TextView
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
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        findViewById<View>(R.id.btnBack).setOnClickListener { finish() }
        ToolCatalog.findById(toolId)?.let { def ->
            findViewById<TextView>(R.id.txtTitle).text = getString(def.titleRes)
        }

        txtFileSummary = findViewById(R.id.txtFileSummary)
        tilParam = findViewById(R.id.tilParam)
        edtParam = findViewById(R.id.edtParam)
        progressBar = findViewById(R.id.progressBar)
        btnProcess = findViewById(R.id.btnProcess)
        btnCancelOp = findViewById(R.id.btnCancelOp)

        when (toolId) {
            ToolIds.PDF_WATERMARK -> {
                tilParam.visibility = View.VISIBLE
                tilParam.hint = getString(R.string.pdf_watermark_text_hint)
                edtParam.setText(getString(R.string.pdf_watermark_default))
            }
            ToolIds.PDF_CROP_MARGINS -> {
                tilParam.visibility = View.VISIBLE
                tilParam.hint = getString(R.string.pdf_crop_margin_hint)
                edtParam.setText("36")
            }
        }

        intent.getStringArrayListExtra(ToolsHubActivity.EXTRA_PRESELECTED_PATHS)?.let {
            selectedPaths.addAll(it)
            updateSummary()
        }

        outputDestination = ToolFileStagingHelper.resolveDefaultDestination(this, selectedPaths.firstOrNull())
        val isMultiOut = toolId == ToolIds.PDF_TO_IMAGES || toolId == ToolIds.PDF_EXTRACT_IMAGES
        ToolPickerHelper.bindSaveLocationCard(this, outputDestination, isPrefixMode = isMultiOut) {
            pickFolderLauncher.launch(ToolPickerHelper.buildFolderPickerIntent(this))
        }

        findViewById<View>(R.id.btnPickFiles).setOnClickListener {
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

    override fun onDestroy() {
        cancelFlag.set(true)
        super.onDestroy()
    }

    private fun updateSummary() {
        txtFileSummary.text = if (selectedPaths.isEmpty()) {
            getString(R.string.tool_error_no_files)
        } else {
            selectedPaths.joinToString("\n") { "• ${ToolFileStagingHelper.displayNameForPath(this, it)}" }
        }
    }

    private fun runTool() {
        if (selectedPaths.isEmpty()) {
            Toast.makeText(this, R.string.tool_error_no_files, Toast.LENGTH_SHORT).show()
            return
        }

        val customName = ToolPickerHelper.readCustomOutputName(this)
        cancelFlag.set(false)
        btnProcess.isEnabled = false
        progressBar.progress = 0
        progressBar.visibility = View.VISIBLE
        btnCancelOp.visibility = View.VISIBLE

        lifecycleScope.launch(Dispatchers.IO) {
            val tempDir = ToolFileStagingHelper.createSessionTempDir(this@PdfPageToolsActivity, "pdf_tool")
            try {
                val stagedFiles = selectedPaths.mapNotNull {
                    ToolFileStagingHelper.stageToLocalFile(this@PdfPageToolsActivity, it, tempDir)?.localFile
                }
                if (stagedFiles.isEmpty()) {
                    showToast(getString(R.string.tool_error_invalid_file))
                    return@launch
                }
                val first = stagedFiles.first()
                val outDir = ToolFileStagingHelper.prepareWorkingOutputDir(
                    this@PdfPageToolsActivity, outputDestination, tempDir
                )
                val onProg: (Int) -> Unit = { pct -> runOnUiThread { progressBar.progress = pct } }
                val isCanc: () -> Boolean = { cancelFlag.get() }

                when (toolId) {
                    ToolIds.PDF_IMAGES_TO_PDF -> {
                        val desired = ToolOutputDestination.buildCustomFileName(customName, "images_${System.currentTimeMillis()}", "pdf")
                        val outFile = ToolFileStagingHelper.uniqueFile(outDir, desired)
                        val ok = PdfConverter(this@PdfPageToolsActivity).convertImagesToPdf(
                            stagedFiles.map { it.absolutePath },
                            outFile.absolutePath,
                            password = null,
                            onProgress = { cur, tot -> onProg((cur * 100) / tot.coerceAtLeast(1)) },
                            isCancelled = isCanc
                        )
                        finishSingle(ok, outFile)
                    }
                    ToolIds.PDF_TO_IMAGES -> {
                        val rawOuts = PdfToolboxEngine.pdfToImages(this@PdfPageToolsActivity, first, outDir, true, 2.0f, null, onProg, isCanc)
                        val outs = ToolFileStagingHelper.applyCustomPrefixToOutputs(outDir, rawOuts, customName)
                        finishMulti(outs)
                    }
                    ToolIds.PDF_WATERMARK -> {
                        val text = edtParam.text?.toString()?.trim().orEmpty().ifEmpty { getString(R.string.pdf_watermark_default) }
                        val desired = ToolOutputDestination.buildCustomFileName(customName, "${first.nameWithoutExtension}_watermarked", "pdf")
                        val outFile = ToolFileStagingHelper.uniqueFile(outDir, desired)
                        val ok = PdfToolboxEngine.watermarkPdf(this@PdfPageToolsActivity, first, outFile, text, 0.25f, 45f, null, onProg, isCanc)
                        finishSingle(ok, outFile)
                    }
                    ToolIds.PDF_CROP_MARGINS -> {
                        val inset = edtParam.text?.toString()?.trim()?.toFloatOrNull() ?: 36f
                        val desired = ToolOutputDestination.buildCustomFileName(customName, "${first.nameWithoutExtension}_cropped", "pdf")
                        val outFile = ToolFileStagingHelper.uniqueFile(outDir, desired)
                        val ok = PdfToolboxEngine.cropPdfMargins(this@PdfPageToolsActivity, first, outFile, inset, null, onProg, isCanc)
                        finishSingle(ok, outFile)
                    }
                    ToolIds.PDF_REMOVE_BLANK -> {
                        val blanks = PdfToolboxEngine.detectBlankPages(this@PdfPageToolsActivity, first, 0.004f, null, onProg, isCanc)
                        if (blanks.isEmpty()) {
                            showToast(getString(R.string.pdf_no_blank_pages))
                        } else {
                            val desired = ToolOutputDestination.buildCustomFileName(customName, "${first.nameWithoutExtension}_cleaned", "pdf")
                            val outFile = ToolFileStagingHelper.uniqueFile(outDir, desired)
                            val ok = PdfToolboxEngine.removePages(this@PdfPageToolsActivity, first, blanks.toSet(), outFile)
                            finishSingle(ok, outFile)
                        }
                    }
                    ToolIds.PDF_EXTRACT_IMAGES -> {
                        val rawOuts = PdfToolboxEngine.extractImagesFromPdf(this@PdfPageToolsActivity, first, outDir, null, onProg, isCanc)
                        if (rawOuts.isEmpty()) showToast(getString(R.string.pdf_no_images_found))
                        else finishMulti(ToolFileStagingHelper.applyCustomPrefixToOutputs(outDir, rawOuts, customName))
                    }
                    ToolIds.PDF_TO_WORD -> {
                        val desired = ToolOutputDestination.buildCustomFileName(customName, first.nameWithoutExtension, "docx")
                        val outFile = ToolFileStagingHelper.uniqueFile(outDir, desired)
                        val ok = PdfToolboxEngine.pdfToDocx(this@PdfPageToolsActivity, first, outFile, null, onProg, isCanc)
                        finishSingle(ok, outFile)
                    }
                    ToolIds.WORD_TO_PDF -> {
                        val desired = ToolOutputDestination.buildCustomFileName(customName, first.nameWithoutExtension, "pdf")
                        val outFile = ToolFileStagingHelper.uniqueFile(outDir, desired)
                        val ok = PdfToolboxEngine.wordToPdf(this@PdfPageToolsActivity, first, outFile, onProg, isCanc)
                        finishSingle(ok, outFile)
                    }
                    ToolIds.MARKDOWN_TO_PDF -> {
                        val desired = ToolOutputDestination.buildCustomFileName(customName, first.nameWithoutExtension, "pdf")
                        val outFile = ToolFileStagingHelper.uniqueFile(outDir, desired)
                        val ok = PdfToolboxEngine.markdownToPdf(this@PdfPageToolsActivity, first, outFile, onProg, isCanc)
                        finishSingle(ok, outFile)
                    }
                    ToolIds.PDF_OCR_SEARCHABLE -> {
                        val desired = ToolOutputDestination.buildCustomFileName(customName, "${first.nameWithoutExtension}_searchable", "pdf")
                        val outFile = ToolFileStagingHelper.uniqueFile(outDir, desired)
                        val ok = PdfToolboxEngine.makeSearchablePdf(this@PdfPageToolsActivity, first, outFile, null, onProg, isCanc)
                        finishSingle(ok, outFile)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                showToast(getString(R.string.tool_error_generic, e.message ?: ""))
            } finally {
                ToolFileStagingHelper.cleanupDir(tempDir)
                withContext(Dispatchers.Main) {
                    progressBar.visibility = View.GONE
                    btnCancelOp.visibility = View.GONE
                    btnProcess.isEnabled = true
                }
            }
        }
    }

    private suspend fun finishSingle(ok: Boolean, outFile: File) {
        if (ok && !cancelFlag.get() && outFile.exists()) {
            val pub = ToolFileStagingHelper.publishOutputFiles(this, listOf(outFile), outputDestination)
            withContext(Dispatchers.Main) {
                ToolPickerHelper.showCompletionDialog(this@PdfPageToolsActivity, pub, outputDestination) {
                    resetToolState()
                }
            }
        } else {
            outFile.delete()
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
            outputs.forEach { it.delete() }
            showToast(getString(R.string.tool_cancelled))
        } else {
            showToast(getString(R.string.tool_error_invalid_file))
        }
    }

    private fun resetToolState() {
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
