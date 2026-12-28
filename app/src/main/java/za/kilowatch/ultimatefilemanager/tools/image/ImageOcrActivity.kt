package za.kilowatch.ultimatefilemanager.tools.image

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.os.Bundle
import android.view.View
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.material.textfield.TextInputEditText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.settings.LocaleHelper
import za.kilowatch.ultimatefilemanager.settings.ThemeHelper
import za.kilowatch.ultimatefilemanager.tools.common.ToolFileStagingHelper
import za.kilowatch.ultimatefilemanager.tools.common.ToolImageDecoder
import za.kilowatch.ultimatefilemanager.tools.common.ToolOutputDestination
import za.kilowatch.ultimatefilemanager.tools.common.ToolPickerHelper
import za.kilowatch.ultimatefilemanager.tools.common.ToolPreferencesManager
import za.kilowatch.ultimatefilemanager.tools.hub.ToolsHubActivity
import za.kilowatch.ultimatefilemanager.tools.ocr.OfflineOcrEngine
import za.kilowatch.ultimatefilemanager.util.DeviceUtils

class ImageOcrActivity : AppCompatActivity() {

    private var isTv = false
    private var selectedPath: String? = null
    private lateinit var outputDestination: ToolOutputDestination
    private var userChoseDestination = false
    private var previewBitmap: Bitmap? = null
    private var ocrJob: Job? = null

    private lateinit var imgPreview: ImageView
    private lateinit var edtExtractedText: TextInputEditText
    private lateinit var progressBar: ProgressBar
    private lateinit var btnSaveTxt: View

