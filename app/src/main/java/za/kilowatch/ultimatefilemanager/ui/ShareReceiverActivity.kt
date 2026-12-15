package za.kilowatch.ultimatefilemanager.ui

import android.app.Activity
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.LayoutInflater
import android.view.View
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import android.webkit.MimeTypeMap
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.network.NetworkBrowserActivity
import za.kilowatch.ultimatefilemanager.network.NetworkShare
import za.kilowatch.ultimatefilemanager.network.NetworkShareRepository
import za.kilowatch.ultimatefilemanager.network.ShareType
import za.kilowatch.ultimatefilemanager.network.toNetworkShare
import za.kilowatch.ultimatefilemanager.storage.FileBrowserActivity
import za.kilowatch.ultimatefilemanager.storage.StorageBrowserActivity
import za.kilowatch.ultimatefilemanager.util.DeviceUtils
import za.kilowatch.ultimatefilemanager.util.DialogInputHelper
import za.kilowatch.ultimatefilemanager.util.FileTypeIconProvider
import java.io.File
import java.io.FileOutputStream
import za.kilowatch.ultimatefilemanager.settings.LocaleHelper

class ShareReceiverActivity : AppCompatActivity() {

    private lateinit var imgFileIcon: ImageView
    private lateinit var txtFileName: TextView
    private lateinit var txtFileSize: TextView
    private lateinit var txtFileSource: TextView
    private lateinit var layoutFileInfo: View
    private lateinit var btnBrowse: MaterialButton
    private lateinit var txtSelectedPath: TextView
    private lateinit var layoutDestination: View
    private lateinit var btnSave: MaterialButton
    private lateinit var layoutBottomAction: View
    private lateinit var layoutEmpty: View
    private lateinit var progressBar: ProgressBar
    private lateinit var btnBack: View
    private lateinit var btnRenameFile: ImageView

    private var isTv = false
    private var sharedItems: List<SharedItem> = emptyList()
    private var callingAppName: String = ""

    // Picked destination
    private var selectedLocalPath: String? = null
    private var selectedShareId: String? = null
    private var selectedNetPath: String? = null

