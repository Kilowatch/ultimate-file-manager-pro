package za.kilowatch.ultimatefilemanager.tools.audio

import android.content.Context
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
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Unified Audio Tools screen covering:
 * Cut Audio, Join Audio, Remove Silence, Speed & Pitch, and Voice Cleaner & Background Noise Remover.
 */
class AudioToolsActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_TOOL_ID = "extra_tool_id"
    }

    private var isTv = false
    private var toolId: String = ToolIds.AUD_CUT
    private val selectedPaths = mutableListOf<String>()
    private lateinit var outputDestination: ToolOutputDestination
    private var userChoseDestination = false
    private var probedDurationSec: Double? = null
    private val cancelFlag = AtomicBoolean(false)

    private lateinit var txtFileSummary: TextView
    private lateinit var btnPickFiles: MaterialButton
    private lateinit var btnClearFiles: MaterialButton
    private lateinit var edtStartSec: TextInputEditText
    private lateinit var edtEndSec: TextInputEditText
    private lateinit var txtSlider1Label: TextView
    private lateinit var seekParam1: SeekBar
    private lateinit var txtSlider2Label: TextView
    private lateinit var seekParam2: SeekBar
    private lateinit var progressBar: ProgressBar
    private lateinit var btnProcess: MaterialButton
    private lateinit var btnCancelOp: MaterialButton

    private val pickFilesLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            val picked = ToolPickerHelper.extractPickedPaths(result.data)
            if (picked.isNotEmpty()) {
                if (toolId == ToolIds.AUD_JOIN) {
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
                probeSelectedAudioIfApplicable()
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
        toolId = intent.getStringExtra(EXTRA_TOOL_ID) ?: ToolIds.AUD_CUT
        setContentView(if (isTv) R.layout.activity_audio_tools_tv else R.layout.activity_audio_tools)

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
        txtSlider1Label = findViewById(R.id.txtSlider1Label)
        seekParam1 = findViewById(R.id.seekParam1)
        txtSlider2Label = findViewById(R.id.txtSlider2Label)
        seekParam2 = findViewById(R.id.seekParam2)
        progressBar = findViewById(R.id.progressBar)
        btnProcess = findViewById(R.id.btnProcess)
        btnCancelOp = findViewById(R.id.btnCancelOp)

        if (toolId != ToolIds.AUD_JOIN) {
            btnPickFiles.setText(R.string.tool_choose_file)
        }
        btnClearFiles.setOnClickListener {
            selectedPaths.clear()
            probedDurationSec = null
            updateSummary()
        }

        configureModeUi()

        intent.getStringArrayListExtra(ToolsHubActivity.EXTRA_PRESELECTED_PATHS)?.let { pre ->
            if (toolId == ToolIds.AUD_JOIN) {
                selectedPaths.addAll(pre)
            } else {
                pre.firstOrNull()?.let { selectedPaths.add(it) }
            }
            updateSummary()
            probeSelectedAudioIfApplicable()
        }

        outputDestination = ToolFileStagingHelper.resolveDefaultDestination(this, selectedPaths.firstOrNull())
        ToolPickerHelper.bindSaveLocationCard(this, outputDestination) {
            pickFolderLauncher.launch(ToolPickerHelper.buildFolderPickerIntent(this))
        }

        btnPickFiles.setOnClickListener {
            val exts = if (toolId == ToolIds.AUD_VOICE_CLEANER) {
                ToolCatalog.AUDIO_EXTENSIONS + ToolCatalog.VIDEO_EXTENSIONS
            } else {
                ToolCatalog.AUDIO_EXTENSIONS
            }
            pickFilesLauncher.launch(
                ToolPickerHelper.buildFilePickerIntent(
                    this,
                    exts,
                    multiSelect = (toolId == ToolIds.AUD_JOIN)
                )
            )
        }
        btnCancelOp.setOnClickListener { cancelFlag.set(true) }
        btnProcess.setOnClickListener { runAudioOp() }

        if (isTv) {
            btnPickFiles.post { btnPickFiles.requestFocus() }
        }
    }

    override fun onDestroy() {
        cancelFlag.set(true)
        super.onDestroy()
    }

    private fun configureModeUi() {
        when (toolId) {
            ToolIds.AUD_CUT -> findViewById<View>(R.id.layoutRange).visibility = View.VISIBLE
            ToolIds.AUD_REMOVE_SILENCE -> {
                findViewById<View>(R.id.layoutSlider).visibility = View.VISIBLE
                seekParam1.max = 50
                seekParam1.progress = 35 // -45 dB
                updateSliderLabels()
            }
            ToolIds.AUD_SPEED_PITCH -> {
                findViewById<View>(R.id.layoutSlider).visibility = View.VISIBLE
                seekParam1.max = 150
                seekParam1.progress = 50 // 1.0x (range 0.5x..2.0x)
                if (isTv) {
                    seekParam1.keyProgressIncrement = 5
                }
                txtSlider2Label.visibility = View.VISIBLE
                seekParam2.visibility = View.VISIBLE
                seekParam2.max = 24
                seekParam2.progress = 12 // 0 semitones (-12..+12)
                updateSliderLabels()
            }
            ToolIds.AUD_VOICE_CLEANER -> {
                findViewById<View>(R.id.layoutSlider).visibility = View.VISIBLE
                seekParam1.max = 100
                seekParam1.progress = 85
                updateSliderLabels()
            }
        }
        val listener = object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) = updateSliderLabels()
            override fun onStartTrackingTouch(sb: SeekBar?) = Unit
            override fun onStopTrackingTouch(sb: SeekBar?) = Unit
        }
        seekParam1.setOnSeekBarChangeListener(listener)
        seekParam2.setOnSeekBarChangeListener(listener)
    }

    private fun updateSliderLabels() {
        when (toolId) {
            ToolIds.AUD_REMOVE_SILENCE -> {
                val db = -(seekParam1.progress + 10)
                txtSlider1Label.text = getString(R.string.media_silence_db_label, db)
            }
            ToolIds.AUD_SPEED_PITCH -> {
                val speed = 0.5 + (seekParam1.progress / 100.0)
                val semitones = seekParam2.progress - 12
                txtSlider1Label.text = getString(R.string.media_speed_label, speed)
                txtSlider2Label.text = getString(R.string.media_pitch_label, semitones)
            }
            ToolIds.AUD_VOICE_CLEANER -> {
                txtSlider1Label.text = getString(R.string.media_noise_strength_label, seekParam1.progress)
            }
        }
    }

    private fun updateSummary() {
        btnClearFiles.visibility = if (toolId == ToolIds.AUD_JOIN && selectedPaths.isNotEmpty()) View.VISIBLE else View.GONE
        if (selectedPaths.isEmpty()) {
            txtFileSummary.text = getString(R.string.tool_error_no_files)
            return
        }
        val base = selectedPaths.joinToString("\n") { "• ${ToolFileStagingHelper.displayNameForPath(this, it)}" }
        val dur = probedDurationSec
        txtFileSummary.text = if (toolId != ToolIds.AUD_JOIN && dur != null && dur > 0.0) {
            "$base\n${getString(R.string.media_duration_label, formatDuration(dur))}"
        } else {
            base
        }
    }

    private fun probeSelectedAudioIfApplicable() {
        if (toolId == ToolIds.AUD_JOIN) return
        val path = selectedPaths.firstOrNull() ?: return
        if (!FFmpegMediaHelper.isAvailable()) return
        probedDurationSec = null
        lifecycleScope.launch(Dispatchers.IO) {
            val localPath = if (!path.startsWith("content://") && File(path).canRead()) path else null
            val probe = localPath?.let { FFmpegMediaHelper.nativeProbeMedia(it) }
            if (probe != null && probe.size >= 6) {
                val durMs = probe[0]
                val durSec = if (durMs > 0L) durMs / 1000.0 else null
                withContext(Dispatchers.Main) {
                    if (selectedPaths.firstOrNull() == path) {
                        probedDurationSec = durSec
                        if (toolId == ToolIds.AUD_CUT && durSec != null && durSec > 0.0) {
                            edtEndSec.setText(formatSec(durSec))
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

    private fun buildAtempoChain(ratio: Double): String {
        val parts = mutableListOf<String>()
        var r = ratio.coerceIn(0.25, 4.0)
        while (r > 2.0) {
            parts.add("atempo=2.0")
            r /= 2.0
        }
        while (r < 0.5) {
            parts.add("atempo=0.5")
            r /= 0.5
        }
        parts.add(String.format(Locale.US, "atempo=%.4f", r))
        return parts.joinToString(",")
    }

    private fun runAudioOp() {
        if (toolId == ToolIds.AUD_JOIN && selectedPaths.size < 2) {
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

        val cutStart: Double
        val cutEnd: Double
        if (toolId == ToolIds.AUD_CUT) {
            val parsedStart = edtStartSec.text?.toString()?.trim()?.toDoubleOrNull()
            val parsedEnd = edtEndSec.text?.toString()?.trim()?.toDoubleOrNull()
            val dur = probedDurationSec
            if (parsedStart == null || parsedEnd == null || parsedStart < 0.0 || parsedEnd <= parsedStart ||
                (dur != null && dur > 0.0 && parsedStart >= dur)
            ) {
                Toast.makeText(this, R.string.media_invalid_time_range, Toast.LENGTH_LONG).show()
                return
            }
            cutStart = parsedStart
            cutEnd = if (dur != null && dur > 0.0 && parsedEnd > dur) dur else parsedEnd
        } else {
            cutStart = 0.0
            cutEnd = 0.0
        }

        val customName = ToolPickerHelper.readCustomOutputName(this)
        val pathsSnapshot = selectedPaths.toList()
        cancelFlag.set(false)
        btnProcess.isEnabled = false
        progressBar.progress = 0
        progressBar.visibility = View.VISIBLE
        btnCancelOp.visibility = View.VISIBLE
        if (isTv) btnCancelOp.requestFocus()

        lifecycleScope.launch(Dispatchers.IO) {
            val tempDir = ToolFileStagingHelper.createSessionTempDir(this@AudioToolsActivity, "aud_tool")
            var outFile: File? = null
            try {
                val staged = pathsSnapshot.mapNotNull {
                    ToolFileStagingHelper.stageToLocalFile(this@AudioToolsActivity, it, tempDir)?.localFile
                }
                if (staged.isEmpty() || (toolId == ToolIds.AUD_JOIN && staged.size < 2)) {
                    withContext(Dispatchers.Main) {
                        Toast.makeText(this@AudioToolsActivity, R.string.tool_error_invalid_file, Toast.LENGTH_SHORT).show()
                    }
                    return@launch
                }
                val first = staged.first()
                val outDir = ToolFileStagingHelper.prepareWorkingOutputDir(
                    this@AudioToolsActivity, outputDestination, tempDir
                )
                val requiredBytes = (staged.sumOf { it.length() } * 2L).coerceAtLeast(2L * 1024L * 1024L)
                if (!ToolFileStagingHelper.hasEnoughSpace(outDir, requiredBytes)) {
                    withContext(Dispatchers.Main) {
                        Toast.makeText(this@AudioToolsActivity, R.string.tool_error_insufficient_space, Toast.LENGTH_LONG).show()
                    }
                    return@launch
                }

                val cb = object : FFmpegMediaHelper.ProgressCallback {
                    override fun onProgress(percent: Int) {
                        runOnUiThread { progressBar.progress = percent }
                    }
                    override fun isCancelled(): Boolean = cancelFlag.get()
                }

                val targetFile: File
                val ok: Boolean = when (toolId) {
                    ToolIds.AUD_CUT -> {
                        val ext = first.extension.ifBlank { "m4a" }
                        val desired = ToolOutputDestination.buildCustomFileName(customName, "${first.nameWithoutExtension}_cut", ext)
                        targetFile = ToolFileStagingHelper.uniqueFile(outDir, desired)
                        outFile = targetFile
                        FFmpegMediaHelper.nativeTrimMedia(first.absolutePath, targetFile.absolutePath, cutStart, cutEnd, false, cb)
                    }
                    ToolIds.AUD_JOIN -> {
                        val desired = ToolOutputDestination.buildCustomFileName(customName, "joined_${System.currentTimeMillis()}", "m4a")
                        targetFile = ToolFileStagingHelper.uniqueFile(outDir, desired)
                        outFile = targetFile
                        FFmpegMediaHelper.nativeJoinAudio(staged.map { it.absolutePath }.toTypedArray(), targetFile.absolutePath, cb)
                    }
                    ToolIds.AUD_REMOVE_SILENCE -> {
                        val db = -(seekParam1.progress + 10)
                        val filter = "silenceremove=start_periods=1:start_duration=0.1:start_threshold=${db}dB:stop_periods=-1:stop_duration=0.5:stop_threshold=${db}dB"
                        val desired = ToolOutputDestination.buildCustomFileName(customName, "${first.nameWithoutExtension}_nosilence", "m4a")
                        targetFile = ToolFileStagingHelper.uniqueFile(outDir, desired)
                        outFile = targetFile
                        FFmpegMediaHelper.nativeFilterAudio(first.absolutePath, targetFile.absolutePath, filter, cb)
                    }
                    ToolIds.AUD_SPEED_PITCH -> {
                        val speed = (0.5 + seekParam1.progress / 100.0).coerceIn(0.5, 2.0)
                        val semitones = seekParam2.progress - 12
                        val pitchFactor = 2.0.pow(semitones / 12.0)
                        val tempoChain = buildAtempoChain(speed / pitchFactor)
                        val targetRate = (44100.0 * pitchFactor).toInt().coerceIn(8000, 192000)
                        val filter = String.format(
                            Locale.US,
                            "aresample=44100,asetrate=%d,aresample=44100,%s",
                            targetRate,
                            tempoChain
                        )
                        val desired = ToolOutputDestination.buildCustomFileName(customName, "${first.nameWithoutExtension}_speedpitch", "m4a")
                        targetFile = ToolFileStagingHelper.uniqueFile(outDir, desired)
                        outFile = targetFile
                        FFmpegMediaHelper.nativeFilterAudio(first.absolutePath, targetFile.absolutePath, filter, cb)
                    }
                    ToolIds.AUD_VOICE_CLEANER -> {
                        val strength = seekParam1.progress / 100f
                        val desired = ToolOutputDestination.buildCustomFileName(customName, "${first.nameWithoutExtension}_cleaned", "m4a")
                        targetFile = ToolFileStagingHelper.uniqueFile(outDir, desired)
                        outFile = targetFile
                        FFmpegMediaHelper.nativeDenoiseAudio(first.absolutePath, targetFile.absolutePath, strength, cb)
                    }
                    else -> {
                        targetFile = File(outDir, "noop")
                        false
                    }
                }

                if (ok && !cancelFlag.get() && targetFile.exists() && targetFile.length() > 0L) {
                    val pub = ToolFileStagingHelper.publishOutputFiles(
                        this@AudioToolsActivity, listOf(targetFile), outputDestination
                    )
                    withContext(Dispatchers.Main) {
                        ToolPickerHelper.showCompletionDialog(
                            this@AudioToolsActivity,
                            pub,
                            outputDestination
                        ) { resetToolState() }
                    }
                } else {
                    targetFile.delete()
                    val isSilenceAllStripped = toolId == ToolIds.AUD_REMOVE_SILENCE && !cancelFlag.get() && run {
                        val probe = FFmpegMediaHelper.nativeProbeMedia(first.absolutePath)
                        probe != null && probe.size >= 6 && probe[5] != 0L
                    }
                    withContext(Dispatchers.Main) {
                        val msg = when {
                            cancelFlag.get() -> R.string.tool_cancelled
                            isSilenceAllStripped -> R.string.aud_all_silence_removed
                            ok -> R.string.tool_error_empty_output
                            else -> R.string.tool_error_invalid_file
                        }
                        Toast.makeText(this@AudioToolsActivity, msg, Toast.LENGTH_LONG).show()
                    }
                }
            } catch (e: CancellationException) {
                outFile?.delete()
                throw e
            } catch (e: Exception) {
                outFile?.delete()
                withContext(Dispatchers.Main) {
                    Toast.makeText(
                        this@AudioToolsActivity,
                        getString(R.string.tool_error_generic, e.message ?: ""),
                        Toast.LENGTH_LONG
                    ).show()
                }
            } finally {
                ToolFileStagingHelper.cleanupDir(tempDir)
                ToolFileStagingHelper.cleanupUnifiedPickerFiles(this@AudioToolsActivity, pathsSnapshot)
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
        selectedPaths.clear()
        probedDurationSec = null
        updateSummary()
        ToolPickerHelper.clearOutputName(this)
    }
}
