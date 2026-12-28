package za.kilowatch.ultimatefilemanager.storage

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.os.Environment
import android.os.storage.StorageManager
import za.kilowatch.ultimatefilemanager.UfmApplication
import za.kilowatch.ultimatefilemanager.network.NetworkBrowserActivity
import za.kilowatch.ultimatefilemanager.network.NetworkShareRepository
import za.kilowatch.ultimatefilemanager.network.OnlineStorageRepository
import za.kilowatch.ultimatefilemanager.network.PairingManager
import za.kilowatch.ultimatefilemanager.tabs.TabSessionManager
import za.kilowatch.ultimatefilemanager.tabs.TabbedBrowserActivity
import java.io.File
import java.util.concurrent.Executors

/**
 * Manages the persistence and resolution of the user's last-opened browsing location on mobile.
 *
 * When the app is force closed or backgrounded, the active container and folder path are saved.
 * Upon cold start, [resolveStartIntent] verifies that the target storage location is still accessible.
 * If the storage volume is unavailable (e.g., unplugged USB drive, unmounted SD card, revoked SAF
 * tree permission, deleted network share), it automatically redirects to [StorageBrowserActivity].
 */
object LastLocationManager {

    private const val PREFS_NAME = "last_location_prefs"

    const val EXTRA_STORAGE_UNAVAILABLE_REDIRECT = "extra_storage_unavailable_redirect"
    const val EXTRA_TV_UNREACHABLE_REDIRECT = "extra_tv_unreachable_redirect"
    const val EXTRA_RESET_UNREACHABLE_TV_PANE2 = "extra_reset_unreachable_tv_pane2"
    const val EXTRA_FROM_FAVORITE_SHORTCUT = "extra_from_favorite_shortcut"
    private const val LEGACY_EXTRA_FAV_ID = "favId"

    /**
     * Returns true when [intent] originated from an external Favorite shortcut
     * (Mobile home screen pinned shortcut or Android TV preview channel card),
     * including legacy pinned shortcuts that only carry the `"favId"` extra.
     */
    fun isFromFavoriteShortcut(intent: Intent?): Boolean {
        if (intent == null) return false
        return intent.getBooleanExtra(EXTRA_FROM_FAVORITE_SHORTCUT, false) ||
            intent.hasExtra(LEGACY_EXTRA_FAV_ID)
    }

    const val TYPE_NONE = "NONE"
    const val TYPE_FILE_BROWSER = "FILE_BROWSER"
    const val TYPE_NETWORK_BROWSER = "NETWORK_BROWSER"
    const val TYPE_TABBED_BROWSER = "TABBED_BROWSER"
    const val TYPE_TWIN_WINDOW = "TWIN_WINDOW"
    const val TYPE_STORAGE_BROWSER = "STORAGE_BROWSER"
    const val TYPE_GENERIC_ACTIVITY = "GENERIC_ACTIVITY"

    private const val KEY_CONTAINER_TYPE = "container_type"
    private const val KEY_GENERIC_CLASS_NAME = "generic_class_name"
    private const val KEY_GENERIC_INTENT_URI = "generic_intent_uri"

    // FileBrowser keys
    private const val KEY_MOUNT_PATH = "file_mount_path"
    private const val KEY_CURRENT_PATH = "file_current_path"
    private const val KEY_STORAGE_LABEL = "file_storage_label"
    private const val KEY_STORAGE_ID = "file_storage_id"
    private const val KEY_STORAGE_TYPE = "file_storage_type"
    private const val KEY_IS_REMOVABLE = "file_is_removable"
    private const val KEY_IS_ROOT = "file_is_root"

    // NetworkBrowser keys
    private const val KEY_NET_SHARE_ID = "net_share_id"
    private const val KEY_NET_CURRENT_PATH = "net_current_path"
    private const val KEY_NET_STORAGE_LABEL = "net_storage_label"
    private const val KEY_NET_IS_ONLINE = "net_is_online"
    private const val KEY_NET_PAIRED_DEVICE_ID = "net_paired_device_id"

