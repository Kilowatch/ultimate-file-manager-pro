package za.kilowatch.ultimatefilemanager.support

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProgressBarIcuLocaleInitInflateStallTest {

    @Test
    fun identifiesKonkaGoogleTvProgressBarIcuLocaleInitInflateStall() {
        val topFrame = StackTraceElement(
            "libcore.icu.ICU",
            "initLocaleDataNative",
            null,
            -2
        )
        val stackTrace = arrayOf(
            topFrame,
            StackTraceElement("libcore.icu.LocaleData", "initLocaleData", "LocaleData.java", 310),
            StackTraceElement("libcore.icu.LocaleData", "get", "LocaleData.java", 254),
            StackTraceElement("java.text.NumberFormat", "getInstance", "NumberFormat.java", 840),
            StackTraceElement("java.text.NumberFormat", "getPercentInstance", "NumberFormat.java", 548),
            StackTraceElement("android.widget.ProgressBar", "formatStateDescription", "ProgressBar.java", 1579),
            StackTraceElement("android.widget.ProgressBar", "onProgressRefresh", "ProgressBar.java", 1605),
            StackTraceElement("android.widget.ProgressBar", "doRefreshProgress", "ProgressBar.java", 1555),
            StackTraceElement("android.widget.ProgressBar", "refreshProgress", "ProgressBar.java", 1655),
            StackTraceElement("android.widget.ProgressBar", "setProgressInternal", "ProgressBar.java", 1721),
            StackTraceElement("android.widget.ProgressBar", "setProgress", "ProgressBar.java", 1687),
            StackTraceElement("android.widget.ProgressBar", "<init>", "ProgressBar.java", 308),
            StackTraceElement("android.widget.ProgressBar", "<init>", "ProgressBar.java", 261),
            StackTraceElement("android.widget.ProgressBar", "<init>", "ProgressBar.java", 257),
            StackTraceElement("java.lang.reflect.Constructor", "newInstance0", null, -2),
            StackTraceElement("java.lang.reflect.Constructor", "newInstance", "Constructor.java", 343),
            StackTraceElement("android.view.LayoutInflater", "createView", "LayoutInflater.java", 852),
            StackTraceElement("android.view.LayoutInflater", "createViewFromTag", "LayoutInflater.java", 1002),
            StackTraceElement("android.view.LayoutInflater", "rInflate", "LayoutInflater.java", 1121),
            StackTraceElement("android.view.LayoutInflater", "inflate", "LayoutInflater.java", 479),
            StackTraceElement("jx", "i", "r8-map-id-f309578e7d99633e330984f5203a2cf29bca154ee8f906761e51f175d512a346", 24),
            StackTraceElement("gw", "setContentView", "r8-map-id-f309578e7d99633e330984f5203a2cf29bca154ee8f906761e51f175d512a346", 8),
            StackTraceElement(
                "za.kilowatch.ultimatefilemanager.onboarding.OnboardingViewDensityActivity",
                "onCreate",
                "r8-map-id-f309578e7d99633e330984f5203a2cf29bca154ee8f906761e51f175d512a346",
                17
            ),
            StackTraceElement("android.app.Activity", "performCreate", "Activity.java", 8000),
            StackTraceElement("android.app.Instrumentation", "callActivityOnCreate", "Instrumentation.java", 1309),
            StackTraceElement("android.app.ActivityThread", "performLaunchActivity", "ActivityThread.java", 3422),
            StackTraceElement("android.app.ActivityThread", "handleLaunchActivity", "ActivityThread.java", 3601),
            StackTraceElement("android.app.ActivityThread", "main", "ActivityThread.java", 7656)
        )

        assertTrue(CrashReportManager.isProgressBarIcuLocaleInitInflateStall(topFrame, stackTrace))
    }

    @Test
    fun ignoresStackWithAppBusinessLogicFrame() {
        val topFrame = StackTraceElement("libcore.icu.ICU", "initLocaleDataNative", null, -2)
        val stackTrace = arrayOf(
            topFrame,
            StackTraceElement("libcore.icu.LocaleData", "initLocaleData", "LocaleData.java", 310),
            StackTraceElement("android.widget.ProgressBar", "formatStateDescription", "ProgressBar.java", 1579),
            StackTraceElement("android.widget.ProgressBar", "<init>", "ProgressBar.java", 308),
            StackTraceElement("android.view.LayoutInflater", "inflate", "LayoutInflater.java", 479),
            StackTraceElement("za.kilowatch.ultimatefilemanager.storage.StorageRepository", "scanAll", "StorageRepository.kt", 42),
            StackTraceElement("android.app.Activity", "performCreate", "Activity.java", 8000)
        )

        assertFalse(CrashReportManager.isProgressBarIcuLocaleInitInflateStall(topFrame, stackTrace))
    }

    @Test
    fun ignoresStackWithBlockingPrimitive() {
        val topFrame = StackTraceElement("libcore.icu.ICU", "initLocaleDataNative", null, -2)
        val stackTrace = arrayOf(
            topFrame,
            StackTraceElement("android.os.BinderProxy", "transactNative", null, -2),
            StackTraceElement("android.widget.ProgressBar", "formatStateDescription", "ProgressBar.java", 1579),
            StackTraceElement("android.widget.ProgressBar", "<init>", "ProgressBar.java", 308),
            StackTraceElement("android.view.LayoutInflater", "inflate", "LayoutInflater.java", 479),
            StackTraceElement("za.kilowatch.ultimatefilemanager.onboarding.OnboardingViewDensityActivity", "onCreate", "OnboardingViewDensityActivity.kt", 82),
            StackTraceElement("android.app.Activity", "performCreate", "Activity.java", 8000)
        )

        assertFalse(CrashReportManager.isProgressBarIcuLocaleInitInflateStall(topFrame, stackTrace))
    }
}
