package za.kilowatch.ultimatefilemanager.support

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ClickLayoutResourceLoadStallTest {

    @Test
    fun identifiesSonyBraviaClickLayoutResourceLoadStall() {
        val topFrame = StackTraceElement(
            "android.content.res.AssetManager",
            "nativeOpenXmlAsset",
            null,
            -2
        )
        val stackTrace = arrayOf(
            topFrame,
            StackTraceElement("android.content.res.AssetManager", "openXmlBlockAsset", "AssetManager.java", 1126),
            StackTraceElement("android.content.res.ResourcesImpl", "loadXmlResourceParser", "ResourcesImpl.java", 1251),
            StackTraceElement("android.content.res.Resources", "loadXmlResourceParser", "Resources.java", 2574),
            StackTraceElement("android.content.res.Resources", "loadXmlResourceParser", "Resources.java", 2550),
            StackTraceElement("android.content.res.Resources", "getLayout", "Resources.java", 1263),
            StackTraceElement("android.view.LayoutInflater", "inflate", "LayoutInflater.java", 536),
            StackTraceElement("android.view.LayoutInflater", "inflate", "LayoutInflater.java", 485),
            StackTraceElement(
                "za.kilowatch.ultimatefilemanager.network.NetworkBrowserActivity",
                "l0",
                "r8-map-id-f309578e7d99633e330984f5203a2cf29bca154ee8f906761e51f175d512a346",
                11
            ),
            StackTraceElement("zu6", "onClick", "r8-map-id-f309578e7d99633e330984f5203a2cf29bca154ee8f906761e51f175d512a346", 203),
            StackTraceElement("android.view.View", "performClick", "View.java", 7659),
            StackTraceElement("com.google.android.material.button.MaterialButton", "performClick", "MaterialButton.java", 20),
            StackTraceElement("android.view.View", "performClickInternal", "View.java", 7636),
            StackTraceElement("android.view.View", "onKeyUp", "View.java", 16403),
            StackTraceElement("android.widget.TextView", "onKeyUp", "TextView.java", 9616),
            StackTraceElement(
                "za.kilowatch.ultimatefilemanager.network.NetworkBrowserActivity",
                "dispatchKeyEvent",
                "r8-map-id-f309578e7d99633e330984f5203a2cf29bca154ee8f906761e51f175d512a346",
                22
            ),
            StackTraceElement("android.os.Looper", "loop", "Looper.java", 294),
            StackTraceElement("android.app.ActivityThread", "main", "ActivityThread.java", 8177)
        )

        assertTrue(CrashReportManager.isClickLayoutResourceLoadStall(topFrame, stackTrace))
    }

    @Test
    fun ignoresRecyclerViewDrawableAssetLoadStall() {
        val topFrame = StackTraceElement(
            "android.content.res.AssetManager",
            "nativeOpenXmlAsset",
            null,
            -2
        )
        val stackTrace = arrayOf(
            topFrame,
            StackTraceElement("android.content.res.AssetManager", "openXmlBlockAsset", "AssetManager.java", 1126),
            StackTraceElement("android.content.res.Resources", "getLayout", "Resources.java", 1263),
            StackTraceElement("android.view.LayoutInflater", "inflate", "LayoutInflater.java", 536),
            StackTraceElement("androidx.recyclerview.widget.RecyclerView\$Adapter", "createViewHolder", "RecyclerView.java", 7000),
            StackTraceElement("android.view.View", "performClick", "View.java", 7659)
        )

        assertFalse(CrashReportManager.isClickLayoutResourceLoadStall(topFrame, stackTrace))
    }

    @Test
    fun ignoresStackWithAppBusinessLogicFrame() {
        val topFrame = StackTraceElement("android.content.res.AssetManager", "nativeOpenXmlAsset", null, -2)
        val stackTrace = arrayOf(
            topFrame,
            StackTraceElement("android.content.res.Resources", "getLayout", "Resources.java", 1263),
            StackTraceElement("android.view.LayoutInflater", "inflate", "LayoutInflater.java", 536),
            StackTraceElement("za.kilowatch.ultimatefilemanager.network.SmbShareClient", "listFiles", "SmbShareClient.kt", 120),
            StackTraceElement("android.view.View", "performClick", "View.java", 7659)
        )

        assertFalse(CrashReportManager.isClickLayoutResourceLoadStall(topFrame, stackTrace))
    }

    @Test
    fun ignoresStackWithBlockingPrimitive() {
        val topFrame = StackTraceElement("android.content.res.AssetManager", "nativeOpenXmlAsset", null, -2)
        val stackTrace = arrayOf(
            topFrame,
            StackTraceElement("android.os.BinderProxy", "transactNative", null, -2),
            StackTraceElement("android.content.res.Resources", "getLayout", "Resources.java", 1263),
            StackTraceElement("android.view.LayoutInflater", "inflate", "LayoutInflater.java", 536),
            StackTraceElement("za.kilowatch.ultimatefilemanager.network.NetworkBrowserActivity", "showSortDialog", "NetworkBrowserActivity.kt", 4322),
            StackTraceElement("android.view.View", "performClick", "View.java", 7659)
        )

        assertFalse(CrashReportManager.isClickLayoutResourceLoadStall(topFrame, stackTrace))
    }
}
