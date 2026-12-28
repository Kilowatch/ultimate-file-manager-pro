package za.kilowatch.ultimatefilemanager.tools.pdf

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.cos.COSBase
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.multipdf.PDFMergerUtility
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.PDResources
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.graphics.blend.BlendMode
import com.tom_roush.pdfbox.pdmodel.graphics.form.PDFormXObject
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import com.tom_roush.pdfbox.pdmodel.graphics.state.PDExtendedGraphicsState
import com.tom_roush.pdfbox.pdmodel.graphics.state.RenderingMode
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.util.Matrix
import org.apache.poi.hwpf.HWPFDocument
import org.apache.poi.hwpf.extractor.WordExtractor
import org.commonmark.ext.gfm.tables.TableBlock
import org.commonmark.ext.gfm.tables.TableBody
import org.commonmark.ext.gfm.tables.TableCell
import org.commonmark.ext.gfm.tables.TableHead
import org.commonmark.ext.gfm.tables.TableRow
import org.commonmark.ext.gfm.tables.TablesExtension
import org.commonmark.node.AbstractVisitor
import org.commonmark.node.BlockQuote
import org.commonmark.node.BulletList
import org.commonmark.node.Code
import org.commonmark.node.CustomBlock
import org.commonmark.node.Emphasis
import org.commonmark.node.FencedCodeBlock
import org.commonmark.node.HardLineBreak
import org.commonmark.node.Heading
import org.commonmark.node.IndentedCodeBlock
import org.commonmark.node.Link
import org.commonmark.node.ListItem
import org.commonmark.node.OrderedList
import org.commonmark.node.Paragraph
import org.commonmark.node.SoftLineBreak
import org.commonmark.node.StrongEmphasis
import org.commonmark.node.Text
import org.commonmark.node.ThematicBreak
import org.commonmark.parser.Parser
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import za.kilowatch.ultimatefilemanager.tools.common.ToolFileStagingHelper
import za.kilowatch.ultimatefilemanager.tools.ocr.OfflineOcrEngine
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlin.math.cos
import kotlin.math.sin

/**
 * 100% offline PDF processing engine covering Merge, Split, PDF-to-Images, Watermark,
 * Crop Margins, Blank Page Detection/Removal, Extract Images, PDF-to-Word (.docx),
 * Word-to-PDF (.docx/.doc), Markdown-to-PDF, and Searchable OCR PDF.
 */
object PdfToolboxEngine {

    enum class WatermarkStyle {
        CENTERED_DIAGONAL,
        TILED,
        CORNERS
    }

    enum class PdfToDocxOutcome {
        SUCCESS,
        NO_EXTRACTABLE_TEXT,
        CANCELLED,
        FAILED
    }

    data class OcrPdfResult(
        val success: Boolean,
        val totalWords: Int
    )

    private val ILLEGAL_XML_1_0_REGEX = Regex("[\\u0000-\\u0008\\u000B\\u000C\\u000E-\\u001F\\uFFFE\\uFFFF]")

    private fun ensureInit(context: Context) {
        PDFBoxResourceLoader.init(context.applicationContext)
    }

    private fun loadDoc(file: File, password: String?): PDDocument {
        return if (password.isNullOrEmpty()) PDDocument.load(file) else PDDocument.load(file, password)
    }

    /**
     * Maps smart Unicode punctuation into WinAnsi-safe ASCII equivalents before filtering
     * unsupported characters so bullets, quotes, dashes, and ellipses never vanish into spaces.
     */
    fun sanitizeWinAnsi(text: String): String {
        val mapped = text
            .replace("\u201C", "\"")
            .replace("\u201D", "\"")
            .replace("\u201E", "\"")
            .replace("\u2018", "'")
            .replace("\u2019", "'")
            .replace("\u201A", "'")
            .replace("\u2014", "--")
            .replace("\u2013", "-")
            .replace("\u2022", "-")
            .replace("\u2026", "...")
            .replace("\u00A0", " ")
            .replace("\t", "    ")
        return mapped.map { ch ->
            if (ch.code in 32..126 || ch.code in 160..255) ch else ' '
        }.joinToString("")
    }

    /**
     * Returns `(matrix, visibleWidth, visibleHeight)` mapping upright visible page coordinates
     * `(0..visibleWidth, 0..visibleHeight)` with bottom-left `(0, 0)` into raw PDF page space,
     * properly accounting for `cropBox`, `lowerLeftX/Y`, and `page.rotation` (0/90/180/270).
     */
    fun visibleToPdfMatrix(box: PDRectangle, rotationDeg: Int): Triple<Matrix, Float, Float> {
        val rot = ((rotationDeg % 360) + 360) % 360
        return when (rot) {
            90 -> Triple(
                Matrix(0f, 1f, -1f, 0f, box.lowerLeftX + box.width, box.lowerLeftY),
                box.height,
                box.width
            )
            180 -> Triple(
                Matrix(-1f, 0f, 0f, -1f, box.lowerLeftX + box.width, box.lowerLeftY + box.height),
                box.width,
                box.height
            )
            270 -> Triple(
                Matrix(0f, -1f, 1f, 0f, box.lowerLeftX, box.lowerLeftY + box.height),
                box.height,
                box.width
            )
            else -> Triple(
                Matrix(1f, 0f, 0f, 1f, box.lowerLeftX, box.lowerLeftY),
                box.width,
                box.height
            )
        }
    }

