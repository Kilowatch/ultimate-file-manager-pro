package za.kilowatch.ultimatefilemanager.tools.image

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.settings.LocaleHelper
import za.kilowatch.ultimatefilemanager.settings.ThemeHelper
import za.kilowatch.ultimatefilemanager.tools.common.ToolFileStagingHelper
import za.kilowatch.ultimatefilemanager.tools.hub.ToolsHubActivity
import za.kilowatch.ultimatefilemanager.tools.ocr.OfflineOcrEngine
import za.kilowatch.ultimatefilemanager.util.DeviceUtils
import java.io.File

class ImageOcrActivity : AppCompatActivity() {

    private var isTv = false
    private var selectedPath: String? = null
    private var previewBitmap: Bitmap? = null

    private lateinit var imgPreview: ImageView
    private lateinit var edtExtractedText: TextInputEditText
    private lateinit var progressBar: ProgressBar

    private val pickImage = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            selectedPath = uri.toString()
            runOcr(uri.toString())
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
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        findViewById<View>(R.id.btnBack).setOnClickListener { finish() }
        imgPreview = findViewById(R.id.imgPreview)
        edtExtractedText = findViewById(R.id.edtExtractedText)
        progressBar = findViewById(R.id.progressBar)

        findViewById<View>(R.id.btnPickFile).setOnClickListener { pickImage.launch("image/*") }
        findViewById<View>(R.id.btnCopy).setOnClickListener {
            val txt = edtExtractedText.text?.toString().orEmpty()
            if (txt.isNotBlank()) {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("OCR", txt))
                Toast.makeText(this, R.string.ocr_copied_clipboard, Toast.LENGTH_SHORT).show()
            }
        }
        findViewById<View>(R.id.btnSaveTxt).setOnClickListener { saveText() }

        intent.getStringArrayListExtra(ToolsHubActivity.EXTRA_PRESELECTED_PATHS)?.firstOrNull()?.let {
            selectedPath = it
            runOcr(it)
        }
    }

    override fun onDestroy() {
        imgPreview.setImageDrawable(null)
        previewBitmap?.recycle()
        previewBitmap = null
        super.onDestroy()
    }

    private fun runOcr(path: String) {
        progressBar.visibility = View.VISIBLE
        lifecycleScope.launch(Dispatchers.IO) {
            val bmp = decodeBounded(path, 2200)
            if (bmp == null) {
                withContext(Dispatchers.Main) {
                    progressBar.visibility = View.GONE
                    Toast.makeText(this@ImageOcrActivity, R.string.tool_error_invalid_file, Toast.LENGTH_SHORT).show()
                }
                return@launch
            }
            withContext(Dispatchers.Main) {
                val old = previewBitmap
                imgPreview.setImageBitmap(bmp)
                previewBitmap = bmp
                old?.recycle()
            }
            val text = OfflineOcrEngine.extractText(this@ImageOcrActivity, bmp)
            withContext(Dispatchers.Main) {
                progressBar.visibility = View.GONE
                edtExtractedText.setText(text)
                if (text.isBlank()) {
                    Toast.makeText(this@ImageOcrActivity, R.string.ocr_no_text_detected, Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun saveText() {
        val text = edtExtractedText.text?.toString().orEmpty()
        if (text.isBlank()) return
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val outDir = ToolFileStagingHelper.defaultOutputDirectory(this@ImageOcrActivity, selectedPath)
                val base = selectedPath?.let { File(it).nameWithoutExtension }?.ifBlank { "ocr" } ?: "ocr"
                val outFile = ToolFileStagingHelper.uniqueFile(outDir, "${base}_ocr.txt")
                outFile.writeText(text, Charsets.UTF_8)
                ToolFileStagingHelper.notifyMediaScanner(this@ImageOcrActivity, listOf(outFile))
                withContext(Dispatchers.Main) {
                    Toast.makeText(this@ImageOcrActivity, getString(R.string.tool_success_saved, outFile.absolutePath), Toast.LENGTH_LONG).show()
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    Toast.makeText(this@ImageOcrActivity, getString(R.string.tool_error_generic, e.message ?: ""), Toast.LENGTH_LONG).show()
                }
            }
        }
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
