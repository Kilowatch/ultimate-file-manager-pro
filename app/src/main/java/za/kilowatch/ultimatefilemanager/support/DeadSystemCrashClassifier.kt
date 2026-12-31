package za.kilowatch.ultimatefilemanager.support

import java.util.Collections
import java.util.IdentityHashMap

/**
 * Pure-Kotlin classifier for Android system-server death crashes
 * (`android.os.DeadSystemException` and `android.os.DeadSystemRuntimeException`).
 *
 * Uses class-name hierarchy matching rather than direct `is DeadSystemRuntimeException`
 * checks so it remains safe on all Android API levels (including API 26–32 where
 * `DeadSystemRuntimeException` does not exist) and contains zero `android.util.Log`
 * dependencies so it is directly testable on plain JVM and Robolectric test runners.
 */
object DeadSystemCrashClassifier {

    private const val DEAD_SYSTEM_EXCEPTION = "android.os.DeadSystemException"
    private const val DEAD_SYSTEM_RUNTIME_EXCEPTION = "android.os.DeadSystemRuntimeException"
    private const val MAX_CAUSE_DEPTH = 32

    /**
     * Returns true if [throwable] or any exception in its cause chain is an instance of
     * `android.os.DeadSystemException` or `android.os.DeadSystemRuntimeException` (or a
     * subclass thereof).
     *
     * Does NOT match unrelated `android.os.DeadObjectException` or generic
     * `android.os.RemoteException` instances because `DeadSystemException` extends
     * `DeadObjectException` (not vice versa).
     *
     * Bounded by [MAX_CAUSE_DEPTH] and guarded against cyclic `cause` references.
     */
    fun isDeadSystemCrash(throwable: Throwable?): Boolean {
        return isDeadSystemCrashInternal(throwable, ::isDeadSystemClassHierarchy)
    }

    internal fun isDeadSystemCrashInternal(
        throwable: Throwable?,
        isDeadSystemClass: (Class<*>) -> Boolean
    ): Boolean {
        if (throwable == null) return false

        val visited = Collections.newSetFromMap(IdentityHashMap<Throwable, Boolean>())
        var current: Throwable? = throwable
        var depth = 0

        while (current != null && depth < MAX_CAUSE_DEPTH && visited.add(current)) {
            if (isDeadSystemClass(current.javaClass)) {
                return true
            }
            current = current.cause
            depth++
        }
        return false
    }

    /**
     * Returns true if a parsed pending crash report map represents a `DeadSystemException`
     * or `DeadSystemRuntimeException` crash (for example, a stale report written by an
     * older app version before updating).
     *
     * Only applies to crash reports (`type` missing, blank, or `"crash"`). ANR reports
     * (`type == "anr"`) always return false.
     */
    fun isDeadSystemReportFields(fields: Map<String, String>): Boolean {
        if (fields.isEmpty()) return false

        val reportType = fields["type"].orEmpty().ifBlank { "crash" }
        if (reportType != "crash") return false

        val exceptionClass = fields["exception_class"].orEmpty()
        if (exceptionClass == DEAD_SYSTEM_EXCEPTION || exceptionClass == DEAD_SYSTEM_RUNTIME_EXCEPTION) {
            return true
        }

        val message = fields["message"].orEmpty()
        if (containsDeadSystemMarker(message)) {
            return true
        }

        val stackTrace = fields["stack_trace"].orEmpty()
        return containsDeadSystemMarker(stackTrace)
    }

    internal fun isDeadSystemClassHierarchy(startClass: Class<*>): Boolean {
        var clazz: Class<*>? = startClass
        while (clazz != null) {
            if (isDeadSystemClassName(clazz.name)) {
                return true
            }
            clazz = clazz.superclass
        }
        return false
    }

    internal fun isDeadSystemClassName(className: String): Boolean {
        return className == DEAD_SYSTEM_EXCEPTION || className == DEAD_SYSTEM_RUNTIME_EXCEPTION
    }

    private fun containsDeadSystemMarker(text: String): Boolean {
        return text.contains(DEAD_SYSTEM_EXCEPTION) || text.contains(DEAD_SYSTEM_RUNTIME_EXCEPTION)
    }
}
