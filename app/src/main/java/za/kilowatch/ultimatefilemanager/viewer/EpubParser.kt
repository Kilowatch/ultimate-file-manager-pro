package za.kilowatch.ultimatefilemanager.viewer

import org.apache.commons.compress.archivers.zip.ZipArchiveInputStream
import org.w3c.dom.Document
import org.w3c.dom.Element
import org.w3c.dom.Node
import org.xml.sax.InputSource
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.StringReader
import java.util.Locale
import java.util.zip.ZipFile
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Resilient EPUB 2 & EPUB 3 parser supporting standard EPUBs and WebToEpub archives.
 *
 * Pure-JVM compatible (uses JDK-standard `javax.xml.parsers.DocumentBuilderFactory` with
 * explicit XXE/DTD hardening; zero `android.util.Xml` or `android.util.Log` dependencies)
 * so it can be exercised directly by plain JUnit unit tests.
 */
object EpubParser {

    /** Maximum total uncompressed bytes allowed during extraction (Zip Bomb guard). */
    private const val MAX_EXTRACTED_BYTES = 512L * 1024L * 1024L

    /** Maximum number of ZIP entries allowed during extraction (entry-count Zip Bomb guard). */
    private const val MAX_ENTRY_COUNT = 20_000

    /** Maximum size of a single XML metadata/TOC document read into memory (16 MB). */
    private const val MAX_XML_BYTES = 16 * 1024 * 1024

    private const val BUFFER_SIZE = 32 * 1024

    /** Common HTML & Latin-1 named entities found in WebToEpub nav.xhtml / toc.ncx documents. */
    private val HTML_ENTITIES = mapOf(
        "nbsp" to "&#160;",
        "mdash" to "&#8212;",
        "ndash" to "&#8211;",
        "hellip" to "&#8230;",
        "ldquo" to "&#8220;",
        "rdquo" to "&#8221;",
        "lsquo" to "&#8216;",
        "rsquo" to "&#8217;",
        "copy" to "&#169;",
        "reg" to "&#174;",
        "trade" to "&#8482;",
        "times" to "&#215;",
        "divide" to "&#247;",
        "deg" to "&#176;",
        "bull" to "&#8226;",
        "middot" to "&#183;",
        "laquo" to "&#171;",
        "raquo" to "&#187;",
        "sect" to "&#167;",
        "para" to "&#182;",
        "euro" to "&#8364;",
        "pound" to "&#163;",
        "yen" to "&#165;",
        "cent" to "&#162;",
        "shy" to "&#173;",
        "ensp" to "&#8194;",
        "emsp" to "&#8195;",
        "thinsp" to "&#8201;",
        "zwj" to "&#8205;",
        "zwnj" to "&#8204;",
        // Common Latin-1 accented characters
        "aacute" to "&#225;", "Aacute" to "&#193;",
        "agrave" to "&#224;", "Agrave" to "&#192;",
        "acirc" to "&#226;", "Acirc" to "&#194;",
        "auml" to "&#228;", "Auml" to "&#196;",
        "atilde" to "&#227;", "Atilde" to "&#195;",
        "aring" to "&#229;", "Aring" to "&#197;",
        "aelig" to "&#230;", "AElig" to "&#198;",
        "ccedil" to "&#231;", "Ccedil" to "&#199;",
        "eacute" to "&#233;", "Eacute" to "&#201;",
        "egrave" to "&#232;", "Egrave" to "&#200;",
        "ecirc" to "&#234;", "Ecirc" to "&#202;",
        "euml" to "&#235;", "Euml" to "&#203;",
        "iacute" to "&#237;", "Iacute" to "&#205;",
        "igrave" to "&#236;", "Igrave" to "&#204;",
        "icirc" to "&#238;", "Icirc" to "&#206;",
        "iuml" to "&#239;", "Iuml" to "&#207;",
        "ntilde" to "&#241;", "Ntilde" to "&#209;",
        "oacute" to "&#243;", "Oacute" to "&#211;",
        "ograve" to "&#242;", "Ograve" to "&#210;",
        "ocirc" to "&#244;", "Ocirc" to "&#212;",
        "ouml" to "&#246;", "Ouml" to "&#214;",
        "otilde" to "&#245;", "Otilde" to "&#213;",
        "oslash" to "&#248;", "Oslash" to "&#216;",
        "uacute" to "&#250;", "Uacute" to "&#218;",
        "ugrave" to "&#249;", "Ugrave" to "&#217;",
        "ucirc" to "&#251;", "Ucirc" to "&#219;",
        "uuml" to "&#252;", "Uuml" to "&#220;",
        "yacute" to "&#253;", "Yacute" to "&#221;",
        "yuml" to "&#255;", "szlig" to "&#223;",
        "iexcl" to "&#161;", "iquest" to "&#191;"
    )