    private val destPickerLauncher = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val data = result.data ?: return@registerForActivityResult
            val localPath = data.getStringExtra(StorageBrowserActivity.RESULT_SELECTED_LOCAL_PATH)
            if (localPath != null) {
                selectedLocalPath = localPath
                selectedShareId = null
                selectedNetPath = null
                onDestinationPicked(localPath)
                return@registerForActivityResult
            }
            val netPath = data.getStringExtra(StorageBrowserActivity.RESULT_SELECTED_NET_PATH)
            val shareId = data.getStringExtra(StorageBrowserActivity.RESULT_SELECTED_SHARE_ID)
            if (shareId != null && netPath != null) {
                selectedLocalPath = null
                selectedShareId = shareId
                selectedNetPath = netPath
                onDestinationPicked("$shareId:$netPath")
            }
        }
    }

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(LocaleHelper.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        za.kilowatch.ultimatefilemanager.settings.ThemeHelper.applyTheme(this)
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null || (intent != null && (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0))) {
            finish()
            return
        }
        enableEdgeToEdge()

        isTv = DeviceUtils.isTvDevice(this)
        setContentView(if (isTv) R.layout.activity_share_receiver_tv else R.layout.activity_share_receiver)

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main)) { v, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom)
            insets
        }

        setupViews()
        extractShareIntent()
    }

    private fun setupViews() {
        imgFileIcon = findViewById(R.id.imgFileIcon)
        txtFileName = findViewById(R.id.txtFileName)
        txtFileSize = findViewById(R.id.txtFileSize)
        txtFileSource = findViewById(R.id.txtFileSource)
        layoutFileInfo = findViewById(R.id.layoutFileInfo)
        btnBrowse = findViewById(R.id.btnBrowse)
        txtSelectedPath = findViewById(R.id.txtSelectedPath)
        layoutDestination = findViewById(R.id.layoutDestination)
        btnSave = findViewById(R.id.btnSave)
        layoutBottomAction = findViewById(R.id.layoutBottomAction)
        layoutEmpty = findViewById(R.id.layoutEmpty)
        progressBar = findViewById(R.id.progressBar)
        btnBack = findViewById(R.id.btnBack)
        btnRenameFile = findViewById(R.id.btnRenameFile)

        btnBack.setOnClickListener { finish() }

        btnBrowse.setOnClickListener { launchDestinationPicker() }

        btnSave.setOnClickListener { performSave() }

        btnRenameFile.setOnClickListener { showRenameFileDialog() }
        layoutFileInfo.setOnClickListener {
            if (sharedItems.size == 1) {
                showRenameFileDialog()
            }
        }
    }

    private fun extractShareIntent() {
        val intent = intent ?: run {
            layoutEmpty.visibility = View.VISIBLE
            return
        }

        val rawUris = ShareReceiverHelper.extractUris(intent)
        val defaultMime = intent.type ?: "*/*"
        sharedItems = if (rawUris.isNotEmpty()) {
            ShareReceiverHelper.resolveAllItems(contentResolver, rawUris, defaultMime)
        } else {
            val textPayload = ShareReceiverHelper.extractTextPayload(intent)
            if (textPayload != null) {
                listOf(
                    SharedItem(
                        uri = Uri.EMPTY,
                        fileName = textPayload.fileName,
                        fileSize = textPayload.sizeBytes,
                        mimeType = textPayload.mimeType,
                        inlineText = textPayload.text
                    )
                )
            } else {
                emptyList()
            }
        }
        if (sharedItems.isEmpty()) {
            layoutEmpty.visibility = View.VISIBLE
            return
        }

        resolveCallingApp()
        showFileInfo()
    }

    private fun resolveCallingApp() {
        val pkg = callingPackage ?: referrer?.takeIf { it.scheme == "android-app" }?.host
        if (!pkg.isNullOrBlank()) {
            try {
                val pm = packageManager
                val ai = pm.getApplicationInfo(pkg, 0)
                callingAppName = pm.getApplicationLabel(ai).toString()
            } catch (_: Exception) {
                callingAppName = pkg
            }
        }
    }

    private fun showFileInfo() {
        layoutFileInfo.visibility = View.VISIBLE

        val totalFiles = sharedItems.size
        val totalSize = sharedItems.sumOf { it.fileSize }

        if (totalFiles == 1) {
            val item = sharedItems.first()
            txtFileName.text = item.fileName
            if (item.fileSize > 0) {
                txtFileSize.text = android.text.format.Formatter.formatFileSize(this, item.fileSize)
                txtFileSize.visibility = View.VISIBLE
            } else {
                txtFileSize.visibility = View.GONE
            }
            val ext = item.fileName.substringAfterLast('.', "").lowercase()
            imgFileIcon.setImageResource(
                if (ext.isNotEmpty()) FileTypeIconProvider.iconForExtension(this, ext)
                else R.drawable.ic_file_generic
            )
            btnRenameFile.visibility = View.VISIBLE
        } else {
            txtFileName.text = getString(R.string.share_receive_multiple_files, totalFiles)
            if (totalSize > 0) {
                txtFileSize.text = android.text.format.Formatter.formatFileSize(this, totalSize)
                txtFileSize.visibility = View.VISIBLE
            } else {
                txtFileSize.visibility = View.GONE
            }
            imgFileIcon.setImageResource(R.drawable.ic_file_generic)
            btnRenameFile.visibility = View.GONE
        }

        if (callingAppName.isNotBlank()) {
            txtFileSource.text = getString(R.string.share_receive_from, callingAppName)
            txtFileSource.visibility = View.VISIBLE
        } else {
            txtFileSource.visibility = View.GONE
        }
    }

    private fun showRenameFileDialog() {
        if (sharedItems.size != 1) return
        val currentItem = sharedItems.first()
        val layoutRes = if (isTv) R.layout.dialog_file_rename_tv else R.layout.dialog_file_rename
        val dialogView = LayoutInflater.from(this).inflate(layoutRes, null)

        val dialog = MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(dialogView)
            .create()

        val txtOriginalName = dialogView.findViewById<TextView>(R.id.txtOriginalName)
        val editFileName = dialogView.findViewById<com.google.android.material.textfield.TextInputEditText>(R.id.editFileName)
        val btnSaveRename = dialogView.findViewById<View>(R.id.btnSaveRename)
        val btnCancel = dialogView.findViewById<View>(R.id.btnCancel)

        txtOriginalName?.text = currentItem.fileName
        editFileName?.setText(currentItem.fileName)
        val dotIndex = currentItem.fileName.lastIndexOf('.')
        if (dotIndex > 0) {
            editFileName?.setSelection(0, dotIndex)
        } else {
            editFileName?.selectAll()
        }

        val onSaveAction = {
            val rawName = editFileName?.text?.toString()?.trim().orEmpty()
            if (rawName.isNotEmpty()) {
                val sanitized = ShareReceiverHelper.sanitizeFileName(rawName)
                if (sanitized.isNotEmpty() && sanitized != currentItem.fileName) {
                    val updatedItem = currentItem.copy(fileName = sanitized)
                    sharedItems = listOf(updatedItem)
                    showFileInfo()
                }
            }
            dialog.dismiss()
        }

        btnSaveRename?.setOnClickListener { onSaveAction() }
        btnCancel?.setOnClickListener { dialog.dismiss() }

        DialogInputHelper.setupDialogInput(dialog, editFileName, onSaveAction)
        dialog.show()
    }

    private fun launchDestinationPicker() {
        val intent = Intent(this, StorageBrowserActivity::class.java).apply {
            putExtra(StorageBrowserActivity.EXTRA_SHARE_DEST_PICKER, true)
        }
        destPickerLauncher.launch(intent)
    }

    private fun onDestinationPicked(displayPath: String) {
        val label = if (selectedLocalPath != null) {
            selectedLocalPath
        } else if (selectedShareId != null) {
            val share = resolveShareById(selectedShareId!!)
            val name = share?.name ?: selectedShareId
            "$name/${selectedNetPath ?: ""}"
        } else {
            displayPath
        }
        txtSelectedPath.text = getString(R.string.share_receive_selected, label)
        txtSelectedPath.visibility = View.VISIBLE
        layoutBottomAction.visibility = View.VISIBLE
    }

    private fun performSave() {
        if (sharedItems.isEmpty()) return
        progressBar.visibility = View.VISIBLE
        btnSave.isEnabled = false

        val totalCount = sharedItems.size
        val originalBtnText = btnSave.text

        lifecycleScope.launch(Dispatchers.IO) {
            var successCount = 0
            val errors = mutableListOf<String>()
            val savedLocalFiles = mutableListOf<String>()
            val savedRemoteFiles = mutableListOf<String>()

            try {
                if (selectedLocalPath != null) {
                    val destDir = selectedLocalPath!!
                    sharedItems.forEachIndexed { index, item ->
                        withContext(Dispatchers.Main) {
                            btnSave.text = if (totalCount > 1) {
                                "${getString(R.string.share_receive_saving)} (${index + 1}/$totalCount)"
                            } else {
                                getString(R.string.share_receive_saving)
                            }
                        }
                        try {
                            val savedFile = saveToLocal(item, destDir)
                            savedLocalFiles.add(savedFile.absolutePath)
                            successCount++
                        } catch (e: Exception) {
                            errors.add("${item.fileName}: ${e.message}")
                        }
                    }
                } else if (selectedShareId != null && selectedNetPath != null) {
                    val shareId = selectedShareId!!
                    val netPath = selectedNetPath!!
                    var share = resolveShareById(shareId) ?: throw IllegalStateException("Share not found: $shareId")
                    val innerPath = if (share.isServerMode && netPath.isNotEmpty()) {
                        val segments = netPath.trimStart('/').split("/", limit = 2)
                        share = share.copy(remotePath = "/${segments[0]}")
                        segments.getOrElse(1) { "" }
                    } else {
                        netPath
                    }

                    sharedItems.forEachIndexed { index, item ->
                        withContext(Dispatchers.Main) {
                            btnSave.text = if (totalCount > 1) {
                                "${getString(R.string.share_receive_saving)} (${index + 1}/$totalCount)"
                            } else {
                                getString(R.string.share_receive_saving)
                            }
                        }
                        try {
                            saveToNetwork(item, share, innerPath)
                            savedRemoteFiles.add(if (innerPath.isEmpty()) item.fileName else "$innerPath/${item.fileName}")
                            successCount++
                        } catch (e: Exception) {
                            errors.add("${item.fileName}: ${e.message}")
                        }
                    }
                } else {
                    throw IllegalStateException("No destination selected")
                }

                withContext(Dispatchers.Main) {
                    progressBar.visibility = View.GONE
                    if (errors.isEmpty()) {
                        val msg = if (totalCount == 1) {
                            getString(R.string.share_receive_success)
                        } else {
                            getString(R.string.share_receive_multiple_success, successCount)
                        }
                        android.widget.Toast.makeText(this@ShareReceiverActivity, msg, android.widget.Toast.LENGTH_SHORT).show()
                        if (selectedLocalPath != null) {
                            navigateToLocalDestination(selectedLocalPath!!, savedLocalFiles.firstOrNull())
                        } else if (selectedShareId != null) {
                            navigateToNetworkDestination(selectedShareId!!, selectedNetPath ?: "")
                        }
                    } else if (successCount > 0) {
                        btnSave.isEnabled = true
                        btnSave.text = originalBtnText
                        val msg = "Saved $successCount of $totalCount files (${errors.size} failed)"
                        Snackbar.make(findViewById(R.id.main), msg, Snackbar.LENGTH_LONG).show()
                    } else {
                        btnSave.isEnabled = true
                        btnSave.text = originalBtnText
                        val err = errors.firstOrNull() ?: "Unknown error"
                        Snackbar.make(findViewById(R.id.main), "${getString(R.string.share_receive_error)}: $err", Snackbar.LENGTH_LONG).show()
                    }
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    progressBar.visibility = View.GONE
                    btnSave.isEnabled = true
                    btnSave.text = originalBtnText
                    Snackbar.make(findViewById(R.id.main), "${getString(R.string.share_receive_error)}: ${e.message}", Snackbar.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun openItemInputStream(item: SharedItem): java.io.InputStream? {
        return item.inlineText?.let {
            java.io.ByteArrayInputStream(it.toByteArray(Charsets.UTF_8))
        } ?: contentResolver.openInputStream(item.uri)
    }

    private fun saveToLocal(item: SharedItem, destDirPath: String): File {
        val isSaf = za.kilowatch.ultimatefilemanager.storage.SafTreeManager.isSafPath(destDirPath) ||
                    za.kilowatch.ultimatefilemanager.storage.SafTreeManager.hasTreePermissionForPath(this, destDirPath)
        if (isSaf) {
            var finalName = item.fileName
            var counter = 1
            while (za.kilowatch.ultimatefilemanager.storage.SafTreeManager.exists(this, za.kilowatch.ultimatefilemanager.storage.SafTreeManager.getSafChildPath(destDirPath, finalName))) {
                finalName = ShareReceiverHelper.formatDuplicateName(item.fileName, counter)
                counter++
            }
            val targetSafPath = za.kilowatch.ultimatefilemanager.storage.SafTreeManager.getSafChildPath(destDirPath, finalName)
            val outStream = za.kilowatch.ultimatefilemanager.storage.SafTreeManager.openOutputStream(this, targetSafPath)
                ?: throw java.io.IOException("Cannot open SAF output stream for $targetSafPath")
            openItemInputStream(item)?.use { input ->
                outStream.use { output ->
                    input.copyTo(output)
                }
            } ?: run {
                try { outStream.close() } catch (_: Exception) {}
                throw java.io.IOException("Cannot read shared file: ${item.fileName}")
            }
            return File(targetSafPath)
        } else {
            val dir = File(destDirPath)
            if (!dir.exists()) dir.mkdirs()
            var uniqueFile = File(dir, item.fileName)
            var counter = 1
            while (uniqueFile.exists()) {
                uniqueFile = File(dir, ShareReceiverHelper.formatDuplicateName(item.fileName, counter))
                counter++
            }
            try {
                openItemInputStream(item)?.use { input ->
                    FileOutputStream(uniqueFile).use { output ->
                        input.copyTo(output)
                    }
                } ?: throw java.io.IOException("Cannot read shared file: ${item.fileName}")
            } catch (e: Exception) {
                if (uniqueFile.exists() && uniqueFile.length() == 0L) {
                    uniqueFile.delete()
                }
                throw e
            }

            // Notify MediaStore so new file is indexed immediately
            za.kilowatch.ultimatefilemanager.util.MediaScannerNotifier.scanFile(this, uniqueFile)
            return uniqueFile
        }
    }

    private suspend fun resolveUniqueRemoteFileName(share: NetworkShare, innerPath: String, desiredName: String): String {
        val existingNames = try {
            val files = when (share.type) {
                ShareType.SMB -> za.kilowatch.ultimatefilemanager.network.SmbShareClient.listFiles(share, innerPath)
                ShareType.FTP -> za.kilowatch.ultimatefilemanager.network.FtpShareClient.listFiles(share, innerPath)
                ShareType.SFTP, ShareType.SCP -> za.kilowatch.ultimatefilemanager.network.SshShareClient.listFiles(share, innerPath)
                ShareType.WEBDAV -> za.kilowatch.ultimatefilemanager.network.WebDavShareClient.listFiles(share, innerPath)
                ShareType.NFS -> za.kilowatch.ultimatefilemanager.network.NfsShareClient.listFiles(share, innerPath)
                ShareType.AWS_S3, ShareType.IDRIVE_E2 -> za.kilowatch.ultimatefilemanager.network.S3ShareClient.listFiles(share, innerPath)
                ShareType.TV -> za.kilowatch.ultimatefilemanager.network.TvShareClient.listFiles(share, innerPath)
                else -> emptyList()
            }
            files.map { it.name.lowercase() }.toSet()
        } catch (_: Exception) {
            emptySet()
        }
        var candidate = desiredName
        var counter = 1
        while (existingNames.contains(candidate.lowercase())) {
            candidate = ShareReceiverHelper.formatDuplicateName(desiredName, counter)
            counter++
        }
        return candidate
    }

    private suspend fun saveToNetwork(item: SharedItem, share: NetworkShare, innerPath: String) {
        withContext(Dispatchers.IO) {
            val uniqueName = resolveUniqueRemoteFileName(share, innerPath, item.fileName)
            val remoteFilePath = if (innerPath.isEmpty()) uniqueName else "$innerPath/$uniqueName"
            openItemInputStream(item)?.use { input ->
                when (share.type) {
                    ShareType.SMB -> {
                        za.kilowatch.ultimatefilemanager.network.SmbShareClient.openOutputStream(share, remoteFilePath)
                            .use { output -> input.copyTo(output) }
                    }
                    ShareType.FTP -> {
                        za.kilowatch.ultimatefilemanager.network.FtpShareClient.openOutputStream(share, remoteFilePath)
                            .use { output -> input.copyTo(output) }
                    }
                    ShareType.SFTP, ShareType.SCP -> {
                        za.kilowatch.ultimatefilemanager.network.SshShareClient.openOutputStream(share, remoteFilePath)
                            .use { output -> input.copyTo(output) }
                    }
                    ShareType.TV -> {
                        if (item.fileSize >= 0L) {
                            za.kilowatch.ultimatefilemanager.network.TvShareClient.uploadStream(share, remoteFilePath, input, item.fileSize)
                        } else {
                            val tmp = File.createTempFile("ufm_share_tv_", ".tmp", cacheDir)
                            try {
                                tmp.outputStream().use { out -> input.copyTo(out) }
                                tmp.inputStream().use { tmpIn ->
                                    za.kilowatch.ultimatefilemanager.network.TvShareClient.uploadStream(share, remoteFilePath, tmpIn, tmp.length())
                                }
                            } finally {
                                tmp.delete()
                            }
                        }
                    }
                    ShareType.ONEDRIVE -> {
                        za.kilowatch.ultimatefilemanager.network.OnedriveShareClient.openOutputStream(share, remoteFilePath)
                            .use { output -> input.copyTo(output) }
                    }
                    ShareType.GOOGLE_DRIVE -> {
                        za.kilowatch.ultimatefilemanager.network.GoogleDriveShareClient.openOutputStream(share, remoteFilePath)
                            .use { output -> input.copyTo(output) }
                    }
                    ShareType.DROPBOX -> {
                        za.kilowatch.ultimatefilemanager.network.DropboxShareClient.openOutputStream(share, remoteFilePath)
                            .use { output -> input.copyTo(output) }
                    }
                    ShareType.AWS_S3, ShareType.IDRIVE_E2 -> {
                        za.kilowatch.ultimatefilemanager.network.S3ShareClient.openOutputStream(share, remoteFilePath)
                            .use { output -> input.copyTo(output) }
                    }
                    ShareType.WEBDAV -> {
                        za.kilowatch.ultimatefilemanager.network.WebDavShareClient.openOutputStream(share, remoteFilePath)
                            .use { output -> input.copyTo(output) }
                    }
                    ShareType.NFS -> {
                        za.kilowatch.ultimatefilemanager.network.NfsShareClient.openOutputStream(share, remoteFilePath)
                            .use { output -> input.copyTo(output) }
                    }
                    ShareType.DLNA -> {
                        throw UnsupportedOperationException("Cannot save to DLNA share — read-only")
                    }
                }
            } ?: throw java.io.IOException("Cannot read shared file: ${item.fileName}")
        }
    }

    private fun resolveShareById(id: String): NetworkShare? {
        val fromRepo = NetworkShareRepository.getInstance(this).getById(id)
        if (fromRepo != null) return fromRepo

        val fromOnline = za.kilowatch.ultimatefilemanager.network.OnlineStorageRepository.getInstance(this).getById(id)
        if (fromOnline != null) {
            return fromOnline.toNetworkShare()
        }

        val dev = za.kilowatch.ultimatefilemanager.network.PairingManager.getInstance(this).getPairedDevice(id)
        if (dev != null) return NetworkShare(
            id = dev.deviceId, name = dev.name,
            type = ShareType.TV, host = dev.lastIp, port = dev.lastPort, readOnly = false
        )
        return null
    }

    private fun navigateToLocalDestination(destDir: String, highlightPath: String?) {
        val internalPath = android.os.Environment.getExternalStorageDirectory().absolutePath
        val isInternalSubdir = destDir.startsWith(internalPath)
        val mountPath = if (isInternalSubdir) internalPath else destDir

        val intent = Intent(this, FileBrowserActivity::class.java).apply {
            putExtra(FileBrowserActivity.EXTRA_MOUNT_PATH, mountPath)
            putExtra(FileBrowserActivity.EXTRA_INITIAL_PATH, destDir)
            if (!highlightPath.isNullOrEmpty()) {
                putExtra(FileBrowserActivity.EXTRA_FOCUS_PATH, highlightPath)
            }
        }
        startActivity(intent)
        finish()
    }

    private fun navigateToNetworkDestination(shareId: String, innerPath: String) {
        val intent = Intent(this, NetworkBrowserActivity::class.java).apply {
            putExtra(NetworkBrowserActivity.EXTRA_SHARE_ID, shareId)
            putExtra(NetworkBrowserActivity.EXTRA_INITIAL_PATH, innerPath)
        }
        startActivity(intent)
        finish()
    }
}