    fun getPageCount(context: Context, input: File, password: String? = null): Int {
        ensureInit(context)
        return loadDoc(input, password).use { it.numberOfPages }
    }

    // ── 1. Merge PDFs ──────────────────────────────────────────────────────
    fun mergePdfs(
        context: Context,
        inputs: List<File>,
        output: File,
        passwords: Map<File, String> = emptyMap(),
        onProgress: (Int) -> Unit = {},
        isCancelled: () -> Boolean = { false }
    ): Boolean {
        if (inputs.size < 2) return false
        ensureInit(context)
        val tempDecryptedFiles = mutableListOf<File>()
        try {
            val merger = PDFMergerUtility()
            merger.destinationFileName = output.absolutePath
            inputs.forEachIndexed { idx, file ->
                if (isCancelled()) return false
                val pwd = passwords[file]
                val effective = if (!pwd.isNullOrEmpty()) {
                    prepareUnencryptedTemp(context, file, pwd)?.also { tempDecryptedFiles.add(it) } ?: file
                } else {
                    file
                }
                merger.addSource(effective)
                onProgress(((idx + 1) * 40) / inputs.size)
            }
            if (isCancelled()) return false
            merger.mergeDocuments(MemoryUsageSetting.setupTempFileOnly())
            if (isCancelled()) {
                output.delete()
                return false
            }
            onProgress(100)
            return output.exists() && output.length() > 0L
        } finally {
            tempDecryptedFiles.forEach { runCatching { it.delete() } }
        }
    }

    // ── 2. Split PDF ───────────────────────────────────────────────────────
    fun splitPdf(
        context: Context,
        input: File,
        pageGroups: List<List<Int>>,
        outputDir: File,
        password: String? = null,
        onProgress: (Int) -> Unit = {},
        isCancelled: () -> Boolean = { false }
    ): List<File> {
        ensureInit(context)
        val outputs = mutableListOf<File>()
        loadDoc(input, password).use { srcDoc ->
            val total = pageGroups.size.coerceAtLeast(1)
            for ((groupIdx, pages) in pageGroups.withIndex()) {
                if (isCancelled()) {
                    outputs.forEach { runCatching { it.delete() } }
                    outputs.clear()
                    break
                }
                val outFile = ToolFileStagingHelper.uniqueFile(
                    outputDir,
                    "${input.nameWithoutExtension}_part${groupIdx + 1}.pdf"
                )
                PDDocument().use { dstDoc ->
                    for (pIdx in pages) {
                        if (pIdx in 0 until srcDoc.numberOfPages) {
                            dstDoc.importPage(srcDoc.getPage(pIdx))
                        }
                    }
                    if (dstDoc.numberOfPages > 0) {
                        dstDoc.save(outFile)
                        outputs.add(outFile)
                    }
                }
                onProgress(((groupIdx + 1) * 100) / total)
            }
        }
        return outputs
    }

    // ── 3. PDF to Images ───────────────────────────────────────────────────
    fun pdfToImages(
        context: Context,
        input: File,
        outputDir: File,
        asPng: Boolean = true,
        scale: Float = 2.0f,
        password: String? = null,
        onProgress: (Int) -> Unit = {},
        isCancelled: () -> Boolean = { false }
    ): List<File> {
        ensureInit(context)
        val tempDecrypted = prepareUnencryptedTemp(context, input, password)
        val renderFile = tempDecrypted ?: input
        val outputs = mutableListOf<File>()
        try {
            ParcelFileDescriptor.open(renderFile, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                PdfRenderer(pfd).use { renderer ->
                    val count = renderer.pageCount
                    val ext = if (asPng) "png" else "jpg"
                    val fmt = if (asPng) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG
                    for (i in 0 until count) {
                        if (isCancelled()) {
                            outputs.forEach { runCatching { it.delete() } }
                            outputs.clear()
                            break
                        }
                        renderer.openPage(i).use { page ->
                            val maxSide = maxOf(page.width, page.height).coerceAtLeast(1)
                            val effectiveScale = minOf(scale, 3200f / maxSide)
                            val w = (page.width * effectiveScale).toInt().coerceAtLeast(1)
                            val h = (page.height * effectiveScale).toInt().coerceAtLeast(1)
                            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                            bmp.eraseColor(Color.WHITE)
                            page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                            val outFile = ToolFileStagingHelper.uniqueFile(
                                outputDir,
                                "${input.nameWithoutExtension}_page_${i + 1}.$ext"
                            )
                            FileOutputStream(outFile).use { out -> bmp.compress(fmt, 90, out) }
                            bmp.recycle()
                            outputs.add(outFile)
                        }
                        onProgress(((i + 1) * 100) / count.coerceAtLeast(1))
                    }
                }
            }
        } finally {
            tempDecrypted?.delete()
        }
        return outputs
    }

