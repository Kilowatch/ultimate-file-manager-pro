package za.kilowatch.ultimatefilemanager.viewer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DocumentThumbnailPolicyTest {

    @Test
    fun pdfCategoryRecognized() {
        assertTrue(DocumentThumbnailPolicy.isDocumentThumbnailSupported("pdf"))
        assertTrue(DocumentThumbnailPolicy.isDocumentThumbnailSupported("PDF"))
        assertEquals(DocumentThumbCategory.PDF, DocumentThumbnailPolicy.getCategory("pdf"))
    }

    @Test
    fun presentationCategoryRecognized() {
        val exts = listOf("pptx", "pptm", "ppsx", "potx", "potm", "ppt", "pps", "pot", "odp", "fodp", "otp")
        for (ext in exts) {
            assertTrue("Expected supported: $ext", DocumentThumbnailPolicy.isDocumentThumbnailSupported(ext))
            assertEquals("Expected PRESENTATION for $ext", DocumentThumbCategory.PRESENTATION, DocumentThumbnailPolicy.getCategory(ext))
        }
    }

    @Test
    fun spreadsheetCategoryRecognized() {
        val exts = listOf("xls", "xlsx", "csv", "xlsm", "xltx", "xltm", "xlt", "xlsb")
        for (ext in exts) {
            assertTrue("Expected supported: $ext", DocumentThumbnailPolicy.isDocumentThumbnailSupported(ext))
            assertEquals("Expected SPREADSHEET for $ext", DocumentThumbCategory.SPREADSHEET, DocumentThumbnailPolicy.getCategory(ext))
        }
    }

    @Test
    fun wordDocCategoryRecognized() {
        val exts = listOf("docx", "docm", "dotx", "dotm", "doc", "dot", "rtf", "vsdx")
        for (ext in exts) {
            assertTrue("Expected supported: $ext", DocumentThumbnailPolicy.isDocumentThumbnailSupported(ext))
            assertEquals("Expected WORD_DOC for $ext", DocumentThumbCategory.WORD_DOC, DocumentThumbnailPolicy.getCategory(ext))
        }
    }

    @Test
    fun epubCategoryRecognized() {
        assertTrue(DocumentThumbnailPolicy.isDocumentThumbnailSupported("epub"))
        assertEquals(DocumentThumbCategory.EPUB, DocumentThumbnailPolicy.getCategory("EPUB"))
    }

    @Test
    fun textProseCategoryRecognized() {
        val exts = listOf("txt", "log", "md", "markdown", "html", "htm", "xhtml", "srt", "vtt", "m3u8", "dat")
        for (ext in exts) {
            assertTrue("Expected supported: $ext", DocumentThumbnailPolicy.isDocumentThumbnailSupported(ext))
            assertEquals("Expected TEXT_PROSE for $ext", DocumentThumbCategory.TEXT_PROSE, DocumentThumbnailPolicy.getCategory(ext))
        }
    }

    @Test
    fun textCodeCategoryRecognized() {
        val exts = listOf("kt", "java", "py", "json", "xml", "yaml", "yml", "sh", "sql", "cpp", "rs", "go", "swift", "dart")
        for (ext in exts) {
            assertTrue("Expected supported: $ext", DocumentThumbnailPolicy.isDocumentThumbnailSupported(ext))
            assertEquals("Expected TEXT_CODE for $ext", DocumentThumbCategory.TEXT_CODE, DocumentThumbnailPolicy.getCategory(ext))
        }
    }

    @Test
    fun excludedMediaArchivesApksAndSvgReturnFalseAndNull() {
        val excluded = listOf(
            // Vector & raster images
            "svg", "svgz", "png", "jpg", "jpeg", "webp", "gif", "heic", "avif", "dng", "bmp",
            // Video
            "mp4", "mkv", "webm", "avi", "mov",
            // Audio
            "mp3", "flac", "wav", "ogg", "m4a", "opus",
            // Packages, archives, torrents
            "apk", "apks", "xapk", "zip", "7z", "rar", "tar", "gz", "iso", "torrent"
        )
        for (ext in excluded) {
            assertFalse("Expected excluded: $ext", DocumentThumbnailPolicy.isDocumentThumbnailSupported(ext))
            assertNull("Expected null category for $ext", DocumentThumbnailPolicy.getCategory(ext))
        }
    }

    @Test
    fun dotConfigFilesSupportedAsTextCode() {
        assertTrue(DocumentThumbnailPolicy.isDotConfigFile(".gitignore"))
        assertTrue(DocumentThumbnailPolicy.isDotConfigFile(".env"))
        assertTrue(DocumentThumbnailPolicy.isDotConfigFile(".env.local"))
        assertTrue(DocumentThumbnailPolicy.isDotConfigFile(".bashrc"))
        assertFalse(DocumentThumbnailPolicy.isDotConfigFile("."))
        assertFalse(DocumentThumbnailPolicy.isDotConfigFile(".hidden.png"))

        assertTrue(DocumentThumbnailPolicy.isDocumentThumbnailSupported("", ".gitignore"))
        assertTrue(DocumentThumbnailPolicy.isDocumentThumbnailSupported("gitignore", ".gitignore"))
        assertTrue(DocumentThumbnailPolicy.isDocumentThumbnailSupported("", ".env.local"))
        assertEquals(DocumentThumbCategory.TEXT_CODE, DocumentThumbnailPolicy.getCategory("", ".gitignore"))
        assertEquals(DocumentThumbCategory.TEXT_CODE, DocumentThumbnailPolicy.getCategory("", ".env.local"))
        assertEquals(DocumentThumbCategory.TEXT_CODE, DocumentThumbnailPolicy.getCategory("local", ".env.local"))
    }

    @Test
    fun headStreamableTextClassification() {
        assertTrue(DocumentThumbnailPolicy.isHeadStreamableText("txt"))
        assertTrue(DocumentThumbnailPolicy.isHeadStreamableText("kt"))
        assertTrue(DocumentThumbnailPolicy.isHeadStreamableText("csv"))
        assertTrue(DocumentThumbnailPolicy.isHeadStreamableText("rtf"))
        assertTrue(DocumentThumbnailPolicy.isHeadStreamableText("srt"))
        assertTrue(DocumentThumbnailPolicy.isHeadStreamableText("", ".gitignore"))
        assertTrue(DocumentThumbnailPolicy.isHeadStreamableText("", ".env.local"))

        assertFalse(DocumentThumbnailPolicy.isHeadStreamableText("pdf"))
        assertFalse(DocumentThumbnailPolicy.isHeadStreamableText("docx"))
        assertFalse(DocumentThumbnailPolicy.isHeadStreamableText("xlsx"))
        assertFalse(DocumentThumbnailPolicy.isHeadStreamableText("pptx"))
        assertFalse(DocumentThumbnailPolicy.isHeadStreamableText("epub"))
        assertFalse(DocumentThumbnailPolicy.isHeadStreamableText("png"))
    }

    @Test
    fun isLikelyBinaryDataDetectsEmptyNulControlAndAllowsUtf8() {
        assertTrue(DocumentThumbnailPolicy.isLikelyBinaryData(ByteArray(0)))
        assertTrue(DocumentThumbnailPolicy.isLikelyBinaryData(byteArrayOf('H'.code.toByte(), 0, 'i'.code.toByte())))

        // Control byte ratio boundary: 10% -> false, 11% -> true
        val tenPercentControl = ByteArray(100) { idx -> if (idx < 10) 0x01 else 'A'.code.toByte() }
        assertFalse(DocumentThumbnailPolicy.isLikelyBinaryData(tenPercentControl))

        val elevenPercentControl = ByteArray(100) { idx -> if (idx < 11) 0x01 else 'A'.code.toByte() }
        assertTrue(DocumentThumbnailPolicy.isLikelyBinaryData(elevenPercentControl))

        // >10% non-printable control bytes (0x01)
        val highControl = ByteArray(100) { idx -> if (idx < 15) 0x01 else 'A'.code.toByte() }
        assertTrue(DocumentThumbnailPolicy.isLikelyBinaryData(highControl))

        // Valid UTF-8 text with tabs, newlines, and non-ASCII characters
        val validUtf8 = "Hello, world!\tLine 1\r\nCafé naïve 日本語 🚀\n".toByteArray(Charsets.UTF_8)
        assertFalse(DocumentThumbnailPolicy.isLikelyBinaryData(validUtf8))
    }
}
