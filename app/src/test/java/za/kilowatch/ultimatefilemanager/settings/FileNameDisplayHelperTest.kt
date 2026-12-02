package za.kilowatch.ultimatefilemanager.settings

import org.junit.Assert.assertEquals
import org.junit.Test

class FileNameDisplayHelperTest {

    @Test
    fun `when showExtensions is true returns all names unchanged`() {
        assertEquals("report.docx", FileNameDisplayHelper.formatDisplayName("report.docx", isDirectory = false, showExtensions = true))
        assertEquals("archive.tar.gz", FileNameDisplayHelper.formatDisplayName("archive.tar.gz", isDirectory = false, showExtensions = true))
        assertEquals("Backup.2026", FileNameDisplayHelper.formatDisplayName("Backup.2026", isDirectory = true, showExtensions = true))
    }

    @Test
    fun `directories are never stripped even when containing dots`() {
        assertEquals("Backup.2026", FileNameDisplayHelper.formatDisplayName("Backup.2026", isDirectory = true, showExtensions = false))
        assertEquals("com.example.app", FileNameDisplayHelper.formatDisplayName("com.example.app", isDirectory = true, showExtensions = false))
        assertEquals("archive.tar.gz", FileNameDisplayHelper.formatDisplayName("archive.tar.gz", isDirectory = true, showExtensions = false))
    }

    @Test
    fun `standard file extensions are stripped when hidden`() {
        assertEquals("report", FileNameDisplayHelper.formatDisplayName("report.docx", isDirectory = false, showExtensions = false))
        assertEquals("photo", FileNameDisplayHelper.formatDisplayName("photo.JPG", isDirectory = false, showExtensions = false))
        assertEquals("VeryLongFileName_ProjectReport_2026_Final_v2", FileNameDisplayHelper.formatDisplayName("VeryLongFileName_ProjectReport_2026_Final_v2.docx", isDirectory = false, showExtensions = false))
    }

    @Test
    fun `known compound extensions are stripped completely`() {
        assertEquals("archive", FileNameDisplayHelper.formatDisplayName("archive.tar.gz", isDirectory = false, showExtensions = false))
        assertEquals("backup", FileNameDisplayHelper.formatDisplayName("backup.TAR.BZ2", isDirectory = false, showExtensions = false))
        assertEquals("kernel", FileNameDisplayHelper.formatDisplayName("kernel.tar.xz", isDirectory = false, showExtensions = false))
        assertEquals("dump", FileNameDisplayHelper.formatDisplayName("dump.tar.zst", isDirectory = false, showExtensions = false))
        assertEquals("script", FileNameDisplayHelper.formatDisplayName("script.user.js", isDirectory = false, showExtensions = false))
    }

    @Test
    fun `non-compound multi-dot filenames strip only the final extension`() {
        assertEquals("ProjectReport.v2.Final", FileNameDisplayHelper.formatDisplayName("ProjectReport.v2.Final.docx", isDirectory = false, showExtensions = false))
        assertEquals("my.backup.2026", FileNameDisplayHelper.formatDisplayName("my.backup.2026.zip", isDirectory = false, showExtensions = false))
    }

    @Test
    fun `dotfiles without secondary extension remain intact`() {
        assertEquals(".gitignore", FileNameDisplayHelper.formatDisplayName(".gitignore", isDirectory = false, showExtensions = false))
        assertEquals(".nomedia", FileNameDisplayHelper.formatDisplayName(".nomedia", isDirectory = false, showExtensions = false))
        assertEquals(".htaccess", FileNameDisplayHelper.formatDisplayName(".htaccess", isDirectory = false, showExtensions = false))
    }

    @Test
    fun `hidden files with extension strip only trailing extension`() {
        assertEquals(".env", FileNameDisplayHelper.formatDisplayName(".env.local", isDirectory = false, showExtensions = false))
        assertEquals(".config", FileNameDisplayHelper.formatDisplayName(".config.json", isDirectory = false, showExtensions = false))
    }

    @Test
    fun `extensionless files and trailing-dot files remain unchanged`() {
        assertEquals("README", FileNameDisplayHelper.formatDisplayName("README", isDirectory = false, showExtensions = false))
        assertEquals("Makefile", FileNameDisplayHelper.formatDisplayName("Makefile", isDirectory = false, showExtensions = false))
        assertEquals("notes.", FileNameDisplayHelper.formatDisplayName("notes.", isDirectory = false, showExtensions = false))
    }

    @Test
    fun `empty, dot-only, and blank-base filenames are never reduced to empty`() {
        assertEquals("", FileNameDisplayHelper.formatDisplayName("", isDirectory = false, showExtensions = false))
        assertEquals(".", FileNameDisplayHelper.formatDisplayName(".", isDirectory = false, showExtensions = false))
        assertEquals("..", FileNameDisplayHelper.formatDisplayName("..", isDirectory = false, showExtensions = false))
        assertEquals(".tar.gz", FileNameDisplayHelper.formatDisplayName(".tar.gz", isDirectory = false, showExtensions = false))
        assertEquals("   .txt", FileNameDisplayHelper.formatDisplayName("   .txt", isDirectory = false, showExtensions = false))
    }
}
