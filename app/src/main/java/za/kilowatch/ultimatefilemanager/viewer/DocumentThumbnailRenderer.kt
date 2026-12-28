package za.kilowatch.ultimatefilemanager.viewer

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.net.Uri
import android.util.LruCache
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.apache.poi.hslf.usermodel.HSLFPictureShape
import org.apache.poi.hslf.usermodel.HSLFSlideShow
import org.apache.poi.hslf.usermodel.HSLFTextShape
import org.apache.poi.hssf.usermodel.HSSFWorkbook
import org.apache.poi.hwpf.HWPFDocument
import org.apache.poi.hwpf.extractor.WordExtractor
import org.apache.poi.ss.usermodel.DataFormatter
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.net.URLDecoder
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

/**
 * Generates clean, full-bleed first-page / cover thumbnails for PDFs, Office documents,
 * EPUBs, spreadsheets, prose documents, and source code files without corner text badges.
 */
object DocumentThumbnailRenderer {

    private const val MAX_NEGATIVE_CACHE_SIZE = 512
    private const val NEGATIVE_CACHE_TTL_MS = 5 * 60 * 1000L
    private const val MAX_ZIP_ENTRIES_SCAN = 10_000
    private const val MAX_EMBEDDED_IMAGE_BYTES = 8 * 1024 * 1024
    private const val MAX_WORD_PREVIEW_CHARS = 2048
    private const val SHEET_MAX_ROWS = 14
    private const val SHEET_MAX_COLS = 6
    private const val PAGE_BORDER_COLOR = 0x22000000

    private val OOXML_PRESENTATION_EXTS = setOf("pptx", "pptm", "ppsx", "potx", "potm")
    private val LEGACY_PRESENTATION_EXTS = setOf("ppt", "pps", "pot")
    private val ODF_PRESENTATION_EXTS = setOf("odp", "fodp", "otp")

    private val OOXML_WORD_EXTS = setOf("docx", "docm", "dotx", "dotm")
    private val LEGACY_WORD_EXTS = setOf("doc", "dot")

    private val OOXML_SHEET_EXTS = setOf("xlsx", "xlsm", "xltx", "xltm")
    private val LEGACY_SHEET_EXTS = setOf("xls", "xlt")

    private val HTML_EXTS = setOf("html", "htm", "xhtml")
    private val MARKDOWN_EXTS = setOf("md", "markdown", "mdown", "mdwn")

    private val CODE_KEYWORDS = setOf(
        "fun", "val", "var", "class", "object", "interface", "return", "if", "else", "when",
        "for", "while", "import", "package", "private", "public", "protected", "internal",
        "override", "suspend", "def", "from", "async", "await", "function", "const", "let",
        "export", "default", "struct", "enum", "impl", "fn", "pub", "use", "mod", "match",
        "select", "where", "insert", "update", "delete", "create", "table", "void", "int",
        "static", "final", "try", "catch", "finally", "throw", "new", "true", "false", "null"
    )