    // ── 4. Watermark PDF ───────────────────────────────────────────────────
    fun watermarkPdf(
        context: Context,
        input: File,
        output: File,
        text: String,
        opacity: Float = 0.40f,
        angleDeg: Float = 45f,
        password: String? = null,
        style: WatermarkStyle = WatermarkStyle.CENTERED_DIAGONAL,
        colorRgb: Int = Color.rgb(80, 80, 80),
        onProgress: (Int) -> Unit = {},
        isCancelled: () -> Boolean = { false }
    ): Boolean {
        ensureInit(context)
        val cleanText = sanitizeWinAnsi(text.trim())
        if (cleanText.isEmpty()) return false
        loadDoc(input, password).use { doc ->
            val count = doc.numberOfPages.coerceAtLeast(1)
            val font = PDType1Font.HELVETICA_BOLD
            val r = Color.red(colorRgb)
            val g = Color.green(colorRgb)
            val b = Color.blue(colorRgb)

            for (i in 0 until doc.numberOfPages) {
                if (isCancelled()) return false
                val page = doc.getPage(i)
                val box = page.cropBox ?: page.mediaBox
                val (visMatrix, visW, visH) = visibleToPdfMatrix(box, page.rotation)

                val gs = PDExtendedGraphicsState().apply {
                    nonStrokingAlphaConstant = opacity.coerceIn(0.1f, 1.0f)
                    alphaSourceFlag = false
                    blendMode = BlendMode.NORMAL
                }

                PDPageContentStream(doc, page, PDPageContentStream.AppendMode.APPEND, true, true).use { cs ->
                    cs.saveGraphicsState()
                    cs.transform(visMatrix)
                    cs.setGraphicsStateParameters(gs)
                    cs.setNonStrokingColor(r, g, b)

                    fun drawCenteredText(cx: Float, cy: Float, fontSize: Float, textW: Float, deg: Float) {
                        val rad = Math.toRadians(deg.toDouble())
                        val c = cos(rad).toFloat()
                        val s = sin(rad).toFloat()
                        val dx = -textW / 2f
                        val dy = -fontSize * 0.35f
                        val tx = cx + dx * c - dy * s
                        val ty = cy + dx * s + dy * c
                        cs.beginText()
                        cs.setFont(font, fontSize)
                        cs.setTextMatrix(Matrix(c, s, -s, c, tx, ty))
                        cs.showText(cleanText)
                        cs.endText()
                    }

                    when (style) {
                        WatermarkStyle.CENTERED_DIAGONAL -> {
                            var fontSize = (minOf(visW, visH) * 0.085f).coerceIn(18f, 180f)
                            var textW = (font.getStringWidth(cleanText) / 1000f) * fontSize
                            val maxW = visW * 0.82f
                            if (textW > maxW && textW > 0f) {
                                fontSize = (fontSize * (maxW / textW)).coerceAtLeast(10f)
                                textW = (font.getStringWidth(cleanText) / 1000f) * fontSize
                            }
                            drawCenteredText(visW / 2f, visH / 2f, fontSize, textW, angleDeg)
                        }

                        WatermarkStyle.TILED -> {
                            var fontSize = (minOf(visW, visH) * 0.045f).coerceIn(12f, 72f)
                            var textW = (font.getStringWidth(cleanText) / 1000f) * fontSize
                            val maxTileW = visW * 0.42f
                            if (textW > maxTileW && textW > 0f) {
                                fontSize = (fontSize * (maxTileW / textW)).coerceAtLeast(8f)
                                textW = (font.getStringWidth(cleanText) / 1000f) * fontSize
                            }
                            val rows = 3
                            val cols = 2
                            for (row in 0 until rows) {
                                val cy = visH * (row + 0.5f) / rows.toFloat()
                                for (col in 0 until cols) {
                                    val cx = visW * (col + 0.5f) / cols.toFloat()
                                    drawCenteredText(cx, cy, fontSize, textW, angleDeg)
                                }
                            }
                        }

                        WatermarkStyle.CORNERS -> {
                            var fontSize = (minOf(visW, visH) * 0.032f).coerceIn(10f, 36f)
                            var textW = (font.getStringWidth(cleanText) / 1000f) * fontSize
                            val maxCornerW = visW * 0.45f
                            if (textW > maxCornerW && textW > 0f) {
                                fontSize = (fontSize * (maxCornerW / textW)).coerceAtLeast(8f)
                                textW = (font.getStringWidth(cleanText) / 1000f) * fontSize
                            }
                            val margin = (minOf(visW, visH) * 0.05f).coerceAtLeast(16f)
                            // Top-left corner
                            drawCenteredText(
                                cx = margin + textW / 2f,
                                cy = visH - margin - fontSize * 0.5f,
                                fontSize = fontSize,
                                textW = textW,
                                deg = 0f
                            )
                            // Bottom-right corner
                            drawCenteredText(
                                cx = visW - margin - textW / 2f,
                                cy = margin + fontSize * 0.5f,
                                fontSize = fontSize,
                                textW = textW,
                                deg = 0f
                            )
                        }
                    }

                    cs.restoreGraphicsState()
                }
                onProgress(((i + 1) * 100) / count)
            }
            doc.save(output)
        }
        return output.exists() && output.length() > 0L
    }

    // ── 5. Crop PDF Margins ────────────────────────────────────────────────
    fun cropPdfMargins(
        context: Context,
        input: File,
        output: File,
        insetPt: Float,
        password: String? = null,
        onProgress: (Int) -> Unit = {},
        isCancelled: () -> Boolean = { false }
    ): Boolean {
        ensureInit(context)
        if (insetPt <= 0f) return false
        loadDoc(input, password).use { doc ->
            val count = doc.numberOfPages.coerceAtLeast(1)
            for (i in 0 until doc.numberOfPages) {
                if (isCancelled()) return false
                val page = doc.getPage(i)
                val cur = page.cropBox ?: page.mediaBox
                val maxInsetX = (cur.width - 36f) / 2f
                val maxInsetY = (cur.height - 36f) / 2f
                val dx = insetPt.coerceAtMost(maxInsetX.coerceAtLeast(0f))
                val dy = insetPt.coerceAtMost(maxInsetY.coerceAtLeast(0f))
                val cropped = PDRectangle(
                    cur.lowerLeftX + dx,
                    cur.lowerLeftY + dy,
                    cur.width - 2 * dx,
                    cur.height - 2 * dy
                )
                page.cropBox = cropped
                page.mediaBox = cropped
                page.trimBox = cropped
                page.bleedBox = cropped
                onProgress(((i + 1) * 100) / count)
            }
            doc.save(output)
        }
        return output.exists() && output.length() > 0L
    }

