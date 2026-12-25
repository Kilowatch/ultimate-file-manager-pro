package za.kilowatch.ultimatefilemanager.tools.pdf

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.multipdf.PDFMergerUtility
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import com.tom_roush.pdfbox.pdmodel.graphics.state.PDExtendedGraphicsState
import com.tom_roush.pdfbox.pdmodel.graphics.state.RenderingMode
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.util.Matrix
import org.apache.poi.hwpf.HWPFDocument
import org.apache.poi.hwpf.extractor.WordExtractor
import org.commonmark.ext.gfm.tables.TablesExtension
import org.commonmark.node.AbstractVisitor
import org.commonmark.node.BlockQuote
import org.commonmark.node.BulletList
import org.commonmark.node.Code
import org.commonmark.node.FencedCodeBlock
import org.commonmark.node.Heading
import org.commonmark.node.IndentedCodeBlock
import org.commonmark.node.ListItem
import org.commonmark.node.OrderedList
import org.commonmark.node.Paragraph
import org.commonmark.node.SoftLineBreak
import org.commonmark.node.Text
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

/**
 * 100% offline PDF processing engine covering Merge, Split, PDF-to-Images, Watermark,
 * Crop Margins, Blank Page Detection/Removal, Extract Images, PDF-to-Word (.docx),
 * Word-to-PDF (.docx/.doc), Markdown-to-PDF, and Searchable OCR PDF.
 */
object PdfToolboxEngine {

    private fun ensureInit(context: Context) {
        PDFBoxResourceLoader.init(context.applicationContext)
    }

    private fun loadDoc(file: File, password: String?): PDDocument {
        return if (password.isNullOrEmpty()) PDDocument.load(file) else PDDocument.load(file, password)
    }

    private fun sanitizeWinAnsi(text: String): String {
        return text.map { ch ->
            if (ch.code in 32..126 || ch.code in 160..255) ch else ' '
        }.joinToString("")
    }

