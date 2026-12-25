package za.kilowatch.ultimatefilemanager.storage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import za.kilowatch.ultimatefilemanager.indexing.FileIndex
import za.kilowatch.ultimatefilemanager.storage.DuplicateCleanerUiHelper.SizeUnit
import za.kilowatch.ultimatefilemanager.storage.DuplicateRetentionManager.DuplicateDetectionMethod

class DuplicateEnhancementsTest {

    private fun fakeFile(path: String, size: Long, mime: String = "application/octet-stream"): FileIndex {
        val name = path.substringAfterLast('/')
        val folder = path.substringBeforeLast('/', "/")
        val ext = name.substringAfterLast('.', "")
        return FileIndex(
            id = path,
            path = path,
            filename = name,
            extension = ext,
            folderPath = folder,
            size = size,
            lastModified = 1_700_000_000_000L,
            createdDate = 1_700_000_000_000L,
            mimeType = mime,
            storageId = "primary",
            storageType = "INTERNAL",
            isDirectory = false,
            hash = "abc123",
            indexedAt = 1_700_000_000_000L,
            lastScannedAt = 1_700_000_000_000L
        )
    }

    @Test
    fun `perceptual image hasher detects supported images and computes hamming similarity`() {
        assertTrue(PerceptualImageHasher.isSupportedImage("photo.JPG", ""))
        assertTrue(PerceptualImageHasher.isSupportedImage("pic.webp", ""))
        assertTrue(PerceptualImageHasher.isSupportedImage("noext", "image/png"))
        assertFalse(PerceptualImageHasher.isSupportedImage("video.mp4", "video/mp4"))
        assertFalse(PerceptualImageHasher.isSupportedImage("doc.pdf", "application/pdf"))

        assertEquals(0, PerceptualImageHasher.hammingDistance(0xFL, 0xFL))
        assertEquals(4, PerceptualImageHasher.hammingDistance(0xFL, 0x0L))
        assertEquals(100, PerceptualImageHasher.similarityPercent(0))
        assertEquals(87, PerceptualImageHasher.similarityPercent(8))
    }

    @Test
    fun `dHash from luma differentiates gradient directions`() {
        val leftToRight = IntArray(9 * 8) { idx -> idx % 9 }
        val rightToLeft = IntArray(9 * 8) { idx -> 8 - (idx % 9) }
        val h1 = PerceptualImageHasher.computeDHashFromLuma(leftToRight)
        val h2 = PerceptualImageHasher.computeDHashFromLuma(rightToLeft)
        assertEquals(64, PerceptualImageHasher.hammingDistance(h1, h2))
    }

    @Test
    fun `filterGroupsByMinSize dissolves groups below 2 files and recalculates wastedBytes`() {
        val small1 = fakeFile("/a/small1.txt", 500_000L)
        val small2 = fakeFile("/b/small2.txt", 500_000L)
        val mixedSmall = fakeFile("/a/mixed.bin", 200_000L)
        val mixedLarge = fakeFile("/b/mixed.bin", 2_000_000L)
        val large1 = fakeFile("/a/large.mp4", 5_000_000L)
        val large2 = fakeFile("/b/large.mp4", 5_000_000L)

        val groups = listOf(
            DuplicateGroup("h1", listOf(small1, small2), 500_000L),
            DuplicateGroup("h2", listOf(mixedSmall, mixedLarge), 200_000L),
            DuplicateGroup("h3", listOf(large1, large2), 5_000_000L)
        )

        val filtered = DuplicateCleanerUiHelper.filterGroupsByMinSize(groups, 1_000_000L)
        assertEquals(1, filtered.size)
        assertEquals("h3", filtered.first().hash)
        assertEquals(5_000_000L, filtered.first().wastedBytes)
    }