    // ── 6. Detect & Remove Blank Pages ─────────────────────────────────────
    fun detectBlankPages(
        context: Context,
        input: File,
        nonWhiteRatioThreshold: Float = 0.004f,
        password: String? = null,
        onProgress: (Int) -> Unit = {},
        isCancelled: () -> Boolean = { false }
    ): List<Int> {
        ensureInit(context)
        val tempDecrypted = prepareUnencryptedTemp(context, input, password)
        val renderFile = tempDecrypted ?: input
        val blankPages = mutableListOf<Int>()
        try {
            ParcelFileDescriptor.open(renderFile, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                PdfRenderer(pfd).use { renderer ->
                    val count = renderer.pageCount.coerceAtLeast(1)
                    for (i in 0 until renderer.pageCount) {
                        if (isCancelled()) break
                        renderer.openPage(i).use { page ->
                            val w = 160
                            val h = ((page.height.toFloat() / page.width.coerceAtLeast(1)) * w).toInt().coerceIn(80, 320)
                            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                            bmp.eraseColor(Color.WHITE)
                            page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                            val pixels = IntArray(w * h)
                            bmp.getPixels(pixels, 0, w, 0, 0, w, h)
                            bmp.recycle()
                            var darkCount = 0
                            for (px in pixels) {
                                val r = (px shr 16) and 0xFF
                                val g = (px shr 8) and 0xFF
                                val b = px and 0xFF
                                if (r < 240 || g < 240 || b < 240) darkCount++
                            }
                            if (darkCount.toFloat() / pixels.size <= nonWhiteRatioThreshold) {
                                blankPages.add(i)
                            }
                        }
                        onProgress(((i + 1) * 100) / count)
                    }
                }
            }
        } finally {
            tempDecrypted?.delete()
        }
        return blankPages
    }

    fun removePages(
        context: Context,
        input: File,
        pagesToRemove: Set<Int>,
        output: File,
        password: String? = null
    ): Boolean {
        ensureInit(context)
        loadDoc(input, password).use { doc ->
            for (idx in pagesToRemove.sortedDescending()) {
                if (idx in 0 until doc.numberOfPages && doc.numberOfPages > 1) {
                    doc.removePage(idx)
                }
            }
            doc.save(output)
        }
        return output.exists() && output.length() > 0L
    }

    // ── 7. Extract Embedded Images from PDF ────────────────────────────────
    fun extractImagesFromPdf(
        context: Context,
        input: File,
        outputDir: File,
        password: String? = null,
        onProgress: (Int) -> Unit = {},
        isCancelled: () -> Boolean = { false }
    ): List<File> {
        ensureInit(context)
        val extracted = mutableListOf<File>()
        val visited = HashSet<COSBase>()
        var imgIdx = 1

        fun scanResources(resources: PDResources?) {
            if (resources == null) return
            for (name in resources.xObjectNames) {
                if (isCancelled()) return
                val xObj = try { resources.getXObject(name) } catch (_: Exception) { null } ?: continue
                val cosObj = xObj.cosObject
                if (cosObj != null && !visited.add(cosObj)) continue

                when (xObj) {
                    is PDImageXObject -> {
                        val filters = try { xObj.stream.filters } catch (_: Exception) { null }
                        val numComponents = try { xObj.colorSpace?.numberOfComponents } catch (_: Exception) { null }
                        val isDirectJpeg = filters != null &&
                            filters.size == 1 &&
                            filters[0] == COSName.DCT_DECODE &&
                            (numComponents == 1 || numComponents == 3)

                        var savedDirect = false
                        if (isDirectJpeg) {
                            val outFile = ToolFileStagingHelper.uniqueFile(
                                outputDir,
                                "${input.nameWithoutExtension}_img_${imgIdx}.jpg"
                            )
                            try {
                                xObj.createInputStream(listOf(COSName.DCT_DECODE.name)).use { inp ->
                                    FileOutputStream(outFile).use { out -> inp.copyTo(out) }
                                }
                                if (outFile.exists() && outFile.length() > 0L) {
                                    extracted.add(outFile)
                                    imgIdx++
                                    savedDirect = true
                                } else {
                                    outFile.delete()
                                }
                            } catch (_: Exception) {
                                outFile.delete()
                            }
                        }

                        if (!savedDirect) {
                            val bmp = try { xObj.image } catch (_: Exception) { null }
                            if (bmp != null) {
                                val outFile = ToolFileStagingHelper.uniqueFile(
                                    outputDir,
                                    "${input.nameWithoutExtension}_img_${imgIdx++}.png"
                                )
                                FileOutputStream(outFile).use { out ->
                                    bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
                                }
                                bmp.recycle()
                                extracted.add(outFile)
                            }
                        }
                    }

                    is PDFormXObject -> {
                        scanResources(xObj.resources)
                    }
                }
            }
        }

        loadDoc(input, password).use { doc ->
            val count = doc.numberOfPages.coerceAtLeast(1)
            for (p in 0 until doc.numberOfPages) {
                if (isCancelled()) {
                    extracted.forEach { runCatching { it.delete() } }
                    extracted.clear()
                    break
                }
                scanResources(doc.getPage(p).resources)
                onProgress(((p + 1) * 100) / count)
            }
        }
        return extracted
    }

