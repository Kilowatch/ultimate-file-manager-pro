package za.kilowatch.ultimatefilemanager.viewer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class EpubParserTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun createZip(name: String, entries: Map<String, ByteArray>): File {
        val file = tempFolder.newFile(name)
        ZipOutputStream(FileOutputStream(file)).use { zos ->
            for ((path, content) in entries) {
                zos.putNextEntry(ZipEntry(path))
                zos.write(content)
                zos.closeEntry()
            }
        }
        return file
    }

    @Test
    fun parseStandardEpub2WithNcxAndDocTitleIsolation() {
        val epub = createZip(
            "standard_epub2.epub",
            mapOf(
                "mimetype" to "application/epub+zip".toByteArray(),
                "META-INF/container.xml" to """
                    <?xml version="1.0" encoding="UTF-8"?>
                    <container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
                      <rootfiles>
                        <rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/>
                      </rootfiles>
                    </container>
                """.trimIndent().toByteArray(),
                "OEBPS/content.opf" to """
                    <?xml version="1.0" encoding="UTF-8"?>
                    <package xmlns="http://www.idpf.org/2007/opf" version="2.0">
                      <metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
                        <dc:title>Guards! Guards!</dc:title>
                      </metadata>
                      <manifest>
                        <item id="ncx" href="toc.ncx" media-type="application/x-dtbncx+xml"/>
                        <item id="ch1" href="Text/ch1.xhtml" media-type="application/xhtml+xml"/>
                        <item id="ch2" href="Text/ch2.xhtml" media-type="application/xhtml+xml"/>
                      </manifest>
                      <spine toc="ncx">
                        <itemref idref="ch1"/>
                        <itemref idref="ch2"/>
                      </spine>
                    </package>
                """.trimIndent().toByteArray(),
                "OEBPS/toc.ncx" to """
                    <?xml version="1.0" encoding="UTF-8"?>
                    <!DOCTYPE ncx PUBLIC "-//NISO//DTD ncx 2005-1//EN" "http://www.daisy.org/z3986/2005/ncx-2005-1.dtd">
                    <ncx xmlns="http://www.daisy.org/z3986/2005/ncx/" version="2005-1">
                      <docTitle><text>Guards! Guards!</text></docTitle>
                      <docAuthor><text>Terry Pratchett</text></docAuthor>
                      <navMap>
                        <navPoint id="p1" playOrder="1">
                          <navLabel><text>Chapter 1 &mdash; Dragons</text></navLabel>
                          <content src="Text/ch1.xhtml#start"/>
                        </navPoint>
                        <navPoint id="p2" playOrder="2">
                          <navLabel><text>Caf&eacute; Scene</text></navLabel>
                          <content src="Text/ch2.xhtml"/>
                        </navPoint>
                      </navMap>
                    </ncx>
                """.trimIndent().toByteArray(),
                "OEBPS/Text/ch1.xhtml" to "<html><body><p>Hello dragons</p></body></html>".toByteArray(),
                "OEBPS/Text/ch2.xhtml" to "<html><body><p>Second chapter</p></body></html>".toByteArray()
            )
        )

        val destDir = tempFolder.newFolder("out_epub2")
        val book = EpubParser.parse(epub, destDir)

        assertEquals("Guards! Guards!", book.title)
        assertEquals(2, book.chapters.size)
        assertEquals("Chapter 1 \u2014 Dragons", book.chapters[0].title)
        assertEquals("OEBPS/Text/ch1.xhtml", book.chapters[0].relativePath)
        assertEquals("Caf\u00E9 Scene", book.chapters[1].title)
    }

    @Test
    fun parseWebToEpub3WithBomEntitiesSpecialCharsAndNestedSpanTitles() {
        val bom = "\uFEFF"
        val epub = createZip(
            "webtoepub3.epub",
            mapOf(
                "mimetype" to "application/epub+zip".toByteArray(),
                // Case-insensitive container path
                "meta-inf/CONTAINER.XML" to (bom + """
                    <?xml version="1.0" encoding="UTF-8"?>
                    <!DOCTYPE container [ <!ENTITY test "ok"> ]>
                    <container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
                      <rootfiles>
                        <rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/>
                      </rootfiles>
                    </container>
                """.trimIndent()).toByteArray(Charsets.UTF_8),
                "OEBPS/content.opf" to (bom + """
                    <?xml version="1.0" encoding="UTF-8"?>
                    <package xmlns="http://www.idpf.org/2007/opf" version="3.0">
                      <metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
                        <dc:title>Web Novel: C++ &amp; Dragons</dc:title>
                      </metadata>
                      <manifest>
                        <item id="nav" href="Text/nav.xhtml" media-type="application/xhtml+xml" properties="nav"/>
                        <item id="ch1" href="Text/0001_Part+1_%231_What!%20(50%25).xhtml" media-type="application/xhtml+xml"/>
                        <item id="ch2" href="Text/0002_End.htm" media-type="application/octet-stream"/>
                      </manifest>
                      <spine>
                        <itemref idref="ch1"/>
                        <itemref idref="ch2"/>
                      </spine>
                    </package>
                """.trimIndent()).toByteArray(Charsets.UTF_8),
                "OEBPS/Text/nav.xhtml" to (bom + """
                    <?xml version="1.0" encoding="UTF-8"?>
                    <!DOCTYPE html>
                    <html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops">
                      <head><title/></head>
                      <body>
                        <nav epub:type="toc">
                          <ol>
                            <li><a href="0001_Part+1_%231_What!%20(50%25).xhtml"><span>Chapter&nbsp;1: What! #1</span></a></li>
                            <li><a href="../Text/0002_End.htm#top">Final&hellip;</a></li>
                          </ol>
                        </nav>
                      </body>
                    </html>
                """.trimIndent()).toByteArray(Charsets.UTF_8),
                "OEBPS/Text/0001_Part+1_#1_What! (50%).xhtml" to "<html><body><p>Body 1</p></body></html>".toByteArray(),
                "OEBPS/Text/0002_End.htm" to "<html><body><p>Body 2</p></body></html>".toByteArray()
            )
        )

        val destDir = tempFolder.newFolder("out_webtoepub")
        val book = EpubParser.parse(epub, destDir)

        assertEquals("Web Novel: C++ & Dragons", book.title)
        assertEquals(2, book.chapters.size)
        assertEquals("Chapter 1: What! #1", book.chapters[0].title)
        assertEquals("OEBPS/Text/0001_Part+1_#1_What! (50%).xhtml", book.chapters[0].relativePath)
        assertEquals("Final\u2026", book.chapters[1].title)
        assertEquals("OEBPS/Text/0002_End.htm", book.chapters[1].relativePath)
    }

    @Test
    fun parseNonLinearSpineFallbackAndDocTocRole() {
        val epub = createZip(
            "nonlinear.epub",
            mapOf(
                "content.opf" to """
                    <package version="3.0">
                      <metadata><dc:title xmlns:dc="http://purl.org/dc/elements/1.1/">Solo Book</dc:title></metadata>
                      <manifest>
                        <item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/>
                        <item id="cover" href="cover.xhtml" media-type="application/xhtml+xml"/>
                      </manifest>
                      <spine>
                        <itemref idref="cover" linear="no"/>
                      </spine>
                    </package>
                """.trimIndent().toByteArray(),
                "nav.xhtml" to """
                    <html><body><nav role="doc-toc"><ol><li><a href="cover.xhtml">Cover Page</a></li></ol></nav></body></html>
                """.trimIndent().toByteArray(),
                "cover.xhtml" to "<html><body><p>Cover</p></body></html>".toByteArray()
            )
        )

        val destDir = tempFolder.newFolder("out_nonlinear")
        val book = EpubParser.parse(epub, destDir)

        assertEquals(1, book.chapters.size)
        assertEquals("Cover Page", book.chapters[0].title)
    }

    @Test
    fun parseRejectsZipSlipTraversal() {
        val epub = createZip(
            "zipslip.epub",
            mapOf(
                "../../evil.txt" to "owned".toByteArray()
            )
        )

        val destDir = tempFolder.newFolder("out_zipslip")
        try {
            EpubParser.parse(epub, destDir)
            fail("Expected EpubParseException on Zip Slip entry")
        } catch (e: EpubParser.EpubParseException) {
            assertTrue(e.message.orEmpty().contains("Zip Slip"))
        }
    }

    @Test
    fun parseRejectsCorruptNonEpubFile() {
        val bogus = tempFolder.newFile("corrupt.epub")
        bogus.writeText("this is definitely not a zip archive")
        val destDir = tempFolder.newFolder("out_corrupt")
        try {
            EpubParser.parse(bogus, destDir)
            fail("Expected EpubParseException on corrupt file")
        } catch (_: EpubParser.EpubParseException) {
            // Expected
        }
    }

    @Test
    fun decodeUriPathPreservesPlusAndSurrogatePairs() {
        val emoji = "\uD83D\uDC09" // dragon emoji (surrogate pair)
        val decoded = EpubParser.decodeUriPath("Part+1_%231_${emoji}_%20End.xhtml")
        assertEquals("Part+1_#1_${emoji}_ End.xhtml", decoded)
    }
}
