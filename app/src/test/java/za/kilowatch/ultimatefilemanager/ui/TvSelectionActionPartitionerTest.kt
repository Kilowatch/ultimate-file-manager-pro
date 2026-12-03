package za.kilowatch.ultimatefilemanager.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import za.kilowatch.ultimatefilemanager.storage.FileToolsBottomSheet

class TvSelectionActionPartitionerTest {

    private fun action(id: String, label: String = id): FileToolsBottomSheet.ActionItem =
        FileToolsBottomSheet.ActionItem(
            id = id,
            label = label,
            defaultIconRes = 0,
            customIconId = "toolbar_$id",
            action = {}
        )

    @Test
    fun zeroSelection_returnsEmptyBarAndDrawer() {
        val result = TvSelectionActionPartitioner.partition(
            items = listOf(action("copy"), action("move"), action("delete"), action("share")),
            selectedCount = 0,
            isTwinWindow = false
        )
        assertTrue(result.primaryBarActions.isEmpty())
        assertTrue(result.drawerSections.isEmpty())
        assertFalse(result.hasDrawerActions)
    }

    @Test
    fun singleItemFullScreen_placesPrimaryActionsOnBarAndCategorizesSecondary() {
        val items = listOf(
            action("invert_selection"),
            action("copy"),
            action("move"),
            action("rename"),
            action("delete"),
            action("share"),
            action("copy_encrypt"),
            action("hide"),
            action("image_compress"),
            action("checksum"),
            action("properties")
        )

        val result = TvSelectionActionPartitioner.partition(
            items = items,
            selectedCount = 1,
            isTwinWindow = false
        )

        assertEquals(
            listOf("copy", "move", "rename", "delete"),
            result.primaryBarActions.keys.toList()
        )
        assertTrue(result.primaryBarActions["delete"]!!.isDanger)
        assertFalse(result.primaryBarActions["copy"]!!.isDanger)

        val byCat = result.drawerSections.associate { it.category to it.actions.map { a -> a.id } }
        assertEquals(listOf("invert_selection", "share"), byCat[TvActionCategory.SELECTION_AND_FILE])
        assertEquals(listOf("copy_encrypt", "hide"), byCat[TvActionCategory.PRIVACY_AND_VAULT])
        assertEquals(listOf("image_compress"), byCat[TvActionCategory.ARCHIVE_AND_MEDIA])
        assertEquals(listOf("checksum", "properties"), byCat[TvActionCategory.TOOLS_AND_UTILITIES])
        assertTrue(result.hasDrawerActions)
    }

    @Test
    fun multiItemSelection_excludesRenameCompletely_noBatchRenameOnTv() {
        val items = listOf(
            action("copy"),
            action("move"),
            action("rename"),
            action("delete"),
            action("compress")
        )

        val result = TvSelectionActionPartitioner.partition(
            items = items,
            selectedCount = 3,
            isTwinWindow = false
        )

        assertNull(result.primaryBarActions["rename"])
        val allDrawerIds = result.drawerSections.flatMap { it.actions }.map { it.id }
        assertFalse("Rename must never appear in TV drawer for multi-selection", "rename" in allDrawerIds)
        assertEquals(listOf("copy", "move", "delete"), result.primaryBarActions.keys.toList())
    }

    @Test
    fun perFileTypeParity_jpgShowsImageTools_txtOmitsThem() {
        val jpgItems = listOf(action("copy"), action("delete"), action("image_compress"), action("retrigger_thumbnails"))
        val txtItems = listOf(action("copy"), action("delete"), action("open_with"), action("properties"))

        val jpgResult = TvSelectionActionPartitioner.partition(jpgItems, selectedCount = 1, isTwinWindow = false)
        val txtResult = TvSelectionActionPartitioner.partition(txtItems, selectedCount = 1, isTwinWindow = false)

        val jpgDrawerIds = jpgResult.drawerSections.flatMap { it.actions }.map { it.id }
        val txtDrawerIds = txtResult.drawerSections.flatMap { it.actions }.map { it.id }

        assertTrue("image_compress" in jpgDrawerIds)
        assertTrue("retrigger_thumbnails" in jpgDrawerIds)
        assertFalse("image_compress" in txtDrawerIds)
        assertTrue("open_with" in txtDrawerIds)
        assertTrue("properties" in txtDrawerIds)
    }

    @Test
    fun twinWindow_condensesTopBarAndRoutesSelectAllRenameCompareToDrawer() {
        val selectAll = TvSelectionAction(
            id = TvSelectionActionPartitioner.ID_SELECT_ALL,
            label = "Select All",
            defaultIconRes = 0,
            customIconId = "toolbar_select_all",
            category = TvActionCategory.SELECTION_AND_FILE,
            action = {}
        )
        val items = listOf(
            action("copy"),
            action("move"),
            action("rename"),
            action("delete"),
            action("compare_twin")
        )

        val result = TvSelectionActionPartitioner.partition(
            items = items,
            selectedCount = 1,
            isTwinWindow = true,
            selectAllAction = selectAll
        )

        assertEquals(listOf("copy", "move", "delete"), result.primaryBarActions.keys.toList())
        val selectionSection = result.drawerSections.first { it.category == TvActionCategory.SELECTION_AND_FILE }
        assertEquals(listOf("select_all", "rename", "compare_twin"), selectionSection.actions.map { it.id })
    }

    @Test
    fun noSecondaryActions_hidesDrawerAndOmitsEmptyCategories() {
        val items = listOf(action("copy"), action("delete"))
        val result = TvSelectionActionPartitioner.partition(
            items = items,
            selectedCount = 1,
            isTwinWindow = false
        )
        assertFalse(result.hasDrawerActions)
        assertTrue(result.drawerSections.isEmpty())
    }
}
