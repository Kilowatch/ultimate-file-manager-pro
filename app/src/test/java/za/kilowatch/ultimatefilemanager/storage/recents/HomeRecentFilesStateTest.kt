package za.kilowatch.ultimatefilemanager.storage.recents

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import za.kilowatch.ultimatefilemanager.indexing.recents.RecentFileItem
import za.kilowatch.ultimatefilemanager.indexing.recents.RecentFileSource
import za.kilowatch.ultimatefilemanager.storage.MainMenuViewModeManager

class HomeRecentFilesStateTest {

    private fun sampleItem(index: Int): RecentFileItem {
        return RecentFileItem(
            uriOrPath = "/storage/emulated/0/Download/file_$index.jpg",
            displayName = "file_$index.jpg",
            lastModified = 1_700_000_000_000L - index * 1_000L,
            volumeLabel = "Internal Storage",
            volumeId = "primary",
            source = RecentFileSource.FULL_FS,
            sizeBytes = 1024L * (index + 1),
            mimeType = "image/jpeg"
        )
    }

    @Test
    fun parseHomeRecentsCountInput_acceptsValidRangeAndTrimsWhitespace() {
        assertEquals(1, parseHomeRecentsCountInput("1"))
        assertEquals(5, parseHomeRecentsCountInput(" 5 "))
        assertEquals(42, parseHomeRecentsCountInput("42"))
        assertEquals(200, parseHomeRecentsCountInput("200"))
    }

    @Test
    fun parseHomeRecentsCountInput_rejectsBlankSignedNonNumericAndOutOfRange() {
        assertNull(parseHomeRecentsCountInput(""))
        assertNull(parseHomeRecentsCountInput("   "))
        assertNull(parseHomeRecentsCountInput("0"))
        assertNull(parseHomeRecentsCountInput("-1"))
        assertNull(parseHomeRecentsCountInput("+5"))
        assertNull(parseHomeRecentsCountInput("201"))
        assertNull(parseHomeRecentsCountInput("999999999999"))
        assertNull(parseHomeRecentsCountInput("abc"))
        assertNull(parseHomeRecentsCountInput("5.5"))
    }

    @Test
    fun clampHomeRecentsCount_boundsToSupportedRange() {
        assertEquals(HOME_RECENTS_MIN_COUNT, clampHomeRecentsCount(Int.MIN_VALUE))
        assertEquals(HOME_RECENTS_MIN_COUNT, clampHomeRecentsCount(0))
        assertEquals(HOME_RECENTS_DEFAULT_COUNT, clampHomeRecentsCount(5))
        assertEquals(HOME_RECENTS_MAX_COUNT, clampHomeRecentsCount(200))
        assertEquals(HOME_RECENTS_MAX_COUNT, clampHomeRecentsCount(Int.MAX_VALUE))
    }

    @Test
    fun computeHomeRecentsQueryLimit_addsDeletedBufferCappedAtMax() {
        assertEquals(16, computeHomeRecentsQueryLimit(1))
        assertEquals(20, computeHomeRecentsQueryLimit(5))
        assertEquals(65, computeHomeRecentsQueryLimit(50))
        assertEquals(HOME_RECENTS_MAX_COUNT, computeHomeRecentsQueryLimit(195))
        assertEquals(HOME_RECENTS_MAX_COUNT, computeHomeRecentsQueryLimit(200))
    }

    @Test
    fun resolveHomeRecentFilesState_returnsTrackingDisabledFirst() {
        val state = resolveHomeRecentFilesState(
            isTrackingEnabled = false,
            hasAccess = true,
            isLoading = false,
            items = listOf(sampleItem(1)),
            maxCount = 5
        )
        assertEquals(HomeRecentFilesState.TrackingDisabled, state)
    }

    @Test
    fun resolveHomeRecentFilesState_returnsPermissionRequiredEvenIfStaleItemsPassed() {
        val state = resolveHomeRecentFilesState(
            isTrackingEnabled = true,
            hasAccess = false,
            isLoading = false,
            items = listOf(sampleItem(1), sampleItem(2)),
            maxCount = 5
        )
        assertEquals(HomeRecentFilesState.PermissionRequired, state)
    }

    @Test
    fun resolveHomeRecentFilesState_returnsLoadingWhenEmptyAndLoading() {
        val state = resolveHomeRecentFilesState(
            isTrackingEnabled = true,
            hasAccess = true,
            isLoading = true,
            items = emptyList(),
            maxCount = 5
        )
        assertEquals(HomeRecentFilesState.Loading, state)
    }

    @Test
    fun resolveHomeRecentFilesState_returnsEmptyWhenLoadedWithNoItems() {
        val state = resolveHomeRecentFilesState(
            isTrackingEnabled = true,
            hasAccess = true,
            isLoading = false,
            items = emptyList(),
            maxCount = 5
        )
        assertEquals(HomeRecentFilesState.Empty, state)
    }

