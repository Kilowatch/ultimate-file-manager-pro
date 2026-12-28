package za.kilowatch.ultimatefilemanager.tools.model

/**
 * Pure-Kotlin normalized collage cell layout definitions ([0f..1f] coordinates).
 */
data class CollageCell(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float
)

data class CollageTemplate(
    val id: String,
    val label: String,
    val minPhotos: Int,
    val maxPhotos: Int,
    val cells: List<CollageCell>
)

object CollageLayoutTemplates {

    fun templatesForCount(photoCount: Int): List<CollageTemplate> {
        val count = photoCount.coerceIn(2, 9)
        return when (count) {
            2 -> listOf(
                CollageTemplate("2_lr", "Side by Side", 2, 2, listOf(
                    CollageCell(0f, 0f, 0.5f, 1f),
                    CollageCell(0.5f, 0f, 1f, 1f)
                )),
                CollageTemplate("2_tb", "Top & Bottom", 2, 2, listOf(
                    CollageCell(0f, 0f, 1f, 0.5f),
                    CollageCell(0f, 0.5f, 1f, 1f)
                ))
            )
            3 -> listOf(
                CollageTemplate("3_hero_l", "Hero Left", 3, 3, listOf(
                    CollageCell(0f, 0f, 0.5f, 1f),
                    CollageCell(0.5f, 0f, 1f, 0.5f),
                    CollageCell(0.5f, 0.5f, 1f, 1f)
                )),
                CollageTemplate("3_hero_t", "Hero Top", 3, 3, listOf(
                    CollageCell(0f, 0f, 1f, 0.5f),
                    CollageCell(0f, 0.5f, 0.5f, 1f),
                    CollageCell(0.5f, 0.5f, 1f, 1f)
                )),
                CollageTemplate("3_cols", "3 Columns", 3, 3, listOf(
                    CollageCell(0f, 0f, 1f / 3f, 1f),
                    CollageCell(1f / 3f, 0f, 2f / 3f, 1f),
                    CollageCell(2f / 3f, 0f, 1f, 1f)
                ))
            )
            4 -> listOf(
                CollageTemplate("4_grid", "2×2 Grid", 4, 4, gridCells(2, 2)),
                CollageTemplate("4_hero_t", "Hero Top + 3", 4, 4, listOf(
                    CollageCell(0f, 0f, 1f, 0.55f),
                    CollageCell(0f, 0.55f, 1f / 3f, 1f),
                    CollageCell(1f / 3f, 0.55f, 2f / 3f, 1f),
                    CollageCell(2f / 3f, 0.55f, 1f, 1f)
                ))
            )
            5 -> listOf(
                CollageTemplate("5_2_3", "2 Top + 3 Bottom", 5, 5, listOf(
                    CollageCell(0f, 0f, 0.5f, 0.5f),
                    CollageCell(0.5f, 0f, 1f, 0.5f),
                    CollageCell(0f, 0.5f, 1f / 3f, 1f),
                    CollageCell(1f / 3f, 0.5f, 2f / 3f, 1f),
                    CollageCell(2f / 3f, 0.5f, 1f, 1f)
                )),
                CollageTemplate("5_hero_l", "Hero Left + 4", 5, 5, listOf(
                    CollageCell(0f, 0f, 0.5f, 1f),
                    CollageCell(0.5f, 0f, 0.75f, 0.5f),
                    CollageCell(0.75f, 0f, 1f, 0.5f),
                    CollageCell(0.5f, 0.5f, 0.75f, 1f),
                    CollageCell(0.75f, 0.5f, 1f, 1f)
                )),
                CollageTemplate("5_3_2", "3 Top + 2 Bottom", 5, 5, listOf(
                    CollageCell(0f, 0f, 1f / 3f, 0.5f),
                    CollageCell(1f / 3f, 0f, 2f / 3f, 0.5f),
                    CollageCell(2f / 3f, 0f, 1f, 0.5f),
                    CollageCell(0f, 0.5f, 0.5f, 1f),
                    CollageCell(0.5f, 0.5f, 1f, 1f)
                ))
            )
            6 -> listOf(
                CollageTemplate("6_2x3", "2×3 Grid", 6, 6, gridCells(2, 3)),
                CollageTemplate("6_3x2", "3×2 Grid", 6, 6, gridCells(3, 2))
            )
            7 -> listOf(
                CollageTemplate("7_mix", "1 + 3 + 3", 7, 7, listOf(
                    CollageCell(0f, 0f, 1f, 1f / 3f),
                    CollageCell(0f, 1f / 3f, 1f / 3f, 2f / 3f),
                    CollageCell(1f / 3f, 1f / 3f, 2f / 3f, 2f / 3f),
                    CollageCell(2f / 3f, 1f / 3f, 1f, 2f / 3f),
                    CollageCell(0f, 2f / 3f, 1f / 3f, 1f),
                    CollageCell(1f / 3f, 2f / 3f, 2f / 3f, 1f),
                    CollageCell(2f / 3f, 2f / 3f, 1f, 1f)
                )),
                CollageTemplate("7_2_3_2", "2 + 3 + 2", 7, 7, listOf(
                    CollageCell(0f, 0f, 0.5f, 1f / 3f),
                    CollageCell(0.5f, 0f, 1f, 1f / 3f),
                    CollageCell(0f, 1f / 3f, 1f / 3f, 2f / 3f),
                    CollageCell(1f / 3f, 1f / 3f, 2f / 3f, 2f / 3f),
                    CollageCell(2f / 3f, 1f / 3f, 1f, 2f / 3f),
                    CollageCell(0f, 2f / 3f, 0.5f, 1f),
                    CollageCell(0.5f, 2f / 3f, 1f, 1f)
                ))
            )
            8 -> listOf(
                CollageTemplate("8_2x4", "2×4 Grid", 8, 8, gridCells(2, 4)),
                CollageTemplate("8_4x2", "4×2 Grid", 8, 8, gridCells(4, 2))
            )
            else -> listOf(
                CollageTemplate("9_3x3", "3×3 Grid", 9, 9, gridCells(3, 3)),
                CollageTemplate("9_hero_top", "Hero Top + 8", 9, 9, listOf(
                    CollageCell(0f, 0f, 1f, 0.4f),
                    CollageCell(0f, 0.4f, 0.25f, 0.7f),
                    CollageCell(0.25f, 0.4f, 0.5f, 0.7f),
                    CollageCell(0.5f, 0.4f, 0.75f, 0.7f),
                    CollageCell(0.75f, 0.4f, 1f, 0.7f),
                    CollageCell(0f, 0.7f, 0.25f, 1f),
                    CollageCell(0.25f, 0.7f, 0.5f, 1f),
                    CollageCell(0.5f, 0.7f, 0.75f, 1f),
                    CollageCell(0.75f, 0.7f, 1f, 1f)
                ))
            )
        }
    }

    private fun gridCells(cols: Int, rows: Int): List<CollageCell> {
        val list = mutableListOf<CollageCell>()
        val w = 1f / cols
        val h = 1f / rows
        for (r in 0 until rows) {
            for (c in 0 until cols) {
                list.add(CollageCell(c * w, r * h, (c + 1) * w, (r + 1) * h))
            }
        }
        return list
    }
}
