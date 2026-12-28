package za.kilowatch.ultimatefilemanager.canvas

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Plain-JUnit tests for CanvasPresetCodec redaction, path sensitivity checks, and import preview.
 * (No Robolectric / android.util.Log required.)
 */
class CanvasPresetCodecTest {

    @Test
    fun isSensitivePath_catchesVaultEncryptedSafAndVirtualSchemes() {
        assertTrue(CanvasPresetCodec.isSensitivePath("/data/user/0/app/files/vault/id.pdf"))
        assertTrue(CanvasPresetCodec.isSensitivePath("vault/secret.png"))
        assertTrue(CanvasPresetCodec.isSensitivePath("/storage/emulated/0/Docs/tax.ufmenc"))
        assertTrue(CanvasPresetCodec.isSensitivePath("saf://tree/abc"))
        assertTrue(CanvasPresetCodec.isSensitivePath("content://com.android.externalstorage/tree"))
        assertTrue(CanvasPresetCodec.isSensitivePath("smb://user:pass@192.168.1.10/share"))
        assertTrue(CanvasPresetCodec.isSensitivePath("ftps://example.com/files"))
        assertTrue(CanvasPresetCodec.isSensitivePath("dav://cloud.example.com/webdav"))
        assertTrue(CanvasPresetCodec.isSensitivePath("davs://cloud.example.com/webdav"))
        assertTrue(CanvasPresetCodec.isSensitivePath("gdrive://MyDrive/Photos"))
        assertTrue(CanvasPresetCodec.isSensitivePath("rclone://remote/folder"))
        assertFalse(CanvasPresetCodec.isSensitivePath("/storage/emulated/0/DCIM/Camera"))
    }

    @Test
    fun redactSensitiveData_stripsPrivatePathsAndPreservesGenericVaultShortcut() {
        val cards = listOf(
            CanvasCard("v", CanvasCardType.PINNED_FILE, "Secret", targetPath = "/data/user/0/app/files/vault/id.pdf", orderIndex = 0),
            CanvasCard("e", CanvasCardType.PINNED_FILE, "Locked", targetPath = "/storage/emulated/0/Docs/tax.ufmenc", orderIndex = 1),
            CanvasCard("s", CanvasCardType.PINNED_FOLDER, "SafDir", targetUri = "saf://tree/abc", orderIndex = 2),
            CanvasCard("n", CanvasCardType.PINNED_FOLDER, "Nas", targetPath = "smb://user:pass@192.168.1.10/share", orderIndex = 3),
            CanvasCard("f", CanvasCardType.PINNED_FOLDER, "Ftps", targetPath = "ftps://example.com/files", orderIndex = 4),
            CanvasCard("c", CanvasCardType.IMAGE_TILE, "LocalCover", targetPath = "/storage/emulated/0/DCIM/a.jpg", orderIndex = 5, override = CardStyleOverride(coverAssetName = "cov_123.webp")),
            CanvasCard("k", CanvasCardType.MAIN_MENU_TILE, "Vault", tileId = "vault_tile", orderIndex = 6)
        )

        val result = CanvasPresetCodec.redactSensitiveData(cards)
        assertEquals(5, result.redactedCount)

        // All 5 sensitive cards became clean placeholders with null paths/URIs
        for (i in 0..4) {
            assertTrue(result.sanitizedCards[i].isPlaceholder)
            assertNull(result.sanitizedCards[i].targetPath)
            assertNull(result.sanitizedCards[i].targetUri)
        }
        // Device-local cover asset name stripped and empty override collapsed to null
        assertNull(result.sanitizedCards[5].override)
        // Generic vault shortcut tile remains intact
        assertFalse(result.sanitizedCards[6].isPlaceholder)
        assertEquals("vault_tile", result.sanitizedCards[6].tileId)
    }

    @Test
    fun buildImportPreview_marksMissingAsPlaceholderAndStripsInjectedSecrets() {
        val decoded = CanvasPresetCodec.PresetDecodeResult.Success(
            state = CanvasState(
                cards = listOf(
                    CanvasCard("ok", CanvasCardType.MAIN_MENU_TILE, "Settings", tileId = "settings_tile", orderIndex = 0),
                    CanvasCard("miss", CanvasCardType.PINNED_FOLDER, "Work", targetPath = "/storage/emulated/0/Work", orderIndex = 1),
                    CanvasCard("evil", CanvasCardType.PINNED_FILE, "Injected", targetPath = "smb://admin:secret@nas/file", orderIndex = 2),
                    CanvasCard("badStore", CanvasCardType.STORAGE_BAR, "NasBar", storageId = "net1", storageMountPath = "smb://nas/share", orderIndex = 3)
                )
            ),
            wallpaperBytes = null,
            wallpaperMime = null,
            redactedCount = 0
        )

        val summary = CanvasPresetCodec.buildImportPreview(
            decoded = decoded,
            knownTileIds = setOf("settings_tile"),
            pathExists = { false },
            storageExists = { false }
        )
        assertEquals(4, summary.totalCards)
        assertEquals(3, summary.missingCount)
        assertFalse(summary.resolvedState.cards[0].isPlaceholder)
        assertTrue(summary.resolvedState.cards[1].isPlaceholder)
        assertTrue(summary.resolvedState.cards[2].isPlaceholder)
        assertNull(summary.resolvedState.cards[2].targetPath)
        assertTrue(summary.resolvedState.cards[3].isPlaceholder)
        assertNull(summary.resolvedState.cards[3].storageMountPath)
        assertNull(summary.resolvedState.cards[3].storageId)
    }

    @Test
    fun recentFilesCard_isPreservedUnredactedInPresetsAndImportPreview() {
        val recentCard = CanvasCard(
            id = "recent_files_card",
            type = CanvasCardType.RECENT_FILES,
            label = "Recent Files",
            orderIndex = 0,
            spanX = 4,
            spanY = 2
        )
        val redacted = CanvasPresetCodec.redactSensitiveData(listOf(recentCard))
        assertEquals(0, redacted.redactedCount)
        assertFalse(redacted.sanitizedCards.first().isPlaceholder)
        assertEquals(CanvasCardType.RECENT_FILES, redacted.sanitizedCards.first().type)

        val decoded = CanvasPresetCodec.PresetDecodeResult.Success(
            state = CanvasState(cards = listOf(recentCard)),
            wallpaperBytes = null,
            wallpaperMime = null,
            redactedCount = 0
        )
        val summary = CanvasPresetCodec.buildImportPreview(
            decoded = decoded,
            knownTileIds = emptySet(),
            pathExists = { false },
            storageExists = { false }
        )
        assertEquals(1, summary.totalCards)
        assertEquals(0, summary.missingCount)
        assertFalse(summary.resolvedState.cards.first().isPlaceholder)
    }
}
