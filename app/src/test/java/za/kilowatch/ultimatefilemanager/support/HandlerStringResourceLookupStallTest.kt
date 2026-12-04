package za.kilowatch.ultimatefilemanager.support

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HandlerStringResourceLookupStallTest {

    @Test
    fun identifiesHaierMatrixTvObfuscatedStringBlockGetSequenceStall() {
        val mapId = "r8-map-id-15a1a19c7c875c399b036af2e756d133f06df297dcb28465d746e64726387805"
        val topFrame = StackTraceElement(
            "android.content.res.StringBlock",
            "getSequence",
            "StringBlock.java",
            105
        )
        val stackTrace = arrayOf(
            topFrame,
            StackTraceElement("android.content.res.ApkAssets", "getStringFromPool", "ApkAssets.java", 353),
            StackTraceElement("android.content.res.AssetManager", "getPooledStringForCookie", "AssetManager.java", 871),
            StackTraceElement("android.content.res.AssetManager", "getResourceValue", "AssetManager.java", 566),
            StackTraceElement("android.content.res.AssetManager", "getResourceText", "AssetManager.java", 585),
            StackTraceElement("android.content.res.Resources", "getText", "Resources.java", 450),
            StackTraceElement("android.content.res.Resources", "getString", "Resources.java", 548),
            StackTraceElement("android.content.res.Resources", "getString", "Resources.java", 572),
            StackTraceElement("android.content.Context", "getString", "Context.java", 916),
            StackTraceElement("jk3", "b", mapId, 99),
            StackTraceElement("ofa", "invoke", mapId, 13),
            StackTraceElement("x1", "run", mapId, 573),
            StackTraceElement("android.os.Handler", "handleCallback", "Handler.java", 958),
            StackTraceElement("android.os.Handler", "dispatchMessage", "Handler.java", 99),
            StackTraceElement("android.os.Looper", "loopOnce", "Looper.java", 205),
            StackTraceElement("android.os.Looper", "loop", "Looper.java", 294),
            StackTraceElement("android.app.ActivityThread", "main", "ActivityThread.java", 8177)
        )

        assertTrue(CrashReportManager.isHandlerStringResourceLookupStall(topFrame, stackTrace))
    }

    @Test
    fun identifiesUnobfuscatedActivityTransferProgressGetStringStall() {
        val topFrame = StackTraceElement(
            "android.content.res.ApkAssets",
            "getStringFromPool",
            "ApkAssets.java",
            353
        )
        val stackTrace = arrayOf(
            topFrame,
            StackTraceElement("android.content.res.AssetManager", "getPooledStringForCookie", "AssetManager.java", 871),
            StackTraceElement("android.content.res.AssetManager", "getResourceValue", "AssetManager.java", 566),
            StackTraceElement("android.content.res.Resources", "getText", "Resources.java", 450),
            StackTraceElement("android.content.res.Resources", "getString", "Resources.java", 548),
            StackTraceElement("android.content.Context", "getString", "Context.java", 916),
            StackTraceElement("za.kilowatch.ultimatefilemanager.storage.FileBrowserActivity\$paste\$ui\$1", "onProgress", "FileBrowserActivity.kt", 5564),
            StackTraceElement("x1", "run", "Handler.kt", 12),
            StackTraceElement("android.os.Handler", "handleCallback", "Handler.java", 958),
            StackTraceElement("android.os.Looper", "loopOnce", "Looper.java", 205)
        )

        assertTrue(CrashReportManager.isHandlerStringResourceLookupStall(topFrame, stackTrace))
    }

    @Test
    fun ignoresStackWithAppBusinessLogicFrame() {
        val topFrame = StackTraceElement(
            "android.content.res.StringBlock",
            "getSequence",
            "StringBlock.java",
            105
        )
        val stackTrace = arrayOf(
            topFrame,
            StackTraceElement("android.content.res.Resources", "getString", "Resources.java", 548),
            StackTraceElement("android.content.Context", "getString", "Context.java", 916),
            StackTraceElement("za.kilowatch.ultimatefilemanager.network.SmbShareClient", "connect", "SmbShareClient.kt", 88),
            StackTraceElement("x1", "run", "r8", 573),
            StackTraceElement("android.os.Handler", "handleCallback", "Handler.java", 958),
            StackTraceElement("android.os.Looper", "loopOnce", "Looper.java", 205)
        )

        assertFalse(CrashReportManager.isHandlerStringResourceLookupStall(topFrame, stackTrace))
    }

    @Test
    fun ignoresStackWithBlockingPrimitive() {
        val topFrame = StackTraceElement(
            "android.content.res.StringBlock",
            "getSequence",
            "StringBlock.java",
            105
        )
        val stackTrace = arrayOf(
            topFrame,
            StackTraceElement("android.content.res.Resources", "getString", "Resources.java", 548),
            StackTraceElement("android.content.Context", "getString", "Context.java", 916),
            StackTraceElement("java.io.FileInputStream", "readBytes", null, -2),
            StackTraceElement("x1", "run", "r8", 573),
            StackTraceElement("android.os.Handler", "handleCallback", "Handler.java", 958)
        )

        assertFalse(CrashReportManager.isHandlerStringResourceLookupStall(topFrame, stackTrace))
    }

    @Test
    fun ignoresStackWithoutHandlerHandleCallback() {
        val topFrame = StackTraceElement(
            "android.content.res.StringBlock",
            "getSequence",
            "StringBlock.java",
            105
        )
        val stackTrace = arrayOf(
            topFrame,
            StackTraceElement("android.content.res.Resources", "getString", "Resources.java", 548),
            StackTraceElement("android.content.Context", "getString", "Context.java", 916),
            StackTraceElement("android.view.View", "performClick", "View.java", 7448),
            StackTraceElement("android.os.Looper", "loopOnce", "Looper.java", 205)
        )

        assertFalse(CrashReportManager.isHandlerStringResourceLookupStall(topFrame, stackTrace))
    }

    @Test
    fun ignoresUnrelatedTopFrame() {
        val topFrame = StackTraceElement(
            "java.lang.StringBuilder",
            "append",
            "StringBuilder.java",
            173
        )
        val stackTrace = arrayOf(
            topFrame,
            StackTraceElement("android.content.res.Resources", "getString", "Resources.java", 548),
            StackTraceElement("android.content.Context", "getString", "Context.java", 916),
            StackTraceElement("x1", "run", "r8", 573),
            StackTraceElement("android.os.Handler", "handleCallback", "Handler.java", 958)
        )

        assertFalse(CrashReportManager.isHandlerStringResourceLookupStall(topFrame, stackTrace))
    }
}
