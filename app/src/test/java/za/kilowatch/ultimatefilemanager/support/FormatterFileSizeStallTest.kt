package za.kilowatch.ultimatefilemanager.support

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FormatterFileSizeStallTest {

    @Test
    fun identifiesGoogleTvStreamerFormatterFileSizeStall() {
        val topFrame = StackTraceElement(
            "android.icu.text.PluralRules\$RuleList",
            "selectRule",
            "PluralRules.java",
            2011
        )
        val stackTrace = arrayOf(
            topFrame,
            StackTraceElement("android.icu.text.PluralRules\$RuleList", "select", "PluralRules.java", 2023),
            StackTraceElement("android.icu.text.PluralRules", "select", "PluralRules.java", 2310),
            StackTraceElement("android.icu.impl.number.DecimalQuantity_AbstractBCD", "getStandardPlural", "DecimalQuantity_AbstractBCD.java", 256),
            StackTraceElement("android.icu.impl.number.RoundingUtils", "getPluralSafe", "RoundingUtils.java", 239),
            StackTraceElement("android.icu.impl.number.LongNameHandler", "processQuantity", "LongNameHandler.java", 1338),
            StackTraceElement("android.icu.impl.number.MutablePatternModifier", "processQuantity", "MutablePatternModifier.java", 282),
            StackTraceElement("android.icu.number.NumberFormatterImpl", "preProcessUnsafe", "NumberFormatterImpl.java", 121),
            StackTraceElement("android.icu.number.NumberFormatterImpl", "formatStatic", "NumberFormatterImpl.java", 67),
            StackTraceElement("android.icu.number.LocalizedNumberFormatter", "formatImpl", "LocalizedNumberFormatter.java", 149),
            StackTraceElement("android.icu.text.MeasureFormat", "formatMeasure", "MeasureFormat.java", 752),
            StackTraceElement("android.icu.text.MeasureFormat", "format", "MeasureFormat.java", 310),
            StackTraceElement("java.text.Format", "format", "Format.java", 159),
            StackTraceElement("android.text.format.Formatter", "formatMeasureShort", "Formatter.java", 154),
            StackTraceElement("android.text.format.Formatter", "formatRoundedBytesResult", "Formatter.java", 170),
            StackTraceElement("android.text.format.Formatter", "formatFileSize", "Formatter.java", 112),
            StackTraceElement("android.text.format.Formatter", "formatFileSize", "Formatter.java", 103),
            StackTraceElement("kd3", "b", "r8-map-id-207354fb24f02c642f25454f24127a05c2e558b5872d7afc81b9f66723d4c56f", 40),
            StackTraceElement("dz9", "invoke", "r8-map-id-207354fb24f02c642f25454f24127a05c2e558b5872d7afc81b9f66723d4c56f", 13),
            StackTraceElement("cd", "run", "r8-map-id-207354fb24f02c642f25454f24127a05c2e558b5872d7afc81b9f66723d4c56f", 56),
            StackTraceElement("android.os.Handler", "handleCallback", "Handler.java", 958),
            StackTraceElement("android.os.Handler", "dispatchMessage", "Handler.java", 99),
            StackTraceElement("android.os.Looper", "loopOnce", "Looper.java", 205),
            StackTraceElement("android.os.Looper", "loop", "Looper.java", 294),
            StackTraceElement("android.app.ActivityThread", "main", "ActivityThread.java", 8177)
        )

        assertTrue(CrashReportManager.isFormatterFileSizeStall(topFrame, stackTrace))
    }

    @Test
    fun identifiesUnobfuscatedFormatterFileSizeStall() {
        val topFrame = StackTraceElement(
            "android.text.format.Formatter",
            "formatFileSize",
            "Formatter.java",
            112
        )
        val stackTrace = arrayOf(
            topFrame,
            StackTraceElement("za.kilowatch.ultimatefilemanager.network.NetworkFileAdapter", "onBindViewHolder", "NetworkFileAdapter.kt", 120),
            StackTraceElement("androidx.recyclerview.widget.RecyclerView\$Adapter", "onBindViewHolder", "RecyclerView.java", 7352),
            StackTraceElement("android.os.Handler", "dispatchMessage", "Handler.java", 99),
            StackTraceElement("android.os.Looper", "loopOnce", "Looper.java", 205),
            StackTraceElement("android.app.ActivityThread", "main", "ActivityThread.java", 8177)
        )

        assertTrue(CrashReportManager.isFormatterFileSizeStall(topFrame, stackTrace))
    }

    @Test
    fun rejectsAppBusinessLogicExecution() {
        val topFrame = StackTraceElement(
            "android.text.format.Formatter",
            "formatFileSize",
            "Formatter.java",
            112
        )
        val stackTrace = arrayOf(
            topFrame,
            StackTraceElement("za.kilowatch.ultimatefilemanager.smb.SmbShareClient", "listFiles", "SmbShareClient.kt", 45),
            StackTraceElement("android.os.Handler", "dispatchMessage", "Handler.java", 99),
            StackTraceElement("android.os.Looper", "loopOnce", "Looper.java", 205),
            StackTraceElement("android.app.ActivityThread", "main", "ActivityThread.java", 8177)
        )

        assertFalse(CrashReportManager.isFormatterFileSizeStall(topFrame, stackTrace))
    }

    @Test
    fun rejectsWhenBlockingPrimitivePresent() {
        val topFrame = StackTraceElement("java.lang.Object", "wait", "Object.java", 442)
        val stackTrace = arrayOf(
            topFrame,
            StackTraceElement("android.text.format.Formatter", "formatFileSize", "Formatter.java", 112),
            StackTraceElement("android.os.Handler", "dispatchMessage", "Handler.java", 99),
            StackTraceElement("android.os.Looper", "loopOnce", "Looper.java", 205),
            StackTraceElement("android.app.ActivityThread", "main", "ActivityThread.java", 8177)
        )

        assertFalse(CrashReportManager.isFormatterFileSizeStall(topFrame, stackTrace))
    }

    @Test
    fun rejectsWithoutFormatterFrame() {
        val topFrame = StackTraceElement(
            "android.icu.text.PluralRules\$RuleList",
            "selectRule",
            "PluralRules.java",
            2011
        )
        val stackTrace = arrayOf(
            topFrame,
            StackTraceElement("android.os.Handler", "dispatchMessage", "Handler.java", 99),
            StackTraceElement("android.os.Looper", "loopOnce", "Looper.java", 205),
            StackTraceElement("android.app.ActivityThread", "main", "ActivityThread.java", 8177)
        )

        assertFalse(CrashReportManager.isFormatterFileSizeStall(topFrame, stackTrace))
    }

    @Test
    fun identifiesFormatterBidiWrapDisplayPropertiesStall() {
        val topFrame = StackTraceElement(
            "java.util.Optional",
            "ofNullable",
            "Optional.java",
            128
        )
        val stackTrace = arrayOf(
            topFrame,
            StackTraceElement("android.sysprop.DisplayProperties", "debug_force_rtl", "DisplayProperties.java", 183),
            StackTraceElement("android.text.TextUtils", "getLayoutDirectionFromLocale", "TextUtils.java", 2116),
            StackTraceElement("android.text.format.Formatter", "bidiWrap", "Formatter.java", 77),
            StackTraceElement("android.text.format.Formatter", "formatFileSize", "Formatter.java", 112),
            StackTraceElement("android.text.format.Formatter", "formatFileSize", "Formatter.java", 103),
            StackTraceElement("jk3", "b", "r8-map-id-15a1a19c7c875c399b036af2e756d133f06df297dcb28465d746e64726387805", 30),
            StackTraceElement("ofa", "invoke", "r8-map-id-15a1a19c7c875c399b036af2e756d133f06df297dcb28465d746e64726387805", 13),
            StackTraceElement("x1", "run", "r8-map-id-15a1a19c7c875c399b036af2e756d133f06df297dcb28465d746e64726387805", 573),
            StackTraceElement("android.os.Handler", "handleCallback", "Handler.java", 958),
            StackTraceElement("android.os.Handler", "dispatchMessage", "Handler.java", 99),
            StackTraceElement("android.os.Looper", "loopOnce", "Looper.java", 205),
            StackTraceElement("android.os.Looper", "loop", "Looper.java", 294),
            StackTraceElement("android.app.ActivityThread", "main", "ActivityThread.java", 8177)
        )

        assertTrue(CrashReportManager.isFormatterFileSizeStall(topFrame, stackTrace))
    }

    @Test
    fun rejectsOptionalTopFrameWithoutBidiWrap() {
        val topFrame = StackTraceElement(
            "java.util.Optional",
            "ofNullable",
            "Optional.java",
            128
        )
        val stackTrace = arrayOf(
            topFrame,
            StackTraceElement("android.text.format.Formatter", "formatFileSize", "Formatter.java", 112),
            StackTraceElement("android.os.Handler", "dispatchMessage", "Handler.java", 99),
            StackTraceElement("android.os.Looper", "loopOnce", "Looper.java", 205),
            StackTraceElement("android.app.ActivityThread", "main", "ActivityThread.java", 8177)
        )

        assertFalse(CrashReportManager.isFormatterFileSizeStall(topFrame, stackTrace))
    }

    @Test
    fun identifiesIcuMeasureUnitHashMapGetFormatterFileSizeStall() {
        val topFrame = StackTraceElement(
            "java.util.HashMap",
            "get",
            "HashMap.java",
            554
        )
        val stackTrace = arrayOf(
            topFrame,
            StackTraceElement("android.icu.util.MeasureUnit", "addUnit", "MeasureUnit.java", 777),
            StackTraceElement("android.icu.util.MeasureUnit", "internalGetInstance", "MeasureUnit.java", 634),
            StackTraceElement("android.icu.util.Currency", "getInstance", "Currency.java", 292),
            StackTraceElement("android.icu.impl.number.CustomSymbolCurrency", "resolve", "CustomSymbolCurrency.java", 25),
            StackTraceElement("android.icu.number.NumberPropertyMapper", "oldToNew", "NumberPropertyMapper.java", 118),
            StackTraceElement("android.icu.number.NumberPropertyMapper", "create", "NumberPropertyMapper.java", 51),
            StackTraceElement("android.icu.number.NumberFormatter", "fromDecimalFormat", "NumberFormatter.java", 544),
            StackTraceElement("android.icu.text.DecimalFormat", "refreshFormatter", "DecimalFormat.java", 2377),
            StackTraceElement("android.icu.text.DecimalFormat", "clone", "DecimalFormat.java", 503),
            StackTraceElement("android.icu.text.NumberFormatServiceShim", "createInstance", "NumberFormatServiceShim.java", 92),
            StackTraceElement("android.icu.text.NumberFormat", "getInstance", "NumberFormat.java", 1346),
            StackTraceElement("android.icu.text.NumberFormat", "getInstance", "NumberFormat.java", 579),
            StackTraceElement("android.text.format.Formatter", "getNumberFormatter", "Formatter.java", 128),
            StackTraceElement("android.text.format.Formatter", "formatRoundedBytesResult", "Formatter.java", 163),
            StackTraceElement("android.text.format.Formatter", "formatFileSize", "Formatter.java", 112),
            StackTraceElement("android.text.format.Formatter", "formatFileSize", "Formatter.java", 103),
            StackTraceElement("jk3", "b", "r8-map-id-15a1a19c7c875c399b036af2e756d133f06df297dcb28465d746e64726387805", 40),
            StackTraceElement("ofa", "invoke", "r8-map-id-15a1a19c7c875c399b036af2e756d133f06df297dcb28465d746e64726387805", 13),
            StackTraceElement("x1", "run", "r8-map-id-15a1a19c7c875c399b036af2e756d133f06df297dcb28465d746e64726387805", 573),
            StackTraceElement("android.os.Handler", "handleCallback", "Handler.java", 958),
            StackTraceElement("android.os.Handler", "dispatchMessage", "Handler.java", 99),
            StackTraceElement("android.os.Looper", "loopOnce", "Looper.java", 205),
            StackTraceElement("android.os.Looper", "loop", "Looper.java", 294),
            StackTraceElement("android.app.ActivityThread", "main", "ActivityThread.java", 8177)
        )

        assertTrue(CrashReportManager.isFormatterFileSizeStall(topFrame, stackTrace))
    }

    @Test
    fun rejectsHashMapGetWhenNotCalledByIcuOrFormatter() {
        val topFrame = StackTraceElement(
            "java.util.HashMap",
            "get",
            "HashMap.java",
            554
        )
        val stackTrace = arrayOf(
            topFrame,
            StackTraceElement("za.kilowatch.ultimatefilemanager.storage.FileBrowserActivity", "updateUi", "FileBrowserActivity.kt", 100),
            StackTraceElement("android.text.format.Formatter", "formatFileSize", "Formatter.java", 112),
            StackTraceElement("android.os.Handler", "dispatchMessage", "Handler.java", 99),
            StackTraceElement("android.os.Looper", "loopOnce", "Looper.java", 205),
            StackTraceElement("android.app.ActivityThread", "main", "ActivityThread.java", 8177)
        )

        assertFalse(CrashReportManager.isFormatterFileSizeStall(topFrame, stackTrace))
    }
}
