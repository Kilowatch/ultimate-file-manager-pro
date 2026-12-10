package za.kilowatch.ultimatefilemanager.storage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import za.kilowatch.ultimatefilemanager.util.RootDetector

class RootListingParserTest {

    @Test
    fun normalizeRootPathHandlesRootAndTrailingSlashes() {
        assertEquals("/", RootListingParser.normalizeRootPath(""))
        assertEquals("/", RootListingParser.normalizeRootPath("/"))
        assertEquals("/", RootListingParser.normalizeRootPath("///"))
        assertEquals("/system", RootListingParser.normalizeRootPath("/system/"))
        assertEquals("/data/local/tmp", RootListingParser.normalizeRootPath("/data/local/tmp///"))
    }

    @Test
    fun buildStatListCommandForRootAvoidsDoubleSlashGlobs() {
        val cmd = RootListingParser.buildStatListCommand("/")
        assertTrue(cmd.contains("for f in /* /.*; do"))
        assertFalse(cmd.contains("'/'/*"))
        assertTrue(cmd.contains("!= '/.'"))
        assertTrue(cmd.contains("!= '/..'"))
        assertTrue(cmd.contains("stat -c \"%F|%s|%Y|%A (%a)|%U:%G\""))
    }

    @Test
    fun buildStatListCommandEscapesSingleQuotesAndSpaces() {
        val cmd = RootListingParser.buildStatListCommand("/data/local/my 'dir'")
        assertTrue(cmd.contains("'/data/local/my '\\''dir'\\'''/*"))
    }

    @Test
    fun parseStatOutputHandlesDirectoriesFilesSymlinksAndSpecialChars() {
        val lines = listOf(
            "1|directory|4096|1700000000|drwxr-xr-x (755)|root:root|/system",
            "0|regular file|2048|1700000010|-rw-r--r-- (644)|root:root|'/init.rc'",
            "1|symbolic link|11|1700000020|lrwxrwxrwx (777)|root:root|'/bin' -> '/system/bin'",
            "0|symbolic link|21|1700000030|lrwxrwxrwx (777)|root:root|'/broken_link' -> '/nonexistent'",
            "0|regular file|512|1700000040|-rw------- (600)|root:root|/data/file with spaces | pipe.txt",
            "1|directory|4096|1700000000|drwxr-xr-x (755)|root:root|/.",
            "1|directory|4096|1700000000|drwxr-xr-x (755)|root:root|/.."
        )

        val files = RootListingParser.parseStatOutput("/", lines)
        assertEquals(5, files.size)

        val systemDir = files[0]
        assertEquals("system", systemDir.name)
        assertEquals("/system", systemDir.absolutePath)
        assertTrue(systemDir.isDirectory)
        assertFalse(systemDir.isSymlink)

        val initRc = files[1]
        assertEquals("init.rc", initRc.name)
        assertEquals(2048L, initRc.length())
        assertEquals(1700000010000L, initRc.lastModified())
        assertFalse(initRc.isDirectory)

        val binLink = files[2]
        assertEquals("bin", binLink.name)
        assertTrue(binLink.isDirectory)
        assertTrue(binLink.isSymlink)
        assertEquals("/system/bin", binLink.symlinkTarget)

        val brokenLink = files[3]
        assertEquals("broken_link", brokenLink.name)
        assertFalse(brokenLink.isDirectory)
        assertTrue(brokenLink.isSymlink)
        assertEquals("/nonexistent", brokenLink.symlinkTarget)

        val specialFile = files[4]
        assertEquals("file with spaces | pipe.txt", specialFile.name)
        assertFalse(specialFile.isDirectory)
    }

    @Test
    fun parseLsOutputHandlesToybox8ColumnIsoFormat() {
        // Regression guard: Android Toybox `ls -la` uses 2-token ISO dates (8 columns total),
        // which v2.2.7 previously dropped completely due to `tokens.size < 9`.
        val lines = listOf(
            "total 64",
            "drwxr-xr-x  25 root   root   4096 2026-01-01 00:00 .",
            "drwxr-xr-x  25 root   root   4096 2026-01-01 00:00 ..",
            "drwxr-xr-x   2 root   root   4096 2026-01-01 00:00 system",
            "lrwxrwxrwx   1 root   root     11 2026-01-01 00:00 bin -> /system/bin",
            "-rw-r--r--   1 root   root   1234 2026-01-01 00:00 init.rc",
            "-rw-r--r--   1 root   root    512 2026-01-01 00:00 my config file.conf"
        )

        val files = RootListingParser.parseLsOutput("/", lines, nowMs = 1700000000000L)
        assertEquals(4, files.size)
        assertEquals("system", files[0].name)
        assertTrue(files[0].isDirectory)
        assertEquals("bin", files[1].name)
        assertTrue(files[1].isSymlink)
        assertEquals("/system/bin", files[1].symlinkTarget)
        assertEquals("init.rc", files[2].name)
        assertEquals(1234L, files[2].length())
        assertEquals("my config file.conf", files[3].name)
    }

