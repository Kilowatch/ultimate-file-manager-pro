package za.kilowatch.ultimatefilemanager.storage

import android.graphics.Color
import org.json.JSONObject
import za.kilowatch.ultimatefilemanager.R

/**
 * Represents a mounted storage volume.
 *
 * @param id         Unique identifier (e.g. volume UUID or path)
 * @param label      User-facing name (e.g. "Internal Storage")
 * @param iconRes    Drawable resource for the icon
 * @param totalBytes Total capacity in bytes
 * @param usedBytes  Used space in bytes
 * @param mountPath  Absolute path to the mount point
 * @param isRemovable Whether this is a removable device (USB, SD)
 * @param isNewlyMounted Whether this device was just inserted (shows NEW badge)
 */
data class StorageItem(
    val id: String,
    val label: String,
    val iconRes: Int,
    val totalBytes: Long,
    val usedBytes: Long,
    val mountPath: String,
    val isRemovable: Boolean = false,
    var isNewlyMounted: Boolean = false,
    val isUnmounted: Boolean = false,
    val isAppsTile: Boolean = false,
    val isRemoteTile: Boolean = false,
    val isSearchTile: Boolean = false,
    val isAnalyzerTile: Boolean = false,
    val isVaultTile: Boolean = false,
    val isTvRemoteTile: Boolean = false,
    val isSettingsTile: Boolean = false,
    val isLegalTile: Boolean = false,
    val isRateUsTile: Boolean = false,
    val isSafTile: Boolean = false,
    val isNetworkTile: Boolean = false,
    val isNetworkRoot: Boolean = false,
    val isPairedDevicesTile: Boolean = false,
    val isExtractsTile: Boolean = false,
    val isTipJarTile: Boolean = false,
    val isSyncTile: Boolean = false,
    val isAdvancedSyncTile: Boolean = false,
    val isTwinWindowTile: Boolean = false,
    val isTerminalTile: Boolean = false,
    val isShizukuTile: Boolean = false,
    val isRootTile: Boolean = false,
    val isOnlineStoragesTile: Boolean = false,
    val isOnlineStorage: Boolean = false,
    val isFileServerTile: Boolean = false,
    val isAboutTile: Boolean = false,
    val isNotepadTile: Boolean = false,
    val isScannerTile: Boolean = false,
    val isDownloadsTile: Boolean = false,
    val isSmartSortTile: Boolean = false,
    val isBookmarkHubTile: Boolean = false,
    val isRecentFilesTile: Boolean = false,
    val isMediaGalleryTile: Boolean = false,
    val isToolsTile: Boolean = false,
    val isToolShortcutTile: Boolean = false,
    val toolId: String? = null,
    val isSupportTile: Boolean = false,
    val isAddStorageLocationTile: Boolean = false,
    val isOtherStorageTile: Boolean = false,
    val isDocumentProviderTile: Boolean = false,
    val documentProviderInfo: DocumentProviderInfo? = null,
    val isSafCustomLocation: Boolean = false,
    val safLocation: SafLocation? = null,
    val networkShare: za.kilowatch.ultimatefilemanager.network.NetworkShare? = null,
    val onlineStorage: za.kilowatch.ultimatefilemanager.network.OnlineStorage? = null,
    val subtitle: String? = null,   // Optional override shown instead of auto-generated subtitle
    val isIndexed: Boolean = false,
    val indexedFileCount: Long = 0,
    val isFavoriteTile: Boolean = false,
    val isRecycleBinTile: Boolean = false,
    val favoritePath: String? = null,
    val favoriteIsFolder: Boolean = false,
    val favoriteIsNetwork: Boolean = false,
    val badgeCount: Int = 0,
    val colorConfig: TileColorConfig = TileColorConfig(),
    val isCustomTile: Boolean = false,
    val parentCustomTileId: String? = null,
    val isCategoryHeader: Boolean = false,
    val categoryId: String? = null,
    var isCategoryExpanded: Boolean = false,
    var categoryItemCount: Int = 0,
    val categoryGroupItems: List<StorageItem> = emptyList()
) {
    val freeBytes: Long get() = totalBytes - usedBytes

    /**
     * True for tiles that the user is allowed to hide via the drag-to-FAB gesture or
     * edit-mode ✕ button.
     * Raw storage volumes (internal, SD, USB) are excluded because hiding them would
     * be confusing — the user would lose access to their primary storage.
     * Network roots (SMB/FTP/TV) are also excluded (they are managed via their own screens).
     * All tiles including Rate Us, Legal, and Tip Jar can be freely reordered and hidden.
     */
    /**
     * True for tiles that show an X button in edit mode.
     * On the main screen: feature tiles are hideable; physical drives and network
     * roots are not.  Inside a custom tile (parentCustomTileId != null), ALL tiles
     * are removable — the X button moves them back to the main menu.
     */
    val isHideable: Boolean get() =
        parentCustomTileId != null ||
        (!isNetworkRoot &&
        (isAppsTile || isRemoteTile || isSearchTile || isAnalyzerTile ||
         isVaultTile || isTvRemoteTile || isSafTile || isNetworkTile ||
         isPairedDevicesTile || isExtractsTile || isSyncTile || isAdvancedSyncTile || isSettingsTile ||
         isFavoriteTile || isTwinWindowTile || isTerminalTile || isShizukuTile || isRootTile ||
         isOnlineStoragesTile || isFileServerTile || isAboutTile ||
         isRecycleBinTile || isLegalTile || isRateUsTile || isTipJarTile ||
         isNotepadTile || isScannerTile || isDownloadsTile || isSmartSortTile || isBookmarkHubTile || isSupportTile ||
         isRecentFilesTile || isMediaGalleryTile || isToolsTile || isToolShortcutTile || isAddStorageLocationTile || isOtherStorageTile || isDocumentProviderTile || isSafCustomLocation))

    /**
     * True for actual storage locations (Internal Storage, SD Card, USB, Network shares,
     * SAF custom locations, Cloud mounts) eligible to be pinned as home screen favorites.
     * Excludes feature/virtual tiles, custom tile groups, and category headers.
     */
    val isActualStorage: Boolean get() =
        !isCategoryHeader && !isCustomTile &&
        !isAppsTile && !isRemoteTile && !isTvRemoteTile && !isSearchTile &&
        !isAnalyzerTile && !isVaultTile && !isLegalTile && !isRateUsTile &&
        !isSafTile && !isNetworkTile && !isPairedDevicesTile && !isExtractsTile &&
        !isTipJarTile && !isSyncTile && !isAdvancedSyncTile && !isTwinWindowTile &&
        !isShizukuTile && !isTerminalTile && !isFileServerTile && !isSupportTile &&
        !isAboutTile && !isNotepadTile && !isRecycleBinTile && !isScannerTile &&
        !isDownloadsTile && !isSmartSortTile && !isBookmarkHubTile && !isOnlineStoragesTile && !isFavoriteTile &&
        !isRecentFilesTile && !isMediaGalleryTile && !isToolsTile && !isToolShortcutTile && !isSettingsTile && !isAddStorageLocationTile &&
        !isOtherStorageTile && !isRootTile &&
        (!isUnmounted && (mountPath.isNotEmpty() || isSafCustomLocation || networkShare != null || onlineStorage != null || isDocumentProviderTile))


    val usagePercent: Int get() {
        if (totalBytes <= 0) return 0
        return ((usedBytes.toFloat() / totalBytes.toFloat()) * 100).toInt()
    }

    companion object {
        fun iconForType(isRemovable: Boolean, description: String): Int {
            val lower = description.lowercase()
            return when {
                lower.contains("usb") -> R.drawable.ic_storage_usb
                isRemovable -> R.drawable.ic_storage_sdcard
                else -> R.drawable.ic_storage_internal
            }
        }
    }
}