    // Dedicated single-thread writer so disk persistence is serialized and never runs on the main
    // thread. We use commit() (NOT apply()): apply() posts the write to android.app.QueuedWork, and
    // the framework then calls QueuedWork.waitToFinish() on the main thread during
    // Activity.onPause()/onStop(), blocking it for the full fsync() duration — on slow devices or
    // during concurrent disk I/O that flush can exceed 5 s, causing an ANR.
    // commit() is synchronous but never touches QueuedWork, so the main thread is never blocked.
    // See SecureTokenStore, FileTagsManager, and PlayerStateManager KDoc for the same rationale.
    private val ioWriter = Executors.newSingleThreadExecutor { r ->
        Thread(r, "ufm-last-location-writer").apply { isDaemon = true }
    }

    private fun editAsync(context: Context, block: SharedPreferences.Editor.() -> Unit) {
        val appContext = context.applicationContext
        ioWriter.execute {
            try {
                val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                val editor = prefs.edit()
                editor.block()
                editor.commit()
            } catch (e: Exception) {
                // Ignore write failures in background
            }
        }
    }

    /**
     * Records that the user is currently browsing in [FileBrowserActivity].
     */
    fun recordFileBrowser(
        context: Context,
        mountPath: String,
        currentPath: String,
        storageLabel: String,
        storageId: String,
        storageType: String,
        isRemovable: Boolean,
        isRoot: Boolean
    ) {
        val sanitizedPath = if (isPathAccessible(context, currentPath, isRoot)) {
            currentPath
        } else {
            mountPath
        }

        editAsync(context) {
            putString(KEY_CONTAINER_TYPE, TYPE_FILE_BROWSER)
            putString(KEY_MOUNT_PATH, mountPath)
            putString(KEY_CURRENT_PATH, sanitizedPath)
            putString(KEY_STORAGE_LABEL, storageLabel)
            putString(KEY_STORAGE_ID, storageId)
            putString(KEY_STORAGE_TYPE, storageType)
            putBoolean(KEY_IS_REMOVABLE, isRemovable)
            putBoolean(KEY_IS_ROOT, isRoot)
        }
    }

    /**
     * Records that the user is currently browsing in [NetworkBrowserActivity].
     */
    fun recordNetworkBrowser(
        context: Context,
        shareId: String?,
        currentPath: String?,
        storageLabel: String?,
        isOnlineStorage: Boolean,
        pairedDeviceId: String? = null
    ) {
        editAsync(context) {
            putString(KEY_CONTAINER_TYPE, TYPE_NETWORK_BROWSER)
            putString(KEY_NET_SHARE_ID, shareId)
            putString(KEY_NET_CURRENT_PATH, currentPath)
            putString(KEY_NET_STORAGE_LABEL, storageLabel)
            putBoolean(KEY_NET_IS_ONLINE, isOnlineStorage)
            putString(KEY_NET_PAIRED_DEVICE_ID, pairedDeviceId)
        }
    }

    /**
     * Records that the user is currently in [TabbedBrowserActivity].
     * (Tab contents and active tab are persisted directly via [TabSessionManager]).
     */
    fun recordTabbedBrowser(context: Context) {
        editAsync(context) {
            putString(KEY_CONTAINER_TYPE, TYPE_TABBED_BROWSER)
        }
    }

    /**
     * Records that the user is currently in [TwinWindowActivity].
     */
    fun recordTwinWindow(context: Context) {
        editAsync(context) {
            putString(KEY_CONTAINER_TYPE, TYPE_TWIN_WINDOW)
        }
    }

    /**
     * Records that the user is on the main storage screen ([StorageBrowserActivity]).
     */
    fun recordStorageBrowser(context: Context) {
        editAsync(context) {
            putString(KEY_CONTAINER_TYPE, TYPE_STORAGE_BROWSER)
        }
    }

    /**
     * Records any standard feature activity (Settings, App Manager, Notepad, Sync, etc.).
     */
    fun recordGenericActivity(activity: Activity) {
        val intentUri = try {
            activity.intent?.toUri(Intent.URI_INTENT_SCHEME)
        } catch (_: Throwable) {
            null
        }
        val className = activity.javaClass.name
        editAsync(activity) {
            putString(KEY_CONTAINER_TYPE, TYPE_GENERIC_ACTIVITY)
            putString(KEY_GENERIC_CLASS_NAME, className)
            putString(KEY_GENERIC_INTENT_URI, intentUri)
        }
    }

