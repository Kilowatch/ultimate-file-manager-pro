package za.kilowatch.ultimatefilemanager.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CustomFolderIconManagerTest {

    @Test
    fun localFolderKey_normalizesSlashesAndPreservesRoot() {
        assertEquals("local:/", FolderIconUtils.localFolderKey("/"))
        assertEquals("local:/storage/emulated/0/Music", FolderIconUtils.localFolderKey("/storage/emulated/0/Music/"))
        assertEquals("local:/storage/emulated/0/Music", FolderIconUtils.localFolderKey("\\storage\\emulated\\0\\Music\\"))
    }

    @Test
    fun networkFolderKey_scopesByShareIdAndHandlesSmbServerMode() {
        val shareA = FolderIconUtils.networkFolderKey("share-1", "/docker/media/")
        val shareB = FolderIconUtils.networkFolderKey("share-1", "/backup/media/")
        val otherServer = FolderIconUtils.networkFolderKey("share-2", "/docker/media/")

        assertNotEquals(shareA, shareB)
        assertNotEquals(shareA, otherServer)
        assertEquals("net:share-1:/docker/media", shareA)
    }

    @Test
    fun isNetworkFolderKey_distinguishesLocalAndNetworkKeys() {
        assertFalse(FolderIconUtils.isNetworkFolderKey(FolderIconUtils.localFolderKey("/storage/emulated/0/WhatsApp")))
        assertTrue(FolderIconUtils.isNetworkFolderKey(FolderIconUtils.networkFolderKey("share-1", "/media")))
        assertFalse(FolderIconUtils.isNetworkFolderKey(""))
    }

    @Test
    fun composedCacheKey_differentiatesGlobalBaseNetworkModeTintAndSize() {
        val defaultLocal = FolderIconUtils.composedCacheKey(
            fileName = "f_1234567890ab.png",
            mode = FolderIconMode.OVERLAY_BOTTOM_RIGHT,
            isNetwork = false,
            baseSignature = "default",
            baseFolderTint = 0xFF80D0F5.toInt(),
            sizePx = 128
        )
        val yellowCustomLocal = FolderIconUtils.composedCacheKey(
            fileName = "f_1234567890ab.png",
            mode = FolderIconMode.OVERLAY_BOTTOM_RIGHT,
            isNetwork = false,
            baseSignature = "bmp:/data/custom_icons/folder_default.png",
            baseFolderTint = 0xFF80D0F5.toInt(),
            sizePx = 128
        )
        val yellowCustomNetwork = FolderIconUtils.composedCacheKey(
            fileName = "f_1234567890ab.png",
            mode = FolderIconMode.OVERLAY_BOTTOM_RIGHT,
            isNetwork = true,
            baseSignature = "bmp:/data/custom_icons/folder_default.png",
            baseFolderTint = 0xFF80D0F5.toInt(),
            sizePx = 128
        )
        val centeredCard = FolderIconUtils.composedCacheKey(
            fileName = "f_1234567890ab.png",
            mode = FolderIconMode.CENTERED_CARD,
            isNetwork = false,
            baseSignature = "bmp:/data/custom_icons/folder_default.png",
            baseFolderTint = 0xFF80D0F5.toInt(),
            sizePx = 128
        )
        val differentTint = FolderIconUtils.composedCacheKey(
            fileName = "f_1234567890ab.png",
            mode = FolderIconMode.OVERLAY_BOTTOM_RIGHT,
            isNetwork = false,
            baseSignature = "default",
            baseFolderTint = 0xFFFFD54F.toInt(),
            sizePx = 128
        )

        assertNotEquals(defaultLocal, yellowCustomLocal)
        assertNotEquals(yellowCustomLocal, yellowCustomNetwork)
        assertNotEquals(yellowCustomLocal, centeredCard)
        assertNotEquals(defaultLocal, differentTint)
    }

    @Test
    fun folderIconMode_parsesKnownValuesAndDefaultsToCenteredCard() {
        assertEquals(FolderIconMode.REPLACE, FolderIconMode.fromName("REPLACE"))
        assertEquals(FolderIconMode.OVERLAY_BOTTOM_RIGHT, FolderIconMode.fromName("overlay_bottom_right"))
        assertEquals(FolderIconMode.CENTERED_CARD, FolderIconMode.fromName("CENTERED_CARD"))
        assertEquals(FolderIconMode.CENTERED_CARD, FolderIconMode.fromName("UNKNOWN_VALUE"))
        assertEquals(FolderIconMode.CENTERED_CARD, FolderIconMode.fromName(null))
        assertEquals(FolderIconMode.CENTERED_CARD, FolderIconMode.fromName(""))
    }

    @Test
    fun isSupportedExtension_acceptsAllSpecFormatsOnly() {
        listOf("png", "PNG", ".jpg", "jpeg", "webp", "gif", "svg", "ico").forEach { ext ->
            assertTrue("Expected $ext to be supported", FolderIconUtils.isSupportedExtension(ext))
        }
        listOf("pdf", "mp4", "zip", "txt", "apk", "").forEach { ext ->
            assertFalse("Expected $ext to be rejected", FolderIconUtils.isSupportedExtension(ext))
        }
    }

    @Test
    fun isValidIconFileName_rejectsTraversalAndNonPng() {
        assertTrue(FolderIconUtils.isValidIconFileName("f_3a8c9b12e4f1.png"))
        assertFalse(FolderIconUtils.isValidIconFileName("../secret.png"))
        assertFalse(FolderIconUtils.isValidIconFileName("sub/icon.png"))
        assertFalse(FolderIconUtils.isValidIconFileName("icon.jpg"))
        assertFalse(FolderIconUtils.isValidIconFileName(""))
    }

    @Test
    fun parseIcoDirectory_rejectsEmptyTruncatedAndInvalidHeaders() {
        assertTrue(FolderIconUtils.parseIcoDirectory(byteArrayOf()).isEmpty())
        assertTrue(FolderIconUtils.parseIcoDirectory(byteArrayOf(0, 0, 1, 0)).isEmpty())
        // Wrong type (2 = CUR instead of 1 = ICO)
        assertTrue(FolderIconUtils.parseIcoDirectory(byteArrayOf(0, 0, 2, 0, 1, 0)).isEmpty())
        // Reserved non-zero
        assertTrue(FolderIconUtils.parseIcoDirectory(byteArrayOf(1, 0, 1, 0, 1, 0)).isEmpty())
    }

    @Test
    fun parseIcoDirectory_parsesPngAndPrefersPngOverLargerDib() {
        // Build a synthetic 2-entry ICO: entry 0 = 256x256 DIB, entry 1 = 64x64 PNG
        val headerSize = 6 + 2 * 16
        val dibOffset = headerSize
        val dibSize = 40
        val pngOffset = dibOffset + dibSize
        val pngBytes = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0, 0)
        val totalSize = pngOffset + pngBytes.size
        val data = ByteArray(totalSize)

        // ICONDIR: reserved=0, type=1, count=2
        data[2] = 1
        data[4] = 2

        // Entry 0: 256x256 (0,0), 32bpp, size=dibSize, offset=dibOffset
        val e0 = 6
        data[e0] = 0
        data[e0 + 1] = 0
        data[e0 + 6] = 32
        writeInt32Le(data, e0 + 8, dibSize)
        writeInt32Le(data, e0 + 12, dibOffset)

        // Entry 1: 64x64, 32bpp, size=pngBytes.size, offset=pngOffset
        val e1 = 6 + 16
        data[e1] = 64
        data[e1 + 1] = 64
        data[e1 + 6] = 32
        writeInt32Le(data, e1 + 8, pngBytes.size)
        writeInt32Le(data, e1 + 12, pngOffset)
        System.arraycopy(pngBytes, 0, data, pngOffset, pngBytes.size)

        val entries = FolderIconUtils.parseIcoDirectory(data)
        assertEquals(2, entries.size)
        assertEquals(256, entries[0].width)
        assertFalse(entries[0].isPng)
        assertEquals(64, entries[1].width)
        assertTrue(entries[1].isPng)

        val best = FolderIconUtils.selectBestIcoEntry(entries)
        assertNotNull(best)
        assertTrue(best!!.isPng)
        assertEquals(64, best.width)
    }

    private fun writeInt32Le(target: ByteArray, offset: Int, value: Int) {
        target[offset] = (value and 0xFF).toByte()
        target[offset + 1] = ((value shr 8) and 0xFF).toByte()
        target[offset + 2] = ((value shr 16) and 0xFF).toByte()
        target[offset + 3] = ((value shr 24) and 0xFF).toByte()
    }
}