    private val STANDARD_XML_ENTITIES = setOf("amp", "lt", "gt", "quot", "apos")
    private val DOCTYPE_REGEX = Regex(
        "<!DOCTYPE\\s+[^\\[>]*(\\[.*?\\])?\\s*>",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    )
    private val NAMED_ENTITY_REGEX = Regex("&([A-Za-z][A-Za-z0-9]*);")

    /** Thrown when an EPUB file is missing required structure or is unreadable. */
    class EpubParseException(message: String, cause: Throwable? = null) :
        Exception(message, cause)

    // ── Public data model ────────────────────────────────────────────────────

    data class EpubBook(
        /** Book title from OPF metadata (falls back to filename). */
        val title: String,
        /** Ordered list of spine items (chapters / sections). */
        val chapters: List<EpubChapter>
    )

    data class EpubChapter(
        /** OPF spine idref — unique within the book. */
        val id: String,
        /** Human-readable title from NCX/Nav, or the filename as fallback. */
        val title: String,
        /** Absolute path to the extracted HTML/XHTML file in the cache dir. */
        val absolutePath: String,
        /** POSIX relative path from extraction root (e.g. "OEBPS/Text/Chapter 1.xhtml"). */
        val relativePath: String
    )

    // ── Entry point ──────────────────────────────────────────────────────────

    /**
     * Parses [epubFile] into an [EpubBook].
     *
     * @param epubFile  The `.epub` file on disk (or SAF virtual file when [context] is provided).
     * @param destDir   Directory to extract EPUB contents into (caller manages lifecycle).
     * @param context   Optional Android context for SAF stream resolution.
     * @return          Parsed [EpubBook] ready for display.
     * @throws EpubParseException if the file is not a valid EPUB.
     */
    fun parse(
        epubFile: File,
        destDir: File,
        context: android.content.Context? = null
    ): EpubBook {
        val canonicalDest = destDir.canonicalFile
        extractZip(epubFile, canonicalDest, context)

        val opfFile = locateOpfFile(canonicalDest)
            ?: throw EpubParseException("Missing META-INF/container.xml and no OPF package found")

        val opfDir = opfFile.parentFile ?: canonicalDest
        val fallbackTitle = epubFile.nameWithoutExtension.removePrefix("ufm_open_").ifBlank { opfDir.name }
        val opfData = parseOpf(opfFile, opfDir, canonicalDest, fallbackTitle)

        return EpubBook(
            title = opfData.title,
            chapters = opfData.chapters
        )
    }

    // ── ZIP extraction ───────────────────────────────────────────────────────

    private fun extractZip(
        epubFile: File,
        canonicalDest: File,
        context: android.content.Context?
    ) {
        canonicalDest.mkdirs()

        val isSaf = context != null && (
            epubFile is za.kilowatch.ultimatefilemanager.storage.SafFile ||
                za.kilowatch.ultimatefilemanager.storage.SafTreeManager.isSafPath(epubFile.absolutePath) ||
                za.kilowatch.ultimatefilemanager.storage.SafTreeManager.hasTreePermissionForPath(context, epubFile.absolutePath)
            )

        // Prefer ZipFile for regular local files — random-access central directory avoids
        // ZipInputStream EXT/data-descriptor failures common in JSZip / WebToEpub archives.
        if (!isSaf && epubFile.isFile && epubFile.canRead()) {
            try {
                extractWithZipFile(epubFile, canonicalDest)
                return
            } catch (e: EpubParseException) {
                throw e
            } catch (_: Exception) {
                // Clean partial extraction before streaming fallback
                canonicalDest.deleteRecursively()
                canonicalDest.mkdirs()
            }
        }

        val safContext = if (isSaf) context else null
        val inStream = if (safContext != null) {
            za.kilowatch.ultimatefilemanager.storage.SafTreeManager.openInputStream(safContext, epubFile.absolutePath)
        } else {
            try {
                FileInputStream(epubFile)
            } catch (_: Exception) {
                null
            }
        } ?: throw EpubParseException("Cannot open EPUB stream: ${epubFile.name}")

        try {
            extractWithCommonsCompress(inStream, canonicalDest)
        } catch (e: EpubParseException) {
            throw e
        } catch (e: Exception) {
            throw EpubParseException("Failed to extract EPUB archive: ${e.message}", e)
        }
    }

