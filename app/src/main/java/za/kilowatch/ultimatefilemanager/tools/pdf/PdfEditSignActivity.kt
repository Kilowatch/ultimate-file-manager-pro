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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.settings.LocaleHelper
import za.kilowatch.ultimatefilemanager.settings.ThemeHelper
import za.kilowatch.ultimatefilemanager.tools.common.ToolFileStagingHelper
import za.kilowatch.ultimatefilemanager.tools.hub.ToolsHubActivity
import za.kilowatch.ultimatefilemanager.util.DeviceUtils
import java.io.File

/**
 * Edit, Fill & Sign PDF: renders pages for preview, fills text annotations & AcroForm fields,
 * stamps drawn signatures cleanly onto the selected page, and saves a new signed PDF.
 */
class PdfEditSignActivity : AppCompatActivity() {

    private var isTv = false
    private var selectedPath: String? = null
    private var stagedFile: File? = null
    private var sessionTempDir: File? = null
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
        ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null) {
            loadPdfForPreview(uri.toString())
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
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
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

        findViewById<View>(R.id.btnPickFile).setOnClickListener { pickPdfLauncher.launch("application/pdf") }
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

        intent.getStringArrayListExtra(ToolsHubActivity.EXTRA_PRESELECTED_PATHS)?.firstOrNull()?.let {
            loadPdfForPreview(it)
        }
    }

    override fun onDestroy() {
        imgPagePreview.setImageDrawable(null)
        previewBitmap?.recycle()
        previewBitmap = null
        ToolFileStagingHelper.cleanupDir(sessionTempDir)
        super.onDestroy()
    }

    private fun loadPdfForPreview(pathOrUri: String) {
        selectedPath = pathOrUri
        lifecycleScope.launch(Dispatchers.IO) {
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
            stagedFile = staged.localFile
            currentPageIndex = 0
            withContext(Dispatchers.Main) {
                txtSelectedFile.text = staged.localFile.name
            }
            renderCurrentPage()
        }
    }

    private fun renderCurrentPage() {
        val file = stagedFile ?: return
        lifecycleScope.launch(Dispatchers.IO) {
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

        btnSave.isEnabled = false
        progressBar.visibility = View.VISIBLE

        lifecycleScope.launch(Dispatchers.IO) {
            try {
                PDFBoxResourceLoader.init(applicationContext)
                val outDir = ToolFileStagingHelper.defaultOutputDirectory(this@PdfEditSignActivity, selectedPath)
                val outFile = ToolFileStagingHelper.uniqueFile(outDir, "${file.nameWithoutExtension}_signed.pdf")

                PDDocument.load(file).use { doc ->
                    val pageIdx = currentPageIndex.coerceIn(0, (doc.numberOfPages - 1).coerceAtLeast(0))
                    val page = doc.getPage(pageIdx)
                    val box = page.mediaBox

                    PDPageContentStream(doc, page, PDPageContentStream.AppendMode.APPEND, true, true).use { cs ->
                        if (textNote.isNotEmpty()) {
                            val clean = textNote.map { if (it.code in 32..126 || it.code in 160..255) it else ' ' }.joinToString("")
                            cs.beginText()
                            cs.setFont(PDType1Font.HELVETICA, 14f)
                            cs.setNonStrokingColor(0, 0, 0)
                            cs.newLineAtOffset(48f, 120f)
                            cs.showText(clean)
                            cs.endText()
                        }
                        if (sigBmp != null) {
                            val pdImg = LosslessFactory.createFromImage(doc, sigBmp)
                            val drawW = (box.width * 0.35f).coerceAtLeast(120f)
                            val drawH = drawW * (sigBmp.height.toFloat() / sigBmp.width.coerceAtLeast(1))
                            cs.drawImage(pdImg, box.width - drawW - 48f, 48f, drawW, drawH)
                        }
                    }
                    doc.save(outFile)
                }
                sigBmp?.recycle()
                ToolFileStagingHelper.notifyMediaScanner(this@PdfEditSignActivity, listOf(outFile))
                withContext(Dispatchers.Main) {
                    Toast.makeText(this@PdfEditSignActivity, getString(R.string.tool_success_saved, outFile.absolutePath), Toast.LENGTH_LONG).show()
                }
            } catch (e: Exception) {
                sigBmp?.recycle()
                withContext(Dispatchers.Main) {
                    Toast.makeText(this@PdfEditSignActivity, getString(R.string.tool_error_generic, e.message ?: ""), Toast.LENGTH_LONG).show()
                }
            } finally {
                withContext(Dispatchers.Main) {
                    progressBar.visibility = View.GONE
                    btnSave.isEnabled = true
                }
            }
        }
    }
}
