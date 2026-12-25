package za.kilowatch.ultimatefilemanager.viewer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class EpubAssetInterceptorTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val darkStyle = EpubAssetInterceptor.ReaderStyle(
        backgroundColor = "#141624",
        textColor = "#E6E8F0",
        linkColor = "#7EC8E3",
        fontSizePx = 19
    )

    @Test
    fun buildAndDecodeChapterUrlRoundTripWithSpecialChars() {
        val relPath = "OEBPS/Text/0001_Part+1_#1_What? (50%).xhtml"
        val url = EpubAssetInterceptor.buildChapterUrl(relPath, "sec_1")

        assertTrue(url.startsWith("https://appassets.androidplatform.net/epub/"))
        assertTrue(url.contains("%231"))
        assertTrue(url.contains("%3F"))
        assertTrue(url.contains("%25"))
        assertTrue(url.endsWith("#sec_1"))

        val rawPath = url.substringAfter("https://appassets.androidplatform.net").substringBefore('#')
        val decoded = EpubAssetInterceptor.decodeVirtualPath(rawPath)
        assertEquals(relPath, decoded)
    }

    @Test
    fun decodeVirtualPathRejectsTraversalAndNormalizesDot() {
        assertNull(EpubAssetInterceptor.decodeVirtualPath("/epub/../../etc/passwd"))
        assertNull(EpubAssetInterceptor.decodeVirtualPath("/other/ch1.xhtml"))
        assertEquals(
            "OEBPS/Text/ch1.xhtml",
            EpubAssetInterceptor.decodeVirtualPath("/epub/OEBPS/./Text/ch1.xhtml")
        )
    }

    @Test
    fun mimeTypeForPathServesXhtmlAsTextHtml() {
        assertEquals("text/html", EpubAssetInterceptor.mimeTypeForPath("Chapter 1.xhtml"))
        assertEquals("text/html", EpubAssetInterceptor.mimeTypeForPath("index.HTML"))
        assertEquals("text/html", EpubAssetInterceptor.mimeTypeForPath("page.htm"))
        assertEquals("image/jpeg", EpubAssetInterceptor.mimeTypeForPath("cover.jpg"))
        assertEquals("image/svg+xml", EpubAssetInterceptor.mimeTypeForPath("icon.svg"))
        assertEquals("text/css", EpubAssetInterceptor.mimeTypeForPath("style.css"))
    }

    @Test
    fun injectThemeCssExpandsSelfClosingTitleAndIgnoresCommentedHeadClose() {
        val xhtml = """
            <?xml version="1.0" encoding="utf-8"?>
            <html>
              <head>
                <title/>
                <!-- </head> -->
                <script src="x.js"/>
              </head>
              <body><p>Dragon text</p></body>
            </html>
        """.trimIndent()

        val result = EpubAssetInterceptor.injectThemeCss(xhtml, darkStyle)

        assertFalse(result.contains("<?xml"))
        assertTrue(result.contains("<title></title>"))
        assertTrue(result.contains("<script src=\"x.js\"></script>"))
        assertTrue(result.contains("<style id=\"ufm-epub-theme\">"))
        assertTrue(result.contains("#141624"))
        assertTrue(result.contains("font-size: 19px !important;"))
        // Style tag must appear AFTER the commented </head> and BEFORE the real </head>
        val commentIdx = result.indexOf("<!-- </head> -->")
        val styleIdx = result.indexOf("<style id=\"ufm-epub-theme\">")
        val realHeadCloseIdx = result.lastIndexOf("</head>")
        assertTrue(styleIdx > commentIdx)
        assertTrue(styleIdx < realHeadCloseIdx)
    }

    @Test
    fun resolveAssetBlocksExternalHostsAndServesLocalXhtml() {
        val root = tempFolder.newFolder("epub_root")
        val textDir = File(root, "OEBPS/Text").apply { mkdirs() }
        val chapterFile = File(textDir, "Ch #1.xhtml")
        chapterFile.writeText("<html><head><title/></head><body><p>Hello</p></body></html>")

        val interceptor = EpubAssetInterceptor(root) { darkStyle }

        // External host blocked
        assertEquals(
            EpubAssetInterceptor.AssetResult.Blocked,
            interceptor.resolveAsset("https", "example.com", "/evil.js")
        )
        // Non-https scheme blocked
        assertEquals(
            EpubAssetInterceptor.AssetResult.Blocked,
            interceptor.resolveAsset("http", EpubAssetInterceptor.VIRTUAL_HOST, "/epub/OEBPS/Text/Ch%20%231.xhtml")
        )
        // Local XHTML served as injected HTML
        val local = interceptor.resolveAsset(
            "https",
            EpubAssetInterceptor.VIRTUAL_HOST,
            "/epub/OEBPS/Text/Ch%20%231.xhtml"
        )
        assertTrue(local is EpubAssetInterceptor.AssetResult.Html)
        val html = (local as EpubAssetInterceptor.AssetResult.Html).bytes.toString(Charsets.UTF_8)
        assertTrue(html.contains("<style id=\"ufm-epub-theme\">"))
        assertTrue(html.contains("<title></title>"))
    }

    @Test
    fun resolveInternalLinkMatchesChapterAndFragment() {
        val chapters = listOf(
            EpubParser.EpubChapter("c1", "Ch 1", "/tmp/OEBPS/ch1.xhtml", "OEBPS/ch1.xhtml"),
            EpubParser.EpubChapter("c2", "Ch 2", "/tmp/OEBPS/ch #2.xhtml", "OEBPS/ch #2.xhtml")
        )

        val target = EpubAssetInterceptor.resolveInternalLink(
            scheme = "https",
            host = EpubAssetInterceptor.VIRTUAL_HOST,
            rawPath = "/epub/OEBPS/ch%20%232.xhtml",
            fragment = "footnote1",
            chapters = chapters
        )
        assertEquals(1, target?.chapterIndex)
        assertEquals("footnote1", target?.fragment)

        // External host returns null
        assertNull(
            EpubAssetInterceptor.resolveInternalLink(
                scheme = "https",
                host = "evil.example",
                rawPath = "/epub/OEBPS/ch1.xhtml",
                fragment = null,
                chapters = chapters
            )
        )
    }
}
