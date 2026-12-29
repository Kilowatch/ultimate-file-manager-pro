package za.kilowatch.ultimatefilemanager.settings

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import za.kilowatch.ultimatefilemanager.R
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * Manages user "Favorites" saved across the application.
 */
object FavoritesManager {
    private const val PREFS_NAME = "ufm_favorites_prefs"
    private const val KEY_FAVORITES = "favorites_array"
    private const val KEY_BADGE_POLL_INTERVAL_MINUTES = "favorite_badge_poll_interval_minutes"
    private val favoritesLock = ReentrantLock()

    enum class FavoriteDestination {
        NONE,
        MAIN_MENU,
        DEVICE_HOME,
        BOTH
    }

    data class FavoriteItem(
        val id: String,
        val path: String,
        val label: String,
        val isFolder: Boolean,
        val isNetwork: Boolean,
        val shareId: String? = null,
        val isPinnedMobile: Boolean = false,
        val isPinnedTv: Boolean = false,
        val tvProgramUri: String? = null,
        val isStorageTileFavorite: Boolean = false,
        val showOnMainMenu: Boolean = false,
        val monitorNewFiles: Boolean = false,
        val backgroundNotify: Boolean = false
    ) {
        fun getDestination(isTv: Boolean): FavoriteDestination {
            val isPinned = if (isTv) isPinnedTv else isPinnedMobile
            return when {
                showOnMainMenu && isPinned -> FavoriteDestination.BOTH
                showOnMainMenu -> FavoriteDestination.MAIN_MENU
                isPinned -> FavoriteDestination.DEVICE_HOME
                else -> FavoriteDestination.NONE
            }
        }

        fun withDestination(destination: FavoriteDestination, isTv: Boolean): FavoriteItem {
            val wantMainMenu = destination == FavoriteDestination.MAIN_MENU || destination == FavoriteDestination.BOTH
            val wantDeviceHome = destination == FavoriteDestination.DEVICE_HOME || destination == FavoriteDestination.BOTH
            return copy(
                showOnMainMenu = wantMainMenu,
                isPinnedMobile = if (isTv) isPinnedMobile else wantDeviceHome,
                isPinnedTv = if (isTv) wantDeviceHome else isPinnedTv,
                tvProgramUri = if (isTv && !wantDeviceHome) null else tvProgramUri
            )
        }

        fun toJson(): JSONObject {
            val json = JSONObject()
            json.put("id", id)
            json.put("path", path)
            json.put("label", label)
            json.put("isFolder", isFolder)
            json.put("isNetwork", isNetwork)
            json.put("shareId", shareId)
            json.put("isPinnedMobile", isPinnedMobile)
            json.put("isPinnedTv", isPinnedTv)
            json.put("tvProgramUri", tvProgramUri)
            json.put("isStorageTileFavorite", isStorageTileFavorite)
            json.put("showOnMainMenu", showOnMainMenu)
            json.put("monitorNewFiles", monitorNewFiles)
            json.put("backgroundNotify", backgroundNotify)
            return json
        }

        companion object {
            fun resolveShowOnMainMenu(
                hasShowOnMainMenuKey: Boolean,
                explicitShowOnMainMenu: Boolean,
                isStorageTileFavorite: Boolean
            ): Boolean {
                // Backward compatibility: pre-upgrade favorites lacked showOnMainMenu and
                // always appeared on UFM's Main Menu (unless they were storage tile favorites).
                return if (hasShowOnMainMenuKey) explicitShowOnMainMenu else !isStorageTileFavorite
            }

            fun fromJson(json: JSONObject): FavoriteItem? {
                return try {
                    val isStorageTile = json.optBoolean("isStorageTileFavorite", false)
                    val showOnMainMenu = resolveShowOnMainMenu(
                        hasShowOnMainMenuKey = json.has("showOnMainMenu"),
                        explicitShowOnMainMenu = json.optBoolean("showOnMainMenu", false),
                        isStorageTileFavorite = isStorageTile
                    )
                    FavoriteItem(
                        id = json.getString("id"),
                        path = json.getString("path"),
                        label = json.getString("label"),
                        isFolder = json.getBoolean("isFolder"),
                        isNetwork = json.optBoolean("isNetwork", false),
                        shareId = if (json.has("shareId") && !json.isNull("shareId")) json.optString("shareId", null) else null,
                        isPinnedMobile = json.optBoolean("isPinnedMobile", false),
                        isPinnedTv = json.optBoolean("isPinnedTv", false),
                        tvProgramUri = if (json.has("tvProgramUri") && !json.isNull("tvProgramUri")) json.optString("tvProgramUri", null) else null,
                        isStorageTileFavorite = isStorageTile,
                        showOnMainMenu = showOnMainMenu,
                        monitorNewFiles = json.optBoolean("monitorNewFiles", false),
                        backgroundNotify = json.optBoolean("backgroundNotify", false)
                    )
                } catch (e: Exception) {
                    null
                }
            }
        }
    }

