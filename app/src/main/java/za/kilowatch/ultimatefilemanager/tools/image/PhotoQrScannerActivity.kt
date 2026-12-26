package za.kilowatch.ultimatefilemanager.tools.image

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.GlobalHistogramBinarizer
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.multi.GenericMultipleBarcodeReader
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.settings.LocaleHelper
import za.kilowatch.ultimatefilemanager.settings.ThemeHelper
import za.kilowatch.ultimatefilemanager.tools.common.ToolFileStagingHelper
import za.kilowatch.ultimatefilemanager.tools.common.ToolPickerHelper
import za.kilowatch.ultimatefilemanager.tools.hub.ToolsHubActivity
import za.kilowatch.ultimatefilemanager.tools.model.ToolCatalog
import za.kilowatch.ultimatefilemanager.util.DeviceUtils

class PhotoQrScannerActivity : AppCompatActivity() {

    private var isTv = false
    private var lastDecodedValues: List<String> = emptyList()
    private var previewBitmap: Bitmap? = null
    private var decodeJob: Job? = null

    private lateinit var imgPreview: ImageView
    private lateinit var txtQrResult: TextView
    private lateinit var btnOpenUrl: View

    private val pickImage = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            ToolPickerHelper.extractPickedPaths(result.data).firstOrNull()?.let { decodeQr(it) }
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
        setContentView(if (isTv) R.layout.activity_photo_qr_scanner_tv else R.layout.activity_photo_qr_scanner)

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main)) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        findViewById<View>(R.id.btnBack).setOnClickListener { finish() }
        imgPreview = findViewById(R.id.imgPreview)
        txtQrResult = findViewById(R.id.txtQrResult)
        btnOpenUrl = findViewById(R.id.btnOpenUrl)

        findViewById<View>(R.id.btnPickFile).setOnClickListener {
            pickImage.launch(
                ToolPickerHelper.buildFilePickerIntent(this, ToolCatalog.IMAGE_EXTENSIONS, multiSelect = false)
            )
        }
        findViewById<View>(R.id.btnCopy).setOnClickListener {
            val joined = lastDecodedValues.joinToString("\n")
            if (joined.isNotBlank()) {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("QR", joined))
                Toast.makeText(this, R.string.ocr_copied_clipboard, Toast.LENGTH_SHORT).show()
            }
        }
        btnOpenUrl.setOnClickListener {
            val url = lastDecodedValues.firstOrNull { it.startsWith("http://") || it.startsWith("https://") }
            if (url != null) {
                try {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                } catch (_: Exception) {
                }
            }
        }

        intent.getStringArrayListExtra(ToolsHubActivity.EXTRA_PRESELECTED_PATHS)?.firstOrNull()?.let {
            decodeQr(it)
        }
    }

    override fun onDestroy() {
        decodeJob?.cancel()
        imgPreview.setImageDrawable(null)
        previewBitmap?.recycle()
        previewBitmap = null
        super.onDestroy()
    }

    private fun decodeQr(path: String) {
        decodeJob?.cancel()
        decodeJob = lifecycleScope.launch(Dispatchers.IO) {
            val bmp = decodeBounded(path, 1600)
            if (bmp == null) {
                withContext(Dispatchers.Main) {
                    Toast.makeText(this@PhotoQrScannerActivity, R.string.tool_error_invalid_file, Toast.LENGTH_SHORT).show()
                }
                return@launch
            }

            val pixels = IntArray(bmp.width * bmp.height)
            bmp.getPixels(pixels, 0, bmp.width, 0, 0, bmp.width, bmp.height)
            val source = RGBLuminanceSource(bmp.width, bmp.height, pixels)
            val hints = mapOf(DecodeHintType.TRY_HARDER to true)
            val baseReader = MultiFormatReader().apply { setHints(hints) }

            val decoded = mutableListOf<String>()
            try {
                val multi = GenericMultipleBarcodeReader(baseReader)
                multi.decodeMultiple(BinaryBitmap(HybridBinarizer(source)), hints)
                    .forEach { r -> if (!r.text.isNullOrBlank()) decoded.add(r.text) }
            } catch (e: CancellationException) {
                bmp.recycle()
                throw e
            } catch (_: Exception) {
                try {
                    val single = baseReader.decode(BinaryBitmap(HybridBinarizer(source)), hints)
                    if (!single.text.isNullOrBlank()) decoded.add(single.text)
                } catch (_: Exception) {
                    try {
                        val fallback = baseReader.decode(BinaryBitmap(GlobalHistogramBinarizer(source)), hints)
                        if (!fallback.text.isNullOrBlank()) decoded.add(fallback.text)
                    } catch (_: Exception) {
                    }
                }
            }

            lastDecodedValues = decoded.distinct()
            withContext(Dispatchers.Main) {
                val old = previewBitmap
                imgPreview.setImageBitmap(bmp)
                previewBitmap = bmp
                old?.recycle()
                if (lastDecodedValues.isEmpty()) {
                    txtQrResult.text = getString(R.string.qr_no_code_detected)
                    btnOpenUrl.visibility = View.GONE
                } else {
                    txtQrResult.text = lastDecodedValues.joinToString("\n\n")
                    val hasUrl = lastDecodedValues.any { it.startsWith("http://") || it.startsWith("https://") }
                    btnOpenUrl.visibility = if (hasUrl) View.VISIBLE else View.GONE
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