    /**
     * Called from [za.kilowatch.ultimatefilemanager.UfmApplication] whenever any activity resumes.
     * Keeps the last opened location automatically updated across all available places in the app.
     */
    fun onActivityResumed(activity: Activity) {
        if (activity.isFinishing) return
        val context = activity.applicationContext

        when (activity) {
            is StorageBrowserActivity -> {
                val isPicker = activity.intent?.getBooleanExtra("isPickerMode", false) == true ||
                        activity.intent?.getBooleanExtra("EXTRA_PICKER_MODE", false) == true ||
                        activity.intent?.getBooleanExtra(FileBrowserActivity.EXTRA_PICKER_MODE, false) == true ||
                        activity.intent?.getBooleanExtra(FileBrowserActivity.EXTRA_TOOL_DEST_PICKER, false) == true
                if (!isPicker && !isFromFavoriteShortcut(activity.intent)) {
                    recordStorageBrowser(context)
                }
            }
            is TabbedBrowserActivity -> {
                activity.recordCurrentLocation()
            }
            is TwinWindowActivity -> {
                recordTwinWindow(context)
            }
            is FileBrowserActivity -> {
                activity.recordCurrentLocation()
            }
            is NetworkBrowserActivity -> {
                activity.recordCurrentLocation()
            }
            else -> {
                if (isRecordableGenericActivity(activity)) {
                    recordGenericActivity(activity)
                }
            }
        }
    }

    /**
     * Determines whether an activity represents a persistent app place (e.g. Settings, App Manager,
     * Notepad, Sync Manager) rather than a transient picker, gate, or modal dialog.
     */
    fun isRecordableGenericActivity(activity: Activity): Boolean {
        if (activity.isFinishing) return false
        val className = activity.javaClass.name

        // Exclude classes not in our app package
        if (!className.startsWith("za.kilowatch.ultimatefilemanager.")) return false

        // Exclude onboarding, gate, and trampoline activities
        if (className.startsWith("za.kilowatch.ultimatefilemanager.onboarding.") ||
            className == "za.kilowatch.ultimatefilemanager.MainActivity" ||
            className.startsWith("za.kilowatch.ultimatefilemanager.ui.policy.")
        ) {
            return false
        }

        // Exclude security unlock gate (AppSecurityManager prompts lock independently)
        if (className == "za.kilowatch.ultimatefilemanager.security.SecurityUnlockActivity") {
            return false
        }

        // Exclude media/document viewers (they are transient view operations; last location should stay the folder)
        if (className.startsWith("za.kilowatch.ultimatefilemanager.viewer.") ||
            UfmApplication.VIEWER_ACTIVITIES.contains(activity.javaClass)
        ) {
            return false
        }

        // Exclude pickers and transient action dialogs
        val intent = activity.intent
        if (intent != null) {
            if (intent.getBooleanExtra("isPickerMode", false) ||
                intent.getBooleanExtra("EXTRA_PICKER_MODE", false) ||
                intent.getBooleanExtra(FileBrowserActivity.EXTRA_PICKER_MODE, false) ||
                intent.getBooleanExtra(FileBrowserActivity.EXTRA_TOOL_DEST_PICKER, false) ||
                intent.getBooleanExtra("picker_mode", false)
            ) {
                return false
            }
        }

        // Exclude favorite shortcut sessions so external shortcut launches never overwrite last location
        if (isFromFavoriteShortcut(activity.intent)) {
            return false
        }

        if (className == "za.kilowatch.ultimatefilemanager.ui.SafPickerActivity" ||
            className == "za.kilowatch.ultimatefilemanager.shortcuts.FavoriteShortcutActivity" ||
            className == "za.kilowatch.ultimatefilemanager.shortcuts.CreateShortcutActivity" ||
            className == "za.kilowatch.ultimatefilemanager.ui.OpenWithActivity" ||
            className == "za.kilowatch.ultimatefilemanager.ui.ShareReceiverActivity" ||
            className == "za.kilowatch.ultimatefilemanager.bookmarks.ui.BookmarkReceiverActivity" ||
            className.startsWith("za.kilowatch.ultimatefilemanager.bookmarks.ui.BookmarkReceiver") ||
            className == "za.kilowatch.ultimatefilemanager.ui.PremiumShareActivity" ||
            className == "za.kilowatch.ultimatefilemanager.ui.PremiumShareTvActivity" ||
            className == "za.kilowatch.ultimatefilemanager.ui.PackageInstallerActivity" ||
            className == "za.kilowatch.ultimatefilemanager.ui.InstallResultActivity" ||
            className == "za.kilowatch.ultimatefilemanager.ui.AdbPairingActivity" ||
            className == "za.kilowatch.ultimatefilemanager.ui.AdbPairingTvActivity" ||
            className == "za.kilowatch.ultimatefilemanager.ui.TvPairingActivity" ||
            className == "za.kilowatch.ultimatefilemanager.ui.DevicePairingActivity" ||
            className == "za.kilowatch.ultimatefilemanager.storage.BatchRenameTvActivity" ||
            className == "za.kilowatch.ultimatefilemanager.storage.TileColorImportTvActivity" ||
            className == "za.kilowatch.ultimatefilemanager.storage.TileColorTvActivity" ||
            className == "za.kilowatch.ultimatefilemanager.storage.TileCopyTvActivity" ||
            className == "za.kilowatch.ultimatefilemanager.storage.TvColorPickerActivity" ||
            className == "za.kilowatch.ultimatefilemanager.storage.VaultFolderPickerActivity" ||
            className.contains("AuthActivity")
        ) {
            return false
        }

        return true
    }