    private val SLIDE_NUM_REGEX = Regex("""slide(\d+)\.xml""")
    private val PPTX_PARA_REGEX = Regex("""<a:p\b[^>]*>(.*?)</a:p>""", RegexOption.DOT_MATCHES_ALL)
    private val PPTX_TEXT_REGEX = Regex("""<a:t[^>]*>([^<]*)</a:t>""")
    private val FIRST_INT_REGEX = Regex("""(\d+)""")
    private val ODF_PAGE_REGEX = Regex("""<draw:page\b[^>]*>(.*?)</draw:page>""", RegexOption.DOT_MATCHES_ALL)
    private val ODF_TEXT_REGEX = Regex("""<text:[ph]\b[^>]*>(.*?)</text:[ph]>""", RegexOption.DOT_MATCHES_ALL)
    private val XML_TAG_REGEX = Regex("""<[^>]+>""")
    private val WHITESPACE_REGEX = Regex("""\s+""")
    private val HORIZONTAL_WS_REGEX = Regex("""[ \t]+""")
    private val DOCX_TEXT_REGEX = Regex("""<w:t[^>]*>([^<]*)</w:t>""")
    private val DOCX_PARA_SPLIT_REGEX = Regex("""<w:p[\s>]""")
    private val VSDX_TEXT_REGEX = Regex("""<Text[^>]*>(.*?)</Text>""", RegexOption.DOT_MATCHES_ALL)
    private val XLSX_SI_REGEX = Regex("""<si\b[^>]*>(.*?)</si>""", RegexOption.DOT_MATCHES_ALL)
    private val XLSX_T_REGEX = Regex("""<t[^>]*>([^<]*)</t>""")
    private val SHEET_NUM_REGEX = Regex("""sheet(\d+)\.xml""")
    private val XLSX_ROW_REGEX = Regex("""<row\b[^>]*>(.*?)</row>""", RegexOption.DOT_MATCHES_ALL)
    private val XLSX_CELL_REGEX = Regex("""<c\b([^>]*)>(.*?)</c>""", RegexOption.DOT_MATCHES_ALL)
    private val XLSX_TYPE_REGEX = Regex("""\bt="([^"]*)"""")
    private val XLSX_REF_REGEX = Regex("""\br="([A-Z]+)(\d+)"""")
    private val XLSX_V_REGEX = Regex("""<v>([^<]*)</v>""")
    private val EPUB_TITLE_REGEX = Regex("""<dc:title[^>]*>(.*?)</dc:title>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val EPUB_CREATOR_REGEX = Regex("""<dc:creator[^>]*>(.*?)</dc:creator>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val EPUB_FULL_PATH_REGEX = Regex("""full-path\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE)
    private val EPUB_ITEM_REGEX = Regex("""<item\b([^>]+)/?>""", RegexOption.IGNORE_CASE)
    private val EPUB_ID_REGEX = Regex("""\bid\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE)
    private val EPUB_HREF_REGEX = Regex("""\bhref\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE)
    private val EPUB_MEDIA_TYPE_REGEX = Regex("""\bmedia-type\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE)
    private val EPUB_PROPS_REGEX = Regex("""\bproperties\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE)
    private val EPUB_META_REGEX = Regex("""<meta\b([^>]+)/?>""", RegexOption.IGNORE_CASE)
    private val EPUB_NAME_REGEX = Regex("""\bname\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE)
    private val EPUB_CONTENT_REGEX = Regex("""\bcontent\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE)
    private val HTML_SCRIPT_REGEX = Regex("""<script\b[^>]*>.*?</script>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val HTML_STYLE_REGEX = Regex("""<style\b[^>]*>.*?</style>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val HTML_COMMENT_REGEX = Regex("""<!--.*?-->""", RegexOption.DOT_MATCHES_ALL)
    private val HTML_BLOCK_TAG_REGEX = Regex("""<(?:br|p|div|li|h[1-6]|tr)\b[^>]*>""", RegexOption.IGNORE_CASE)

    private val negativeCache = LruCache<String, Long>(MAX_NEGATIVE_CACHE_SIZE)

    suspend fun renderFromFile(
        file: File,
        extension: String,
        maxSizePx: Int = 512,
        displayName: String = file.name
    ): Bitmap? =
        withContext(Dispatchers.IO) {
            if (!file.exists() || !file.isFile || !file.canRead()) return@withContext null
            val ext = extension.lowercase().ifEmpty { file.extension.lowercase() }
            val category = DocumentThumbnailPolicy.getCategory(ext, displayName) ?: return@withContext null
            val cacheKey = "${file.absolutePath}|${file.lastModified()}|${file.length()}"
            if (isNegativelyCached(cacheKey)) return@withContext null

            val bitmap = try {
                renderFromFileInternal(file, ext, category, maxSizePx, displayName)
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: OutOfMemoryError) {
                return@withContext null
            } catch (_: Exception) {
                null
            }
            if (bitmap == null) {
                recordNegative(cacheKey)
            }
            bitmap
        }

    suspend fun renderFromSafUri(
        context: Context,
        uri: Uri,
        fileName: String,
        extension: String,
        maxSizePx: Int = 512
    ): Bitmap? = withContext(Dispatchers.IO) {
        val ext = extension.lowercase()
        val category = DocumentThumbnailPolicy.getCategory(ext, fileName) ?: return@withContext null
        val cacheKey = "saf|$uri|$ext"
        if (isNegativelyCached(cacheKey)) return@withContext null

        val bitmap: Bitmap? = try {
            when {
                category == DocumentThumbCategory.PDF -> {
                    PdfThumbnailHelper.renderFirstPageBitmap(context, uri, maxSizePx)
                }
                DocumentThumbnailPolicy.isHeadStreamableText(ext, fileName) -> {
                    val bytes = context.contentResolver.openInputStream(uri)?.use { input ->
                        readBoundedBytes(input, DocumentThumbnailPolicy.MAX_LOCAL_CSV_BYTES)
                    }
                    if (bytes != null) {
                        renderFromTextBytes(bytes, fileName, ext, maxSizePx)
                    } else {
                        null
                    }
                }
                else -> {
                    var tempFile: File? = null
                    try {
                        val safeExt = ext.filter { it.isLetterOrDigit() }.ifEmpty { "tmp" }
                        val createdTemp = File.createTempFile("ufm_docthumb_", ".$safeExt", context.cacheDir)
                        tempFile = createdTemp
                        val copiedOk = context.contentResolver.openInputStream(uri)?.use { input ->
                            copyBoundedToFile(input, createdTemp, DocumentThumbnailPolicy.MAX_REMOTE_BINARY_DOC_BYTES)
                        } ?: false
                        if (copiedOk) {
                            renderFromFileInternal(createdTemp, ext, category, maxSizePx, fileName)
                        } else {
                            null
                        }
                    } finally {
                        try {
                            tempFile?.delete()
                        } catch (_: Exception) {
                        }
                    }
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: OutOfMemoryError) {
            return@withContext null
        } catch (_: Exception) {
            null
        }

        if (bitmap == null) {
            recordNegative(cacheKey)
        }
        bitmap
    }

    fun renderFromTextBytes(
        bytes: ByteArray,
        fileName: String,
        extension: String,
        maxSizePx: Int = 512
    ): Bitmap? {
        if (DocumentThumbnailPolicy.isLikelyBinaryData(bytes)) return null
        val ext = extension.lowercase()
        val category = DocumentThumbnailPolicy.getCategory(ext, fileName) ?: return null
        val rawText = decodeUtf8Text(bytes)
        if (rawText.isBlank()) return null

        return try {
            when {
                ext == "csv" -> {
                    val rows = parseCsvRows(rawText)
                    if (rows.isEmpty()) null else renderSpreadsheetGrid(rows, maxSizePx)
                }
                ext == "rtf" -> {
                    val plain = stripRtf(rawText)
                    if (plain.isBlank()) null else renderProsePage(plain, isMarkdown = false, maxSizePx = maxSizePx)
                }
                category == DocumentThumbCategory.TEXT_CODE -> {
                    renderCodeCard(rawText, maxSizePx)
                }
                else -> {
                    val text = when {
                        ext in HTML_EXTS -> stripHtml(rawText)
                        else -> rawText
                    }
                    if (text.isBlank()) {
                        null
                    } else {
                        renderProsePage(text, isMarkdown = ext in MARKDOWN_EXTS, maxSizePx = maxSizePx)
                    }
                }
            }
        } catch (_: OutOfMemoryError) {
            null
        } catch (_: Exception) {
            null
        }
    }

    fun clearNegativeCache() {
        synchronized(negativeCache) {
            negativeCache.evictAll()
        }
    }

    private fun isNegativelyCached(key: String): Boolean {
        synchronized(negativeCache) {
            val timestamp = negativeCache.get(key) ?: return false
            if (System.currentTimeMillis() - timestamp > NEGATIVE_CACHE_TTL_MS) {
                negativeCache.remove(key)
                return false
            }
            return true
        }
    }

    private fun recordNegative(key: String) {
        synchronized(negativeCache) {
            negativeCache.put(key, System.currentTimeMillis())
        }
    }

    private suspend fun renderFromFileInternal(
        file: File,
        ext: String,
        category: DocumentThumbCategory,
        maxSizePx: Int,
        displayName: String = file.name
    ): Bitmap? {
        return try {
            when (category) {
                DocumentThumbCategory.PDF -> PdfThumbnailHelper.renderFirstPageBitmap(file, maxSizePx)
                DocumentThumbCategory.PRESENTATION -> renderPresentation(file, ext, maxSizePx)
                DocumentThumbCategory.WORD_DOC -> renderWordDocument(file, ext, maxSizePx)
                DocumentThumbCategory.SPREADSHEET -> renderSpreadsheet(file, ext, maxSizePx)
                DocumentThumbCategory.EPUB -> renderEpubCover(file, maxSizePx, displayName)
                DocumentThumbCategory.TEXT_PROSE,
                DocumentThumbCategory.TEXT_CODE -> {
                    val bytes = FileInputStream(file).use { input ->
                        readBoundedBytes(input, DocumentThumbnailPolicy.MAX_LOCAL_TEXT_BYTES)
                    }
                    renderFromTextBytes(bytes, displayName, ext, maxSizePx)
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (oom: OutOfMemoryError) {
            throw oom
        } catch (_: Exception) {
            null
        }
    }

    // ── Presentation (.pptx/.ppt/.odp) ───────────────────────────────────────

    private fun renderPresentation(file: File, ext: String, maxSizePx: Int): Bitmap? {
        return when {
            ext in OOXML_PRESENTATION_EXTS -> renderOoxmlPresentation(file, maxSizePx)
            ext in ODF_PRESENTATION_EXTS -> renderOdfPresentation(file, ext, maxSizePx)
            ext in LEGACY_PRESENTATION_EXTS -> renderLegacyPresentation(file, maxSizePx)
            else -> null
        }
    }

    private fun renderOoxmlPresentation(file: File, maxSizePx: Int): Bitmap? {
        ZipFile(file).use { zip ->
            decodeOoxmlThumbnail(zip, maxSizePx)?.let { return it }

            val slideEntry = zip.getEntry("ppt/slides/slide1.xml")
                ?: zip.entries().asSequence().take(MAX_ZIP_ENTRIES_SCAN)
                    .filter { it.name.startsWith("ppt/slides/slide") && it.name.endsWith(".xml") }
                    .minByOrNull { entry ->
                        SLIDE_NUM_REGEX.find(entry.name)?.groupValues?.get(1)?.toIntOrNull()
                            ?: Int.MAX_VALUE
                    }

            val paragraphs = mutableListOf<String>()
            if (slideEntry != null) {
                val xml = readZipEntryText(zip, slideEntry, DocumentThumbnailPolicy.MAX_XML_ENTRY_BYTES)
                if (!xml.isNullOrEmpty()) {
                    for (paraMatch in PPTX_PARA_REGEX.findAll(xml)) {
                        val line = PPTX_TEXT_REGEX.findAll(paraMatch.groupValues[1])
                            .map { unescapeXml(it.groupValues[1]) }
                            .joinToString("")
                            .trim()
                        if (line.isNotEmpty()) {
                            paragraphs.add(line)
                            if (paragraphs.size >= 8) break
                        }
                    }
                }
            }

            val mediaEntry = zip.entries().asSequence().take(MAX_ZIP_ENTRIES_SCAN)
                .filter { entry ->
                    entry.name.startsWith("ppt/media/") && isDecodableImageName(entry.name)
                }
                .minByOrNull { entry ->
                    FIRST_INT_REGEX.find(entry.name)?.groupValues?.get(1)?.toIntOrNull() ?: Int.MAX_VALUE
                }

            val mediaBitmap = mediaEntry?.let { entry ->
                readZipEntryBytes(zip, entry, MAX_EMBEDDED_IMAGE_BYTES)?.let { bytes ->
                    decodeSampledBitmap(bytes, maxSizePx / 2)
                }
            }

            val title = paragraphs.firstOrNull().orEmpty()
            val bullets = if (paragraphs.size > 1) paragraphs.drop(1) else emptyList()
            return try {
                if (title.isBlank() && bullets.isEmpty() && mediaBitmap == null) {
                    null
                } else {
                    renderSlideCard(title, bullets, mediaBitmap, maxSizePx)
                }
            } finally {
                mediaBitmap?.recycle()
            }
        }
    }

    private fun renderOdfPresentation(file: File, ext: String, maxSizePx: Int): Bitmap? {
        if (ext == "fodp") {
            val xml = FileInputStream(file).use { input ->
                String(readBoundedBytes(input, DocumentThumbnailPolicy.MAX_XML_ENTRY_BYTES), Charsets.UTF_8)
            }
            val paragraphs = extractOdfFirstPageParagraphs(xml)
            if (paragraphs.isEmpty()) return null
            return renderSlideCard(paragraphs.first(), paragraphs.drop(1), null, maxSizePx)
        }

        ZipFile(file).use { zip ->
            val thumbEntry = zip.getEntry("Thumbnails/thumbnail.png")
                ?: zip.getEntry("Thumbnails/thumbnail.jpeg")
            if (thumbEntry != null) {
                readZipEntryBytes(zip, thumbEntry, MAX_EMBEDDED_IMAGE_BYTES)?.let { bytes ->
                    decodeSampledBitmap(bytes, maxSizePx)?.let { return it }
                }
            }

            val contentEntry = zip.getEntry("content.xml") ?: return null
            val xml = readZipEntryText(zip, contentEntry, DocumentThumbnailPolicy.MAX_XML_ENTRY_BYTES) ?: return null
            val paragraphs = extractOdfFirstPageParagraphs(xml)
            if (paragraphs.isEmpty()) return null
            return renderSlideCard(paragraphs.first(), paragraphs.drop(1), null, maxSizePx)
        }
    }

    private fun extractOdfFirstPageParagraphs(xml: String): List<String> {
        val scope = ODF_PAGE_REGEX.find(xml)?.groupValues?.get(1) ?: xml
        val paragraphs = mutableListOf<String>()
        for (match in ODF_TEXT_REGEX.findAll(scope)) {
            val cleaned = unescapeXml(XML_TAG_REGEX.replace(match.groupValues[1], " "))
                .replace(WHITESPACE_REGEX, " ")
                .trim()
            if (cleaned.isNotEmpty()) {
                paragraphs.add(cleaned)
                if (paragraphs.size >= 8) break
            }
        }
        return paragraphs
    }

    private fun renderLegacyPresentation(file: File, maxSizePx: Int): Bitmap? {
        if (file.length() > DocumentThumbnailPolicy.MAX_REMOTE_BINARY_DOC_BYTES) return null
        var fis: FileInputStream? = null
        var ppt: HSLFSlideShow? = null
        var mediaBitmap: Bitmap? = null
        return try {
            fis = FileInputStream(file)
            ppt = HSLFSlideShow(fis)
            val slide = ppt.slides.firstOrNull() ?: return null
            var title = slide.title?.trim().orEmpty()
            val bullets = mutableListOf<String>()

            for (shape in slide.shapes) {
                if (shape is HSLFTextShape) {
                    val text = shape.text?.trim() ?: continue
                    if (text.isEmpty()) continue
                    if (title.isEmpty() && (text == slide.title || shape.shapeName.contains("title", ignoreCase = true))) {
                        title = text
                    } else if (text != title) {
                        text.lines().map { it.trim() }.filter { it.isNotEmpty() }.forEach { line ->
                            if (bullets.size < 6) bullets.add(line)
                        }
                    }
                } else if (mediaBitmap == null && shape is HSLFPictureShape) {
                    val data = try {
                        shape.pictureData?.data
                    } catch (_: Exception) {
                        null
                    }
                    if (data != null && data.isNotEmpty() && data.size <= MAX_EMBEDDED_IMAGE_BYTES) {
                        mediaBitmap = decodeSampledBitmap(data, maxSizePx / 2)
                    }
                }
            }

            if (title.isBlank() && bullets.isEmpty() && mediaBitmap == null) {
                null
            } else {
                renderSlideCard(title, bullets, mediaBitmap, maxSizePx)
            }
        } finally {
            mediaBitmap?.recycle()
            try {
                ppt?.close()
            } catch (_: Exception) {
            }
            try {
                fis?.close()
            } catch (_: Exception) {
            }
        }
    }

    // ── Word / RTF / Visio (.docx/.doc/.rtf/.vsdx) ───────────────────────────

    private fun renderWordDocument(file: File, ext: String, maxSizePx: Int): Bitmap? {
        return when {
            ext in OOXML_WORD_EXTS -> renderOoxmlWord(file, maxSizePx)
            ext == "vsdx" -> renderVsdx(file, maxSizePx)
            ext in LEGACY_WORD_EXTS -> renderLegacyWord(file, maxSizePx)
            ext == "rtf" -> {
                val bytes = FileInputStream(file).use { input ->
                    readBoundedBytes(input, DocumentThumbnailPolicy.MAX_LOCAL_CSV_BYTES)
                }
                renderFromTextBytes(bytes, file.name, ext, maxSizePx)
            }
            else -> null
        }
    }

    private fun renderOoxmlWord(file: File, maxSizePx: Int): Bitmap? {
        ZipFile(file).use { zip ->
            decodeOoxmlThumbnail(zip, maxSizePx)?.let { return it }

            val docEntry = zip.getEntry("word/document.xml") ?: return null
            val xml = readZipEntryText(zip, docEntry, DocumentThumbnailPolicy.MAX_XML_ENTRY_BYTES) ?: return null
            val sb = StringBuilder()
            val paragraphs = xml.split(DOCX_PARA_SPLIT_REGEX)
            for (para in paragraphs) {
                val paraText = DOCX_TEXT_REGEX.findAll(para)
                    .map { unescapeXml(it.groupValues[1]) }
                    .joinToString("")
                    .trim()
                if (paraText.isNotEmpty()) {
                    if (sb.isNotEmpty()) sb.append('\n')
                    sb.append(paraText)
                    if (sb.length >= MAX_WORD_PREVIEW_CHARS) break
                }
            }
            val extracted = sb.toString().trim()
            if (extracted.isEmpty()) return null
            return renderProsePage(extracted, isMarkdown = false, maxSizePx = maxSizePx, boldFirstLine = true)
        }
    }

    private fun renderVsdx(file: File, maxSizePx: Int): Bitmap? {
        ZipFile(file).use { zip ->
            decodeOoxmlThumbnail(zip, maxSizePx)?.let { return it }

            val pageEntry = zip.entries().asSequence().take(MAX_ZIP_ENTRIES_SCAN)
                .filter { it.name.contains("page", ignoreCase = true) && it.name.endsWith(".xml", ignoreCase = true) }
                .minByOrNull { entry ->
                    FIRST_INT_REGEX.find(entry.name)?.groupValues?.get(1)?.toIntOrNull() ?: Int.MAX_VALUE
                } ?: return null

            val xml = readZipEntryText(zip, pageEntry, DocumentThumbnailPolicy.MAX_XML_ENTRY_BYTES) ?: return null
            val sb = StringBuilder()
            for (match in VSDX_TEXT_REGEX.findAll(xml)) {
                val cleaned = unescapeXml(XML_TAG_REGEX.replace(match.groupValues[1], " "))
                    .replace(WHITESPACE_REGEX, " ")
                    .trim()
                if (cleaned.isNotEmpty()) {
                    if (sb.isNotEmpty()) sb.append('\n')
                    sb.append(cleaned)
                    if (sb.length >= MAX_WORD_PREVIEW_CHARS) break
                }
            }
            val extracted = sb.toString().trim()
            if (extracted.isEmpty()) return null
            return renderProsePage(extracted, isMarkdown = false, maxSizePx = maxSizePx, boldFirstLine = true)
        }
    }

    private fun renderLegacyWord(file: File, maxSizePx: Int): Bitmap? {
        if (file.length() > DocumentThumbnailPolicy.MAX_REMOTE_BINARY_DOC_BYTES) return null
        var fis: FileInputStream? = null
        var doc: HWPFDocument? = null
        var extractor: WordExtractor? = null
        return try {
            fis = FileInputStream(file)
            doc = HWPFDocument(fis)
            extractor = WordExtractor(doc)
            val text = extractor.text?.take(MAX_WORD_PREVIEW_CHARS)?.trim().orEmpty()
            if (text.isEmpty()) null else renderProsePage(text, isMarkdown = false, maxSizePx = maxSizePx, boldFirstLine = true)
        } finally {
            try {
                extractor?.close()
            } catch (_: Exception) {
            }
            try {
                doc?.close()
            } catch (_: Exception) {
            }
            try {
                fis?.close()
            } catch (_: Exception) {
            }
        }
    }

    // ── Spreadsheet (.xlsx/.xls/.xlsb/.csv) ──────────────────────────────────

    private fun renderSpreadsheet(file: File, ext: String, maxSizePx: Int): Bitmap? {
        return when {
            ext in OOXML_SHEET_EXTS -> renderOoxmlSpreadsheet(file, maxSizePx)
            ext in LEGACY_SHEET_EXTS -> renderLegacySpreadsheet(file, maxSizePx)
            ext == "xlsb" -> {
                ZipFile(file).use { zip -> decodeOoxmlThumbnail(zip, maxSizePx) }
            }
            ext == "csv" -> {
                val bytes = FileInputStream(file).use { input ->
                    readBoundedBytes(input, DocumentThumbnailPolicy.MAX_LOCAL_CSV_BYTES)
                }
                renderFromTextBytes(bytes, file.name, ext, maxSizePx)
            }
            else -> null
        }
    }

    private fun renderOoxmlSpreadsheet(file: File, maxSizePx: Int): Bitmap? {
        ZipFile(file).use { zip ->
            decodeOoxmlThumbnail(zip, maxSizePx)?.let { return it }

            val sharedStrings = mutableListOf<String>()
            val ssEntry = zip.getEntry("xl/sharedStrings.xml")
            if (ssEntry != null) {
                val ssXml = readZipEntryText(zip, ssEntry, DocumentThumbnailPolicy.MAX_XML_ENTRY_BYTES)
                if (!ssXml.isNullOrEmpty()) {
                    for (siMatch in XLSX_SI_REGEX.findAll(ssXml)) {
                        val combined = XLSX_T_REGEX.findAll(siMatch.groupValues[1])
                            .map { unescapeXml(it.groupValues[1]) }
                            .joinToString("")
                        sharedStrings.add(combined)
                    }
                }
            }

            val sheetEntry = zip.getEntry("xl/worksheets/sheet1.xml")
                ?: zip.entries().asSequence().take(MAX_ZIP_ENTRIES_SCAN)
                    .filter { it.name.startsWith("xl/worksheets/sheet") && it.name.endsWith(".xml") }
                    .minByOrNull { entry ->
                        SHEET_NUM_REGEX.find(entry.name)?.groupValues?.get(1)?.toIntOrNull()
                            ?: Int.MAX_VALUE
                    } ?: return null

            val sheetXml = readZipEntryText(zip, sheetEntry, DocumentThumbnailPolicy.MAX_XML_ENTRY_BYTES) ?: return null

            val rows = mutableListOf<List<String>>()
            for (rowMatch in XLSX_ROW_REGEX.findAll(sheetXml)) {
                if (rows.size >= SHEET_MAX_ROWS) break
                val cells = arrayOfNulls<String>(SHEET_MAX_COLS)
                var nextCol = 0
                for (cellMatch in XLSX_CELL_REGEX.findAll(rowMatch.groupValues[1])) {
                    val attrs = cellMatch.groupValues[1]
                    val body = cellMatch.groupValues[2]
                    val colIdx = XLSX_REF_REGEX.find(attrs)?.groupValues?.get(1)?.let { excelColToIndex(it) } ?: nextCol
                    nextCol = colIdx + 1
                    if (colIdx !in 0 until SHEET_MAX_COLS) continue

                    val cellType = XLSX_TYPE_REGEX.find(attrs)?.groupValues?.get(1).orEmpty()
                    val text = when (cellType) {
                        "s" -> {
                            val idx = XLSX_V_REGEX.find(body)?.groupValues?.get(1)?.toIntOrNull() ?: -1
                            sharedStrings.getOrElse(idx) { "" }
                        }
                        "inlineStr" -> {
                            XLSX_T_REGEX.findAll(body).map { unescapeXml(it.groupValues[1]) }.joinToString("")
                        }
                        else -> {
                            unescapeXml(XLSX_V_REGEX.find(body)?.groupValues?.get(1).orEmpty())
                        }
                    }
                    cells[colIdx] = text
                }
                rows.add(cells.map { it.orEmpty() })
            }

            if (rows.isEmpty() || rows.all { row -> row.all { it.isBlank() } }) return null
            return renderSpreadsheetGrid(rows, maxSizePx)
        }
    }

    private fun renderLegacySpreadsheet(file: File, maxSizePx: Int): Bitmap? {
        if (file.length() > DocumentThumbnailPolicy.MAX_REMOTE_BINARY_DOC_BYTES) return null
        var fis: FileInputStream? = null
        var wb: HSSFWorkbook? = null
        return try {
            fis = FileInputStream(file)
            wb = HSSFWorkbook(fis)
            if (wb.numberOfSheets <= 0) return null
            val sheet = wb.getSheetAt(0) ?: return null
            val formatter = DataFormatter()
            val rows = mutableListOf<List<String>>()
            for (row in sheet) {
                if (rows.size >= SHEET_MAX_ROWS) break
                val cells = MutableList(SHEET_MAX_COLS) { "" }
                val limit = minOf(row.lastCellNum.toInt().coerceAtLeast(0), SHEET_MAX_COLS)
                for (c in 0 until limit) {
                    val cell = row.getCell(c)
                    if (cell != null) {
                        cells[c] = try {
                            formatter.formatCellValue(cell).orEmpty()
                        } catch (_: Exception) {
                            ""
                        }
                    }
                }
                rows.add(cells)
            }
            if (rows.isEmpty() || rows.all { row -> row.all { it.isBlank() } }) null
            else renderSpreadsheetGrid(rows, maxSizePx)
        } finally {
            try {
                wb?.close()
            } catch (_: Exception) {
            }
            try {
                fis?.close()
            } catch (_: Exception) {
            }
        }
    }

    private fun parseCsvRows(text: String): List<List<String>> {
        val lines = text.lineSequence().filter { it.isNotBlank() }.take(SHEET_MAX_ROWS).toList()
        if (lines.isEmpty()) return emptyList()
        val firstLine = lines.first()
        val delimiter = when {
            firstLine.count { it == '\t' } > 0 -> '\t'
            firstLine.count { it == ';' } > firstLine.count { it == ',' } -> ';'
            else -> ','
        }
        return lines.map { line -> parseCsvLine(line, delimiter).take(SHEET_MAX_COLS) }
    }

    private fun parseCsvLine(line: String, delimiter: Char): List<String> {
        val cells = mutableListOf<String>()
        val sb = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < line.length) {
            val c = line[i]
            if (c == '"') {
                if (inQuotes && i + 1 < line.length && line[i + 1] == '"') {
                    sb.append('"')
                    i++
                } else {
                    inQuotes = !inQuotes
                }
            } else if (c == delimiter && !inQuotes) {
                cells.add(sb.toString().trim())
                sb.setLength(0)
                if (cells.size >= SHEET_MAX_COLS) return cells
            } else {
                sb.append(c)
            }
            i++
        }
        cells.add(sb.toString().trim())
        return cells
    }

    private fun excelColToIndex(colStr: String): Int {
        if (colStr.length > 3) return Int.MAX_VALUE
        var index = 0
        for (c in colStr) {
            index = index * 26 + (c - 'A' + 1)
        }
        return index - 1
    }

    // ── EPUB (.epub) ─────────────────────────────────────────────────────────

    private fun renderEpubCover(file: File, maxSizePx: Int, displayName: String = file.name): Bitmap? {
        ZipFile(file).use { zip ->
            val opfPath = locateOpfEntryPath(zip) ?: return null
            val opfEntry = findZipEntry(zip, opfPath) ?: return null
            val opfXml = readZipEntryText(zip, opfEntry, DocumentThumbnailPolicy.MAX_XML_ENTRY_BYTES) ?: return null
            val opfDir = opfEntry.name.substringBeforeLast('/', "").let { if (it.isEmpty()) "" else "$it/" }

            val coverHref = extractEpubCoverHref(opfXml)
            if (!coverHref.isNullOrBlank()) {
                val resolvedPath = resolveRelativeZipPath(opfDir, coverHref)
                val coverEntry = if (resolvedPath != null) findZipEntry(zip, resolvedPath) else null
                if (coverEntry != null) {
                    val bytes = readZipEntryBytes(zip, coverEntry, MAX_EMBEDDED_IMAGE_BYTES)
                    if (bytes != null) {
                        decodeSampledBitmap(bytes, maxSizePx)?.let { return it }
                    }
                }
            }

            // Fallback: styled book-cover card from OPF metadata
            val title = EPUB_TITLE_REGEX
                .find(opfXml)?.groupValues?.get(1)?.let { unescapeXml(XML_TAG_REGEX.replace(it, "")).trim() }
                ?.takeIf { it.isNotEmpty() }
                ?: displayName.substringBeforeLast('.')
            val author = EPUB_CREATOR_REGEX
                .find(opfXml)?.groupValues?.get(1)?.let { unescapeXml(XML_TAG_REGEX.replace(it, "")).trim() }
                .orEmpty()

            return renderEpubFallbackCover(title, author, maxSizePx)
        }
    }

    private fun locateOpfEntryPath(zip: ZipFile): String? {
        val containerEntry = findZipEntry(zip, "META-INF/container.xml")
        if (containerEntry != null) {
            val containerXml = readZipEntryText(zip, containerEntry, DocumentThumbnailPolicy.MAX_XML_ENTRY_BYTES)
            if (!containerXml.isNullOrEmpty()) {
                val fullPath = EPUB_FULL_PATH_REGEX
                    .find(containerXml)?.groupValues?.get(1)?.let { unescapeXml(it) }
                if (!fullPath.isNullOrBlank()) return fullPath
            }
        }
        return zip.entries().asSequence().take(MAX_ZIP_ENTRIES_SCAN)
            .firstOrNull { it.name.endsWith(".opf", ignoreCase = true) }?.name
    }

    private fun extractEpubCoverHref(opfXml: String): String? {
        val items = EPUB_ITEM_REGEX.findAll(opfXml).mapNotNull { match ->
            val attrs = match.groupValues[1]
            val href = EPUB_HREF_REGEX.find(attrs)?.groupValues?.get(1)?.let { unescapeXml(it) }
                ?: return@mapNotNull null
            val id = EPUB_ID_REGEX.find(attrs)?.groupValues?.get(1).orEmpty()
            val mediaType = EPUB_MEDIA_TYPE_REGEX.find(attrs)?.groupValues?.get(1).orEmpty()
            val props = EPUB_PROPS_REGEX.find(attrs)?.groupValues?.get(1).orEmpty()
            ManifestItem(id, href, mediaType, props)
        }.toList()

        // 1. EPUB 3: properties="cover-image"
        items.firstOrNull { item ->
            item.properties.split(WHITESPACE_REGEX).any { it.equals("cover-image", ignoreCase = true) }
        }?.let { return it.href }

        // 2. EPUB 2: <meta name="cover" content="cover-id"/>
        var coverMetaId: String? = null
        for (match in EPUB_META_REGEX.findAll(opfXml)) {
            val attrs = match.groupValues[1]
            if (EPUB_NAME_REGEX.find(attrs)?.groupValues?.get(1).equals("cover", ignoreCase = true)) {
                coverMetaId = EPUB_CONTENT_REGEX.find(attrs)?.groupValues?.get(1)
                if (!coverMetaId.isNullOrBlank()) break
            }
        }
        if (!coverMetaId.isNullOrBlank()) {
            items.firstOrNull { it.id.equals(coverMetaId, ignoreCase = true) }?.let { return it.href }
        }

        // 3. Fallback: manifest image containing "cover" in id or href
        items.firstOrNull { item ->
            (item.mediaType.startsWith("image/", ignoreCase = true) || isDecodableImageName(item.href)) &&
                (item.id.contains("cover", ignoreCase = true) || item.href.contains("cover", ignoreCase = true))
        }?.let { return it.href }

        return null
    }

    private data class ManifestItem(
        val id: String,
        val href: String,
        val mediaType: String,
        val properties: String
    )

    // ── Canvas Renderers ─────────────────────────────────────────────────────

    private fun renderSlideCard(
        title: String,
        bullets: List<String>,
        mediaBitmap: Bitmap?,
        maxSizePx: Int
    ): Bitmap {
        val w = maxSizePx.coerceIn(160, 1024)
        val h = (w * 9f / 16f).toInt().coerceAtLeast(96)
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(bitmap)

            // Clean white slide background
            canvas.drawColor(Color.WHITE)

            // Subtle top accent strip
            val accentHeight = (h * 0.045f).coerceAtLeast(4f)
            val accentPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#D24726")
                style = Paint.Style.FILL
            }
            canvas.drawRect(0f, 0f, w.toFloat(), accentHeight, accentPaint)

            val padX = w * 0.06f
            val padY = accentHeight + h * 0.07f
            val hasImage = mediaBitmap != null && !mediaBitmap.isRecycled
            val textMaxW = if (hasImage) w * 0.54f else (w - padX * 2f)

            var cursorY = padY

            // Bold title
            if (title.isNotBlank()) {
                val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.parseColor("#1E242B")
                    typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
                    textSize = (h * 0.115f).coerceIn(11f, 34f)
                }
                val titleLines = wrapText(title, titlePaint, textMaxW, maxLines = 2)
                val lineStep = titlePaint.textSize * 1.25f
                for (line in titleLines) {
                    cursorY += titlePaint.textSize
                    canvas.drawText(line, padX, cursorY, titlePaint)
                    cursorY += lineStep - titlePaint.textSize
                }
                cursorY += h * 0.04f
            }

            // Bullets
            if (bullets.isNotEmpty()) {
                val bulletPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.parseColor("#475467")
                    typeface = Typeface.SANS_SERIF
                    textSize = (h * 0.075f).coerceIn(8f, 22f)
                }
                val lineStep = bulletPaint.textSize * 1.38f
                val bottomLimit = h - h * 0.06f
                for (bullet in bullets) {
                    if (cursorY + bulletPaint.textSize > bottomLimit) break
                    val wrapped = wrapText("• $bullet", bulletPaint, textMaxW, maxLines = 2)
                    for (line in wrapped) {
                        if (cursorY + bulletPaint.textSize > bottomLimit) break
                        cursorY += bulletPaint.textSize
                        canvas.drawText(line, padX, cursorY, bulletPaint)
                        cursorY += lineStep - bulletPaint.textSize
                    }
                }
            }

            // Optional slide media preview on right
            if (hasImage && mediaBitmap != null) {
                val imgLeft = padX + textMaxW + w * 0.04f
                val imgTop = padY
                val imgRight = w - padX
                val imgBottom = h - h * 0.08f
                val availW = (imgRight - imgLeft).coerceAtLeast(1f)
                val availH = (imgBottom - imgTop).coerceAtLeast(1f)
                val scale = minOf(availW / mediaBitmap.width.coerceAtLeast(1), availH / mediaBitmap.height.coerceAtLeast(1))
                val drawW = mediaBitmap.width * scale
                val drawH = mediaBitmap.height * scale
                val dx = imgLeft + (availW - drawW) / 2f
                val dy = imgTop + (availH - drawH) / 2f
                val dst = RectF(dx, dy, dx + drawW, dy + drawH)
                canvas.drawBitmap(mediaBitmap, null, dst, Paint(Paint.FILTER_BITMAP_FLAG))
            }

            drawPageBorder(canvas, w, h)
            return bitmap
        } catch (t: Throwable) {
            bitmap.recycle()
            throw t
        }
    }

    private fun renderProsePage(
        text: String,
        isMarkdown: Boolean,
        maxSizePx: Int,
        boldFirstLine: Boolean = false
    ): Bitmap {
        val h = maxSizePx.coerceIn(160, 1024)
        val w = (h * 3f / 4f).toInt().coerceAtLeast(120)
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(bitmap)

            canvas.drawColor(Color.WHITE)

            val padX = w * 0.085f
            val padY = h * 0.075f
            val contentW = w - padX * 2f
            val bottomLimit = h - padY

            val bodySize = (w * 0.036f).coerceIn(7.5f, 15f)
            val headingSize = (bodySize * 1.28f).coerceAtMost(20f)

            val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#2B303A")
                typeface = Typeface.SANS_SERIF
                textSize = bodySize
            }
            val headingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#111827")
                typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
                textSize = headingSize
            }

            var cursorY = padY
            var seenFirstNonEmpty = false

            for (rawLine in text.lineSequence().take(60)) {
                if (cursorY >= bottomLimit) break
                val trimmed = rawLine.trim()
                if (trimmed.isEmpty()) {
                    cursorY += bodySize * 0.65f
                    continue
                }

                val isMdHeading = isMarkdown && trimmed.startsWith("#")
                val isFirstHeading = boldFirstLine && !seenFirstNonEmpty && trimmed.length <= 120
                seenFirstNonEmpty = true

                val displayLine = when {
                    isMdHeading -> trimmed.trimStart('#').trim()
                    isMarkdown && (trimmed.startsWith("- ") || trimmed.startsWith("* ")) -> "• " + trimmed.substring(2).trim()
                    else -> trimmed
                }
                if (displayLine.isEmpty()) continue

                val useHeading = isMdHeading || isFirstHeading
                val paint = if (useHeading) headingPaint else bodyPaint
                val lineHeight = paint.textSize * 1.38f
                val wrapped = wrapText(displayLine, paint, contentW, maxLines = if (useHeading) 2 else 6)
                for (line in wrapped) {
                    if (cursorY + paint.textSize > bottomLimit) break
                    cursorY += paint.textSize
                    canvas.drawText(line, padX, cursorY, paint)
                    cursorY += lineHeight - paint.textSize
                }
                if (useHeading) {
                    cursorY += bodySize * 0.35f
                }
            }

            drawPageBorder(canvas, w, h)
            return bitmap
        } catch (t: Throwable) {
            bitmap.recycle()
            throw t
        }
    }

    private fun renderSpreadsheetGrid(rows: List<List<String>>, maxSizePx: Int): Bitmap {
        val w = maxSizePx.coerceIn(160, 1024)
        val h = (w * 3f / 4f).toInt().coerceAtLeast(120)
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(bitmap)

            canvas.drawColor(Color.WHITE)

            // Green top bar
            val topBarH = (h * 0.065f).coerceAtLeast(8f)
            val topBarPaint = Paint().apply {
                color = Color.parseColor("#1D6F42")
                style = Paint.Style.FILL
            }
            canvas.drawRect(0f, 0f, w.toFloat(), topBarH, topBarPaint)

            val rowNumColW = (w * 0.095f).coerceAtLeast(18f)
            val headerRowH = (h * 0.075f).coerceAtLeast(12f)
            val dataTop = topBarH + headerRowH
            val dataH = (h - dataTop).coerceAtLeast(1f)
            val rowH = dataH / SHEET_MAX_ROWS.toFloat()
            val colW = (w - rowNumColW) / SHEET_MAX_COLS.toFloat()

            // Column header strip (A..F)
            val headerBgPaint = Paint().apply { color = Color.parseColor("#EEF2F0") }
            canvas.drawRect(0f, topBarH, w.toFloat(), dataTop, headerBgPaint)

            // Row number gutter (1..14)
            val gutterBgPaint = Paint().apply { color = Color.parseColor("#F4F6F5") }
            canvas.drawRect(0f, dataTop, rowNumColW, h.toFloat(), gutterBgPaint)

            // Subtle highlight on first data row (typical table header)
            if (rows.isNotEmpty()) {
                val firstRowBg = Paint().apply { color = Color.parseColor("#F3FAF6") }
                canvas.drawRect(rowNumColW, dataTop, w.toFloat(), dataTop + rowH, firstRowBg)
            }

            val gridPaint = Paint().apply {
                color = Color.parseColor("#D6DCE0")
                strokeWidth = 1f
            }
            val headerTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#4B5563")
                typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
                textSize = (headerRowH * 0.56f).coerceIn(7f, 13f)
                textAlign = Paint.Align.CENTER
            }
            val cellTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#1F2937")
                typeface = Typeface.SANS_SERIF
                textSize = (rowH * 0.54f).coerceIn(6.5f, 12.5f)
            }
            val cellHeaderPaint = Paint(cellTextPaint).apply {
                typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
                color = Color.parseColor("#111827")
            }

            // Draw column headers A..F & vertical gridlines
            for (c in 0 until SHEET_MAX_COLS) {
                val x = rowNumColW + c * colW
                canvas.drawLine(x, topBarH, x, h.toFloat(), gridPaint)
                val colLabel = ('A' + c).toString()
                val textY = topBarH + headerRowH * 0.7f
                canvas.drawText(colLabel, x + colW / 2f, textY, headerTextPaint)
            }
            canvas.drawLine(0f, dataTop, w.toFloat(), dataTop, gridPaint)

            // Draw row numbers 1..14, horizontal gridlines, and cell text
            val cellPadX = (colW * 0.08f).coerceAtLeast(2f)
            for (r in 0 until SHEET_MAX_ROWS) {
                val yTop = dataTop + r * rowH
                val yBottom = yTop + rowH
                canvas.drawLine(0f, yBottom, w.toFloat(), yBottom, gridPaint)

                val baseline = yTop + rowH * 0.72f
                canvas.drawText((r + 1).toString(), rowNumColW / 2f, baseline, headerTextPaint)

                val rowData = rows.getOrNull(r) ?: continue
                val paint = if (r == 0) cellHeaderPaint else cellTextPaint
                for (c in 0 until SHEET_MAX_COLS) {
                    val value = rowData.getOrNull(c)?.trim().orEmpty()
                    if (value.isEmpty()) continue
                    val cellLeft = rowNumColW + c * colW
                    val cellRight = cellLeft + colW
                    canvas.save()
                    canvas.clipRect(cellLeft + 1f, yTop + 1f, cellRight - 1f, yBottom - 1f)
                    canvas.drawText(value, cellLeft + cellPadX, baseline, paint)
                    canvas.restore()
                }
            }

            drawPageBorder(canvas, w, h)
            return bitmap
        } catch (t: Throwable) {
            bitmap.recycle()
            throw t
        }
    }

    private fun renderCodeCard(code: String, maxSizePx: Int): Bitmap {
        val h = maxSizePx.coerceIn(160, 1024)
        val w = (h * 3f / 4f).toInt().coerceAtLeast(120)
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(bitmap)

            // Dark IDE background
            canvas.drawColor(Color.parseColor("#1E222A"))

            val gutterW = (w * 0.13f).coerceAtLeast(22f)
            val gutterPaint = Paint().apply { color = Color.parseColor("#282C34") }
            canvas.drawRect(0f, 0f, gutterW, h.toFloat(), gutterPaint)

            val dividerPaint = Paint().apply {
                color = Color.parseColor("#353B45")
                strokeWidth = 1f
            }
            canvas.drawLine(gutterW, 0f, gutterW, h.toFloat(), dividerPaint)

            val maxLines = 20
            val padY = h * 0.045f
            val lineStep = (h - padY * 2f) / maxLines.toFloat()
            val fontSize = (lineStep * 0.58f).coerceIn(7f, 15f)

            val lineNumPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#636D83")
                typeface = Typeface.MONOSPACE
                textSize = fontSize * 0.88f
                textAlign = Paint.Align.RIGHT
            }
            val codePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                typeface = Typeface.MONOSPACE
                textSize = fontSize
            }

            val defaultColor = Color.parseColor("#DCE3EC")
            val commentColor = Color.parseColor("#6A737D")
            val keywordColor = Color.parseColor("#C678DD")
            val stringColor = Color.parseColor("#98C379")
            val tagColor = Color.parseColor("#61AFEF")

            val lines = code.lineSequence().take(maxLines).toList()
            val codeStartX = gutterW + w * 0.03f
            val codeRight = w - w * 0.03f

            canvas.save()
            canvas.clipRect(0f, 0f, codeRight, h.toFloat())
            for ((idx, rawLine) in lines.withIndex()) {
                val baseline = padY + (idx + 1) * lineStep - lineStep * 0.22f
                canvas.drawText((idx + 1).toString(), gutterW - 6f, baseline, lineNumPaint)

                val expanded = rawLine.replace("\t", "  ")
                val trimmed = expanded.trimStart()
                codePaint.color = when {
                    trimmed.startsWith("//") || trimmed.startsWith("#") || trimmed.startsWith("/*") || trimmed.startsWith("*") || trimmed.startsWith("--") -> commentColor
                    trimmed.startsWith("<") -> tagColor
                    trimmed.contains('"') || trimmed.contains('\'') -> {
                        val firstWord = trimmed.takeWhile { it.isLetterOrDigit() || it == '_' }
                        if (firstWord in CODE_KEYWORDS) keywordColor else stringColor
                    }
                    else -> {
                        val firstWord = trimmed.takeWhile { it.isLetterOrDigit() || it == '_' }
                        if (firstWord in CODE_KEYWORDS) keywordColor else defaultColor
                    }
                }
                canvas.drawText(expanded.take(80), codeStartX, baseline, codePaint)
            }
            canvas.restore()

            return bitmap
        } catch (t: Throwable) {
            bitmap.recycle()
            throw t
        }
    }

    private fun renderEpubFallbackCover(title: String, author: String, maxSizePx: Int): Bitmap {
        val h = maxSizePx.coerceIn(160, 1024)
        val w = (h * 3f / 4f).toInt().coerceAtLeast(120)
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(bitmap)

            // Deep indigo book cover
            canvas.drawColor(Color.parseColor("#1E2A3A"))

            // Subtle spine shading on left edge
            val spineW = w * 0.065f
            val spinePaint = Paint().apply { color = Color.parseColor("#141D28") }
            canvas.drawRect(0f, 0f, spineW, h.toFloat(), spinePaint)

            // Thin warm accent line near top
            val padX = spineW + w * 0.08f
            val contentW = w - padX - w * 0.08f
            val accentPaint = Paint().apply {
                color = Color.parseColor("#D4A359")
                strokeWidth = (h * 0.006f).coerceAtLeast(2f)
            }
            val ruleY = h * 0.16f
            canvas.drawLine(padX, ruleY, padX + contentW * 0.35f, ruleY, accentPaint)

            // Title
            val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#F8FAFC")
                typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
                textSize = (w * 0.095f).coerceIn(12f, 34f)
            }
            val titleLines = wrapText(title, titlePaint, contentW, maxLines = 4)
            var y = ruleY + h * 0.07f
            val lineStep = titlePaint.textSize * 1.28f
            for (line in titleLines) {
                y += titlePaint.textSize
                canvas.drawText(line, padX, y, titlePaint)
                y += lineStep - titlePaint.textSize
            }

            // Author near bottom
            if (author.isNotBlank()) {
                val authorPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.parseColor("#CBD5E1")
                    typeface = Typeface.SERIF
                    textSize = (w * 0.055f).coerceIn(9f, 20f)
                }
                val authorLines = wrapText(author, authorPaint, contentW, maxLines = 2)
                var ay = h * 0.80f
                for (line in authorLines) {
                    canvas.drawText(line, padX, ay, authorPaint)
                    ay += authorPaint.textSize * 1.3f
                }
            }

            drawPageBorder(canvas, w, h)
            return bitmap
        } catch (t: Throwable) {
            bitmap.recycle()
            throw t
        }
    }

    private fun drawPageBorder(canvas: Canvas, w: Int, h: Int) {
        val borderPaint = Paint().apply {
            color = PAGE_BORDER_COLOR
            style = Paint.Style.STROKE
            strokeWidth = 1f
        }
        canvas.drawRect(0.5f, 0.5f, w - 0.5f, h - 0.5f, borderPaint)
    }

    private fun wrapText(text: String, paint: Paint, maxWidth: Float, maxLines: Int): List<String> {
        if (text.isBlank() || maxWidth <= 0f || maxLines <= 0) return emptyList()
        val result = mutableListOf<String>()
        val words = text.split(WHITESPACE_REGEX).filter { it.isNotEmpty() }
        var current = StringBuilder()

        for (word in words) {
            val candidate = if (current.isEmpty()) word else "$current $word"
            if (paint.measureText(candidate) <= maxWidth) {
                current.setLength(0)
                current.append(candidate)
            } else {
                if (current.isNotEmpty()) {
                    result.add(current.toString())
                    if (result.size >= maxLines) return result
                    current.setLength(0)
                }
                if (paint.measureText(word) <= maxWidth) {
                    current.append(word)
                } else {
                    // Hard-truncate very long single token
                    val count = paint.breakText(word, true, maxWidth, null).coerceAtLeast(1)
                    result.add(word.substring(0, count))
                    if (result.size >= maxLines) return result
                }
            }
        }
        if (current.isNotEmpty() && result.size < maxLines) {
            result.add(current.toString())
        }
        return result
    }

    // ── Text & ZIP Helpers ───────────────────────────────────────────────────

    private fun decodeOoxmlThumbnail(zip: ZipFile, maxSizePx: Int): Bitmap? {
        val entry = zip.getEntry("docProps/thumbnail.jpeg")
            ?: zip.getEntry("docProps/thumbnail.jpg")
            ?: zip.getEntry("docProps/thumbnail.png")
            ?: return null
        val bytes = readZipEntryBytes(zip, entry, MAX_EMBEDDED_IMAGE_BYTES) ?: return null
        return decodeSampledBitmap(bytes, maxSizePx)
    }

    private fun decodeSampledBitmap(bytes: ByteArray, maxSizePx: Int): Bitmap? {
        if (bytes.isEmpty()) return null
        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, boundsOpts)
        val srcW = boundsOpts.outWidth
        val srcH = boundsOpts.outHeight
        if (srcW <= 0 || srcH <= 0) return null

        val maxDim = maxSizePx.coerceIn(64, 1024)
        var sampleSize = 1
        while (srcW / (sampleSize * 2) >= maxDim || srcH / (sampleSize * 2) >= maxDim) {
            sampleSize *= 2
        }

        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOpts) ?: return null
        if (decoded.width <= maxDim && decoded.height <= maxDim) return decoded

        val scale = minOf(maxDim.toFloat() / decoded.width, maxDim.toFloat() / decoded.height)
        val scaledW = (decoded.width * scale).toInt().coerceAtLeast(1)
        val scaledH = (decoded.height * scale).toInt().coerceAtLeast(1)
        val scaled = try {
            Bitmap.createScaledBitmap(decoded, scaledW, scaledH, true)
        } catch (t: Throwable) {
            decoded.recycle()
            throw t
        }
        if (scaled != decoded) decoded.recycle()
        return scaled
    }

    private fun readZipEntryText(zip: ZipFile, entry: ZipEntry, maxBytes: Int): String? {
        val bytes = zip.getInputStream(entry).use { input ->
            readBoundedBytes(input, maxBytes)
        }
        return if (bytes.isEmpty()) null else String(bytes, Charsets.UTF_8)
    }

    private fun readZipEntryBytes(zip: ZipFile, entry: ZipEntry, maxBytes: Int): ByteArray? {
        if (entry.size > maxBytes) return null
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0
        zip.getInputStream(entry).use { input ->
            while (true) {
                val read = input.read(buf)
                if (read <= 0) break
                total += read
                if (total > maxBytes) return null
                out.write(buf, 0, read)
            }
        }
        return out.toByteArray().takeIf { it.isNotEmpty() }
    }

    private fun readBoundedBytes(input: InputStream, maxBytes: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(4096)
        var remaining = maxBytes
        while (remaining > 0) {
            val read = input.read(buf, 0, minOf(buf.size, remaining))
            if (read <= 0) break
            out.write(buf, 0, read)
            remaining -= read
        }
        return out.toByteArray()
    }

    private fun copyBoundedToFile(input: InputStream, dest: File, maxBytes: Long): Boolean {
        val buf = ByteArray(16 * 1024)
        var total = 0L
        dest.outputStream().use { out ->
            while (true) {
                val read = input.read(buf)
                if (read <= 0) break
                total += read
                if (total > maxBytes) return false
                out.write(buf, 0, read)
            }
        }
        return total > 0L
    }

    private fun findZipEntry(zip: ZipFile, path: String): ZipEntry? {
        val normalized = path.removePrefix("/")
        zip.getEntry(normalized)?.let { return it }
        val decoded = try {
            URLDecoder.decode(normalized.replace("+", "%2B"), "UTF-8")
        } catch (_: Exception) {
            normalized
        }
        if (decoded != normalized) {
            zip.getEntry(decoded)?.let { return it }
        }
        return zip.entries().asSequence().take(MAX_ZIP_ENTRIES_SCAN).firstOrNull {
            it.name.equals(normalized, ignoreCase = true) || it.name.equals(decoded, ignoreCase = true)
        }
    }

    private fun resolveRelativeZipPath(baseDir: String, href: String): String? {
        val unescaped = unescapeXml(href)
            .substringBefore('#')
            .substringBefore('?')
            .replace('\\', '/')
        val decoded = try {
            URLDecoder.decode(unescaped.replace("+", "%2B"), "UTF-8")
        } catch (_: Exception) {
            unescaped
        }
        val normalizedBase = baseDir.replace('\\', '/')
        val combined = if (decoded.startsWith("/")) decoded.removePrefix("/") else "$normalizedBase$decoded"
        val parts = ArrayDeque<String>()
        for (segment in combined.split('/')) {
            when (segment) {
                "", "." -> Unit
                ".." -> {
                    if (parts.isEmpty()) return null
                    parts.removeLast()
                }
                else -> parts.addLast(segment)
            }
        }
        return parts.joinToString("/").ifEmpty { null }
    }

    private fun isDecodableImageName(name: String): Boolean {
        val lower = name.lowercase()
        return lower.endsWith(".jpg") || lower.endsWith(".jpeg") ||
            lower.endsWith(".png") || lower.endsWith(".webp") || lower.endsWith(".gif")
    }

    private fun decodeUtf8Text(bytes: ByteArray): String {
        val text = String(bytes, Charsets.UTF_8)
        return if (text.startsWith("\uFEFF")) text.substring(1) else text
    }

    private fun unescapeXml(text: String): String {
        return text.replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&apos;", "'")
            .replace("&#39;", "'")
            .replace("&nbsp;", " ")
    }

    private fun stripHtml(html: String): String {
        var s = HTML_SCRIPT_REGEX.replace(html, "")
        s = HTML_STYLE_REGEX.replace(s, "")
        s = HTML_COMMENT_REGEX.replace(s, "")
        s = HTML_BLOCK_TAG_REGEX.replace(s, "\n")
        s = XML_TAG_REGEX.replace(s, " ")
        s = unescapeXml(s)
        return s.lines().map { it.replace(HORIZONTAL_WS_REGEX, " ").trim() }.joinToString("\n").trim()
    }

    private fun stripRtf(rtf: String): String {
        val sb = StringBuilder()
        var i = 0
        val len = rtf.length
        var skipGroupDepth = 0
        var depth = 0

        while (i < len) {
            val c = rtf[i]
            when (c) {
                '{' -> {
                    depth++
                    if (skipGroupDepth == 0) {
                        val lookahead = rtf.substring(i + 1, minOf(len, i + 24))
                        if (lookahead.startsWith("\\*") ||
                            lookahead.startsWith("\\fonttbl") ||
                            lookahead.startsWith("\\colortbl") ||
                            lookahead.startsWith("\\stylesheet") ||
                            lookahead.startsWith("\\info") ||
                            lookahead.startsWith("\\pict")
                        ) {
                            skipGroupDepth = depth
                        }
                    }
                    i++
                }
                '}' -> {
                    if (skipGroupDepth == depth) {
                        skipGroupDepth = 0
                    }
                    depth = (depth - 1).coerceAtLeast(0)
                    i++
                }
                '\\' -> {
                    i++
                    if (i >= len) break
                    val next = rtf[i]
                    if (skipGroupDepth > 0) {
                        i++
                        continue
                    }
                    when (next) {
                        '\\', '{', '}' -> {
                            sb.append(next)
                            i++
                        }
                        '\'' -> {
                            if (i + 2 < len) {
                                val hex = rtf.substring(i + 1, i + 3).toIntOrNull(16)
                                if (hex != null) sb.append(hex.toChar())
                                i += 3
                            } else {
                                i++
                            }
                        }
                        '\r', '\n' -> {
                            sb.append('\n')
                            i++
                        }
                        else -> {
                            val wordStart = i
                            while (i < len && rtf[i].isLetter()) i++
                            val word = rtf.substring(wordStart, i)
                            // Skip optional signed numeric parameter
                            if (i < len && (rtf[i] == '-' || rtf[i].isDigit())) {
                                i++
                                while (i < len && rtf[i].isDigit()) i++
                            }
                            if (i < len && rtf[i] == ' ') i++
                            when (word) {
                                "par", "line" -> sb.append('\n')
                                "tab" -> sb.append("  ")
                            }
                        }
                    }
                }
                '\r', '\n' -> i++
                else -> {
                    if (skipGroupDepth == 0) sb.append(c)
                    i++
                }
            }
        }
        return sb.toString().trim()
    }
}
