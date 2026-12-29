package za.kilowatch.ultimatefilemanager.tools.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import za.kilowatch.ultimatefilemanager.storage.MainMenuViewModeManager
import za.kilowatch.ultimatefilemanager.storage.StorageItem
import za.kilowatch.ultimatefilemanager.storage.TileOrderManager
import za.kilowatch.ultimatefilemanager.tools.model.ToolIds

class ToolPinningLogicTest {

    @Test
    fun `addPinnedId preserves order and deduplicates`() {
        val step1 = ToolPreferencesManager.addPinnedId(emptyList(), ToolIds.PDF_MERGE)
        val step2 = ToolPreferencesManager.addPinnedId(step1, ToolIds.VID_TRIM)
        val step3 = ToolPreferencesManager.addPinnedId(step2, ToolIds.PDF_MERGE)
        val step4 = ToolPreferencesManager.addPinnedId(step3, "   ")

        assertEquals(listOf(ToolIds.PDF_MERGE, ToolIds.VID_TRIM), step4)
    }

    @Test
    fun `removePinnedId removes only target tool`() {
        val initial = listOf(ToolIds.PDF_MERGE, ToolIds.VID_TRIM, ToolIds.AUD_CUT)
        val after = ToolPreferencesManager.removePinnedId(initial, ToolIds.VID_TRIM)
        assertEquals(listOf(ToolIds.PDF_MERGE, ToolIds.AUD_CUT), after)
    }

    @Test
    fun `tileId prefixing and parsing round-trips cleanly`() {
        val tileId = ToolPreferencesManager.tileIdForTool(ToolIds.PDF_MERGE)
        assertEquals("tool_shortcut_pdf_merge", tileId)
        assertTrue(ToolPreferencesManager.isToolShortcutTileId(tileId))
        assertEquals(ToolIds.PDF_MERGE, ToolPreferencesManager.toolIdFromTileId(tileId))

        assertFalse(ToolPreferencesManager.isToolShortcutTileId("tools_tile"))
        assertNull(ToolPreferencesManager.toolIdFromTileId("tools_tile"))
        assertNull(ToolPreferencesManager.toolIdFromTileId(ToolPreferencesManager.TILE_ID_PREFIX))
    }

    @Test
    fun `StorageItem tool shortcut flags classify correctly`() {
        val tile = StorageItem(
            id = ToolPreferencesManager.tileIdForTool(ToolIds.PDF_MERGE),
            label = "Merge PDFs",
            iconRes = 0,
            totalBytes = 0,
            usedBytes = 0,
            mountPath = "",
            isToolShortcutTile = true,
            toolId = ToolIds.PDF_MERGE
        )

        assertTrue(tile.isHideable)
        assertFalse(tile.isActualStorage)
        assertTrue(TileOrderManager.isFeatureTile(tile))
    }

    @Test
    fun `mergeCategoryOrder inserts CATEGORY_TOOLS right after CATEGORY_UTILITIES`() {
        val legacySavedOrder = listOf(
            MainMenuViewModeManager.CATEGORY_STORAGE,
            MainMenuViewModeManager.CATEGORY_RECENT_FILES,
            MainMenuViewModeManager.CATEGORY_CONNECT,
            MainMenuViewModeManager.CATEGORY_SYNC,
            MainMenuViewModeManager.CATEGORY_ORGANIZE,
            MainMenuViewModeManager.CATEGORY_UTILITIES,
            MainMenuViewModeManager.CATEGORY_SECURITY,
            MainMenuViewModeManager.CATEGORY_SETTINGS
        )

        val merged = MainMenuViewModeManager.mergeCategoryOrder(legacySavedOrder)
        val utilitiesIdx = merged.indexOf(MainMenuViewModeManager.CATEGORY_UTILITIES)
        val toolsIdx = merged.indexOf(MainMenuViewModeManager.CATEGORY_TOOLS)

        assertTrue("CATEGORY_TOOLS must be present", toolsIdx >= 0)
        assertEquals("CATEGORY_TOOLS must appear right after CATEGORY_UTILITIES", utilitiesIdx + 1, toolsIdx)
    }
}
