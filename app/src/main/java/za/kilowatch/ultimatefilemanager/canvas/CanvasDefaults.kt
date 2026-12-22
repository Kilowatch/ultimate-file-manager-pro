package za.kilowatch.ultimatefilemanager.canvas

import android.content.Context
import android.os.Environment
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.storage.CustomTileManager
import za.kilowatch.ultimatefilemanager.storage.StorageBrowserActivity
import za.kilowatch.ultimatefilemanager.storage.StorageItem
import java.io.File

/**
 * Generates a sensible, complete starter layout when a user enables Custom Canvas
 * for the first time (FR-13) — never a blank screen.
 * Includes local storages as full STORAGE_BAR cards and every available Main Menu tile
 * (plus any Custom Tiles) so users can simply remove what they don't want.
 */
object CanvasDefaults {

    fun buildStarterState(context: Context): CanvasState {
        val baseTiles = StorageBrowserActivity.buildAllKnownTiles(context).toMutableList()
        val seenKnownIds = baseTiles.map { it.id }.toMutableSet()
        for (ct in CustomTileManager.loadCustomTiles(context)) {
            if (!seenKnownIds.add(ct.id)) continue
            baseTiles.add(
                StorageItem(
                    id = ct.id,
                    label = ct.title,
                    iconRes = if (ct.iconRes != 0) ct.iconRes else R.drawable.ic_folder,
                    totalBytes = 0,
                    usedBytes = 0,
                    mountPath = "",
                    isCustomTile = true,
                    subtitle = ct.subtitle.ifEmpty { null }
                )
            )
        }
        val knownTiles: List<StorageItem> = baseTiles
        val cards = mutableListOf<CanvasCard>()
        val addedTileIds = mutableSetOf<String>()
        var idx = 0

        fun isLocalStorage(item: StorageItem): Boolean {
            return item.isActualStorage &&
                !item.isNetworkRoot &&
                !item.isNetworkTile &&
                !item.favoriteIsNetwork &&
                item.mountPath.isNotBlank() &&
                !item.mountPath.contains("://")
        }

        // 1. Primary Internal Storage analyzer bar (4x1)
        val localStorages = knownTiles.filter { isLocalStorage(it) }
        val primaryStorage = localStorages.firstOrNull { !it.isRemovable }
            ?: localStorages.firstOrNull()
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
        primaryStorage?.id?.let { addedTileIds.add(it) }

        // 2. Pinned DCIM folder (2x2)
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

        // 3. Stack two core 2x1 tiles beside DCIM if available (Cloud / Network)
        addTileIfPresent(knownTiles, "online_storages_tile", 2, 1, idx, cards, addedTileIds)?.let { idx = it }
        addTileIfPresent(knownTiles, "network_tile", 2, 1, idx, cards, addedTileIds)?.let { idx = it }

        // 4. Core quick shortcuts
        val shortcutIds = listOf(
            "downloads_manager_tile",
            "vault_tile",
            "file_server_tile",
            "recent_files_tile"
        )
        for (sid in shortcutIds) {
            addTileIfPresent(knownTiles, sid, 2, 1, idx, cards, addedTileIds)?.let { idx = it }
        }

        // 5. Add removable SD card(s) / extra local storages as full STORAGE_BAR cards
        for (sdCard in localStorages.filter { it.id != primaryStorage?.id }) {
            if (cards.size >= CanvasState.MAX_CARDS) break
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
            addedTileIds.add(sdCard.id)
        }

        // 6. Common featured tiles next for clean top-to-bottom browsing
        val featuredIds = listOf(
            "media_gallery_tile",
            "analyzer_tile",
            "search_tile",
            "settings_tile"
        )
        for (sid in featuredIds) {
            addTileIfPresent(knownTiles, sid, 2, 1, idx, cards, addedTileIds)?.let { idx = it }
        }

        // 7. Add EVERY remaining Main Menu tile (including Tip Jar / Fuel the Developer, About, Legal,
        //    Support, Rate Us, Terminal, Shizuku, Sync, Notepad, Scanner, Custom Tiles, etc.)
        //    so users can simply delete what they do not want.
        for (tile in knownTiles) {
            if (cards.size >= CanvasState.MAX_CARDS) break
            if (tile.id in addedTileIds) continue
            if (isLocalStorage(tile)) continue
            cards.add(
                CanvasCard(
                    id = "starter_tile_${tile.id}",
                    type = CanvasCardType.MAIN_MENU_TILE,
                    label = tile.label,
                    tileId = tile.id,
                    orderIndex = idx++,
                    spanX = 2,
                    spanY = 1
                )
            )
            addedTileIds.add(tile.id)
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
        target: MutableList<CanvasCard>,
        addedIds: MutableSet<String>
    ): Int? {
        if (target.size >= CanvasState.MAX_CARDS) return null
        if (tileId in addedIds) return null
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
        addedIds.add(tileId)
        return nextIndex + 1
    }
}