    // ── 8. PDF to Word (.docx direct OOXML ZIP/XML) ────────────────────────
    fun pdfToDocxWithOutcome(
        context: Context,
        input: File,
        output: File,
        password: String? = null,
        onProgress: (Int) -> Unit = {},
        isCancelled: () -> Boolean = { false }
    ): PdfToDocxOutcome {
        ensureInit(context)
        val paragraphs = mutableListOf<String>()
        loadDoc(input, password).use { doc ->
            val stripper = PDFTextStripper()
            val count = doc.numberOfPages.coerceAtLeast(1)
            for (p in 1..doc.numberOfPages) {
                if (isCancelled()) return PdfToDocxOutcome.CANCELLED
                stripper.startPage = p
                stripper.endPage = p
                val text = stripper.getText(doc) ?: ""
                paragraphs.addAll(text.lines())
                if (p < doc.numberOfPages) paragraphs.add("")
                onProgress((p * 80) / count)
            }
        }

        if (paragraphs.all { it.isBlank() }) {
            return PdfToDocxOutcome.NO_EXTRACTABLE_TEXT
        }

        val bodyXml = buildString {
            append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>")
            append("<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:body>")
            for (line in paragraphs) {
                val escaped = xmlEscape(line)
                append("<w:p><w:r><w:t xml:space=\"preserve\">").append(escaped).append("</w:t></w:r></w:p>")
            }
            append("<w:sectPr/></w:body></w:document>")
        }

        val contentTypes = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
  <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
  <Default Extension="xml" ContentType="application/xml"/>
  <Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/>
  <Override PartName="/word/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.styles+xml"/>
</Types>"""

        val rels = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/>
</Relationships>"""

        val docRels = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/>
</Relationships>"""

        val stylesXml = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<w:styles xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
  <w:style w:type="paragraph" w:default="1" w:styleId="Normal">
    <w:name w:val="Normal"/>
    <w:rPr>
      <w:rFonts w:ascii="Calibri" w:hAnsi="Calibri"/>
      <w:sz w:val="22"/>
    </w:rPr>
  </w:style>
</w:styles>"""

        ZipOutputStream(FileOutputStream(output)).use { zos ->
            writeZipEntry(zos, "[Content_Types].xml", contentTypes)
            writeZipEntry(zos, "_rels/.rels", rels)
            writeZipEntry(zos, "word/_rels/document.xml.rels", docRels)
            writeZipEntry(zos, "word/styles.xml", stylesXml)
            writeZipEntry(zos, "word/document.xml", bodyXml)
        }
        onProgress(100)
        return if (output.exists() && output.length() > 0L) PdfToDocxOutcome.SUCCESS else PdfToDocxOutcome.FAILED
    }

    fun pdfToDocx(
        context: Context,
        input: File,
        output: File,
        password: String? = null,
        onProgress: (Int) -> Unit = {},
        isCancelled: () -> Boolean = { false }
    ): Boolean {
        return pdfToDocxWithOutcome(context, input, output, password, onProgress, isCancelled) == PdfToDocxOutcome.SUCCESS
    }

