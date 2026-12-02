package za.kilowatch.ultimatefilemanager.support

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TextViewSetTextBoringLayoutStallTest {

    @Test
    fun identifiesHaierMatrixTvPaintRunCharacterAdvanceSetTextStall() {
        val topFrame = StackTraceElement(
            "android.graphics.Paint",
            "nGetRunCharacterAdvance",
            null,
            -2
        )
        val stackTrace = arrayOf(
            topFrame,
            StackTraceElement("android.graphics.Paint", "getRunCharacterAdvance", "Paint.java", 3203),
            StackTraceElement("android.graphics.Paint", "getRunCharacterAdvance", "Paint.java", 3261),
            StackTraceElement("android.text.TextLine", "getRunAdvance", "TextLine.java", 1047),
            StackTraceElement("android.text.TextLine", "handleText", "TextLine.java", 1104),
            StackTraceElement("android.text.TextLine", "handleRun", "TextLine.java", 1363),
            StackTraceElement("android.text.TextLine", "measureRun", "TextLine.java", 673),
            StackTraceElement("android.text.TextLine", "measure", "TextLine.java", 414),
            StackTraceElement("android.text.TextLine", "metrics", "TextLine.java", 314),
            StackTraceElement("android.text.BoringLayout", "isBoring", "BoringLayout.java", 501),
            StackTraceElement("android.widget.TextView", "makeSingleLayout", "TextView.java", 10707),
            StackTraceElement("android.widget.TextView", "makeNewLayout", "TextView.java", 10574),
            StackTraceElement("android.widget.TextView", "checkForRelayout", "TextView.java", 11267),
            StackTraceElement("android.widget.TextView", "setText", "TextView.java", 7179),
            StackTraceElement("android.widget.TextView", "setText", "TextView.java", 6994),
            StackTraceElement("android.widget.TextView", "setText", "TextView.java", 6946),
            StackTraceElement("jk3", "b", "r8-map-id-15a1a19c7c875c399b036af2e756d133f06df297dcb28465d746e64726387805", 86),
            StackTraceElement("ofa", "invoke", "r8-map-id-15a1a19c7c875c399b036af2e756d133f06df297dcb28465d746e64726387805", 13),
            StackTraceElement("x1", "run", "r8-map-id-15a1a19c7c875c399b036af2e756d133f06df297dcb28465d746e64726387805", 573),
            StackTraceElement("android.os.Handler", "handleCallback", "Handler.java", 958),
            StackTraceElement("android.os.Handler", "dispatchMessage", "Handler.java", 99),
            StackTraceElement("android.os.Looper", "loopOnce", "Looper.java", 205),
            StackTraceElement("android.os.Looper", "loop", "Looper.java", 294),
            StackTraceElement("android.app.ActivityThread", "main", "ActivityThread.java", 8177)
        )

        assertTrue(CrashReportManager.isTextViewSetTextBoringLayoutStall(topFrame, stackTrace))
    }

    @Test
    fun ignoresStackWithAppPackageFrame() {
        val topFrame = StackTraceElement("android.graphics.Paint", "nGetRunCharacterAdvance", null, -2)
        val stackTrace = arrayOf(
            topFrame,
            StackTraceElement("android.text.BoringLayout", "isBoring", "BoringLayout.java", 501),
            StackTraceElement("android.widget.TextView", "makeSingleLayout", "TextView.java", 10707),
            StackTraceElement("android.widget.TextView", "checkForRelayout", "TextView.java", 11267),
            StackTraceElement("android.widget.TextView", "setText", "TextView.java", 7179),
            StackTraceElement("za.kilowatch.ultimatefilemanager.network.NetworkBrowserActivity", "onProgress", "NetworkBrowserActivity.kt", 5396),
            StackTraceElement("x1", "run", "r8", 1),
            StackTraceElement("android.os.Handler", "handleCallback", "Handler.java", 958)
        )

        assertFalse(CrashReportManager.isTextViewSetTextBoringLayoutStall(topFrame, stackTrace))
    }

    @Test
    fun ignoresStackWithBlockingPrimitive() {
        val topFrame = StackTraceElement("android.graphics.Paint", "nGetRunCharacterAdvance", null, -2)
        val stackTrace = arrayOf(
            topFrame,
            StackTraceElement("android.os.BinderProxy", "transactNative", null, -2),
            StackTraceElement("android.text.BoringLayout", "isBoring", "BoringLayout.java", 501),
            StackTraceElement("android.widget.TextView", "makeSingleLayout", "TextView.java", 10707),
            StackTraceElement("android.widget.TextView", "checkForRelayout", "TextView.java", 11267),
            StackTraceElement("android.widget.TextView", "setText", "TextView.java", 7179),
            StackTraceElement("x1", "run", "r8", 1),
            StackTraceElement("android.os.Handler", "handleCallback", "Handler.java", 958)
        )

        assertFalse(CrashReportManager.isTextViewSetTextBoringLayoutStall(topFrame, stackTrace))
    }
}
