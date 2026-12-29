package za.kilowatch.ultimatefilemanager.settings

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import java.io.File
import java.nio.file.Files

/**
 * Robolectric unit tests for [FavoriteBadgeManager] and [FavoritesManager] badge fields (Issue #107).
 */
@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@Config(sdk = [33], application = Application::class)
class FavoriteBadgeManagerTest {

    private lateinit var context: Context
    private lateinit var tempDir: File

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("ufm_favorites_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("ufm_favorite_badge_state", Context.MODE_PRIVATE).edit().clear().commit()
        tempDir = Files.createTempDirectory("ufm_fav_badge_test").toFile()
    }

    @After
    fun tearDown() {
        tempDir.deleteRecursively()
    }

    @Test
    fun `FavoriteItem json round-trips monitoring fields and stays backward-compatible`() {
        val item = FavoritesManager.FavoriteItem(
            id = "fav-1",
            path = tempDir.absolutePath,
            label = "Voicemail",
            isFolder = true,
            isNetwork = false,
            showOnMainMenu = true,
            monitorNewFiles = true,
            backgroundNotify = true
        )
        val parsed = FavoritesManager.FavoriteItem.fromJson(item.toJson())
        assertNotNull(parsed)
        assertTrue(parsed!!.monitorNewFiles)
        assertTrue(parsed.backgroundNotify)

        // Legacy JSON without monitorNewFiles / backgroundNotify defaults both to false
        val legacyJson = JSONObject().apply {
            put("id", "legacy-1")
            put("path", tempDir.absolutePath)
            put("label", "Legacy")
            put("isFolder", true)
            put("isNetwork", false)
            put("showOnMainMenu", true)
        }
        val legacyParsed = FavoritesManager.FavoriteItem.fromJson(legacyJson)
        assertNotNull(legacyParsed)
        assertFalse(legacyParsed!!.monitorNewFiles)
        assertFalse(legacyParsed.backgroundNotify)
    }

    @Test
    fun `local folder scan detects new files, decrements on delete, and clears on open`() {
        // Pre-existing file before enabling monitoring
        File(tempDir, "existing.m4a").writeText("old")

        val fav = FavoritesManager.FavoriteItem(
            id = "fav-voicemail",
            path = tempDir.absolutePath,
            label = "Voicemail",
            isFolder = true,
            isNetwork = false,
            showOnMainMenu = true,
            monitorNewFiles = true,
            backgroundNotify = false
        )
        FavoritesManager.addFavorite(context, fav)

        // Establish baseline -> 0 unseen
        FavoriteBadgeManager.establishBaseline(context, fav)
        assertEquals(0, FavoriteBadgeManager.getUnseenCount(context, fav.id))

        // Add 2 new files + 1 subfolder (ignored) + 1 temp file (ignored)
        val msg1 = File(tempDir, "msg_001.m4a").apply { writeText("hello 1") }
        File(tempDir, "msg_002.m4a").writeText("hello 2")
        File(tempDir, "subdir").mkdirs()
        File(tempDir, "recording.tmp").writeText("in progress")

        val counts1 = FavoriteBadgeManager.refreshAllMonitoredFolders(context, postNotifications = false)
        assertEquals(2, counts1[fav.id])
        assertEquals(2, FavoriteBadgeManager.getUnseenCount(context, fav.id))

        // Delete 1 unseen file -> count drops to 1
        msg1.delete()
        val counts2 = FavoriteBadgeManager.refreshAllMonitoredFolders(context, postNotifications = false)
        assertEquals(1, counts2[fav.id])

        // Opening folder clears badge to 0
        FavoriteBadgeManager.markFolderSeenByPath(context, tempDir.absolutePath + "/")
        assertEquals(0, FavoriteBadgeManager.getUnseenCount(context, fav.id))
    }