    // ── 9. Word (.docx / .doc) to PDF ──────────────────────────────────────
    fun wordToPdf(
        context: Context,
        input: File,
        output: File,
        onProgress: (Int) -> Unit = {},
        isCancelled: () -> Boolean = { false }
    ): Boolean {
        ensureInit(context)
        val header = ByteArray(4)
        val bytesRead = try {
            FileInputStream(input).use { it.read(header) }
        } catch (_: Exception) {
            0
        }
        val isZip = bytesRead >= 2 && header[0] == 0x50.toByte() && header[1] == 0x4B.toByte()
        val isOle2 = bytesRead >= 4 &&
            header[0] == 0xD0.toByte() && header[1] == 0xCF.toByte() &&
            header[2] == 0x11.toByte() && header[3] == 0xE0.toByte()

        val lines = mutableListOf<StyledLine>()
        if (isZip || (!isOle2 && input.extension.equals("docx", ignoreCase = true))) {
            ZipFile(input).use { zip ->
                val entry = zip.getEntry("word/document.xml") ?: return false
                zip.getInputStream(entry).use { stream ->
                    val factory = XmlPullParserFactory.newInstance()
                    factory.isNamespaceAware = true
                    val parser = factory.newPullParser()
                    parser.setInput(stream, "UTF-8")

                    val currentPara = StringBuilder()
                    var currentFontSize = 11f
                    var currentBold = false
                    var inTableRow = false
                    var inTableCell = false
                    val rowCells = mutableListOf<String>()
                    val cellBuf = StringBuilder()

                    fun getValAttr(): String? {
                        for (i in 0 until parser.attributeCount) {
                            if (parser.getAttributeName(i) == "val") {
                                return parser.getAttributeValue(i)
                            }
                        }
                        return null
                    }

                    var event = parser.eventType
                    while (event != XmlPullParser.END_DOCUMENT) {
                        if (isCancelled()) return false
                        when (event) {
                            XmlPullParser.START_TAG -> when (parser.name) {
                                "tr" -> {
                                    inTableRow = true
                                    rowCells.clear()
                                }
                                "tc" -> {
                                    inTableCell = true
                                    cellBuf.setLength(0)
                                }
                                "p" -> {
                                    currentPara.setLength(0)
                                    currentFontSize = 11f
                                    currentBold = false
                                }
                                "pStyle" -> {
                                    val styleVal = getValAttr()?.lowercase().orEmpty()
                                    when {
                                        styleVal == "title" || styleVal.startsWith("heading1") || styleVal == "heading 1" -> {
                                            currentFontSize = 18f
                                            currentBold = true
                                        }
                                        styleVal.startsWith("heading2") || styleVal == "heading 2" -> {
                                            currentFontSize = 15f
                                            currentBold = true
                                        }
                                        styleVal.startsWith("heading3") || styleVal == "heading 3" -> {
                                            currentFontSize = 13f
                                            currentBold = true
                                        }
                                        styleVal.startsWith("heading") -> {
                                            currentFontSize = 12f
                                            currentBold = true
                                        }
                                    }
                                }
                                "b" -> {
                                    val v = getValAttr()?.lowercase()
                                    if (v != "0" && v != "false") {
                                        currentBold = true
                                    }
                                }
                                "br" -> {
                                    if (inTableCell) {
                                        if (cellBuf.isNotEmpty()) cellBuf.append(' ')
                                    } else {
                                        lines.add(StyledLine(currentPara.toString(), currentFontSize, currentBold))
                                        currentPara.setLength(0)
                                    }
                                }
                                "tab" -> {
                                    currentPara.append("    ")
                                }
                                "t" -> {
                                    currentPara.append(parser.nextText())
                                }
                            }
                            XmlPullParser.END_TAG -> when (parser.name) {
                                "p" -> {
                                    if (inTableCell) {
                                        if (currentPara.isNotEmpty()) {
                                            if (cellBuf.isNotEmpty()) cellBuf.append(' ')
                                            cellBuf.append(currentPara)
                                        }
                                    } else {
                                        lines.add(StyledLine(currentPara.toString(), currentFontSize, currentBold))
                                    }
                                    currentPara.setLength(0)
                                }
                                "tc" -> {
                                    if (inTableRow) {
                                        rowCells.add(cellBuf.toString().trim())
                                    }
                                    cellBuf.setLength(0)
                                    inTableCell = false
                                }
                                "tr" -> {
                                    if (rowCells.isNotEmpty()) {
                                        lines.add(StyledLine(rowCells.joinToString(" | "), 10.5f, false))
                                    }
                                    rowCells.clear()
                                    inTableRow = false
                                }
                            }
                        }
                        event = parser.next()
                    }
                }
            }
        } else {
            FileInputStream(input).use { fis ->
                HWPFDocument(fis).use { doc ->
                    WordExtractor(doc).use { extractor ->
                        extractor.paragraphText.forEach { para ->
                            lines.add(StyledLine(para.replace("\r", "").replace("\n", ""), 11f, false))
                        }
                    }
                }
            }
        }
        onProgress(50)
        val ok = renderStyledLinesToPdf(lines, output, isCancelled)
        onProgress(100)
        return ok
    }

