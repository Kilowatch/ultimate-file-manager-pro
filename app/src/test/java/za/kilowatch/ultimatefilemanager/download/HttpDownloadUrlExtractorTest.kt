package za.kilowatch.ultimatefilemanager.download

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HttpDownloadUrlExtractorTest {

    @Test
    fun acceptsDirectHttpAndHttpsUrls() {
        assertTrue(HttpDownloadUrlExtractor.isValidHttpUrl("https://example.com/files/archive.zip"))
        assertTrue(HttpDownloadUrlExtractor.isValidHttpUrl("http://cdn.example.org/app-v1.2.3.apk?token=abc"))
        assertEquals(
            "https://example.com/files/archive.zip",
            HttpDownloadUrlExtractor.extractHttpUrl("  https://example.com/files/archive.zip  ")
        )
    }

    @Test
    fun extractsUrlFromSharedTextAndStripsTrailingPunctuation() {
        val shared = "Check out this release: https://example.com/releases/app-v1.2.apk!"
        assertEquals(
            "https://example.com/releases/app-v1.2.apk",
            HttpDownloadUrlExtractor.extractHttpUrl(shared)
        )

        val wrappedInParens = "Download (https://example.com/manual.pdf)."
        assertEquals(
            "https://example.com/manual.pdf",
            HttpDownloadUrlExtractor.extractHttpUrl(wrappedInParens)
        )
    }

    @Test
    fun preservesBalancedParenthesesInsideUrls() {
        val url = "https://example.com/files/Archive_(2026).zip"
        assertEquals(url, HttpDownloadUrlExtractor.extractHttpUrl("Here it is: $url."))
    }

    @Test
    fun rejectsNonHttpSchemes() {
        assertFalse(HttpDownloadUrlExtractor.isValidHttpUrl("file:///storage/emulated/0/test.zip"))
        assertFalse(HttpDownloadUrlExtractor.isValidHttpUrl("content://media/external/file/1"))
        assertFalse(HttpDownloadUrlExtractor.isValidHttpUrl("javascript:alert(1)"))
        assertFalse(HttpDownloadUrlExtractor.isValidHttpUrl("ftp://files.example.com/a.zip"))
        assertNull(HttpDownloadUrlExtractor.extractHttpUrl("file:///etc/passwd"))
        assertNull(HttpDownloadUrlExtractor.extractHttpUrl("javascript:void(0)"))
    }

    @Test
    fun rejectsBlankMalformedAndControlCharacters() {
        assertNull(HttpDownloadUrlExtractor.extractHttpUrl(null))
        assertNull(HttpDownloadUrlExtractor.extractHttpUrl(""))
        assertNull(HttpDownloadUrlExtractor.extractHttpUrl("   "))
        assertNull(HttpDownloadUrlExtractor.extractHttpUrl("Just some shared text with no link"))
        assertFalse(HttpDownloadUrlExtractor.isValidHttpUrl("https://"))
        assertFalse(HttpDownloadUrlExtractor.isValidHttpUrl("https://example.com/file\nname.zip"))
        assertFalse(HttpDownloadUrlExtractor.isValidHttpUrl("https://example.com/file with space.zip"))
    }

    @Test
    fun rejectsOversizedPayloads() {
        val hugeText = "https://example.com/" + "a".repeat(HttpDownloadUrlExtractor.MAX_SHARED_TEXT_LENGTH)
        assertNull(HttpDownloadUrlExtractor.extractHttpUrl(hugeText))

        val hugeUrl = "https://example.com/" + "a".repeat(HttpDownloadUrlExtractor.MAX_URL_LENGTH)
        assertFalse(HttpDownloadUrlExtractor.isValidHttpUrl(hugeUrl))
    }

    @Test
    fun extractsSafeFileNamesAndBlocksTraversal() {
        assertEquals("archive.zip", HttpDownloadUrlExtractor.extractSafeFileName("https://example.com/files/archive.zip?token=1#top"))
        assertEquals("download", HttpDownloadUrlExtractor.extractSafeFileName("https://example.com/.."))
        assertEquals("download", HttpDownloadUrlExtractor.extractSafeFileName("https://example.com/."))
        assertEquals("download", HttpDownloadUrlExtractor.extractSafeFileName("https://example.com/"))
        assertEquals("download", HttpDownloadUrlExtractor.extractSafeFileName("https://example.com/path/..#frag"))
        assertEquals("app.apk", HttpDownloadUrlExtractor.extractSafeFileName("https://example.com/dl/app.apk#section"))
    }

    @Test
    fun detectsDownloadableUrlsVsNormalWebPages() {
        // Downloadable file extensions (including multi-dot versioned APKs from WhatsApp/GitHub)
        assertTrue(HttpDownloadUrlExtractor.isDownloadableUrl("https://github.com/user/repo/releases/download/v2.2.9/UFM-2.2.9-release.apk"))
        assertTrue(HttpDownloadUrlExtractor.isDownloadableUrl("https://example.com/files/backup.2026.zip?token=xyz"))
        assertTrue(HttpDownloadUrlExtractor.isDownloadableUrl("https://cdn.example.org/docs/manual.PDF"))
        assertTrue(HttpDownloadUrlExtractor.isDownloadableUrl("https://files.example.com/movie.mp4"))
        assertTrue(HttpDownloadUrlExtractor.isDownloadableUrl("https://mirror.example.org/ubuntu-24.04.iso"))

        // Download query hints
        assertTrue(HttpDownloadUrlExtractor.isDownloadableUrl("https://drive.google.com/uc?export=download&id=12345"))
        assertTrue(HttpDownloadUrlExtractor.isDownloadableUrl("https://example.com/get?file=installer.apk"))

        // Explicit downloadable MIME types
        assertTrue(HttpDownloadUrlExtractor.isDownloadableUrl("https://example.com/download/12345", "application/vnd.android.package-archive"))
        assertTrue(HttpDownloadUrlExtractor.isDownloadableUrl("https://example.com/download/12345", "application/octet-stream"))

        // Normal web pages must NOT be treated as downloads (forwarded to fallback browser)
        assertFalse(HttpDownloadUrlExtractor.isDownloadableUrl("https://www.google.com"))
        assertFalse(HttpDownloadUrlExtractor.isDownloadableUrl("https://www.google.com/search?q=android"))
        assertFalse(HttpDownloadUrlExtractor.isDownloadableUrl("https://github.com/user/repo"))
        assertFalse(HttpDownloadUrlExtractor.isDownloadableUrl("https://news.example.com/article.html", "text/html"))
        assertFalse(HttpDownloadUrlExtractor.isDownloadableUrl("https://example.com/page.php?id=42"))
    }
}
