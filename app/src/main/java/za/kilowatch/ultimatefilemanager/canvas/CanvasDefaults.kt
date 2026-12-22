package za.kilowatch.ultimatefilemanager.canvas

import android.content.Context
import android.os.Environment
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.storage.StorageBrowserActivity
import za.kilowatch.ultimatefilemanager.storage.StorageItem
import java.io.File

/**
 * Generates a sensible, immediately useful starter layout when a user enables Custom Canvas
 * for the first time (FR-13) — never a blank screen.
 */
object CanvasDefaults {

    fun buildStarterState(context: Context): CanvasState {
        val knownTiles = StorageBrowserActivity.buildAllKnownTiles(context)
        val cards = mutableListOf<CanvasCard>()
        var idx = 0

        // 1. Primary Internal Storage analyzer bar (4x1)
        val primaryStorage = knownTiles.firstOrNull { it.isActualStorage && !it.isRemovable }
            ?: knownTiles.firstOrNull { it.isActualStorage }
        val internalPath = primaryStorage?.mountPath
            ?.takeIf { it.isNotBlank() }
            ?: Environment.getExternalStorageDirectory().absolutePath
        cards.add(
            CanvasCard(
                id = "starter_storage_internal",
                type = CanvasCardType.STORAGE_BAR,
                label = primaryStorage?.label ?: context.getString(R.string.canvas_default_internal_storage),
                storageId = primaryStorage?.id ?: "primary",
                storageMountPath = internalPath,
                orderIndex = idx++,
                spanX = 4,
                spanY = 1
            )
        )

        // 2. Pinned Folders if common directories exist (2x2 photo cover feel / glass fallback)
        val dcimDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DCIM)
        if (dcimDir != null && dcimDir.exists() && dcimDir.isDirectory) {
            cards.add(
                CanvasCard(
                    id = "starter_folder_photos",
                    type = CanvasCardType.PINNED_FOLDER,
                    label = dcimDir.name,
                    targetPath = dcimDir.absolutePath,
                    orderIndex = idx++,
                    spanX = 2,
                    spanY = 2,
                    override = CardStyleOverride(frameStyle = CanvasFrameStyle.GLASS)
                )
            )
        }

        // 3. Stack two core 2x1 tiles beside it if available (Cloud / Network)
        addTileIfPresent(knownTiles, "online_storages_tile", 2, 1, idx, cards)?.let { idx = it }
        addTileIfPresent(knownTiles, "network_tile", 2, 1, idx, cards)?.let { idx = it }

        // 4. Four crisp 2x1 quick shortcuts from existing Main Menu tiles
        val shortcutIds = listOf(
            "downloads_manager_tile",
            "vault_tile",
            "file_server_tile",
            "recent_files_tile"
        )
        for (sid in shortcutIds) {
            addTileIfPresent(knownTiles, sid, 2, 1, idx, cards)?.let { idx = it }
        }

        // 5. Add removable SD card or extra storage as a full STORAGE_BAR card (behaves like Internal Storage)
        val sdCard = knownTiles.firstOrNull { it.isActualStorage && it.isRemovable }
        if (sdCard != null && sdCard.mountPath.isNotBlank()) {
            cards.add(
                CanvasCard(
                    id = "starter_storage_${sdCard.id}",
                    type = CanvasCardType.STORAGE_BAR,
                    label = sdCard.label,
                    storageId = sdCard.id,
                    storageMountPath = sdCard.mountPath,
                    orderIndex = idx++,
                    spanX = 4,
                    spanY = 1
                )
            )
        }

        // 6. Media Gallery & Tools shortcuts to fill out nicely
        addTileIfPresent(knownTiles, "media_gallery_tile", 2, 1, idx, cards)?.let { idx = it }
        addTileIfPresent(knownTiles, "analyzer_tile", 2, 1, idx, cards)?.let { idx = it }
        addTileIfPresent(knownTiles, "search_tile", 2, 1, idx, cards)?.let { idx = it }
        addTileIfPresent(knownTiles, "settings_tile", 2, 1, idx, cards)?.let { idx = it }

        // 6. Add Downloads folder only if needed to complete the row cleanly (avoid orphan slot)
        val downloadsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        val remainder = cards.sumOf { it.spanX } % 4
        if (remainder == 2 && downloadsDir != null && downloadsDir.exists() && cards.none { it.targetPath == downloadsDir.absolutePath }) {
            cards.add(
                CanvasCard(
                    id = "starter_folder_downloads",
                    type = CanvasCardType.PINNED_FOLDER,
                    label = downloadsDir.name,
                    targetPath = downloadsDir.absolutePath,
                    orderIndex = idx++,
                    spanX = 2,
                    spanY = 1,
                    override = CardStyleOverride(frameStyle = CanvasFrameStyle.GLASS)
                )
            )
        }

        // Final safeguard if somehow empty
        if (cards.isEmpty() && File(internalPath).exists()) {
            cards.add(
                CanvasCard(
                    id = "starter_root_fallback",
                    type = CanvasCardType.PINNED_FOLDER,
                    label = context.getString(R.string.canvas_default_internal_storage),
                    targetPath = internalPath,
                    orderIndex = 0,
                    spanX = 4,
                    spanY = 2
                )
            )
        }

        return CanvasState(
            schemaVersion = CanvasState.CURRENT_SCHEMA_VERSION,
            cards = CanvasGridLayoutEngine.reindex(cards),
            style = CanvasStyleConfig(
                glassOpacityPercent = 82,
                blurPercent = 45,
                cornerRadiusDp = 20,
                borderVisible = true,
                borderOpacityPercent = 24
            ),
            wallpaper = CanvasWallpaperConfig(
                source = WallpaperSource.THEME_DEFAULT,
                blurPercent = 0,
                dimPercent = 0
            )
        )
    }

    private fun addTileIfPresent(
        knownTiles: List<StorageItem>,
        tileId: String,
        spanX: Int,
        spanY: Int,
        nextIndex: Int,
        target: MutableList<CanvasCard>
    ): Int? {
        val tile = knownTiles.firstOrNull { it.id == tileId } ?: return null
        target.add(
            CanvasCard(
                id = "starter_tile_$tileId",
                type = CanvasCardType.MAIN_MENU_TILE,
                label = tile.label,
                tileId = tile.id,
                orderIndex = nextIndex,
                spanX = spanX,
                spanY = spanY
            )
        )
        return nextIndex + 1
    }
}
