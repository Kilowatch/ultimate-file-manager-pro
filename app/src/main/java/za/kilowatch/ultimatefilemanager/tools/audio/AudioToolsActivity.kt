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
    private val cancelFlag = AtomicBoolean(false)

    private lateinit var txtFileSummary: TextView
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
        txtSlider1Label = findViewById(R.id.txtSlider1Label)
        seekParam1 = findViewById(R.id.seekParam1)
        txtSlider2Label = findViewById(R.id.txtSlider2Label)
        seekParam2 = findViewById(R.id.seekParam2)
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
                seekParam1.progress = 35 // -35 dB
                updateSliderLabels()
            }
            ToolIds.AUD_SPEED_PITCH -> {
                findViewById<View>(R.id.layoutSlider).visibility = View.VISIBLE
                seekParam1.max = 150
                seekParam1.progress = 50 // 1.0x (range 0.5x..2.0x)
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
        txtFileSummary.text = if (selectedPaths.isEmpty()) {
            getString(R.string.tool_error_no_files)
        } else {
            selectedPaths.joinToString("\n") { "• ${ToolFileStagingHelper.displayNameForPath(this, it)}" }
        }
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
            val tempDir = ToolFileStagingHelper.createSessionTempDir(this@AudioToolsActivity, "aud_tool")
            try {
                val staged = selectedPaths.mapNotNull {
                    ToolFileStagingHelper.stageToLocalFile(this@AudioToolsActivity, it, tempDir)?.localFile
                }
                if (staged.isEmpty()) {
                    withContext(Dispatchers.Main) {
                        Toast.makeText(this@AudioToolsActivity, R.string.tool_error_invalid_file, Toast.LENGTH_SHORT).show()
                    }
                    return@launch
                }
                val first = staged.first()
                val outDir = ToolFileStagingHelper.prepareWorkingOutputDir(
                    this@AudioToolsActivity, outputDestination, tempDir
                )
                val cb = object : FFmpegMediaHelper.ProgressCallback {
                    override fun onProgress(percent: Int) {
                        runOnUiThread { progressBar.progress = percent }
                    }
                    override fun isCancelled(): Boolean = cancelFlag.get()
                }

                val outFile: File
                val ok: Boolean = when (toolId) {
                    ToolIds.AUD_CUT -> {
                        val start = edtStartSec.text?.toString()?.toDoubleOrNull() ?: 0.0
                        val end = edtEndSec.text?.toString()?.toDoubleOrNull() ?: 30.0
                        val ext = first.extension.ifBlank { "m4a" }
                        val desired = ToolOutputDestination.buildCustomFileName(customName, "${first.nameWithoutExtension}_cut", ext)
                        outFile = ToolFileStagingHelper.uniqueFile(outDir, desired)
                        FFmpegMediaHelper.nativeTrimMedia(first.absolutePath, outFile.absolutePath, start, end, false, cb)
                    }
                    ToolIds.AUD_JOIN -> {
                        val desired = ToolOutputDestination.buildCustomFileName(customName, "joined_${System.currentTimeMillis()}", "m4a")
                        outFile = ToolFileStagingHelper.uniqueFile(outDir, desired)
                        FFmpegMediaHelper.nativeJoinAudio(staged.map { it.absolutePath }.toTypedArray(), outFile.absolutePath, cb)
                    }
                    ToolIds.AUD_REMOVE_SILENCE -> {
                        val db = -(seekParam1.progress + 10)
                        val filter = "silenceremove=stop_periods=-1:stop_duration=0.5:stop_threshold=${db}dB"
                        val desired = ToolOutputDestination.buildCustomFileName(customName, "${first.nameWithoutExtension}_nosilence", "m4a")
                        outFile = ToolFileStagingHelper.uniqueFile(outDir, desired)
                        FFmpegMediaHelper.nativeFilterAudio(first.absolutePath, outFile.absolutePath, filter, cb)
                    }
                    ToolIds.AUD_SPEED_PITCH -> {
                        val speed = (0.5 + seekParam1.progress / 100.0).coerceIn(0.5, 2.0)
                        val semitones = seekParam2.progress - 12
                        val pitchFactor = 2.0.pow(semitones / 12.0)
                        val tempoComp = (speed / pitchFactor).coerceIn(0.5, 2.0)
                        val targetRate = (44100.0 * pitchFactor).toInt().coerceIn(8000, 192000)
                        val filter = String.format(
                            Locale.US,
                            "asetrate=%d,aresample=44100,atempo=%.3f",
                            targetRate,
                            tempoComp
                        )
                        val desired = ToolOutputDestination.buildCustomFileName(customName, "${first.nameWithoutExtension}_speedpitch", "m4a")
                        outFile = ToolFileStagingHelper.uniqueFile(outDir, desired)
                        FFmpegMediaHelper.nativeFilterAudio(first.absolutePath, outFile.absolutePath, filter, cb)
                    }
                    ToolIds.AUD_VOICE_CLEANER -> {
                        val strength = seekParam1.progress / 100f
                        val desired = ToolOutputDestination.buildCustomFileName(customName, "${first.nameWithoutExtension}_cleaned", "m4a")
                        outFile = ToolFileStagingHelper.uniqueFile(outDir, desired)
                        FFmpegMediaHelper.nativeDenoiseAudio(first.absolutePath, outFile.absolutePath, strength, cb)
                    }
                    else -> {
                        outFile = File(outDir, "noop")
                        false
                    }
                }

                if (ok && !cancelFlag.get() && outFile.exists() && outFile.length() > 0L) {
                    val pub = ToolFileStagingHelper.publishOutputFiles(
                        this@AudioToolsActivity, listOf(outFile), outputDestination
                    )
                    withContext(Dispatchers.Main) {
                        ToolPickerHelper.showCompletionDialog(
                            this@AudioToolsActivity,
                            pub,
                            outputDestination
                        ) { resetToolState() }
                    }
                } else {
                    outFile.delete()
                    withContext(Dispatchers.Main) {
                        val msg = if (cancelFlag.get()) R.string.tool_cancelled else R.string.tool_error_invalid_file
                        Toast.makeText(this@AudioToolsActivity, msg, Toast.LENGTH_LONG).show()
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    Toast.makeText(
                        this@AudioToolsActivity,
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