    @Test
    fun parseLsOutputHandlesBusyBox9ColumnAndDeviceNodes() {
        val lines = listOf(
            "total 12",
            "drwxr-xr-x 2 root root 4096 Jan  1 00:00 etc",
            "-rw-r--r-- 1 root root  256 Dec 31  2025 build prop.bak",
            "crw-rw-rw- 1 root root 1, 3 Jan  1 00:00 null",
            "brw-rw---- 1 root disk 8, 0 2026-01-01 00:00 sda"
        )

        val files = RootListingParser.parseLsOutput("/dev", lines, nowMs = 1700000000000L)
        assertEquals(4, files.size)
        assertEquals("etc", files[0].name)
        assertTrue(files[0].isDirectory)
        assertEquals("build prop.bak", files[1].name)
        assertEquals(256L, files[1].length())
        assertEquals("null", files[2].name)
        assertEquals(0L, files[2].length())
        assertEquals("sda", files[3].name)
    }

    @Test
    fun rootListResultDistinguishesEmptyDirectoryFromFailure() {
        val emptySuccess: RootListResult = RootListResult.Success(emptyList())
        val deniedFailure: RootListResult = RootListResult.Failure(
            reason = RootFailureReason.SHELL_UNAVAILABLE,
            exitCode = -1,
            detail = "No root shell"
        )

        assertTrue(emptySuccess is RootListResult.Success)
        assertTrue((emptySuccess as RootListResult.Success).files.isEmpty())
        assertTrue(deniedFailure is RootListResult.Failure)
        assertEquals(RootFailureReason.SHELL_UNAVAILABLE, (deniedFailure as RootListResult.Failure).reason)
    }

    @Test
    fun parseMountMarkersDetectsRootFrameworksWithoutStockFalsePositives() {
        val stockMounts = listOf(
            "/dev/block/dm-0 / ext4 ro,seclabel,relatime 0 0",
            "tmpfs /dev tmpfs rw,seclabel,nosuid,relatime,mode=755 0 0",
            "/dev/fuse /storage/emulated fuse rw,nosuid,nodev 0 0"
        )
        assertEquals(RootDetector.RootType.NONE, RootDetector.parseMountMarkers(stockMounts))

        val magiskMounts = stockMounts + "magisk /sbin/.magisk/mirror tmpfs rw,seclabel 0 0"
        assertEquals(RootDetector.RootType.MAGISK, RootDetector.parseMountMarkers(magiskMounts))

        val ksuMounts = stockMounts + "ksu /system overlay rw,lowerdir=/data/adb/ksu/modules 0 0"
        assertEquals(RootDetector.RootType.KERNEL_SU, RootDetector.parseMountMarkers(ksuMounts))

        val apatchMounts = stockMounts + "apatch /data/adb/ap/bin tmpfs rw 0 0"
        assertEquals(RootDetector.RootType.APATCH, RootDetector.parseMountMarkers(apatchMounts))
    }

    @Test
    fun parseStatOutputHandles8FieldFormatAndGuardsAgainstBusyBoxPercentN() {
        val lines = listOf(
            "1|directory|4096|1700000000|drwxr-xr-x (755)|root:root||/system",
            "1|symbolic link|11|1700000020|lrwxrwxrwx (777)|root:root|/system/bin|/bin",
            "0|regular file|100|1700000030|-rw-r--r-- (644)|root:root||/data/arrow -> name.txt",
            "0|regular file|50|1700000040|-rw-r--r-- (644)|root:root||/data/'quoted'.txt",
            "0|regular file|10|1700000050|-rw-r--r-- (644)|root:root|%N"
        )
        val files = RootListingParser.parseStatOutput("/", lines)
        assertEquals(4, files.size)
        assertEquals("system", files[0].name)
        assertTrue(files[0].isDirectory)
        assertEquals("bin", files[1].name)
        assertTrue(files[1].isDirectory)
        assertTrue(files[1].isSymlink)
        assertEquals("/system/bin", files[1].symlinkTarget)
        assertEquals("arrow -> name.txt", files[2].name)
        assertFalse(files[2].isSymlink)
        assertEquals("'quoted'.txt", files[3].name)
    }

    @Test
    fun parseLsOutputHandlesAnsiColorsSelinuxPartialRowsAndDirSymlinks() {
        val lines = listOf(
            "total 16",
            "\u001B[1;34mdrwxr-xr-x\u001B[0m 2 root root 4096 2026-06-01 12:30 system",
            "lrwxrwxrwx 1 root root 11 2026-06-01 12:30 etc -> /system/etc",
            "d????????? ? ? ? ? ? restricted_mount"
        )
        val files = RootListingParser.parseLsOutput(
            path = "/",
            lines = lines,
            nowMs = 1700000000000L,
            symlinkDirPaths = setOf("/etc")
        )
        assertEquals(3, files.size)
        assertEquals("system", files[0].name)
        assertTrue(files[0].isDirectory)
        assertTrue(files[0].lastModified() != 1700000000000L)
        assertEquals("etc", files[1].name)
        assertTrue(files[1].isSymlink)
        assertTrue(files[1].isDirectory)
        assertEquals("restricted_mount", files[2].name)
        assertTrue(files[2].isDirectory)
    }

