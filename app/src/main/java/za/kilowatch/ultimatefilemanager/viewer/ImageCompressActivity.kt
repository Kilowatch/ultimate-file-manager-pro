package za.kilowatch.ultimatefilemanager.viewer

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.network.NetworkShare
import za.kilowatch.ultimatefilemanager.settings.ColorblindPalette
import za.kilowatch.ultimatefilemanager.settings.LocaleHelper
import za.kilowatch.ultimatefilemanager.storage.SafFile
import za.kilowatch.ultimatefilemanager.storage.SafTreeManager
import za.kilowatch.ultimatefilemanager.tools.common.ToolFileStagingHelper
import za.kilowatch.ultimatefilemanager.tools.common.ToolImageDecoder
import za.kilowatch.ultimatefilemanager.tools.common.ToolOutputDestination
import za.kilowatch.ultimatefilemanager.tools.common.ToolPickerHelper
import za.kilowatch.ultimatefilemanager.tools.model.TargetSizeCalculator
import za.kilowatch.ultimatefilemanager.util.DeviceUtils
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.Locale

class ImageCompressActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_FILE_PATHS = "extra_file_paths"
        const val EXTRA_NETWORK_SHARE_ID = "extra_network_share_id"
        const val EXTRA_NETWORK_PATH = "extra_network_path"
        const val EXTRA_SOURCE_SHARE_ID = "extra_source_share_id"
        const val EXTRA_INITIAL_MODE = "extra_initial_mode"
        const val MODE_QUALITY = "quality"
        const val MODE_EXACT_SIZE = "exact_size"
        const val MODE_RESIZE = "resize"
        const val MODE_CONVERT = "convert"
    }

    private var chkExactSize: com.google.android.material.materialswitch.MaterialSwitch? = null
    private var layoutExactSizeFields: View? = null
    private var editTargetSize: android.widget.EditText? = null
    private var chkTargetUnitMb: com.google.android.material.materialswitch.MaterialSwitch? = null
    private var txtExactSizePngNote: TextView? = null
    private var chkLockAspect: com.google.android.material.materialswitch.MaterialSwitch? = null
    private var txtSourceDims: TextView? = null

    private var pickerTempDir: File? = null
    private val pickedSourcePaths = mutableListOf<String>()

    override fun onDestroy() {
        ToolFileStagingHelper.cleanupDir(pickerTempDir)
        ToolFileStagingHelper.cleanupUnifiedPickerFiles(this, pickedSourcePaths)
        super.onDestroy()
    }

    private val addImagesLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val picked = if (result.resultCode == RESULT_OK) {
            ToolPickerHelper.extractPickedPaths(result.data)
        } else {
            emptyList()
        }
        if (picked.isNotEmpty()) {
            pickedSourcePaths.addAll(picked)
            lifecycleScope.launch(Dispatchers.IO) {
                val tempDir = pickerTempDir ?: ToolFileStagingHelper.createSessionTempDir(
                    this@ImageCompressActivity,
                    "img_compress"
                ).also { pickerTempDir = it }
                val staged = picked.mapNotNull { path ->
                    ToolFileStagingHelper.stageToLocalFile(this@ImageCompressActivity, path, tempDir)?.localFile
                }
                withContext(Dispatchers.Main) {
                    if (staged.isNotEmpty()) {
                        originalFiles.addAll(staged)
                        if (customOutputDir == null && networkShareId == null) {
                            customOutputDir = ToolFileStagingHelper.defaultOutputDirectory(
                                this@ImageCompressActivity,
                                picked.firstOrNull()
                            )
                            txtOutputPath.text = customOutputDir?.absolutePath ?: ""
                        }
                        renderFileList()
                        loadFirstSourceDimensions()
                    } else if (originalFiles.isEmpty()) {
                        finish()
                    }
                }
            }
        } else if (originalFiles.isEmpty()) {
            finish()
        }
    }

    private lateinit var layoutImageList: LinearLayout
    private lateinit var seekQuality: android.widget.SeekBar
    private lateinit var txtQualityValue: TextView
    private lateinit var chkResize: com.google.android.material.materialswitch.MaterialSwitch
    private lateinit var layoutResizeFields: View
    private lateinit var editWidth: android.widget.EditText
    private lateinit var editHeight: android.widget.EditText
    private lateinit var chipFormatOriginal: com.google.android.material.chip.Chip
    private lateinit var chipFormatJpeg: com.google.android.material.chip.Chip
    private lateinit var chipFormatPng: com.google.android.material.chip.Chip
    private lateinit var chipFormatWebp: com.google.android.material.chip.Chip
    private lateinit var txtOutputPath: TextView
    private lateinit var btnCompress: com.google.android.material.button.MaterialButton

    private var isTv = false
    private var initialMode: String? = null
    private val originalFiles = mutableListOf<File>()
    private var customOutputDir: File? = null
    private var networkShareId: String? = null
    private var networkPath: String? = null
    private var sourceShareId: String? = null

    private val folderPickerLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            val dest = ToolPickerHelper.extractOutputDestination(this, result.data) ?: return@registerForActivityResult
            when (dest) {
                is ToolOutputDestination.Local -> {
                    customOutputDir = File(dest.dirPath)
                    networkShareId = null
                    networkPath = null
                    txtOutputPath.text = dest.displayLabel
                }
                is ToolOutputDestination.Network -> {
                    customOutputDir = null
                    networkShareId = dest.shareId
                    networkPath = dest.remotePath
                    txtOutputPath.text = dest.displayLabel
                }
            }
        }
    }

    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(LocaleHelper.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        za.kilowatch.ultimatefilemanager.settings.ThemeHelper.applyTheme(this)
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        isTv = DeviceUtils.isTvDevice(this)
        setContentView(
            if (isTv) R.layout.activity_image_compress_tv
            else R.layout.activity_image_compress
        )

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main)) { v, insets ->
            val sb = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
            val tvPad = if (isTv) (27 * resources.displayMetrics.density).toInt() else 0
            v.setPadding(
                sb.left + tvPad, sb.top + tvPad,
                sb.right + tvPad, sb.bottom + tvPad
            )
            insets
        }

        bindViews()
        loadFiles()
    }

    private fun bindViews() {
        val btnBack = findViewById<android.widget.ImageView>(R.id.btnBack)
        btnBack?.setOnClickListener { finish() }

        layoutImageList = findViewById(R.id.layoutImageList)
        seekQuality = findViewById(R.id.seekQuality)
        txtQualityValue = findViewById(R.id.txtQualityValue)
        chkResize = findViewById(R.id.chkResize)
        editWidth = findViewById(R.id.editWidth)
        editHeight = findViewById(R.id.editHeight)
        chipFormatOriginal = findViewById(R.id.chipFormatOriginal)
        chipFormatJpeg = findViewById(R.id.chipFormatJpeg)
        chipFormatPng = findViewById(R.id.chipFormatPng)
        chipFormatWebp = findViewById(R.id.chipFormatWebp)
        txtOutputPath = findViewById(R.id.txtOutputPath)
        findViewById<View>(R.id.btnChangeOutput)?.setOnClickListener { pickOutputFolder() }
        btnCompress = findViewById(R.id.btnCompress)
        layoutResizeFields = findViewById(R.id.layoutResizeFields)
        chkLockAspect = findViewById(R.id.chkLockAspect)
        txtSourceDims = findViewById(R.id.txtSourceDims)

        chkExactSize = findViewById(R.id.chkExactSize)
        layoutExactSizeFields = findViewById(R.id.layoutExactSizeFields)
        editTargetSize = findViewById(R.id.editTargetSize)
        chkTargetUnitMb = findViewById(R.id.chkTargetUnitMb)
        txtExactSizePngNote = findViewById(R.id.txtExactSizePngNote)

        val formatChips = listOf(chipFormatOriginal, chipFormatJpeg, chipFormatPng, chipFormatWebp)
        formatChips.forEach { chip ->
            chip.setOnClickListener {
                formatChips.forEach { it.isChecked = (it == chip) }
                syncQualityAndExactSizeUi()
            }
        }

        seekQuality.setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: android.widget.SeekBar?, progress: Int, fromUser: Boolean) {
                txtQualityValue.text = progress.toString()
            }
            override fun onStartTrackingTouch(seekBar: android.widget.SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: android.widget.SeekBar?) = Unit
        })

        chkResize.setOnCheckedChangeListener { _, isChecked ->
            layoutResizeFields.visibility = if (isChecked) View.VISIBLE else View.GONE
            if (isChecked) loadFirstSourceDimensions()
        }

        chkExactSize?.setOnCheckedChangeListener { _, isChecked ->
            layoutExactSizeFields?.visibility = if (isChecked) View.VISIBLE else View.GONE
            syncQualityAndExactSizeUi()
        }

        findViewById<View?>(R.id.rowExactSize)?.setOnClickListener {
            chkExactSize?.let { sw -> sw.isChecked = !sw.isChecked }
        }
        findViewById<View?>(R.id.rowTargetUnitMb)?.setOnClickListener {
            chkTargetUnitMb?.let { sw -> sw.isChecked = !sw.isChecked }
        }
        findViewById<View?>(R.id.rowResize)?.setOnClickListener {
            chkResize.isChecked = !chkResize.isChecked
        }
        findViewById<View?>(R.id.rowLockAspect)?.setOnClickListener {
            chkLockAspect?.let { sw -> sw.isChecked = !sw.isChecked }
        }

        initialMode = intent.getStringExtra(EXTRA_INITIAL_MODE)
        val txtHeaderTitle = findViewById<TextView>(R.id.txtHeaderTitle)
        when (initialMode) {
            MODE_EXACT_SIZE -> {
                txtHeaderTitle?.setText(R.string.tool_img_exact_size_title)
                btnCompress.setText(R.string.compress_image_btn_compress)
                chkExactSize?.isChecked = true
                layoutExactSizeFields?.visibility = View.VISIBLE
            }
            MODE_RESIZE -> {
                txtHeaderTitle?.setText(R.string.tool_img_resize_title)
                btnCompress.setText(R.string.compress_image_resize)
                chkResize.isChecked = true
                layoutResizeFields.visibility = View.VISIBLE
            }
            MODE_CONVERT -> {
                txtHeaderTitle?.setText(R.string.tool_img_convert_title)
                btnCompress.setText(R.string.tool_img_convert_title)
                chipFormatJpeg.isChecked = true
                chipFormatOriginal.isChecked = false
            }
            else -> {
                txtHeaderTitle?.setText(R.string.compress_image_title)
                btnCompress.setText(R.string.compress_image_btn_compress)
            }
        }
        syncQualityAndExactSizeUi()

        btnCompress.setOnClickListener { startCompression() }
    }

    private fun syncQualityAndExactSizeUi() {
        val exact = chkExactSize?.isChecked == true
        val pngSelected = chipFormatPng.isChecked
        val qualityEnabled = !exact && !pngSelected
        seekQuality.isEnabled = qualityEnabled
        seekQuality.alpha = if (qualityEnabled) 1.0f else 0.45f
        txtQualityValue.alpha = if (qualityEnabled) 1.0f else 0.45f
        txtExactSizePngNote?.visibility = if (exact && pngSelected) View.VISIBLE else View.GONE
    }

    private fun pickOutputFolder() {
        val intent = Intent(this, za.kilowatch.ultimatefilemanager.storage.StorageBrowserActivity::class.java).apply {
            putExtra(
                za.kilowatch.ultimatefilemanager.storage.StorageBrowserActivity.EXTRA_IMAGE_COMPRESS_DEST_PICKER,
                true
            )
        }
        folderPickerLauncher.launch(intent)
    }

    private fun loadFiles() {
        val paths = intent.getStringArrayListExtra(EXTRA_FILE_PATHS) ?: emptyList()
        val allowedExtensions = ToolImageDecoder.DECODABLE_IMAGE_EXTENSIONS
        originalFiles.clear()
        for (p in paths) {
            val isSaf = SafTreeManager.isSaf(this, p)
            val f = if (isSaf) SafFile(p) else File(p)
            val exists = if (isSaf) SafTreeManager.exists(this, p) else f.exists()
            if (exists && f.extension.lowercase() in allowedExtensions) {
                originalFiles.add(f)
            }
        }

        // Read network output destination extras before early return
        networkShareId = intent.getStringExtra(EXTRA_NETWORK_SHARE_ID)
        networkPath = intent.getStringExtra(EXTRA_NETWORK_PATH)
        sourceShareId = intent.getStringExtra(EXTRA_SOURCE_SHARE_ID)

        if (networkShareId == null && sourceShareId != null) {
            networkShareId = sourceShareId
        }
        if (networkShareId != null) {
            val share = resolveShareById(networkShareId!!)
            val display = if (share != null) "${share.name}/${networkPath ?: ""}"
            else getString(R.string.compress_image_output_same)
            txtOutputPath.text = display
        }

        if (originalFiles.isEmpty()) {
            addImagesLauncher.launch(
                ToolPickerHelper.buildFilePickerIntent(
                    this,
                    allowedExtensions,
                    multiSelect = true
                )
            )
            return
        }

        renderFileList()
        loadFirstSourceDimensions()
    }

    private fun renderFileList() {
        val txtSubtitle = findViewById<TextView>(R.id.txtSubtitle)
        txtSubtitle?.text = getString(R.string.compress_image_count, originalFiles.size)

        layoutImageList.removeAllViews()
        val primaryColor = if (isTv) getColor(R.color.tv_text_primary) else getColor(R.color.mobile_card_text_primary)
        val secondaryColor = if (isTv) getColor(R.color.tv_text_secondary) else getColor(R.color.mobile_card_text_secondary)

        for ((index, file) in originalFiles.withIndex()) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, 8, 0, 8)
            }

            val nameText = TextView(this).apply {
                text = file.name
                setTextColor(primaryColor)
                textSize = if (isTv) 16f else 14f
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            row.addView(nameText)

            val sizeLp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { leftMargin = 16 }

            val isSaf = file is SafFile || SafTreeManager.isSaf(this, file.absolutePath)
            val fileLen = if (isSaf) SafTreeManager.getFileSize(this, file.absolutePath) else file.length()
            val sizeText = TextView(this).apply {
                text = formatSize(fileLen)
                setTextColor(secondaryColor)
                textSize = if (isTv) 14f else 12f
                layoutParams = sizeLp
            }
            row.addView(sizeText)

            layoutImageList.addView(row)

            if (index < originalFiles.size - 1) {
                val divider = View(this).apply {
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1)
                    setBackgroundColor(if (isTv) getColor(R.color.tv_divider) else 0x1A000000.toInt())
                }
                layoutImageList.addView(divider)
            }
        }
    }

    private fun loadFirstSourceDimensions() {
        val first = originalFiles.firstOrNull() ?: return
        lifecycleScope.launch(Dispatchers.IO) {
            val dims = ToolImageDecoder.decodeDimensions(this@ImageCompressActivity, first.absolutePath)
            withContext(Dispatchers.Main) {
                if (dims != null) {
                    txtSourceDims?.text = getString(R.string.compress_source_dims, dims.first, dims.second)
                    txtSourceDims?.visibility = View.VISIBLE
                } else {
                    txtSourceDims?.visibility = View.GONE
                }
            }
        }
    }

    private data class CompressionResult(
        val name: String,
        val originalSize: Long,
        val compressedSize: Long,
        val savedPercent: Int,
        val note: String? = null,
        val error: String? = null
    )

    private fun startCompression() {
        if (originalFiles.isEmpty()) {
            Toast.makeText(this, R.string.compress_image_no_images, Toast.LENGTH_SHORT).show()
            return
        }

        val useExactSize = chkExactSize?.isChecked == true
        val pngSelected = chipFormatPng.isChecked
        val quality = seekQuality.progress
        if (!useExactSize && !pngSelected && quality < 1) {
            Toast.makeText(this, R.string.compress_image_quality, Toast.LENGTH_SHORT).show()
            return
        }

        // Validate Exact Size target
        var exactTargetBytes: Long? = null
        if (useExactSize) {
            val rawTarget = editTargetSize?.text?.toString()?.trim()?.toDoubleOrNull()
            val multiplier = if (chkTargetUnitMb?.isChecked == true) 1024.0 * 1024.0 else 1024.0
            val bytesDouble = if (rawTarget != null && rawTarget.isFinite() && rawTarget > 0.0) {
                rawTarget * multiplier
            } else {
                Double.NaN
            }
            if (bytesDouble.isNaN() || bytesDouble < 1.0 || bytesDouble > (Long.MAX_VALUE / 2L).toDouble()) {
                Toast.makeText(this, R.string.compress_invalid_target_size, Toast.LENGTH_SHORT).show()
                return
            }
            exactTargetBytes = bytesDouble.toLong().coerceAtLeast(1L)
        }

        // Validate Resize dimensions
        val resizeChecked = chkResize.isChecked
        var resizeW: Int? = null
        var resizeH: Int? = null
        if (resizeChecked) {
            val rawW = editWidth.text?.toString()?.trim().orEmpty()
            val rawH = editHeight.text?.toString()?.trim().orEmpty()
            if (rawW.isEmpty() && rawH.isEmpty()) {
                Toast.makeText(this, R.string.compress_invalid_dimensions, Toast.LENGTH_SHORT).show()
                return
            }
            if (rawW.isNotEmpty()) {
                val parsedW = rawW.toIntOrNull()
                if (parsedW == null || parsedW <= 0) {
                    Toast.makeText(this, R.string.compress_invalid_dimensions, Toast.LENGTH_SHORT).show()
                    return
                }
                resizeW = parsedW
            }
            if (rawH.isNotEmpty()) {
                val parsedH = rawH.toIntOrNull()
                if (parsedH == null || parsedH <= 0) {
                    Toast.makeText(this, R.string.compress_invalid_dimensions, Toast.LENGTH_SHORT).show()
                    return
                }
                resizeH = parsedH
            }
        }
        val lockAspect = chkLockAspect?.isChecked != false

        val forceFormat = when {
            chipFormatJpeg.isChecked -> Bitmap.CompressFormat.JPEG
            chipFormatPng.isChecked -> Bitmap.CompressFormat.PNG
            chipFormatWebp.isChecked -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    Bitmap.CompressFormat.WEBP_LOSSY
                } else {
                    @Suppress("DEPRECATION")
                    Bitmap.CompressFormat.WEBP
                }
            }
            else -> null
        }

        btnCompress.isEnabled = false

        val progressDialogView = layoutInflater.inflate(
            if (isTv) R.layout.dialog_image_compress_progress_tv
            else R.layout.dialog_image_compress_progress,
            null
        )
        val txtProgressSubtitle = progressDialogView.findViewById<TextView>(R.id.txtProgressSubtitle)

        val progressDialog = com.google.android.material.dialog.MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(progressDialogView)
            .setCancelable(false)
            .create()

        progressDialog.show()
        progressDialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))

        val suffix = when {
            useExactSize -> "_compressed"
            resizeChecked -> "_resized"
            initialMode == MODE_CONVERT || (forceFormat != null && !useExactSize && !resizeChecked) -> "_converted"
            else -> "_compressed"
        }

        lifecycleScope.launch(Dispatchers.IO) {
            val results = mutableListOf<CompressionResult>()
            val workTempDir = ToolFileStagingHelper.createSessionTempDir(this@ImageCompressActivity, "img_out")
            var notifiedPngToJpeg = false

            try {
                for ((i, file) in originalFiles.withIndex()) {
                    val progressMsg = getString(R.string.compress_image_progress, i + 1, originalFiles.size)
                    withContext(Dispatchers.Main) { txtProgressSubtitle.text = progressMsg }

                    try {
                        val isSourceSaf = file is SafFile || SafTreeManager.isSaf(this@ImageCompressActivity, file.absolutePath)
                        val sourceLength = if (isSourceSaf) {
                            SafTreeManager.getFileSize(this@ImageCompressActivity, file.absolutePath)
                        } else {
                            file.length()
                        }

                        val detectedFormat = forceFormat ?: detectFormat(file)
                        val switchedPngToJpeg = useExactSize && detectedFormat == Bitmap.CompressFormat.PNG
                        val finalFormat = if (switchedPngToJpeg) Bitmap.CompressFormat.JPEG else detectedFormat
                        val ext = when (finalFormat) {
                            Bitmap.CompressFormat.JPEG -> "jpg"
                            Bitmap.CompressFormat.PNG -> "png"
                            Bitmap.CompressFormat.WEBP,
                            Bitmap.CompressFormat.WEBP_LOSSY,
                            Bitmap.CompressFormat.WEBP_LOSSLESS -> "webp"
                        }

                        if (switchedPngToJpeg && !notifiedPngToJpeg) {
                            notifiedPngToJpeg = true
                            withContext(Dispatchers.Main) {
                                Toast.makeText(
                                    this@ImageCompressActivity,
                                    R.string.compress_exact_size_png_note,
                                    Toast.LENGTH_LONG
                                ).show()
                            }
                        }

                        val dest = resolveDestinationForFile(file)

                        // In Exact Size mode, skip inflating if source is already <= target and no resize/format change
                        if (useExactSize && exactTargetBytes != null && !resizeChecked &&
                            forceFormat == null && !switchedPngToJpeg &&
                            sourceLength in 1L..exactTargetBytes
                        ) {
                            results.add(
                                CompressionResult(
                                    name = file.name,
                                    originalSize = sourceLength,
                                    compressedSize = sourceLength,
                                    savedPercent = 0,
                                    note = getString(R.string.compress_already_under_target)
                                )
                            )
                            continue
                        }

                        val decodeMax = if (resizeW != null || resizeH != null) 4096 else 3072
                        val decodedBitmap = ToolImageDecoder.decodeBounded(
                            context = this@ImageCompressActivity,
                            pathOrUri = file.absolutePath,
                            maxDim = decodeMax,
                            matteWhiteForOpaque = (finalFormat == Bitmap.CompressFormat.JPEG)
                        ) ?: throw Exception(getString(R.string.tool_error_invalid_file))

                        // Scale bitmap if resize is checked
                        val finalBitmap = if (resizeChecked && (resizeW != null || resizeH != null)) {
                            val srcW = decodedBitmap.width.coerceAtLeast(1)
                            val srcH = decodedBitmap.height.coerceAtLeast(1)
                            val (newW, newH) = when {
                                resizeW != null && resizeH != null -> {
                                    if (lockAspect) {
                                        val ratio = minOf(resizeW.toFloat() / srcW, resizeH.toFloat() / srcH)
                                        Pair(
                                            (srcW * ratio).toInt().coerceAtLeast(1),
                                            (srcH * ratio).toInt().coerceAtLeast(1)
                                        )
                                    } else {
                                        Pair(resizeW, resizeH)
                                    }
                                }
                                resizeW != null -> {
                                    val ratio = resizeW.toFloat() / srcW
                                    Pair(resizeW, (srcH * ratio).toInt().coerceAtLeast(1))
                                }
                                else -> {
                                    val targetH = resizeH!!
                                    val ratio = targetH.toFloat() / srcH
                                    Pair((srcW * ratio).toInt().coerceAtLeast(1), targetH)
                                }
                            }
                            if (newW == srcW && newH == srcH) {
                                decodedBitmap
                            } else {
                                val scaled = Bitmap.createScaledBitmap(decodedBitmap, newW, newH, true)
                                if (scaled !== decodedBitmap) decodedBitmap.recycle()
                                scaled
                            }
                        } else {
                            decodedBitmap
                        }

                        val desiredName = "${file.nameWithoutExtension}$suffix.$ext"
                        val stagedOutFile = ToolFileStagingHelper.uniqueFile(workTempDir, desiredName)
                        var note: String? = null

                        try {
                            if (useExactSize && exactTargetBytes != null) {
                                val calcResult = TargetSizeCalculator.compressToTargetBytes(
                                    targetBytes = exactTargetBytes,
                                    allowDownscale = true
                                ) { scale, q ->
                                    val bmpToEncode = if (scale < 0.99f) {
                                        val sw = (finalBitmap.width * scale).toInt().coerceAtLeast(1)
                                        val sh = (finalBitmap.height * scale).toInt().coerceAtLeast(1)
                                        Bitmap.createScaledBitmap(finalBitmap, sw, sh, true)
                                    } else {
                                        finalBitmap
                                    }
                                    val baos = ByteArrayOutputStream()
                                    bmpToEncode.compress(finalFormat, q, baos)
                                    if (bmpToEncode !== finalBitmap) bmpToEncode.recycle()
                                    baos.toByteArray()
                                }
                                FileOutputStream(stagedOutFile).use { out ->
                                    out.write(calcResult.bytes)
                                }
                                if (!calcResult.metTarget) {
                                    note = getString(R.string.compress_exact_size_unreachable)
                                }
                            } else {
                                FileOutputStream(stagedOutFile).use { out ->
                                    finalBitmap.compress(finalFormat, quality, out)
                                }
                            }
                        } finally {
                            finalBitmap.recycle()
                        }

                        val compressedSize = stagedOutFile.length()
                        val publishResult = ToolFileStagingHelper.publishOutputFiles(
                            context = this@ImageCompressActivity,
                            producedFiles = listOf(stagedOutFile),
                            destination = dest
                        )
                        runCatching { stagedOutFile.delete() }

                        if (publishResult.fellBackToLocal && publishResult.remoteError != null) {
                            note = ToolPickerHelper.formatPublishMessage(this@ImageCompressActivity, publishResult)
                        }

                        val savedPercent = if (sourceLength > 0) {
                            ((1.0 - compressedSize.toDouble() / sourceLength) * 100).toInt()
                        } else 0

                        results.add(
                            CompressionResult(
                                name = file.name,
                                originalSize = sourceLength,
                                compressedSize = compressedSize,
                                savedPercent = savedPercent,
                                note = note
                            )
                        )
                    } catch (oom: OutOfMemoryError) {
                        results.add(
                            CompressionResult(
                                name = file.name,
                                originalSize = 0L,
                                compressedSize = 0L,
                                savedPercent = 0,
                                error = getString(R.string.compress_image_error, file.name, "Out of memory")
                            )
                        )
                    } catch (e: Exception) {
                        results.add(
                            CompressionResult(
                                name = file.name,
                                originalSize = 0L,
                                compressedSize = 0L,
                                savedPercent = 0,
                                error = getString(R.string.compress_image_error, file.name, e.message ?: "")
                            )
                        )
                    }
                }
            } finally {
                ToolFileStagingHelper.cleanupDir(workTempDir)
            }

            withContext(Dispatchers.Main) {
                progressDialog.dismiss()
                btnCompress.isEnabled = true
                showResultsDialog(results)
            }
        }
    }

    private fun resolveDestinationForFile(file: File): ToolOutputDestination {
        val netId = networkShareId
        if (!netId.isNullOrBlank()) {
            val share = resolveShareById(netId)
            val cleanNet = (networkPath ?: "").trimStart('/')
            val label = if (share != null) {
                if (cleanNet.isEmpty()) "${share.name}:/" else "${share.name}:/$cleanNet"
            } else {
                txtOutputPath.text?.toString().orEmpty()
            }
            return ToolOutputDestination.Network(
                shareId = netId,
                remotePath = networkPath ?: "",
                displayLabel = label
            )
        }
        val custom = customOutputDir
        if (custom != null) {
            return ToolOutputDestination.Local(custom.absolutePath, custom.absolutePath)
        }
        val isSaf = file is SafFile || SafTreeManager.isSaf(this, file.absolutePath)
        if (isSaf) {
            val parentPath = file.parent ?: file.absolutePath.substringBeforeLast('/')
            return ToolOutputDestination.Local(parentPath, parentPath)
        }
        val fallback = ToolFileStagingHelper.defaultOutputDirectory(this, file.absolutePath)
        return ToolOutputDestination.Local(fallback.absolutePath, fallback.absolutePath)
    }

    private fun showResultsDialog(results: List<CompressionResult>) {
        val dialogView = layoutInflater.inflate(
            if (isTv) R.layout.dialog_image_compress_results_tv
            else R.layout.dialog_image_compress_results,
            null
        )
        val layoutResultsView = dialogView.findViewById<LinearLayout>(R.id.layoutResults)
        val btnClose = dialogView.findViewById<View>(R.id.btnClose)

        val dialog = com.google.android.material.dialog.MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(dialogView)
            .setCancelable(true)
            .create()

        btnClose.setOnClickListener { dialog.dismiss() }

        if (isTv) {
            val scrollContainer = dialogView.findViewById<androidx.core.widget.NestedScrollView>(R.id.scrollContainer)
            scrollContainer?.setOnKeyListener { _, keyCode, event ->
                if (event.action == android.view.KeyEvent.ACTION_DOWN) {
                    val scrollAmount = (80 * resources.displayMetrics.density).toInt()
                    when (keyCode) {
                        android.view.KeyEvent.KEYCODE_DPAD_DOWN -> {
                            scrollContainer.smoothScrollBy(0, scrollAmount)
                            true
                        }
                        android.view.KeyEvent.KEYCODE_DPAD_UP -> {
                            if (scrollContainer.scrollY <= 0) false
                            else {
                                scrollContainer.smoothScrollBy(0, -scrollAmount)
                                true
                            }
                        }
                        else -> false
                    }
                } else false
            }
        }

        val primaryColor = if (isTv) getColor(R.color.tv_text_primary) else getColor(R.color.mobile_card_text_primary)
        val secondaryColor = if (isTv) getColor(R.color.tv_text_secondary) else getColor(R.color.mobile_card_text_secondary)
        val successColor = getColor(R.color.ufm_primary)
        val errorColor = ColorblindPalette.denied(this)

        var totalOriginal = 0L
        var totalCompressed = 0L
        var hasErrors = false

        for ((index, res) in results.withIndex()) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, 8, 0, 8)
            }

            val nameText = TextView(this).apply {
                text = res.name
                setTextColor(primaryColor)
                textSize = if (isTv) 16f else 14f
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
            }
            row.addView(nameText)

            val resultText = TextView(this).apply {
                textSize = if (isTv) 14f else 12f
                typeface = Typeface.DEFAULT_BOLD
                if (res.error != null) {
                    text = res.error
                    setTextColor(errorColor)
                } else {
                    text = if (res.savedPercent > 0) {
                        getString(
                            R.string.compress_image_result,
                            formatSize(res.originalSize),
                            formatSize(res.compressedSize),
                            res.savedPercent
                        )
                    } else {
                        "${formatSize(res.originalSize)} → ${formatSize(res.compressedSize)}"
                    }
                    setTextColor(successColor)
                }
            }
            row.addView(resultText)

            if (!res.note.isNullOrBlank()) {
                val noteText = TextView(this).apply {
                    text = res.note
                    setTextColor(secondaryColor)
                    textSize = if (isTv) 13f else 11f
                }
                row.addView(noteText)
            }

            layoutResultsView.addView(row)

            if (res.error == null) {
                totalOriginal += res.originalSize
                totalCompressed += res.compressedSize
            } else {
                hasErrors = true
            }

            if (index < results.size - 1) {
                val divider = View(this).apply {
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1)
                    setBackgroundColor(if (isTv) getColor(R.color.tv_divider) else 0x1A000000.toInt())
                }
                layoutResultsView.addView(divider)
            }
        }

        if (totalOriginal > 0) {
            val totalSavedPercent = ((1.0 - totalCompressed.toDouble() / totalOriginal) * 100).toInt()

            val divider = View(this).apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1)
                    .also { it.setMargins(0, 12, 0, 12) }
                setBackgroundColor(if (isTv) getColor(R.color.tv_divider) else 0x1A000000.toInt())
            }
            layoutResultsView.addView(divider)

            val totalText = TextView(this).apply {
                text = if (totalSavedPercent > 0) {
                    getString(
                        R.string.compress_image_total_saved,
                        formatSize(totalOriginal),
                        formatSize(totalCompressed),
                        totalSavedPercent
                    )
                } else {
                    "${formatSize(totalOriginal)} → ${formatSize(totalCompressed)}"
                }
                setTextColor(primaryColor)
                textSize = if (isTv) 18f else 16f
                typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
                setPadding(0, 8, 0, 8)
            }
            layoutResultsView.addView(totalText)
        }

        dialog.show()
        dialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))

        if (!hasErrors) {
            Toast.makeText(this, R.string.compress_image_complete, Toast.LENGTH_SHORT).show()
        } else {
            val firstError = results.firstOrNull { it.error != null }?.error ?: ""
            Toast.makeText(this, firstError, Toast.LENGTH_LONG).show()
        }
    }

    private fun detectFormat(file: File): Bitmap.CompressFormat {
        return when (file.extension.lowercase()) {
            "jpg", "jpeg" -> Bitmap.CompressFormat.JPEG
            "png" -> Bitmap.CompressFormat.PNG
            "webp" -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    Bitmap.CompressFormat.WEBP_LOSSY
                } else {
                    @Suppress("DEPRECATION")
                    Bitmap.CompressFormat.WEBP
                }
            }
            else -> Bitmap.CompressFormat.JPEG
        }
    }

    private fun formatSize(bytes: Long): String {
        return when {
            bytes < 1024L -> "$bytes B"
            bytes < 1024L * 1024L -> "${bytes / 1024L} KB"
            else -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
        }
    }

    /** Resolves a share ID across NetworkShareRepository, PairingManager (TV), and OnlineStorageRepository. */
    private fun resolveShareById(id: String): NetworkShare? {
        return ToolFileStagingHelper.resolveShareById(this, id)?.first
    }
}
