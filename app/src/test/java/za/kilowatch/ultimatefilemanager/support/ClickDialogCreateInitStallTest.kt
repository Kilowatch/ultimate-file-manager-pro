package za.kilowatch.ultimatefilemanager.support

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ClickDialogCreateInitStallTest {

    @Test
    fun identifiesTclSmartTvObfuscatedClickDialogCreateInitStall() {
        val mapId = "r8-map-id-15a1a19c7c875c399b036af2e756d133f06df297dcb28465d746e64726387805"
        val topFrame = StackTraceElement("i70", "<init>", mapId, 11)
        val stackTrace = arrayOf(
            topFrame,
            StackTraceElement("ro1", "<init>", mapId, 31),
            StackTraceElement("hx", "<init>", mapId, 23),
            StackTraceElement("wn", "<init>", mapId, 5),
            StackTraceElement("vn", "create", mapId, 9),
            StackTraceElement("f56", "create", mapId, 1),
            StackTraceElement("ay3", "n", mapId, 404),
            StackTraceElement("ay3", "i", mapId, 151),
            StackTraceElement("ac8", "invoke", mapId, 231),
            StackTraceElement("hc0", "onClick", mapId, 779),
            StackTraceElement("android.view.View", "performClick", "View.java", 7448),
            StackTraceElement("android.view.View", "performClickInternal", "View.java", 7425),
            StackTraceElement("android.view.View", "onKeyUp", "View.java", 15066),
            StackTraceElement("android.os.Looper", "loop", "Looper.java", 200),
            StackTraceElement("android.app.ActivityThread", "main", "ActivityThread.java", 7848)
        )

        assertTrue(CrashReportManager.isClickDialogCreateInitStall(topFrame, stackTrace))
    }

    @Test
    fun identifiesUnobfuscatedMaterialAlertDialogCreateInitStall() {
        val topFrame = StackTraceElement(
            "androidx.activity.OnBackPressedDispatcher",
            "<init>",
            "OnBackPressedDispatcher.kt",
            67
        )
        val stackTrace = arrayOf(
            topFrame,
            StackTraceElement("androidx.activity.ComponentDialog", "<init>", "ComponentDialog.kt", 93),
            StackTraceElement("androidx.appcompat.app.AppCompatDialog", "<init>", "AppCompatDialog.java", 55),
            StackTraceElement("androidx.appcompat.app.AlertDialog", "<init>", "AlertDialog.java", 98),
            StackTraceElement("androidx.appcompat.app.AlertDialog\$Builder", "create", "AlertDialog.java", 982),
            StackTraceElement("com.google.android.material.dialog.MaterialAlertDialogBuilder", "create", "MaterialAlertDialogBuilder.java", 156),
            StackTraceElement("za.kilowatch.ultimatefilemanager.storage.FileBrowserActivity", "showDeleteDialog", "FileBrowserActivity.kt", 1234),
            StackTraceElement("za.kilowatch.ultimatefilemanager.storage.FileBrowserActivity\$setupClick\$1", "onClick", "FileBrowserActivity.kt", 1200),
            StackTraceElement("android.view.View", "performClick", "View.java", 7448),
            StackTraceElement("android.os.Looper", "loop", "Looper.java", 200),
            StackTraceElement("android.app.ActivityThread", "main", "ActivityThread.java", 7848)
        )

        assertTrue(CrashReportManager.isClickDialogCreateInitStall(topFrame, stackTrace))
    }

    @Test
    fun ignoresRecyclerViewClickDialogCreateStall() {
        val topFrame = StackTraceElement("i70", "<init>", "r8", 11)
        val stackTrace = arrayOf(
            topFrame,
            StackTraceElement("ro1", "<init>", "r8", 31),
            StackTraceElement("hx", "<init>", "r8", 23),
            StackTraceElement("wn", "<init>", "r8", 5),
            StackTraceElement("vn", "create", "r8", 9),
            StackTraceElement("f56", "create", "r8", 1),
            StackTraceElement("androidx.recyclerview.widget.RecyclerView\$Adapter", "onBindViewHolder", "RecyclerView.java", 7000),
            StackTraceElement("hc0", "onClick", "r8", 779),
            StackTraceElement("android.view.View", "performClick", "View.java", 7448),
            StackTraceElement("android.os.Looper", "loop", "Looper.java", 200)
        )

        assertFalse(CrashReportManager.isClickDialogCreateInitStall(topFrame, stackTrace))
    }

    @Test
    fun ignoresStackWithAppBusinessLogicFrame() {
        val topFrame = StackTraceElement("androidx.activity.OnBackPressedDispatcher", "<init>", "OnBackPressedDispatcher.kt", 67)
        val stackTrace = arrayOf(
            topFrame,
            StackTraceElement("androidx.activity.ComponentDialog", "<init>", "ComponentDialog.kt", 93),
            StackTraceElement("androidx.appcompat.app.AppCompatDialog", "<init>", "AppCompatDialog.java", 55),
            StackTraceElement("androidx.appcompat.app.AlertDialog", "<init>", "AlertDialog.java", 98),
            StackTraceElement("androidx.appcompat.app.AlertDialog\$Builder", "create", "AlertDialog.java", 982),
            StackTraceElement("za.kilowatch.ultimatefilemanager.network.SmbShareClient", "connect", "SmbShareClient.kt", 88),
            StackTraceElement("hc0", "onClick", "r8", 779),
            StackTraceElement("android.view.View", "performClick", "View.java", 7448),
            StackTraceElement("android.os.Looper", "loop", "Looper.java", 200)
        )

        assertFalse(CrashReportManager.isClickDialogCreateInitStall(topFrame, stackTrace))
    }

    @Test
    fun ignoresStackWithBlockingPrimitive() {
        val topFrame = StackTraceElement("i70", "<init>", "r8", 11)
        val stackTrace = arrayOf(
            topFrame,
            StackTraceElement("ro1", "<init>", "r8", 31),
            StackTraceElement("hx", "<init>", "r8", 23),
            StackTraceElement("wn", "<init>", "r8", 5),
            StackTraceElement("vn", "create", "r8", 9),
            StackTraceElement("f56", "create", "r8", 1),
            StackTraceElement("java.io.FileInputStream", "readBytes", null, -2),
            StackTraceElement("hc0", "onClick", "r8", 779),
            StackTraceElement("android.view.View", "performClick", "View.java", 7448),
            StackTraceElement("android.os.Looper", "loop", "Looper.java", 200)
        )

        assertFalse(CrashReportManager.isClickDialogCreateInitStall(topFrame, stackTrace))
    }

    @Test
    fun ignoresObfuscatedSingleCreateNonDialogConstructor() {
        val topFrame = StackTraceElement("a", "<init>", "r8", 1)
        val stackTrace = arrayOf(
            topFrame,
            StackTraceElement("b", "<init>", "r8", 2),
            StackTraceElement("c", "<init>", "r8", 3),
            StackTraceElement("d", "create", "r8", 4),
            StackTraceElement("e", "onClick", "r8", 5),
            StackTraceElement("android.view.View", "performClick", "View.java", 7448),
            StackTraceElement("android.os.Looper", "loop", "Looper.java", 200)
        )

        assertFalse(CrashReportManager.isClickDialogCreateInitStall(topFrame, stackTrace))
    }
}
