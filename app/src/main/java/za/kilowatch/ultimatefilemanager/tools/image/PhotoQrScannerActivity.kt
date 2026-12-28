package za.kilowatch.ultimatefilemanager.tools.image

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.ImageView
import android.widget.ProgressBar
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
import com.google.zxing.LuminanceSource
import com.google.zxing.MultiFormatReader
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.GlobalHistogramBinarizer
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.multi.GenericMultipleBarcodeReader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.settings.LocaleHelper
import za.kilowatch.ultimatefilemanager.settings.ThemeHelper
import za.kilowatch.ultimatefilemanager.tools.common.ToolFileStagingHelper
import za.kilowatch.ultimatefilemanager.tools.common.ToolImageDecoder
import za.kilowatch.ultimatefilemanager.tools.common.ToolPickerHelper
import za.kilowatch.ultimatefilemanager.tools.hub.ToolsHubActivity
import za.kilowatch.ultimatefilemanager.util.DeviceUtils

class PhotoQrScannerActivity : AppCompatActivity() {

    private var isTv = false
    private var selectedPath: String? = null
    private var lastDecodedValues: List<String> = emptyList()
    private var previewBitmap: Bitmap? = null
    private var decodeJob: Job? = null

    private lateinit var imgPreview: ImageView
    private lateinit var progressBar: ProgressBar
    private lateinit var txtQrResult: TextView
    private lateinit var btnOpenUrl: View

