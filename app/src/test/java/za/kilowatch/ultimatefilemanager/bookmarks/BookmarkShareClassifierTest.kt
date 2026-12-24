package za.kilowatch.ultimatefilemanager.bookmarks

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import za.kilowatch.ultimatefilemanager.bookmarks.util.BookmarkShareClassifier
import za.kilowatch.ultimatefilemanager.bookmarks.util.BookmarkShareKind

class BookmarkShareClassifierTest {

    @Test
    fun `browser share with text-plain mime, URL, and favicon preview URI classifies as WEB_LINK with fallback`() {
        val result = BookmarkShareClassifier.classify(
            action = "android.intent.action.SEND",
            mimeType = "text/plain",
            extractedUrl = "https://example.com/article",
            plainText = null,
            uriCount = 1
        )
        assertEquals(BookmarkShareKind.WEB_LINK, result.kind)
        assertEquals("https://example.com/article", result.url)
        assertTrue(result.hasFallbackPreviewUri)
    }

    @Test
    fun `share with text-plain charset parameter, URL, and preview URI classifies as WEB_LINK`() {
        val result = BookmarkShareClassifier.classify(
            action = "android.intent.action.SEND",
            mimeType = "text/plain; charset=utf-8",
            extractedUrl = "https://example.com/post",
            plainText = null,
            uriCount = 1
        )
        assertEquals(BookmarkShareKind.WEB_LINK, result.kind)
        assertTrue(result.hasFallbackPreviewUri)
    }

    @Test
    fun `share with null mime, URL, and preview URI classifies as WEB_LINK with fallback`() {
        val result = BookmarkShareClassifier.classify(
            action = "android.intent.action.SEND",
            mimeType = null,
            extractedUrl = "https://news.ycombinator.com/item?id=12345",
            plainText = null,
            uriCount = 1
        )
        assertEquals(BookmarkShareKind.WEB_LINK, result.kind)
        assertTrue(result.hasFallbackPreviewUri)
    }

    @Test
    fun `share with wildcard mime, URL, and single preview URI classifies as WEB_LINK regardless of source`() {
        val result = BookmarkShareClassifier.classify(
            action = "android.intent.action.SEND",
            mimeType = "*/*",
            extractedUrl = "https://example.org/docs",
            plainText = null,
            uriCount = 1
        )
        assertEquals(BookmarkShareKind.WEB_LINK, result.kind)
        assertTrue(result.hasFallbackPreviewUri)
    }

    @Test
    fun `share with wildcard mime, URL, and multiple URIs classifies as MEDIA_FILES`() {
        val result = BookmarkShareClassifier.classify(
            action = "android.intent.action.SEND",
            mimeType = "*/*",
            extractedUrl = "https://example.org/docs",
            plainText = null,
            uriCount = 2
        )
        assertEquals(BookmarkShareKind.MEDIA_FILES, result.kind)
        assertFalse(result.hasFallbackPreviewUri)
    }

    @Test
    fun `photo share with image-jpeg mime and URL in caption classifies as MEDIA_FILES`() {
        val result = BookmarkShareClassifier.classify(
            action = "android.intent.action.SEND",
            mimeType = "image/jpeg",
            extractedUrl = "https://example.com/source",
            plainText = null,
            uriCount = 1
        )
        assertEquals(BookmarkShareKind.MEDIA_FILES, result.kind)
        assertFalse(result.hasFallbackPreviewUri)
    }

    @Test
    fun `pdf share with application-pdf mime and URL in text classifies as MEDIA_FILES`() {
        val result = BookmarkShareClassifier.classify(
            action = "android.intent.action.SEND",
            mimeType = "application/pdf",
            extractedUrl = "https://example.com/report.pdf",
            plainText = null,
            uriCount = 1
        )
        assertEquals(BookmarkShareKind.MEDIA_FILES, result.kind)
        assertFalse(result.hasFallbackPreviewUri)
    }

    @Test
    fun `ACTION_SEND_MULTIPLE with URL and URIs classifies as MEDIA_FILES`() {
        val result = BookmarkShareClassifier.classify(
            action = "android.intent.action.SEND_MULTIPLE",
            mimeType = "text/plain",
            extractedUrl = "https://example.com",
            plainText = null,
            uriCount = 2
        )
        assertEquals(BookmarkShareKind.MEDIA_FILES, result.kind)
        assertFalse(result.hasFallbackPreviewUri)
    }

