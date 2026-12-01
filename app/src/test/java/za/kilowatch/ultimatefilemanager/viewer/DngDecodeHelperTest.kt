package za.kilowatch.ultimatefilemanager.viewer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import za.kilowatch.ultimatefilemanager.util.ExifPrivacyManager
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

class DngDecodeHelperTest {

    // ── Header Detection (Little-Endian, Big-Endian, Plain TIFF, Corrupt) ─────

    @Test
    fun isDngHeader_detectsLittleEndianDng() {
        val bytes = buildSyntheticTiff(littleEndian = true, includeDngVersion = true)
        assertTrue("Little-endian DNG with 0xC612 should be detected", RawTiffParser.isDngHeader(bytes))
    }

    @Test
    fun isDngHeader_detectsBigEndianDng() {
        val bytes = buildSyntheticTiff(littleEndian = false, includeDngVersion = true)
        assertTrue("Big-endian DNG with 0xC612 should be detected", RawTiffParser.isDngHeader(bytes))
    }

    @Test
    fun isDngHeader_rejectsPlainTiffWithoutDngVersion() {
        val leTiff = buildSyntheticTiff(littleEndian = true, includeDngVersion = false)
        val beTiff = buildSyntheticTiff(littleEndian = false, includeDngVersion = false)
        assertFalse("Plain little-endian TIFF must NOT be classified as DNG", RawTiffParser.isDngHeader(leTiff))
        assertFalse("Plain big-endian TIFF must NOT be classified as DNG", RawTiffParser.isDngHeader(beTiff))
    }

