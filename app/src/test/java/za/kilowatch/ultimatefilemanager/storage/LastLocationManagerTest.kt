package za.kilowatch.ultimatefilemanager.storage

import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import za.kilowatch.ultimatefilemanager.tabs.StorageType
import za.kilowatch.ultimatefilemanager.tabs.TabModel
import za.kilowatch.ultimatefilemanager.tabs.TabSessionManager
import za.kilowatch.ultimatefilemanager.tabs.TabbedBrowserActivity
import za.kilowatch.ultimatefilemanager.settings.FavoritesManager
import za.kilowatch.ultimatefilemanager.settings.SettingsActivity
import za.kilowatch.ultimatefilemanager.shortcuts.CreateShortcutActivity
import za.kilowatch.ultimatefilemanager.shortcuts.FavoriteHomeScreenManager
import za.kilowatch.ultimatefilemanager.shortcuts.FavoriteShortcutActivity
import za.kilowatch.ultimatefilemanager.MainActivity
import za.kilowatch.ultimatefilemanager.onboarding.WelcomeActivity
import za.kilowatch.ultimatefilemanager.security.SecurityUnlockActivity
import za.kilowatch.ultimatefilemanager.viewer.ImageViewerActivity
import za.kilowatch.ultimatefilemanager.ui.policy.PolicyActivity
import za.kilowatch.ultimatefilemanager.ui.policy.PolicySelectionActivity
import za.kilowatch.ultimatefilemanager.ui.policy.LicensesActivity
import za.kilowatch.ultimatefilemanager.ui.DevicePairingActivity
import org.robolectric.Robolectric
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
class LastLocationManagerTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        LastLocationManager.clear(context)
        TabSessionManager.clearSession(context)
    }

    @Test
    fun testDefaultResolvesToStorageBrowser() {
        val intent = LastLocationManager.resolveStartIntent(context)
        assertEquals(StorageBrowserActivity::class.java.name, intent.component?.className)
        assertFalse(intent.getBooleanExtra(LastLocationManager.EXTRA_STORAGE_UNAVAILABLE_REDIRECT, false))
    }

    @Test
    fun testFileBrowserAvailableStorageResolvesCorrectly() {
        val testDir = File(context.filesDir, "test_mount").apply { mkdirs() }
        val testSubDir = File(testDir, "sub_folder").apply { mkdirs() }

        LastLocationManager.recordFileBrowser(
            context = context,
            mountPath = testDir.absolutePath,
            currentPath = testSubDir.absolutePath,
            storageLabel = "Test Storage",
            storageId = "test_storage_id",
            storageType = "LOCAL",
            isRemovable = false,
            isRoot = false
        )

        val intent = LastLocationManager.resolveStartIntent(context)
        assertEquals(FileBrowserActivity::class.java.name, intent.component?.className)
        assertEquals(testDir.absolutePath, intent.getStringExtra(FileBrowserActivity.EXTRA_MOUNT_PATH))
        assertEquals(testSubDir.absolutePath, intent.getStringExtra(FileBrowserActivity.EXTRA_INITIAL_PATH))
        assertEquals("Test Storage", intent.getStringExtra(FileBrowserActivity.EXTRA_STORAGE_LABEL))
        assertEquals("test_storage_id", intent.getStringExtra(FileBrowserActivity.EXTRA_STORAGE_ID))
        assertFalse(intent.getBooleanExtra(FileBrowserActivity.EXTRA_IS_REMOVABLE, true))
    }

    @Test
    fun testFileBrowserMissingStorageRedirectsToStorageBrowser() {
        LastLocationManager.recordFileBrowser(
            context = context,
            mountPath = "/storage/9999-9999/non_existent_drive",
            currentPath = "/storage/9999-9999/non_existent_drive/DCIM",
            storageLabel = "Missing Drive",
            storageId = "9999-9999",
            storageType = "REMOVABLE",
            isRemovable = true,
            isRoot = false
        )

        val intent = LastLocationManager.resolveStartIntent(context)
        assertEquals(StorageBrowserActivity::class.java.name, intent.component?.className)
        assertTrue(intent.getBooleanExtra(LastLocationManager.EXTRA_STORAGE_UNAVAILABLE_REDIRECT, false))
    }

    @Test
    fun testNetworkBrowserMissingShareRedirectsToStorageBrowser() {
        LastLocationManager.recordNetworkBrowser(
            context = context,
            shareId = "non_existent_share_uuid",
            currentPath = "/shared/folder",
            storageLabel = "SMB Share",
            isOnlineStorage = false
        )

        val intent = LastLocationManager.resolveStartIntent(context)
        assertEquals(StorageBrowserActivity::class.java.name, intent.component?.className)
        assertTrue(intent.getBooleanExtra(LastLocationManager.EXTRA_STORAGE_UNAVAILABLE_REDIRECT, false))
    }

    @Test
    fun testTabbedBrowserWithoutSavedTabsFallsBackToStorageBrowser() {
        LastLocationManager.recordTabbedBrowser(context)
        // With no saved tabs, it gracefully falls back to StorageBrowserActivity
        val intent = LastLocationManager.resolveStartIntent(context)
        assertEquals(StorageBrowserActivity::class.java.name, intent.component?.className)
    }

    @Test
    fun testTabbedBrowserWithMultipleValidSavedTabsResolvesToTabbedBrowser() {
        val testDir = File(context.filesDir, "valid_tab_storage").apply { mkdirs() }
        val tab1 = TabModel(
            title = "Internal",
            storageType = StorageType.LOCAL,
            rootPath = testDir.absolutePath,
            currentPath = testDir.absolutePath,
            storageLabel = "Internal Storage"
        )
        val tab2 = TabModel(
            title = "Tab 2",
            storageType = StorageType.LOCAL,
            rootPath = testDir.absolutePath,
            currentPath = testDir.absolutePath,
            storageLabel = "Internal Storage"
        )
        TabSessionManager.saveSession(context, listOf(tab1, tab2), tab1.id)
        LastLocationManager.recordTabbedBrowser(context)

        val intent = LastLocationManager.resolveStartIntent(context)
        assertEquals(TabbedBrowserActivity::class.java.name, intent.component?.className)
    }

    @Test
    fun testTabbedBrowserWithSingleTabResolvesToNormalFileBrowser() {
        val testDir = File(context.filesDir, "single_tab_storage").apply { mkdirs() }
        val tab = TabModel(
            title = "Internal",
            storageType = StorageType.LOCAL,
            rootPath = testDir.absolutePath,
            currentPath = testDir.absolutePath,
            storageLabel = "Internal Storage"
        )
        TabSessionManager.saveSession(context, listOf(tab), tab.id)
        LastLocationManager.recordTabbedBrowser(context)

        val intent = LastLocationManager.resolveStartIntent(context)
        assertEquals(FileBrowserActivity::class.java.name, intent.component?.className)
    }

    @Test
    fun testTabbedBrowserWithDisconnectedStorageRedirectsToStorageBrowser() {
        val tab = TabModel(
            title = "Missing USB",
            storageType = StorageType.SAF,
            rootPath = "/storage/1234-5678",
            currentPath = "/storage/1234-5678/Docs",
            storageLabel = "USB Drive"
        )
        TabSessionManager.saveSession(context, listOf(tab), tab.id)
        LastLocationManager.recordTabbedBrowser(context)

        val intent = LastLocationManager.resolveStartIntent(context)
        assertEquals(StorageBrowserActivity::class.java.name, intent.component?.className)
        assertTrue(intent.getBooleanExtra(LastLocationManager.EXTRA_STORAGE_UNAVAILABLE_REDIRECT, false))
    }

    @Test
    fun testTwinWindowResolution() {
        LastLocationManager.recordTwinWindow(context)
        val intent = LastLocationManager.resolveStartIntent(context)
        assertEquals(TwinWindowActivity::class.java.name, intent.component?.className)
    }

    @Test
    fun testClearResetsToStorageBrowser() {
        LastLocationManager.recordTwinWindow(context)
        LastLocationManager.clear(context)

        val intent = LastLocationManager.resolveStartIntent(context)
        assertEquals(StorageBrowserActivity::class.java.name, intent.component?.className)
    }

    @Test
    fun testRecordGenericActivityResolvesCorrectly() {
        val activity = Robolectric.buildActivity(SettingsActivity::class.java).get()
        LastLocationManager.recordGenericActivity(activity)

        val intent = LastLocationManager.resolveStartIntent(context)
        assertEquals(SettingsActivity::class.java.name, intent.component?.className)
    }

    @Test
    fun testIsRecordableGenericActivityFiltersExcludedActivities() {
        val settingsActivity = Robolectric.buildActivity(SettingsActivity::class.java).get()
        assertTrue(LastLocationManager.isRecordableGenericActivity(settingsActivity))

        val mainActivity = Robolectric.buildActivity(MainActivity::class.java).get()
        assertFalse(LastLocationManager.isRecordableGenericActivity(mainActivity))

        val welcomeActivity = Robolectric.buildActivity(WelcomeActivity::class.java).get()
        assertFalse(LastLocationManager.isRecordableGenericActivity(welcomeActivity))

        val securityActivity = Robolectric.buildActivity(SecurityUnlockActivity::class.java).get()
        assertFalse(LastLocationManager.isRecordableGenericActivity(securityActivity))

        val imageViewer = Robolectric.buildActivity(ImageViewerActivity::class.java).get()
        assertFalse(LastLocationManager.isRecordableGenericActivity(imageViewer))

        val policyActivity = Robolectric.buildActivity(PolicyActivity::class.java).get()
        assertFalse(LastLocationManager.isRecordableGenericActivity(policyActivity))

        val policySelectionActivity = Robolectric.buildActivity(PolicySelectionActivity::class.java).get()
        assertFalse(LastLocationManager.isRecordableGenericActivity(policySelectionActivity))

        val licensesActivity = Robolectric.buildActivity(LicensesActivity::class.java).get()
        assertFalse(LastLocationManager.isRecordableGenericActivity(licensesActivity))

        val devicePairingActivity = Robolectric.buildActivity(DevicePairingActivity::class.java).get()
        assertFalse(LastLocationManager.isRecordableGenericActivity(devicePairingActivity))
    }

    @Test
    fun testGenericActivityInvalidClassFallsBackToStorageBrowser() {
        val prefs = context.getSharedPreferences("last_location_prefs", Context.MODE_PRIVATE)
        prefs.edit()
            .putString("container_type", "GENERIC_ACTIVITY")
            .putString("generic_class_name", "za.kilowatch.nonexistent.FakeActivity")
            .apply()

        val intent = LastLocationManager.resolveStartIntent(context)
        assertEquals(StorageBrowserActivity::class.java.name, intent.component?.className)
    }

    @Test
    fun testStalePolicyActivityInPreferencesSelfHealsToStorageBrowser() {
        val prefs = context.getSharedPreferences("last_location_prefs", Context.MODE_PRIVATE)
        prefs.edit()
            .putString("container_type", "GENERIC_ACTIVITY")
            .putString("generic_class_name", "za.kilowatch.ultimatefilemanager.ui.policy.PolicyActivity")
            .apply()

        val intent = LastLocationManager.resolveStartIntent(context)
        assertEquals(StorageBrowserActivity::class.java.name, intent.component?.className)

        // Verify it self-healed in preferences
        assertEquals("STORAGE_BROWSER", prefs.getString("container_type", null))
    }

    @Test
    @Config(sdk = [30])
    fun testFileBrowserProtectedAndroidDataFallsBackToMountPathWhenUnauthorized() {
        val testDir = File(context.filesDir, "valid_storage").apply { mkdirs() }
        val protectedDataDir = File(testDir, "Android/data").apply { mkdirs() }

        val prefs = context.getSharedPreferences("last_location_prefs", Context.MODE_PRIVATE)
        prefs.edit()
            .putString("container_type", "FILE_BROWSER")
            .putString("file_mount_path", testDir.absolutePath)
            .putString("file_current_path", protectedDataDir.absolutePath)
            .putString("file_storage_label", "Internal Storage")
            .putString("file_storage_id", "primary")
            .putString("file_storage_type", "LOCAL")
            .putBoolean("file_is_removable", false)
            .putBoolean("file_is_root", false)
            .apply()

        // Unauthorized protected paths must fall back to mountPath
        val intent = LastLocationManager.resolveStartIntent(context)
        assertEquals(FileBrowserActivity::class.java.name, intent.component?.className)
        assertEquals(testDir.absolutePath, intent.getStringExtra(FileBrowserActivity.EXTRA_MOUNT_PATH))
        assertEquals(testDir.absolutePath, intent.getStringExtra(FileBrowserActivity.EXTRA_INITIAL_PATH))
    }

    @Test
    @Config(sdk = [30])
    fun testRecordFileBrowserSanitizesInaccessibleProtectedPath() {
        val testDir = File(context.filesDir, "valid_storage_record").apply { mkdirs() }
        val protectedDataDir = File(testDir, "Android/data").apply { mkdirs() }

        LastLocationManager.recordFileBrowser(
            context = context,
            mountPath = testDir.absolutePath,
            currentPath = protectedDataDir.absolutePath,
            storageLabel = "Internal Storage",
            storageId = "primary",
            storageType = "LOCAL",
            isRemovable = false,
            isRoot = false
        )

        val prefs = context.getSharedPreferences("last_location_prefs", Context.MODE_PRIVATE)
        // Should sanitize currentPath to mountPath when unauthorized
        assertEquals(testDir.absolutePath, prefs.getString("file_current_path", null))
    }

    @Test
    @Config(sdk = [30])
    fun testTabbedBrowserProtectedAndroidDataFallsBackToRootPathInTab() {
        val testDir = File(context.filesDir, "tab_storage").apply { mkdirs() }
        val protectedDataDir = File(testDir, "Android/data").apply { mkdirs() }

        val tab = TabModel(
            title = "Protected Tab",
            storageType = StorageType.LOCAL,
            rootPath = testDir.absolutePath,
            currentPath = protectedDataDir.absolutePath,
            storageLabel = "Internal Storage"
        )

        val (validTabs, _) = TabSessionManager.validateAndPrune(context, listOf(tab))
        assertEquals(1, validTabs.size)
        // Tab's currentPath must be sanitized back to rootPath
        assertEquals(testDir.absolutePath, validTabs[0].currentPath)
    }

    @Test
    fun testIsFromFavoriteShortcutDetectsNewExtraAndLegacyFavId() {
        assertFalse(LastLocationManager.isFromFavoriteShortcut(null))
        assertFalse(LastLocationManager.isFromFavoriteShortcut(Intent()))
        assertFalse(
            LastLocationManager.isFromFavoriteShortcut(
                Intent().putExtra(LastLocationManager.EXTRA_FROM_FAVORITE_SHORTCUT, false)
            )
        )
        assertTrue(
            LastLocationManager.isFromFavoriteShortcut(
                Intent().putExtra(LastLocationManager.EXTRA_FROM_FAVORITE_SHORTCUT, true)
            )
        )
        assertTrue(
            LastLocationManager.isFromFavoriteShortcut(
                Intent().putExtra("favId", "legacy-fav-123")
            )
        )
    }

    @Test
    fun testIsRecordableGenericActivityExcludesFavoriteShortcuts() {
        val favShortcutActivity = Robolectric.buildActivity(FavoriteShortcutActivity::class.java).get()
        assertFalse(LastLocationManager.isRecordableGenericActivity(favShortcutActivity))

        val createShortcutActivity = Robolectric.buildActivity(CreateShortcutActivity::class.java).get()
        assertFalse(LastLocationManager.isRecordableGenericActivity(createShortcutActivity))

        val settingsFromShortcut = Robolectric.buildActivity(
            SettingsActivity::class.java,
            Intent().putExtra(LastLocationManager.EXTRA_FROM_FAVORITE_SHORTCUT, true)
        ).get()
        assertFalse(LastLocationManager.isRecordableGenericActivity(settingsFromShortcut))

        val settingsFromLegacyShortcut = Robolectric.buildActivity(
            SettingsActivity::class.java,
            Intent().putExtra("favId", "legacy-fav-456")
        ).get()
        assertFalse(LastLocationManager.isRecordableGenericActivity(settingsFromLegacyShortcut))
    }

    @Test
    fun testStaleFavoriteShortcutActivitySelfHealsToStorageBrowser() {
        val prefs = context.getSharedPreferences("last_location_prefs", Context.MODE_PRIVATE)
        prefs.edit()
            .putString("container_type", "GENERIC_ACTIVITY")
            .putString("generic_class_name", "za.kilowatch.ultimatefilemanager.shortcuts.FavoriteShortcutActivity")
            .apply()

        val intent = LastLocationManager.resolveStartIntent(context)
        assertEquals(StorageBrowserActivity::class.java.name, intent.component?.className)
        assertEquals("STORAGE_BROWSER", prefs.getString("container_type", null))
    }

    @Test
    fun testStaleCreateShortcutActivitySelfHealsToStorageBrowser() {
        val prefs = context.getSharedPreferences("last_location_prefs", Context.MODE_PRIVATE)
        prefs.edit()
            .putString("container_type", "GENERIC_ACTIVITY")
            .putString("generic_class_name", "za.kilowatch.ultimatefilemanager.shortcuts.CreateShortcutActivity")
            .apply()

        val intent = LastLocationManager.resolveStartIntent(context)
        assertEquals(StorageBrowserActivity::class.java.name, intent.component?.className)
        assertEquals("STORAGE_BROWSER", prefs.getString("container_type", null))
    }

    @Test
    fun testFavoriteHomeScreenManagerTagsLaunchIntents() {
        val testDir = File(context.filesDir, "fav_folder_test").apply { mkdirs() }
        val localFolder = FavoritesManager.FavoriteItem(
            id = "fav-local",
            path = testDir.absolutePath,
            label = "Local Fav",
            isFolder = true,
            isNetwork = false
        )
        val safFolder = FavoritesManager.FavoriteItem(
            id = "fav-saf",
            path = "saf://tree123/Folder",
            label = "SAF Fav",
            isFolder = true,
            isNetwork = false
        )
        val networkFolder = FavoritesManager.FavoriteItem(
            id = "fav-net",
            path = "/Movies",
            label = "Net Fav",
            isFolder = true,
            isNetwork = true,
            shareId = "share-1"
        )
        val localFile = FavoritesManager.FavoriteItem(
            id = "fav-file",
            path = File(testDir, "notes.txt").absolutePath,
            label = "Notes",
            isFolder = false,
            isNetwork = false
        )

        listOf(localFolder, safFolder, networkFolder, localFile).forEach { item ->
            val launchIntent = FavoriteHomeScreenManager.createLaunchIntent(context, item)
            assertTrue(
                "Expected EXTRA_FROM_FAVORITE_SHORTCUT on launch intent for ${item.id}",
                launchIntent.getBooleanExtra(LastLocationManager.EXTRA_FROM_FAVORITE_SHORTCUT, false)
            )
            assertTrue(LastLocationManager.isFromFavoriteShortcut(launchIntent))
        }

        val trampolineIntent = FavoriteHomeScreenManager.createTrampolineIntent(context, localFile)
        assertTrue(trampolineIntent.getBooleanExtra(LastLocationManager.EXTRA_FROM_FAVORITE_SHORTCUT, false))
    }

    @Test
    fun testOnActivityResumedStorageBrowserFromFavoriteRedirectDoesNotOverwriteLastLocation() {
        val testDir = File(context.filesDir, "saved_normal_folder").apply { mkdirs() }
        LastLocationManager.recordFileBrowser(
            context = context,
            mountPath = testDir.absolutePath,
            currentPath = testDir.absolutePath,
            storageLabel = "Internal",
            storageId = "primary",
            storageType = "LOCAL",
            isRemovable = false,
            isRoot = false
        )

        val redirectedHome = Robolectric.buildActivity(
            StorageBrowserActivity::class.java,
            Intent()
                .putExtra(LastLocationManager.EXTRA_STORAGE_UNAVAILABLE_REDIRECT, true)
                .putExtra(LastLocationManager.EXTRA_FROM_FAVORITE_SHORTCUT, true)
        ).get()

        LastLocationManager.onActivityResumed(redirectedHome)

        val resolved = LastLocationManager.resolveStartIntent(context)
        assertEquals(FileBrowserActivity::class.java.name, resolved.component?.className)
        assertEquals(testDir.absolutePath, resolved.getStringExtra(FileBrowserActivity.EXTRA_INITIAL_PATH))
    }
}
