package za.kilowatch.ultimatefilemanager.download

import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class DownloadCategoryMatcherTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun resolveCategory_matchesDefaultExtensionsAndFallsBackToOther() {
        assertEquals("COMPRESSED", DownloadCategoryMatcher.resolveCategory("backup.tar.gz"))
        assertEquals("VIDEOS", DownloadCategoryMatcher.resolveCategory("movie.MKV"))
        assertEquals("PROGRAMS", DownloadCategoryMatcher.resolveCategory("app-release.apk"))
        assertEquals("DOCUMENTS", DownloadCategoryMatcher.resolveCategory("manual.pdf"))
        assertEquals("MUSIC", DownloadCategoryMatcher.resolveCategory("track.flac"))
        assertEquals("IMAGES", DownloadCategoryMatcher.resolveCategory("photo.webp"))
        assertEquals("OTHER", DownloadCategoryMatcher.resolveCategory("unknown.xyz123"))
    }

    @Test
    fun serializeAndParseRules_roundTripsCustomExtensions() {
        val custom = DownloadCategoryMatcher.defaultRules().map { rule ->
            if (rule.category == "DOCUMENTS") rule.copy(extensions = rule.extensions + "djvu") else rule
        }
        val json = DownloadCategoryMatcher.serializeRules(custom)
        assertEquals("DOCUMENTS", DownloadCategoryMatcher.resolveCategory("book.djvu", json))
    }

    @Test
    fun generateUniqueFileName_appendsCounterWhenExists() {
        val dir = tempFolder.newFolder("dl")
        File(dir, "sample.zip").writeText("a")
        File(dir, "sample (1).zip").writeText("b")
        assertEquals("sample (2).zip", DownloadCategoryMatcher.generateUniqueFileName(dir, "sample.zip"))
    }
}