    private fun getPrefs(context: Context): SharedPreferences {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    fun getFavorites(context: Context): List<FavoriteItem> {
        val prefs = getPrefs(context)
        val jsonString = prefs.getString(KEY_FAVORITES, null) ?: return emptyList()
        val list = mutableListOf<FavoriteItem>()
        try {
            val array = JSONArray(jsonString)
            for (i in 0 until array.length()) {
                val item = FavoriteItem.fromJson(array.getJSONObject(i))
                if (item != null) {
                    list.add(item)
                }
            }
        } catch (e: Exception) {
            Log.e("FavoritesManager", "Failed to parse favorites JSON", e)
        }
        return list
    }

    fun addFavorite(context: Context, favorite: FavoriteItem): FavoriteItem {
        val persisted = favoritesLock.withLock {
            val currentFavorites = getFavorites(context).toMutableList()
            val existingIndex = currentFavorites.indexOfFirst { it.path == favorite.path }
            if (existingIndex != -1) {
                val existing = currentFavorites[existingIndex]
                val merged = favorite.copy(
                    id = existing.id,
                    isPinnedMobile = favorite.isPinnedMobile || existing.isPinnedMobile,
                    isPinnedTv = favorite.isPinnedTv || existing.isPinnedTv,
                    tvProgramUri = favorite.tvProgramUri ?: existing.tvProgramUri,
                    isStorageTileFavorite = favorite.isStorageTileFavorite || existing.isStorageTileFavorite,
                    showOnMainMenu = favorite.showOnMainMenu || existing.showOnMainMenu,
                    monitorNewFiles = favorite.monitorNewFiles || existing.monitorNewFiles,
                    backgroundNotify = favorite.backgroundNotify || existing.backgroundNotify
                )
                currentFavorites[existingIndex] = merged
                saveFavorites(context, currentFavorites)
                merged
            } else {
                currentFavorites.add(favorite)
                saveFavorites(context, currentFavorites)
                favorite
            }
        }
        notifyWidget(context)
        return persisted
    }

    fun updateItem(context: Context, updatedItem: FavoriteItem) {
        val updated = favoritesLock.withLock {
            val currentFavorites = getFavorites(context).toMutableList()
            val index = currentFavorites.indexOfFirst { it.id == updatedItem.id }
            if (index != -1) {
                currentFavorites[index] = updatedItem
                saveFavorites(context, currentFavorites)
                true
            } else {
                false
            }
        }
        if (updated) {
            notifyWidget(context)
        }
    }

    fun updateItemsBatch(context: Context, updatedItems: List<FavoriteItem>) {
        if (updatedItems.isEmpty()) return
        val byId = updatedItems.associateBy { it.id }
        val changed = favoritesLock.withLock {
            val currentFavorites = getFavorites(context).toMutableList()
            var anyModified = false
            for (i in currentFavorites.indices) {
                val replacement = byId[currentFavorites[i].id]
                if (replacement != null && replacement != currentFavorites[i]) {
                    currentFavorites[i] = replacement
                    anyModified = true
                }
            }
            if (anyModified) {
                saveFavorites(context, currentFavorites)
            }
            anyModified
        }
        if (changed) {
            notifyWidget(context)
        }
    }

    fun removeFavorite(context: Context, path: String) {
        val toRemove = favoritesLock.withLock {
            val currentFavorites = getFavorites(context).toMutableList()
            val matching = currentFavorites.filter { it.path == path }
            if (matching.isNotEmpty()) {
                currentFavorites.removeAll { it.path == path }
                saveFavorites(context, currentFavorites)
            }
            matching
        }
        if (toRemove.isNotEmpty()) {
            notifyWidget(context)
            // Trigger cleanup for pinned shortcuts / TV programs and badge state
            toRemove.forEach { item ->
                try {
                    za.kilowatch.ultimatefilemanager.shortcuts.FavoriteHomeScreenManager.onFavoriteRemoved(context, item)
                } catch (e: Throwable) {
                    Log.w("FavoritesManager", "Failed to clean home presence: ${e.message}")
                }
                try {
                    FavoriteBadgeManager.onFavoriteDisabledOrRemoved(context, item.id)
                } catch (e: Throwable) {
                    Log.w("FavoritesManager", "Failed to clean badge state: ${e.message}")
                }
            }
        }
    }

    fun clearAllFavorites(context: Context) {
        val existing = favoritesLock.withLock {
            val list = getFavorites(context)
            getPrefs(context).edit().remove(KEY_FAVORITES).apply()
            list
        }
        notifyWidget(context)
        existing.forEach { item ->
            try {
                za.kilowatch.ultimatefilemanager.shortcuts.FavoriteHomeScreenManager.onFavoriteRemoved(context, item)
            } catch (e: Throwable) {
                Log.w("FavoritesManager", "Failed to clean home presence on clearAll: ${e.message}")
            }
        }
        try {
            FavoriteBadgeManager.clearAllState(context)
        } catch (e: Throwable) {
            Log.w("FavoritesManager", "Failed to clear badge state on clearAll: ${e.message}")
        }
    }

    fun isFavorite(context: Context, path: String): Boolean {
        return getFavorites(context).any { it.path == path }
    }

    private fun saveFavorites(context: Context, favorites: List<FavoriteItem>) {
        val array = JSONArray()
        for (item in favorites) {
            array.put(item.toJson())
        }
        getPrefs(context).edit().putString(KEY_FAVORITES, array.toString()).apply()
    }

    fun getBadgePollIntervalMinutes(context: Context): Int {
        val raw = getPrefs(context).getInt(
            KEY_BADGE_POLL_INTERVAL_MINUTES,
            FavoriteBadgeDiffEngine.DEFAULT_POLL_INTERVAL_MINUTES
        )
        return FavoriteBadgeDiffEngine.coercePollIntervalMinutes(raw)
    }

    fun setBadgePollIntervalMinutes(context: Context, minutes: Int) {
        val coerced = FavoriteBadgeDiffEngine.coercePollIntervalMinutes(minutes)
        getPrefs(context).edit().putInt(KEY_BADGE_POLL_INTERVAL_MINUTES, coerced).apply()
        try {
            FavoriteBadgeWorker.syncSchedule(context)
        } catch (e: Throwable) {
            Log.w("FavoritesManager", "Failed to sync badge worker after interval update: ${e.message}")
        }
    }

    /**
     * Notifies all active Bookmark Launcher widgets to refresh their list.
     * This is a lightweight IPC call to AppWidgetManager — safe to call from any thread.
     * Is a no-op when no widget is currently placed on the home screen, so TV builds
     * (which have no BookmarkWidgetProvider registered) are completely unaffected.
     */
    fun notifyWidget(context: Context) {
        try {
            val manager = AppWidgetManager.getInstance(context)
            val provider = ComponentName(context, "za.kilowatch.ultimatefilemanager.widget.BookmarkWidgetProvider")
            val ids = manager.getAppWidgetIds(provider)
            if (ids.isNotEmpty()) {
                manager.notifyAppWidgetViewDataChanged(ids, R.id.widget_list_view)
            }
        } catch (e: Exception) {
            // Silently ignore — widget refresh is best-effort and must never crash the app
            Log.w("FavoritesManager", "Widget notify skipped: ${e.message}")
        }
    }

    fun getFavoriteProtocolLabel(
        context: Context,
        isNetwork: Boolean,
        shareId: String?,
        netShare: za.kilowatch.ultimatefilemanager.network.NetworkShare? = null
    ): String {
        if (!isNetwork) {
            return try {
                context.getString(R.string.fav_protocol_local)
            } catch (_: Exception) {
                "Local"
            }
        }
        val effShare = netShare ?: if (!shareId.isNullOrEmpty()) {
            if (shareId.startsWith("tv_")) null else {
                za.kilowatch.ultimatefilemanager.network.NetworkShareRepository.getInstance(context).getById(shareId)
                    ?: za.kilowatch.ultimatefilemanager.network.OnlineStorageRepository.getInstance(context).getById(shareId)?.toNetworkShare()
            }
        } else null

        if (shareId?.startsWith("tv_") == true || effShare?.type == za.kilowatch.ultimatefilemanager.network.ShareType.TV) {
            return "TV"
        }

        if (effShare != null) {
            return when (effShare.type) {
                za.kilowatch.ultimatefilemanager.network.ShareType.WEBDAV -> "WebDAV"
                za.kilowatch.ultimatefilemanager.network.ShareType.SMB -> "SMB"
                za.kilowatch.ultimatefilemanager.network.ShareType.NFS -> "NFS"
                za.kilowatch.ultimatefilemanager.network.ShareType.FTP -> "FTP"
                za.kilowatch.ultimatefilemanager.network.ShareType.SFTP -> "SFTP"
                za.kilowatch.ultimatefilemanager.network.ShareType.SCP -> "SCP"
                za.kilowatch.ultimatefilemanager.network.ShareType.TV -> "TV"
                za.kilowatch.ultimatefilemanager.network.ShareType.DLNA -> "DLNA"
                za.kilowatch.ultimatefilemanager.network.ShareType.ONEDRIVE -> "OneDrive"
                za.kilowatch.ultimatefilemanager.network.ShareType.GOOGLE_DRIVE -> "Google Drive"
                za.kilowatch.ultimatefilemanager.network.ShareType.DROPBOX -> "Dropbox"
                za.kilowatch.ultimatefilemanager.network.ShareType.AWS_S3 -> "Amazon S3"
                za.kilowatch.ultimatefilemanager.network.ShareType.IDRIVE_E2 -> "IDrive e2"
            }
        }
        return "Network"
    }

    fun getFavoriteProtocolLabel(context: Context, item: FavoriteItem): String {
        return getFavoriteProtocolLabel(context, item.isNetwork, item.shareId)
    }

    /**
     * Normalizes a file/folder path for SMB server-mode shares so both saving a favorite
     * and matching favorites in Sort & Filter produce identical canonical paths,
     * while stripping "." / ".." traversal segments and trailing slashes.
     */
    fun normalizeSmbServerFavoritePath(
        share: za.kilowatch.ultimatefilemanager.network.NetworkShare,
        currentPath: String,
        filePath: String
    ): String {
        val sanitize = { raw: String ->
            raw.split('/')
                .filter { it.isNotEmpty() && it != "." && it != ".." }
                .joinToString("/")
        }
        val cleanFile = sanitize(filePath)
        if (share.type != za.kilowatch.ultimatefilemanager.network.ShareType.SMB || !share.isServerMode) {
            return if (filePath.startsWith("/")) "/$cleanFile" else cleanFile
        }
        val shareName = sanitize(share.remotePath)
        if (shareName.isNotEmpty()) {
            val matchesExact = cleanFile.equals(shareName, ignoreCase = true)
            val hasPrefix = cleanFile.startsWith("$shareName/", ignoreCase = true)
            return when {
                matchesExact || hasPrefix -> "/$cleanFile"
                cleanFile.isEmpty() -> "/$shareName"
                else -> "/$shareName/$cleanFile"
            }
        }
        val cleanCur = sanitize(currentPath)
        if (cleanCur.isNotEmpty()) {
            val matchesCur = cleanFile.equals(cleanCur, ignoreCase = true) ||
                cleanFile.startsWith("$cleanCur/", ignoreCase = true)
            return when {
                matchesCur -> "/$cleanFile"
                cleanFile.isEmpty() -> "/$cleanCur"
                else -> "/$cleanCur/$cleanFile"
            }
        }
        return if (cleanFile.isEmpty()) "/" else "/$cleanFile"
    }

    /**
     * Validates that a local favorite path does not contain ".." traversal or point
     * inside app-private storage (dataDir / filesDir / shared_prefs / databases).
     */
    fun isSafeLocalFavoritePath(context: Context, path: String): Boolean {
        if (path.startsWith("content://") || path.startsWith("saf://")) return true
        return try {
            val canonical = java.io.File(path).canonicalPath
            val dataDirCanonical = context.applicationInfo?.dataDir?.let { java.io.File(it).canonicalPath }
            if (dataDirCanonical != null && (canonical == dataDirCanonical || canonical.startsWith(dataDirCanonical + java.io.File.separator))) {
                false
            } else {
                true
            }
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Resolves the real storage volume or network/cloud share label for a favorite item,
     * used as EXTRA_STORAGE_LABEL when launching a folder/file so breadcrumbs show e.g.
     * "Home / Internal Storage / Apps" instead of duplicating the favorite's name ("Home / Apps / Apps").
     */
    fun resolveStorageLabelForFavorite(
        context: Context,
        path: String,
        isNetwork: Boolean,
        shareId: String?,
        netShare: za.kilowatch.ultimatefilemanager.network.NetworkShare? = null
    ): String {
        if (isNetwork) {
            if (netShare != null) {
                return netShare.name.ifEmpty { netShare.host }
            }
            if (!shareId.isNullOrEmpty()) {
                if (shareId.startsWith("tv_")) {
                    val deviceId = shareId.removePrefix("tv_")
                    val paired = za.kilowatch.ultimatefilemanager.network.PairingManager.getInstance(context)
                        .getAllPairedDevices()
                        .firstOrNull { it.deviceId == deviceId }
                    if (paired != null) return paired.name
                } else {
                    val share = za.kilowatch.ultimatefilemanager.network.NetworkShareRepository.getInstance(context).getById(shareId)
                    if (share != null) return share.name.ifEmpty { share.host }
                    val online = za.kilowatch.ultimatefilemanager.network.OnlineStorageRepository.getInstance(context).getById(shareId)
                    if (online != null) return online.displayName
                }
            }
            return getFavoriteProtocolLabel(context, true, shareId, netShare)
        }

        val (sid, stype, _) = za.kilowatch.ultimatefilemanager.indexing.IndexingRepository.resolveStorageForPath(path)
        return when (stype) {
            "internal" -> try {
                context.getString(R.string.internal_storage)
            } catch (_: Exception) {
                "Internal Storage"
            }
            "saf" -> {
                val locId = sid.removePrefix("saf_")
                val loc = za.kilowatch.ultimatefilemanager.storage.SafLocationRepository.getLocations(context)
                    .firstOrNull { it.id == locId }
                loc?.displayName?.takeIf { it.isNotBlank() } ?: try {
                    context.getString(R.string.storage_sd_card)
                } catch (_: Exception) {
                    "SD Card"
                }
            }
            else -> try {
                context.getString(R.string.storage_sd_card)
            } catch (_: Exception) {
                "SD Card"
            }
        }
    }

    fun getFavoriteSubtitle(context: Context, item: FavoriteItem): String {
        return getFavoriteSubtitle(context, item.isNetwork, item.isFolder, item.shareId)
    }

    fun getFavoriteSubtitle(
        context: Context,
        isNetwork: Boolean,
        isFolder: Boolean,
        shareId: String?,
        netShare: za.kilowatch.ultimatefilemanager.network.NetworkShare? = null
    ): String {
        val proto = getFavoriteProtocolLabel(context, isNetwork, shareId, netShare)
        val type = if (isFolder) {
            try { context.getString(R.string.folder) } catch (_: Exception) { "Folder" }
        } else {
            try { context.getString(R.string.file) } catch (_: Exception) { "File" }
        }
        return try {
            context.getString(R.string.fav_protocol_type_format, proto, type)
        } catch (_: Exception) {
            "$proto • $type"
        }
    }
}
