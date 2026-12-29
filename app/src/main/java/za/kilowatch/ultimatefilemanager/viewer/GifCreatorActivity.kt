package za.kilowatch.ultimatefilemanager.viewer

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Matrix
import android.media.ExifInterface
import android.os.Bundle
import android.text.format.Formatter
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import com.squareup.gifencoder.GifEncoder
import com.squareup.gifencoder.ImageOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.settings.ColorblindPalette
import za.kilowatch.ultimatefilemanager.network.NetworkBrowserActivity
import za.kilowatch.ultimatefilemanager.settings.LocaleHelper
import za.kilowatch.ultimatefilemanager.storage.FileBrowserActivity
import za.kilowatch.ultimatefilemanager.storage.StorageBrowserActivity
import za.kilowatch.ultimatefilemanager.tools.common.ToolFileStagingHelper
import za.kilowatch.ultimatefilemanager.tools.common.ToolImageDecoder
import za.kilowatch.ultimatefilemanager.tools.common.ToolOutputDestination
import za.kilowatch.ultimatefilemanager.util.DeviceUtils
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit

class GifCreatorActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_FILE_PATHS = "extra_file_paths"
        const val EXTRA_NETWORK_SHARE_ID = "extra_network_share_id"
        const val EXTRA_NETWORK_PATH = "extra_network_path"
        const val EXTRA_SOURCE_SHARE_ID = "extra_source_share_id"
    }

    private var isTv = false
    private var sourcePaths = mutableListOf<String>()

    private var pickerTempDir: File? = null

    override fun onDestroy() {
        za.kilowatch.ultimatefilemanager.tools.common.ToolFileStagingHelper.cleanupDir(pickerTempDir)
        super.onDestroy()
    }

    private val addGifImagesLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val picked = if (result.resultCode == RESULT_OK) {
            za.kilowatch.ultimatefilemanager.tools.common.ToolPickerHelper.extractPickedPaths(result.data)
        } else {
            emptyList()
        }
        if (picked.isNotEmpty()) {
            lifecycleScope.launch(Dispatchers.IO) {
                val tempDir = za.kilowatch.ultimatefilemanager.tools.common.ToolFileStagingHelper.createSessionTempDir(this@GifCreatorActivity, "gif")
                pickerTempDir = tempDir
                val staged = picked.mapNotNull { path ->
                    za.kilowatch.ultimatefilemanager.tools.common.ToolFileStagingHelper.stageToLocalFile(this@GifCreatorActivity, path, tempDir)?.localFile?.absolutePath
                }
                withContext(Dispatchers.Main) {
                    if (staged.isNotEmpty()) {
                        sourcePaths.addAll(staged)
                        if (outputDir == null) {
                            outputDir = za.kilowatch.ultimatefilemanager.tools.common.ToolFileStagingHelper.defaultOutputDirectory(this@GifCreatorActivity, picked.firstOrNull())
                            txtOutputPath.text = outputDir?.absolutePath ?: ""
                        }
                        txtSubtitle.text = getString(R.string.gif_creator_subtitle, sourcePaths.size)
                        setupFrameList()
                    } else if (sourcePaths.isEmpty()) {
                        finish()
                    }
                }
            }
        } else if (sourcePaths.isEmpty()) {
            finish()
        }
    }
    private var outputDir: File? = null

    private var networkShareId: String? = null
    private var networkPath: String? = null
    private var sourceShareId: String? = null

    private lateinit var recyclerFrames: RecyclerView
    private lateinit var frameAdapter: GifFrameAdapter
    private var itemTouchHelper: ItemTouchHelper? = null
    private lateinit var btnAddImages: View
    private lateinit var seekSlideInterval: SeekBar
    private lateinit var txtSlideIntervalValue: TextView
    private lateinit var chkResize: MaterialSwitch
    private lateinit var layoutResizeFields: View
    private lateinit var editWidth: EditText
    private lateinit var editHeight: EditText
    private lateinit var txtOutputPath: TextView
    private lateinit var btnChangeOutput: View
    private lateinit var btnCreateGif: View
    private lateinit var txtSubtitle: TextView

    private val folderPickerLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK && result.data != null) {
            val selectedLocalPath = result.data?.getStringExtra(FileBrowserActivity.RESULT_SELECTED_LOCAL_PATH)
                ?: result.data?.getStringExtra(FileBrowserActivity.RESULT_SELECTED_PATH)
            val selectedShareIdStr = result.data?.getStringExtra(StorageBrowserActivity.RESULT_SELECTED_SHARE_ID)
                ?: result.data?.getStringExtra(NetworkBrowserActivity.RESULT_SELECTED_SHARE_ID)
            val selectedNetPath = result.data?.getStringExtra(StorageBrowserActivity.RESULT_SELECTED_NET_PATH)
                ?: result.data?.getStringExtra(NetworkBrowserActivity.RESULT_SELECTED_NET_PATH)

            if (!selectedShareIdStr.isNullOrBlank() && selectedNetPath != null) {
                networkShareId = selectedShareIdStr
                networkPath = selectedNetPath
                txtOutputPath.text = "$selectedNetPath (Network)"
            } else if (selectedLocalPath != null) {
                outputDir = File(selectedLocalPath)
                networkShareId = null
                networkPath = null
                txtOutputPath.text = outputDir?.absolutePath
            }
        }
    }

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(LocaleHelper.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        za.kilowatch.ultimatefilemanager.settings.ThemeHelper.applyTheme(this)
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        isTv = DeviceUtils.isTvDevice(this)

        if (isTv) {
            setContentView(R.layout.activity_gif_creator_tv)
        } else {
            setContentView(R.layout.activity_gif_creator)
        }

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main)) { v, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom)
            insets
        }

        readIntentExtras()
        bindViews()
        setupFrameList()
        setupListeners()
        if (sourcePaths.isEmpty()) {
            addGifImagesLauncher.launch(
                za.kilowatch.ultimatefilemanager.tools.common.ToolPickerHelper.buildFilePickerIntent(
                    this,
                    FileViewerRouter.IMAGE_EXTENSIONS,
                    multiSelect = true
                )
            )
        }
    }

    private fun readIntentExtras() {
        val paths = intent.getStringArrayListExtra(EXTRA_FILE_PATHS)
        if (paths != null) {
            sourcePaths = paths.filter { path ->
                val ext = File(path).extension.lowercase()
                ext in FileViewerRouter.IMAGE_EXTENSIONS
            }.toMutableList()
        }

        networkShareId = intent.getStringExtra(EXTRA_NETWORK_SHARE_ID)?.takeIf { it.isNotBlank() }
        networkPath = intent.getStringExtra(EXTRA_NETWORK_PATH)
        sourceShareId = intent.getStringExtra(EXTRA_SOURCE_SHARE_ID)?.takeIf { it.isNotBlank() }

        if (sourcePaths.isNotEmpty()) {
            val firstPath = sourcePaths.first()
            val isSaf = za.kilowatch.ultimatefilemanager.storage.SafTreeManager.isSafPath(firstPath) ||
                        za.kilowatch.ultimatefilemanager.storage.SafTreeManager.hasTreePermissionForPath(this, firstPath)
            outputDir = if (isSaf) {
                val parent = za.kilowatch.ultimatefilemanager.storage.SafTreeManager.normalizePath(firstPath).substringBeforeLast('/', "")
                za.kilowatch.ultimatefilemanager.storage.SafFile(parent, isDir = true)
            } else {
                File(firstPath).parentFile
            }
        }
    }

    private fun bindViews() {
        findViewById<View>(R.id.btnBack).setOnClickListener { finish() }

        txtSubtitle = findViewById(R.id.txtSubtitle)
        txtSubtitle.text = getString(R.string.gif_creator_subtitle, sourcePaths.size)

        recyclerFrames = findViewById(R.id.recyclerFrames)
        btnAddImages = findViewById(R.id.btnAddImages)
        seekSlideInterval = findViewById(R.id.seekSlideInterval)
        txtSlideIntervalValue = findViewById(R.id.txtSlideIntervalValue)
        chkResize = findViewById(R.id.chkResize)
        layoutResizeFields = findViewById(R.id.layoutResizeFields)
        editWidth = findViewById(R.id.editWidth)
        editHeight = findViewById(R.id.editHeight)
        txtOutputPath = findViewById(R.id.txtOutputPath)
        btnChangeOutput = findViewById(R.id.btnChangeOutput)
        btnCreateGif = findViewById(R.id.btnCreateGif)

        if (!networkShareId.isNullOrBlank() && networkPath != null) {
            txtOutputPath.text = "$networkPath (Network)"
        } else {
            txtOutputPath.text = outputDir?.absolutePath ?: ""
        }

        if (isTv) {
            val yellowColor = ColorblindPalette.focusFill(this)
            val normalColor = getColor(R.color.tv_text_primary)
            btnCreateGif.setOnFocusChangeListener { _, hasFocus ->
                (btnCreateGif as? Button)?.setTextColor(if (hasFocus) ColorblindPalette.focusFillText(this) else normalColor)
            }
            btnChangeOutput.setOnFocusChangeListener { _, hasFocus ->
                (btnChangeOutput as? Button)?.setTextColor(if (hasFocus) yellowColor else normalColor)
            }
        }
    }

    private fun setupFrameList() {
        frameAdapter = GifFrameAdapter(sourcePaths, isTv)
        if (recyclerFrames.layoutManager == null) {
            recyclerFrames.layoutManager = LinearLayoutManager(this)
        }
        recyclerFrames.adapter = frameAdapter

        itemTouchHelper?.attachToRecyclerView(null)
        val callback = GifItemTouchHelperCallback(frameAdapter)
        itemTouchHelper = ItemTouchHelper(callback).also {
            it.attachToRecyclerView(recyclerFrames)
        }
    }

    private fun setupListeners() {
        txtSlideIntervalValue.text = getString(R.string.gif_creator_slide_interval_value, 1.0f)
        seekSlideInterval.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                val seconds = 0.5f + (progress * 0.5f)
                txtSlideIntervalValue.text = getString(R.string.gif_creator_slide_interval_value, seconds)
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })

        chkResize.setOnCheckedChangeListener { _, isChecked ->
            layoutResizeFields.visibility = if (isChecked) View.VISIBLE else View.GONE
        }
        findViewById<View?>(R.id.rowResize)?.setOnClickListener {
            chkResize.isChecked = !chkResize.isChecked
        }

        btnAddImages.setOnClickListener {
            addGifImagesLauncher.launch(
                za.kilowatch.ultimatefilemanager.tools.common.ToolPickerHelper.buildFilePickerIntent(
                    this,
                    FileViewerRouter.IMAGE_EXTENSIONS,
                    multiSelect = true
                )
            )
        }

        btnChangeOutput.setOnClickListener { pickOutputFolder() }

        btnCreateGif.setOnClickListener {
            if (sourcePaths.size < 2) {
                Toast.makeText(this, R.string.gif_creator_no_images, Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            startEncoding()
        }
    }

    private fun pickOutputFolder() {
        val intent = Intent(this, StorageBrowserActivity::class.java).apply {
            putExtra(FileBrowserActivity.EXTRA_GIF_CREATOR_DEST_PICKER, true)
        }
        folderPickerLauncher.launch(intent)
    }

    private fun startEncoding() {
        val frames = frameAdapter.getFramePaths()
        if (frames.size < 2) {
            Toast.makeText(this, R.string.gif_creator_no_images, Toast.LENGTH_SHORT).show()
            return
        }

        val intervalSec = 0.5f + (seekSlideInterval.progress * 0.5f)
        val delayMs = (intervalSec * 1000f).toLong()

        val isResize = chkResize.isChecked
        val userReqW = editWidth.text.toString().toIntOrNull() ?: 800
        val userReqH = editHeight.text.toString().toIntOrNull() ?: 600

        val dialogView = layoutInflater.inflate(
            if (isTv) R.layout.dialog_gif_creator_progress_tv else R.layout.dialog_gif_creator_progress,
            null
        )
        val progressBar = dialogView.findViewById<ProgressBar>(R.id.progressBar)
        val txtSubtitle = dialogView.findViewById<TextView>(R.id.txtProgressSubtitle)

        val progressDialog = MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(dialogView)
            .setCancelable(false)
            .create()

        progressDialog.show()
        progressDialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))
        progressBar.max = frames.size

        lifecycleScope.launch(Dispatchers.IO) {
            var tempOutputFile: File? = null
            try {
                val fileName = "Animated_${System.currentTimeMillis()}.gif"
                val tempFile = File(cacheDir, fileName)
                tempOutputFile = tempFile

                // Calculate target width and height supporting original resolution up to 1920px (1080p)
                val (rawW, rawH) = getImageDimensions(frames.first())
                val maxOriginalDimension = 1920
                val (width, height) = if (isResize) {
                    userReqW.coerceAtLeast(1) to userReqH.coerceAtLeast(1)
                } else {
                    if (rawW > maxOriginalDimension || rawH > maxOriginalDimension) {
                        if (rawW >= rawH) {
                            maxOriginalDimension to ((rawH.toDouble() / rawW.toDouble()) * maxOriginalDimension).toInt().coerceAtLeast(1)
                        } else {
                            ((rawW.toDouble() / rawH.toDouble()) * maxOriginalDimension).toInt().coerceAtLeast(1) to maxOriginalDimension
                        }
                    } else {
                        rawW to rawH
                    }
                }

                // For high-resolution frames, use UniformQuantizer to eliminate MedianCut memory overhead
                val quantizer: com.squareup.gifencoder.ColorQuantizer = if (width > 1000 || height > 1000) {
                    com.squareup.gifencoder.UniformQuantizer.INSTANCE
                } else {
                    com.squareup.gifencoder.MedianCutQuantizer.INSTANCE
                }

                val imageOptions = ImageOptions()
                    .setDelay(delayMs, TimeUnit.MILLISECONDS)
                    .setColorQuantizer(quantizer)

                FileOutputStream(tempFile).use { fos ->
                    val encoder = GifEncoder(fos, width, height, 0) // 0 = infinite loop

                    for ((index, framePath) in frames.withIndex()) {
                        withContext(Dispatchers.Main) {
                            progressBar.progress = index + 1
                            txtSubtitle.text = getString(R.string.gif_creator_progress, index + 1, frames.size)
                        }

                        val bitmap = decodeBitmap(framePath, width, height)
                        val rgbArray = convertBitmapToRgbArray(bitmap, width, height)
                        bitmap.recycle()

                        encoder.addImage(rgbArray, width, imageOptions)
                        System.gc()
                    }

                    encoder.finishEncoding()
                }

                val encodedFileSize = tempFile.length()

                // Output handling (Local, SAF, or Network)
                val netShareId = networkShareId
                val netPath = networkPath
                if (!netShareId.isNullOrBlank() && netPath != null) {
                    val publishResult = try {
                        uploadGifFile(tempFile, netShareId, netPath)
                    } finally {
                        if (tempFile.exists()) tempFile.delete()
                    }
                    withContext(Dispatchers.Main) {
                        if (!isFinishing && !isDestroyed) {
                            progressDialog.dismiss()
                            if (publishResult.fellBackToLocal && publishResult.savedLocations.isNotEmpty()) {
                                Toast.makeText(
                                    this@GifCreatorActivity,
                                    publishResult.remoteError ?: getString(R.string.tool_error_upload_failed),
                                    Toast.LENGTH_LONG
                                ).show()
                                showResultsDialog(File(publishResult.savedLocations.first()), frames.size, intervalSec)
                            } else {
                                val remoteLocation = publishResult.savedLocations.firstOrNull()
                                    ?: "${netPath.trimEnd('/')}/$fileName"
                                showResultsDialog(
                                    resultFile = File(fileName),
                                    frameCount = frames.size,
                                    intervalSec = intervalSec,
                                    displayPathOverride = remoteLocation,
                                    fileSizeOverride = encodedFileSize,
                                    canViewLocal = false
                                )
                            }
                        }
                    }
                } else {
                    val finalFile: File = try {
                        val destDir = outputDir ?: cacheDir
                        val isDestSaf = destDir is za.kilowatch.ultimatefilemanager.storage.SafFile ||
                                        za.kilowatch.ultimatefilemanager.storage.SafTreeManager.isSafPath(destDir.absolutePath) ||
                                        za.kilowatch.ultimatefilemanager.storage.SafTreeManager.hasTreePermissionForPath(this@GifCreatorActivity, destDir.absolutePath)
                        if (isDestSaf) {
                            val targetFile = za.kilowatch.ultimatefilemanager.storage.SafFile(
                                za.kilowatch.ultimatefilemanager.storage.SafTreeManager.getSafChildPath(destDir.absolutePath, fileName)
                            )
                            za.kilowatch.ultimatefilemanager.util.TransferConflictHelper.copyLocalToLocalAtomic(
                                tempFile,
                                targetFile,
                                za.kilowatch.ultimatefilemanager.util.TransferConflictHelper.ConflictAction.OVERWRITE
                            )
                            targetFile
                        } else {
                            if (!destDir.exists()) destDir.mkdirs()
                            val targetFile = File(destDir, fileName)
                            tempFile.copyTo(targetFile, overwrite = true)
                            try { za.kilowatch.ultimatefilemanager.UfmApplication.indexingRepository.notifyFileCreatedOrModified(targetFile) } catch (_: Exception) {}
                            targetFile
                        }
                    } finally {
                        if (tempFile.exists()) tempFile.delete()
                    }

                    withContext(Dispatchers.Main) {
                        if (!isFinishing && !isDestroyed) {
                            progressDialog.dismiss()
                            showResultsDialog(finalFile, frames.size, intervalSec)
                        }
                    }
                }
            } catch (e: Throwable) {
                runCatching { tempOutputFile?.let { if (it.exists()) it.delete() } }
                System.gc()
                withContext(Dispatchers.Main) {
                    if (!isFinishing && !isDestroyed) {
                        progressDialog.dismiss()
                        val errorMsg = if (e is OutOfMemoryError) {
                            getString(R.string.gif_creator_oom_error)
                        } else {
                            getString(R.string.gif_creator_error, e.localizedMessage ?: e.message)
                        }
                        Toast.makeText(this@GifCreatorActivity, errorMsg, Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
    }

    private fun getImageDimensions(path: String): Pair<Int, Int> {
        return try {
            val isSaf = za.kilowatch.ultimatefilemanager.storage.SafTreeManager.isSafPath(path) ||
                        za.kilowatch.ultimatefilemanager.storage.SafTreeManager.hasTreePermissionForPath(this, path)
            val ext = path.substringAfterLast('.', "").lowercase()
            if (DngDecodeHelper.isRawExtension(ext)) {
                val safUri = if (isSaf) za.kilowatch.ultimatefilemanager.storage.SafTreeManager.getDocumentUriForPath(this, path) else null
                DngDecodeHelper.readDimensions(this, if (isSaf) null else File(path), safUri)?.let { return it }
            }
            ToolImageDecoder.decodeDimensions(this, path) ?: (800 to 600)
        } catch (_: Exception) {
            800 to 600
        }
    }

    private fun decodeBitmap(path: String, reqWidth: Int, reqHeight: Int): Bitmap {
        val maxDim = maxOf(reqWidth, reqHeight).coerceIn(256, 2048)
        var bitmap = ToolImageDecoder.decodeBounded(
            context = this,
            pathOrUri = path,
            maxDim = maxDim,
            matteWhiteForOpaque = true
        ) ?: throw IllegalStateException("Cannot decode image: $path")

        if (bitmap.width != reqWidth || bitmap.height != reqHeight) {
            val scaled = Bitmap.createScaledBitmap(bitmap, reqWidth, reqHeight, true)
            if (scaled != bitmap) {
                bitmap.recycle()
                bitmap = scaled
            }
        }

        return bitmap
    }

    private fun calculateInSampleSize(options: BitmapFactory.Options, reqWidth: Int, reqHeight: Int): Int {
        val (height: Int, width: Int) = options.run { outHeight to outWidth }
        var inSampleSize = 1
        if (height > reqHeight || width > reqWidth) {
            val heightRatio = Math.round(height.toFloat() / reqHeight.toFloat())
            val widthRatio = Math.round(width.toFloat() / reqWidth.toFloat())
            inSampleSize = if (heightRatio > widthRatio) heightRatio else widthRatio
        }
        return inSampleSize.coerceAtLeast(1)
    }

    private fun getExifOrientation(path: String): Int {
        return try {
            val isSaf = za.kilowatch.ultimatefilemanager.storage.SafTreeManager.isSafPath(path) ||
                        za.kilowatch.ultimatefilemanager.storage.SafTreeManager.hasTreePermissionForPath(this, path)
            val exif = if (isSaf) {
                za.kilowatch.ultimatefilemanager.storage.SafTreeManager.openInputStream(this, path)?.use { inStream ->
                    ExifInterface(inStream)
                } ?: return 0
            } else {
                ExifInterface(path)
            }
            when (exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90
                ExifInterface.ORIENTATION_ROTATE_180 -> 180
                ExifInterface.ORIENTATION_ROTATE_270 -> 270
                else -> 0
            }
        } catch (e: Exception) {
            0
        }
    }

    private fun convertBitmapToRgbArray(bitmap: Bitmap, width: Int, height: Int): IntArray {
        val pixels = IntArray(width * height)
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height)

        val rgb = IntArray(pixels.size)
        for (i in pixels.indices) {
            val color = pixels[i]
            val r = (color shr 16) and 0xFF
            val g = (color shr 8) and 0xFF
            val b = color and 0xFF
            rgb[i] = (r shl 16) or (g shl 8) or b
        }
        return rgb
    }

    private suspend fun uploadGifFile(
        localFile: File,
        shareId: String,
        remotePath: String
    ): ToolFileStagingHelper.PublishResult {
        val displayLabel = if (remotePath.isBlank()) "/" else remotePath
        val destination = ToolOutputDestination.Network(
            shareId = shareId,
            remotePath = remotePath,
            displayLabel = displayLabel
        )
        return ToolFileStagingHelper.publishOutputFiles(
            this,
            listOf(localFile),
            destination
        )
    }

    private fun showResultsDialog(
        resultFile: File,
        frameCount: Int,
        intervalSec: Float,
        displayPathOverride: String? = null,
        fileSizeOverride: Long? = null,
        canViewLocal: Boolean = true
    ) {
        val dialogView = layoutInflater.inflate(
            if (isTv) R.layout.dialog_gif_creator_results_tv else R.layout.dialog_gif_creator_results,
            null
        )

        val txtDetail = dialogView.findViewById<TextView>(R.id.txtResultsDetail)
        val btnClose = dialogView.findViewById<View>(R.id.btnClose)
        val btnViewGif = dialogView.findViewById<View>(R.id.btnViewGif)

        val fileLen = fileSizeOverride ?: run {
            val isSaf = resultFile is za.kilowatch.ultimatefilemanager.storage.SafFile ||
                        za.kilowatch.ultimatefilemanager.storage.SafTreeManager.isSafPath(resultFile.absolutePath) ||
                        za.kilowatch.ultimatefilemanager.storage.SafTreeManager.hasTreePermissionForPath(this, resultFile.absolutePath)
            if (isSaf) za.kilowatch.ultimatefilemanager.storage.SafTreeManager.getFileSize(this, resultFile.absolutePath) else resultFile.length()
        }
        val formattedSize = Formatter.formatShortFileSize(this, fileLen)
        val shownPath = displayPathOverride ?: resultFile.absolutePath
        txtDetail.text = "${resultFile.name} · $frameCount frames · ${String.format("%.1fs", intervalSec)}\n\n$shownPath ($formattedSize)"

        val dialog = MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(dialogView)
            .create()

        btnClose.setOnClickListener {
            dialog.dismiss()
            finish()
        }

        if (canViewLocal) {
            btnViewGif.setOnClickListener {
                dialog.dismiss()
                val intent = Intent(this, ImageViewerActivity::class.java).apply {
                    putExtra(FileViewerRouter.EXTRA_FILE_PATH, resultFile.absolutePath)
                }
                startActivity(intent)
                finish()
            }
        } else {
            btnViewGif.visibility = View.GONE
        }

        dialog.show()
        dialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))
    }
}
