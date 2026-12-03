package za.kilowatch.ultimatefilemanager.support

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DecorViewInstallStyleStallTest {

    @Test
    fun identifiesSkyworthTvSafPickerDecorViewInstallStyleStall() {
        val topFrame = StackTraceElement(
            "android.content.res.AssetManager",
            "nativeApplyStyle",
            null,
            -2
        )
        val stackTrace = arrayOf(
            topFrame,
            StackTraceElement("android.content.res.AssetManager", "applyStyle", "AssetManager.java", 1151),
            StackTraceElement("android.content.res.ResourcesImpl\$ThemeImpl", "obtainStyledAttributes", "ResourcesImpl.java", 1404),
            StackTraceElement("android.content.res.Resources\$Theme", "obtainStyledAttributes", "Resources.java", 1692),
            StackTraceElement("android.content.Context", "obtainStyledAttributes", "Context.java", 1039),
            StackTraceElement("android.view.View", "<init>", "View.java", 5642),
            StackTraceElement("android.view.ViewGroup", "<init>", "ViewGroup.java", 704),
            StackTraceElement("android.view.ViewGroup", "<init>", "ViewGroup.java", 700),
            StackTraceElement("android.view.ViewGroup", "<init>", "ViewGroup.java", 696),
            StackTraceElement("android.view.ViewGroup", "<init>", "ViewGroup.java", 692),
            StackTraceElement("android.widget.FrameLayout", "<init>", "FrameLayout.java", 85),
            StackTraceElement("com.android.internal.policy.DecorView", "<init>", "DecorView.java", 295),
            StackTraceElement("com.android.internal.policy.PhoneWindow", "generateDecor", "PhoneWindow.java", 2404),
            StackTraceElement("com.android.internal.policy.PhoneWindow", "installDecor", "PhoneWindow.java", 2762),
            StackTraceElement("com.android.internal.policy.PhoneWindow", "getDecorView", "PhoneWindow.java", 2154),
            StackTraceElement("zv2", "a", "r8-map-id-15a1a19c7c875c399b036af2e756d133f06df297dcb28465d746e64726387805", 8),
            StackTraceElement("zv2", "b", "r8-map-id-15a1a19c7c875c399b036af2e756d133f06df297dcb28465d746e64726387805", 18),
            StackTraceElement(
                "za.kilowatch.ultimatefilemanager.ui.SafPickerActivity",
                "onCreate",
                "r8-map-id-15a1a19c7c875c399b036af2e756d133f06df297dcb28465d746e64726387805",
                7
            ),
            StackTraceElement("android.app.Activity", "performCreate", "Activity.java", 8595),
            StackTraceElement("android.app.Instrumentation", "callActivityOnCreate", "Instrumentation.java", 1456),
            StackTraceElement("android.app.ActivityThread", "performLaunchActivity", "ActivityThread.java", 3764)
        )

        assertTrue(CrashReportManager.isDecorViewInstallStyleStall(topFrame, stackTrace))
    }

    @Test
    fun ignoresNonDecorViewApplyStyleStall() {
        val topFrame = StackTraceElement("android.content.res.AssetManager", "nativeApplyStyle", null, -2)
        val stackTrace = arrayOf(
            topFrame,
            StackTraceElement("android.content.res.AssetManager", "applyStyle", "AssetManager.java", 1151),
            StackTraceElement("android.content.Context", "obtainStyledAttributes", "Context.java", 1039),
            StackTraceElement("android.view.View", "<init>", "View.java", 5642),
            StackTraceElement("za.kilowatch.ultimatefilemanager.ui.SafPickerActivity", "onCreate", "SafPickerActivity.kt", 132),
            StackTraceElement("android.app.Activity", "performCreate", "Activity.java", 8595)
        )

        assertFalse(CrashReportManager.isDecorViewInstallStyleStall(topFrame, stackTrace))
    }

    @Test
    fun ignoresStackWithAppBusinessLogicFrame() {
        val topFrame = StackTraceElement("android.content.res.AssetManager", "nativeApplyStyle", null, -2)
        val stackTrace = arrayOf(
            topFrame,
            StackTraceElement("com.android.internal.policy.DecorView", "<init>", "DecorView.java", 295),
            StackTraceElement("com.android.internal.policy.PhoneWindow", "installDecor", "PhoneWindow.java", 2762),
            StackTraceElement("za.kilowatch.ultimatefilemanager.network.SmbShareClient", "listFiles", "SmbShareClient.kt", 120),
            StackTraceElement("za.kilowatch.ultimatefilemanager.ui.SafPickerActivity", "onCreate", "SafPickerActivity.kt", 130),
            StackTraceElement("android.app.Activity", "performCreate", "Activity.java", 8595)
        )

        assertFalse(CrashReportManager.isDecorViewInstallStyleStall(topFrame, stackTrace))
    }

    @Test
    fun ignoresStackWithBlockingPrimitive() {
        val topFrame = StackTraceElement("android.content.res.AssetManager", "nativeApplyStyle", null, -2)
        val stackTrace = arrayOf(
            topFrame,
            StackTraceElement("android.os.BinderProxy", "transactNative", null, -2),
            StackTraceElement("com.android.internal.policy.DecorView", "<init>", "DecorView.java", 295),
            StackTraceElement("com.android.internal.policy.PhoneWindow", "installDecor", "PhoneWindow.java", 2762),
            StackTraceElement("za.kilowatch.ultimatefilemanager.ui.SafPickerActivity", "onCreate", "SafPickerActivity.kt", 130),
            StackTraceElement("android.app.Activity", "performCreate", "Activity.java", 8595)
        )

        assertFalse(CrashReportManager.isDecorViewInstallStyleStall(topFrame, stackTrace))
    }
}