    private fun extractWithZipFile(epubFile: File, canonicalDest: File) {
        var totalBytes = 0L
        var entryCount = 0
        val buffer = ByteArray(BUFFER_SIZE)
        ZipFile(epubFile, Charsets.UTF_8).use { zip ->
            val entries = zip.entries()
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                entryCount++
                if (entryCount > MAX_ENTRY_COUNT) {
                    throw EpubParseException("EPUB exceeds maximum safe entry count")
                }
                if (entry.isDirectory) continue
                val normalized = normalizeZipEntryName(entry.name) ?: continue
                val outFile = sanitizeZipEntry(canonicalDest, normalized)
                outFile.parentFile?.mkdirs()
                zip.getInputStream(entry).use { zin ->
                    FileOutputStream(outFile).use { fos ->
                        totalBytes = copyWithLimit(zin, fos, buffer, totalBytes)
                    }
                }
            }
        }
    }

    private fun extractWithCommonsCompress(inStream: InputStream, canonicalDest: File) {
        var totalBytes = 0L
        var entryCount = 0
        val buffer = ByteArray(BUFFER_SIZE)
        // allowStoredEntriesWithDataDescriptor = true handles JSZip/WebToEpub archives cleanly
        ZipArchiveInputStream(inStream.buffered(), "UTF-8", true, true).use { zin ->
            var entry = zin.nextEntry
            while (entry != null) {
                entryCount++
                if (entryCount > MAX_ENTRY_COUNT) {
                    throw EpubParseException("EPUB exceeds maximum safe entry count")
                }
                if (!entry.isDirectory) {
                    val normalized = normalizeZipEntryName(entry.name)
                    if (normalized != null) {
                        val outFile = sanitizeZipEntry(canonicalDest, normalized)
                        outFile.parentFile?.mkdirs()
                        FileOutputStream(outFile).use { fos ->
                            totalBytes = copyWithLimit(zin, fos, buffer, totalBytes)
                        }
                    }
                }
                entry = zin.nextEntry
            }
        }
    }

    private fun copyWithLimit(
        input: InputStream,
        output: FileOutputStream,
        buffer: ByteArray,
        currentTotal: Long
    ): Long {
        var total = currentTotal
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            if (read == 0) continue
            total += read
            if (total > MAX_EXTRACTED_BYTES) {
                throw EpubParseException("EPUB exceeds maximum safe extracted size")
            }
            output.write(buffer, 0, read)
        }
        return total
    }

    private fun normalizeZipEntryName(rawName: String): String? {
        val cleaned = rawName.replace('\\', '/').trimStart('/')
        return cleaned.takeIf { it.isNotBlank() && it != "." }
    }

    /**
     * Guards against Zip Slip path traversal attacks.
     * Strictly requires the resolved file to reside inside [canonicalDest] (never equal to it).
     */
    private fun sanitizeZipEntry(canonicalDest: File, entryName: String): File {
        val dest = File(canonicalDest, entryName).canonicalFile
        val prefix = canonicalDest.path + File.separator
        if (!dest.path.startsWith(prefix)) {
            throw EpubParseException("Zip Slip attempt blocked: $entryName")
        }
        return dest
    }

    // ── Container & OPF discovery ────────────────────────────────────────────

    private fun locateOpfFile(canonicalDest: File): File? {
        val containerFile = findFileCaseInsensitive(canonicalDest, "META-INF/container.xml")
        if (containerFile != null && containerFile.isFile) {
            try {
                val opfRelPath = parseContainerXml(containerFile.inputStream())
                val decodedPath = decodeUriPath(opfRelPath).replace('\\', '/').trimStart('/')
                val resolved = findFileCaseInsensitive(canonicalDest, decodedPath)
                if (resolved != null && resolved.isFile && isInsideDir(resolved, canonicalDest)) {
                    return resolved
                }
            } catch (_: Exception) {
                // Fall through to *.opf scan below
            }
        }

        // Fallback: scan extracted directory for any *.opf file
        return canonicalDest.walkTopDown()
            .firstOrNull { it.isFile && it.extension.equals("opf", ignoreCase = true) }
    }

    private fun parseContainerXml(stream: InputStream): String {
        val doc = parseXmlDocument(readXmlText(stream, sanitizeHtmlEntities = false))
        for (el in allElementsByLocalName(doc, "rootfile")) {
            val fullPath = getAttrLocal(el, "full-path")
            if (!fullPath.isNullOrBlank()) return fullPath.trim()
        }
        throw EpubParseException("No rootfile found in container.xml")
    }

    // ── OPF parsing ──────────────────────────────────────────────────────────

    private data class OpfData(val title: String, val chapters: List<EpubChapter>)

    private data class SpineEntry(val idref: String, val isLinear: Boolean)

    private data class ManifestItem(
        val id: String,
        val href: String,
        val mediaType: String,
        val properties: String
    )

    private fun parseOpf(
        opfFile: File,
        opfDir: File,
        canonicalDest: File,
        fallbackTitle: String
    ): OpfData {
        val manifestItems = LinkedHashMap<String, ManifestItem>()
        val spineEntries = mutableListOf<SpineEntry>()
        var title = ""
        var ncxId = ""
        var navId = ""

        val doc = parseXmlDocument(readXmlText(opfFile.inputStream(), sanitizeHtmlEntities = true))

        allElements(doc) { el ->
            when (localName(el.tagName)) {
                "title" -> {
                    if (title.isEmpty()) {
                        title = el.textContent.orEmpty().trim()
                    }
                }
                "item" -> {
                    val id = getAttrLocal(el, "id").orEmpty().trim()
                    val href = getAttrLocal(el, "href").orEmpty().trim()
                    val mediaType = getAttrLocal(el, "media-type").orEmpty().trim()
                    val properties = getAttrLocal(el, "properties").orEmpty().trim()
                    if (id.isNotEmpty() && href.isNotEmpty()) {
                        manifestItems[id] = ManifestItem(id, href, mediaType, properties)
                        if (mediaType.contains("ncx", ignoreCase = true)) ncxId = id
                        if (properties.split(Regex("\\s+")).any { it.equals("nav", ignoreCase = true) }) {
                            navId = id
                        }
                    }
                }
                "itemref" -> {
                    val idref = getAttrLocal(el, "idref").orEmpty().trim()
                    val linear = getAttrLocal(el, "linear").orEmpty().trim()
                    if (idref.isNotEmpty()) {
                        spineEntries += SpineEntry(idref, !linear.equals("no", ignoreCase = true))
                    }
                }
                "spine" -> {
                    val tocAttr = getAttrLocal(el, "toc").orEmpty().trim()
                    if (tocAttr.isNotEmpty() && ncxId.isEmpty()) ncxId = tocAttr
                }
            }
        }

        if (title.isEmpty()) title = fallbackTitle

        // Resolve chapter titles from EPUB 3 Nav doc and/or EPUB 2 NCX
        val chapterTitles = mutableMapOf<String, String>()
        val navItem = manifestItems[navId]
        val ncxItem = manifestItems[ncxId]

        if (navItem != null) {
            val navFile = resolveHref(opfDir, navItem.href, canonicalDest)
            if (navFile != null && navFile.isFile) {
                try {
                    parseNavDoc(navFile, navFile.parentFile ?: opfDir, canonicalDest, chapterTitles)
                } catch (_: Exception) { /* fall back to NCX or filename */ }
            }
        }
        if (chapterTitles.isEmpty() && ncxItem != null) {
            val ncxFile = resolveHref(opfDir, ncxItem.href, canonicalDest)
            if (ncxFile != null && ncxFile.isFile) {
                try {
                    parseNcx(ncxFile, ncxFile.parentFile ?: opfDir, canonicalDest, chapterTitles)
                } catch (_: Exception) { /* fall back to filename */ }
            }
        }

        // Build chapter list: linear spine items -> all spine items -> manifest HTML fallback
        val linearSpine = spineEntries.filter { it.isLinear }.mapNotNull { manifestItems[it.idref] }
        var chapters = buildChapters(linearSpine, opfDir, canonicalDest, chapterTitles)

        if (chapters.isEmpty()) {
            val allSpine = spineEntries.mapNotNull { manifestItems[it.idref] }
            chapters = buildChapters(allSpine, opfDir, canonicalDest, chapterTitles)
        }

        if (chapters.isEmpty()) {
            val nonNavHtml = manifestItems.values.filter { isHtmlItem(it) && it.id != navId }
            val fallbackItems = nonNavHtml.ifEmpty { manifestItems.values.filter { isHtmlItem(it) } }
            chapters = buildChapters(fallbackItems, opfDir, canonicalDest, chapterTitles)
        }

        if (chapters.isEmpty()) {
            throw EpubParseException("EPUB spine has no readable HTML chapters")
        }

        return OpfData(title = title, chapters = chapters)
    }

    private fun buildChapters(
        items: List<ManifestItem>,
        opfDir: File,
        canonicalDest: File,
        chapterTitles: Map<String, String>
    ): List<EpubChapter> {
        return items.mapNotNull { item ->
            if (!isHtmlItem(item)) return@mapNotNull null
            val absoluteFile = resolveHref(opfDir, item.href, canonicalDest) ?: return@mapNotNull null
            if (!absoluteFile.isFile) return@mapNotNull null
            val relPath = toPosixRelativePath(absoluteFile, canonicalDest) ?: return@mapNotNull null
            val fileName = absoluteFile.name
            val chapterTitle = chapterTitles[relPath]
                ?: chapterTitles[relPath.lowercase(Locale.ROOT)]
                ?: chapterTitles[fileName]
                ?: chapterTitles[fileName.lowercase(Locale.ROOT)]
                ?: absoluteFile.nameWithoutExtension
            EpubChapter(
                id = item.id,
                title = chapterTitle,
                absolutePath = absoluteFile.absolutePath,
                relativePath = relPath
            )
        }
    }

    private fun isHtmlItem(item: ManifestItem): Boolean {
        val mt = item.mediaType.lowercase(Locale.ROOT)
        if (mt.contains("html") || mt.contains("xhtml")) return true
        val pathNoFrag = item.href.substringBefore('#').substringBefore('?').lowercase(Locale.ROOT)
        return pathNoFrag.endsWith(".xhtml") || pathNoFrag.endsWith(".html") || pathNoFrag.endsWith(".htm")
    }

    // ── NCX parser (EPUB 2) ──────────────────────────────────────────────────

    private fun parseNcx(
        ncxFile: File,
        ncxDir: File,
        canonicalDest: File,
        titles: MutableMap<String, String>
    ) {
        val doc = parseXmlDocument(readXmlText(ncxFile.inputStream(), sanitizeHtmlEntities = true))
        val navMaps = allElementsByLocalName(doc, "navmap")
        for (navMap in navMaps) {
            for (navPoint in descendantsByLocalName(navMap, "navpoint")) {
                var label = ""
                var src = ""
                val children = navPoint.childNodes
                for (i in 0 until children.length) {
                    val child = children.item(i) as? Element ?: continue
                    when (localName(child.tagName)) {
                        "navlabel" -> {
                            val textEl = descendantsByLocalName(child, "text").firstOrNull()
                            label = textEl?.textContent.orEmpty()
                                .replace('\u00A0', ' ')
                                .replace(Regex("\\s+"), " ")
                                .trim()
                        }
                        "content" -> {
                            src = getAttrLocal(child, "src").orEmpty().trim()
                        }
                    }
                }
                if (src.isNotBlank() && label.isNotBlank()) {
                    recordChapterTitle(src, label, ncxDir, canonicalDest, titles)
                }
            }
        }
    }

    // ── Nav document parser (EPUB 3) ─────────────────────────────────────────

    private fun parseNavDoc(
        navFile: File,
        navDir: File,
        canonicalDest: File,
        titles: MutableMap<String, String>
    ) {
        val doc = parseXmlDocument(readXmlText(navFile.inputStream(), sanitizeHtmlEntities = true))
        val navElements = allElementsByLocalName(doc, "nav")
        val tocNav = navElements.firstOrNull { nav ->
            val epubTypeTokens = getAttrLocal(nav, "type").orEmpty().lowercase(Locale.ROOT).split(Regex("\\s+"))
            val roleTokens = getAttrLocal(nav, "role").orEmpty().lowercase(Locale.ROOT).split(Regex("\\s+"))
            "toc" in epubTypeTokens || "doc-toc" in roleTokens
        } ?: return

        for (anchor in descendantsByLocalName(tocNav, "a")) {
            val href = getAttrLocal(anchor, "href").orEmpty().trim()
            val label = anchor.textContent.orEmpty()
                .replace('\u00A0', ' ')
                .replace(Regex("\\s+"), " ")
                .trim()
            if (href.isNotBlank() && label.isNotBlank()) {
                recordChapterTitle(href, label, navDir, canonicalDest, titles)
            }
        }
    }

    private fun recordChapterTitle(
        href: String,
        label: String,
        baseDir: File,
        canonicalDest: File,
        titles: MutableMap<String, String>
    ) {
        val cleanHref = href.substringBefore('#').substringBefore('?')
        if (cleanHref.isBlank()) return
        val resolved = resolveHref(baseDir, cleanHref, canonicalDest)
        if (resolved != null) {
            val relPath = toPosixRelativePath(resolved, canonicalDest)
            if (relPath != null) {
                titles.putIfAbsent(relPath, label)
                titles.putIfAbsent(relPath.lowercase(Locale.ROOT), label)
            }
            titles.putIfAbsent(resolved.name, label)
            titles.putIfAbsent(resolved.name.lowercase(Locale.ROOT), label)
        } else {
            val decoded = decodeUriPath(cleanHref).replace('\\', '/')
            val fileName = decoded.substringAfterLast('/')
            if (fileName.isNotBlank()) {
                titles.putIfAbsent(fileName, label)
                titles.putIfAbsent(fileName.lowercase(Locale.ROOT), label)
            }
        }
    }

    // ── XML & path helpers ───────────────────────────────────────────────────

    private fun parseXmlDocument(xmlText: String): Document {
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = false
            isExpandEntityReferences = false
            isXIncludeAware = false
            trySetFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
            trySetFeature("http://xml.org/sax/features/external-general-entities", false)
            trySetFeature("http://xml.org/sax/features/external-parameter-entities", false)
            trySetFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false)
        }
        val builder = factory.newDocumentBuilder()
        return builder.parse(InputSource(StringReader(xmlText)))
    }

    private fun DocumentBuilderFactory.trySetFeature(name: String, value: Boolean) {
        try {
            setFeature(name, value)
        } catch (_: Exception) {
            // Some Android XML parsers do not recognize every Xerces feature URI
        }
    }

    private fun readXmlText(stream: InputStream, sanitizeHtmlEntities: Boolean): String {
        val bytes = readBoundedBytes(stream, MAX_XML_BYTES)
        val raw = bytes.toString(Charsets.UTF_8)
        val noBom = if (raw.startsWith("\uFEFF")) raw.substring(1) else raw
        // Always strip DOCTYPE (including internal DTD subsets) before XML parsing
        val noDoctype = DOCTYPE_REGEX.replace(noBom, "")
        if (!sanitizeHtmlEntities) return noDoctype
        return NAMED_ENTITY_REGEX.replace(noDoctype) { match ->
            val entityName = match.groupValues[1]
            val lower = entityName.lowercase(Locale.ROOT)
            when {
                lower in STANDARD_XML_ENTITIES -> match.value
                HTML_ENTITIES.containsKey(entityName) -> HTML_ENTITIES.getValue(entityName)
                HTML_ENTITIES.containsKey(lower) -> HTML_ENTITIES.getValue(lower)
                else -> " "
            }
        }
    }

    private fun readBoundedBytes(stream: InputStream, maxBytes: Int): ByteArray {
        stream.use { input ->
            val out = ByteArrayOutputStream()
            val buf = ByteArray(8192)
            var total = 0
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                if (n == 0) continue
                total += n
                if (total > maxBytes) {
                    throw EpubParseException("XML document exceeds maximum safe size")
                }
                out.write(buf, 0, n)
            }
            return out.toByteArray()
        }
    }

    private fun allElements(doc: Document, visitor: (Element) -> Unit) {
        val root = doc.documentElement ?: return
        walkElement(root, visitor)
    }

    private fun walkElement(node: Node, visitor: (Element) -> Unit) {
        if (node is Element) {
            visitor(node)
        }
        val children = node.childNodes
        for (i in 0 until children.length) {
            walkElement(children.item(i), visitor)
        }
    }

    private fun allElementsByLocalName(doc: Document, targetLocal: String): List<Element> {
        val result = mutableListOf<Element>()
        allElements(doc) { el ->
            if (localName(el.tagName) == targetLocal) result += el
        }
        return result
    }

    private fun descendantsByLocalName(parent: Element, targetLocal: String): List<Element> {
        val result = mutableListOf<Element>()
        val children = parent.childNodes
        for (i in 0 until children.length) {
            walkElement(children.item(i)) { el ->
                if (localName(el.tagName) == targetLocal) result += el
            }
        }
        return result
    }

    private fun localName(rawName: String?): String =
        rawName.orEmpty().substringAfterLast(':').lowercase(Locale.ROOT)

    private fun getAttrLocal(el: Element, targetLocalName: String): String? {
        val attrs = el.attributes ?: return null
        for (i in 0 until attrs.length) {
            val attr = attrs.item(i) ?: continue
            if (localName(attr.nodeName) == targetLocalName) {
                return attr.nodeValue
            }
        }
        return null
    }

    /**
     * RFC 3986 percent-decoder for URI paths. Unlike [java.net.URLDecoder], this preserves `+`
     * characters so filenames like `Part+1.xhtml` or `C++.xhtml` are not corrupted, and properly
     * preserves UTF-16 surrogate pairs (emoji / astral Unicode).
     */
    internal fun decodeUriPath(raw: String): String {
        if (!raw.contains('%')) return raw
        val out = ByteArrayOutputStream(raw.length)
        var i = 0
        while (i < raw.length) {
            val ch = raw[i]
            if (ch == '%' && i + 2 < raw.length) {
                val hi = raw[i + 1].digitToIntOrNull(16)
                val lo = raw[i + 2].digitToIntOrNull(16)
                if (hi != null && lo != null) {
                    out.write((hi shl 4) or lo)
                    i += 3
                    continue
                }
            }
            if (ch.isHighSurrogate() && i + 1 < raw.length && raw[i + 1].isLowSurrogate()) {
                out.write(raw.substring(i, i + 2).toByteArray(Charsets.UTF_8))
                i += 2
            } else {
                out.write(ch.toString().toByteArray(Charsets.UTF_8))
                i++
            }
        }
        return out.toString(Charsets.UTF_8.name())
    }

    private fun resolveHref(baseDir: File, href: String, canonicalDest: File): File? {
        val clean = href.substringBefore('#').substringBefore('?')
        if (clean.isBlank()) return null
        val decoded = decodeUriPath(clean).replace('\\', '/')
        val candidate = if (decoded.startsWith("/")) {
            File(canonicalDest, decoded.trimStart('/')).canonicalFile
        } else {
            File(baseDir, decoded).canonicalFile
        }
        if (!isInsideDir(candidate, canonicalDest)) return null
        if (candidate.exists()) return candidate
        // Case-insensitive fallback inside canonicalDest
        val rel = toPosixRelativePath(candidate, canonicalDest) ?: return candidate
        return findFileCaseInsensitive(canonicalDest, rel) ?: candidate
    }

    private fun isInsideDir(file: File, canonicalDest: File): Boolean {
        val canonicalFile = file.canonicalFile
        val prefix = canonicalDest.path + File.separator
        return canonicalFile.path.startsWith(prefix) || canonicalFile.path == canonicalDest.path
    }

    private fun toPosixRelativePath(file: File, canonicalDest: File): String? {
        val canonicalFile = file.canonicalFile
        val prefix = canonicalDest.path + File.separator
        if (!canonicalFile.path.startsWith(prefix)) return null
        return canonicalFile.path.substring(prefix.length).replace(File.separatorChar, '/')
    }

    private fun findFileCaseInsensitive(rootDir: File, relativePosixPath: String): File? {
        val direct = File(rootDir, relativePosixPath)
        if (direct.exists()) return direct.canonicalFile
        var current = rootDir
        for (segment in relativePosixPath.split('/').filter { it.isNotEmpty() }) {
            val exact = File(current, segment)
            current = if (exact.exists()) {
                exact
            } else {
                current.listFiles()?.firstOrNull { it.name.equals(segment, ignoreCase = true) }
                    ?: return null
            }
        }
        return current.canonicalFile
    }
}