    // ── 10. Markdown to PDF ────────────────────────────────────────────────
    fun markdownToPdf(
        context: Context,
        input: File,
        output: File,
        onProgress: (Int) -> Unit = {},
        isCancelled: () -> Boolean = { false }
    ): Boolean {
        ensureInit(context)
        val raw = input.readText(Charsets.UTF_8)
        val parser = Parser.builder()
            .extensions(listOf(TablesExtension.create()))
            .build()
        val root = parser.parse(raw)
        val styledLines = mutableListOf<StyledLine>()

        root.accept(object : AbstractVisitor() {
            override fun visit(heading: Heading) {
                val sb = StringBuilder()
                collectInline(heading, sb)
                val size = when (heading.level) {
                    1 -> 20f
                    2 -> 16f
                    3 -> 14f
                    else -> 12f
                }
                styledLines.add(StyledLine("", 6f, false))
                sb.toString().split('\n').forEach { part ->
                    styledLines.add(StyledLine(part, size, true))
                }
                styledLines.add(StyledLine("", 4f, false))
            }

            override fun visit(paragraph: Paragraph) {
                val sb = StringBuilder()
                collectInline(paragraph, sb)
                sb.toString().split('\n').forEach { part ->
                    styledLines.add(StyledLine(part, 11f, false))
                }
                styledLines.add(StyledLine("", 4f, false))
            }

            override fun visit(thematicBreak: ThematicBreak) {
                styledLines.add(StyledLine("", 4f, false))
                styledLines.add(StyledLine("------------------------------------------------------------", 10f, false))
                styledLines.add(StyledLine("", 4f, false))
            }

            override fun visit(bulletList: BulletList) {
                var child = bulletList.firstChild
                while (child != null) {
                    if (child is ListItem) {
                        val sb = StringBuilder()
                        collectInline(child, sb)
                        val parts = sb.toString().split('\n')
                        parts.forEachIndexed { i, part ->
                            val prefix = if (i == 0) "- " else "  "
                            styledLines.add(StyledLine("$prefix$part", 11f, false))
                        }
                    }
                    child = child.next
                }
                styledLines.add(StyledLine("", 4f, false))
            }

            override fun visit(orderedList: OrderedList) {
                var idx = orderedList.startNumber
                var child = orderedList.firstChild
                while (child != null) {
                    if (child is ListItem) {
                        val sb = StringBuilder()
                        collectInline(child, sb)
                        val parts = sb.toString().split('\n')
                        val numPrefix = "${idx++}. "
                        parts.forEachIndexed { i, part ->
                            val prefix = if (i == 0) numPrefix else "   "
                            styledLines.add(StyledLine("$prefix$part", 11f, false))
                        }
                    }
                    child = child.next
                }
                styledLines.add(StyledLine("", 4f, false))
            }

            override fun visit(fencedCodeBlock: FencedCodeBlock) {
                fencedCodeBlock.literal.lines().forEach { line ->
                    styledLines.add(StyledLine("  $line", 9.5f, false, isCode = true))
                }
                styledLines.add(StyledLine("", 4f, false))
            }

            override fun visit(indentedCodeBlock: IndentedCodeBlock) {
                indentedCodeBlock.literal.lines().forEach { line ->
                    styledLines.add(StyledLine("  $line", 9.5f, false, isCode = true))
                }
                styledLines.add(StyledLine("", 4f, false))
            }

            override fun visit(blockQuote: BlockQuote) {
                val sb = StringBuilder()
                collectInline(blockQuote, sb)
                sb.toString().split('\n').forEach { part ->
                    styledLines.add(StyledLine("> $part", 11f, false))
                }
                styledLines.add(StyledLine("", 4f, false))
            }

            override fun visit(customBlock: CustomBlock) {
                if (customBlock is TableBlock) {
                    var section = customBlock.firstChild
                    while (section != null) {
                        val isHeader = section is TableHead
                        if (section is TableHead || section is TableBody) {
                            var row = section.firstChild
                            while (row != null) {
                                if (row is TableRow) {
                                    val cells = mutableListOf<String>()
                                    var cell = row.firstChild
                                    while (cell != null) {
                                        if (cell is TableCell) {
                                            val cb = StringBuilder()
                                            collectInline(cell, cb)
                                            cells.add(cb.toString().replace('\n', ' ').trim())
                                        }
                                        cell = cell.next
                                    }
                                    if (cells.isNotEmpty()) {
                                        styledLines.add(StyledLine(cells.joinToString(" | "), 10f, bold = isHeader))
                                    }
                                }
                                row = row.next
                            }
                            if (isHeader) {
                                styledLines.add(StyledLine("------------------------------------------------------------", 9f, false))
                            }
                        }
                        section = section.next
                    }
                    styledLines.add(StyledLine("", 4f, false))
                } else {
                    super.visit(customBlock)
                }
            }

            private fun collectInline(node: org.commonmark.node.Node, sb: StringBuilder) {
                var child = node.firstChild
                while (child != null) {
                    when (child) {
                        is Text -> sb.append(child.literal)
                        is Code -> sb.append(child.literal)
                        is SoftLineBreak -> sb.append(' ')
                        is HardLineBreak -> sb.append('\n')
                        is Link -> {
                            val labelSb = StringBuilder()
                            collectInline(child, labelSb)
                            val label = labelSb.toString()
                            sb.append(label)
                            val dest = child.destination
                            if (!dest.isNullOrBlank() && dest != label) {
                                sb.append(" (").append(dest).append(')')
                            }
                        }
                        is StrongEmphasis, is Emphasis -> collectInline(child, sb)
                        else -> collectInline(child, sb)
                    }
                    child = child.next
                }
            }
        })

        onProgress(50)
        val ok = renderStyledLinesToPdf(styledLines, output, isCancelled)
        onProgress(100)
        return ok
    }

