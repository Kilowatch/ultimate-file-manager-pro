package za.kilowatch.ultimatefilemanager.tools.pdf

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.Bundle
import android.os.ParcelFileDescriptor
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
import com.google.android.material.button.MaterialButton
import com.google.android.material.textfield.TextInputEditText
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.graphics.image.LosslessFactory
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDTextField
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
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
import java.io.File

/**
 * Edit, Fill & Sign PDF: renders pages for preview, fills text annotations & AcroForm fields,
 * stamps drawn signatures cleanly onto the selected page, and saves a new signed PDF.
 */
class PdfEditSignActivity : AppCompatActivity() {

    private var isTv = false
    private lateinit var outputDestination: ToolOutputDestination
    private var userChoseDestination = false
    private var selectedPath: String? = null
    private var stagedFile: File? = null
    private var renderFile: File? = null
    private var resolvedPassword: String? = null
    private var sessionTempDir: File? = null
    private var previewJob: Job? = null
    private var renderJob: Job? = null
    private var currentPageIndex = 0
    private var totalPages = 0
    private var previewBitmap: Bitmap? = null

    private lateinit var txtSelectedFile: TextView
    private lateinit var imgPagePreview: ImageView
    private lateinit var layoutPageNav: View
    private lateinit var txtPageInfo: TextView
    private lateinit var edtAnnotationText: TextInputEditText
    private lateinit var signaturePad: SignaturePadView
    private lateinit var progressBar: ProgressBar
    private lateinit var btnSave: MaterialButton