    @Test
    fun `computeCustomSizeBytes parses decimals and rejects invalid or overflowing values`() {
        assertEquals((1.5 * 1024 * 1024).toLong(), DuplicateCleanerUiHelper.computeCustomSizeBytes("1.5", SizeUnit.MB))
        assertEquals((0.5 * 1024 * 1024 * 1024).toLong(), DuplicateCleanerUiHelper.computeCustomSizeBytes("0,5", SizeUnit.GB))
        assertEquals(500L * 1024L, DuplicateCleanerUiHelper.computeCustomSizeBytes("500", SizeUnit.KB))

        assertNull(DuplicateCleanerUiHelper.computeCustomSizeBytes("", SizeUnit.MB))
        assertNull(DuplicateCleanerUiHelper.computeCustomSizeBytes("0", SizeUnit.MB))
        assertNull(DuplicateCleanerUiHelper.computeCustomSizeBytes("-5", SizeUnit.GB))
        assertNull(DuplicateCleanerUiHelper.computeCustomSizeBytes("abc", SizeUnit.MB))
        assertNull(DuplicateCleanerUiHelper.computeCustomSizeBytes("999999999999", SizeUnit.GB))
    }

    @Test
    fun `formatBase1024Size formats binary units and promotes rounding carryover`() {
        assertEquals("1023 B", DuplicateCleanerUiHelper.formatBase1024Size(1023L))
        assertEquals("1 KB", DuplicateCleanerUiHelper.formatBase1024Size(1024L))
        assertEquals("512 KB", DuplicateCleanerUiHelper.formatBase1024Size(512L * 1024L))
        assertEquals("1 MB", DuplicateCleanerUiHelper.formatBase1024Size(1048575L))
        assertEquals("1.5 MB", DuplicateCleanerUiHelper.formatBase1024Size((1.5 * 1024 * 1024).toLong()))
        assertEquals("1 GB", DuplicateCleanerUiHelper.formatBase1024Size(1024L * 1024L * 1024L - 1L))
    }

    @Test
    fun `detection method fromKey defaults to SIZE_AND_NAME`() {
        assertEquals(DuplicateDetectionMethod.SIZE_AND_NAME, DuplicateDetectionMethod.fromKey(null))
        assertEquals(DuplicateDetectionMethod.SIZE_AND_NAME, DuplicateDetectionMethod.fromKey("unknown"))
        assertEquals(DuplicateDetectionMethod.CONTENT_HASH, DuplicateDetectionMethod.fromKey("content_hash"))
        assertEquals(DuplicateDetectionMethod.PERCEPTUAL_SIMILARITY, DuplicateDetectionMethod.fromKey("perceptual_similarity"))
    }

    @Test
    fun `perceptual edge cases and retention policy fromKey`() {
        assertEquals(0L, PerceptualImageHasher.computeDHashFromLuma(IntArray(10)))
        assertEquals(0L, PerceptualImageHasher.computeDHashFromLuma(IntArray(9 * 8) { 128 }))
        assertEquals(100, PerceptualImageHasher.similarityPercent(-5))
        assertEquals(0, PerceptualImageHasher.similarityPercent(100))

        assertEquals(
            DuplicateRetentionManager.DuplicateRetentionPolicy.KEEP_OLDEST,
            DuplicateRetentionManager.DuplicateRetentionPolicy.fromKey("oldest")
        )
        assertEquals(
            DuplicateRetentionManager.DuplicateRetentionPolicy.KEEP_NEWEST,
            DuplicateRetentionManager.DuplicateRetentionPolicy.fromKey("newest")
        )
        assertEquals(
            DuplicateRetentionManager.DuplicateRetentionPolicy.KEEP_MOST_COMPLETE,
            DuplicateRetentionManager.DuplicateRetentionPolicy.fromKey("most_complete")
        )
        assertNull(DuplicateRetentionManager.DuplicateRetentionPolicy.fromKey("invalid"))
    }

