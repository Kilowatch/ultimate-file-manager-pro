package za.kilowatch.ultimatefilemanager.tabs

import android.content.Context
import android.os.Environment
import android.os.storage.StorageManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import org.json.JSONArray
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.network.NetworkShareRepository
import za.kilowatch.ultimatefilemanager.storage.SafLocationRepository
import za.kilowatch.ultimatefilemanager.storage.SafTreeManager
import java.io.File
import java.util.concurrent.Executors

object TabSessionManager {

    private const val PREFS_NAME = "tabs_preferences"
    private const val KEY_TABS_JSON = "tabs_json"
    private const val KEY_ACTIVE_TAB_ID = "active_tab_id"

    // Dedicated single-thread writer so disk persistence is serialized and never runs on the main
    // thread. We use commit() (NOT apply()): apply() posts the write to android.app.QueuedWork, and
    // the framework then calls QueuedWork.waitToFinish() on the main thread during
    // Activity.onPause()/onStop(), blocking it for the full fsync() duration — on slow devices or
    // during concurrent disk I/O that flush can exceed 5 s, causing an ANR.
    // commit() is synchronous but never touches QueuedWork, so the main thread is never blocked.
    // See SecureTokenStore, FileTagsManager, and PlayerStateManager KDoc for the same rationale.
    private val ioWriter = Executors.newSingleThreadExecutor { r ->
        Thread(r, "ufm-tab-session-writer").apply { isDaemon = true }
    }

    fun saveSession(context: Context, tabs: List<TabModel>, activeTabId: String) {
        val appContext = context.applicationContext
        val jsonArray = JSONArray()
        for (tab in tabs) {
            jsonArray.put(tab.toJson())
        }
        val jsonString = jsonArray.toString()
        ioWriter.execute {
            try {
                appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putString(KEY_TABS_JSON, jsonString)
                    .putString(KEY_ACTIVE_TAB_ID, activeTabId)
                    .commit()
            } catch (e: Exception) {
                // Ignore write failures in background
            }
        }
    }

    fun loadSession(context: Context): Pair<List<TabModel>, String?> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val jsonStr = prefs.getString(KEY_TABS_JSON, null) ?: return Pair(emptyList(), null)
        val activeTabId = prefs.getString(KEY_ACTIVE_TAB_ID, null)

