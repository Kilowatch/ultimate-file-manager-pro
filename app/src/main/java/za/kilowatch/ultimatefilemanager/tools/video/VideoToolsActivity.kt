package za.kilowatch.ultimatefilemanager.tools.video

import android.content.Context
import android.os.Bundle
import android.view.View
import android.widget.CheckBox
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
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.textfield.TextInputEditText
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
import za.kilowatch.ultimatefilemanager.tools.model.ToolIds
import za.kilowatch.ultimatefilemanager.util.DeviceUtils
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Unified Video Tools screen covering all 7 Issue #98 Video Tools:
 * Trim, Join, Crop, Rotate, Remove Sound, Change Speed, and Video to GIF.
 */
class VideoToolsActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_TOOL_ID = "extra_tool_id"
    }

    private var isTv = false
    private var toolId: String = ToolIds.VID_TRIM
    private val selectedPaths = mutableListOf<String>()
    private lateinit var outputDestination: ToolOutputDestination
    private var userChoseDestination = false
    private var selectedOptionIndex = 0
    private var muteAudioOnSpeed = true
    private val cancelFlag = AtomicBoolean(false)

    private lateinit var txtFileSummary: TextView
    private lateinit var edtStartSec: TextInputEditText
    private lateinit var edtEndSec: TextInputEditText
    private lateinit var chkMuteAudioView: View
    private lateinit var progressBar: ProgressBar
    private lateinit var btnProcess: MaterialButton
    private lateinit var btnCancelOp: MaterialButton

    private val pickFilesLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            val picked = ToolPickerHelper.extractPickedPaths(result.data)
            if (picked.isNotEmpty()) {
                if (toolId == ToolIds.VID_JOIN) {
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
        toolId = intent.getStringExtra(EXTRA_TOOL_ID) ?: ToolIds.VID_TRIM
        setContentView(if (isTv) R.layout.activity_video_tools_tv else R.layout.activity_video_tools)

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
        edtStartSec = findViewById(R.id.edtStartSec)
        edtEndSec = findViewById(R.id.edtEndSec)
        chkMuteAudioView = findViewById(R.id.chkMuteAudio)
        progressBar = findViewById(R.id.progressBar)
        btnProcess = findViewById(R.id.btnProcess)
        btnCancelOp = findViewById(R.id.btnCancelOp)

        configureModeUi()

        intent.getStringArrayListExtra(ToolsHubActivity.EXTRA_PRESELECTED_PATHS)?.let {
            selectedPaths.addAll(it)
            updateSummary()
        }

        outputDestination = ToolFileStagingHelper.resolveDefaultDestination(this, selectedPaths.firstOrNull())
        ToolPickerHelper.bindSaveLocationCard(this, outputDestination) {
            pickFolderLauncher.launch(ToolPickerHelper.buildFolderPickerIntent(this))
        }

        findViewById<View>(R.id.btnPickFiles).setOnClickListener {
            pickFilesLauncher.launch(
                ToolPickerHelper.buildFilePickerIntent(
                    this,
                    ToolCatalog.VIDEO_EXTENSIONS,
                    multiSelect = (toolId == ToolIds.VID_JOIN)
                )
            )
        }
        btnCancelOp.setOnClickListener { cancelFlag.set(true) }
        btnProcess.setOnClickListener { runVideoOp() }
    }

    override fun onDestroy() {
        cancelFlag.set(true)
        super.onDestroy()
    }

    private fun configureModeUi() {
        val layoutRange = findViewById<View>(R.id.layoutRange)
        val optionLabels: List<String> = when (toolId) {
            ToolIds.VID_TRIM -> {
                layoutRange.visibility = View.VISIBLE
                emptyList()
            }
            ToolIds.VID_TO_GIF -> {
                layoutRange.visibility = View.VISIBLE
                listOf(
                    getString(R.string.vid_gif_preset_1),
                    getString(R.string.vid_gif_preset_2),
                    getString(R.string.vid_gif_preset_3),
                    getString(R.string.vid_gif_preset_4)
                )
            }
            ToolIds.VID_CROP -> listOf(
                getString(R.string.vid_crop_square),
                getString(R.string.vid_crop_16_9),
                getString(R.string.vid_crop_9_16),
                getString(R.string.vid_crop_4_3)
            )
            ToolIds.VID_ROTATE -> listOf(
                getString(R.string.vid_rot_90),
                getString(R.string.vid_rot_180),
                getString(R.string.vid_rot_270),
                getString(R.string.vid_rot_flip)
            )
            ToolIds.VID_SPEED -> {
                chkMuteAudioView.visibility = View.VISIBLE
                when (val v = chkMuteAudioView) {
                    is CheckBox -> {
                        v.isChecked = muteAudioOnSpeed
                        v.setOnCheckedChangeListener { _, checked -> muteAudioOnSpeed = checked }
                    }
                    is MaterialButton -> {
                        v.isSelected = muteAudioOnSpeed
                        v.setOnClickListener {
                            muteAudioOnSpeed = !muteAudioOnSpeed
                            v.isSelected = muteAudioOnSpeed
                        }
                    }
                }
                listOf(
                    getString(R.string.vid_speed_05),
                    getString(R.string.vid_speed_15),
                    getString(R.string.vid_speed_20),
                    getString(R.string.vid_speed_40)
                )
            }
            else -> emptyList()
        }

        if (optionLabels.isNotEmpty()) {
            if (isTv) {
                findViewById<View>(R.id.layoutTvOptions).visibility = View.VISIBLE
                val btns = listOf(
                    findViewById<MaterialButton>(R.id.btnTvOpt1),
                    findViewById<MaterialButton>(R.id.btnTvOpt2),
                    findViewById<MaterialButton>(R.id.btnTvOpt3),
                    findViewById<MaterialButton>(R.id.btnTvOpt4)
                )
                fun sync() = btns.forEachIndexed { i, b -> b.isSelected = (i == selectedOptionIndex) }
                btns.forEachIndexed { i, b ->
                    b.text = optionLabels[i]
                    b.setOnClickListener { selectedOptionIndex = i; sync() }
                }
                sync()
            } else {
                val group = findViewById<ChipGroup>(R.id.chipGroupOptions)
                group.visibility = View.VISIBLE
                val chips = listOf(
                    findViewById<Chip>(R.id.chipOpt1),
                    findViewById<Chip>(R.id.chipOpt2),
                    findViewById<Chip>(R.id.chipOpt3),
                    findViewById<Chip>(R.id.chipOpt4)
                )
                chips.forEachIndexed { i, c -> c.text = optionLabels[i] }
                group.setOnCheckedStateChangeListener { _, ids ->
                    selectedOptionIndex = when (ids.firstOrNull()) {
                        R.id.chipOpt2 -> 1
                        R.id.chipOpt3 -> 2
                        R.id.chipOpt4 -> 3
                        else -> 0
                    }
                }
            }
        }
    }

    private fun updateSummary() {
        txtFileSummary.text = if (selectedPaths.isEmpty()) {
            getString(R.string.tool_error_no_files)
        } else {
            selectedPaths.joinToString("\n") { "• ${ToolFileStagingHelper.displayNameForPath(this, it)}" }
        }
    }

    private fun runVideoOp() {
        if (toolId == ToolIds.VID_JOIN && selectedPaths.size < 2) {
            Toast.makeText(this, getString(R.string.tool_error_min_files, 2), Toast.LENGTH_SHORT).show()
            return
        }
        if (selectedPaths.isEmpty()) {
            Toast.makeText(this, R.string.tool_error_no_files, Toast.LENGTH_SHORT).show()
            return
        }
        if (!FFmpegMediaHelper.isAvailable()) {
            Toast.makeText(this, R.string.tool_error_invalid_file, Toast.LENGTH_SHORT).show()
            return
        }

        val customName = ToolPickerHelper.readCustomOutputName(this)
        cancelFlag.set(false)
        btnProcess.isEnabled = false
        progressBar.progress = 0
        progressBar.visibility = View.VISIBLE
        btnCancelOp.visibility = View.VISIBLE

        lifecycleScope.launch(Dispatchers.IO) {
            val tempDir = ToolFileStagingHelper.createSessionTempDir(this@VideoToolsActivity, "vid_tool")
            try {
                val staged = selectedPaths.mapNotNull {
                    ToolFileStagingHelper.stageToLocalFile(this@VideoToolsActivity, it, tempDir)?.localFile
                }
                if (staged.isEmpty()) {
                    withContext(Dispatchers.Main) {
                        Toast.makeText(this@VideoToolsActivity, R.string.tool_error_invalid_file, Toast.LENGTH_SHORT).show()
                    }
                    return@launch
                }
                val first = staged.first()
                val outDir = ToolFileStagingHelper.prepareWorkingOutputDir(
                    this@VideoToolsActivity, outputDestination, tempDir
                )
                val cb = object : FFmpegMediaHelper.ProgressCallback {
                    override fun onProgress(percent: Int) {
                        runOnUiThread { progressBar.progress = percent }
                    }
                    override fun isCancelled(): Boolean = cancelFlag.get()
                }

                val start = edtStartSec.text?.toString()?.toDoubleOrNull() ?: 0.0
                val end = edtEndSec.text?.toString()?.toDoubleOrNull() ?: 10.0

                val outFile: File
                val ok: Boolean = when (toolId) {
                    ToolIds.VID_TRIM -> {
                        val desired = ToolOutputDestination.buildCustomFileName(customName, "${first.nameWithoutExtension}_trimmed", "mp4")
                        outFile = ToolFileStagingHelper.uniqueFile(outDir, desired)
                        FFmpegMediaHelper.nativeTrimMedia(first.absolutePath, outFile.absolutePath, start, end, false, cb)
                    }
                    ToolIds.VID_REMOVE_AUDIO -> {
                        val desired = ToolOutputDestination.buildCustomFileName(customName, "${first.nameWithoutExtension}_muted", "mp4")
                        outFile = ToolFileStagingHelper.uniqueFile(outDir, desired)
                        FFmpegMediaHelper.nativeTrimMedia(first.absolutePath, outFile.absolutePath, 0.0, 0.0, true, cb)
                    }
                    ToolIds.VID_JOIN -> {
                        val desired = ToolOutputDestination.buildCustomFileName(customName, "joined_${System.currentTimeMillis()}", "mp4")
                        outFile = ToolFileStagingHelper.uniqueFile(outDir, desired)
                        FFmpegMediaHelper.nativeJoinVideos(staged.map { it.absolutePath }.toTypedArray(), outFile.absolutePath, cb)
                    }
                    ToolIds.VID_CROP -> {
                        val filter = when (selectedOptionIndex) {
                            1 -> "crop=min(iw\\,ih*16/9):min(ih\\,iw*9/16)"
                            2 -> "crop=min(iw\\,ih*9/16):min(ih\\,iw*16/9)"
                            3 -> "crop=min(iw\\,ih*4/3):min(ih\\,iw*3/4)"
                            else -> "crop=min(iw\\,ih):min(iw\\,ih)"
                        }
                        val desired = ToolOutputDestination.buildCustomFileName(customName, "${first.nameWithoutExtension}_cropped", "mp4")
                        outFile = ToolFileStagingHelper.uniqueFile(outDir, desired)
                        FFmpegMediaHelper.nativeTransformVideo(first.absolutePath, outFile.absolutePath, filter, false, cb)
                    }
                    ToolIds.VID_ROTATE -> {
                        val filter = when (selectedOptionIndex) {
                            1 -> "transpose=2,transpose=2"
                            2 -> "transpose=2"
                            3 -> "hflip"
                            else -> "transpose=1"
                        }
                        val desired = ToolOutputDestination.buildCustomFileName(customName, "${first.nameWithoutExtension}_rotated", "mp4")
                        outFile = ToolFileStagingHelper.uniqueFile(outDir, desired)
                        FFmpegMediaHelper.nativeTransformVideo(first.absolutePath, outFile.absolutePath, filter, false, cb)
                    }
                    ToolIds.VID_SPEED -> {
                        val ptsMult = when (selectedOptionIndex) {
                            0 -> "2.0"
                            1 -> "0.6667"
                            2 -> "0.5"
                            else -> "0.25"
                        }
                        val desired = ToolOutputDestination.buildCustomFileName(customName, "${first.nameWithoutExtension}_speed", "mp4")
                        outFile = ToolFileStagingHelper.uniqueFile(outDir, desired)
                        FFmpegMediaHelper.nativeTransformVideo(
                            first.absolutePath,
                            outFile.absolutePath,
                            "setpts=${ptsMult}*PTS",
                            muteAudioOnSpeed,
                            cb
                        )
                    }
                    ToolIds.VID_TO_GIF -> {
                        val (fps, width) = when (selectedOptionIndex) {
                            1 -> 15 to 480
                            2 -> 10 to 320
                            3 -> 20 to 640
                            else -> 10 to 480
                        }
                        val desired = ToolOutputDestination.buildCustomFileName(customName, first.nameWithoutExtension, "gif")
                        outFile = ToolFileStagingHelper.uniqueFile(outDir, desired)
                        FFmpegMediaHelper.nativeVideoToGif(first.absolutePath, outFile.absolutePath, start, end, fps, width, cb)
                    }
                    else -> {
                        outFile = File(outDir, "noop")
                        false
                    }
                }

                if (ok && !cancelFlag.get() && outFile.exists() && outFile.length() > 0L) {
                    val pub = ToolFileStagingHelper.publishOutputFiles(
                        this@VideoToolsActivity, listOf(outFile), outputDestination
                    )
                    withContext(Dispatchers.Main) {
                        ToolPickerHelper.showCompletionDialog(
                            this@VideoToolsActivity,
                            pub,
                            outputDestination
                        ) { resetToolState() }
                    }
                } else {
                    outFile.delete()
                    withContext(Dispatchers.Main) {
                        val msg = if (cancelFlag.get()) R.string.tool_cancelled else R.string.tool_error_invalid_file
                        Toast.makeText(this@VideoToolsActivity, msg, Toast.LENGTH_LONG).show()
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    Toast.makeText(
                        this@VideoToolsActivity,
                        getString(R.string.tool_error_generic, e.message ?: ""),
                        Toast.LENGTH_LONG
                    ).show()
                }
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

    private fun resetToolState() {
        selectedPaths.clear()
        updateSummary()
        ToolPickerHelper.clearOutputName(this)
    }
}