    /**
     * Clears recorded last location.
     */
    fun clear(context: Context) {
        editAsync(context) {
            clear()
        }
    }

    /**
     * Resolves an [Intent] to restore the last opened session on mobile.
     *
     * Validates that the underlying storage location is still mounted and accessible.
     * If the storage is not available anymore, clears the obsolete session and returns
     * an intent directing the user to [StorageBrowserActivity] with [EXTRA_STORAGE_UNAVAILABLE_REDIRECT].
     */
    fun resolveStartIntent(context: Context): Intent {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val containerType = prefs.getString(KEY_CONTAINER_TYPE, TYPE_STORAGE_BROWSER) ?: TYPE_STORAGE_BROWSER

        when (containerType) {
            TYPE_FILE_BROWSER -> {
                val mountPath = prefs.getString(KEY_MOUNT_PATH, null)
                val currentPath = prefs.getString(KEY_CURRENT_PATH, mountPath)
                val storageLabel = prefs.getString(KEY_STORAGE_LABEL, "") ?: ""
                val storageId = prefs.getString(KEY_STORAGE_ID, "") ?: ""
                val storageType = prefs.getString(KEY_STORAGE_TYPE, "LOCAL") ?: "LOCAL"
                val isRemovable = prefs.getBoolean(KEY_IS_REMOVABLE, false)
                val isRoot = prefs.getBoolean(KEY_IS_ROOT, false)

                if (mountPath.isNullOrEmpty() || !isFileStorageAvailable(context, mountPath, isRemovable, isRoot, storageId)) {
                    // Storage location is unavailable anymore -> redirect to main storage screen
                    recordStorageBrowser(context)
                    return Intent(context, StorageBrowserActivity::class.java).apply {
                        putExtra(EXTRA_STORAGE_UNAVAILABLE_REDIRECT, true)
                    }
                }

                // If storage mount is valid but child directory was removed or is an inaccessible protected path, fall back to mount root
                val effectivePath = if (!currentPath.isNullOrEmpty() && isPathAccessible(context, currentPath, isRoot)) {
                    currentPath
                } else {
                    mountPath
                }

                return Intent(context, FileBrowserActivity::class.java).apply {
                    putExtra(FileBrowserActivity.EXTRA_MOUNT_PATH, mountPath)
                    putExtra(FileBrowserActivity.EXTRA_INITIAL_PATH, effectivePath)
                    putExtra(FileBrowserActivity.EXTRA_STORAGE_LABEL, storageLabel)
                    putExtra(FileBrowserActivity.EXTRA_STORAGE_ID, storageId)
                    putExtra(FileBrowserActivity.EXTRA_STORAGE_TYPE, storageType)
                    putExtra(FileBrowserActivity.EXTRA_IS_REMOVABLE, isRemovable)
                    if (isRoot) {
                        putExtra(FileBrowserActivity.EXTRA_IS_ROOT_STORAGE, true)
                    }
                }
            }

            TYPE_NETWORK_BROWSER -> {
                val shareId = prefs.getString(KEY_NET_SHARE_ID, null)
                val currentPath = prefs.getString(KEY_NET_CURRENT_PATH, null)
                val storageLabel = prefs.getString(KEY_NET_STORAGE_LABEL, "")
                val isOnlineStorage = prefs.getBoolean(KEY_NET_IS_ONLINE, false)
                val pairedDeviceId = prefs.getString(KEY_NET_PAIRED_DEVICE_ID, null)

                if (!isNetworkStorageAvailable(context, shareId, isOnlineStorage, pairedDeviceId)) {
                    // Network / cloud location is unavailable -> redirect to main storage screen
                    recordStorageBrowser(context)
                    return Intent(context, StorageBrowserActivity::class.java).apply {
                        putExtra(EXTRA_STORAGE_UNAVAILABLE_REDIRECT, true)
                    }
                }

                return Intent(context, NetworkBrowserActivity::class.java).apply {
                    if (!pairedDeviceId.isNullOrEmpty()) {
                        putExtra(NetworkBrowserActivity.EXTRA_PAIRED_DEVICE_ID, pairedDeviceId)
                    } else {
                        putExtra(NetworkBrowserActivity.EXTRA_SHARE_ID, shareId)
                    }
                    if (isOnlineStorage) {
                        putExtra("isOnlineStorage", true)
                    }
                    if (!currentPath.isNullOrEmpty()) {
                        putExtra(NetworkBrowserActivity.EXTRA_INITIAL_PATH, currentPath)
                    }
                    if (!storageLabel.isNullOrEmpty()) {
                        putExtra(NetworkBrowserActivity.EXTRA_STORAGE_LABEL, storageLabel)
                    }
                }
            }

            TYPE_TABBED_BROWSER -> {
                val (savedTabs, _) = TabSessionManager.loadSession(context)
                if (savedTabs.isEmpty()) {
                    recordStorageBrowser(context)
                    return Intent(context, StorageBrowserActivity::class.java)
                }
                val (validTabs, closedTabs) = TabSessionManager.validateAndPrune(context, savedTabs)
                if (closedTabs.size == savedTabs.size || validTabs.isEmpty()) {
                    // All tabs were on disconnected storage -> clear tabs and redirect to main screen
                    TabSessionManager.clearSession(context)
                    recordStorageBrowser(context)
                    return Intent(context, StorageBrowserActivity::class.java).apply {
                        putExtra(EXTRA_STORAGE_UNAVAILABLE_REDIRECT, true)
                    }
                }
                if (validTabs.size <= 1) {
                    // User has not set multiple tabs — resume in normal single browser mode
                    val tab = validTabs[0]
                    return buildIntentForSingleTab(context, tab)
                }
                return Intent(context, TabbedBrowserActivity::class.java)
            }

            TYPE_TWIN_WINDOW -> {
                return Intent(context, TwinWindowActivity::class.java)
            }

            TYPE_GENERIC_ACTIVITY -> {
                val className = prefs.getString(KEY_GENERIC_CLASS_NAME, null)
                val intentUri = prefs.getString(KEY_GENERIC_INTENT_URI, null)

                if (className.isNullOrEmpty() ||
                    className.startsWith("za.kilowatch.ultimatefilemanager.ui.policy.") ||
                    className.startsWith("za.kilowatch.ultimatefilemanager.onboarding.") ||
                    className.startsWith("za.kilowatch.ultimatefilemanager.bookmarks.ui.BookmarkReceiver") ||
                    className == "za.kilowatch.ultimatefilemanager.bookmarks.ui.BookmarkReceiverActivity" ||
                    className == "za.kilowatch.ultimatefilemanager.ui.ShareReceiverActivity" ||
                    className == "za.kilowatch.ultimatefilemanager.ui.OpenWithActivity" ||
                    className == "za.kilowatch.ultimatefilemanager.shortcuts.FavoriteShortcutActivity" ||
                    className == "za.kilowatch.ultimatefilemanager.shortcuts.CreateShortcutActivity" ||
                    className == "za.kilowatch.ultimatefilemanager.MainActivity"
                ) {
                    recordStorageBrowser(context)
                    return Intent(context, StorageBrowserActivity::class.java)
                }

                val clazz = try {
                    Class.forName(className)
                } catch (_: Throwable) {
                    recordStorageBrowser(context)
                    return Intent(context, StorageBrowserActivity::class.java)
                }

                val targetIntent = if (!intentUri.isNullOrEmpty()) {
                    try {
                        Intent.parseUri(intentUri, Intent.URI_INTENT_SCHEME).apply {
                            component = ComponentName(context, clazz)
                            flags = 0
                        }
                    } catch (_: Throwable) {
                        Intent(context, clazz)
                    }
                } else {
                    Intent(context, clazz)
                }

                return targetIntent
            }

            else -> {
                return Intent(context, StorageBrowserActivity::class.java)
            }
        }
    }

