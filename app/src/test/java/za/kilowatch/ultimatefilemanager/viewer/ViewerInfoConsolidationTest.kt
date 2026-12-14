package za.kilowatch.ultimatefilemanager.viewer

import android.view.LayoutInflater
import android.view.View
import androidx.appcompat.app.AppCompatActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlertDialog
import za.kilowatch.ultimatefilemanager.R
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ViewerInfoConsolidationTest {

    @Test
    fun `viewer tools sheet excludes image_info and properties on mobile and tv`() {
        val activity = Robolectric.buildActivity(AppCompatActivity::class.java).setup().get()
        val imageFile = File(activity.cacheDir, "sample.jpg").apply { writeText("test") }

        val mobileIds = ViewerFileActionsHelper.buildSingleFileToolActions(
            activity = activity,
            file = imageFile,
            isTv = false,
            isNetwork = false,
            callbacks = ViewerFileActionsHelper.Callbacks()
        ).map { it.id }

        val tvIds = ViewerFileActionsHelper.buildSingleFileToolActions(
            activity = activity,
            file = imageFile,
            isTv = true,
            isNetwork = false,
            callbacks = ViewerFileActionsHelper.Callbacks()
        ).map { it.id }

        assertFalse(mobileIds.contains("image_info"))
        assertFalse(mobileIds.contains("properties"))
        assertFalse(tvIds.contains("image_info"))
        assertFalse(tvIds.contains("properties"))
    }

    @Test
    fun `viewer and slideshow overflow popups do not contain menuItemInfo`() {
        val activity = Robolectric.buildActivity(AppCompatActivity::class.java).setup().get()
        val inflater = LayoutInflater.from(activity)

        assertEquals(0, activity.resources.getIdentifier("menuItemInfo", "id", activity.packageName))

        val viewerPopup = inflater.inflate(R.layout.popup_viewer_options_menu, null)
        assertNotNull(viewerPopup.findViewById<View>(R.id.menuItemShare))

        val slideshowPopup = inflater.inflate(R.layout.popup_slideshow_options_menu, null)
        assertNotNull(slideshowPopup.findViewById<View>(R.id.dividerAfterPdf))
    }

    @Test
    fun `viewer and slideshow mobile and tv layouts expose accessible btnInfo`() {
        val activity = Robolectric.buildActivity(AppCompatActivity::class.java).setup().get()
        val inflater = LayoutInflater.from(activity)

        val layouts = listOf(
            R.layout.activity_image_viewer to false,
            R.layout.activity_image_viewer_tv to true,
            R.layout.activity_slideshow to false,
            R.layout.activity_slideshow_tv to true
        )

        for ((layoutRes, isTvLayout) in layouts) {
            val root = inflater.inflate(layoutRes, null)
            val btnInfo = root.findViewById<View>(R.id.btnInfo)
            assertNotNull("btnInfo missing in layout $layoutRes", btnInfo)
            assertTrue("btnInfo not clickable in $layoutRes", btnInfo.isClickable)
            assertTrue("btnInfo not focusable in $layoutRes", btnInfo.isFocusable)
            assertEquals(
                activity.getString(R.string.viewer_menu_info),
                btnInfo.contentDescription?.toString()
            )
            if (isTvLayout) {
                assertFalse("TV btnInfo should not be focusableInTouchMode", btnInfo.isFocusableInTouchMode)
            }
        }
    }

    @Test
    fun `ImageInfoDialog invokes onDismiss when closed`() {
        val activity = Robolectric.buildActivity(AppCompatActivity::class.java).setup().get()
        val file = File(activity.cacheDir, "info_test.jpg").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        var dismissed = false

        ImageInfoDialog.show(
            activity = activity,
            file = file,
            onDismiss = { dismissed = true }
        )

        // Drain main looper + IO extraction
        val deadline = System.currentTimeMillis() + 5000
        while (ShadowAlertDialog.getLatestDialog() == null && System.currentTimeMillis() < deadline) {
            shadowOf(activity.mainLooper).idle()
            Thread.yield()
        }

        val dialog = ShadowAlertDialog.getLatestDialog()
        assertNotNull("Expected ImageInfoDialog to be shown", dialog)
        dialog!!.dismiss()
        shadowOf(activity.mainLooper).idle()
        assertTrue("Expected onDismiss callback to be invoked", dismissed)
    }
}