    private val pickImage = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            ToolPickerHelper.extractPickedPaths(result.data).firstOrNull()?.let {
                selectedPath = it
                decodeQr(it)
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
        setContentView(if (isTv) R.layout.activity_photo_qr_scanner_tv else R.layout.activity_photo_qr_scanner)

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main)) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        findViewById<View>(R.id.btnBack).setOnClickListener { finish() }
        imgPreview = findViewById(R.id.imgPreview)
        progressBar = findViewById(R.id.progressBar)
        txtQrResult = findViewById(R.id.txtQrResult)
        btnOpenUrl = findViewById(R.id.btnOpenUrl)

        findViewById<View>(R.id.btnPickFile).setOnClickListener {
            pickImage.launch(
                ToolPickerHelper.buildFilePickerIntent(
                    this,
                    ToolImageDecoder.DECODABLE_IMAGE_EXTENSIONS,
                    multiSelect = false
                )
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
            val uri = extractOpenableUri(lastDecodedValues)
            if (uri != null) {
                try {
                    startActivity(Intent(Intent.ACTION_VIEW, uri))
                } catch (_: ActivityNotFoundException) {
                    Toast.makeText(this, R.string.qr_open_link_failed, Toast.LENGTH_SHORT).show()
                } catch (_: Exception) {
                    Toast.makeText(this, R.string.qr_open_link_failed, Toast.LENGTH_SHORT).show()
                }
            }
        }

        intent.getStringArrayListExtra(ToolsHubActivity.EXTRA_PRESELECTED_PATHS)?.firstOrNull()?.let {
            selectedPath = it
            decodeQr(it)
        }
    }

    override fun onDestroy() {
        decodeJob?.cancel()
        imgPreview.setImageDrawable(null)
        previewBitmap?.recycle()
        previewBitmap = null
        selectedPath?.let { ToolFileStagingHelper.cleanupUnifiedPickerFiles(this, listOf(it)) }
        super.onDestroy()
    }

    private fun clearPreviewAndResult() {
        imgPreview.setImageDrawable(null)
        previewBitmap?.recycle()
        previewBitmap = null
        lastDecodedValues = emptyList()
        txtQrResult.text = ""
        btnOpenUrl.visibility = View.GONE
    }

    private fun decodeQr(path: String) {
        decodeJob?.cancel()
        clearPreviewAndResult()
        progressBar.visibility = View.VISIBLE

        decodeJob = lifecycleScope.launch(Dispatchers.IO) {
            val bmp = ToolImageDecoder.decodeBounded(
                context = this@PhotoQrScannerActivity,
                pathOrUri = path,
                maxDim = 2400,
                matteWhiteForOpaque = true
            )
            if (bmp == null) {
                withContext(Dispatchers.Main) {
                    progressBar.visibility = View.GONE
                    clearPreviewAndResult()
                    Toast.makeText(
                        this@PhotoQrScannerActivity,
                        R.string.tool_error_invalid_file,
                        Toast.LENGTH_SHORT
                    ).show()
                }
                return@launch
            }

            var handedOffToUi = false
            try {
                val w = bmp.width
                val h = bmp.height
                val pixels = IntArray(w * h)
                bmp.getPixels(pixels, 0, w, 0, 0, w, h)

                val hints = mapOf(
                    DecodeHintType.TRY_HARDER to true,
                    DecodeHintType.ALSO_INVERTED to true
                )
                val decoded = LinkedHashSet<String>()

                val primarySource = RGBLuminanceSource(w, h, pixels)
                decodeFromSource(primarySource, hints, decoded)

                // Fallback 90°-rotated pass for vertical / portrait 1D barcodes
                if (decoded.isEmpty() && isActive) {
                    val rotW = h
                    val rotH = w
                    val rotPixels = IntArray(w * h)
                    for (y in 0 until h) {
                        val rowOffset = y * w
                        val dstCol = rotW - 1 - y
                        for (x in 0 until w) {
                            rotPixels[x * rotW + dstCol] = pixels[rowOffset + x]
                        }
                    }
                    val rotatedSource = RGBLuminanceSource(rotW, rotH, rotPixels)
                    decodeFromSource(rotatedSource, hints, decoded)
                }

                if (!isActive) return@launch
                val distinctResults = decoded.toList()

                withContext(Dispatchers.Main) {
                    val old = previewBitmap
                    imgPreview.setImageBitmap(bmp)
                    previewBitmap = bmp
                    handedOffToUi = true
                    old?.recycle()
                    progressBar.visibility = View.GONE
                    lastDecodedValues = distinctResults
                    if (distinctResults.isEmpty()) {
                        txtQrResult.text = getString(R.string.qr_no_code_detected)
                        btnOpenUrl.visibility = View.GONE
                    } else {
                        txtQrResult.text = distinctResults.joinToString("\n\n")
                        btnOpenUrl.visibility = if (extractOpenableUri(distinctResults) != null) {
                            View.VISIBLE
                        } else {
                            View.GONE
                        }
                    }
                }
            } finally {
                if (!handedOffToUi && !bmp.isRecycled) {
                    bmp.recycle()
                }
            }
        }
    }

    private fun decodeFromSource(
        source: LuminanceSource,
        hints: Map<DecodeHintType, Any>,
        out: MutableSet<String>
    ) {
        val baseReader = MultiFormatReader().apply { setHints(hints) }
        val multiReader = GenericMultipleBarcodeReader(baseReader)

        try {
            multiReader.decodeMultiple(BinaryBitmap(HybridBinarizer(source)), hints)
                .forEach { r -> r.text?.takeIf { it.isNotBlank() }?.let(out::add) }
        } catch (_: Exception) {
        }
        if (out.isNotEmpty()) return

        try {
            multiReader.decodeMultiple(BinaryBitmap(GlobalHistogramBinarizer(source)), hints)
                .forEach { r -> r.text?.takeIf { it.isNotBlank() }?.let(out::add) }
        } catch (_: Exception) {
        }
        if (out.isNotEmpty()) return

        try {
            baseReader.reset()
            baseReader.decode(BinaryBitmap(HybridBinarizer(source)), hints)
                .text?.takeIf { it.isNotBlank() }?.let(out::add)
        } catch (_: Exception) {
        }
        if (out.isNotEmpty()) return

        try {
            baseReader.reset()
            baseReader.decode(BinaryBitmap(GlobalHistogramBinarizer(source)), hints)
                .text?.takeIf { it.isNotBlank() }?.let(out::add)
        } catch (_: Exception) {
        }
    }

    private fun extractOpenableUri(values: List<String>): Uri? {
        for (raw in values) {
            val trimmed = raw.trim()
            val lower = trimmed.lowercase()
            when {
                lower.startsWith("http://") ||
                    lower.startsWith("https://") ||
                    lower.startsWith("mailto:") ||
                    lower.startsWith("tel:") ||
                    lower.startsWith("geo:") -> return Uri.parse(trimmed)
                lower.startsWith("www.") -> return Uri.parse("https://$trimmed")
            }
        }
        return null
    }
}
