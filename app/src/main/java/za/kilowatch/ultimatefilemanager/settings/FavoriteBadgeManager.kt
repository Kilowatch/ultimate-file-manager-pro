package za.kilowatch.ultimatefilemanager.settings

import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import za.kilowatch.ultimatefilemanager.storage.SafTreeManager
import java.io.File
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * Coordinates Favorite Folder Notification Badges (Issue #107):
 * - Device-local snapshot and unseen-count persistence (`ufm_favorite_badge_state`)
 * - Serialized, thread-safe direct-child scanning for local and SAF folders
 * - Automatic and manual clearing ("Mark as seen")
 * - Batched synchronization across Main Menu, Custom Tiles, Favorites widget, pinned shortcuts, and notifications
 */
object FavoriteBadgeManager {

    private const val TAG = "FavoriteBadgeManager"
    private const val STATE_PREFS_NAME = "ufm_favorite_badge_state"
    private const val KEY_PREFIX = "state_"
    private const val KEY_LAST_SCAN_AT_MS = "last_scan_at_ms"

    enum class FolderAccessStatus { OK, MISSING_OR_UNMOUNTED, SAF_REVOKED }

    data class FolderDiagnosticInfo(
        val favoriteId: String,
        val label: String,
        val path: String,
        val status: FolderAccessStatus,
        val unseenCount: Int
    )

    fun interface BadgeChangeListener {
        fun onBadgeCountsChanged(counts: Map<String, Int>)
    }

    private val stateLock = ReentrantLock()
    private val refreshLock = ReentrantLock()
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val listeners = CopyOnWriteArraySet<BadgeChangeListener>()
    private val mainHandler = Handler(Looper.getMainLooper())

    private data class StoredFolderState(
        val seenNames: Set<String>?,
        val unseenCount: Int,
        val lastNotifiedCount: Int,
        val safRevoked: Boolean,
        val lastOutcome: FolderAccessStatus = FolderAccessStatus.OK
    )

    private data class FolderListing(
        val outcome: FolderAccessStatus,
        val directChildFileNames: Set<String> = emptySet()
    )

    fun addBadgeChangeListener(listener: BadgeChangeListener) {
        listeners.add(listener)
    }

    fun removeBadgeChangeListener(listener: BadgeChangeListener) {
        listeners.remove(listener)
    }

    private fun notifyListeners(context: Context) {
        if (listeners.isEmpty()) return
        val snapshot = getAllUnseenCounts(context)
        mainHandler.post {
            for (listener in listeners) {
                try {
                    listener.onBadgeCountsChanged(snapshot)
                } catch (e: Throwable) {
                    Log.w(TAG, "Badge listener callback failed: ${e.message}")
                }
            }
        }
    }

    fun getLastScanAt(context: Context): Long = stateLock.withLock {
        getStatePrefs(context).getLong(KEY_LAST_SCAN_AT_MS, 0L)
    }

    /**
     * Evaluates live readability for every monitored favorite folder.
     * Must be called off the main thread.
     */
    fun getFolderDiagnostics(context: Context): List<FolderDiagnosticInfo> {
        val appCtx = context.applicationContext
        val favorites = FavoritesManager.getFavorites(appCtx).filter { fav ->
            fav.monitorNewFiles &&
                FavoriteBadgeDiffEngine.isEligible(fav.isFolder, fav.isNetwork, fav.isStorageTileFavorite)
        }
        val counts = getAllUnseenCounts(appCtx)
        return favorites.map { fav ->
            val listing = listDirectChildFiles(appCtx, fav.path)
            FolderDiagnosticInfo(
                favoriteId = fav.id,
                label = fav.label.ifBlank { fav.path },
                path = fav.path,
                status = listing.outcome,
                unseenCount = counts[fav.id] ?: 0
            )
        }
    }

    private fun getStatePrefs(context: Context): SharedPreferences {
        return context.applicationContext.getSharedPreferences(STATE_PREFS_NAME, Context.MODE_PRIVATE)
    }

    private fun loadStateLocked(context: Context, favoriteId: String): StoredFolderState? {
        val raw = getStatePrefs(context).getString(KEY_PREFIX + favoriteId, null) ?: return null
        return try {
            val json = JSONObject(raw)
            val seen = if (json.has("seen") && !json.isNull("seen")) {
                val arr = json.getJSONArray("seen")
                val set = LinkedHashSet<String>(arr.length())
                for (i in 0 until arr.length()) {
                    set.add(arr.getString(i))
                }
                set
            } else {
                null
            }
            val outcomeName = json.optString("lastOutcome", "")
            val parsedOutcome = try {
                if (outcomeName.isNotEmpty()) FolderAccessStatus.valueOf(outcomeName)
                else if (json.optBoolean("safRevoked", false)) FolderAccessStatus.SAF_REVOKED
                else FolderAccessStatus.OK
            } catch (_: Exception) {
                FolderAccessStatus.OK
            }
            StoredFolderState(
                seenNames = seen,
                unseenCount = json.optInt("unseenCount", 0).coerceAtLeast(0),
                lastNotifiedCount = json.optInt("lastNotifiedCount", 0).coerceAtLeast(0),
                safRevoked = json.optBoolean("safRevoked", false),
                lastOutcome = parsedOutcome
            )
        } catch (e: Exception) {
            Log.w(TAG, "Corrupt badge state for $favoriteId, resetting: ${e.message}")
            null
        }
    }

    private fun saveStateLocked(context: Context, favoriteId: String, state: StoredFolderState) {
        val json = JSONObject()
        if (state.seenNames != null) {
            val arr = JSONArray()
            for (name in FavoriteBadgeDiffEngine.capSnapshot(state.seenNames)) {
                arr.put(name)
            }
            json.put("seen", arr)
        }
        json.put("unseenCount", state.unseenCount.coerceAtLeast(0))
        json.put("lastNotifiedCount", state.lastNotifiedCount.coerceAtLeast(0))
        json.put("safRevoked", state.safRevoked)
        json.put("lastOutcome", state.lastOutcome.name)
        json.put("updatedAt", System.currentTimeMillis())
        getStatePrefs(context).edit().putString(KEY_PREFIX + favoriteId, json.toString()).apply()
    }

    fun getUnseenCount(context: Context, favoriteId: String): Int = stateLock.withLock {
        loadStateLocked(context, favoriteId)?.unseenCount ?: 0
    }

    fun getAllUnseenCounts(context: Context): Map<String, Int> = stateLock.withLock {
        val prefs = getStatePrefs(context)
        val result = HashMap<String, Int>()
        for ((key, value) in prefs.all) {
            if (!key.startsWith(KEY_PREFIX) || value !is String) continue
            val favId = key.removePrefix(KEY_PREFIX)
            try {
                val count = JSONObject(value).optInt("unseenCount", 0)
                if (count > 0) result[favId] = count
            } catch (_: Exception) {
            }
        }
        result
    }

    fun isSafPermissionRevoked(context: Context, favoriteId: String): Boolean = stateLock.withLock {
        loadStateLocked(context, favoriteId)?.safRevoked ?: false
    }

    /**
     * Establishes the folder's current direct-child files as the baseline ("seen") state
     * so pre-existing files do not trigger a false badge when monitoring is first enabled.
     */
    fun establishBaselineAsync(context: Context, favorite: FavoritesManager.FavoriteItem) {
        val appCtx = context.applicationContext
        ioScope.launch {
            establishBaseline(appCtx, favorite)
        }
    }

    fun establishBaseline(context: Context, favorite: FavoritesManager.FavoriteItem) {
        if (!FavoriteBadgeDiffEngine.isEligible(favorite.isFolder, favorite.isNetwork, favorite.isStorageTileFavorite)) {
            return
        }
        val appCtx = context.applicationContext
        val listing = listDirectChildFiles(appCtx, favorite.path)
        stateLock.withLock {
            // Re-verify favorite is still present & monitoring enabled (guards against rapid ON->OFF race)
            val currentFav = FavoritesManager.getFavorites(appCtx).firstOrNull { it.id == favorite.id }
            if (currentFav == null || !currentFav.monitorNewFiles) return@withLock

            // Do not clobber an existing valid baseline or active unseen count if a scan already ran
            val existing = loadStateLocked(appCtx, favorite.id)
            if (existing?.seenNames != null) return@withLock

            when (listing.outcome) {
                FolderAccessStatus.OK -> saveStateLocked(
                    appCtx,
                    favorite.id,
                    StoredFolderState(
                        seenNames = listing.directChildFileNames,
                        unseenCount = 0,
                        lastNotifiedCount = 0,
                        safRevoked = false,
                        lastOutcome = FolderAccessStatus.OK
                    )
                )
                FolderAccessStatus.SAF_REVOKED -> saveStateLocked(
                    appCtx,
                    favorite.id,
                    StoredFolderState(
                        seenNames = null,
                        unseenCount = 0,
                        lastNotifiedCount = 0,
                        safRevoked = true,
                        lastOutcome = FolderAccessStatus.SAF_REVOKED
                    )
                )
                FolderAccessStatus.MISSING_OR_UNMOUNTED -> saveStateLocked(
                    appCtx,
                    favorite.id,
                    StoredFolderState(
                        seenNames = null,
                        unseenCount = 0,
                        lastNotifiedCount = 0,
                        safRevoked = false,
                        lastOutcome = FolderAccessStatus.MISSING_OR_UNMOUNTED
                    )
                )
            }
        }
    }

    /**
     * Scans all eligible monitored favorite folders, updates stored unseen counts,
     * batches pinned shortcut/poster updates when counts change, refreshes the widget,
     * and optionally posts grouped Android status-bar notifications.
     *
     * Must be called off the main thread.
     */
    fun refreshAllMonitoredFolders(
        context: Context,
        postNotifications: Boolean = false
    ): Map<String, Int> = refreshLock.withLock {
        val appCtx = context.applicationContext
        val favorites = FavoritesManager.getFavorites(appCtx)
        val updatedCounts = HashMap<String, Int>()
        val changedShortcuts = mutableListOf<Pair<FavoritesManager.FavoriteItem, Int>>()
        val pendingNotifications = mutableListOf<Pair<FavoritesManager.FavoriteItem, Int>>()
        val pendingCancelIds = mutableListOf<String>()
        var anyChanged = false

        for (fav in favorites) {
            if (!fav.monitorNewFiles) continue
            if (!FavoriteBadgeDiffEngine.isEligible(fav.isFolder, fav.isNetwork, fav.isStorageTileFavorite)) continue

            // Perform disk/SAF I/O outside stateLock to avoid blocking UI state reads
            val listing = listDirectChildFiles(appCtx, fav.path)

            stateLock.withLock {
                // Re-verify favorite was not disabled/removed while I/O was in flight
                val liveFav = FavoritesManager.getFavorites(appCtx).firstOrNull { it.id == fav.id }
                if (liveFav == null || !liveFav.monitorNewFiles) return@withLock

                val previous = loadStateLocked(appCtx, fav.id)
                val prevCount = previous?.unseenCount ?: 0

                when (listing.outcome) {
                    FolderAccessStatus.OK -> {
                        val diff = FavoriteBadgeDiffEngine.computeDiff(
                            seenNames = previous?.seenNames,
                            currentFileNames = listing.directChildFileNames
                        )
                        val newCount = diff.unseenCount
                        var lastNotified = previous?.lastNotifiedCount ?: 0
                        if (newCount == 0) {
                            lastNotified = 0
                            if (prevCount > 0) {
                                pendingCancelIds.add(fav.id)
                            }
                        } else if (postNotifications && liveFav.backgroundNotify && newCount > lastNotified) {
                            pendingNotifications.add(liveFav to newCount)
                        } else if (newCount < lastNotified) {
                            lastNotified = newCount
                        }

                        val stateChanged = previous == null ||
                            diff.wasInitialBaseline ||
                            newCount != prevCount ||
                            lastNotified != previous.lastNotifiedCount ||
                            previous.safRevoked ||
                            previous.lastOutcome != FolderAccessStatus.OK

                        if (stateChanged) {
                            saveStateLocked(
                                appCtx,
                                fav.id,
                                StoredFolderState(
                                    seenNames = diff.updatedSeenNames,
                                    unseenCount = newCount,
                                    lastNotifiedCount = lastNotified,
                                    safRevoked = false,
                                    lastOutcome = FolderAccessStatus.OK
                                )
                            )
                        }

                        if (newCount != prevCount) {
                            anyChanged = true
                            changedShortcuts.add(liveFav to newCount)
                        }

                        if (newCount > 0) {
                            updatedCounts[fav.id] = newCount
                        }
                    }

                    FolderAccessStatus.SAF_REVOKED -> {
                        if (previous == null || !previous.safRevoked || prevCount != 0 || previous.lastOutcome != FolderAccessStatus.SAF_REVOKED) {
                            saveStateLocked(
                                appCtx,
                                fav.id,
                                StoredFolderState(
                                    seenNames = previous?.seenNames,
                                    unseenCount = 0,
                                    lastNotifiedCount = 0,
                                    safRevoked = true,
                                    lastOutcome = FolderAccessStatus.SAF_REVOKED
                                )
                            )
                            if (prevCount > 0) {
                                anyChanged = true
                                pendingCancelIds.add(fav.id)
                                changedShortcuts.add(liveFav to 0)
                            }
                        }
                    }

                    FolderAccessStatus.MISSING_OR_UNMOUNTED -> {
                        if (previous == null || prevCount > 0 || previous.lastOutcome != FolderAccessStatus.MISSING_OR_UNMOUNTED) {
                            saveStateLocked(
                                appCtx,
                                fav.id,
                                StoredFolderState(
                                    seenNames = previous?.seenNames,
                                    unseenCount = 0,
                                    lastNotifiedCount = 0,
                                    safRevoked = false,
                                    lastOutcome = FolderAccessStatus.MISSING_OR_UNMOUNTED
                                )
                            )
                            if (prevCount > 0) {
                                anyChanged = true
                                pendingCancelIds.add(fav.id)
                                changedShortcuts.add(liveFav to 0)
                            }
                        }
                    }
                }
            }
        }

        // Persist global scan timestamp
        stateLock.withLock {
            getStatePrefs(appCtx).edit().putLong(KEY_LAST_SCAN_AT_MS, System.currentTimeMillis()).apply()
        }

        // Perform notification IPC outside stateLock and advance lastNotifiedCount only if actually posted
        for (cancelId in pendingCancelIds) {
            FavoriteBadgeNotifier.cancelNotification(appCtx, cancelId)
        }
        var anyNotified = false
        for ((liveFav, count) in pendingNotifications) {
            val posted = FavoriteBadgeNotifier.notifyNewFiles(appCtx, liveFav, count, postSummary = false)
            if (posted) {
                anyNotified = true
                stateLock.withLock {
                    val cur = loadStateLocked(appCtx, liveFav.id)
                    if (cur != null && cur.unseenCount >= count && cur.lastNotifiedCount < count) {
                        saveStateLocked(appCtx, liveFav.id, cur.copy(lastNotifiedCount = count))
                    }
                }
            }
        }
        if (anyNotified) {
            FavoriteBadgeNotifier.postSummaryNotification(appCtx)
        }
        if (changedShortcuts.isNotEmpty()) {
            syncHomeSurfacesBatch(appCtx, changedShortcuts)
        }
        if (anyChanged) {
            FavoritesManager.notifyWidget(appCtx)
            notifyListeners(appCtx)
        }
        updatedCounts
    }

    /**
     * Marks a single favorite folder as seen (baseline = current files, unseenCount = 0),
     * cancels its notification, and refreshes widget and pinned shortcut icons.
     */
    fun markFavoriteSeen(context: Context, favoriteId: String) {
        val appCtx = context.applicationContext
        val fav = FavoritesManager.getFavorites(appCtx).firstOrNull { it.id == favoriteId }
        if (fav == null) {
            onFavoriteDisabledOrRemoved(appCtx, favoriteId)
            return
        }
        val listing = listDirectChildFiles(appCtx, fav.path)
        var cleared = false
        stateLock.withLock {
            val prev = loadStateLocked(appCtx, fav.id)
            val prevCount = prev?.unseenCount ?: 0
            // Preserve null when unmounted with no prior state so remount establishes a clean baseline
            val seenSnapshot = if (listing.outcome == FolderAccessStatus.OK) {
                listing.directChildFileNames
            } else {
                prev?.seenNames
            }
            saveStateLocked(
                appCtx,
                fav.id,
                StoredFolderState(
                    seenNames = seenSnapshot,
                    unseenCount = 0,
                    lastNotifiedCount = 0,
                    safRevoked = listing.outcome == FolderAccessStatus.SAF_REVOKED,
                    lastOutcome = listing.outcome
                )
            )
            cleared = prevCount > 0
        }
        FavoriteBadgeNotifier.cancelNotification(appCtx, fav.id)
        if (cleared) {
            syncHomeSurfacesBatch(appCtx, listOf(fav to 0))
            FavoritesManager.notifyWidget(appCtx)
            notifyListeners(appCtx)
        }
    }

    fun markFavoriteSeenAsync(context: Context, favoriteId: String, onComplete: (() -> Unit)? = null) {
        val appCtx = context.applicationContext
        ioScope.launch {
            markFavoriteSeen(appCtx, favoriteId)
            onComplete?.invoke()
        }
    }

    /**
     * Marks all monitored favorites matching [folderPath] as seen (handles duplicate favorites
     * pointing to the same folder). Called whenever a user opens or exits a folder in any browser.
     */
    fun markFolderSeenByPath(context: Context, folderPath: String) {
        val appCtx = context.applicationContext
        val normalizedTarget = FavoriteBadgeDiffEngine.normalizePath(folderPath)
        if (normalizedTarget.isEmpty()) return

        val matching = FavoritesManager.getFavorites(appCtx).filter { fav ->
            fav.monitorNewFiles &&
                FavoriteBadgeDiffEngine.isEligible(fav.isFolder, fav.isNetwork, fav.isStorageTileFavorite) &&
                FavoriteBadgeDiffEngine.normalizePath(fav.path) == normalizedTarget
        }
        if (matching.isEmpty()) return

        val listing = listDirectChildFiles(appCtx, folderPath)
        val clearedShortcuts = mutableListOf<Pair<FavoritesManager.FavoriteItem, Int>>()
        val cancelIds = mutableListOf<String>()
        stateLock.withLock {
            for (fav in matching) {
                val prev = loadStateLocked(appCtx, fav.id)
                val prevCount = prev?.unseenCount ?: 0
                val seenSnapshot = if (listing.outcome == FolderAccessStatus.OK) {
                    listing.directChildFileNames
                } else {
                    prev?.seenNames
                }
                saveStateLocked(
                    appCtx,
                    fav.id,
                    StoredFolderState(
                        seenNames = seenSnapshot,
                        unseenCount = 0,
                        lastNotifiedCount = 0,
                        safRevoked = listing.outcome == FolderAccessStatus.SAF_REVOKED,
                        lastOutcome = listing.outcome
                    )
                )
                cancelIds.add(fav.id)
                if (prevCount > 0) {
                    clearedShortcuts.add(fav to 0)
                }
            }
        }
        for (cancelId in cancelIds) {
            FavoriteBadgeNotifier.cancelNotification(appCtx, cancelId)
        }
        if (clearedShortcuts.isNotEmpty()) {
            syncHomeSurfacesBatch(appCtx, clearedShortcuts)
            FavoritesManager.notifyWidget(appCtx)
            notifyListeners(appCtx)
        }
    }

    fun markFolderSeenByPathAsync(context: Context, folderPath: String) {
        val appCtx = context.applicationContext
        ioScope.launch {
            markFolderSeenByPath(appCtx, folderPath)
        }
    }

    /**
     * Cleans up stored state, active notifications, and pinned shortcut badge when a favorite
     * is removed or its monitoring toggle is turned off. Dispatches heavy IPC off the main thread.
     */
    fun onFavoriteDisabledOrRemoved(context: Context, favoriteId: String) {
        val appCtx = context.applicationContext
        val hadCount = stateLock.withLock {
            val prevCount = loadStateLocked(appCtx, favoriteId)?.unseenCount ?: 0
            getStatePrefs(appCtx).edit().remove(KEY_PREFIX + favoriteId).apply()
            prevCount > 0
        }
        ioScope.launch {
            FavoriteBadgeNotifier.cancelNotification(appCtx, favoriteId)
            val fav = FavoritesManager.getFavorites(appCtx).firstOrNull { it.id == favoriteId }
            if (fav != null && hadCount) {
                syncHomeSurfacesBatch(appCtx, listOf(fav to 0))
            }
            if (hadCount) {
                FavoritesManager.notifyWidget(appCtx)
                notifyListeners(appCtx)
            }
            try {
                FavoriteBadgeWorker.syncSchedule(appCtx)
            } catch (e: Exception) {
                Log.w(TAG, "Failed to sync badge worker schedule: ${e.message}")
            }
        }
    }

    /**
     * Clears all device-local badge state and notifications (used on Clear All Favorites
     * and after restoring Settings Backup from another device).
     */
    fun clearAllState(context: Context) {
        val appCtx = context.applicationContext
        stateLock.withLock {
            getStatePrefs(appCtx).edit().clear().apply()
        }
        ioScope.launch {
            FavoriteBadgeNotifier.cancelAll(appCtx)
            FavoritesManager.notifyWidget(appCtx)
            notifyListeners(appCtx)
            try {
                FavoriteBadgeWorker.syncSchedule(appCtx)
            } catch (e: Exception) {
                Log.w(TAG, "Failed to sync badge worker schedule on clearAll: ${e.message}")
            }
        }
    }

    private fun syncHomeSurfacesBatch(
        context: Context,
        updates: List<Pair<FavoritesManager.FavoriteItem, Int>>
    ) {
        try {
            za.kilowatch.ultimatefilemanager.shortcuts.FavoriteHomeScreenManager
                .updatePinnedShortcutBadges(context, updates)
        } catch (e: Throwable) {
            Log.w(TAG, "Shortcut badge batch sync skipped: ${e.message}")
        }
    }

    private fun listDirectChildFiles(context: Context, path: String): FolderListing {
        val showHidden = try {
            HiddenFilesManager.isShowHiddenFilesEnabled
        } catch (_: Throwable) {
            false
        }

        val isSaf = try {
            SafTreeManager.isSaf(context, path)
        } catch (_: Throwable) {
            false
        }

        if (isSaf) {
            return listDirectChildSafFiles(context, path, showHidden)
        }

        // Security guard: never scan app-private directories injected via tampered backups
        if (!FavoritesManager.isSafeLocalFavoritePath(context, path)) {
            return FolderListing(FolderAccessStatus.MISSING_OR_UNMOUNTED)
        }

        return try {
            val dir = File(path)
            if (!dir.exists() || !dir.isDirectory || !dir.canRead()) {
                FolderListing(FolderAccessStatus.MISSING_OR_UNMOUNTED)
            } else {
                val children = dir.listFiles() ?: return FolderListing(FolderAccessStatus.MISSING_OR_UNMOUNTED)
                val names = LinkedHashSet<String>()
                for (child in children) {
                    if (child.isDirectory) continue
                    val name = child.name
                    if (FavoriteBadgeDiffEngine.isTempFileName(name)) continue
                    if (!showHidden && HiddenFilesManager.isJunkOrHidden(name)) continue
                    names.add(name)
                }
                FolderListing(FolderAccessStatus.OK, names)
            }
        } catch (e: SecurityException) {
            Log.w(TAG, "Permission error listing local folder $path: ${e.message}")
            FolderListing(FolderAccessStatus.MISSING_OR_UNMOUNTED)
        } catch (e: Exception) {
            Log.w(TAG, "Error listing local folder $path: ${e.message}")
            FolderListing(FolderAccessStatus.MISSING_OR_UNMOUNTED)
        }
    }

    private fun listDirectChildSafFiles(
        context: Context,
        path: String,
        showHidden: Boolean
    ): FolderListing {
        return try {
            val treeUri = SafTreeManager.getTreeUriForPath(context, path)
                ?: return FolderListing(FolderAccessStatus.SAF_REVOKED)
            val hasPersistedRead = context.contentResolver.persistedUriPermissions.any {
                it.uri == treeUri && it.isReadPermission
            }
            if (!hasPersistedRead) {
                return FolderListing(FolderAccessStatus.SAF_REVOKED)
            }
            val files = SafTreeManager.listFiles(context, path)
            val names = LinkedHashSet<String>()
            for (child in files) {
                if (child.isDirectory) continue
                val name = child.name
                if (FavoriteBadgeDiffEngine.isTempFileName(name)) continue
                if (!showHidden && HiddenFilesManager.isJunkOrHidden(name)) continue
                names.add(name)
            }
            FolderListing(FolderAccessStatus.OK, names)
        } catch (e: SecurityException) {
            Log.w(TAG, "SAF permission revoked for $path: ${e.message}")
            FolderListing(FolderAccessStatus.SAF_REVOKED)
        } catch (e: Exception) {
            Log.w(TAG, "Error listing SAF folder $path: ${e.message}")
            FolderListing(FolderAccessStatus.MISSING_OR_UNMOUNTED)
        }
    }
}