data class TileColorConfig(
    val ringColor:          Int     = Color.TRANSPARENT,
    val iconColor:          Int     = Color.TRANSPARENT,
    val iconBgColor:        Int     = Color.TRANSPARENT,
    val tileBgColor:        Int     = Color.TRANSPARENT,
    val labelColor:         Int     = Color.TRANSPARENT,
    val showIcon:           Boolean = true,
    val showTitle:          Boolean = true,
    val showSubtitle:       Boolean = true,
    val customTitle:        String  = "",
    val customSubtitle:     String  = "",
    val tileCornerRadiusDp: Int     = TileAppearanceHelper.RADIUS_UNSET,
    val iconCornerRadiusDp: Int     = TileAppearanceHelper.RADIUS_UNSET
) {
    /** True when all color, text, visibility, and radius overrides are at defaults. */
    val isDefault: Boolean
        get() = ringColor == Color.TRANSPARENT &&
            iconColor == Color.TRANSPARENT &&
            iconBgColor == Color.TRANSPARENT &&
            tileBgColor == Color.TRANSPARENT &&
            labelColor == Color.TRANSPARENT &&
            showIcon &&
            showTitle &&
            showSubtitle &&
            customTitle.isBlank() &&
            customSubtitle.isBlank() &&
            tileCornerRadiusDp == TileAppearanceHelper.RADIUS_UNSET &&
            iconCornerRadiusDp == TileAppearanceHelper.RADIUS_UNSET

    /** True when only legacy color properties differ from defaults (safe for v1 share codes). */
    val hasOnlyColorOverrides: Boolean
        get() = showIcon &&
            showTitle &&
            showSubtitle &&
            customTitle.isBlank() &&
            customSubtitle.isBlank() &&
            tileCornerRadiusDp == TileAppearanceHelper.RADIUS_UNSET &&
            iconCornerRadiusDp == TileAppearanceHelper.RADIUS_UNSET

    companion object {
        fun fromJson(json: JSONObject): TileColorConfig {
            return TileColorConfig(
                ringColor          = json.optInt("ring",         Color.TRANSPARENT),
                iconColor          = json.optInt("iconColor",    Color.TRANSPARENT),
                iconBgColor        = json.optInt("iconBg",       Color.TRANSPARENT),
                tileBgColor        = json.optInt("tileBg",       Color.TRANSPARENT),
                labelColor         = json.optInt("label",        Color.TRANSPARENT),
                showIcon           = json.optBoolean("showIcon",     true),
                showTitle          = json.optBoolean("showTitle",    true),
                showSubtitle       = json.optBoolean("showSubtitle", true),
                customTitle        = json.optString("customTitle",    "").trim()
                    .take(TileAppearanceHelper.MAX_CUSTOM_TITLE_LENGTH),
                customSubtitle     = json.optString("customSubtitle", "").trim()
                    .take(TileAppearanceHelper.MAX_CUSTOM_SUBTITLE_LENGTH),
                tileCornerRadiusDp = TileAppearanceHelper.sanitizeRadius(
                    json.optInt("tileRadius", TileAppearanceHelper.RADIUS_UNSET),
                    TileAppearanceHelper.TILE_RADIUS_MAX_DP
                ),
                iconCornerRadiusDp = TileAppearanceHelper.sanitizeRadius(
                    json.optInt("iconRadius", TileAppearanceHelper.RADIUS_UNSET),
                    TileAppearanceHelper.ICON_RADIUS_MAX_DP
                )
            )
        }
    }

    fun toJson(): JSONObject {
        return JSONObject().apply {
            put("ring",      ringColor)
            put("iconColor", iconColor)
            put("iconBg",    iconBgColor)
            put("tileBg",    tileBgColor)
            put("label",     labelColor)
            if (!showIcon)     put("showIcon", false)
            if (!showTitle)    put("showTitle", false)
            if (!showSubtitle) put("showSubtitle", false)
            if (customTitle.isNotBlank())    put("customTitle", customTitle.trim())
            if (customSubtitle.isNotBlank()) put("customSubtitle", customSubtitle.trim())
            if (tileCornerRadiusDp != TileAppearanceHelper.RADIUS_UNSET) {
                put("tileRadius", tileCornerRadiusDp)
            }
            if (iconCornerRadiusDp != TileAppearanceHelper.RADIUS_UNSET) {
                put("iconRadius", iconCornerRadiusDp)
            }
        }
    }
}

/**
 * Describes a custom icon configuration for a tile.
 * Passed from the color sheet to the activity on Done.
 */
data class TileIconConfig(
    val selectedIconRes: Int,
    val customIconPath: String?,
    val originalIconRes: Int
) {
    val hasCustomIcon: Boolean get() = customIconPath != null || selectedIconRes != originalIconRes
    val isBuiltinSelection: Boolean get() = selectedIconRes != originalIconRes && customIconPath == null
    val effectiveIconRes: Int get() = if (customIconPath != null) 0 else selectedIconRes
}