    @Test
    fun `poll interval persists valid values and coerces invalid values to 15`() {
        assertEquals(15, FavoritesManager.getBadgePollIntervalMinutes(context))
        FavoritesManager.setBadgePollIntervalMinutes(context, 30)
        assertEquals(30, FavoritesManager.getBadgePollIntervalMinutes(context))
        FavoritesManager.setBadgePollIntervalMinutes(context, 60)
        assertEquals(60, FavoritesManager.getBadgePollIntervalMinutes(context))
        FavoritesManager.setBadgePollIntervalMinutes(context, 999)
        assertEquals(15, FavoritesManager.getBadgePollIntervalMinutes(context))
    }

    @Test
    fun `addFavorite returns merged item preserving existing id on path collision`() {
        val original = FavoritesManager.FavoriteItem(
            id = "original-uuid",
            path = tempDir.absolutePath,
            label = "Recordings",
            isFolder = true,
            isNetwork = false,
            showOnMainMenu = true,
            monitorNewFiles = false
        )
        val firstSaved = FavoritesManager.addFavorite(context, original)
        assertEquals("original-uuid", firstSaved.id)

        val reAdded = FavoritesManager.FavoriteItem(
            id = "discarded-uuid",
            path = tempDir.absolutePath,
            label = "Recordings",
            isFolder = true,
            isNetwork = false,
            isPinnedMobile = true,
            showOnMainMenu = true,
            monitorNewFiles = true,
            backgroundNotify = true
        )
        val merged = FavoritesManager.addFavorite(context, reAdded)
        assertEquals("original-uuid", merged.id)
        assertTrue(merged.isPinnedMobile)
        assertTrue(merged.monitorNewFiles)
        assertTrue(merged.backgroundNotify)
    }

    @Test
    fun `refresh persists lastScanAt, diagnostics detect missing folder, and markFavoriteSeen resets cleanly`() {
        assertEquals(0L, FavoriteBadgeManager.getLastScanAt(context))
        val fav = FavoritesManager.addFavorite(
            context,
            FavoritesManager.FavoriteItem(
                id = "fav-jemrec",
                path = tempDir.absolutePath,
                label = "JemRec",
                isFolder = true,
                isNetwork = false,
                showOnMainMenu = true,
                monitorNewFiles = true
            )
        )
        FavoriteBadgeManager.establishBaseline(context, fav)
        File(tempDir, "rec1.mp3").writeText("audio 1")

        val counts = FavoriteBadgeManager.refreshAllMonitoredFolders(context, postNotifications = false)
        assertEquals(1, counts[fav.id])
        assertTrue(FavoriteBadgeManager.getLastScanAt(context) > 0L)

        val diagsOk = FavoriteBadgeManager.getFolderDiagnostics(context)
        assertEquals(1, diagsOk.size)
        assertEquals(FavoriteBadgeManager.FolderAccessStatus.OK, diagsOk[0].status)

        // Mark as seen -> badge clears, then a subsequent recording triggers count = 1
        FavoriteBadgeManager.markFavoriteSeen(context, fav.id)
        assertEquals(0, FavoriteBadgeManager.getUnseenCount(context, fav.id))

        File(tempDir, "rec2.mp3").writeText("audio 2")
        val countsAfterSeen = FavoriteBadgeManager.refreshAllMonitoredFolders(context, postNotifications = false)
        assertEquals(1, countsAfterSeen[fav.id])

        // Delete directory -> diagnostics report MISSING_OR_UNMOUNTED
        tempDir.deleteRecursively()
        val diagsMissing = FavoriteBadgeManager.getFolderDiagnostics(context)
        assertEquals(FavoriteBadgeManager.FolderAccessStatus.MISSING_OR_UNMOUNTED, diagsMissing[0].status)
    }

    @Test
    fun `FavoriteBadgeNotifier ensureChannel creates enabled channel`() {
        FavoriteBadgeNotifier.ensureChannel(context)
        assertTrue(FavoriteBadgeNotifier.isChannelEnabled(context))
    }
}
