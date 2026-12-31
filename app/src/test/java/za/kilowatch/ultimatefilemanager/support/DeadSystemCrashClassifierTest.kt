package za.kilowatch.ultimatefilemanager.support

import android.os.DeadObjectException
import android.os.DeadSystemException
import android.os.RemoteException
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DeadSystemCrashClassifierTest {

    private class FakeDeadSystemRuntimeException(cause: Throwable? = null) : RuntimeException(cause)
    private open class FakeDeadSystemException : Exception()
    private class FakeDeadSystemSubclass : FakeDeadSystemException()

    private class CyclicThrowable(message: String) : RuntimeException(message) {
        var customCause: Throwable? = null
        override val cause: Throwable?
            get() = customCause
    }

    private fun simulatedFrameworkClassMatcher(clazz: Class<*>): Boolean {
        var current: Class<*>? = clazz
        while (current != null) {
            val mappedName = when (current) {
                FakeDeadSystemRuntimeException::class.java -> "android.os.DeadSystemRuntimeException"
                FakeDeadSystemException::class.java -> "android.os.DeadSystemException"
                else -> current.name
            }
            if (DeadSystemCrashClassifier.isDeadSystemClassName(mappedName)) {
                return true
            }
            current = current.superclass
        }
        return false
    }

    // ── Real Android SDK class hierarchy tests ──────────────────────────────

    @Test
    fun isDeadSystemClassHierarchy_matchesRealAndroidDeadSystemException() {
        assertTrue(DeadSystemCrashClassifier.isDeadSystemClassHierarchy(DeadSystemException::class.java))
    }

    @Test
    fun isDeadSystemClassHierarchy_rejectsRealAndroidDeadObjectAndRemoteException() {
        // DeadSystemException extends DeadObjectException; plain DeadObjectException must NOT match.
        assertFalse(DeadSystemCrashClassifier.isDeadSystemClassHierarchy(DeadObjectException::class.java))
        assertFalse(DeadSystemCrashClassifier.isDeadSystemClassHierarchy(RemoteException::class.java))
        assertFalse(DeadSystemCrashClassifier.isDeadSystemClassHierarchy(RuntimeException::class.java))
    }

    @Test
    fun isDeadSystemClassName_matchesExactFrameworkNamesOnly() {
        assertTrue(DeadSystemCrashClassifier.isDeadSystemClassName("android.os.DeadSystemException"))
        assertTrue(DeadSystemCrashClassifier.isDeadSystemClassName("android.os.DeadSystemRuntimeException"))
        assertFalse(DeadSystemCrashClassifier.isDeadSystemClassName("android.os.DeadObjectException"))
        assertFalse(DeadSystemCrashClassifier.isDeadSystemClassName("android.os.RemoteException"))
        assertFalse(DeadSystemCrashClassifier.isDeadSystemClassName("java.lang.RuntimeException"))
    }

    // ── Positive Throwable cause-chain classification tests ─────────────────

    @Test
    fun isDeadSystemCrash_detectsDirectDeadSystemRuntimeException() {
        val ex = FakeDeadSystemRuntimeException(FakeDeadSystemException())
        assertTrue(
            DeadSystemCrashClassifier.isDeadSystemCrashInternal(ex, ::simulatedFrameworkClassMatcher)
        )
    }

    @Test
    fun isDeadSystemCrash_detectsDirectDeadSystemException() {
        val ex = FakeDeadSystemException()
        assertTrue(
            DeadSystemCrashClassifier.isDeadSystemCrashInternal(ex, ::simulatedFrameworkClassMatcher)
        )
    }

    @Test
    fun isDeadSystemCrash_detectsWrappedPreApi33DeadSystemException() {
        val ex = RuntimeException("system server died", FakeDeadSystemException())
        assertTrue(
            DeadSystemCrashClassifier.isDeadSystemCrashInternal(ex, ::simulatedFrameworkClassMatcher)
        )
    }

    @Test
    fun isDeadSystemCrash_detectsMultiLevelNestedDeadSystemException() {
        val ex = IllegalStateException("outer", RuntimeException("mid", FakeDeadSystemException()))
        assertTrue(
            DeadSystemCrashClassifier.isDeadSystemCrashInternal(ex, ::simulatedFrameworkClassMatcher)
        )
    }

    @Test
    fun isDeadSystemCrash_detectsDeadSystemSubclass() {
        val ex = FakeDeadSystemSubclass()
        assertTrue(
            DeadSystemCrashClassifier.isDeadSystemCrashInternal(ex, ::simulatedFrameworkClassMatcher)
        )
    }

    // ── Negative Throwable classification tests ─────────────────────────────

    @Test
    fun isDeadSystemCrash_returnsFalseForNull() {
        assertFalse(DeadSystemCrashClassifier.isDeadSystemCrash(null))
    }

    @Test
    fun isDeadSystemCrash_rejectsUnrelatedExceptions() {
        assertFalse(DeadSystemCrashClassifier.isDeadSystemCrash(NullPointerException("null ref")))
        assertFalse(DeadSystemCrashClassifier.isDeadSystemCrash(IllegalStateException("bad state")))
        // Message mentioning the class name without an actual DeadSystem throwable must NOT match.
        assertFalse(
            DeadSystemCrashClassifier.isDeadSystemCrash(
                RuntimeException("android.os.DeadSystemException mentioned in text only")
            )
        )
    }

    // ── Cycle & depth safety tests ──────────────────────────────────────────

    @Test
    fun isDeadSystemCrash_handlesSelfCyclicCauseSafely() {
        val cyclic = CyclicThrowable("self cycle")
        cyclic.customCause = cyclic
        assertFalse(DeadSystemCrashClassifier.isDeadSystemCrash(cyclic))
    }

    @Test
    fun isDeadSystemCrash_handlesTwoNodeCyclicCauseSafely() {
        val first = CyclicThrowable("first")
        val second = CyclicThrowable("second")
        first.customCause = second
        second.customCause = first
        assertFalse(DeadSystemCrashClassifier.isDeadSystemCrash(first))
    }

    @Test
    fun isDeadSystemCrash_handlesDeepCauseChainSafely() {
        var current: Throwable = IllegalArgumentException("root")
        repeat(60) { index ->
            current = RuntimeException("level-$index", current)
        }
        assertFalse(DeadSystemCrashClassifier.isDeadSystemCrash(current))
    }

    // ── Pending report-field classification tests ───────────────────────────

    @Test
    fun isDeadSystemReportFields_matchesErrorTxtReport() {
        val fields = mapOf(
            "type" to "crash",
            "exception_class" to "android.os.DeadSystemRuntimeException",
            "message" to "android.os.DeadSystemException",
            "stack_trace" to """
                android.os.DeadSystemRuntimeException: android.os.DeadSystemException
                    at android.app.ActivityClient.reportSizeConfigurations(ActivityClient.java:123)
                    at android.app.ActivityThread.handleLaunchActivity(ActivityThread.java:3853)
                Caused by: android.os.DeadSystemException
            """.trimIndent()
        )
        assertTrue(DeadSystemCrashClassifier.isDeadSystemReportFields(fields))
    }

    @Test
    fun isDeadSystemReportFields_matchesPreApi33WrappedReport() {
        val fields = mapOf(
            "type" to "crash",
            "exception_class" to "java.lang.RuntimeException",
            "message" to "android.os.DeadSystemException",
            "stack_trace" to "java.lang.RuntimeException: android.os.DeadSystemException\nCaused by: android.os.DeadSystemException"
        )
        assertTrue(DeadSystemCrashClassifier.isDeadSystemReportFields(fields))
    }

    @Test
    fun isDeadSystemReportFields_defaultsBlankTypeToCrash() {
        val fields = mapOf(
            "type" to "",
            "exception_class" to "android.os.DeadSystemException"
        )
        assertTrue(DeadSystemCrashClassifier.isDeadSystemReportFields(fields))
    }

    @Test
    fun isDeadSystemReportFields_rejectsAnrAndUnrelatedReports() {
        assertFalse(DeadSystemCrashClassifier.isDeadSystemReportFields(emptyMap()))
        assertFalse(
            DeadSystemCrashClassifier.isDeadSystemReportFields(
                mapOf(
                    "type" to "anr",
                    "anr_reason" to "Main thread blocked >5000ms",
                    "all_threads" to "android.os.DeadSystemException"
                )
            )
        )
        assertFalse(
            DeadSystemCrashClassifier.isDeadSystemReportFields(
                mapOf(
                    "type" to "crash",
                    "exception_class" to "android.os.DeadObjectException",
                    "message" to "Transaction failed on small parcel",
                    "stack_trace" to "android.os.DeadObjectException: Transaction failed"
                )
            )
        )
        assertFalse(
            DeadSystemCrashClassifier.isDeadSystemReportFields(
                mapOf(
                    "type" to "crash",
                    "exception_class" to "java.lang.NullPointerException",
                    "message" to "Attempt to invoke virtual method",
                    "stack_trace" to "java.lang.NullPointerException\n\tat za.kilowatch.ultimatefilemanager.Main.run(Main.kt:10)"
                )
            )
        )
    }
}
