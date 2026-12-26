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
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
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
import za.kilowatch.ultimatefilemanager.tools.model.PdfPageRangeParser
import za.kilowatch.ultimatefilemanager.tools.model.ToolCatalog
import za.kilowatch.ultimatefilemanager.util.DeviceUtils
import java.io.File

class PdfMergeSplitActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_MODE = "extra_mode"
        const val MODE_MERGE = "merge"
        const val MODE_SPLIT = "split"
    }

    private var isTv = false
    private var mode = MODE_MERGE
    private val selectedPaths = mutableListOf<String>()
    private lateinit var outputDestination: ToolOutputDestination
    private var userChoseDestination = false

    private lateinit var txtFileSummary: TextView
    private lateinit var edtPageRanges: TextInputEditText
    private lateinit var edtSplitEvery: TextInputEditText
    private lateinit var progressBar: ProgressBar
    private lateinit var btnProcess: MaterialButton

    private val pickFilesLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            val picked = ToolPickerHelper.extractPickedPaths(result.data)
            if (picked.isNotEmpty()) {
                if (mode == MODE_MERGE) {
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
        mode = intent.getStringExtra(EXTRA_MODE) ?: MODE_MERGE
        setContentView(if (isTv) R.layout.activity_pdf_merge_split_tv else R.layout.activity_pdf_merge_split)

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main)) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        findViewById<View>(R.id.btnBack).setOnClickListener { finish() }
        findViewById<TextView>(R.id.txtTitle).text = getString(
            if (mode == MODE_MERGE) R.string.tool_pdf_merge_title else R.string.tool_pdf_split_title
        )

        txtFileSummary = findViewById(R.id.txtFileSummary)
        edtPageRanges = findViewById(R.id.edtPageRanges)
        edtSplitEvery = findViewById(R.id.edtSplitEvery)
        progressBar = findViewById(R.id.progressBar)
        btnProcess = findViewById(R.id.btnProcess)

        findViewById<View>(R.id.layoutSplitOptions).visibility =
            if (mode == MODE_SPLIT) View.VISIBLE else View.GONE

        intent.getStringArrayListExtra(ToolsHubActivity.EXTRA_PRESELECTED_PATHS)?.let {
            selectedPaths.addAll(it)
            updateSummary()
        }

        outputDestination = ToolFileStagingHelper.resolveDefaultDestination(this, selectedPaths.firstOrNull())
        ToolPickerHelper.bindSaveLocationCard(
            this,
            outputDestination,
            isPrefixMode = (mode == MODE_SPLIT)
        ) {
            pickFolderLauncher.launch(ToolPickerHelper.buildFolderPickerIntent(this))
        }

        findViewById<View>(R.id.btnPickFiles).setOnClickListener {
            pickFilesLauncher.launch(
                ToolPickerHelper.buildFilePickerIntent(
                    this,
                    ToolCatalog.PDF_EXTENSIONS,
                    multiSelect = (mode == MODE_MERGE)
                )
            )
        }
        btnProcess.setOnClickListener { runOperation() }
    }

    private fun updateSummary() {
        txtFileSummary.text = if (selectedPaths.isEmpty()) {
            getString(R.string.tool_error_no_files)
        } else {
            selectedPaths.joinToString("\n") { p -> "• ${ToolFileStagingHelper.displayNameForPath(this, p)}" }
        }
    }

    private fun runOperation() {
        if (mode == MODE_MERGE && selectedPaths.size < 2) {
            Toast.makeText(this, getString(R.string.tool_error_min_files, 2), Toast.LENGTH_SHORT).show()
            return
        }
        if (mode == MODE_SPLIT && selectedPaths.isEmpty()) {
            Toast.makeText(this, R.string.tool_error_no_files, Toast.LENGTH_SHORT).show()
            return
        }

        val customName = ToolPickerHelper.readCustomOutputName(this)
        btnProcess.isEnabled = false
        progressBar.progress = 0
        progressBar.visibility = View.VISIBLE

        lifecycleScope.launch(Dispatchers.IO) {
            val tempDir = ToolFileStagingHelper.createSessionTempDir(this@PdfMergeSplitActivity, "pdf_ms")
            try {
                val staged = selectedPaths.mapNotNull {
                    ToolFileStagingHelper.stageToLocalFile(this@PdfMergeSplitActivity, it, tempDir)?.localFile
                }
                val outDir = ToolFileStagingHelper.prepareWorkingOutputDir(
                    this@PdfMergeSplitActivity, outputDestination, tempDir
                )

                if (mode == MODE_MERGE) {
                    if (staged.size < 2) {
                        withContext(Dispatchers.Main) {
                            Toast.makeText(this@PdfMergeSplitActivity, R.string.tool_error_invalid_file, Toast.LENGTH_SHORT).show()
                        }
                        return@launch
                    }
                    val desiredName = ToolOutputDestination.buildCustomFileName(
                        customName, "merged_${System.currentTimeMillis()}", "pdf"
                    )
                    val outFile = ToolFileStagingHelper.uniqueFile(outDir, desiredName)
                    val ok = PdfToolboxEngine.mergePdfs(
                        this@PdfMergeSplitActivity,
                        staged,
                        outFile,
                        onProgress = { pct -> runOnUiThread { progressBar.progress = pct } }
                    )
                    if (ok) {
                        val pub = ToolFileStagingHelper.publishOutputFiles(
                            this@PdfMergeSplitActivity, listOf(outFile), outputDestination
                        )
                        withContext(Dispatchers.Main) {
                            ToolPickerHelper.showCompletionDialog(
                                this@PdfMergeSplitActivity,
                                pub,
                                outputDestination
                            ) { resetToolState() }
                        }
                    } else {
                        outFile.delete()
                        withContext(Dispatchers.Main) {
                            Toast.makeText(this@PdfMergeSplitActivity, R.string.tool_error_invalid_file, Toast.LENGTH_LONG).show()
                        }
                    }
                } else {
                    val src = staged.firstOrNull()
                    if (src == null) {
                        withContext(Dispatchers.Main) {
                            Toast.makeText(this@PdfMergeSplitActivity, R.string.tool_error_invalid_file, Toast.LENGTH_SHORT).show()
                        }
                        return@launch
                    }
                    PDFBoxResourceLoader.init(applicationContext)
                    val totalPages = PDDocument.load(src).use { it.numberOfPages }
                    val everyN = edtSplitEvery.text?.toString()?.trim()?.toIntOrNull()
                    val groups = if (everyN != null && everyN > 0) {
                        PdfPageRangeParser.splitEveryN(totalPages, everyN)
                    } else {
                        val spec = edtPageRanges.text?.toString()?.trim().orEmpty()
                        PdfPageRangeParser.parseRangeGroups(spec, totalPages)
                    }
                    val rawOutputs = PdfToolboxEngine.splitPdf(
                        this@PdfMergeSplitActivity,
                        src,
                        groups,
                        outDir,
                        onProgress = { pct -> runOnUiThread { progressBar.progress = pct } }
                    )
                    val outputs = ToolFileStagingHelper.applyCustomPrefixToOutputs(outDir, rawOutputs, customName)
                    val pub = ToolFileStagingHelper.publishOutputFiles(
                        this@PdfMergeSplitActivity, outputs, outputDestination
                    )
                    withContext(Dispatchers.Main) {
                        ToolPickerHelper.showCompletionDialog(
                            this@PdfMergeSplitActivity,
                            pub,
                            outputDestination
                        ) { resetToolState() }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    Toast.makeText(this@PdfMergeSplitActivity, getString(R.string.tool_error_generic, e.message ?: ""), Toast.LENGTH_LONG).show()
                }
            } finally {
                ToolFileStagingHelper.cleanupDir(tempDir)
                withContext(Dispatchers.Main) {
                    progressBar.visibility = View.GONE
                    btnProcess.isEnabled = true
                }
            }
        }
    }

    private fun resetToolState() {
        selectedPaths.clear()
        updateSummary()
        ToolPickerHelper.clearOutputName(this)
    }
}