    // ── 1. Merge PDFs ──────────────────────────────────────────────────────
    fun mergePdfs(
        context: Context,
        inputs: List<File>,
        output: File,
        onProgress: (Int) -> Unit = {},
        isCancelled: () -> Boolean = { false }
    ): Boolean {
        if (inputs.size < 2) return false
        ensureInit(context)
        val merger = PDFMergerUtility()
        merger.destinationFileName = output.absolutePath
        inputs.forEachIndexed { idx, file ->
            if (isCancelled()) return false
            merger.addSource(file)
            onProgress(((idx + 1) * 40) / inputs.size)
        }
        merger.mergeDocuments(null)
        onProgress(100)
        return output.exists() && output.length() > 0L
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
                if (isCancelled()) break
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
                        if (isCancelled()) break
                        renderer.openPage(i).use { page ->
                            val w = (page.width * scale).toInt().coerceIn(1, 3200)
                            val h = (page.height * scale).toInt().coerceIn(1, 3200)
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
        opacity: Float = 0.25f,
        angleDeg: Float = 45f,
        password: String? = null,
        onProgress: (Int) -> Unit = {},
        isCancelled: () -> Boolean = { false }
    ): Boolean {
        ensureInit(context)
        val cleanText = sanitizeWinAnsi(text.trim())
        if (cleanText.isEmpty()) return false
        loadDoc(input, password).use { doc ->
            val count = doc.numberOfPages.coerceAtLeast(1)
            val font = PDType1Font.HELVETICA_BOLD
            val fontSize = 48f
            val rad = Math.toRadians(angleDeg.toDouble())
            for (i in 0 until doc.numberOfPages) {
                if (isCancelled()) return false
                val page = doc.getPage(i)
                val box = page.mediaBox
                val gs = PDExtendedGraphicsState().apply {
                    nonStrokingAlphaConstant = opacity.coerceIn(0.05f, 1.0f)
                }
                PDPageContentStream(doc, page, PDPageContentStream.AppendMode.APPEND, true, true).use { cs ->
                    cs.setGraphicsStateParameters(gs)
                    cs.setNonStrokingColor(128, 128, 128)
                    cs.beginText()
                    cs.setFont(font, fontSize)
                    val cx = box.width / 2f
                    val cy = box.height / 2f
                    val textW = (font.getStringWidth(cleanText) / 1000f) * fontSize
                    val m = Matrix.getRotateInstance(rad, cx - textW / 3f, cy)
                    cs.setTextMatrix(m)
                    cs.showText(cleanText)
                    cs.endText()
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
        val inset = insetPt.coerceAtLeast(0f)
        loadDoc(input, password).use { doc ->
            val count = doc.numberOfPages.coerceAtLeast(1)
            for (i in 0 until doc.numberOfPages) {
                if (isCancelled()) return false
                val page = doc.getPage(i)
                val cur = page.cropBox ?: page.mediaBox
                val maxInsetX = (cur.width - 36f) / 2f
                val maxInsetY = (cur.height - 36f) / 2f
                val dx = inset.coerceAtMost(maxInsetX.coerceAtLeast(0f))
                val dy = inset.coerceAtMost(maxInsetY.coerceAtLeast(0f))
                val cropped = PDRectangle(
                    cur.lowerLeftX + dx,
                    cur.lowerLeftY + dy,
                    cur.width - 2 * dx,
                    cur.height - 2 * dy
                )
                page.cropBox = cropped
                page.mediaBox = cropped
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
            // Remove in descending index order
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
        loadDoc(input, password).use { doc ->
            val count = doc.numberOfPages.coerceAtLeast(1)
            var imgIdx = 1
            for (p in 0 until doc.numberOfPages) {
                if (isCancelled()) break
                val resources = doc.getPage(p).resources
                if (resources != null) {
                    for (name in resources.xObjectNames) {
                        if (isCancelled()) break
                        val xObj = try { resources.getXObject(name) } catch (_: Exception) { null }
                        if (xObj is PDImageXObject) {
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
                }
                onProgress(((p + 1) * 100) / count)
            }
        }
        return extracted
    }

    // ── 8. PDF to Word (.docx direct OOXML ZIP/XML) ────────────────────────
    fun pdfToDocx(
        context: Context,
        input: File,
        output: File,
        password: String? = null,
        onProgress: (Int) -> Unit = {},
        isCancelled: () -> Boolean = { false }
    ): Boolean {
        ensureInit(context)
        val paragraphs = mutableListOf<String>()
        loadDoc(input, password).use { doc ->
            val stripper = PDFTextStripper()
            val count = doc.numberOfPages.coerceAtLeast(1)
            for (p in 1..doc.numberOfPages) {
                if (isCancelled()) return false
                stripper.startPage = p
                stripper.endPage = p
                val text = stripper.getText(doc) ?: ""
                paragraphs.addAll(text.lines())
                if (p < doc.numberOfPages) paragraphs.add("")
                onProgress((p * 80) / count)
            }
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
</Types>"""

        val rels = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/>
</Relationships>"""

        ZipOutputStream(FileOutputStream(output)).use { zos ->
            writeZipEntry(zos, "[Content_Types].xml", contentTypes)
            writeZipEntry(zos, "_rels/.rels", rels)
            writeZipEntry(zos, "word/document.xml", bodyXml)
        }
        onProgress(100)
        return output.exists() && output.length() > 0L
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
        val ext = input.extension.lowercase()
        val lines = mutableListOf<StyledLine>()
        if (ext == "docx") {
            ZipFile(input).use { zip ->
                val entry = zip.getEntry("word/document.xml") ?: return false
                zip.getInputStream(entry).use { stream ->
                    val factory = XmlPullParserFactory.newInstance()
                    factory.isNamespaceAware = true
                    val parser = factory.newPullParser()
                    parser.setInput(stream, "UTF-8")
                    val currentPara = StringBuilder()
                    var event = parser.eventType
                    while (event != XmlPullParser.END_DOCUMENT) {
                        if (isCancelled()) return false
                        when (event) {
                            XmlPullParser.START_TAG -> if (parser.name == "t") {
                                currentPara.append(parser.nextText())
                            }
                            XmlPullParser.END_TAG -> if (parser.name == "p") {
                                lines.add(StyledLine(currentPara.toString(), 11f, false))
                                currentPara.clear()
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
                styledLines.add(StyledLine(sb.toString(), size, true))
                styledLines.add(StyledLine("", 4f, false))
            }

            override fun visit(paragraph: Paragraph) {
                val sb = StringBuilder()
                collectInline(paragraph, sb)
                styledLines.add(StyledLine(sb.toString(), 11f, false))
                styledLines.add(StyledLine("", 4f, false))
            }

            override fun visit(bulletList: BulletList) {
                var child = bulletList.firstChild
                while (child != null) {
                    if (child is ListItem) {
                        val sb = StringBuilder("• ")
                        collectInline(child, sb)
                        styledLines.add(StyledLine(sb.toString(), 11f, false))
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
                        val sb = StringBuilder("${idx++}. ")
                        collectInline(child, sb)
                        styledLines.add(StyledLine(sb.toString(), 11f, false))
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
                val sb = StringBuilder("> ")
                collectInline(blockQuote, sb)
                styledLines.add(StyledLine(sb.toString(), 11f, false))
            }

            private fun collectInline(node: org.commonmark.node.Node, sb: StringBuilder) {
                var child = node.firstChild
                while (child != null) {
                    when (child) {
                        is Text -> sb.append(child.literal)
                        is Code -> sb.append(child.literal)
                        is SoftLineBreak -> sb.append(' ')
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
    fun makeSearchablePdf(
        context: Context,
        input: File,
        output: File,
        password: String? = null,
        onProgress: (Int) -> Unit = {},
        isCancelled: () -> Boolean = { false }
    ): Boolean {
        ensureInit(context)
        val tempDecrypted = prepareUnencryptedTemp(context, input, password)
        val renderFile = tempDecrypted ?: input
        try {
            loadDoc(input, password).use { doc ->
                ParcelFileDescriptor.open(renderFile, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                    PdfRenderer(pfd).use { renderer ->
                        val count = minOf(doc.numberOfPages, renderer.pageCount).coerceAtLeast(1)
                        val font = PDType1Font.HELVETICA
                        for (i in 0 until minOf(doc.numberOfPages, renderer.pageCount)) {
                            if (isCancelled()) return false
                            renderer.openPage(i).use { rPage ->
                                val scale = 2.0f
                                val bmpW = (rPage.width * scale).toInt().coerceIn(1, 2400)
                                val bmpH = (rPage.height * scale).toInt().coerceIn(1, 2400)
                                val bmp = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888)
                                bmp.eraseColor(Color.WHITE)
                                rPage.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)

                                val words = OfflineOcrEngine.extractWordBoxes(context, bmp)
                                bmp.recycle()

                                if (words.isNotEmpty()) {
                                    val pdPage = doc.getPage(i)
                                    val box = pdPage.mediaBox
                                    val sx = box.width / bmpW.toFloat()
                                    val sy = box.height / bmpH.toFloat()
                                    PDPageContentStream(doc, pdPage, PDPageContentStream.AppendMode.APPEND, true, true).use { cs ->
                                        cs.setRenderingMode(RenderingMode.NEITHER)
                                        for (w in words) {
                                            val clean = sanitizeWinAnsi(w.text)
                                            if (clean.isBlank()) continue
                                            val fontSize = (w.boundingBox.height() * sy).coerceIn(4f, 72f)
                                            val pdfX = w.boundingBox.left * sx
                                            val pdfY = box.height - (w.boundingBox.bottom * sy)
                                            cs.beginText()
                                            cs.setFont(font, fontSize)
                                            cs.newLineAtOffset(pdfX, pdfY)
                                            cs.showText(clean)
                                            cs.endText()
                                        }
                                    }
                                }
                            }
                            onProgress(((i + 1) * 100) / count)
                        }
                    }
                }
                doc.save(output)
            }
            return output.exists() && output.length() > 0L
        } finally {
            tempDecrypted?.delete()
        }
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
                    val charsPerLine = (usableW / (item.fontSize * 0.55f)).toInt().coerceAtLeast(30)
                    val wrapped = wrapLine(sanitizeWinAnsi(item.text), charsPerLine)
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

    private fun wrapLine(text: String, maxChars: Int): List<String> {
        if (text.isEmpty()) return listOf("")
        val result = mutableListOf<String>()
        var rem = text
        while (rem.length > maxChars) {
            val splitAt = rem.lastIndexOf(' ', maxChars).let { if (it <= 0) maxChars else it }
            result.add(rem.substring(0, splitAt))
            rem = rem.substring(splitAt).trimStart()
        }
        result.add(rem)
        return result
    }

    private fun prepareUnencryptedTemp(context: Context, input: File, password: String?): File? {
        if (password.isNullOrEmpty()) return null
        val tmp = File(context.cacheDir, "pdf_dec_${System.currentTimeMillis()}.pdf")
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

    private fun xmlEscape(s: String): String = s
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&apos;")
}