    @Test
    fun `nomedia marker files are unconditionally excluded from duplicate detection`() {
        // Case variations & path basename fallback
        assertTrue(StorageAnalyzerEngine.isNomediaFileName(".nomedia"))
        assertTrue(StorageAnalyzerEngine.isNomediaFileName(".NOMEDIA"))
        assertTrue(StorageAnalyzerEngine.isNomediaFileName(".NoMedia"))
        assertFalse(StorageAnalyzerEngine.isNomediaFileName(".info"))
        assertFalse(StorageAnalyzerEngine.isNomediaFileName("photo.nomedia.jpg"))

        val blankFilenameNomedia = fakeFile("/storage/emulated/0/Stickers/.NOMEDIA", 84L).copy(filename = "")
        val trailingSlashNomedia = fakeFile("/storage/emulated/0/Stickers/.nomedia/", 84L).copy(filename = "")
        val backslashNomedia = fakeFile("\\\\server\\share\\.NoMedia", 84L).copy(filename = "")
        val blankFilenamePhoto = fakeFile("/storage/emulated/0/DCIM/photo.jpg", 1024L, "image/jpeg").copy(filename = "")
        assertTrue(StorageAnalyzerEngine.isExcludedDuplicateFile(blankFilenameNomedia))
        assertTrue(StorageAnalyzerEngine.isExcludedDuplicateFile(trailingSlashNomedia))
        assertTrue(StorageAnalyzerEngine.isExcludedDuplicateFile(backslashNomedia))
        assertFalse(StorageAnalyzerEngine.isExcludedDuplicateFile(blankFilenamePhoto))

        // Perceptual image guard rejects .nomedia even with an image/* MIME type (both String and FileIndex overloads)
        assertFalse(PerceptualImageHasher.isSupportedImage(".nomedia", "image/jpeg"))
        assertFalse(PerceptualImageHasher.isSupportedImage(".NOMEDIA", "image/png"))
        assertFalse(PerceptualImageHasher.isSupportedImage(blankFilenameNomedia.copy(mimeType = "image/jpeg")))
        assertTrue(PerceptualImageHasher.isSupportedImage(blankFilenamePhoto))

        // 0-byte and 84-byte .nomedia copies are excluded; other dot-files (.info) still group
        val files = listOf(
            fakeFile("/a/.nomedia", 0L),
            fakeFile("/b/.nomedia", 0L),
            fakeFile("/c/.nomedia", 84L),
            fakeFile("/d/.nomedia", 84L),
            fakeFile("/e/.NOMEDIA", 84L),
            fakeFile("/f/.NOMEDIA", 84L),
            fakeFile("/a/.info", 171L),
            fakeFile("/b/.info", 171L)
        )
        val groups = StorageAnalyzerEngine.buildSizeAndNameGroupsPure(files)
        assertEquals(1, groups.size)
        assertEquals(".info", groups.first().files.first().filename)
        assertEquals(171L, groups.first().wastedBytes)

        // Folder-scoped THIS_FOLDER_ONLY and ACROSS_STORAGE also exclude .nomedia
        val scopedFiles = listOf(
            fakeFile("/work/.nomedia", 84L),
            fakeFile("/work/sub/.nomedia", 84L),
            fakeFile("/other/.nomedia", 84L),
            fakeFile("/work/report.pdf", 4096L),
            fakeFile("/other/report.pdf", 4096L)
        )
        assertTrue(
            StorageAnalyzerEngine.buildSizeAndNameGroupsPure(
                scopedFiles,
                targetFolder = "/work",
                scope = StorageAnalyzerEngine.DuplicateScope.THIS_FOLDER_ONLY
            ).isEmpty()
        )
        val acrossGroups = StorageAnalyzerEngine.buildSizeAndNameGroupsPure(
            scopedFiles,
            targetFolder = "/work",
            scope = StorageAnalyzerEngine.DuplicateScope.ACROSS_STORAGE
        )
        assertEquals(1, acrossGroups.size)
        assertEquals("report.pdf", acrossGroups.first().files.first().filename)
    }

    @Test
    fun `all-nomedia candidates return empty duplicate list`() {
        val onlyNomedia = listOf(
            fakeFile("/a/.nomedia", 84L),
            fakeFile("/b/.nomedia", 84L),
            fakeFile("/c/.nomedia", 84L)
        )
        val groups = StorageAnalyzerEngine.buildSizeAndNameGroupsPure(onlyNomedia)
        assertTrue(groups.isEmpty())
    }
}