    @Test
    fun resolveHomeRecentFilesState_capsItemsToDefaultAndCustomCountsPreservingOrder() {
        val items = (1..25).map { sampleItem(it) }

        val defaultReady = resolveHomeRecentFilesState(
            isTrackingEnabled = true,
            hasAccess = true,
            isLoading = false,
            items = items
        ) as HomeRecentFilesState.Ready
        assertEquals(5, defaultReady.items.size)
        assertEquals("file_1.jpg", defaultReady.items.first().displayName)
        assertEquals("file_5.jpg", defaultReady.items.last().displayName)

        val singleReady = resolveHomeRecentFilesState(
            isTrackingEnabled = true,
            hasAccess = true,
            isLoading = false,
            items = items,
            maxCount = 1
        ) as HomeRecentFilesState.Ready
        assertEquals(1, singleReady.items.size)
        assertEquals("file_1.jpg", singleReady.items.first().displayName)

        val customReady = resolveHomeRecentFilesState(
            isTrackingEnabled = true,
            hasAccess = true,
            isLoading = false,
            items = items,
            maxCount = 15
        ) as HomeRecentFilesState.Ready
        assertEquals(15, customReady.items.size)
        assertEquals("file_15.jpg", customReady.items.last().displayName)

        val fewerThanCap = resolveHomeRecentFilesState(
            isTrackingEnabled = true,
            hasAccess = true,
            isLoading = false,
            items = items.take(3),
            maxCount = 20
        ) as HomeRecentFilesState.Ready
        assertEquals(3, fewerThanCap.items.size)
    }

    @Test
    fun mergeCategoryOrder_insertsMissingRecentFilesDirectlyAfterStorage() {
        val existingCustomOrder = listOf(
            MainMenuViewModeManager.CATEGORY_CONNECT,
            MainMenuViewModeManager.CATEGORY_STORAGE,
            MainMenuViewModeManager.CATEGORY_UTILITIES,
            MainMenuViewModeManager.CATEGORY_SETTINGS
        )
        val merged = MainMenuViewModeManager.mergeCategoryOrder(existingCustomOrder)
        val storageIdx = merged.indexOf(MainMenuViewModeManager.CATEGORY_STORAGE)
        val recentIdx = merged.indexOf(MainMenuViewModeManager.CATEGORY_RECENT_FILES)

        assertTrue(storageIdx >= 0)
        assertEquals(storageIdx + 1, recentIdx)
    }

    @Test
    fun mergeCategoryOrder_preservesExistingRecentFilesPositionAndFiltersBlanks() {
        val existingWithRecentAtEnd = listOf(
            MainMenuViewModeManager.CATEGORY_STORAGE,
            "",
            MainMenuViewModeManager.CATEGORY_CONNECT,
            MainMenuViewModeManager.CATEGORY_RECENT_FILES
        )
        val merged = MainMenuViewModeManager.mergeCategoryOrder(existingWithRecentAtEnd)
        assertEquals(2, merged.indexOf(MainMenuViewModeManager.CATEGORY_RECENT_FILES))
        assertTrue(merged.none { it.isBlank() })
    }

    @Test
    fun mergeVisibleCategoryOrder_preservesHiddenCategorySlotDuringReorder() {
        val previous = MainMenuViewModeManager.DEFAULT_CATEGORY_ORDER
        // Hide CATEGORY_RECENT_FILES (slot 1) and swap CONNECT/SYNC
        val visibleAfterDrag = listOf(
            MainMenuViewModeManager.CATEGORY_STORAGE,
            MainMenuViewModeManager.CATEGORY_SYNC,
            MainMenuViewModeManager.CATEGORY_CONNECT,
            MainMenuViewModeManager.CATEGORY_ORGANIZE,
            MainMenuViewModeManager.CATEGORY_UTILITIES,
            MainMenuViewModeManager.CATEGORY_SECURITY,
            MainMenuViewModeManager.CATEGORY_SETTINGS
        )
        val merged = MainMenuViewModeManager.mergeVisibleCategoryOrder(previous, visibleAfterDrag)
        assertEquals(1, merged.indexOf(MainMenuViewModeManager.CATEGORY_RECENT_FILES))
        assertEquals(2, merged.indexOf(MainMenuViewModeManager.CATEGORY_SYNC))
        assertEquals(3, merged.indexOf(MainMenuViewModeManager.CATEGORY_CONNECT))
    }

    @Test
    fun isHomeRecentFilesSupportedMode_allowsOnlyModernCategorizedAndCustomCanvas() {
        assertTrue(isHomeRecentFilesSupportedMode(MainMenuViewModeManager.ViewMode.MODERN_CATEGORIZED))
        assertTrue(isHomeRecentFilesSupportedMode(MainMenuViewModeManager.ViewMode.CUSTOM_CANVAS))
        assertTrue(!isHomeRecentFilesSupportedMode(MainMenuViewModeManager.ViewMode.LIST))
        assertTrue(!isHomeRecentFilesSupportedMode(MainMenuViewModeManager.ViewMode.GRID))
    }
}
