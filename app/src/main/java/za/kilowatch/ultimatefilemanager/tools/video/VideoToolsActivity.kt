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
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.textfield.TextInputEditText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.media.FFmpegMediaHelper
import za.kilowatch.ultimatefilemanager.settings.LocaleHelper
import za.kilowatch.ultimatefilemanager.settings.ThemeHelper
import za.kilowatch.ultimatefilemanager.tools.common.ToolFileStagingHelper
import za.kilowatch.ultimatefilemanager.tools.common.ToolOperationWorker
import za.kilowatch.ultimatefilemanager.tools.common.ToolOutputDestination
import za.kilowatch.ultimatefilemanager.tools.common.ToolPickerHelper
import za.kilowatch.ultimatefilemanager.tools.common.ToolPreferencesManager
import za.kilowatch.ultimatefilemanager.tools.hub.ToolsHubActivity
import za.kilowatch.ultimatefilemanager.tools.model.ToolCatalog
import za.kilowatch.ultimatefilemanager.tools.model.ToolIds
import za.kilowatch.ultimatefilemanager.util.DeviceUtils
import java.io.File
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.roundToInt

/**
 * Unified Video Tools screen covering all 7 Issue #98 Video Tools:
 * Trim, Join, Crop, Rotate, Remove Sound, Change Speed, and Video to GIF.
 */
class VideoToolsActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_TOOL_ID = "extra_tool_id"
        private const val MAX_GIF_DURATION_SEC = 60.0
    }

    private var isTv = false
    private var toolId: String = ToolIds.VID_TRIM
    private val selectedPaths = mutableListOf<String>()
    private lateinit var outputDestination: ToolOutputDestination
    private var userChoseDestination = false
    private var selectedOptionIndex = 0
    private var muteAudioOnSpeed = true
    private var probedDurationSec: Double? = null
    private var probedFps: Double = 30.0
    private val cancelFlag = AtomicBoolean(false)
    private var activeWorkId: UUID? = null
    private var activeJobId: String? = null

    private lateinit var txtFileSummary: TextView
    private lateinit var btnPickFiles: MaterialButton
    private lateinit var btnClearFiles: MaterialButton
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
                probeSelectedVideoIfApplicable()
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
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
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
        edtStartSec = findViewById(R.id.edtStartSec)
        edtEndSec = findViewById(R.id.edtEndSec)
        chkMuteAudioView = findViewById(R.id.chkMuteAudio)
        progressBar = findViewById(R.id.progressBar)
        btnProcess = findViewById(R.id.btnProcess)
        btnCancelOp = findViewById(R.id.btnCancelOp)

        if (toolId != ToolIds.VID_JOIN) {
            btnPickFiles.setText(R.string.tool_choose_file)
        }
        btnClearFiles.setOnClickListener {
            selectedPaths.clear()
            probedDurationSec = null
            updateSummary()
        }

        configureModeUi()

        intent.getStringArrayListExtra(ToolsHubActivity.EXTRA_PRESELECTED_PATHS)?.let { pre ->
            if (toolId == ToolIds.VID_JOIN) {
                selectedPaths.addAll(pre)
            } else {
                pre.firstOrNull()?.let { selectedPaths.add(it) }
            }
            updateSummary()
            probeSelectedVideoIfApplicable()
        }

        outputDestination = ToolFileStagingHelper.resolveDefaultDestination(this, selectedPaths.firstOrNull())
        ToolPickerHelper.bindSaveLocationCard(this, outputDestination) {
            pickFolderLauncher.launch(ToolPickerHelper.buildFolderPickerIntent(this))
        }

        btnPickFiles.setOnClickListener {
            pickFilesLauncher.launch(
                ToolPickerHelper.buildFilePickerIntent(
                    this,
                    ToolCatalog.VIDEO_EXTENSIONS,
                    multiSelect = (toolId == ToolIds.VID_JOIN)
                )
            )
        }
        btnCancelOp.setOnClickListener {
            cancelFlag.set(true)
            val wid = activeWorkId
            val jid = activeJobId
            if (wid != null && jid != null) {
                ToolOperationWorker.cancelJob(this, wid, jid)
            }
        }
        btnProcess.setOnClickListener { runVideoOp() }

        if (isTv) {
            btnPickFiles.post { btnPickFiles.requestFocus() }
        }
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
                findViewById<View?>(R.id.rowMuteAudio)?.visibility = View.VISIBLE
                chkMuteAudioView.visibility = View.VISIBLE
                when (val v = chkMuteAudioView) {
                    is android.widget.CompoundButton -> {
                        v.isChecked = muteAudioOnSpeed
                        v.setOnCheckedChangeListener { _, checked -> muteAudioOnSpeed = checked }
                    }
                    is MaterialButton -> {
                        fun syncMuteBtn() {
                            v.isSelected = muteAudioOnSpeed
                            v.setText(if (muteAudioOnSpeed) R.string.vid_mute_audio_on else R.string.vid_mute_audio_off)
                        }
                        syncMuteBtn()
                        v.setOnClickListener {
                            muteAudioOnSpeed = !muteAudioOnSpeed
                            syncMuteBtn()
                        }
                    }
                }
                listOf(
                    getString(R.string.vid_speed_025),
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
                findViewById<View>(R.id.scrollTvOptions).visibility = View.VISIBLE
                val btns = listOf(
                    findViewById<MaterialButton>(R.id.btnTvOpt1),
                    findViewById<MaterialButton>(R.id.btnTvOpt2),
                    findViewById<MaterialButton>(R.id.btnTvOpt3),
                    findViewById<MaterialButton>(R.id.btnTvOpt4),
                    findViewById<MaterialButton>(R.id.btnTvOpt5)
                )
                fun sync() = btns.forEachIndexed { i, b -> b.isSelected = (i == selectedOptionIndex) }
                btns.forEachIndexed { i, b ->
                    if (i < optionLabels.size) {
                        b.visibility = View.VISIBLE
                        b.text = optionLabels[i]
                        b.setOnClickListener { selectedOptionIndex = i; sync() }
                    } else {
                        b.visibility = View.GONE
                    }
                }
                sync()
            } else {
                val group = findViewById<ChipGroup>(R.id.chipGroupOptions)
                group.visibility = View.VISIBLE
                val chips = listOf(
                    findViewById<Chip>(R.id.chipOpt1),
                    findViewById<Chip>(R.id.chipOpt2),
                    findViewById<Chip>(R.id.chipOpt3),
                    findViewById<Chip>(R.id.chipOpt4),
                    findViewById<Chip>(R.id.chipOpt5)
                )
                chips.forEachIndexed { i, c ->
                    if (i < optionLabels.size) {
                        c.visibility = View.VISIBLE
                        c.text = optionLabels[i]
                    } else {
                        c.visibility = View.GONE
                    }
                }
                group.setOnCheckedStateChangeListener { _, ids ->
                    selectedOptionIndex = when (ids.firstOrNull()) {
                        R.id.chipOpt2 -> 1
                        R.id.chipOpt3 -> 2
                        R.id.chipOpt4 -> 3
                        R.id.chipOpt5 -> 4
                        else -> 0
                    }
                }
            }
        }
    }

    private fun updateSummary() {
        btnClearFiles.visibility = if (toolId == ToolIds.VID_JOIN && selectedPaths.isNotEmpty()) View.VISIBLE else View.GONE
        if (selectedPaths.isEmpty()) {
            txtFileSummary.text = getString(R.string.tool_error_no_files)
            return
        }
        val base = selectedPaths.joinToString("\n") { "• ${ToolFileStagingHelper.displayNameForPath(this, it)}" }
        val dur = probedDurationSec
        txtFileSummary.text = if (toolId != ToolIds.VID_JOIN && dur != null && dur > 0.0) {
            "$base\n${getString(R.string.media_duration_label, formatDuration(dur))}"
        } else {
            base
        }
    }

    private fun probeSelectedVideoIfApplicable() {
        if (toolId == ToolIds.VID_JOIN) return
        val path = selectedPaths.firstOrNull() ?: return
        if (!FFmpegMediaHelper.isAvailable()) return
        probedDurationSec = null
        probedFps = 30.0
        lifecycleScope.launch(Dispatchers.IO) {
            val localPath = if (!path.startsWith("content://") && File(path).canRead()) path else null
            val probe = localPath?.let { FFmpegMediaHelper.nativeProbeMedia(it) }
            if (probe != null && probe.size >= 6) {
                val durMs = probe[0]
                val fpsX100 = probe[3]
                val durSec = if (durMs > 0L) durMs / 1000.0 else null
                val fps = if (fpsX100 in 100L..6000L) fpsX100 / 100.0 else 30.0
                withContext(Dispatchers.Main) {
                    if (selectedPaths.firstOrNull() == path) {
                        probedDurationSec = durSec
                        probedFps = fps
                        if (durSec != null && durSec > 0.0) {
                            when (toolId) {
                                ToolIds.VID_TRIM -> edtEndSec.setText(formatSec(durSec))
                                ToolIds.VID_TO_GIF -> edtEndSec.setText(formatSec(minOf(10.0, durSec)))
                            }
                        }
                        updateSummary()
                    }
                }
            }
        }
    }

    private fun formatDuration(seconds: Double): String {
        val total = seconds.roundToInt().coerceAtLeast(0)
        val h = total / 3600
        val m = (total % 3600) / 60
        val s = total % 60
        return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s)
        else String.format(Locale.US, "%d:%02d", m, s)
    }

    private fun formatSec(seconds: Double): String {
        val rounded = (seconds * 10.0).roundToInt() / 10.0
        return if (rounded == rounded.toLong().toDouble()) {
            rounded.toLong().toString()
        } else {
            String.format(Locale.US, "%.1f", rounded)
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
            Toast.makeText(this, R.string.tool_error_unsupported_abi, Toast.LENGTH_LONG).show()
            return
        }

        val start: Double
        var end: Double
        if (toolId == ToolIds.VID_TRIM || toolId == ToolIds.VID_TO_GIF) {
            val parsedStart = edtStartSec.text?.toString()?.trim()?.toDoubleOrNull()
            val parsedEnd = edtEndSec.text?.toString()?.trim()?.toDoubleOrNull()
            val dur = probedDurationSec
            if (parsedStart == null || parsedEnd == null || parsedStart < 0.0 || parsedEnd <= parsedStart ||
                (dur != null && dur > 0.0 && parsedStart >= dur)
            ) {
                Toast.makeText(this, R.string.media_invalid_time_range, Toast.LENGTH_LONG).show()
                return
            }
            start = parsedStart
            end = if (dur != null && dur > 0.0 && parsedEnd > dur) dur else parsedEnd
            if (toolId == ToolIds.VID_TO_GIF && (end - start) > MAX_GIF_DURATION_SEC) {
                end = start + MAX_GIF_DURATION_SEC
                edtEndSec.setText(formatSec(end))
                Toast.makeText(this, R.string.media_gif_duration_capped, Toast.LENGTH_SHORT).show()
            }
        } else {
            start = 0.0
            end = 0.0
        }

        val customName = ToolPickerHelper.readCustomOutputName(this)
        val pathsSnapshot = selectedPaths.toList()
        val destSnapshot = outputDestination
        val optionSnapshot = selectedOptionIndex
        val muteSnapshot = muteAudioOnSpeed
        val targetFpsInt = probedFps.roundToInt().coerceIn(1, 60)
        val jobTitle = ToolCatalog.findById(toolId)?.let { getString(it.titleRes) }
            ?: getString(R.string.tools_hub_cat_video)

        cancelFlag.set(false)
        btnProcess.isEnabled = false
        progressBar.progress = 0
        progressBar.visibility = View.VISIBLE
        btnCancelOp.visibility = View.VISIBLE
        if (isTv) btnCancelOp.requestFocus()

        val tempDir = ToolFileStagingHelper.createSessionTempDir(this, "vid_tool")
        val publishRef = AtomicReference<ToolFileStagingHelper.PublishResult?>(null)
        val errorResRef = AtomicReference<Int?>(null)
        val errorTextRef = AtomicReference<String?>(null)
        val toolIdSnapshot = toolId
        val localCancelFlag = cancelFlag

        val (workId, jobId) = ToolOperationWorker.enqueue(this, jobTitle, tempDir) { appCtx, onProgress, isCancelled ->
            var outFile: File? = null
            try {
                val staged = pathsSnapshot.mapNotNull {
                    ToolFileStagingHelper.stageToLocalFile(appCtx, it, tempDir)?.localFile
                }
                if (staged.isEmpty() || (toolIdSnapshot == ToolIds.VID_JOIN && staged.size < 2)) {
                    errorResRef.set(R.string.tool_error_invalid_file)
                    return@enqueue ToolOperationWorker.ToolJobResult(false)
                }

                val first = staged.first()
                val outDir = ToolFileStagingHelper.prepareWorkingOutputDir(appCtx, destSnapshot, tempDir)
                val totalInputBytes = staged.sumOf { it.length() }.coerceAtLeast(1024L * 1024L)
                val requiredBytes = (totalInputBytes * 12L) / 10L
                if (!ToolFileStagingHelper.hasEnoughSpace(outDir, requiredBytes)) {
                    errorResRef.set(R.string.tool_error_insufficient_space)
                    return@enqueue ToolOperationWorker.ToolJobResult(false)
                }

                val cb = object : FFmpegMediaHelper.ProgressCallback {
                    override fun onProgress(percent: Int) = onProgress(percent)
                    override fun isCancelled(): Boolean = localCancelFlag.get() || isCancelled()
                }

                val ok: Boolean = when (toolIdSnapshot) {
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
                        val filter = when (optionSnapshot) {
                            1 -> "crop=min(iw\\,ih*16/9):min(ih\\,iw*9/16)"
                            2 -> "crop=min(iw\\,ih*9/16):min(ih\\,iw*16/9)"
                            3 -> "crop=min(iw\\,ih*4/3):min(ih\\,iw*3/4)"
                            else -> "crop=min(iw\\,ih):min(iw\\,ih)"
                        }
                        val desired = ToolOutputDestination.buildCustomFileName(customName, "${first.nameWithoutExtension}_cropped", "mp4")
                        outFile = ToolFileStagingHelper.uniqueFile(outDir, desired)
                        FFmpegMediaHelper.nativeTransformVideoWithAudio(first.absolutePath, outFile.absolutePath, filter, null, false, cb)
                    }
                    ToolIds.VID_ROTATE -> {
                        val filter = when (optionSnapshot) {
                            1 -> "transpose=2,transpose=2"
                            2 -> "transpose=2"
                            3 -> "hflip"
                            else -> "transpose=1"
                        }
                        val desired = ToolOutputDestination.buildCustomFileName(customName, "${first.nameWithoutExtension}_rotated", "mp4")
                        outFile = ToolFileStagingHelper.uniqueFile(outDir, desired)
                        FFmpegMediaHelper.nativeTransformVideoWithAudio(first.absolutePath, outFile.absolutePath, filter, null, false, cb)
                    }
                    ToolIds.VID_SPEED -> {
                        val (ptsMult, afilter) = when (optionSnapshot) {
                            0 -> "4.0" to "atempo=0.5,atempo=0.5"
                            1 -> "2.0" to "atempo=0.5"
                            2 -> "0.6667" to "atempo=1.5"
                            3 -> "0.5" to "atempo=2.0"
                            else -> "0.25" to "atempo=2.0,atempo=2.0"
                        }
                        val vfilter = "setpts=${ptsMult}*PTS,fps=$targetFpsInt"
                        val desired = ToolOutputDestination.buildCustomFileName(customName, "${first.nameWithoutExtension}_speed", "mp4")
                        outFile = ToolFileStagingHelper.uniqueFile(outDir, desired)
                        FFmpegMediaHelper.nativeTransformVideoWithAudio(
                            first.absolutePath,
                            outFile.absolutePath,
                            vfilter,
                            if (muteSnapshot) null else afilter,
                            muteSnapshot,
                            cb
                        )
                    }
                    ToolIds.VID_TO_GIF -> {
                        val (fps, width) = when (optionSnapshot) {
                            1 -> 15 to 480
                            2 -> 10 to 320
                            3 -> 20 to 640
                            else -> 10 to 480
                        }
                        val desired = ToolOutputDestination.buildCustomFileName(customName, first.nameWithoutExtension, "gif")
                        outFile = ToolFileStagingHelper.uniqueFile(outDir, desired)
                        FFmpegMediaHelper.nativeVideoToGif(first.absolutePath, outFile.absolutePath, start, end, fps, width, cb)
                    }
                    else -> false
                }

                val produced = outFile
                if (ok && !localCancelFlag.get() && !isCancelled() && produced != null && produced.exists() && produced.length() > 0L) {
                    val pub = ToolFileStagingHelper.publishOutputFiles(appCtx, listOf(produced), destSnapshot)
                    publishRef.set(pub)
                    ToolOperationWorker.ToolJobResult(true, pub.savedLocations)
                } else {
                    produced?.delete()
                    errorResRef.set(
                        when {
                            localCancelFlag.get() || isCancelled() -> R.string.tool_cancelled
                            ok -> R.string.tool_error_empty_output
                            else -> R.string.tool_error_invalid_file
                        }
                    )
                    ToolOperationWorker.ToolJobResult(false)
                }
            } catch (e: Exception) {
                outFile?.delete()
                errorTextRef.set(e.message)
                ToolOperationWorker.ToolJobResult(false, message = e.message)
            } finally {
                ToolFileStagingHelper.cleanupUnifiedPickerFiles(appCtx, pathsSnapshot)
            }
        }

        activeWorkId = workId
        activeJobId = jobId

        WorkManager.getInstance(this).getWorkInfoByIdLiveData(workId).observe(this) { info ->
            if (info == null) return@observe
            val pct = info.progress.getInt(ToolOperationWorker.KEY_PROGRESS, -1)
            if (pct >= 0) {
                progressBar.progress = pct
            }
            if (info.state.isFinished) {
                activeWorkId = null
                activeJobId = null
                progressBar.visibility = View.GONE
                btnCancelOp.visibility = View.GONE
                btnProcess.isEnabled = true
                if (isTv) btnProcess.requestFocus()

                if (info.state == WorkInfo.State.SUCCEEDED) {
                    val pub = publishRef.get()
                    if (pub != null) {
                        ToolPickerHelper.showCompletionDialog(this, pub, destSnapshot) { resetToolState() }
                    }
                } else {
                    val errRes = errorResRef.get()
                    val errText = errorTextRef.get()
                    when {
                        cancelFlag.get() || info.state == WorkInfo.State.CANCELLED ->
                            Toast.makeText(this, R.string.tool_cancelled, Toast.LENGTH_LONG).show()
                        errRes != null ->
                            Toast.makeText(this, errRes, Toast.LENGTH_LONG).show()
                        !errText.isNullOrBlank() ->
                            Toast.makeText(this, getString(R.string.tool_error_generic, errText), Toast.LENGTH_LONG).show()
                        else ->
                            Toast.makeText(this, R.string.tool_error_invalid_file, Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
    }

    private fun resetToolState() {
        selectedPaths.clear()
        probedDurationSec = null
        updateSummary()
        ToolPickerHelper.clearOutputName(this)
    }
}
