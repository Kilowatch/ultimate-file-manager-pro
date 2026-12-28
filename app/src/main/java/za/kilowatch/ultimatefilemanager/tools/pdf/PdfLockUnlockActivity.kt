package za.kilowatch.ultimatefilemanager.tools.pdf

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
import com.google.android.material.chip.Chip
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.settings.LocaleHelper
import za.kilowatch.ultimatefilemanager.settings.ThemeHelper
import za.kilowatch.ultimatefilemanager.tools.common.ToolFileStagingHelper
import za.kilowatch.ultimatefilemanager.tools.common.ToolOutputDestination
import za.kilowatch.ultimatefilemanager.tools.common.ToolPickerHelper
import za.kilowatch.ultimatefilemanager.tools.common.ToolPreferencesManager
import za.kilowatch.ultimatefilemanager.tools.hub.ToolsHubActivity
import za.kilowatch.ultimatefilemanager.tools.model.ToolCatalog
import za.kilowatch.ultimatefilemanager.util.DeviceUtils
import za.kilowatch.ultimatefilemanager.util.PdfConverter
import za.kilowatch.ultimatefilemanager.util.PdfLockOutcome
import java.io.File

class PdfLockUnlockActivity : AppCompatActivity() {

    private var isTv = false
    private var selectedPath: String? = null
    private lateinit var outputDestination: ToolOutputDestination
    private var userChoseDestination = false
    private var lockMode = true

    private lateinit var txtSelectedFile: TextView
    private lateinit var edtPassword: TextInputEditText
    private lateinit var edtConfirmPassword: TextInputEditText
    private lateinit var tilConfirmPassword: TextInputLayout
    private lateinit var progressBar: ProgressBar
    private lateinit var btnProcess: MaterialButton

