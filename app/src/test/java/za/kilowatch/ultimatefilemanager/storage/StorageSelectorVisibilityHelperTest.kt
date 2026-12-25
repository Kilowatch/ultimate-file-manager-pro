package za.kilowatch.ultimatefilemanager.storage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StorageSelectorVisibilityHelperTest {

    @Test
    fun `shouldShowDropdown is false for 0 or 1 physical locations and true for 2+`() {
        assertFalse(StorageSelectorVisibilityHelper.shouldShowDropdown(-1))
        assertFalse(StorageSelectorVisibilityHelper.shouldShowDropdown(0))
        assertFalse(StorageSelectorVisibilityHelper.shouldShowDropdown(1))
        assertTrue(StorageSelectorVisibilityHelper.shouldShowDropdown(2))
        assertTrue(StorageSelectorVisibilityHelper.shouldShowDropdown(3))
    }

    @Test
    fun `reconcileSelection with 0 locations hides dropdown and clears active selection`() {
        val result = StorageSelectorVisibilityHelper.reconcileSelection(
            previousOptionIds = listOf("/storage/emulated/0"),
            newOptionIds = emptyList(),
            currentActiveId = "/storage/emulated/0",
            distinctPhysicalCount = 0
        )

        assertTrue(result.listChanged)
        assertTrue(result.selectionChanged)
        assertNull(result.nextActiveId)
        assertFalse(result.shouldShowDropdown)
    }

    @Test
    fun `reconcileSelection with 1 location hides dropdown and auto-selects sole location`() {
        val result = StorageSelectorVisibilityHelper.reconcileSelection(
            previousOptionIds = emptyList(),
            newOptionIds = listOf("/storage/emulated/0"),
            currentActiveId = "",
            distinctPhysicalCount = 1
        )

        assertTrue(result.listChanged)
        assertTrue(result.selectionChanged)
        assertEquals("/storage/emulated/0", result.nextActiveId)
        assertFalse(result.shouldShowDropdown)
    }

    @Test
    fun `reconcileSelection with synthetic All entry and only 1 physical location still hides dropdown`() {
        val result = StorageSelectorVisibilityHelper.reconcileSelection(
            previousOptionIds = emptyList(),
            newOptionIds = listOf("__ALL__", "/storage/emulated/0"),
            currentActiveId = "/storage/emulated/0",
            distinctPhysicalCount = 1
        )

        assertFalse(result.shouldShowDropdown)
        assertEquals("/storage/emulated/0", result.nextActiveId)
        assertFalse(result.selectionChanged)
    }

    @Test
    fun `reconcileSelection on live mount 1 to 2 shows dropdown and preserves current selection`() {
        val result = StorageSelectorVisibilityHelper.reconcileSelection(
            previousOptionIds = listOf("/storage/emulated/0"),
            newOptionIds = listOf("__ALL__", "/storage/emulated/0", "/storage/USB1"),
            currentActiveId = "/storage/emulated/0",
            distinctPhysicalCount = 2
        )

        assertTrue(result.listChanged)
        assertFalse(result.selectionChanged)
        assertEquals("/storage/emulated/0", result.nextActiveId)
        assertTrue(result.shouldShowDropdown)
    }

    @Test
    fun `reconcileSelection on live unmount 2 to 1 of inactive drive hides dropdown and preserves active`() {
        val result = StorageSelectorVisibilityHelper.reconcileSelection(
            previousOptionIds = listOf("/storage/emulated/0", "/storage/USB1"),
            newOptionIds = listOf("/storage/emulated/0"),
            currentActiveId = "/storage/emulated/0",
            distinctPhysicalCount = 1
        )

        assertTrue(result.listChanged)
        assertFalse(result.selectionChanged)
        assertEquals("/storage/emulated/0", result.nextActiveId)
        assertFalse(result.shouldShowDropdown)
    }

    @Test
    fun `reconcileSelection on live unmount 2 to 1 of active drive hides dropdown and falls back to remaining`() {
        val result = StorageSelectorVisibilityHelper.reconcileSelection(
            previousOptionIds = listOf("/storage/emulated/0", "/storage/USB1"),
            newOptionIds = listOf("/storage/emulated/0"),
            currentActiveId = "/storage/USB1",
            distinctPhysicalCount = 1
        )

        assertTrue(result.listChanged)
        assertTrue(result.selectionChanged)
        assertEquals("/storage/emulated/0", result.nextActiveId)
        assertFalse(result.shouldShowDropdown)
    }

    @Test
    fun `reconcileSelection on live unmount 2 to 1 when All Local Storages was active falls back to remaining`() {
        val result = StorageSelectorVisibilityHelper.reconcileSelection(
            previousOptionIds = listOf("__ALL__", "/storage/emulated/0", "/storage/USB1"),
            newOptionIds = listOf("/storage/emulated/0"),
            currentActiveId = "__ALL__",
            distinctPhysicalCount = 1
        )

        assertTrue(result.listChanged)
        assertTrue(result.selectionChanged)
        assertEquals("/storage/emulated/0", result.nextActiveId)
        assertFalse(result.shouldShowDropdown)
    }

    @Test
    fun `reconcileSelection on unchanged resume refresh reports no list or selection change`() {
        val result = StorageSelectorVisibilityHelper.reconcileSelection(
            previousOptionIds = listOf("/storage/emulated/0", "saf://doc1"),
            newOptionIds = listOf("/storage/emulated/0", "saf://doc1"),
            currentActiveId = "saf://doc1",
            distinctPhysicalCount = 2
        )

        assertFalse(result.listChanged)
        assertFalse(result.selectionChanged)
        assertEquals("saf://doc1", result.nextActiveId)
        assertTrue(result.shouldShowDropdown)
    }
}
