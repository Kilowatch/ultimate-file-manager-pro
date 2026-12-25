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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.media.FFmpegMediaHelper
import za.kilowatch.ultimatefilemanager.settings.LocaleHelper
import za.kilowatch.ultimatefilemanager.settings.ThemeHelper
import za.kilowatch.ultimatefilemanager.tools.common.ToolFileStagingHelper
import za.kilowatch.ultimatefilemanager.tools.hub.ToolsHubActivity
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
    }

    private var isTv = false
    private var selectedPath: String? = null
    private var selectedFormat = "mp3"
    private var selectedBitrate = 192
    private val cancelFlag = AtomicBoolean(false)

    private lateinit var txtSelectedFile: TextView
    private lateinit var progressBar: ProgressBar
    private lateinit var btnProcess: MaterialButton
    private lateinit var btnCancelOp: MaterialButton

    private val pickMediaLauncher = registerForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null) {
            selectedPath = uri.toString()
            txtSelectedFile.text = uri.lastPathSegment ?: uri.toString()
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
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        findViewById<View>(R.id.btnBack).setOnClickListener { finish() }
        intent.getStringExtra(EXTRA_TITLE_OVERRIDE)?.let {
            findViewById<TextView>(R.id.txtTitle).text = it
        }
        selectedFormat = intent.getStringExtra(EXTRA_DEFAULT_FORMAT) ?: "mp3"

        txtSelectedFile = findViewById(R.id.txtSelectedFile)
        progressBar = findViewById(R.id.progressBar)
        btnProcess = findViewById(R.id.btnProcess)
        btnCancelOp = findViewById(R.id.btnCancelOp)

        intent.getStringArrayListExtra(ToolsHubActivity.EXTRA_PRESELECTED_PATHS)?.firstOrNull()?.let {
            selectedPath = it
            txtSelectedFile.text = File(it).name
        }

        findViewById<View>(R.id.btnPickFile).setOnClickListener {
            pickMediaLauncher.launch("*/*")
        }

        if (isTv) {
            val buttons = listOf(
                findViewById<MaterialButton>(R.id.btnTvMp3) to "mp3",
                findViewById<MaterialButton>(R.id.btnTvM4a) to "m4a",
                findViewById<MaterialButton>(R.id.btnTvWav) to "wav",
                findViewById<MaterialButton>(R.id.btnTvFlac) to "flac",
                findViewById<MaterialButton>(R.id.btnTvOgg) to "ogg"
            )
            fun sync() = buttons.forEach { (b, f) -> b.isSelected = (f == selectedFormat) }
            buttons.forEach { (b, f) -> b.setOnClickListener { selectedFormat = f; sync() } }
            sync()
        } else {
            val fmtGroup = findViewById<ChipGroup>(R.id.chipGroupFormat)
            fmtGroup.setOnCheckedStateChangeListener { _, checkedIds ->
                selectedFormat = when (checkedIds.firstOrNull()) {
                    R.id.chipFmtM4a -> "m4a"
                    R.id.chipFmtWav -> "wav"
                    R.id.chipFmtFlac -> "flac"
                    R.id.chipFmtOgg -> "ogg"
                    else -> "mp3"
                }
            }
            val brGroup = findViewById<ChipGroup>(R.id.chipGroupBitrate)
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
            Toast.makeText(this, R.string.tool_error_invalid_file, Toast.LENGTH_SHORT).show()
            return
        }

        cancelFlag.set(false)
        btnProcess.isEnabled = false
        progressBar.progress = 0
        progressBar.visibility = View.VISIBLE
        btnCancelOp.visibility = View.VISIBLE

        lifecycleScope.launch(Dispatchers.IO) {
            val tempDir = ToolFileStagingHelper.createSessionTempDir(this@AudioConvertActivity, "aud_conv")
            try {
                val staged = ToolFileStagingHelper.stageToLocalFile(this@AudioConvertActivity, src, tempDir)
                if (staged == null) {
                    withContext(Dispatchers.Main) {
                        Toast.makeText(this@AudioConvertActivity, R.string.tool_error_invalid_file, Toast.LENGTH_SHORT).show()
                    }
                    return@launch
                }
                val outDir = ToolFileStagingHelper.defaultOutputDirectory(this@AudioConvertActivity, src)
                val outFile = ToolFileStagingHelper.uniqueFile(
                    outDir,
                    "${staged.localFile.nameWithoutExtension}.$selectedFormat"
                )
                val cb = object : FFmpegMediaHelper.ProgressCallback {
                    override fun onProgress(percent: Int) {
                        runOnUiThread { progressBar.progress = percent }
                    }
                    override fun isCancelled(): Boolean = cancelFlag.get()
                }
                val ok = FFmpegMediaHelper.nativeConvertAudio(
                    staged.localFile.absolutePath,
                    outFile.absolutePath,
                    selectedFormat,
                    selectedBitrate,
                    cb
                )
                if (ok && !cancelFlag.get() && outFile.exists() && outFile.length() > 0L) {
                    ToolFileStagingHelper.notifyMediaScanner(this@AudioConvertActivity, listOf(outFile))
                    withContext(Dispatchers.Main) {
                        Toast.makeText(this@AudioConvertActivity, getString(R.string.tool_success_saved, outFile.absolutePath), Toast.LENGTH_LONG).show()
                    }
                } else {
                    outFile.delete()
                    withContext(Dispatchers.Main) {
                        val msg = if (cancelFlag.get()) R.string.tool_cancelled else R.string.media_no_audio_stream
                        Toast.makeText(this@AudioConvertActivity, msg, Toast.LENGTH_LONG).show()
                    }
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
}