    // ── 11. Make PDF Searchable with Offline OCR ───────────────────────────
    fun makeSearchablePdfWithResult(
        context: Context,
        input: File,
        output: File,
        password: String? = null,
        onProgress: (Int) -> Unit = {},
        isCancelled: () -> Boolean = { false }
    ): OcrPdfResult {
        ensureInit(context)
        val tempDecrypted = prepareUnencryptedTemp(context, input, password)
        val renderFile = tempDecrypted ?: input
        var totalWords = 0
        try {
            loadDoc(input, password).use { doc ->
                ParcelFileDescriptor.open(renderFile, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                    PdfRenderer(pfd).use { renderer ->
                        val pageCount = minOf(doc.numberOfPages, renderer.pageCount)
                        val count = pageCount.coerceAtLeast(1)
                        val font = PDType1Font.HELVETICA
                        for (i in 0 until pageCount) {
                            if (isCancelled()) return OcrPdfResult(false, totalWords)
                            renderer.openPage(i).use { rPage ->
                                val maxSide = maxOf(rPage.width, rPage.height).coerceAtLeast(1)
                                val effectiveScale = minOf(2.0f, 2400f / maxSide)
                                val bmpW = (rPage.width * effectiveScale).toInt().coerceAtLeast(1)
                                val bmpH = (rPage.height * effectiveScale).toInt().coerceAtLeast(1)
                                val bmp = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888)
                                bmp.eraseColor(Color.WHITE)
                                rPage.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)

                                val words = OfflineOcrEngine.extractWordBoxes(context, bmp)
                                bmp.recycle()

                                if (words.isNotEmpty()) {
                                    totalWords += words.size
                                    val pdPage = doc.getPage(i)
                                    val box = pdPage.cropBox ?: pdPage.mediaBox
                                    val (visMatrix, visW, visH) = visibleToPdfMatrix(box, pdPage.rotation)
                                    val sx = visW / bmpW.toFloat()
                                    val sy = visH / bmpH.toFloat()
                                    PDPageContentStream(doc, pdPage, PDPageContentStream.AppendMode.APPEND, true, true).use { cs ->
                                        cs.saveGraphicsState()
                                        cs.transform(visMatrix)
                                        cs.setRenderingMode(RenderingMode.NEITHER)
                                        for (w in words) {
                                            val clean = sanitizeWinAnsi(w.text)
                                            if (clean.isBlank()) continue
                                            val fontSize = (w.boundingBox.height() * sy).coerceIn(4f, 72f)
                                            val pdfX = w.boundingBox.left * sx
                                            val pdfY = visH - (w.boundingBox.bottom * sy)
                                            cs.beginText()
                                            cs.setFont(font, fontSize)
                                            cs.newLineAtOffset(pdfX, pdfY)
                                            cs.showText(clean)
                                            cs.endText()
                                        }
                                        cs.restoreGraphicsState()
                                    }
                                }
                            }
                            onProgress(((i + 1) * 100) / count)
                        }
                    }
                }
                doc.save(output)
            }
            val ok = output.exists() && output.length() > 0L
            return OcrPdfResult(ok, totalWords)
        } finally {
            tempDecrypted?.delete()
        }
    }

    fun makeSearchablePdf(
        context: Context,
        input: File,
        output: File,
        password: String? = null,
        onProgress: (Int) -> Unit = {},
        isCancelled: () -> Boolean = { false }
    ): Boolean {
        return makeSearchablePdfWithResult(context, input, output, password, onProgress, isCancelled).success
    }

    // ── Helpers ────────────────────────────────────────────────────────────
    private data class StyledLine(
        val text: String,
        val fontSize: Float,
        val bold: Boolean,
        val isCode: Boolean = false
    )

    private fun renderStyledLinesToPdf(
        lines: List<StyledLine>,
        output: File,
        isCancelled: () -> Boolean
    ): Boolean {
        val marginX = 48f
        val marginY = 48f
        val pageW = PDRectangle.A4.width
        val pageH = PDRectangle.A4.height
        val usableW = pageW - 2 * marginX

        PDDocument().use { doc ->
            var page = PDPage(PDRectangle.A4)
            doc.addPage(page)
            var cs = PDPageContentStream(doc, page)
            var y = pageH - marginY

            try {
                for (item in lines) {
                    if (isCancelled()) return false
                    val font = when {
                        item.isCode -> PDType1Font.COURIER
                        item.bold -> PDType1Font.HELVETICA_BOLD
                        else -> PDType1Font.HELVETICA
                    }
                    val leading = item.fontSize * 1.4f
                    val wrapped = wrapLineByFontWidth(sanitizeWinAnsi(item.text), font, item.fontSize, usableW)
                    for (wl in wrapped) {
                        if (y - leading < marginY) {
                            cs.close()
                            page = PDPage(PDRectangle.A4)
                            doc.addPage(page)
                            cs = PDPageContentStream(doc, page)
                            y = pageH - marginY
                        }
                        if (wl.isNotEmpty()) {
                            cs.beginText()
                            cs.setFont(font, item.fontSize)
                            cs.newLineAtOffset(marginX, y - item.fontSize)
                            cs.showText(wl)
                            cs.endText()
                        }
                        y -= leading
                    }
                }
            } finally {
                cs.close()
            }
            doc.save(output)
        }
        return output.exists() && output.length() > 0L
    }

    private fun wrapLineByFontWidth(
        text: String,
        font: PDType1Font,
        fontSize: Float,
        maxWidthPt: Float
    ): List<String> {
        if (text.isEmpty()) return listOf("")
        val result = mutableListOf<String>()
        val words = text.split(' ')
        val current = StringBuilder()
        for (word in words) {
            val candidate = if (current.isEmpty()) word else "$current $word"
            val width = (font.getStringWidth(candidate) / 1000f) * fontSize
            if (width <= maxWidthPt) {
                current.setLength(0)
                current.append(candidate)
            } else {
                if (current.isNotEmpty()) {
                    result.add(current.toString())
                    current.setLength(0)
                }
                if ((font.getStringWidth(word) / 1000f) * fontSize > maxWidthPt) {
                    val chunk = StringBuilder()
                    for (ch in word) {
                        val test = chunk.toString() + ch
                        if ((font.getStringWidth(test) / 1000f) * fontSize > maxWidthPt && chunk.isNotEmpty()) {
                            result.add(chunk.toString())
                            chunk.setLength(0)
                        }
                        chunk.append(ch)
                    }
                    current.append(chunk)
                } else {
                    current.append(word)
                }
            }
        }
        result.add(current.toString())
        return result
    }

    private fun prepareUnencryptedTemp(context: Context, input: File, password: String?): File? {
        if (password.isNullOrEmpty()) return null
        val tmp = File(context.cacheDir, "pdf_dec_${System.currentTimeMillis()}_${System.nanoTime()}.pdf")
        return try {
            PDDocument.load(input, password).use { doc ->
                doc.isAllSecurityToBeRemoved = true
                doc.save(tmp)
            }
            tmp
        } catch (e: Exception) {
            tmp.delete()
            throw e
        }
    }

    private fun writeZipEntry(zos: ZipOutputStream, name: String, content: String) {
        zos.putNextEntry(ZipEntry(name))
        zos.write(content.toByteArray(Charsets.UTF_8))
        zos.closeEntry()
    }

    private fun xmlEscape(s: String): String = ILLEGAL_XML_1_0_REGEX.replace(s, "")
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&apos;")
}
