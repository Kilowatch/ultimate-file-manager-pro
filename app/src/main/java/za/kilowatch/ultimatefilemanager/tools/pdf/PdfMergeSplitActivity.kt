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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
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
import java.util.concurrent.atomic.AtomicBoolean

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
    private val cancelFlag = AtomicBoolean(false)
    private var pageCountJob: Job? = null

    private lateinit var txtFileSummary: TextView
    private lateinit var btnPickFiles: MaterialButton
    private lateinit var btnClearFiles: MaterialButton
    private lateinit var txtTotalPages: TextView
    private lateinit var edtPageRanges: TextInputEditText
    private lateinit var edtSplitEvery: TextInputEditText
    private lateinit var progressBar: ProgressBar
    private lateinit var btnProcess: MaterialButton
    private lateinit var btnCancelOp: MaterialButton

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
                if (mode == MODE_SPLIT) refreshSplitPageCount()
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
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime()
            )
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        findViewById<View>(R.id.btnBack).setOnClickListener { finish() }
        findViewById<TextView>(R.id.txtTitle).text = getString(
            if (mode == MODE_MERGE) R.string.tool_pdf_merge_title else R.string.tool_pdf_split_title
        )

        txtFileSummary = findViewById(R.id.txtFileSummary)
        btnPickFiles = findViewById(R.id.btnPickFiles)
        btnClearFiles = findViewById(R.id.btnClearFiles)
        txtTotalPages = findViewById(R.id.txtTotalPages)
        edtPageRanges = findViewById(R.id.edtPageRanges)
        edtSplitEvery = findViewById(R.id.edtSplitEvery)
        progressBar = findViewById(R.id.progressBar)
        btnProcess = findViewById(R.id.btnProcess)
        btnCancelOp = findViewById(R.id.btnCancelOp)

        btnPickFiles.setText(
            if (mode == MODE_MERGE) R.string.tool_add_files else R.string.tool_choose_file
        )
        btnClearFiles.setOnClickListener {
            ToolFileStagingHelper.cleanupUnifiedPickerFiles(this, selectedPaths)
            selectedPaths.clear()
            updateSummary()
        }

        findViewById<View>(R.id.layoutSplitOptions).visibility =
            if (mode == MODE_SPLIT) View.VISIBLE else View.GONE

        intent.getStringArrayListExtra(ToolsHubActivity.EXTRA_PRESELECTED_PATHS)?.let { pre ->
            if (mode == MODE_MERGE) {
                selectedPaths.addAll(pre)
            } else {
                pre.firstOrNull()?.let { selectedPaths.add(it) }
            }
            updateSummary()
            if (mode == MODE_SPLIT) refreshSplitPageCount()
        }

        outputDestination = ToolFileStagingHelper.resolveDefaultDestination(this, selectedPaths.firstOrNull())
        ToolPickerHelper.bindSaveLocationCard(
            this,
            outputDestination,
            isPrefixMode = (mode == MODE_SPLIT)
        ) {
            pickFolderLauncher.launch(ToolPickerHelper.buildFolderPickerIntent(this))
        }

        btnPickFiles.setOnClickListener {
            pickFilesLauncher.launch(
                ToolPickerHelper.buildFilePickerIntent(
                    this,
                    ToolCatalog.PDF_EXTENSIONS,
                    multiSelect = (mode == MODE_MERGE)
                )
            )
        }
        btnCancelOp.setOnClickListener { cancelFlag.set(true) }
        btnProcess.setOnClickListener { runOperation() }
    }

    override fun onDestroy() {
        cancelFlag.set(true)
        pageCountJob?.cancel()
        ToolFileStagingHelper.cleanupUnifiedPickerFiles(this, selectedPaths)
        super.onDestroy()
    }

    private fun updateSummary() {
        txtFileSummary.text = if (selectedPaths.isEmpty()) {
            getString(R.string.tool_error_no_files)
        } else {
            selectedPaths.joinToString("\n") { p -> "• ${ToolFileStagingHelper.displayNameForPath(this, p)}" }
        }
        btnClearFiles.visibility =
            if (mode == MODE_MERGE && selectedPaths.isNotEmpty()) View.VISIBLE else View.GONE
        if (selectedPaths.isEmpty()) {
            txtTotalPages.visibility = View.GONE
        }
    }

    private fun refreshSplitPageCount() {
        val firstPath = selectedPaths.firstOrNull()
        if (firstPath == null) {
            txtTotalPages.visibility = View.GONE
            return
        }
        pageCountJob?.cancel()
        pageCountJob = lifecycleScope.launch(Dispatchers.IO) {
            val probeDir = ToolFileStagingHelper.createSessionTempDir(this@PdfMergeSplitActivity, "pdf_probe")
            try {
                val staged = ToolFileStagingHelper.stageToLocalFile(this@PdfMergeSplitActivity, firstPath, probeDir)?.localFile
                val count = if (staged != null) {
                    runCatching { PdfToolboxEngine.getPageCount(this@PdfMergeSplitActivity, staged) }.getOrNull()
                } else {
                    null
                }
                withContext(Dispatchers.Main) {
                    if (count != null && count > 0) {
                        txtTotalPages.text = getString(R.string.pdf_total_pages_label, count)
                        txtTotalPages.visibility = View.VISIBLE
                    } else {
                        txtTotalPages.visibility = View.GONE
                    }
                }
            } finally {
                ToolFileStagingHelper.cleanupDir(probeDir)
            }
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
        cancelFlag.set(false)
        btnProcess.isEnabled = false
        progressBar.progress = 0
        progressBar.visibility = View.VISIBLE
        btnCancelOp.visibility = View.VISIBLE
        if (isTv) btnCancelOp.requestFocus()

        lifecycleScope.launch(Dispatchers.IO) {
            val tempDir = ToolFileStagingHelper.createSessionTempDir(this@PdfMergeSplitActivity, "pdf_ms")
            var pendingOutFile: File? = null
            var pendingOutputs: List<File> = emptyList()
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
                    val passwords = HashMap<File, String>()
                    for (file in staged) {
                        val pwd = PdfPasswordPromptHelper.resolvePasswordIfNeeded(this@PdfMergeSplitActivity, file)
                            ?: return@launch
                        if (pwd.isNotEmpty()) passwords[file] = pwd
                    }

                    val desiredName = ToolOutputDestination.buildCustomFileName(
                        customName, "merged_${System.currentTimeMillis()}", "pdf"
                    )
                    val outFile = ToolFileStagingHelper.uniqueFile(outDir, desiredName).also { pendingOutFile = it }
                    val ok = PdfToolboxEngine.mergePdfs(
                        context = this@PdfMergeSplitActivity,
                        inputs = staged,
                        output = outFile,
                        passwords = passwords,
                        onProgress = { pct -> runOnUiThread { progressBar.progress = pct } },
                        isCancelled = { cancelFlag.get() }
                    )
                    pendingOutFile = null
                    if (ok && !cancelFlag.get()) {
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
                        runCatching { outFile.delete() }
                        withContext(Dispatchers.Main) {
                            Toast.makeText(
                                this@PdfMergeSplitActivity,
                                if (cancelFlag.get()) R.string.tool_cancelled else R.string.tool_error_invalid_file,
                                Toast.LENGTH_LONG
                            ).show()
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
                    val resolvedPwd = PdfPasswordPromptHelper.resolvePasswordIfNeeded(this@PdfMergeSplitActivity, src)
                        ?: return@launch
                    val pdfPassword = resolvedPwd.ifEmpty { null }

                    val totalPages = PdfToolboxEngine.getPageCount(this@PdfMergeSplitActivity, src, pdfPassword)
                    withContext(Dispatchers.Main) {
                        txtTotalPages.text = getString(R.string.pdf_total_pages_label, totalPages)
                        txtTotalPages.visibility = View.VISIBLE
                    }
                    val everyN = edtSplitEvery.text?.toString()?.trim()?.toIntOrNull()
                    val spec = edtPageRanges.text?.toString()?.trim().orEmpty()
                    val groups = when {
                        everyN != null && everyN > 0 -> PdfPageRangeParser.splitEveryN(totalPages, everyN)
                        spec.isNotEmpty() -> PdfPageRangeParser.parseRangeGroups(spec, totalPages)
                        else -> PdfPageRangeParser.splitEveryN(totalPages, 1)
                    }
                    val rawOutputs = PdfToolboxEngine.splitPdf(
                        context = this@PdfMergeSplitActivity,
                        input = src,
                        pageGroups = groups,
                        outputDir = outDir,
                        password = pdfPassword,
                        onProgress = { pct -> runOnUiThread { progressBar.progress = pct } },
                        isCancelled = { cancelFlag.get() }
                    )
                    pendingOutputs = rawOutputs
                    if (cancelFlag.get() || rawOutputs.isEmpty()) {
                        rawOutputs.forEach { runCatching { it.delete() } }
                        withContext(Dispatchers.Main) {
                            Toast.makeText(
                                this@PdfMergeSplitActivity,
                                if (cancelFlag.get()) R.string.tool_cancelled else R.string.tool_error_invalid_file,
                                Toast.LENGTH_LONG
                            ).show()
                        }
                        return@launch
                    }
                    val outputs = ToolFileStagingHelper.applyCustomPrefixToOutputs(outDir, rawOutputs, customName)
                    pendingOutputs = emptyList()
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
                pendingOutFile?.let { runCatching { it.delete() } }
                pendingOutputs.forEach { runCatching { it.delete() } }
                throw e
            } catch (e: Exception) {
                pendingOutFile?.let { runCatching { it.delete() } }
                pendingOutputs.forEach { runCatching { it.delete() } }
                withContext(Dispatchers.Main) {
                    Toast.makeText(this@PdfMergeSplitActivity, getString(R.string.tool_error_generic, e.message ?: ""), Toast.LENGTH_LONG).show()
                }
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

    private fun resetToolState() {
        ToolFileStagingHelper.cleanupUnifiedPickerFiles(this, selectedPaths)
        selectedPaths.clear()
        updateSummary()
        ToolPickerHelper.clearOutputName(this)
    }
}
