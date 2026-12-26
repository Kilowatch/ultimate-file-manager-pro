package za.kilowatch.ultimatefilemanager.tools.image

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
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
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.ChipGroup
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
import za.kilowatch.ultimatefilemanager.util.DeviceUtils
import java.io.File
import java.io.FileOutputStream

class BackgroundRemoverActivity : AppCompatActivity() {

    private var isTv = false
    private var selectedPath: String? = null
    private lateinit var outputDestination: ToolOutputDestination
    private var userChoseDestination = false
    private var displayedBitmap: Bitmap? = null
    private var resultBitmap: Bitmap? = null
    private var bgColor: Int? = null

    private lateinit var imgPreview: ImageView
    private lateinit var progressBar: ProgressBar
    private lateinit var btnProcess: MaterialButton
    private lateinit var btnSave: MaterialButton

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
                loadPreview(picked)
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
        setContentView(if (isTv) R.layout.activity_background_remover_tv else R.layout.activity_background_remover)

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main)) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        findViewById<View>(R.id.btnBack).setOnClickListener { finish() }
        imgPreview = findViewById(R.id.imgPreview)
        progressBar = findViewById(R.id.progressBar)
        btnProcess = findViewById(R.id.btnProcess)
        btnSave = findViewById(R.id.btnSave)

        val preselectedFirst = intent.getStringArrayListExtra(ToolsHubActivity.EXTRA_PRESELECTED_PATHS)?.firstOrNull()
        outputDestination = ToolFileStagingHelper.resolveDefaultDestination(this, preselectedFirst)
        ToolPickerHelper.bindSaveLocationCard(this, outputDestination) {
            pickFolderLauncher.launch(ToolPickerHelper.buildFolderPickerIntent(this))
        }

        findViewById<View>(R.id.btnPickFile).setOnClickListener {
            pickImage.launch(
                ToolPickerHelper.buildFilePickerIntent(this, ToolCatalog.IMAGE_EXTENSIONS, multiSelect = false)
            )
        }
        if (isTv) {
            val tvBtns = listOf(
                findViewById<MaterialButton>(R.id.btnTvBgTransparent) to null,
                findViewById<MaterialButton>(R.id.btnTvBgWhite) to Color.WHITE,
                findViewById<MaterialButton>(R.id.btnTvBgBlack) to Color.BLACK
            )
            fun sync() = tvBtns.forEach { (b, c) -> b.isSelected = (c == bgColor) }
            tvBtns.forEach { (b, c) -> b.setOnClickListener { bgColor = c; sync() } }
            sync()
        } else {
            findViewById<ChipGroup?>(R.id.chipGroupBg)?.setOnCheckedStateChangeListener { _, ids ->
                bgColor = when (ids.firstOrNull()) {
                    R.id.chipBgWhite -> Color.WHITE
                    R.id.chipBgBlack -> Color.BLACK
                    else -> null
                }
            }
        }
        btnProcess.setOnClickListener { runRemoval() }
        btnSave.setOnClickListener { saveResult() }

        preselectedFirst?.let {
            selectedPath = it
            loadPreview(it)
        }
    }

    override fun onDestroy() {
        imgPreview.setImageDrawable(null)
        if (displayedBitmap !== resultBitmap) displayedBitmap?.recycle()
        displayedBitmap = null
        resultBitmap?.recycle()
        resultBitmap = null
        super.onDestroy()
    }

    private fun swapPreview(newBmp: Bitmap, isResult: Boolean) {
        val oldDisplayed = displayedBitmap
        val oldResult = resultBitmap
        imgPreview.setImageBitmap(newBmp)
        displayedBitmap = newBmp
        if (isResult) {
            resultBitmap = newBmp
            if (oldResult != null && oldResult !== newBmp) oldResult.recycle()
        }
        if (oldDisplayed != null && oldDisplayed !== newBmp && oldDisplayed !== resultBitmap) {
            oldDisplayed.recycle()
        }
    }

    private fun loadPreview(path: String) {
        lifecycleScope.launch(Dispatchers.IO) {
            val bmp = decodeBounded(path, 1200)
            withContext(Dispatchers.Main) {
                if (bmp != null) swapPreview(bmp, isResult = false)
            }
        }
    }

    private fun runRemoval() {
        val src = selectedPath
        if (src.isNullOrBlank()) {
            Toast.makeText(this, R.string.tool_error_no_files, Toast.LENGTH_SHORT).show()
            return
        }
        btnProcess.isEnabled = false
        progressBar.visibility = View.VISIBLE

        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val srcBmp = decodeBounded(src, 1800)
                if (srcBmp == null) {
                    withContext(Dispatchers.Main) {
                        Toast.makeText(this@BackgroundRemoverActivity, R.string.tool_error_invalid_file, Toast.LENGTH_SHORT).show()
                    }
                    return@launch
                }
                val outBmp = BackgroundRemoverEngine.removeBackground(this@BackgroundRemoverActivity, srcBmp, bgColor)
                srcBmp.recycle()
                withContext(Dispatchers.Main) {
                    swapPreview(outBmp, isResult = true)
                    btnSave.visibility = View.VISIBLE
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    Toast.makeText(this@BackgroundRemoverActivity, getString(R.string.tool_error_generic, e.message ?: ""), Toast.LENGTH_LONG).show()
                }
            } finally {
                withContext(Dispatchers.Main) {
                    progressBar.visibility = View.GONE
                    btnProcess.isEnabled = true
                }
            }
        }
    }

    private fun saveResult() {
        val src = resultBitmap ?: return
        if (src.isRecycled) return
        val copy = src.copy(Bitmap.Config.ARGB_8888, false) ?: return
        val customName = ToolPickerHelper.readCustomOutputName(this)
        btnSave.isEnabled = false
        progressBar.visibility = View.VISIBLE
        lifecycleScope.launch(Dispatchers.IO) {
            val tempDir = ToolFileStagingHelper.createSessionTempDir(this@BackgroundRemoverActivity, "bg_rm")
            try {
                val outDir = ToolFileStagingHelper.prepareWorkingOutputDir(
                    this@BackgroundRemoverActivity, outputDestination, tempDir
                )
                val base = selectedPath
                    ?.let { ToolFileStagingHelper.displayNameForPath(this@BackgroundRemoverActivity, it).substringBeforeLast('.') }
                    ?.ifBlank { "cutout" } ?: "cutout"
                val desiredName = ToolOutputDestination.buildCustomFileName(customName, "${base}_nobg", "png")
                val outFile = ToolFileStagingHelper.uniqueFile(outDir, desiredName)
                FileOutputStream(outFile).use { out -> copy.compress(Bitmap.CompressFormat.PNG, 100, out) }
                val pub = ToolFileStagingHelper.publishOutputFiles(
                    this@BackgroundRemoverActivity, listOf(outFile), outputDestination
                )
                withContext(Dispatchers.Main) {
                    ToolPickerHelper.showCompletionDialog(
                        this@BackgroundRemoverActivity,
                        pub,
                        outputDestination
                    ) { resetToolState() }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    Toast.makeText(this@BackgroundRemoverActivity, getString(R.string.tool_error_generic, e.message ?: ""), Toast.LENGTH_LONG).show()
                }
            } finally {
                ToolFileStagingHelper.cleanupDir(tempDir)
                copy.recycle()
                withContext(Dispatchers.Main) {
                    progressBar.visibility = View.GONE
                    btnSave.isEnabled = true
                }
            }
        }
    }

    private fun resetToolState() {
        selectedPath = null
        imgPreview.setImageDrawable(null)
        if (displayedBitmap !== resultBitmap) displayedBitmap?.recycle()
        displayedBitmap = null
        resultBitmap?.recycle()
        resultBitmap = null
        btnSave.visibility = View.GONE
        ToolPickerHelper.clearOutputName(this)
    }

    private fun decodeBounded(path: String, maxDim: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        ToolFileStagingHelper.openInput(this, path)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (bounds.outWidth / sample > maxDim || bounds.outHeight / sample > maxDim) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        return ToolFileStagingHelper.openInput(this, path)?.use { BitmapFactory.decodeStream(it, null, opts) }
    }
}
