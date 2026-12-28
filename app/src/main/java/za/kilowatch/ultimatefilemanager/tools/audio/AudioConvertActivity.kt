package za.kilowatch.ultimatefilemanager.tools.audio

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
import com.google.android.material.chip.ChipGroup
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.media.FFmpegMediaHelper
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
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Unified Video-to-MP3 and Multi-Format Audio Converter (MP3, M4A/AAC, WAV, FLAC, OGG).
 */
class AudioConvertActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_DEFAULT_FORMAT = "extra_default_format"
        const val EXTRA_TITLE_OVERRIDE = "extra_title_override"
        const val EXTRA_IS_VIDEO_TO_MP3 = "extra_is_video_to_mp3"
    }

    private var isTv = false
    private var selectedPath: String? = null
    private lateinit var outputDestination: ToolOutputDestination
    private var userChoseDestination = false
    private var selectedFormat = "mp3"
    private var selectedBitrate = 192
    private val cancelFlag = AtomicBoolean(false)

    private lateinit var txtSelectedFile: TextView
    private lateinit var progressBar: ProgressBar
    private lateinit var btnProcess: MaterialButton
    private lateinit var btnCancelOp: MaterialButton
    private var mobileBitrateGroup: ChipGroup? = null
    private var tvBitrateButtons: List<Pair<MaterialButton, Int>> = emptyList()

    private val pickMediaLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            val picked = ToolPickerHelper.extractPickedPaths(result.data).firstOrNull()
            if (picked != null) {
                selectedPath = picked
                txtSelectedFile.text = ToolFileStagingHelper.displayNameForPath(this, picked)
                if (!userChoseDestination) {
                    outputDestination = ToolFileStagingHelper.resolveDefaultDestination(this, picked)
                    ToolPickerHelper.updateSaveLocationLabel(this, outputDestination)
                }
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
        setContentView(if (isTv) R.layout.activity_audio_convert_tv else R.layout.activity_audio_convert)

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main)) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        findViewById<View>(R.id.btnBack).setOnClickListener { finish() }
        intent.getStringExtra(EXTRA_TITLE_OVERRIDE)?.let {
            findViewById<TextView>(R.id.txtTitle).text = it
        }
        selectedFormat = (intent.getStringExtra(EXTRA_DEFAULT_FORMAT) ?: "mp3").lowercase()

        txtSelectedFile = findViewById(R.id.txtSelectedFile)
        progressBar = findViewById(R.id.progressBar)
        btnProcess = findViewById(R.id.btnProcess)
        btnCancelOp = findViewById(R.id.btnCancelOp)

        intent.getStringArrayListExtra(ToolsHubActivity.EXTRA_PRESELECTED_PATHS)?.firstOrNull()?.let {
            selectedPath = it
            txtSelectedFile.text = ToolFileStagingHelper.displayNameForPath(this, it)
        }

        outputDestination = ToolFileStagingHelper.resolveDefaultDestination(this, selectedPath)
        ToolPickerHelper.bindSaveLocationCard(this, outputDestination) {
            pickFolderLauncher.launch(ToolPickerHelper.buildFolderPickerIntent(this))
        }

        val isVideoToMp3 = intent.getBooleanExtra(EXTRA_IS_VIDEO_TO_MP3, false) ||
            intent.getStringExtra(EXTRA_TITLE_OVERRIDE) == getString(R.string.tool_aud_video_to_mp3_title)
        val allowedExts = if (isVideoToMp3) {
            ToolCatalog.VIDEO_EXTENSIONS
        } else {
            ToolCatalog.AUDIO_EXTENSIONS + ToolCatalog.VIDEO_EXTENSIONS
        }
        val btnPickFile = findViewById<View>(R.id.btnPickFile)
        btnPickFile.setOnClickListener {
            pickMediaLauncher.launch(
                ToolPickerHelper.buildFilePickerIntent(this, allowedExts, multiSelect = false)
            )
        }

        if (isTv) {
            val fmtButtons = listOf(
                findViewById<MaterialButton>(R.id.btnTvMp3) to "mp3",
                findViewById<MaterialButton>(R.id.btnTvM4a) to "m4a",
                findViewById<MaterialButton>(R.id.btnTvWav) to "wav",
                findViewById<MaterialButton>(R.id.btnTvFlac) to "flac",
                findViewById<MaterialButton>(R.id.btnTvOgg) to "ogg"
            )
            fun syncFmt() {
                fmtButtons.forEach { (b, f) -> b.isSelected = (f == selectedFormat) }
                syncBitrateEnabled()
            }
            fmtButtons.forEach { (b, f) -> b.setOnClickListener { selectedFormat = f; syncFmt() } }

            tvBitrateButtons = listOf(
                findViewById<MaterialButton>(R.id.btnTvBr128) to 128,
                findViewById<MaterialButton>(R.id.btnTvBr192) to 192,
                findViewById<MaterialButton>(R.id.btnTvBr256) to 256,
                findViewById<MaterialButton>(R.id.btnTvBr320) to 320
            )
            fun syncBr() = tvBitrateButtons.forEach { (b, br) -> b.isSelected = (br == selectedBitrate) }
            tvBitrateButtons.forEach { (b, br) -> b.setOnClickListener { selectedBitrate = br; syncBr() } }
            syncBr()
            syncFmt()
            btnPickFile.post { btnPickFile.requestFocus() }
        } else {
            val fmtGroup = findViewById<ChipGroup>(R.id.chipGroupFormat)
            val brGroup = findViewById<ChipGroup>(R.id.chipGroupBitrate)
            mobileBitrateGroup = brGroup

            val initialChipId = when (selectedFormat) {
                "m4a" -> R.id.chipFmtM4a
                "wav" -> R.id.chipFmtWav
                "flac" -> R.id.chipFmtFlac
                "ogg" -> R.id.chipFmtOgg
                else -> R.id.chipFmtMp3
            }
            fmtGroup.check(initialChipId)
            syncBitrateEnabled()

            fmtGroup.setOnCheckedStateChangeListener { _, checkedIds ->
                selectedFormat = when (checkedIds.firstOrNull()) {
                    R.id.chipFmtM4a -> "m4a"
                    R.id.chipFmtWav -> "wav"
                    R.id.chipFmtFlac -> "flac"
                    R.id.chipFmtOgg -> "ogg"
                    else -> "mp3"
                }
                syncBitrateEnabled()
            }
            brGroup.setOnCheckedStateChangeListener { _, checkedIds ->
                selectedBitrate = when (checkedIds.firstOrNull()) {
                    R.id.chipBr128 -> 128
                    R.id.chipBr256 -> 256
                    R.id.chipBr320 -> 320
                    else -> 192
                }
            }
        }

        btnCancelOp.setOnClickListener { cancelFlag.set(true) }
        btnProcess.setOnClickListener { runConvert() }
    }

    private fun syncBitrateEnabled() {
        val isLossless = selectedFormat == "wav" || selectedFormat == "flac"
        val enabled = !isLossless
        val alpha = if (enabled) 1.0f else 0.45f
        mobileBitrateGroup?.let { group ->
            group.isEnabled = enabled
            group.alpha = alpha
            for (i in 0 until group.childCount) {
                group.getChildAt(i).isEnabled = enabled
            }
        }
        tvBitrateButtons.forEach { (btn, _) ->
            btn.isEnabled = enabled
            btn.isFocusable = enabled
            btn.alpha = alpha
        }
    }

    override fun onDestroy() {
        cancelFlag.set(true)
        super.onDestroy()
    }

    private fun runConvert() {
        val src = selectedPath
        if (src.isNullOrBlank()) {
            Toast.makeText(this, R.string.tool_error_no_files, Toast.LENGTH_SHORT).show()
            return
        }
        if (!FFmpegMediaHelper.isAvailable()) {
            Toast.makeText(this, R.string.tool_error_unsupported_abi, Toast.LENGTH_LONG).show()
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
            val tempDir = ToolFileStagingHelper.createSessionTempDir(this@AudioConvertActivity, "aud_conv")
            var outFile: File? = null
            try {
                val staged = ToolFileStagingHelper.stageToLocalFile(this@AudioConvertActivity, src, tempDir)
                if (staged == null) {
                    withContext(Dispatchers.Main) {
                        Toast.makeText(this@AudioConvertActivity, R.string.tool_error_invalid_file, Toast.LENGTH_SHORT).show()
                    }
                    return@launch
                }
                val outDir = ToolFileStagingHelper.prepareWorkingOutputDir(
                    this@AudioConvertActivity, outputDestination, tempDir
                )
                val estMultiplier = if (selectedFormat == "wav") 10L else 2L
                val requiredBytes = (staged.localFile.length() * estMultiplier).coerceAtLeast(2L * 1024L * 1024L)
                if (!ToolFileStagingHelper.hasEnoughSpace(outDir, requiredBytes)) {
                    withContext(Dispatchers.Main) {
                        Toast.makeText(this@AudioConvertActivity, R.string.tool_error_insufficient_space, Toast.LENGTH_LONG).show()
                    }
                    return@launch
                }

                val desiredName = ToolOutputDestination.buildCustomFileName(
                    customName, staged.localFile.nameWithoutExtension, selectedFormat
                )
                val targetFile = ToolFileStagingHelper.uniqueFile(outDir, desiredName)
                outFile = targetFile
                val cb = object : FFmpegMediaHelper.ProgressCallback {
                    override fun onProgress(percent: Int) {
                        runOnUiThread { progressBar.progress = percent }
                    }
                    override fun isCancelled(): Boolean = cancelFlag.get()
                }
                val ok = FFmpegMediaHelper.nativeConvertAudio(
                    staged.localFile.absolutePath,
                    targetFile.absolutePath,
                    selectedFormat,
                    selectedBitrate,
                    cb
                )
                if (ok && !cancelFlag.get() && targetFile.exists() && targetFile.length() > 0L) {
                    val pub = ToolFileStagingHelper.publishOutputFiles(
                        this@AudioConvertActivity, listOf(targetFile), outputDestination
                    )
                    withContext(Dispatchers.Main) {
                        ToolPickerHelper.showCompletionDialog(
                            this@AudioConvertActivity,
                            pub,
                            outputDestination
                        ) { resetToolState() }
                    }
                } else {
                    targetFile.delete()
                    val probe = FFmpegMediaHelper.nativeProbeMedia(staged.localFile.absolutePath)
                    val hasAudioStream = probe == null || probe.size < 6 || probe[5] != 0L
                    withContext(Dispatchers.Main) {
                        val msg = when {
                            cancelFlag.get() -> R.string.tool_cancelled
                            ok -> R.string.tool_error_empty_output
                            !hasAudioStream -> R.string.media_no_audio_stream
                            else -> R.string.aud_convert_failed
                        }
                        Toast.makeText(this@AudioConvertActivity, msg, Toast.LENGTH_LONG).show()
                    }
                }
            } catch (e: CancellationException) {
                outFile?.delete()
                throw e
            } catch (e: Exception) {
                outFile?.delete()
                withContext(Dispatchers.Main) {
                    Toast.makeText(
                        this@AudioConvertActivity,
                        getString(R.string.tool_error_generic, e.message ?: ""),
                        Toast.LENGTH_LONG
                    ).show()
                }
            } finally {
                ToolFileStagingHelper.cleanupDir(tempDir)
                ToolFileStagingHelper.cleanupUnifiedPickerFiles(this@AudioConvertActivity, listOf(src))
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
        selectedPath = null
        txtSelectedFile.setText(R.string.tool_error_no_files)
        ToolPickerHelper.clearOutputName(this)
    }
}
