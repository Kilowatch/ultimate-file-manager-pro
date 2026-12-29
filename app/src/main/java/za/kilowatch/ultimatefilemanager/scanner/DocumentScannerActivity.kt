package za.kilowatch.ultimatefilemanager.scanner

import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.textfield.TextInputEditText
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import za.kilowatch.ultimatefilemanager.network.DropboxShareClient
import za.kilowatch.ultimatefilemanager.network.FtpShareClient
import za.kilowatch.ultimatefilemanager.network.GoogleDriveShareClient
import za.kilowatch.ultimatefilemanager.network.NetworkShareRepository
import za.kilowatch.ultimatefilemanager.network.OnedriveShareClient
import za.kilowatch.ultimatefilemanager.network.OnlineStorageRepository
import za.kilowatch.ultimatefilemanager.network.RCloneShareClient
import za.kilowatch.ultimatefilemanager.network.S3ShareClient
import za.kilowatch.ultimatefilemanager.network.NfsShareClient
import za.kilowatch.ultimatefilemanager.network.SmbShareClient
import za.kilowatch.ultimatefilemanager.network.ShareType
import za.kilowatch.ultimatefilemanager.network.SshShareClient
import za.kilowatch.ultimatefilemanager.network.TvShareClient
import za.kilowatch.ultimatefilemanager.network.WebDavShareClient
import za.kilowatch.ultimatefilemanager.tools.common.ToolFileStagingHelper
import za.kilowatch.ultimatefilemanager.tools.common.ToolOutputDestination
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.settings.LocaleHelper
import za.kilowatch.ultimatefilemanager.settings.ThemeHelper
import za.kilowatch.ultimatefilemanager.storage.FileBrowserActivity
import za.kilowatch.ultimatefilemanager.storage.StorageBrowserActivity
import za.kilowatch.ultimatefilemanager.util.DeviceUtils
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class DocumentScannerActivity : AppCompatActivity() {

    private lateinit var txtSubtitle: TextView
    private lateinit var layoutEmptyContainer: View
    private lateinit var pagesRecycler: RecyclerView
    private lateinit var btnScanPage: com.google.android.material.button.MaterialButton
    private lateinit var btnSave: com.google.android.material.button.MaterialButton

    private val scannedBitmaps = mutableListOf<Bitmap>()
    private var selectedFolderPath: String? = null
    private var selectedNetShareId: String? = null
    private var selectedNetPath: String? = null
    private var pendingFormat: String? = null
    private var pendingFileName: String? = null
    private var pagesAdapter: PagesAdapter? = null
    private var cameraPhotoUri: Uri? = null
    private var cameraPhotoFile: File? = null

    private val cameraLauncher = registerForActivityResult(
        ActivityResultContracts.TakePicture()
    ) { success ->
        if (success) {
            val uri = cameraPhotoUri
            if (uri != null) {
                loadBitmapsFromUris(listOf(uri), isCamera = true)
            }
        }
    }

    private val galleryLauncher = registerForActivityResult(
        ActivityResultContracts.GetMultipleContents()
    ) { uris ->
        if (!uris.isNullOrEmpty()) {
            loadBitmapsFromUris(uris)
        }
    }

    private val folderPickerLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            val data = result.data
            val localPath = data?.getStringExtra(FileBrowserActivity.RESULT_SELECTED_LOCAL_PATH)
            val netShareId = data?.getStringExtra(za.kilowatch.ultimatefilemanager.network.NetworkBrowserActivity.RESULT_SELECTED_SHARE_ID)
            val netPath = data?.getStringExtra(za.kilowatch.ultimatefilemanager.network.NetworkBrowserActivity.RESULT_SELECTED_NET_PATH)
            if (localPath != null) {
                selectedFolderPath = localPath
                selectedNetShareId = null
                selectedNetPath = null
            } else if (netShareId != null) {
                selectedNetShareId = netShareId
                selectedNetPath = netPath ?: ""
                selectedFolderPath = null
            }
        }
        if (pendingFormat != null && pendingFileName != null) {
            showSaveDialog(pendingFormat!!, pendingFileName!!)
        }
    }

    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(LocaleHelper.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeHelper.applyTheme(this)
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        if (DeviceUtils.isTvDevice(this)) {
            Toast.makeText(this, R.string.scanner_tv_not_supported, Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        setContentView(R.layout.activity_document_scanner)

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main)) { v, insets ->
            val sb = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(sb.left, sb.top, sb.right, sb.bottom)
            insets
        }

        txtSubtitle = findViewById(R.id.txtSubtitle)
        layoutEmptyContainer = findViewById(R.id.layoutEmptyContainer)
        pagesRecycler = findViewById(R.id.pagesRecycler)
        btnScanPage = findViewById(R.id.btnScanPage)
        btnSave = findViewById(R.id.btnSave)

        pagesRecycler.layoutManager = LinearLayoutManager(this)
        pagesAdapter = PagesAdapter(scannedBitmaps) { index ->
            if (index in scannedBitmaps.indices) {
                scannedBitmaps.removeAt(index)
                updatePagesUi()
            }
        }
        pagesRecycler.adapter = pagesAdapter

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (scannedBitmaps.isNotEmpty()) {
                    za.kilowatch.ultimatefilemanager.ui.UfmDialogHelper.showUnsavedChanges(
                        context = this@DocumentScannerActivity,
                        onSave = { onSavePressed() },
                        onDiscard = { finish() }
                    )
                } else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        })

        findViewById<View>(R.id.btnBack).setOnClickListener {
            onBackPressedDispatcher.onBackPressed()
        }
        btnScanPage.setOnClickListener { showCaptureChoice() }
        btnSave.setOnClickListener { onSavePressed() }

        selectedFolderPath = getDefaultScansDir()
        updatePagesUi()
    }

    private fun showCaptureChoice() {
        val dialogView = layoutInflater.inflate(R.layout.dialog_scanner_source, null)
        val dialog = MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(dialogView)
            .create()
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        dialogView.findViewById<View>(R.id.btnCamera).setOnClickListener {
            dialog.dismiss()
            launchCamera()
        }
        dialogView.findViewById<View>(R.id.btnGallery).setOnClickListener {
            dialog.dismiss()
            launchGallery()
        }
        dialogView.findViewById<View>(R.id.btnCancelSource)?.setOnClickListener {
            dialog.dismiss()
        }
        dialog.show()
    }

    private fun launchCamera() {
        val photoFile = createTempPhotoFile()
        cameraPhotoFile = photoFile
        val uri = FileProvider.getUriForFile(
            this,
            "${packageName}.fileprovider",
            photoFile
        )
        cameraPhotoUri = uri
        try {
            cameraLauncher.launch(uri)
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(this, R.string.scanner_camera_not_found, Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            Toast.makeText(this, R.string.scanner_camera_not_found, Toast.LENGTH_SHORT).show()
        }
    }

    private fun launchGallery() {
        try {
            galleryLauncher.launch("image/*")
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(this, R.string.scanner_save_error, Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            // Non-fatal
        }
    }

    private fun createTempPhotoFile(): File {
        val timeStamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val dir = File(cacheDir, "scanner_temp")
        if (!dir.exists()) dir.mkdirs()
        return File(dir, "IMG_${timeStamp}.jpg")
    }

    private fun getDefaultScansDir(): String {
        val hasAllFilesAccess = android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.R ||
                android.os.Environment.isExternalStorageManager()
        if (hasAllFilesAccess) {
            val dir = File(
                android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOCUMENTS),
                "UFM/Scans"
            )
            try {
                if (dir.exists() || dir.mkdirs()) {
                    return dir.absolutePath
                }
            } catch (_: Exception) {}
        }
        val appDir = File(getExternalFilesDir(android.os.Environment.DIRECTORY_DOCUMENTS) ?: filesDir, "Scans")
        if (!appDir.exists()) appDir.mkdirs()
        return appDir.absolutePath
    }

    private fun loadBitmapsFromUris(uris: List<Uri>, isCamera: Boolean = false) {
        if (uris.isEmpty()) return

        val progressView = layoutInflater.inflate(R.layout.dialog_scanner_progress, null)
        val tvTitle = progressView.findViewById<TextView>(R.id.txtProgressTitle)
        val tvMessage = progressView.findViewById<TextView>(R.id.txtProgressMessage)
        val imgIcon = progressView.findViewById<ImageView>(R.id.imgProgressIcon)

        tvTitle?.setText(R.string.scanner_importing_title)
        tvMessage?.setText(R.string.scanner_importing_message)
        imgIcon?.setImageResource(R.drawable.ic_file_image)

        val progressDialog = MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(progressView)
            .setCancelable(false)
            .create()
        progressDialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        progressDialog.show()

        lifecycleScope.launch(Dispatchers.IO) {
            val loadedBitmaps = mutableListOf<Bitmap>()
            var failedCount = 0

            for (uri in uris) {
                val bmp = decodeSampledBitmapFromUri(uri)
                if (bmp != null) {
                    loadedBitmaps.add(bmp)
                } else {
                    failedCount++
                }
            }

            if (isCamera) {
                try {
                    cameraPhotoFile?.let { if (it.exists()) it.delete() }
                    cameraPhotoFile = null
                } catch (_: Exception) {}
            }

            withContext(Dispatchers.Main) {
                if (!isFinishing && !isDestroyed && progressDialog.isShowing) {
                    progressDialog.dismiss()
                }
                if (loadedBitmaps.isNotEmpty()) {
                    scannedBitmaps.addAll(loadedBitmaps)
                    updatePagesUi()
                    pagesRecycler.scrollToPosition(scannedBitmaps.size - 1)
                }
                if (failedCount > 0) {
                    Toast.makeText(
                        this@DocumentScannerActivity,
                        getString(R.string.scanner_import_partial_error, failedCount),
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }
    }

    private fun decodeSampledBitmapFromUri(uri: Uri, maxDim: Int = 2048): Bitmap? {
        return try {
            val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, boundsOpts)
            }
            val rawWidth = boundsOpts.outWidth
            val rawHeight = boundsOpts.outHeight
            if (rawWidth <= 0 || rawHeight <= 0) return null

            var inSampleSize = 1
            while (rawWidth / inSampleSize > maxDim || rawHeight / inSampleSize > maxDim) {
                inSampleSize *= 2
            }

            val decodeOpts = BitmapFactory.Options().apply {
                this.inSampleSize = inSampleSize
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            var bitmap = contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, decodeOpts)
            } ?: return null

            val rotation = readExifRotation(uri)
            if (rotation != 0) {
                val matrix = Matrix().apply { postRotate(rotation.toFloat()) }
                val rotated = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
                if (rotated != bitmap) {
                    bitmap.recycle()
                    bitmap = rotated
                }
            }
            bitmap
        } catch (_: Exception) {
            null
        }
    }

    private fun readExifRotation(uri: Uri): Int {
        return try {
            val inputStream = contentResolver.openInputStream(uri) ?: return 0
            val exif = ExifInterface(inputStream)
            inputStream.close()
            when (exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                ExifInterface.ORIENTATION_ROTATE_90  -> 90
                ExifInterface.ORIENTATION_ROTATE_180 -> 180
                ExifInterface.ORIENTATION_ROTATE_270 -> 270
                else                                 -> 0
            }
        } catch (e: Exception) {
            0
        }
    }

    private fun updatePagesUi() {
        val count = scannedBitmaps.size
        txtSubtitle.text = getString(R.string.scanner_pages, count)
        if (count == 0) {
            layoutEmptyContainer.visibility = View.VISIBLE
            pagesRecycler.visibility = View.GONE
            btnSave.visibility = View.GONE
        } else {
            layoutEmptyContainer.visibility = View.GONE
            pagesRecycler.visibility = View.VISIBLE
            btnSave.visibility = View.VISIBLE
            btnSave.isEnabled = true
            btnSave.alpha = 1.0f
            pagesAdapter?.notifyDataSetChanged()
        }
    }

    private fun onSavePressed() {
        if (scannedBitmaps.isEmpty()) {
            Toast.makeText(this, R.string.scanner_no_pages, Toast.LENGTH_SHORT).show()
            return
        }
        val defaultName = getString(R.string.scanner_default_filename) + "_" +
            SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        pendingFileName = "$defaultName.pdf"
        pendingFormat = "pdf"
        showSaveDialog("pdf", pendingFileName!!)
    }

    private fun showSaveDialog(ext: String, name: String) {
        val dialogView = layoutInflater.inflate(R.layout.dialog_scanner_save, null)
        val edtFilename = dialogView.findViewById<TextInputEditText>(R.id.edtFilename)
        val txtSavePath = dialogView.findViewById<TextView>(R.id.txtSavePath)
        val btnSelectFolder = dialogView.findViewById<View>(R.id.btnSelectFolder)
        val btnConfirm = dialogView.findViewById<View>(R.id.btnConfirmSave)
        val btnCancel = dialogView.findViewById<View>(R.id.btnCancelSave)
        val chipFormatJpeg = dialogView.findViewById<com.google.android.material.chip.Chip>(R.id.chipFormatJpeg)
        val chipFormatPng = dialogView.findViewById<com.google.android.material.chip.Chip>(R.id.chipFormatPng)
        val chipFormatPdf = dialogView.findViewById<com.google.android.material.chip.Chip>(R.id.chipFormatPdf)
        val chipGroupFormats = dialogView.findViewById<com.google.android.material.chip.ChipGroup>(R.id.chipGroupFormats)
        val txtPageCount = dialogView.findViewById<TextView>(R.id.txtPageCount)

        val baseName = name.substringBeforeLast(".")
        edtFilename.setText(baseName)
        val displayPath = when {
            selectedFolderPath != null -> selectedFolderPath!!
            selectedNetShareId != null -> "${selectedNetShareId}/${selectedNetPath ?: ""}"
            else -> getDefaultScansDir()
        }
        txtSavePath.text = getString(R.string.scanner_save_path, displayPath)
        txtPageCount.text = getString(R.string.scanner_pages, scannedBitmaps.size)

        val isMultiPage = scannedBitmaps.size > 1
        if (isMultiPage) {
            chipFormatJpeg.isEnabled = false
            chipFormatPng.isEnabled = false
        }

        var selectedFormat = ext.lowercase()

        chipFormatJpeg.isChecked = selectedFormat == "jpeg"
        chipFormatPng.isChecked = selectedFormat == "png"
        chipFormatPdf.isChecked = selectedFormat == "pdf"

        chipGroupFormats.setOnCheckedStateChangeListener { _, checkedIds ->
            selectedFormat = when {
                checkedIds.contains(R.id.chipFormatJpeg) -> "jpeg"
                checkedIds.contains(R.id.chipFormatPng) -> "png"
                checkedIds.contains(R.id.chipFormatPdf) -> "pdf"
                else -> "pdf"
            }
        }

        val dialog = MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(dialogView)
            .create()
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        btnSelectFolder.setOnClickListener {
            val nameInput = edtFilename.text?.toString()?.trim() ?: ""
            val baseName = if (nameInput.isNotEmpty()) nameInput else "Scan"
            pendingFormat = selectedFormat
            pendingFileName = "$baseName.$selectedFormat"
            dialog.dismiss()
            showSelectFolderGuide()
        }

        btnConfirm.setOnClickListener {
            val nameInput = edtFilename.text?.toString()?.trim() ?: ""
            if (nameInput.isEmpty()) {
                Toast.makeText(this, R.string.filename_empty_error, Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val safeBase = ToolOutputDestination.sanitizeFileName(nameInput)
            val finalName = "$safeBase.$selectedFormat"
            val folder = selectedFolderPath ?: getDefaultScansDir()
            dialog.dismiss()
            doSave(File(folder, finalName), selectedFormat)
        }

        btnCancel.setOnClickListener { dialog.dismiss() }

        dialog.show()
        za.kilowatch.ultimatefilemanager.util.DialogInputHelper.setupDialogInput(dialog, edtFilename) {
            btnConfirm.performClick()
        }
    }

    private fun showSelectFolderGuide() {
        val dialogView = layoutInflater.inflate(R.layout.dialog_scanner_guide, null)
        val dialog = MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(dialogView)
            .create()
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        dialogView.findViewById<View>(R.id.btnProceedGuide)?.setOnClickListener {
            dialog.dismiss()
            val intent = Intent(this, StorageBrowserActivity::class.java).apply {
                putExtra(FileBrowserActivity.EXTRA_SCANNER_FOLDER_PICKER, true)
            }
            folderPickerLauncher.launch(intent)
        }
        dialogView.findViewById<View>(R.id.btnCancelGuide)?.setOnClickListener {
            dialog.dismiss()
            if (pendingFormat != null && pendingFileName != null) {
                showSaveDialog(pendingFormat!!, pendingFileName!!)
            }
        }
        dialog.show()
    }

    private fun showSaveSuccessDialog(targetFile: File, displayLocation: String) {
        val dialogView = layoutInflater.inflate(R.layout.dialog_scanner_success, null)
        val tvSavedFileName = dialogView.findViewById<TextView>(R.id.tvSavedFileName)
        val tvSavedLocationPath = dialogView.findViewById<TextView>(R.id.tvSavedLocationPath)
        val btnSavedGotIt = dialogView.findViewById<View>(R.id.btnSavedGotIt)

        tvSavedFileName?.text = targetFile.name
        tvSavedLocationPath?.text = displayLocation

        val dialog = MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(dialogView)
            .setCancelable(false)
            .create()
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        btnSavedGotIt?.setOnClickListener {
            dialog.dismiss()
            finish()
        }
        dialog.show()
    }

    private fun doSave(targetFile: File, format: String) {
        val progressView = layoutInflater.inflate(R.layout.dialog_scanner_progress, null)
        val progressDialog = MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(progressView)
            .setCancelable(false)
            .create()
        progressDialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        progressDialog.show()

        lifecycleScope.launch(Dispatchers.IO) {
            try {
                // Write content to a temp file first
                val tempFile = File(cacheDir, "scanner_export_${System.nanoTime()}.tmp")
                when (format) {
                    "jpeg" -> {
                        val bmp = scannedBitmaps[0]
                        FileOutputStream(tempFile).use { out ->
                            bmp.compress(Bitmap.CompressFormat.JPEG, 95, out)
                        }
                    }
                    "png" -> {
                        val bmp = scannedBitmaps[0]
                        FileOutputStream(tempFile).use { out ->
                            bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
                        }
                    }
                    "pdf" -> {
                        PDFBoxResourceLoader.init(this@DocumentScannerActivity)
                        PDDocument().use { document ->
                            for ((i, bmp) in scannedBitmaps.withIndex()) {
                                val pageJpeg = File(cacheDir, "pdf_page_${i}_${System.nanoTime()}.jpg")
                                try {
                                    FileOutputStream(pageJpeg).use { out ->
                                        bmp.compress(Bitmap.CompressFormat.JPEG, 85, out)
                                    }
                                    val image = java.io.FileInputStream(pageJpeg).use { fis ->
                                        JPEGFactory.createFromStream(document, fis)
                                    }
                                    val page = PDPage(PDRectangle(image.width.toFloat(), image.height.toFloat()))
                                    document.addPage(page)
                                    PDPageContentStream(document, page).use { cs ->
                                        cs.drawImage(image, 0f, 0f, image.width.toFloat(), image.height.toFloat())
                                    }
                                } finally {
                                    if (pageJpeg.exists()) pageJpeg.delete()
                                }
                            }
                            document.save(tempFile)
                        }
                    }
                }

                // Save to network or local destination
                try {
                    val netShareId = selectedNetShareId
                    if (netShareId != null) {
                        val netPath = selectedNetPath ?: ""
                        val remoteFilePath = if (netPath.isEmpty()) targetFile.name else "${netPath.trimEnd('/')}/${targetFile.name}"
                        uploadToNetwork(tempFile, netShareId, remoteFilePath)
                    } else {
                        // Use copy instead of renameTo — renameTo fails across
                        // filesystem boundaries (internal ↔ SD card).
                        val isSaf = targetFile is za.kilowatch.ultimatefilemanager.storage.SafFile ||
                                    za.kilowatch.ultimatefilemanager.storage.SafTreeManager.isSafPath(targetFile.absolutePath) ||
                                    za.kilowatch.ultimatefilemanager.storage.SafTreeManager.hasTreePermissionForPath(this@DocumentScannerActivity, targetFile.absolutePath)
                        val outStream = if (isSaf) {
                            za.kilowatch.ultimatefilemanager.storage.SafTreeManager.openOutputStream(this@DocumentScannerActivity, targetFile.absolutePath)
                        } else {
                            targetFile.parentFile?.mkdirs()
                            java.io.FileOutputStream(targetFile)
                        } ?: throw java.io.IOException("Cannot open output stream for ${targetFile.absolutePath}")

                        try {
                            java.io.FileInputStream(tempFile).use { inp ->
                                outStream.use { out ->
                                    inp.copyTo(out)
                                }
                            }
                        } catch (t: Throwable) {
                            if (!isSaf) runCatching { targetFile.delete() }
                            throw t
                        }
                        try {
                            za.kilowatch.ultimatefilemanager.UfmApplication.indexingRepository.notifyFileCreatedOrModified(targetFile)
                        } catch (_: Exception) {}
                    }
                } finally {
                    if (tempFile.exists()) tempFile.delete()
                }

                val displayLocation = when {
                    selectedFolderPath != null -> selectedFolderPath!!
                    selectedNetShareId != null -> "${selectedNetShareId}/${selectedNetPath ?: ""}"
                    else -> getDefaultScansDir()
                }

                withContext(Dispatchers.Main) {
                    if (progressDialog.isShowing) progressDialog.dismiss()
                    showSaveSuccessDialog(targetFile, displayLocation)
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    if (progressDialog.isShowing) progressDialog.dismiss()
                    Toast.makeText(
                        this@DocumentScannerActivity,
                        getString(R.string.scanner_save_error, e.message),
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }
    }

    private suspend fun uploadToNetwork(tempFile: File, shareId: String, netPath: String) {
        val resolved = ToolFileStagingHelper.resolveShareById(this, shareId)
            ?: throw java.io.IOException("Network share not found: $shareId")
        var (share, onlineStorage) = resolved
        if (share.type == ShareType.DLNA || share.readOnly) {
            throw UnsupportedOperationException("Destination share is read-only")
        }
        if (onlineStorage != null && RCloneShareClient.isRCloneShare(share)) {
            RCloneShareClient.prepareForBrowse(onlineStorage)
        }

        // Server-mode SMB: extract share name from the first segment of netPath
        val fileRemotePath = if (share.isServerMode && netPath.isNotEmpty()) {
            val segments = netPath.trimStart('/').split("/", limit = 2)
            share = share.copy(remotePath = "/${segments[0]}")
            segments.getOrElse(1) { "" }
        } else {
            netPath
        }

        if (share.type == ShareType.TV) {
            java.io.FileInputStream(tempFile).use { input ->
                TvShareClient.uploadStream(share, fileRemotePath, input, tempFile.length())
            }
            return
        }

        if (RCloneShareClient.isRCloneShare(share)) {
            RCloneShareClient.openOutputStream(share, fileRemotePath).use { output ->
                java.io.FileInputStream(tempFile).use { input ->
                    input.copyTo(output)
                }
            }
            return
        }

        val outputStream = when (share.type) {
            ShareType.SMB -> SmbShareClient.openOutputStream(share, fileRemotePath)
            ShareType.FTP -> FtpShareClient.openOutputStream(share, fileRemotePath)
            ShareType.AWS_S3, ShareType.IDRIVE_E2 -> S3ShareClient.openOutputStream(share, fileRemotePath)
            ShareType.WEBDAV -> WebDavShareClient.openOutputStream(share, fileRemotePath)
            ShareType.GOOGLE_DRIVE -> GoogleDriveShareClient.openOutputStream(share, fileRemotePath)
            ShareType.ONEDRIVE -> OnedriveShareClient.openOutputStream(share, fileRemotePath)
            ShareType.DROPBOX -> DropboxShareClient.openOutputStream(share, fileRemotePath)
            ShareType.SFTP, ShareType.SCP -> {
                // SshShareClient.openOutputStream is not a suspend function,
                // use withContext to bridge onto IO dispatcher
                withContext(Dispatchers.IO) {
                    SshShareClient.openOutputStream(share, fileRemotePath)
                }
            }
            ShareType.NFS -> NfsShareClient.openOutputStream(share, fileRemotePath)
            ShareType.DLNA -> throw UnsupportedOperationException("DLNA is read-only")
            else -> throw java.io.IOException("Saving to ${share.type} is not supported yet")
        }
        outputStream.use { output ->
            java.io.FileInputStream(tempFile).use { input ->
                input.copyTo(output)
            }
        }
    }

    override fun onDestroy() {
        pagesRecycler.adapter = null
        super.onDestroy()
        scannedBitmaps.clear()
    }

    private class PagesAdapter(
        private val bitmaps: MutableList<Bitmap>,
        private val onDelete: (Int) -> Unit
    ) : RecyclerView.Adapter<PagesAdapter.ViewHolder>() {

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
            val view = LayoutInflater.from(parent.context)
                .inflate(R.layout.item_scanned_page, parent, false)
            return ViewHolder(view)
        }

        override fun onBindViewHolder(holder: ViewHolder, position: Int) {
            val bmp = bitmaps[position]
            holder.imageView.setImageBitmap(bmp)
            holder.pageNumber.text = "#${position + 1}"
            holder.btnDelete.setOnClickListener { onDelete(position) }
        }

        override fun getItemCount() = bitmaps.size

        class ViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
            val imageView: ImageView = itemView.findViewById(R.id.imgPage)
            val pageNumber: TextView = itemView.findViewById(R.id.txtPageNumber)
            val btnDelete: View = itemView.findViewById(R.id.btnDeletePage)
        }
    }
}