    private val pickPdfLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            val picked = ToolPickerHelper.extractPickedPaths(result.data).firstOrNull()
            if (picked != null) {
                loadPdfForPreview(picked)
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
        setContentView(if (isTv) R.layout.activity_pdf_edit_sign_tv else R.layout.activity_pdf_edit_sign)

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main)) { v, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime()
            )
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        findViewById<View>(R.id.btnBack).setOnClickListener { finish() }
        txtSelectedFile = findViewById(R.id.txtSelectedFile)
        imgPagePreview = findViewById(R.id.imgPagePreview)
        layoutPageNav = findViewById(R.id.layoutPageNav)
        txtPageInfo = findViewById(R.id.txtPageInfo)
        edtAnnotationText = findViewById(R.id.edtAnnotationText)
        signaturePad = findViewById(R.id.signaturePad)
        progressBar = findViewById(R.id.progressBar)
        btnSave = findViewById(R.id.btnSave)

        findViewById<View>(R.id.btnPickFile).setOnClickListener {
            pickPdfLauncher.launch(
                ToolPickerHelper.buildFilePickerIntent(this, ToolCatalog.PDF_EXTENSIONS, multiSelect = false)
            )
        }
        val preselectedFirst = intent.getStringArrayListExtra(ToolsHubActivity.EXTRA_PRESELECTED_PATHS)?.firstOrNull()
        outputDestination = ToolFileStagingHelper.resolveDefaultDestination(this, preselectedFirst)
        ToolPickerHelper.bindSaveLocationCard(this, outputDestination) {
            pickFolderLauncher.launch(ToolPickerHelper.buildFolderPickerIntent(this))
        }
        findViewById<View>(R.id.btnClearSig).setOnClickListener { signaturePad.clear() }
        findViewById<View>(R.id.btnPrevPage).setOnClickListener {
            if (currentPageIndex > 0) {
                currentPageIndex--
                renderCurrentPage()
            }
        }
        findViewById<View>(R.id.btnNextPage).setOnClickListener {
            if (currentPageIndex + 1 < totalPages) {
                currentPageIndex++
                renderCurrentPage()
            }
        }
        btnSave.setOnClickListener { saveSignedPdf() }

        preselectedFirst?.let {
            loadPdfForPreview(it)
        }
    }

    override fun onDestroy() {
        previewJob?.cancel()
        renderJob?.cancel()
        imgPagePreview.setImageDrawable(null)
        previewBitmap?.recycle()
        previewBitmap = null
        ToolFileStagingHelper.cleanupDir(sessionTempDir)
        ToolFileStagingHelper.cleanupUnifiedPickerFiles(this, listOfNotNull(selectedPath))
        super.onDestroy()
    }

    private fun loadPdfForPreview(pathOrUri: String) {
        selectedPath = pathOrUri
        if (!userChoseDestination) {
            outputDestination = ToolFileStagingHelper.resolveDefaultDestination(this, pathOrUri)
            ToolPickerHelper.updateSaveLocationLabel(this, outputDestination)
        }
        previewJob?.cancel()
        renderJob?.cancel()
        previewJob = lifecycleScope.launch(Dispatchers.IO) {
            ToolFileStagingHelper.cleanupDir(sessionTempDir)
            val tempDir = ToolFileStagingHelper.createSessionTempDir(this@PdfEditSignActivity, "pdf_sign")
            sessionTempDir = tempDir
            val staged = ToolFileStagingHelper.stageToLocalFile(this@PdfEditSignActivity, pathOrUri, tempDir)
            if (staged == null) {
                withContext(Dispatchers.Main) {
                    Toast.makeText(this@PdfEditSignActivity, R.string.tool_error_invalid_file, Toast.LENGTH_SHORT).show()
                }
                return@launch
            }

            val pwd = PdfPasswordPromptHelper.resolvePasswordIfNeeded(this@PdfEditSignActivity, staged.localFile)
            if (pwd == null) {
                withContext(Dispatchers.Main) { resetToolState() }
                return@launch
            }

            resolvedPassword = pwd.ifEmpty { null }
            stagedFile = staged.localFile
            renderFile = if (pwd.isNotEmpty()) {
                val decFile = File(tempDir, "preview_decrypted.pdf")
                try {
                    PDFBoxResourceLoader.init(applicationContext)
                    PDDocument.load(staged.localFile, pwd).use { doc ->
                        doc.isAllSecurityToBeRemoved = true
                        doc.save(decFile)
                    }
                    decFile
                } catch (_: Exception) {
                    staged.localFile
                }
            } else {
                staged.localFile
            }
            currentPageIndex = 0
            withContext(Dispatchers.Main) {
                txtSelectedFile.text = staged.localFile.name
            }
            renderCurrentPage()
        }
    }

    private fun renderCurrentPage() {
        val file = renderFile ?: stagedFile ?: return
        renderJob?.cancel()
        renderJob = lifecycleScope.launch(Dispatchers.IO) {
            try {
                ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                    PdfRenderer(pfd).use { renderer ->
                        totalPages = renderer.pageCount
                        if (totalPages <= 0) return@launch
                        val idx = currentPageIndex.coerceIn(0, totalPages - 1)
                        renderer.openPage(idx).use { page ->
                            val w = 720
                            val h = ((page.height.toFloat() / page.width.coerceAtLeast(1)) * w).toInt().coerceIn(200, 1200)
                            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                            bmp.eraseColor(Color.WHITE)
                            page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                            withContext(Dispatchers.Main) {
                                val old = previewBitmap
                                imgPagePreview.setImageBitmap(bmp)
                                previewBitmap = bmp
                                old?.recycle()
                                imgPagePreview.visibility = View.VISIBLE
                                layoutPageNav.visibility = View.VISIBLE
                                txtPageInfo.text = "${idx + 1} / $totalPages"
                            }
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    Toast.makeText(this@PdfEditSignActivity, R.string.tool_error_invalid_file, Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun saveSignedPdf() {
        val file = stagedFile
        if (file == null) {
            Toast.makeText(this, R.string.tool_error_no_files, Toast.LENGTH_SHORT).show()
            return
        }
        val textNote = edtAnnotationText.text?.toString()?.trim() ?: ""
        val sigBmp = signaturePad.exportBitmap()
        if (textNote.isEmpty() && sigBmp == null) {
            Toast.makeText(this, R.string.pdf_sign_add_text, Toast.LENGTH_SHORT).show()
            return
        }

        val customName = ToolPickerHelper.readCustomOutputName(this)
        btnSave.isEnabled = false
        progressBar.visibility = View.VISIBLE

        lifecycleScope.launch(Dispatchers.IO) {
            val saveTempDir = ToolFileStagingHelper.createSessionTempDir(this@PdfEditSignActivity, "pdf_sign_out")
            var pendingOutFile: File? = null
            try {
                PDFBoxResourceLoader.init(applicationContext)
                val outDir = ToolFileStagingHelper.prepareWorkingOutputDir(
                    this@PdfEditSignActivity, outputDestination, saveTempDir
                )
                val desiredName = ToolOutputDestination.buildCustomFileName(
                    customName, "${file.nameWithoutExtension}_signed", "pdf"
                )
                val outFile = ToolFileStagingHelper.uniqueFile(outDir, desiredName).also { pendingOutFile = it }
                var acroFormFilledCount = 0

                val doc = if (resolvedPassword.isNullOrEmpty()) {
                    PDDocument.load(file)
                } else {
                    PDDocument.load(file, resolvedPassword)
                }

                doc.use { pdDoc ->
                    var filledAcroField = false
                    if (textNote.isNotEmpty()) {
                        val acroForm = pdDoc.documentCatalog.acroForm
                        if (acroForm != null) {
                            val firstTextField = acroForm.fields
                                ?.asSequence()
                                ?.filterIsInstance<PDTextField>()
                                ?.firstOrNull { !it.isReadOnly }
                            if (firstTextField != null) {
                                firstTextField.value = textNote
                                acroForm.needAppearances = true
                                filledAcroField = true
                                acroFormFilledCount = 1
                            }
                        }
                    }

                    val needCanvasOverlay = (textNote.isNotEmpty() && !filledAcroField) || sigBmp != null
                    if (needCanvasOverlay) {
                        val pageIdx = currentPageIndex.coerceIn(0, (pdDoc.numberOfPages - 1).coerceAtLeast(0))
                        val page = pdDoc.getPage(pageIdx)
                        val box = page.cropBox ?: page.mediaBox
                        val (visMatrix, visW, visH) = PdfToolboxEngine.visibleToPdfMatrix(box, page.rotation)

                        PDPageContentStream(pdDoc, page, PDPageContentStream.AppendMode.APPEND, true, true).use { cs ->
                            cs.saveGraphicsState()
                            cs.transform(visMatrix)
                            if (textNote.isNotEmpty() && !filledAcroField) {
                                val clean = PdfToolboxEngine.sanitizeWinAnsi(textNote)
                                cs.beginText()
                                cs.setFont(PDType1Font.HELVETICA, 14f)
                                cs.setNonStrokingColor(0, 0, 0)
                                cs.newLineAtOffset(48f.coerceAtMost(visW * 0.1f), 120f.coerceAtMost(visH * 0.25f))
                                cs.showText(clean)
                                cs.endText()
                            }
                            if (sigBmp != null) {
                                val pdImg = LosslessFactory.createFromImage(pdDoc, sigBmp)
                                val drawW = (visW * 0.35f).coerceIn(80f, (visW - 48f).coerceAtLeast(80f))
                                val drawH = (drawW * (sigBmp.height.toFloat() / sigBmp.width.coerceAtLeast(1)))
                                    .coerceAtMost(visH * 0.35f)
                                val margin = (minOf(visW, visH) * 0.06f).coerceIn(16f, 48f)
                                cs.drawImage(pdImg, (visW - drawW - margin).coerceAtLeast(0f), margin, drawW, drawH)
                            }
                            cs.restoreGraphicsState()
                        }
                    }
                    pdDoc.save(outFile)
                }
                sigBmp?.recycle()
                pendingOutFile = null

                val pub = ToolFileStagingHelper.publishOutputFiles(
                    this@PdfEditSignActivity, listOf(outFile), outputDestination
                )
                withContext(Dispatchers.Main) {
                    if (acroFormFilledCount > 0) {
                        Toast.makeText(
                            this@PdfEditSignActivity,
                            getString(R.string.pdf_sign_acroform_filled, acroFormFilledCount),
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                    ToolPickerHelper.showCompletionDialog(
                        this@PdfEditSignActivity,
                        pub,
                        outputDestination
                    ) { resetToolState() }
                }
            } catch (e: CancellationException) {
                sigBmp?.recycle()
                pendingOutFile?.let { runCatching { it.delete() } }
                throw e
            } catch (e: Exception) {
                sigBmp?.recycle()
                pendingOutFile?.let { runCatching { it.delete() } }
                withContext(Dispatchers.Main) {
                    Toast.makeText(this@PdfEditSignActivity, getString(R.string.tool_error_generic, e.message ?: ""), Toast.LENGTH_LONG).show()
                }
            } finally {
                ToolFileStagingHelper.cleanupDir(saveTempDir)
                withContext(Dispatchers.Main) {
                    progressBar.visibility = View.GONE
                    btnSave.isEnabled = true
                }
            }
        }
    }

    private fun resetToolState() {
        previewJob?.cancel()
        renderJob?.cancel()
        ToolFileStagingHelper.cleanupUnifiedPickerFiles(this, listOfNotNull(selectedPath))
        selectedPath = null
        stagedFile = null
        renderFile = null
        resolvedPassword = null
        ToolFileStagingHelper.cleanupDir(sessionTempDir)
        sessionTempDir = null
        currentPageIndex = 0
        totalPages = 0
        imgPagePreview.setImageDrawable(null)
        previewBitmap?.recycle()
        previewBitmap = null
        imgPagePreview.visibility = View.GONE
        layoutPageNav.visibility = View.GONE
        txtSelectedFile.setText(R.string.tool_error_no_files)
        edtAnnotationText.setText("")
        signaturePad.clear()
        ToolPickerHelper.clearOutputName(this)
    }
}