    private val pickImage = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            val picked = ToolPickerHelper.extractPickedPaths(result.data).firstOrNull()
            if (picked != null) {
                selectedPath = picked
                if (!userChoseDestination) {
                    outputDestination = ToolFileStagingHelper.resolveDefaultDestination(this, picked)
                    ToolPickerHelper.updateSaveLocationLabel(this, outputDestination)
                }
                runOcr(picked)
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
        setContentView(if (isTv) R.layout.activity_image_ocr_tv else R.layout.activity_image_ocr)

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main)) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        findViewById<View>(R.id.btnBack).setOnClickListener { finish() }
        imgPreview = findViewById(R.id.imgPreview)
        edtExtractedText = findViewById(R.id.edtExtractedText)
        progressBar = findViewById(R.id.progressBar)
        btnSaveTxt = findViewById(R.id.btnSaveTxt)

        val preselectedFirst = intent.getStringArrayListExtra(ToolsHubActivity.EXTRA_PRESELECTED_PATHS)?.firstOrNull()
        outputDestination = ToolFileStagingHelper.resolveDefaultDestination(this, preselectedFirst)
        ToolPickerHelper.bindSaveLocationCard(this, outputDestination) {
            pickFolderLauncher.launch(ToolPickerHelper.buildFolderPickerIntent(this))
        }

        findViewById<View>(R.id.btnPickFile).setOnClickListener {
            pickImage.launch(
                ToolPickerHelper.buildFilePickerIntent(
                    this,
                    ToolImageDecoder.DECODABLE_IMAGE_EXTENSIONS,
                    multiSelect = false
                )
            )
        }
        findViewById<View>(R.id.btnCopy).setOnClickListener {
            val txt = edtExtractedText.text?.toString().orEmpty()
            if (txt.isBlank()) {
                Toast.makeText(this, R.string.ocr_empty_text_warning, Toast.LENGTH_SHORT).show()
            } else {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("OCR", txt))
                Toast.makeText(this, R.string.ocr_copied_clipboard, Toast.LENGTH_SHORT).show()
            }
        }
        btnSaveTxt.setOnClickListener { saveText() }

        preselectedFirst?.let {
            selectedPath = it
            runOcr(it)
        }
    }

    override fun onDestroy() {
        ocrJob?.cancel()
        imgPreview.setImageDrawable(null)
        previewBitmap?.recycle()
        previewBitmap = null
        selectedPath?.let { ToolFileStagingHelper.cleanupUnifiedPickerFiles(this, listOf(it)) }
        super.onDestroy()
    }

    private fun runOcr(path: String) {
        ocrJob?.cancel()
        progressBar.visibility = View.VISIBLE
        ocrJob = lifecycleScope.launch(Dispatchers.IO) {
            val bmp = ToolImageDecoder.decodeBounded(this@ImageOcrActivity, path, maxDim = 2200)
            if (bmp == null) {
                withContext(Dispatchers.Main) {
                    progressBar.visibility = View.GONE
                    Toast.makeText(this@ImageOcrActivity, R.string.tool_error_invalid_file, Toast.LENGTH_SHORT).show()
                }
                return@launch
            }
            var handedOffToUi = false
            try {
                val result = OfflineOcrEngine.recognizeTextResult(this@ImageOcrActivity, bmp) { !isActive }
                if (!isActive) return@launch
                withContext(Dispatchers.Main) {
                    val old = previewBitmap
                    imgPreview.setImageBitmap(bmp)
                    previewBitmap = bmp
                    handedOffToUi = true
                    old?.recycle()
                    progressBar.visibility = View.GONE
                    when (result) {
                        is OfflineOcrEngine.OcrResult.Success -> {
                            edtExtractedText.setText(result.text)
                        }
                        is OfflineOcrEngine.OcrResult.NoText -> {
                            edtExtractedText.setText("")
                            Toast.makeText(
                                this@ImageOcrActivity,
                                R.string.ocr_no_text_detected,
                                Toast.LENGTH_LONG
                            ).show()
                        }
                        is OfflineOcrEngine.OcrResult.Error -> {
                            edtExtractedText.setText("")
                            Toast.makeText(
                                this@ImageOcrActivity,
                                getString(R.string.ocr_engine_error, result.message),
                                Toast.LENGTH_LONG
                            ).show()
                        }
                    }
                }
            } finally {
                if (!handedOffToUi && !bmp.isRecycled) {
                    bmp.recycle()
                }
            }
        }
    }

    private fun saveText() {
        val text = edtExtractedText.text?.toString().orEmpty()
        if (text.isBlank()) {
            Toast.makeText(this, R.string.ocr_empty_text_warning, Toast.LENGTH_SHORT).show()
            return
        }
        val customName = ToolPickerHelper.readCustomOutputName(this)
        btnSaveTxt.isEnabled = false
        progressBar.visibility = View.VISIBLE
        lifecycleScope.launch(Dispatchers.IO) {
            val tempDir = ToolFileStagingHelper.createSessionTempDir(this@ImageOcrActivity, "ocr_txt")
            try {
                val outDir = ToolFileStagingHelper.prepareWorkingOutputDir(
                    this@ImageOcrActivity, outputDestination, tempDir
                )
                val base = selectedPath
                    ?.let { ToolFileStagingHelper.displayNameForPath(this@ImageOcrActivity, it).substringBeforeLast('.') }
                    ?.ifBlank { "ocr" } ?: "ocr"
                val desiredName = ToolOutputDestination.buildCustomFileName(customName, "${base}_ocr", "txt")
                val outFile = ToolFileStagingHelper.uniqueFile(outDir, desiredName)
                outFile.writeText(text, Charsets.UTF_8)
                val pub = ToolFileStagingHelper.publishOutputFiles(
                    this@ImageOcrActivity, listOf(outFile), outputDestination
                )
                withContext(Dispatchers.Main) {
                    ToolPickerHelper.showCompletionDialog(
                        this@ImageOcrActivity,
                        pub,
                        outputDestination
                    ) { resetToolState() }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    Toast.makeText(
                        this@ImageOcrActivity,
                        getString(R.string.tool_error_generic, e.message ?: ""),
                        Toast.LENGTH_LONG
                    ).show()
                }
            } finally {
                ToolFileStagingHelper.cleanupDir(tempDir)
                withContext(Dispatchers.Main) {
                    progressBar.visibility = View.GONE
                    btnSaveTxt.isEnabled = true
                }
            }
        }
    }

    private fun resetToolState() {
        ocrJob?.cancel()
        selectedPath = null
        imgPreview.setImageDrawable(null)
        previewBitmap?.recycle()
        previewBitmap = null
        edtExtractedText.setText("")
        ToolPickerHelper.clearOutputName(this)
    }
}