    private val pickPdfLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            val picked = ToolPickerHelper.extractPickedPaths(result.data).firstOrNull()
            if (picked != null) {
                selectedPath = picked
                txtSelectedFile.text = ToolFileStagingHelper.displayNameForPath(this, picked)
                if (!userChoseDestination) {
                    outputDestination = ToolFileStagingHelper.resolveDefaultDestination(this, picked)
                    ToolPickerHelper.updateSaveLocationLabel(this, outputDestination)
                }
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
        setContentView(if (isTv) R.layout.activity_pdf_lock_unlock_tv else R.layout.activity_pdf_lock_unlock)

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main)) { v, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime()
            )
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        findViewById<View>(R.id.btnBack).setOnClickListener { finish() }
        txtSelectedFile = findViewById(R.id.txtSelectedFile)
        edtPassword = findViewById(R.id.edtPassword)
        edtConfirmPassword = findViewById(R.id.edtConfirmPassword)
        tilConfirmPassword = findViewById(R.id.tilConfirmPassword)
        progressBar = findViewById(R.id.progressBar)
        btnProcess = findViewById(R.id.btnProcess)

        val preselected = intent.getStringArrayListExtra(ToolsHubActivity.EXTRA_PRESELECTED_PATHS)
        val firstPath = preselected?.firstOrNull()
        if (firstPath != null) {
            selectedPath = firstPath
            txtSelectedFile.text = ToolFileStagingHelper.displayNameForPath(this, firstPath)
        }

        outputDestination = ToolFileStagingHelper.resolveDefaultDestination(this, firstPath)
        ToolPickerHelper.bindSaveLocationCard(this, outputDestination) {
            pickFolderLauncher.launch(ToolPickerHelper.buildFolderPickerIntent(this))
        }

        findViewById<View>(R.id.btnPickFile).setOnClickListener {
            pickPdfLauncher.launch(
                ToolPickerHelper.buildFilePickerIntent(this, ToolCatalog.PDF_EXTENSIONS, multiSelect = false)
            )
        }

        if (isTv) {
            val btnLock = findViewById<MaterialButton>(R.id.btnTvLock)
            val btnUnlock = findViewById<MaterialButton>(R.id.btnTvUnlock)
            fun syncMode() {
                btnLock.isSelected = lockMode
                btnUnlock.isSelected = !lockMode
                tilConfirmPassword.visibility = if (lockMode) View.VISIBLE else View.GONE
            }
            btnLock.setOnClickListener { lockMode = true; syncMode() }
            btnUnlock.setOnClickListener { lockMode = false; syncMode() }
            syncMode()
        } else {
            val chipLock = findViewById<Chip>(R.id.chipLock)
            val chipUnlock = findViewById<Chip>(R.id.chipUnlock)
            chipLock.setOnClickListener {
                lockMode = true
                tilConfirmPassword.visibility = View.VISIBLE
            }
            chipUnlock.setOnClickListener {
                lockMode = false
                tilConfirmPassword.visibility = View.GONE
            }
        }

        btnProcess.setOnClickListener { runLockUnlock() }
    }

    override fun onDestroy() {
        ToolFileStagingHelper.cleanupUnifiedPickerFiles(this, listOfNotNull(selectedPath))
        super.onDestroy()
    }

    private fun runLockUnlock() {
        val src = selectedPath
        if (src.isNullOrBlank()) {
            Toast.makeText(this, R.string.tool_error_no_files, Toast.LENGTH_SHORT).show()
            return
        }
        val pwd = edtPassword.text?.toString() ?: ""
        if (pwd.isEmpty()) {
            Toast.makeText(this, R.string.tool_password_prompt_hint, Toast.LENGTH_SHORT).show()
            return
        }
        if (lockMode && pwd != (edtConfirmPassword.text?.toString() ?: "")) {
            tilConfirmPassword.error = getString(R.string.pdf_convert_pwd_mismatch)
            return
        }
        tilConfirmPassword.error = null

        val customName = ToolPickerHelper.readCustomOutputName(this)
        btnProcess.isEnabled = false
        progressBar.visibility = View.VISIBLE

        lifecycleScope.launch(Dispatchers.IO) {
            val tempDir = ToolFileStagingHelper.createSessionTempDir(this@PdfLockUnlockActivity, "pdf_lock")
            var pendingOutFile: File? = null
            try {
                val staged = ToolFileStagingHelper.stageToLocalFile(this@PdfLockUnlockActivity, src, tempDir)
                if (staged == null) {
                    withContext(Dispatchers.Main) {
                        Toast.makeText(this@PdfLockUnlockActivity, R.string.tool_error_invalid_file, Toast.LENGTH_SHORT).show()
                    }
                    return@launch
                }
                val outDir = ToolFileStagingHelper.prepareWorkingOutputDir(
                    this@PdfLockUnlockActivity, outputDestination, tempDir
                )
                val suffix = if (lockMode) "locked" else "unlocked"
                val desiredName = ToolOutputDestination.buildCustomFileName(
                    customName, "${staged.localFile.nameWithoutExtension}_$suffix", "pdf"
                )
                val outFile = ToolFileStagingHelper.uniqueFile(outDir, desiredName).also { pendingOutFile = it }
                val converter = PdfConverter(this@PdfLockUnlockActivity)
                val outcome = if (lockMode) {
                    converter.lockPdfWithOutcome(staged.localFile.absolutePath, outFile.absolutePath, pwd)
                } else {
                    converter.unlockPdfWithOutcome(staged.localFile.absolutePath, outFile.absolutePath, pwd)
                }

                if (outcome == PdfLockOutcome.SUCCESS) {
                    pendingOutFile = null
                    val pubResult = ToolFileStagingHelper.publishOutputFiles(
                        this@PdfLockUnlockActivity, listOf(outFile), outputDestination
                    )
                    withContext(Dispatchers.Main) {
                        ToolPickerHelper.showCompletionDialog(
                            this@PdfLockUnlockActivity,
                            pubResult,
                            outputDestination
                        ) { resetToolState() }
                    }
                } else {
                    runCatching { outFile.delete() }
                    pendingOutFile = null
                    val errRes = when (outcome) {
                        PdfLockOutcome.ALREADY_ENCRYPTED -> R.string.pdf_already_encrypted
                        PdfLockOutcome.NOT_ENCRYPTED -> R.string.pdf_not_encrypted
                        PdfLockOutcome.WRONG_PASSWORD -> R.string.tool_password_wrong
                        PdfLockOutcome.IO_ERROR -> R.string.tool_error_write_failed
                        else -> R.string.tool_error_invalid_file
                    }
                    withContext(Dispatchers.Main) {
                        Toast.makeText(this@PdfLockUnlockActivity, errRes, Toast.LENGTH_LONG).show()
                    }
                }
            } catch (e: CancellationException) {
                pendingOutFile?.let { runCatching { it.delete() } }
                throw e
            } catch (e: Exception) {
                pendingOutFile?.let { runCatching { it.delete() } }
                withContext(Dispatchers.Main) {
                    Toast.makeText(
                        this@PdfLockUnlockActivity,
                        getString(R.string.tool_error_generic, e.message ?: ""),
                        Toast.LENGTH_LONG
                    ).show()
                }
            } finally {
                ToolFileStagingHelper.cleanupDir(tempDir)
                withContext(Dispatchers.Main) {
                    progressBar.visibility = View.GONE
                    btnProcess.isEnabled = true
                }
            }
        }
    }

    private fun resetToolState() {
        ToolFileStagingHelper.cleanupUnifiedPickerFiles(this, listOfNotNull(selectedPath))
        selectedPath = null
        txtSelectedFile.setText(R.string.tool_error_no_files)
        edtPassword.setText("")
        edtConfirmPassword.setText("")
        tilConfirmPassword.error = null
        ToolPickerHelper.clearOutputName(this)
    }
}
