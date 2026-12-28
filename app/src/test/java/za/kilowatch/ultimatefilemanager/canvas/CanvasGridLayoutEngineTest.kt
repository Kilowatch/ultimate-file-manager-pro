package za.kilowatch.ultimatefilemanager.canvas

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CanvasGridLayoutEngineTest {

    @Test
    fun computeColumnCount_matchesFormFactors() {
        assertEquals(4, CanvasGridLayoutEngine.computeColumnCount(360))
        assertEquals(4, CanvasGridLayoutEngine.computeColumnCount(599))
        assertEquals(6, CanvasGridLayoutEngine.computeColumnCount(600))
        assertEquals(6, CanvasGridLayoutEngine.computeColumnCount(899))
        assertEquals(8, CanvasGridLayoutEngine.computeColumnCount(900))
        assertEquals(8, CanvasGridLayoutEngine.computeColumnCount(1280))
    }

    @Test
    fun pack_producesZeroOverlapsAcrossPhoneTabletDesktop() {
        val cards = listOf(
            CanvasCard("c1", CanvasCardType.STORAGE_BAR, "Internal", orderIndex = 0, spanX = 4, spanY = 1),
            CanvasCard("c2", CanvasCardType.PINNED_FOLDER, "Photos", orderIndex = 1, spanX = 2, spanY = 2),
            CanvasCard("c3", CanvasCardType.MAIN_MENU_TILE, "Cloud", orderIndex = 2, spanX = 2, spanY = 1),
            CanvasCard("c4", CanvasCardType.MAIN_MENU_TILE, "Network", orderIndex = 3, spanX = 2, spanY = 1),
            CanvasCard("c5", CanvasCardType.MAIN_MENU_TILE, "Downloads", orderIndex = 4, spanX = 1, spanY = 1),
            CanvasCard("c6", CanvasCardType.MAIN_MENU_TILE, "Vault", orderIndex = 5, spanX = 1, spanY = 1),
            CanvasCard("c7", CanvasCardType.PINNED_FILE, "Proposal.pdf", orderIndex = 6, spanX = 2, spanY = 2),
            CanvasCard("c8", CanvasCardType.IMAGE_TILE, "Moodboard", orderIndex = 7, spanX = 2, spanY = 2)
        )

        for (cols in listOf(4, 6, 8)) {
            val result = CanvasGridLayoutEngine.pack(cards, cols)
            assertEquals(cards.size, result.placed.size)

            val occupied = mutableSetOf<Pair<Int, Int>>()
            for (p in result.placed) {
                assertTrue("Card ${p.card.id} exceeds columns $cols", p.col >= 0 && p.col + p.spanX <= cols)
                for (r in p.row until p.row + p.spanY) {
                    for (c in p.col until p.col + p.spanX) {
                        assertFalse("Overlap detected at ($c, $r) for cols=$cols", (c to r) in occupied)
                        occupied.add(c to r)
                    }
                }
            }
        }
    }

    @Test
    fun resizeCard_clampsToAllowedTypeBounds() {
        val storage = CanvasCard("s1", CanvasCardType.STORAGE_BAR, "Internal", orderIndex = 0, spanX = 4, spanY = 1)
        val resized = CanvasGridLayoutEngine.resizeCard(listOf(storage), "s1", CanvasCardSize.S1x1)
        // STORAGE_BAR does not allow 1x1; nearest allowed is 2x1
        assertEquals(2, resized.first().spanX)
        assertEquals(1, resized.first().spanY)
    }

    @Test
    fun reorderCards_preservesAllIdsContiguously() {
        val cards = listOf(
            CanvasCard("a", CanvasCardType.MAIN_MENU_TILE, "A", orderIndex = 0, spanX = 1, spanY = 1),
            CanvasCard("b", CanvasCardType.MAIN_MENU_TILE, "B", orderIndex = 1, spanX = 1, spanY = 1),
            CanvasCard("c", CanvasCardType.MAIN_MENU_TILE, "C", orderIndex = 2, spanX = 1, spanY = 1)
        )
        val reordered = CanvasGridLayoutEngine.reorderCards(cards, "c", targetCol = 0, targetRow = 0, columns = 4)
        assertEquals(setOf("a", "b", "c"), reordered.map { it.id }.toSet())
        assertEquals(listOf(0, 1, 2), reordered.map { it.orderIndex })
    }

    @Test
    fun polaroidTilt_nanIsDroppedAndFiniteIsClamped() {
        val nanOverride = CardStyleOverride(polaroidTiltDeg = Float.NaN).normalized()
        assertEquals(null, nanOverride.polaroidTiltDeg)

        val highOverride = CardStyleOverride(polaroidTiltDeg = 42f).normalized()
        assertEquals(6f, highOverride.polaroidTiltDeg)
    }

    @Test
    fun isSafeAssetName_rejectsTraversalAndHiddenNames() {
        assertTrue(isSafeAssetName("wp_abc123.webp"))
        assertFalse(isSafeAssetName("../secret.png"))
        assertFalse(isSafeAssetName(".hidden.webp"))
        assertFalse(isSafeAssetName("sub/file.webp"))
        assertFalse(isSafeAssetName("file\\name.webp"))
        assertFalse(isSafeAssetName(""))
    }

    @Test
    fun recentFilesCardType_supports2x2_4x2_4x4_4x6AndPacksWithoutOverlap() {
        assertEquals(CanvasCardSize.S4x2, CanvasCardType.RECENT_FILES.defaultSize())
        assertEquals(
            listOf(CanvasCardSize.S2x2, CanvasCardSize.S4x2, CanvasCardSize.S4x4, CanvasCardSize.S4x6),
            CanvasCardType.RECENT_FILES.allowedSizes()
        )
        assertEquals(CanvasCardSize.S2x2, CanvasCardType.RECENT_FILES.clampSize(1, 1))
        assertEquals(CanvasCardSize.S4x2, CanvasCardType.RECENT_FILES.clampSize(4, 1))
        assertEquals(CanvasCardSize.S4x4, CanvasCardType.RECENT_FILES.clampSize(4, 4))
        assertEquals(CanvasCardSize.S4x6, CanvasCardType.RECENT_FILES.clampSize(4, 6))

        val cards = listOf(
            CanvasCard("s1", CanvasCardType.STORAGE_BAR, "Internal", orderIndex = 0, spanX = 4, spanY = 1),
            CanvasCard("recent_files_card", CanvasCardType.RECENT_FILES, "Recent Files", orderIndex = 1, spanX = 4, spanY = 6),
            CanvasCard("t1", CanvasCardType.MAIN_MENU_TILE, "Downloads", orderIndex = 2, spanX = 2, spanY = 1)
        )
        val packed = CanvasGridLayoutEngine.pack(cards, columns = 4)
        assertEquals(3, packed.placed.size)
        val recentPlaced = packed.placed.first { it.card.type == CanvasCardType.RECENT_FILES }
        assertEquals(1, recentPlaced.row)
        assertEquals(0, recentPlaced.col)
        assertEquals(4, recentPlaced.spanX)
        assertEquals(6, recentPlaced.spanY)
    }
}