    @Test
    fun hasUnparsedNonTrivialLinesDistinguishesEmptyDirFromParseFailure() {
        val genuineEmpty = listOf(
            "total 0",
            "drwxr-xr-x 2 root root 4096 2026-01-01 00:00 .",
            "drwxr-xr-x 2 root root 4096 2026-01-01 00:00 .."
        )
        assertFalse(RootListingParser.hasUnparsedNonTrivialLines(genuineEmpty, 0))

        val unparseableOemFormat = listOf(
            "total 64",
            "UNEXPECTED_OEM_FORMAT_COLUMN_1_2_3 system",
            "UNEXPECTED_OEM_FORMAT_COLUMN_1_2_3 vendor"
        )
        assertTrue(RootListingParser.hasUnparsedNonTrivialLines(unparseableOemFormat, 0))
        assertFalse(RootListingParser.hasUnparsedNonTrivialLines(unparseableOemFormat, 2))
    }

    @Test
    fun resolveAccessStateCoversAllThreeRootStates() {
        assertEquals(
            RootDetector.RootAccessState.NOT_ROOTED,
            RootDetector.resolveAccessState(isDetected = false, isRootEnabled = false, isShellActive = false, lastGrantedTime = 0L)
        )
        assertEquals(
            RootDetector.RootAccessState.ROOT_DETECTED_NOT_GRANTED,
            RootDetector.resolveAccessState(isDetected = true, isRootEnabled = false, isShellActive = false, lastGrantedTime = 0L)
        )
        assertEquals(
            RootDetector.RootAccessState.ROOTED_GRANTED,
            RootDetector.resolveAccessState(isDetected = true, isRootEnabled = true, isShellActive = true, lastGrantedTime = 0L)
        )
        assertEquals(
            RootDetector.RootAccessState.ROOTED_GRANTED,
            RootDetector.resolveAccessState(isDetected = false, isRootEnabled = true, isShellActive = false, lastGrantedTime = 123456L)
        )
    }

    @Test
    fun safFileCleanSafPathPreservesRootSlash() {
        assertEquals("/", SafFile.cleanSafPath("/"))
        assertEquals("/system", SafFile.cleanSafPath("/system/"))
        assertEquals("/system", SafFile.combineSafPath("/", "system"))
        assertEquals("saf://", SafFile.cleanSafPath("saf://"))
    }

    @Test
    fun buildDirSymlinkProbeCommandHandlesEmptyAndQuotedPaths() {
        assertEquals("", RootListingParser.buildDirSymlinkProbeCommand(emptyList()))
        val cmd = RootListingParser.buildDirSymlinkProbeCommand(listOf("/etc", "/data/my 'link'"))
        assertTrue(cmd.contains("'/etc'"))
        assertTrue(cmd.contains("'/data/my '\\''link'\\'''"))
    }

    @Test
    fun parseStatOutputHandlesPipesIn8FieldAndLegacy6FieldFormat() {
        val lines = listOf(
            "0|regular file|42|1700000010|-rw-r--r-- (644)|root:root||/data/a | b.txt",
            "directory|4096|1700000020|drwxr-xr-x (755)|root:root|/vendor"
        )
        val files = RootListingParser.parseStatOutput("/", lines)
        assertEquals(2, files.size)
        assertEquals("a | b.txt", files[0].name)
        assertFalse(files[0].isDirectory)
        assertEquals("vendor", files[1].name)
        assertTrue(files[1].isDirectory)
    }

    @Test
    fun parseLsOutputHandlesFractionalSecondsAndTimezoneOffset() {
        val lines = listOf(
            "total 8",
            "-rw-r--r-- 1 root root 1024 2026-06-01 12:30:45.123456789 +0000 sample.conf"
        )
        val files = RootListingParser.parseLsOutput("/etc", lines, nowMs = 1700000000000L)
        assertEquals(1, files.size)
        assertEquals("sample.conf", files[0].name)
        assertEquals(1024L, files[0].length())
        assertTrue(files[0].lastModified() != 1700000000000L)
    }

    @Test
    fun parseMountMarkersDoesNotShadowSpecificFrameworkAfterGenericModules() {
        val mounts = listOf(
            "tmpfs /data/adb/modules/overlay tmpfs rw 0 0",
            "ksu /system overlay rw,lowerdir=/data/adb/ksu/modules 0 0"
        )
        assertEquals(RootDetector.RootType.KERNEL_SU, RootDetector.parseMountMarkers(mounts))
    }
}