    private fun buildIntentForSingleTab(
        context: Context,
        tab: za.kilowatch.ultimatefilemanager.tabs.TabModel
    ): Intent {
        if (tab.storageType == za.kilowatch.ultimatefilemanager.tabs.StorageType.NETWORK ||
            tab.storageType == za.kilowatch.ultimatefilemanager.tabs.StorageType.CLOUD
        ) {
            val pairedDevice = if (!tab.shareId.isNullOrEmpty()) {
                PairingManager.getInstance(context).getPairedDevice(tab.shareId)
            } else {
                null
            }
            return Intent(context, NetworkBrowserActivity::class.java).apply {
                if (pairedDevice != null) {
                    putExtra(NetworkBrowserActivity.EXTRA_PAIRED_DEVICE_ID, pairedDevice.deviceId)
                } else {
                    putExtra(NetworkBrowserActivity.EXTRA_SHARE_ID, tab.shareId)
                }
                if (tab.storageType == za.kilowatch.ultimatefilemanager.tabs.StorageType.CLOUD) {
                    putExtra("isOnlineStorage", true)
                }
                putExtra(NetworkBrowserActivity.EXTRA_INITIAL_PATH, tab.currentPath)
                putExtra(NetworkBrowserActivity.EXTRA_STORAGE_LABEL, tab.storageLabel)
            }
        } else {
            val isSaf = SafTreeManager.isSafPath(tab.rootPath) ||
                tab.storageType == za.kilowatch.ultimatefilemanager.tabs.StorageType.SAF
            val tabEffectivePath = if (!tab.currentPath.isNullOrEmpty() && isPathAccessible(context, tab.currentPath, false)) {
                tab.currentPath
            } else {
                tab.rootPath
            }
            return Intent(context, FileBrowserActivity::class.java).apply {
                putExtra(FileBrowserActivity.EXTRA_MOUNT_PATH, tab.rootPath)
                putExtra(FileBrowserActivity.EXTRA_INITIAL_PATH, tabEffectivePath)
                putExtra(FileBrowserActivity.EXTRA_STORAGE_LABEL, tab.storageLabel)
                putExtra(FileBrowserActivity.EXTRA_STORAGE_TYPE, if (isSaf) "SAF" else "LOCAL")
            }
        }
    }