        val result = mutableListOf<TabModel>()
        return try {
            val array = JSONArray(jsonStr)
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                val tab = TabModel.fromJson(obj) ?: continue
                result.add(tab)
            }
            Pair(result, activeTabId)
        } catch (_: Exception) {
            Pair(emptyList(), null)
        }
    }

    fun hasSavedTabs(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val jsonStr = prefs.getString(KEY_TABS_JSON, null) ?: return false
        return try {
            val array = JSONArray(jsonStr)
            array.length() > 1
        } catch (_: Exception) {
            false
        }
    }

    fun clearSession(context: Context) {
        val appContext = context.applicationContext
        ioWriter.execute {
            clearSessionSync(appContext)
        }
    }

    fun clearSessionSync(context: Context) {
        try {
            context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .clear()
                .commit()
        } catch (_: Exception) { }
    }

    fun saveSessionSync(context: Context, tabs: List<TabModel>, activeTabId: String) {
        try {
            val array = JSONArray()
            tabs.forEach { array.put(it.toJson()) }
            context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_TABS_JSON, array.toString())
                .putString(KEY_ACTIVE_TAB_ID, activeTabId)
                .commit()
        } catch (_: Exception) { }
    }

    /**
     * Validates that the storage location for each tab is currently accessible/connected.
     * If a location is disconnected (e.g. unmounted SD card, unplugged USB, deleted share),
     * the tab is automatically closed and pruned from the session.
     *
     * Returns a Pair of:
     * - Valid active tabs list
     * - List of closed tab titles (for user notification)
     */
    fun validateAndPrune(context: Context, tabs: List<TabModel>): Pair<List<TabModel>, List<String>> {
        val validTabs = mutableListOf<TabModel>()
        val closedTabNames = mutableListOf<String>()

        val mountedPaths = mutableSetOf<String>()
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.N) {
            try {
                val storageManager = context.getSystemService(Context.STORAGE_SERVICE) as? StorageManager
                val mountedVolumes = storageManager?.storageVolumes ?: emptyList()
                for (vol in mountedVolumes) {
                    try {
                        val state = vol.state
                        if (state == Environment.MEDIA_MOUNTED || state == Environment.MEDIA_MOUNTED_READ_ONLY) {
                            val getPathMethod = vol.javaClass.getMethod("getPath")
                            val path = getPathMethod.invoke(vol) as? String
                            if (!path.isNullOrEmpty()) {
                                mountedPaths.add(path)
                            }
                        }
                    } catch (_: Throwable) {}
                }
            } catch (_: Throwable) {}
        }

        val networkRepo = NetworkShareRepository.getInstance(context)

        for (tab in tabs) {
            val isAvailable = when (tab.storageType) {
                StorageType.LOCAL -> {
                    val isRootTab = tab.rootPath == "/" ||
                        za.kilowatch.ultimatefilemanager.storage.RootShellWrapper.isRootPath(tab.rootPath)
                    if (isRootTab) {
                        za.kilowatch.ultimatefilemanager.settings.RootPreferenceManager.isRootEnabled(context)
                    } else {
                        val root = File(tab.rootPath)
                        if (tab.rootPath.startsWith("/storage/emulated") || tab.rootPath.startsWith("/sdcard")) {
                            root.exists() && root.canRead()
                        } else if (mountedPaths.isNotEmpty() && mountedPaths.any { tab.rootPath.startsWith(it) }) {
                            root.exists()
                        } else {
                            root.exists() && root.canRead()
                        }
                    }
                }
                StorageType.SAF -> {
                    if (SafTreeManager.isSafPath(tab.rootPath)) {
                        val locId = tab.rootPath.removePrefix("saf://").substringBefore('/')
                        val loc = SafLocationRepository.getLocationById(context, locId)
                        loc != null && SafTreeManager.hasTreePermissionForPath(context, tab.rootPath)
                    } else {
                        val root = File(tab.rootPath)
                        (root.exists() && root.canRead()) || (mountedPaths.isNotEmpty() && mountedPaths.any { tab.rootPath.startsWith(it) })
                    }
                }
                StorageType.NETWORK, StorageType.CLOUD -> {
                    if (tab.shareId.isNullOrEmpty()) {
                        false
                    } else {
                        networkRepo.getById(tab.shareId) != null ||
                        za.kilowatch.ultimatefilemanager.network.OnlineStorageRepository.getInstance(context).getById(tab.shareId) != null ||
                        za.kilowatch.ultimatefilemanager.network.PairingManager.getInstance(context).getPairedDevice(tab.shareId) != null
                    }
                }
            }

            if (isAvailable) {
                // Also verify that currentPath exists and is accessible, otherwise fallback to rootPath
                if (tab.storageType == StorageType.LOCAL || tab.storageType == StorageType.SAF) {
                    val isCurAccessible = za.kilowatch.ultimatefilemanager.storage.LastLocationManager.isPathAccessible(context, tab.currentPath, false)
                    if (!isCurAccessible) {
                        tab.currentPath = tab.rootPath
                    }
                }
                if (tab.storageType == StorageType.LOCAL) {
                    val normRoot = tab.rootPath.trimEnd('/')
                    val normCurrent = tab.currentPath.trimEnd('/')
                    val isInternalRoot = TabModel.isInternalStorageRootPath(normRoot)
                    if (isInternalRoot && (tab.storageLabel.isBlank() || tab.storageLabel == "0")) {
                        tab.storageLabel = context.getString(R.string.storage_internal)
                    }
                    if (!tab.isCustomName && isInternalRoot) {
                        val resolvedRoot = tab.storageLabel.ifBlank { context.getString(R.string.storage_internal) }
                        if (normCurrent == normRoot || TabModel.isInternalStorageRootPath(normCurrent)) {
                            tab.title = resolvedRoot
                        } else if (tab.title == "0" || tab.title.isBlank()) {
                            tab.title = normCurrent.substringAfterLast('/').ifEmpty { resolvedRoot }
                        }
                    }
                }
                validTabs.add(tab)
            } else {
                closedTabNames.add(tab.title)
            }
        }

        if (validTabs.isEmpty()) {
            validTabs.add(createDefaultTab(context))
        }

        return Pair(validTabs, closedTabNames)
    }

    /**
     * Checks whether any TV-backed tabs in [tabs] are reachable within [timeoutMs].
     * Unreachable or manually-disconnected TV tabs are pruned and their titles returned.
     * Does NOT insert a default tab if all tabs are pruned, allowing callers to fall back to Main Menu.
     */
    suspend fun pruneUnreachableTvTabs(
        context: Context,
        tabs: List<TabModel>,
        timeoutMs: Long = 2000L
    ): Pair<List<TabModel>, List<String>> = coroutineScope {
        val pairingManager = za.kilowatch.ultimatefilemanager.network.PairingManager.getInstance(context)
        val uniqueTvIds = tabs.mapNotNull { tab ->
            if ((tab.storageType == StorageType.NETWORK || tab.storageType == StorageType.CLOUD) && !tab.shareId.isNullOrEmpty()) {
                pairingManager.getPairedDevice(tab.shareId)?.deviceId
            } else null
        }.distinct()

        val tvReachabilityDeferred = uniqueTvIds.associateWith { deviceId ->
            async(Dispatchers.IO) {
                val device = pairingManager.getPairedDevice(deviceId) ?: return@async false
                if (device.manuallyDisconnected) {
                    false
                } else {
                    val (online, updated) = pairingManager.pingOrRediscoverDevice(device, timeoutMs)
                    if (updated.isConnected != online) {
                        pairingManager.updateConnectionStatus(updated.deviceId, online)
                    }
                    online
                }
            }
        }
        val tvReachabilityCache = tvReachabilityDeferred.mapValues { it.value.await() }

        val remaining = mutableListOf<TabModel>()
        val prunedNames = mutableListOf<String>()
        for (tab in tabs) {
            val device = if ((tab.storageType == StorageType.NETWORK || tab.storageType == StorageType.CLOUD) && !tab.shareId.isNullOrEmpty()) {
                pairingManager.getPairedDevice(tab.shareId)
            } else {
                null
            }
            if (device == null || tvReachabilityCache[device.deviceId] == true) {
                remaining.add(tab)
            } else {
                prunedNames.add(tab.title)
            }
        }
        Pair(remaining, prunedNames)
    }

    fun createDefaultTab(context: Context): TabModel {
        val internalPath = Environment.getExternalStorageDirectory().absolutePath
        val label = try {
            context.getString(R.string.storage_internal)
        } catch (_: Exception) {
            "Internal Storage"
        }
        return TabModel(
            title = label,
            isCustomName = false,
            storageType = StorageType.LOCAL,
            rootPath = internalPath,
            currentPath = internalPath,
            storageLabel = label
        )
    }
}