    @Test
    fun isDngHeader_rejectsJpegPngEmptyAndTruncated() {
        val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE1.toByte(), 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0)
        val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 0, 0, 0, 0, 0)
        val truncatedTiff = byteArrayOf(0x49, 0x49, 0x2A, 0x00, 0x08, 0x00, 0x00, 0x00, 0x01, 0x00)
        assertFalse(RawTiffParser.isDngHeader(jpeg))
        assertFalse(RawTiffParser.isDngHeader(png))
        assertFalse(RawTiffParser.isDngHeader(ByteArray(0)))
        assertFalse(RawTiffParser.isDngHeader(truncatedTiff))
    }

    // ── SubIFD Preview & Dimension Extraction ─────────────────────────────────

    @Test
    fun findBestEmbeddedPreview_extractsSubIfdJpegSlice() {
        val previewLen = 512
        val bytes = buildSyntheticTiffWithSubIfdPreview(
            compression = RawTiffParser.COMPRESSION_JPEG,
            previewWidth = 1024,
            previewHeight = 768,
            previewLength = previewLen,
            orientation = 6
        )
        val source = RawTiffParser.ByteArraySeekableSource(bytes)
        val slice = RawTiffParser.findBestEmbeddedPreview(source)
        assertNotNull("Expected embedded JPEG preview slice", slice)
        assertEquals(RawTiffParser.COMPRESSION_JPEG, slice!!.compression)
        assertEquals(previewLen, slice.length)
        assertEquals(1024, slice.width)
        assertEquals(768, slice.height)
        assertEquals(6, slice.orientation)

        // Verify JPEG SOI bytes at slice.offset
        val header = ByteArray(2)
        source.readAt(slice.offset, header, 2)
        assertEquals(0xFF.toByte(), header[0])
        assertEquals(0xD8.toByte(), header[1])
    }

    @Test
    fun findBestEmbeddedPreview_extractsSubIfdJxlSlice() {
        val previewLen = 256
        val bytes = buildSyntheticTiffWithSubIfdPreview(
            compression = RawTiffParser.COMPRESSION_JXL,
            previewWidth = 1600,
            previewHeight = 1200,
            previewLength = previewLen,
            orientation = 1
        )
        val source = RawTiffParser.ByteArraySeekableSource(bytes)
        val slice = RawTiffParser.findBestEmbeddedPreview(source)
        assertNotNull("Expected embedded JXL preview slice", slice)
        assertEquals(RawTiffParser.COMPRESSION_JXL, slice!!.compression)
        assertEquals(previewLen, slice.length)
    }

    @Test
    fun findBestEmbeddedPreview_returnsNullForPlainTiffWithoutPreview() {
        val bytes = buildSyntheticTiff(littleEndian = true, includeDngVersion = true)
        val slice = RawTiffParser.findBestEmbeddedPreview(RawTiffParser.ByteArraySeekableSource(bytes))
        assertNull(slice)
    }

    // ── Real-World Sample DNG Fixture (F:\Share\UFM\images\sample1.dng) ──────

    @Test
    fun realSample1Dng_headerPreviewAndDimensionsParseCleanly() {
        // Resolve sample1.dng whether test cwd is repo root or app/
        val candidates = listOf(
            File("images/sample1.dng"),
            File("../images/sample1.dng"),
            File("F:/Share/UFM/images/sample1.dng")
        )
        val sampleFile = candidates.firstOrNull { it.exists() && it.canRead() }
        assertNotNull("Sample DNG fixture images/sample1.dng should exist", sampleFile)

        RandomAccessFile(sampleFile!!, "r").use { raf ->
            val len = raf.length()
            val seekable = object : RawTiffParser.SeekableSource {
                override fun size(): Long = len
                override fun readAt(offset: Long, buffer: ByteArray, length: Int): Int {
                    if (offset < 0L || offset >= len) return -1
                    raf.seek(offset)
                    return raf.read(buffer, 0, minOf(length, buffer.size))
                }
            }

            assertTrue("sample1.dng must be recognized as DNG", RawTiffParser.isDngSource(seekable))

            val dims = RawTiffParser.readTiffDimensions(seekable)
            assertNotNull("sample1.dng must report sensor dimensions", dims)
            assertTrue("Width should be > 0, got ${dims!!.first}", dims.first > 0)
            assertTrue("Height should be > 0, got ${dims.second}", dims.second > 0)

            val preview = RawTiffParser.findBestEmbeddedPreview(seekable)
            assertNotNull("sample1.dng should expose an embedded preview slice", preview)
            assertTrue("Preview length should be > 1024 bytes", preview!!.length > 1024)
            val soi = ByteArray(2)
            seekable.readAt(preview.offset, soi, 2)
            assertEquals("Embedded preview should start with JPEG SOI 0xFF", 0xFF.toByte(), soi[0])
            assertEquals("Embedded preview should start with JPEG SOI 0xD8", 0xD8.toByte(), soi[1])
        }
    }

    // ── Canonical RAW Extensions, Save Extension & EXIF Write Guard ──────────

    @Test
    fun canonicalRawExtensions_completeAndIncludedInImageExtensions() {
        assertEquals(27, FileViewerRouter.RAW_EXTENSIONS.size)
        for (ext in listOf("dng", "cr2", "cr3", "nef", "arw", "raf", "orf", "rw2", "pef", "srw", "3fr", "rwl", "iiq", "raw")) {
            assertTrue("RAW_EXTENSIONS must contain $ext", ext in FileViewerRouter.RAW_EXTENSIONS)
            assertTrue("IMAGE_EXTENSIONS must contain $ext", ext in FileViewerRouter.IMAGE_EXTENSIONS)
        }
    }

    @Test
    fun writableOutputExtension_mapsRawToJpgAndPreservesWritableFormats() {
        assertEquals("jpg", DngDecodeHelper.writableOutputExtension("dng"))
        assertEquals("jpg", DngDecodeHelper.writableOutputExtension("DNG"))
        assertEquals("jpg", DngDecodeHelper.writableOutputExtension("cr3"))
        assertEquals("jpg", DngDecodeHelper.writableOutputExtension("nef"))
        assertEquals("jpg", DngDecodeHelper.writableOutputExtension("arw"))
        assertEquals("jpg", DngDecodeHelper.writableOutputExtension("jpg"))
        assertEquals("jpeg", DngDecodeHelper.writableOutputExtension("jpeg"))
        assertEquals("png", DngDecodeHelper.writableOutputExtension("png"))
        assertEquals("webp", DngDecodeHelper.writableOutputExtension("webp"))
        assertEquals("jxl", DngDecodeHelper.writableOutputExtension("jxl"))
    }

    @Test
    fun exifPrivacyManager_isWritableFormat_guardsRawAndAllowsStandardFormats() {
        assertFalse(ExifPrivacyManager.isWritableFormat(File("IMG_001.dng")))
        assertFalse(ExifPrivacyManager.isWritableFormat(File("IMG_001.DNG")))
        assertFalse(ExifPrivacyManager.isWritableFormat(File("DSC_001.nef")))
        assertFalse(ExifPrivacyManager.isWritableFormat(File("IMG_001.cr3")))
        assertFalse(ExifPrivacyManager.isWritableFormat(File("DSC0001.arw")))
        assertTrue(ExifPrivacyManager.isWritableFormat(File("IMG_001.jpg")))
        assertTrue(ExifPrivacyManager.isWritableFormat(File("IMG_001.JPEG")))
        assertTrue(ExifPrivacyManager.isWritableFormat(File("IMG_001.png")))
        assertTrue(ExifPrivacyManager.isWritableFormat(File("IMG_001.webp")))
    }

    // ── Synthetic TIFF Builders ───────────────────────────────────────────────

    private fun buildSyntheticTiff(littleEndian: Boolean, includeDngVersion: Boolean): ByteArray {
        val entryCount = if (includeDngVersion) 3 else 2
        val totalSize = 8 + 2 + entryCount * 12 + 4
        val bb = ByteBuffer.allocate(totalSize).order(if (littleEndian) ByteOrder.LITTLE_ENDIAN else ByteOrder.BIG_ENDIAN)
        if (littleEndian) {
            bb.put(0x49); bb.put(0x49); bb.putShort(42)
        } else {
            bb.put(0x4D); bb.put(0x4D); bb.putShort(42)
        }
        bb.putInt(8) // IFD0 offset
        bb.putShort(entryCount.toShort())
        // Tag 0x0100 ImageWidth = 4000
        bb.putShort(0x0100.toShort()); bb.putShort(4); bb.putInt(1); bb.putInt(4000)
        // Tag 0x0101 ImageLength = 3000
        bb.putShort(0x0101.toShort()); bb.putShort(4); bb.putInt(1); bb.putInt(3000)
        if (includeDngVersion) {
            // Tag 0xC612 DNGVersion = 1.6.0.0
            bb.putShort(0xC612.toShort()); bb.putShort(1); bb.putInt(4)
            bb.put(1); bb.put(6); bb.put(0); bb.put(0)
        }
        bb.putInt(0) // next IFD
        return bb.array()
    }

    private fun buildSyntheticTiffWithSubIfdPreview(
        compression: Int,
        previewWidth: Int,
        previewHeight: Int,
        previewLength: Int,
        orientation: Int
    ): ByteArray {
        val ifd0Offset = 8
        val ifd0Entries = 5 // NewSubfileType, Orientation, SubIFDs, ImageWidth, DNGVersion
        val subIfdOffset = ifd0Offset + 2 + ifd0Entries * 12 + 4
        val subIfdEntries = 6 // NewSubfileType, Width, Length, Compression, StripOffsets, StripByteCounts
        val previewDataOffset = subIfdOffset + 2 + subIfdEntries * 12 + 4
        val totalSize = previewDataOffset + previewLength

        val bb = ByteBuffer.allocate(totalSize).order(ByteOrder.LITTLE_ENDIAN)
        bb.put(0x49); bb.put(0x49); bb.putShort(42)
        bb.putInt(ifd0Offset)

        // IFD0
        bb.putShort(ifd0Entries.toShort())
        bb.putShort(0x00FE.toShort()); bb.putShort(4); bb.putInt(1); bb.putInt(0) // Full-res
        bb.putShort(0x0100.toShort()); bb.putShort(4); bb.putInt(1); bb.putInt(6000)
        bb.putShort(0x0112.toShort()); bb.putShort(3); bb.putInt(1); bb.putShort(orientation.toShort()); bb.putShort(0)
        bb.putShort(0x014A.toShort()); bb.putShort(4); bb.putInt(1); bb.putInt(subIfdOffset)
        bb.putShort(0xC612.toShort()); bb.putShort(1); bb.putInt(4); bb.put(1); bb.put(6); bb.put(0); bb.put(0)
        bb.putInt(0)

        // SubIFD (Preview)
        bb.putShort(subIfdEntries.toShort())
        bb.putShort(0x00FE.toShort()); bb.putShort(4); bb.putInt(1); bb.putInt(1) // Reduced-res preview
        bb.putShort(0x0100.toShort()); bb.putShort(4); bb.putInt(1); bb.putInt(previewWidth)
        bb.putShort(0x0101.toShort()); bb.putShort(4); bb.putInt(1); bb.putInt(previewHeight)
        bb.putShort(0x0103.toShort()); bb.putShort(3); bb.putInt(1); bb.putShort(compression.toShort()); bb.putShort(0)
        bb.putShort(0x0111.toShort()); bb.putShort(4); bb.putInt(1); bb.putInt(previewDataOffset)
        bb.putShort(0x0117.toShort()); bb.putShort(4); bb.putInt(1); bb.putInt(previewLength)
        bb.putInt(0)

        // Preview payload header
        if (compression == RawTiffParser.COMPRESSION_JXL) {
            bb.put(0xFF.toByte()); bb.put(0x0A.toByte())
        } else {
            bb.put(0xFF.toByte()); bb.put(0xD8.toByte())
        }
        return bb.array()
    }
}
