package za.kilowatch.ultimatefilemanager.tools.image

import android.content.Context
import android.graphics.Bitmap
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
import kotlinx.coroutines.Job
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
import za.kilowatch.ultimatefilemanager.util.DeviceUtils
import java.io.FileOutputStream

class BackgroundRemoverActivity : AppCompatActivity() {

    private var isTv = false
    private var selectedPath: String? = null
    private lateinit var outputDestination: ToolOutputDestination
    private var userChoseDestination = false
    private var displayedBitmap: Bitmap? = null
    private var resultBitmap: Bitmap? = null
    private var cachedCutout: Bitmap? = null
    private var cachedAlphaMask: Bitmap? = null
    private var bgColor: Int? = null
    private var previewJob: Job? = null
    private var removalJob: Job? = null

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
                clearPreviousCutout()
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
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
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
                ToolPickerHelper.buildFilePickerIntent(
                    this,
                    ToolImageDecoder.DECODABLE_IMAGE_EXTENSIONS,
                    multiSelect = false
                )
            )
        }
        if (isTv) {
            val tvBtns = listOf(
                findViewById<MaterialButton>(R.id.btnTvBgTransparent) to null,
                findViewById<MaterialButton>(R.id.btnTvBgWhite) to Color.WHITE,
                findViewById<MaterialButton>(R.id.btnTvBgBlack) to Color.BLACK
            )
            fun sync() = tvBtns.forEach { (b, c) -> b.isSelected = (c == bgColor) }
            tvBtns.forEach { (b, c) ->
                b.setOnClickListener {
                    bgColor = c
                    sync()
                    recompositeIfReady()
                }
            }
            sync()
        } else {
            findViewById<ChipGroup?>(R.id.chipGroupBg)?.setOnCheckedStateChangeListener { _, ids ->
                bgColor = when (ids.firstOrNull()) {
                    R.id.chipBgWhite -> Color.WHITE
                    R.id.chipBgBlack -> Color.BLACK
                    else -> null
                }
                recompositeIfReady()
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
        previewJob?.cancel()
        removalJob?.cancel()
        imgPreview.setImageDrawable(null)
        recycleAllBitmaps()
        selectedPath?.let { ToolFileStagingHelper.cleanupUnifiedPickerFiles(this, listOf(it)) }
        super.onDestroy()
    }

    private fun recycleAllBitmaps() {
        val unique = mutableSetOf<Bitmap>()
        displayedBitmap?.let { unique.add(it) }
        resultBitmap?.let { unique.add(it) }
        cachedCutout?.let { unique.add(it) }
        cachedAlphaMask?.let { unique.add(it) }
        displayedBitmap = null
        resultBitmap = null
        cachedCutout = null
        cachedAlphaMask = null
        unique.forEach { if (!it.isRecycled) it.recycle() }
    }

    private fun clearPreviousCutout() {
        removalJob?.cancel()
        val oldResult = resultBitmap
        val oldCutout = cachedCutout
        val oldMask = cachedAlphaMask
        resultBitmap = null
        cachedCutout = null
        cachedAlphaMask = null
        if (oldResult != null && oldResult !== displayedBitmap && !oldResult.isRecycled) {
            oldResult.recycle()
        }
        if (oldCutout != null && oldCutout !== displayedBitmap && oldCutout !== oldResult && !oldCutout.isRecycled) {
            oldCutout.recycle()
        }
        if (oldMask != null && !oldMask.isRecycled) {
            oldMask.recycle()
        }
        btnSave.visibility = View.GONE
    }

    private fun swapPreview(newBmp: Bitmap, isResult: Boolean) {
        val oldDisplayed = displayedBitmap
        val oldResult = resultBitmap
        imgPreview.setImageBitmap(newBmp)
        displayedBitmap = newBmp
        if (isResult) {
            resultBitmap = newBmp
            if (oldResult != null && oldResult !== newBmp && oldResult !== cachedCutout && !oldResult.isRecycled) {
                oldResult.recycle()
            }
        }
        if (oldDisplayed != null &&
            oldDisplayed !== newBmp &&
            oldDisplayed !== resultBitmap &&
            oldDisplayed !== cachedCutout &&
            !oldDisplayed.isRecycled
        ) {
            oldDisplayed.recycle()
        }
    }

    private fun recompositeIfReady() {
        val cutout = cachedCutout ?: return
        if (cutout.isRecycled) return
        val chosenColor = bgColor
        lifecycleScope.launch(Dispatchers.Default) {
            val composited = try {
                if (chosenColor == null) cutout else BackgroundRemoverEngine.applyBackground(cutout, chosenColor)
            } catch (_: OutOfMemoryError) {
                null
            }
            withContext(Dispatchers.Main) {
                if (composited != null && !isFinishing && !isDestroyed) {
                    swapPreview(composited, isResult = true)
                    btnSave.visibility = View.VISIBLE
                }
            }
        }
    }

    private fun loadPreview(path: String) {
        previewJob?.cancel()
        previewJob = lifecycleScope.launch(Dispatchers.IO) {
            val bmp = ToolImageDecoder.decodeBounded(this@BackgroundRemoverActivity, path, maxDim = 1200)
            withContext(Dispatchers.Main) {
                if (bmp != null) {
                    swapPreview(bmp, isResult = false)
                } else {
                    Toast.makeText(
                        this@BackgroundRemoverActivity,
                        R.string.tool_error_invalid_file,
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }
    }

    private fun runRemoval() {
        val src = selectedPath
        if (src.isNullOrBlank()) {
            Toast.makeText(this, R.string.tool_error_no_files, Toast.LENGTH_SHORT).show()
            return
        }
        removalJob?.cancel()
        btnProcess.isEnabled = false
        progressBar.visibility = View.VISIBLE

        val chosenColor = bgColor
        removalJob = lifecycleScope.launch(Dispatchers.IO) {
            try {
                val srcBmp = ToolImageDecoder.decodeBounded(this@BackgroundRemoverActivity, src, maxDim = 1800)
                if (srcBmp == null) {
                    withContext(Dispatchers.Main) {
                        Toast.makeText(
                            this@BackgroundRemoverActivity,
                            R.string.tool_error_invalid_file,
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                    return@launch
                }
                val output = try {
                    BackgroundRemoverEngine.removeBackgroundWithMask(this@BackgroundRemoverActivity, srcBmp)
                } finally {
                    srcBmp.recycle()
                }
                val initialComposited = if (chosenColor == null) {
                    output.cutout
                } else {
                    BackgroundRemoverEngine.applyBackground(output.cutout, chosenColor)
                }
                withContext(Dispatchers.Main) {
                    val oldCutout = cachedCutout
                    val oldMask = cachedAlphaMask
                    cachedCutout = output.cutout
                    cachedAlphaMask = output.alphaMask
                    swapPreview(initialComposited, isResult = true)
                    if (oldCutout != null && oldCutout !== output.cutout && oldCutout !== displayedBitmap && !oldCutout.isRecycled) {
                        oldCutout.recycle()
                    }
                    if (oldMask != null && oldMask !== output.alphaMask && !oldMask.isRecycled) {
                        oldMask.recycle()
                    }
                    btnSave.visibility = View.VISIBLE
                }
            } catch (e: CancellationException) {
                throw e
            } catch (oom: OutOfMemoryError) {
                withContext(Dispatchers.Main) {
                    Toast.makeText(
                        this@BackgroundRemoverActivity,
                        getString(R.string.tool_error_generic, "Out of memory"),
                        Toast.LENGTH_LONG
                    ).show()
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    Toast.makeText(
                        this@BackgroundRemoverActivity,
                        getString(R.string.tool_error_generic, e.message ?: ""),
                        Toast.LENGTH_LONG
                    ).show()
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
        val copy = try {
            src.copy(Bitmap.Config.ARGB_8888, false)
        } catch (_: OutOfMemoryError) {
            Toast.makeText(this, getString(R.string.tool_error_generic, "Out of memory"), Toast.LENGTH_LONG).show()
            return
        } ?: return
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
                    Toast.makeText(
                        this@BackgroundRemoverActivity,
                        getString(R.string.tool_error_generic, e.message ?: ""),
                        Toast.LENGTH_LONG
                    ).show()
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
        previewJob?.cancel()
        removalJob?.cancel()
        selectedPath = null
        imgPreview.setImageDrawable(null)
        recycleAllBitmaps()
        btnSave.visibility = View.GONE
        ToolPickerHelper.clearOutputName(this)
    }
}