    private fun recordStorageBrowserSync(context: Context) {
        try {
            context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_CONTAINER_TYPE, TYPE_STORAGE_BROWSER)
                .commit()
        } catch (_: Exception) { }
    }

    /**
     * Asynchronous version of [resolveStartIntent] that also verifies live TV reachability
     * within a 2-second timeout on IO threads, falling back to Main Menu (or resetting only the
     * unreachable TV pane in Twin Window) when a paired TV is offline.
     */
    suspend fun resolveStartIntentAsync(
        context: Context,
        tvTimeoutMs: Long = 2000L
    ): Intent = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val containerType = prefs.getString(KEY_CONTAINER_TYPE, TYPE_STORAGE_BROWSER) ?: TYPE_STORAGE_BROWSER

        when (containerType) {
            TYPE_NETWORK_BROWSER -> {
                val shareId = prefs.getString(KEY_NET_SHARE_ID, null)
                val pairedDeviceId = prefs.getString(KEY_NET_PAIRED_DEVICE_ID, null)
                val effectiveTvId = pairedDeviceId?.takeIf { it.isNotEmpty() }
                    ?: shareId?.takeIf { PairingManager.getInstance(context).getPairedDevice(it) != null }

                if (!effectiveTvId.isNullOrEmpty()) {
                    val pm = PairingManager.getInstance(context)
                    val device = pm.getPairedDevice(effectiveTvId)
                    val reachable = if (device == null || device.manuallyDisconnected) {
                        false
                    } else {
                        kotlinx.coroutines.withTimeoutOrNull(tvTimeoutMs) {
                            val (online, updated) = pm.pingOrRediscoverDevice(device, tvTimeoutMs)
                            if (updated.isConnected != online) {
                                pm.updateConnectionStatus(updated.deviceId, online)
                            }
                            online
                        } ?: false
                    }
                    if (!reachable) {
                        recordStorageBrowserSync(context)
                        return@withContext Intent(context, StorageBrowserActivity::class.java).apply {
                            putExtra(EXTRA_TV_UNREACHABLE_REDIRECT, true)
                        }
                    }
                }
                resolveStartIntent(context)
            }

            TYPE_TABBED_BROWSER -> {
                val (savedTabs, activeId) = TabSessionManager.loadSession(context)
                if (savedTabs.isEmpty()) {
                    recordStorageBrowserSync(context)
                    return@withContext Intent(context, StorageBrowserActivity::class.java)
                }
                val (validTabs, closedTabs) = TabSessionManager.validateAndPrune(context, savedTabs)
                if (closedTabs.size == savedTabs.size || validTabs.isEmpty()) {
                    TabSessionManager.clearSessionSync(context)
                    recordStorageBrowserSync(context)
                    return@withContext Intent(context, StorageBrowserActivity::class.java).apply {
                        putExtra(EXTRA_STORAGE_UNAVAILABLE_REDIRECT, true)
                    }
                }
                val (reachableTabs, prunedTvNames) = kotlinx.coroutines.withTimeoutOrNull(tvTimeoutMs) {
                    TabSessionManager.pruneUnreachableTvTabs(context, validTabs, tvTimeoutMs)
                } ?: Pair(validTabs.filter { tab ->
                    tab.shareId.isNullOrEmpty() || PairingManager.getInstance(context).getPairedDevice(tab.shareId) == null
                }, listOf("TV"))

                if (reachableTabs.isEmpty()) {
                    TabSessionManager.clearSessionSync(context)
                    recordStorageBrowserSync(context)
                    return@withContext Intent(context, StorageBrowserActivity::class.java).apply {
                        putExtra(
                            if (prunedTvNames.isNotEmpty()) EXTRA_TV_UNREACHABLE_REDIRECT else EXTRA_STORAGE_UNAVAILABLE_REDIRECT,
                            true
                        )
                    }
                }
                if (prunedTvNames.isNotEmpty()) {
                    val nextActiveId = reachableTabs.firstOrNull { it.id == activeId }?.id ?: reachableTabs.first().id
                    TabSessionManager.saveSessionSync(context, reachableTabs, nextActiveId)
                }
                if (reachableTabs.size <= 1) {
                    return@withContext buildIntentForSingleTab(context, reachableTabs[0]).apply {
                        if (prunedTvNames.isNotEmpty()) {
                            putExtra(EXTRA_TV_UNREACHABLE_REDIRECT, true)
                        }
                    }
                }
                Intent(context, TabbedBrowserActivity::class.java)
            }

            TYPE_TWIN_WINDOW -> {
                val p2Type = za.kilowatch.ultimatefilemanager.settings.TwinWindowPreferenceManager.getPane2Type(context)
                val p2ShareId = za.kilowatch.ultimatefilemanager.settings.TwinWindowPreferenceManager.getPane2ShareId(context)
                var resetPane2 = false
                if (p2Type == "network" && !p2ShareId.isNullOrEmpty()) {
                    val pm = PairingManager.getInstance(context)
                    val device = pm.getPairedDevice(p2ShareId)
                    if (device != null) {
                        val reachable = if (device.manuallyDisconnected) {
                            false
                        } else {
                            kotlinx.coroutines.withTimeoutOrNull(tvTimeoutMs) {
                                val (online, updated) = pm.pingOrRediscoverDevice(device, tvTimeoutMs)
                                if (updated.isConnected != online) {
                                    pm.updateConnectionStatus(updated.deviceId, online)
                                }
                                online
                            } ?: false
                        }
                        if (!reachable) {
                            resetPane2 = true
                        }
                    }
                }
                Intent(context, TwinWindowActivity::class.java).apply {
                    if (resetPane2) {
                        putExtra(EXTRA_RESET_UNREACHABLE_TV_PANE2, true)
                    }
                }
            }

            else -> resolveStartIntent(context)
        }
    }

    /**
     * Checks if a local, removable, SAF, or root storage location is available.
     */
    private fun isFileStorageAvailable(
        context: Context,
        mountPath: String,
        isRemovable: Boolean,
        isRoot: Boolean,
        storageId: String
    ): Boolean {
        if (isRoot) {
            val root = File("/")
            return root.exists() && root.canRead()
        }

        if (MockUsbStorageManager.isMockUsbStorageId(storageId) ||
            MockUsbStorageManager.isMockUsbPath(context, mountPath)
        ) {
            return MockUsbStorageManager.isMockUsbMounted(context)
        }

        if (SafTreeManager.isSafPath(mountPath)) {
            val locId = mountPath.removePrefix("saf://").substringBefore('/')
            val loc = SafLocationRepository.getLocationById(context, locId)
            return loc != null && SafTreeManager.hasTreePermissionForPath(context, mountPath)
        }

        if (isRemovable) {
            val file = File(mountPath)
            if (!file.exists() || !file.canRead()) return false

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
                                if (!path.isNullOrEmpty() && (mountPath == path || mountPath.startsWith("$path/"))) {
                                    return true
                                }
                            }
                        } catch (_: Throwable) {}
                    }
                } catch (_: Throwable) {}
            }
            return file.canRead()
        }

        val root = File(mountPath)
        return root.exists() && root.canRead()
    }

    /**
     * Checks if a network share, cloud storage, or paired TV is configured and valid.
     */
    private fun isNetworkStorageAvailable(
        context: Context,
        shareId: String?,
        isOnlineStorage: Boolean,
        pairedDeviceId: String?
    ): Boolean {
        if (!pairedDeviceId.isNullOrEmpty()) {
            return PairingManager.getInstance(context).getPairedDevice(pairedDeviceId) != null
        }
        if (shareId.isNullOrEmpty()) return false
        return if (isOnlineStorage) {
            OnlineStorageRepository.getInstance(context).getById(shareId) != null
        } else {
            NetworkShareRepository.getInstance(context).getById(shareId) != null
        }
    }

    /**
     * Checks if a storage subpath is physically present and accessible to browse.
     * Special handling for Android 11+ Scoped Storage protected folders (Android/data, Android/obb):
     * direct File.exists() evaluates to true on disk, but reading requires SAF permission, Root,
     * or Elevated Access. If none of these access methods are active, returns false.
     */
    fun isPathAccessible(context: Context, path: String, isRoot: Boolean = false): Boolean {
        if (path.isEmpty()) return false

        if (isRoot) {
            val root = File("/")
            return root.exists() && root.canRead()
        }

        if (SafTreeManager.isSafPath(path)) {
            val locId = path.removePrefix("saf://").substringBefore('/')
            val loc = SafLocationRepository.getLocationById(context, locId)
            return loc != null && SafTreeManager.hasTreePermissionForPath(context, path)
        }

        if (ShizukuShellWrapper.isProtectedPath(path)) {
            return ShizukuShellWrapper.isProtectedPathAccessible(context, path)
        }

        val file = File(path)
        return file.exists()
    }
}
