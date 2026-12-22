package za.kilowatch.ultimatefilemanager.canvas

/**
 * Pure Kotlin deterministic bento-grid packer and adaptive reflow engine.
 * Single source of truth for card placement across 4-col phone, 6-col tablet, and 8-col desktop.
 * Free of Android dependencies and android.util.Log for plain-JUnit testing.
 */
object CanvasGridLayoutEngine {

    const val PHONE_COLUMNS = 4
    const val TABLET_COLUMNS = 6
    const val DESKTOP_COLUMNS = 8

    data class PlacedCard(
        val card: CanvasCard,
        val col: Int,
        val row: Int,
        val spanX: Int,
        val spanY: Int
    )

    data class PackResult(
        val placed: List<PlacedCard>,
        val columns: Int,
        val totalRows: Int
    )

    fun computeColumnCount(widthDp: Int): Int = when {
        widthDp >= 900 -> DESKTOP_COLUMNS
        widthDp >= 600 -> TABLET_COLUMNS
        else -> PHONE_COLUMNS
    }

    /**
     * Deterministically packs [cards] sorted by [CanvasCard.orderIndex] into a grid with [columns]
     * using top-left first-fit placement. Guarantees zero overlaps and preserves logical order.
     */
    fun pack(cards: List<CanvasCard>, columns: Int = PHONE_COLUMNS): PackResult {
        val safeCols = columns.coerceAtLeast(1)
        val sorted = cards.sortedWith(compareBy<CanvasCard>({ it.orderIndex }, { it.id }))
        val occupied = mutableListOf<BooleanArray>()
        val placed = mutableListOf<PlacedCard>()
        var maxRowUsed = 0

        fun ensureRows(rowCount: Int) {
            while (occupied.size < rowCount) {
                occupied.add(BooleanArray(safeCols))
            }
        }

        fun canPlace(row: Int, col: Int, spanX: Int, spanY: Int): Boolean {
            if (col < 0 || col + spanX > safeCols) return false
            for (r in row until row + spanY) {
                if (r >= occupied.size) continue
                for (c in col until col + spanX) {
                    if (occupied[r][c]) return false
                }
            }
            return true
        }

        fun markOccupied(row: Int, col: Int, spanX: Int, spanY: Int) {
            ensureRows(row + spanY)
            for (r in row until row + spanY) {
                for (c in col until col + spanX) {
                    occupied[r][c] = true
                }
            }
            if (row + spanY > maxRowUsed) {
                maxRowUsed = row + spanY
            }
        }

        for (card in sorted) {
            val clamped = card.type.clampSize(card.spanX, card.spanY)
            val effSpanX = clamped.spanX.coerceIn(1, safeCols)
            val effSpanY = clamped.spanY.coerceIn(1, 16)

            var row = 0
            var foundCol = -1
            while (foundCol == -1) {
                for (c in 0..(safeCols - effSpanX)) {
                    if (canPlace(row, c, effSpanX, effSpanY)) {
                        foundCol = c
                        break
                    }
                }
                if (foundCol == -1) row++
            }
            markOccupied(row, foundCol, effSpanX, effSpanY)
            placed.add(PlacedCard(card = card, col = foundCol, row = row, spanX = effSpanX, spanY = effSpanY))
        }

        return PackResult(
            placed = placed,
            columns = safeCols,
            totalRows = maxRowUsed
        )
    }

    /**
     * Reorders [fromCardId] to be placed before/near the card closest to ([targetCol], [targetRow]).
     * Always returns contiguous normalized orderIndex values 0..n-1 with no lost/duplicate cards.
     */
    fun reorderCards(
        cards: List<CanvasCard>,
        fromCardId: String,
        targetCol: Int,
        targetRow: Int,
        columns: Int
    ): List<CanvasCard> {
        val currentSorted = cards.sortedWith(compareBy<CanvasCard>({ it.orderIndex }, { it.id })).toMutableList()
        val fromIdx = currentSorted.indexOfFirst { it.id == fromCardId }
        if (fromIdx == -1 || currentSorted.size <= 1) return currentSorted

        val packed = pack(currentSorted, columns).placed
        val targetPlaced = packed
            .filter { it.card.id != fromCardId }
            .minByOrNull { p ->
                val centerCol = p.col + p.spanX / 2f
                val centerRow = p.row + p.spanY / 2f
                val dRow = (centerRow - targetRow) * 2f
                val dCol = centerCol - targetCol
                dRow * dRow + dCol * dCol
            }

        val moved = currentSorted.removeAt(fromIdx)
        val insertIdx = if (targetPlaced == null) {
            currentSorted.size
        } else {
            val idx = currentSorted.indexOfFirst { it.id == targetPlaced.card.id }
            if (idx == -1) {
                currentSorted.size
            } else {
                val targetCenterRow = targetPlaced.row + targetPlaced.spanY / 2f
                val targetCenterCol = targetPlaced.col + targetPlaced.spanX / 2f
                val afterTarget = targetRow > targetCenterRow || (targetRow.toFloat() >= targetCenterRow - 0.5f && targetCol > targetCenterCol)
                if (afterTarget) idx + 1 else idx
            }
        }
        currentSorted.add(insertIdx.coerceIn(0, currentSorted.size), moved)
        return reindex(currentSorted)
    }

    /**
     * Resizes [cardId] to [newSize] clamped to its [CanvasCardType.allowedSizes].
     */
    fun resizeCard(
        cards: List<CanvasCard>,
        cardId: String,
        newSize: CanvasCardSize
    ): List<CanvasCard> {
        return cards.map { card ->
            if (card.id != cardId) {
                card
            } else {
                val clamped = card.type.clampSize(newSize.spanX, newSize.spanY)
                card.copy(spanX = clamped.spanX, spanY = clamped.spanY)
            }
        }
    }

    /**
     * Moves [cardId] to a specific target index (used by drag-to-reorder and accessibility actions).
     */
    fun moveCardToIndex(
        cards: List<CanvasCard>,
        cardId: String,
        toIndex: Int
    ): List<CanvasCard> {
        val sorted = cards.sortedWith(compareBy<CanvasCard>({ it.orderIndex }, { it.id })).toMutableList()
        val fromIdx = sorted.indexOfFirst { it.id == cardId }
        if (fromIdx == -1) return reindex(sorted)
        val target = toIndex.coerceIn(0, sorted.size - 1)
        if (fromIdx == target) return reindex(sorted)
        val item = sorted.removeAt(fromIdx)
        sorted.add(target, item)
        return reindex(sorted)
    }

    fun reindex(cards: List<CanvasCard>): List<CanvasCard> {
        return cards.mapIndexed { index, card -> card.copy(orderIndex = index) }
    }
}