    @Test
    fun `pure URL share without URIs classifies as WEB_LINK without fallback`() {
        val result = BookmarkShareClassifier.classify(
            action = "android.intent.action.SEND",
            mimeType = "text/plain",
            extractedUrl = "https://kilowatch.co.za",
            plainText = null,
            uriCount = 0
        )
        assertEquals(BookmarkShareKind.WEB_LINK, result.kind)
        assertEquals("https://kilowatch.co.za", result.url)
        assertFalse(result.hasFallbackPreviewUri)
    }

    @Test
    fun `pure file share without URL classifies as MEDIA_FILES`() {
        val result = BookmarkShareClassifier.classify(
            action = "android.intent.action.SEND",
            mimeType = "image/png",
            extractedUrl = null,
            plainText = null,
            uriCount = 1
        )
        assertEquals(BookmarkShareKind.MEDIA_FILES, result.kind)
        assertNull(result.url)
        assertFalse(result.hasFallbackPreviewUri)
    }

    @Test
    fun `plain text share without URL or URIs classifies as TEXT_NOTE`() {
        val result = BookmarkShareClassifier.classify(
            action = "android.intent.action.SEND",
            mimeType = "text/plain",
            extractedUrl = null,
            plainText = "Remember to buy milk",
            uriCount = 0
        )
        assertEquals(BookmarkShareKind.TEXT_NOTE, result.kind)
        assertNull(result.url)
        assertFalse(result.hasFallbackPreviewUri)
    }

    @Test
    fun `empty share classifies as EMPTY`() {
        val result = BookmarkShareClassifier.classify(
            action = "android.intent.action.SEND",
            mimeType = "text/plain",
            extractedUrl = null,
            plainText = "   ",
            uriCount = 0
        )
        assertEquals(BookmarkShareKind.EMPTY, result.kind)
    }

    @Test
    fun `isValidWebUrl accepts http and https with host and rejects dangerous or malformed schemes`() {
        assertTrue(BookmarkShareClassifier.isValidWebUrl("https://example.com/path?a=1#top"))
        assertTrue(BookmarkShareClassifier.isValidWebUrl("http://example.com"))
        assertTrue(BookmarkShareClassifier.isValidWebUrl("HTTPS://EXAMPLE.COM/page"))

        assertFalse(BookmarkShareClassifier.isValidWebUrl(null))
        assertFalse(BookmarkShareClassifier.isValidWebUrl(""))
        assertFalse(BookmarkShareClassifier.isValidWebUrl("file:///etc/passwd"))
        assertFalse(BookmarkShareClassifier.isValidWebUrl("content://com.android.chrome.FileProvider/favicon.png"))
        assertFalse(BookmarkShareClassifier.isValidWebUrl("javascript:alert(1)"))
        assertFalse(BookmarkShareClassifier.isValidWebUrl("https://"))
        assertFalse(BookmarkShareClassifier.isValidWebUrl("not a url"))
    }

    @Test
    fun `extractUrlFromText extracts clean URL and trims trailing sentence punctuation`() {
        assertEquals(
            "https://example.com/article",
            BookmarkShareClassifier.extractUrlFromText("Check this out: https://example.com/article.")
        )
        assertEquals(
            "https://en.wikipedia.org/wiki/Kotlin_(programming_language)",
            BookmarkShareClassifier.extractUrlFromText("See (https://en.wikipedia.org/wiki/Kotlin_(programming_language))")
        )
        assertNull(BookmarkShareClassifier.extractUrlFromText("Just some plain text without links"))
    }

    @Test
    fun `isBrowserPackage recognizes common Android browsers`() {
        assertTrue(BookmarkShareClassifier.isBrowserPackage("com.android.chrome"))
        assertTrue(BookmarkShareClassifier.isBrowserPackage("org.mozilla.firefox"))
        assertTrue(BookmarkShareClassifier.isBrowserPackage("com.brave.browser"))
        assertFalse(BookmarkShareClassifier.isBrowserPackage("com.whatsapp"))
        assertFalse(BookmarkShareClassifier.isBrowserPackage(null))
    }
}
