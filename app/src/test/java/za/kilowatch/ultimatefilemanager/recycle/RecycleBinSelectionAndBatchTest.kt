package za.kilowatch.ultimatefilemanager.recycle

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Regression tests for Recycle Bin multi-selection checkbox behaviour (Issue #83),
 * TV header icon focus contrast, and [BatchOperationResult] partial-failure counts.
 */
class RecycleBinSelectionAndBatchTest {

    private companion object {
        const val ANDROID_NS = "http://schemas.android.com/apk/res/android"
        const val APP_NS = "http://schemas.android.com/apk/res-auto"
    }

    private fun resolveResFile(relativePath: String): File {
        val candidates = listOf(
            File("app/src/main/res/$relativePath"),
            File("src/main/res/$relativePath")
        )
        return candidates.firstOrNull { it.exists() }
            ?: error("Could not locate $relativePath from ${File(".").absolutePath}")
    }

    private fun findElementById(file: File, viewId: String): Element? {
        val factory = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
        val doc = factory.newDocumentBuilder().parse(file)
        val nodes = doc.getElementsByTagName("*")
        for (i in 0 until nodes.length) {
            val el = nodes.item(i) as? Element ?: continue
            val idAttr = el.getAttributeNS(ANDROID_NS, "id")
            if (idAttr == "@+id/$viewId" || idAttr == "@id/$viewId") {
                return el
            }
        }
        return null
    }

    @Test
    fun mobileItemCheckboxMustNotInterceptClicksOrFocus() {
        val layout = resolveResFile("layout/item_recycle_bin.xml")
        val checkSelect = findElementById(layout, "checkSelect")
        assertNotNull("checkSelect not found in item_recycle_bin.xml", checkSelect)
        assertEquals(
            "checkSelect in item_recycle_bin.xml must set android:clickable=\"false\" so taps reach the row",
            "false",
            checkSelect!!.getAttributeNS(ANDROID_NS, "clickable")
        )
        assertEquals(
            "checkSelect in item_recycle_bin.xml must set android:focusable=\"false\"",
            "false",
            checkSelect.getAttributeNS(ANDROID_NS, "focusable")
        )
    }

    @Test
    fun tvItemCheckboxMustNotInterceptClicksOrFocusAndDuplicatesParentState() {
        val layout = resolveResFile("layout/item_recycle_bin_tv.xml")
        val checkSelect = findElementById(layout, "checkSelect")
        assertNotNull("checkSelect not found in item_recycle_bin_tv.xml", checkSelect)
        assertEquals("false", checkSelect!!.getAttributeNS(ANDROID_NS, "clickable"))
        assertEquals("false", checkSelect.getAttributeNS(ANDROID_NS, "focusable"))
        assertEquals("true", checkSelect.getAttributeNS(ANDROID_NS, "duplicateParentState"))
        assertEquals("@color/selector_tv_checkbox_tint", checkSelect.getAttributeNS(ANDROID_NS, "buttonTint"))
    }

    @Test
    fun tvHeaderActionIconsUseFocusAwareTintSelector() {
        val layout = resolveResFile("layout/activity_recycle_bin_tv.xml")
        for (buttonId in listOf("btnClearAll", "btnDeleteRules", "btnSettings")) {
            val btn = findElementById(layout, buttonId)
            assertNotNull("$buttonId not found in activity_recycle_bin_tv.xml", btn)
            assertEquals(
                "$buttonId must use @color/tv_button_text_selector for focused icon contrast",
                "@color/tv_button_text_selector",
                btn!!.getAttributeNS(APP_NS, "tint")
            )
        }
    }

    @Test
    fun batchOperationResultTracksFullSuccess() {
        val result = BatchOperationResult(
            succeededIds = listOf(10L, 20L, 30L),
            failedIds = emptyList()
        )
        assertEquals(3, result.succeededCount)
        assertEquals(0, result.failedCount)
        assertEquals(3, result.totalCount)
    }

    @Test
    fun batchOperationResultTracksPartialFailure() {
        val result = BatchOperationResult(
            succeededIds = listOf(10L, 30L),
            failedIds = listOf(20L)
        )
        assertEquals(2, result.succeededCount)
        assertEquals(1, result.failedCount)
        assertEquals(3, result.totalCount)
        assertEquals(listOf(20L), result.failedIds)
    }

    @Test
    fun selectionStateTracksMultipleItemsAndRetainsFailedIds() {
        val state = RecycleBinSelectionState()
        state.enterSelectionMode(1L)
        state.toggleSelection(2L)
        state.toggleSelection(3L)

        assertTrue(state.isSelectionMode)
        assertEquals(3, state.getSelectedCount())
        assertEquals(setOf(1L, 2L, 3L), state.getSelectedIds())

        // Simulate partial failure retaining only failed ID 2L
        state.setSelectedIds(listOf(2L))
        assertTrue(state.isSelectionMode)
        assertEquals(1, state.getSelectedCount())
        assertEquals(setOf(2L), state.getSelectedIds())

        // Toggling the last selected item exits selection mode
        state.toggleSelection(2L)
        assertFalse(state.isSelectionMode)
        assertEquals(0, state.getSelectedCount())
    }

    @Test
    fun pruneSelectionExitsSelectionModeWhenAllSelectedItemsRemoved() {
        val state = RecycleBinSelectionState()
        state.selectAll(listOf(10L, 20L, 30L))
        assertTrue(state.isSelectionMode)

        // Removing 10L & 30L keeps 20L selected
        assertTrue(state.pruneSelection(setOf(20L, 40L)))
        assertTrue(state.isSelectionMode)
        assertEquals(setOf(20L), state.getSelectedIds())

        // Removing 20L exits selection mode
        assertTrue(state.pruneSelection(setOf(40L)))
        assertFalse(state.isSelectionMode)
        assertEquals(0, state.getSelectedCount())
    }
}
